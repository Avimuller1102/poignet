import Foundation
#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif

// MARK: - Encodages

public enum B64URL {
    public static func encode(_ d: Data) -> String {
        d.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    public static func decode(_ s: String) -> Data? {
        var t = s.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        while t.count % 4 != 0 { t += "=" }
        return Data(base64Encoded: t)
    }
}

public extension Data {
    var hex: String { map { String(format: "%02x", $0) }.joined() }

    init?(hex: String) {
        guard hex.count % 2 == 0 else { return nil }
        var out = Data(capacity: hex.count / 2)
        var idx = hex.startIndex
        while idx < hex.endIndex {
            let next = hex.index(idx, offsetBy: 2)
            guard let b = UInt8(hex[idx..<next], radix: 16) else { return nil }
            out.append(b)
            idx = next
        }
        self = out
    }
}

public func sha256(_ d: Data) -> Data { Data(SHA256.hash(data: d)) }

// MARK: - Clés

public enum Direction: UInt8 {
    case phoneToWatch = 0x01
    case watchToPhone = 0x02
}

/// Clés dérivées (HKDF-SHA256) du secret maître de 32 octets partagé via QR code.
public struct PairKeys {
    public static let salt = Data("poignet-v1".utf8)
    public let phoneToWatch: SymmetricKey
    public let watchToPhone: SymmetricKey
    public let pairId: String
    public let verificationCode: String

    public init?(master: Data) {
        guard master.count == 32 else { return nil }
        func derive(_ info: String, _ n: Int) -> Data {
            let k = HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: master), salt: PairKeys.salt,
                                           info: Data(info.utf8), outputByteCount: n)
            return k.withUnsafeBytes { Data($0) }
        }
        phoneToWatch = SymmetricKey(data: derive("pgn/p2w", 32))
        watchToPhone = SymmetricKey(data: derive("pgn/w2p", 32))
        pairId = B64URL.encode(derive("pgn/id", 8))
        let b = [UInt8](derive("pgn/sas", 4))
        let v = (UInt64(b[0]) << 24) | (UInt64(b[1]) << 16) | (UInt64(b[2]) << 8) | UInt64(b[3])
        verificationCode = String(format: "%06llu", v % 1_000_000)
    }

    public func key(for d: Direction) -> SymmetricKey { d == .phoneToWatch ? phoneToWatch : watchToPhone }

    /// Expose les octets bruts (tests uniquement).
    public func rawKey(for d: Direction) -> Data { key(for: d).withUnsafeBytes { Data($0) } }
}

// MARK: - Enveloppe

/// Format identique au côté Kotlin : version | sens | seq u64 BE | nonce 12 | chiffré | tag 16. AAD = 10 premiers octets.
public enum Envelope {
    public static let version: UInt8 = 0x01
    public static let headerSize = 10
    public static let overhead = 10 + 12 + 16

    public struct Opened {
        public let direction: Direction
        public let seq: UInt64
        public let plaintext: Data
    }

    public static func header(_ dir: Direction, _ seq: UInt64) -> Data {
        var h = Data([version, dir.rawValue])
        withUnsafeBytes(of: seq.bigEndian) { h.append(contentsOf: $0) }
        return h
    }

    public static func seal(_ keys: PairKeys, _ dir: Direction, seq: UInt64, plaintext: Data, nonce: Data? = nil) throws -> Data {
        let h = header(dir, seq)
        let n = try nonce.map { try AES.GCM.Nonce(data: $0) } ?? AES.GCM.Nonce()
        let box = try AES.GCM.seal(plaintext, using: keys.key(for: dir), nonce: n, authenticating: h)
        return h + Data(n) + box.ciphertext + box.tag
    }

    public static func open(_ keys: PairKeys, expected: Direction, _ data: Data) -> Opened? {
        let d = Data(data)
        guard d.count >= overhead, d[d.startIndex] == version,
              let dir = Direction(rawValue: d[d.startIndex + 1]), dir == expected else { return nil }
        var seq: UInt64 = 0
        for i in 2..<10 { seq = (seq << 8) | UInt64(d[d.startIndex + i]) }
        let h = d.prefix(headerSize)
        let nonceData = d.subdata(in: (d.startIndex + 10)..<(d.startIndex + 22))
        let ct = d.subdata(in: (d.startIndex + 22)..<(d.endIndex - 16))
        let tag = d.suffix(16)
        guard let nonce = try? AES.GCM.Nonce(data: nonceData),
              let box = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: ct, tag: tag),
              let pt = try? AES.GCM.open(box, using: keys.key(for: dir), authenticating: h) else { return nil }
        return Opened(direction: dir, seq: seq, plaintext: pt)
    }
}

// MARK: - Séquences et anti-rejeu

public final class SeqGenerator {
    private var last: UInt64
    private let clock: () -> UInt64
    private let lock = NSLock()

    public init(initial: UInt64 = 0, clock: @escaping () -> UInt64 = { UInt64(Date().timeIntervalSince1970 * 1000) }) {
        last = initial
        self.clock = clock
    }

    public func next() -> UInt64 {
        lock.lock(); defer { lock.unlock() }
        let c = clock() * 1000
        last = c > last ? c : last + 1
        return last
    }

    public var current: UInt64 { lock.lock(); defer { lock.unlock() }; return last }
}

public final class ReplayGuard {
    private var seen: [UInt64] = []
    private var seenSet = Set<UInt64>()
    public private(set) var highest: UInt64 = 0
    private let maxAge: UInt64
    private let memory: Int
    private let lock = NSLock()

    public init(maxAgeMs: UInt64 = 48 * 3600 * 1000, memory: Int = 2048) {
        maxAge = maxAgeMs * 1000
        self.memory = memory
    }

    public func accept(_ seq: UInt64) -> Bool {
        lock.lock(); defer { lock.unlock() }
        if seq == 0 || seenSet.contains(seq) { return false }
        if highest > maxAge && seq < highest - maxAge { return false }
        seen.append(seq); seenSet.insert(seq)
        if seen.count > memory { seenSet.remove(seen.removeFirst()) }
        if seq > highest { highest = seq }
        return true
    }

    /// Marque des séquences comme déjà reçues (ex. reçues par push via l'extension de notifications).
    public func preload(_ seqs: [UInt64]) {
        lock.lock(); defer { lock.unlock() }
        for q in seqs where q != 0 && !seenSet.contains(q) {
            seen.append(q); seenSet.insert(q)
            if seen.count > memory { seenSet.remove(seen.removeFirst()) }
        }
    }

    /// Restaure la plus haute séquence vue (persistée entre deux lancements).
    public func restore(highest h: UInt64) {
        lock.lock(); defer { lock.unlock() }
        if h > highest { highest = h }
    }
}
