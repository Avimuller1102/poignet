package fr.poignet.core

import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Test
import java.io.File

/**
 * Produit protocol/test-vectors.json : vecteurs déterministes (nonce fixé) que la suite Swift
 * vérifie pour garantir l'interopérabilité Kotlin <-> Swift octet pour octet.
 */
class VectorsTest {
    @Test
    fun writeVectors() {
        val master = ByteArray(32) { (0xA0 + it).toByte() }
        val keys = PairKeys(master)
        val nonce = ByteArray(12) { (it + 1).toByte() }
        val msgs: List<Pair<Direction, Msg>> = listOf(
            Direction.PHONE_TO_WATCH to Notif("aaaabbbbccccdddd", "com.whatsapp", "WhatsApp", "Léa", "Salut 👋 ça va ?", 1700000000000, "msg", true, null, listOf(NotifAction(0, "Répondre", true, listOf("Oui")))),
            Direction.PHONE_TO_WATCH to CallEvent("c1", "ringing", "gsm", "Maman", "+33612345678", since = 1700000000000),
            Direction.PHONE_TO_WATCH to PhoneStatus(73, true, "vibrate"),
            Direction.WATCH_TO_PHONE to Hello(token = "00ff", env = "dev", model = "Watch6,1", os = "26.1", bat = 55, ver = "1.0", since = 1700000000000000),
            Direction.WATCH_TO_PHONE to CallCmd("accept", "c1"),
            Direction.WATCH_TO_PHONE to RunAction("aaaabbbbccccdddd", 0, "D'accord !"),
        )
        val out = buildJsonObject {
            put("master", master.toHex())
            put("p2w", keys.phoneToWatch.toHex())
            put("w2p", keys.watchToPhone.toHex())
            put("pairId", keys.pairId)
            put("sas", keys.verificationCode)
            put("qr", PairingPayload(master, "Montre test").toQr())
            put("manual", PairingPayload(master, "Montre test").toManualCode())
            put("notifIdForKey0|com.x|1|null|0", NotificationPolicy().idFor("0|com.x|1|null|0"))
            putJsonArray("envelopes") {
                msgs.forEachIndexed { i, (dir, m) ->
                    val pt = MsgCodec.encode(m)
                    val seq = 1700000000000000L + i
                    addJsonObject {
                        put("dir", dir.code.toInt())
                        put("seq", seq)
                        put("plaintext", String(pt, Charsets.UTF_8))
                        put("envelope", Envelope.seal(keys, dir, seq, pt, nonce).toHex())
                    }
                }
            }
            putJsonArray("chunks") {
                val data = ByteArray(300) { (it % 256).toByte() }
                addJsonObject {
                    put("data", data.toHex())
                    put("mtu", 100)
                    put("msgId", 9)
                    putJsonArray("chunks") { Chunker.split(data, 100, 9).forEach { add(kotlinx.serialization.json.JsonPrimitive(it.toHex())) } }
                }
            }
        }
        val path = System.getProperty("poignet.vectorsOut") ?: return
        File(path).apply { parentFile.mkdirs() }.writeText(kotlinx.serialization.json.Json { prettyPrint = true }.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), out) + "\n")
        println("Vecteurs écrits : $path")
    }
}
