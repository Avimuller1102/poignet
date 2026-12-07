import Foundation

/// Client HTTP local : seule API réseau ouverte aux apps watchOS hors session audio (URLSession).
/// Fonctionne si la montre et le téléphone partagent un Wi-Fi, ou si la montre est connectée au point
/// d'accès du téléphone (cas typique en déplacement avec une montre GPS sans cellulaire).
final class LanClient {
    static let port = 47320
    private let session: URLSession
    private var preferred: String?

    init() {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 35
        cfg.timeoutIntervalForResource = 40
        cfg.waitsForConnectivity = false
        cfg.allowsCellularAccess = false // jamais via le réseau cellulaire (adresse locale uniquement)
        session = URLSession(configuration: cfg)
    }

    var candidates: [String] {
        var list = SharedStorage.lanAddresses
        let manual = SharedStorage.manualAddress.trimmingCharacters(in: .whitespaces)
        if !manual.isEmpty { list.insert(manual.contains(":") ? manual : "\(manual):\(Self.port)", at: 0) }
        if let p = preferred, let i = list.firstIndex(of: p) { list.remove(at: i); list.insert(p, at: 0) }
        var seen = Set<String>()
        return list.filter { seen.insert($0).inserted }
    }

    var hasCandidates: Bool { !candidates.isEmpty }

    enum LanError: Error { case noAddress, unauthorized, http(Int) }

    /// Poste un lot d'enveloppes ; `wait` = secondes de long-polling côté téléphone.
    func exchange(_ body: Data, wait: Int) async throws -> Data {
        let addrs = candidates
        guard !addrs.isEmpty else { throw LanError.noAddress }
        var lastError: Error = LanError.noAddress
        for a in addrs {
            guard let url = URL(string: "http://\(a)/v1/x") else { continue }
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            req.httpBody = body
            req.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
            req.setValue(String(wait), forHTTPHeaderField: "X-Wait")
            req.timeoutInterval = TimeInterval(wait + 8)
            do {
                let (data, resp) = try await session.data(for: req)
                let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
                if code == 200 { preferred = a; return data }
                lastError = code == 401 ? LanError.unauthorized : LanError.http(code)
            } catch {
                lastError = error
                if (error as? URLError)?.code == .cancelled { throw error }
            }
        }
        throw lastError
    }
}
