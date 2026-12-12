package nl.vrijbaan.driving

import kotlin.math.ceil
import kotlin.math.roundToInt
import nl.vrijbaan.api.SectionControl

/**
 * Vanaf welke gemeten (gemiddelde) snelheid het OM een boete geeft bij maximum [limitKmh]: eerst gaat er
 * een meetcorrectie af (3 km/u tot en met 100, daarboven 3 procent, naar boven afgerond), en pas vanaf
 * 4 km/u te hard na die correctie volgt een boete. Bijvoorbeeld 80 → 87, 100 → 108, 130 → 139.
 * Bron: om.nl, "Marges en meetcorrecties". Geen extra ruimte: harder dan het bord blijft te hard.
 */
fun fineThresholdKmh(limitKmh: Int): Int {
    var measured = limitKmh
    while (true) {
        val correction = if (measured <= 100) 3 else ceil(measured * 0.03).toInt()
        if (measured - correction >= limitKmh + 4) return measured
        measured++
    }
}

/**
 * Hoe je ervoor staat in de sectie van een trajectcontrole waar je in rijdt. Het OM middelt per sectie,
 * dus alles hier gaat over de huidige sectie, niet over het hele traject.
 *
 * @param fromStart Of de meting bij het begin van de sectie begon. Zo niet (app later gestart, of de
 *   positie pas halverwege herkend), dan gaat het gemiddelde over het stuk sinds de eerste meting.
 * @param averageKmh Gemiddelde snelheid over het gemeten stuk; null zolang dat te kort is.
 * @param allowedKmh Hoe hard je gemiddeld nog mag tot het eind van de sectie zonder dat het gemiddelde
 *   boven [limitKmh] komt. Kan hoger zijn dan het bord als je eerder langzamer reed; null als er geen
 *   grens meer is ([unlimited]) of geen maximumsnelheid bekend is.
 * @param unlimited Je reed al zo langzaam dat het gemiddelde niet meer boven [limitKmh] kan komen.
 * @param minRemainingSeconds Hoe lang je minstens nog over de rest van de sectie moet doen, gemeten op
 *   [computedAtMs]; 0 als je al zo langzaam reed dat het niet meer uitmaakt.
 * @param minTotalSeconds Hoe lang het gemeten stuk plus de rest minstens moet duren bij [limitKmh].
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
    val unlimited: Boolean = false,
    val minTotalSeconds: Double? = null,
    /** Afwijkende snelheden op matrixborden in het traject: de trajectcontrole staat dan waarschijnlijk uit. */
    val matrixSpeedsKmh: List<Int> = emptyList(),
    /** Geen bruikbare positie: dit zijn de laatste waarden, vastgehouden tot de positie terug is. */
    val positionLost: Boolean = false,
) {
    /** Gemeten stuk plus de rest; bij een meting vanaf het begin de hele sectie. */
    val measuredTotalKm: Double get() = measuredKm + sectionRemainingKm

    /** Afstandsbalk: hoeveel van het gemeten stuk plus de rest al achter je ligt, 0..1. */
    val distanceFraction: Double
        get() = if (measuredTotalKm <= 0) 0.0 else (measuredKm / measuredTotalKm).coerceIn(0.0, 1.0)

    /** Verstreken tijd op het moment [nowMs]. */
    fun elapsedSecondsAt(nowMs: Long): Double = measuredSeconds + (nowMs - computedAtMs) / 1000.0

    /**
     * Tijdbalk: verstreken tijd als deel van de minimale tijd. Loopt hij gelijk met of vóór de
     * afstandsbalk, dan zit je gemiddeld op of onder het maximum.
     */
    fun timeFractionAt(nowMs: Long): Double? =
        minTotalSeconds?.takeIf { it > 0 }?.let { (elapsedSecondsAt(nowMs) / it).coerceIn(0.0, 1.0) }

    /** Minimaal nog te rijden tijd op het moment [nowMs] (telt door tussen twee antwoorden van de server). */
    fun minRemainingSecondsAt(nowMs: Long): Double? =
        minRemainingSeconds?.let { (it - (nowMs - computedAtMs) / 1000.0).coerceAtLeast(0.0) }

    val isTooFast: Boolean get() = limitKmh != null && averageKmh != null && averageKmh > limitKmh
}

/**
 * Houdt per sectie bij wanneer en waar je hem inreed. De afstand komt van de server (positie langs de
 * route, geprojecteerd), de tijd van de klok van het toestel; samen geven ze het gemiddelde.
 *
 * Valt de positie even weg (tunnel, viaduct, een losse slechte fix), dan blijft de meting tot
 * [GRACE_MS] staan: de sectie begint pas opnieuw bij een andere sectie of als je er echt uit bent.
 */
