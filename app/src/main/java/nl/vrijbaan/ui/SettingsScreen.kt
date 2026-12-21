package nl.vrijbaan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.RadioButton
import androidx.compose.ui.semantics.Role
import nl.vrijbaan.driving.SimulationRoute
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import nl.vrijbaan.R
import nl.vrijbaan.update.UpdateState
import nl.vrijbaan.update.UpdateStep

/** Instellingen en herkomst van de gegevens. */
@Composable
fun SettingsScreen(
    trackingRequested: Boolean,
    onTrackingChange: (Boolean) -> Unit,
    alerts: Boolean,
    onAlertsChange: (Boolean) -> Unit,
    speech: Boolean,
    onSpeechChange: (Boolean) -> Unit,
    serverUrl: String,
    onServerUrlChange: (String) -> Unit,
    bytesThisSession: Long,
    update: UpdateState,
    onCheckUpdate: () -> Unit,
    onInstallUpdate: () -> Unit,
    modifier: Modifier = Modifier,
    diagnostics: Boolean = false,
    onDiagnosticsChange: (Boolean) -> Unit = {},
    recordings: Recordings = Recordings(),
    onShareLatest: () -> Unit = {},
    simulationRoute: String? = null,
    onSimulationRouteChange: (String?) -> Unit = {},
    autoClose: Boolean = true,
    onAutoCloseChange: (Boolean) -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsCard {
            SwitchRow(R.string.use_location, R.string.use_location_detail, trackingRequested, onTrackingChange)
            Spacer(Modifier.height(14.dp))
            SwitchRow(R.string.auto_close, R.string.auto_close_detail, autoClose, onAutoCloseChange, enabled = trackingRequested)
        }

        SimulationCard(simulationRoute, onSimulationRouteChange)

        SettingsCard {
            SwitchRow(R.string.alerts, R.string.alerts_detail, alerts, onAlertsChange)
            Spacer(Modifier.height(14.dp))
            SwitchRow(R.string.speech, R.string.speech_detail, speech, onSpeechChange, enabled = alerts)
        }

        SettingsCard {
            Text(stringResource(R.string.server_title), style = MaterialTheme.typography.titleMedium)
            var draft by rememberSaveable(serverUrl) { mutableStateOf(serverUrl) }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onServerUrlChange(draft) }),
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
            Text(
                stringResource(R.string.server_detail),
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

        UpdateCard(update, onCheckUpdate, onInstallUpdate)

        SettingsCard {
            SwitchRow(R.string.diagnostics, R.string.diagnostics_detail, diagnostics, onDiagnosticsChange)
            if (diagnostics || recordings.count > 0) {
                Text(
                    if (recordings.latestName == null) {
                        stringResource(R.string.diagnostics_none)
                    } else {
                        stringResource(
                            R.string.diagnostics_latest,
                            recordings.count,
                            recordings.latestName,
                            formatBytes(recordings.latestBytes),
                        )
                    },
                    modifier = Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (recordings.latestName != null) {
                OutlinedButton(onClick = onShareLatest, modifier = Modifier.padding(top = 10.dp)) {
                    Text(stringResource(R.string.diagnostics_share))
                }
            }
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

/** Demo-modus: een echte route laten afrijden in plaats van de GPS te volgen, met live gegevens. */
@Composable
private fun SimulationCard(selected: String?, onChange: (String?) -> Unit) {
    SettingsCard {
        Text(stringResource(R.string.simulation_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.simulation_detail),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.selectableGroup().padding(top = 6.dp)) {
            val options = listOf(null to stringResource(R.string.simulation_off)) +
                SimulationRoute.ALL.map { it.id to it.label }
            options.forEach { (id, label) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = selected == id, onClick = { onChange(id) }, role = Role.RadioButton)
                        .padding(vertical = 2.dp),
                ) {
                    RadioButton(selected = selected == id, onClick = null)
                    Spacer(Modifier.width(8.dp))
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/** Opgenomen ritten (diagnosemodus): hoeveel, en naam en grootte van de laatste. */
data class Recordings(val count: Int = 0, val latestName: String? = null, val latestBytes: Long = 0)

/** Welke build je hebt, of er een nieuwere op GitHub staat, en de knop om bij te werken. */
@Composable
private fun UpdateCard(update: UpdateState, onCheck: () -> Unit, onInstall: () -> Unit) {
    SettingsCard {
        Text(stringResource(R.string.update_title), style = MaterialTheme.typography.titleMedium)
        val status = when {
            update.step == UpdateStep.CHECKING -> stringResource(R.string.update_checking)
            update.step == UpdateStep.DOWNLOADING ->
                stringResource(R.string.update_downloading, ((update.progress ?: 0f) * 100).toInt())
            update.step == UpdateStep.INSTALLING -> stringResource(R.string.update_installing)
            update.available != null ->
                stringResource(R.string.update_available, update.available.toInt(), update.installed.toInt())
            update.checkedAt != null -> stringResource(R.string.update_current, update.installed.toInt())
            else -> stringResource(R.string.update_unknown)
        }
        Text(
            status,
            modifier = Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (update.step == UpdateStep.DOWNLOADING) {
            LinearProgressIndicator(
                progress = { update.progress ?: 0f },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
        val note = when {
            update.blocked && update.available != null -> stringResource(R.string.update_blocked)
            update.needsPermission -> stringResource(R.string.update_permission)
            update.error != null -> stringResource(R.string.update_failed, update.error)
            else -> null
        }
        note?.let {
            Text(
                it,
                modifier = Modifier.padding(top = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = if (update.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val busy = update.step != null
        if (update.available != null && !update.blocked) {
            Button(onClick = onInstall, enabled = !busy, modifier = Modifier.padding(top = 10.dp)) {
                Text(stringResource(R.string.update_install))
            }
        } else {
            OutlinedButton(onClick = onCheck, enabled = !busy, modifier = Modifier.padding(top = 10.dp)) {
                Text(stringResource(R.string.update_check))
            }
        }
    }
}

@Composable
private fun SwitchRow(title: Int, detail: Int, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(detail),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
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
