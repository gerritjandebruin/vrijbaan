package nl.vrijbaan.api

import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * De JSON van de Vrijbaan-server (server/ in deze repo), één-op-één. Zie server/README.md voor de
 * betekenis van de velden. Onbekende velden worden genegeerd en een onbekende bordwaarde wordt
 * UNKNOWN (zie [VrijbaanApi.json]), zodat een nieuwere server een oudere app niet breekt.
 */

@Serializable
enum class Carriageway {
    @SerialName("R") RIGHT,
    @SerialName("L") LEFT,
    @SerialName("?") UNKNOWN,
}

@Serializable
enum class SignalAspect {
    @SerialName("red_cross") RED_CROSS,
    @SerialName("merge_left") MERGE_LEFT,
    @SerialName("merge_right") MERGE_RIGHT,
    @SerialName("closed_ahead") CLOSED_AHEAD,
    @SerialName("speed_limit") SPEED_LIMIT,
    @SerialName("lane_open") LANE_OPEN,
    @SerialName("end_of_restrictions") END_OF_RESTRICTIONS,
    @SerialName("blank") BLANK,
    @SerialName("unknown") UNKNOWN,
}

@Serializable
data class Place(
    val label: String,
    val name: String = label,
    val kind: String = "",
    val km: Double = 0.0,
)

@Serializable
data class LaneSign(
    val lane: Int? = null,
    val aspect: SignalAspect = SignalAspect.UNKNOWN,
    @SerialName("speed_limit_kmh") val speedLimitKmh: Int? = null,
)

/** Gemiddelde snelheid op één rijstrook; strook 1 is de linkerstrook. */
@Serializable
data class LaneSpeed(
    val lane: Int,
    @SerialName("average_speed_kmh") val averageSpeedKmh: Double,
)

@Serializable
sealed interface AheadItem {
    val distanceKm: Double
    val untilDistanceKm: Double
    val km: Double
}

/** Een reeks gelijke portalen vóór je. */
@Serializable
@SerialName("gantry")
data class GantryAhead(
    @SerialName("distance_km") override val distanceKm: Double,
    @SerialName("until_distance_km") override val untilDistanceKm: Double,
    override val km: Double,
    @SerialName("gantry_count") val gantryCount: Int = 1,
    @SerialName("has_closure") val hasClosure: Boolean = false,
    @SerialName("speed_limit_kmh") val speedLimitKmh: Int? = null,
    val lanes: List<LaneSign> = emptyList(),
    /** Waarom er een strook dicht is, bijv. "werkzaamheden"; null als NDW het niet meldt. */
    @SerialName("cause_label") val causeLabel: String? = null,
) : AheadItem

@Serializable
enum class SpeedLevel {
    @SerialName("slow") SLOW,
    @SerialName("jam") JAM,
}

/** Een stuk weg vóór je waar het langzaam gaat of vaststaat. */
@Serializable
@SerialName("slow")
data class SlowStretch(
    @SerialName("distance_km") override val distanceKm: Double,
    @SerialName("until_distance_km") override val untilDistanceKm: Double,
    override val km: Double,
    val level: SpeedLevel = SpeedLevel.SLOW,
    @SerialName("is_here") val isHere: Boolean = false,
    @SerialName("average_speed_kmh") val averageSpeedKmh: Double,
    @SerialName("min_speed_kmh") val minSpeedKmh: Double,
    /** Per rijstrook over het wegvak; leeg als minder dan twee stroken bekend zijn. */
    val lanes: List<LaneSpeed> = emptyList(),
    /** Waarom het hier vaststaat, bijv. "ongeval"; null als NDW het niet meldt. */
    @SerialName("cause_label") val causeLabel: String? = null,
    /** Extra reistijd vanaf je positie ten opzichte van de maximumsnelheid; 0 bij een server die dit nog niet stuurt. */
    @SerialName("delay_minutes") val delayMinutes: Double = 0.0,
) : AheadItem {
    val lengthKm: Double get() = untilDistanceKm - distanceKm
}