class SectionTracker(private val clock: () -> Long = System::currentTimeMillis) {

    private var sectionId: Long? = null
    private var startMs = 0L
    private var startRemainingKm = 0.0
    private var fromStart = false
    private var last: SectionProgress? = null

    fun reset() {
        sectionId = null
        last = null
    }

    /**
     * Geen bruikbare positie: de laatste waarden, gemarkeerd als [SectionProgress.positionLost], zolang
     * de onderbreking korter is dan [GRACE_MS] en je niet al aan het eind van de sectie was.
     */
    fun hold(): SectionProgress? {
        val previous = last ?: return null
        val now = clock()
        if (now - previous.computedAtMs > GRACE_MS || previous.sectionRemainingKm <= END_KM) {
            reset()
            return null
        }
        return previous.copy(positionLost = true)
    }

    fun update(sections: List<SectionControl>): SectionProgress? {
        val here = sections.firstOrNull { it.isHere }
        val remaining = here?.sectionUntilKm
        val length = here?.sectionLengthKm
        if (here == null || remaining == null || length == null || length <= 0) {
            return hold()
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
        var minTotal: Double? = null
        var unlimited = false
        if (limit != null && limit > 0) {
            // Snelste toegestane tijd over het gemeten stuk plus de rest, min wat je al reed.
            minTotal = (measuredKm + remaining) / limit * 3600
            val budget = minTotal - measuredSeconds
            minRemaining = budget.coerceAtLeast(0.0)
            if (budget <= 0 || remaining <= 0) unlimited = true else allowed = remaining / budget * 3600
        }
        return SectionProgress(
            sectionId = here.sectionOsmId,
            name = here.name,
            limitKmh = limit,
            limitNote = here.maxSpeedNote,
            limitDependsOnSigns = here.maxSpeedDependsOnSigns,
            matrixSpeedsKmh = here.matrixSpeedsKmh,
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
            unlimited = unlimited,
            minTotalSeconds = minTotal,
        ).also { last = it }
    }

    private companion object {
        /** Binnen zoveel km na het begin telt de meting als "vanaf het begin". */
        const val START_TOLERANCE_KM = 0.3
        const val MIN_KM = 0.2
        const val MIN_SECONDS = 8.0
        /** Zo lang blijft een sectie staan zonder bruikbare positie in die sectie. */
        const val GRACE_MS = 120_000L
        /** Minder dan dit te gaan: verdwijnt de sectie, dan ben je er gewoon uit. */
        const val END_KM = 0.3
    }
}

/**
 * Zegt het hardop als je gemiddelde in de sectie boven het maximum komt: op het scherm kijk je onderweg
 * niet. Eén keer per keer dat het gebeurt; zakt het gemiddelde weer [REARM_BELOW_KMH] onder het maximum,
 * dan mag hij opnieuw. Niet zolang het gemeten stuk korter is dan [MIN_KM] (het gemiddelde schommelt dan
 * nog), zonder positie, of als matrixborden een andere snelheid tonen (dan staat de trajectcontrole uit).
 */
class SectionSpeedWarning {
    private var sectionId: Long? = null
    private var armed = true

    fun reset() {
        sectionId = null
        armed = true
    }

    fun check(progress: SectionProgress?): Alert? {
        if (progress == null) {
            reset()
            return null
        }
        if (progress.sectionId != sectionId) {
            sectionId = progress.sectionId
            armed = true
        }
        val limit = progress.limitKmh ?: return null
        val average = progress.averageKmh ?: return null
        if (progress.positionLost || progress.matrixSpeedsKmh.isNotEmpty() || progress.measuredKm < MIN_KM) return null
        if (average < limit - REARM_BELOW_KMH) armed = true
        if (!armed || average.roundToInt() <= limit) return null
        armed = false
        val rounded = average.roundToInt()
        val allowed = progress.allowedKmh?.roundToInt()
        val fine = if (rounded >= fineThresholdKmh(limit)) " Dat is boven de boetegrens." else ""
        val rest = allowed?.let { " Rijd de rest hooguit $it." } ?: ""
        return Alert(
            id = "sectionspeed-${progress.sectionId}",
            title = "Gemiddeld $rounded km/u, maximaal $limit" + (allowed?.let { " · mag nog $it" } ?: ""),
            spoken = "Trajectcontrole: gemiddeld $rounded, maximaal $limit.$fine$rest",
        )
    }

    private companion object {
        const val MIN_KM = 1.0
        const val REARM_BELOW_KMH = 2
    }
}
