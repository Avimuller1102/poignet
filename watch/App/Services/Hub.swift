import Foundation
import SwiftUI
import UserNotifications
import WatchKit
import PoignetCore

/// Cœur de l'app montre : choisit le canal (Bluetooth, Wi-Fi local), applique les messages du téléphone
/// et conserve l'état affiché. Les messages montants passent par une boîte d'envoi persistante.
@MainActor
final class Hub: ObservableObject {
    static let shared = Hub()

    enum Channel: String { case none = "Hors liaison", ble = "Bluetooth", lan = "Wi-Fi local" }

    // Liaison
    @Published private(set) var paired = SharedStorage.defaults.bool(forKey: "confirmed")
    @Published private(set) var pairing: PairingPayload?
    @Published private(set) var channel: Channel = .none
    @Published private(set) var bleState = "—"
    @Published private(set) var lastContact: Date? = SharedStorage.defaults.object(forKey: "lastContact") as? Date
    @Published private(set) var phoneName = SharedStorage.defaults.string(forKey: "phoneName") ?? ""
    @Published var apnsToken = SharedStorage.defaults.string(forKey: "apnsToken") ?? ""
    @Published private(set) var log: [String] = []

    // Données du téléphone
    @Published private(set) var notifications: [Notif] = []
    @Published private(set) var call: CallEvent?
    @Published private(set) var callLog: [CallLogItem] = []
    @Published private(set) var contacts: [Contact] = []
    @Published private(set) var events: [CalEvent] = []
    @Published private(set) var media = MediaState(on: false)
    @Published private(set) var status: PhoneStatus?
    @Published private(set) var weather: Weather?
    @Published private(set) var nextAlarm: Int64?
    @Published private(set) var phoneRinging = false
    @Published private(set) var camera: CameraState?
    @Published var isActive = false

    private var link: WatchLink?
    private let ble = BLECentral()
    private let lan = LanClient()
    private var lanTask: Task<Void, Never>?
    private var helloSentViaBLE = false
    private var ringTimer: Timer?
    private var contactParts: [Int: [Contact]] = [:]
    private let store = Persist()

    private init() {
        notifications = store.load([Notif].self, "notifs") ?? []
        callLog = store.load([CallLogItem].self, "calllog") ?? []
        contacts = store.load([Contact].self, "contacts") ?? []
        events = store.load([CalEvent].self, "events") ?? []
        weather = store.load(Weather.self, "weather")
        status = store.load(PhoneStatus.self, "status")
        ble.onState = { [weak self] s in Task { @MainActor in self?.bleChanged(s) } }
        ble.onEnvelope = { [weak self] d in Task { @MainActor in self?.receive(d, via: .ble) } }
        rebuildLink()
    }

    // MARK: Jumelage

    func beginPairing() {
        if let existing = SharedStorage.loadMaster() {
            pairing = PairingPayload(master: existing, watchName: WKInterfaceDevice.current().name)
        } else {
            let p = PairingPayload.generate(watchName: WKInterfaceDevice.current().name)
            SharedStorage.saveMaster(p.master)
            pairing = p
        }
        rebuildLink()
        start()
    }

    var verificationCode: String { link?.keys.verificationCode ?? "" }

    func unpair() {
        stop()
        SharedStorage.deleteMaster()
        SharedStorage.defaults.removeObject(forKey: "confirmed")
        SharedStorage.highestReceived = 0
        SharedStorage.lanAddresses = []
        notifications = []; contacts = []; events = []; callLog = []
        store.clear()
        paired = false
        pairing = nil
        link = nil
    }

    private func rebuildLink() {
        guard let keys = SharedStorage.keys else { link = nil; return }
        let outbox = (SharedStorage.defaults.array(forKey: "outbox") as? [Data] ?? []).compactMap { MsgCodec.decode($0) }
        link = WatchLink(keys: keys, highestReceived: SharedStorage.highestReceived, lastSentSeq: SharedStorage.lastSentSeq, outbox: outbox)
    }

    // MARK: Cycle de vie

    func start() {
        // L'extension de notifications a pu recevoir des messages : on reprend sa séquence.
        if SharedStorage.highestReceived > (link?.highestReceived ?? 0) { rebuildLink() }
        guard link != nil else { return }
        for m in SharedStorage.drainInbox() { apply(m, via: .push) }
        ble.start()
        startLanLoop()
    }

    func stop() {
        ble.stop()
        lanTask?.cancel()
        lanTask = nil
        persistLink()
    }

    func setActive(_ active: Bool) {
        isActive = active
        if active { start() } else { stop(); channel = .none }
    }

    // MARK: Envoi

    func send(_ m: Msg) {
        guard let link else { return }
        link.enqueue(m)
        flush()
    }

    private func flush() {
        guard let link else { return }
        if ble.isReady {
            let msgs = link.drainOutbox()
            for (i, m) in msgs.enumerated() where !ble.send(link.seal(m)) {
                link.requeue(Array(msgs[i...]))
                break
            }
        } else if lan.hasCandidates {
            Task { await lanExchange(wait: 0) }
        }
        persistLink()
    }

