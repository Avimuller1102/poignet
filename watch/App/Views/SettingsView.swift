import SwiftUI
import WatchKit
import PoignetCore

struct SettingsView: View {
    @EnvironmentObject var hub: Hub
    @EnvironmentObject var health: HealthSync
    @ObservedObject private var keep = KeepAlive.shared
    @State private var manualIP = SharedStorage.manualAddress
    @State private var confirmUnpair = false

    var body: some View {
        List {
            Section("Liaison") {
                LinkBadge()
                Row("Bluetooth", hub.bleState)
                Row("Dernier contact", hub.lastContact.map { Fmt.time(Int64($0.timeIntervalSince1970 * 1000)) } ?? "jamais")
                Row("Push", hub.apnsToken.isEmpty ? "indisponible" : "actif")
                Row("Adresses Wi-Fi", SharedStorage.lanAddresses.isEmpty ? "aucune" : SharedStorage.lanAddresses.joined(separator: ", "))
                TextField("IP manuelle du téléphone", text: $manualIP)
                    .onSubmit {
                        SharedStorage.manualAddress = manualIP.trimmingCharacters(in: .whitespaces)
                        hub.stop(); hub.start()
                    }
            }
            Section {
                Toggle("Toujours actif", isOn: Binding(get: { keep.wanted }, set: { v in Task { await keep.setWanted(v) } }))
                    .disabled(!keep.available && !keep.wanted)
                if keep.running, let d = keep.since { Row("Actif depuis", Fmt.time(Int64(d.timeIntervalSince1970 * 1000))) }
                if let p = keep.problem { Text(p).font(.caption2).foregroundStyle(.orange) }
                else if !keep.available { Text("Indisponible avec cette installation (pas d'autorisation Santé, ex. WatchBridge). Utilisez le relais iPhone.").font(.caption2).foregroundStyle(.orange) }
            } header: {
                Text("Arrière-plan")
            } footer: {
                Text("Garde Poignet en vie écran éteint, sans compte payant (séance d'entraînement jamais enregistrée). Batterie nettement plus sollicitée. Le relais iPhone, réglé sur le téléphone, ne consomme rien sur la montre.")
            }
            Section("Installation") {
                Row("App valable jusqu'au", SigningInfo.expiration.map { Fmt.time(Int64($0.timeIntervalSince1970 * 1000)) } ?? "inconnu")
                if SigningInfo.isShortLived {
                    Text("Compte Apple gratuit : rappel la veille de l'expiration. Renouvelez par WatchBridge (PC) ou l'installeur Mac.")
                        .font(.caption2).foregroundStyle(.secondary)
                }
            }
            Section("Santé") {
                Toggle("Envoyer à Health Connect", isOn: Binding(get: { health.enabled }, set: { v in Task { await health.setEnabled(v) } }))
                if let d = health.lastSync { Row("Dernier envoi", "\(Fmt.time(Int64(d.timeIntervalSince1970 * 1000))) (\(health.lastCount))") }
                Text("Pas, fréquence cardiaque, sommeil, entraînements. Désactivé par défaut ; chiffré de bout en bout.")
                    .font(.caption2).foregroundStyle(.secondary)
            }
            Section("Montre") {
                Row("Modèle", WatchModels.name(Hub.modelIdentifier))
                Row("watchOS", WKInterfaceDevice.current().systemVersion)
                Row("Support", WatchModels.support(Hub.modelIdentifier))
            }
            Section("Journal") {
                ForEach(hub.log.prefix(30), id: \.self) { Text($0).font(.caption2) }
            }
            Section {
                Button("Dissocier le téléphone", role: .destructive) { confirmUnpair = true }
            } footer: {
                Text("Efface la clé de cette montre. Ne réinitialise pas la montre et ne touche pas au verrouillage d'activation.")
            }
        }
        .navigationTitle("Réglages")
        .confirmationDialog("Dissocier ?", isPresented: $confirmUnpair) {
            Button("Dissocier", role: .destructive) { hub.unpair() }
        }
    }
}

private struct Row: View {
    let k: String, v: String
    init(_ k: String, _ v: String) { self.k = k; self.v = v }
    var body: some View {
        VStack(alignment: .leading) {
            Text(k).font(.caption2).foregroundStyle(.secondary)
            Text(v).font(.footnote)
        }
    }
}

/// Correspondance identifiant matériel → nom commercial, et niveau de prise en charge.
/// L'app vise watchOS 10 minimum (Series 4 et plus récentes, SE, Ultra).
enum WatchModels {
    static let names: [String: String] = [
        "Watch4,1": "Series 4 40 mm", "Watch4,2": "Series 4 44 mm", "Watch4,3": "Series 4 40 mm Cellular", "Watch4,4": "Series 4 44 mm Cellular",
        "Watch5,1": "Series 5 40 mm", "Watch5,2": "Series 5 44 mm", "Watch5,3": "Series 5 40 mm Cellular", "Watch5,4": "Series 5 44 mm Cellular",
        "Watch5,9": "SE 40 mm", "Watch5,10": "SE 44 mm", "Watch5,11": "SE 40 mm Cellular", "Watch5,12": "SE 44 mm Cellular",
        "Watch6,1": "Series 6 40 mm", "Watch6,2": "Series 6 44 mm", "Watch6,3": "Series 6 40 mm Cellular", "Watch6,4": "Series 6 44 mm Cellular",
        "Watch6,6": "Series 7 41 mm", "Watch6,7": "Series 7 45 mm", "Watch6,8": "Series 7 41 mm Cellular", "Watch6,9": "Series 7 45 mm Cellular",
        "Watch6,10": "SE (2e gén.) 40 mm", "Watch6,11": "SE (2e gén.) 44 mm", "Watch6,12": "SE (2e gén.) 40 mm Cellular", "Watch6,13": "SE (2e gén.) 44 mm Cellular",
        "Watch6,14": "Series 8 41 mm", "Watch6,15": "Series 8 45 mm", "Watch6,16": "Series 8 41 mm Cellular", "Watch6,17": "Series 8 45 mm Cellular",
        "Watch6,18": "Ultra",
        "Watch7,1": "Series 9 41 mm", "Watch7,2": "Series 9 45 mm", "Watch7,3": "Series 9 41 mm Cellular", "Watch7,4": "Series 9 45 mm Cellular",
        "Watch7,5": "Ultra 2",
        "Watch7,8": "Series 10 42 mm", "Watch7,9": "Series 10 46 mm", "Watch7,10": "Series 10 42 mm Cellular", "Watch7,11": "Series 10 46 mm Cellular",
    ]

    static func name(_ id: String) -> String { names[id].map { "\($0) (\(id))" } ?? id }

    static func support(_ id: String) -> String {
        // Série 4/5/SE1 : bloquées à watchOS 10 ; Série 6+ : versions récentes. Tout fonctionne de la même façon.
        let major = Int(id.dropFirst(5).split(separator: ",").first ?? "") ?? 0
        if major == 0 { return "Inconnu (simulateur ?)" }
        if major <= 5 { return "Pris en charge (watchOS 10 max.)" }
        return "Pris en charge"
    }
}
