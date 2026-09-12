package nl.vrijbaan.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AheadFinderTest {

    private val finder = AheadFinder(lookaheadKm = 10.0)

    private fun closure(id: String, km: Double, side: Carriageway) = ClosedLane(
        MatrixSignal(id, SignalAspect.RED_CROSS),
        SignalLocation(road = "A2", kilometer = km, lane = 1, carriageway = side),
    )

    private fun jam(kmFrom: Double, kmTo: Double, side: Carriageway) = TrafficJam(
        road = "A2", carriageway = side, kmFrom = kmFrom, kmTo = kmTo,
        minSpeedKmh = 20.0, averageSpeedKmh = 30.0, measurementCount = 3,
    )

    @Test
    fun `op de rechterrijbaan ligt hogere kilometrering voor je`() {
        val position = RoadPosition("A2", Carriageway.RIGHT, 50.0, 12.0)
        val ahead = finder.closuresAhead(
            position,
            listOf(
                closure("voor-3km", 53.0, Carriageway.RIGHT),
                closure("achter", 47.0, Carriageway.RIGHT),
                closure("te-ver", 65.0, Carriageway.RIGHT),
            ),
        )
        assertEquals(listOf("voor-3km"), ahead.map { it.closure.signal.unitId })
        assertEquals(3.0, ahead.single().distanceKm)
    }

    @Test
    fun `op de linkerrijbaan ligt lagere kilometrering voor je`() {
        val position = RoadPosition("A2", Carriageway.LEFT, 50.0, 12.0)
        val ahead = finder.closuresAhead(
            position,
            listOf(
                closure("voor-2km", 48.0, Carriageway.LEFT),
                closure("achter", 53.0, Carriageway.LEFT),
            ),
        )
        assertEquals(listOf("voor-2km"), ahead.map { it.closure.signal.unitId })
        assertEquals(2.0, ahead.single().distanceKm)
    }

    @Test
    fun `afsluiting op de andere rijbaan telt niet mee`() {
        val position = RoadPosition("A2", Carriageway.RIGHT, 50.0, 12.0)
        val ahead = finder.closuresAhead(position, listOf(closure("andere-kant", 53.0, Carriageway.LEFT)))
        assertTrue(ahead.isEmpty())
    }

    @Test
    fun `zonder bekende rijrichting kijken we beide kanten op`() {
        val position = RoadPosition("A2", Carriageway.UNKNOWN, 50.0, 12.0)
        val ahead = finder.closuresAhead(
            position,
            listOf(
                closure("voor", 53.0, Carriageway.RIGHT),
                closure("achter", 48.0, Carriageway.LEFT),
            ),
        )
        assertEquals(listOf("achter", "voor"), ahead.map { it.closure.signal.unitId })
        assertEquals(listOf(2.0, 3.0), ahead.map { it.distanceKm })
    }

    @Test
    fun `sorteert op afstand, dichtstbij eerst`() {
        val position = RoadPosition("A2", Carriageway.RIGHT, 50.0, 12.0)
        val ahead = finder.closuresAhead(
            position,
            listOf(
                closure("ver", 58.0, Carriageway.RIGHT),
                closure("dichtbij", 51.0, Carriageway.RIGHT),
                closure("midden", 54.0, Carriageway.RIGHT),
            ),
        )
        assertEquals(listOf("dichtbij", "midden", "ver"), ahead.map { it.closure.signal.unitId })
    }

    @Test
    fun `een file waar je middenin staat heeft afstand nul`() {
        val position = RoadPosition("A2", Carriageway.RIGHT, 50.0, 12.0)
        val ahead = finder.jamsAhead(position, listOf(jam(48.0, 52.0, Carriageway.RIGHT)))
        assertEquals(0.0, ahead.single().distanceKm)
        assertTrue(ahead.single().isAlreadyInJam)
    }

    @Test
    fun `een file verderop meet tot de staart van de file`() {
        val position = RoadPosition("A2", Carriageway.RIGHT, 50.0, 12.0)
        val ahead = finder.jamsAhead(position, listOf(jam(54.0, 57.0, Carriageway.RIGHT)))
        assertEquals(4.0, ahead.single().distanceKm)
        assertTrue(!ahead.single().isAlreadyInJam)
    }

    @Test
    fun `files achter je tellen niet mee`() {
        val position = RoadPosition("A2", Carriageway.RIGHT, 50.0, 12.0)
        assertTrue(finder.jamsAhead(position, listOf(jam(40.0, 45.0, Carriageway.RIGHT))).isEmpty())
    }

    @Test
    fun `andere weg telt nooit mee`() {
        val position = RoadPosition("A2", Carriageway.RIGHT, 50.0, 12.0)
        val elders = ClosedLane(
            MatrixSignal("a4", SignalAspect.RED_CROSS),
            SignalLocation(road = "A4", kilometer = 52.0, lane = 1, carriageway = Carriageway.RIGHT),
        )
        assertTrue(finder.closuresAhead(position, listOf(elders)).isEmpty())
    }
}
