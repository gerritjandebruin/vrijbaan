package nl.vrijbaan

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.vrijbaan.core.model.Carriageway
import nl.vrijbaan.core.model.ClosedLane
import nl.vrijbaan.core.model.ClosureCorrelator
import nl.vrijbaan.core.model.DirectionTracker
import nl.vrijbaan.core.model.JamDetector
import nl.vrijbaan.core.model.JamWithClosures
import nl.vrijbaan.core.model.LaneClosureDetector
import nl.vrijbaan.core.model.LocationTable
import nl.vrijbaan.core.model.MatrixSignal
import nl.vrijbaan.core.model.PlaceIndex
import nl.vrijbaan.core.model.RoadAhead
import nl.vrijbaan.core.model.RoadAheadBuilder
import nl.vrijbaan.core.model.RoadMatcher
import nl.vrijbaan.core.model.RoadSpeed
import nl.vrijbaan.core.model.TrafficJam
import nl.vrijbaan.core.model.resolveRoadSpeeds
import nl.vrijbaan.core.ndw.NdwClient

sealed interface ClosuresUiState {
    data object Idle : ClosuresUiState
    data object Loading : ClosuresUiState

    /**
     * @param jams Gedetecteerde files, elk met de afsluitingen erin of vlak verderop.
     * @param closures Alle actuele afsluitingen (na wegfilter), ook buiten files.
     */
    data class Success(
        val jams: List<JamWithClosures>,
        val closures: List<ClosedLane>,
        val totalSignals: Int,
        val totalMeasurements: Int,
        /** Aantal locaties in de NDW-configuratietabel; 0 = heuristiek-fallback. */
        val locationTableSize: Int,
    ) : ClosuresUiState

    data class Error(val message: String) : ClosuresUiState
}

sealed interface LocationStatus {
    /** Geen toestemming gegeven, of locatievoorziening uit. */
    data object Disabled : LocationStatus

    /** Toestemming rond, wachten op de eerste positiebepaling. */
    data object Searching : LocationStatus

    /** Positie bekend, maar de NDW-gegevens zijn nog niet opgehaald. */
    data object AwaitingData : LocationStatus

    /** Positie bekend, maar geen weg met meetpunten in de buurt. */
    data object OffRoad : LocationStatus

    data class OnRoad(val ahead: RoadAhead) : LocationStatus
}

class ClosuresViewModel(application: Application) : AndroidViewModel(application) {

    private val client = NdwClient()
    private val jamDetector = JamDetector()
    private val correlator = ClosureCorrelator()
    private val directionTracker = DirectionTracker()
    private val prefs = application.getSharedPreferences("vrijbaan", Context.MODE_PRIVATE)

    /**
     * De configuratietabel staat op schijf (zie [NdwClient.fetchLocationTable])
     * en wordt één keer per proces-leven ingelezen. Mislukt het, dan blijft
     * [LocationTable.EMPTY] staan en draait alles op de MONIBAS-heuristiek;
     * de volgende refresh probeert het opnieuw.
     */
    private var locationTable: LocationTable = LocationTable.EMPTY
    private val locationTableFile = File(application.filesDir, "measurement.xml.gz")

    /** Ruwe laatste meting, zodat een nieuwe GPS-fix geen netwerkverkeer kost. */
    private var lastSignals: List<MatrixSignal> = emptyList()
    private var lastClosures: List<ClosedLane> = emptyList()
    private var lastSpeeds: List<RoadSpeed> = emptyList()
    private var lastJams: List<TrafficJam> = emptyList()
    private var lastSignalCount: Int = 0
    private var lastMeasurementCount: Int = 0

    private var lastFix: Triple<Double, Double, Double?>? = null
    private var matchJob: Job? = null

    /**
     * Laatst betrouwbare kompasrichting. Sta je stil in de file, dan levert
     * GPS geen richting meer; dan houden we de richting van vlak daarvoor vast.
     */
    private var lastBearing: Double? = null

    var uiState: ClosuresUiState by mutableStateOf(ClosuresUiState.Idle)
        private set

