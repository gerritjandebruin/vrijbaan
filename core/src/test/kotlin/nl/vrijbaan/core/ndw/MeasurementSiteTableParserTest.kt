package nl.vrijbaan.core.ndw

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import nl.vrijbaan.core.model.Carriageway
import nl.vrijbaan.core.model.MeasurementLocation

class MeasurementSiteTableParserTest {

    private fun parseSample() = requireNotNull(
        javaClass.getResourceAsStream("/measurement-sample.xml"),
    ) { "testfixture measurement-sample.xml ontbreekt" }.use(MeasurementSiteTableParser::parse)

    @Test
    fun `parseert alle records, ook kale`() {
        val table = parseSample()
        assertEquals(4, table.size)
        assertNotNull(table["PZH01_LUS_KAAL"])
    }

    @Test
    fun `haalt weg, kilometer en rijbaan uit de naam van het record`() {
        val site = requireNotNull(parseSample()["RWS01_MONIBAS_0021hrl0088ra"])
        assertEquals("A2", site.road)
        assertEquals(8.8, site.kilometer)
        assertEquals(Carriageway.LEFT, site.carriageway)
        assertEquals("A2 km 8.800 Li", site.name)
        assertEquals(52.2215, site.latitude)
        assertEquals(4.9662, site.longitude)
    }

    @Test
    fun `begrijpt ook hmp-notatie in namen van niet-MONIBAS-locaties`() {
        val site = requireNotNull(parseSample()["PZH01_MST_0629_01"])
        assertEquals("N457", site.road)
        assertEquals(4.75, site.kilometer)
        assertEquals(Carriageway.LEFT, site.carriageway)
    }

    @Test
    fun `naam zonder kilometer laat het veld null, resolve vult aan uit heuristiek`() {
        val table = parseSample()
        val site = requireNotNull(table["RWS01_MONIBAS_0091hrr0139ra"])
        assertEquals("A9", site.road)
        assertNull(site.kilometer)
        assertEquals(Carriageway.RIGHT, site.carriageway)
        assertEquals(
            MeasurementLocation("A9", 13.9, Carriageway.RIGHT),
            table.resolve("RWS01_MONIBAS_0091hrr0139ra"),
        )
    }
}
