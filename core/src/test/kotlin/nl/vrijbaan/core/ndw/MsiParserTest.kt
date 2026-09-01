package nl.vrijbaan.core.ndw

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import nl.vrijbaan.core.model.SignalAspect

class MsiParserTest {

    private fun parseSample() = requireNotNull(
        javaClass.getResourceAsStream("/msi-sample.xml"),
    ) { "testfixture msi-sample.xml ontbreekt" }.use(MsiParser::parse)

    @Test
    fun `parseert alle vms-units uit de feed`() {
        val signals = parseSample()
        assertEquals(5, signals.size)
        assertEquals(
            listOf(
                "A2 R 57.435 lane 1",
                "A2 R 57.435 lane 2",
                "A2 R 57.435 lane 3",
                "A13 L 12.100 lane 1",
                "N201 R 5.200 lane 1",
            ),
            signals.map { it.unitId },
        )
    }

    @Test
    fun `herkent rood kruis, invoegpijl en snelheidsbeperking`() {
        val byId = parseSample().associateBy { it.unitId }
        assertEquals(SignalAspect.RED_CROSS, byId.getValue("A2 R 57.435 lane 1").aspect)
        assertEquals(SignalAspect.MERGE_LEFT, byId.getValue("A2 R 57.435 lane 2").aspect)
        assertEquals(SignalAspect.SPEED_LIMIT, byId.getValue("A2 R 57.435 lane 3").aspect)
        assertEquals(50, byId.getValue("A2 R 57.435 lane 3").speedLimitKmh)
        assertEquals(SignalAspect.BLANK, byId.getValue("A13 L 12.100 lane 1").aspect)
    }

    @Test
    fun `observer luistert mee tijdens het parsen`() {
        val histogram = ElementHistogram()
        requireNotNull(javaClass.getResourceAsStream("/msi-sample.xml"))
            .use { MsiParser.parse(it, histogram) }
        assertEquals("vmsUnit" to 5, histogram.top(30).first { it.first == "vmsUnit" })
    }

    @Test
    fun `neemt publicatietijd en ruwe omschrijvingen mee`() {
        val signal = parseSample().first()
        assertEquals("2026-08-28T07:00:00Z", signal.publicationTime)
        assertEquals(listOf("lane_closed"), signal.rawDescriptions)
        assertNotNull(signal.unitId)
    }
}
