package fr.poignet.app.link

import fr.poignet.app.data.Journal
import fr.poignet.app.data.Store
import fr.poignet.core.ApnsConfig
import fr.poignet.core.ApnsJwt
import fr.poignet.core.ApnsPayloads
import fr.poignet.core.ApnsRequest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Envoi direct HTTP/2 vers APNs, sans serveur tiers. Nécessite un compte Apple Developer payant
 * (clé .p8) : c'est la seule voie pour réveiller l'app montre en arrière-plan.
 */
class ApnsSender(private val store: Store) {
    data class Result(val ok: Boolean, val status: Int, val reason: String)

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .pingInterval(60, TimeUnit.SECONDS) // garde la connexion HTTP/2 ouverte à moindre coût
        .build()
    private var jwt: Pair<String, Long>? = null
    @Volatile var lastResult: Result? = null
        private set

    fun config(): ApnsConfig? {
        val a = store.apns.value
        val p8 = store.apnsP8 ?: return null
        val bundle = store.watch.value.bundleId.ifBlank { a.bundleId }.trim()
        return ApnsConfig(a.teamId.trim(), a.keyId.trim(), bundle, p8, store.watch.value.apnsEnv.let { env -> if (env.isBlank()) a.sandbox else env != "prod" })
            .takeIf { it.valid }
    }

    val isConfigured get() = config() != null && store.watch.value.apnsToken.isNotBlank()

    @Synchronized
    private fun token(cfg: ApnsConfig): String {
        val now = System.currentTimeMillis() / 1000
        jwt?.let { (t, at) -> if (now - at < 45 * 60) return t }
        val t = ApnsJwt.build(cfg.teamId, cfg.keyId, ApnsJwt.parseKey(cfg.p8Pem), now)
        jwt = t to now
        return t
    }

    fun send(req: ApnsRequest): Result {
        val cfg = config() ?: return Result(false, 0, "APNs non configuré").also { lastResult = it }
        val deviceToken = store.watch.value.apnsToken
        if (deviceToken.isBlank()) return Result(false, 0, "jeton de la montre inconnu").also { lastResult = it }
        repeat(2) { attempt ->
            val r = try {
                val http = Request.Builder()
                    .url("https://${cfg.host}/3/device/$deviceToken")
                    .post(req.payload.toRequestBody("application/json".toMediaType()))
                    .header("authorization", "bearer ${token(cfg)}")
                    .header("apns-topic", cfg.bundleId)
                    .header("apns-push-type", req.pushType)
                    .header("apns-priority", req.priority.toString())
                    .header("apns-expiration", req.expirationSec.toString())
                    .apply { req.collapseId?.let { header("apns-collapse-id", it) } }
                    .build()
                client.newCall(http).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    val reason = Regex("\"reason\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1) ?: ""
                    Result(resp.isSuccessful, resp.code, reason)
                }
            } catch (e: Exception) {
                Result(false, 0, "${e.javaClass.simpleName}: ${e.message ?: ""}")
            }
            if (!r.ok && r.status == 403 && r.reason.contains("ProviderToken") && attempt == 0) {
                synchronized(this) { jwt = null }
                return@repeat
            }
            lastResult = r
            if (r.status == 410) {
                // L'app montre a été désinstallée ou réinstallée : jeton périmé. La montre en renverra un à sa prochaine ouverture.
                store.updateWatch { it.copy(apnsToken = "") }
            }
            if (r.ok) Journal.d("apns", "push ${req.pushType} envoyé")
            else Journal.w("apns", "échec push ${r.status} : ${ApnsPayloads.humanReason(r.reason)}")
            return r
        }
        return Result(false, 403, "jeton fournisseur refusé deux fois").also { lastResult = it }
    }
}
