package nl.vrijbaan.api

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Client voor de Vrijbaan-server. Bewust met [HttpURLConnection]: een paar kleine GET's per minuut
 * rechtvaardigen geen HTTP-bibliotheek.
 */
class VrijbaanApi(baseUrl: String = DEFAULT_BASE_URL) {

    private val baseUrl = baseUrl.trimEnd('/')
    private val bytes = AtomicLong()

    /** Bytes over de lijn sinds het aanmaken van deze client, voor de 4G-rekening. */
    val bytesDownloaded: Long get() = bytes.get()

    /**
     * Voor de diagnosemodus: na elke aanvraag het pad met query, de duur en de ruwe tekst van het
     * antwoord, of de fout (dan is de tekst null).
     */
    /** Het ruwe laatste antwoord van /api/ahead, om met feedback mee te sturen. */
    @Volatile
    var lastAheadBody: String? = null
        private set

    @Volatile
    var trace: ((pathAndQuery: String, durationMs: Long, body: String?, error: String?) -> Unit)? = null

    suspend fun ahead(
        latitude: Double,
        longitude: Double,
        bearing: Double?,
        lookaheadKm: Int,
        tracker: Tracker?,
    ): AheadResponse = get(
        "/api/ahead",
        "lat" to "%.6f".format(Locale.ROOT, latitude),
        "lon" to "%.6f".format(Locale.ROOT, longitude),
        "bearing" to bearing?.let { "%.0f".format(Locale.ROOT, ((it % 360) + 360) % 360) },
        "lookahead" to lookaheadKm.toString(),
        "road" to tracker?.road,
        "anchor_km" to tracker?.takeIf { it.road != null }?.anchorKm?.toString(),
        "direction" to tracker?.takeIf { it.road != null }?.direction?.let { CARRIAGEWAY_CODES[it] },
    )

    suspend fun overview(road: String? = null): Overview =
        get("/api/overview", "road" to road?.trim()?.ifEmpty { null })

    suspend fun health(): Health = get("/api/health")

    /** Meetpunten langs een weg in rijrichting, voor de demo-modus ([nl.vrijbaan.driving.RideSimulator]). */
    suspend fun route(road: String, carriageway: String, fromKm: Double, toKm: Double): nl.vrijbaan.driving.RouteResponse = get(
        "/api/route",
        "road" to road,
        "carriageway" to carriageway,
        "from_km" to fromKm.toString(),
        "to_km" to toKm.toString(),
    )

    /** Stuurt een melding; geeft het id dat de server eraan gaf. */
    suspend fun feedback(request: FeedbackRequest): String = withContext(Dispatchers.IO) {
        val connection = URL("$baseUrl/api/feedback").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.outputStream.use { it.write(json.encodeToString(FeedbackRequest.serializer(), request).toByteArray()) }
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_CREATED) throw IOException("Server gaf HTTP $code")
            val body = connection.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
            json.decodeFromString(FeedbackReply.serializer(), body).id
        } finally {
            connection.disconnect()
        }
    }

    private suspend inline fun <reified T> get(path: String, vararg params: Pair<String, String?>): T {
        val text = fetch(path, params.toList())
        return json.decodeFromString<T>(text)
    }

    private suspend fun fetch(path: String, params: List<Pair<String, String?>>): String =
        withContext(Dispatchers.IO) {
            val query = params
                .filter { it.second != null }
                .joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
            val pathAndQuery = path + if (query.isEmpty()) "" else "?$query"
            val url = URL(baseUrl + pathAndQuery)
            val started = System.nanoTime()
            val elapsed = { (System.nanoTime() - started) / 1_000_000 }
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("Accept-Encoding", "gzip")
                val code = connection.responseCode
                if (code != HttpURLConnection.HTTP_OK) throw IOException("Server gaf HTTP $code")
                val raw = connection.inputStream.use { it.readBytes() }
                bytes.addAndGet(raw.size.toLong())
                val body = if (connection.contentEncoding.equals("gzip", ignoreCase = true)) {
                    GZIPInputStream(raw.inputStream()).use { it.readBytes() }
                } else {
                    raw
                }
                body.toString(Charsets.UTF_8).also {
                    if (path == "/api/ahead") lastAheadBody = it
                    trace?.invoke(pathAndQuery, elapsed(), it, null)
                }
            } catch (e: Exception) {
                trace?.invoke(pathAndQuery, elapsed(), null, e.message ?: e.javaClass.simpleName)
                throw e
            } finally {
                connection.disconnect()
            }
        }

    companion object {
        const val DEFAULT_BASE_URL = "https://vrijbaan.debruinhoegee.nl"

        val json = Json {
            ignoreUnknownKeys = true
            // Een bordwaarde die deze versie nog niet kent, wordt de standaardwaarde (UNKNOWN).
            coerceInputValues = true
        }

        private val CARRIAGEWAY_CODES = mapOf(
            Carriageway.RIGHT to "R",
            Carriageway.LEFT to "L",
            Carriageway.UNKNOWN to "?",
        )
    }
}
