import Foundation

/*
 * De JSON van de Vrijbaan-server (server/ in deze repo), één-op-één met de Android-app
 * (app/src/main/java/nl/vrijbaan/api/Models.kt). Onbekende velden worden genegeerd, een onbekende
 * bordwaarde wordt .unknown en een onbekend soort item wordt overgeslagen, zodat een nieuwere server
 * een oudere app niet breekt.
 */

enum Carriageway: String, Codable, Hashable {
    case right = "R"
    case left = "L"
    case unknown = "?"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = Carriageway(rawValue: raw) ?? .unknown
    }
}

enum SignalAspect: String, Codable, Hashable {
    case redCross = "red_cross"
    case mergeLeft = "merge_left"
    case mergeRight = "merge_right"
    case closedAhead = "closed_ahead"
    case speedLimit = "speed_limit"
    case laneOpen = "lane_open"
    case endOfRestrictions = "end_of_restrictions"
    case blank
    case unknown

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = SignalAspect(rawValue: raw) ?? .unknown
    }
}

enum SpeedLevel: String, Codable, Hashable {
    case slow
    case jam

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = SpeedLevel(rawValue: raw) ?? .slow
    }
}

/// Leest een veld met een standaardwaarde als het ontbreekt of null is.
extension KeyedDecodingContainer {
    func value<T: Decodable>(_ key: Key, _ fallback: T) -> T {
        ((try? decodeIfPresent(T.self, forKey: key)) ?? nil) ?? fallback
    }

    func optional<T: Decodable>(_ key: Key) -> T? {
        (try? decodeIfPresent(T.self, forKey: key)) ?? nil
    }
}

struct Place: Decodable, Hashable {
    var label: String
    var name: String
    var kind: String
    var km: Double

    enum CodingKeys: String, CodingKey { case label, name, kind, km }

    init(label: String, name: String? = nil, kind: String = "", km: Double = 0) {
        self.label = label
        self.name = name ?? label
        self.kind = kind
        self.km = km
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        label = try c.decode(String.self, forKey: .label)
        name = c.value(.name, label)
        kind = c.value(.kind, "")
        km = c.value(.km, 0.0)
    }
}

struct LaneSign: Decodable, Hashable {
    var lane: Int?
    var aspect: SignalAspect
    var speedLimitKmh: Int?

    enum CodingKeys: String, CodingKey {
        case lane, aspect
        case speedLimitKmh = "speed_limit_kmh"
    }

    init(lane: Int?, aspect: SignalAspect, speedLimitKmh: Int? = nil) {
        self.lane = lane
        self.aspect = aspect
        self.speedLimitKmh = speedLimitKmh
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        lane = c.optional(.lane)
        aspect = c.value(.aspect, SignalAspect.unknown)
        speedLimitKmh = c.optional(.speedLimitKmh)
    }
}

/// Gemiddelde snelheid op één rijstrook; strook 1 is de linkerstrook.
struct LaneSpeed: Decodable, Hashable {
    var lane: Int
    var averageSpeedKmh: Double

    enum CodingKeys: String, CodingKey {
        case lane
        case averageSpeedKmh = "average_speed_kmh"
    }
}

/// Een reeks gelijke portalen vóór je.
struct GantryAhead: Decodable, Hashable {
    var distanceKm: Double
    var untilDistanceKm: Double
    var km: Double
    var gantryCount: Int
    var hasClosure: Bool
    var speedLimitKmh: Int?
    var lanes: [LaneSign]
    /// Waarom er een strook dicht is, bijv. "werkzaamheden"; nil als NDW het niet meldt.
    var causeLabel: String?

