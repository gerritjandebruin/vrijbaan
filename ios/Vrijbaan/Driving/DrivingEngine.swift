import CoreLocation
import Foundation
import UIKit

/**
 * Rijdt mee: volgt de GPS (of de demo-route), vraagt de server wat er vóór je ligt, waarschuwt bij een
 * file of afsluiting en werkt de Live Activity bij. Dankzij de achtergrondmodus "locatie" loopt dit door
 * als het scherm uit staat of een navigatie-app in beeld is. Zie DrivingService.kt in de Android-app.
 *
 * Een aanvraag kost ~1 kB. Hooguit één per minInterval bij een nieuwe positie, en elke idleInterval als
 * je stilstaat (in de file komen er geen nieuwe posities, maar wel nieuwe gegevens). Na offRoadStop zonder
 * snelweg stopt het volgen; bij het openen van de app begint het weer.
 */
@MainActor
final class DrivingEngine: NSObject, ObservableObject {
    // Wat de schermen tonen.
    @Published private(set) var status: LocationStatus = .disabled
    @Published private(set) var updatedAt: Date?
    @Published private(set) var error: String?
    @Published private(set) var section: SectionProgress?
    @Published private(set) var simulation = SimulationState()
    @Published private(set) var authorization: CLAuthorizationStatus = .notDetermined

    // Instellingen; elke wijziging wordt meteen bewaard.
    @Published var trackingRequested = AppSettings.tracking {
        didSet {
            AppSettings.tracking = trackingRequested
            trackingRequested ? start() : stop()
        }
    }
    @Published var lookaheadKm = AppSettings.lookaheadKm {
        didSet {
            AppSettings.lookaheadKm = lookaheadKm
            requestAhead(force: true)
        }
    }
    @Published var alertsEnabled = AppSettings.alerts { didSet { AppSettings.alerts = alertsEnabled } }
    @Published var speechEnabled = AppSettings.speech { didSet { AppSettings.speech = speechEnabled } }
    @Published var liveActivityEnabled = AppSettings.liveActivity {
        didSet {
            AppSettings.liveActivity = liveActivityEnabled
            liveActivityEnabled ? publishLiveActivity() : liveActivity.end()
        }
    }
    @Published var serverURL = AppSettings.serverURL {
        didSet {
            AppSettings.serverURL = serverURL
            api = VrijbaanAPI(baseURL: AppSettings.serverURL)
        }
    }
    @Published var simulationRouteId = AppSettings.simulationRoute {
        didSet {
            AppSettings.simulationRoute = simulationRouteId
            selectSimulation(SimulationRoute.byId(simulationRouteId))
        }
    }

    private(set) var api = VrijbaanAPI(baseURL: AppSettings.serverURL)
    private let locationManager = CLLocationManager()
    private let announcer = Announcer()
    private let liveActivity = LiveActivityController()
    private let alerts = AheadAlerts()
    private let sectionTracker = SectionTracker()
    private let sectionWarning = SectionSpeedWarning()

    private struct Fix {
        var latitude: Double
        var longitude: Double
        var bearing: Double?
        var at: Date
    }

    private var running = false
    private var fix: Fix?
    private var lastBearing: Double?
    private var tracker: Tracker?
    private var lastRequestAt = Date.distantPast
    private var offRoadSince: Date?
    private var request: Task<Void, Never>?
    private var requestId = 0
    private var idleTimer: Timer?
    private var simulationTask: Task<Void, Never>?

    /// Waar je reed, om met een melding mee te sturen.
    private(set) var lastFeedbackFix: (lat: Double, lon: Double, accuracy: Double?, bearing: Double?, speedKmh: Double?, at: Date)?

    private static let minInterval: TimeInterval = 3
    private static let idleInterval: TimeInterval = 15
    private static let offRoadStop: TimeInterval = 20 * 60
    /// Onnauwkeuriger dan dit (meter) kan de rijbaan of zelfs de weg niet bepalen.
    private static let maxAccuracy: CLLocationAccuracy = 50
    /// Een positie ouder dan dit telt niet meer voor de trajectcontrole.
    private static let staleFix: TimeInterval = 10
    private static let routeRetry: UInt64 = 5_000_000_000

    override init() {
        super.init()
        locationManager.delegate = self
        locationManager.desiredAccuracy = kCLLocationAccuracyBestForNavigation
        locationManager.activityType = .automotiveNavigation
        locationManager.distanceFilter = kCLDistanceFilterNone
        locationManager.pausesLocationUpdatesAutomatically = false
        authorization = locationManager.authorizationStatus
        simulation = SimulationState(route: SimulationRoute.byId(simulationRouteId))
    }

    var bytesThisSession: Int64 { api.bytesDownloaded }

    var hasPermission: Bool {
        authorization == .authorizedWhenInUse || authorization == .authorizedAlways
    }

