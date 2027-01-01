package eu.kanade.tachiyomi.ui.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CancellationException
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun OfflineQualityDialog(
    loadQualities: suspend () -> List<Int>,
    onSelect: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var qualities by remember(attempt) { mutableStateOf<List<Int>?>(null) }
    LaunchedEffect(attempt) {
        qualities = try {
            loadQualities()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.offline_download_quality)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextButton(onClick = { onSelect(null) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(MR.strings.offline_best_available))
                }
                val options = qualities
                when {
                    options == null -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(stringResource(MR.strings.offline_checking_qualities))
                    }
                    options.isEmpty() -> {
                        Text(stringResource(MR.strings.offline_qualities_unavailable))
                        TextButton(onClick = { attempt++ }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(MR.strings.action_retry))
                        }
                    }
                    else -> options.forEach { quality ->
                        TextButton(onClick = { onSelect(quality) }, modifier = Modifier.fillMaxWidth()) {
                            Text("${quality}p")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}