    enum CodingKeys: String, CodingKey {
        case km, lanes
        case distanceKm = "distance_km"
        case untilDistanceKm = "until_distance_km"
        case gantryCount = "gantry_count"
        case hasClosure = "has_closure"
        case speedLimitKmh = "speed_limit_kmh"
        case causeLabel = "cause_label"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        distanceKm = try c.decode(Double.self, forKey: .distanceKm)
        untilDistanceKm = try c.decode(Double.self, forKey: .untilDistanceKm)
        km = try c.decode(Double.self, forKey: .km)
        gantryCount = c.value(.gantryCount, 1)
        hasClosure = c.value(.hasClosure, false)
        speedLimitKmh = c.optional(.speedLimitKmh)
        lanes = c.value(.lanes, [])
        causeLabel = c.optional(.causeLabel)
    }
}

/// Een stuk weg vóór je waar het langzaam gaat of vaststaat.
struct SlowStretch: Decodable, Hashable {
    var distanceKm: Double
    var untilDistanceKm: Double
    var km: Double
    var level: SpeedLevel
    var isHere: Bool
    var averageSpeedKmh: Double
    var minSpeedKmh: Double
    /// Per rijstrook over het wegvak; leeg als minder dan twee stroken bekend zijn.
    var lanes: [LaneSpeed]
    /// Waarom het hier vaststaat, bijv. "ongeval"; nil als NDW het niet meldt.
    var causeLabel: String?
    /// Extra reistijd vanaf je positie ten opzichte van de maximumsnelheid.
    var delayMinutes: Double

    var lengthKm: Double { untilDistanceKm - distanceKm }

    enum CodingKeys: String, CodingKey {
        case km, level, lanes
        case distanceKm = "distance_km"
        case untilDistanceKm = "until_distance_km"
        case isHere = "is_here"
        case averageSpeedKmh = "average_speed_kmh"
        case minSpeedKmh = "min_speed_kmh"
        case causeLabel = "cause_label"
        case delayMinutes = "delay_minutes"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        distanceKm = try c.decode(Double.self, forKey: .distanceKm)
        untilDistanceKm = try c.decode(Double.self, forKey: .untilDistanceKm)
        km = try c.decode(Double.self, forKey: .km)
        level = c.value(.level, SpeedLevel.slow)
        isHere = c.value(.isHere, false)
        averageSpeedKmh = try c.decode(Double.self, forKey: .averageSpeedKmh)
        minSpeedKmh = try c.decode(Double.self, forKey: .minSpeedKmh)
        lanes = c.value(.lanes, [])
        causeLabel = c.optional(.causeLabel)
        delayMinutes = c.value(.delayMinutes, 0.0)
    }

    init(distanceKm: Double, untilDistanceKm: Double, km: Double, level: SpeedLevel, isHere: Bool = false,
         averageSpeedKmh: Double, minSpeedKmh: Double, lanes: [LaneSpeed] = [], causeLabel: String? = nil,
         delayMinutes: Double = 0) {
        self.distanceKm = distanceKm
        self.untilDistanceKm = untilDistanceKm
        self.km = km
        self.level = level
        self.isHere = isHere
        self.averageSpeedKmh = averageSpeedKmh
        self.minSpeedKmh = minSpeedKmh
        self.lanes = lanes
        self.causeLabel = causeLabel
        self.delayMinutes = delayMinutes
    }
}

/// Een ongeval, pechgeval, stilstaand voertuig, voorwerp of spookrijder vóór je.
struct IncidentAhead: Decodable, Hashable {
    var distanceKm: Double
    var untilDistanceKm: Double
    var km: Double
    /// accident, breakdown, vehicle, obstruction of wrong_way.
    var kind: String
    var label: String

    var isWrongWay: Bool { kind == "wrong_way" }
    /// Een spookrijder, ongeval of voorwerp op de weg is reden om te waarschuwen; een pechgeval niet.
    var isHazard: Bool { isWrongWay || kind == "accident" || kind == "obstruction" }

