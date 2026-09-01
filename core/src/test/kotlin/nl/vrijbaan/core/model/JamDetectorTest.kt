package nl.vrijbaan.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JamDetectorTest {

    private fun measurement(siteId: String, speed: Double?) =
        SpeedMeasurement(siteId = siteId, averageSpeedKmh = speed)

    private val measurements = listOf(
        // File op de A2 links: drie langzame punten tussen km 8.8 en 10.2.
        measurement("RWS01_MONIBAS_0021hrl0088ra", 23.0),
        measurement("RWS01_MONIBAS_0021hrl0095ra", 31.0),
        measurement("RWS01_MONIBAS_0021hrl0102ra", 42.0),
        // Zelfde weg, maar ver weg (gat > 2 km) en maar één punt: geen file.
        measurement("RWS01_MONIBAS_0021hrl0150ra", 20.0),
        // Vrije doorstroming.
        measurement("RWS01_MONIBAS_0021hrl0110ra", 112.0),
        // Andere weg, rechterrijbaan: twee langzame punten = file.
        measurement("RWS01_MONIBAS_0091hrr0139ra", 15.0),
        measurement("RWS01_MONIBAS_0091hrr0148ra", 25.0),
        // Geen meting of geen herkenbare locatie: genegeerd.
        measurement("RWS01_MONIBAS_0091hrr0160ra", null),
        measurement("GEO01_EXOTISCH_ID", 10.0),
    )

    @Test
    fun `clustert langzame meetpunten per weg en rijbaan tot files`() {
        val jams = JamDetector().detect(measurements)
        assertEquals(2, jams.size)

        val a2 = jams.first { it.road == "A2" }
        assertEquals(Carriageway.LEFT, a2.carriageway)
        assertEquals(8.8, a2.kmFrom)
        assertEquals(10.2, a2.kmTo)
        assertEquals(23.0, a2.minSpeedKmh)
        assertEquals(3, a2.measurementCount)
        assertEquals(32.0, a2.averageSpeedKmh)

        val a9 = jams.first { it.road == "A9" }
        assertEquals(Carriageway.RIGHT, a9.carriageway)
        assertEquals(13.9, a9.kmFrom)
        assertEquals(14.8, a9.kmTo)
    }

    @Test
    fun `een enkel langzaam punt is geen file`() {
        val jams = JamDetector().detect(measurements)
        assertTrue(jams.none { it.kmFrom == 15.0 })
    }

    @Test
    fun `locatietabel maakt meetpunten bruikbaar die de heuristiek niet kent`() {
        val table = LocationTable(
            mapOf(
                "PZH01_LUS_A4_R_412" to SiteLocation(road = "A4", carriageway = Carriageway.RIGHT, kilometer = 41.2),
                "PZH01_LUS_A4_R_418" to SiteLocation(road = "A4", carriageway = Carriageway.RIGHT, kilometer = 41.8),
            ),
        )
        val slowUnknownIds = listOf(
            measurement("PZH01_LUS_A4_R_412", 18.0),
            measurement("PZH01_LUS_A4_R_418", 22.0),
        )
        // Zonder tabel onherleidbaar, dus geen file; met tabel wel.
        assertTrue(JamDetector().detect(slowUnknownIds).isEmpty())
        val jam = JamDetector().detect(slowUnknownIds, table).single()
        assertEquals("A4", jam.road)
        assertEquals(41.2, jam.kmFrom)
        assertEquals(41.8, jam.kmTo)
    }

    @Test
    fun `lage snelheid zonder verkeer is een leeg wegvak, geen file`() {
        val emptyRoad = listOf(
            SpeedMeasurement("RWS01_MONIBAS_0021hrl0088ra", averageSpeedKmh = 0.0, flowVehiclesPerHour = 0),
            SpeedMeasurement("RWS01_MONIBAS_0021hrl0095ra", averageSpeedKmh = 1.0, flowVehiclesPerHour = 0),
        )
        assertTrue(JamDetector().detect(emptyRoad).isEmpty())

        // Met passerend verkeer telt dezelfde snelheid wél als file.
        val queue = listOf(
            SpeedMeasurement("RWS01_MONIBAS_0021hrl0088ra", averageSpeedKmh = 0.0, flowVehiclesPerHour = 120),
            SpeedMeasurement("RWS01_MONIBAS_0021hrl0095ra", averageSpeedKmh = 1.0, flowVehiclesPerHour = 80),
        )
        assertEquals(1, JamDetector().detect(queue).size)
    }

    @Test
    fun `snelle punten vormen nooit een file`() {
        val jams = JamDetector().detect(
            listOf(
                measurement("RWS01_MONIBAS_0021hrl0088ra", 100.0),
                measurement("RWS01_MONIBAS_0021hrl0095ra", 95.0),
            ),
        )
        assertTrue(jams.isEmpty())
    }
}
