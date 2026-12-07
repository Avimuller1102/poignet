import SwiftUI
import PoignetCore

/// Écran d'appel : la montre sert de télécommande. L'audio GSM reste sur le téléphone ou un casque
/// Bluetooth (Android ne permet pas à une app tierce de router l'audio d'appel vers la montre).
struct CallView: View {
    @EnvironmentObject var hub: Hub
    @State private var replying = false

    var body: some View {
        if let c = hub.call {
            VStack(spacing: 6) {
                if let photo = Fmt.image(c.photo) {
                    photo.resizable().scaledToFill().frame(width: 48, height: 48).clipShape(Circle())
                } else {
                    Image(systemName: "person.crop.circle.fill").font(.system(size: 44))
                }
                Text(c.name ?? c.num ?? "Numéro masqué").font(.headline).lineLimit(1)
                if c.name != nil, let n = c.num { Text(n).font(.caption2).foregroundStyle(.secondary) }
                Text(stateText(c)).font(.caption2).foregroundStyle(.secondary)

                if c.state == "ringing" {
                    HStack(spacing: 14) {
                        Button { hub.callCommand("reject") } label: { Image(systemName: "phone.down.fill") }
                            .tint(.red).buttonStyle(.borderedProminent).accessibilityLabel("Refuser")
                        if c.canAnswer != false {
                            Button { hub.callCommand("accept") } label: { Image(systemName: "phone.fill") }
                                .tint(.green).buttonStyle(.borderedProminent).accessibilityLabel("Répondre")
                        }
                    }
                    HStack {
                        Button("Silence") { hub.callCommand("silence"); hub.stopRinging() }.font(.footnote)
                        if c.src == nil, c.num != nil {
                            TextFieldLink(prompt: Text("SMS"), label: {
                                Image(systemName: "message.fill")
                            }, onSubmit: { t in
                                if !t.isEmpty { hub.callCommand("sms", text: t); hub.callCommand("reject") }
                            })
                        }
                    }
                } else {
                    Button { hub.callCommand("end") } label: { Label("Raccrocher", systemImage: "phone.down.fill") }
                        .tint(.red).buttonStyle(.borderedProminent)
                    Text("L'audio passe par le téléphone").font(.caption2).foregroundStyle(.secondary)
                }
            }
        } else {
            Text("Appel terminé")
        }
    }

    func stateText(_ c: CallEvent) -> String {
        let app = c.src.map { " (\($0))" } ?? ""
        switch c.state {
        case "ringing": return "Appel entrant\(app)"
        case "dialing": return "Appel en cours…"
        case "active": return "En communication\(app)"
        default: return c.state
        }
    }
}

struct PhoneView: View {
    @EnvironmentObject var hub: Hub

    var body: some View {
        List {
            NavigationLink { KeypadView() } label: { Label("Clavier", systemImage: "circle.grid.3x3.fill") }
            NavigationLink { ContactsView() } label: { Label("Contacts (\(hub.contacts.count))", systemImage: "person.2.fill") }
            Section("Récents") {
                if hub.callLog.isEmpty { Text("Aucun appel").foregroundStyle(.secondary) }
                ForEach(hub.callLog, id: \.self) { item in
                    Button { hub.dial(item.num) } label: {
                        HStack {
                            Image(systemName: icon(item.type)).foregroundStyle(item.type == "missed" ? .red : .secondary)
                            VStack(alignment: .leading) {
                                Text(item.name ?? item.num).lineLimit(1).foregroundStyle(item.type == "missed" ? .red : .primary)
                                Text(Fmt.time(item.time)).font(.caption2).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
        }
        .navigationTitle("Téléphone")
        .onAppear { hub.send(.req(DataRequest(what: "calllog"))) }
    }

    func icon(_ t: String) -> String {
        switch t {
        case "in": return "phone.arrow.down.left"
        case "out": return "phone.arrow.up.right"
        case "missed": return "phone.down"
        default: return "phone"
        }
    }
}

struct ContactsView: View {
    @EnvironmentObject var hub: Hub
    @State private var query = ""

    var filtered: [Contact] {
        let all = hub.contacts.sorted { ($0.fav == true ? 0 : 1, $0.n) < ($1.fav == true ? 0 : 1, $1.n) }
        return query.isEmpty ? all : all.filter { $0.n.localizedCaseInsensitiveContains(query) }
    }

    var body: some View {
        List {
            TextField("Rechercher", text: $query)
            ForEach(filtered.prefix(200), id: \.self) { c in
                NavigationLink { ContactDetail(c: c) } label: {
                    HStack {
                        if c.fav == true { Image(systemName: "star.fill").foregroundStyle(.yellow) }
                        Text(c.n)
                    }
                }
            }
        }
        .navigationTitle("Contacts")
    }
}

struct ContactDetail: View {
    @EnvironmentObject var hub: Hub
    let c: Contact
    var body: some View {
        List {
            ForEach(c.p, id: \.self) { p in
                Button { hub.dial(p) } label: { Label(p, systemImage: "phone.fill") }
            }
        }
        .navigationTitle(c.n)
    }
}

struct KeypadView: View {
    @EnvironmentObject var hub: Hub
    @State private var number = ""
    let keys = ["1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"]

    var body: some View {
        VStack(spacing: 3) {
            HStack {
                Text(number.isEmpty ? " " : number).font(.headline.monospacedDigit()).lineLimit(1).minimumScaleFactor(0.5)
                if !number.isEmpty { Button { number.removeLast() } label: { Image(systemName: "delete.left") }.buttonStyle(.plain) }
            }
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 3), count: 3), spacing: 3) {
                ForEach(keys, id: \.self) { k in
                    Button(k) { number.append(k) }.buttonStyle(.bordered).font(.body.monospacedDigit())
                }
            }
            Button { hub.dial(number) } label: { Image(systemName: "phone.fill") }
                .tint(.green).buttonStyle(.borderedProminent).disabled(number.isEmpty)
        }
    }
}
