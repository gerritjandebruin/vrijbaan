import Foundation

/// Een waarschuwing die de app hardop zegt en als melding toont.
struct Alert: Hashable {
    var id: String
    var title: String
    var spoken: String
}

/**
 * Beslist wanneer de app waarschuwt: bij het naderen van een file of een afgesloten rijstrook, eens per
 * plek. Overgenomen van de Android-app (AheadAlerts.kt).
 *
 * Een plek wordt herkend aan weg, rijbaan en kilometrering (afgerond op 500 m), zodat een file die een
 * stukje opschuift niet opnieuw meldt. Verdwijnt een plek uit beeld, dan mag hij later opnieuw.
 */
final class AheadAlerts {
    private let radiusKm: Double
    private let wrongWayRadiusKm: Double
    private var alerted = Set<String>()
    /// Sleutels die niet uit de lijst vóór je komen, zodat check ze niet wist.
    private var itemless = Set<String>()

    /// Korter dan dit nog te gaan: dan is het nieuws dat de file oplost er al.
    private static let inJamMinKm = 0.5

    init(radiusKm: Double = 2.0, wrongWayRadiusKm: Double = 10.0) {
        self.radiusKm = radiusKm
        self.wrongWayRadiusKm = wrongWayRadiusKm
    }

    func reset() {
        alerted.removeAll()
        itemless.removeAll()
    }

    func check(_ ahead: RoadAhead) -> Alert? {
        guard ahead.directionKnown else { return nil }
        let road = ahead.position.road
        let side = "\(ahead.position.carriageway)"
        var candidates: [(String, AheadItem)] = ahead.timeline.compactMap { item in
            let id: String?
            switch item {
            case .slow(let s):
                if s.level == .jam { id = "jam" } else if LaneAdvice.of(s.lanes) != nil { id = "lanes" } else { id = nil }
            case .gantry(let g): id = g.hasClosure ? "closure" : nil
            case .incident(let i): id = i.isWrongWay ? "wrongway" : (i.isHazard ? "incident" : nil)
            case .bridge(let b): id = b.isOpen ? "bridge" : nil
            // Een afsluiting die nu geldt, staat al als rood kruis op de portalen.
            case .planned: id = nil
            }
            guard let id else { return nil }
            // Een spookrijder rijdt: zijn kilometer verschuift elke melding. Eén keer per weg en rijbaan.
            let key = id == "wrongway" ? "\(id)-\(road)-\(side)" : "\(id)-\(road)-\(side)-\(Int((item.km * 2).rounded()))"
            return (key, item)
        }
        // Spookrijders eerst, verder in volgorde van afstand (stabiel).
        candidates = candidates.enumerated().sorted { a, b in
            let wa = a.element.0.hasPrefix("wrongway"), wb = b.element.0.hasPrefix("wrongway")
            return wa != wb ? wa : a.offset < b.offset
        }.map(\.element)

        // De file waar je nu in staat; één keer per file zeggen hoe lang hij nog duurt.
        let inJam: SlowStretch? = ahead.items.lazy.compactMap { item -> SlowStretch? in
            if case .slow(let s) = item { return s }
            return nil
        }.first { $0.level == .jam && ($0.isHere || $0.distanceKm < 0.05) && $0.untilDistanceKm >= Self.inJamMinKm }
        let inJamKey = inJam.map { _ in "injam-\(road)-\(side)" }

        var keep = Set(candidates.map(\.0)).union(sectionKeys(ahead.sectionControls)).union(itemless)
        if let inJamKey { keep.insert(inJamKey) }
        alerted.formIntersection(keep)

        if let found = candidates.first(where: { key, item in
            let radius = key.hasPrefix("wrongway") ? wrongWayRadiusKm : radiusKm
            return !alerted.contains(key) && item.distanceKm >= 0.05 && item.distanceKm <= radius
        }) {
            alerted.insert(found.0)
            return describe(found.0, found.1)
        }
        if let inJam, let inJamKey, !alerted.contains(inJamKey) {
            alerted.insert(inJamKey)
            return inJamAlert(inJamKey, inJam, ahead)
        }
        return checkSections(ahead.sectionControls)
    }

    private func sectionKeys(_ sections: [SectionControl]) -> Set<String> {
        Set(sections.map { "section-\($0.osmId)" })
    }

    /**
     * Een trajectcontrole meldt hij eens: kort voor het begin, of bij het inrijden als hij hem pas dan
     * ziet. Zit je al verder in het traject als de app hem voor het eerst ziet, dan niet.
     */
    func checkSections(_ sections: [SectionControl]) -> Alert? {
        let keys = sectionKeys(sections)
        itemless.formIntersection(keys)
        alerted = alerted.filter { !$0.hasPrefix("section-") || keys.contains($0) }
        let found = sections.map { ("section-\($0.osmId)", $0) }.first { key, section in
            guard !alerted.contains(key) else { return false }
            if section.isHere { return section.untilDistanceKm >= section.lengthKm - 0.5 }
            return section.distanceKm <= 1.0 && !sections.contains { $0.isHere }
        }
        guard let found else {
            for s in sections where s.isHere {
                alerted.insert("section-\(s.osmId)")
                itemless.insert("section-\(s.osmId)")
            }
            return nil
        }
        let (key, section) = found
        alerted.insert(key)
        itemless.insert(key)
        let limit = section.maxSpeedKmh.map { ", maximaal \($0)" } ?? ""
        let total = distanceSpoken(section.lengthKm)
        if section.isHere {
            return Alert(id: key, title: "Trajectcontrole, \(distanceText(section.lengthKm))", spoken: "Trajectcontrole van \(total)\(limit).")
        }
        return Alert(
            id: key,
            title: "Trajectcontrole over \(distanceText(section.distanceKm))",
            spoken: "Over \(distanceSpoken(section.distanceKm)) begint een trajectcontrole van \(total)\(limit)."
        )
    }