/**
 * Een ongeval, pechgeval, stilstaand voertuig of voorwerp vóór je dat (nog) geen file of afsluiting
 * verklaart. De server stuurt deze los van `items`, zodat een oudere app het antwoord blijft lezen.
 */
@Serializable
@SerialName("incident")
data class IncidentAhead(
    @SerialName("distance_km") override val distanceKm: Double,
    @SerialName("until_distance_km") override val untilDistanceKm: Double,
    override val km: Double,
    /** accident, breakdown, vehicle of obstruction. */
    val kind: String = "",
    val label: String = "",
) : AheadItem {
    /** Een spookrijder op jouw rijbaan (of op een van beide, als NDW de richting niet weet). */
    val isWrongWay: Boolean get() = kind == "wrong_way"

    /** Een spookrijder, ongeval of voorwerp op de weg is reden om te waarschuwen; een pechgeval niet. */
    val isHazard: Boolean get() = isWrongWay || kind == "accident" || kind == "obstruction"
}

/** Een beweegbare brug vóór je die nu open is of binnen een half uur opengaat (NDW-planning). */
@Serializable
@SerialName("bridge")
data class BridgeAhead(
    @SerialName("distance_km") override val distanceKm: Double,
    @SerialName("until_distance_km") override val untilDistanceKm: Double,
    override val km: Double,
    @SerialName("is_open") val isOpen: Boolean = false,
    /** Epoch-seconden. */
    @SerialName("opens_at") val opensAt: Double = 0.0,
    @SerialName("closes_at") val closesAt: Double = 0.0,
    val near: Place? = null,
) : AheadItem

/** Een afsluiting uit de planning van Rijkswaterstaat vóór je, die nu geldt of binnen drie uur begint. */
@Serializable
@SerialName("planned")
data class PlannedAhead(
    @SerialName("distance_km") override val distanceKm: Double,
    @SerialName("until_distance_km") override val untilDistanceKm: Double,
    override val km: Double,
    /** Epoch-seconden; null = open. */
    val start: Double? = null,
    val end: Double? = null,
    val active: Boolean = false,
    /** "rijbaan dicht" of "weg dicht". */
    val label: String = "dicht",
) : AheadItem

/** Een rijksweg die nu dicht is of binnen een etmaal dichtgaat (landelijk overzicht). */
@Serializable
data class PlannedClosure(
    val road: String,
    val carriageway: Carriageway = Carriageway.UNKNOWN,
    @SerialName("km_from") val kmFrom: Double,
    @SerialName("km_to") val kmTo: Double,
    val start: Double? = null,
    val end: Double? = null,
    val active: Boolean = false,
    val label: String = "dicht",
    val towards: String? = null,
    val between: String? = null,
)

/** Een trajectcontrole op jouw weg en rijbaan, waar je in zit of die vóór je begint. */
@Serializable
data class SectionControl(
    val name: String,
    @SerialName("distance_km") val distanceKm: Double,
    @SerialName("until_distance_km") val untilDistanceKm: Double,
    @SerialName("length_km") val lengthKm: Double,
    @SerialName("is_here") val isHere: Boolean = false,
    /** Wat nu geldt, met de tijdregels uit OpenStreetMap toegepast. */
    @SerialName("max_speed_kmh") val maxSpeedKmh: Int? = null,
    @SerialName("max_speed_base_kmh") val maxSpeedBaseKmh: Int? = null,
    /** Bijv. "130 19:00-06:00, anders 100"; null als er geen tijdregel is. */
    @SerialName("max_speed_note") val maxSpeedNote: String? = null,
    @SerialName("max_speed_depends_on_signs") val maxSpeedDependsOnSigns: Boolean = false,
    @SerialName("max_speed_conditional") val maxSpeedConditional: String? = null,
    /** Afwijkende snelheden op matrixborden in het traject; dan staat de trajectcontrole uit (OM). */
    @SerialName("matrix_speeds_kmh") val matrixSpeedsKmh: List<Int> = emptyList(),
    @SerialName("osm_id") val osmId: Long = 0,
    /** De huidige sectie: het OM middelt per sectie, niet over het hele traject. */
    @SerialName("section_osm_id") val sectionOsmId: Long = osmId,
    @SerialName("section_until_km") val sectionUntilKm: Double? = null,
    @SerialName("section_length_km") val sectionLengthKm: Double? = null,
)

