package nl.vrijbaan.core.model

/**
 * Best-effort locatie afgeleid uit een NDW VMS-unit-id.
 *
 * De unit-id's in de feed bevatten doorgaans wegnummer, hectometerpositie en
 * rijstrook, maar het exacte formaat is niet formeel gegarandeerd. Daarom is
 * elk veld optioneel; [SignalLocation.parse] pakt wat herkenbaar is.
 */
data class SignalLocation(
    val road: String? = null,
    val kilometer: Double? = null,
    val lane: Int? = null,
    val carriageway: Carriageway = Carriageway.UNKNOWN,
) {
    companion object {
        private val roadRegex = Regex("""\b([ANan]\d{1,3})\b""")
        private val kmRegex = Regex("""\b(\d{1,3}[.,]\d{1,3})\b""")
        private val laneRegex = Regex("""(?i)(?:lane|strook|rijstrook)[ _-]?(\d{1,2})""")

        fun parse(unitId: String): SignalLocation = SignalLocation(
            road = roadRegex.find(unitId)?.groupValues?.get(1)?.uppercase(),
            kilometer = kmRegex.find(unitId)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull(),
            lane = laneRegex.find(unitId)?.groupValues?.get(1)?.toIntOrNull(),
        )
    }
}

/**
 * Een rijstrook die volgens de matrixborden is afgesloten (rood kruis) of
 * verderop dichtgaat (pijl).
 */
data class ClosedLane(
    val signal: MatrixSignal,
    val location: SignalLocation,
) {
    val isHardClosure: Boolean get() = signal.aspect == SignalAspect.RED_CROSS
}

/**
 * Filtert de ruwe matrixsignalen tot afsluitingen, optioneel beperkt tot één weg
 * (bijv. "A2"). Dit is de kern van de eerste versie: laten zíen waar nu een
 * rood kruis of invoegpijl hangt. Voorspellen komt in een latere iteratie.
 */
object LaneClosureDetector {
    private val closureAspects = setOf(
        SignalAspect.RED_CROSS,
        SignalAspect.MERGE_LEFT,
        SignalAspect.MERGE_RIGHT,
        SignalAspect.CLOSED_AHEAD,
    )

    fun detect(signals: List<MatrixSignal>, roadFilter: String? = null): List<ClosedLane> =
        signals.asSequence()
            .filter { it.aspect in closureAspects }
            .map { ClosedLane(it, it.location ?: SignalLocation.parse(it.unitId)) }
            .filter { roadFilter == null || it.location.road.equals(roadFilter.trim(), ignoreCase = true) }
            .sortedWith(
                compareBy(
                    { it.location.road ?: "￿" },
                    { it.location.kilometer ?: Double.MAX_VALUE },
                    { it.location.lane ?: Int.MAX_VALUE },
                ),
            )
            .toList()
}
