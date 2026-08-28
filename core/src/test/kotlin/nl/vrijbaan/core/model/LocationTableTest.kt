package nl.vrijbaan.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocationTableTest {

    @Test
    fun `tabel wint van de heuristiek per veld`() {
        // De heuristiek zou A2/8.8/LEFT zeggen; de tabel corrigeert naar km 9.0.
        val table = LocationTable(
            mapOf(
                "RWS01_MONIBAS_0021hrl0088ra" to SiteLocation(road = "A2", carriageway = Carriageway.LEFT, kilometer = 9.0),
            ),
        )
        assertEquals(
            MeasurementLocation("A2", 9.0, Carriageway.LEFT),
            table.resolve("RWS01_MONIBAS_0021hrl0088ra"),
        )
    }

    @Test
    fun `heuristiek vult gaten in een onvolledig tabelrecord`() {
        val table = LocationTable(
            mapOf(
                "RWS01_MONIBAS_0091hrr0139ra" to SiteLocation(carriageway = Carriageway.RIGHT),
            ),
        )
        assertEquals(
            MeasurementLocation("A9", 13.9, Carriageway.RIGHT),
            table.resolve("RWS01_MONIBAS_0091hrr0139ra"),
        )
    }

    @Test
    fun `tabel kan een id resolven dat de heuristiek niet kent`() {
        val table = LocationTable(
            mapOf(
                "PZH01_LUS_A4_R" to SiteLocation(road = "A4", carriageway = Carriageway.RIGHT, kilometer = 41.2),
            ),
        )
        assertEquals(
            MeasurementLocation("A4", 41.2, Carriageway.RIGHT),
            table.resolve("PZH01_LUS_A4_R"),
        )
        assertNull(MeasurementLocation.parse("PZH01_LUS_A4_R"))
    }

    @Test
    fun `lege tabel valt volledig terug op de heuristiek`() {
        assertEquals(
            MeasurementLocation("A2", 8.8, Carriageway.LEFT),
            LocationTable.EMPTY.resolve("RWS01_MONIBAS_0021hrl0088ra"),
        )
        assertNull(LocationTable.EMPTY.resolve("PZH01_LUS_KAAL"))
    }

    @Test
    fun `coordinaten alleen wanneer beide bekend zijn`() {
        val table = LocationTable(
            mapOf(
                "met" to SiteLocation(latitude = 52.0, longitude = 4.9),
                "half" to SiteLocation(latitude = 52.0),
            ),
        )
        assertEquals(52.0 to 4.9, table.coordinates("met"))
        assertNull(table.coordinates("half"))
        assertNull(table.coordinates("onbekend"))
    }
}
