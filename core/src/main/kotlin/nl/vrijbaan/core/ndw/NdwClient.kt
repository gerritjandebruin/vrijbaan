package nl.vrijbaan.core.ndw

import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import nl.vrijbaan.core.model.LocationTable
import nl.vrijbaan.core.model.MatrixSignal
import nl.vrijbaan.core.model.SpeedMeasurement

/**
 * Open-databestanden van NDW (Nationaal Dataportaal Wegverkeer),
 * zie https://docs.ndw.nu/ en https://opendata.ndw.nu/.
 *
 * Alle feeds zijn gzip-gecomprimeerde DATEX II-XML zonder authenticatie.
 */
object NdwFeeds {
    const val BASE_URL = "https://opendata.ndw.nu"

    /** Actuele stand van alle matrixborden (rood kruis, pijlen, snelheden). */
    const val MATRIX_SIGNALS = "$BASE_URL/Matrixsignaalinformatie.xml.gz"

    /** Actuele snelheden en intensiteiten per meetlocatie (filedetectie). */
    const val TRAFFIC_SPEED = "$BASE_URL/trafficspeed.xml.gz"

    /** Configuratietabel: statische locatiebeschrijving van alle meetlocaties. */
    const val MEASUREMENT_SITES = "$BASE_URL/measurement.xml.gz"

    /** Actuele incidenten (voor context bij een afsluiting, latere iteratie). */
    const val INCIDENTS = "$BASE_URL/incidents.xml.gz"
}

/**
 * Minimale HTTP-client op basis van HttpURLConnection, zodat :core geen
 * externe dependencies nodig heeft en op zowel Android als de JVM draait.
 *
 * Aanroepen doet blocking I/O; op Android dus altijd via Dispatchers.IO
 * (zie ClosuresViewModel in :app).
 *
 * Voor herhaald ophalen (de app ververst zichzelf tijdens het rijden) zijn er
 * de `...IfChanged`-varianten: die vragen de server via `If-None-Match` /
 * `If-Modified-Since` om alleen te antwoorden als er iets veranderd is, en
 * houden bij hoeveel bytes er werkelijk over de verbinding gingen.
 */
