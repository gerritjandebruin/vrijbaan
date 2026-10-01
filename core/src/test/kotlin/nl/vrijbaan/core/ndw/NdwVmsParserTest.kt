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

    /**
     * Zo staat het in de live feed (2026-10): per bord een oud event met
     * alleen de locatie en een vers event met alleen de display.
     */
    private val splitEvents = """
        <NdwVms><variable_message_sign_events>
          <event><ts_event>2025-03-26T10:27:15.999Z</ts_event><ts_state>2025-03-26T10:27:15.999Z</ts_state>
            <sign_id><uuid>bord-1</uuid></sign_id>
            <lanelocation><road>A2</road><carriageway>R</carriageway><lane>1</lane><km>134.96</km></lanelocation></event>
          <event><ts_event>2025-03-26T10:27:16Z</ts_event><ts_state>2025-03-26T10:27:16Z</ts_state>
            <sign_id><uuid>bord-2</uuid></sign_id>
            <lanelocation><road>A2</road><carriageway>m</carriageway><lane>1</lane><km>135.2</km></lanelocation></event>
          <event><ts_event>2026-10-01T01:05:11.617Z</ts_event><ts_state>2026-10-01T01:05:09.000Z</ts_state>
            <sign_id><uuid>bord-1</uuid></sign_id><display><lane_closed/></display></event>
          <event><ts_event>2026-10-01T01:05:12Z</ts_event><ts_state>2026-10-01T01:05:12Z</ts_state>
            <sign_id><uuid>bord-2</uuid></sign_id><display><speedlimit>70</speedlimit></display></event>
        </variable_message_sign_events></NdwVms>
    """.trimIndent()

    @Test
    fun `voegt los locatie-event en display-event van hetzelfde bord samen`() {
        val signal = MsiParser.parse(splitEvents.byteInputStream()).first { it.unitId == "bord-1" }
        assertEquals(SignalAspect.RED_CROSS, signal.aspect)
        assertEquals(
            SignalLocation(road = "A2", kilometer = 134.96, lane = 1, carriageway = Carriageway.RIGHT),
            signal.location,
        )
    }

    @Test
    fun `kleine letter als rijbaan is een verbindingsweg, niet rechts`() {
        val signal = MsiParser.parse(splitEvents.byteInputStream()).first { it.unitId == "bord-2" }
        assertEquals(70, signal.speedLimitKmh)
        assertEquals(Carriageway.UNKNOWN, assertNotNull(signal.location).carriageway)
    }
}