    enum CodingKeys: String, CodingKey {
        case km, kind, label
        case distanceKm = "distance_km"
        case untilDistanceKm = "until_distance_km"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        distanceKm = try c.decode(Double.self, forKey: .distanceKm)
        untilDistanceKm = try c.decode(Double.self, forKey: .untilDistanceKm)
        km = try c.decode(Double.self, forKey: .km)
        kind = c.value(.kind, "")
        label = c.value(.label, "")
    }
}

/// Een beweegbare brug vóór je die nu open is of binnen een half uur opengaat (NDW-planning).
struct BridgeAhead: Decodable, Hashable {
    var distanceKm: Double
    var untilDistanceKm: Double
    var km: Double
    var isOpen: Bool
    /// Epoch-seconden.
    var opensAt: Double
    var closesAt: Double
    var near: Place?

    enum CodingKeys: String, CodingKey {
        case km, near
        case distanceKm = "distance_km"
        case untilDistanceKm = "until_distance_km"
        case isOpen = "is_open"
        case opensAt = "opens_at"
        case closesAt = "closes_at"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        distanceKm = try c.decode(Double.self, forKey: .distanceKm)
        untilDistanceKm = try c.decode(Double.self, forKey: .untilDistanceKm)
        km = try c.decode(Double.self, forKey: .km)
        isOpen = c.value(.isOpen, false)
        opensAt = c.value(.opensAt, 0.0)
        closesAt = c.value(.closesAt, 0.0)
        near = c.optional(.near)
    }
}

/// Een afsluiting uit de planning van Rijkswaterstaat vóór je, die nu geldt of binnen drie uur begint.
struct PlannedAhead: Decodable, Hashable {
    var distanceKm: Double
    var untilDistanceKm: Double
    var km: Double
    /// Epoch-seconden; nil = open.
    var start: Double?
    var end: Double?
    var active: Bool
    /// "rijbaan dicht" of "weg dicht".
    var label: String

    enum CodingKeys: String, CodingKey {
        case km, start, end, active, label
        case distanceKm = "distance_km"
        case untilDistanceKm = "until_distance_km"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        distanceKm = try c.decode(Double.self, forKey: .distanceKm)
        untilDistanceKm = try c.decode(Double.self, forKey: .untilDistanceKm)
        km = try c.decode(Double.self, forKey: .km)
        start = c.optional(.start)
        end = c.optional(.end)
        active = c.value(.active, false)
        label = c.value(.label, "dicht")
    }
}

/// Alles wat in de tijdlijn vóór je kan staan.
enum AheadItem: Hashable {
    case gantry(GantryAhead)
    case slow(SlowStretch)
    case incident(IncidentAhead)
    case bridge(BridgeAhead)
    case planned(PlannedAhead)

    var distanceKm: Double {
        switch self {
        case .gantry(let i): i.distanceKm
        case .slow(let i): i.distanceKm
        case .incident(let i): i.distanceKm
        case .bridge(let i): i.distanceKm
        case .planned(let i): i.distanceKm
        }
    }

    var km: Double {
        switch self {
        case .gantry(let i): i.km
        case .slow(let i): i.km
        case .incident(let i): i.km
        case .bridge(let i): i.km
        case .planned(let i): i.km
        }
    }
}

/// Een item uit `items`, of nil als de server een soort stuurt die deze versie niet kent.
private struct AnyAheadItem: Decodable {
    let item: AheadItem?

    private enum TypeKey: String, CodingKey { case type }

    init(from decoder: Decoder) throws {
        let type = try? decoder.container(keyedBy: TypeKey.self).decode(String.self, forKey: .type)
        switch type {
        case "gantry": item = (try? GantryAhead(from: decoder)).map(AheadItem.gantry)
        case "slow": item = (try? SlowStretch(from: decoder)).map(AheadItem.slow)
        case "incident": item = (try? IncidentAhead(from: decoder)).map(AheadItem.incident)
        case "bridge": item = (try? BridgeAhead(from: decoder)).map(AheadItem.bridge)
        case "planned": item = (try? PlannedAhead(from: decoder)).map(AheadItem.planned)
        default: item = nil
        }
    }
}

