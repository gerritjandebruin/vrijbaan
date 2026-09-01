package nl.vrijbaan.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClosureCorrelatorTest {

    private fun closure(unitId: String, aspect: SignalAspect = SignalAspect.RED_CROSS) =
        ClosedLane(MatrixSignal(unitId, aspect), SignalLocation.parse(unitId))

    @Test
    fun `vindt afsluiting verderop op de rechterrijbaan (oplopende km)`() {
        val jam = TrafficJam("A2", Carriageway.RIGHT, kmFrom = 50.0, kmTo = 54.0, minSpeedKmh = 20.0, averageSpeedKmh = 30.0, measurementCount = 4)
        val closures = listOf(
            closure("A2 R 57.435 lane 1"), // 3,4 km voorbij de kop van de file
            closure("A2 R 45.000 lane 1"), // achter de file
            closure("A13 L 57.000 lane 1"), // andere weg
        )
        val result = ClosureCorrelator(lookaheadKm = 5.0).correlate(listOf(jam), closures)
        assertEquals(1, result.single().closuresAhead.size)
        assertEquals("A2 R 57.435 lane 1", result.single().closuresAhead.single().signal.unitId)
    }

    @Test
    fun `kijkt op de linkerrijbaan juist naar lagere kilometers`() {
        val jam = TrafficJam("A2", Carriageway.LEFT, kmFrom = 50.0, kmTo = 54.0, minSpeedKmh = 20.0, averageSpeedKmh = 30.0, measurementCount = 4)
        val closures = listOf(
            closure("A2 L 46.500 lane 2"), // verderop voor de linkerrijbaan
            closure("A2 R 57.435 lane 1"), // achter de file voor deze richting
        )
        val result = ClosureCorrelator(lookaheadKm = 5.0).correlate(listOf(jam), closures)
        assertEquals(listOf("A2 L 46.500 lane 2"), result.single().closuresAhead.map { it.signal.unitId })
    }

    @Test
    fun `afsluiting binnen de file telt altijd mee`() {
        val jam = TrafficJam("A2", Carriageway.RIGHT, kmFrom = 50.0, kmTo = 54.0, minSpeedKmh = 20.0, averageSpeedKmh = 30.0, measurementCount = 4)
        val result = ClosureCorrelator().correlate(listOf(jam), listOf(closure("A2 R 52.000 lane 3")))
        assertEquals(1, result.single().closuresAhead.size)
    }

    @Test
    fun `afsluiting op de andere rijbaan telt niet mee`() {
        val jam = TrafficJam("A2", Carriageway.RIGHT, kmFrom = 50.0, kmTo = 54.0, minSpeedKmh = 20.0, averageSpeedKmh = 30.0, measurementCount = 4)
        val ownSide = ClosedLane(
            MatrixSignal("bord-rechts", SignalAspect.RED_CROSS),
            SignalLocation(road = "A2", kilometer = 52.0, lane = 1, carriageway = Carriageway.RIGHT),
        )
        val otherSide = ClosedLane(
            MatrixSignal("bord-links", SignalAspect.RED_CROSS),
            SignalLocation(road = "A2", kilometer = 52.0, lane = 1, carriageway = Carriageway.LEFT),
        )
        val result = ClosureCorrelator().correlate(listOf(jam), listOf(ownSide, otherSide))
        assertEquals(listOf("bord-rechts"), result.single().closuresAhead.map { it.signal.unitId })
    }

    @Test
    fun `file zonder afsluiting geeft lege lijst`() {
        val jam = TrafficJam("A9", Carriageway.RIGHT, kmFrom = 10.0, kmTo = 12.0, minSpeedKmh = 25.0, averageSpeedKmh = 35.0, measurementCount = 3)
        val result = ClosureCorrelator().correlate(listOf(jam), emptyList())
        assertTrue(result.single().closuresAhead.isEmpty())
    }
}
