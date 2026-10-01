package nl.vrijbaan.core.tools

import java.io.File
import java.net.URI
import java.util.zip.ZipFile
import nl.vrijbaan.core.model.PlaceKind
import nl.vrijbaan.core.ndw.DbfReader
import nl.vrijbaan.core.ndw.NdwClient
import nl.vrijbaan.core.ndw.NdwFeeds
import nl.vrijbaan.core.ndw.VildExtract

/**
 * Maakt het plaatsnamenbestand voor de app uit de nieuwste VILD op
 * opendata.ndw.nu. VILD verschijnt een paar keer per jaar; opnieuw draaien
 * na een nieuwe versie volstaat.
 *
 * ```bash
 * ./gradlew :core:generatePlaces
 * ```
 *
 * @param args Optioneel het doelbestand; standaard de assets van :app.
 */
fun main(args: Array<String>) {
    val target = File(args.firstOrNull() ?: "../app/src/main/assets/vild_places.csv").absoluteFile

    val index = URI("${NdwFeeds.BASE_URL}/").toURL().readText()
    val latest = Regex("""href="(VILD(\d+)\.(\d+)\.([A-Z])\.zip)"""").findAll(index)
        .maxByOrNull { m -> m.groupValues[2].toInt() * 1_000_000 + m.groupValues[3].toInt() * 100 + m.groupValues[4][0].code }
        ?: error("Geen VILD-bestand gevonden op ${NdwFeeds.BASE_URL}")
    val fileName = latest.groupValues[1]
    val zipFile = File("build/vild/$fileName").absoluteFile
    if (!zipFile.exists()) {
        println("Downloaden: $fileName")
        NdwClient().download("${NdwFeeds.BASE_URL}/$fileName", zipFile)
    }

    val rows = ZipFile(zipFile).use { zip ->
        val entry = zip.entries().asSequence()
            .firstOrNull { !it.name.contains('/') && it.name.endsWith(".dbf", ignoreCase = true) }
            ?: error("Geen VILD-tabel (.dbf) in $fileName")
        zip.getInputStream(entry).use { DbfReader.read(it) }
    }
    val extract = VildExtract.extract(rows)

    target.parentFile.mkdirs()
    target.writer(Charsets.UTF_8).use { VildExtract.write(extract, it, fileName.removeSuffix(".zip")) }

    println("${rows.size} VILD-records gelezen uit $fileName")
    PlaceKind.entries.forEach { kind ->
        println("  %-10s %,d".format(kind, extract.places.count { it.kind == kind }))
    }
    val known = extract.segments.count { it.kmIncreasesTowardsTo != null }
    println("  wegvakken: ${extract.segments.size}, richting bekend: $known")
    println("Geschreven: $target (${target.length() / 1024} KB)")
}
