import Foundation
import HealthKit
import UserNotifications
import WatchKit

/// Mode « Toujours actif » (compte Apple gratuit) : watchOS suspend une app tierce dès qu'elle quitte l'écran,
/// sauf pendant une séance d'entraînement. On ouvre donc une séance HealthKit **sans jamais l'enregistrer**
/// (aucun HKWorkoutBuilder : rien n'apparaît dans Santé ni dans Activité). Tant qu'elle dure, l'app garde
/// sa liaison Bluetooth / Wi-Fi local et affiche notifications et appels, écran éteint.
///
/// Contreparties : consommation de batterie nettement plus forte (capteurs d'entraînement actifs) ;
/// icône d'entraînement affichée ; une seule séance à la fois sur la montre (lancer un entraînement
/// dans l'app Exercice arrête celle-ci : Poignet vous propose alors de la relancer).
///
/// Exige l'autorisation HealthKit dans la signature de l'app : disponible avec l'installeur Mac (Xcode,
/// compte gratuit compris). Une app installée par WatchBridge n'a pas cette autorisation : le mode
/// l'indique clairement au lieu d'échouer en silence.
@MainActor
final class KeepAlive: NSObject, ObservableObject {
    static let shared = KeepAlive()

    @Published private(set) var running = false
    /// Choix de l'utilisateur, mémorisé : la séance est relancée à chaque ouverture de l'app.
    @Published private(set) var wanted = UserDefaults.standard.bool(forKey: "keepAlive")
    @Published private(set) var problem: String?
    @Published private(set) var since: Date?

    private let store = HKHealthStore()
    private var session: HKWorkoutSession?
    /// Arrêt demandé par l'utilisateur (≠ arrêt imposé par le système).
    private var stopping = false

    var available: Bool { HKHealthStore.isHealthDataAvailable() && Self.hasHealthKitEntitlement }

    /// La signature contient-elle l'autorisation HealthKit ? (lue dans le profil embarqué)
    static var hasHealthKitEntitlement: Bool {
        guard let ents = SigningInfo.profile?["Entitlements"] as? [String: Any] else { return true } // simulateur : on laisse essayer
        return ents["com.apple.developer.healthkit"] != nil
    }

    func setWanted(_ on: Bool) async {
        wanted = on
        UserDefaults.standard.set(on, forKey: "keepAlive")
        if on { await start() } else { stop() }
    }

    /// À appeler app au premier plan (watchOS refuse de démarrer une séance en arrière-plan).
    func start() async {
        guard session == nil else { return }
        problem = nil
        guard HKHealthStore.isHealthDataAvailable() else { problem = "Santé indisponible sur cette montre."; return }
        guard Self.hasHealthKitEntitlement else {
            problem = "Cette installation n'a pas l'autorisation Santé (installation par WatchBridge). Utilisez le relais iPhone, ou installez avec l'installeur Mac."
            return
        }
        do {
            try await store.requestAuthorization(toShare: [HKObjectType.workoutType()], read: [])
        } catch {
            problem = "Autorisation Santé refusée : \(error.localizedDescription)"
            return
        }
        guard store.authorizationStatus(for: HKObjectType.workoutType()) == .sharingAuthorized else {
            problem = "Autorisez Poignet dans Réglages › Santé › Apps › Poignet (« Entraînements »)."
            return
        }
        let cfg = HKWorkoutConfiguration()
        cfg.activityType = .other
        cfg.locationType = .indoor // pas de GPS : économise la batterie
        do {
            let s = try HKWorkoutSession(healthStore: store, configuration: cfg)
            adopt(s)
            s.startActivity(with: Date())
        } catch {
            problem = "Démarrage impossible : \(error.localizedDescription)"
        }
    }

    func stop() {
        stopping = true
        session?.end()
        if session == nil { stopping = false }
    }

    /// watchOS relance l'app après un plantage ou un redémarrage pendant une séance : on la récupère.
    func recover() {
        store.recoverActiveWorkoutSession { s, _ in
            Task { @MainActor in
                guard let s else { return }
                self.adopt(s)
                self.running = s.state == .running
                if self.running { self.since = s.startDate ?? Date(); Hub.shared.keepAliveChanged() }
            }
        }
    }

