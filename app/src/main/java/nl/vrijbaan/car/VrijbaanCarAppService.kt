package nl.vrijbaan.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import nl.vrijbaan.DeviceLocationProvider
import nl.vrijbaan.Settings
import nl.vrijbaan.driving.DrivingService
import nl.vrijbaan.driving.DrivingSession
import nl.vrijbaan.driving.LocationStatus

/**
 * Ingang voor Android Auto. De auto start deze dienst; de sessie zet [DrivingService] aan (als die nog
 * niet meerijdt) en toont [AheadScreen].
 */
class VrijbaanCarAppService : CarAppService() {

    override fun createHostValidator(): HostValidator =
        // Een debug-build (zoals de APK uit GitHub) laat elke host toe, ook de Desktop Head Unit; een
        // release-build alleen de bekende hosts van Google en de autofabrikanten.
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }

    override fun onCreateSession(): Session = VrijbaanSession()
}

class VrijbaanSession : Session() {

    private var notRiding: NotRiding? = null

    override fun onCreateScreen(intent: Intent): Screen {
        startRiding()
        return AheadScreen(carContext) { notRiding }
    }

    private fun startRiding() {
        if (DrivingSession.state.value.status != LocationStatus.Disabled) return
        if (!DeviceLocationProvider(carContext).hasPermission()) {
            notRiding = NotRiding.NO_PERMISSION
            return
        }
        // Wie in de auto Vrijbaan opent, wil meerijden; ook op de telefoon staat het dan aan.
        Settings(carContext).tracking = true
        notRiding = if (runCatching { DrivingService.start(carContext) }.isSuccess) null else NotRiding.START_REFUSED
    }
}
