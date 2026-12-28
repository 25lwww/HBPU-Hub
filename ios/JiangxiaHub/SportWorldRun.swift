import Foundation
import CoreLocation
import CoreMotion
import Combine

struct SwTrackPoint: Codable {
    var elapsedMs: Int
    let tsMs: Int
    let lat: Double
    let lng: Double
    let alt: Double
    let speedMps: Double
    let accuracy: Float
    let bearing: Float
    var steps: Int
}

struct SwRunState {
    let active: Bool
    let paused: Bool
    let startMs: Int
    let elapsedMs: Int
    let distance: Double
    let steps: Int
    let points: [SwTrackPoint]
    let lastLat: Double?
    let lastLng: Double?
    let stepAvailable: Bool
    let lastUpdateMs: Int
}

final class SportWorldRunTracker: NSObject, ObservableObject, CLLocationManagerDelegate {
    static let shared = SportWorldRunTracker()
    @Published private(set) var state: SwRunState?
    private let lm = CLLocationManager()
    private let pedometer = CMPedometer()
    private var active = false, paused = false
    private var startMs = 0
    private var activeStart = Date()
    private var accumulated: TimeInterval = 0
    private var distance = 0.0
    private var steps = 0
    private var points: [SwTrackPoint] = []
    private var lastLoc: CLLocation?
    private var lastPointAt: TimeInterval = 0
    private var stepOffset = 0, stepBase = 0, lastRaw = 0
    private var stepAvailable = false

    override init() {
        super.init()
        lm.delegate = self
        lm.desiredAccuracy = kCLLocationAccuracyBest
        lm.distanceFilter = 1
        lm.activityType = .fitness
        lm.pausesLocationUpdatesAutomatically = false
        lm.allowsBackgroundLocationUpdates = true
        lm.showsBackgroundLocationIndicator = true
    }

