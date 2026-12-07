import Foundation
import Security
import PoignetCore

/// Stockage partagé entre l'app montre et l'extension de notifications :
///  - secret de jumelage dans le Trousseau (groupe d'accès partagé, jamais synchronisé iCloud) ;
///  - petit état (séquences, identifiants vus) dans le conteneur App Group.
enum SharedStorage {
    static let keychainService = "poignet.pairing"

    static var keychainGroup: String? { Bundle.main.object(forInfoDictionaryKey: "PoignetKeychainGroup") as? String }
    static var appGroup: String? { Bundle.main.object(forInfoDictionaryKey: "PoignetAppGroup") as? String }

    static var defaults: UserDefaults {
        if let g = appGroup, let d = UserDefaults(suiteName: g) { return d }
        return .standard
    }

    static var containerURL: URL {
        if let g = appGroup, let u = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: g) { return u }
        return FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
    }

    private static func query() -> [String: Any] {
        var q: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: "master",
            kSecAttrSynchronizable as String: false,
        ]
        if let g = keychainGroup { q[kSecAttrAccessGroup as String] = g }
        return q
    }

    static func saveMaster(_ data: Data) {
        SecItemDelete(query() as CFDictionary)
        var q = query()
        q[kSecValueData as String] = data
        // Disponible après le premier déverrouillage : l'extension peut déchiffrer montre verrouillée au poignet.
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let status = SecItemAdd(q as CFDictionary, nil)
        if status != errSecSuccess, keychainGroup != nil {
            // Groupe de trousseau non provisionné (équipe gratuite) : repli sans groupe.
            q.removeValue(forKey: kSecAttrAccessGroup as String)
            SecItemAdd(q as CFDictionary, nil)
        }
    }

    static func loadMaster() -> Data? {
        for withGroup in [true, false] {
            var q = query()
            if !withGroup { q.removeValue(forKey: kSecAttrAccessGroup as String) }
            q[kSecReturnData as String] = true
            q[kSecMatchLimit as String] = kSecMatchLimitOne
            var out: AnyObject?
            if SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data, d.count == 32 { return d }
        }
        return nil
    }

    static func deleteMaster() {
        SecItemDelete(query() as CFDictionary)
        var q = query(); q.removeValue(forKey: kSecAttrAccessGroup as String)
        SecItemDelete(q as CFDictionary)
    }

    static var keys: PairKeys? { loadMaster().flatMap { PairKeys(master: $0) } }

    // Séquences persistées (anti-rejeu partagé app + extension)
    static var highestReceived: UInt64 {
        get { UInt64(defaults.string(forKey: "highestReceived") ?? "0") ?? 0 }
        set { defaults.set(String(newValue), forKey: "highestReceived") }
    }

    static var lastSentSeq: UInt64 {
        get { UInt64(defaults.string(forKey: "lastSentSeq") ?? "0") ?? 0 }
        set { defaults.set(String(newValue), forKey: "lastSentSeq") }
    }

    /// Séquences reçues par push (extension ou app réveillée) : préchargées dans l'anti-doublon de l'app,
    /// sans avancer l'accusé de réception (voir WatchLink).
    static var pushSeen: [UInt64] {
        get { (defaults.stringArray(forKey: "pushSeen") ?? []).compactMap { UInt64($0) } }
        set { defaults.set(newValue.suffix(512).map { String($0) }, forKey: "pushSeen") }
    }

    static func notePushSeen(_ seq: UInt64) {
        var l = pushSeen
        if !l.contains(seq) { l.append(seq); pushSeen = l }
    }

    /// Efface tout l'état de liaison (dissociation).
    static func resetLinkState() {
        for k in ["highestReceived", "lastSentSeq", "pushSeen", "lan", "inbox", "outbox", "calH", "ctH", "confirmed", "phoneName", "lastContact"] {
            defaults.removeObject(forKey: k)
        }
    }

    /// Adresses du téléphone sur le réseau local, apprises via Bluetooth, push ou saisie manuelle.
    static var lanAddresses: [String] {
        get { defaults.stringArray(forKey: "lan") ?? [] }
        set { defaults.set(newValue, forKey: "lan") }
    }

    static var manualAddress: String {
        get { defaults.string(forKey: "lanManual") ?? "" }
        set { defaults.set(newValue, forKey: "lanManual") }
    }

    /// Dernier message reçu par push (l'extension le dépose pour l'app).
    static func appendInbox(_ m: Msg) {
        var inbox = defaults.array(forKey: "inbox") as? [Data] ?? []
        inbox.append(MsgCodec.encode(m))
        if inbox.count > 50 { inbox.removeFirst(inbox.count - 50) }
        defaults.set(inbox, forKey: "inbox")
    }

    static func drainInbox() -> [Msg] {
        let inbox = defaults.array(forKey: "inbox") as? [Data] ?? []
        defaults.removeObject(forKey: "inbox")
        return inbox.compactMap { MsgCodec.decode($0) }
    }
}

/// Présentation commune (app et extension) d'un message en notification système.
enum NotificationText {
    static func callTitle(_ c: CallEvent) -> String {
        if let n = c.name, !n.isEmpty { return n }
        if let n = c.num, !n.isEmpty { return n }
        return "Numéro masqué"
    }

    static func callBody(_ c: CallEvent) -> String {
        let src: String
        switch c.src ?? "gsm" {
        case "gsm": src = "Appel téléphonique"
        case "whatsapp": src = "Appel WhatsApp"
        case "telegram": src = "Appel Telegram"
        case "signal": src = "Appel Signal"
        case "messenger": src = "Appel Messenger"
        default: src = "Appel"
        }
        switch c.state {
        case "ringing": return src + " entrant"
        case "missed": return src + " manqué"
        case "active": return src + " en cours"
        default: return src + " terminé"
        }
    }

    /// Index des actions Android utiles aux boutons système (répondre, marquer comme lu).
    static func userInfo(for n: Notif) -> [String: Any] {
        let reply = n.acts?.first(where: { $0.input == true })?.i ?? -1
        let read = n.acts?.first(where: { isMarkRead($0.l) })?.i ?? -1
        return ["id": n.id, "kind": "notif", "reply": reply, "read": read]
    }

    /// « Marquer comme lu », « Lu », « Mark as read »… (mot entier : « Plus » ne doit pas correspondre).
    static func isMarkRead(_ label: String) -> Bool {
        let words = label.lowercased().split(whereSeparator: { !$0.isLetter }).map(String.init)
        return words.contains("lu") || words.contains("read") || words.contains("lus")
    }

    static func category(for n: Notif) -> String {
        if n.acts?.contains(where: { $0.input == true }) == true { return "REPLY" }
        if n.acts?.isEmpty == false { return "ACTIONS" }
        return "PLAIN"
    }
}
