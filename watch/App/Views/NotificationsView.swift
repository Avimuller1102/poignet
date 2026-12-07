import SwiftUI
import PoignetCore

struct NotificationsView: View {
    @EnvironmentObject var hub: Hub

    var body: some View {
        List {
            if hub.notifications.isEmpty {
                Text("Aucune notification").foregroundStyle(.secondary)
            }
            ForEach(hub.notifications) { n in
                NavigationLink { NotificationDetail(n: n) } label: { NotifRow(n: n) }
                    .swipeActions { Button(role: .destructive) { hub.dismiss(n) } label: { Label("Effacer", systemImage: "xmark") } }
            }
            if !hub.notifications.isEmpty {
                Button("Tout effacer", role: .destructive) { hub.clearAll() }
            }
        }
        .navigationTitle("Notifications")
    }
}

struct NotifRow: View {
    let n: Notif
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text(n.app).font(.caption2).foregroundStyle(.secondary)
                Spacer()
                if let t = n.time { Text(Fmt.time(t)).font(.caption2).foregroundStyle(.secondary) }
            }
            if let t = n.title { Text(t).font(.headline).lineLimit(1) }
            if let b = n.body { Text(b).font(.footnote).lineLimit(2) }
        }
    }
}

struct NotificationDetail: View {
    @EnvironmentObject var hub: Hub
    @Environment(\.dismiss) private var close
    let n: Notif
    @State private var draft = ""

    var replyAction: NotifAction? { n.acts?.first { $0.input == true } }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                Text(n.app).font(.caption2).foregroundStyle(.secondary)
                if let t = n.title { Text(t).font(.headline) }
                if let b = n.body { Text(b) }
                if let img = Fmt.image(n.img) { img.resizable().scaledToFit().clipShape(RoundedRectangle(cornerRadius: 8)) }

                if let r = replyAction {
                    // Dictée, gribouillage, clavier (selon le modèle) et émojis : saisie système watchOS.
                    TextFieldLink(prompt: Text("Répondre"), label: {
                        Label("Répondre", systemImage: "arrowshape.turn.up.left.fill")
                    }, onSubmit: { text in
                        guard !text.isEmpty else { return }
                        hub.reply(to: n, text: text)
                        close()
                    })
                    ForEach(QuickReplies.list(suggested: r.sugg), id: \.self) { s in
                        Button(s) { hub.reply(to: n, text: s); close() }.font(.footnote)
                    }
                }
                ForEach(n.acts?.filter { $0.input != true } ?? [], id: \.i) { a in
                    Button(a.l) { hub.run(a, on: n); close() }
                }
                Button("Effacer", role: .destructive) { hub.dismiss(n); close() }
            }
        }
        .navigationTitle(n.app)
    }
}

enum QuickReplies {
    static let defaults = ["OK 👍", "J'arrive", "Je te rappelle", "Merci !", "Pas maintenant"]

    static func list(suggested: [String]?) -> [String] {
        let custom = SharedStorage.defaults.stringArray(forKey: "quickReplies") ?? defaults
        var out = suggested ?? []
        for c in custom where !out.contains(c) { out.append(c) }
        return Array(out.prefix(8))
    }
}
