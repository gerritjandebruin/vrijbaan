import Foundation

/// Waar de app nu staat met het volgen van je positie.
enum LocationStatus: Hashable {
    /// Locatievolgen staat uit, of er is geen toestemming.
    case disabled
    /// Volgen staat aan, wachten op de eerste positiebepaling.
    case searching
    /// Positie bekend, maar de server heeft nog geen verkeersgegevens.
    case awaitingData
    /// Positie bekend, maar geen snelweg in de buurt; wel eventueel een trajectcontrole (N-weg).
    case offRoad(sections: [SectionControl])
    case onRoad(RoadAhead)
}

/**
 * Korte samenvatting voor de Live Activity, zoals de vaste melding van de Android-app
 * (DrivingService.summary): "A2 → Amsterdam" en "File over 4,1 km · 31 km/u".
 */
enum DrivingSummary {
    static func content(status: LocationStatus, section: SectionProgress?, demo: Bool) -> VrijbaanActivityAttributes.ContentState {
        func state(_ headline: String, _ detail: String? = nil, severity: Int = 0, road: String? = nil,
                   towards: String? = nil, limit: Int? = nil) -> VrijbaanActivityAttributes.ContentState {
            .init(road: road, towards: towards, headline: headline, detail: detail, severity: severity, speedLimitKmh: limit, demo: demo)
        }
        switch status {
        case .disabled, .searching:
            return state("Positie bepalen…")
        case .awaitingData:
            return state("Server laadt de verkeersgegevens…")
        case .offRoad(let sections):
            if let first = sections.first {
                return state("Trajectcontrole", sectionText(first, section), severity: section?.isTooFast == true ? 2 : 1, limit: first.maxSpeedKmh)
            }
            return state("Geen snelweg in de buurt")
        case .onRoad(let ahead):
            let road = ahead.position.road
            let towards = ahead.place.towards
            let limit = ahead.signHereKmh ?? ahead.legalSpeedKmh
            guard ahead.directionKnown else {
                return state("Rijrichting bepalen…", nil, road: road, towards: towards, limit: limit)
            }
            if let wrongWay = ahead.incidents.first(where: { $0.isWrongWay }) {
                return state("Spookrijder over \(distanceText(wrongWay.distanceKm))", "Rijd rechts en haal niet in", severity: 2,
                             road: road, towards: towards, limit: limit)
            }
            if let here = ahead.sectionControls.first(where: { $0.isHere }) {
                return state("Trajectcontrole", sectionText(here, section), severity: section?.isTooFast == true ? 2 : 1,
                             road: road, towards: towards, limit: here.maxSpeedKmh ?? limit)
            }
            for item in ahead.items {
                switch item {
                case .slow(let s):
                    let what = s.level == .jam ? "File" : "Langzaam"
                    let headline = s.isHere || s.distanceKm < 0.05
                        ? "\(what) hier, nog \(nl("%.1f km", s.untilDistanceKm))"
                        : "\(what) over \(nl("%.1f km", s.distanceKm))"
                    let detail = (["\(Int(s.averageSpeedKmh.rounded())) km/u", delayText(s.delayMinutes), s.causeLabel] as [String?])
                        .compactMap { $0 }.joined(separator: " · ")
                    return state(headline, detail, severity: s.level == .jam ? 2 : 1, road: road, towards: towards, limit: limit)
                case .gantry(let g) where g.hasClosure:
                    return state("Afsluiting over \(nl("%.1f km", g.distanceKm))", g.causeLabel?.capitalizedFirst, severity: 2,
                                 road: road, towards: towards, limit: limit)
                default:
                    continue
                }
            }
            return state("Vrije baan", "Niets binnen \(Int(ahead.lookaheadKm.rounded())) km", road: road, towards: towards, limit: limit)
        }
    }

    static func sectionText(_ section: SectionControl, _ progress: SectionProgress?) -> String {
        let limit = section.maxSpeedKmh.map { " · max \($0)" } ?? ""
        if !section.matrixSpeedsKmh.isEmpty {
            return "Waarschijnlijk uit: borden \(section.matrixSpeedsKmh.map(String.init).joined(separator: "/"))"
        }
        if let progress, progress.positionLost {
            let average = progress.averageKmh.map { " · laatst gem. \(Int($0.rounded()))" } ?? ""
            return "GPS kwijt\(average)\(limit)"
        }
        if section.isHere, let progress {
            let average = progress.averageKmh.map { "gem. \(Int($0.rounded()))" } ?? "gem. –"
            let allowed = progress.unlimited ? " · mag nog vrij" : (progress.allowedKmh.map { " · mag \(Int($0.rounded()))" } ?? "")
            return "\(average)\(allowed)\(limit)"
        }
        if section.isHere { return "Nog \(nl("%.1f km", section.untilDistanceKm))\(limit)" }
        return "Over \(nl("%.1f km", section.distanceKm))\(limit)"
    }
}
