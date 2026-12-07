import SwiftUI
import QRCodeGenerator
import PoignetCore

/// Jumelage : la montre génère la clé et l'affiche ; le téléphone la scanne.
/// Aucune donnée ne quitte la montre autrement que par ce QR code affiché à l'écran.
struct PairingView: View {
    @EnvironmentObject var hub: Hub
    @State private var showCode = false
    @State private var manualIP = SharedStorage.manualAddress

    var body: some View {
        ScrollView {
            VStack(spacing: 8) {
                if let p = hub.pairing {
                    Text("Scannez avec l'app Poignet du téléphone").font(.footnote).multilineTextAlignment(.center)
                    QRView(text: p.qrString).frame(width: 130, height: 130)
                    Button(showCode ? "Masquer le code" : "Saisie manuelle") { showCode.toggle() }
                        .font(.footnote)
                    if showCode {
                        Text(p.manualCode).font(.system(.caption2, design: .monospaced)).multilineTextAlignment(.center)
                    }
                    Divider()
                    Text("Code de vérification").font(.caption2).foregroundStyle(.secondary)
                    Text(hub.verificationCode).font(.title3.monospacedDigit())
                    Text("Il doit être identique sur le téléphone.").font(.caption2).foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                    LinkBadge()
                    // Si le Bluetooth ne trouve pas le téléphone : son adresse Wi-Fi (affichée dans Poignet › Diagnostic).
                    TextField("IP du téléphone (facultatif)", text: $manualIP)
                        .font(.caption2)
                        .onSubmit {
                            SharedStorage.manualAddress = manualIP.trimmingCharacters(in: .whitespaces)
                            hub.stop(); hub.start()
                        }
                } else {
                    Image(systemName: "applewatch.radiowaves.left.and.right").font(.largeTitle)
                    Text("Relier cette montre à votre téléphone Android").multilineTextAlignment(.center)
                    Button("Commencer") { hub.beginPairing() }.buttonStyle(.borderedProminent)
                }
            }
            .padding(.horizontal, 4)
        }
    }
}

struct QRView: View {
    let text: String
    var body: some View {
        Canvas { ctx, size in
            guard let qr = try? QRCode.encode(text: text, ecl: .medium) else { return }
            let border = 2
            let n = qr.size + border * 2
            let cell = min(size.width, size.height) / CGFloat(n)
            ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(.white))
            for y in 0..<qr.size {
                for x in 0..<qr.size where qr.getModule(x: x, y: y) {
                    let r = CGRect(x: CGFloat(x + border) * cell, y: CGFloat(y + border) * cell, width: cell + 0.3, height: cell + 0.3)
                    ctx.fill(Path(r), with: .color(.black))
                }
            }
        }
        .accessibilityLabel("QR code de jumelage")
    }
}
