package nl.vrijbaan.core.model

import kotlin.math.max
import kotlin.math.min

/**
 * Een aaneengesloten wegvak waar het verkeer langzaam rijdt.
 */
data class TrafficJam(
    val road: String,
    val carriageway: Carriageway,
    val kmFrom: Double,
    val kmTo: Double,
    val minSpeedKmh: Double,
    val averageSpeedKmh: Double,
    val measurementCount: Int,
) {
    val lengthKm: Double get() = kmTo - kmFrom
}

/**
 * Clustert langzame meetpunten uit de trafficspeed-feed tot files.
 *
 * @param slowSpeedThresholdKmh Onder deze gemiddelde snelheid telt een
 *   meetpunt als "file" (default 50, de grens die ook verkeersinformatie-
 *   diensten hanteren voor langzaam rijdend tot stilstaand verkeer).
 * @param maxGapKm Meetpunten op dezelfde weg/rijbaan die hoogstens zo ver
 *   uit elkaar liggen, horen bij dezelfde file.
 * @param minMeasurements Minimum aantal langzame meetpunten voordat we van
 *   een file spreken; filtert losse ruis van één lus.
 */
class JamDetector(
    private val slowSpeedThresholdKmh: Double = 50.0,
    private val maxGapKm: Double = 2.0,
    private val minMeasurements: Int = 2,
) {

    /**
     * @param locationTable Locaties uit de NDW-configuratietabel; bij
     *   [LocationTable.EMPTY] (default) valt alles terug op de
     *   MONIBAS-heuristiek uit de meetpunt-id's.
     */
    fun detect(
        measurements: List<SpeedMeasurement>,
        locationTable: LocationTable = LocationTable.EMPTY,
    ): List<TrafficJam> {
        data class Point(val km: Double, val speed: Double)

        return measurements.asSequence()
            .mapNotNull { m ->
                val speed = m.averageSpeedKmh ?: return@mapNotNull null
                val location = locationTable.resolve(m.siteId) ?: return@mapNotNull null
                if (speed >= slowSpeedThresholdKmh) return@mapNotNull null
                // Lage snelheid zonder passerend verkeer (intensiteit 0) is geen
                // file maar een leeg of afgesloten wegvak; in de live feed
                // leverde dit anders kilometerslange schijnfiles van ~0 km/u op.
                if (m.flowVehiclesPerHour == 0) return@mapNotNull null
                Triple(location.road, location.carriageway, Point(location.kilometer, speed))
            }
            .groupBy({ it.first to it.second }, { it.third })
            .flatMap { (roadAndSide, points) ->
                val (road, carriageway) = roadAndSide
                clusterByKm(points.sortedBy { it.km }) { it.km }
                    .filter { it.size >= minMeasurements }
                    .map { cluster ->
                        TrafficJam(
                            road = road,
                            carriageway = carriageway,
                            kmFrom = cluster.first().km,
                            kmTo = cluster.last().km,
                            minSpeedKmh = cluster.minOf { it.speed },
                            averageSpeedKmh = cluster.map { it.speed }.average(),
                            measurementCount = cluster.size,
                        )
                    }
            }
            .sortedWith(compareBy({ it.road }, { it.kmFrom }))
    }

    private fun <T> clusterByKm(sorted: List<T>, km: (T) -> Double): List<List<T>> {
        if (sorted.isEmpty()) return emptyList()
        val clusters = mutableListOf(mutableListOf(sorted.first()))
        for (point in sorted.drop(1)) {
            if (km(point) - km(clusters.last().last()) <= maxGapKm) {
                clusters.last().add(point)
            } else {
                clusters.add(mutableListOf(point))
            }
        }
        return clusters
    }
}

/**
 * Een file met de rijstrookafsluitingen die erin of er vlak "verderop" hangen —
 * het antwoord op de kernvraag van de app.
 */
data class JamWithClosures(
    val jam: TrafficJam,
    val closuresAhead: List<ClosedLane>,
)

/**
 * Koppelt files aan matrixbord-afsluitingen op dezelfde weg.
 *
 * "Verderop" hangt af van de rijrichting: op de rechterrijbaan loopt de
 * hectometrering op, op de linkerrijbaan af. Bij een onbekende rijbaan kijken
 * we naar beide kanten. Kennen zowel de file als de afsluiting hun rijbaan
 * (de live MSI-feed geeft die mee), dan moeten die overeenkomen; is één van
 * beide onbekend, dan blijft de koppeling bewust ruim.
 *
 * @param lookaheadKm Hoe ver voorbij de kop van de file we nog afsluitingen
 *   meenemen.
 */
class ClosureCorrelator(private val lookaheadKm: Double = 5.0) {

    fun correlate(jams: List<TrafficJam>, closures: List<ClosedLane>): List<JamWithClosures> =
        jams.map { jam ->
            val (kmLow, kmHigh) = when (jam.carriageway) {
                Carriageway.RIGHT -> jam.kmFrom to jam.kmTo + lookaheadKm
                Carriageway.LEFT -> jam.kmFrom - lookaheadKm to jam.kmTo
                Carriageway.UNKNOWN -> jam.kmFrom - lookaheadKm to jam.kmTo + lookaheadKm
            }
            val range = min(kmLow, kmHigh)..max(kmLow, kmHigh)
            JamWithClosures(
                jam = jam,
                closuresAhead = closures.filter { closure ->
                    val side = closure.location.carriageway
                    closure.location.road.equals(jam.road, ignoreCase = true) &&
                        closure.location.kilometer?.let { it in range } == true &&
                        (side == Carriageway.UNKNOWN || jam.carriageway == Carriageway.UNKNOWN || side == jam.carriageway)
                },
            )
        }
}
