package fr.poignet.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Intégration sur vraies sockets TCP (loopback) : la « montre » est simulée par un client HTTP
 * qui scelle ses messages avec la clé du sens montre -> téléphone, exactement comme WatchLink (Swift).
 */
class LanIntegrationTest {
    private val master = ByteArray(32) { (it * 7 + 1).toByte() }
    private val keys = PairKeys(master)
    private val received = mutableListOf<Msg>()
    private lateinit var engine: LinkEngine
    private lateinit var server: LanHttpServer
    private val watchSeq = SeqGenerator()

    @Before
    fun setUp() {
        engine = LinkEngine(keys, onMessage = { m, _ -> synchronized(received) { received += m } })
        server = LanHttpServer({ engine }, port = 0)
        assertTrue(server.start())
    }

    @After
    fun tearDown() = server.stop()

    private fun watchEnvelope(m: Msg, k: PairKeys = keys) =
        Envelope.seal(k, Direction.WATCH_TO_PHONE, watchSeq.next(), MsgCodec.encode(m))

    private fun post(body: ByteArray, wait: Int = 0, path: String = "/v1/x"): Pair<Int, ByteArray> {
        val c = URL("http://127.0.0.1:${server.boundPort}$path").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.readTimeout = 30_000
        c.setRequestProperty("X-Wait", wait.toString())
        c.outputStream.use { it.write(body) }
        val code = c.responseCode
        val bytes = if (code == 200) c.inputStream.readBytes() else ByteArray(0)
        c.disconnect()
        return code to bytes
    }

    private fun openAll(resp: ByteArray): List<Pair<Long, Msg>> =
        Batch.decode(resp)!!.map { env ->
            val o = Envelope.open(keys, Direction.PHONE_TO_WATCH, env)!!
            o.seq to MsgCodec.decode(o.plaintext)!!
        }

    @Test
    fun helloIsReceivedAndPendingItemsReturned() {
        engine.enqueue(Notif("n1", "com.whatsapp", "WhatsApp", "Léa", "Salut"))
        val (code, body) = post(Batch.encode(listOf(watchEnvelope(Hello(token = "t", since = 0)))))
        assertEquals(200, code)
        val items = openAll(body)
        assertEquals(1, items.size)
        assertEquals("n1", (items[0].second as Notif).id)
        assertTrue(received.any { it is Hello })
    }

    @Test
    fun ackPurgesQueue() {
        val item = engine.enqueue(Notif("n2", "org.telegram.messenger", "Telegram", "Max", "Yo"))!!
        post(Batch.encode(listOf(watchEnvelope(Ping()))))
        val (_, body) = post(Batch.encode(listOf(watchEnvelope(Ack(item.seq)))))
        assertTrue(openAll(body).isEmpty())
    }

    @Test
    fun longPollReturnsAsSoonAsAnItemArrives() {
        val start = System.currentTimeMillis()
        thread { Thread.sleep(400); engine.enqueue(CallEvent("c1", "ringing", "gsm", "Maman", "+33600000000")) }
        val (code, body) = post(Batch.encode(listOf(watchEnvelope(Ping()))), wait = 10)
        val elapsed = System.currentTimeMillis() - start
        assertEquals(200, code)
        assertEquals("ringing", (openAll(body).single().second as CallEvent).state)
        assertTrue("long-poll trop lent : $elapsed ms", elapsed in 300..5_000)
    }

    @Test
    fun wrongKeyIsRejectedWith401() {
        val other = PairKeys(ByteArray(32) { 9 })
        val (code, _) = post(Batch.encode(listOf(watchEnvelope(Ping(), other))))
        assertEquals(401, code)
        assertTrue(received.isEmpty())
    }

    @Test
    fun replayedEnvelopeIsRejected() {
        val env = watchEnvelope(Dismiss("x"))
        assertEquals(200, post(Batch.encode(listOf(env))).first)
        assertEquals(401, post(Batch.encode(listOf(env))).first)
        assertEquals(1, received.count { it is Dismiss })
    }

    @Test
    fun garbageAndWrongPathAreRefused() {
        assertEquals(401, post("bonjour".toByteArray()).first)
        assertEquals(404, post(ByteArray(0), path = "/autre").first)
    }
}
