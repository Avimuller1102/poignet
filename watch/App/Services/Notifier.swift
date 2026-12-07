import Foundation
import UserNotifications
import PoignetCore

/// Notifications locales (quand le message arrive par Bluetooth ou Wi-Fi) et catégories d'actions
/// communes avec les push. L'identifiant système = identifiant Poignet : un même message reçu par
/// deux canaux remplace la notification au lieu de la doubler.
enum Notifier {
    static func registerCategories() {
        let reply = UNTextInputNotificationAction(identifier: "reply", title: "Répondre", options: [], textInputButtonTitle: "Envoyer", textInputPlaceholder: "Message")
        let read = UNNotificationAction(identifier: "read", title: "Marquer comme lu", options: [])
        let accept = UNNotificationAction(identifier: "accept", title: "Décrocher", options: [])
        let reject = UNNotificationAction(identifier: "reject", title: "Refuser", options: [.destructive])
        let sms = UNTextInputNotificationAction(identifier: "sms", title: "Répondre par SMS", options: [], textInputButtonTitle: "Envoyer", textInputPlaceholder: "Message")
        let callback = UNNotificationAction(identifier: "callback", title: "Rappeler", options: [])
        let opts: UNNotificationCategoryOptions = [.customDismissAction]
        UNUserNotificationCenter.current().setNotificationCategories([
            UNNotificationCategory(identifier: "REPLY", actions: [reply, read], intentIdentifiers: [], options: opts),
            UNNotificationCategory(identifier: "ACTIONS", actions: [read], intentIdentifiers: [], options: opts),
            UNNotificationCategory(identifier: "PLAIN", actions: [], intentIdentifiers: [], options: opts),
            UNNotificationCategory(identifier: "CALL", actions: [accept, reject, sms], intentIdentifiers: [], options: []),
            UNNotificationCategory(identifier: "CALL_INFO", actions: [reject], intentIdentifiers: [], options: []),
            UNNotificationCategory(identifier: "MISSED", actions: [callback, sms], intentIdentifiers: [], options: []),
        ])
    }

    static func present(_ n: Notif) {
        let c = UNMutableNotificationContent()
        c.title = n.title?.isEmpty == false ? n.title! : n.app
        c.subtitle = n.title?.isEmpty == false ? n.app : ""
        c.body = n.body ?? ""
        c.threadIdentifier = n.pkg
        c.categoryIdentifier = NotificationText.category(for: n)
        c.userInfo = NotificationText.userInfo(for: n)
        if n.silent == true { c.interruptionLevel = .passive } else { c.sound = .default }
        if let img = n.img, let d = B64URL.decode(img) {
            let url = FileManager.default.temporaryDirectory.appendingPathComponent("pgn-\(n.id).jpg")
            if (try? d.write(to: url)) != nil, let a = try? UNNotificationAttachment(identifier: n.id, url: url) { c.attachments = [a] }
        }
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: n.id, content: c, trigger: nil))
    }

    static func presentCall(_ call: CallEvent) {
        let c = UNMutableNotificationContent()
        c.title = NotificationText.callTitle(call)
        c.subtitle = call.num ?? ""
        c.body = NotificationText.callBody(call)
        c.threadIdentifier = "calls"
        c.userInfo = ["cid": call.cid, "num": call.num ?? "", "kind": "call"]
        if call.state == "ringing" {
            c.categoryIdentifier = call.canAnswer == false ? "CALL_INFO" : "CALL"
            c.interruptionLevel = .timeSensitive
            c.sound = .default
        } else {
            c.categoryIdentifier = "MISSED"
        }
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "call-\(call.cid)", content: c, trigger: nil))
    }

    static func remove(_ ids: [String]) {
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: ids)
        UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: ids)
    }

    /// Retire les notifications livrées qui n'existent plus sur le téléphone.
    static func reconcile(activeIds: Set<String>) {
        UNUserNotificationCenter.current().getDeliveredNotifications { list in
            let stale = list.filter { ($0.request.content.userInfo["kind"] as? String) == "notif" && !activeIds.contains($0.request.identifier) }
            remove(stale.map(\.request.identifier))
        }
    }

    static func findWatch() {
        let c = UNMutableNotificationContent()
        c.title = "Votre téléphone vous cherche"
        c.body = "Demande envoyée depuis Poignet sur Android."
        c.sound = .default
        c.interruptionLevel = .timeSensitive
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "findwatch", content: c, trigger: nil))
    }

    /// Rappels du calendrier et vibration de l'alarme du téléphone, planifiés localement sur la montre
    /// (fonctionnent même hors de portée du téléphone). watchOS limite à 64 notifications planifiées.
    static func schedule(events: [CalEvent], alarm: Int64?) {
        let center = UNUserNotificationCenter.current()
        center.getPendingNotificationRequests { pending in
            center.removePendingNotificationRequests(withIdentifiers: pending.map(\.identifier).filter { $0.hasPrefix("cal-") || $0 == "alarm" })
            let now = Date()
            var reqs: [UNNotificationRequest] = []
            for ev in events {
                for m in ev.rm ?? [] {
                    let fire = Date(timeIntervalSince1970: Double(ev.s) / 1000).addingTimeInterval(TimeInterval(-60 * m))
                    guard fire > now else { continue }
                    let c = UNMutableNotificationContent()
                    c.title = ev.title
                    let f = DateFormatter(); f.locale = Locale(identifier: "fr_FR"); f.timeStyle = .short; f.dateStyle = .none
                    c.body = (ev.ad == true ? "Toute la journée" : f.string(from: Date(timeIntervalSince1970: Double(ev.s) / 1000))) + ((ev.loc?.isEmpty == false) ? " · \(ev.loc!)" : "")
                    c.sound = .default
                    c.threadIdentifier = "calendar"
                    let comps = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: fire)
                    reqs.append(UNNotificationRequest(identifier: "cal-\(ev.k)-\(m)", content: c, trigger: UNCalendarNotificationTrigger(dateMatching: comps, repeats: false)))
                }
            }
            reqs.sort { ($0.trigger as? UNCalendarNotificationTrigger)?.nextTriggerDate() ?? .distantFuture < ($1.trigger as? UNCalendarNotificationTrigger)?.nextTriggerDate() ?? .distantFuture }
            for r in reqs.prefix(40) { center.add(r) }
            if let a = alarm, UserDefaults.standard.object(forKey: "wristAlarm") as? Bool ?? true {
                let d = Date(timeIntervalSince1970: Double(a) / 1000)
                if d > now {
                    let c = UNMutableNotificationContent()
                    c.title = "Réveil"
                    c.body = "Alarme du téléphone"
                    c.sound = .default
                    c.interruptionLevel = .timeSensitive
                    let comps = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: d)
                    center.add(UNNotificationRequest(identifier: "alarm", content: c, trigger: UNCalendarNotificationTrigger(dateMatching: comps, repeats: false)))
                }
            }
        }
    }
}
