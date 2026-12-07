import XCTest
@testable import PoignetCore

/// Vérifie l'interopérabilité octet pour octet avec l'implémentation Kotlin (vecteurs générés par :core:test).
final class InteropTests: XCTestCase {
    struct Vectors: Decodable {
        struct Env: Decodable { let dir: UInt8; let seq: UInt64; let plaintext: String; let envelope: String }
        struct Chunks: Decodable { let data: String; let mtu: Int; let msgId: UInt8; let chunks: [String] }
        let master: String, p2w: String, w2p: String, pairId: String, sas: String, qr: String, manual: String
        let envelopes: [Env]
        let chunks: [Chunks]
    }

    func loadVectors() throws -> Vectors {
        let url = try XCTUnwrap(Bundle.module.url(forResource: "test-vectors", withExtension: "json"))
        return try JSONDecoder().decode(Vectors.self, from: Data(contentsOf: url))
    }

    func testKeyDerivationMatchesKotlin() throws {
        let v = try loadVectors()
        let keys = try XCTUnwrap(PairKeys(master: try XCTUnwrap(Data(hex: v.master))))
        XCTAssertEqual(keys.rawKey(for: .phoneToWatch).hex, v.p2w)
        XCTAssertEqual(keys.rawKey(for: .watchToPhone).hex, v.w2p)
        XCTAssertEqual(keys.pairId, v.pairId)
        XCTAssertEqual(keys.verificationCode, v.sas)
    }

    func testPairingFormatsMatchKotlin() throws {
        let v = try loadVectors()
        let p = PairingPayload(master: try XCTUnwrap(Data(hex: v.master)), watchName: "Montre test")
        XCTAssertEqual(p.qrString, v.qr)
        XCTAssertEqual(p.manualCode, v.manual)
        XCTAssertEqual(PairingPayload.parse(v.qr), p)
        XCTAssertEqual(PairingPayload.parse(v.manual)?.master, p.master)
    }

    func testEnvelopesOpenAndSealIdentically() throws {
        let v = try loadVectors()
        let keys = try XCTUnwrap(PairKeys(master: try XCTUnwrap(Data(hex: v.master))))
        let nonce = Data((1...12).map { UInt8($0) })
        for e in v.envelopes {
            let dir = try XCTUnwrap(Direction(rawValue: e.dir))
            let env = try XCTUnwrap(Data(hex: e.envelope))
            let opened = try XCTUnwrap(Envelope.open(keys, expected: dir, env), "ouverture \(e.plaintext)")
            XCTAssertEqual(opened.seq, e.seq)
            XCTAssertEqual(String(data: opened.plaintext, encoding: .utf8), e.plaintext)
            // Swift scelle exactement les mêmes octets que Kotlin.
            let resealed = try Envelope.seal(keys, dir, seq: e.seq, plaintext: Data(e.plaintext.utf8), nonce: nonce)
            XCTAssertEqual(resealed.hex, e.envelope)
            // Le JSON Kotlin se décode en message typé.
            let msg = try XCTUnwrap(MsgCodec.decode(opened.plaintext), e.plaintext)
            if case .unknown = msg { XCTFail("type inconnu : \(e.plaintext)") }
        }
    }

    func testTypedDecodingOfKotlinPayloads() throws {
        let v = try loadVectors()
        let notif = MsgCodec.decode(Data(v.envelopes[0].plaintext.utf8))
        guard case .notif(let n)? = notif else { return XCTFail("notif attendue") }
        XCTAssertEqual(n.body, "Salut 👋 ça va ?")
        XCTAssertEqual(n.acts?.first?.input, true)
        guard case .call(let c)? = MsgCodec.decode(Data(v.envelopes[1].plaintext.utf8)) else { return XCTFail() }
        XCTAssertEqual(c.state, "ringing")
        XCTAssertEqual(c.name, "Maman")
        guard case .status(let s)? = MsgCodec.decode(Data(v.envelopes[2].plaintext.utf8)) else { return XCTFail() }
        XCTAssertEqual(s.bat, 73)
    }

    func testChunksMatchKotlin() throws {
        let v = try loadVectors()
        for c in v.chunks {
            let data = try XCTUnwrap(Data(hex: c.data))
            XCTAssertEqual(Chunker.split(data, maxLen: c.mtu, msgId: c.msgId).map(\.hex), c.chunks)
            let r = Reassembler()
            var out: Data?
            for ch in c.chunks { out = r.push(Data(hex: ch)!) ?? out }
            XCTAssertEqual(out, data)
        }
    }
}

final class CoreTests: XCTestCase {
    let keys = PairKeys(master: Data(repeating: 7, count: 32))!

    func testTamperAndDirection() throws {
        let env = try Envelope.seal(keys, .watchToPhone, seq: 5, plaintext: Data("x".utf8))
        XCTAssertNotNil(Envelope.open(keys, expected: .watchToPhone, env))
        XCTAssertNil(Envelope.open(keys, expected: .phoneToWatch, env))
        var t = env; t[t.count - 1] ^= 1
        XCTAssertNil(Envelope.open(keys, expected: .watchToPhone, t))
        XCTAssertNil(Envelope.open(keys, expected: .watchToPhone, Data(count: 5)))
        XCTAssertNil(PairKeys(master: Data(count: 31)))
    }

