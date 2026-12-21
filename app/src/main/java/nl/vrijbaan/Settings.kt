package nl.vrijbaan

import android.content.Context
import nl.vrijbaan.api.VrijbaanApi

/** Instellingen, gedeeld door de schermen en [nl.vrijbaan.driving.DrivingService]. */
class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("vrijbaan", Context.MODE_PRIVATE)

    /** Of locatievolgen aan staat. Standaard aan: daar is de app voor. */
    var tracking: Boolean
        get() = prefs.getBoolean(KEY_TRACKING, true)
        set(value) = prefs.edit().putBoolean(KEY_TRACKING, value).apply()

    /** Of de app zichzelf afsluit als de autorit voorbij is (zie [nl.vrijbaan.driving.RideEndDetector]). */
    var autoClose: Boolean
        get() = prefs.getBoolean(KEY_AUTO_CLOSE, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_CLOSE, value).apply()

    /** Hoe ver vooruit de lijst kijkt, in km. */
    var lookaheadKm: Int
        get() = prefs.getInt(KEY_LOOKAHEAD, 20)
        set(value) = prefs.edit().putInt(KEY_LOOKAHEAD, value).apply()

    /** Of de app bij een file of afsluiting vóór je waarschuwt (melding met geluid). */
    var alerts: Boolean
        get() = prefs.getBoolean(KEY_ALERTS, true)
        set(value) = prefs.edit().putBoolean(KEY_ALERTS, value).apply()

    /** Of die waarschuwing ook wordt uitgesproken. */
    var speech: Boolean
        get() = prefs.getBoolean(KEY_SPEECH, true)
        set(value) = prefs.edit().putBoolean(KEY_SPEECH, value).apply()

    /** Diagnosemodus: elke rit vastleggen (zie [nl.vrijbaan.driving.RideRecorder]). */
    var diagnostics: Boolean
        get() = prefs.getBoolean(KEY_DIAGNOSTICS, false)
        set(value) = prefs.edit().putBoolean(KEY_DIAGNOSTICS, value).apply()

    /** Demo-modus: id van een [nl.vrijbaan.driving.SimulationRoute], of null voor echte GPS. */
    var simulationRoute: String?
        get() = prefs.getString(KEY_SIMULATION, null)
        set(value) = prefs.edit().putString(KEY_SIMULATION, value).apply()

    var serverUrl: String
        get() = prefs.getString(KEY_SERVER, null)?.takeIf { it.isNotBlank() } ?: VrijbaanApi.DEFAULT_BASE_URL
        set(value) = prefs.edit().putString(KEY_SERVER, value.trim()).apply()

    private companion object {
        const val KEY_TRACKING = "tracking"
        const val KEY_AUTO_CLOSE = "auto_close"
        const val KEY_LOOKAHEAD = "lookahead"
        const val KEY_ALERTS = "alerts"
        const val KEY_SPEECH = "speech"
        const val KEY_SERVER = "server"
        const val KEY_DIAGNOSTICS = "diagnostics"
        const val KEY_SIMULATION = "simulation"
    }
}
