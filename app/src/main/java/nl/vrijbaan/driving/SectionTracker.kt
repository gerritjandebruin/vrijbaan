package nl.vrijbaan.driving

import nl.vrijbaan.api.SectionControl

/**
 * Hoe je ervoor staat in de sectie van een trajectcontrole waar je in rijdt. Het OM middelt per sectie,
 * dus alles hier gaat over de huidige sectie, niet over het hele traject.
 *
 * @param fromStart Of de meting bij het begin van de sectie begon. Zo niet (app later gestart, of de
 *   positie pas halverwege herkend), dan gaat het gemiddelde over het stuk sinds de eerste meting.
 * @param averageKmh Gemiddelde snelheid over het gemeten stuk; null zolang dat te kort is.
 * @param allowedKmh Hoe hard je gemiddeld nog mag tot het eind van de sectie zonder dat het gemiddelde
 *   boven [limitKmh] komt; nooit meer dan [limitKmh], want harder dan het bord blijft te hard.
 * @param minRemainingSeconds Hoe lang je minstens nog over de rest van de sectie moet doen, gemeten op
 *   [computedAtMs]; 0 als je al zo langzaam reed dat het niet meer uitmaakt.
 */
data class SectionProgress(
    val sectionId: Long,
    val name: String,
    val limitKmh: Int?,
    val limitNote: String?,
    val limitDependsOnSigns: Boolean,
    val sectionLengthKm: Double,
    val sectionRemainingKm: Double,
    val trajectRemainingKm: Double,
    val measuredKm: Double,
    val measuredSeconds: Double,
    val fromStart: Boolean,
    val startedAtWallMs: Long,
    val averageKmh: Double?,
    val allowedKmh: Double?,
    val minRemainingSeconds: Double?,
    val computedAtMs: Long,
) {
    /** Hoeveel van de sectie al achter je ligt, 0..1. */
    val fraction: Double
        get() = if (sectionLengthKm <= 0) 0.0 else (1 - sectionRemainingKm / sectionLengthKm).coerceIn(0.0, 1.0)

    /** Minimaal nog te rijden tijd op het moment [nowMs] (telt door tussen twee antwoorden van de server). */
    fun minRemainingSecondsAt(nowMs: Long): Double? =
        minRemainingSeconds?.let { (it - (nowMs - computedAtMs) / 1000.0).coerceAtLeast(0.0) }

    val isTooFast: Boolean get() = limitKmh != null && averageKmh != null && averageKmh > limitKmh
}

/**
 * Houdt per sectie bij wanneer en waar je hem inreed. De afstand komt van de server (positie langs de
 * route, geprojecteerd), de tijd van de klok van het toestel; samen geven ze het gemiddelde.
 */
class SectionTracker(private val clock: () -> Long = System::currentTimeMillis) {

    private var sectionId: Long? = null
    private var startMs = 0L
    private var startRemainingKm = 0.0
    private var fromStart = false

    fun reset() {
        sectionId = null
    }

    fun update(sections: List<SectionControl>): SectionProgress? {
        val here = sections.firstOrNull { it.isHere }
        val remaining = here?.sectionUntilKm
        val length = here?.sectionLengthKm
        if (here == null || remaining == null || length == null || length <= 0) {
            sectionId = null
            return null
        }
        val now = clock()
        if (here.sectionOsmId != sectionId) {
            sectionId = here.sectionOsmId
            startMs = now
            startRemainingKm = remaining
            fromStart = length - remaining <= START_TOLERANCE_KM
            if (fromStart) startRemainingKm = length
        }
        val measuredKm = (startRemainingKm - remaining).coerceAtLeast(0.0)
        val measuredSeconds = (now - startMs) / 1000.0
        val average = if (measuredKm >= MIN_KM && measuredSeconds >= MIN_SECONDS) measuredKm / measuredSeconds * 3600 else null

        val limit = here.maxSpeedKmh
        var allowed: Double? = null
        var minRemaining: Double? = null
        if (limit != null && limit > 0) {
            // Snelste toegestane tijd over het gemeten stuk plus de rest, min wat je al reed.
            val budget = (measuredKm + remaining) / limit * 3600 - measuredSeconds
            minRemaining = budget.coerceAtLeast(0.0)
            allowed = if (budget <= 0 || remaining <= 0) limit.toDouble() else minOf(limit.toDouble(), remaining / budget * 3600)
        }
        return SectionProgress(
            sectionId = here.sectionOsmId,
            name = here.name,
            limitKmh = limit,
            limitNote = here.maxSpeedNote,
            limitDependsOnSigns = here.maxSpeedDependsOnSigns,
            sectionLengthKm = length,
            sectionRemainingKm = remaining,
            trajectRemainingKm = here.untilDistanceKm,
            measuredKm = measuredKm,
            measuredSeconds = measuredSeconds,
            fromStart = fromStart,
            startedAtWallMs = startMs,
            averageKmh = average,
            allowedKmh = allowed,
            minRemainingSeconds = minRemaining,
            computedAtMs = now,
        )
    }

    private companion object {
        /** Binnen zoveel km na het begin telt de meting als "vanaf het begin". */
        const val START_TOLERANCE_KM = 0.3
        const val MIN_KM = 0.2
        const val MIN_SECONDS = 8.0
    }
}
