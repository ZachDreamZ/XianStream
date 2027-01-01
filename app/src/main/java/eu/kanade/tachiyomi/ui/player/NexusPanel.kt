package eu.kanade.tachiyomi.ui.player

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.source.model.Video
import eu.kanade.tachiyomi.ui.player.engine.NexusMatch

@Composable
internal fun NexusPanel(
    episodeId: Long?,
    searching: Boolean,
    matches: List<NexusMatch>?,
    onFind: (Float?) -> Unit,
    onSelect: (Video) -> Unit,
) {
    var correct by remember(episodeId) { mutableStateOf(false) }
    var number by remember(episodeId) { mutableStateOf("") }
    val manual = number.toFloatOrNull()?.takeIf { it.isFinite() && it >= 0 }
    val jade = Color(0xFF79E8C3)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                enabled = !searching && (!correct || manual != null),
                onClick = { onFind(if (correct) manual else null) },
            ) {
                val label = when {
                    searching -> "Searching…"
                    matches != null -> "Search again"
                    else -> "Find sources"
                }
                Text("Nexus  ·  $label", color = jade)
            }
            TextButton(onClick = { correct = !correct }, enabled = !searching) {
                Text(if (correct) "Auto match" else "Set episode", color = Color.White)
            }
        }
        if (correct) {
            OutlinedTextField(
                value = number,
                onValueChange = { number = it.replace(',', '.') },
                enabled = !searching,
                label = { Text("Episode number on other sources") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                isError = number.isNotBlank() && manual == null,
            )
        }
        if (matches?.isEmpty() == true) {
            Text("No playable match. Check the episode number or enabled sources.", color = Color.LightGray)
        }
        matches.orEmpty().forEach { match ->
            Text(
                "${match.sourceName}  ·  ${match.episodeName}",
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                match.videos.forEach { video ->
                    TextButton(onClick = { onSelect(video) }) {
                        Text(video.quality.substringAfter("] "), color = jade)
                    }
                }
            }
        }
    }
}
