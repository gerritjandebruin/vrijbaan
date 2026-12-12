package nl.vrijbaan.ui

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.vrijbaan.R
import nl.vrijbaan.driving.FeedbackCategory

/** Een korte melding: een snelle keuze en/of een tekst. Positie en het laatste antwoord gaan vanzelf mee. */
@Composable
fun FeedbackDialog(
    onDismiss: () -> Unit,
    onSend: suspend (text: String, category: FeedbackCategory?) -> Result<String>,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<FeedbackCategory?>(null) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!sending) onDismiss() },
        title = { Text(stringResource(R.string.feedback)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.feedback_intro), style = MaterialTheme.typography.bodyMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FeedbackCategory.entries.forEach { item ->
                        FilterChip(
                            selected = category == item,
                            onClick = { category = if (category == item) null else item },
                            label = { Text(stringResource(item.label)) },
                        )
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(1000) },
                    placeholder = { Text(stringResource(R.string.feedback_hint)) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    Text(
                        stringResource(R.string.feedback_failed, it),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !sending && (text.isNotBlank() || category != null),
                onClick = {
                    sending = true
                    error = null
                    scope.launch {
                        onSend(text, category)
                            .onSuccess {
                                Toast.makeText(context, R.string.feedback_sent, Toast.LENGTH_SHORT).show()
                                onDismiss()
                            }
                            .onFailure { error = it.message ?: it.javaClass.simpleName }
                        sending = false
                    }
                },
            ) { Text(stringResource(R.string.feedback_send)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !sending) { Text(stringResource(R.string.feedback_cancel)) }
        },
    )
}
