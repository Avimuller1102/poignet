package fr.poignet.app.relay

import fr.poignet.app.data.Journal
import fr.poignet.app.data.Store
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
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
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
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true).build()
    private val json = Json { ignoreUnknownKeys = true }
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private var day = 0L

    fun ready(store: Store): Boolean {
        val p = store.telegram.value
        return p.enabled && p.chatId != 0L && TelegramFormat.isValidToken(store.telegramToken.orEmpty())
    }

    fun offer(store: Store, msg: Msg, watchAppConnected: Boolean) {
        if (!ready(store)) return
        val p = store.telegram.value
        if (watchAppConnected && p.skipWhenWatchAppConnected) return
        val out = TelegramFormat.from(msg, RelayFormat.Prefs(p.notifications, p.calls, p.discreet)) ?: return
        val urgent = out.text.startsWith("📞")
        if (!urgent && System.currentTimeMillis() < _status.value.pausedUntil) return
        val token = store.telegramToken!!.trim()
        exec.execute { send(token, p.chatId, out, attempts = if (urgent) 3 else 1) }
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

    private fun send(token: String, chatId: Long, out: TelegramFormat.Out, attempts: Int) {
        val body = buildJsonObject {
            put("chat_id", chatId)
            put("text", out.text)
            put("disable_notification", out.silent)
            putJsonObject("link_preview_options") { put("is_disabled", true) }
        }
        repeat(attempts) { attempt ->
            val r = call(token, "sendMessage", body)
            if (r.isSuccess) return ok()
            val why = r.exceptionOrNull()?.message.orEmpty()
            val retryAfter = Regex("retry_after=(\\d+)").find(why)?.groupValues?.get(1)?.toLongOrNull()
            when {
                retryAfter != null -> {
                    fail("Telegram limite les envois : pause de ${retryAfter}s hors appels", pauseMs = retryAfter * 1000)
                    if (attempt < attempts - 1) Thread.sleep((retryAfter * 1000).coerceAtMost(15_000))
                }
                why.startsWith("fatal:") -> return fail(why.removePrefix("fatal:"))
                else -> {
                    fail(why)
                    if (attempt < attempts - 1) Thread.sleep(3000L * (attempt + 1))
                }
            }
        }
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
