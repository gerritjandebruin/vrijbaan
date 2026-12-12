package nl.vrijbaan

import nl.vrijbaan.api.AheadResponse
import nl.vrijbaan.api.Carriageway
import nl.vrijbaan.api.FeedbackRequest
import nl.vrijbaan.api.GantryAhead
import nl.vrijbaan.api.SectionControl
import nl.vrijbaan.api.SignalAspect
import nl.vrijbaan.api.SlowStretch
import nl.vrijbaan.api.VrijbaanApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiParsingTest {

    @Test
    fun onRoad() {
        val ahead = checkNotNull(Fixtures.ahead.roadAhead())
        assertEquals("A10", ahead.position.road)
        assertEquals(Carriageway.RIGHT, ahead.position.carriageway)
        assertEquals("A10", Fixtures.ahead.tracker?.road)
        assertTrue(ahead.items.any { it is SlowStretch })
        assertTrue(ahead.items.filterIsInstance<GantryAhead>().any { it.hasClosure })
        assertEquals(ahead.items.sortedBy { it.distanceKm }, ahead.items)
        assertEquals("ongeval", ahead.items.filterIsInstance<SlowStretch>().first { it.level == nl.vrijbaan.api.SpeedLevel.JAM }.causeLabel)
        assertEquals(listOf("pechgeval"), ahead.incidents.map { it.label })
        assertEquals(listOf(6.4), ahead.bridges.map { it.distanceKm })
        assertEquals(listOf("rijbaan dicht"), ahead.planned.map { it.label })
        assertTrue(ahead.timeline.any { it is nl.vrijbaan.api.PlannedAhead })
        assertTrue(ahead.timeline.any { it is nl.vrijbaan.api.BridgeAhead })
        assertTrue(ahead.timeline.any { it is nl.vrijbaan.api.IncidentAhead })
        assertEquals(15.2, ahead.delayMinutes, 0.001)
        assertEquals(13.4, ahead.items.filterIsInstance<SlowStretch>().first { it.level == nl.vrijbaan.api.SpeedLevel.JAM }.delayMinutes, 0.001)
        assertEquals(100, ahead.legalSpeedKmh)
        assertEquals("6-19 u 100, anders 130", ahead.legalSpeedNote)
        assertEquals(listOf(1, 2, 3), ahead.laneSpeedsHere.map { it.lane })
        val jam = ahead.items.filterIsInstance<SlowStretch>().first { it.lanes.isNotEmpty() }
        assertEquals(4.0, jam.lanes.last().averageSpeedKmh, 0.0)
    }

    @Test
    fun offRoad() {
        val response = VrijbaanApi.json.decodeFromString<AheadResponse>(
            """{"updated_at":1795975397.9,"status":"off_road","tracker":null}""",
        )
        assertNull(response.roadAhead())
        assertEquals("off_road", response.status)
    }

    @Test
    fun matrixSpeedsInSection() {
        val json = """{"name":"A2","distance_km":0,"until_distance_km":2,"length_km":3,"is_here":true,"""
        val section = VrijbaanApi.json.decodeFromString<SectionControl>(json + "\"matrix_speeds_kmh\":[70,90]}")
        assertEquals(listOf(70, 90), section.matrixSpeedsKmh)
        // Een oudere server stuurt het veld niet.
        assertTrue(VrijbaanApi.json.decodeFromString<SectionControl>(json.dropLast(1) + "}").matrixSpeedsKmh.isEmpty())
    }

    /** Een nieuwere server mag velden en bordwaarden toevoegen zonder dat de app breekt. */
    @Test
    fun unknownValues() {
        val response = VrijbaanApi.json.decodeFromString<AheadResponse>(
            """
            {"status":"on_road","new_field":1,"position":{"road":"A2","carriageway":"L","km":50.0},
             "direction_known":true,
             "items":[{"type":"gantry","distance_km":1.0,"until_distance_km":1.0,"km":49.0,
                       "lanes":[{"lane":1,"aspect":"flashing_amber","speed_limit_kmh":null}]}]}
            """.trimIndent(),
        )
        val gantry = response.roadAhead()!!.items.single() as GantryAhead
        assertEquals(SignalAspect.UNKNOWN, gantry.lanes.single().aspect)
    }

    @Test
    fun overview() {
        assertTrue(Fixtures.overview.jams.isNotEmpty())
        assertTrue(Fixtures.overview.closures.isNotEmpty())
        assertTrue(Fixtures.health.ready)
    }

    @Test
    fun dayTimeSaysTheDayOnlyWhenItIsNotToday() {
        val zone = java.time.ZoneId.of("Europe/Amsterdam")
        // Zaterdag 12 december 2026, 09:00.
        val now = java.time.ZonedDateTime.of(2026, 12, 12, 9, 0, 0, 0, zone)
        fun at(day: Int, hour: Int) =
            java.time.ZonedDateTime.of(2026, 12, day, hour, 0, 0, 0, zone).toEpochSecond().toDouble()
        assertEquals("21:00", nl.vrijbaan.ui.dayTime(at(12, 21), now))
        assertEquals("zo 05:00", nl.vrijbaan.ui.dayTime(at(13, 5), now))
        assertEquals("18 jan 12:00", nl.vrijbaan.ui.dayTime(java.time.ZonedDateTime.of(2027, 1, 18, 12, 0, 0, 0, zone).toEpochSecond().toDouble(), now))
    }

    @Test
    fun feedbackSendsOnlyWhatIsKnown() {
        val text = VrijbaanApi.json.encodeToString(
            FeedbackRequest.serializer(),
            FeedbackRequest(client = "android", category = "mark", lat = 52.1, lon = 5.1, speedKmh = 88.0),
        )
        assertEquals("""{"client":"android","category":"mark","lat":52.1,"lon":5.1,"speed_kmh":88.0}""", text)
    }
}
