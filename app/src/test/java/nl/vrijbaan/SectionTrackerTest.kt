package nl.vrijbaan

import nl.vrijbaan.api.SectionControl
import nl.vrijbaan.driving.SectionSpeedWarning
import nl.vrijbaan.driving.SectionTracker
import nl.vrijbaan.driving.fineThresholdKmh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SectionTrackerTest {

    private var now = 0L
    private val tracker = SectionTracker { now }

    /** Een sectie van 6 km met 100 km/u; [remaining] km te gaan. */
    private fun at(seconds: Long, remaining: Double, id: Long = 1) = run {
        now = seconds * 1000
        tracker.update(
            listOf(
                SectionControl(
                    name = "Trajectcontrole A2 rechts", distanceKm = 0.0, untilDistanceKm = remaining + 4.0,
                    lengthKm = 10.0, isHere = true, maxSpeedKmh = 100, osmId = id, sectionOsmId = id,
                    sectionUntilKm = remaining, sectionLengthKm = 6.0,
                ),
            ),
        )
    }

    @Test
    fun averageAndAllowedSpeedFromTheStartOfTheSection() {
        val start = checkNotNull(at(0, 5.9))
        assertTrue(start.fromStart)
        assertNull(start.averageKmh)
        // 2 km in 60 s (de eerste 100 m telt mee vanaf het begin): 2,1 km in 60 s = 126 km/u.
        val p = checkNotNull(at(60, 3.9))
        assertEquals(126.0, p.averageKmh!!, 0.5)
        assertTrue(p.isTooFast)
        // 6 km mag niet sneller dan 216 s; 60 s gereden, dus minstens nog 156 s over 3,9 km = 90 km/u.
        assertEquals(156.0, p.minRemainingSeconds!!, 0.5)
        assertEquals(90.0, p.allowedKmh!!, 0.5)
        assertEquals(156.0 - 10.0, p.minRemainingSecondsAt(70_000)!!, 0.5)
        // Afstand 2,1 van 6 km, tijd 60 van 216 s: de tijdbalk loopt achter, dus te snel.
        assertEquals(0.35, p.distanceFraction, 0.001)
        assertEquals(60.0 / 216.0, p.timeFractionAt(60_000)!!, 0.001)
    }

    @Test
    fun allowedSpeedMayExceedTheSignAfterSlowDriving() {
        at(0, 6.0)
        val p = checkNotNull(at(90, 4.0))  // 2 km in 90 s = 80 km/u
        // 6 km in minstens 216 s; nog 126 s over 4 km = 114 km/u gemiddeld.
        assertEquals(114.3, p.allowedKmh!!, 0.1)
        assertFalse(p.unlimited)
    }

    @Test
    fun slowEnoughMeansNoLimitLeft() {
        at(0, 6.0)
        val p = checkNotNull(at(300, 3.0))  // 3 km in 5 min = 36 km/u (file)
        assertTrue(p.unlimited)
        assertNull(p.allowedKmh)
        assertEquals(0.0, p.minRemainingSeconds!!, 0.0)
    }

    @Test
    fun startedHalfwayMeasuresFromFirstSighting() {
        val p0 = checkNotNull(at(0, 3.0))
        assertFalse(p0.fromStart)
        val p = checkNotNull(at(36, 2.0))  // 1 km in 36 s = 100 km/u
        assertEquals(100.0, p.averageKmh!!, 0.5)
    }

    @Test
    fun fineThresholdFollowsTheOmExamples() {
        assertEquals(87, fineThresholdKmh(80))
        assertEquals(108, fineThresholdKmh(100))
        assertEquals(128, fineThresholdKmh(120))  // OM-voorbeeld: 128 gemeten bij 120 is 4 km/u te hard
        assertEquals(139, fineThresholdKmh(130))
    }

    private fun lost(seconds: Long) = run {
        now = seconds * 1000
        tracker.update(emptyList())
    }

    @Test
    fun shortLossKeepsTheMeasurement() {
        at(0, 6.0)
        at(60, 4.0)
        val held = checkNotNull(lost(70))
        assertTrue(held.positionLost)
        assertEquals(2.0, held.measuredKm, 0.001)
        // Terug in dezelfde sectie: gemeten vanaf het begin, niet vanaf het moment van terugkomst.
        val back = checkNotNull(at(120, 2.0))
        assertFalse(back.positionLost)
        assertTrue(back.fromStart)
        assertEquals(4.0, back.measuredKm, 0.001)
        assertEquals(120.0, back.averageKmh!!, 0.5)
    }

    @Test
    fun holdKeepsTheLastValuesWithoutRecomputing() {
        at(0, 6.0)
        val p = checkNotNull(at(60, 4.0))
        now = 90_000
        val held = checkNotNull(tracker.hold())
        assertTrue(held.positionLost)
        assertEquals(p.averageKmh!!, held.averageKmh!!, 0.0)
        assertEquals(p.allowedKmh!!, held.allowedKmh!!, 0.0)
    }

    @Test
    fun longLossStartsOver() {
        at(0, 6.0)
        at(60, 4.0)
        assertNull(lost(200))
        val p = checkNotNull(at(210, 1.5))
        assertFalse(p.fromStart)
        assertEquals(0.0, p.measuredKm, 0.001)
    }

    @Test
    fun leavingAtTheEndIsNotALoss() {
        at(0, 6.0)
        at(200, 0.1)
        assertNull(lost(205))
    }

    @Test
    fun newSectionStartsOver() {
        at(0, 6.0)
        at(100, 1.0)
        val p = checkNotNull(at(110, 5.95, id = 2))
        assertEquals(0.05, p.measuredKm, 0.001)
        assertEquals(2L, p.sectionId)
    }

    @Test
    fun warnsAloudOnceWhenTheAverageGoesOverTheLimit() {
        val warning = SectionSpeedWarning()
        at(0, 5.9)
        // 0,6 km gemeten: te kort, het gemiddelde schommelt nog.
        assertNull(warning.check(at(14, 5.4)))
        // 2,1 km in 70 s = 108 km/u: boven 100, en precies op de boetegrens.
        val alert = checkNotNull(warning.check(at(70, 3.9)))
        assertEquals("sectionspeed-1", alert.id)
        assertTrue(alert.spoken, alert.spoken.startsWith("Trajectcontrole: gemiddeld 108, maximaal 100. Dat is boven de boetegrens."))
        assertTrue(alert.spoken, alert.spoken.endsWith("Rijd de rest hooguit 96."))
        // Nog steeds te hard: niet nog eens.
        assertNull(warning.check(at(80, 3.5)))
        // Afgeremd tot ruim onder 100 en daarna weer te hard: dan wel opnieuw.
        assertNull(warning.check(at(140, 3.5)))
        assertNotNull(warning.check(at(150, 0.5)))
    }
}
