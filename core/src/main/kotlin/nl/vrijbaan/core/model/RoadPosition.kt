package nl.vrijbaan.core.model

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt
import nl.vrijbaan.core.geo.Geo

/**
 * Waar je rijdt, afgeleid uit een GPS-positie: op welke weg, in welke
 * richting en op welke hectometrering.
 *
 * @param distanceToRoadMeters Afstand tot het dichtstbijzijnde meetpunt dat
 *   deze match opleverde — een ruwe betrouwbaarheidsmaat. Groot betekent
 *   doorgaans dat je niet (meer) op een weg met meetpunten rijdt.
 */
data class RoadPosition(
    val road: String,
    val carriageway: Carriageway,
    val kilometer: Double,
    val distanceToRoadMeters: Double,
)

/**
 * Koppelt een GPS-positie aan een weg, met de coördinaten uit de
 * NDW-configuratietabel als referentie (die zijn 100% gevuld), met weg en
 * kilometer uit [LocationTable.positioned].
 *
 * De rijrichting komt uit de kompasrichting van het toestel: we bepalen in
 * welke geografische richting de hectometrering van deze weg oploopt, en
 * vergelijken die met de richting waarin je beweegt. Oplopende km betekent
 * in Nederland de hoofdrijbaan rechts, aflopend links — dezelfde conventie
 * die [MeasurementLocation] en [ClosureCorrelator] gebruiken.
 *
 * @param maxDistanceMeters Zoekstraal voor meetpunten. Lussen staan tot
 *   ruim 1 km uit elkaar; met 2 km vind je ook halverwege twee lussen de
 *   buren aan weerszijden, voor richting en interpolatie.
 * @param maxDistanceToRoadMeters Hoe ver je hooguit van de weg mag zijn:
 *   gemeten tot de lijn tussen twee opeenvolgende meetpunten, niet tot het
 *   meetpunt zelf (halverwege twee lussen ben je al 250 m van de
 *   dichtstbijzijnde). 100 m houdt parallelwegen en kruisende wegen buiten.
 */