    func testMessagesRoundTrip() {
        let msgs: [Msg] = [
            .hello(Hello(token: "ab", env: "dev", since: 9)), .callcmd(CallCmd(cmd: "accept", cid: "c")),
            .action(RunAction(id: "n", i: 0, text: "Oui")), .health(HealthBatch(items: [HealthSample(k: "hr", s: 1, e: 1, v: 72, u: "bpm")])),
            .mediacmd(MediaCmd(cmd: "vol", v: 0.4)), .ping(Ping(at: 3)),
        ]
        for m in msgs { XCTAssertEqual(MsgCodec.decode(MsgCodec.encode(m)), m) }
        let s = String(data: MsgCodec.encode(.callcmd(CallCmd(cmd: "reject"))), encoding: .utf8)!
        XCTAssertTrue(s.contains("\"t\":\"callcmd\""))
        XCTAssertEqual(MsgCodec.decode(Data(#"{"t":"futur"}"#.utf8)), .unknown("futur"))
    }

    func testWatchLinkDedupAndOutbox() throws {
        let link = WatchLink(keys: keys)
        let env = try Envelope.seal(keys, .phoneToWatch, seq: 1_000, plaintext: MsgCodec.encode(.ring(RingState(on: true))))
        XCTAssertNotNil(link.receive(env))
        XCTAssertNil(link.receive(env), "doublon BLE + push ignoré")
        XCTAssertEqual(link.highestReceived, 1_000)
        link.enqueue(.findphone(FindPhone(on: true)))
        let (body, carried) = link.lanRequest(hello: Hello())
        XCTAssertEqual(carried.count, 1)
        XCTAssertTrue(link.outbox.isEmpty)
        let items = try XCTUnwrap(Batch.decode(body))
        XCTAssertEqual(items.count, 2)
        let first = try XCTUnwrap(Envelope.open(keys, expected: .watchToPhone, items[0]))
        guard case .hello(let h)? = MsgCodec.decode(first.plaintext) else { return XCTFail() }
        XCTAssertEqual(h.since, 1_000)
        link.requeue(carried)
        XCTAssertEqual(link.outbox.count, 1)
    }

    func testPushDoesNotAdvanceAckButDirectReplayDoes() throws {
        let link = WatchLink(keys: keys)
        func env(_ seq: UInt64) throws -> Data {
            try Envelope.seal(keys, .phoneToWatch, seq: seq, plaintext: MsgCodec.encode(.ring(RingState(on: true))))
        }
        // Un push (seq 500) arrive avant des éléments plus anciens encore en file sur le téléphone.
        XCTAssertNotNil(link.receive(try env(500), ordered: false))
        XCTAssertEqual(link.highestReceived, 0, "un push ne doit pas accuser la file")
        XCTAssertNotNil(link.receive(try env(300)))
        XCTAssertEqual(link.highestReceived, 300)
        // Le même élément 500 revient par Wi-Fi : doublon ignoré, mais accusé pour que le téléphone le purge.
        XCTAssertNil(link.receive(try env(500)))
        XCTAssertEqual(link.highestReceived, 500)
        // Élément d'un type inconnu : ignoré mais accusé.
        let unknown = try Envelope.seal(keys, .phoneToWatch, seq: 600, plaintext: Data(#"{"t":"futur","x":1}"#.utf8))
        _ = link.receive(unknown)
        XCTAssertEqual(link.highestReceived, 600)
        // Séquences reçues par l'extension, préchargées au lancement suivant.
        let relaunched = WatchLink(keys: keys, highestReceived: 600, seen: [700])
        XCTAssertNil(relaunched.receive(try env(700)))
        XCTAssertEqual(relaunched.highestReceived, 700)
    }

    func testBackoff() {
        var b = Backoff(baseSeconds: 1, maxSeconds: 8)
        XCTAssertEqual((0..<5).map { _ in b.next(random: 0.5) }, [1, 2, 4, 8, 8])
    }
}

/// Produit protocol/swift-vectors.json (montre -> téléphone), relu par le test Kotlin SwiftVectorsTest.
final class SwiftVectorWriter: XCTestCase {
    func testWriteWatchVectors() throws {
        guard let path = ProcessInfo.processInfo.environment["POIGNET_SWIFT_VECTORS"] else { throw XCTSkip("POIGNET_SWIFT_VECTORS non défini") }
        let master = Data((0..<32).map { UInt8(0xA0 + $0) })
        let keys = try XCTUnwrap(PairKeys(master: master))
        let link = WatchLink(keys: keys)
        let msgs: [Msg] = [
            .hello(Hello(token: "a1b2", env: "prod", model: "Watch6,1", os: "26.1", bat: 80, ver: "1.0", since: 42)),
            .ack(Ack(upTo: 42)), .dismiss(Dismiss(id: "n1")), .read(MarkRead(id: "n1")),
            .action(RunAction(id: "n1", i: 0, text: "J'arrive 🚗")), .findphone(FindPhone(on: true)),
            .mediacmd(MediaCmd(cmd: "vol", v: 0.25)), .callcmd(CallCmd(cmd: "dial", num: "+33600000000")),
            .req(DataRequest(what: "all")), .camcmd(CameraCmd(cmd: "shutter", v: 3)), .watchstat(WatchStatus(bat: 50, chg: true)),
            .health(HealthBatch(items: [HealthSample(k: "steps", s: 1, e: 2, v: 100, u: "count"), HealthSample(k: "sleep", s: 3, e: 4, v: 1, x: "deep")], anchor: "a")),
            .ping(Ping(at: 1)),
        ]
        let out = msgs.map { ["type": $0.type, "envelope": link.seal($0).hex] }
        let json = try JSONSerialization.data(withJSONObject: ["master": master.hex, "items": out], options: [.prettyPrinted, .sortedKeys])
        try json.write(to: URL(fileURLWithPath: path))
    }
}