    var locationStatus: LocationStatus by mutableStateOf(LocationStatus.Disabled)
        private set

    var roadFilter: String by mutableStateOf("")

    private var trackingState by mutableStateOf(prefs.getBoolean(KEY_TRACKING, true))

    /** Of locatievolgen aan staat. Standaard aan: daar is de app voor. */
    var trackingRequested: Boolean
        get() = trackingState
        set(value) {
            trackingState = value
            prefs.edit().putBoolean(KEY_TRACKING, value).apply()
        }

    private var intervalState by mutableStateOf(prefs.getInt(KEY_INTERVAL, 60))

    /** Verversinterval in seconden; 0 betekent alleen handmatig. */
    var refreshIntervalSeconds: Int
        get() = intervalState
        set(value) {
            intervalState = value
            prefs.edit().putInt(KEY_INTERVAL, value).apply()
        }

    private var lookaheadState by mutableStateOf(prefs.getInt(KEY_LOOKAHEAD, 20))

    /** Hoe ver vooruit de lijst kijkt, in km. */
    var lookaheadKm: Int
        get() = lookaheadState
        set(value) {
            lookaheadState = value
            prefs.edit().putInt(KEY_LOOKAHEAD, value).apply()
            recomputeAhead()
        }

    /**
     * Plaatsnamen langs de weg (knooppunten, afritten) uit de VILD, die de
     * app meedraagt in assets/vild_places.csv. Leeg tot hij geladen is; dan
     * toont de app alleen hectometrering.
     */
    var places: PlaceIndex by mutableStateOf(PlaceIndex.EMPTY)
        private set

    init {
        viewModelScope.launch {
            places = withContext(Dispatchers.IO) {
                runCatching { application.assets.open("vild_places.csv").use(PlaceIndex::parse) }
                    .getOrDefault(PlaceIndex.EMPTY)
            }
        }
    }

    /** Wanneer de gegevens voor het laatst zijn opgehaald (epoch-ms). */
    var lastUpdatedAt: Long? by mutableStateOf(null)
        private set

    /**
     * Fout van de laatste stille verversing. Bewust geen [ClosuresUiState.Error]:
     * onderweg door een tunnel mag een mislukte ronde de weergave niet wissen.
     */
    var lastRefreshError: String? by mutableStateOf(null)
        private set

    /** Of er nu een verversing loopt; voor de draaiende knop in de kopbalk. */
    var isRefreshing: Boolean by mutableStateOf(false)
        private set

    /** Netwerkverkeer sinds het starten van de app, voor de 4G-rekening. */
    var bytesThisSession: Long by mutableStateOf(0L)
        private set

    private suspend fun locationTableOrEmpty(): LocationTable {
        if (locationTable.size == 0) {
            locationTable = runCatching { client.fetchLocationTable(locationTableFile) }
                .getOrDefault(LocationTable.EMPTY)
        }
        return locationTable
    }

    /** Meldt dat toestemming is gegeven; de eerste fix volgt vanzelf. */
    fun onLocationTrackingStarted() {
        if (locationStatus == LocationStatus.Disabled) locationStatus = LocationStatus.Searching
    }

    fun onLocationTrackingStopped() {
        matchJob?.cancel()
        lastFix = null
        lastBearing = null
        directionTracker.reset()
        locationStatus = LocationStatus.Disabled
    }

    /**
     * Nieuwe positiebepaling. Het matchen gaat langs ruim 100.000 meetpunten
     * en hoort dus niet op de hoofdthread; een nog lopende match wordt
     * afgebroken, want alleen de nieuwste positie telt.
     */
    fun onLocation(latitude: Double, longitude: Double, bearingDegrees: Double?) {
        if (bearingDegrees != null) lastBearing = bearingDegrees
        lastFix = Triple(latitude, longitude, bearingDegrees ?: lastBearing)
        recomputeAhead(newFix = true)
    }