/// Een lijst waarin een kapot of onbekend element wordt overgeslagen in plaats van alles te laten mislukken.
private struct Lenient<T: Decodable>: Decodable {
    let value: T?
    init(from decoder: Decoder) throws { value = try? T(from: decoder) }
}

extension KeyedDecodingContainer {
    func lenientList<T: Decodable>(_ key: Key) -> [T] {
        ((try? decodeIfPresent([Lenient<T>].self, forKey: key)) ?? nil)?.compactMap(\.value) ?? []
    }
}

/// Een rijksweg die nu dicht is of binnen een etmaal dichtgaat (landelijk overzicht).
struct PlannedClosure: Decodable, Hashable {
    var road: String
    var carriageway: Carriageway
    var kmFrom: Double
    var kmTo: Double
    var start: Double?
    var end: Double?
    var active: Bool
    var label: String
    var towards: String?
    var between: String?

    enum CodingKeys: String, CodingKey {
        case road, carriageway, start, end, active, label, towards, between
        case kmFrom = "km_from"
        case kmTo = "km_to"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        road = try c.decode(String.self, forKey: .road)
        carriageway = c.value(.carriageway, Carriageway.unknown)
        kmFrom = try c.decode(Double.self, forKey: .kmFrom)
        kmTo = try c.decode(Double.self, forKey: .kmTo)
        start = c.optional(.start)
        end = c.optional(.end)
        active = c.value(.active, false)
        label = c.value(.label, "dicht")
        towards = c.optional(.towards)
        between = c.optional(.between)
    }
}

/// Een trajectcontrole op jouw weg en rijbaan, waar je in zit of die vóór je begint.
struct SectionControl: Decodable, Hashable {
    var name: String
    var distanceKm: Double
    var untilDistanceKm: Double
    var lengthKm: Double
    var isHere: Bool
    /// Wat nu geldt, met de tijdregels uit OpenStreetMap toegepast.
    var maxSpeedKmh: Int?
    /// Bijv. "130 19:00-06:00, anders 100"; nil als er geen tijdregel is.
    var maxSpeedNote: String?
    var maxSpeedDependsOnSigns: Bool
    /// Afwijkende snelheden op matrixborden in het traject; dan staat de trajectcontrole uit (OM).
    var matrixSpeedsKmh: [Int]
    var osmId: Int64
    /// De huidige sectie: het OM middelt per sectie, niet over het hele traject.
    var sectionOsmId: Int64
    var sectionUntilKm: Double?
    var sectionLengthKm: Double?

    enum CodingKeys: String, CodingKey {
        case name
        case distanceKm = "distance_km"
        case untilDistanceKm = "until_distance_km"
        case lengthKm = "length_km"
        case isHere = "is_here"
        case maxSpeedKmh = "max_speed_kmh"
        case maxSpeedNote = "max_speed_note"
        case maxSpeedDependsOnSigns = "max_speed_depends_on_signs"
        case matrixSpeedsKmh = "matrix_speeds_kmh"
        case osmId = "osm_id"
        case sectionOsmId = "section_osm_id"
        case sectionUntilKm = "section_until_km"
        case sectionLengthKm = "section_length_km"
    }

