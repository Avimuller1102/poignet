package fr.poignet.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class ProtocolTest {
    private val keys = PairKeys(ByteArray(32) { (it * 3).toByte() })

    @Test
    fun downlinkSeqSurvivesRestartAndClockGoingBack() {
        var now = 2_000_000L
        val q1 = DownlinkQueue(clock = { now })
        val last = q1.enqueue(Ping())!!.seq
        now = 1_000_000L // l'horloge recule (correction réseau) puis le service redémarre
        val q2 = DownlinkQueue(clock = { now }, initialSeq = q1.lastSeq)
        assertTrue(q2.enqueue(Ping())!!.seq > last)
        q2.ensureSeqAbove(last + 10_000)
        assertTrue(q2.enqueue(Ping())!!.seq > last + 10_000)
    }

    @Test
    fun manualCodeToleratesConfusableCharacters() {
        val p = PairingPayload(ByteArray(32) { (it * 5).toByte() }, "Apple Watch")
        val typed = p.toManualCode().lowercase().replace('o', '0').replace('i', '1').replace('b', '8')
        assertEquals(p.master.toList(), PairingPayload.parse(typed)!!.master.toList())
    }

    @Test
    fun messagesRoundTripWithDiscriminator() {
        val msgs: List<Msg> = listOf(
            Notif("id1", "com.whatsapp", "WhatsApp", "Léa", "Salut 👋", 123, "msg", true, null, listOf(NotifAction(0, "Répondre", true, listOf("Oui", "Non")))),
            CallEvent("c1", "ringing", "gsm", "Maman", "+33612345678"),
            CallCmd("accept", "c1"),
            Hello(token = "abcd", since = 99),
            MediaCmd("vol", 0.5f),
            HealthBatch(listOf(HealthSample("steps", 1, 2, 120.0, "count"))),
            CalendarSync("h", 0, 1, listOf(CalEvent("k", "Réunion", 1, 2, rm = listOf(10)))),
        )
        for (m in msgs) {
            val bytes = MsgCodec.encode(m)
            assertEquals(m, MsgCodec.decode(bytes))
        }
        val s = String(MsgCodec.encode(CallCmd("reject")))
        assertTrue(s, s.contains("\"t\":\"callcmd\""))
    }

    @Test
    fun unknownTypeAndExtraFieldsAreTolerated() {
        assertNull(MsgCodec.decode("""{"t":"futur","x":1}""".toByteArray()))
        val m = MsgCodec.decode("""{"t":"ring","on":true,"nouveau":"champ"}""".toByteArray())
        assertEquals(RingState(true), m)
        assertNull(MsgCodec.decode("pas du json".toByteArray()))
    }

    @Test
    fun chunkingRoundTripVariousMtu() {
        val data = ByteArray(5000) { (it % 251).toByte() }
        for (mtu in listOf(3, 20, 23, 185, 244, 512)) {
            val chunks = Chunker.split(data, mtu, 7)
            assertTrue(chunks.all { it.size <= mtu })
            val r = Reassembler()
            var out: ByteArray? = null
            for (c in chunks) out = r.push(c) ?: out
            assertArrayEquals(data, out)
        }
        val single = Chunker.split(byteArrayOf(1), 20, 0)
        assertEquals(1, single.size)
        assertEquals(Chunker.FIRST, single[0][0].toInt())
    }

    @Test
    fun reassemblerDropsMessageWithLostChunk() {
        val a = Chunker.split(ByteArray(100) { 1 }, 30, 1)
        val b = Chunker.split(ByteArray(10) { 2 }, 30, 2)
        val r = Reassembler()
        r.push(a[0]); r.push(a[1]) // a[2..] perdus
        assertArrayEquals(ByteArray(10) { 2 }, r.push(b[0]))
        assertNull(r.push(a[3])) // fragment orphelin ignoré
    }

    @Test
    fun batchCodec() {
        val items = listOf(byteArrayOf(1, 2), ByteArray(0), ByteArray(300) { 5 })
        val back = Batch.decode(Batch.encode(items))!!
        assertEquals(3, back.size)
        assertArrayEquals(items[2], back[2])
        assertNull(Batch.decode(byteArrayOf(0, 0, 0, 9, 1)))
    }

    @Test
    fun downlinkQueueCoalescesAndAcks() {
        var now = 1_000_000L
        val q = DownlinkQueue({ now })
        q.enqueue(PhoneStatus(50, false))
        q.enqueue(PhoneStatus(49, false))
        assertEquals(1, q.size)
        val n = q.enqueue(Notif("a", "p", "A", "t"))!!
        q.enqueue(Notif("a", "p", "A", "t2"))
        assertEquals(2, q.size)
        // retrait d'une notif jamais livrée : les deux disparaissent
        q.enqueue(Remove("a"))
        assertEquals(1, q.size)
        val s = q.pending().last().seq
        q.ack(s)
        assertEquals(0, q.size)
        assertTrue(n.seq < s + 10_000)
        // un appel "sonne" périmé est purgé
        q.enqueue(CallEvent("c", "ringing"))
        now += 200_000
        q.enqueue(Ping())
        assertTrue(q.pending().none { it.msg is CallEvent })
    }

    @Test
    fun linkEngineEndToEndWithSimulatedWatch() {
        val received = mutableListOf<Msg>()
        val phone = LinkEngine(keys, onMessage = { m, _ -> received += m })
        val watchSeq = SeqGenerator()
        val watchGuard = ReplayGuard()
        fun up(m: Msg) = Envelope.seal(keys, Direction.WATCH_TO_PHONE, watchSeq.next(), MsgCodec.encode(m))

        phone.enqueue(Notif("n1", "com.whatsapp", "WhatsApp", "Léa", "coucou"))
        phone.enqueue(PhoneStatus(80, true))

        // 1) la montre poste un hello, reçoit la file
        val resp = phone.lanExchange(Batch.encode(listOf(up(Hello(since = 0)))))!!
        val down = Batch.decode(resp)!!.map { Envelope.open(keys, Direction.PHONE_TO_WATCH, it)!! }
        assertEquals(2, down.size)
        assertTrue(down.all { watchGuard.accept(it.seq) })
        assertEquals("coucou", (MsgCodec.decode(down[0].plaintext) as Notif).body)

        // 2) la même enveloppe re-livrée (ex. par push) est reconnue comme doublon côté montre
        val dup = phone.seal(phone.queue.pending().first())
        val o = Envelope.open(keys, Direction.PHONE_TO_WATCH, dup)!!
        assertTrue(!watchGuard.accept(o.seq))

        // 3) accusé de réception -> file vide
        phone.lanExchange(Batch.encode(listOf(up(Ack(down.maxOf { it.seq })))))
        assertEquals(0, phone.queue.size)

        // 4) une enveloppe rejouée par un attaquant est ignorée
        val action = up(RunAction("n1", 0, "Oui !"))
        phone.handleUplink(action, Transport.BLE)
        assertNull(phone.handleUplink(action, Transport.BLE))
        assertEquals(1, received.count { it is RunAction })

        // 5) requête sans enveloppe authentique -> refus
        assertNull(phone.lanExchange(Batch.encode(listOf(ByteArray(40)))))
        assertNull(phone.lanExchange(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun longPollWakesOnEnqueue() {
        val phone = LinkEngine(keys)
        val t = thread { Thread.sleep(150); phone.enqueue(RingState(true)) }
        val start = System.currentTimeMillis()
        assertTrue(phone.awaitPending(0, 5000))
        assertTrue(System.currentTimeMillis() - start < 3000)
        t.join()
        assertTrue(!LinkEngine(keys).awaitPending(0, 50))
    }

    @Test
    fun miniHttpParsesAndServesOverRealSocket() {
        val phone = LinkEngine(keys)
        phone.enqueue(RingState(false))
        val server = ServerSocket(0)
        val th = thread {
            server.accept().use { s ->
                val req = MiniHttp.readRequest(s.getInputStream())
                val out = phone.lanExchange(req.body)
                if (out == null) MiniHttp.writeResponse(s.getOutputStream(), 401) else MiniHttp.writeResponse(s.getOutputStream(), 200, out)
            }
        }
        val body = Batch.encode(listOf(Envelope.seal(keys, Direction.WATCH_TO_PHONE, 1_000, MsgCodec.encode(Ping(1)))))
        Socket("127.0.0.1", server.localPort).use { c ->
            c.getOutputStream().write("POST /v1/x HTTP/1.1\r\nHost: x\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray() + body)
            val all = c.getInputStream().readBytes()
            val text = String(all, Charsets.ISO_8859_1)
            assertTrue(text, text.startsWith("HTTP/1.1 200"))
            val payload = all.copyOfRange(text.indexOf("\r\n\r\n") + 4, all.size)
            val env = Batch.decode(payload)!!.single()
            assertEquals(RingState(false), MsgCodec.decode(Envelope.open(keys, Direction.PHONE_TO_WATCH, env)!!.plaintext))
        }
        th.join()
        server.close()
    }

    @Test
    fun miniHttpRejectsOversizeAndGarbage() {
        fun parse(s: String) = runCatching { MiniHttp.readRequest(ByteArrayInputStream(s.toByteArray())) }.exceptionOrNull() as? MiniHttp.HttpError
        assertEquals(413, parse("POST / HTTP/1.1\r\nContent-Length: 99999999\r\n\r\n")?.code)
        assertEquals(400, parse("GARBAGE\r\n\r\n")?.code)
        assertEquals(411, parse("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n")?.code)
        val out = ByteArrayOutputStream()
        MiniHttp.writeResponse(out, 204)
        assertTrue(out.toString().startsWith("HTTP/1.1 204"))
    }

    @Test
    fun backoffGrowsAndCaps() {
        val b = Backoff(1000, 8000) { 0.5 }
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 8000L), List(5) { b.nextDelayMs() })
        b.reset()
        assertEquals(1000L, b.nextDelayMs())
    }

    @Test
    fun apnsJwtAndPayloads() {
        val kp = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val pem = "-----BEGIN PRIVATE KEY-----\n" + java.util.Base64.getMimeEncoder().encodeToString(kp.private.encoded) + "\n-----END PRIVATE KEY-----"
        val jwt = ApnsJwt.build("ABCDE12345", "KEY1234567", ApnsJwt.parseKey(pem), 1_700_000_000)
        val parts = jwt.split('.')
        assertEquals(3, parts.size)
        assertEquals(64, B64.decode(parts[2]).size)
        // vérification de la signature JOSE -> DER
        val sig = B64.decode(parts[2])
        val der = joseToDer(sig)
        val v = java.security.Signature.getInstance("SHA256withECDSA")
        v.initVerify(kp.public); v.update("${parts[0]}.${parts[1]}".toByteArray())
        assertTrue(v.verify(der))

        val env = Envelope.seal(keys, Direction.PHONE_TO_WATCH, 1, MsgCodec.encode(Notif("x", "p", "A")))
        val req = ApnsPayloads.alert(env, Notif("x", "p", "A", acts = listOf(NotifAction(0, "Répondre", true))), 100)!!
        assertTrue(req.payload.contains("\"category\":\"REPLY\""))
        assertTrue(req.payload.contains("\"mutable-content\":1"))
        assertTrue("le texte en clair ne doit pas fuiter", !req.payload.contains("Répondre"))
        val call = ApnsPayloads.alert(env, CallEvent("c", "ringing"), 100)!!
        assertTrue(call.payload.contains("time-sensitive"))
        assertEquals(160L, call.expirationSec)
        assertNull(ApnsPayloads.alert(ByteArray(4000), Ping(), 0))
    }

    private fun joseToDer(sig: ByteArray): ByteArray {
        fun int(b: ByteArray): ByteArray {
            var v = b.dropWhile { it == 0.toByte() }.toByteArray()
            if (v.isEmpty()) v = byteArrayOf(0)
            if (v[0] < 0) v = byteArrayOf(0) + v
            return byteArrayOf(2, v.size.toByte()) + v
        }
        val body = int(sig.copyOfRange(0, 32)) + int(sig.copyOfRange(32, 64))
        return byteArrayOf(0x30, body.size.toByte()) + body
    }

    @Test
    fun envelopeOverheadIsKnown() {
        val env = Envelope.seal(keys, Direction.PHONE_TO_WATCH, 1, ByteArray(10))
        assertEquals(10 + Envelope.OVERHEAD, env.size)
        assertNotNull(Envelope.open(keys, Direction.PHONE_TO_WATCH, env))
    }
}
