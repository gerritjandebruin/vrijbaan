package nl.vrijbaan.car

import kotlin.math.roundToInt
import nl.vrijbaan.api.BridgeAhead
import nl.vrijbaan.api.GantryAhead
import nl.vrijbaan.api.IncidentAhead
import nl.vrijbaan.api.LaneSign
import nl.vrijbaan.api.PlannedAhead
import nl.vrijbaan.api.SignalAspect
import nl.vrijbaan.api.SlowStretch
import nl.vrijbaan.api.SpeedLevel
import nl.vrijbaan.api.delayText
import nl.vrijbaan.driving.DrivingState
import nl.vrijbaan.driving.LocationStatus
import nl.vrijbaan.ui.clockTime
import nl.vrijbaan.ui.dayTime
import nl.vrijbaan.ui.formatDistance
import nl.vrijbaan.ui.nl

/** Kleur van het eerste woord van een regel op het autoscherm. */
enum class Tone { JAM, SLOW, FREE, NONE }

/**
 * Eén regel op het autoscherm, los van de Car App Library zodat hij zonder auto te testen is.
 *
 * De kop van een rij is altijd de afstand ([distanceKm], door de auto zelf als "4,1 km" getekend) of
 * leeg. Android Auto telt een nieuw scherm als een extra stap, en na een paar stappen sluit hij de app;
 * alleen als het aantal rijen en de kop van elke rij gelijk blijven, telt hij het als verversen. Daarom
 * staat alles wat verandert in de tekst eronder of in de afstand (die als span niet meetelt).
 */
data class CarRow(
    val distanceKm: Double?,
    val tone: Tone = Tone.NONE,
    /** Eerste woord(en), in [tone]: "File", "Strook dicht". */
    val lead: String = "",
    /** Rest van de eerste regel: " · 31 km/u · 2,5 km". */
    val rest: String = "",
    val detail: String? = null,
    /** Matrixborden, als pictogrammen op de tweede regel. */
    val lanes: List<LaneSign> = emptyList(),
) {
    val text: String get() = lead + rest

    companion object {
        /** Lege rij om het aantal rijen gelijk te houden. */
        val EMPTY = CarRow(distanceKm = null)
    }
}

/** De vaste bovenste rij ("Hier") en precies [slots] rijen daaronder. */
data class CarScreenModel(val here: List<String>, val rows: List<CarRow>)

/** Uitleg als de dienst niet meerijdt; null als dat niet aan Vrijbaan ligt. */
enum class NotRiding { NO_PERMISSION, START_REFUSED }

fun carScreenModel(state: DrivingState, slots: Int, notRiding: NotRiding? = null): CarScreenModel {
    val status = state.status
    val here = when (status) {
        LocationStatus.Disabled -> when (notRiding) {
            NotRiding.NO_PERMISSION -> listOf("Geen locatietoestemming", "Open Vrijbaan op je telefoon en sta locatie toe")
            else -> listOf("Rijdt niet mee", "Open Vrijbaan op je telefoon om mee te rijden")
        }
        LocationStatus.Searching -> listOf("Positie bepalen…")
        LocationStatus.AwaitingData -> listOf("Server laadt de verkeersgegevens…")
        is LocationStatus.OffRoad -> status.sections.firstOrNull()
            ?.let { listOf(it.name, if (it.isHere) "Trajectcontrole, nog ${formatDistance(it.untilDistanceKm)}" else "Trajectcontrole over ${formatDistance(it.distanceKm)}") }
            ?: listOf("Geen snelweg in de buurt")
        is LocationStatus.OnRoad -> {
            val ahead = status.ahead
            val road = ahead.position.road
            val title = ahead.place.towards?.let { "$road → $it" } ?: road
            val section = state.section
            val second = when {
                !ahead.directionKnown -> "Rijrichting bepalen…"
                section != null && section.positionLost -> "Trajectcontrole: GPS kwijt"
                section != null -> buildString {
                    append("Trajectcontrole: gem. ")
                    append(section.averageKmh?.roundToInt()?.toString() ?: "–")
                    section.allowedKmh?.let { append(" · mag ${it.roundToInt()}") }
                    section.limitKmh?.let { append(" · max $it") }
                }
                else -> listOfNotNull(
                    ahead.speedHereKmh?.let { "${it.roundToInt()} km/u gemeten" },
                    ahead.signHereKmh?.let { "bord $it" } ?: ahead.legalSpeedKmh?.let { "max $it" },
                    delayText(ahead.delayMinutes)?.let { "$it vertraging" },
                ).joinToString(" · ").ifEmpty { nl("km %.1f", ahead.position.km) }
            }
            listOf(title, second)
        }
    }.let { lines -> state.error?.let { lines.take(1) + "Geen verbinding, oudere gegevens" } ?: lines }

    val items = (status as? LocationStatus.OnRoad)?.ahead?.takeIf { it.directionKnown }
    val rows = mutableListOf<CarRow>()
    if (items != null) {
        items.timeline.take(slots).mapTo(rows, ::carRow)
        if (rows.size < slots) {
            rows += CarRow(items.lookaheadKm, Tone.FREE, "Verder vrij", " tot ${items.lookaheadKm.roundToInt()} km")
        }
    }
    while (rows.size < slots) rows += CarRow.EMPTY
    return CarScreenModel(here, rows.take(slots))
}

