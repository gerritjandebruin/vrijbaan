package nl.vrijbaan.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoadAheadBuilderTest {

    private val builder = RoadAheadBuilder(lookaheadKm = 20.0)
    private val right = RoadPosition("A2", Carriageway.RIGHT, 50.0, 10.0)
    private val left = RoadPosition("A2", Carriageway.LEFT, 50.0, 10.0)

    private fun sign(
        km: Double,
        lane: Int,
        aspect: SignalAspect,
        speed: Int? = null,
        side: Carriageway = Carriageway.RIGHT,
        road: String = "A2",
    ) = MatrixSignal(
        unitId = "$road-$side-$km-$lane",
        aspect = aspect,
        speedLimitKmh = speed,
        location = SignalLocation(road = road, kilometer = km, lane = lane, carriageway = side),
    )

    private fun speed(km: Double, kmh: Double, side: Carriageway = Carriageway.RIGHT) =
        RoadSpeed("A2", side, km, kmh)

    @Test
    fun `toont portaal voor je met borden per strook op volgorde`() {
        val ahead = builder.build(
            right,
            listOf(
                sign(53.0, 2, SignalAspect.SPEED_LIMIT, 70),
                sign(53.0, 1, SignalAspect.RED_CROSS),
                sign(47.0, 1, SignalAspect.RED_CROSS), // achter je
            ),
            emptyList(),
        )
        val gantry = ahead.items.single() as GantryAhead
        assertEquals(3.0, gantry.distanceKm)
        assertEquals(listOf(1, 2), gantry.lanes.map { it.lane })
        assertTrue(gantry.hasClosure)
        assertEquals(70, gantry.speedLimitKmh)
    }

    @Test
    fun `op de linkerrijbaan ligt lagere kilometrering voor je`() {
        val ahead = builder.build(
            left,
            listOf(
                sign(48.0, 1, SignalAspect.SPEED_LIMIT, 90, side = Carriageway.LEFT),
                sign(52.0, 1, SignalAspect.SPEED_LIMIT, 50, side = Carriageway.LEFT),
            ),
            emptyList(),
        )
        assertEquals(listOf(2.0), ahead.items.map { it.distanceKm })
    }

    @Test
    fun `borden en snelheden van de andere rijbaan tellen niet mee`() {
        val ahead = builder.build(
            right,
            listOf(sign(53.0, 1, SignalAspect.RED_CROSS, side = Carriageway.LEFT)),
            listOf(speed(52.0, 20.0, Carriageway.LEFT), speed(53.0, 20.0, Carriageway.LEFT)),
        )
        assertTrue(ahead.items.isEmpty())
        assertNull(ahead.speedHereKmh)
    }

    @Test
    fun `meetpunten zonder bekende rijbaan worden genegeerd`() {
        val ahead = builder.build(
            right,
            emptyList(),
            listOf(speed(52.0, 20.0, Carriageway.UNKNOWN), speed(53.0, 20.0, Carriageway.UNKNOWN)),
        )
        assertTrue(ahead.items.isEmpty())
    }

    @Test
    fun `gelijke opeenvolgende portalen worden een regel`() {
        val signs = listOf(52.0, 52.6, 53.2).flatMap { km ->
            listOf(sign(km, 1, SignalAspect.SPEED_LIMIT, 70), sign(km, 2, SignalAspect.SPEED_LIMIT, 70))
        } + sign(54.0, 1, SignalAspect.BLANK) + sign(55.0, 1, SignalAspect.SPEED_LIMIT, 70)
        val gantries = builder.build(right, signs, emptyList()).items.filterIsInstance<GantryAhead>()
        assertEquals(2, gantries.size)
        assertEquals(3, gantries[0].gantryCount)
        assertEquals(2.0, gantries[0].distanceKm)
        assertEquals(3.2, gantries[0].untilDistanceKm, 1e-9)
        // Een leeg portaal onderbreekt de reeks.
        assertEquals(5.0, gantries[1].distanceKm)
    }

    @Test
    fun `een extra lege strook breekt een reeks gelijke portalen niet`() {
        val signs = listOf(
            sign(52.0, 1, SignalAspect.RED_CROSS), sign(52.0, 2, SignalAspect.BLANK),
            sign(52.6, 1, SignalAspect.RED_CROSS), sign(52.6, 2, SignalAspect.BLANK), sign(52.6, 3, SignalAspect.BLANK),
        )
        val gantry = builder.build(right, signs, emptyList()).items.single() as GantryAhead
        assertEquals(2, gantry.gantryCount)
    }

    @Test
    fun `lege portalen verschijnen niet in de lijst`() {
        val ahead = builder.build(right, listOf(sign(52.0, 1, SignalAspect.BLANK)), emptyList())
        assertTrue(ahead.items.isEmpty())
    }

    @Test
    fun `langzame meetpunten vormen een file met afstand tot de staart`() {
        val ahead = builder.build(
            right,
            emptyList(),
            listOf(
                speed(51.0, 110.0),
                speed(54.0, 40.0),
                speed(54.5, 30.0),
                speed(55.0, 20.0),
                speed(56.0, 100.0),
            ),
        )
        val jam = ahead.items.single() as SlowStretch
        assertEquals(SpeedLevel.JAM, jam.level)
        assertEquals(4.0, jam.distanceKm)
        assertEquals(1.0, jam.lengthKm)
        assertEquals(30.0, jam.averageSpeedKmh)
        assertEquals(20.0, jam.minSpeedKmh)
    }

    @Test
    fun `een los langzaam meetpunt is ruis`() {
        val ahead = builder.build(right, emptyList(), listOf(speed(54.0, 30.0), speed(55.0, 110.0)))
        assertTrue(ahead.items.isEmpty())
    }

    @Test
    fun `sta je al in de file dan is de afstand nul`() {
        val ahead = builder.build(
            right,
            emptyList(),
            listOf(speed(49.5, 20.0), speed(50.2, 25.0), speed(51.0, 30.0)),
        )
        val jam = ahead.items.single() as SlowStretch
        assertTrue(jam.isHere)
        assertEquals(1.0, jam.untilDistanceKm)
    }

    @Test
    fun `snelheid en bord hier komen van het dichtstbijzijnde meetpunt en laatste portaal`() {
        val ahead = builder.build(
            right,
            listOf(
                sign(49.2, 1, SignalAspect.SPEED_LIMIT, 100),
                sign(49.8, 1, SignalAspect.SPEED_LIMIT, 80),
                sign(51.0, 1, SignalAspect.SPEED_LIMIT, 50),
            ),
            listOf(speed(49.0, 70.0), speed(50.1, 85.0)),
        )
        assertEquals(85.0, ahead.speedHereKmh)
        assertEquals(80, ahead.signHereKmh)
    }

    @Test
    fun `het snelheidsprofiel middelt per stuk weg`() {
        val ahead = builder.build(right, emptyList(), listOf(speed(50.5, 100.0), speed(51.5, 80.0), speed(55.0, 40.0)))
        assertEquals(10, ahead.profile.size)
        assertEquals(90.0, ahead.profile[0].averageSpeedKmh)
        assertNull(ahead.profile[1].averageSpeedKmh)
        assertEquals(40.0, ahead.profile[2].averageSpeedKmh)
    }

    @Test
    fun `zonder bekende rijrichting geen lijst`() {
        val ahead = builder.build(
            right.copy(carriageway = Carriageway.UNKNOWN),
            listOf(sign(53.0, 1, SignalAspect.RED_CROSS)),
            emptyList(),
        )
        assertTrue(!ahead.directionKnown)
        assertTrue(ahead.items.isEmpty())
    }
}

