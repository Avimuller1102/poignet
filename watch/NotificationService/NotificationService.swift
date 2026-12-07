import UserNotifications
import PoignetCore

/// Déchiffre le push APNs (champ "e" = enveloppe AES-GCM) avant affichage.
/// Apple ne voit jamais le contenu : seulement « Poignet — Nouvelle notification ».
final class NotificationService: UNNotificationServiceExtension {
    private var handler: ((UNNotificationContent) -> Void)?
    private var best: UNMutableNotificationContent?

    override func didReceive(_ request: UNNotificationRequest, withContentHandler contentHandler: @escaping (UNNotificationContent) -> Void) {
        handler = contentHandler
        let content = (request.content.mutableCopy() as? UNMutableNotificationContent) ?? UNMutableNotificationContent()
        best = content
        guard let keys = SharedStorage.keys,
              let e = request.content.userInfo["e"] as? String, let data = B64URL.decode(e),
              let opened = Envelope.open(keys, expected: .phoneToWatch, data),
              let msg = MsgCodec.decode(opened.plaintext) else {
            content.body = "Notification illisible — rejumelez la montre dans Poignet."
            return contentHandler(content)
        }
        // Déjà livré par Bluetooth ou Wi-Fi (l'app était ouverte) : on remplace sans sonner ni vibrer.
        let alreadyDelivered = opened.seq <= SharedStorage.highestReceived
        // Ne pas avancer l'accusé de réception ici (voir WatchLink) : on note seulement la séquence.
        SharedStorage.notePushSeen(opened.seq)
        if !alreadyDelivered { SharedStorage.appendInbox(msg) } // traité par l'app à sa prochaine ouverture

        switch msg {
        case .notif(let n):
            content.title = n.title?.isEmpty == false ? n.title! : n.app
            content.subtitle = n.title?.isEmpty == false ? n.app : ""
            content.body = n.body ?? ""
            content.threadIdentifier = n.pkg
            content.categoryIdentifier = NotificationText.category(for: n)
            content.userInfo = NotificationText.userInfo(for: n)
            if let img = n.img, let d = B64URL.decode(img), let att = attachment(d, id: n.id) { content.attachments = [att] }
            if n.silent == true { content.sound = nil; content.interruptionLevel = .passive }
        case .call(let c):
            content.title = NotificationText.callTitle(c)
            content.subtitle = c.num ?? ""
            content.body = NotificationText.callBody(c)
            content.threadIdentifier = "calls"
            content.categoryIdentifier = c.state == "ringing" ? (c.canAnswer == false ? "CALL_INFO" : "CALL") : "MISSED"
            content.userInfo = ["cid": c.cid, "num": c.num ?? "", "kind": "call"]
            if c.state == "ringing" { content.interruptionLevel = .timeSensitive; content.sound = .default }
            if let p = c.photo, let d = B64URL.decode(p), let att = attachment(d, id: c.cid) { content.attachments = [att] }
        case .findwatch:
            content.title = "Votre téléphone vous cherche"
            content.body = "Poignet fait sonner la montre."
            content.interruptionLevel = .timeSensitive
            content.sound = .default
        default:
            content.title = "Poignet"
            content.body = "Mise à jour reçue"
        }
        if alreadyDelivered { content.sound = nil; content.interruptionLevel = .passive }
        contentHandler(content)
    }

    override func serviceExtensionTimeWillExpire() {
        if let h = handler, let b = best { h(b) }
    }

    private func attachment(_ data: Data, id: String) -> UNNotificationAttachment? {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("pgn-\(id).jpg")
        guard (try? data.write(to: url)) != nil else { return nil }
        return try? UNNotificationAttachment(identifier: id, url: url, options: nil)
    }
}
