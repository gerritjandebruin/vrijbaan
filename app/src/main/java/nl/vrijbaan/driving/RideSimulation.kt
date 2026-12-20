package nl.vrijbaan.driving

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

/**
 * Demo-modus: een gesimuleerde rit over de meetpunten van een echte weg, net als de ritsimulatie in de
 * webapp. De route komt van de server (/api/route); [DrivingService] rijdt hem af in plaats van de GPS te
 * volgen, zodat de hele keten (wegkoppeling, rijrichting, borden, snelheden, waarschuwingen) met live
 * gegevens te zien is vanaf de bank.
 *
 * @param carriageway "R" voor oplopende hectometrering, "L" voor aflopende.
 */
data class SimulationRoute(
    val id: String,
    val label: String,
    val road: String,
    val carriageway: String,
    val fromKm: Double,
    val toKm: Double,
) {
    companion object {
        /** Dezelfde routes als in de webapp (web/src/hooks/usePosition.ts). */
        val ALL = listOf(
            SimulationRoute("a2_utrecht", "A2 Amsterdam → Utrecht", "A2", "R", 30.0, 75.0),
            SimulationRoute("a12_denhaag", "A12 Utrecht → Den Haag", "A12", "L", 60.0, 5.0),
            SimulationRoute("a4_amsterdam", "A4 Leiden → Amsterdam", "A4", "L", 40.0, 2.0),
            SimulationRoute("a10_ring", "A10 Ring Amsterdam", "A10", "R", 0.0, 32.0),
        )

        fun byId(id: String?): SimulationRoute? = ALL.firstOrNull { it.id == id }
    }
}

@Serializable
data class RoutePoint(val km: Double, val lat: Double, val lon: Double)

@Serializable
data class RouteResponse(val points: List<RoutePoint> = emptyList())

/** Een positie langs de route: coördinaten, kompasrichting en hectometrering. */
data class SimulatedFix(val latitude: Double, val longitude: Double, val bearing: Double, val km: Double)

/** Kompasrichting van [a] naar [b], in graden (0 = noord, met de klok mee). */
fun bearing(a: RoutePoint, b: RoutePoint): Double {
    val rad = Math.PI / 180
    val dLon = (b.lon - a.lon) * rad
    val y = sin(dLon) * cos(b.lat * rad)
    val x = cos(a.lat * rad) * sin(b.lat * rad) - sin(a.lat * rad) * cos(b.lat * rad) * cos(dLon)
    return (atan2(y, x) / rad + 360) % 360
}

/** Lengte van de route in km, langs de hectometrering. */
fun routeLengthKm(points: List<RoutePoint>): Double =
    if (points.size > 1) abs(points.last().km - points.first().km) else 0.0

/** Positie na [travelledKm] langs de route, geïnterpoleerd tussen twee meetpunten. */
fun pointAt(points: List<RoutePoint>, travelledKm: Double): SimulatedFix? {
    if (points.size < 2) return null
    var left = travelledKm.coerceAtLeast(0.0)
    for (i in 0 until points.size - 1) {
        val a = points[i]
        val b = points[i + 1]
        val length = abs(b.km - a.km)
        if (left <= length || i == points.size - 2) {
            val t = if (length > 0) (left / length).coerceAtMost(1.0) else 0.0
            return SimulatedFix(
                latitude = a.lat + t * (b.lat - a.lat),
                longitude = a.lon + t * (b.lon - a.lon),
                bearing = bearing(a, b),
                km = a.km + t * (b.km - a.km),
            )
        }
        left -= length
    }
    return null
}

/**
 * Stand van de simulatie, zichtbaar voor de schermen.
 *
 * @param route null als de demo-modus uit staat (echte GPS).
 * @param points Leeg zolang de route nog niet van de server binnen is.
 */
data class SimulationState(
    val route: SimulationRoute? = null,
    val points: List<RoutePoint> = emptyList(),
    val travelledKm: Double = 0.0,
    val playing: Boolean = true,
    val speedKmh: Int = 100,
    val error: String? = null,
) {
    val lengthKm: Double get() = routeLengthKm(points)
    val fix: SimulatedFix? get() = pointAt(points, travelledKm)
}

/**
 * Gedeelde toestand van de demo-modus, één per proces: de schermen kiezen een route en bedienen
 * afspelen en terugspoelen, [DrivingService] laadt de route en laat de tijd lopen.
 */
object RideSimulator {
    private val mutableState = MutableStateFlow(SimulationState())
    val state: StateFlow<SimulationState> = mutableState.asStateFlow()

    /** Kiest een route, of null voor echte GPS. Een andere route begint vooraan. */
    fun select(route: SimulationRoute?) = mutableState.update {
        if (it.route?.id == route?.id) it else SimulationState(route = route, speedKmh = it.speedKmh)
    }

    fun togglePlaying() = mutableState.update { it.copy(playing = !it.playing) }

    fun seek(km: Double) = mutableState.update { it.copy(travelledKm = km.coerceIn(0.0, it.lengthKm)) }

    internal fun loaded(route: SimulationRoute, points: List<RoutePoint>) = mutableState.update {
        if (it.route?.id != route.id) it else it.copy(points = points, travelledKm = 0.0, error = null)
    }

    internal fun failed(route: SimulationRoute, message: String) = mutableState.update {
        if (it.route?.id != route.id) it else it.copy(error = message)
    }

    /** Rijdt [seconds] verder als de rit loopt; aan het eind begint hij opnieuw. */
    internal fun tick(seconds: Double) = mutableState.update { advance(it, seconds) }

    internal fun advance(state: SimulationState, seconds: Double): SimulationState {
        if (!state.playing || state.points.size < 2) return state
        val next = state.travelledKm + state.speedKmh * seconds / 3600
        return state.copy(travelledKm = if (next > state.lengthKm) 0.0 else next)
    }
}
