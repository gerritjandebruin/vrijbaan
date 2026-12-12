package nl.vrijbaan.driving

import java.util.Locale
import kotlin.math.roundToInt
import nl.vrijbaan.api.BridgeAhead
import nl.vrijbaan.api.GantryAhead
import nl.vrijbaan.api.IncidentAhead
import nl.vrijbaan.api.RoadAhead
import nl.vrijbaan.api.SectionControl
import nl.vrijbaan.api.SignalAspect
import nl.vrijbaan.api.SlowStretch
import nl.vrijbaan.api.SpeedLevel

/** Een waarschuwing die de app hardop zegt en als melding toont. */
data class Alert(val id: String, val title: String, val spoken: String)

/**
 * Beslist wanneer de app waarschuwt: bij het naderen van een file of een afgesloten rijstrook,
 * eens per plek. Dezelfde regel als de webapp (rood in de tijdlijn, binnen [radiusKm]), maar met een
 * ruimere straal omdat je in de app niet op het scherm kijkt.
 *
 * Een plek wordt herkend aan weg, rijbaan en kilometrering (afgerond op 500 m), zodat een file die
 * een stukje opschuift niet opnieuw meldt. Verdwijnt een plek uit beeld (gepasseerd, of de file is
 * opgelost), dan mag hij later opnieuw.
 */
class AheadAlerts(private val radiusKm: Double = 2.0, private val wrongWayRadiusKm: Double = 10.0) {

    private val alerted = mutableSetOf<String>()

    fun reset() = alerted.clear()

    fun check(ahead: RoadAhead): Alert? {
        if (!ahead.directionKnown) return null
        val road = ahead.position.road
        val side = ahead.position.carriageway.name
        val candidates = ahead.timeline.mapNotNull { item ->
            val id = when (item) {
                // Langzaam maar niet als file: alleen als één kant vaststaat (afritfile), dan "lanes".
                is SlowStretch -> when {
                    item.level == SpeedLevel.JAM -> "jam"
                    LaneAdvice.of(item.lanes) != null -> "lanes"
                    else -> null
                }
                is GantryAhead -> if (item.hasClosure) "closure" else null
                is IncidentAhead -> if (item.isWrongWay) "wrongway" else if (item.isHazard) "incident" else null
                is BridgeAhead -> if (item.isOpen) "bridge" else null
                // Een afsluiting die nu geldt, staat al als rood kruis op de portalen.
                is nl.vrijbaan.api.PlannedAhead -> null
            } ?: return@mapNotNull null
            // Een spookrijder rijdt: zijn kilometer verschuift elke melding. Eén keer per weg en rijbaan.
            val key = if (id == "wrongway") "$id-$road-$side" else "$id-$road-$side-${(item.km * 2).roundToInt()}"
            key to item
        }.sortedByDescending { (key, _) -> key.startsWith("wrongway") }
        // De file waar je nu in staat; één keer per file zeggen hoe lang hij nog duurt.
        val inJam = ahead.items.filterIsInstance<SlowStretch>().firstOrNull {
            it.level == SpeedLevel.JAM && (it.isHere || it.distanceKm < 0.05) && it.untilDistanceKm >= IN_JAM_MIN_KM
        }
        val inJamKey = inJam?.let { "injam-$road-$side" }
        alerted.retainAll(
            candidates.map { it.first }.toSet() + sectionKeys(ahead.sectionControls) + itemless + listOfNotNull(inJamKey),
        )

        candidates.firstOrNull { (key, item) ->
            // Een spookrijder komt op je af: 2 km is bij elkaar opgeteld een halve minuut, dus veel eerder.
            val radius = if (key.startsWith("wrongway")) wrongWayRadiusKm else radiusKm
            key !in alerted && item.distanceKm in 0.05..radius
        }
            ?.let { (key, item) ->
                alerted += key
                return describe(key, item)
            }
        if (inJam != null && inJamKey != null && inJamKey !in alerted) {
            alerted += inJamKey
            return inJamAlert(inJamKey, inJam, ahead)
        }
        return checkSections(ahead.sectionControls)
    }

    /** Sleutels die niet uit de lijst vóór je komen, zodat [check] ze niet wist. */
    private val itemless = mutableSetOf<String>()

    private fun sectionKeys(sections: List<SectionControl>) = sections.map { "section-${it.osmId}" }.toSet()

    /**
     * Een trajectcontrole meldt hij eens: kort voor het begin, of bij het inrijden als hij hem pas dan
     * ziet (een N-weg zonder meetlussen, waar alleen "erin" bekend is). Zit je al verder in het traject
     * als de app hem voor het eerst ziet (net opgestart), dan niet: dat is geen nieuws.
     */
    fun checkSections(sections: List<SectionControl>): Alert? {
        val keys = sectionKeys(sections)
        itemless.retainAll(keys)
        alerted.removeAll { it.startsWith("section-") && it !in keys }
        val (key, section) = sections.map { "section-${it.osmId}" to it }.firstOrNull { (key, section) ->
            key !in alerted && if (section.isHere) {
                section.untilDistanceKm >= section.lengthKm - 0.5
            } else {
                section.distanceKm <= 1.0 && sections.none { it.isHere }
            }
        } ?: run {
            sections.filter { it.isHere }.forEach { alerted += "section-${it.osmId}"; itemless += "section-${it.osmId}" }
            return null
        }
        alerted += key
        itemless += key
        val limit = section.maxSpeedKmh?.let { ", maximaal $it" } ?: ""
        val total = distanceSpoken(section.lengthKm)
        return if (section.isHere) {
            Alert(key, "Trajectcontrole, ${distanceText(section.lengthKm)}", "Trajectcontrole van $total$limit.")
        } else {
            Alert(
                key,
                "Trajectcontrole over ${distanceText(section.distanceKm)}",
                "Over ${distanceSpoken(section.distanceKm)} begint een trajectcontrole van $total$limit.",
            )
        }
    }

