import Foundation

/**
 * Vanaf welke gemeten (gemiddelde) snelheid het OM een boete geeft bij maximum limitKmh: eerst gaat er
 * een meetcorrectie af (3 km/u tot en met 100, daarboven 3 procent, naar boven afgerond), en pas vanaf
 * 4 km/u te hard na die correctie volgt een boete. Bijvoorbeeld 80 → 87, 100 → 108, 130 → 139.
 */
func fineThresholdKmh(_ limitKmh: Int) -> Int {
    var measured = limitKmh
    while true {
        let correction = measured <= 100 ? 3 : Int((Double(measured) * 0.03).rounded(.up))
        if measured - correction >= limitKmh + 4 { return measured }
        measured += 1
    }
}

/**
 * Hoe je ervoor staat in de sectie van een trajectcontrole waar je in rijdt. Het OM middelt per sectie,
 * dus alles hier gaat over de huidige sectie. Zie SectionTracker.kt in de Android-app.
 */
struct SectionProgress: Hashable {
    var sectionId: Int64
    var name: String
    var limitKmh: Int?
    var sectionLengthKm: Double
    var sectionRemainingKm: Double
    var trajectRemainingKm: Double
    var measuredKm: Double
    var measuredSeconds: Double
    var fromStart: Bool
    var averageKmh: Double?
    var allowedKmh: Double?
    var minRemainingSeconds: Double?
    /// Moment van berekenen, in seconden sinds 1970.
    var computedAt: Double
    var unlimited: Bool = false
    var minTotalSeconds: Double?
    /// Afwijkende snelheden op matrixborden in het traject: de trajectcontrole staat dan waarschijnlijk uit.
    var matrixSpeedsKmh: [Int] = []
    /// Geen bruikbare positie: dit zijn de laatste waarden, vastgehouden tot de positie terug is.
    var positionLost: Bool = false

    var measuredTotalKm: Double { measuredKm + sectionRemainingKm }

    /// Afstandsbalk: hoeveel van het gemeten stuk plus de rest al achter je ligt, 0..1.
    var distanceFraction: Double {
        measuredTotalKm <= 0 ? 0 : min(max(measuredKm / measuredTotalKm, 0), 1)
    }

    func elapsedSeconds(at now: Double) -> Double { measuredSeconds + (now - computedAt) }

    /// Tijdbalk: verstreken tijd als deel van de minimale tijd.
    func timeFraction(at now: Double) -> Double? {
        guard let minTotalSeconds, minTotalSeconds > 0 else { return nil }
        return min(max(elapsedSeconds(at: now) / minTotalSeconds, 0), 1)
    }

    /// Minimaal nog te rijden tijd op het moment now (telt door tussen twee antwoorden van de server).
    func minRemainingSeconds(at now: Double) -> Double? {
        minRemainingSeconds.map { max($0 - (now - computedAt), 0) }
    }

    var isTooFast: Bool {
        guard let limitKmh, let averageKmh else { return false }
        return averageKmh > Double(limitKmh)
    }
}

/**
 * Houdt per sectie bij wanneer en waar je hem inreed. De afstand komt van de server, de tijd van de klok
 * van het toestel; samen geven ze het gemiddelde. Valt de positie even weg, dan blijft de meting tot
 * graceSeconds staan.
 */
final class SectionTracker {
    private let clock: () -> Double
    private var sectionId: Int64?
    private var start = 0.0
    private var startRemainingKm = 0.0
    private var fromStart = false
    private var last: SectionProgress?

    private static let startToleranceKm = 0.3
    private static let minKm = 0.2
    private static let minSeconds = 8.0
    private static let graceSeconds = 120.0
    private static let endKm = 0.3

    init(clock: @escaping () -> Double = { Date().timeIntervalSince1970 }) {
        self.clock = clock
    }

    func reset() {
        sectionId = nil
        last = nil
    }

