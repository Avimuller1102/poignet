package fr.poignet.app.link

import fr.poignet.app.data.Journal
import fr.poignet.core.LinkEngine
import fr.poignet.core.MiniHttp
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Liaison Wi-Fi locale : serveur HTTP minimal interrogé par la montre (URLSession) quand elle est
 * sur le même réseau Wi-Fi que le téléphone ou connectée au point d'accès mobile du téléphone.
 * Long-polling : la requête reste ouverte jusqu'à 25 s ou jusqu'à l'arrivée d'une donnée.
 */
class LanServer(private val engine: () -> LinkEngine?, val port: Int = PORT) {
    companion object {
        const val PORT = 47320
        const val MAX_WAIT_MS = 25_000L

        /** Adresses IPv4 privées des interfaces Wi-Fi / point d'accès. */
        fun localAddresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.name.startsWith("rmnet") && !it.name.startsWith("ccmni") && !it.name.startsWith("tun") }
                .flatMap { nif -> nif.inetAddresses.toList().filterIsInstance<Inet4Address>().map { nif.name to it } }
                .filter { (_, a) -> a.isSiteLocalAddress }
                .sortedBy { (name, _) -> if (name.startsWith("wlan")) 0 else 1 }
                .map { (_, a) -> a.hostAddress!! }
        }.getOrDefault(emptyList())
    }

    private var socket: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(4)
    private var acceptThread: Thread? = null
    val activeWaiters = AtomicInteger(0)
    @Volatile var lastRequestAt = 0L
        private set

    val isRunning get() = socket?.isClosed == false

    fun start() {
        if (isRunning) return
        try {
            val s = ServerSocket()
            s.reuseAddress = true
            s.bind(InetSocketAddress(port))
            socket = s
            acceptThread = Thread({ acceptLoop(s) }, "poignet-lan").apply { isDaemon = true; start() }
            Journal.i("lan", "serveur local à l'écoute sur le port $port")
        } catch (e: Exception) {
            Journal.e("lan", "impossible d'ouvrir le port $port", e)
        }
    }

    fun stop() {
        runCatching { socket?.close() }
        socket = null
    }

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            val c = try { s.accept() } catch (_: Exception) { break }
            pool.execute { handle(c) }
        }
    }

    private fun handle(c: Socket) {
        c.use { sock ->
            try {
                sock.soTimeout = 10_000
                val req = MiniHttp.readRequest(sock.getInputStream())
                if (req.method != "POST" || !req.path.startsWith("/v1/x")) {
                    MiniHttp.writeResponse(sock.getOutputStream(), if (req.method != "POST") 405 else 404)
                    return
                }
                val e = engine() ?: return MiniHttp.writeResponse(sock.getOutputStream(), 404)
                val wait = (req.headers["x-wait"]?.toLongOrNull() ?: 0L).coerceIn(0, MAX_WAIT_MS / 1000) * 1000
                lastRequestAt = System.currentTimeMillis()
                activeWaiters.incrementAndGet()
                val out = try { e.lanExchange(req.body, wait) } finally { activeWaiters.decrementAndGet() }
                if (out == null) {
                    Journal.w("lan", "requête non authentifiée de ${sock.inetAddress.hostAddress}")
                    MiniHttp.writeResponse(sock.getOutputStream(), 401)
                } else {
                    MiniHttp.writeResponse(sock.getOutputStream(), 200, out)
                }
            } catch (e: MiniHttp.HttpError) {
                runCatching { MiniHttp.writeResponse(sock.getOutputStream(), e.code) }
            } catch (e: Exception) {
                Journal.d("lan", "connexion interrompue : ${e.javaClass.simpleName}")
            }
        }
    }
}
