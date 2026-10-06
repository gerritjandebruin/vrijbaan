package nl.vrijbaan

import androidx.compose.runtime.Composable
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import java.io.File
import nl.vrijbaan.core.model.Carriageway
import nl.vrijbaan.core.model.ClosureCorrelator
import nl.vrijbaan.core.model.LaneClosureDetector
import nl.vrijbaan.core.model.MatrixSignal
import nl.vrijbaan.core.model.PlaceIndex
import nl.vrijbaan.core.model.RoadAheadBuilder
import nl.vrijbaan.core.model.RoadPosition
import nl.vrijbaan.core.model.RoadSpeed
import nl.vrijbaan.core.model.SignalAspect
import nl.vrijbaan.core.model.SignalLocation
import nl.vrijbaan.core.model.TrafficJam
import nl.vrijbaan.ui.DrivingScreen
import nl.vrijbaan.ui.OverviewScreen
import nl.vrijbaan.ui.SettingsScreen
import nl.vrijbaan.ui.VrijbaanTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test

/**
 * Schermafbeeldingen van de UI met voorbeelddata, zonder toestel:
 * `./gradlew :app:recordPaparazziDebug` schrijft ze naar
 * app/src/test/snapshots, `verifyPaparazziDebug` vergelijkt ermee.
 *
 * De voorbeelddata is nagebootst naar de live situatie op de A1 bij Diemen
 * (validateFeeds, 2026-10-01): wegwerkzaamheden met 70 → 50, invoegpijlen
 * en een file van ~37 km/u.
 */
class ScreensSnapshotTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, maxPercentDifference = 0.1)

    private val places = File("src/main/assets/vild_places.csv").inputStream().use(PlaceIndex::parse)

    private fun sign(km: Double, lane: Int, aspect: SignalAspect, speed: Int? = null) = MatrixSignal(
        unitId = "A1-R-$km-$lane",
        aspect = aspect,
        speedLimitKmh = speed,
        location = SignalLocation("A1", km, lane, Carriageway.RIGHT),
    )

    private val signals = buildList {
        add(sign(5.9, 1, SignalAspect.SPEED_LIMIT, 100))
        (2..5).forEach { add(sign(5.9, it, SignalAspect.SPEED_LIMIT, 100)) }
        add(sign(7.2, 1, SignalAspect.RED_CROSS))
        (2..5).forEach { add(sign(7.2, it, SignalAspect.BLANK)) }
        (1..6).forEach { add(sign(10.9, it, SignalAspect.SPEED_LIMIT, 70)) }
        listOf(11.6, 12.2).forEach { km -> (1..5).forEach { add(sign(km, it, SignalAspect.SPEED_LIMIT, 50)) } }
        add(sign(12.8, 1, SignalAspect.MERGE_RIGHT))
        (2..5).forEach { add(sign(12.8, it, SignalAspect.SPEED_LIMIT, 50)) }
        add(sign(13.6, 1, SignalAspect.RED_CROSS))
        add(sign(13.6, 2, SignalAspect.MERGE_RIGHT))
        (3..5).forEach { add(sign(13.6, it, SignalAspect.SPEED_LIMIT, 50)) }
        listOf(14.4, 15.0).forEach { km ->
            (1..2).forEach { add(sign(km, it, SignalAspect.RED_CROSS)) }
            add(sign(km, 3, SignalAspect.SPEED_LIMIT, 50))
            (4..6).forEach { add(sign(km, it, SignalAspect.SPEED_LIMIT, 70)) }
        }
        (1..3).forEach { add(sign(15.6, it, SignalAspect.END_OF_RESTRICTIONS)) }
    }

    private val speeds = (10..52).map { it * 0.5 }.map { km ->
        val speed = when {
            km in 12.1..13.9 -> 34.0 + (km * 7) % 9
            km in 14.0..14.5 -> 62.0
            km in 9.0..9.6 -> 86.0
            else -> 104.0 + (km * 13) % 12
        }
        RoadSpeed("A1", Carriageway.RIGHT, km, speed)
    }

    private val position = RoadPosition("A1", Carriageway.RIGHT, 6.4, 12.0)

    private fun onRoad(lookahead: Int = 20) = LocationStatus.OnRoad(
        RoadAheadBuilder(lookaheadKm = lookahead.toDouble()).build(position, signals, speeds),
    )

    private fun shell(destination: Destination, dark: Boolean = true, content: @Composable (androidx.compose.ui.Modifier) -> Unit) {
        paparazzi.snapshot {
            VrijbaanTheme(darkTheme = dark) {
                AppScaffold(
                    destination = destination,
                    onDestinationChange = {},
                    updatedAt = 1_760_000_000_000,
                    now = 1_760_000_045_000,
                    refreshing = false,
                    refreshError = null,
                    onRefresh = {},
                    content = content,
                )
            }
        }
    }

    /** Voor [TallSnapshotTest]: hetzelfde scherm op een ander formaat. */
    fun renderDriving(target: Paparazzi) {
        target.snapshot {
            VrijbaanTheme(darkTheme = true) {
                AppScaffold(Destination.DRIVING, {}, 1_760_000_000_000, 1_760_000_045_000, false, null, {}) {
                    DrivingScreen(true, onRoad(), places, 20, {}, {}, it)
                }
            }
        }
    }

    @Test
    fun drivingDark() = shell(Destination.DRIVING) {
        DrivingScreen(true, onRoad(), places, 20, {}, {}, it)
    }

    @Test
    fun drivingLight() = shell(Destination.DRIVING, dark = false) {
        DrivingScreen(true, onRoad(), places, 20, {}, {}, it)
    }

    @Test
    fun drivingClearRoad() = shell(Destination.DRIVING) {
        val clear = RoadAheadBuilder(10.0).build(
            RoadPosition("A28", Carriageway.RIGHT, 14.1, 5.0),
            emptyList(),
            (20..48).map { RoadSpeed("A28", Carriageway.RIGHT, it * 0.5, 112.0) },
        )
        DrivingScreen(true, LocationStatus.OnRoad(clear), places, 10, {}, {}, it)
    }

    @Test
    fun drivingLocationOff() = shell(Destination.DRIVING) {
        DrivingScreen(false, LocationStatus.Disabled, places, 20, {}, {}, it)
    }

    @Test
    fun overview() = shell(Destination.OVERVIEW) {
        val closures = LaneClosureDetector.detect(signals)
        val jams = listOf(
            TrafficJam("A1", Carriageway.RIGHT, 12.1, 13.9, 31.0, 37.0, 4),
            TrafficJam("A12", Carriageway.LEFT, 61.2, 66.0, 14.0, 23.0, 9),
            TrafficJam("A2", Carriageway.LEFT, 58.0, 60.4, 38.0, 46.0, 5),
        )
        val state = ClosuresUiState.Success(
            jams = ClosureCorrelator().correlate(jams, closures),
            closures = closures,
            totalSignals = 18_409,
            totalMeasurements = 20_577,
            locationTableSize = 20_577,
        )
        OverviewScreen(state, places, "", {}, it)
    }

    /** Het knooppunt-icoon in de tekstgroottes waarin het in de app staat. */
    @Test
    fun junctionIcon() {
        paparazzi.snapshot {
            VrijbaanTheme(darkTheme = true) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                    androidx.compose.foundation.layout.Column(
                        modifier = androidx.compose.ui.Modifier.padding(24.dp),
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(20.dp),
                    ) {
                        nl.vrijbaan.ui.JunctionIcon(
                            androidx.compose.ui.graphics.Color.White,
                            androidx.compose.ui.Modifier.size(160.dp),
                        )
                        nl.vrijbaan.ui.PlaceText("Knooppunt Watergraafsmeer", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium)
                        nl.vrijbaan.ui.PlaceText("tussen knp. Watergraafsmeer en afrit 1 Diemen-Noord")
                        nl.vrijbaan.ui.PlaceText("→ Knooppunt Oudenrijn", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }

    @Test
    fun settings() = shell(Destination.SETTINGS) {
        SettingsScreen(true, {}, 60, {}, 4_200_000, it)
    }
}
