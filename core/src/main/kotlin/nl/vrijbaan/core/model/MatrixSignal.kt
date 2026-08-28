package nl.vrijbaan.core.model

/**
 * Wat een matrixbord boven een rijstrook op dit moment toont.
 *
 * De mapping vanuit DATEX II-pictogramomschrijvingen is bewust tolerant
 * (zie [fromPictogramDescription]): de NDW-feed gebruikt enumwaarden die per
 * schemaversie kunnen verschillen in schrijfwijze.
 */
enum class SignalAspect {
    /** Rood kruis: rijstrook afgesloten. */
    RED_CROSS,

    /** Pijl naar links/rechts: strook verderop dicht, invoegen. */
    MERGE_LEFT,
    MERGE_RIGHT,

    /** Snelheidsbeperking (bijv. 50 of 70). */
    SPEED_LIMIT,

    /** Einde restricties (groene pijl omlaag of "einde"). */
    END_OF_RESTRICTIONS,

    /** Bord staat aan maar toont niets. */
    BLANK,

    /** Niet herkend; ruwe omschrijving blijft beschikbaar in [MatrixSignal.rawDescriptions]. */
    UNKNOWN;

    companion object {
        /**
         * Herleidt een DATEX II-pictogramomschrijving naar een [SignalAspect].
         * Vergelijkt genormaliseerd (kleine letters, zonder underscores/spaties)
         * zodat zowel `lane_closed`, `laneClosed` als `LANE CLOSED` matchen.
         */
        fun fromPictogramDescription(description: String): SignalAspect {
            val d = description.lowercase().replace("_", "").replace(" ", "")
            return when {
                d.contains("laneclosedaheadmergeleft") || d.contains("mergeleft") -> MERGE_LEFT
                d.contains("laneclosedaheadmergeright") || d.contains("mergeright") -> MERGE_RIGHT
                d.contains("laneclosed") || d.contains("roadclosed") -> RED_CROSS
                d.contains("endofrestriction") || d.contains("restrictionend") -> END_OF_RESTRICTIONS
                d.contains("speed") -> SPEED_LIMIT
                d.contains("blank") || d.isEmpty() -> BLANK
                else -> UNKNOWN
            }
        }
    }
}

/**
 * Eén matrixbord (VMS-unit) uit de NDW-feed Matrixsignaalinformatie.
 *
 * @param unitId Ruwe identifier uit de feed (attribuut `id` van `vmsUnitReference`).
 * @param aspect Geïnterpreteerde weergave van het bord.
 * @param speedLimitKmh Snelheid indien [aspect] == [SignalAspect.SPEED_LIMIT], anders null.
 * @param rawDescriptions Alle ruwe pictogramomschrijvingen, voor debugging en om de
 *   mapping tegen de live feed te kunnen valideren.
 * @param publicationTime Tijdstip (ISO-8601, ruwe string) waarop de publicatie is uitgegeven.
 */
data class MatrixSignal(
    val unitId: String,
    val aspect: SignalAspect,
    val speedLimitKmh: Int? = null,
    val rawDescriptions: List<String> = emptyList(),
    val publicationTime: String? = null,
)
