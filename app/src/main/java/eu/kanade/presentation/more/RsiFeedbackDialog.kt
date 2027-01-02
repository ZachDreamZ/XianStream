package eu.kanade.presentation.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.data.rsi.RsiFeedbackCategory
import eu.kanade.tachiyomi.data.rsi.RsiFeedbackResult
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.launch
import mihon.app.di.appGraph

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RsiFeedbackDialog(
    onDismissRequest: () -> Unit,
    initialCategory: RsiFeedbackCategory = RsiFeedbackCategory.PLAYBACK,
    initialSourceTag: String = "",
    diagnostics: List<String> = emptyList(),
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val rsiClient = remember(context) { context.appGraph.rsiSignalClient }

    var selectedCategory by remember { mutableStateOf(initialCategory) }
    var sourceTag by remember { mutableStateOf(initialSourceTag) }
    var message by remember { mutableStateOf("") }
    var includeDiagnostics by remember { mutableStateOf(diagnostics.isNotEmpty()) }
    var submitting by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!submitting) onDismissRequest() },
        title = {
            Text(
                text = "Send Feedback / Report Issue",
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Reports feed directly into XianStream's self-improvement loop. " +
                        "URLs, watch history, and titles are stripped automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RsiFeedbackCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.label) },
                        )
                    }
                }

                if (selectedCategory == RsiFeedbackCategory.PLAYBACK ||
                    selectedCategory == RsiFeedbackCategory.EXTENSION ||
                    selectedCategory == RsiFeedbackCategory.DOWNLOAD
                ) {
                    OutlinedTextField(
                        value = sourceTag,
                        onValueChange = { sourceTag = it.take(32) },
                        label = { Text("Extension / source (optional)") },
                        placeholder = { Text("e.g. donghuastream, animexin") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                OutlinedTextField(
                    value = message,
                    onValueChange = {
                        message = it.take(600)
                        if (validationError != null) validationError = null
                    },
                    label = { Text("What happened or what should improve?") },
                    placeholder = { Text("Describe the issue or feature request...") },
                    minLines = 3,
                    maxLines = 5,
                    isError = validationError != null,
                    supportingText = {
                        Text(validationError ?: "${message.length}/600")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                if (diagnostics.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = includeDiagnostics,
                            onCheckedChange = { includeDiagnostics = it },
                        )
                        Text(
                            text = "Attach sanitized playback diagnostics (${diagnostics.size})",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (includeDiagnostics) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = diagnostics.joinToString("\n"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !submitting,
                onClick = {
                    submitting = true
                    scope.launch {
                        val result = rsiClient.submitFeedback(
                            category = selectedCategory,
                            message = message,
                            sourceTag = sourceTag.ifBlank { null },
                            diagnostics = if (includeDiagnostics) diagnostics else emptyList(),
                        )
                        submitting = false
                        when (result) {
                            is RsiFeedbackResult.Sent -> {
                                context.toast("Thanks! Report sent to XianStream.")
                                onDismissRequest()
                            }
                            is RsiFeedbackResult.OpenFallback -> {
                                runCatching { uriHandler.openUri(result.githubIssueUrl) }
                                    .onFailure { context.toast("Could not open browser for report.") }
                                onDismissRequest()
                            }
                            is RsiFeedbackResult.Invalid -> {
                                validationError = result.message
                            }
                        }
                    }
                },
            ) {
                Text(if (submitting) "Sending..." else "Send")
            }
        },
        dismissButton = {
            TextButton(
                enabled = !submitting,
                onClick = onDismissRequest,
            ) {
                Text("Cancel")
            }
        },
    )
}
