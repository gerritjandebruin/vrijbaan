package nl.vrijbaan.driving

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.Locale
import nl.vrijbaan.R

/**
 * Brengt een [Alert] over: als melding met geluid (ook zichtbaar boven Maps of Waze) en, als dat aan
 * staat, uitgesproken. Muziek wordt tijdens het spreken zachter gezet, zoals bij een navigatie-app.
 */
class Announcer(private val context: Context, private val openApp: PendingIntent) {

    private val audioManager = ContextCompat.getSystemService(context, AudioManager::class.java)
    private val notifications = ContextCompat.getSystemService(context, NotificationManager::class.java)
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val speechAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(speechAttributes)
        .build()

    fun start() {
        tts = TextToSpeech(context) { status ->
            val engine = tts ?: return@TextToSpeech
            if (status == TextToSpeech.SUCCESS) {
                engine.language = Locale.forLanguageTag("nl-NL")
                engine.setAudioAttributes(speechAttributes)
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) {
                        audioManager?.abandonAudioFocusRequest(focusRequest)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        audioManager?.abandonAudioFocusRequest(focusRequest)
                    }
                })
                ttsReady = true
            }
        }
    }

    fun stop() {
        tts?.shutdown()
        tts = null
        ttsReady = false
        notifications?.cancel(ALERT_NOTIFICATION_ID)
    }

    fun announce(alert: Alert, speak: Boolean) {
        val notification = NotificationCompat.Builder(context, Notifications.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(alert.title)
            .setContentIntent(openApp)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setTimeoutAfter(120_000)
            .build()
        runCatching { notifications?.notify(ALERT_NOTIFICATION_ID, notification) }

        val engine = tts
        if (speak && engine != null && ttsReady) {
            audioManager?.requestAudioFocus(focusRequest)
            engine.speak(alert.spoken, TextToSpeech.QUEUE_FLUSH, null, alert.id)
        }
    }

    private companion object {
        const val ALERT_NOTIFICATION_ID = 2
    }
}
