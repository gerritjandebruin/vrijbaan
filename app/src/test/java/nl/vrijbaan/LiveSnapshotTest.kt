package nl.vrijbaan

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import java.io.File
import nl.vrijbaan.core.model.Carriageway
import nl.vrijbaan.core.model.ClosureCorrelator
import nl.vrijbaan.core.model.DirectionTracker
import nl.vrijbaan.core.model.JamDetector
import nl.vrijbaan.core.model.LaneClosureDetector
import nl.vrijbaan.core.model.LocationTable
import nl.vrijbaan.core.model.PlaceIndex
import nl.vrijbaan.core.model.PositionedSite
import nl.vrijbaan.core.model.RoadAheadBuilder
import nl.vrijbaan.core.model.RoadMatcher
import nl.vrijbaan.core.model.SignalAspect
import nl.vrijbaan.core.model.resolveRoadSpeeds
import nl.vrijbaan.core.ndw.NdwClient
import nl.vrijbaan.ui.DrivingScreen
import nl.vrijbaan.ui.OverviewScreen
import nl.vrijbaan.ui.VrijbaanTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * Schermafbeeldingen met de live NDW-data van dit moment, door dezelfde
 * keten als de app: ophalen, parsen, GPS-koppeling, rijrichting, plaatsnamen.
 * Als "GPS" dienen de coördinaten van meetlussen een paar km vóór een plek
 * waar nu iets aan de hand is (file of rood kruis), net als bij rijden.
 *
 * Draait alleen met `VRIJBAAN_LIVE=1 ./gradlew :app:recordPaparazziDebug`;
 * de uitkomst verandert per minuut, dus deze beelden worden niet bewaard.
 */
class LiveSnapshotTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, maxPercentDifference = 100.0)

    private class Live(
        val table: LocationTable,
        val signals: List<nl.vrijbaan.core.model.MatrixSignal>,
        val measurements: List<nl.vrijbaan.core.model.SpeedMeasurement>,
        val fetchedAt: Long,
    )

    private companion object {
        val live: Live by lazy {
            val client = NdwClient()
            Live(
                table = client.fetchLocationTable(File("build/live/measurement.xml.gz").absoluteFile),
                signals = client.fetchMatrixSignals(),
                measurements = client.fetchSpeedMeasurements(),
                fetchedAt = System.currentTimeMillis(),
            )
        }
    }

    private val places = File("src/main/assets/vild_places.csv").inputStream().use(PlaceIndex::parse)

    /**
     * Een "rit" naar [targetKm]: twee GPS-fixes op de eerste afstand ervoor
     * waar meetlussen liggen (5/4, 4/3 of 3/2 km), dan het scherm.
     * @return of het lukte
     */
    private fun driveTowards(road: String, carriageway: Carriageway, targetKm: Double, name: String): Boolean {
        val data = live
        val sign = if (carriageway == Carriageway.RIGHT) -1 else 1
        val loops = data.table.positioned.filter {
            it.road == road && it.carriageway == carriageway && it.siteId.contains("MONIBAS")
        }
        fun near(km: Double): PositionedSite? = loops.minByOrNull { kotlin.math.abs(it.kilometer - km) }
            ?.takeIf { kotlin.math.abs(it.kilometer - km) < 0.5 }
        val fixes = listOf(5.0, 4.0, 3.0).firstNotNullOfOrNull { d ->
            val a = near(targetKm + sign * d)
            val b = near(targetKm + sign * (d - 1.0))
            if (a != null && b != null && a != b) a to b else null
        } ?: return false

        val matcher = RoadMatcher(data.table)
        val tracker = DirectionTracker()
        val positions = fixes.toList().mapNotNull { matcher.match(it.latitude, it.longitude, null) }
        positions.forEach { tracker.update(it) }
        val matched = positions.lastOrNull() ?: return false
        if (matched.road != road) return false
        val position = if (tracker.direction != Carriageway.UNKNOWN) matched.copy(carriageway = tracker.direction) else matched
        val ahead = RoadAheadBuilder(lookaheadKm = 20.0)
            .build(position, data.signals, resolveRoadSpeeds(data.measurements, data.table))
        if (ahead.items.isEmpty()) return false
        println("$name: ${position.road} ${position.carriageway} km ${position.kilometer}, ${ahead.items.size} items")

        paparazzi.snapshot(name) {
            VrijbaanTheme(darkTheme = true) {
                AppScaffold(Destination.DRIVING, {}, data.fetchedAt, data.fetchedAt + 20_000, false, null, {}) {
                    DrivingScreen(true, LocationStatus.OnRoad(ahead), places, 20, {}, {}, it)
                }
            }
        }
        return true
    }

    private fun requireLive() {
        assumeTrue("alleen met VRIJBAAN_LIVE=1", System.getenv("VRIJBAAN_LIVE") != null)
        // De klok in de kopbalk in Nederlandse tijd, zoals op de telefoon.
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Amsterdam"))
    }

    /** Twee ritten naar files en een naar een afsluiting, op verschillende wegen. */
    @Test
    fun driving() {
        requireLive()
        val jams = JamDetector().detect(live.measurements, live.table)
            .filter { it.carriageway != Carriageway.UNKNOWN && it.road.startsWith("A") }
            .sortedByDescending { it.lengthKm }
        val done = mutableSetOf<String>()
        for (jam in jams) {
            if (done.size >= 2) break
            if (jam.road in done) continue
            val tail = if (jam.carriageway == Carriageway.RIGHT) jam.kmFrom else jam.kmTo
            if (driveTowards(jam.road, jam.carriageway, tail, "file-${jam.road}")) done += jam.road
        }
        val closures = LaneClosureDetector.detect(live.signals)
            .filter { it.signal.aspect == SignalAspect.RED_CROSS }
            .filter { it.location.carriageway != Carriageway.UNKNOWN && it.location.road?.startsWith("A") == true }
            .filter { it.location.road !in done }
        for (closure in closures.distinctBy { it.location.road }) {
            val loc = closure.location
            if (driveTowards(loc.road!!, loc.carriageway, loc.kilometer!!, "afsluiting-${loc.road}")) break
        }
    }

    @Test
    fun overview() {
        requireLive()
        val data = live
        val closures = LaneClosureDetector.detect(data.signals)
        val jams = JamDetector().detect(data.measurements, data.table).sortedByDescending { it.lengthKm }
        val state = ClosuresUiState.Success(
            jams = ClosureCorrelator().correlate(jams, closures),
            closures = closures,
            totalSignals = data.signals.size,
            totalMeasurements = data.measurements.size,
            locationTableSize = data.table.size,
        )
        paparazzi.snapshot("overzicht") {
            VrijbaanTheme(darkTheme = true) {
                AppScaffold(Destination.OVERVIEW, {}, data.fetchedAt, data.fetchedAt + 20_000, false, null, {}) {
                    OverviewScreen(state, places, "", {}, it)
                }
            }
        }
    }
}
