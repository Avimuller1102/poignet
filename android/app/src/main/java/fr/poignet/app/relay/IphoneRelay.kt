package fr.poignet.app.relay

import fr.poignet.app.data.Journal
import fr.poignet.app.data.Store
import fr.poignet.core.Msg
import fr.poignet.core.RelayFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Envoi des notifications et appels vers l'app « ntfy » de l'iPhone (voir [RelayFormat]).
 * Un seul fil d'envoi : l'ordre des alertes est conservé et le téléphone n'est jamais bloqué.
 */
object IphoneRelay {
    data class Status(
        val lastOk: Long = 0,
        val lastError: String? = null,
        val sentToday: Int = 0,
        /** Serveur saturé (HTTP 429) : seules les alertes urgentes (appels) partent jusqu'à cette heure. */
        val pausedUntil: Long = 0,
    )

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "poignet-relais").apply { isDaemon = true } }
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true).build()
    private val json = Json { encodeDefaults = true }
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private var day = 0L

    /**
     * Appelé pour chaque message destiné à la montre. [watchAppConnected] : l'app Poignet de la montre reçoit
     * déjà tout en direct (Bluetooth/Wi-Fi) ; on évite alors d'afficher deux fois la même alerte au poignet.
     */
    fun offer(store: Store, msg: Msg, watchAppConnected: Boolean) {
        val p = store.relay.value
        if (!p.enabled || !RelayFormat.isValidTopic(p.topic)) return
        if (watchAppConnected && p.skipWhenWatchAppConnected) return
        val m = RelayFormat.from(msg, p.topic, RelayFormat.Prefs(p.notifications, p.calls, p.discreet)) ?: return
        val urgent = m.priority >= 4
        if (!urgent && System.currentTimeMillis() < _status.value.pausedUntil) return
        val token = store.relayToken
        exec.execute { send(p.server, token, m, attempts = if (urgent) 3 else 1) }
    }

    /** Message d'essai depuis les réglages. */
    fun test(store: Store) {
        val p = store.relay.value
        if (!RelayFormat.isValidTopic(p.topic)) return
        val token = store.relayToken
        exec.execute {
            send(p.server, token, RelayFormat.NtfyMessage(p.topic, "Poignet", "Test réussi ✅ Si vous lisez ceci sur la montre, le relais iPhone fonctionne.", priority = 4), attempts = 1)
        }
    }

    private fun send(server: String, token: String?, m: RelayFormat.NtfyMessage, attempts: Int) {
        val base = server.trim().trimEnd('/').ifBlank { Store.DEFAULT_NTFY }
        val body = json.encodeToString(RelayFormat.NtfyMessage.serializer(), m).toRequestBody(JSON)
        val req = Request.Builder().url("$base/").post(body).apply {
            if (!token.isNullOrBlank()) header("Authorization", "Bearer $token")
        }.build()
        repeat(attempts) { attempt ->
            try {
                client.newCall(req).execute().use { r ->
                    when {
                        r.isSuccessful -> return ok()
                        r.code == 429 -> {
                            fail("serveur saturé (429) : pause de 10 min hors appels", pause = true)
                            return
                        }
                        r.code == 401 || r.code == 403 -> return fail("accès refusé (${r.code}) : vérifiez le jeton ou le nom du canal")
                        else -> fail("erreur serveur ${r.code}")
                    }
                }
            } catch (e: IOException) {
                fail("pas d'Internet ou serveur injoignable (${e.javaClass.simpleName})")
            } catch (e: IllegalArgumentException) {
                return fail("adresse du serveur invalide")
            }
            if (attempt < attempts - 1) Thread.sleep(3000L * (attempt + 1))
        }
    }

    private fun ok() {
        val today = System.currentTimeMillis() / 86_400_000
        val count = if (today == day) _status.value.sentToday + 1 else 1
        day = today
        _status.value = _status.value.copy(lastOk = System.currentTimeMillis(), lastError = null, sentToday = count)
    }

    private fun fail(why: String, pause: Boolean = false) {
        Journal.w("relais", why)
        _status.value = _status.value.copy(
            lastError = why,
            pausedUntil = if (pause) System.currentTimeMillis() + 10 * 60_000 else _status.value.pausedUntil,
        )
    }
}