    init(name: String, distanceKm: Double, untilDistanceKm: Double, lengthKm: Double, isHere: Bool,
         maxSpeedKmh: Int? = nil, matrixSpeedsKmh: [Int] = [], osmId: Int64 = 0, sectionOsmId: Int64? = nil,
         sectionUntilKm: Double? = nil, sectionLengthKm: Double? = nil) {
        self.name = name
        self.distanceKm = distanceKm
        self.untilDistanceKm = untilDistanceKm
        self.lengthKm = lengthKm
        self.isHere = isHere
        self.maxSpeedKmh = maxSpeedKmh
        self.maxSpeedNote = nil
        self.maxSpeedDependsOnSigns = false
        self.matrixSpeedsKmh = matrixSpeedsKmh
        self.osmId = osmId
        self.sectionOsmId = sectionOsmId ?? osmId
        self.sectionUntilKm = sectionUntilKm
        self.sectionLengthKm = sectionLengthKm
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name)
        distanceKm = try c.decode(Double.self, forKey: .distanceKm)
        untilDistanceKm = try c.decode(Double.self, forKey: .untilDistanceKm)
        lengthKm = try c.decode(Double.self, forKey: .lengthKm)
        isHere = c.value(.isHere, false)
        maxSpeedKmh = c.optional(.maxSpeedKmh)
        maxSpeedNote = c.optional(.maxSpeedNote)
        maxSpeedDependsOnSigns = c.value(.maxSpeedDependsOnSigns, false)
        matrixSpeedsKmh = c.value(.matrixSpeedsKmh, [])
        osmId = c.value(.osmId, Int64(0))
        sectionOsmId = c.value(.sectionOsmId, osmId)
        sectionUntilKm = c.optional(.sectionUntilKm)
        sectionLengthKm = c.optional(.sectionLengthKm)
    }
}

/// Toestand voor de rijrichting; de client stuurt hem bij elke aanvraag terug.
struct Tracker: Decodable, Hashable {
    var road: String?
    var anchorKm: Double
    var direction: Carriageway

    enum CodingKeys: String, CodingKey {
        case road, direction
        case anchorKm = "anchor_km"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        road = c.optional(.road)
        anchorKm = c.value(.anchorKm, 0.0)
        direction = c.value(.direction, Carriageway.unknown)
    }
}

struct RoadPosition: Decodable, Hashable {
    var road: String
    var carriageway: Carriageway
    var km: Double
    var distanceToRoadM: Double

    enum CodingKeys: String, CodingKey {
        case road, carriageway, km
        case distanceToRoadM = "distance_to_road_m"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        road = try c.decode(String.self, forKey: .road)
        carriageway = c.value(.carriageway, Carriageway.unknown)
        km = try c.decode(Double.self, forKey: .km)
        distanceToRoadM = c.value(.distanceToRoadM, 0.0)
    }
}

struct PlaceHere: Decodable, Hashable {
    var towards: String?
    var label: String?
    var previous: Place?
    var next: Place?

    init() {}

    enum CodingKeys: String, CodingKey { case towards, label, previous, next }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        towards = c.optional(.towards)
        label = c.optional(.label)
        previous = c.optional(.previous)
        next = c.optional(.next)
    }
}

struct SpeedBucket: Decodable, Hashable {
    var fromKm: Double
    var toKm: Double
    var averageSpeedKmh: Double?

    enum CodingKeys: String, CodingKey {
        case fromKm = "from_km"
        case toKm = "to_km"
        case averageSpeedKmh = "average_speed_kmh"
    }
}

/// Eén meetpunt vóór je: afstand (negatief = net achter je) en gemeten snelheid.
struct SpeedPoint: Decodable, Hashable {
    var km: Double
    var kmh: Double
}

/// Antwoord van `/api/ahead`. Bij `off_road` en `awaiting_data` zijn alleen status en updatedAt gevuld.
struct AheadResponse: Decodable {
    var status: String
    var updatedAt: Double?
    var tracker: Tracker?
    var position: RoadPosition?
    var place: PlaceHere?
    var directionKnown: Bool
    var speedHereKmh: Double?
    var laneSpeedsHere: [LaneSpeed]
    var signHereKmh: Int?
    /// Het verkeersbord langs de weg (RWS, per wegvak), met tijdvak toegepast; nil buiten de rijkswegen.
    var legalSpeedKmh: Int?
    /// Bijv. "6-19 u 100, anders 130"; nil zonder tijdvak.
    var legalSpeedNote: String?
    var lookaheadKm: Double
    var profile: [SpeedBucket]
    var speedPoints: [SpeedPoint]
    var items: [AheadItem]
    var incidents: [IncidentAhead]
    var bridges: [BridgeAhead]
    var planned: [PlannedAhead]
    var delayMinutes: Double
    var sectionControls: [SectionControl]

