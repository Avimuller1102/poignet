import CoreBluetooth
import Foundation
import PoignetCore

/// Client BLE (watchOS ne permet que le rôle central) : se connecte au service GATT annoncé par le téléphone.
/// Actif quand l'app est au premier plan ; watchOS suspend Bluetooth pour les apps en arrière-plan.
final class BLECentral: NSObject, CBCentralManagerDelegate, CBPeripheralDelegate {
    static let service = CBUUID(string: "8A3F0001-5C1E-4B7D-9A2E-706F69676E74")
    static let txUUID = CBUUID(string: "8A3F0002-5C1E-4B7D-9A2E-706F69676E74") // téléphone -> montre (indications)
    static let rxUUID = CBUUID(string: "8A3F0003-5C1E-4B7D-9A2E-706F69676E74") // montre -> téléphone (écriture)

    enum State: String { case off = "Bluetooth désactivé", unauthorized = "Bluetooth non autorisé", scanning = "Recherche du téléphone…", connecting = "Connexion…", ready = "Connectée" }

    var onEnvelope: ((Data) -> Void)?
    var onState: ((State) -> Void)?

    private var central: CBCentralManager?
    private var peripheral: CBPeripheral?
    private var rx: CBCharacteristic?
    private let reassembler = Reassembler()
    private var writeQueue: [Data] = []
    private var writing = false
    private var msgId: UInt8 = 0
    private var backoff = Backoff(baseSeconds: 1, maxSeconds: 30)
    private var wanted = false
    private(set) var state: State = .off { didSet { onState?(state) } }

    var isReady: Bool { state == .ready }

    func start() {
        wanted = true
        if central == nil { central = CBCentralManager(delegate: self, queue: .main) }
        else if central?.state == .poweredOn, peripheral == nil { scan() }
    }

    func stop() {
        wanted = false
        central?.stopScan()
        if let p = peripheral { central?.cancelPeripheralConnection(p) }
        peripheral = nil
        rx = nil
        writeQueue.removeAll()
        writing = false
        state = .off
    }

    private func scan() {
        guard wanted, let c = central, c.state == .poweredOn else { return }
        // Reconnexion directe au téléphone déjà connu, sinon recherche par service.
        if let known = c.retrieveConnectedPeripherals(withServices: [Self.service]).first {
            connect(known); return
        }
        state = .scanning
        c.scanForPeripherals(withServices: [Self.service], options: [CBCentralManagerScanOptionAllowDuplicatesKey: false])
    }

    private func connect(_ p: CBPeripheral) {
        central?.stopScan()
        peripheral = p
        p.delegate = self
        state = .connecting
        central?.connect(p, options: nil)
    }

    /// Envoie une enveloppe scellée, fragmentée selon la taille d'écriture négociée.
    func send(_ envelope: Data) -> Bool {
        guard isReady, let p = peripheral else { return false }
        msgId &+= 1
        let max = p.maximumWriteValueLength(for: .withoutResponse)
        writeQueue += Chunker.split(envelope, maxLen: Swift.max(20, max), msgId: msgId)
        pump()
        return true
    }

    private func pump() {
        guard !writing, let p = peripheral, let c = rx, !writeQueue.isEmpty else { return }
        writing = true
        p.writeValue(writeQueue.removeFirst(), for: c, type: .withResponse)
    }

    // MARK: CBCentralManagerDelegate

    func centralManagerDidUpdateState(_ c: CBCentralManager) {
        switch c.state {
        case .poweredOn: scan()
        case .unauthorized: state = .unauthorized
        default: state = .off
        }
    }

    func centralManager(_ c: CBCentralManager, didDiscover p: CBPeripheral, advertisementData: [String: Any], rssi RSSI: NSNumber) {
        connect(p)
    }

    func centralManager(_ c: CBCentralManager, didConnect p: CBPeripheral) {
        backoff.reset()
        p.discoverServices([Self.service])
    }

    func centralManager(_ c: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?) { retry() }

    func centralManager(_ c: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) {
        rx = nil
        writing = false
        writeQueue.removeAll()
        peripheral = nil
        retry()
    }

    private func retry() {
        state = .scanning
        let d = backoff.next()
        DispatchQueue.main.asyncAfter(deadline: .now() + d) { [weak self] in self?.scan() }
    }

    // MARK: CBPeripheralDelegate

    func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
        guard let s = p.services?.first(where: { $0.uuid == Self.service }) else {
            central?.cancelPeripheralConnection(p)
            return
        }
        p.discoverCharacteristics([Self.txUUID, Self.rxUUID], for: s)
    }

    func peripheral(_ p: CBPeripheral, didDiscoverCharacteristicsFor s: CBService, error: Error?) {
        for c in s.characteristics ?? [] {
            if c.uuid == Self.txUUID { p.setNotifyValue(true, for: c) }
            if c.uuid == Self.rxUUID { rx = c }
        }
    }

    func peripheral(_ p: CBPeripheral, didUpdateNotificationStateFor c: CBCharacteristic, error: Error?) {
        if c.uuid == Self.txUUID, c.isNotifying, rx != nil { state = .ready }
    }

    func peripheral(_ p: CBPeripheral, didUpdateValueFor c: CBCharacteristic, error: Error?) {
        guard c.uuid == Self.txUUID, let v = c.value, let full = reassembler.push(v) else { return }
        onEnvelope?(full)
    }

    func peripheral(_ p: CBPeripheral, didWriteValueFor c: CBCharacteristic, error: Error?) {
        writing = false
        if error != nil { writeQueue.removeAll() } // le message incomplet sera ignoré par le téléphone
        pump()
    }
}
