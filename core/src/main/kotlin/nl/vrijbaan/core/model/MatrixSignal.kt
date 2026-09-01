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

    /** Waarschuwing: strook verderop afgesloten (zonder invoegrichting). */
    CLOSED_AHEAD,

    /** Snelheidsbeperking (bijv. 50 of 70). */
    SPEED_LIMIT,

    /** Groene pijl: strook (weer) open. */
    LANE_OPEN,

    /** Einde restricties. */
    END_OF_RESTRICTIONS,

    /** Bord staat aan maar toont niets. */
    BLANK,

    /** Niet herkend; ruwe omschrijving blijft beschikbaar in [MatrixSignal.rawDescriptions]. */
    UNKNOWN;

    companion object {
        /**
         * Herleidt een displaywaarde naar een [SignalAspect]. De NDW-feed
         * gebruikt elementnamen als `lane_closed`, `merge_left`, `speedlimit`,
         * `lane_open`, `restriction_end` en `blank` (waargenomen in de live
         * feed); DATEX II-varianten in andere schrijfwijzen matchen ook omdat
         * er genormaliseerd vergeleken wordt (kleine letters, zonder
         * underscores/spaties).
         */
        fun fromPictogramDescription(description: String): SignalAspect {
            val d = description.lowercase().replace("_", "").replace(" ", "")
            return when {
                d.contains("mergeleft") -> MERGE_LEFT
                d.contains("mergeright") -> MERGE_RIGHT
                d.contains("laneclosedahead") -> CLOSED_AHEAD
                d.contains("laneclosed") || d.contains("roadclosed") -> RED_CROSS
                d.contains("laneopen") -> LANE_OPEN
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
 * @param location Locatie zoals de feed die zélf meegeeft (het NdwVms-formaat
 *   levert weg/rijbaan/strook/km per bord); null wanneer de feed dat niet
 *   doet — dan valt [ClosedLane] terug op parsing van de unit-id.
 */
data class MatrixSignal(
    val unitId: String,
    val aspect: SignalAspect,
    val speedLimitKmh: Int? = null,
    val rawDescriptions: List<String> = emptyList(),
    val publicationTime: String? = null,
    val location: SignalLocation? = null,
)
