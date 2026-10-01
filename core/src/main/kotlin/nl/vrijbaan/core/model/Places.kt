package nl.vrijbaan.core.model

import java.io.InputStream
import kotlin.math.abs

/** Soort herkenningspunt langs de weg, zoals VILD die onderscheidt. */
enum class PlaceKind {
    /** Knooppunt van twee snelwegen, bijv. "knp. Oudenrijn". */
    JUNCTION,

    /** Afrit of aansluiting, bijv. "afrit 7 Utrecht-Centrum". */
    EXIT,

    /** Kruising of verkeersplein op een N-weg. */
    CROSSING,

    /** Tunnel, brug of aquaduct. */
    STRUCTURE,
}

/**
 * Een herkenbaar punt langs de weg, met de hectometrering waar het ligt.
 *
 * @param segment Wegvak (VILD-linear) waar het punt op ligt; daar komt de
 *   "richting ..." vandaan.
 */
data class RoadPlace(
    val road: String,
    val kilometer: Double,
    val kind: PlaceKind,
    val exitNumber: String?,
    val name: String,
    val segment: Int,
) {
    /** Zoals het op de borden en in de verkeersinformatie heet. */
    val label: String
        get() = when (kind) {
            PlaceKind.JUNCTION -> "knp. $name"
            PlaceKind.EXIT -> if (exitNumber.isNullOrEmpty()) "afrit $name" else "afrit $exitNumber $name"
            PlaceKind.CROSSING, PlaceKind.STRUCTURE -> name
        }
}

/**
 * Een wegvak met de namen van beide uiteinden, bijv. A12 Utrecht → Arnhem.
 *
 * @param kmIncreasesTowardsTo Of de hectometrering oploopt van [from] naar
 *   [to]; null als dat uit de gegevens niet eenduidig bleek.
 */
data class RoadSegment(
    val id: Int,
    val road: String,
    val from: String,
    val to: String,
    val kmIncreasesTowardsTo: Boolean?,
)

/** Waar je bent, in woorden: tussen welke punten en in welke richting. */
data class PlaceDescription(
    val towards: String?,
    val previous: RoadPlace?,
    val next: RoadPlace?,
)

/**
 * Plaatsnamen langs de weg uit de VILD (Verkeersinformatie Locatie
 * Database), dezelfde tabel waar radio en navigatie hun "A2 tussen Maarssen
 * en Breukelen" uit halen. VILD geeft per knooppunt en afrit de
 * hectometrering, dus koppelen gaat net als bij de matrixborden: op weg en
 * kilometer, zonder coördinaten.
 *
 * De app draagt een uittreksel mee (`assets/vild_places.csv`, gemaakt met
 * `./gradlew :core:generatePlaces`); zie [parse] voor het formaat.
 */
class PlaceIndex(places: List<RoadPlace>, segments: List<RoadSegment>) {

    private val byRoad: Map<String, List<RoadPlace>> =
        places.groupBy { it.road.uppercase() }.mapValues { (_, list) -> list.sortedBy { it.kilometer } }
    private val segmentsById: Map<Int, RoadSegment> = segments.associateBy { it.id }

    val size: Int get() = byRoad.values.sumOf { it.size }

    /** Het dichtstbijzijnde punt op [road] binnen [maxKm] van [kilometer]. */
    fun nearest(road: String, kilometer: Double, maxKm: Double = 2.0): RoadPlace? =
        byRoad[road.uppercase()]
            ?.minByOrNull { abs(it.kilometer - kilometer) }
            ?.takeIf { abs(it.kilometer - kilometer) <= maxKm }

    /**
     * Tussen welke punten je rijdt en waar je naartoe gaat. Op de
     * rechterrijbaan loopt de hectometrering op, op de linker af; bij een
     * onbekende rijbaan blijft de richting leeg en zijn vorige en volgende
     * gewoon lager en hoger op de weg.
     */
    fun describe(road: String, kilometer: Double, carriageway: Carriageway): PlaceDescription {
        val (previous, next) = between(road, kilometer, kilometer, carriageway)
        return PlaceDescription(
            towards = towards(previous ?: next, carriageway),
            previous = previous,
            next = next,
        )
    }

    /**
     * De punten die een wegvak omsluiten, in rijrichting: het laatste punt
     * vóór het begin en het eerste punt na het eind. Ligt een punt precies
     * op de grens, dan telt het mee; een file "tussen afrit 5 en afrit 6"
     * begint dan bij afrit 5.
     */
    fun between(road: String, fromKm: Double, toKm: Double, carriageway: Carriageway): Pair<RoadPlace?, RoadPlace?> {
        val places = byRoad[road.uppercase()].orEmpty()
        val low = minOf(fromKm, toKm)
        val high = maxOf(fromKm, toKm)
        val below = places.lastOrNull { it.kilometer <= low }
        val above = places.firstOrNull { it.kilometer >= high && it != below }
        return if (carriageway == Carriageway.LEFT) above to below else below to above
    }

    private fun towards(place: RoadPlace?, carriageway: Carriageway): String? {
        if (place == null || carriageway == Carriageway.UNKNOWN) return null
        val segment = segmentsById[place.segment] ?: return null
        val increasing = segment.kmIncreasesTowardsTo ?: return null
        val drivingUp = carriageway == Carriageway.RIGHT
        return if (drivingUp == increasing) segment.to else segment.from
    }

    companion object {
        val EMPTY = PlaceIndex(emptyList(), emptyList())

        /**
         * Leest het uittreksel: puntkomma-gescheiden, één record per regel.
         *
         * ```
         * P;A2;58.25;EXIT;7;Utrecht-Centrum;3105
         * S;3105;A2;Utrecht;Amsterdam;-1
         * ```
         *
         * `P` = punt (weg, km, soort, afritnummer, naam, wegvak), `S` =
         * wegvak (id, weg, van, naar, 1/-1/0 = km loopt op richting "naar" /
         * af / onbekend). Regels die met `#` beginnen zijn commentaar.
         */
        fun parse(input: InputStream): PlaceIndex {
            val places = mutableListOf<RoadPlace>()
            val segments = mutableListOf<RoadSegment>()
            input.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                if (line.isBlank() || line.startsWith("#")) return@forEachLine
                val f = line.split(';')
                when (f[0]) {
                    "P" -> if (f.size >= 7) {
                        val km = f[2].toDoubleOrNull() ?: return@forEachLine
                        val kind = runCatching { PlaceKind.valueOf(f[3]) }.getOrNull() ?: return@forEachLine
                        places.add(RoadPlace(f[1], km, kind, f[4].ifEmpty { null }, f[5], f[6].toIntOrNull() ?: 0))
                    }
                    "S" -> if (f.size >= 6) {
                        val id = f[1].toIntOrNull() ?: return@forEachLine
                        val direction = when (f[5]) {
                            "1" -> true
                            "-1" -> false
                            else -> null
                        }
                        segments.add(RoadSegment(id, f[2], f[3], f[4], direction))
                    }
                }
            }
            return PlaceIndex(places, segments)
        }
    }
}
