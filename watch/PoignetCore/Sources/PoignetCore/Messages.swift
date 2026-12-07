import Foundation

public let protocolVersion = 1

// Champs facultatifs = valeurs par défaut côté Kotlin (non sérialisées). Voir docs/PROTOCOLE.md.

// MARK: Téléphone -> montre

public struct Welcome: Codable, Equatable { public var v: Int?; public var phone: String?; public var ver: String?; public var lan: [String]?; public var ack: UInt64?; public init(v: Int? = nil, phone: String? = nil, ver: String? = nil, lan: [String]? = nil, ack: UInt64? = nil) { self.v = v; self.phone = phone; self.ver = ver; self.lan = lan; self.ack = ack } }

public struct NotifAction: Codable, Equatable, Hashable {
    public var i: Int
    public var l: String
    public var input: Bool?
    public var sugg: [String]?
    public init(i: Int, l: String, input: Bool? = nil, sugg: [String]? = nil) { self.i = i; self.l = l; self.input = input; self.sugg = sugg }
}

public struct Notif: Codable, Equatable, Identifiable {
    public var id: String
    public var pkg: String
    public var app: String
    public var title: String?
    public var body: String?
    public var time: Int64?
    public var cat: String?
    public var conv: Bool?
    public var img: String?
    public var acts: [NotifAction]?
    public var silent: Bool?
    public init(id: String, pkg: String, app: String, title: String? = nil, body: String? = nil, time: Int64? = nil, cat: String? = nil, conv: Bool? = nil, img: String? = nil, acts: [NotifAction]? = nil, silent: Bool? = nil) {
        self.id = id; self.pkg = pkg; self.app = app; self.title = title; self.body = body; self.time = time
        self.cat = cat; self.conv = conv; self.img = img; self.acts = acts; self.silent = silent
    }
}

public struct Remove: Codable, Equatable { public var id: String; public init(id: String) { self.id = id } }
public struct SyncIds: Codable, Equatable { public var ids: [String]; public init(ids: [String]) { self.ids = ids } }
public struct PhoneStatus: Codable, Equatable { public var bat: Int; public var chg: Bool; public var ringer: String?; public var dnd: Bool?; public init(bat: Int, chg: Bool, ringer: String? = nil, dnd: Bool? = nil) { self.bat = bat; self.chg = chg; self.ringer = ringer; self.dnd = dnd } }

public struct CallEvent: Codable, Equatable {
    public var cid: String
    public var state: String
    public var src: String?
    public var name: String?
    public var num: String?
    public var photo: String?
    public var since: Int64?
    public var canAnswer: Bool?
    public init(cid: String, state: String, src: String? = nil, name: String? = nil, num: String? = nil, photo: String? = nil, since: Int64? = nil, canAnswer: Bool? = nil) {
        self.cid = cid; self.state = state; self.src = src; self.name = name; self.num = num; self.photo = photo; self.since = since; self.canAnswer = canAnswer
    }
}

public struct CallLogItem: Codable, Equatable, Hashable { public var name: String?; public var num: String; public var type: String; public var time: Int64; public var dur: Int64?; public init(name: String? = nil, num: String, type: String, time: Int64, dur: Int64? = nil) { self.name = name; self.num = num; self.type = type; self.time = time; self.dur = dur } }
public struct CallLog: Codable, Equatable { public var items: [CallLogItem]; public init(items: [CallLogItem]) { self.items = items } }
public struct Contact: Codable, Equatable, Hashable { public var n: String; public var p: [String]; public var fav: Bool?; public init(n: String, p: [String], fav: Bool? = nil) { self.n = n; self.p = p; self.fav = fav } }
public struct Contacts: Codable, Equatable { public var part: Int; public var of: Int; public var h: String; public var items: [Contact]; public init(part: Int, of: Int, h: String, items: [Contact]) { self.part = part; self.of = of; self.h = h; self.items = items } }

public struct CalEvent: Codable, Equatable, Hashable {
    public var k: String; public var title: String; public var s: Int64; public var e: Int64
    public var ad: Bool?; public var loc: String?; public var cal: String?; public var col: Int?; public var rm: [Int]?
    public init(k: String, title: String, s: Int64, e: Int64, ad: Bool? = nil, loc: String? = nil, cal: String? = nil, col: Int? = nil, rm: [Int]? = nil) {
        self.k = k; self.title = title; self.s = s; self.e = e; self.ad = ad; self.loc = loc; self.cal = cal; self.col = col; self.rm = rm
    }
}