    /// "Nog 2,3 kilometer file, ongeveer 9 minuten. Daarna rijdt het door."
    private func inJamAlert(_ key: String, _ jam: SlowStretch, _ ahead: RoadAhead) -> Alert {
        let remaining = jam.untilDistanceKm - max(jam.distanceKm, 0)
        let minutes = Int((remaining / max(jam.averageSpeedKmh, 5) * 60).rounded())
        let slowAfter = ahead.items.contains { item in
            guard case .slow(let s) = item, s != jam else { return false }
            return s.distanceKm >= jam.untilDistanceKm && s.distanceKm - jam.untilDistanceKm < 0.5
        }
        let after = slowAfter ? "Daarna langzaam verkeer." : "Daarna rijdt het door."
        let time = minutes >= 1 ? ", ongeveer \(minutes) \(minutes == 1 ? "minuut" : "minuten")" : ""
        return Alert(
            id: key,
            title: "Nog \(distanceText(remaining)) file" + (minutes >= 1 ? " · ±\(minutes) min" : ""),
            spoken: "Nog \(distanceSpoken(remaining)) file\(time). \(after)"
        )
    }

    private func describe(_ key: String, _ item: AheadItem) -> Alert {
        switch item {
        case .slow(let s):
            let lanes = LaneAdvice.of(s.lanes)
            if s.level != .jam, let lanes {
                return Alert(id: key, title: "\(lanes.title) over \(distanceText(s.distanceKm))",
                             spoken: "Over \(distanceSpoken(s.distanceKm)) \(lanes.spokenAfter).")
            }
            return Alert(
                id: key,
                title: "File over \(distanceText(s.distanceKm))" + (s.causeLabel.map { " · \($0)" } ?? ""),
                spoken: "File over \(distanceSpoken(s.distanceKm)), \(Int(s.averageSpeedKmh.rounded())) kilometer per uur"
                    + (s.causeLabel.map { ", \($0)" } ?? "") + delaySpoken(s.delayMinutes) + "."
                    + (lanes.map { " \($0.spoken)" } ?? "")
            )
        case .bridge(let b):
            return Alert(id: key, title: "Brug open over \(distanceText(b.distanceKm))",
                         spoken: "Over \(distanceSpoken(b.distanceKm)) staat een brug open.")
        case .incident(let i):
            if i.isWrongWay {
                return Alert(id: key, title: "Spookrijder over \(distanceText(i.distanceKm))",
                             spoken: "Let op, spookrijder gemeld over \(distanceSpoken(i.distanceKm)). Rijd rechts en haal niet in.")
            }
            return Alert(id: key, title: "\(i.label.capitalizedFirst) over \(distanceText(i.distanceKm))",
                         spoken: "Over \(distanceSpoken(i.distanceKm)): \(i.label).")
        case .gantry(let g):
            let closed = g.lanes.filter { $0.aspect == .redCross }.compactMap(\.lane)
            let lanes: String
            switch closed.count {
            case 0: lanes = "Rijstrook afgesloten"
            case 1: lanes = "Strook \(closed[0]) dicht"
            default: lanes = "Stroken \(closed.dropLast().map(String.init).joined(separator: ", ")) en \(closed.last!) dicht"
            }
            return Alert(
                id: key,
                title: "\(lanes) over \(distanceText(g.distanceKm))" + (g.causeLabel.map { " · \($0)" } ?? ""),
                spoken: "Over \(distanceSpoken(g.distanceKm)): \(lanes.lowercased(with: dutch))" + (g.causeLabel.map { ", \($0)" } ?? "") + "."
            )
        case .planned:
            return Alert(id: key, title: "", spoken: "")
        }
    }

    /// ", 6 minuten vertraging" vanaf 2 minuten; korter is het niet waard om te zeggen.
    private func delaySpoken(_ minutes: Double) -> String {
        let rounded = Int(minutes.rounded())
        return rounded >= 2 ? ", \(rounded) minuten vertraging" : ""
    }
}

func distanceText(_ km: Double) -> String {
    km < 1.0 ? "\(Int((km * 1000 / 100).rounded()) * 100) m" : nl("%.1f km", km)
}

func distanceSpoken(_ km: Double) -> String {
    if km < 1.0 { return "\(Int((km * 1000 / 100).rounded()) * 100) meter" }
    if km < 1.25 { return "1 kilometer" }
    return nl("%.1f kilometer", km)
}
