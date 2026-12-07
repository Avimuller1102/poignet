import SwiftUI
import WatchKit
import PoignetCore

struct MusicView: View {
    @EnvironmentObject var hub: Hub
    @State private var volume = 0.5
    @State private var lastSent = Date.distantPast

    var body: some View {
        VStack(spacing: 6) {
            if hub.media.on {
                Text(hub.media.title ?? "—").font(.headline).lineLimit(1)
                Text(hub.media.artist ?? hub.media.app ?? "").font(.caption2).foregroundStyle(.secondary).lineLimit(1)
            } else {
                Text("Aucune lecture sur le téléphone").font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
            }
            HStack(spacing: 10) {
                Button { cmd("prev") } label: { Image(systemName: "backward.fill") }
                Button { cmd("toggle") } label: { Image(systemName: hub.media.playing == true ? "pause.fill" : "play.fill") }
                Button { cmd("next") } label: { Image(systemName: "forward.fill") }
            }
            .buttonStyle(.bordered)
            Gauge(value: volume) { Image(systemName: "speaker.wave.2.fill") }
                .gaugeStyle(.accessoryLinear)
            Text("Couronne : volume").font(.caption2).foregroundStyle(.secondary)
        }
        .focusable()
        .digitalCrownRotation($volume, from: 0, through: 1, by: 0.05, sensitivity: .low, isContinuous: false, isHapticFeedbackEnabled: true)
        .onChange(of: volume) { _, v in
            // Limite le débit : au plus ~5 commandes par seconde.
            if Date().timeIntervalSince(lastSent) > 0.2 { lastSent = Date(); hub.send(.mediacmd(MediaCmd(cmd: "vol", v: v))) }
        }
        .onAppear {
            if let v = hub.media.vol { volume = v }
            hub.send(.req(DataRequest(what: "media")))
        }
        .navigationTitle("Musique")
    }

    func cmd(_ c: String) { hub.send(.mediacmd(MediaCmd(cmd: c))) }
}

struct CalendarView: View {
    @EnvironmentObject var hub: Hub

    var upcoming: [CalEvent] {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        return hub.events.filter { $0.e >= now }.sorted { $0.s < $1.s }
    }

    var body: some View {
        List {
            if let a = hub.nextAlarm {
                Label("Réveil \(Fmt.time(a))", systemImage: "alarm.fill")
            }
            if upcoming.isEmpty { Text("Aucun événement à venir").foregroundStyle(.secondary) }
            ForEach(upcoming, id: \.self) { e in
                HStack {
                    RoundedRectangle(cornerRadius: 2).fill(color(e.col)).frame(width: 4)
                    VStack(alignment: .leading) {
                        Text(e.title).lineLimit(2)
                        Text(e.ad == true ? "Toute la journée" : Fmt.time(e.s)).font(.caption2).foregroundStyle(.secondary)
                        if let l = e.loc, !l.isEmpty { Text(l).font(.caption2).foregroundStyle(.secondary).lineLimit(1) }
                    }
                }
            }
        }
        .navigationTitle("Agenda")
        .onAppear { hub.send(.req(DataRequest(what: "cal"))) }
    }

    func color(_ argb: Int?) -> Color {
        guard let c = argb else { return .accentColor }
        return Color(red: Double((c >> 16) & 0xFF) / 255, green: Double((c >> 8) & 0xFF) / 255, blue: Double(c & 0xFF) / 255)
    }
}

/// Télécommande de l'appareil photo du téléphone (aperçu basse définition, déclencheur, retardateur).
struct CameraView: View {
    @EnvironmentObject var hub: Hub
    @State private var timer = 0

    var body: some View {
        VStack(spacing: 4) {
            if let img = Fmt.image(hub.camera?.frame) {
                img.resizable().scaledToFit().clipShape(RoundedRectangle(cornerRadius: 6))
            } else {
                Text(hub.camera?.msg ?? (hub.channel == .none ? "Liaison requise (Bluetooth ou Wi-Fi)" : "Ouverture de l'appareil photo…"))
                    .font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
                    .frame(maxHeight: .infinity)
            }
            HStack {
                Button { hub.send(.camcmd(CameraCmd(cmd: "flip"))) } label: { Image(systemName: "arrow.triangle.2.circlepath.camera") }
                Button { hub.send(.camcmd(CameraCmd(cmd: "shutter", v: timer))); WKInterfaceDevice.current().play(.click) } label: {
                    Image(systemName: "circle.inset.filled")
                }.tint(.white)
                Button { timer = timer == 0 ? 3 : (timer == 3 ? 10 : 0) } label: { Text(timer == 0 ? "⏱" : "\(timer)s") }
            }
            .buttonStyle(.bordered)
        }
        .onAppear { hub.send(.camcmd(CameraCmd(cmd: "open"))) }
        .onDisappear { hub.send(.camcmd(CameraCmd(cmd: "close"))) }
        .navigationTitle("Photo")
    }
}

struct FindPhoneView: View {
    @EnvironmentObject var hub: Hub

    var body: some View {
        VStack(spacing: 10) {
            Image(systemName: "wave.3.right.circle.fill").font(.system(size: 44)).foregroundStyle(hub.phoneRinging ? .orange : .secondary)
            Text(hub.phoneRinging ? "Le téléphone sonne" : "Faire sonner le téléphone à plein volume, même en silencieux")
                .font(.footnote).multilineTextAlignment(.center)
            Button(hub.phoneRinging ? "Arrêter" : "Faire sonner") {
                hub.send(.findphone(FindPhone(on: !hub.phoneRinging)))
            }
            .buttonStyle(.borderedProminent)
            .tint(hub.phoneRinging ? .red : .accentColor)
        }
        .navigationTitle("Localiser")
    }
}
