package nl.vrijbaan.core.ndw

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import nl.vrijbaan.core.model.Carriageway
import nl.vrijbaan.core.model.LaneClosureDetector
import nl.vrijbaan.core.model.SignalAspect
import nl.vrijbaan.core.model.SignalLocation

/** Tests voor het échte NdwVms-eventformaat van de matrixbordfeed. */
class NdwVmsParserTest {

    private fun parseSample() = requireNotNull(
        javaClass.getResourceAsStream("/msi-ndwvms-sample.xml"),
    ) { "testfixture msi-ndwvms-sample.xml ontbreekt" }.use(MsiParser::parse)

    @Test
    fun `parseert events met display en dedupliceert per sign_id`() {
        val signals = parseSample()
        // 6 events, waarvan 1 zonder display (overgeslagen) en 2 voor
        // hetzelfde bord (gededupliceerd): 4 borden.
        assertEquals(4, signals.size)
    }

    @Test
    fun `laatste event per bord wint`() {
        val signal = parseSample().first { it.unitId == "RWS-A2-R-57.435-L1" }
        assertEquals(SignalAspect.CLOSED_AHEAD, signal.aspect)
        assertEquals("2026-08-28T10:39:01.8Z", signal.publicationTime)
    }

    @Test
    fun `neemt de locatie direct uit de feed over`() {
        val signal = parseSample().first { it.unitId == "RWS-A2-R-57.435-L2" }
        assertEquals(SignalAspect.MERGE_LEFT, signal.aspect)
        assertEquals(
            SignalLocation(road = "A2", kilometer = 57.435, lane = 2, carriageway = Carriageway.RIGHT),
            signal.location,
        )
    }

    @Test
    fun `leest de snelheid van een speedlimit-display`() {
        val signal = parseSample().first { it.unitId == "RWS-A2-R-57.435-L3" }
        assertEquals(SignalAspect.SPEED_LIMIT, signal.aspect)
        assertEquals(50, signal.speedLimitKmh)
    }

    @Test
    fun `blanco bord en linkerrijbaan worden herkend`() {
        val signal = parseSample().first { it.unitId == "RWS-A13-L-12.100-L1" }
        assertEquals(SignalAspect.BLANK, signal.aspect)
        assertEquals(Carriageway.LEFT, assertNotNull(signal.location).carriageway)
    }

    @Test
    fun `afsluitingsdetectie gebruikt de feedlocatie`() {
        val closures = LaneClosureDetector.detect(parseSample(), roadFilter = "A2")
        assertEquals(2, closures.size)
        assertEquals(listOf(1, 2), closures.map { it.location.lane })
        assertEquals(Carriageway.RIGHT, closures.first().location.carriageway)
    }
}