/** Toestand voor de rijrichting; de client stuurt hem bij elke aanvraag terug. */
@Serializable
data class Tracker(
    val road: String? = null,
    @SerialName("anchor_km") val anchorKm: Double = 0.0,
    val direction: Carriageway = Carriageway.UNKNOWN,
)

@Serializable
data class RoadPosition(
    val road: String,
    val carriageway: Carriageway = Carriageway.UNKNOWN,
    val km: Double,
    @SerialName("distance_to_road_m") val distanceToRoadM: Double = 0.0,
)

@Serializable
data class PlaceHere(
    val towards: String? = null,
    val label: String? = null,
    val previous: Place? = null,
    val next: Place? = null,
)

@Serializable
data class SpeedBucket(
    @SerialName("from_km") val fromKm: Double,
    @SerialName("to_km") val toKm: Double,
    @SerialName("average_speed_kmh") val averageSpeedKmh: Double? = null,
)

/** Eén meetpunt vóór je: afstand (negatief = net achter je) en gemeten snelheid. */
@Serializable
data class SpeedPoint(val km: Double, val kmh: Double)

/**
 * Antwoord van `/api/ahead`. Bij `off_road` en `awaiting_data` zijn alleen [status] en [updatedAt]
 * gevuld; [RoadAhead] is de `on_road`-variant met alles erin.
 */
@Serializable
data class AheadResponse(
    val status: String,
    @SerialName("updated_at") val updatedAt: Double? = null,
    val tracker: Tracker? = null,
    val position: RoadPosition? = null,
    val place: PlaceHere? = null,
    @SerialName("direction_known") val directionKnown: Boolean = false,
    @SerialName("speed_here_kmh") val speedHereKmh: Double? = null,
    @SerialName("lane_speeds_here") val laneSpeedsHere: List<LaneSpeed> = emptyList(),
    @SerialName("sign_here_kmh") val signHereKmh: Int? = null,
    /** Het verkeersbord langs de weg (RWS, per wegvak), met tijdvak toegepast; null buiten de rijkswegen. */
    @SerialName("legal_speed_kmh") val legalSpeedKmh: Int? = null,
    /** Bijv. "6-19 u 100, anders 130"; null zonder tijdvak. */
    @SerialName("legal_speed_note") val legalSpeedNote: String? = null,
    @SerialName("lookahead_km") val lookaheadKm: Double = 20.0,
    val profile: List<SpeedBucket> = emptyList(),
    /** Leeg bij een server die dit nog niet stuurt; dan tekent de app [profile]. */
    @SerialName("speed_points") val speedPoints: List<SpeedPoint> = emptyList(),
    val items: List<AheadItem> = emptyList(),
    val incidents: List<IncidentAhead> = emptyList(),
    val bridges: List<BridgeAhead> = emptyList(),
    val planned: List<PlannedAhead> = emptyList(),
    @SerialName("delay_minutes") val delayMinutes: Double = 0.0,
    @SerialName("section_controls") val sectionControls: List<SectionControl> = emptyList(),
) {
    fun roadAhead(): RoadAhead? {
        if (status != "on_road" || position == null) return null
        return RoadAhead(
            position = position,
            place = place ?: PlaceHere(),
            directionKnown = directionKnown,
            speedHereKmh = speedHereKmh,
            laneSpeedsHere = laneSpeedsHere,
            signHereKmh = signHereKmh,
            legalSpeedKmh = legalSpeedKmh,
            legalSpeedNote = legalSpeedNote,
            lookaheadKm = lookaheadKm,
            profile = profile,
            speedPoints = speedPoints,
            items = items,
            sectionControls = sectionControls,
            incidents = incidents,
            bridges = bridges,
            planned = planned,
            delayMinutes = delayMinutes,
        )
    }
}

