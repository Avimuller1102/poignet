import SwiftUI

/// App iPhone « conteneur » : elle n'existe que pour transporter l'app montre dans le paquet IPA installé
/// par WatchBridge (PC Windows/Linux, sans Mac). Ne la supprimez pas : l'app montre partirait avec elle.
@main
struct PoignetHostApp: App {
    var body: some Scene {
        WindowGroup {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text("Poignet").font(.largeTitle).bold()
                    Text("Cette app iPhone sert uniquement à installer Poignet sur votre Apple Watch.")
                    Text("Ne la supprimez pas : l'app de la montre serait supprimée avec elle.").bold()
                    Text("Sur la montre : ouvrez Poignet › « Commencer », puis scannez le QR code avec l'app Poignet du téléphone Android.")
                    Text("Si la montre ne montre pas Poignet : app Watch de l'iPhone › Mes montres › Poignet › Installer.")
                    Text("Compte Apple gratuit : l'installation dure 7 jours. La montre vous prévient la veille ; renouvelez dans WatchBridge sur le PC (iPhone allumé sur le même Wi-Fi).")
                        .foregroundStyle(.secondary)
                }
                .padding()
            }
        }
    }
}
