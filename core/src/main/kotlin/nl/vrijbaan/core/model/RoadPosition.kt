package nl.vrijbaan.core.model

import kotlin.math.abs
import kotlin.math.cos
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
 * @param maxDistanceMeters Meetpunten verder weg tellen niet mee. 1 km is
 *   ruim genoeg voor snelwegen (meetlussen staan er elke 500-1000 m) en
 *   voorkomt dat een parallelweg of kruisende weg wordt gekozen.
 */
class RoadMatcher(
    private val table: LocationTable,
    private val maxDistanceMeters: Double = 1_000.0,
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
        val nearestAny = candidates.minByOrNull { it.distanceMeters } ?: return null
        // Meetpunten zonder bekende rijbaan liggen vaak op toe- en afritten,
        // met een eigen kilometrering. Ligt er een hoofdrijbaanpunt bijna even
        // dichtbij, dan is dat de betere referentie.
        val nearest = candidates
            .filter { it.site.carriageway != Carriageway.UNKNOWN }
            .minByOrNull { it.distanceMeters }
            ?.takeIf { it.distanceMeters <= nearestAny.distanceMeters + MAIN_CARRIAGEWAY_PREFERENCE_METERS }
            ?: nearestAny
        val road = nearest.site.road
        val onSameRoad = candidates.filter { it.site.road == road }
            .let { all -> all.filter { it.site.carriageway != Carriageway.UNKNOWN }.takeIf { it.size >= 2 } ?: all }
        return RoadPosition(
            road = road,
            carriageway = carriagewayFor(onSameRoad, nearest, bearingDegrees),
            kilometer = interpolatedKilometer(latitude, longitude, nearest, onSameRoad),
            distanceToRoadMeters = nearest.distanceMeters,
        )
    }

    /**
     * Meetpunten staan honderden meters uit elkaar; de kilometer van het
     * dichtstbijzijnde punt overnemen zat er dus tot een paar honderd meter
     * naast. Daarom projecteren we de positie op de lijn naar het volgende
     * meetpunt van dezelfde rijbaan en dezelfde bron (bronnen gebruiken soms
     * een iets andere kilometrering) en interpoleren daartussen.
     */
    private fun interpolatedKilometer(
        latitude: Double,
        longitude: Double,
        nearest: Candidate,
        onSameRoad: List<Candidate>,
    ): Double {
        val source = nearest.site.siteId.substringBeforeLast('_', "")
        val other = onSameRoad
            .filter { it.site.carriageway == nearest.site.carriageway }
            .filter { it.site.siteId.substringBeforeLast('_', "") == source }
            .filter { abs(it.kilometer - nearest.kilometer) in 0.05..2.0 }
            .minByOrNull { it.distanceMeters }
            ?: return nearest.kilometer
        val metersPerDegreeLon = Geo.METERS_PER_DEGREE_LAT * cos(Math.toRadians(latitude))
        val bx = (other.longitude - nearest.longitude) * metersPerDegreeLon
        val by = (other.latitude - nearest.latitude) * Geo.METERS_PER_DEGREE_LAT
        val px = (longitude - nearest.longitude) * metersPerDegreeLon
        val py = (latitude - nearest.latitude) * Geo.METERS_PER_DEGREE_LAT
        val lengthSquared = bx * bx + by * by
        if (lengthSquared < 1.0) return nearest.kilometer
        // Het tweede meetpunt kan ook áchter je liggen; dan wordt t negatief.
        val t = ((px * bx + py * by) / lengthSquared).coerceIn(-1.0, 1.0)
        return nearest.kilometer + t * (other.kilometer - nearest.kilometer)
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