    private func adopt(_ s: HKWorkoutSession) {
        session = s
        s.delegate = self
    }

    fileprivate func changed(to state: HKWorkoutSessionState) {
        switch state {
        case .running:
            running = true; since = Date(); problem = nil
            Hub.shared.note("Toujours actif : démarré")
        case .stopped:
            session?.end() // séance mise en pause par le système : on la termine proprement (rien n'est enregistré)
            return
        case .ended:
            let byUser = stopping
            session = nil; running = false; since = nil; stopping = false
            Hub.shared.note("Toujours actif : arrêté\(byUser ? "" : " par watchOS")")
            if !byUser && wanted { remindRestart() }
        default:
            break
        }
        Hub.shared.keepAliveChanged()
    }

    fileprivate func failed(_ error: Error) {
        problem = "Séance interrompue : \(error.localizedDescription)"
        session = nil; running = false; since = nil; stopping = false
        if wanted { remindRestart() }
        Hub.shared.keepAliveChanged()
    }

    /// L'app ne peut pas relancer la séance seule en arrière-plan : on demande un toucher.
    private func remindRestart() {
        let c = UNMutableNotificationContent()
        c.title = "Poignet en pause"
        c.body = "Le mode Toujours actif s'est arrêté. Touchez pour le relancer."
        c.sound = .default
        c.userInfo = ["kind": "keepalive"]
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "keepalive", content: c, trigger: nil))
    }
}

extension KeepAlive: HKWorkoutSessionDelegate {
    nonisolated func workoutSession(_ workoutSession: HKWorkoutSession, didChangeTo toState: HKWorkoutSessionState, from fromState: HKWorkoutSessionState, date: Date) {
        Task { @MainActor in self.changed(to: toState) }
    }

    nonisolated func workoutSession(_ workoutSession: HKWorkoutSession, didFailWithError error: Error) {
        Task { @MainActor in self.failed(error) }
    }
}

/// Informations de signature lues dans `embedded.mobileprovision` (date d'expiration, autorisations).
enum SigningInfo {
    static let profile: [String: Any]? = {
        guard let url = Bundle.main.url(forResource: "embedded", withExtension: "mobileprovision"),
              let data = try? Data(contentsOf: url),
              let start = data.range(of: Data("<?xml".utf8)),
              let end = data.range(of: Data("</plist>".utf8), in: start.lowerBound..<data.endIndex) else { return nil }
        let plist = data.subdata(in: start.lowerBound..<end.upperBound)
        return (try? PropertyListSerialization.propertyList(from: plist, format: nil)) as? [String: Any]
    }()

    static var expiration: Date? { profile?["ExpirationDate"] as? Date }

    /// Profil de développement « gratuit » : valable 7 jours.
    static var isShortLived: Bool {
        guard let e = expiration, let c = profile?["CreationDate"] as? Date else { return false }
        return e.timeIntervalSince(c) < 10 * 86400
    }

    /// Rappels sur la montre avant l'expiration de l'app (compte gratuit) : la veille et 3 h avant.
    static func scheduleExpiryReminders() {
        let center = UNUserNotificationCenter.current()
        let ids = ["expiry-24h", "expiry-3h"]
        center.removePendingNotificationRequests(withIdentifiers: ids)
        guard isShortLived, let e = expiration else { return }
        let how = "Renouvelez-la : sur le PC, WatchBridge › Installer (iPhone allumé, même Wi-Fi), ou relancez l'installeur Mac. Le relais iPhone, lui, continue de fonctionner."
        for (id, before, title) in [("expiry-24h", 24.0 * 3600, "L'app Poignet expire demain"), ("expiry-3h", 3.0 * 3600, "L'app Poignet expire dans 3 heures")] {
            let at = e.addingTimeInterval(-before)
            guard at > Date() else { continue }
            let c = UNMutableNotificationContent()
            c.title = title
            c.body = how
            c.sound = .default
            let comps = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: at)
            center.add(UNNotificationRequest(identifier: id, content: c, trigger: UNCalendarNotificationTrigger(dateMatching: comps, repeats: false)))
        }
    }
}
