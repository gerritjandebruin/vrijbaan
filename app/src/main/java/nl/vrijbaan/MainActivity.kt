package nl.vrijbaan

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import nl.vrijbaan.core.model.Carriageway
import nl.vrijbaan.core.model.ClosedLane
import nl.vrijbaan.core.model.JamWithClosures
import nl.vrijbaan.core.model.RoadPosition
import nl.vrijbaan.core.model.SignalAspect

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                VrijbaanApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VrijbaanApp(viewModel: ClosuresViewModel = viewModel()) {
    val context = LocalContext.current
    val locationProvider = remember(context) { DeviceLocationProvider(context) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        viewModel.trackingRequested = granted.values.any { it }
    }

    LaunchedEffect(viewModel.trackingRequested) {
        if (viewModel.trackingRequested && locationProvider.hasPermission()) {
            viewModel.onLocationTrackingStarted()
            locationProvider.locationUpdates().collect { location ->
                viewModel.onLocation(
                    latitude = location.latitude,
                    longitude = location.longitude,
                    // Een kompasrichting bij (bijna) stilstand is ruis; de
                    // ViewModel houdt dan de laatste bruikbare richting vast.
                    bearingDegrees = if (location.hasBearing() && location.speed > 1f) {
                        location.bearing.toDouble()
                    } else {
                        null
                    },
                )
            }
        } else if (!viewModel.trackingRequested) {
            viewModel.onLocationTrackingStopped()
        }
    }

    // Laat "… geleden" meelopen zonder dat er iets ververst hoeft te worden.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(10_000)
            now = System.currentTimeMillis()
        }
    }

    // Automatisch verversen loopt alleen zolang het scherm zichtbaar is;
    // in je zak hoeft de app geen data te verbruiken.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(viewModel.refreshIntervalSeconds) {
        val seconds = viewModel.refreshIntervalSeconds
        if (seconds <= 0) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                // Meteen verversen bij inschakelen en bij terugkeren uit de
                // achtergrond, maar alleen als wat er staat al verlopen is —
                // anders kijk je na het wisselen van app naar oude borden.
                val updatedAt = viewModel.lastUpdatedAt
                val age = updatedAt?.let { System.currentTimeMillis() - it }
                if (age == null || age >= seconds * 1_000L) {
                    viewModel.refresh(silent = updatedAt != null)
                }
                delay(seconds * 1_000L)
            }
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name)) }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = viewModel.roadFilter,
                    onValueChange = { viewModel.roadFilter = it },
                    label = { Text(stringResource(R.string.road_filter_label)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { viewModel.refresh() }) {
                    Text(stringResource(R.string.refresh))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Switch(
                    checked = viewModel.trackingRequested,
                    onCheckedChange = { wanted ->
                        if (wanted && !locationProvider.hasPermission()) {
                            permissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                ),
                            )
                        } else {
                            viewModel.trackingRequested = wanted
                        }
                    },
                )
                Text(stringResource(R.string.use_location))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.auto_refresh), style = MaterialTheme.typography.bodyMedium)
                listOf(
                    0 to R.string.interval_off,
                    60 to R.string.interval_1min,
                    120 to R.string.interval_2min,
                    300 to R.string.interval_5min,
                ).forEach { (seconds, label) ->
                    FilterChip(
                        selected = viewModel.refreshIntervalSeconds == seconds,
                        onClick = { viewModel.refreshIntervalSeconds = seconds },
                        label = { Text(stringResource(label)) },
                    )
                }
            }

            Text(
                freshnessLabel(viewModel.lastUpdatedAt, now, viewModel.bytesThisSession),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            viewModel.lastRefreshError?.let { error ->
                Text(
                    stringResource(R.string.refresh_failed, error),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (viewModel.trackingRequested) {
                AheadSection(viewModel.locationStatus)
            }

            when (val state = viewModel.uiState) {
                ClosuresUiState.Idle -> Text(
                    "Druk op ‘${stringResource(R.string.refresh)}’ om de actuele verkeersdata op te halen.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                ClosuresUiState.Loading -> Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.loading))
                }
                is ClosuresUiState.Error -> Text(
                    state.message,
                    color = MaterialTheme.colorScheme.error,
                )
                is ClosuresUiState.Success -> ResultList(state)
            }
        }
    }
}

/** De kernvraag: wat ligt er vóór mij op deze weg? */
@Composable
private fun AheadSection(status: LocationStatus) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.ahead_header), style = MaterialTheme.typography.titleMedium)
            when (status) {
                LocationStatus.Disabled -> Text(stringResource(R.string.location_denied))
                LocationStatus.Searching -> Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.location_searching))
                }
                LocationStatus.AwaitingData -> Text(stringResource(R.string.location_awaiting_data))
                LocationStatus.OffRoad -> Text(stringResource(R.string.location_off_road))
                is LocationStatus.OnRoad -> AheadDetails(status.ahead)
            }
        }
    }
}

