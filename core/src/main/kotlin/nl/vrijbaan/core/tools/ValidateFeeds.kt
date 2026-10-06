package nl.vrijbaan.core.tools

import java.io.File
import nl.vrijbaan.core.model.Carriageway
import nl.vrijbaan.core.model.DirectionTracker
import nl.vrijbaan.core.model.GantryAhead
import nl.vrijbaan.core.model.JamDetector
import nl.vrijbaan.core.model.MatrixSignal
import nl.vrijbaan.core.model.PlaceIndex
import nl.vrijbaan.core.model.RoadAheadBuilder
import nl.vrijbaan.core.model.RoadMatcher
import nl.vrijbaan.core.model.SlowStretch
import nl.vrijbaan.core.model.SpeedMeasurement
import nl.vrijbaan.core.model.resolveRoadSpeeds
import nl.vrijbaan.core.model.LaneClosureDetector
import nl.vrijbaan.core.model.LocationTable
import nl.vrijbaan.core.model.SignalAspect
import nl.vrijbaan.core.ndw.ElementHistogram
import nl.vrijbaan.core.ndw.FeedResult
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

    reportDrivingSimulation(table, measurements, signals)

    reportRefreshCost(client)

    println()
    println("Klaar. Deel de volledige output; wijkt de structuur af, deel dan ook")
    println("de kop van de sample-bestanden uit $sampleDir")
}

/**
 * Simuleert de Onderweg-lijst zoals de app hem toont: kies een paar portalen
 * met een rood kruis of snelheid, "rijd" over meetpunten 6 en 5 km ervoor
 * (via hun coördinaten, net als GPS) en print wat de app dan vóór je ziet.
 * Zo is de hele keten te controleren: GPS-koppeling, rijrichting,
 * bordlocaties en snelheden.
 */
private fun reportDrivingSimulation(
    table: LocationTable,
    measurements: List<SpeedMeasurement>,
    signals: List<MatrixSignal>,
) {
    println()
    println("== Onderweg-simulatie ==")
    val located = signals.filter { it.location?.road != null && it.location?.kilometer != null }
    val mainCarriageway = located.count { it.location?.carriageway != Carriageway.UNKNOWN }
    println("  borden met locatie: %,d van %,d (hoofdrijbaan: %,d)".format(located.size, signals.size, mainCarriageway))
    println("  meetlocaties bruikbaar voor GPS-koppeling: %,d".format(table.positioned.size))
    val speeds = resolveRoadSpeeds(measurements, table)
    println("  meetpunten met snelheid en locatie: %,d (rijbaan bekend: %,d)".format(
        speeds.size, speeds.count { it.carriageway != Carriageway.UNKNOWN },
    ))

    val placesFile = File("../app/src/main/assets/vild_places.csv")
    val places = if (placesFile.exists()) placesFile.inputStream().use(PlaceIndex::parse) else PlaceIndex.EMPTY
    println("  plaatsnamen (VILD): %,d punten".format(places.size))
    fun near(road: String, km: Double) = places.nearest(road, km, maxKm = 1.5)?.let { "  bij ${it.label}" }.orEmpty()

    val matcher = RoadMatcher(table)

    // Een auto is meestal tussen twee meetlussen, niet erop: hoeveel punten
    // halverwege twee opeenvolgende lussen (zelfde weg en rijbaan, 0,2 tot
    // 1,2 km uit elkaar) koppelt de matcher nog aan de goede weg?
    val loops = table.positioned
        .filter { it.siteId.contains("MONIBAS") && it.carriageway != Carriageway.UNKNOWN }
        .groupBy { it.road to it.carriageway }
        .values.flatMap { list -> list.sortedBy { it.kilometer }.zipWithNext() }
        .filter { (a, b) -> b.kilometer - a.kilometer in 0.2..1.2 }
    val sample = loops.filterIndexed { i, _ -> i % 10 == 0 }
    val hits = sample.count { (a, b) ->
        matcher.match((a.latitude + b.latitude) / 2, (a.longitude + b.longitude) / 2, null)?.road == a.road
    }
    if (System.getenv("VRIJBAAN_DEBUG") != null) {
        val loose = RoadMatcher(table, maxDistanceToRoadMeters = 1e9)
        sample.filter { (a, b) -> matcher.match((a.latitude + b.latitude) / 2, (a.longitude + b.longitude) / 2, null)?.road != a.road }
            .take(25).forEach { (a, b) ->
                val m = loose.match((a.latitude + b.latitude) / 2, (a.longitude + b.longitude) / 2, null)
                println("    mis: ${a.siteId} -> ${b.siteId}  los: ${m?.road} km ${m?.kilometer} afstand %.0f m".format(m?.distanceToRoadMeters ?: -1.0))
            }
    }
    println("  halverwege twee meetlussen goed gekoppeld: %,d van %,d (%.1f%%)".format(hits, sample.size, 100.0 * hits / sample.size.coerceAtLeast(1)))
    val builder = RoadAheadBuilder(lookaheadKm = 20.0)
    // Per rijbaan twee portalen op verschillende wegen, met meetlussen ervoor.
    val monibasRoads = table.positioned.filter { it.siteId.contains("MONIBAS") }.map { it.road }.toSet()
    val targets = listOf(Carriageway.RIGHT, Carriageway.LEFT).flatMap { side ->
        located
            .filter { it.location?.carriageway == side && it.location?.road in monibasRoads }
            .filter { it.aspect == SignalAspect.RED_CROSS || it.aspect == SignalAspect.SPEED_LIMIT }
            .distinctBy { it.location?.road }
            .take(2)
    }
    for (target in targets) {
        val location = target.location ?: continue
        val road = location.road ?: continue
        val km = location.kilometer ?: continue
        val sign = if (location.carriageway == Carriageway.RIGHT) -1 else 1
        fun siteNear(wantedKm: Double) = table.positioned
            .filter { it.road == road && it.carriageway == location.carriageway }
            .minByOrNull { kotlin.math.abs(it.kilometer - wantedKm) }
            ?.takeIf { kotlin.math.abs(it.kilometer - wantedKm) < 1.0 }
        val first = siteNear(km + sign * 6.0)
        val second = siteNear(km + sign * 5.0)
        println()
        println("  rit naar ${target.aspect} op $road ${location.carriageway} km $km:")
        if (first == null || second == null) {
            println("    geen meetpunten 5-6 km ervoor gevonden")
            continue
        }
        val tracker = DirectionTracker()
        val positions = listOf(first, second).mapNotNull { matcher.match(it.latitude, it.longitude, null) }
        positions.forEach { tracker.update(it) }
        val matched = positions.lastOrNull()
        if (matched == null) {
            println("    GPS-koppeling faalde")
            continue
        }
        val position = if (tracker.direction != Carriageway.UNKNOWN) {
            matched.copy(carriageway = tracker.direction)
        } else {
            matched
        }
        println("    positie: ${position.road} ${position.carriageway} km %.2f (verwacht $road ${location.carriageway} km %.2f, ${second.siteId})"
            .format(position.kilometer, second.kilometer))
        val ahead = builder.build(position, signals, speeds)
        val here = places.describe(position.road, position.kilometer, position.carriageway)
        println("    in woorden: ${position.road} richting ${here.towards ?: "?"}, tussen ${here.previous?.label ?: "?"} en ${here.next?.label ?: "?"}")
        println("    hier: bord ${ahead.signHereKmh ?: "-"}, gemeten ${ahead.speedHereKmh?.let { "%.0f".format(it) } ?: "-"} km/u")
        println("    profiel: " + ahead.profile.joinToString(" ") { b -> b.averageSpeedKmh?.let { "%.0f".format(it) } ?: "." })
        ahead.items.take(8).forEach { item ->
            when (item) {
                is GantryAhead -> println("    %5.1f km  portaal %s%s".format(
                    item.distanceKm,
                    item.lanes.joinToString(" ") { l -> "${l.lane}:${l.speedLimitKmh ?: l.aspect.name.lowercase()}" },
                    if (item.gantryCount > 1) "  (t/m %.1f km, ${item.gantryCount}x)".format(item.untilDistanceKm) else "",
                ) + near(position.road, ahead.kilometerAt(item.distanceKm)))
                is SlowStretch -> println("    %5.1f km  ${item.level} gem. %.0f km/u over %.1f km".format(
                    item.distanceKm, item.averageSpeedKmh, item.lengthKm,
                ) + near(position.road, ahead.kilometerAt(item.distanceKm)))
            }
        }
        if (ahead.items.isEmpty()) println("    (niets vóór je)")
    }
}

