package fr.poignet.app.relay

import fr.poignet.app.data.Journal
import fr.poignet.app.data.Store
import fr.poignet.core.CallEvent
import fr.poignet.core.Msg
import fr.poignet.core.RelayFormat
import fr.poignet.core.Remove
import fr.poignet.core.TelegramFormat
import fr.poignet.core.TelegramFormat.Command
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Relais Telegram (voir [TelegramFormat]) : envoie notifications et appels à un bot personnel, et écoute en
 * continu ce que vous faites sur la montre (réponses aux messages, boutons d'appel, commandes).
 *
 * Écoute par « interrogation longue » (getUpdates, 50 s) : une seule connexion en attente, réveillée par Telegram
 * dès que vous touchez un bouton ou envoyez un texte. Coût en batterie et en données très faible.
 */
object TelegramRelay {
    data class Status(
        val lastOk: Long = 0,
        val lastError: String? = null,
        val sentToday: Int = 0,
        val pausedUntil: Long = 0,
        /** L'écoute de la montre tourne. */
        val listening: Boolean = false,
        /** En attente de « Démarrer » dans le bot (association automatique). */
        val linkingUntil: Long = 0,
    )

    /** Ce que la montre peut demander au téléphone (branché par LinkService). */
    interface Actions {
        fun call(cmd: Command, c: CallEvent): Boolean
        fun reply(notifId: String, action: Int, text: String): Boolean
        fun markRead(notifId: String): Boolean
        fun ring(on: Boolean)
        fun status(): String
    }

    @Volatile var actions: Actions? = null

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    private const val API = "https://api.telegram.org"
    private const val POLL_SECONDS = 50
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "poignet-telegram").apply { isDaemon = true } }
    /** Les appels ont leur propre file : jamais bloqués derrière une rafale de notifications. */
    private val callExec = Executors.newSingleThreadExecutor { r -> Thread(r, "poignet-telegram-appels").apply { isDaemon = true } }
    private val poller = Executors.newSingleThreadExecutor { r -> Thread(r, "poignet-telegram-ecoute").apply { isDaemon = true } }
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(POLL_SECONDS + 15L, TimeUnit.SECONDS).callTimeout(POLL_SECONDS + 20L, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true).build()
    /** Envois : délais courts (une connexion morte après un changement de réseau ne bloque pas 1 minute). */
    private val sendClient = client.newBuilder().readTimeout(15, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build()
    @Volatile private var pollCall: okhttp3.Call? = null
    @Volatile private var kicked = false
    private val json = Json { ignoreUnknownKeys = true }
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private var day = 0L

    // ───────────── mémoire des messages envoyés ─────────────

    /** Message Telegram -> notification d'origine (300 derniers). */
    private val sentByMsg: MutableMap<Long, TelegramFormat.Sent> = Collections.synchronizedMap(object : LinkedHashMap<Long, TelegramFormat.Sent>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, TelegramFormat.Sent>?) = size > 300
    })
    private val msgByNotif = ConcurrentHashMap<String, Long>()
    @Volatile private var lastNotif: TelegramFormat.Sent? = null
    /** Appel -> message Telegram (boutons à retirer quand l'appel se termine). */
    private val callMessages = ConcurrentHashMap<String, Long>()
    /** Message Telegram d'un appel manqué -> appel (« Répondre » dessus = SMS à l'appelant). */
    private val missedByMsg: MutableMap<Long, CallEvent> = Collections.synchronizedMap(object : LinkedHashMap<Long, CallEvent>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, CallEvent>?) = size > 50
    })
    @Volatile private var ringing: CallEvent? = null
    @Volatile private var ringingAt = 0L
    /** Appels terminés avant que leur message soit parti : boutons à retirer dès l'envoi. */
    private val closedCalls: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())

    /** L'appel qui sonne, s'il est récent (au-delà de 2 min, l'état est forcément périmé). */
    private fun ringingNow(): CallEvent? = ringing?.takeIf { System.currentTimeMillis() - ringingAt < 120_000 }
    @Volatile private var missed: Pair<CallEvent, Long>? = null

    @Volatile private var polling = false
    @Volatile private var stopRequested = false
    @Volatile private var offset = 0L
    /** Jeton utilisé par l'écoute : s'il change (nouveau bot), on repart de zéro. */
    @Volatile private var pollToken = ""

    fun ready(store: Store): Boolean {
        val p = store.telegram.value
        return p.enabled && p.chatId != 0L && TelegramFormat.isValidToken(store.telegramToken.orEmpty())
    }

    // ───────────── envoi vers la montre ─────────────

    fun offer(store: Store, msg: Msg, watchAppConnected: Boolean) {
        if (!ready(store)) return
        val p = store.telegram.value
        val token = store.telegramToken?.trim() ?: return
        if (msg is Remove) {
            // Lu ou effacé sur le téléphone : on l'efface aussi de la montre (réglable).
            if (p.cleanRead) msgByNotif.remove(msg.id)?.let { mid ->
                sentByMsg.remove(mid)
                exec.execute { call(token, "deleteMessage", buildJsonObject { put("chat_id", p.chatId); put("message_id", mid) }) }
            }
            return
        }
        if (msg is CallEvent && p.calls) trackCall(store, msg)
        if (watchAppConnected && p.skipWhenWatchAppConnected) return
        val out = TelegramFormat.from(msg, RelayFormat.Prefs(p.notifications, p.calls, p.discreet), store.calls.value.quickReplies) ?: return
        val urgent = out.text.startsWith("📞")
        if (!urgent && System.currentTimeMillis() < _status.value.pausedUntil) return
        (if (msg is CallEvent) callExec else exec).execute {
            val cid = out.cid
            if (urgent && cid != null && closedCalls.remove(cid)) return@execute // l'appel est déjà fini : inutile de sonner
            val id = send(token, p.chatId, out, attempts = if (urgent) 3 else 1) ?: return@execute
            val nid = out.notifId
            if (cid != null && out.buttons.isNotEmpty()) {
                callMessages[cid] = id
                if (closedCalls.remove(cid)) closeCall(store, cid) // terminé pendant l'envoi
            }
            if (msg is CallEvent && msg.state == "missed") missedByMsg[id] = msg
            if (nid != null) {
                val s = TelegramFormat.Sent(nid, out.replyAction, out.quick, out.label, System.currentTimeMillis())
                sentByMsg[id] = s
                // Conversation mise à jour (nouveau message) : l'ancienne bulle perd ses boutons, devenus inutiles.
                // Une réponse citant l'ancienne bulle pourrait partir vers une autre conversation (même emplacement) : on l'oublie.
                msgByNotif.put(nid, id)?.let { old -> if (old != id) { sentByMsg.remove(old); removeButtons(token, p.chatId, old) } }
                if (s.replyAction != null) lastNotif = s
            }
        }
        if (!polling) start(store)
    }

    fun test(store: Store) {
        val p = store.telegram.value
        val token = store.telegramToken?.trim() ?: return
        if (p.chatId == 0L) return
        exec.execute { send(token, p.chatId, TelegramFormat.Out("Poignet\nTest réussi ✅ Si vous lisez ceci sur la montre, le relais Telegram fonctionne."), attempts = 1) }
    }

    private fun trackCall(store: Store, c: CallEvent) {
        when (c.state) {
            "ringing" -> { ringing = c; ringingAt = System.currentTimeMillis(); missed = null }
            "missed" -> { if (ringing?.cid == c.cid) ringing = null; missed = c to System.currentTimeMillis(); closeCall(store, c.cid) }
            "active", "ended", "dialing" -> { if (ringing?.cid == c.cid) ringing = null; closeCall(store, c.cid) }
        }
    }

    private fun closeCall(store: Store, cid: String) {
        val mid = callMessages.remove(cid) ?: run {
            closedCalls += cid
            synchronized(closedCalls) { while (closedCalls.size > 20) closedCalls.remove(closedCalls.first()) }
            return
        }
        val token = store.telegramToken?.trim() ?: return
        val chat = store.telegram.value.chatId
        callExec.execute { removeButtons(token, chat, mid) }
    }

    private fun removeButtons(token: String, chat: Long, mid: Long) {
        call(token, "editMessageReplyMarkup", buildJsonObject {
            put("chat_id", chat); put("message_id", mid); putJsonObject("reply_markup") { putJsonArray("inline_keyboard") {} }
        })
    }

    // ───────────── association et écoute ─────────────

    sealed interface Setup {
        data class Ok(val name: String, val username: String) : Setup
        data class Error(val why: String) : Setup
    }

    /** Vérifie le jeton (getMe) et renvoie le nom du bot. */
    suspend fun check(token: String): Setup = withContext(Dispatchers.IO) {
        if (!TelegramFormat.isValidToken(token)) return@withContext Setup.Error("Jeton invalide : copiez tout le texte « 123456789:AA… » donné par @BotFather.")
        call(token, "getMe", null).fold(
            { r -> val o = r.jsonObject; Setup.Ok(o["first_name"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["username"]?.jsonPrimitive?.contentOrNull.orEmpty()) },
            { Setup.Error(readable(it)) },
        )
    }

    /** Association automatique : le premier « Démarrer » reçu dans les 10 minutes devient le propriétaire du bot. */
    fun beginLinking(store: Store) {
        _status.update { it.copy(linkingUntil = System.currentTimeMillis() + 10 * 60_000, lastError = null) }
        linkingSince = System.currentTimeMillis()
        start(store)
    }

    @Volatile private var linkingSince = 0L

    /** Réseau changé : relance l'écoute tout de suite (au lieu d'attendre la fin d'une connexion morte). */
    fun kick() {
        kicked = true
        pollCall?.cancel()
    }

    private fun pause(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (!kicked && !stopRequested && System.currentTimeMillis() < end) Thread.sleep(500)
    }

    /** Lance l'écoute de la montre (sans effet si elle tourne déjà). */
    fun start(store: Store) {
        synchronized(this) {
            // Remis à zéro même si l'écoute tourne encore : un arrêt demandé juste avant est annulé.
            stopRequested = false
            if (polling) return
            polling = true
        }
        poller.execute {
            _status.update { it.copy(listening = true) }
            Journal.i("telegram", "écoute de la montre démarrée")
            var backoff = 5_000L
            var skipBacklog = true
            try {
                while (!stopRequested) {
                    val p = store.telegram.value
                    val token = store.telegramToken?.trim().orEmpty()
                    val linking = p.chatId == 0L && System.currentTimeMillis() < _status.value.linkingUntil
                    if (!p.enabled || !TelegramFormat.isValidToken(token) || (p.chatId == 0L && !linking)) break
                    if (token != pollToken) { pollToken = token; offset = 0; skipBacklog = true } // nouveau bot
                    if (skipBacklog) {
                        // Au démarrage : le nom du bot peut avoir changé (filtre anti-boucle).
                        call(token, "getMe", null).getOrNull()?.jsonObject?.get("first_name")?.jsonPrimitive?.contentOrNull
                            ?.takeIf { it.isNotBlank() && it != p.botName }?.let { n -> store.updateTelegram { it.copy(botName = n) } }
                    }
                    skipBacklog = false
                    kicked = false
                    val r = call(token, "getUpdates", buildJsonObject {
                        put("offset", offset); put("timeout", if (linking) 20 else POLL_SECONDS)
                        putJsonArray("allowed_updates") { add(JsonPrimitive("message")); add(JsonPrimitive("callback_query")) }
                    }, poll = true)
                    val updates = r.getOrNull()?.jsonArray
                    if (updates == null) {
                        val why = r.exceptionOrNull()?.message.orEmpty()
                        if (why.startsWith("fatal:")) { fail(why.removePrefix("fatal:")); break }
                        if (kicked) { backoff = 5_000L; continue } // réseau revenu : on réessaie aussitôt
                        pause(backoff)
                        backoff = (backoff * 2).coerceAtMost(60_000)
                        continue
                    }
                    backoff = 5_000L
                    // Écoute rétablie : une ancienne erreur réseau n'a plus lieu d'être affichée.
                    if (_status.value.lastError?.startsWith("pas d'Internet") == true) _status.update { it.copy(lastError = null) }
                    for (u in updates) {
                        val o = u.jsonObject
                        o["update_id"]?.jsonPrimitive?.longOrNull?.let { offset = maxOf(offset, it + 1) }
                        runCatching { handleUpdate(store, token, o) }.onFailure { Journal.e("telegram", "commande de la montre non traitée", it) }
                    }
                }
            } catch (_: InterruptedException) {
            } finally {
                synchronized(this) { polling = false }
                pollCall = null
                _status.update { it.copy(listening = false) }
                Journal.i("telegram", "écoute de la montre arrêtée")
            }
        }
    }

    fun stop() {
        stopRequested = true
        ringing = null
        pollCall?.cancel()
    }

    private fun handleUpdate(store: Store, token: String, u: JsonObject) {
        val chat = store.telegram.value.chatId
        u["callback_query"]?.jsonObject?.let { cb -> return handleTap(store, token, chat, cb) }
        val m = u["message"]?.jsonObject ?: return
        val c = m["chat"]?.jsonObject ?: return
        val chatId = c["id"]?.jsonPrimitive?.longOrNull ?: return
        val text = m["text"]?.jsonPrimitive?.contentOrNull
        val sentAt = (m["date"]?.jsonPrimitive?.longOrNull ?: 0L) * 1000
        if (chat == 0L) {
            // Seul un « Démarrer » envoyé APRÈS le début de l'association compte (pas un vieux /start d'un inconnu).
            if (sentAt < linkingSince - 60_000) return
            return link(store, token, chatId, c, text)
        }
        if (chatId != chat) return // seul le propriétaire du bot commande le téléphone
        if (System.currentTimeMillis() - sentAt > 120_000) {
            // Écrit pendant que Poignet ne tournait pas : trop vieux pour être exécuté sans risque.
            return note(token, chat, "ℹ️ Message reçu trop tard (téléphone hors ligne ?), rien n'a été fait : « ${text.orEmpty().take(40)} ». Renvoyez-le si besoin.")
        }

        TelegramFormat.parseBotCommand(text)?.let { return botCommand(token, chat, it) }
        if (text == null) {
            if (m.containsKey("voice") || m.containsKey("audio")) note(token, chat, "🎙️ Les messages vocaux ne peuvent pas être transmis : dictez plutôt (le texte dicté part normalement).")
            return
        }
        val quotedId = m["reply_to_message"]?.jsonObject?.get("message_id")?.jsonPrimitive?.longOrNull
        val quoted = quotedId?.let { sentByMsg[it] }
        quotedId?.let { missedByMsg[it] }?.let { call ->
            val ok = actions?.call(Command.Sms(text), call) == true
            return note(token, chat, if (ok) "✔️ SMS envoyé à ${call.name.ifBlank { call.num }}" else "⚠️ SMS impossible : autorisation SMS de Poignet ?")
        }
        // Un appel sonne et vous ne répondez pas à un message précis : 1 / 2 / 3 ou un texte (SMS).
        val call = ringingNow()
        if (call != null && quoted == null && (quotedId == null || callMessages[call.cid] == quotedId)) {
            val cmd = TelegramFormat.parseReply(text) ?: return
            if (cmd is Command.Sms && (call.src != "gsm" || call.num.isBlank())) {
                // Pas de SMS possible (appel WhatsApp, numéro masqué) : on ne raccroche surtout pas.
                return note(token, chat, "ℹ️ Pas de réponse SMS pour cet appel. 1 = décrocher, 2 = refuser, 3 = silence.")
            }
            val ok = actions?.call(cmd, call) == true
            return note(token, chat, if (ok) "✔️ ${label(cmd)}" else "⚠️ Impossible : vérifiez les autorisations Téléphone et SMS de Poignet")
        }
        if (quotedId != null && quoted == null) {
            // Message cité inconnu (trop ancien, ou d'avant un redémarrage) : surtout ne pas l'envoyer à quelqu'un d'autre.
            return note(token, chat, "ℹ️ Ce message est trop ancien pour y répondre d'ici. Rien n'a été envoyé.")
        }
        when (val target = TelegramFormat.pickReplyTarget(quoted, lastNotif, missed, System.currentTimeMillis())) {
            is TelegramFormat.ReplyTarget.ToNotif -> {
                val action = target.sent.replyAction ?: return
                val ok = actions?.reply(target.sent.notifId, action, text) == true
                note(token, chat, if (ok) "✔️ Envoyé à ${target.sent.label}" else "⚠️ Pas envoyé : la notification n'est plus sur le téléphone (déjà lue ?). Répondez depuis le téléphone.")
            }
            is TelegramFormat.ReplyTarget.ToCaller -> {
                val ok = actions?.call(Command.Sms(text), target.call) == true
                if (ok) missed = null
                note(token, chat, if (ok) "✔️ SMS envoyé à ${target.call.name.ifBlank { target.call.num }}" else "⚠️ SMS impossible : autorisation SMS de Poignet ?")
            }
            is TelegramFormat.ReplyTarget.None -> note(token, chat, "ℹ️ ${target.why}")
        }
    }

    /** Bouton touché sur la montre. */
    private fun handleTap(store: Store, token: String, chat: Long, cb: JsonObject) {
        val qid = cb["id"]?.jsonPrimitive?.contentOrNull ?: return
        val from = cb["from"]?.jsonObject?.get("id")?.jsonPrimitive?.longOrNull
        val data = cb["data"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val mid = cb["message"]?.jsonObject?.get("message_id")?.jsonPrimitive?.longOrNull
        fun answer(t: String) { call(token, "answerCallbackQuery", buildJsonObject { put("callback_query_id", qid); put("text", t) }) }
        if (from != chat || chat == 0L) return answer("Non autorisé")

        val tap = TelegramFormat.parseNotifTap(data)
        if (tap != null) {
            val sent = mid?.let { sentByMsg[it] } ?: return answer("Message trop ancien")
            val action = sent.replyAction
            val ok: Boolean
            val msg: String
            when (tap) {
                is TelegramFormat.NotifTap.Quick -> {
                    val txt = sent.quick.getOrNull(tap.index)
                    ok = txt != null && action != null && actions?.reply(sent.notifId, action, txt) == true
                    msg = if (ok) "Envoyé à ${sent.label} : $txt" else "Pas envoyé : notification disparue du téléphone"
                }
                TelegramFormat.NotifTap.Read -> {
                    ok = actions?.markRead(sent.notifId) == true
                    msg = if (ok) "Marqué comme lu" else "Déjà lu sur le téléphone"
                }
            }
            answer(msg)
            if (ok) removeButtons(token, chat, mid)
            if (ok && tap is TelegramFormat.NotifTap.Quick) note(token, chat, "✔️ $msg")
            return
        }
        val parsed = TelegramFormat.parseCallback(data, store.calls.value.quickReplies)
        val cmd = parsed?.cmd
        val target = ringingNow()?.takeIf { parsed != null && (parsed.cid == "*" || parsed.cid == it.cid) }
        answer(when {
            cmd == null -> "Commande inconnue"
            target == null -> "L'appel est déjà terminé"
            actions?.call(cmd, target) == true -> label(cmd)
            else -> "Impossible : vérifiez les autorisations Téléphone de Poignet"
        })
    }

    private fun link(store: Store, token: String, chatId: Long, c: JsonObject, text: String?) {
        if (c["type"]?.jsonPrimitive?.contentOrNull != "private" || text?.trim()?.startsWith("/start") != true) return
        store.updateTelegram { it.copy(chatId = chatId) }
        _status.update { it.copy(linkingUntil = 0) }
        Journal.i("telegram", "bot associé")
        call(token, "setMyCommands", buildJsonObject {
            putJsonArray("commands") { TelegramFormat.BotCommand.entries.forEach { addJsonObject { put("command", it.cmd); put("description", it.help) } } }
        })
        send(token, chatId, TelegramFormat.Out(TelegramFormat.HELP_TEXT), attempts = 2)
    }

    private fun botCommand(token: String, chat: Long, c: TelegramFormat.BotCommand) {
        when (c) {
            TelegramFormat.BotCommand.HELP -> note(token, chat, TelegramFormat.HELP_TEXT)
            TelegramFormat.BotCommand.STATUS -> note(token, chat, actions?.status() ?: "Service Poignet arrêté sur le téléphone.")
            TelegramFormat.BotCommand.RING -> { actions?.ring(true); note(token, chat, "🔔 Le téléphone sonne. /stop pour l'arrêter.") }
            TelegramFormat.BotCommand.STOP -> { actions?.ring(false); note(token, chat, "🔕 Sonnerie arrêtée.") }
        }
    }

    /** Petite réponse du téléphone, sans vibration au poignet. */
    private fun note(token: String, chat: Long, text: String) { send(token, chat, TelegramFormat.Out(text, silent = true), attempts = 1) }

    private fun label(cmd: Command) = when (cmd) {
        Command.Accept -> "Décroché sur le téléphone"
        Command.Reject -> "Appel refusé"
        Command.Silence -> "Sonnerie coupée"
        is Command.Sms -> "SMS envoyé : ${cmd.text.take(60)}"
    }

    // ───────────── API Bot ─────────────

    private fun readable(t: Throwable) = t.message.orEmpty().removePrefix("fatal:").let {
        if (it.startsWith("retry_after=")) "Telegram limite les envois : réessayez dans ${it.removePrefix("retry_after=")} s." else it
    }

    /** Envoie le message ; renvoie son identifiant Telegram (null en cas d'échec). */
    private fun send(token: String, chatId: Long, out: TelegramFormat.Out, attempts: Int): Long? {
        val body = buildJsonObject {
            put("chat_id", chatId)
            put("text", TelegramFormat.MARK + out.text) // marque invisible : le téléphone reconnaît ses propres messages
            put("disable_notification", out.silent)
            putJsonObject("link_preview_options") { put("is_disabled", true) }
            if (out.buttons.isNotEmpty()) putJsonObject("reply_markup") {
                putJsonArray("inline_keyboard") {
                    out.buttons.forEach { row -> addJsonArray { row.forEach { (t, d) -> addJsonObject { put("text", t); put("callback_data", d) } } } }
                }
            }
        }
        repeat(attempts) { attempt ->
            val r = call(token, "sendMessage", body)
            if (r.isSuccess) { ok(); return r.getOrNull()?.jsonObject?.get("message_id")?.jsonPrimitive?.longOrNull }
            val why = r.exceptionOrNull()?.message.orEmpty()
            val retryAfter = Regex("retry_after=(\\d+)").find(why)?.groupValues?.get(1)?.toLongOrNull()
            when {
                retryAfter != null -> {
                    fail("Telegram limite les envois : pause de ${retryAfter}s hors appels", pauseMs = retryAfter * 1000)
                    if (attempt < attempts - 1) Thread.sleep((retryAfter * 1000).coerceAtMost(15_000))
                }
                why.startsWith("fatal:") -> { fail(why.removePrefix("fatal:")); return null }
                else -> {
                    fail(why)
                    if (attempt < attempts - 1) Thread.sleep(3000L * (attempt + 1))
                }
            }
        }
        return null
    }

    /** Appel à l'API Bot. Échec : message lisible ; « fatal: » = inutile de réessayer ; « retry_after=N » = limite. */
    private fun call(token: String, method: String, body: JsonObject?, poll: Boolean = false): Result<JsonElement> {
        val req = Request.Builder().url("$API/bot${token.trim()}/$method")
            .post((body ?: JsonObject(emptyMap())).toString().toRequestBody(JSON)).build()
        return try {
            val c = (if (poll) client else sendClient).newCall(req)
            if (poll) pollCall = c
            c.execute().use { resp ->
                val o = runCatching { json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject }.getOrNull()
                if (o?.get("ok")?.jsonPrimitive?.booleanOrNull == true) return Result.success(o["result"]!!)
                val desc = o?.get("description")?.jsonPrimitive?.contentOrNull ?: "erreur ${resp.code}"
                val retry = o?.get("parameters")?.jsonObject?.get("retry_after")?.jsonPrimitive?.intOrNull
                Result.failure(IOException(when {
                    retry != null -> "retry_after=$retry"
                    resp.code == 401 || resp.code == 404 -> "fatal:jeton du bot refusé par Telegram (recréez-le avec @BotFather)"
                    resp.code == 403 -> "fatal:le bot est bloqué ou n'a jamais été démarré : ouvrez-le dans Telegram et touchez « Démarrer »"
                    resp.code == 409 -> "fatal:ce bot est déjà utilisé ailleurs (autre téléphone ou webhook) : un bot par téléphone"
                    resp.code == 400 && "chat not found" in desc -> "fatal:conversation introuvable : refaites l'association"
                    else -> "Telegram : $desc"
                }))
            }
        } catch (e: IOException) {
            Result.failure(IOException("pas d'Internet ou Telegram injoignable (${e.javaClass.simpleName})"))
        } catch (e: IllegalArgumentException) {
            Result.failure(IOException("fatal:jeton invalide"))
        }
    }

    private fun ok() {
        val today = System.currentTimeMillis() / 86_400_000
        val same = today == day
        day = today
        _status.update { it.copy(lastOk = System.currentTimeMillis(), lastError = null, sentToday = if (same) it.sentToday + 1 else 1) }
    }

    private fun fail(why: String, pauseMs: Long = 0) {
        Journal.w("telegram", why)
        _status.update { it.copy(lastError = why, pausedUntil = if (pauseMs > 0) System.currentTimeMillis() + pauseMs else it.pausedUntil) }
    }
}