@Composable
private fun AheadDetails(ahead: AheadState) {
    Text(positionLabel(ahead.position), style = MaterialTheme.typography.headlineSmall)

    ahead.jams.take(2).forEach { aheadJam ->
        val jam = aheadJam.jam
        val prefix = if (aheadJam.isAlreadyInJam) {
            stringResource(R.string.in_jam)
        } else {
            "${stringResource(R.string.jam_ahead)} over ${formatDistance(aheadJam.distanceKm)}"
        }
        Text(
            "$prefix — ${"%.0f".format(jam.averageSpeedKmh)} km/u over ${formatDistance(jam.lengthKm)}",
            style = MaterialTheme.typography.bodyLarge,
        )
    }

    if (ahead.closures.isEmpty()) {
        Text(stringResource(R.string.nothing_ahead), style = MaterialTheme.typography.bodyLarge)
    } else {
        ahead.closures.take(3).forEach { aheadClosure ->
            val lane = aheadClosure.closure.location.lane
            Text(
                "${aspectLabel(aheadClosure.closure)} over ${formatDistance(aheadClosure.distanceKm)}" +
                    (lane?.let { " — rijstrook $it" } ?: ""),
                style = MaterialTheme.typography.bodyLarge,
                color = if (aheadClosure.closure.isHardClosure) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
}

private fun positionLabel(position: RoadPosition): String = buildString {
    append(position.road)
    when (position.carriageway) {
        Carriageway.RIGHT -> append(" rechts")
        Carriageway.LEFT -> append(" links")
        Carriageway.UNKNOWN -> Unit
    }
    append(" · km ")
    append("%.1f".format(position.kilometer))
}

private fun formatDistance(km: Double): String =
    if (km < 1.0) "%.0f m".format(km * 1000) else "%.1f km".format(km)

@Composable
private fun ColumnScope.ResultList(state: ClosuresUiState.Success) {
    val locationSource = if (state.locationTableSize > 0) {
        "locaties via NDW-tabel (${state.locationTableSize})"
    } else {
        "locaties via heuristiek"
    }
    Text(
        "${state.jams.size} files · ${state.closures.size} afsluitingen · " +
            "${state.totalMeasurements} meetpunten · ${state.totalSignals} borden · $locationSource",
        style = MaterialTheme.typography.labelMedium,
    )
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.weight(1f),
    ) {
        item { SectionHeader(stringResource(R.string.jams_header)) }
        if (state.jams.isEmpty()) {
            item { Text(stringResource(R.string.no_jams)) }
        } else {
            items(state.jams, key = { "jam-${it.jam.road}-${it.jam.carriageway}-${it.jam.kmFrom}" }) { jam ->
                JamCard(jam)
            }
        }

        item { SectionHeader(stringResource(R.string.closures_header)) }
        if (state.closures.isEmpty()) {
            item { Text(stringResource(R.string.no_closures)) }
        } else {
            items(state.closures, key = { it.signal.unitId }) { closure ->
                ClosureCard(closure)
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun JamCard(jamWithClosures: JamWithClosures) {
    val jam = jamWithClosures.jam
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val side = when (jam.carriageway) {
                Carriageway.RIGHT -> "rechts"
                Carriageway.LEFT -> "links"
                Carriageway.UNKNOWN -> ""
            }
            Text(
                "${jam.road} $side  km %.1f–%.1f".format(jam.kmFrom, jam.kmTo),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                "%.0f km/u gemiddeld, minimaal %.0f km/u, over %.1f km (%d meetpunten)"
                    .format(jam.averageSpeedKmh, jam.minSpeedKmh, jam.lengthKm, jam.measurementCount),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (jamWithClosures.closuresAhead.isEmpty()) {
                Text(
                    stringResource(R.string.no_closure_in_jam),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    stringResource(R.string.closure_ahead),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error,
                )
                jamWithClosures.closuresAhead.forEach { closure ->
                    Text(
                        "• km ${closure.location.kilometer ?: "?"}" +
                            (closure.location.lane?.let { "  strook $it" } ?: "") +
                            "  —  ${aspectLabel(closure)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (closure.isHardClosure) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ClosureCard(closure: ClosedLane) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            val location = closure.location
            val title = buildString {
                append(location.road ?: "Onbekende weg")
                location.kilometer?.let { append("  km %.1f".format(it)) }
                location.lane?.let { append("  strook $it") }
            }
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                aspectLabel(closure),
                color = if (closure.isHardClosure) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                closure.signal.unitId,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

@Composable
private fun aspectLabel(closure: ClosedLane): String = when (closure.signal.aspect) {
    SignalAspect.RED_CROSS -> stringResource(R.string.red_cross)
    SignalAspect.MERGE_LEFT -> stringResource(R.string.merge_left)
    SignalAspect.MERGE_RIGHT -> stringResource(R.string.merge_right)
    SignalAspect.CLOSED_AHEAD -> stringResource(R.string.closed_ahead)
    else -> closure.signal.rawDescriptions.joinToString()
}

private val clockFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

@Composable
private fun freshnessLabel(updatedAt: Long?, now: Long, bytes: Long): String {
    if (updatedAt == null) return stringResource(R.string.never_updated)
    val clock = clockFormatter.format(Instant.ofEpochMilli(updatedAt))
    val age = formatAge(updatedAt, now)
    return stringResource(R.string.updated_at, clock, age) + " · " + formatBytes(bytes)
}

@Composable
private fun formatAge(updatedAt: Long, now: Long): String {
    val seconds = ((now - updatedAt) / 1000).coerceAtLeast(0)
    return when {
        seconds < 60 -> stringResource(R.string.just_now)
        seconds < 3600 -> "${seconds / 60} min geleden"
        else -> "${seconds / 3600} uur geleden"
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000 -> "%.0f kB".format(bytes / 1_000.0)
    else -> "$bytes B"
}
