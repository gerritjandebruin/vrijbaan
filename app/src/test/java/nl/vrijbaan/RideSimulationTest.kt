package nl.vrijbaan

import nl.vrijbaan.driving.RideSimulator
import nl.vrijbaan.driving.RoutePoint
import nl.vrijbaan.driving.SimulationRoute
import nl.vrijbaan.driving.SimulationState
import nl.vrijbaan.driving.pointAt
import nl.vrijbaan.driving.routeLengthKm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RideSimulationTest {
    // Een stukje A12 richting Den Haag: aflopende hectometrering, naar het westen.
    private val points = listOf(
        RoutePoint(60.0, 52.0800, 5.1200),
        RoutePoint(59.0, 52.0800, 5.1053),
        RoutePoint(57.0, 52.0800, 5.0760),
    )

    @Test
    fun lengteVolgtDeHectometrering() {
        assertEquals(3.0, routeLengthKm(points), 1e-9)
        assertEquals(0.0, routeLengthKm(points.take(1)), 1e-9)
    }

    @Test
    fun positieWordtTussenMeetpuntenGeinterpoleerd() {
        val fix = checkNotNull(pointAt(points, 1.5))
        assertEquals(58.5, fix.km, 1e-9)
        // Een kwart van het tweede stuk (2 km lang): 0,5 km voorbij het tweede meetpunt.
        assertEquals(5.1053 + 0.25 * (5.0760 - 5.1053), fix.longitude, 1e-9)
        // Naar het westen: ongeveer 270 graden.
        assertEquals(270.0, fix.bearing, 0.5)
    }

    @Test
    fun voorbijHetEindBlijftHetLaatsteMeetpunt() {
        assertEquals(57.0, checkNotNull(pointAt(points, 10.0)).km, 1e-9)
        assertNull(pointAt(points.take(1), 0.0))
    }

    @Test
    fun rijdenGaatMetDeSnelheidEnBegintAanHetEindOpnieuw() {
        val route = SimulationRoute.ALL.first()
        val state = SimulationState(route = route, points = points, speedKmh = 72)
        val after = RideSimulator.advance(state, 50.0)
        assertEquals(1.0, after.travelledKm, 1e-9)
        val atEnd = RideSimulator.advance(state.copy(travelledKm = 2.99), 1.0)
        assertEquals(0.0, atEnd.travelledKm, 1e-9)
        val paused = RideSimulator.advance(state.copy(playing = false, travelledKm = 1.0), 10.0)
        assertEquals(1.0, paused.travelledKm, 1e-9)
    }

    @Test
    fun routesZijnDezelfdeAlsInDeWebapp() {
        assertEquals(listOf("a2_utrecht", "a12_denhaag", "a4_amsterdam", "a10_ring"), SimulationRoute.ALL.map { it.id })
        assertNull(SimulationRoute.byId(null))
    }
}
