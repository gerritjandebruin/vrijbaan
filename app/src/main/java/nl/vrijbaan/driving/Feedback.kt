package nl.vrijbaan.driving

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.annotation.StringRes
import kotlinx.serialization.json.Json
import nl.vrijbaan.R
import nl.vrijbaan.api.FeedbackRequest

/** Snelle keuzes, zodat je niet hoeft te typen; `code` is wat de server verwacht. */
enum class FeedbackCategory(val code: String, @StringRes val label: Int) {
    SIGN("sign", R.string.feedback_sign),
    JAM("jam", R.string.feedback_jam),
    POSITION("position", R.string.feedback_position),
    ALERT("alert", R.string.feedback_alert),
    OTHER("other", R.string.feedback_other),
}

/**
 * Waar je reed en wat de server antwoordde, om met een melding mee te sturen. De dienst schrijft het
 * bij elke positie en elk antwoord; buiten de StateFlow, want de schermen hoeven er niet op te hertekenen.
 */
object FeedbackContext {
    data class Fix(
        val latitude: Double,
        val longitude: Double,
        val accuracyM: Double?,
        val bearing: Double?,
        val speedKmh: Double?,
        val atMs: Long = SystemClock.elapsedRealtime(),
    )

    /** Ouder dan dit gaat niet mee: dan zegt het niets meer over waar de melding over gaat. */
    private const val MAX_AGE_MS = 15 * 60_000L

    @Volatile
    var lastFix: Fix? = null

    @Volatile
    var lastAheadJson: String? = null

    fun request(context: Context, text: String, category: String?): FeedbackRequest {
        val fix = lastFix?.takeIf { SystemClock.elapsedRealtime() - it.atMs < MAX_AGE_MS }
        val ahead = fix?.let { lastAheadJson }?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
        return FeedbackRequest(
            client = "android",
            text = text.trim().take(1000),
            category = category,
            version = appVersion(context),
            lat = fix?.latitude,
            lon = fix?.longitude,
            accuracyM = fix?.accuracyM,
            bearing = fix?.bearing,
            speedKmh = fix?.speedKmh,
            ahead = ahead,
        )
    }

    private fun appVersion(context: Context): String? = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val build = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        "${info.versionName} ($build)"
    }.getOrNull()
}
