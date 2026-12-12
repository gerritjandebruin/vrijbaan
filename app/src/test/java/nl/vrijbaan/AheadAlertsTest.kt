package nl.vrijbaan

import nl.vrijbaan.api.Carriageway
import nl.vrijbaan.api.GantryAhead
import nl.vrijbaan.api.IncidentAhead
import nl.vrijbaan.api.LaneSign
import nl.vrijbaan.api.PlaceHere
import nl.vrijbaan.api.RoadAhead
import nl.vrijbaan.api.RoadPosition
import nl.vrijbaan.api.SignalAspect
import nl.vrijbaan.api.SlowStretch
import nl.vrijbaan.api.SpeedLevel
import nl.vrijbaan.driving.AheadAlerts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AheadAlertsTest {

    private fun ahead(
        km: Double,
        vararg items: nl.vrijbaan.api.AheadItem,
        incidents: List<IncidentAhead> = emptyList(),
        bridges: List<nl.vrijbaan.api.BridgeAhead> = emptyList(),
    ) = RoadAhead(
        position = RoadPosition("A2", Carriageway.RIGHT, km),
        place = PlaceHere(),
        directionKnown = true,
        speedHereKmh = 100.0,
        signHereKmh = null,
        lookaheadKm = 20.0,
        profile = emptyList(),
        items = items.toList(),
        incidents = incidents,
        bridges = bridges,
    )

    private fun jam(at: Double, from: Double) =
        SlowStretch(distanceKm = at - from, untilDistanceKm = at - from + 2, km = at, level = SpeedLevel.JAM, averageSpeedKmh = 23.4, minSpeedKmh = 12.0)

    @Test
    fun warnsOncePerJam() {
        val alerts = AheadAlerts()
        assertNull("te ver weg", alerts.check(ahead(50.0, jam(55.0, 50.0))))
        val alert = checkNotNull(alerts.check(ahead(53.5, jam(55.0, 53.5))))
        assertEquals("File over 1,5 km", alert.title)
        assertEquals("File over 1,5 kilometer, 23 kilometer per uur.", alert.spoken)
        // Dichterbij, en de filekop is iets opgeschoven: geen tweede melding.
        assertNull(alerts.check(ahead(54.5, jam(55.1, 54.5))))
    }

    @Test
    fun jamNamesItsCause() {
        val alert = AheadAlerts().check(ahead(53.5, jam(55.0, 53.5).copy(causeLabel = "ongeval")))!!
        assertEquals("File over 1,5 km · ongeval", alert.title)
        assertEquals("File over 1,5 kilometer, 23 kilometer per uur, ongeval.", alert.spoken)
    }

    @Test
    fun accidentWithoutJamWarnsBreakdownDoesNot() {
        val accident = IncidentAhead(1.5, 1.5, 51.5, kind = "accident", label = "ongeval")
        val breakdown = IncidentAhead(0.8, 0.8, 50.8, kind = "breakdown", label = "pechgeval")
        val alerts = AheadAlerts()
        val alert = alerts.check(ahead(50.0, incidents = listOf(breakdown, accident)))!!
        assertEquals("Ongeval over 1,5 km", alert.title)
        assertEquals("Over 1,5 kilometer: ongeval.", alert.spoken)
        assertNull(alerts.check(ahead(50.1, incidents = listOf(breakdown, accident))))
    }

    @Test
    fun wrongWayDriverWarnsEarlyFirstAndOnlyOnce() {
        val jam = jam(51.0, 50.0)
        val wrongWay = IncidentAhead(7.0, 7.0, 57.0, kind = "wrong_way", label = "spookrijder")
        val alerts = AheadAlerts()
        val alert = alerts.check(ahead(50.0, jam, incidents = listOf(wrongWay)))!!
        assertEquals("Spookrijder over 7,0 km", alert.title)
        assertTrue(alert.spoken.startsWith("Let op, spookrijder gemeld over 7,0 kilometer."))
        // Hij komt dichterbij (andere kilometer): geen tweede melding; de file volgt nu wel.
        val nearer = wrongWay.copy(distanceKm = 4.0, untilDistanceKm = 4.0, km = 54.0)
        assertEquals("File over 1,0 km", alerts.check(ahead(50.0, jam, incidents = listOf(nearer)))!!.title)
        assertNull(AheadAlerts().check(ahead(50.0, incidents = listOf(wrongWay.copy(distanceKm = 12.0)))))
    }

    private fun lanes(vararg speeds: Double) = speeds.mapIndexed { i, v -> nl.vrijbaan.api.LaneSpeed(i + 1, v) }

    @Test
    fun laneAdviceOnlyWhenOneSideIsStuck() {
        assertEquals(nl.vrijbaan.driving.LaneAdvice(right = true, 1), nl.vrijbaan.driving.LaneAdvice.of(lanes(100.0, 95.0, 20.0)))
        assertEquals(nl.vrijbaan.driving.LaneAdvice(right = true, 2), nl.vrijbaan.driving.LaneAdvice.of(lanes(90.0, 30.0, 20.0)))
        assertEquals(nl.vrijbaan.driving.LaneAdvice(right = false, 1), nl.vrijbaan.driving.LaneAdvice.of(lanes(25.0, 80.0)))
        // Alles vast, alles vrij, of vast in het midden: geen advies.
        assertNull(nl.vrijbaan.driving.LaneAdvice.of(lanes(20.0, 25.0, 30.0)))
        assertNull(nl.vrijbaan.driving.LaneAdvice.of(lanes(100.0, 90.0, 80.0)))
        assertNull(nl.vrijbaan.driving.LaneAdvice.of(lanes(100.0, 20.0, 100.0)))
        // De andere kant rijdt ook niet echt door.
        assertNull(nl.vrijbaan.driving.LaneAdvice.of(lanes(55.0, 20.0)))
        assertEquals("Rechterstroken vast", nl.vrijbaan.driving.LaneAdvice(right = true, 2).title)
    }

    @Test
    fun exitJamWarnsEvenWhenTheStretchIsOnlySlow() {
        val slow = SlowStretch(
            distanceKm = 1.5, untilDistanceKm = 2.5, km = 51.5, level = SpeedLevel.SLOW,
            averageSpeedKmh = 72.0, minSpeedKmh = 20.0, lanes = lanes(105.0, 95.0, 18.0),
        )
        val alert = AheadAlerts().check(ahead(50.0, slow))!!
        assertEquals("Rechterstrook vast over 1,5 km", alert.title)
        assertEquals("Over 1,5 kilometer staat de rechterstrook vast, links rijdt door.", alert.spoken)
        // Gewoon langzaam over alle stroken: geen melding.
        assertNull(AheadAlerts().check(ahead(50.0, slow.copy(lanes = lanes(75.0, 70.0, 70.0)))))
        // Een file met één kant vrij: de file, met het strookadvies erachter.
        val jam = jam(51.5, 50.0).copy(lanes = lanes(70.0, 15.0, 10.0))
        assertTrue(AheadAlerts().check(ahead(50.0, jam))!!.spoken.endsWith(" De rechterstroken staan vast, links rijdt door."))
    }

    @Test
    fun inAJamSaysOnceHowLongItLasts() {
        val alerts = AheadAlerts()
        val inJam = SlowStretch(
            distanceKm = 0.0, untilDistanceKm = 2.3, km = 52.3, level = SpeedLevel.JAM, isHere = true,
            averageSpeedKmh = 15.0, minSpeedKmh = 8.0,
        )
        val alert = alerts.check(ahead(50.0, inJam))!!
        assertEquals("Nog 2,3 km file · ±9 min", alert.title)
        assertEquals("Nog 2,3 kilometer file, ongeveer 9 minuten. Daarna rijdt het door.", alert.spoken)
        // Een stuk verder in dezelfde file: niet nog eens.
        assertNull(alerts.check(ahead(50.5, inJam.copy(untilDistanceKm = 1.8))))
        // Er net uit, en later in een nieuwe file: dan wel.
        assertNull(alerts.check(ahead(52.5)))
        val slowAfter = SlowStretch(2.5, 4.0, 54.5, SpeedLevel.SLOW, averageSpeedKmh = 65.0, minSpeedKmh = 50.0)
        assertTrue(alerts.check(ahead(60.0, inJam, slowAfter))!!.spoken.endsWith("Daarna langzaam verkeer."))
    }

    @Test
    fun openBridgeWarnsClosedOneDoesNot() {
        val closed = nl.vrijbaan.api.BridgeAhead(1.5, 1.5, 51.5, isOpen = false)
        assertNull(AheadAlerts().check(ahead(50.0, bridges = listOf(closed))))
        val alert = AheadAlerts().check(ahead(50.0, bridges = listOf(closed.copy(isOpen = true))))!!
        assertEquals("Brug open over 1,5 km", alert.title)
        assertEquals("Over 1,5 kilometer staat een brug open.", alert.spoken)
    }

    @Test
    fun jamSaysTheDelayFromTwoMinutes() {
        val alerts = AheadAlerts()
        val alert = alerts.check(ahead(53.5, jam(55.0, 53.5).copy(delayMinutes = 6.4)))!!
        assertEquals("File over 1,5 kilometer, 23 kilometer per uur, 6 minuten vertraging.", alert.spoken)
        assertEquals("+6 min", nl.vrijbaan.api.delayText(6.4))
        assertNull(nl.vrijbaan.api.delayText(0.4))
    }

    @Test
    fun slowTrafficIsNoAlert() {
        val slow = SlowStretch(1.0, 2.0, 51.0, SpeedLevel.SLOW, false, 60.0, 55.0)
        assertNull(AheadAlerts().check(ahead(50.0, slow)))
    }

    @Test
    fun closedLanes() {
        val gantry = GantryAhead(
            distanceKm = 0.8, untilDistanceKm = 0.8, km = 50.8, hasClosure = true,
            lanes = listOf(LaneSign(1, SignalAspect.RED_CROSS), LaneSign(2, SignalAspect.RED_CROSS), LaneSign(3, SignalAspect.SPEED_LIMIT, 70)),
        )
        val alert = AheadAlerts().check(ahead(50.0, gantry))!!
        assertEquals("Stroken 1 en 2 dicht over 800 m", alert.title)
        assertEquals("Over 800 meter: stroken 1 en 2 dicht.", alert.spoken)
    }

    @Test
    fun sectionControlOnceBeforeItStarts() {
        val alerts = AheadAlerts()
        fun at(distance: Double, here: Boolean = false) = ahead(50.0).copy(
            sectionControls = listOf(nl.vrijbaan.api.SectionControl("A2 Holendrecht - Maarssen", distance, distance + 20.8, 20.8, here)),
        )
        assertNull(alerts.check(at(3.0)))
        val alert = checkNotNull(alerts.check(at(0.8)))
        assertEquals("Trajectcontrole over 800 m", alert.title)
        assertEquals("Over 800 meter begint een trajectcontrole van 20,8 kilometer.", alert.spoken)
        assertNull(alerts.check(at(0.0, here = true)))
    }

    @Test
    fun noSectionAlertWhenAlreadyInside() {
        val alerts = AheadAlerts()
        val inside = ahead(50.0).copy(
            sectionControls = listOf(nl.vrijbaan.api.SectionControl("A10", 0.0, 4.0, 9.3, true)),
        )
        assertNull(alerts.check(inside))
    }

    /** Op een N-weg zonder meetlussen ziet de app een traject pas als je erin rijdt. */
    @Test
    fun sectionControlWhenEnteringOffRoad() {
        val alerts = AheadAlerts()
        val entering = listOf(nl.vrijbaan.api.SectionControl("Trajectcontrole N381 rechts", 0.0, 9.2, 9.3, isHere = true, maxSpeedKmh = 100, osmId = 20035910))
        val alert = checkNotNull(alerts.checkSections(entering))
        assertEquals("Trajectcontrole van 9,3 kilometer, maximaal 100.", alert.spoken)
        assertNull(alerts.checkSections(entering.map { it.copy(untilDistanceKm = 8.0) }))
    }

    @Test
    fun warnsAgainAfterItCleared() {
        val alerts = AheadAlerts()
        assertNotNull(alerts.check(ahead(53.5, jam(55.0, 53.5))))
        assertNull(alerts.check(ahead(53.6)))
        assertNotNull(alerts.check(ahead(53.7, jam(55.0, 53.7))))
    }
}
