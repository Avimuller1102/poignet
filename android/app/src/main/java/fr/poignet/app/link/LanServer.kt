package fr.poignet.app.link

import fr.poignet.app.data.Journal
import fr.poignet.core.LanHttpServer
import fr.poignet.core.LinkEngine
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Liaison Wi-Fi locale : serveur HTTP minimal interrogé par la montre (URLSession) quand elle est
 * sur le même réseau Wi-Fi que le téléphone ou connectée au point d'accès mobile du téléphone.
 * Long-polling : la requête reste ouverte jusqu'à 25 s ou jusqu'à l'arrivée d'une donnée.
 * La logique est dans [LanHttpServer] (module core, testé sur JVM).
 */
class LanServer(engine: () -> LinkEngine?, val port: Int = PORT) {
    companion object {
        const val PORT = 47320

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

    private val server = LanHttpServer(engine, port, log = { level, msg ->
        when (level) {
            'e' -> Journal.e("lan", msg)
            'w' -> Journal.w("lan", msg)
            'i' -> Journal.i("lan", msg)
            else -> Journal.d("lan", msg)
        }
    })

    val activeWaiters get() = server.activeWaiters
    val lastRequestAt get() = server.lastRequestAt
    val isRunning get() = server.isRunning

    fun start() { server.start() }
    fun stop() = server.stop()
}
