package nl.vrijbaan

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import nl.vrijbaan.api.Carriageway
import nl.vrijbaan.api.PlaceHere
import nl.vrijbaan.api.RoadAhead
import nl.vrijbaan.api.RoadPosition
import nl.vrijbaan.api.SpeedBucket
import nl.vrijbaan.driving.LocationStatus
import nl.vrijbaan.ui.DrivingScreen
import nl.vrijbaan.ui.OverviewScreen
import nl.vrijbaan.ui.SettingsScreen
import nl.vrijbaan.ui.VrijbaanTheme
import org.junit.Rule
import org.junit.Test

/**
 * Schermafbeeldingen van de UI met echte serverantwoorden ([Fixtures]), zonder toestel:
 * `./gradlew :app:recordPaparazziDebug` schrijft ze naar app/src/test/snapshots,
 * `verifyPaparazziDebug` vergelijkt ermee. De workflow android.yml maakt ze bij elke build.
 */
class ScreensSnapshotTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, maxPercentDifference = 0.1)

    private fun onRoad() = LocationStatus.OnRoad(checkNotNull(Fixtures.ahead.roadAhead()))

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
                    updateAvailable = destination == Destination.SETTINGS,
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
                    DrivingScreen(true, onRoad(), 20, {}, {}, it)
                }
            }
        }
    }

    @Test
    fun drivingDark() = shell(Destination.DRIVING) {
        DrivingScreen(true, onRoad(), 20, {}, {}, it)
    }

    @Test
    fun drivingLight() = shell(Destination.DRIVING, dark = false) {
        DrivingScreen(true, onRoad(), 20, {}, {}, it)
    }

    @Test
    fun drivingSimulation() = shell(Destination.DRIVING) {
        val points = listOf(
            nl.vrijbaan.driving.RoutePoint(30.0, 52.30, 4.94),
            nl.vrijbaan.driving.RoutePoint(75.0, 52.05, 5.10),
        )
        val simulation = nl.vrijbaan.driving.SimulationState(
            route = nl.vrijbaan.driving.SimulationRoute.ALL.first(),
            points = points,
            travelledKm = 12.4,
        )
        DrivingScreen(true, onRoad(), 20, {}, {}, it, simulation = simulation)
    }

    @Test
    fun drivingClearRoad() = shell(Destination.DRIVING) {
        val clear = RoadAhead(
            position = RoadPosition("A28", Carriageway.RIGHT, 14.1),
            place = PlaceHere(towards = "Zwolle", label = "tussen afrit 3 De Bilt en afrit 4 Bilthoven"),
            directionKnown = true,
            speedHereKmh = 112.0,
            signHereKmh = null,
            lookaheadKm = 10.0,
            profile = (0 until 5).map { SpeedBucket(it * 2.0, it * 2.0 + 2, 110.0 + it) },
            items = emptyList(),
        )
        DrivingScreen(true, LocationStatus.OnRoad(clear), 10, {}, {}, it)
    }

    /** Midden in een trajectcontrole: te snel gereden, dus rustiger aan tot het eind. */
    @Test
    fun drivingInSectionControl() = shell(Destination.DRIVING) {
        val (ahead, progress) = sectionFixture()
        DrivingScreen(true, LocationStatus.OnRoad(ahead), 20, {}, {}, it, progress)
    }

    /** GPS even weg: de laatste stand blijft gedimd staan, ook nu de server je niet meer in de sectie ziet. */
    @Test
    fun drivingSectionPositionLost() = shell(Destination.DRIVING) {
        val (ahead, progress) = sectionFixture()
        val outside = ahead.copy(sectionControls = ahead.sectionControls.map { s -> s.copy(isHere = false, distanceKm = 0.4) })
        DrivingScreen(true, LocationStatus.OnRoad(outside), 20, {}, {}, it, progress.copy(positionLost = true))
    }

    private fun sectionFixture(): Pair<nl.vrijbaan.api.RoadAhead, nl.vrijbaan.driving.SectionProgress> {
        val section = nl.vrijbaan.api.SectionControl(
            name = "Trajectcontrole A2 rechts", distanceKm = 0.0, untilDistanceKm = 12.4, lengthKm = 15.4,
            isHere = true, maxSpeedKmh = 100, maxSpeedBaseKmh = 100, maxSpeedNote = "130 19:00-06:00, anders 100",
            osmId = 17422852, sectionOsmId = 17422852, sectionUntilKm = 1.3, sectionLengthKm = 4.3,
        )
        val ahead = checkNotNull(Fixtures.ahead.roadAhead()).copy(sectionControls = listOf(section))
        val progress = nl.vrijbaan.driving.SectionProgress(
            sectionId = 17422852, name = section.name, limitKmh = 100, limitNote = section.maxSpeedNote,
            limitDependsOnSigns = false, sectionLengthKm = 4.3, sectionRemainingKm = 1.3, trajectRemainingKm = 12.4,
            measuredKm = 3.0, measuredSeconds = 104.0, fromStart = true, startedAtWallMs = 1_760_000_000_000,
            averageKmh = 103.8, allowedKmh = 92.0, minRemainingSeconds = 50.8, computedAtMs = 1_760_000_045_000,
            minTotalSeconds = 154.8,
        )
        return ahead to progress
    }

    @Test
    fun drivingLocationOff() = shell(Destination.DRIVING) {
        DrivingScreen(false, LocationStatus.Disabled, 20, {}, {}, it)
    }

    @Test
    fun overview() = shell(Destination.OVERVIEW) {
        val state = ClosuresUiState.Success(
            jams = Fixtures.overview.jams,
            closures = Fixtures.overview.closures,
            totalSignals = Fixtures.health.signals,
            totalMeasurements = Fixtures.health.measurements,
        )
        OverviewScreen(state, "", {}, it)
    }

    /** Het knooppunt-icoon in de tekstgroottes waarin het in de app staat. */
    @Test
    fun junctionIcon() {
        paparazzi.snapshot {
            VrijbaanTheme(darkTheme = true) {
                androidx.compose.material3.Surface(modifier = androidx.compose.ui.Modifier.fillMaxSize(), color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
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
        SettingsScreen(
            true, {}, true, {}, true, {}, "https://vrijbaan.debruinhoegee.nl", {}, 84_000,
            update = nl.vrijbaan.update.UpdateState(installed = 41, available = 44, checkedAt = 0),
            onCheckUpdate = {},
            onInstallUpdate = {},
            modifier = it,
        )
    }

    @Test
    fun settingsUpdateBlocked() = shell(Destination.SETTINGS) {
        SettingsScreen(
            true, {}, true, {}, true, {}, "https://vrijbaan.debruinhoegee.nl", {}, 84_000,
            update = nl.vrijbaan.update.UpdateState(installed = 41, available = 44, blocked = true, checkedAt = 0),
            onCheckUpdate = {},
            onInstallUpdate = {},
            modifier = it,
        )
    }
}
