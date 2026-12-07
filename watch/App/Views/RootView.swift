import SwiftUI
import UIKit
import PoignetCore

struct RootView: View {
    @EnvironmentObject var hub: Hub

    var body: some View {
        Group {
            if hub.paired {
                HomeView()
            } else {
                PairingView()
            }
        }
        // Appel entrant ou en cours : écran plein écran prioritaire.
        .fullScreenCover(isPresented: Binding(get: { hub.call != nil }, set: { _ in })) {
            CallView()
        }
    }
}

/// Pastille d'état de la liaison, en temps réel.
struct LinkBadge: View {
    @EnvironmentObject var hub: Hub

    var color: Color {
        switch hub.channel {
        case .ble: return .blue
        case .lan: return .green
        case .none: return hub.apnsToken.isEmpty ? .red : .orange
        }
    }

    var label: String {
        switch hub.channel {
        case .none: return hub.apnsToken.isEmpty ? "Hors liaison" : "Push seulement"
        default: return hub.channel.rawValue
        }
    }

    var body: some View {
        HStack(spacing: 4) {
            Circle().fill(color).frame(width: 8, height: 8)
            Text(label).font(.caption2)
        }
    }
}

struct HomeView: View {
    @EnvironmentObject var hub: Hub

    var body: some View {
        NavigationStack {
            List {
                Section {
                    LinkBadge()
                    if let s = hub.status {
                        Label("\(hub.phoneName.isEmpty ? "Téléphone" : hub.phoneName) : \(s.bat) %\(s.chg ? " ⚡︎" : "")",
                              systemImage: "iphone.gen3")
                            .font(.footnote)
                    }
                    if let w = hub.weather {
                        WeatherRow(w: w)
                    }
                }
                if hub.apnsToken.isEmpty && !SharedStorage.defaults.bool(forKey: "tipReturnToApp") {
                    Section {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Astuce sans compte payant").font(.footnote.bold())
                            Text("Réglages › Général › Retour au cadran › Poignet › activez « Retour à l'app » : Poignet réapparaît dès que vous levez le poignet et affiche aussitôt les nouveautés.")
                                .font(.caption2)
                            Button("Compris") { SharedStorage.defaults.set(true, forKey: "tipReturnToApp"); hub.objectWillChange.send() }
                                .font(.caption2)
                        }
                    }
                }
                Section {
                    NavigationLink { NotificationsView() } label: {
                        Label("Notifications\(hub.notifications.isEmpty ? "" : " (\(hub.notifications.count))")", systemImage: "bell.fill")
                    }
                    NavigationLink { PhoneView() } label: { Label("Téléphone", systemImage: "phone.fill") }
                    NavigationLink { MusicView() } label: { Label("Musique", systemImage: "music.note") }
                    NavigationLink { CalendarView() } label: { Label("Agenda", systemImage: "calendar") }
                    NavigationLink { CameraView() } label: { Label("Appareil photo", systemImage: "camera.fill") }
                    NavigationLink { FindPhoneView() } label: { Label("Localiser le téléphone", systemImage: "wave.3.right") }
                    NavigationLink { SettingsView() } label: { Label("Réglages", systemImage: "gearshape.fill") }
                }
            }
            .navigationTitle("Poignet")
        }
    }
}

struct WeatherRow: View {
    let w: Weather
    var body: some View {
        HStack {
            Image(systemName: WeatherText.symbol(w.code))
            Text("\(Int(w.temp.rounded()))° \(w.place)").lineLimit(1)
            Spacer()
            Text("\(Int(w.hi.rounded()))°/\(Int(w.lo.rounded()))°").foregroundStyle(.secondary)
        }
        .font(.footnote)
    }
}

/// Codes météo WMO (Open-Meteo) → symbole SF.
enum WeatherText {
    static func symbol(_ code: Int) -> String {
        switch code {
        case 0: return "sun.max.fill"
        case 1, 2: return "cloud.sun.fill"
        case 3: return "cloud.fill"
        case 45, 48: return "cloud.fog.fill"
        case 51...57: return "cloud.drizzle.fill"
        case 61...67, 80...82: return "cloud.rain.fill"
        case 71...77, 85, 86: return "cloud.snow.fill"
        case 95...99: return "cloud.bolt.rain.fill"
        default: return "cloud"
        }
    }
}

enum Fmt {
    static func time(_ ms: Int64) -> String {
        let d = Date(timeIntervalSince1970: Double(ms) / 1000)
        let f = DateFormatter()
        f.locale = Locale(identifier: "fr_FR")
        f.dateFormat = Calendar.current.isDateInToday(d) ? "HH:mm" : "d MMM HH:mm"
        return f.string(from: d)
    }

    static func image(_ b64: String?) -> Image? {
        guard let b64, let d = Data(base64Encoded: b64) ?? B64URL.decode(b64), let ui = UIImage(data: d) else { return nil }
        return Image(uiImage: ui)
    }
}
