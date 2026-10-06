package nl.vrijbaan.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoadMatcherTest {

    // Een oost-west lopende weg met oplopende hectometrering naar het oosten;
    // de meetpunten staan ~685 m uit elkaar, net als echte meetlussen.
    private val table = LocationTable(
        mapOf(
            "a2-1" to SiteLocation("A2", Carriageway.RIGHT, 10.0, 52.0, 5.000, "A2 km 10.0 Re"),
            "a2-2" to SiteLocation("A2", Carriageway.RIGHT, 10.7, 52.0, 5.010, "A2 km 10.7 Re"),
            "a2-3" to SiteLocation("A2", Carriageway.RIGHT, 11.4, 52.0, 5.020, "A2 km 11.4 Re"),
            // Andere weg, 3 km naar het noorden: mag nooit gekozen worden.
            "n11-1" to SiteLocation("N11", Carriageway.LEFT, 3.0, 52.027, 5.010, "N11 km 3.0 Li"),
        ),
    )
    private val matcher = RoadMatcher(table)

    @Test
    fun `kiest de dichtstbijzijnde weg en hectometrering`() {
        val position = matcher.match(latitude = 52.0001, longitude = 5.010, bearingDegrees = 90.0)
        assertEquals("A2", position?.road)
        assertEquals(10.7, position?.kilometer)
        assertTrue((position?.distanceToRoadMeters ?: Double.MAX_VALUE) < 20.0)
    }

    @Test
    fun `rijrichting mee met oplopende kilometrering is de rechterrijbaan`() {
        val east = matcher.match(52.0001, 5.010, bearingDegrees = 90.0)
        assertEquals(Carriageway.RIGHT, east?.carriageway)
    }

    @Test
    fun `rijrichting tegen de kilometrering in is de linkerrijbaan`() {
        val west = matcher.match(52.0001, 5.010, bearingDegrees = 270.0)
        assertEquals(Carriageway.LEFT, west?.carriageway)
    }

    @Test
    fun `zonder kompasrichting komt de rijbaan uit het meetpunt zelf`() {
        val position = matcher.match(52.0001, 5.010, bearingDegrees = null)
        assertEquals(Carriageway.RIGHT, position?.carriageway)
    }

    @Test
    fun `buiten het zoekbereik geen match`() {
        assertNull(matcher.match(52.2, 5.010, bearingDegrees = 90.0))
    }

    @Test
    fun `een enkel meetpunt levert geen richtingsbepaling maar wel een positie`() {
        val sparse = RoadMatcher(
            LocationTable(mapOf("los" to SiteLocation("N9", Carriageway.UNKNOWN, 4.2, 52.0, 5.0))),
        )
        val position = sparse.match(52.0, 5.0, bearingDegrees = 90.0)
        assertEquals("N9", position?.road)
        assertEquals(Carriageway.UNKNOWN, position?.carriageway)
    }

    @Test
    fun `een afritmeetpunt wint niet van een hoofdrijbaanpunt dat bijna even dichtbij ligt`() {
        val withRamp = RoadMatcher(
            LocationTable(
                table.bySiteId + ("afrit" to SiteLocation("A2", Carriageway.UNKNOWN, 3.2, 52.0001, 5.0101, "002vwa003200")),
            ),
        )
        val position = withRamp.match(52.0001, 5.0101, bearingDegrees = 90.0)
        assertEquals(10.7, position!!.kilometer, 0.02)
        assertEquals(Carriageway.RIGHT, position?.carriageway)
    }

    @Test
    fun `tussen twee meetpunten wordt de kilometer geinterpoleerd`() {
        // Een derde van de weg van km 10.7 (lon 5.010) naar km 11.4 (lon 5.020).
        val position = matcher.match(52.0, 5.01333, bearingDegrees = 90.0)
        assertEquals(10.933, position!!.kilometer, 0.01)
    }

    @Test
    fun `halverwege twee meetpunten op de weg is nog steeds op de weg`() {
        // 340 m van beide meetpunten, maar precies op de lijn ertussen.
        val position = matcher.match(52.0, 5.015, bearingDegrees = 90.0)
        assertEquals(11.05, position!!.kilometer, 0.01)
        assertTrue(position.distanceToRoadMeters < 1.0)
    }

    @Test
    fun `meer dan 100 meter naast de weg is geen match`() {
        // 167 m ten noorden van de weglijn, bijvoorbeeld een parallelweg.
        assertNull(matcher.match(52.0015, 5.015, bearingDegrees = 90.0))
        // 78 m ernaast telt nog wel.
        assertEquals("A2", matcher.match(52.0007, 5.015, bearingDegrees = 90.0)?.road)
    }
}
