package fr.poignet.app.relay

import fr.poignet.app.data.Journal
import fr.poignet.app.data.Store
import fr.poignet.core.CallEvent
import fr.poignet.core.Msg
import fr.poignet.core.RelayFormat
import fr.poignet.core.TelegramFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.ConcurrentHashMap
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Envoi des notifications et appels à un bot Telegram personnel (API Bot, gratuite) : l'app Telegram
 * autonome de l'Apple Watch les affiche sans iPhone (voir [TelegramFormat]).
 */
object TelegramRelay {
    data class Status(val lastOk: Long = 0, val lastError: String? = null, val sentToday: Int = 0, val pausedUntil: Long = 0)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    private const val API = "https://api.telegram.org"
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "poignet-telegram").apply { isDaemon = true } }
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS) // > attente longue (25 s)
        .retryOnConnectionFailure(true).build()
    private val json = Json { ignoreUnknownKeys = true }
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private var day = 0L

    fun ready(store: Store): Boolean {
        val p = store.telegram.value
        return p.enabled && p.chatId != 0L && TelegramFormat.isValidToken(store.telegramToken.orEmpty())
    }

    // ───────────── appels : décrocher / refuser depuis la montre ─────────────

    /** Exécute une commande d'appel venue de la montre (branché par LinkService sur le contrôleur d'appels). */
    @Volatile var onCommand: ((TelegramFormat.Command, CallEvent) -> Boolean)? = null

    @Volatile private var ringing: CallEvent? = null
    /** Dernier appel manqué : une réponse écrite part en SMS pendant [MISSED_WINDOW_MS]. */
    @Volatile private var missed: Pair<CallEvent, Long>? = null
    /** Appel -> message Telegram affiché (pour retirer les boutons quand l'appel se termine). */
    private val callMessages = ConcurrentHashMap<String, Long>()
    private val poller = Executors.newSingleThreadExecutor { r -> Thread(r, "poignet-telegram-ecoute").apply { isDaemon = true } }
    @Volatile private var polling = false
    private var offset = 0L
    private const val MISSED_WINDOW_MS = 10 * 60_000L

    fun offer(store: Store, msg: Msg, watchAppConnected: Boolean) {
        if (!ready(store)) return
        val p = store.telegram.value
        if (msg is CallEvent && p.calls) trackCall(store, msg)
        if (watchAppConnected && p.skipWhenWatchAppConnected) return
        val out = TelegramFormat.from(msg, RelayFormat.Prefs(p.notifications, p.calls, p.discreet), store.calls.value.quickReplies) ?: return
        val urgent = out.text.startsWith("📞")
        if (!urgent && System.currentTimeMillis() < _status.value.pausedUntil) return
        val token = store.telegramToken!!.trim()
        exec.execute {
            val id = send(token, p.chatId, out, attempts = if (urgent) 3 else 1)
            val cid = out.cid
            if (id != null && cid != null && out.buttons.isNotEmpty()) callMessages[cid] = id
        }
    }

    private fun trackCall(store: Store, c: CallEvent) {
        when (c.state) {
            "ringing" -> { ringing = c; missed = null; listen(store) }
            "missed" -> { ringing = null; missed = c to System.currentTimeMillis(); closeButtons(store, c.cid, "Appel manqué"); listen(store) }
            "active" -> { if (ringing?.cid == c.cid) ringing = null; closeButtons(store, c.cid, "Appel décroché") }
            "ended" -> { if (ringing?.cid == c.cid) ringing = null; closeButtons(store, c.cid, "Appel terminé") }
        }
    }

    /** Retire les boutons du message d'appel (ils ne servent plus) et note ce qui s'est passé. */
    private fun closeButtons(store: Store, cid: String, note: String) {
        val mid = callMessages.remove(cid) ?: return
        val token = store.telegramToken?.trim() ?: return
        val chat = store.telegram.value.chatId
        exec.execute {
            call(token, "editMessageReplyMarkup", buildJsonObject {
                put("chat_id", chat); put("message_id", mid); putJsonObject("reply_markup") { putJsonArray("inline_keyboard") {} }
            })
            Journal.d("telegram", "appel $note : boutons retirés")
        }
    }

    /**
     * Écoute la conversation du bot pendant qu'un appel sonne (et 10 min après un appel manqué) : boutons
     * touchés sur la montre et réponses écrites. Interrogation longue (« long polling ») : une seule requête
     * en attente, réveillée par Telegram dès que vous touchez un bouton.
     */
    private fun listen(store: Store) {
        if (polling) return
        polling = true
        poller.execute {
            try {
                // Ignore ce qui précède l'appel : on part de la dernière mise à jour connue.
                if (offset == 0L) call(store.telegramToken.orEmpty(), "getUpdates", buildJsonObject { put("offset", -1); put("timeout", 0) })
                    .getOrNull()?.jsonArray?.lastOrNull()?.jsonObject?.get("update_id")?.jsonPrimitive?.longOrNull?.let { offset = it + 1 }
                val since = System.currentTimeMillis() / 1000 - 5
                while (store.telegram.value.enabled && (ringing != null || missed?.let { System.currentTimeMillis() - it.second < MISSED_WINDOW_MS } == true)) {
                    val r = call(store.telegramToken.orEmpty(), "getUpdates", buildJsonObject {
                        put("offset", offset); put("timeout", 25)
                        putJsonArray("allowed_updates") { add(kotlinx.serialization.json.JsonPrimitive("message")); add(kotlinx.serialization.json.JsonPrimitive("callback_query")) }
                    })
                    val updates = r.getOrNull()?.jsonArray
                    if (updates == null) { Thread.sleep(3000); continue }
                    for (u in updates) {
                        val o = u.jsonObject
                        o["update_id"]?.jsonPrimitive?.longOrNull?.let { offset = maxOf(offset, it + 1) }
                        handleUpdate(store, o, since)
                    }
                }
            } catch (e: InterruptedException) {
                // arrêt
            } finally {
                polling = false
            }
        }
    }

    private fun handleUpdate(store: Store, u: JsonObject, since: Long) {
        val chat = store.telegram.value.chatId
        val quick = store.calls.value.quickReplies
        val token = store.telegramToken.orEmpty()
        u["callback_query"]?.jsonObject?.let { cb ->
            val from = cb["from"]?.jsonObject?.get("id")?.jsonPrimitive?.longOrNull
            val qid = cb["id"]?.jsonPrimitive?.contentOrNull ?: return
            if (from != chat) return // seul le propriétaire du bot peut commander les appels
            val parsed = TelegramFormat.parseCallback(cb["data"]?.jsonPrimitive?.contentOrNull.orEmpty(), quick)
            val target = ringing?.takeIf { parsed != null && (parsed.cid == "*" || parsed.cid == it.cid) }
            val cmd = parsed?.cmd
            val reply = when {
                cmd == null -> "Commande inconnue"
                target == null -> "L'appel est déjà terminé"
                run(cmd, target) -> label(cmd)
                else -> "Impossible : vérifiez les autorisations Téléphone de Poignet"
            }
            call(token, "answerCallbackQuery", buildJsonObject { put("callback_query_id", qid); put("text", reply) })
            return
        }
        val m = u["message"]?.jsonObject ?: return
        if (m["chat"]?.jsonObject?.get("id")?.jsonPrimitive?.longOrNull != chat) return
        if ((m["date"]?.jsonPrimitive?.longOrNull ?: 0) < since) return
        val cmd = TelegramFormat.parseReply(m["text"]?.jsonPrimitive?.contentOrNull) ?: return
        val target = ringing ?: missed?.first?.takeIf { cmd is TelegramFormat.Command.Sms } ?: return
        val ok = run(cmd, target)
        send(token, chat, TelegramFormat.Out(if (ok) "✔️ ${label(cmd)}" else "⚠️ Impossible : vérifiez les autorisations Téléphone et SMS de Poignet", silent = true), attempts = 1)
        if (ok && cmd is TelegramFormat.Command.Sms && ringing == null) missed = null
    }

    private fun run(cmd: TelegramFormat.Command, c: CallEvent): Boolean {
        val ok = onCommand?.invoke(cmd, c) ?: false
        Journal.i("telegram", "commande d'appel depuis la montre : ${label(cmd)} (${if (ok) "ok" else "échec"})")
        return ok
    }

    private fun label(cmd: TelegramFormat.Command) = when (cmd) {
        TelegramFormat.Command.Accept -> "Décroché sur le téléphone"
        TelegramFormat.Command.Reject -> "Appel refusé"
        TelegramFormat.Command.Silence -> "Sonnerie coupée"
        is TelegramFormat.Command.Sms -> "SMS envoyé : ${cmd.text.take(60)}"
    }

    fun test(store: Store) {
        val p = store.telegram.value
        val token = store.telegramToken?.trim() ?: return
        if (p.chatId == 0L) return
        exec.execute { send(token, p.chatId, TelegramFormat.Out("Poignet\nTest réussi ✅ Si vous lisez ceci sur la montre, le relais Telegram fonctionne."), attempts = 1) }
    }

    sealed interface Setup {
        data class Ok(val name: String, val username: String) : Setup
        data class Linked(val chatId: Long, val who: String) : Setup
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

    /** Trouve la conversation privée ouverte par « Démarrer » dans le bot (getUpdates). */
    suspend fun link(token: String): Setup = withContext(Dispatchers.IO) {
        call(token, "getUpdates", buildJsonObject { put("timeout", 0); put("limit", 100) }).fold({ r ->
            val chats = r.jsonArray.mapNotNull { u ->
                val m = (u.jsonObject["message"] ?: u.jsonObject["edited_message"])?.jsonObject ?: return@mapNotNull null
                val chat = m["chat"]?.jsonObject ?: return@mapNotNull null
                if (chat["type"]?.jsonPrimitive?.contentOrNull != "private") return@mapNotNull null
                val id = chat["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                id to (chat["first_name"]?.jsonPrimitive?.contentOrNull ?: chat["username"]?.jsonPrimitive?.contentOrNull ?: "vous")
            }
            chats.lastOrNull()?.let { Setup.Linked(it.first, it.second) }
                ?: Setup.Error("Aucun message reçu par le bot. Ouvrez-le dans Telegram, touchez « Démarrer », puis réessayez.")
        }, { Setup.Error(readable(it)) })
    }

    private fun readable(t: Throwable) = t.message.orEmpty().removePrefix("fatal:").let {
        if (it.startsWith("retry_after=")) "Telegram limite les envois : réessayez dans ${it.removePrefix("retry_after=")} s." else it
    }

    /** Envoie le message ; renvoie son identifiant Telegram (null en cas d'échec). */
    private fun send(token: String, chatId: Long, out: TelegramFormat.Out, attempts: Int): Long? {
        val body = buildJsonObject {
            put("chat_id", chatId)
            put("text", out.text)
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
    private fun call(token: String, method: String, body: JsonObject?): Result<kotlinx.serialization.json.JsonElement> {
        val req = Request.Builder().url("$API/bot${token.trim()}/$method")
            .post((body ?: JsonObject(emptyMap())).toString().toRequestBody(JSON)).build()
        return try {
            client.newCall(req).execute().use { resp ->
                val o = runCatching { json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject }.getOrNull()
                if (o?.get("ok")?.jsonPrimitive?.booleanOrNull == true) return Result.success(o["result"]!!)
                val desc = o?.get("description")?.jsonPrimitive?.contentOrNull ?: "erreur ${resp.code}"
                val retry = o?.get("parameters")?.jsonObject?.get("retry_after")?.jsonPrimitive?.intOrNull
                Result.failure(IOException(when {
                    retry != null -> "retry_after=$retry"
                    resp.code == 401 || resp.code == 404 -> "fatal:jeton du bot refusé par Telegram (recréez-le avec @BotFather)"
                    resp.code == 403 -> "fatal:le bot est bloqué ou n'a jamais été démarré : ouvrez-le dans Telegram et touchez « Démarrer »"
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
        val count = if (today == day) _status.value.sentToday + 1 else 1
        day = today
        _status.value = _status.value.copy(lastOk = System.currentTimeMillis(), lastError = null, sentToday = count)
    }

    private fun fail(why: String, pauseMs: Long = 0) {
        Journal.w("telegram", why)
        _status.value = _status.value.copy(
            lastError = why,
            pausedUntil = if (pauseMs > 0) System.currentTimeMillis() + pauseMs else _status.value.pausedUntil,
        )
    }
}
