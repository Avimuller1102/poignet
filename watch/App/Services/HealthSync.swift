import Foundation
import HealthKit
import PoignetCore

/// Lecture HealthKit (avec l'accord explicite de l'utilisateur) et envoi incrémental au téléphone,
/// qui écrit dans Health Connect. Les ancres HealthKit garantissent qu'aucune mesure n'est renvoyée deux fois.
@MainActor
final class HealthSync: ObservableObject {
    static let shared = HealthSync()
    private let store = HKHealthStore()
    @Published var enabled = UserDefaults.standard.bool(forKey: "healthSync")
    @Published var lastSync: Date? = UserDefaults.standard.object(forKey: "healthLast") as? Date
    @Published var lastCount = 0

    private let quantities: [(HKQuantityTypeIdentifier, String, HKUnit)] = [
        (.stepCount, "steps", .count()),
        (.heartRate, "hr", HKUnit.count().unitDivided(by: .minute())),
        (.activeEnergyBurned, "energy", .kilocalorie()),
        (.distanceWalkingRunning, "distance", .meter()),
        (.oxygenSaturation, "spo2", .percent()),
        (.restingHeartRate, "rhr", HKUnit.count().unitDivided(by: .minute())),
    ]

    private var readTypes: Set<HKObjectType> {
        var s = Set<HKObjectType>(quantities.compactMap { HKObjectType.quantityType(forIdentifier: $0.0) })
        if let sleep = HKObjectType.categoryType(forIdentifier: .sleepAnalysis) { s.insert(sleep) }
        s.insert(HKObjectType.workoutType())
        return s
    }

    func setEnabled(_ on: Bool) async {
        if on {
            guard HKHealthStore.isHealthDataAvailable() else { return }
            do { try await store.requestAuthorization(toShare: [], read: readTypes) } catch { return }
        }
        enabled = on
        UserDefaults.standard.set(on, forKey: "healthSync")
        if on { await syncIfEnabled() }
    }

    func syncIfEnabled() async {
        // Seulement liaison établie : sinon les lots s'accumuleraient dans la boîte d'envoi (et les ancres avanceraient).
        guard enabled, Hub.shared.isLinked else { return }
        var batch: [HealthSample] = []
        for (id, key, unit) in quantities {
            guard let t = HKObjectType.quantityType(forIdentifier: id) else { continue }
            let samples = await anchored(t)
            batch += samples.compactMap { s in
                guard let q = s as? HKQuantitySample else { return nil }
                var v = q.quantity.doubleValue(for: unit)
                if key == "spo2" { v *= 100 }
                return HealthSample(k: key, s: ms(q.startDate), e: ms(q.endDate), v: v, u: unit.unitString)
            }
        }
        if let sleep = HKObjectType.categoryType(forIdentifier: .sleepAnalysis) {
            batch += await anchored(sleep).compactMap { s in
                guard let c = s as? HKCategorySample else { return nil }
                return HealthSample(k: "sleep", s: ms(c.startDate), e: ms(c.endDate), v: 1, x: sleepStage(c.value))
            }
        }
        batch += await anchored(HKObjectType.workoutType()).compactMap { s in
            guard let w = s as? HKWorkout else { return nil }
            return HealthSample(k: "workout", s: ms(w.startDate), e: ms(w.endDate), v: w.duration, u: "s", x: workoutName(w.workoutActivityType))
        }
        lastCount = batch.count
        for chunk in stride(from: 0, to: batch.count, by: 200).map({ Array(batch[$0..<min($0 + 200, batch.count)]) }) {
            Hub.shared.send(.health(HealthBatch(items: chunk)))
        }
        lastSync = Date()
        UserDefaults.standard.set(lastSync, forKey: "healthLast")
    }

    /// Nouvelles mesures depuis la dernière ancre (7 derniers jours au premier passage).
    private func anchored(_ type: HKSampleType) async -> [HKSample] {
        let key = "anchor-\(type.identifier)"
        let anchor = UserDefaults.standard.data(forKey: key).flatMap { try? NSKeyedUnarchiver.unarchivedObject(ofClass: HKQueryAnchor.self, from: $0) }
        let predicate = anchor == nil ? HKQuery.predicateForSamples(withStart: Date().addingTimeInterval(-7 * 86400), end: nil) : nil
        return await withCheckedContinuation { cont in
            let q = HKAnchoredObjectQuery(type: type, predicate: predicate, anchor: anchor, limit: 2000) { _, added, _, newAnchor, _ in
                if let a = newAnchor, let d = try? NSKeyedArchiver.archivedData(withRootObject: a, requiringSecureCoding: true) {
                    UserDefaults.standard.set(d, forKey: key)
                }
                cont.resume(returning: added ?? [])
            }
            store.execute(q)
        }
    }

    private func ms(_ d: Date) -> Int64 { Int64(d.timeIntervalSince1970 * 1000) }

    private func sleepStage(_ v: Int) -> String {
        switch HKCategoryValueSleepAnalysis(rawValue: v) {
        case .awake: return "awake"
        case .asleepREM: return "rem"
        case .asleepCore: return "core"
        case .asleepDeep: return "deep"
        case .inBed: return "inbed"
        default: return "asleep"
        }
    }

    private func workoutName(_ t: HKWorkoutActivityType) -> String {
        switch t {
        case .running: return "running"
        case .walking: return "walking"
        case .cycling: return "cycling"
        case .swimming: return "swimming"
        case .hiking: return "hiking"
        case .yoga: return "yoga"
        case .traditionalStrengthTraining, .functionalStrengthTraining: return "strength"
        case .highIntensityIntervalTraining: return "hiit"
        case .elliptical: return "elliptical"
        case .rowing: return "rowing"
        case .socialDance, .cardioDance: return "dance"
        default: return "other"
        }
    }
}
