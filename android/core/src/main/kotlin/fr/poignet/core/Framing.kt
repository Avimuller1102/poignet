package fr.poignet.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Fragmentation BLE.
 * Fragment = [drapeaux][id message][données]
 *  drapeaux bit0 = 1 : d'autres fragments suivent ; bit1 = 1 : premier fragment.
 *  id message : compteur 0..255, permet d'ignorer un message dont un fragment a été perdu.
 */
object Chunker {
    const val MORE: Int = 0x01
    const val FIRST: Int = 0x02
    const val HEADER = 2

    fun split(data: ByteArray, maxLen: Int, msgId: Int): List<ByteArray> {
        require(maxLen > HEADER) { "MTU trop petite" }
        val room = maxLen - HEADER
        val out = ArrayList<ByteArray>()
        var off = 0
        do {
            val n = minOf(room, data.size - off)
            val last = off + n >= data.size
            var flags = 0
            if (!last) flags = flags or MORE
            if (off == 0) flags = flags or FIRST
            val chunk = ByteArray(HEADER + n)
            chunk[0] = flags.toByte()
            chunk[1] = (msgId and 0xff).toByte()
            System.arraycopy(data, off, chunk, HEADER, n)
            out.add(chunk)
            off += n
        } while (off < data.size)
        return out
    }
}

/** Réassemblage tolérant : un fragment hors séquence réinitialise le tampon. */
class Reassembler(private val maxSize: Int = 512 * 1024) {
    private var buf = ByteArrayOutputStream()
    private var current = -1

    /** Retourne le message complet quand le dernier fragment arrive, sinon null. */
    fun push(chunk: ByteArray): ByteArray? {
        if (chunk.size < Chunker.HEADER) return null
        val flags = chunk[0].toInt()
        val id = chunk[1].toInt() and 0xff
        if (flags and Chunker.FIRST != 0) {
            buf = ByteArrayOutputStream()
            current = id
        } else if (id != current) {
            current = -1
            buf = ByteArrayOutputStream()
            return null
        }
        if (current < 0) return null
        buf.write(chunk, Chunker.HEADER, chunk.size - Chunker.HEADER)
        if (buf.size() > maxSize) {
            current = -1
            buf = ByteArrayOutputStream()
            return null
        }
        if (flags and Chunker.MORE == 0) {
            val out = buf.toByteArray()
            buf = ByteArrayOutputStream()
            current = -1
            return out
        }
        return null
    }
}

/** Lot d'enveloppes pour le transport HTTP local : suite de [u32 longueur][enveloppe]. */
object Batch {
    fun encode(items: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for (it in items) {
            out.write(ByteBuffer.allocate(4).putInt(it.size).array())
            out.write(it)
        }
        return out.toByteArray()
    }

    fun decode(data: ByteArray, maxItems: Int = 1000): List<ByteArray>? {
        val out = ArrayList<ByteArray>()
        var off = 0
        while (off < data.size) {
            if (data.size - off < 4 || out.size >= maxItems) return null
            val len = ByteBuffer.wrap(data, off, 4).int
            off += 4
            if (len < 0 || len > data.size - off) return null
            out.add(data.copyOfRange(off, off + len))
            off += len
        }
        return out
    }
}
