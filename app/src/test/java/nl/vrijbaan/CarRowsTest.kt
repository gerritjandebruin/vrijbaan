package nl.vrijbaan

import nl.vrijbaan.api.Carriageway
import nl.vrijbaan.api.GantryAhead
import nl.vrijbaan.api.LaneSign
import nl.vrijbaan.api.PlaceHere
import nl.vrijbaan.api.RoadAhead
import nl.vrijbaan.api.RoadPosition
import nl.vrijbaan.api.SignalAspect
import nl.vrijbaan.api.SlowStretch
import nl.vrijbaan.api.SpeedLevel
import nl.vrijbaan.car.CarRow
import nl.vrijbaan.car.NotRiding
import nl.vrijbaan.car.Tone
import nl.vrijbaan.car.carScreenModel
import nl.vrijbaan.driving.DrivingState
import nl.vrijbaan.driving.LocationStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class CarRowsTest {

    private fun onRoad(vararg items: nl.vrijbaan.api.AheadItem) = DrivingState(
        status = LocationStatus.OnRoad(
            RoadAhead(
                position = RoadPosition("A2", Carriageway.RIGHT, 50.0),
                place = PlaceHere(towards = "'s-Hertogenbosch"),
                directionKnown = true,
                speedHereKmh = 98.0,
                signHereKmh = 100,
                lookaheadKm = 20.0,
                profile = emptyList(),
                items = items.toList(),
            ),
        ),
    )

    private val jam = SlowStretch(distanceKm = 4.1, untilDistanceKm = 6.6, km = 54.1, level = SpeedLevel.JAM, averageSpeedKmh = 31.0, minSpeedKmh = 12.0, delayMinutes = 6.2)
    private val closed = GantryAhead(
        distanceKm = 3.0,
        untilDistanceKm = 3.0,
        km = 53.0,
        hasClosure = true,
        lanes = listOf(LaneSign(1, SignalAspect.SPEED_LIMIT, 70), LaneSign(2, SignalAspect.RED_CROSS)),
    )

    @Test
    fun alwaysTheSameNumberOfRows() {
        // Android Auto telt een ander aantal rijen als een nieuw scherm; het moet dus altijd gelijk zijn.
        val states = listOf(
            DrivingState(),
            DrivingState(status = LocationStatus.Searching),
            DrivingState(status = LocationStatus.OffRoad()),
            onRoad(),
            onRoad(jam),
            onRoad(closed, jam, jam.copy(distanceKm = 9.0), jam.copy(distanceKm = 12.0), jam.copy(distanceKm = 15.0), jam.copy(distanceKm = 18.0)),
        )
        states.forEach { assertEquals(4, carScreenModel(it, 4).rows.size) }
    }

    @Test
    fun timelineInOrderThenClearRoad() {
        val rows = carScreenModel(onRoad(jam, closed), 4).rows
        assertEquals(CarRow(3.0, Tone.JAM, "Strook dicht", "", lanes = closed.lanes), rows[0])
        assertEquals("File · 31 km/u · 2,5 km · +6 min", rows[1].text)
        assertEquals(4.1, rows[1].distanceKm)
        assertEquals("Verder vrij tot 20 km", rows[2].text)
        assertEquals(CarRow.EMPTY, rows[3])
    }

    @Test
    fun insideJamShowsRemainingLength() {
        val row = carScreenModel(onRoad(jam.copy(distanceKm = 0.0, isHere = true)), 2).rows[0]
        assertEquals(0.0, row.distanceKm)
        assertEquals("File · 31 km/u · nog 6,6 km · +6 min", row.text)
    }

    @Test
    fun hereRow() {
        assertEquals(listOf("A2 → 's-Hertogenbosch", "98 km/u gemeten · bord 100"), carScreenModel(onRoad(), 3).here)
        assertEquals("Geen locatietoestemming", carScreenModel(DrivingState(), 3, NotRiding.NO_PERMISSION).here[0])
    }
}