    private func hello() -> Hello {
        #if DEBUG
        let env = "dev"
        #else
        let env = "prod"
        #endif
        let dev = WKInterfaceDevice.current()
        dev.isBatteryMonitoringEnabled = true
        return Hello(token: apnsToken.isEmpty ? nil : apnsToken, env: env, model: Self.modelIdentifier, os: dev.systemVersion,
                     bat: dev.batteryLevel >= 0 ? Int(dev.batteryLevel * 100) : -1,
                     ver: Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String,
                     calH: SharedStorage.defaults.string(forKey: "calH"), ctH: SharedStorage.defaults.string(forKey: "ctH"))
    }

    static var modelIdentifier: String {
        var u = utsname(); uname(&u)
        return withUnsafePointer(to: &u.machine) { $0.withMemoryRebound(to: CChar.self, capacity: 1) { String(cString: $0) } }
    }

    private func bleChanged(_ s: BLECentral.State) {
        bleState = s.rawValue
        if s == .ready {
            channel = .ble
            guard let link else { return }
            var h = hello(); h.since = link.highestReceived
            _ = ble.send(link.seal(.hello(h)))
            flush()
            note("Bluetooth connecté")
        } else if channel == .ble {
            channel = lan.hasCandidates ? .lan : .none
        }
    }

    // MARK: Wi-Fi local (long-polling tant que l'app est active)

    private func startLanLoop() {
        guard lanTask == nil else { return }
        lanTask = Task { [weak self] in
            var backoff = Backoff(baseSeconds: 2, maxSeconds: 60)
            var first = true
            while !Task.isCancelled {
                guard let self else { return }
                if self.ble.isReady || !self.lan.hasCandidates {
                    try? await Task.sleep(nanoseconds: 5_000_000_000)
                    continue
                }
                let ok = await self.lanExchange(wait: first ? 0 : 20)
                first = false
                if ok { backoff.reset() } else { try? await Task.sleep(nanoseconds: UInt64(backoff.next() * 1e9)) }
            }
        }
    }

    /// Un échange HTTP : envoie hello/ack + boîte d'envoi, reçoit la file du téléphone.
    @discardableResult
    func lanExchange(wait: Int) async -> Bool {
        guard let link else { return false }
        let (body, carried) = link.lanRequest(hello: channel != .lan ? hello() : nil)
        do {
            let resp = try await lan.exchange(body, wait: wait)
            if channel != .ble { channel = .lan }
            for m in link.lanResponse(resp) { apply(m, via: .lan) }
            persistLink()
            return true
        } catch {
            link.requeue(carried)
            if channel == .lan { channel = .none; note("Wi-Fi local perdu") }
            persistLink()
            return false
        }
    }

    /// Rafraîchissement en arrière-plan (WKApplicationRefreshBackgroundTask) : un échange rapide.
    func backgroundRefresh() async {
        guard link != nil, lan.hasCandidates else { return }
        await lanExchange(wait: 0)
        await HealthSync.shared.syncIfEnabled()
    }

    // MARK: Réception

    private func receive(_ envelope: Data, via: LinkTransport) {
        guard let link, let r = link.receive(envelope) else { return }
        apply(r.msg, via: via)
        if via == .ble { _ = ble.send(link.seal(.ack(Ack(upTo: link.highestReceived)))) }
        persistLink()
    }

    /// Message reçu par push (extension ou app réveillée).
    func receivePush(_ userInfo: [AnyHashable: Any]) {
        guard let link, let e = userInfo["e"] as? String, let d = B64URL.decode(e), let r = link.receive(d) else { return }
        apply(r.msg, via: .push)
        persistLink()
    }

    func apply(_ m: Msg, via: LinkTransport) {
        markContact()
        switch m {
        case .welcome(let w):
            if let lanList = w.lan, !lanList.isEmpty { SharedStorage.lanAddresses = lanList }
            if let p = w.phone { phoneName = p; SharedStorage.defaults.set(p, forKey: "phoneName") }
            if !paired { paired = true; SharedStorage.defaults.set(true, forKey: "confirmed"); note("Jumelage confirmé") }
        case .notif(let n):
            notifications.removeAll { $0.id == n.id }
            notifications.insert(n, at: 0)
            if notifications.count > 100 { notifications.removeLast(notifications.count - 100) }
            store.save(notifications, "notifs")
            if via != .push {
                Notifier.present(n)
                if isActive && n.silent != true { WKInterfaceDevice.current().play(.notification) }
            }
        case .remove(let r):
            notifications.removeAll { $0.id == r.id }
            store.save(notifications, "notifs")
            Notifier.remove([r.id])
        case .sync(let s):
            let ids = Set(s.ids)
            notifications.removeAll { !ids.contains($0.id) }
            store.save(notifications, "notifs")
            Notifier.reconcile(activeIds: ids)
        case .status(let s):
            status = s; store.save(s, "status")
        case .call(let c):
            handleCall(c, via: via)
        case .calllog(let l):
            callLog = l.items; store.save(l.items, "calllog")
        case .contacts(let c):
            contactParts[c.part] = c.items
            if contactParts.count == c.of {
                contacts = (0..<c.of).flatMap { contactParts[$0] ?? [] }
                contactParts = [:]
                store.save(contacts, "contacts")
                SharedStorage.defaults.set(c.h, forKey: "ctH")
            }
        case .cal(let c):
            events = c.ev; store.save(c.ev, "events")
            SharedStorage.defaults.set(c.h, forKey: "calH")
            Notifier.schedule(events: c.ev, alarm: nextAlarm)
        case .alarm(let a):
            nextAlarm = a.at
            Notifier.schedule(events: events, alarm: a.at)
        case .media(let s):
            media = s
        case .weather(let w):
            weather = w; store.save(w, "weather")
        case .findwatch:
            if via != .push { Notifier.findWatch() }
            ringWrist(times: 8)
        case .ring(let r):
            phoneRinging = r.on
        case .cam(let c):
            camera = c
        default:
            break
        }
    }

