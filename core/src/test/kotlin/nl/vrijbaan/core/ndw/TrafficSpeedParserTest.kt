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
    fun `middelt rijstrooksnelheden gewogen naar aantal voertuigen en telt intensiteit op`() {
        val site = parseSample().first { it.siteId == "RWS01_MONIBAS_0021hrl0088ra" }
        // 12 voertuigen à 23 km/u en 8 à 27 km/u: (276 + 216) / 20.
        assertEquals(24.6, site.averageSpeedKmh!!, 1e-9)
        assertEquals(1080, site.flowVehiclesPerHour)
        assertEquals("2026-08-28T07:00:00Z", site.measurementTime)
    }

    @Test
    fun `negeert ontbrekende metingen (-1)`() {
        val site = parseSample().first { it.siteId == "RWS01_MONIBAS_0091hrr0139ra" }
        assertNull(site.averageSpeedKmh)
    }

    @Test
    fun `een strook zonder voertuigen trekt het gemiddelde niet omlaag`() {
        val xml = """
            <d2LogicalModel>
              <siteMeasurements>
                <measurementSiteReference id="s1"/>
                <measuredValue index="1"><averageVehicleSpeed numberOfInputValuesUsed="30"><speed>110</speed></averageVehicleSpeed></measuredValue>
                <measuredValue index="2"><averageVehicleSpeed numberOfInputValuesUsed="1"><speed>60</speed></averageVehicleSpeed></measuredValue>
                <measuredValue index="3"><averageVehicleSpeed numberOfInputValuesUsed="0"><speed>0</speed></averageVehicleSpeed></measuredValue>
              </siteMeasurements>
            </d2LogicalModel>
        """.trimIndent()
        val site = TrafficSpeedParser.parse(xml.byteInputStream()).single()
        // Ongewogen zou (110 + 60 + 0) / 3 = 57 km/u opleveren: een spookfile.
        assertEquals((110.0 * 30 + 60.0) / 31, site.averageSpeedKmh!!, 1e-9)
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
