package fr.poignet.core

/** Origine d'un message, utile au diagnostic et au choix du canal de réponse. */
enum class Transport(val label: String) { BLE("Bluetooth LE"), LAN("Wi-Fi local"), APNS("Push Apple"), LOOPBACK("Test") }

/**
 * Cœur de session côté téléphone, indépendant des transports :
 *  - ouvre et authentifie chaque enveloppe montante (montre -> téléphone), rejette les rejeux ;
 *  - traite les accusés de réception (hello.since / ack) en purgeant la file descendante ;
 *  - scelle les éléments descendants avec LEUR séquence de file : si le même élément arrive
 *    deux fois (BLE puis push), la montre le reconnaît et l'ignore.
 */
class LinkEngine(
    @Volatile var keys: PairKeys,
    val queue: DownlinkQueue = DownlinkQueue(),
    private val upGuard: ReplayGuard = ReplayGuard(),
    private val onMessage: (Msg, Transport) -> Unit = { _, _ -> },
    private val onRejected: (String, Transport) -> Unit = { _, _ -> },
) {
    private val lock = Object()

    @Volatile var lastUplinkAt: Long = 0
        private set
    @Volatile var lastTransport: Transport? = null
        private set
    @Volatile var highestUplinkSeq: Long = 0
        private set

    fun handleUplink(envelope: ByteArray, via: Transport, now: Long = System.currentTimeMillis()): Msg? {
        val opened = Envelope.open(keys, Direction.WATCH_TO_PHONE, envelope)
        if (opened == null) {
            onRejected("enveloppe illisible (clé différente ou données altérées)", via)
            return null
        }
        if (!upGuard.accept(opened.seq)) {
            onRejected("rejeu ignoré (seq ${opened.seq})", via)
            return null
        }
        highestUplinkSeq = maxOf(highestUplinkSeq, opened.seq)
        lastUplinkAt = now
        lastTransport = via
        val msg = MsgCodec.decode(opened.plaintext)
        if (msg == null) {
            onRejected("type de message inconnu : ${MsgCodec.typeOf(opened.plaintext)}", via)
            return null
        }
        when (msg) {
            is Hello -> { queue.ack(msg.since); queue.ensureSeqAbove(msg.since) }
            is Ack -> queue.ack(msg.upTo)
            else -> {}
        }
        onMessage(msg, via)
        return msg
    }

    fun enqueue(msg: Msg): DownlinkQueue.Item? {
        val item = queue.enqueue(msg)
        synchronized(lock) { lock.notifyAll() }
        return item
    }

    fun seal(item: DownlinkQueue.Item): ByteArray = Envelope.seal(keys, Direction.PHONE_TO_WATCH, item.seq, MsgCodec.encode(item.msg))

    /** Scelle un message hors file (réponse immédiate, push d'appel…) avec une séquence fraîche. */
    fun sealDirect(msg: Msg, seq: Long): ByteArray = Envelope.seal(keys, Direction.PHONE_TO_WATCH, seq, MsgCodec.encode(msg))

    /** Attend qu'un élément soit disponible (long-polling Wi-Fi). */
    fun awaitPending(after: Long, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (queue.pending(after, 1).isEmpty()) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) return false
                lock.wait(left)
            }
        }
        return true
    }

    fun wake() = synchronized(lock) { lock.notifyAll() }

    /**
     * Échange HTTP local : la montre poste un lot d'enveloppes (au moins une, ex. ping),
     * reçoit en retour les éléments en attente. Retourne null si aucune enveloppe n'est authentique.
     */
    fun lanExchange(body: ByteArray, longPollMs: Long = 0): ByteArray? {
        val batch = Batch.decode(body) ?: return null
        var authentic = 0
        for (env in batch) if (handleUplink(env, Transport.LAN) != null) authentic++
        if (authentic == 0) return null
        if (longPollMs > 0) awaitPending(0, longPollMs)
        return Batch.encode(queue.pending(0, 40).map { seal(it) })
    }
}