    private func handleCall(_ c: CallEvent, via: LinkTransport) {
        switch c.state {
        case "ringing", "active", "dialing":
            call = c
            if c.state == "ringing" {
                if via != .push { Notifier.presentCall(c) }
                if isActive { ringWrist(times: 30) }
            } else {
                stopRinging()
            }
        default:
            if call?.cid == c.cid { call = nil }
            stopRinging()
            Notifier.remove(["call-\(c.cid)"])
            if c.state == "missed" { Notifier.presentCall(c) }
            send(.req(DataRequest(what: "calllog")))
        }
    }

    /// Vibrations répétées tant que l'app est au premier plan (watchOS interdit les vibrations en continu en arrière-plan).
    func ringWrist(times: Int) {
        stopRinging()
        var n = 0
        ringTimer = Timer.scheduledTimer(withTimeInterval: 1.6, repeats: true) { [weak self] t in
            WKInterfaceDevice.current().play(.notification)
            n += 1
            if n >= times { t.invalidate(); Task { @MainActor in self?.ringTimer = nil } }
        }
    }

    func stopRinging() { ringTimer?.invalidate(); ringTimer = nil }

    // MARK: Commandes utilisateur

    func reply(to n: Notif, text: String) {
        guard let a = n.acts?.first(where: { $0.input == true }) else { return }
        send(.action(RunAction(id: n.id, i: a.i, text: text)))
        WKInterfaceDevice.current().play(.success)
    }

    func run(_ a: NotifAction, on n: Notif) { send(.action(RunAction(id: n.id, i: a.i))) }

    func dismiss(_ n: Notif) {
        notifications.removeAll { $0.id == n.id }
        store.save(notifications, "notifs")
        Notifier.remove([n.id])
        send(.dismiss(Dismiss(id: n.id)))
    }

    func clearAll() {
        let ids = notifications.map(\.id)
        notifications.removeAll()
        store.save(notifications, "notifs")
        Notifier.remove(ids)
        ids.forEach { send(.dismiss(Dismiss(id: $0))) }
    }

    func callCommand(_ cmd: String, number: String? = nil, text: String? = nil) {
        send(.callcmd(CallCmd(cmd: cmd, cid: call?.cid, num: number ?? call?.num, text: text)))
        if cmd == "accept" || cmd == "reject" || cmd == "end" { stopRinging() }
        if cmd == "reject" || cmd == "end" { call = nil }
    }

    func dial(_ number: String) { send(.callcmd(CallCmd(cmd: "dial", num: number))) }

    func note(_ s: String) {
        let f = DateFormatter(); f.dateFormat = "HH:mm:ss"
        log.insert("\(f.string(from: Date())) \(s)", at: 0)
        if log.count > 80 { log.removeLast() }
    }

    private func markContact() {
        lastContact = Date()
        SharedStorage.defaults.set(lastContact, forKey: "lastContact")
    }

    private func persistLink() {
        guard let link else { return }
        SharedStorage.highestReceived = max(SharedStorage.highestReceived, link.highestReceived)
        SharedStorage.lastSentSeq = link.lastSentSeq
        SharedStorage.defaults.set(link.outbox.map { MsgCodec.encode($0) }, forKey: "outbox")
    }
}

/// Petite persistance JSON dans le conteneur partagé.
struct Persist {
    private var dir: URL { SharedStorage.containerURL.appendingPathComponent("cache", isDirectory: true) }

    func save<T: Encodable>(_ v: T, _ name: String) {
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        if let d = try? JSONEncoder().encode(v) {
            try? d.write(to: dir.appendingPathComponent("\(name).json"), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        }
    }

    func load<T: Decodable>(_ t: T.Type, _ name: String) -> T? {
        guard let d = try? Data(contentsOf: dir.appendingPathComponent("\(name).json")) else { return nil }
        return try? JSONDecoder().decode(t, from: d)
    }

    func clear() { try? FileManager.default.removeItem(at: dir) }
}
