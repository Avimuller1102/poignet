import SwiftUI
import UserNotifications
import WatchKit
import PoignetCore

@main
struct PoignetApp: App {
    @WKApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @StateObject private var hub = Hub.shared
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(hub)
                .environmentObject(HealthSync.shared)
        }
        .onChange(of: phase) { _, p in hub.setActive(p == .active) }
    }
}

@MainActor
final class AppDelegate: NSObject, WKApplicationDelegate, UNUserNotificationCenterDelegate {
    func applicationDidFinishLaunching() {
        let center = UNUserNotificationCenter.current()
        center.delegate = self
        Notifier.registerCategories()
        center.requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in
            Task { @MainActor in WKApplication.shared().registerForRemoteNotifications() }
        }
        scheduleRefresh()
        SigningInfo.scheduleExpiryReminders()
    }

    /// Relance par watchOS pendant une séance « Toujours actif » (plantage, redémarrage de l'app).
    func handleActiveWorkoutRecovery() {
        KeepAlive.shared.recover()
    }

    func didRegisterForRemoteNotifications(withDeviceToken deviceToken: Data) {
        let hex = deviceToken.map { String(format: "%02x", $0) }.joined()
        if hex != Hub.shared.apnsToken {
            Hub.shared.apnsToken = hex
            SharedStorage.defaults.set(hex, forKey: "apnsToken")
            Hub.shared.note("Jeton push obtenu")
            Hub.shared.sendHello() // le téléphone doit connaître le nouveau jeton sans attendre la prochaine connexion
        }
    }

    func didFailToRegisterForRemoteNotificationsWithError(_ error: Error) {
        // Équipe de développement gratuite : pas de push. L'app fonctionne alors uniquement ouverte.
        Hub.shared.note("Push indisponible : \(error.localizedDescription)")
    }

    /// Push silencieux : retrait de notification, nouvelles adresses du téléphone, fin d'appel.
    func didReceiveRemoteNotification(_ userInfo: [AnyHashable: Any]) async -> WKBackgroundFetchResult {
        Hub.shared.receivePush(userInfo)
        return .newData
    }

    // MARK: Rafraîchissement en arrière-plan (budget limité par watchOS, ~4 par heure au mieux)

    private func scheduleRefresh() {
        WKApplication.shared().scheduleBackgroundRefresh(withPreferredDate: Date().addingTimeInterval(20 * 60), userInfo: nil) { _ in }
    }

    func handle(_ backgroundTasks: Set<WKRefreshBackgroundTask>) {
        for task in backgroundTasks {
            if let t = task as? WKApplicationRefreshBackgroundTask {
                Task { @MainActor in
                    await Hub.shared.backgroundRefresh()
                    self.scheduleRefresh()
                    t.setTaskCompletedWithSnapshot(false)
                }
            } else {
                task.setTaskCompletedWithSnapshot(false)
            }
        }
    }

    // MARK: Notifications

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        let info = notification.request.content.userInfo
        await MainActor.run {
            if info["e"] != nil { Hub.shared.receivePush(info) }
            Hub.shared.absorbInbox() // contenu déjà déchiffré par l'extension
        }
        // Appel entrant app ouverte : l'écran d'appel plein écran remplace la bannière.
        if (info["kind"] as? String) == "call", await MainActor.run(body: { Hub.shared.call != nil }) { return [] }
        return [.banner, .sound, .list]
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        let info = response.notification.request.content.userInfo
        let text = (response as? UNTextInputNotificationResponse)?.userText
        let action = response.actionIdentifier
        await MainActor.run {
            let hub = Hub.shared
            let id = info["id"] as? String ?? response.notification.request.identifier
            let num = info["num"] as? String
            switch action {
            case "reply":
                if let i = info["reply"] as? Int, i >= 0, let t = text { hub.send(.action(RunAction(id: id, i: i, text: t))) }
            case "read":
                if let i = info["read"] as? Int, i >= 0 { hub.send(.action(RunAction(id: id, i: i))) } else { hub.send(.read(MarkRead(id: id))) }
            case UNNotificationDismissActionIdentifier:
                hub.send(.dismiss(Dismiss(id: id)))
            case "accept":
                hub.send(.callcmd(CallCmd(cmd: "accept", cid: info["cid"] as? String)))
            case "reject":
                hub.send(.callcmd(CallCmd(cmd: "reject", cid: info["cid"] as? String)))
            case "sms":
                if let n = num, !n.isEmpty, let t = text { hub.send(.callcmd(CallCmd(cmd: "sms", cid: info["cid"] as? String, num: n, text: t))) }
            case "callback":
                if let n = num, !n.isEmpty { hub.dial(n) }
            default:
                break
            }
        }
        // Si l'app n'est pas active, on tente tout de suite un envoi Wi-Fi local ; sinon la boîte d'envoi attend.
        _ = await Hub.shared.lanExchange(wait: 0)
    }
}