    /// Bij elk openen van de app: toestemming vragen of opnieuw beginnen na een stop zonder snelweg.
    func appBecameActive() {
        guard trackingRequested else { return }
        if authorization == .notDetermined {
            locationManager.requestWhenInUseAuthorization()
            announcer.requestPermission()
            return
        }
        start()
    }

    func start() {
        guard trackingRequested else { return }
        guard hasPermission else {
            if authorization == .notDetermined {
                locationManager.requestWhenInUseAuthorization()
                announcer.requestPermission()
            }
            status = .disabled
            return
        }
        guard !running else { return }
        running = true
        offRoadSince = nil
        status = .searching
        error = nil
        UIApplication.shared.isIdleTimerDisabled = true
        startSource()
        idleTimer?.invalidate()
        idleTimer = Timer.scheduledTimer(withTimeInterval: 5, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self, self.fix != nil, Date().timeIntervalSince(self.lastRequestAt) >= Self.idleInterval else { return }
                self.requestAhead()
            }
        }
        publishLiveActivity()
    }

    func stop() {
        running = false
        stopSource()
        idleTimer?.invalidate()
        idleTimer = nil
        request?.cancel()
        request = nil
        UIApplication.shared.isIdleTimerDisabled = false
        announcer.stop()
        liveActivity.end()
        resetRide()
        status = .disabled
        error = nil
    }

    private func resetRide() {
        fix = nil
        lastBearing = nil
        tracker = nil
        section = nil
        sectionTracker.reset()
        sectionWarning.reset()
        alerts.reset()
    }

    // MARK: Bron van posities: GPS of de demo-route.

    private func startSource() {
        if let route = simulation.route {
            locationManager.stopUpdatingLocation()
            startSimulation(route)
        } else {
            simulationTask?.cancel()
            simulationTask = nil
            // Op de achtergrond doorgaan mag alleen met de achtergrondmodus locatie in Info.plist.
            locationManager.allowsBackgroundLocationUpdates = true
            locationManager.showsBackgroundLocationIndicator = true
            locationManager.startUpdatingLocation()
        }
    }

    private func stopSource() {
        locationManager.stopUpdatingLocation()
        simulationTask?.cancel()
        simulationTask = nil
    }

    private func selectSimulation(_ route: SimulationRoute?) {
        guard simulation.route?.id != route?.id else { return }
        simulation = SimulationState(route: route, speedKmh: simulation.speedKmh)
        guard running else { return }
        // Demo aan of uit, of een andere route: de oude bron stopt en de rit begint opnieuw.
        stopSource()
        request?.cancel()
        resetRide()
        status = .searching
        error = nil
        startSource()
    }

    func toggleSimulationPlaying() { simulation.playing.toggle() }

    func seekSimulation(_ km: Double) { simulation.travelledKm = min(max(km, 0), simulation.lengthKm) }

    /**
     * Laadt de route bij de server (opnieuw zolang dat niet lukt; vlak na een herstart laadt de server de
     * meetpunten nog) en geeft dan elke seconde een positie langs de route, alsof de GPS die meet.
     */
    private func startSimulation(_ route: SimulationRoute) {
        simulationTask?.cancel()
        simulationTask = Task { [weak self] in
            load: while !Task.isCancelled {
                guard let self else { return }
                do {
                    let points = try await self.api.route(road: route.road, carriageway: route.carriageway, fromKm: route.fromKm, toKm: route.toKm).points
                    if points.count >= 2 {
                        guard self.simulation.route?.id == route.id else { return }
                        self.simulation.points = points
                        self.simulation.travelledKm = 0
                        self.simulation.error = nil
                        break load
                    }
                    self.simulation.error = "Route nog niet beschikbaar; de server laadt de meetpunten."
                } catch {
                    self.simulation.error = error.localizedDescription
                }
                try? await Task.sleep(nanoseconds: Self.routeRetry)
            }
            var lastKm: Double?
            while !Task.isCancelled {
                guard let self else { return }
                let state = self.simulation
                if let here = state.fix, here.km != lastKm {
                    lastKm = here.km
                    self.onFix(
                        latitude: here.latitude, longitude: here.longitude, accuracy: 5,
                        bearing: here.bearing, speedMs: state.playing ? Double(state.speedKmh) / 3.6 : 0
                    )
                }
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                self.simulation = self.simulation.advanced(by: 1)
            }
        }
    }

    // MARK: Posities en aanvragen.

    private func onFix(latitude: Double, longitude: Double, accuracy: Double?, bearing course: Double?, speedMs: Double?) {
        // Een onnauwkeurige positie (netwerk, binnen) plaatst je soms honderden meters naast de weg.
        if let accuracy, accuracy > Self.maxAccuracy { return }
        lastFeedbackFix = (latitude, longitude, accuracy, course, speedMs.map { $0 * 3.6 }, Date())
        // Een kompasrichting bij (bijna) stilstand is ruis; houd dan de laatste bruikbare vast.
        let bearing = (course != nil && (speedMs ?? 0) > 1) ? course : nil
        if let bearing { lastBearing = bearing }
        fix = Fix(latitude: latitude, longitude: longitude, bearing: bearing ?? lastBearing, at: Date())
        if Date().timeIntervalSince(lastRequestAt) >= Self.minInterval { requestAhead() }
    }

    func requestAhead(force: Bool = false) {
        guard running, let current = fix else { return }
        if request != nil, !force { return }
        request?.cancel()
        lastRequestAt = Date()
        requestId += 1
        let id = requestId
        let api = self.api
        let lookahead = lookaheadKm
        let tracker = self.tracker
        request = Task { [weak self] in
            let result: Result<AheadResponse, Error>
            do {
                result = .success(try await api.ahead(latitude: current.latitude, longitude: current.longitude,
                                                      bearing: current.bearing, lookaheadKm: lookahead, tracker: tracker))
            } catch {
                result = .failure(error)
            }
            guard let self, self.requestId == id else { return }
            self.request = nil
            guard !Task.isCancelled, self.running else { return }
            switch result {
            case .success(let response): self.handle(response, fix: current)
            case .failure(let error): self.error = error.localizedDescription
            }
        }
    }

    private func handle(_ result: AheadResponse, fix current: Fix) {
        tracker = result.tracker
        let newStatus: LocationStatus
        let sections: [SectionControl]
        if let ahead = result.roadAhead() {
            newStatus = .onRoad(ahead)
            sections = ahead.sectionControls
        } else if result.status == "awaiting_data" {
            newStatus = .awaitingData
            sections = []
        } else {
            newStatus = .offRoad(sections: result.sectionControls)
            sections = result.sectionControls
        }
        // Met een oude positie loopt de tijd door maar de afstand niet; houd dan de laatste waarden vast.
        let fresh = Date().timeIntervalSince(current.at) <= Self.staleFix
        let progress = fresh ? sectionTracker.update(sections) : sectionTracker.hold()
        if alertsEnabled, let alert = sectionWarning.check(progress) { announcer.announce(alert, speak: speechEnabled) }
        status = newStatus
        section = progress
        updatedAt = result.updatedAt.map { Date(timeIntervalSince1970: $0) }
        error = nil
        onStatus(newStatus)
    }

    private func onStatus(_ status: LocationStatus) {
        let now = Date()
        if case .offRoad(let sections) = status {
            let since = offRoadSince ?? now
            offRoadSince = since
            if alertsEnabled, let alert = alerts.checkSections(sections) { announcer.announce(alert, speak: speechEnabled) }
            // Op een N-weg met trajectcontrole rij je wel, ook al is het geen snelweg.
            if !sections.isEmpty { offRoadSince = now }
            if now.timeIntervalSince(since) >= Self.offRoadStop, simulation.route == nil {
                // Lang geen snelweg: stoppen om de accu te sparen. Bij het openen van de app begint het weer.
                stop()
                return
            }
        } else {
            offRoadSince = nil
        }
        if case .onRoad(let ahead) = status, alertsEnabled, let alert = alerts.check(ahead) {
            announcer.announce(alert, speak: speechEnabled)
        }
        publishLiveActivity()
    }

    private func publishLiveActivity() {
        guard running, liveActivityEnabled else { return }
        liveActivity.update(DrivingSummary.content(status: status, section: section, demo: simulation.route != nil))
    }

    // MARK: Feedback.

    func sendFeedback(text: String, category: String?) async throws -> String {
        var request = FeedbackRequest(text: String(text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(1000)),
                                      category: category, version: AppSettings.appVersion)
        // Ouder dan een kwartier zegt een positie niets meer over waar de melding over gaat.
        if let fix = lastFeedbackFix, Date().timeIntervalSince(fix.at) < 15 * 60 {
            request.lat = fix.lat
            request.lon = fix.lon
            request.accuracyM = fix.accuracy
            request.bearing = fix.bearing.map { $0.truncatingRemainder(dividingBy: 360) }
            request.speedKmh = fix.speedKmh
            request.ahead = api.lastAheadBody
        }
        return try await api.feedback(request)
    }
}

extension DrivingEngine: CLLocationManagerDelegate {
    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        Task { @MainActor in
            self.authorization = status
            if self.hasPermission {
                self.start()
            } else if status == .denied || status == .restricted {
                self.stop()
            }
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let location = locations.last else { return }
        let accuracy = location.horizontalAccuracy >= 0 ? location.horizontalAccuracy : nil
        let course = location.course >= 0 ? location.course : nil
        let speed = location.speed >= 0 ? location.speed : nil
        let lat = location.coordinate.latitude, lon = location.coordinate.longitude
        Task { @MainActor in
            guard self.running, self.simulation.route == nil else { return }
            self.onFix(latitude: lat, longitude: lon, accuracy: accuracy, bearing: course, speedMs: speed)
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        // kCLErrorLocationUnknown is tijdelijk; de manager probeert het zelf opnieuw.
    }
}