class DirectionTrackerTest {

    private fun at(km: Double, road: String = "A2") = RoadPosition(road, Carriageway.UNKNOWN, km, 5.0)

    @Test
    fun `oplopende hectometrering is de rechterrijbaan`() {
        val tracker = DirectionTracker()
        tracker.update(at(10.0))
        assertEquals(Carriageway.UNKNOWN, tracker.update(at(10.1)))
        assertEquals(Carriageway.RIGHT, tracker.update(at(10.4)))
    }

    @Test
    fun `aflopende hectometrering is de linkerrijbaan`() {
        val tracker = DirectionTracker()
        tracker.update(at(10.0))
        assertEquals(Carriageway.LEFT, tracker.update(at(9.5)))
    }

    @Test
    fun `stilstaan houdt de laatste richting vast`() {
        val tracker = DirectionTracker()
        tracker.update(at(10.0))
        tracker.update(at(10.5))
        assertEquals(Carriageway.RIGHT, tracker.update(at(10.5)))
        assertEquals(Carriageway.RIGHT, tracker.update(at(10.45)))
    }

    @Test
    fun `een andere weg begint opnieuw`() {
        val tracker = DirectionTracker()
        tracker.update(at(10.0))
        tracker.update(at(10.5))
        assertEquals(Carriageway.UNKNOWN, tracker.update(at(30.0, road = "A12")))
    }
}
