import Foundation

/// Origine d'un message reçu par la montre.
public enum LinkTransport: String, Codable { case ble, lan, push, test }

/**
 Cœur de session côté montre, indépendant des transports (BLE, HTTP local, push APNs) :
  - ouvre les enveloppes descendantes, ignore les doublons (le même élément peut arriver par BLE et par push) ;
  - mémorise la plus haute séquence reçue PAR UN CANAL ORDONNÉ (BLE, Wi-Fi) pour l'accuser (`hello.since` / `ack`).
    Un push APNs n'avance jamais l'accusé : il ne transporte que quelques éléments choisis, et accuser sa
    séquence ferait oublier au téléphone les éléments plus anciens pas encore livrés (agenda, contacts…) ;
  - tient une boîte d'envoi montante persistable : actions, réponses et refus d'appel ne sont jamais perdus
    si le téléphone est momentanément injoignable.
 */
public final class WatchLink {
    public let keys: PairKeys
    public let guardian: ReplayGuard
    private let seq: SeqGenerator
    private let lock = NSLock()
    public private(set) var outbox: [Msg] = []
    public private(set) var highestReceived: UInt64 = 0
    public var maxOutbox = 200

    public init(keys: PairKeys, highestReceived: UInt64 = 0, lastSentSeq: UInt64 = 0, outbox: [Msg] = [], seen: [UInt64] = []) {
        self.keys = keys
        self.guardian = ReplayGuard()
        self.guardian.restore(highest: highestReceived)
        self.guardian.preload(seen)
        self.highestReceived = highestReceived
        self.seq = SeqGenerator(initial: lastSentSeq)
        self.outbox = outbox
    }

    public var lastSentSeq: UInt64 { seq.current }

    /// Ouvre une enveloppe descendante ; nil si invalide, déjà reçue ou illisible.
    /// `ordered` : vrai pour BLE et Wi-Fi (le téléphone y envoie sa file dans l'ordre), faux pour un push.
    /// Sur un canal ordonné, toute enveloppe authentique fait avancer l'accusé, même un doublon (déjà reçu
    /// par push) ou un type inconnu : sinon le téléphone la renverrait indéfiniment.
    public func receive(_ envelope: Data, ordered: Bool = true) -> (seq: UInt64, msg: Msg)? {
        guard let o = Envelope.open(keys, expected: .phoneToWatch, envelope) else { return nil }
        if ordered {
            lock.lock()
            if o.seq > highestReceived { highestReceived = o.seq }
            lock.unlock()
        }
        guard guardian.accept(o.seq), let m = MsgCodec.decode(o.plaintext) else { return nil }
        return (o.seq, m)
    }

    /// Scelle un message montant avec une séquence fraîche.
    public func seal(_ m: Msg) -> Data {
        (try? Envelope.seal(keys, .watchToPhone, seq: seq.next(), plaintext: MsgCodec.encode(m))) ?? Data()
    }

    public func enqueue(_ m: Msg) {
        lock.lock(); defer { lock.unlock() }
        outbox.append(m)
        if outbox.count > maxOutbox { outbox.removeFirst(outbox.count - maxOutbox) }
    }

    /// Vide la boîte d'envoi (à appeler quand un transport a confirmé la livraison).
    public func drainOutbox() -> [Msg] {
        lock.lock(); defer { lock.unlock() }
        let o = outbox
        outbox.removeAll()
        return o
    }

    /// Remet en tête des messages dont l'envoi a échoué.
    public func requeue(_ msgs: [Msg]) {
        lock.lock(); defer { lock.unlock() }
        outbox.insert(contentsOf: msgs, at: 0)
    }

    /// Construit la requête HTTP locale : hello/ack + boîte d'envoi. Retourne le corps et les messages emportés.
    public func lanRequest(hello: Hello?) -> (body: Data, carried: [Msg]) {
        var msgs: [Msg] = []
        if var h = hello { h.since = highestReceived; msgs.append(.hello(h)) } else { msgs.append(.ack(Ack(upTo: highestReceived))) }
        let carried = drainOutbox()
        msgs += carried
        return (Batch.encode(msgs.map { seal($0) }), carried)
    }

    /// Traite la réponse HTTP locale : liste des messages nouveaux, dans l'ordre.
    public func lanResponse(_ body: Data) -> [Msg] {
        guard let items = Batch.decode(body) else { return [] }
        return items.compactMap { receive($0)?.msg }
    }
}