    private func authorized() -> Bool {
        let s = lm.authorizationStatus
        return s == .authorizedWhenInUse || s == .authorizedAlways
    }
    private func startLocationUpdates() {
        if lm.authorizationStatus == .notDetermined { lm.requestWhenInUseAuthorization() }
        else if authorized() { lm.startUpdatingLocation() }
    }
    private func elapsedMs() -> Int {
        accumulated > 0 || !paused ? Int((accumulated + (paused ? 0 : Date().timeIntervalSince(activeStart))) * 1000) : Int(accumulated * 1000)
    }
    private func currentElapsed() -> Int {
        Int((accumulated + (paused ? 0 : max(0, Date().timeIntervalSince(activeStart)))) * 1000)
    }
    private func publish(_ override: Int? = nil) {
        let e = override ?? currentElapsed()
        state = SwRunState(active: active, paused: paused, startMs: startMs, elapsedMs: e,
                           distance: distance, steps: steps, points: points,
                           lastLat: lastLoc?.coordinate.latitude, lastLng: lastLoc?.coordinate.longitude,
                           stepAvailable: stepAvailable, lastUpdateMs: Int(Date().timeIntervalSince1970 * 1000))
    }
    func start() {
        active = true; paused = false
        startMs = Int(Date().timeIntervalSince1970 * 1000)
        activeStart = Date(); accumulated = 0; distance = 0; steps = 0; points = []
        lastLoc = nil; lastPointAt = 0
        stepOffset = 0; stepBase = 0; lastRaw = 0
        stepAvailable = CMPedometer.isStepCountingAvailable()
        startLocationUpdates()
        if stepAvailable {
            pedometer.startUpdates(from: Date()) { [weak self] data, error in
                guard let self = self else { return }
                DispatchQueue.main.async {
                    if error != nil { self.stepAvailable = false; self.publish(); return }
                    if let d = data { self.updateSteps(d.numberOfSteps.intValue) }
                }
            }
        }
        publish()
    }
    private func updateSteps(_ raw: Int) {
        lastRaw = raw
        if active && !paused {
            steps = max(steps, stepOffset + (raw - stepBase))
        }
        publish()
    }
    func pause() {
        guard active && !paused else { return }
        accumulated += max(0, Date().timeIntervalSince(activeStart))
        paused = true
        lm.stopUpdatingLocation()
        publish()
    }
    func resume() {
        guard active && paused else { return }
        paused = false
        activeStart = Date()
        if stepAvailable { stepBase = lastRaw; stepOffset = steps }
        if authorized() { lm.startUpdatingLocation() }
        publish()
    }
    func finish() {
        guard active else { return }
        let e = currentElapsed()
        if let loc = lastLoc {
            let lastElapsed = points.last?.elapsedMs ?? -1
            if lastElapsed < 0 || e - lastElapsed >= 1000 {
                points.append(SwTrackPoint(elapsedMs: e, tsMs: Int(Date().timeIntervalSince1970 * 1000),
                                           lat: loc.coordinate.latitude, lng: loc.coordinate.longitude,
                                           alt: loc.altitude, speedMps: max(0, loc.speed),
                                           accuracy: Float(loc.horizontalAccuracy), bearing: Float(max(0, loc.course)), steps: steps))
            }
        }
        active = false
        lm.stopUpdatingLocation()
        if stepAvailable { pedometer.stopUpdates() }
        publish(e)
    }
    func discard() { active = false; lm.stopUpdatingLocation(); if stepAvailable { pedometer.stopUpdates() }; state = nil }
    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        if authorized() && active && !paused { lm.startUpdatingLocation() }
    }
    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard active && !paused, let loc = locations.last else { return }
        if lastLoc != nil && loc.horizontalAccuracy > 100 { return }
        if loc.horizontalAccuracy < 0 || loc.horizontalAccuracy > 250 { return }
        let now = Date().timeIntervalSince1970
        let d = lastLoc.map { SportWorldCrypto.haversineMeters($0.coordinate.latitude, $0.coordinate.longitude, loc.coordinate.latitude, loc.coordinate.longitude) } ?? 0
        let dt = lastLoc == nil ? 0 : now - lastPointAt
        if lastLoc != nil && d > 200 && dt < 15 { return }
        if lastLoc != nil && d < 0.3 && dt < 10 { return }
        distance += d
        let e = currentElapsed()
        let speed = loc.speed >= 0 ? loc.speed : (dt > 0 ? d / dt : 0)
        points.append(SwTrackPoint(elapsedMs: e, tsMs: Int(loc.timestamp.timeIntervalSince1970 * 1000),
                                   lat: loc.coordinate.latitude, lng: loc.coordinate.longitude,
                                   alt: loc.altitude, speedMps: speed, accuracy: Float(loc.horizontalAccuracy),
                                   bearing: Float(loc.course >= 0 ? loc.course : 0), steps: steps))
        lastLoc = loc; lastPointAt = now
        publish()
    }
    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {}
}

final class SwLocationFetcher: NSObject, ObservableObject, CLLocationManagerDelegate {
    private let lm = CLLocationManager()
    private var completion: ((CLLocation?) -> Void)?
    override init() {
        super.init()
        lm.delegate = self
        lm.desiredAccuracy = kCLLocationAccuracyBest
    }
    func request(_ completion: @escaping (CLLocation?) -> Void) {
        self.completion = completion
        switch lm.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways:
            lm.requestLocation()
        case .notDetermined:
            lm.requestWhenInUseAuthorization()
        default:
            completion(nil)
        }
    }
    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        if manager.authorizationStatus == .authorizedWhenInUse || manager.authorizationStatus == .authorizedAlways {
            lm.requestLocation()
        } else if manager.authorizationStatus == .denied || manager.authorizationStatus == .restricted {
            completion?(nil); completion = nil
        }
    }
    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        completion?(locations.last); completion = nil
    }
    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        completion?(nil); completion = nil
    }
}