    enum CodingKeys: String, CodingKey {
        case status, tracker, position, place, profile, items, incidents, bridges, planned
        case updatedAt = "updated_at"
        case directionKnown = "direction_known"
        case speedHereKmh = "speed_here_kmh"
        case laneSpeedsHere = "lane_speeds_here"
        case signHereKmh = "sign_here_kmh"
        case legalSpeedKmh = "legal_speed_kmh"
        case legalSpeedNote = "legal_speed_note"
        case lookaheadKm = "lookahead_km"
        case speedPoints = "speed_points"
        case delayMinutes = "delay_minutes"
        case sectionControls = "section_controls"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        status = try c.decode(String.self, forKey: .status)
        updatedAt = c.optional(.updatedAt)
        tracker = c.optional(.tracker)
        position = c.optional(.position)
        place = c.optional(.place)
        directionKnown = c.value(.directionKnown, false)
        speedHereKmh = c.optional(.speedHereKmh)
        laneSpeedsHere = c.lenientList(.laneSpeedsHere)
        signHereKmh = c.optional(.signHereKmh)
        legalSpeedKmh = c.optional(.legalSpeedKmh)
        legalSpeedNote = c.optional(.legalSpeedNote)
        lookaheadKm = c.value(.lookaheadKm, 20.0)
        profile = c.lenientList(.profile)
        speedPoints = c.lenientList(.speedPoints)
        let raw: [AnyAheadItem] = c.lenientList(.items)
        items = raw.compactMap(\.item)
        incidents = c.lenientList(.incidents)
        bridges = c.lenientList(.bridges)
        planned = c.lenientList(.planned)
        delayMinutes = c.value(.delayMinutes, 0.0)
        sectionControls = c.lenientList(.sectionControls)
    }

    func roadAhead() -> RoadAhead? {
        guard status == "on_road", let position else { return nil }
        return RoadAhead(
            position: position,
            place: place ?? PlaceHere(),
            directionKnown: directionKnown,
            speedHereKmh: speedHereKmh,
            signHereKmh: signHereKmh,
            lookaheadKm: lookaheadKm,
            profile: profile,
            items: items,
            laneSpeedsHere: laneSpeedsHere,
            sectionControls: sectionControls,
            speedPoints: speedPoints,
            incidents: incidents,
            bridges: bridges,
            planned: planned,
            delayMinutes: delayMinutes,
            legalSpeedKmh: legalSpeedKmh,
            legalSpeedNote: legalSpeedNote
        )
    }
}

/// Wat er op jouw weg in jouw richting vóór je ligt.
struct RoadAhead: Hashable {
    var position: RoadPosition
    var place: PlaceHere
    var directionKnown: Bool
    var speedHereKmh: Double?
    var signHereKmh: Int?
    var lookaheadKm: Double
    var profile: [SpeedBucket]
    var items: [AheadItem]
    var laneSpeedsHere: [LaneSpeed] = []
    var sectionControls: [SectionControl] = []
    var speedPoints: [SpeedPoint] = []
    var incidents: [IncidentAhead] = []
    var bridges: [BridgeAhead] = []
    var planned: [PlannedAhead] = []
    /// Extra reistijd over alle files en langzame stukken binnen lookaheadKm.
    var delayMinutes: Double = 0
    var legalSpeedKmh: Int?
    var legalSpeedNote: String?

