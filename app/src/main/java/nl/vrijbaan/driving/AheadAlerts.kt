package nl.vrijbaan.driving

import java.util.Locale
import kotlin.math.roundToInt
import nl.vrijbaan.api.GantryAhead
import nl.vrijbaan.api.RoadAhead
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
class AheadAlerts(private val radiusKm: Double = 2.0) {

    private val alerted = mutableSetOf<String>()

    fun reset() = alerted.clear()

    fun check(ahead: RoadAhead): Alert? {
        if (!ahead.directionKnown) return null
        val road = ahead.position.road
        val side = ahead.position.carriageway.name
        val candidates = ahead.items.mapNotNull { item ->
            val id = when (item) {
                is SlowStretch -> if (item.level == SpeedLevel.JAM) "jam" else null
                is GantryAhead -> if (item.hasClosure) "closure" else null
            } ?: return@mapNotNull null
            val key = "$id-$road-$side-${(item.km * 2).roundToInt()}"
            key to item
        }
        val sections = ahead.sectionControls.map { "section-$road-$side-${it.name}" to it }
        alerted.retainAll((candidates.map { it.first } + sections.map { it.first }).toSet())

        candidates.firstOrNull { (key, item) -> key !in alerted && item.distanceKm in 0.05..radiusKm }
            ?.let { (key, item) ->
                alerted += key
                return describe(key, item)
            }
        // Een trajectcontrole meldt hij eens, kort voor het begin. Zit je er al in als de app hem voor het
        // eerst ziet (net opgestart), dan niet meer: dat is geen nieuws.
        sections.firstOrNull { (key, section) -> key !in alerted && !section.isHere && section.distanceKm <= 1.0 }
            ?.let { (key, section) ->
                alerted += key
                return Alert(
                    id = key,
                    title = "Trajectcontrole over ${distanceText(section.distanceKm)}",
                    spoken = "Over ${distanceSpoken(section.distanceKm)} begint een trajectcontrole van ${distanceSpoken(section.lengthKm)}.",
                )
            }
        sections.filter { it.second.isHere }.forEach { alerted += it.first }
        return null
    }

    private fun describe(key: String, item: Any): Alert = when (item) {
        is SlowStretch -> Alert(
            id = key,
            title = "File over ${distanceText(item.distanceKm)}",
            spoken = "File over ${distanceSpoken(item.distanceKm)}, ${item.averageSpeedKmh.roundToInt()} kilometer per uur.",
        )
        is GantryAhead -> {
            val closed = item.lanes.filter { it.aspect == SignalAspect.RED_CROSS }.mapNotNull { it.lane }
            val lanes = when (closed.size) {
                0 -> "Rijstrook afgesloten"
                1 -> "Strook ${closed.single()} dicht"
                else -> "Stroken ${closed.dropLast(1).joinToString(", ")} en ${closed.last()} dicht"
            }
            Alert(
                id = key,
                title = "$lanes over ${distanceText(item.distanceKm)}",
                spoken = "Over ${distanceSpoken(item.distanceKm)}: ${lanes.lowercase(DUTCH)}.",
            )
        }
        else -> error("onbekend item")
    }

    private fun distanceText(km: Double): String =
        if (km < 1.0) "${((km * 1000) / 100).roundToInt() * 100} m" else String.format(DUTCH, "%.1f km", km)

    private fun distanceSpoken(km: Double): String = when {
        km < 1.0 -> "${((km * 1000) / 100).roundToInt() * 100} meter"
        km < 1.25 -> "1 kilometer"
        else -> String.format(DUTCH, "%.1f kilometer", km)
    }

    private companion object {
        val DUTCH: Locale = Locale.forLanguageTag("nl-NL")
    }
}
