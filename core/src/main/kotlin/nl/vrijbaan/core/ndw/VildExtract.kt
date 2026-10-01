package nl.vrijbaan.core.ndw

import java.io.Writer
import nl.vrijbaan.core.model.PlaceKind
import nl.vrijbaan.core.model.RoadPlace
import nl.vrijbaan.core.model.RoadSegment

/**
 * Haalt uit de VILD-tabel (zie [DbfReader]) de herkenningspunten die de app
 * gebruikt: knooppunten, afritten, kruisingen en kunstwerken op Nederlandse
 * wegen, met hun hectometrering, plus de wegvakken voor "richting ...".
 *
 * Kalibratie op VILD 6.14.A (2026-09):
 * - de hectometrering staat in vier velden (HSTART/HEND, POS/NEG), in
 *   hectometers; het punt krijgt het gemiddelde van de ingevulde waarden
 *   (-1 = leeg);
 * - punten met een HECTO_CHAR (bijv. `f`, `h`) liggen op een
 *   verbindingsweg met eigen hectometrering en vallen af;
 * - een wegvak (linear) heet "van → naar" in de positieve
 *   AlertC-richting. Of de hectometrering die kant op oploopt, volgt uit de
 *   punten: POS_OFF wijst naar het volgende punt in positieve richting;
 * - buitenlandse punten (bijv. de Belgische A2) vallen af via de
 *   gebiedsketen AREA_REF tot het land.
 */
object VildExtract {

    private val kinds = mapOf(
        "P1.1" to PlaceKind.JUNCTION, // Knooppunt
        "P1.2" to PlaceKind.JUNCTION, // Knooppunt (triangle)
        "P1.3" to PlaceKind.EXIT, // Afrit
        "P1.12" to PlaceKind.EXIT, // Aansluiting
        "P1.9" to PlaceKind.CROSSING, // Verkeersplein
        "P1.11" to PlaceKind.CROSSING, // Kruising
        "P3.1" to PlaceKind.STRUCTURE, // Tunnel
        "P3.2" to PlaceKind.STRUCTURE, // Brug
        "P3.40" to PlaceKind.STRUCTURE, // Aquaduct
    )

    data class Extract(val places: List<RoadPlace>, val segments: List<RoadSegment>)

    fun extract(rows: List<Map<String, String>>, country: String = "Nederland"): Extract {
        val byId = rows.associateBy { it["LOC_NR"].orEmpty() }

        fun countryOf(row: Map<String, String>): String? {
            var current: Map<String, String>? = row
            repeat(12) {
                val area = byId[current?.get("AREA_REF").orEmpty()] ?: return null
                if (area["LOC_TYPE"] == "A3.0") return area["FIRST_NAME"]
                current = area
            }
            return null
        }

        val places = rows.mapNotNull { row ->
            var kind = kinds[row["LOC_TYPE"]] ?: return@mapNotNull null
            val road = row["ROADNUMBER"].orEmpty().ifEmpty { return@mapNotNull null }
            if (row["HECTO_CHAR"].orEmpty().isNotEmpty()) return@mapNotNull null
            val km = kilometer(row) ?: return@mapNotNull null
            val name = row["FIRST_NAME"].orEmpty().replace(';', ',').ifEmpty { return@mapNotNull null }
            if (countryOf(row) != country) return@mapNotNull null
            val exit = row["EXIT_NR"].orEmpty().ifEmpty { null }
            // Een aansluiting zonder afritnummer is in de praktijk een
            // kruising op een N-weg; "afrit Alkmaar" klopt daar niet.
            if (row["LOC_TYPE"] == "P1.12" && exit == null) kind = PlaceKind.CROSSING
            RoadPlace(road, km, kind, exit, name, row["LIN_REF"]?.toIntOrNull() ?: 0)
        }

        // Per wegvak: loopt de hectometrering op in positieve richting?
        val votes = HashMap<String, IntArray>()
        for (row in rows) {
            if (row["LOC_TYPE"]?.startsWith("P") != true || row["LOC_TYPE"] == "P1.14") continue
            val next = byId[row["POS_OFF"].orEmpty()] ?: continue
            if (next["LIN_REF"] != row["LIN_REF"]) continue
            val a = kilometer(row) ?: continue
            val b = kilometer(next) ?: continue
            if (a == b) continue
            votes.getOrPut(row["LIN_REF"].orEmpty()) { IntArray(2) }[if (b > a) 0 else 1]++
        }
        val usedSegments = places.map { it.segment }.toSet()
        val segments = usedSegments.mapNotNull { id ->
            val row = byId[id.toString()] ?: return@mapNotNull null
            val (up, down) = votes[id.toString()]?.let { it[0] to it[1] } ?: (0 to 0)
            RoadSegment(
                id = id,
                road = row["ROADNUMBER"].orEmpty(),
                from = row["FIRST_NAME"].orEmpty().replace(';', ','),
                to = row["SECND_NAME"].orEmpty().replace(';', ','),
                kmIncreasesTowardsTo = when {
                    up > 2 * down -> true
                    down > 2 * up -> false
                    else -> null
                },
            )
        }
        return Extract(places.sortedWith(compareBy({ it.road }, { it.kilometer })), segments.sortedBy { it.id })
    }

    /** Schrijft het uittreksel in het formaat van [nl.vrijbaan.core.model.PlaceIndex.parse]. */
    fun write(extract: Extract, out: Writer, source: String) {
        out.write("# Plaatsnamen langs de weg uit $source (NDW open data).\n")
        out.write("# Gemaakt met ./gradlew :core:generatePlaces; formaat: zie PlaceIndex.parse.\n")
        for (s in extract.segments) {
            val direction = when (s.kmIncreasesTowardsTo) {
                true -> "1"
                false -> "-1"
                null -> "0"
            }
            out.write("S;${s.id};${s.road};${s.from};${s.to};$direction\n")
        }
        for (p in extract.places) {
            out.write("P;${p.road};${"%.3f".format(java.util.Locale.ROOT, p.kilometer)};${p.kind};${p.exitNumber.orEmpty()};${p.name};${p.segment}\n")
        }
    }

    private fun kilometer(row: Map<String, String>): Double? {
        val values = listOf("HSTART_POS", "HEND_POS", "HSTART_NEG", "HEND_NEG")
            .mapNotNull { row[it]?.toDoubleOrNull() }
            .filter { it >= 0 }
        return if (values.isEmpty()) null else values.average() / 10.0
    }
}
