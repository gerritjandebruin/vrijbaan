package nl.vrijbaan

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.vrijbaan.core.model.ClosedLane
import nl.vrijbaan.core.model.LaneClosureDetector
import nl.vrijbaan.core.ndw.NdwClient

sealed interface ClosuresUiState {
    data object Idle : ClosuresUiState
    data object Loading : ClosuresUiState
    data class Success(val closures: List<ClosedLane>, val totalSignals: Int) : ClosuresUiState
    data class Error(val message: String) : ClosuresUiState
}

class ClosuresViewModel : ViewModel() {

    private val client = NdwClient()

    var uiState: ClosuresUiState by mutableStateOf(ClosuresUiState.Idle)
        private set

    var roadFilter: String by mutableStateOf("")

    fun refresh() {
        uiState = ClosuresUiState.Loading
        viewModelScope.launch {
            uiState = try {
                val filter = roadFilter.trim().ifEmpty { null }
                val (closures, total) = withContext(Dispatchers.IO) {
                    val signals = client.fetchMatrixSignals()
                    LaneClosureDetector.detect(signals, filter) to signals.size
                }
                ClosuresUiState.Success(closures, total)
            } catch (e: Exception) {
                ClosuresUiState.Error(e.message ?: "Onbekende fout bij ophalen NDW-data")
            }
        }
    }
}
