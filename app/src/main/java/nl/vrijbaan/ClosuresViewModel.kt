package nl.vrijbaan

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import nl.vrijbaan.api.Closure
import nl.vrijbaan.api.Health
import nl.vrijbaan.api.Jam
import nl.vrijbaan.api.Overview
import nl.vrijbaan.api.VrijbaanApi

sealed interface ClosuresUiState {
    data object Idle : ClosuresUiState
    data object Loading : ClosuresUiState

    /**
     * @param jams Files, elk met de afsluitingen erin of vlak verderop.
     * @param closures Alle actuele afsluitingen (na wegfilter), ook buiten files.
     */
    data class Success(
        val jams: List<Jam>,
        val closures: List<Closure>,
        /** Rijkswegen die nu dicht zijn of binnen een etmaal dichtgaan (planning Rijkswaterstaat). */
        val planned: List<nl.vrijbaan.api.PlannedClosure> = emptyList(),
        val totalSignals: Int,
        val totalMeasurements: Int,
    ) : ClosuresUiState

    data class Error(val message: String) : ClosuresUiState
}

/**
 * Het landelijke overzicht en de instellingen. Wat er vóór je ligt komt niet hier vandaan maar uit
 * [nl.vrijbaan.driving.DrivingSession], die de achtergronddienst bijhoudt.
 */
class ClosuresViewModel(application: Application) : AndroidViewModel(application) {

    private val settings = Settings(application)
    private var api = VrijbaanApi(settings.serverUrl)

    var uiState: ClosuresUiState by mutableStateOf(ClosuresUiState.Idle)
        private set

    var roadFilter: String by mutableStateOf("")

    var trackingRequested: Boolean by mutableStateOf(settings.tracking)
        private set

    fun setTracking(value: Boolean) {
        settings.tracking = value
        trackingRequested = value
    }

    /** Leest de instelling opnieuw; de stopknop in de melding zet hem buiten de app om uit. */
    fun syncTracking() {
        trackingRequested = settings.tracking
    }

    private var lookaheadState by mutableStateOf(settings.lookaheadKm)
    var lookaheadKm: Int
        get() = lookaheadState
        set(value) {
            lookaheadState = value
            settings.lookaheadKm = value
        }

    private var autoCloseState by mutableStateOf(settings.autoClose)
    var autoClose: Boolean
        get() = autoCloseState
        set(value) {
            autoCloseState = value
            settings.autoClose = value
        }

    private var alertsState by mutableStateOf(settings.alerts)
    var alerts: Boolean
        get() = alertsState
        set(value) {
            alertsState = value
            settings.alerts = value
        }

    private var speechState by mutableStateOf(settings.speech)
    var speech: Boolean
        get() = speechState
        set(value) {
            speechState = value
            settings.speech = value
        }

    private var diagnosticsState by mutableStateOf(settings.diagnostics)
    var diagnostics: Boolean
        get() = diagnosticsState
        set(value) {
            diagnosticsState = value
            settings.diagnostics = value
        }

    private var simulationState by mutableStateOf(settings.simulationRoute)

    /** Demo-modus: id van de gesimuleerde route, of null voor echte GPS. De rijdienst pakt het meteen op. */
    var simulationRoute: String?
        get() = simulationState
        set(value) {
            simulationState = value
            settings.simulationRoute = value
            nl.vrijbaan.driving.RideSimulator.select(nl.vrijbaan.driving.SimulationRoute.byId(value))
        }

    init {
        nl.vrijbaan.driving.RideSimulator.select(nl.vrijbaan.driving.SimulationRoute.byId(settings.simulationRoute))
    }

    private var serverState by mutableStateOf(settings.serverUrl)
    var serverUrl: String
        get() = serverState
        set(value) {
            serverState = value
            settings.serverUrl = value
            api = VrijbaanApi(settings.serverUrl)
        }

    /** Wanneer de server het overzicht voor het laatst ververste (epoch-ms). */
    var lastUpdatedAt: Long? by mutableStateOf(null)
        private set

    /** Fout van de laatste stille verversing; de bestaande gegevens blijven dan staan. */
    var lastRefreshError: String? by mutableStateOf(null)
        private set

    var isRefreshing: Boolean by mutableStateOf(false)
        private set

    val bytesThisSession: Long get() = api.bytesDownloaded

    /**
     * @param silent Voor automatisch verversen: toont geen laadindicator en laat bij een fout de
     *   bestaande gegevens staan.
     */
    suspend fun sendFeedback(text: String, category: nl.vrijbaan.driving.FeedbackCategory?): Result<String> =
        runCatching { api.feedback(nl.vrijbaan.driving.FeedbackContext.request(getApplication(), text, category?.code)) }

    fun refresh(silent: Boolean = false) {
        if (isRefreshing) return
        if (!silent) uiState = ClosuresUiState.Loading
        isRefreshing = true
        viewModelScope.launch {
            try {
                val (overview, health) = coroutineScope {
                    val overview = async { api.overview() }
                    val health = async { runCatching { api.health() }.getOrNull() }
                    overview.await() to health.await()
                }
                lastOverview = overview
                health?.let { lastHealth = it }
                uiState = buildSuccessState()
                lastUpdatedAt = overview.updatedAt?.let { (it * 1000).toLong() }
                lastRefreshError = null
            } catch (e: Exception) {
                val message = e.message ?: "Server niet bereikbaar"
                if (silent && uiState is ClosuresUiState.Success) {
                    lastRefreshError = message
                } else {
                    uiState = ClosuresUiState.Error(message)
                }
            }
            isRefreshing = false
        }
    }

    private var lastOverview: Overview? = null
    private var lastHealth: Health? = null

    /** Past het wegfilter toe op het laatst opgehaalde overzicht, zonder netwerk. */
    fun applyFilter() {
        if (uiState is ClosuresUiState.Success) uiState = buildSuccessState()
    }

    private fun buildSuccessState(): ClosuresUiState.Success {
        val filter = roadFilter.trim().ifEmpty { null }
        val overview = lastOverview ?: Overview()
        return ClosuresUiState.Success(
            jams = overview.jams.filter { filter == null || it.road.equals(filter, ignoreCase = true) },
            closures = overview.closures.filter { filter == null || it.road.equals(filter, ignoreCase = true) },
            planned = overview.planned.filter { filter == null || it.road.equals(filter, ignoreCase = true) },
            totalSignals = lastHealth?.signals ?: 0,
            totalMeasurements = lastHealth?.measurements ?: 0,
        )
    }
}
