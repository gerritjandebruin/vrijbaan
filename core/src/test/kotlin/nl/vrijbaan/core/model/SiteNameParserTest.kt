package nl.vrijbaan.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Alle voorbeelden komen letterlijk uit de live configuratietabel (2026-08-28). */
class SiteNameParserTest {

    private fun parsed(name: String) = SiteNameParser.parse(name)

    @Test
    fun `km- en hmp-notatie, ook met spatie in het wegnummer`() {
        assertEquals(SiteLocation("N470", Carriageway.RIGHT, 15.391, name = "N470 km 15.391 Re"), parsed("N470 km 15.391 Re"))
        assertEquals(SiteLocation("N207", Carriageway.RIGHT, 33.5, name = "N 207 hmp 33.5 Re"), parsed("N 207 hmp 33.5 Re"))
        assertEquals(SiteLocation("N434", Carriageway.LEFT, 5.93, name = "N 434 hmp 5.930 Li"), parsed("N 434 hmp 5.930 Li"))
    }

    @Test
    fun `MONIBAS-achtige codes als naam`() {
        assertEquals(SiteLocation("A58", Carriageway.RIGHT, 74.898, name = "058hrr074898"), parsed("058hrr074898"))
        assertEquals(SiteLocation("A28", Carriageway.LEFT, 83.312, name = "028HRL083312"), parsed("028HRL083312"))
        // Verbindingsweg: wel weg en km, rijbaan onbekend.
        assertEquals(SiteLocation("A10", Carriageway.UNKNOWN, 25.038, name = "010vwc025038"), parsed("010vwc025038"))
    }

    @Test
    fun `trajectnamen met kale kilometers en vastgeplakte rijbaan`() {
        assertEquals(
            SiteLocation("N11", Carriageway.LEFT, 18.8, name = "N11 18.8Li tot N11 18.4Li"),
            parsed("N11 18.8Li tot N11 18.4Li"),
        )
        assertEquals(
            SiteLocation("N446", Carriageway.UNKNOWN, 4.8, name = "N446 4.8 tm N446 4.4"),
            parsed("N446 4.8 tm N446 4.4"),
        )
        assertEquals(
            SiteLocation("N207", Carriageway.UNKNOWN, 23.6, name = "N207 tussen 23.6 en 23.2"),
            parsed("N207 tussen 23.6 en 23.2"),
        )
    }

    @Test
    fun `kruisende wegnummers worden niet als kilometrering gelezen`() {
        val site = parsed("N343 | Twenteweg (N341 - KanaalwegWest) - 8/9")
        assertEquals("N343", site.road)
        assertNull(site.kilometer)

        val ramp = parsed("A30 L_van_21800_tot_21300")
        assertEquals("A30", ramp.road)
        assertNull(ramp.kilometer)
    }

    @Test
    fun `straatnamen leveren niets op`() {
        val site = parsed("Hillelaan")
        assertNull(site.road)
        assertNull(site.kilometer)
        assertEquals(Carriageway.UNKNOWN, site.carriageway)
    }
}