class RoadMatcher(
    private val table: LocationTable,
    private val maxDistanceMeters: Double = 2_000.0,
    private val maxDistanceToRoadMeters: Double = 100.0,
) {

    private data class Candidate(
        val site: PositionedSite,
        val distanceMeters: Double,
    ) {
        val latitude: Double get() = site.latitude
        val longitude: Double get() = site.longitude
        val kilometer: Double get() = site.kilometer
    }

    /**
     * @param bearingDegrees Kompasrichting waarin het toestel beweegt (0 =
     *   noord). Null wanneer onbekend (stilstaand, of een fix zonder
     *   richting); dan komt de rijbaan uit het dichtstbijzijnde meetpunt.
     */
    fun match(latitude: Double, longitude: Double, bearingDegrees: Double? = null): RoadPosition? {
        val candidates = candidatesNear(latitude, longitude)
        // Per weg in de buurt: hoe ver ligt de weglijn? De weg met de
        // dichtstbijzijnde lijn wint. Het dichtstbijzijnde losse meetpunt
        // kiezen ging bij knooppunten mis: halverwege twee lussen ligt een lus
        // van de kruisende weg vaak dichterbij dan die van je eigen weg.
        val best = candidates.map { it.site.road }.distinct().mapNotNull { road ->
            val onRoad = candidates.filter { it.site.road == road }
            val nearestAny = onRoad.minByOrNull { it.distanceMeters } ?: return@mapNotNull null
            // Meetpunten zonder bekende rijbaan liggen vaak op toe- en
            // afritten, met een eigen kilometrering. Ligt er een
            // hoofdrijbaanpunt bijna even dichtbij, dan is dat de betere referentie.
            val nearest = onRoad
                .filter { it.site.carriageway != Carriageway.UNKNOWN }
                .minByOrNull { it.distanceMeters }
                ?.takeIf { it.distanceMeters <= nearestAny.distanceMeters + MAIN_CARRIAGEWAY_PREFERENCE_METERS }
                ?: nearestAny
            val pool = onRoad
                .filter { it.site.carriageway != Carriageway.UNKNOWN }
                .takeIf { it.size >= 2 } ?: onRoad
            val (kilometer, distance) = projectOnRoad(latitude, longitude, nearest, onRoad)
            RoadCandidate(road, nearest, pool, kilometer, distance)
        }.minByOrNull { it.distanceToRoad } ?: return null

        if (best.distanceToRoad > maxDistanceToRoadMeters) return null
        return RoadPosition(
            road = best.road,
            carriageway = carriagewayFor(best.pool, best.nearest, bearingDegrees),
            kilometer = best.kilometer,
            distanceToRoadMeters = best.distanceToRoad,
        )
    }

    private data class RoadCandidate(
        val road: String,
        val nearest: Candidate,
        val pool: List<Candidate>,
        val kilometer: Double,
        val distanceToRoad: Double,
    )

    /**
     * Projecteert de positie op de weglijn van één weg: alle lijnstukken
     * tussen opeenvolgende meetpunten van dezelfde bron en rijbaan
     * (bronnen gebruiken soms een iets andere kilometrering, en een lijn
     * tussen twee rijbanen is geen weg). Het dichtstbijzijnde lijnstuk wint.
     * Levert de geinterpoleerde kilometer (meetpunten staan honderden meters
     * uit elkaar; de kilometer van het punt zelf overnemen zat er tot een
     * paar honderd meter naast) en de afstand tot de weg.
     *
     * Zonder lijnstukken blijft de afstand tot [nearest] zelf over.
     */
    private fun projectOnRoad(
        latitude: Double,
        longitude: Double,
        nearest: Candidate,
        onRoad: List<Candidate>,
    ): Pair<Double, Double> {
        val metersPerDegreeLon = Geo.METERS_PER_DEGREE_LAT * cos(Math.toRadians(latitude))
        val segments = onRoad
            .groupBy { sourceOf(it.site.siteId) to it.site.carriageway }
            .values
            .flatMap { line -> line.sortedBy { it.kilometer }.zipWithNext() }
            .filter { (a, b) -> b.kilometer - a.kilometer in 0.05..2.0 }
        var best = nearest.kilometer to nearest.distanceMeters
        for ((a, b) in segments) {
            val bx = (b.longitude - a.longitude) * metersPerDegreeLon
            val by = (b.latitude - a.latitude) * Geo.METERS_PER_DEGREE_LAT
            val px = (longitude - a.longitude) * metersPerDegreeLon
            val py = (latitude - a.latitude) * Geo.METERS_PER_DEGREE_LAT
            val lengthSquared = bx * bx + by * by
            if (lengthSquared < 1.0) continue
            val t = ((px * bx + py * by) / lengthSquared).coerceIn(0.0, 1.0)
            val distance = sqrt((px - t * bx) * (px - t * bx) + (py - t * by) * (py - t * by))
            if (distance < best.second) {
                best = a.kilometer + t * (b.kilometer - a.kilometer) to distance
            }
        }
        return best
    }

    /**
     * De bron van een meetpunt: de eerste twee delen van het id, bijv.
     * `RWS01_MONIBAS` uit `RWS01_MONIBAS_0011hrr1131ra_1`. Meetpunten uit
     * dezelfde bron delen hun kilometrering.
     */
    private fun sourceOf(siteId: String): String {
        val parts = siteId.split('_')
        return if (parts.size < 3) "" else "${parts[0]}_${parts[1]}"
    }

    private fun candidatesNear(latitude: Double, longitude: Double): List<Candidate> {
        // Bounding box eerst: de tabel telt ruim 100.000 locaties, en een
        // haversine per locatie per GPS-update is verspilde rekentijd op een
        // telefoon. Goedkope coördinaatvergelijking dunt dat sterk uit.
        val latDelta = maxDistanceMeters / Geo.METERS_PER_DEGREE_LAT
        val lonDelta = latDelta / cos(Math.toRadians(latitude)).coerceAtLeast(0.1)
        return table.positioned.asSequence()
            .filter { abs(it.latitude - latitude) <= latDelta && abs(it.longitude - longitude) <= lonDelta }
            .mapNotNull { site ->
                val distance = Geo.distanceMeters(latitude, longitude, site.latitude, site.longitude)
                if (distance > maxDistanceMeters) null else Candidate(site, distance)
            }
            .toList()
    }

    private fun carriagewayFor(
        onSameRoad: List<Candidate>,
        nearest: Candidate,
        bearingDegrees: Double?,
    ): Carriageway {
        if (bearingDegrees == null) return nearest.site.carriageway
        val sorted = onSameRoad.sortedBy { it.kilometer }
        val low = sorted.first()
        val high = sorted.last()
        // Te weinig spreiding om een betrouwbare richting uit af te leiden.
        if (high.kilometer - low.kilometer < 0.2) return nearest.site.carriageway
        if (Geo.distanceMeters(low.latitude, low.longitude, high.latitude, high.longitude) < 100.0) {
            return nearest.site.carriageway
        }
        val kmIncreasingBearing = Geo.bearingDegrees(low.latitude, low.longitude, high.latitude, high.longitude)
        return if (Geo.angleDifference(bearingDegrees, kmIncreasingBearing) <= 90.0) {
            Carriageway.RIGHT
        } else {
            Carriageway.LEFT
        }
    }

    private companion object {
        const val MAIN_CARRIAGEWAY_PREFERENCE_METERS = 75.0
    }
}