public struct CalendarSync: Codable, Equatable { public var h: String; public var from: Int64; public var to: Int64; public var ev: [CalEvent]; public init(h: String, from: Int64, to: Int64, ev: [CalEvent]) { self.h = h; self.from = from; self.to = to; self.ev = ev } }
public struct NextAlarm: Codable, Equatable { public var at: Int64?; public var pkg: String?; public init(at: Int64? = nil, pkg: String? = nil) { self.at = at; self.pkg = pkg } }
public struct MediaState: Codable, Equatable { public var on: Bool; public var app: String?; public var title: String?; public var artist: String?; public var playing: Bool?; public var vol: Double?; public init(on: Bool, app: String? = nil, title: String? = nil, artist: String? = nil, playing: Bool? = nil, vol: Double? = nil) { self.on = on; self.app = app; self.title = title; self.artist = artist; self.playing = playing; self.vol = vol } }
public struct Weather: Codable, Equatable { public var place: String; public var temp: Double; public var code: Int; public var hi: Double; public var lo: Double; public var at: Int64; public init(place: String, temp: Double, code: Int, hi: Double, lo: Double, at: Int64) { self.place = place; self.temp = temp; self.code = code; self.hi = hi; self.lo = lo; self.at = at } }
public struct FindWatch: Codable, Equatable { public var on: Bool?; public init(on: Bool? = nil) { self.on = on } }
public struct RingState: Codable, Equatable { public var on: Bool; public init(on: Bool) { self.on = on } }
public struct CameraState: Codable, Equatable { public var state: String; public var frame: String?; public var msg: String?; public init(state: String, frame: String? = nil, msg: String? = nil) { self.state = state; self.frame = frame; self.msg = msg } }

// MARK: Montre -> téléphone

public struct Hello: Codable, Equatable {
    public var v: Int? = protocolVersion
    public var token: String?
    public var env: String?
    public var model: String?
    public var os: String?
    public var bat: Int?
    public var ver: String?
    public var since: UInt64?
    public var calH: String?
    public var ctH: String?
    public var bid: String?
    public init(token: String? = nil, env: String? = nil, model: String? = nil, os: String? = nil, bat: Int? = nil, ver: String? = nil, since: UInt64? = nil, calH: String? = nil, ctH: String? = nil, bid: String? = nil) {
        self.token = token; self.env = env; self.model = model; self.os = os; self.bat = bat; self.ver = ver; self.since = since; self.calH = calH; self.ctH = ctH; self.bid = bid
    }
}

public struct Ack: Codable, Equatable { public var upTo: UInt64; public init(upTo: UInt64) { self.upTo = upTo } }
public struct Dismiss: Codable, Equatable { public var id: String; public init(id: String) { self.id = id } }
public struct MarkRead: Codable, Equatable { public var id: String; public init(id: String) { self.id = id } }
public struct RunAction: Codable, Equatable { public var id: String; public var i: Int; public var text: String?; public init(id: String, i: Int, text: String? = nil) { self.id = id; self.i = i; self.text = text } }
public struct FindPhone: Codable, Equatable { public var on: Bool; public init(on: Bool) { self.on = on } }
public struct MediaCmd: Codable, Equatable { public var cmd: String; public var v: Double?; public init(cmd: String, v: Double? = nil) { self.cmd = cmd; self.v = v } }
public struct CallCmd: Codable, Equatable {
    public var cmd: String; public var cid: String?; public var num: String?; public var text: String?
    public init(cmd: String, cid: String? = nil, num: String? = nil, text: String? = nil) { self.cmd = cmd; self.cid = cid; self.num = num; self.text = text }
}
public struct DataRequest: Codable, Equatable { public var what: String; public init(what: String) { self.what = what } }
public struct HealthSample: Codable, Equatable {
    public var k: String; public var s: Int64; public var e: Int64; public var v: Double; public var u: String?; public var x: String?
    public init(k: String, s: Int64, e: Int64, v: Double, u: String? = nil, x: String? = nil) { self.k = k; self.s = s; self.e = e; self.v = v; self.u = u; self.x = x }
}
public struct HealthBatch: Codable, Equatable { public var items: [HealthSample]; public var anchor: String?; public init(items: [HealthSample], anchor: String? = nil) { self.items = items; self.anchor = anchor } }
public struct CameraCmd: Codable, Equatable { public var cmd: String; public var v: Int?; public init(cmd: String, v: Int? = nil) { self.cmd = cmd; self.v = v } }
public struct WatchStatus: Codable, Equatable { public var bat: Int; public var chg: Bool?; public init(bat: Int, chg: Bool? = nil) { self.bat = bat; self.chg = chg } }
public struct Ping: Codable, Equatable { public var at: Int64?; public init(at: Int64? = nil) { self.at = at } }

// MARK: Enveloppe typée

public enum Msg: Equatable {
    case welcome(Welcome), notif(Notif), remove(Remove), sync(SyncIds), status(PhoneStatus), call(CallEvent)
    case calllog(CallLog), contacts(Contacts), cal(CalendarSync), alarm(NextAlarm), media(MediaState), weather(Weather)
    case findwatch(FindWatch), ring(RingState), cam(CameraState)
    case hello(Hello), ack(Ack), dismiss(Dismiss), read(MarkRead), action(RunAction), findphone(FindPhone)
    case mediacmd(MediaCmd), callcmd(CallCmd), req(DataRequest), health(HealthBatch), camcmd(CameraCmd)
    case watchstat(WatchStatus), ping(Ping)
    case unknown(String)
}

