package nl.vrijbaan.driving

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.content.ContextCompat

/** De twee meldingskanalen: de vaste melding zolang de app meerijdt, en de waarschuwingen. */
object Notifications {
    const val CHANNEL_DRIVING = "driving"
    const val CHANNEL_ALERTS = "alerts"

    fun createChannels(context: Context) {
        val manager = ContextCompat.getSystemService(context, NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_DRIVING, "Onderweg", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Vaste melding zolang Vrijbaan meekijkt, met wat er vóór je ligt."
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Waarschuwingen", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "File of afgesloten rijstrook vlak vóór je."
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 100, 60, 120)
            },
        )
    }
}
