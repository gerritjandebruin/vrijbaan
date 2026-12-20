import Foundation

/**
 * Demo-modus: een gesimuleerde rit over de meetpunten van een echte weg, net als in de webapp en de
 * Android-app. De route komt van de server (/api/route).
 *
 * carriageway is "R" voor oplopende hectometrering, "L" voor aflopende.
 */
struct SimulationRoute: Hashable, Identifiable {
    var id: String
    var label: String
    var road: String
    var carriageway: String
    var fromKm: Double
    var toKm: Double

    /// Dezelfde routes als in de webapp (web/src/hooks/usePosition.ts).
    static let all: [SimulationRoute] = [
        SimulationRoute(id: "a2_utrecht", label: "A2 Amsterdam → Utrecht", road: "A2", carriageway: "R", fromKm: 30, toKm: 75),
        SimulationRoute(id: "a12_denhaag", label: "A12 Utrecht → Den Haag", road: "A12", carriageway: "L", fromKm: 60, toKm: 5),
        SimulationRoute(id: "a4_amsterdam", label: "A4 Leiden → Amsterdam", road: "A4", carriageway: "L", fromKm: 40, toKm: 2),
        SimulationRoute(id: "a10_ring", label: "A10 Ring Amsterdam", road: "A10", carriageway: "R", fromKm: 0, toKm: 32),
    ]

    static func byId(_ id: String?) -> SimulationRoute? { all.first { $0.id == id } }
}

/// Een positie langs de route: coördinaten, kompasrichting en hectometrering.
struct SimulatedFix: Hashable {
    var latitude: Double
    var longitude: Double
    var bearing: Double
    var km: Double
}

/// Kompasrichting van a naar b, in graden (0 = noord, met de klok mee).
func bearing(from a: RoutePoint, to b: RoutePoint) -> Double {
    let rad = Double.pi / 180
    let dLon = (b.lon - a.lon) * rad
    let y = sin(dLon) * cos(b.lat * rad)
    let x = cos(a.lat * rad) * sin(b.lat * rad) - sin(a.lat * rad) * cos(b.lat * rad) * cos(dLon)
    return (atan2(y, x) / rad + 360).truncatingRemainder(dividingBy: 360)
}

/// Lengte van de route in km, langs de hectometrering.
func routeLengthKm(_ points: [RoutePoint]) -> Double {
    points.count > 1 ? abs(points.last!.km - points.first!.km) : 0
}

/// Positie na travelledKm langs de route, geïnterpoleerd tussen twee meetpunten.
func pointAt(_ points: [RoutePoint], travelledKm: Double) -> SimulatedFix? {
    guard points.count >= 2 else { return nil }
    var left = max(travelledKm, 0)
    for i in 0..<(points.count - 1) {
        let a = points[i], b = points[i + 1]
        let length = abs(b.km - a.km)
        if left <= length || i == points.count - 2 {
            let t = length > 0 ? min(left / length, 1) : 0
            return SimulatedFix(
                latitude: a.lat + t * (b.lat - a.lat),
                longitude: a.lon + t * (b.lon - a.lon),
                bearing: bearing(from: a, to: b),
                km: a.km + t * (b.km - a.km)
            )
        }
        left -= length
    }
    return nil
}

/// Stand van de simulatie, zichtbaar voor de schermen. route is nil als de demo-modus uit staat.
struct SimulationState: Hashable {
    var route: SimulationRoute?
    var points: [RoutePoint] = []
    var travelledKm: Double = 0
    var playing = true
    var speedKmh = 100
    var error: String?

    var lengthKm: Double { routeLengthKm(points) }
    var fix: SimulatedFix? { pointAt(points, travelledKm: travelledKm) }

    /// Rijdt seconds verder als de rit loopt; aan het eind begint hij opnieuw.
    func advanced(by seconds: Double) -> SimulationState {
        guard playing, points.count >= 2 else { return self }
        var copy = self
        let next = travelledKm + Double(speedKmh) * seconds / 3600
        copy.travelledKm = next > lengthKm ? 0 : next
        return copy
    }
}
