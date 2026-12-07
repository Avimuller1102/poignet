package fr.poignet.core

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Serveur HTTP/1.1 minimal pour la liaison Wi-Fi locale (la montre utilise URLSession,
 * seul accès réseau autorisé aux apps watchOS hors session audio).
 * Volontairement restreint : POST uniquement, corps binaire borné, pas de keep-alive.
 * La sécurité ne repose pas sur HTTP : chaque corps est une enveloppe chiffrée et authentifiée.
 */
object MiniHttp {
    const val MAX_BODY = 256 * 1024
    const val MAX_HEADER = 8 * 1024

    data class HttpRequest(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray)

    class HttpError(val code: Int, msg: String) : Exception(msg)

    fun readRequest(input: InputStream): HttpRequest {
        val head = ByteArrayOutputStream()
        var matched = 0
        val term = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (matched < 4) {
            val b = input.read()
            if (b < 0) throw HttpError(400, "fin de flux")
            head.write(b)
            matched = if (b.toByte() == term[matched]) matched + 1 else if (b.toByte() == term[0]) 1 else 0
            if (head.size() > MAX_HEADER) throw HttpError(431, "en-têtes trop longs")
        }
        val lines = head.toString(Charsets.ISO_8859_1).split("\r\n").filter { it.isNotEmpty() }
        val parts = lines.firstOrNull()?.split(" ") ?: throw HttpError(400, "requête vide")
        if (parts.size < 3 || !parts[2].startsWith("HTTP/1.")) throw HttpError(400, "ligne de requête invalide")
        val headers = lines.drop(1).mapNotNull { l ->
            val i = l.indexOf(':')
            if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim()
        }.toMap()
        if (headers["transfer-encoding"]?.contains("chunked", true) == true) throw HttpError(411, "chunked non supporté")
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        if (len < 0 || len > MAX_BODY) throw HttpError(413, "corps trop volumineux")
        val body = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(body, off, len - off)
            if (n < 0) throw HttpError(400, "corps tronqué")
            off += n
        }
        return HttpRequest(parts[0].uppercase(), parts[1], headers, body)
    }

    fun writeResponse(out: OutputStream, code: Int, body: ByteArray = ByteArray(0), contentType: String = "application/octet-stream") {
        val reason = when (code) {
            200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 404 -> "Not Found"
            405 -> "Method Not Allowed"; 411 -> "Length Required"; 413 -> "Payload Too Large"; 431 -> "Request Header Fields Too Large"
            else -> "Error"
        }
        val head = "HTTP/1.1 $code $reason\r\nContent-Type: $contentType\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        out.flush()
    }
}