class NdwClient(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 60_000,
) {
    /** Zichtbaar binnen de module zodat ValidateFeeds erover kan rapporteren. */
    internal val conditionalCache = ConditionalCache()
    private val totalBytes = AtomicLong(0L)

    /** Wat deze client sinds zijn aanmaak aan netwerkverkeer heeft gekost. */
    val bytesDownloaded: Long get() = totalBytes.get()

    /** Haalt de matrixbordfeed op en parseert die streamend naar [MatrixSignal]s. */
    fun fetchMatrixSignals(url: String = NdwFeeds.MATRIX_SIGNALS): List<MatrixSignal> =
        openStream(url).use(MsiParser::parse)

    /** Haalt de trafficspeed-feed op en parseert die streamend naar [SpeedMeasurement]s. */
    fun fetchSpeedMeasurements(url: String = NdwFeeds.TRAFFIC_SPEED): List<SpeedMeasurement> =
        openStream(url).use(TrafficSpeedParser::parse)

    /**
     * Haalt de configuratietabel met meetlocaties op. Groot bestand dat zelden
     * wijzigt: één keer laden per proces-leven volstaat (zie ClosuresViewModel).
     */
    fun fetchLocationTable(url: String = NdwFeeds.MEASUREMENT_SITES): LocationTable =
        openStream(url).use(MeasurementSiteTableParser::parse)

    /**
     * Als [fetchLocationTable], maar met een kopie op schijf: de tabel is
     * groot (tientallen MB uitgepakt) en verandert zelden, dus downloaden bij
     * elke start kost data en houdt de app de eerste minuut blind.
     *
     * Is [cacheFile] jonger dan [maxAgeMs], dan wordt alleen die gelezen.
     * Anders volgt een download naar een tijdelijk bestand dat pas na succes
     * de oude kopie vervangt; mislukt de download, dan geldt de oude kopie
     * (verouderd is beter dan geen locaties).
     */
    fun fetchLocationTable(
        cacheFile: File,
        maxAgeMs: Long = 7L * 24 * 60 * 60 * 1000,
        url: String = NdwFeeds.MEASUREMENT_SITES,
    ): LocationTable {
        val age = System.currentTimeMillis() - cacheFile.lastModified()
        if (!cacheFile.exists() || age > maxAgeMs) {
            try {
                download(url, cacheFile)
            } catch (e: Exception) {
                if (!cacheFile.exists()) throw e
            }
        }
        return cacheFile.inputStream().buffered().let { decompressed(url, it) }
            .use(MeasurementSiteTableParser::parse)
    }

    /** Slaat [url] ongewijzigd (dus nog gecomprimeerd) op in [target]. */
    fun download(url: String, target: File) {
        val connection = openConnection(url, conditional = false)
        requireSuccess(connection, url)
        target.parentFile?.mkdirs()
        val partial = File(target.path + ".part")
        val counting = CountingInputStream(connection.inputStream)
        counting.use { input -> partial.outputStream().use { input.copyTo(it) } }
        totalBytes.addAndGet(counting.bytesRead)
        if (!partial.renameTo(target)) {
            target.delete()
            if (!partial.renameTo(target)) throw NdwException("Kon $target niet opslaan")
        }
    }

    /** Als [fetchMatrixSignals], maar alleen als de feed gewijzigd is. */
    fun fetchMatrixSignalsIfChanged(url: String = NdwFeeds.MATRIX_SIGNALS): FeedResult<List<MatrixSignal>> =
        fetchIfChanged(url) { MsiParser.parse(it) }

    /** Als [fetchSpeedMeasurements], maar alleen als de feed gewijzigd is. */
    fun fetchSpeedMeasurementsIfChanged(url: String = NdwFeeds.TRAFFIC_SPEED): FeedResult<List<SpeedMeasurement>> =
        fetchIfChanged(url) { TrafficSpeedParser.parse(it) }

    /**
     * Haalt [url] op met de validatie-headers van de vorige keer. Geeft de
     * server 304, dan komt er [FeedResult.NotModified] terug en wordt er niets
     * geparseerd — dat scheelt zowel data als rekentijd.
     */
    fun <T> fetchIfChanged(url: String, parse: (InputStream) -> T): FeedResult<T> {
        val connection = openConnection(url, conditional = true)
        if (connection.responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
            connection.disconnect()
            return FeedResult.NotModified
        }
        requireSuccess(connection, url)
        conditionalCache.remember(
            url = url,
            eTag = connection.getHeaderField("ETag"),
            lastModified = connection.getHeaderField("Last-Modified"),
        )
        val counting = CountingInputStream(connection.inputStream)
        val value = decompressed(url, counting).use(parse)
        totalBytes.addAndGet(counting.bytesRead)
        return FeedResult.Updated(value, counting.bytesRead)
    }

    /** Opent de (gedecomprimeerde) stream van een feed; caller sluit hem. */
    fun openStream(url: String): InputStream {
        val connection = openConnection(url, conditional = false)
        requireSuccess(connection, url)
        return decompressed(url, connection.inputStream)
    }

    private fun openConnection(url: String, conditional: Boolean): HttpURLConnection {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        // De feeds zijn zelf al gzip; transfer-compressie erbovenop levert niets.
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (conditional) {
            conditionalCache.requestHeaders(url).forEach { (name, value) ->
                connection.setRequestProperty(name, value)
            }
        }
        return connection
    }

    private fun requireSuccess(connection: HttpURLConnection, url: String) {
        val code = connection.responseCode
        if (code !in 200..299) {
            connection.disconnect()
            throw NdwException("NDW-feed gaf HTTP $code voor $url")
        }
    }

    private fun decompressed(url: String, raw: InputStream): InputStream =
        if (url.endsWith(".gz")) GZIPInputStream(raw) else raw
}

class NdwException(message: String, cause: Throwable? = null) : Exception(message, cause)
