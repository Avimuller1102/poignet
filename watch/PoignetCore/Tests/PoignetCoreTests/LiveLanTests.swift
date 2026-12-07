import XCTest
import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
@testable import PoignetCore

/// Test croisé réel : client Swift (WatchLink, comme sur la montre) <-> serveur Kotlin (LanHttpServer).
/// Exécuté seulement si POIGNET_LAN_PORT est défini (voir scripts/test-interop-lan.sh).
final class LiveLanTests: XCTestCase {
    final class Box: @unchecked Sendable { var code = 0; var data = Data() }

    func post(_ port: String, _ body: Data, waitSeconds: Int) throws -> (Int, Data) {
        var req = URLRequest(url: URL(string: "http://127.0.0.1:\(port)/v1/x")!)
        req.httpMethod = "POST"
        req.httpBody = body
        req.setValue(String(waitSeconds), forHTTPHeaderField: "X-Wait")
        req.timeoutInterval = 30
        let exp = expectation(description: "http")
        let box = Box()
        URLSession.shared.dataTask(with: req) { data, resp, _ in
            box.code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            box.data = data ?? Data()
            exp.fulfill()
        }.resume()
        wait(for: [exp], timeout: 35)
        return (box.code, box.data)
    }

    func testExchangeWithKotlinServer() throws {
        guard let port = ProcessInfo.processInfo.environment["POIGNET_LAN_PORT"] else { throw XCTSkip("POIGNET_LAN_PORT absent") }
        let master = Data((0..<32).map { UInt8(truncatingIfNeeded: $0 * 7 + 1) })
        let link = WatchLink(keys: try XCTUnwrap(PairKeys(master: master)))

        // 1. hello -> le téléphone renvoie la notification et l'appel en attente.
        let (body, _) = link.lanRequest(hello: Hello(model: "Linux-test"))
        let (code, resp) = try post(port, body, waitSeconds: 0)
        XCTAssertEqual(code, 200)
        let msgs = link.lanResponse(resp)
        XCTAssertTrue(msgs.contains { if case .notif(let n) = $0 { return n.id == "demo-1" && n.body == "Bonjour depuis Kotlin 👋" } else { return false } })
        XCTAssertTrue(msgs.contains { if case .call(let c) = $0 { return c.state == "ringing" && c.name == "Maman" } else { return false } })

        // 2. Même réponse rejouée : la montre l'ignore (anti-doublon).
        XCTAssertTrue(link.lanResponse(resp).isEmpty)

        // 3. ack + commande d'appel + dismiss : la file du téléphone est purgée.
        link.enqueue(.callcmd(CallCmd(cmd: "reject", cid: "c-demo")))
        link.enqueue(.dismiss(Dismiss(id: "demo-1")))
        let (body2, _) = link.lanRequest(hello: nil)
        let (code2, resp2) = try post(port, body2, waitSeconds: 0)
        XCTAssertEqual(code2, 200)
        XCTAssertTrue(link.lanResponse(resp2).isEmpty, "tout a été acquitté")
    }
}