extension Msg: Codable {
    private enum K: String, CodingKey { case t }

    public var type: String {
        switch self {
        case .welcome: return "welcome"; case .notif: return "notif"; case .remove: return "remove"; case .sync: return "sync"
        case .status: return "status"; case .call: return "call"; case .calllog: return "calllog"; case .contacts: return "contacts"
        case .cal: return "cal"; case .alarm: return "alarm"; case .media: return "media"; case .weather: return "weather"
        case .findwatch: return "findwatch"; case .ring: return "ring"; case .cam: return "cam"; case .hello: return "hello"
        case .ack: return "ack"; case .dismiss: return "dismiss"; case .read: return "read"; case .action: return "action"
        case .findphone: return "findphone"; case .mediacmd: return "mediacmd"; case .callcmd: return "callcmd"; case .req: return "req"
        case .health: return "health"; case .camcmd: return "camcmd"; case .watchstat: return "watchstat"; case .ping: return "ping"
        case .unknown(let t): return t
        }
    }

    public init(from decoder: Decoder) throws {
        let t = try decoder.container(keyedBy: K.self).decode(String.self, forKey: .t)
        switch t {
        case "welcome": self = .welcome(try Welcome(from: decoder))
        case "notif": self = .notif(try Notif(from: decoder))
        case "remove": self = .remove(try Remove(from: decoder))
        case "sync": self = .sync(try SyncIds(from: decoder))
        case "status": self = .status(try PhoneStatus(from: decoder))
        case "call": self = .call(try CallEvent(from: decoder))
        case "calllog": self = .calllog(try CallLog(from: decoder))
        case "contacts": self = .contacts(try Contacts(from: decoder))
        case "cal": self = .cal(try CalendarSync(from: decoder))
        case "alarm": self = .alarm(try NextAlarm(from: decoder))
        case "media": self = .media(try MediaState(from: decoder))
        case "weather": self = .weather(try Weather(from: decoder))
        case "findwatch": self = .findwatch(try FindWatch(from: decoder))
        case "ring": self = .ring(try RingState(from: decoder))
        case "cam": self = .cam(try CameraState(from: decoder))
        case "hello": self = .hello(try Hello(from: decoder))
        case "ack": self = .ack(try Ack(from: decoder))
        case "dismiss": self = .dismiss(try Dismiss(from: decoder))
        case "read": self = .read(try MarkRead(from: decoder))
        case "action": self = .action(try RunAction(from: decoder))
        case "findphone": self = .findphone(try FindPhone(from: decoder))
        case "mediacmd": self = .mediacmd(try MediaCmd(from: decoder))
        case "callcmd": self = .callcmd(try CallCmd(from: decoder))
        case "req": self = .req(try DataRequest(from: decoder))
        case "health": self = .health(try HealthBatch(from: decoder))
        case "camcmd": self = .camcmd(try CameraCmd(from: decoder))
        case "watchstat": self = .watchstat(try WatchStatus(from: decoder))
        case "ping": self = .ping(try Ping(from: decoder))
        default: self = .unknown(t)
        }
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: K.self)
        try c.encode(type, forKey: .t)
        switch self {
        case .welcome(let m): try m.encode(to: encoder); case .notif(let m): try m.encode(to: encoder)
        case .remove(let m): try m.encode(to: encoder); case .sync(let m): try m.encode(to: encoder)
        case .status(let m): try m.encode(to: encoder); case .call(let m): try m.encode(to: encoder)
        case .calllog(let m): try m.encode(to: encoder); case .contacts(let m): try m.encode(to: encoder)
        case .cal(let m): try m.encode(to: encoder); case .alarm(let m): try m.encode(to: encoder)
        case .media(let m): try m.encode(to: encoder); case .weather(let m): try m.encode(to: encoder)
        case .findwatch(let m): try m.encode(to: encoder); case .ring(let m): try m.encode(to: encoder)
        case .cam(let m): try m.encode(to: encoder); case .hello(let m): try m.encode(to: encoder)
        case .ack(let m): try m.encode(to: encoder); case .dismiss(let m): try m.encode(to: encoder)
        case .read(let m): try m.encode(to: encoder); case .action(let m): try m.encode(to: encoder)
        case .findphone(let m): try m.encode(to: encoder); case .mediacmd(let m): try m.encode(to: encoder)
        case .callcmd(let m): try m.encode(to: encoder); case .req(let m): try m.encode(to: encoder)
        case .health(let m): try m.encode(to: encoder); case .camcmd(let m): try m.encode(to: encoder)
        case .watchstat(let m): try m.encode(to: encoder); case .ping(let m): try m.encode(to: encoder)
        case .unknown: break
        }
    }
}

public enum MsgCodec {
    public static func encode(_ m: Msg) -> Data {
        let e = JSONEncoder()
        e.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return (try? e.encode(m)) ?? Data()
    }

    public static func decode(_ d: Data) -> Msg? { try? JSONDecoder().decode(Msg.self, from: d) }
}
