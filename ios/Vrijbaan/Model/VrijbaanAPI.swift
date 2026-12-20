import Foundation

/// Fout van de server, met een Nederlandse tekst voor in de foutbalk.
struct APIError: LocalizedError {
    let message: String
    var errorDescription: String? { message }
}

/// Een melding voor /api/feedback. Velden die nil zijn, gaan niet mee.
struct FeedbackRequest {
    var text: String
    var category: String?
    var version: String?
    var lat: Double?
    var lon: Double?
    var accuracyM: Double?
    var bearing: Double?
    var speedKmh: Double?
    /// Het laatste antwoord van /api/ahead, zoals de server het stuurde.
    var ahead: Data?

    func json() throws -> Data {
        var body: [String: Any] = ["client": "ios", "text": text]
        if let category { body["category"] = category }
        if let version { body["version"] = version }
        if let lat { body["lat"] = lat }
        if let lon { body["lon"] = lon }
        if let accuracyM { body["accuracy_m"] = accuracyM }
        if let bearing { body["bearing"] = bearing }
        if let speedKmh { body["speed_kmh"] = speedKmh }
        if let ahead, let parsed = try? JSONSerialization.jsonObject(with: ahead), parsed is [String: Any] {
            body["ahead"] = parsed
        }
        return try JSONSerialization.data(withJSONObject: body)
    }
}

/**
 * Client voor de Vrijbaan-server; dezelfde aanvragen als de Android-app (VrijbaanApi.kt).
 * URLSession pakt gzip zelf uit.
 */
final class VrijbaanAPI: @unchecked Sendable {
    static let defaultBaseURL = "https://vrijbaan.debruinhoegee.nl"

    let baseURL: String
    private let session: URLSession
    private let lock = NSLock()
    private var bytes: Int64 = 0
    private var lastAhead: Data?

    init(baseURL: String = VrijbaanAPI.defaultBaseURL) {
        var trimmed = baseURL.trimmingCharacters(in: .whitespacesAndNewlines)
        while trimmed.hasSuffix("/") { trimmed.removeLast() }
        self.baseURL = trimmed.isEmpty ? VrijbaanAPI.defaultBaseURL : trimmed
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 15
        config.waitsForConnectivity = false
        session = URLSession(configuration: config)
    }

    /// Bytes over de lijn sinds het aanmaken van deze client (na uitpakken: een bovengrens).
    var bytesDownloaded: Int64 { lock.withLock { bytes } }

    /// Het ruwe laatste antwoord van /api/ahead, om met feedback mee te sturen.
    var lastAheadBody: Data? { lock.withLock { lastAhead } }

    func ahead(latitude: Double, longitude: Double, bearing: Double?, lookaheadKm: Int, tracker: Tracker?) async throws -> AheadResponse {
        var params: [(String, String?)] = [
            ("lat", String(format: "%.6f", locale: posix, latitude)),
            ("lon", String(format: "%.6f", locale: posix, longitude)),
            ("bearing", bearing.map { String(format: "%.0f", locale: posix, (($0.truncatingRemainder(dividingBy: 360)) + 360).truncatingRemainder(dividingBy: 360)) }),
            ("lookahead", String(lookaheadKm)),
        ]
        if let tracker, let road = tracker.road {
            params.append(("road", road))
            params.append(("anchor_km", String(tracker.anchorKm)))
            params.append(("direction", tracker.direction.rawValue))
        }
        let data = try await fetch("/api/ahead", params)
        lock.withLock { lastAhead = data }
        return try JSONDecoder().decode(AheadResponse.self, from: data)
    }

    func overview(road: String? = nil) async throws -> Overview {
        let filter = road?.trimmingCharacters(in: .whitespaces)
        let data = try await fetch("/api/overview", [("road", filter?.isEmpty == false ? filter : nil)])
        return try JSONDecoder().decode(Overview.self, from: data)
    }

    func health() async throws -> Health {
        try JSONDecoder().decode(Health.self, from: try await fetch("/api/health", []))
    }

    /// Meetpunten langs een weg in rijrichting, voor de demo-modus.
    func route(road: String, carriageway: String, fromKm: Double, toKm: Double) async throws -> RouteResponse {
        let data = try await fetch("/api/route", [
            ("road", road), ("carriageway", carriageway), ("from_km", String(fromKm)), ("to_km", String(toKm)),
        ])
        return try JSONDecoder().decode(RouteResponse.self, from: data)
    }

    /// Stuurt een melding; geeft het id dat de server eraan gaf.
    func feedback(_ request: FeedbackRequest) async throws -> String {
        guard let url = URL(string: baseURL + "/api/feedback") else { throw APIError(message: "Ongeldig serveradres") }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        req.httpBody = try request.json()
        let (data, response) = try await send(req)
        guard (response as? HTTPURLResponse)?.statusCode == 201 else {
            throw APIError(message: "Server gaf HTTP \((response as? HTTPURLResponse)?.statusCode ?? 0)")
        }
        struct Reply: Decodable { let id: String }
        return try JSONDecoder().decode(Reply.self, from: data).id
    }

    private let posix = Locale(identifier: "en_US_POSIX")

    private func fetch(_ path: String, _ params: [(String, String?)]) async throws -> Data {
        var components = URLComponents(string: baseURL + path)
        let items = params.compactMap { key, value in value.map { URLQueryItem(name: key, value: $0) } }
        if !items.isEmpty { components?.queryItems = items }
        // "+" in een query betekent voor veel servers een spatie.
        let encoded = components?.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        components?.percentEncodedQuery = encoded
        guard let url = components?.url else { throw APIError(message: "Ongeldig serveradres") }
        var req = URLRequest(url: url)
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        let (data, response) = try await send(req)
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard code == 200 else { throw APIError(message: "Server gaf HTTP \(code)") }
        lock.withLock { bytes += Int64(data.count) }
        return data
    }

    private func send(_ request: URLRequest) async throws -> (Data, URLResponse) {
        do {
            return try await session.data(for: request)
        } catch let error as URLError {
            switch error.code {
            case .notConnectedToInternet, .networkConnectionLost, .dataNotAllowed: throw APIError(message: "Geen internet")
            case .timedOut: throw APIError(message: "Server reageert niet")
            case .cannotFindHost, .cannotConnectToHost, .dnsLookupFailed: throw APIError(message: "Server niet bereikbaar")
            default: throw APIError(message: error.localizedDescription)
            }
        }
    }
}
