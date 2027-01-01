package eu.kanade.presentation.manga

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.tachiyomi.ui.player.engine.NexusEdition
import eu.kanade.tachiyomi.ui.player.engine.NexusSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.domain.manga.model.toDomainManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class NexusSeriesViewModel(
    val nexus: NexusSources,
    private val networkToLocal: NetworkToLocalManga,
) : ViewModel() {
    suspend fun localId(edition: NexusEdition): Long =
        networkToLocal(edition.manga.toDomainManga(edition.source.id)).id
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NexusSeriesButton(manga: Manga) {
    var open by remember(manga.id) { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        Text("Nexus  ·  Other sources")
    }
    if (!open) return
    val vm = metroViewModel<NexusSeriesViewModel>()
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var editions by remember(manga.id) { mutableStateOf<List<NexusEdition>?>(null) }
    var opening by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(manga.id) {
        editions = vm.nexus.editions(manga.source, manga.title)
    }
    ModalBottomSheet(onDismissRequest = { open = false }) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(manga.title, style = MaterialTheme.typography.headlineSmall)
            Text(
                "Browse another episode list below. To switch streams without losing your place, use Nexus in the player’s quality menu.",
            )
            if (editions == null || opening) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (editions?.isEmpty() == true) Text("No matching series found in your other enabled sources.")
            if (failed) Text("Couldn’t open this source. Try another.", color = MaterialTheme.colorScheme.error)
            editions.orEmpty().forEach { edition ->
                ListItem(
                    headlineContent = { Text(edition.source.name) },
                    supportingContent = { Text(edition.manga.title) },
                    modifier = Modifier.clickable(enabled = !opening) {
                        opening = true
                        scope.launch {
                            try {
                                val id = vm.localId(edition)
                                open = false
                                navigator.push(MangaRoute(id))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failed = true
                                opening = false
                            }
                        }
                    },
                )
            }
        }
    }
}