/**
 * Meet wat automatisch verversen kost: hoeveel bytes een ronde vraagt, en of
 * NDW voorwaardelijke aanvragen ondersteunt (dan levert een ronde zonder
 * wijzigingen een 304 op en vrijwel geen verkeer).
 */
private fun reportRefreshCost(client: NdwClient) {
    println()
    println("== Kosten van automatisch verversen ==")

    val feeds = listOf(
        "matrixborden" to NdwFeeds.MATRIX_SIGNALS,
        "snelheden" to NdwFeeds.TRAFFIC_SPEED,
    )

    var firstRoundBytes = 0L
    feeds.forEach { (label, url) ->
        val result = client.fetchIfChanged(url, ::drain)
        when (result) {
            is FeedResult.Updated -> {
                firstRoundBytes += result.bytes
                println("  $label, ronde 1: ${formatBytes(result.bytes)} over de lijn")
            }
            FeedResult.NotModified -> println("  $label, ronde 1: 304 (onverwacht bij de eerste ronde)")
        }
        println("    validatie-headers ontvangen: ${if (client.conditionalCache.knows(url)) "ja" else "nee"}")
    }

    // Direct nog een ronde: verandert er niets, dan hoort hier 304 te komen.
    var secondRoundBytes = 0L
    feeds.forEach { (label, url) ->
        when (val result = client.fetchIfChanged(url, ::drain)) {
            is FeedResult.Updated -> {
                secondRoundBytes += result.bytes
                println("  $label, ronde 2: opnieuw ${formatBytes(result.bytes)} (geen 304)")
            }
            FeedResult.NotModified -> println("  $label, ronde 2: 304, niets opnieuw gedownload")
        }
    }

    println("  een volle ronde kost ${formatBytes(firstRoundBytes)}; direct herhaald ${formatBytes(secondRoundBytes)}")
    listOf(60, 120, 300).forEach { seconds ->
        val perHour = firstRoundBytes * (3600 / seconds)
        println("    bij elke ${seconds}s verversen: ruwweg ${formatBytes(perHour)} per uur rijden")
    }
    println("  totaal verbruik van deze validatierun: ${formatBytes(client.bytesDownloaded)}")
}

/** Leest een feed door zonder hem in het geheugen te houden. */
private fun drain(stream: java.io.InputStream): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val read = stream.read(buffer)
        if (read < 0) break
        total += read
    }
    return total
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000 -> "%.0f kB".format(bytes / 1_000.0)
    else -> "$bytes B"
}