    private fun recomputeAhead(newFix: Boolean = false) {
        val (latitude, longitude, bearing) = lastFix ?: return
        if (locationTable.size == 0 || lastUpdatedAt == null) {
            locationStatus = LocationStatus.AwaitingData
            return
        }
        val table = locationTable
        val signals = lastSignals
        val speeds = lastSpeeds
        val builder = RoadAheadBuilder(lookaheadKm = lookaheadKm.toDouble())
        matchJob?.cancel()
        matchJob = viewModelScope.launch {
            val matched = withContext(Dispatchers.Default) {
                RoadMatcher(table).match(latitude, longitude, bearing)
            }
            if (matched == null) {
                if (newFix) directionTracker.reset()
                locationStatus = LocationStatus.OffRoad
                return@launch
            }
            // Het verloop van de hectometrering is de betrouwbaarste bron voor
            // de rijrichting; kompas en dichtstbijzijnde meetpunt zijn de
            // terugval zolang je nog niet ver genoeg gereden hebt.
            val tracked = if (newFix) directionTracker.update(matched) else directionTracker.direction
            val position = if (tracked != Carriageway.UNKNOWN) matched.copy(carriageway = tracked) else matched
            val ahead = withContext(Dispatchers.Default) { builder.build(position, signals, speeds) }
            locationStatus = LocationStatus.OnRoad(ahead)
        }
    }

    /**
     * @param silent Voor automatisch verversen: toont geen laadindicator en
     *   laat bij een fout de bestaande gegevens staan.
     */
    fun refresh(silent: Boolean = false) {
        if (isRefreshing) return
        if (!silent) uiState = ClosuresUiState.Loading
        isRefreshing = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    coroutineScope {
                        val signalsDeferred = async { client.fetchMatrixSignalsIfChanged() }
                        val measurementsDeferred = async { client.fetchSpeedMeasurementsIfChanged() }
                        val tableDeferred = async { locationTableOrEmpty() }
                        val signals = signalsDeferred.await()
                        val measurements = measurementsDeferred.await()
                        val table = tableDeferred.await()

                        // Onveranderde feeds (HTTP 304) leveren niets nieuws op;
                        // dan blijft staan wat we al hadden.
                        signals.valueOrNull()?.let {
                            lastSignals = it
                            lastClosures = LaneClosureDetector.detect(it)
                            lastSignalCount = it.size
                        }
                        measurements.valueOrNull()?.let {
                            lastSpeeds = resolveRoadSpeeds(it, table)
                            lastJams = jamDetector.detect(it, table)
                            lastMeasurementCount = it.size
                        }
                    }
                }
                uiState = buildSuccessState()
                lastUpdatedAt = System.currentTimeMillis()
                lastRefreshError = null
            } catch (e: Exception) {
                val message = e.message ?: "Onbekende fout bij ophalen NDW-data"
                if (silent && uiState is ClosuresUiState.Success) {
                    lastRefreshError = message
                } else {
                    uiState = ClosuresUiState.Error(message)
                }
            }
            isRefreshing = false
            bytesThisSession = client.bytesDownloaded
            // Verse gegevens: de "vóór je"-weergave meteen bijwerken.
            if (locationStatus != LocationStatus.Disabled) recomputeAhead()
        }
    }

    /** Past het wegfilter toe op de laatst opgehaalde gegevens, zonder netwerk. */
    fun applyFilter() {
        if (uiState is ClosuresUiState.Success) uiState = buildSuccessState()
    }

    /** Herbouwt de overzichtsweergave uit de laatst opgehaalde gegevens. */
    private fun buildSuccessState(): ClosuresUiState.Success {
        val filter = roadFilter.trim().ifEmpty { null }
        val closures = lastClosures.filter {
            filter == null || it.location.road.equals(filter, ignoreCase = true)
        }
        val jams = lastJams.filter { filter == null || it.road.equals(filter, ignoreCase = true) }
        return ClosuresUiState.Success(
            jams = correlator.correlate(jams, closures),
            closures = closures,
            totalSignals = lastSignalCount,
            totalMeasurements = lastMeasurementCount,
            locationTableSize = locationTable.size,
        )
    }

    private companion object {
        const val KEY_TRACKING = "tracking"
        const val KEY_INTERVAL = "interval"
        const val KEY_LOOKAHEAD = "lookahead"
    }
}
