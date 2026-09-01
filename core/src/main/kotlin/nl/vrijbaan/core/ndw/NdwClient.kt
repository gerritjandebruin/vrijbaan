package nl.vrijbaan.core.ndw

import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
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
 */
class NdwClient(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 60_000,
) {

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

    /** Opent de (gedecomprimeerde) stream van een feed; caller sluit hem. */
    fun openStream(url: String): InputStream {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.setRequestProperty("Accept-Encoding", "identity")
        val code = connection.responseCode
        if (code !in 200..299) {
            connection.disconnect()
            throw NdwException("NDW-feed gaf HTTP $code voor $url")
        }
        val raw = connection.inputStream
        return if (url.endsWith(".gz")) GZIPInputStream(raw) else raw
    }
}

class NdwException(message: String, cause: Throwable? = null) : Exception(message, cause)