    func hold() -> SectionProgress? {
        guard let previous = last else { return nil }
        if clock() - previous.computedAt > Self.graceSeconds || previous.sectionRemainingKm <= Self.endKm {
            reset()
            return nil
        }
        var copy = previous
        copy.positionLost = true
        return copy
    }

    func update(_ sections: [SectionControl]) -> SectionProgress? {
        guard let here = sections.first(where: { $0.isHere }),
              let remaining = here.sectionUntilKm,
              let length = here.sectionLengthKm, length > 0 else {
            return hold()
        }
        let now = clock()
        if here.sectionOsmId != sectionId {
            sectionId = here.sectionOsmId
            start = now
            startRemainingKm = remaining
            fromStart = length - remaining <= Self.startToleranceKm
            if fromStart { startRemainingKm = length }
        }
        let measuredKm = max(startRemainingKm - remaining, 0)
        let measuredSeconds = now - start
        let average = measuredKm >= Self.minKm && measuredSeconds >= Self.minSeconds ? measuredKm / measuredSeconds * 3600 : nil

        let limit = here.maxSpeedKmh
        var allowed: Double?
        var minRemaining: Double?
        var minTotal: Double?
        var unlimited = false
        if let limit, limit > 0 {
            // Snelste toegestane tijd over het gemeten stuk plus de rest, min wat je al reed.
            let total = (measuredKm + remaining) / Double(limit) * 3600
            minTotal = total
            let budget = total - measuredSeconds
            minRemaining = max(budget, 0)
            if budget <= 0 || remaining <= 0 { unlimited = true } else { allowed = remaining / budget * 3600 }
        }
        let progress = SectionProgress(
            sectionId: here.sectionOsmId,
            name: here.name,
            limitKmh: limit,
            sectionLengthKm: length,
            sectionRemainingKm: remaining,
            trajectRemainingKm: here.untilDistanceKm,
            measuredKm: measuredKm,
            measuredSeconds: measuredSeconds,
            fromStart: fromStart,
            averageKmh: average,
            allowedKmh: allowed,
            minRemainingSeconds: minRemaining,
            computedAt: now,
            unlimited: unlimited,
            minTotalSeconds: minTotal,
            matrixSpeedsKmh: here.matrixSpeedsKmh
        )
        last = progress
        return progress
    }
}

/**
 * Zegt het hardop als je gemiddelde in de sectie boven het maximum komt. Eén keer per keer dat het
 * gebeurt; zakt het gemiddelde weer 2 km/u onder het maximum, dan mag hij opnieuw.
 */
final class SectionSpeedWarning {
    private var sectionId: Int64?
    private var armed = true
    private static let minKm = 1.0
    private static let rearmBelowKmh = 2.0

    func reset() {
        sectionId = nil
        armed = true
    }

    func check(_ progress: SectionProgress?) -> Alert? {
        guard let progress else {
            reset()
            return nil
        }
        if progress.sectionId != sectionId {
            sectionId = progress.sectionId
            armed = true
        }
        guard let limit = progress.limitKmh, let average = progress.averageKmh else { return nil }
        if progress.positionLost || !progress.matrixSpeedsKmh.isEmpty || progress.measuredKm < Self.minKm { return nil }
        if average < Double(limit) - Self.rearmBelowKmh { armed = true }
        let rounded = Int(average.rounded())
        guard armed, rounded > limit else { return nil }
        armed = false
        let allowed = progress.allowedKmh.map { Int($0.rounded()) }
        let fine = rounded >= fineThresholdKmh(limit) ? " Dat is boven de boetegrens." : ""
        let rest = allowed.map { " Rijd de rest hooguit \($0)." } ?? ""
        return Alert(
            id: "sectionspeed-\(progress.sectionId)",
            title: "Gemiddeld \(rounded) km/u, maximaal \(limit)" + (allowed.map { " · mag nog \($0)" } ?? ""),
            spoken: "Trajectcontrole: gemiddeld \(rounded), maximaal \(limit).\(fine)\(rest)"
        )
    }
}
