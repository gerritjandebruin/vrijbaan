package nl.vrijbaan.core.model

/**
 * Locatie-informatie van één meetlocatie uit de NDW-configuratietabel
 * (`measurement.xml.gz`, DATEX II MeasurementSiteTablePublication).
 *
 * Alle velden zijn optioneel: records in de tabel zijn niet altijd volledig
 * gevuld. Wat ontbreekt vult [LocationTable.resolve] waar mogelijk aan met de
 * MONIBAS-heuristiek uit [MeasurementLocation.parse].
 */
data class SiteLocation(
    val road: String? = null,
    val carriageway: Carriageway = Carriageway.UNKNOWN,
    val kilometer: Double? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val name: String? = null,
)

/**
 * Haalt weg, kilometer en rijbaan uit de naam van een meetlocatie. In de
 * live configuratietabel blijkt de naam (99,8% gevuld) de betrouwbaarste
 * bron. Waargenomen vormen (validatieruns 2026-08-28):
 *
 * - "N470 km 15.391 Re" en "N 207 hmp 33.5 Re" — km/hmp-notatie, wegnummer
 *   soms met spatie, suffix Re/Li (of rechts/links) voor de rijbaan;
 * - "058hrr074898" / "028HRL083312" — MONIBAS-achtige code als naam
 *   (GEO-meetpunten): 3 cijfers wegnummer (rijksweg, A58), 3 letters
 *   rijbaan (hrr/hrl = hoofdrijbaan rechts/links, vw* = verbindingsweg),
 *   6 cijfers hectometrering in meters (74,898 km);
 * - "N11 18.8Li tot N11 18.4Li" — trajectnamen met kale kilometers direct
 *   na het wegnummer en Re/Li vastgeplakt aan het getal.
 *
 * Namen als straatnamen ("Hillelaan") of MONICA-hexcodes leveren niets op;
 * die locaties zijn alleen via coördinaten te koppelen (roadmap).
 */
object SiteNameParser {
    private val codeRegex = Regex("""^(\d{3})(hrr|hrl|[a-z]{3})(\d{6})$""", RegexOption.IGNORE_CASE)
    private val roadRegex = Regex("""\b([AN])\s?(\d{1,3})\b""", RegexOption.IGNORE_CASE)
    private val kmRegex = Regex("""(?:km|hmp)\.?\s*(\d{1,4}(?:[.,]\d{1,3})?)""", RegexOption.IGNORE_CASE)

    // Kale kilometer kort na het wegnummer ("N446 4.8 tm ...",
    // "N207 tussen 23.6 en 23.2"); vereist een decimaal getal binnen twaalf
    // niet-cijfertekens, zodat een kruisend wegnummer ("N343 | Twenteweg
    // (N341 ...)") niet per ongeluk als kilometrering wordt gelezen.
    private val kmAfterRoadRegex =
        Regex("""\b[AN]\s?\d{1,3}\b\D{0,12}?(\d{1,3}[.,]\d{1,3})""", RegexOption.IGNORE_CASE)

    // Re/Li mag aan een getal vastzitten ("18.8Li") maar niet middenin een woord.
    private val rightRegex = Regex("""(?<![A-Za-z])(Re|Rechts)(?![A-Za-z])""", RegexOption.IGNORE_CASE)
    private val leftRegex = Regex("""(?<![A-Za-z])(Li|Links)(?![A-Za-z])""", RegexOption.IGNORE_CASE)

    fun parse(name: String): SiteLocation {
        codeRegex.matchEntire(name.trim())?.let { match ->
            val (roadDigits, carriagewayCode, hectometer) = match.destructured
            val roadNumber = roadDigits.toIntOrNull()?.takeIf { it > 0 } ?: return@let
            return SiteLocation(
                road = "A$roadNumber",
                kilometer = hectometer.toInt() / 1000.0,
                carriageway = when (carriagewayCode.lowercase()) {
                    "hrr" -> Carriageway.RIGHT
                    "hrl" -> Carriageway.LEFT
                    else -> Carriageway.UNKNOWN
                },
                name = name,
            )
        }

        val road = roadRegex.find(name)?.let { it.groupValues[1].uppercase() + it.groupValues[2] }
        val kilometer = (kmRegex.find(name) ?: kmAfterRoadRegex.find(name))
            ?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
        return SiteLocation(
            road = road,
            kilometer = kilometer,
            carriageway = when {
                rightRegex.containsMatchIn(name) -> Carriageway.RIGHT
                leftRegex.containsMatchIn(name) -> Carriageway.LEFT
                else -> Carriageway.UNKNOWN
            },
            name = name,
        )
    }
}

/** Een meetlocatie met volledig bekende plek: weg, kilometer en coördinaten. */
data class PositionedSite(
    val siteId: String,
    val road: String,
    val carriageway: Carriageway,
    val kilometer: Double,
    val latitude: Double,
    val longitude: Double,
)

/**
 * Opzoektabel meetlocatie-id → locatie, gevoed door de NDW-configuratietabel.
 *
 * [resolve] combineert tabel en heuristiek: de tabel wint per veld, de
 * heuristiek vult gaten. Zo profiteren we van de tabel waar die volledig is,
 * zonder meetpunten te verliezen waar hij dat niet is — en blijft alles
 * werken met [EMPTY] wanneer de tabel (nog) niet geladen kon worden.
 */
class LocationTable(val bySiteId: Map<String, SiteLocation>) {

    val size: Int get() = bySiteId.size

    operator fun get(siteId: String): SiteLocation? = bySiteId[siteId]

    fun resolve(siteId: String): MeasurementLocation? {
        val entry = bySiteId[siteId]
        val fallback = MeasurementLocation.parse(siteId)
        if (entry == null) return fallback

        val road = entry.road ?: fallback?.road ?: return fallback
        val kilometer = entry.kilometer ?: fallback?.kilometer ?: return fallback
        val carriageway = entry.carriageway.takeIf { it != Carriageway.UNKNOWN }
            ?: fallback?.carriageway
            ?: Carriageway.UNKNOWN
        return MeasurementLocation(road = road, kilometer = kilometer, carriageway = carriageway)
    }

    /**
     * Alle meetlocaties met coördinaten, weg en kilometer, waarbij de tabel
     * per veld is aangevuld met de heuristiek uit het meetpunt-id (zie
     * [resolve]). Dit is de referentie voor GPS-koppeling: de snelweglussen
     * (MONIBAS) hebben in de tabel alleen een code als naam en geen
     * weg of kilometer, maar zijn wél de dichtste meetpunten langs de
     * snelweg. Eén keer berekend, want [RoadMatcher] gebruikt dit bij elke fix.
     */
    val positioned: List<PositionedSite> by lazy {
        bySiteId.mapNotNull { (id, site) ->
            val lat = site.latitude ?: return@mapNotNull null
            val lon = site.longitude ?: return@mapNotNull null
            val location = resolve(id) ?: return@mapNotNull null
            PositionedSite(id, location.road, location.carriageway, location.kilometer, lat, lon)
        }
    }

    /** Coördinaten voor kaartweergave (roadmap); null wanneer onbekend. */
    fun coordinates(siteId: String): Pair<Double, Double>? {
        val entry = bySiteId[siteId] ?: return null
        val lat = entry.latitude ?: return null
        val lon = entry.longitude ?: return null
        return lat to lon
    }

    companion object {
        val EMPTY = LocationTable(emptyMap())
    }
}
