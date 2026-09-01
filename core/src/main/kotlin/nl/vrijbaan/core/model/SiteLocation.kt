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
 * Haalt weg, kilometer en rijbaan uit de méns-leesbare naam van een
 * meetlocatie. In de live configuratietabel blijkt de naam (99,8% gevuld)
 * de betrouwbaarste bron: waargenomen vormen zijn o.a. "N470 km 15.391 Re"
 * en "N457 hmp 4.75 Li"; het suffix Re/Li (of rechts/links) geeft de rijbaan.
 */
object SiteNameParser {
    private val roadRegex = Regex("""\b([AN]\d{1,3})\b""", RegexOption.IGNORE_CASE)
    private val kmRegex = Regex("""(?:km|hmp)\.?\s*(\d{1,4}(?:[.,]\d{1,3})?)""", RegexOption.IGNORE_CASE)
    private val rightRegex = Regex("""\b(Re|Rechts)\b""", RegexOption.IGNORE_CASE)
    private val leftRegex = Regex("""\b(Li|Links)\b""", RegexOption.IGNORE_CASE)

    fun parse(name: String): SiteLocation = SiteLocation(
        road = roadRegex.find(name)?.groupValues?.get(1)?.uppercase(),
        kilometer = kmRegex.find(name)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull(),
        carriageway = when {
            rightRegex.containsMatchIn(name) -> Carriageway.RIGHT
            leftRegex.containsMatchIn(name) -> Carriageway.LEFT
            else -> Carriageway.UNKNOWN
        },
        name = name,
    )
}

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
