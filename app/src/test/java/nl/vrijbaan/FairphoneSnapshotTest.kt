package nl.vrijbaan

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import org.junit.Rule
import org.junit.Test

/**
 * Het rijscherm zoals het op de Fairphone 6 van Gerrit-Jan staat: 1116 x 2484 px, weergavegrootte
 * "kleiner" (408 dpi in plaats van 480, dus 438 dp breed) en lettergrootte 85%.
 */
class FairphoneSnapshotTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = FAIRPHONE_6, maxPercentDifference = 0.1)

    @Test
    fun drivingFairphone() {
        ScreensSnapshotTest().renderDriving(paparazzi)
    }

    companion object {
        val FAIRPHONE_6 = DeviceConfig.PIXEL_6.copy(
            screenWidth = 1116,
            screenHeight = 2484,
            xdpi = 408,
            ydpi = 408,
            density = Density.create(408),
            fontScale = 0.85f,
        )
    }
}

/** Dezelfde telefoon met lettergrootte 100%, om te zien wat die instelling scheelt. */
class FairphoneFont100SnapshotTest {

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = FairphoneSnapshotTest.FAIRPHONE_6.copy(fontScale = 1.0f),
        maxPercentDifference = 0.1,
    )

    @Test
    fun drivingFairphoneFont100() {
        ScreensSnapshotTest().renderDriving(paparazzi)
    }
}