private fun carRow(item: nl.vrijbaan.api.AheadItem): CarRow = when (item) {
    is SlowStretch -> {
        val jam = item.level == SpeedLevel.JAM
        val inIt = item.isHere || item.distanceKm < 0.05
        val rest = buildString {
            append(" · ${item.averageSpeedKmh.roundToInt()} km/u")
            if (inIt) append(" · nog ${formatDistance(item.untilDistanceKm)}") else append(" · ${formatDistance(item.lengthKm)}")
            delayText(item.delayMinutes)?.let { append(" · $it") }
        }
        val lanes = item.lanes.joinToString("  ") { it.averageSpeedKmh.roundToInt().toString() }
        CarRow(
            distanceKm = if (inIt) 0.0 else item.distanceKm,
            tone = if (jam) Tone.JAM else Tone.SLOW,
            lead = if (jam) "File" else "Langzaam",
            rest = rest,
            detail = listOfNotNull(item.causeLabel?.replaceFirstChar(Char::uppercase), lanes.takeIf { item.lanes.size > 1 }?.let { "stroken $it" })
                .joinToString(" · ").ifEmpty { null },
        )
    }
    is GantryAhead -> {
        val speed = item.speedLimitKmh ?: item.lanes.firstNotNullOfOrNull { lane -> lane.speedLimitKmh.takeIf { lane.aspect == SignalAspect.SPEED_LIMIT } }
        val (tone, lead) = when {
            item.hasClosure -> Tone.JAM to "Strook dicht"
            speed != null -> Tone.SLOW to "Matrixbord $speed"
            item.lanes.all { it.aspect == SignalAspect.END_OF_RESTRICTIONS || it.aspect == SignalAspect.BLANK } -> Tone.FREE to "Einde beperkingen"
            else -> Tone.NONE to "Matrixborden"
        }
        val rest = listOfNotNull(
            item.causeLabel,
            if (item.gantryCount > 1) "t/m ${formatDistance(item.untilDistanceKm)}" else null,
        ).joinToString(" · ").let { if (it.isEmpty()) "" else " · $it" }
        CarRow(item.distanceKm, tone, lead, rest, lanes = item.lanes)
    }
    is IncidentAhead -> CarRow(
        item.distanceKm,
        if (item.isHazard) Tone.SLOW else Tone.NONE,
        item.label.replaceFirstChar(Char::uppercase),
    )
    is BridgeAhead -> CarRow(
        item.distanceKm,
        if (item.isOpen) Tone.JAM else Tone.SLOW,
        if (item.isOpen) "Brug open" else "Brug gaat open",
        if (item.isOpen) " tot ${clockTime(item.closesAt)}" else " ${clockTime(item.opensAt)}–${clockTime(item.closesAt)}",
        item.near?.label,
    )
    is PlannedAhead -> {
        val what = item.label.replaceFirstChar(Char::uppercase)
        val start = item.start
        val end = item.end
        val rest = when {
            item.active && end != null -> " tot ${dayTime(end)}"
            !item.active && start != null && end != null -> " ${dayTime(start)}–${dayTime(end)}"
            !item.active && start != null -> " vanaf ${dayTime(start)}"
            else -> ""
        }
        CarRow(item.distanceKm, if (item.active) Tone.JAM else Tone.SLOW, what, rest, "Gepland, ${formatDistance(item.untilDistanceKm - item.distanceKm)}")
    }
}
