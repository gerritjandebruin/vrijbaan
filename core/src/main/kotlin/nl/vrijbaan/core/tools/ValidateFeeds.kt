package nl.vrijbaan.core.tools

import nl.vrijbaan.core.model.JamDetector
import nl.vrijbaan.core.model.LaneClosureDetector
import nl.vrijbaan.core.model.LocationTable
import nl.vrijbaan.core.model.SignalAspect
import nl.vrijbaan.core.ndw.NdwClient

/**
 * Validatietool voor de NDW-parsers: draait op een gewone JVM tegen de
 * échte feeds. De parsers en fixtures in dit project zijn gebouwd op de
 * gedocumenteerde DATEX II-structuur; dit programma legt ze langs de
 * werkelijkheid.
 *
 * ```bash
 * ./gradlew :core:validateFeeds
 * ```
 *
 * Let op de dekkingsgraad van de configuratietabel en het aantal onbekende
 * pictogram-omschrijvingen: wijken die af, dan zijn MeasurementSiteTableParser
 * respectievelijk SignalAspect.fromPictogramDescription de plekken om bij te
 * sturen.
 */
fun main() {
    val client = NdwClient()

    println("== NDW-configuratietabel (measurement.xml.gz) ==")
    val table = runCatching { client.fetchLocationTable() }
        .onFailure { println("  ophalen mislukt: ${it.message}") }
        .getOrDefault(LocationTable.EMPTY)
    println("  ${table.size} meetlocaties in de tabel")

    println("== Trafficspeed (trafficspeed.xml.gz) ==")
    val measurements = client.fetchSpeedMeasurements()
    println("  ${measurements.size} meetlocaties in de feed")
    val withSpeed = measurements.count { it.averageSpeedKmh != null }
    val viaTable = measurements.count { table[it.siteId]?.let { s -> s.road != null && s.kilometer != null } == true }
    val viaHeuristic = measurements.count { it.location != null }
    val resolved = measurements.count { table.resolve(it.siteId) != null }
    fun pct(n: Int) = "%,d (%.1f%%)".format(n, 100.0 * n / measurements.size.coerceAtLeast(1))
    println("  met geldige snelheid:        ${pct(withSpeed)}")
    println("  locatie volledig uit tabel:  ${pct(viaTable)}")
    println("  locatie via heuristiek:      ${pct(viaHeuristic)}")
    println("  totaal herleidbaar:          ${pct(resolved)}")

    val jams = JamDetector().detect(measurements, table)
    println("  ${jams.size} files gedetecteerd; top 5 op lengte:")
    jams.sortedByDescending { it.lengthKm }.take(5).forEach {
        println("    ${it.road} ${it.carriageway} km %.1f-%.1f, gem. %.0f km/u".format(it.kmFrom, it.kmTo, it.averageSpeedKmh))
    }

    println("== Matrixborden (Matrixsignaalinformatie.xml.gz) ==")
    val signals = client.fetchMatrixSignals()
    println("  ${signals.size} borden in de feed")
    val perAspect = signals.groupingBy { it.aspect }.eachCount()
    perAspect.entries.sortedByDescending { it.value }.forEach { (aspect, count) ->
        println("    $aspect: $count")
    }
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
}
