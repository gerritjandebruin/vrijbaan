package nl.vrijbaan.core.ndw

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import nl.vrijbaan.core.model.Carriageway
import nl.vrijbaan.core.model.MeasurementLocation

class TrafficSpeedParserTest {

    private fun parseSample() = requireNotNull(
        javaClass.getResourceAsStream("/trafficspeed-sample.xml"),
    ) { "testfixture trafficspeed-sample.xml ontbreekt" }.use(TrafficSpeedParser::parse)

    @Test
    fun `parseert alle meetlocaties`() {
        assertEquals(6, parseSample().size)
    }

    @Test
    fun `middelt rijstrooksnelheden en telt intensiteit op`() {
        val site = parseSample().first { it.siteId == "RWS01_MONIBAS_0021hrl0088ra" }
        assertEquals(25.0, site.averageSpeedKmh)
        assertEquals(1080, site.flowVehiclesPerHour)
        assertEquals("2026-08-28T07:00:00Z", site.measurementTime)
    }

    @Test
    fun `negeert ontbrekende metingen (-1)`() {
        val site = parseSample().first { it.siteId == "RWS01_MONIBAS_0091hrr0139ra" }
        assertNull(site.averageSpeedKmh)
    }

    @Test
    fun `herleidt weg, kilometer en rijbaan uit MONIBAS-id`() {
        val location = MeasurementLocation.parse("RWS01_MONIBAS_0021hrl0088ra")
        assertEquals(MeasurementLocation("A2", 8.8, Carriageway.LEFT), location)

        val right = MeasurementLocation.parse("RWS01_MONIBAS_0091hrr0139ra")
        assertEquals(MeasurementLocation("A9", 13.9, Carriageway.RIGHT), right)

        assertNull(MeasurementLocation.parse("GEO01_EXOTISCH_ID"))
    }
}
