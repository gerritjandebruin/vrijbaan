package nl.vrijbaan.core.ndw

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import nl.vrijbaan.core.model.Carriageway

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
    fun `leest weg, rijbaan, naam en coordinaten uit een volledig record`() {
        val site = requireNotNull(parseSample()["RWS01_MONIBAS_0021hrl0088ra"])
        assertEquals("A2", site.road)
        assertEquals(Carriageway.LEFT, site.carriageway)
        assertEquals("A2 links t.h.v. km 8,8", site.name)
        assertEquals(52.2215, site.latitude)
        assertEquals(4.9662, site.longitude)
    }

    @Test
    fun `interpreteert afstanden boven 1000 als meters`() {
        val table = parseSample()
        assertEquals(8.8, requireNotNull(table["RWS01_MONIBAS_0021hrl0088ra"]).kilometer)
        assertEquals(2.1, requireNotNull(table["RWS01_MONIBAS_0131hrr0021ra"]).kilometer)
    }

    @Test
    fun `laat ontbrekende velden null`() {
        val site = requireNotNull(parseSample()["RWS01_MONIBAS_0091hrr0139ra"])
        assertNull(site.kilometer)
        assertNull(site.road)
        assertEquals(Carriageway.RIGHT, site.carriageway)
    }
}
