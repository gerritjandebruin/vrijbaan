package nl.vrijbaan.core.geo

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Minimale geografische rekenhulp. Bewust zonder Android-afhankelijkheden
 * (android.location.Location.distanceBetween zou hetzelfde doen, maar dan is
 * deze logica niet meer op de JVM testbaar).
 *
 * Over de schaal van een Nederlandse snelweg is de bolbenadering ruim
 * nauwkeurig genoeg: de fout t.o.v. een ellipsoïde is hier enkele meters op
 * een kilometer, terwijl GPS in de auto zelf al 5-10 m afwijkt.
 */
object Geo {
    private const val EARTH_RADIUS_METERS = 6_371_000.0

    /** Meters per graad breedte; ook gebruikt voor de bounding-box-prefilter. */
    const val METERS_PER_DEGREE_LAT = 111_320.0

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** Kompasrichting van punt 1 naar punt 2, in graden (0 = noord, 90 = oost). */
    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLon = Math.toRadians(lon2 - lon1)
        val y = sin(dLon) * cos(Math.toRadians(lat2))
        val x = cos(Math.toRadians(lat1)) * sin(Math.toRadians(lat2)) -
            sin(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /** Kleinste hoek tussen twee kompasrichtingen (0-180 graden). */
    fun angleDifference(a: Double, b: Double): Double {
        val diff = abs(a - b) % 360.0
        return if (diff > 180.0) 360.0 - diff else diff
    }
}
