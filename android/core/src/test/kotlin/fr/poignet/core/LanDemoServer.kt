package fr.poignet.core

import java.io.File

/**
 * Serveur Wi-Fi local réel, clé de test fixe, pour le test croisé avec le client Swift (WatchLink + URLSession).
 * Écrit les types de messages reçus dans un rapport et s'arrête dès réception d'un « dismiss » (ou au bout de 90 s).
 */
fun main(args: Array<String>) {
    val port = args.getOrNull(0)?.toInt() ?: 47399
    val report = File(args.getOrNull(1) ?: "build/lan-demo.txt").absoluteFile
    report.parentFile.mkdirs(); report.writeText("")
    val keys = PairKeys(ByteArray(32) { (it * 7 + 1).toByte() })
    val done = Object()
    var finished = false
    val engine = LinkEngine(keys, onMessage = { m, t ->
        report.appendText("${MsgCodec.typeOf(MsgCodec.encode(m))} via ${t.name}\n")
        if (m is Dismiss) synchronized(done) { finished = true; done.notifyAll() }
    })
    engine.enqueue(Notif("demo-1", "com.whatsapp", "WhatsApp", "Léa", "Bonjour depuis Kotlin 👋", acts = listOf(NotifAction(0, "Répondre", true))))
    engine.enqueue(CallEvent("c-demo", "ringing", "gsm", "Maman", "+33600000000"))
    val server = LanHttpServer({ engine }, port, log = { l, s -> System.err.println("[$l] $s") })
    check(server.start()) { "port $port indisponible" }
    println("PRET $port")
    synchronized(done) { val end = System.currentTimeMillis() + 90_000; while (!finished && System.currentTimeMillis() < end) done.wait(1_000) }
    Thread.sleep(300)
    server.stop()
    println(if (finished) "FINI" else "DELAI")
}
