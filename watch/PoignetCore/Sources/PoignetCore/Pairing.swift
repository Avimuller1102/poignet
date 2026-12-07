import Foundation
#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif

/// Contenu du QR code de jumelage affiché par la montre (format identique au côté Kotlin).
public struct PairingPayload: Equatable {
    public let master: Data
    public let watchName: String

    public init(master: Data, watchName: String) {
        self.master = master
        self.watchName = watchName
    }

    /// Nouveau secret maître aléatoire (générateur cryptographique du système).
    public static func generate(watchName: String) -> PairingPayload {
        let k = SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) }
        return PairingPayload(master: k, watchName: watchName)
    }

    public var qrString: String {
        "pgn1." + B64URL.encode(master) + "." + B64URL.encode(Data(watchName.utf8))
    }

    public var manualCode: String {
        let body = Base32.encode(master)
        let check = String(Base32.encode(sha256(master).prefix(3)).prefix(4))
        let all = Array(body + check)
        return stride(from: 0, to: all.count, by: 4).map { String(all[$0..<min($0 + 4, all.count)]) }.joined(separator: "-")
    }

    public static func parse(_ text: String) -> PairingPayload? {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.hasPrefix("pgn1.") {
            let parts = t.split(separator: ".", omittingEmptySubsequences: false).map(String.init)
            guard parts.count >= 2, let key = B64URL.decode(parts[1]), key.count == 32 else { return nil }
            var name = "Apple Watch"
            if parts.count > 2, let n = B64URL.decode(parts[2]), let s = String(data: n, encoding: .utf8), !s.isEmpty { name = s }
            return PairingPayload(master: key, watchName: name)
        }
        // Chiffres absents de l'alphabet Base32, souvent tapés à la place de lettres : 0→O, 1→I, 8→B.
        let compact = String(t.uppercased().filter { $0.isLetter || $0.isNumber }.map { c -> Character in
            switch c { case "0": return "O"; case "1": return "I"; case "8": return "B"; default: return c }
        })
        guard compact.count == 56, let key = Base32.decode(String(compact.prefix(52))), key.count == 32 else { return nil }
        let check = String(Base32.encode(sha256(key).prefix(3)).prefix(4))
        guard check == String(compact.suffix(4)) else { return nil }
        return PairingPayload(master: key, watchName: "Apple Watch")
    }
}

public enum Base32 {
    static let alphabet = Array("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567")

    public static func encode(_ data: Data) -> String {
        var out = ""
        var buffer = 0, bits = 0
        for b in data {
            buffer = (buffer << 8) | Int(b)
            bits += 8
            while bits >= 5 {
                out.append(alphabet[(buffer >> (bits - 5)) & 31])
                bits -= 5
            }
            buffer &= (1 << bits) - 1
        }
        if bits > 0 { out.append(alphabet[(buffer << (5 - bits)) & 31]) }
        return out
    }

    public static func decode(_ s: String) -> Data? {
        var out = Data()
        var buffer = 0, bits = 0
        for ch in s {
            guard let v = alphabet.firstIndex(of: ch) else { return nil }
            buffer = (buffer << 5) | v
            bits += 5
            if bits >= 8 {
                out.append(UInt8((buffer >> (bits - 8)) & 0xff))
                bits -= 8
            }
            buffer &= (1 << bits) - 1
        }
        return out
    }
}
