package fr.poignet.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoTest {
    private val master = ByteArray(32) { it.toByte() }
    private val keys = PairKeys(master)

    @Test
    fun hkdfMatchesRfc5869Case1() {
        // RFC 5869, cas de test A.1
        val ikm = "0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b".hexToBytes()
        val salt = "000102030405060708090a0b0c".hexToBytes()
        val info = "f0f1f2f3f4f5f6f7f8f9".hexToBytes()
        val okm = Hkdf.expand(Hkdf.extract(salt, ikm), info, 42)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", okm.toHex())
    }

    @Test
    fun directionKeysDiffer() {
        assertFalse(keys.phoneToWatch.contentEquals(keys.watchToPhone))
        assertEquals(6, keys.verificationCode.length)
    }

    @Test
    fun sealOpenRoundTrip() {
        val pt = "bonjour ⌚".toByteArray()
        val env = Envelope.seal(keys, Direction.PHONE_TO_WATCH, 42, pt)
        val o = Envelope.open(keys, Direction.PHONE_TO_WATCH, env)
        assertNotNull(o)
        assertEquals(42L, o!!.seq)
        assertArrayEquals(pt, o.plaintext)
    }

    @Test
    fun rejectsWrongDirectionTamperAndWrongKey() {
        val env = Envelope.seal(keys, Direction.PHONE_TO_WATCH, 7, byteArrayOf(1, 2, 3))
        assertNull("sens inverse", Envelope.open(keys, Direction.WATCH_TO_PHONE, env))
        // Réécrire l'octet de sens ne suffit pas : clé différente + AAD.
        val forged = env.copyOf().also { it[1] = Direction.WATCH_TO_PHONE.code }
        assertNull(Envelope.open(keys, Direction.WATCH_TO_PHONE, forged))
        val seqTamper = env.copyOf().also { it[9] = (it[9] + 1).toByte() }
        assertNull("séquence altérée", Envelope.open(keys, Direction.PHONE_TO_WATCH, seqTamper))
        val bodyTamper = env.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertNull(Envelope.open(keys, Direction.PHONE_TO_WATCH, bodyTamper))
        val other = PairKeys(ByteArray(32) { 9 })
        assertNull(Envelope.open(other, Direction.PHONE_TO_WATCH, env))
        assertNull(Envelope.open(keys, Direction.PHONE_TO_WATCH, ByteArray(10)))
    }

    @Test
    fun replayGuard() {
        val g = ReplayGuard(maxAgeMs = 1000)
        assertTrue(g.accept(5_000_000))
        assertFalse(g.accept(5_000_000))
        assertTrue(g.accept(4_500_000)) // retard < 1 s : accepté (push en retard)
        assertFalse(g.accept(3_000_000)) // > 1 s plus ancien que le plus récent
        assertFalse(g.accept(0))
    }

    @Test
    fun seqIsMonotonicEvenIfClockGoesBack() {
        var now = 1000L
        val s = SeqGenerator({ now })
        val a = s.next()
        now = 500
        val b = s.next()
        assertTrue(b > a)
    }

    @Test
    fun pairingQrAndManualCode() {
        val p = PairingPayload(master, "Montre d'Élise")
        assertEquals(p, PairingPayload.parse(p.toQr()))
        val code = p.toManualCode()
        assertEquals(56 + 13, code.length)
        val parsed = PairingPayload.parse(code.lowercase())
        assertNotNull(parsed)
        assertArrayEquals(master, parsed!!.master)
        // Une faute de frappe est détectée par la somme de contrôle.
        val typo = (if (code[0] == 'A') "B" else "A") + code.substring(1)
        assertNull(PairingPayload.parse(typo))
        assertNull(PairingPayload.parse("pgn1.AAAA"))
        assertNull(PairingPayload.parse("n'importe quoi"))
    }

    @Test
    fun base32RoundTrip() {
        for (n in 0..40) {
            val b = ByteArray(n) { (it * 37 + 11).toByte() }
            assertArrayEquals(b, Base32.decode(Base32.encode(b)))
        }
    }
}
