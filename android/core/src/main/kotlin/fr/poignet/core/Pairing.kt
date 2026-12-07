package fr.poignet.core

/**
 * Format du QR code affiché par la montre :
 *   pgn1.<base64url(secret 32 o)>.<base64url(nom de la montre UTF-8)>
 * Code manuel (si la caméra est indisponible) : 52 caractères base32 + 4 de contrôle,
 * groupés par 4, ex. "ABCD-EFGH-...".
 */
data class PairingPayload(val master: ByteArray, val watchName: String) {
    fun toQr(): String = "pgn1." + B64.encode(master) + "." + B64.encode(watchName.toByteArray(Charsets.UTF_8))

    fun toManualCode(): String {
        val body = Base32.encode(master) // 52 car.
        val check = Base32.encode(sha256(master).copyOfRange(0, 3)).take(4)
        return (body + check).chunked(4).joinToString("-")
    }

    override fun equals(other: Any?) = other is PairingPayload && other.master.contentEquals(master) && other.watchName == watchName
    override fun hashCode() = master.contentHashCode() * 31 + watchName.hashCode()

    companion object {
        fun parse(text: String): PairingPayload? {
            val t = text.trim()
            if (t.startsWith("pgn1.")) {
                val parts = t.split('.')
                if (parts.size < 2) return null
                val key = runCatching { B64.decode(parts[1]) }.getOrNull() ?: return null
                if (key.size != 32) return null
                val name = parts.getOrNull(2)?.let { runCatching { String(B64.decode(it), Charsets.UTF_8) }.getOrNull() }
                return PairingPayload(key, name?.takeIf { it.isNotBlank() } ?: "Apple Watch")
            }
            // Chiffres absents de l'alphabet Base32, souvent tapés à la place de lettres : 0→O, 1→I, 8→B.
            val compact = t.uppercase().filter { it.isLetterOrDigit() }
                .map { when (it) { '0' -> 'O'; '1' -> 'I'; '8' -> 'B'; else -> it } }.joinToString("")
            if (compact.length == 56) {
                val key = Base32.decode(compact.substring(0, 52)) ?: return null
                if (key.size != 32) return null
                val check = Base32.encode(sha256(key).copyOfRange(0, 3)).take(4)
                if (check != compact.substring(52)) return null
                return PairingPayload(key, "Apple Watch")
            }
            return null
        }
    }
}

/** Base32 RFC 4648 sans remplissage. */
object Base32 {
    private const val ALPHA = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun encode(data: ByteArray): String {
        val sb = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in data) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                sb.append(ALPHA[(buffer shr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) sb.append(ALPHA[(buffer shl (5 - bits)) and 31])
        return sb.toString()
    }

    fun decode(s: String): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (ch in s) {
            val v = ALPHA.indexOf(ch)
            if (v < 0) return null
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                out.write((buffer shr (bits - 8)) and 0xff)
                bits -= 8
            }
        }
        return out.toByteArray()
    }
}
