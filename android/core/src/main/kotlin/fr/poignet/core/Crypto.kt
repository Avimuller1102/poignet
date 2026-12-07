package fr.poignet.core

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Encodage base64url sans remplissage (RFC 4648 §5), identique côté Swift. */
object B64 {
    private val enc = java.util.Base64.getUrlEncoder().withoutPadding()
    private val dec = java.util.Base64.getUrlDecoder()
    fun encode(b: ByteArray): String = enc.encodeToString(b)
    fun decode(s: String): ByteArray = dec.decode(s.trim().trimEnd('='))
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0) { "hex impair" }
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)

/** HKDF-SHA256 (RFC 5869). */
object Hkdf {
    fun extract(salt: ByteArray, ikm: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256"))
        return mac.doFinal(ikm)
    }

    fun expand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..255 * 32)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArray(length)
        var t = ByteArray(0)
        var pos = 0
        var counter = 1
        while (pos < length) {
            mac.reset()
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val n = minOf(t.size, length - pos)
            System.arraycopy(t, 0, out, pos, n)
            pos += n
            counter++
        }
        return out
    }

    fun derive(ikm: ByteArray, salt: ByteArray, info: String, length: Int): ByteArray =
        expand(extract(salt, ikm), info.toByteArray(Charsets.US_ASCII), length)
}

/** Sens d'un message. Chaque sens a sa propre clé : un message ne peut pas être "renvoyé" à son émetteur. */
enum class Direction(val code: Byte) {
    PHONE_TO_WATCH(0x01), WATCH_TO_PHONE(0x02);

    companion object {
        fun of(b: Byte) = entries.firstOrNull { it.code == b }
    }
}

/**
 * Clés dérivées du secret maître de 32 octets échangé par QR code lors du jumelage.
 * Le secret maître ne quitte jamais la montre et le téléphone.
 */
class PairKeys(master: ByteArray) {
    init {
        require(master.size == 32) { "le secret maître doit faire 32 octets" }
    }

    val phoneToWatch: ByteArray = Hkdf.derive(master, SALT, "pgn/p2w", 32)
    val watchToPhone: ByteArray = Hkdf.derive(master, SALT, "pgn/w2p", 32)
    /** Identifiant public de la paire (journalisation, nommage), 8 octets. */
    val pairId: String = B64.encode(Hkdf.derive(master, SALT, "pgn/id", 8))
    /** Code de vérification à 6 chiffres affiché des deux côtés après jumelage. */
    val verificationCode: String = run {
        val b = Hkdf.derive(master, SALT, "pgn/sas", 4)
        val v = ((b[0].toLong() and 0xff) shl 24) or ((b[1].toLong() and 0xff) shl 16) or
            ((b[2].toLong() and 0xff) shl 8) or (b[3].toLong() and 0xff)
        "%06d".format(v % 1_000_000)
    }

    fun keyFor(d: Direction) = if (d == Direction.PHONE_TO_WATCH) phoneToWatch else watchToPhone

    companion object {
        val SALT: ByteArray = "poignet-v1".toByteArray(Charsets.US_ASCII)
    }
}

/**
 * Enveloppe chiffrée (AES-256-GCM) :
 *  [0]      version = 0x01
 *  [1]      sens (0x01 téléphone->montre, 0x02 montre->téléphone)
 *  [2..9]   numéro de séquence u64 big-endian
 *  [10..21] nonce aléatoire 12 octets
 *  [22..]   texte chiffré || tag 16 octets
 * Données authentifiées (AAD) = octets [0..9] : version, sens et séquence ne peuvent être altérés.
 */
object Envelope {
    const val VERSION: Byte = 0x01
    const val HEADER = 10
    const val NONCE = 12
    const val TAG = 16
    const val OVERHEAD = HEADER + NONCE + TAG

    data class Opened(val direction: Direction, val seq: Long, val plaintext: ByteArray)

    private val rng = SecureRandom()

    fun seal(keys: PairKeys, dir: Direction, seq: Long, plaintext: ByteArray, nonce: ByteArray? = null): ByteArray {
        val n = nonce ?: ByteArray(NONCE).also { rng.nextBytes(it) }
        require(n.size == NONCE)
        val header = ByteBuffer.allocate(HEADER).put(VERSION).put(dir.code).putLong(seq).array()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys.keyFor(dir), "AES"), GCMParameterSpec(TAG * 8, n))
        c.updateAAD(header)
        val ct = c.doFinal(plaintext)
        return header + n + ct
    }

    /** Retourne null si l'enveloppe est invalide, altérée ou chiffrée avec une autre clé. */
    fun open(keys: PairKeys, expected: Direction, data: ByteArray): Opened? {
        if (data.size < OVERHEAD) return null
        if (data[0] != VERSION) return null
        val dir = Direction.of(data[1]) ?: return null
        if (dir != expected) return null
        val seq = ByteBuffer.wrap(data, 2, 8).long
        val header = data.copyOfRange(0, HEADER)
        val nonce = data.copyOfRange(HEADER, HEADER + NONCE)
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(keys.keyFor(dir), "AES"), GCMParameterSpec(TAG * 8, nonce))
            c.updateAAD(header)
            Opened(dir, seq, c.doFinal(data, HEADER + NONCE, data.size - HEADER - NONCE))
        } catch (_: AEADBadTagException) {
            null
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Générateur de séquence monotone : seq = millisecondes * 1000 + compteur.
 * Reste croissant même si l'horloge recule, et encode l'heure d'émission.
 */
class SeqGenerator(private val clock: () -> Long = System::currentTimeMillis, initial: Long = 0) {
    private var last = initial
    @Synchronized
    fun bump(min: Long) {
        if (min > last) last = min
    }

    @Synchronized
    fun next(): Long {
        val candidate = clock() * 1000
        last = if (candidate > last) candidate else last + 1
        return last
    }
    val current: Long @Synchronized get() = last
}

/**
 * Protection anti-rejeu : refuse une séquence déjà vue, ou trop ancienne par rapport
 * à la plus haute reçue (fenêtre configurable, large pour tolérer les push APNs retardés).
 */
class ReplayGuard(private val maxAgeMs: Long = 48L * 3600 * 1000, private val memory: Int = 2048) {
    private val seen = LinkedHashSet<Long>()
    var highest: Long = 0
        private set

    @Synchronized
    fun accept(seq: Long): Boolean {
        if (seq <= 0) return false
        if (seen.contains(seq)) return false
        if (highest > 0 && seq < highest - maxAgeMs * 1000) return false
        seen.add(seq)
        if (seen.size > memory) seen.remove(seen.first())
        if (seq > highest) highest = seq
        return true
    }

    @Synchronized
    fun restore(highestSeen: Long) {
        if (highestSeen > highest) highest = highestSeen
    }
}
