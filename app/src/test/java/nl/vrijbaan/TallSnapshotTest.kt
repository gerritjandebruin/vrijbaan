package nl.vrijbaan

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Rule
import org.junit.Test

/** Extra hoog scherm, om de volledige Onderweg-lijst in één beeld te controleren. */
class TallSnapshotTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 4200), maxPercentDifference = 0.1)

    private val screens = ScreensSnapshotTest()

    @Test
    fun drivingFullList() {
        screens.renderDriving(paparazzi)
    }
}

/** Smal toestel (360 dp): zes stroken naast elkaar moeten nog passen. */
class NarrowSnapshotTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.NEXUS_5.copy(screenHeight = 3400), maxPercentDifference = 0.1)

    @Test
    fun drivingNarrow() {
        ScreensSnapshotTest().renderDriving(paparazzi)
    }
}
