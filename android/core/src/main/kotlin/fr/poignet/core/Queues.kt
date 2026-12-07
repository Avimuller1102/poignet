package fr.poignet.core

/**
 * File descendante (téléphone -> montre) commune à tous les transports.
 *  - Chaque élément reçoit une séquence croissante ; la montre accuse réception par "jusqu'à seq".
 *  - Coalescence par clé : un nouvel état (batterie, média, notif mise à jour…) remplace l'ancien non livré.
 *  - "remove" d'une notification non encore livrée supprime simplement les deux.
 *  - Bornée en taille et en âge pour ne jamais exploser en mémoire.
 */
class DownlinkQueue(
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxItems: Int = 500,
    private val maxAgeMs: Long = 24L * 3600 * 1000,
    /** Dernière séquence émise avant un redémarrage : les nouvelles restent supérieures même si l'horloge a reculé. */
    initialSeq: Long = 0,
) {
    data class Item(val seq: Long, val key: String, val msg: Msg, val createdAt: Long)

    private val items = ArrayList<Item>()
    private val seqGen = SeqGenerator(clock, initialSeq)

    /** Dernière séquence attribuée (à persister). */
    val lastSeq: Long get() = seqGen.current

    /** Garantit que les prochaines séquences dépassent [seq] (ex. accusé de la montre plus élevé que prévu). */
    fun ensureSeqAbove(seq: Long) = seqGen.bump(seq)

    @get:Synchronized
    val size get() = items.size

    @Synchronized
    fun enqueue(msg: Msg): Item? {
        prune()
        val key = coalesceKey(msg)
        if (msg is Remove) {
            val pending = items.indexOfFirst { it.key == "notif:${msg.id}" }
            if (pending >= 0) {
                items.removeAt(pending)
                return null // la montre n'a jamais vu la notification : rien à retirer
            }
        }
        if (key != null) items.removeAll { it.key == key }
        val item = Item(seqGen.next(), key ?: "u:${seqGen.current}", msg, clock())
        items.add(item)
        while (items.size > maxItems) {
            // On sacrifie d'abord les éléments les moins importants.
            val victim = items.indexOfFirst { it.msg !is Notif && it.msg !is CallEvent }.takeIf { it >= 0 } ?: 0
            items.removeAt(victim)
        }
        return item
    }

    @Synchronized
    fun pending(after: Long = 0, limit: Int = 50): List<Item> = items.filter { it.seq > after }.take(limit)

    /** L'élément [seq] est-il encore en attente d'accusé de réception ? */
    @Synchronized
    fun contains(seq: Long): Boolean = items.any { it.seq == seq }

    @Synchronized
    fun ack(upTo: Long) {
        items.removeAll { it.seq <= upTo }
    }

    @Synchronized
    fun clear() = items.clear()

    private fun prune() {
        val now = clock()
        items.removeAll { now - it.createdAt > maxAgeMs && it.msg !is Notif }
        // Un appel qui sonnait il y a plus de 2 minutes n'a plus de sens.
        items.removeAll { it.msg is CallEvent && (it.msg as CallEvent).state == "ringing" && now - it.createdAt > 120_000 }
    }

    companion object {
        fun coalesceKey(m: Msg): String? = when (m) {
            is Notif -> "notif:${m.id}"
            is PhoneStatus -> "status"
            is MediaState -> "media"
            is CallEvent -> "call:${m.cid}"
            is CalendarSync -> "cal"
            is Contacts -> "contacts:${m.part}"
            is CallLog -> "calllog"
            is NextAlarm -> "alarm"
            is Weather -> "weather"
            is RingState -> "ring"
            is CameraState -> "cam"
            is SyncIds -> "sync"
            is Welcome -> "welcome"
            else -> null
        }
    }
}

/** Temporisation exponentielle avec gigue pour la reconnexion (économise la batterie). */
class Backoff(
    private val baseMs: Long = 1_000,
    private val maxMs: Long = 5 * 60_000,
    private val random: () -> Double = Math::random,
) {
    var attempts = 0
        private set

    fun nextDelayMs(): Long {
        val exp = baseMs * (1L shl minOf(attempts, 20))
        attempts++
        val capped = minOf(exp, maxMs)
        // gigue ±20 %
        return (capped * (0.8 + 0.4 * random())).toLong().coerceAtLeast(baseMs / 2)
    }

    fun reset() {
        attempts = 0
    }
}