    /// Alles voor de tijdlijn op afstand: portalen, files, losse incidenten, bruggen en geplande afsluitingen.
    var timeline: [AheadItem] {
        let all = items + incidents.map(AheadItem.incident) + bridges.map(AheadItem.bridge) + planned.map(AheadItem.planned)
        // Stabiel sorteren, net als sortedBy in Kotlin.
        return all.enumerated().sorted { a, b in
            a.element.distanceKm != b.element.distanceKm ? a.element.distanceKm < b.element.distanceKm : a.offset < b.offset
        }.map(\.element)
    }
}

struct Closure: Decodable, Hashable {
    var signId: String
    var road: String?
    var carriageway: Carriageway
    var km: Double?
    var lane: Int?
    var aspect: SignalAspect
    var hard: Bool
    var towards: String?
    var near: Place?

    enum CodingKeys: String, CodingKey {
        case road, carriageway, km, lane, aspect, hard, towards, near
        case signId = "sign_id"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        signId = try c.decode(String.self, forKey: .signId)
        road = c.optional(.road)
        carriageway = c.value(.carriageway, Carriageway.unknown)
        km = c.optional(.km)
        lane = c.optional(.lane)
        aspect = c.value(.aspect, SignalAspect.unknown)
        hard = c.value(.hard, false)
        towards = c.optional(.towards)
        near = c.optional(.near)
    }
}

struct Jam: Decodable, Hashable {
    var road: String
    var carriageway: Carriageway
    var kmFrom: Double
    var kmTo: Double
    var lengthKm: Double
    var averageSpeedKmh: Double
    var minSpeedKmh: Double
    var towards: String?
    var label: String?
    var closures: [Closure]

    enum CodingKeys: String, CodingKey {
        case road, carriageway, towards, label, closures
        case kmFrom = "km_from"
        case kmTo = "km_to"
        case lengthKm = "length_km"
        case averageSpeedKmh = "average_speed_kmh"
        case minSpeedKmh = "min_speed_kmh"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        road = try c.decode(String.self, forKey: .road)
        carriageway = c.value(.carriageway, Carriageway.unknown)
        kmFrom = try c.decode(Double.self, forKey: .kmFrom)
        kmTo = try c.decode(Double.self, forKey: .kmTo)
        lengthKm = try c.decode(Double.self, forKey: .lengthKm)
        averageSpeedKmh = try c.decode(Double.self, forKey: .averageSpeedKmh)
        minSpeedKmh = try c.decode(Double.self, forKey: .minSpeedKmh)
        towards = c.optional(.towards)
        label = c.optional(.label)
        closures = c.lenientList(.closures)
    }
}

struct Overview: Decodable {
    var updatedAt: Double?
    var jams: [Jam]
    var closures: [Closure]
    var planned: [PlannedClosure]

    enum CodingKeys: String, CodingKey {
        case jams, closures, planned
        case updatedAt = "updated_at"
    }

    init() {
        jams = []
        closures = []
        planned = []
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        updatedAt = c.optional(.updatedAt)
        jams = c.lenientList(.jams)
        closures = c.lenientList(.closures)
        planned = c.lenientList(.planned)
    }
}

struct Health: Decodable {
    var ready: Bool
    var updatedAt: Double?
    var signals: Int
    var measurements: Int
    var lastError: String?

    enum CodingKeys: String, CodingKey {
        case ready, signals, measurements
        case updatedAt = "updated_at"
        case lastError = "last_error"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        ready = c.value(.ready, false)
        updatedAt = c.optional(.updatedAt)
        signals = c.value(.signals, 0)
        measurements = c.value(.measurements, 0)
        lastError = c.optional(.lastError)
    }
}

/// Meetpunten langs een weg in rijrichting, voor de demo-modus.
struct RoutePoint: Decodable, Hashable {
    var km: Double
    var lat: Double
    var lon: Double
}

struct RouteResponse: Decodable {
    var points: [RoutePoint]

    enum CodingKeys: String, CodingKey { case points }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        points = c.lenientList(.points)
    }
}
