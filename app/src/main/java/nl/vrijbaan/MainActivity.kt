package nl.vrijbaan

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import nl.vrijbaan.core.model.Carriageway
import nl.vrijbaan.core.model.ClosedLane
import nl.vrijbaan.core.model.JamWithClosures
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

@Composable
private fun ResultList(state: ClosuresUiState.Success) {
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
        modifier = Modifier.fillMaxSize(),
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
