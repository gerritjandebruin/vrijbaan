package nl.vrijbaan.core.tools

import java.io.File
import nl.vrijbaan.core.model.JamDetector
import nl.vrijbaan.core.model.LaneClosureDetector
import nl.vrijbaan.core.model.LocationTable
import nl.vrijbaan.core.model.SignalAspect
import nl.vrijbaan.core.ndw.ElementHistogram
import nl.vrijbaan.core.ndw.MeasurementSiteTableParser
import nl.vrijbaan.core.ndw.MsiParser
import nl.vrijbaan.core.ndw.NdwClient
import nl.vrijbaan.core.ndw.NdwFeeds
import nl.vrijbaan.core.ndw.TrafficSpeedParser
import nl.vrijbaan.core.ndw.sampleTo

/**
 * Validatietool voor de NDW-parsers: draait op een gewone JVM tegen de échte
 * feeds. Naast de domeinstatistieken print hij per feed een histogram van de
 * werkelijk voorkomende elementnamen en schrijft hij de eerste 512 KB van
 * elke feed naar build/ndw-samples/ — samen genoeg om de parsers te
 * kalibreren wanneer de echte structuur afwijkt van de documentatie.
 *
 * ```bash
 * ./gradlew :core:validateFeeds
 * ```
 */
fun main() {
    val client = NdwClient()
    val sampleDir = File("build/ndw-samples").absoluteFile
    println("Feed-samples worden geschreven naar: $sampleDir")

    fun histogramLines(histogram: ElementHistogram) =
        histogram.top(30).joinToString("\n") { (name, count) -> "    %-45s %,d".format(name, count) }

    println()
    println("== NDW-configuratietabel (measurement.xml.gz) ==")
    val tableHistogram = ElementHistogram()
    val table = runCatching {
        client.openStream(NdwFeeds.MEASUREMENT_SITES)
            .sampleTo(File(sampleDir, "measurement.head.xml"))
            .use { MeasurementSiteTableParser.parse(it, tableHistogram) }
    }.onFailure { println("  ophalen mislukt: ${it.message}") }.getOrDefault(LocationTable.EMPTY)
    println("  ${table.size} meetlocaties in de tabel")
    if (table.size > 0) {
        val sites = table.bySiteId.values
        fun fill(label: String, n: Int) =
            println("    %-28s %,d (%.1f%%)".format(label, n, 100.0 * n / sites.size))
        fill("met wegnummer:", sites.count { it.road != null })
        fill("met kilometer:", sites.count { it.kilometer != null })
        fill("met rijbaan:", sites.count { it.carriageway != nl.vrijbaan.core.model.Carriageway.UNKNOWN })
        fill("met coordinaten:", sites.count { it.latitude != null && it.longitude != null })
        fill("met naam:", sites.count { it.name != null })
        println("  3 voorbeeldrecords:")
        table.bySiteId.entries.take(3).forEach { (id, s) -> println("    $id -> $s") }

        // Welke naamformaten mist SiteNameParser nog? Voorbeelden zijn de
        // grondstof om de regexes uit te breiden.
        val named = sites.filter { it.name != null }
        val roadNoKm = named.filter { it.road != null && it.kilometer == null }
        val noRoad = named.filter { it.road == null }
        println("  namen mét weg maar zónder kilometer: %,d; 15 voorbeelden:".format(roadNoKm.size))
        roadNoKm.mapNotNull { it.name }.distinct().take(15).forEach { println("    $it") }
        println("  namen zónder herkende weg: %,d; 15 voorbeelden:".format(noRoad.size))
        noRoad.mapNotNull { it.name }.distinct().take(15).forEach { println("    $it") }
    }
    println("  elementnamen in de feed (top 30):")
    println(histogramLines(tableHistogram))

    println()
    println("== Trafficspeed (trafficspeed.xml.gz) ==")
    val speedHistogram = ElementHistogram()
    val measurements = client.openStream(NdwFeeds.TRAFFIC_SPEED)
        .sampleTo(File(sampleDir, "trafficspeed.head.xml"))
        .use { TrafficSpeedParser.parse(it, speedHistogram) }
    println("  ${measurements.size} meetlocaties in de feed")
    fun pct(n: Int) = "%,d (%.1f%%)".format(n, 100.0 * n / measurements.size.coerceAtLeast(1))
    val withSpeed = measurements.count { it.averageSpeedKmh != null }
    val viaTable = measurements.count { table[it.siteId]?.let { s -> s.road != null && s.kilometer != null } == true }
    val viaHeuristic = measurements.count { it.location != null }
    val resolved = measurements.filter { table.resolve(it.siteId) != null }
    println("  met geldige snelheid:        ${pct(withSpeed)}")
    println("  locatie volledig uit tabel:  ${pct(viaTable)}")
    println("  locatie via heuristiek:      ${pct(viaHeuristic)}")
    println("  totaal herleidbaar:          ${pct(resolved.size)}")
    val slowResolved = resolved.count { (it.averageSpeedKmh ?: Double.MAX_VALUE) < 50.0 }
    println("  herleidbaar én < 50 km/u:    $slowResolved")

    val unresolved = measurements.filter { table.resolve(it.siteId) == null }
    if (unresolved.isNotEmpty()) {
        println("  onherleidbare id's per patroon, elk met 3 voorbeelden (id -> tabelnaam):")
        unresolved.groupBy { it.siteId.split("_").take(2).joinToString("_") }
            .entries.sortedByDescending { it.value.size }.take(10)
            .forEach { (prefix, group) ->
                println("    %-30s %,d".format(prefix, group.size))
                group.take(3).forEach { m ->
                    println("      ${m.siteId} -> ${table[m.siteId]?.name ?: "(niet in tabel)"}")
                }
            }
    }

    val jams = JamDetector().detect(measurements, table)
    println("  ${jams.size} files gedetecteerd; top 5 op lengte:")
    jams.sortedByDescending { it.lengthKm }.take(5).forEach {
        println("    ${it.road} ${it.carriageway} km %.1f-%.1f, gem. %.0f km/u".format(it.kmFrom, it.kmTo, it.averageSpeedKmh))
    }
    println("  elementnamen in de feed (top 30):")
    println(histogramLines(speedHistogram))

    println()
    println("== Matrixborden (Matrixsignaalinformatie.xml.gz) ==")
    val msiHistogram = ElementHistogram()
    val signals = client.openStream(NdwFeeds.MATRIX_SIGNALS)
        .sampleTo(File(sampleDir, "msi.head.xml"))
        .use { MsiParser.parse(it, msiHistogram) }
    println("  ${signals.size} borden in de feed")
    signals.groupingBy { it.aspect }.eachCount().entries.sortedByDescending { it.value }
        .forEach { (aspect, count) -> println("    $aspect: $count") }
    val unknownDescriptions = signals
        .filter { it.aspect == SignalAspect.UNKNOWN }
        .flatMap { it.rawDescriptions }
        .groupingBy { it }.eachCount()
        .entries.sortedByDescending { it.value }
    if (unknownDescriptions.isNotEmpty()) {
        println("  onbekende pictogram-omschrijvingen (mapping uitbreiden!):")
        unknownDescriptions.take(15).forEach { (description, count) -> println("    $description: $count") }
    }
    println("  ${LaneClosureDetector.detect(signals).size} actuele afsluitingen")
    println("  elementnamen in de feed (top 30):")
    println(histogramLines(msiHistogram))

    println()
    println("Klaar. Deel de volledige output; wijkt de structuur af, deel dan ook")
    println("de kop van de sample-bestanden uit $sampleDir")
}
