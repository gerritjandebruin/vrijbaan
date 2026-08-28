package nl.vrijbaan

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.vrijbaan.core.model.ClosedLane
import nl.vrijbaan.core.model.ClosureCorrelator
import nl.vrijbaan.core.model.JamDetector
import nl.vrijbaan.core.model.JamWithClosures
import nl.vrijbaan.core.model.LaneClosureDetector
import nl.vrijbaan.core.model.LocationTable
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

class ClosuresViewModel : ViewModel() {

    private val client = NdwClient()
    private val jamDetector = JamDetector()
    private val correlator = ClosureCorrelator()

    /**
     * De configuratietabel is groot en verandert zelden: één keer per
     * proces-leven laden volstaat. Mislukt het (offline, feed-storing), dan
     * blijft [LocationTable.EMPTY] staan en draait alles op de
     * MONIBAS-heuristiek; de volgende refresh probeert het opnieuw.
     */
    private var locationTable: LocationTable = LocationTable.EMPTY

    private suspend fun locationTableOrEmpty(): LocationTable {
        if (locationTable.size == 0) {
            locationTable = runCatching { client.fetchLocationTable() }
                .getOrDefault(LocationTable.EMPTY)
        }
        return locationTable
    }

    var uiState: ClosuresUiState by mutableStateOf(ClosuresUiState.Idle)
        private set

    var roadFilter: String by mutableStateOf("")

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

                        val closures = LaneClosureDetector.detect(signals, filter)
                        val jams = jamDetector.detect(measurements, table)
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
        }
    }
}
