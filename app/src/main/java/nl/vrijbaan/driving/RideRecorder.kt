package nl.vrijbaan.driving

import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.vrijbaan.R

/**
 * Diagnosemodus: legt een rit vast als JSON Lines, om hem later na te lopen en na te spelen.
 *
 * Eén regel per gebeurtenis, met `t` (soort) en `ms` (epoch-ms):
 *
 * - `start`: app-build, toestel, serveradres en instellingen;
 * - `fix`: elke locatie van het toestel, met nauwkeurigheid, snelheid, richting en provider, en of de
 *   dienst hem gebruikte (`used`) of waarom niet (`skip`). Dit ziet de server nooit;
 * - `ahead`: de aanvraag (`query`), hoe lang die duurde (`duration_ms`) en het volledige antwoord;
 * - `error`, `alert` (wat er gemeld of gezegd werd) en `mark` (de knop Markeer in de melding: "hier
 *   ging iets mis").
 *
 * Bestanden staan in `Android/data/nl.vrijbaan.app/files/ritten/` (ook met `adb pull` te halen); de
 * laatste [KEEP] blijven bewaard. Een uur rijden is ongeveer 2 MB. Schrijven gebeurt op een eigen
 * thread, zodat de dienst er niet op wacht.
 */
class RideRecorder private constructor(val file: File) {

    private val io = Executors.newSingleThreadExecutor()
    private var writer: Writer? = null

    private fun write(type: String, body: JsonObjectBuilder.() -> Unit) {
        val line = buildJsonObject {
            put("t", type)
            put("ms", System.currentTimeMillis())
            body()
        }.toString()
        io.execute {
            runCatching {
                val out = writer ?: file.bufferedWriter().also { writer = it }
                out.write(line)
                out.write("\n")
                // Elke regel meteen weg: een rit eindigt vaak met een app die gekild wordt.
                out.flush()
            }
        }
    }

    fun fix(location: Location, used: Boolean, skip: String? = null) = write("fix") {
        put("lat", location.latitude)
        put("lon", location.longitude)
        if (location.hasAccuracy()) put("accuracy_m", location.accuracy)
        if (location.hasSpeed()) put("speed_ms", location.speed)
        if (location.hasBearing()) put("bearing", location.bearing)
        put("provider", location.provider)
        put("fix_age_ms", (android.os.SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000)
        put("used", used)
        skip?.let { put("skip", it) }
    }

    fun ahead(query: String, durationMs: Long, body: String) = write("ahead") {
        put("query", query)
        put("duration_ms", durationMs)
        put("response", runCatching { Json.parseToJsonElement(body) }.getOrElse { JsonPrimitive(body) })
    }

    fun error(query: String?, message: String) = write("error") {
        query?.let { put("query", it) }
        put("message", message)
    }

    fun alert(text: String, spoken: Boolean) = write("alert") {
        put("text", text)
        put("spoken", spoken)
    }

    fun mark() = write("mark") {}

    fun close() {
        io.execute { runCatching { writer?.close() } }
        io.shutdown()
    }

    companion object {
        private const val KEEP = 30

        fun directory(context: Context): File =
            File(context.getExternalFilesDir(null) ?: context.filesDir, "ritten")

        /** Begint een nieuw bestand; ruimt de oudste op als er meer dan [KEEP] zijn. */
        fun start(context: Context, settings: Map<String, JsonElement>): RideRecorder {
            val dir = directory(context).apply { mkdirs() }
            dir.listFiles { f -> f.name.endsWith(".jsonl") }
                ?.sortedByDescending { it.name }
                ?.drop(KEEP - 1)
                ?.forEach { it.delete() }
            val name = SimpleDateFormat("'rit-'yyyy-MM-dd-HHmmss'.jsonl'", Locale.ROOT).format(Date())
            val recorder = RideRecorder(File(dir, name))
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            recorder.write("start") {
                @Suppress("DEPRECATION")
                put("build", if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong())
                put("version", info.versionName)
                put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
                put("android", Build.VERSION.SDK_INT)
                settings.forEach { (k, v) -> put(k, v) }
            }
            return recorder
        }

        /** Opgenomen ritten, nieuwste eerst. */
        fun recordings(context: Context): List<File> =
            directory(context).listFiles { f -> f.name.endsWith(".jsonl") }
                ?.sortedByDescending { it.name }
                .orEmpty()

        /** Deelt een opname via het deelmenu (Synology Drive, mail, …). */
        fun share(context: Context, file: File) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.ritten", file)
            val send = Intent(Intent.ACTION_SEND)
                .setType("application/json")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, "Vrijbaan ${file.name}")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(
                Intent.createChooser(send, context.getString(R.string.diagnostics_share))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
