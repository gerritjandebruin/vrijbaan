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
 * NDW-configuratietabel als referentie (die zijn 100% gevuld — de enige
 * volledig betrouwbare kolom in die tabel).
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
        val site: SiteLocation,
        val distanceMeters: Double,
        val latitude: Double,
        val longitude: Double,
        val kilometer: Double,
    )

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
        val road = nearest.site.road ?: return null
        val onSameRoad = candidates.filter { it.site.road == road }
            .let { all -> all.filter { it.site.carriageway != Carriageway.UNKNOWN }.takeIf { it.size >= 2 } ?: all }
        return RoadPosition(
            road = road,
            carriageway = carriagewayFor(onSameRoad, nearest, bearingDegrees),
            kilometer = nearest.kilometer,
            distanceToRoadMeters = nearest.distanceMeters,
        )
    }

    private fun candidatesNear(latitude: Double, longitude: Double): List<Candidate> {
        // Bounding box eerst: de tabel telt ruim 100.000 locaties, en een
        // haversine per locatie per GPS-update is verspilde rekentijd op een
        // telefoon. Goedkope coördinaatvergelijking dunt dat sterk uit.
        val latDelta = maxDistanceMeters / Geo.METERS_PER_DEGREE_LAT
        val lonDelta = latDelta / cos(Math.toRadians(latitude)).coerceAtLeast(0.1)
        return table.bySiteId.values.asSequence()
            .mapNotNull { site ->
                val lat = site.latitude ?: return@mapNotNull null
                val lon = site.longitude ?: return@mapNotNull null
                val km = site.kilometer ?: return@mapNotNull null
                if (site.road == null) return@mapNotNull null
                if (abs(lat - latitude) > latDelta || abs(lon - longitude) > lonDelta) return@mapNotNull null
                val distance = Geo.distanceMeters(latitude, longitude, lat, lon)
                if (distance > maxDistanceMeters) null else Candidate(site, distance, lat, lon, km)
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
