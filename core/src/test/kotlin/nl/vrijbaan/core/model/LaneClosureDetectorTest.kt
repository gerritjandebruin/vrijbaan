package nl.vrijbaan.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LaneClosureDetectorTest {

    private val signals = listOf(
        MatrixSignal("A2 R 57.435 lane 1", SignalAspect.RED_CROSS),
        MatrixSignal("A2 R 57.435 lane 2", SignalAspect.MERGE_LEFT),
        MatrixSignal("A2 R 57.435 lane 3", SignalAspect.SPEED_LIMIT, speedLimitKmh = 50),
        MatrixSignal("A13 L 12.100 lane 1", SignalAspect.BLANK),
        MatrixSignal("N201 R 5.200 lane 1", SignalAspect.RED_CROSS),
    )

    @Test
    fun `detecteert alleen kruizen en pijlen, geen snelheden of blanco borden`() {
        val closures = LaneClosureDetector.detect(signals)
        assertEquals(3, closures.size)
        assertTrue(closures.none { it.signal.aspect == SignalAspect.SPEED_LIMIT })
    }

    @Test
    fun `filtert op wegnummer ongeacht hoofdletters`() {
        val closures = LaneClosureDetector.detect(signals, roadFilter = "a2")
        assertEquals(2, closures.size)
        assertTrue(closures.all { it.location.road == "A2" })
    }

    @Test
    fun `sorteert op weg, kilometer en strook`() {
        val closures = LaneClosureDetector.detect(signals)
        assertEquals(listOf("A2", "A2", "N201"), closures.map { it.location.road })
        assertEquals(listOf(1, 2, 1), closures.map { it.location.lane })
    }

    @Test
    fun `markeert alleen rood kruis als harde afsluiting`() {
        val closures = LaneClosureDetector.detect(signals, roadFilter = "A2")
        assertEquals(listOf(true, false), closures.map { it.isHardClosure })
    }

    @Test
    fun `parseert locatie uit unit-id`() {
        val location = SignalLocation.parse("A2 R 57.435 lane 1")
        assertEquals("A2", location.road)
        assertEquals(57.435, location.kilometer)
        assertEquals(1, location.lane)
    }
}
