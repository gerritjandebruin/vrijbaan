package nl.vrijbaan.core.model

/**
 * Rijbaan (kant van de weg) van een meetlocatie.
 */
enum class Carriageway {
    /** Hoofdrijbaan rechts: hectometrering oplopend. */
    RIGHT,

    /** Hoofdrijbaan links: hectometrering aflopend. */
    LEFT,

    UNKNOWN,
}

/**
 * Best-effort locatie afgeleid uit een NDW-meetlocatie-id (MONIBAS-conventie),
 * bijv. `RWS01_MONIBAS_0021hrl0088ra`:
 *
 * - `0021` → wegnummer in de eerste drie cijfers (002 → A2);
 * - `hrl`/`hrr` → hoofdrijbaan links/rechts;
 * - `0088` → hectometerpositie gedeeld door 10 (8,8 km).
 *
 * Deze conventie is een heuristiek (niet formeel gegarandeerd door NDW);
 * velden zijn daarom optioneel en [parse] geeft null terug als het patroon
 * niet herkend wordt. Een robuuste koppeling via de NDW-configuratietabel
 * staat op de roadmap.
 */
data class MeasurementLocation(
    val road: String,
    val kilometer: Double,
    val carriageway: Carriageway,
) {
    companion object {
        private val monibasRegex = Regex("""(\d{4})(hr[lr]|[a-z]{3})(\d{4})""")

        fun parse(siteId: String): MeasurementLocation? {
            val match = monibasRegex.find(siteId) ?: return null
            val (roadDigits, carriagewayCode, hectometer) = match.destructured
            val roadNumber = roadDigits.take(3).toIntOrNull()?.takeIf { it > 0 } ?: return null
            return MeasurementLocation(
                road = "A$roadNumber",
                kilometer = hectometer.toInt() / 10.0,
                carriageway = when (carriagewayCode) {
                    "hrr" -> Carriageway.RIGHT
                    "hrl" -> Carriageway.LEFT
                    else -> Carriageway.UNKNOWN
                },
            )
        }
    }
}

/**
 * Eén meetlocatie uit de NDW-feed trafficspeed: gemiddelde snelheid over de
 * rijstroken heen, plus intensiteit indien aanwezig.
 *
 * @param averageSpeedKmh Gemiddelde van de rijstrooksnelheden; null als de
 *   locatie geen geldige meting had (NDW meldt ontbrekende waarden als -1).
 */
data class SpeedMeasurement(
    val siteId: String,
    val averageSpeedKmh: Double?,
    val flowVehiclesPerHour: Int? = null,
    val measurementTime: String? = null,
) {
    val location: MeasurementLocation? by lazy { MeasurementLocation.parse(siteId) }
}