    /** "Nog 2,3 kilometer file, ongeveer 9 minuten. Daarna rijdt het door." */
    private fun inJamAlert(key: String, jam: SlowStretch, ahead: RoadAhead): Alert {
        val remaining = jam.untilDistanceKm - jam.distanceKm.coerceAtLeast(0.0)
        val minutes = (remaining / jam.averageSpeedKmh.coerceAtLeast(5.0) * 60).roundToInt()
        val slowAfter = ahead.items.filterIsInstance<SlowStretch>().any {
            it !== jam && it.distanceKm >= jam.untilDistanceKm && it.distanceKm - jam.untilDistanceKm < 0.5
        }
        val after = if (slowAfter) "Daarna langzaam verkeer." else "Daarna rijdt het door."
        val time = if (minutes >= 1) ", ongeveer $minutes ${if (minutes == 1) "minuut" else "minuten"}" else ""
        return Alert(
            id = key,
            title = "Nog ${distanceText(remaining)} file" + (if (minutes >= 1) " · ±$minutes min" else ""),
            spoken = "Nog ${distanceSpoken(remaining)} file$time. $after",
        )
    }

    private fun describe(key: String, item: Any): Alert = when (item) {
        is SlowStretch -> {
            val lanes = LaneAdvice.of(item.lanes)
            if (item.level != SpeedLevel.JAM && lanes != null) {
                Alert(
                    id = key,
                    title = "${lanes.title} over ${distanceText(item.distanceKm)}",
                    spoken = "Over ${distanceSpoken(item.distanceKm)} ${lanes.spokenAfter}.",
                )
            } else {
                Alert(
                    id = key,
                    title = "File over ${distanceText(item.distanceKm)}" + (item.causeLabel?.let { " · $it" } ?: ""),
                    spoken = "File over ${distanceSpoken(item.distanceKm)}, ${item.averageSpeedKmh.roundToInt()} kilometer per uur" +
                        (item.causeLabel?.let { ", $it" } ?: "") + delaySpoken(item.delayMinutes) + "." +
                        (lanes?.let { " ${it.spoken}" } ?: ""),
                )
            }
        }
        is BridgeAhead -> Alert(
            id = key,
            title = "Brug open over ${distanceText(item.distanceKm)}",
            spoken = "Over ${distanceSpoken(item.distanceKm)} staat een brug open.",
        )
        is IncidentAhead -> if (item.isWrongWay) Alert(
            id = key,
            title = "Spookrijder over ${distanceText(item.distanceKm)}",
            spoken = "Let op, spookrijder gemeld over ${distanceSpoken(item.distanceKm)}. Rijd rechts en haal niet in.",
        ) else Alert(
            id = key,
            title = "${item.label.replaceFirstChar(Char::uppercase)} over ${distanceText(item.distanceKm)}",
            spoken = "Over ${distanceSpoken(item.distanceKm)}: ${item.label}.",
        )
        is GantryAhead -> {
            val closed = item.lanes.filter { it.aspect == SignalAspect.RED_CROSS }.mapNotNull { it.lane }
            val lanes = when (closed.size) {
                0 -> "Rijstrook afgesloten"
                1 -> "Strook ${closed.single()} dicht"
                else -> "Stroken ${closed.dropLast(1).joinToString(", ")} en ${closed.last()} dicht"
            }
            val cause = item.causeLabel
            Alert(
                id = key,
                title = "$lanes over ${distanceText(item.distanceKm)}" + (cause?.let { " · $it" } ?: ""),
                spoken = "Over ${distanceSpoken(item.distanceKm)}: ${lanes.lowercase(DUTCH)}" + (cause?.let { ", $it" } ?: "") + ".",
            )
        }
        else -> error("onbekend item")
    }

    /** ", 6 minuten vertraging" vanaf 2 minuten; korter is het niet waard om te zeggen. */
    private fun delaySpoken(minutes: Double): String =
        minutes.roundToInt().takeIf { it >= 2 }?.let { ", $it minuten vertraging" } ?: ""

    private fun distanceText(km: Double): String =
        if (km < 1.0) "${((km * 1000) / 100).roundToInt() * 100} m" else String.format(DUTCH, "%.1f km", km)

    private fun distanceSpoken(km: Double): String = when {
        km < 1.0 -> "${((km * 1000) / 100).roundToInt() * 100} meter"
        km < 1.25 -> "1 kilometer"
        else -> String.format(DUTCH, "%.1f kilometer", km)
    }

    private companion object {
        /** Korter dan dit nog te gaan: dan is het nieuws dat de file oplost er al. */
        const val IN_JAM_MIN_KM = 0.5
        val DUTCH: Locale = Locale.forLanguageTag("nl-NL")
    }
}
