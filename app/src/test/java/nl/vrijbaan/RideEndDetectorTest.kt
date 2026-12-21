package nl.vrijbaan

import nl.vrijbaan.driving.RideEndDetector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RideEndDetectorTest {
    private val minute = 60_000L

    @Test
    fun nietGeredenSluitNooit() {
        val detector = RideEndDetector()
        detector.onSpeed(4.0, 0)
        assertFalse(detector.isOver(60 * minute, onHighway = false, inJam = false))
    }

    @Test
    fun geparkeerdNaVijfMinutenVoorbij() {
        val detector = RideEndDetector()
        detector.onSpeed(80.0, 0)
        detector.onSpeed(0.0, 1 * minute)
        detector.onSpeed(5.0, 3 * minute)
        assertFalse(detector.isOver(4 * minute, onHighway = false, inJam = false))
        assertTrue(detector.isOver(5 * minute, onHighway = false, inJam = false))
    }

    @Test
    fun weerRijdenSchuiftHetEindeOp() {
        val detector = RideEndDetector()
        detector.onSpeed(80.0, 0)
        detector.onSpeed(30.0, 4 * minute)
        assertFalse(detector.isOver(8 * minute, onHighway = false, inJam = false))
        assertTrue(detector.isOver(9 * minute, onHighway = false, inJam = false))
    }

    @Test
    fun geenGpsMeerTeltAlsStilstaan() {
        // Parkeergarage: geen nieuwe posities, dus ook geen snelheden.
        val detector = RideEndDetector()
        detector.onSpeed(50.0, 0)
        detector.onSpeed(null, 1 * minute)
        assertTrue(detector.isOver(6 * minute, onHighway = false, inJam = false))
    }

    @Test
    fun opDeSnelwegPasNaEenKwartier() {
        val detector = RideEndDetector()
        detector.onSpeed(100.0, 0)
        assertFalse(detector.isOver(14 * minute, onHighway = true, inJam = false))
        assertTrue(detector.isOver(15 * minute, onHighway = true, inJam = false))
    }

    @Test
    fun inDeFileNooit() {
        val detector = RideEndDetector()
        detector.onSpeed(100.0, 0)
        assertFalse(detector.isOver(60 * minute, onHighway = true, inJam = true))
    }

    @Test
    fun resetBegintOpnieuw() {
        val detector = RideEndDetector()
        detector.onSpeed(100.0, 0)
        detector.reset()
        assertFalse(detector.hasDriven)
        assertFalse(detector.isOver(60 * minute, onHighway = false, inJam = false))
    }
}
