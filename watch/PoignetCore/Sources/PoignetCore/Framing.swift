import Foundation

/// Fragmentation BLE : [drapeaux][id message][données] — identique au côté Kotlin.
public enum Chunker {
    public static let more: UInt8 = 0x01
    public static let first: UInt8 = 0x02
    public static let headerSize = 2

    public static func split(_ data: Data, maxLen: Int, msgId: UInt8) -> [Data] {
        precondition(maxLen > headerSize)
        let room = maxLen - headerSize
        let bytes = [UInt8](data)
        var out: [Data] = []
        var off = 0
        repeat {
            let n = min(room, bytes.count - off)
            var flags: UInt8 = 0
            if off + n < bytes.count { flags |= more }
            if off == 0 { flags |= first }
            out.append(Data([flags, msgId] + bytes[off..<(off + n)]))
            off += n
        } while off < bytes.count
        return out
    }
}

public final class Reassembler {
    private var buffer = Data()
    private var current: Int = -1
    private let maxSize: Int

    public init(maxSize: Int = 512 * 1024) { self.maxSize = maxSize }

    public func push(_ chunk: Data) -> Data? {
        let c = [UInt8](chunk)
        guard c.count >= Chunker.headerSize else { return nil }
        let flags = c[0], id = Int(c[1])
        if flags & Chunker.first != 0 {
            buffer = Data(); current = id
        } else if id != current {
            buffer = Data(); current = -1
            return nil
        }
        guard current >= 0 else { return nil }
        buffer.append(contentsOf: c[2...])
        if buffer.count > maxSize { buffer = Data(); current = -1; return nil }
        if flags & Chunker.more == 0 {
            let out = buffer
            buffer = Data(); current = -1
            return out
        }
        return nil
    }
}

/// Lot pour HTTP local : suite de [u32 BE longueur][enveloppe].
public enum Batch {
    public static func encode(_ items: [Data]) -> Data {
        var out = Data()
        for it in items {
            withUnsafeBytes(of: UInt32(it.count).bigEndian) { out.append(contentsOf: $0) }
            out.append(it)
        }
        return out
    }

    public static func decode(_ data: Data, maxItems: Int = 1000) -> [Data]? {
        let b = [UInt8](data)
        var out: [Data] = []
        var off = 0
        while off < b.count {
            guard b.count - off >= 4, out.count < maxItems else { return nil }
            let len = Int(b[off]) << 24 | Int(b[off + 1]) << 16 | Int(b[off + 2]) << 8 | Int(b[off + 3])
            off += 4
            guard len <= b.count - off else { return nil }
            out.append(Data(b[off..<(off + len)]))
            off += len
        }
        return out
    }
}

/// Temporisation exponentielle avec gigue.
public struct Backoff {
    public private(set) var attempts = 0
    let base: Double, cap: Double

    public init(baseSeconds: Double = 1, maxSeconds: Double = 300) { base = baseSeconds; cap = maxSeconds }

    public mutating func next(random: Double = Double.random(in: 0...1)) -> Double {
        let exp = min(base * pow(2, Double(min(attempts, 20))), cap)
        attempts += 1
        return max(base / 2, exp * (0.8 + 0.4 * random))
    }

    public mutating func reset() { attempts = 0 }
}
