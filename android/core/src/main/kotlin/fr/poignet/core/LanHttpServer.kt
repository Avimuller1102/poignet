package fr.poignet.core

import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Serveur de la liaison Wi-Fi locale, sans dépendance Android (testé sur JVM avec de vraies sockets).
 * La montre poste un lot d'enveloppes sur /v1/x ; l'en-tête X-Wait (secondes) active le long-polling.
 */
class LanHttpServer(
    private val engine: () -> LinkEngine?,
    val port: Int,
    private val log: (level: Char, msg: String) -> Unit = { _, _ -> },
    private val maxWaitMs: Long = 25_000L,
) {
    private var socket: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(8) { r -> Thread(r, "poignet-lan-w").apply { isDaemon = true } }
    val activeWaiters = AtomicInteger(0)
    @Volatile var lastRequestAt = 0L
        private set

    val isRunning get() = socket?.isClosed == false
    /** Port réellement ouvert (utile quand port = 0 dans les tests). */
    val boundPort get() = socket?.localPort ?: -1

    fun start(): Boolean {
        if (isRunning) return true
        return try {
            val s = ServerSocket()
            s.reuseAddress = true
            s.bind(InetSocketAddress(port))
            socket = s
            Thread({ acceptLoop(s) }, "poignet-lan").apply { isDaemon = true; start() }
            log('i', "serveur local à l'écoute sur le port ${s.localPort}")
            true
        } catch (e: Exception) {
            log('e', "impossible d'ouvrir le port $port : ${e.message}")
            false
        }
    }

    fun stop() {
        runCatching { socket?.close() }
        socket = null
        engine()?.wake()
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
                val wait = (req.headers["x-wait"]?.toLongOrNull() ?: 0L).coerceIn(0, maxWaitMs / 1000) * 1000
                lastRequestAt = System.currentTimeMillis()
                activeWaiters.incrementAndGet()
                val out = try { e.lanExchange(req.body, wait) } finally { activeWaiters.decrementAndGet() }
                if (out == null) {
                    log('w', "requête non authentifiée de ${sock.inetAddress.hostAddress}")
                    MiniHttp.writeResponse(sock.getOutputStream(), 401)
                } else {
                    MiniHttp.writeResponse(sock.getOutputStream(), 200, out)
                }
            } catch (e: MiniHttp.HttpError) {
                runCatching { MiniHttp.writeResponse(sock.getOutputStream(), e.code) }
            } catch (e: Exception) {
                log('d', "connexion interrompue : ${e.javaClass.simpleName}")
            }
        }
    }
}
