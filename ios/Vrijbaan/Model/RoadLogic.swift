import Foundation

// Rekenwerk zonder scherm, één-op-één overgenomen van de Android-app (SpeedBlocks.kt, LaneAdvice.kt).

/// Kleurklasse van een gemeten snelheid: rood file, oranje langzaam, groen door.
enum SpeedBand: Hashable { case jam, slow, free, noData }

func speedBand(_ kmh: Double?) -> SpeedBand {
    guard let kmh else { return .noData }
    if kmh < 50 { return .jam }
    if kmh < 80 { return .slow }
    return .free
}

/// Een stuk weg met één kleur. speedKmh is bij file de laagste snelheid in het blok, anders het gemiddelde.
struct SpeedBlock: Hashable {
    var fromKm: Double
    var toKm: Double
    var band: SpeedBand
    var speedKmh: Double?
    var lengthKm: Double { toKm - fromKm }
}

/**
 * Maakt van losse meetpunten blokken per kleur, op schaal van 0 tot lookaheadKm. Elk meetpunt geldt tot
 * het volgende; ligt dat verder dan maxGapKm, dan geldt het nog reachKm en is de rest grijs (geen
 * gegevens). Opeenvolgende stukken met dezelfde kleur worden één blok.
 */
func speedBlocks(_ points: [SpeedPoint], lookaheadKm: Double, maxGapKm: Double = 1.5, reachKm: Double = 0.5) -> [SpeedBlock] {
    guard !points.isEmpty, lookaheadKm > 0 else { return [] }
    let sorted = points.sorted { $0.km < $1.km }
    var spans: [(Double, Double, Double?)] = []
    var cursor = 0.0
    for (i, point) in sorted.enumerated() {
        let next = i + 1 < sorted.count ? sorted[i + 1].km : lookaheadKm
        let start = (i == 0 && point.km >= 0 && point.km <= reachKm) ? 0.0 : point.km
        let end = min(next - point.km <= maxGapKm ? next : point.km + reachKm, lookaheadKm)
        if end <= 0 || start >= lookaheadKm { continue }
        let from = max(start, 0)
        if from > cursor { spans.append((cursor, from, nil)) }
        spans.append((max(from, cursor), end, point.kmh))
        cursor = max(cursor, end)
    }
    if cursor < lookaheadKm { spans.append((cursor, lookaheadKm, nil)) }

    var blocks: [SpeedBlock] = []
    var speeds: [[Double]] = []
    for (from, to, kmh) in spans {
        if to - from <= 1e-9 { continue }
        let band = speedBand(kmh)
        if let last = blocks.last, last.band == band {
            blocks[blocks.count - 1].toKm = to
            if let kmh { speeds[speeds.count - 1].append(kmh) }
        } else {
            blocks.append(SpeedBlock(fromKm: from, toKm: to, band: band, speedKmh: nil))
            speeds.append(kmh.map { [$0] } ?? [])
        }
    }
    return blocks.enumerated().map { i, block in
        var copy = block
        let values = speeds[i]
        if values.isEmpty {
            copy.speedKmh = nil
        } else if block.band == .jam {
            copy.speedKmh = values.min()
        } else {
            copy.speedKmh = values.reduce(0, +) / Double(values.count)
        }
        return copy
    }
}

/**
 * Welke stroken vaststaan als dat aan één kant is en de andere kant doorrijdt: de klassieke file bij een
 * afrit (rechts vast, links vrij) of andersom. Strook 1 is de linkerstrook, net als op de matrixborden.
 */
struct LaneAdvice: Hashable {
    var right: Bool
    var count: Int

    static let jammedBelowKmh = 50.0
    static let freeFromKmh = 60.0

    private var side: String { right ? "rechter" : "linker" }
    private var other: String { right ? "links" : "rechts" }
    private var lanes: String { count == 1 ? "\(side)strook" : "\(side)stroken" }
    private var verb: String { count == 1 ? "staat" : "staan" }

    /// "Rechterstrook vast", "Linkerstroken vast".
    var title: String { "\(lanes.capitalizedFirst) vast" }
    /// "De rechterstrook staat vast, links rijdt door."
    var spoken: String { "De \(lanes) \(verb) vast, \(other) rijdt door." }
    /// Na een plaatsbepaling: "staat de rechterstrook vast, links rijdt door".
    var spokenAfter: String { "\(verb) de \(lanes) vast, \(other) rijdt door" }

    /// nil als het niet eenduidig is: alles vast, alles vrij, of vaste stroken in het midden of aan beide kanten.
    static func of(_ lanes: [LaneSpeed]) -> LaneAdvice? {
        let sorted = lanes.sorted { $0.lane < $1.lane }
        guard sorted.count >= 2 else { return nil }
        let jammed = sorted.map { $0.averageSpeedKmh < jammedBelowKmh }
        if jammed.allSatisfy({ $0 }) || jammed.allSatisfy({ !$0 }) { return nil }
        let fromRight = jammed.reversed().prefix { $0 }.count
        let fromLeft = jammed.prefix { $0 }.count
        let count = jammed.filter { $0 }.count
        if fromRight == count, sorted.first!.averageSpeedKmh >= freeFromKmh { return LaneAdvice(right: true, count: count) }
        if fromLeft == count, sorted.last!.averageSpeedKmh >= freeFromKmh { return LaneAdvice(right: false, count: count) }
        return nil
    }
}
