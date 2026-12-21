package nl.vrijbaan.driving

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import nl.vrijbaan.api.RoadAhead
import nl.vrijbaan.api.SectionControl

sealed interface LocationStatus {
    /** Locatievolgen staat uit, of er is geen toestemming. */
    data object Disabled : LocationStatus

    /** Volgen staat aan, wachten op de eerste positiebepaling. */
    data object Searching : LocationStatus

    /** Positie bekend, maar de server heeft nog geen verkeersgegevens. */
    data object AwaitingData : LocationStatus

    /** Positie bekend, maar geen snelweg in de buurt; wel eventueel een trajectcontrole (N-weg). */
    data class OffRoad(val sections: List<SectionControl> = emptyList()) : LocationStatus

    data class OnRoad(val ahead: RoadAhead) : LocationStatus
}

data class DrivingState(
    val status: LocationStatus = LocationStatus.Disabled,
    /** Wanneer de server de gegevens voor het laatst ververste (epoch-ms). */
    val updatedAt: Long? = null,
    /** Fout van de laatste aanvraag; de vorige weergave blijft dan staan (tunnel, slecht bereik). */
    val error: String? = null,
    val bytes: Long = 0,
    /** Hoe je ervoor staat in de trajectcontrole waar je nu in rijdt; null als je er niet in zit. */
    val section: SectionProgress? = null,
)

/**
 * Gedeelde toestand tussen [DrivingService] (die rijdt mee op de achtergrond) en de schermen. Eén per
 * proces: de dienst schrijft, de UI leest.
 */
object DrivingSession {
    private val mutableState = MutableStateFlow(DrivingState())
    val state: StateFlow<DrivingState> = mutableState.asStateFlow()

    internal fun update(transform: (DrivingState) -> DrivingState) = mutableState.update(transform)

    private val closeRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Vraagt de app zich te sluiten: na de rit, of met Afsluiten in de melding of de kopbalk. */
    val closeRequested: SharedFlow<Unit> = closeRequests.asSharedFlow()

    fun requestClose() {
        closeRequests.tryEmit(Unit)
    }

    internal fun stopped() = mutableState.update { it.copy(status = LocationStatus.Disabled, error = null, section = null) }
}
