package nl.vrijbaan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import nl.vrijbaan.R

/** Instellingen en herkomst van de gegevens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    trackingRequested: Boolean,
    onTrackingChange: (Boolean) -> Unit,
    refreshIntervalSeconds: Int,
    onRefreshIntervalChange: (Int) -> Unit,
    bytesThisSession: Long,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.use_location), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.use_location_detail),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = trackingRequested, onCheckedChange = onTrackingChange)
            }
        }

        SettingsCard {
            Text(stringResource(R.string.auto_refresh), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(4.dp))
            val options = listOf(
                0 to R.string.interval_off,
                60 to R.string.interval_1min,
                120 to R.string.interval_2min,
                300 to R.string.interval_5min,
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                options.forEachIndexed { index, (seconds, label) ->
                    SegmentedButton(
                        selected = refreshIntervalSeconds == seconds,
                        onClick = { onRefreshIntervalChange(seconds) },
                        shape = SegmentedButtonDefaults.itemShape(index, options.size),
                        icon = {},
                        label = { Text(stringResource(label)) },
                    )
                }
            }
            Text(
                stringResource(
                    when (refreshIntervalSeconds) {
                        0 -> R.string.data_manual
                        60 -> R.string.data_1min
                        120 -> R.string.data_2min
                        else -> R.string.data_5min
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.data_session, formatBytes(bytesThisSession)),
                modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SettingsCard {
            Text(stringResource(R.string.about_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.about_body),
                modifier = Modifier.padding(top = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(18.dp)) { content() }
    }
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000 -> nl("%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000 -> nl("%.0f kB", bytes / 1_000.0)
    else -> "$bytes B"
}
