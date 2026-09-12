package nl.vrijbaan

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Locatie-updates via de platform-LocationManager.
 *
 * Bewust niet via de fused location provider van Google Play Services: dat
 * zou een extra afhankelijkheid zijn voor winst die hier niet telt. Op een
 * snelweg is GPS nauwkeurig genoeg, en de app hoeft alleen te weten op welke
 * weg en in welke richting je rijdt.
 */
class DeviceLocationProvider(private val context: Context) {

    private val manager: LocationManager? =
        ContextCompat.getSystemService(context, LocationManager::class.java)

    fun hasPermission(): Boolean =
        isGranted(Manifest.permission.ACCESS_FINE_LOCATION) ||
            isGranted(Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun isGranted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /**
     * Stroom van locaties, zolang er verzameld wordt. Begint zo mogelijk met
     * de laatst bekende positie, zodat het scherm niet leeg blijft tot de
     * eerste verse fix binnen is.
     *
     * @param minTimeMs Minimale tijd tussen updates. 5 s is ruim genoeg: bij
     *   100 km/u leg je daarin 140 m af, terwijl meetpunten honderden meters
     *   uit elkaar staan.
     */
    @SuppressLint("MissingPermission")
    fun locationUpdates(minTimeMs: Long = 5_000L, minDistanceMeters: Float = 25f): Flow<Location> =
        callbackFlow {
            val locationManager = manager
            if (locationManager == null || !hasPermission()) {
                close()
                return@callbackFlow
            }

            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    trySend(location)
                }

                // Op API 26-29 zijn deze nog abstract; vanaf API 30 hebben ze
                // een lege standaardimplementatie.
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) = Unit
            }

            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { runCatching { locationManager.isProviderEnabled(it) }.getOrDefault(false) }

            if (providers.isEmpty()) {
                close()
                return@callbackFlow
            }

            providers.asSequence()
                .mapNotNull { runCatching { locationManager.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
                ?.let { trySend(it) }

            providers.forEach { provider ->
                runCatching {
                    locationManager.requestLocationUpdates(
                        provider,
                        minTimeMs,
                        minDistanceMeters,
                        listener,
                        Looper.getMainLooper(),
                    )
                }
            }

            awaitClose { runCatching { locationManager.removeUpdates(listener) } }
        }
}