/** Wat er op jouw weg in jouw richting vóór je ligt. */
data class RoadAhead(
    val position: RoadPosition,
    val place: PlaceHere,
    val directionKnown: Boolean,
    val speedHereKmh: Double?,
    val signHereKmh: Int?,
    val lookaheadKm: Double,
    val profile: List<SpeedBucket>,
    val items: List<AheadItem>,
    val laneSpeedsHere: List<LaneSpeed> = emptyList(),
    val sectionControls: List<SectionControl> = emptyList(),
    val speedPoints: List<SpeedPoint> = emptyList(),
    val incidents: List<IncidentAhead> = emptyList(),
    val bridges: List<BridgeAhead> = emptyList(),
    val planned: List<PlannedAhead> = emptyList(),
    /** Extra reistijd over alle files en langzame stukken binnen [lookaheadKm]. */
    val delayMinutes: Double = 0.0,
    val legalSpeedKmh: Int? = null,
    val legalSpeedNote: String? = null,
) {
    /** Alles voor de tijdlijn op afstand: portalen, files, losse incidenten, bruggen en geplande afsluitingen. */
    val timeline: List<AheadItem> get() = (items + incidents + bridges + planned).sortedBy { it.distanceKm }
}

/** "+6 min", of null onder de minuut: een halve minuut is ruis. */
fun delayText(minutes: Double): String? = minutes.roundToInt().takeIf { it >= 1 }?.let { "+$it min" }

@Serializable
data class Closure(
    @SerialName("sign_id") val signId: String,
    val road: String? = null,
    val carriageway: Carriageway = Carriageway.UNKNOWN,
    val km: Double? = null,
    val lane: Int? = null,
    val aspect: SignalAspect = SignalAspect.UNKNOWN,
    val hard: Boolean = false,
    val towards: String? = null,
    val near: Place? = null,
)

@Serializable
data class Jam(
    val road: String,
    val carriageway: Carriageway = Carriageway.UNKNOWN,
    @SerialName("km_from") val kmFrom: Double,
    @SerialName("km_to") val kmTo: Double,
    @SerialName("length_km") val lengthKm: Double,
    @SerialName("average_speed_kmh") val averageSpeedKmh: Double,
    @SerialName("min_speed_kmh") val minSpeedKmh: Double,
    val towards: String? = null,
    val label: String? = null,
    val closures: List<Closure> = emptyList(),
)

@Serializable
data class Overview(
    @SerialName("updated_at") val updatedAt: Double? = null,
    val jams: List<Jam> = emptyList(),
    val closures: List<Closure> = emptyList(),
    val planned: List<PlannedClosure> = emptyList(),
)

@Serializable
data class Health(
    val ready: Boolean = false,
    @SerialName("updated_at") val updatedAt: Double? = null,
    @SerialName("location_table_size") val locationTableSize: Int = 0,
    val signals: Int = 0,
    val measurements: Int = 0,
    @SerialName("last_error") val lastError: String? = null,
)

/** Een melding voor /api/feedback. Velden die null zijn, gaan niet mee. */
@Serializable
data class FeedbackRequest(
    val client: String,
    val text: String = "",
    val category: String? = null,
    val version: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    @SerialName("accuracy_m") val accuracyM: Double? = null,
    val bearing: Double? = null,
    @SerialName("speed_kmh") val speedKmh: Double? = null,
    /** Het laatste antwoord van /api/ahead, zoals de server het stuurde. */
    val ahead: kotlinx.serialization.json.JsonElement? = null,
)

@Serializable
data class FeedbackReply(val id: String)
