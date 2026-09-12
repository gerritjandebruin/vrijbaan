package nl.vrijbaan

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.vrijbaan.core.model.AheadClosure
import nl.vrijbaan.core.model.AheadFinder
import nl.vrijbaan.core.model.AheadJam
import nl.vrijbaan.core.model.ClosedLane
import nl.vrijbaan.core.model.ClosureCorrelator
import nl.vrijbaan.core.model.JamDetector
import nl.vrijbaan.core.model.JamWithClosures
import nl.vrijbaan.core.model.LaneClosureDetector
import nl.vrijbaan.core.model.LocationTable
import nl.vrijbaan.core.model.RoadMatcher
import nl.vrijbaan.core.model.RoadPosition
import nl.vrijbaan.core.model.TrafficJam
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

/** Wat er vóór je ligt op de weg waar je nu rijdt. */
data class AheadState(
    val position: RoadPosition,
    val closures: List<AheadClosure>,
    val jams: List<AheadJam>,
)

sealed interface LocationStatus {
    /** Geen toestemming gegeven, of locatievoorziening uit. */
    data object Disabled : LocationStatus

    /** Toestemming rond, wachten op de eerste positiebepaling. */
    data object Searching : LocationStatus

    /** Positie bekend, maar de NDW-gegevens zijn nog niet opgehaald. */
    data object AwaitingData : LocationStatus

    /** Positie bekend, maar geen weg met meetpunten in de buurt. */
    data object OffRoad : LocationStatus

    data class OnRoad(val ahead: AheadState) : LocationStatus
}

class ClosuresViewModel : ViewModel() {

    private val client = NdwClient()
    private val jamDetector = JamDetector()
    private val correlator = ClosureCorrelator()
    private val aheadFinder = AheadFinder()

    /**
     * De configuratietabel is groot en verandert zelden: één keer per
     * proces-leven laden volstaat. Mislukt het (offline, feed-storing), dan
     * blijft [LocationTable.EMPTY] staan en draait alles op de
     * MONIBAS-heuristiek; de volgende refresh probeert het opnieuw.
     */
    private var locationTable: LocationTable = LocationTable.EMPTY

    /** Ruwe laatste meting, zodat een nieuwe GPS-fix geen netwerkverkeer kost. */
    private var lastClosures: List<ClosedLane> = emptyList()
    private var lastJams: List<TrafficJam> = emptyList()

    private var lastFix: Triple<Double, Double, Double?>? = null
    private var matchJob: Job? = null

    /**
     * Laatst betrouwbare kompasrichting. Sta je stil in de file, dan levert
     * GPS geen richting meer — juist dan wil je nog steeds weten wat er vóór
     * je ligt, dus houden we de richting van vlak daarvoor vast.
     */
    private var lastBearing: Double? = null

    var uiState: ClosuresUiState by mutableStateOf(ClosuresUiState.Idle)
        private set

    var locationStatus: LocationStatus by mutableStateOf(LocationStatus.Disabled)
        private set

    var roadFilter: String by mutableStateOf("")

    /** Of de gebruiker locatievolgen heeft aangezet; overleeft schermrotatie. */
    var trackingRequested: Boolean by mutableStateOf(false)

    private suspend fun locationTableOrEmpty(): LocationTable {
        if (locationTable.size == 0) {
            locationTable = runCatching { client.fetchLocationTable() }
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
        recomputeAhead()
    }

    private fun recomputeAhead() {
        val (latitude, longitude, bearing) = lastFix ?: return
        if (locationTable.size == 0) {
            locationStatus = LocationStatus.AwaitingData
            return
        }
        matchJob?.cancel()
        matchJob = viewModelScope.launch {
            val position = withContext(Dispatchers.Default) {
                RoadMatcher(locationTable).match(latitude, longitude, bearing)
            }
            locationStatus = if (position == null) {
                LocationStatus.OffRoad
            } else {
                LocationStatus.OnRoad(
                    AheadState(
                        position = position,
                        closures = aheadFinder.closuresAhead(position, lastClosures),
                        jams = aheadFinder.jamsAhead(position, lastJams),
                    ),
                )
            }
        }
    }

    fun refresh() {
        uiState = ClosuresUiState.Loading
        viewModelScope.launch {
            uiState = try {
                val filter = roadFilter.trim().ifEmpty { null }
                withContext(Dispatchers.IO) {
                    coroutineScope {
                        val signalsDeferred = async { client.fetchMatrixSignals() }
                        val measurementsDeferred = async { client.fetchSpeedMeasurements() }
                        val tableDeferred = async { locationTableOrEmpty() }
                        val signals = signalsDeferred.await()
                        val measurements = measurementsDeferred.await()
                        val table = tableDeferred.await()

                        // Ongefilterd bewaren: de "voor je"-weergave filtert zelf
                        // op de weg waar je rijdt, los van het tekstfilter.
                        lastClosures = LaneClosureDetector.detect(signals)
                        lastJams = jamDetector.detect(measurements, table)

                        val closures = LaneClosureDetector.detect(signals, filter)
                        val jams = lastJams
                            .filter { filter == null || it.road.equals(filter, ignoreCase = true) }
                        ClosuresUiState.Success(
                            jams = correlator.correlate(jams, closures),
                            closures = closures,
                            totalSignals = signals.size,
                            totalMeasurements = measurements.size,
                            locationTableSize = table.size,
                        )
                    }
                }
            } catch (e: Exception) {
                ClosuresUiState.Error(e.message ?: "Onbekende fout bij ophalen NDW-data")
            }
            // Verse gegevens: de "voor je"-weergave meteen bijwerken.
            if (locationStatus != LocationStatus.Disabled) recomputeAhead()
        }
    }
}
