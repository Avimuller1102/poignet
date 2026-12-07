package fr.poignet.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec

/**
 * Envoi direct vers APNs depuis le téléphone (sans serveur intermédiaire), authentification par jeton ES256.
 * La génération du JWT et la conversion DER -> JOSE s'inspirent de WatchBridge (MIT, © 2026 Spiros Raptis).
 *
 * Le contenu réel est TOUJOURS chiffré : Apple ne voit qu'un texte générique et une enveloppe opaque,
 * que l'extension NotificationService de la montre déchiffre avant affichage.
 */
data class ApnsConfig(
    val teamId: String,
    val keyId: String,
    val bundleId: String,
    val p8Pem: String,
    val sandbox: Boolean,
) {
    val host get() = if (sandbox) "api.sandbox.push.apple.com" else "api.push.apple.com"
    val valid get() = teamId.length == 10 && keyId.length == 10 && bundleId.isNotBlank() && p8Pem.contains("PRIVATE KEY")
}

object ApnsJwt {
    fun parseKey(pem: String): PrivateKey {
        val body = pem.lines().filter { it.isNotBlank() && !it.startsWith("-----") }.joinToString("").trim()
        val der = java.util.Base64.getDecoder().decode(body)
        return KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(der))
    }

    fun build(teamId: String, keyId: String, key: PrivateKey, issuedAtSec: Long): String {
        val header = B64.encode("""{"alg":"ES256","kid":"$keyId"}""".toByteArray())
        val claims = B64.encode("""{"iss":"$teamId","iat":$issuedAtSec}""".toByteArray())
        val input = "$header.$claims"
        val sig = Signature.getInstance("SHA256withECDSA").apply {
            initSign(key)
            update(input.toByteArray())
        }.sign()
        return "$input.${B64.encode(derToJose(sig))}"
    }

    /** DER SEQUENCE{INTEGER r, INTEGER s} -> r||s sur 64 octets (format JOSE). */
    fun derToJose(der: ByteArray): ByteArray {
        require(der.size >= 8 && der[0] == 0x30.toByte()) { "signature DER invalide" }
        var i = 1
        val seqLen = der[i].toInt() and 0xff
        i += if (seqLen and 0x80 != 0) 1 + (seqLen and 0x7f) else 1
        fun readInt(): ByteArray {
            require(der[i] == 0x02.toByte()) { "signature DER invalide" }
            val len = der[i + 1].toInt() and 0xff
            val v = der.copyOfRange(i + 2, i + 2 + len)
            i += 2 + len
            return v
        }
        val r = readInt()
        val s = readInt()
        val out = ByteArray(64)
        fun put(v: ByteArray, off: Int) {
            val t = if (v.size > 32) v.copyOfRange(v.size - 32, v.size) else v
            System.arraycopy(t, 0, out, off + 32 - t.size, t.size)
        }
        put(r, 0)
        put(s, 32)
        return out
    }
}

/** Requête APNs prête à envoyer (le transport HTTP/2 est fait par OkHttp dans l'app). */
data class ApnsRequest(
    val payload: String,
    val pushType: String,
    val priority: Int,
    val collapseId: String?,
    val expirationSec: Long,
)

object ApnsPayloads {
    /** APNs refuse au-delà de 4096 octets ; on garde de la marge pour le JSON. */
    const val MAX_ENVELOPE_B64 = 3000

    /**
     * @param envelope enveloppe chiffrée (téléphone->montre) contenant le message complet.
     * Le texte en clair visible par Apple est volontairement générique.
     */
    fun alert(envelope: ByteArray, msg: Msg, nowSec: Long): ApnsRequest? {
        val e = B64.encode(envelope)
        if (e.length > MAX_ENVELOPE_B64) return null
        val (category, level, thread, collapse) = when (msg) {
            is Notif -> Quad(if (msg.acts.any { it.input }) "REPLY" else if (msg.acts.isNotEmpty()) "ACTIONS" else "PLAIN",
                if (msg.silent) "passive" else "active", msg.pkg.hashCode().toString(16), msg.id)
            is CallEvent -> Quad(if (msg.canAnswer) "CALL" else "CALL_INFO", "time-sensitive", "calls", "call-${msg.cid}")
            else -> Quad("PLAIN", "active", "poignet", null)
        }
        val json = buildJsonObject {
            putJsonObject("aps") {
                putJsonObject("alert") {
                    put("title", "Poignet")
                    put("body", "Nouvelle notification")
                }
                put("mutable-content", 1)
                put("category", category)
                put("thread-id", thread)
                put("interruption-level", level)
                if (msg !is Notif || !msg.silent) put("sound", "default")
            }
            put("e", e)
        }
        val exp = if (msg is CallEvent) nowSec + 60 else nowSec + 24 * 3600
        return ApnsRequest(json.toString(), "alert", 10, collapse, exp)
    }

    /** Push silencieux (retrait d'une notification, rafraîchissement d'état). Limité par watchOS. */
    fun background(envelope: ByteArray, nowSec: Long): ApnsRequest? {
        val e = B64.encode(envelope)
        if (e.length > MAX_ENVELOPE_B64) return null
        val json: JsonObject = buildJsonObject {
            putJsonObject("aps") { put("content-available", 1) }
            put("e", e)
        }
        return ApnsRequest(json.toString(), "background", 5, null, nowSec + 3600)
    }

    private data class Quad(val a: String, val b: String, val c: String, val d: String?)

    fun humanReason(reason: String): String = when (reason) {
        "BadDeviceToken" -> "Jeton invalide (vérifiez Sandbox/Production)"
        "DeviceTokenNotForTopic" -> "Identifiant de bundle incorrect"
        "InvalidProviderToken" -> "Clé APNs invalide (Team ID, Key ID ou fichier .p8)"
        "TopicDisallowed" -> "Capacité Push absente de l'App ID"
        "Unregistered" -> "L'app montre a été désinstallée ou son jeton a changé"
        "TooManyProviderTokenUpdates" -> "Trop de renouvellements de jeton"
        "PayloadTooLarge" -> "Contenu trop volumineux"
        else -> reason
    }
}
