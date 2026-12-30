package eu.kanade.tachiyomi.ui.download

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.player.engine.IdmOfflineVideoDownloader
import eu.kanade.tachiyomi.ui.player.engine.OfflineVideoExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.manga.interactor.GetManga
import kotlin.time.Duration.Companion.seconds

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class DownloadQueueViewModel(
    private val context: Context,
    private val downloadManager: DownloadManager,
    private val offlineDownloader: IdmOfflineVideoDownloader,
    private val getChapter: GetChapter,
    private val getManga: GetManga,
) : ViewModel() {

    val state: StateFlow<List<DownloadQueueSection>> = downloadManager.queueState
        .map { downloads ->
            downloads
                .groupBy { it.source.id }
                .map { (id, downloads) -> DownloadQueueSection(id, downloads.first().source.name, downloads) }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds), emptyList())

    val isDownloaderRunning = downloadManager.isDownloaderRunning
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds), false)

    val offlineEpisodes: StateFlow<List<OfflineVaultEntry>> = offlineDownloader.completedVersion
        .map { loadOfflineVaultEntries() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds), emptyList())

    private val _exportStatus = MutableStateFlow<String?>(null)
    val exportStatus: StateFlow<String?> = _exportStatus.asStateFlow()

    fun clearExportStatus() {
        _exportStatus.value = null
    }

    fun deleteOfflineEpisode(episodeId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            offlineDownloader.deleteDownload(episodeId)
        }
    }

    fun exportOfflineEpisode(entry: OfflineVaultEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            val file = offlineDownloader.getDownloadedFile(entry.episodeId)
            if (file == null) {
                _exportStatus.value = "Offline file missing for ${entry.episodeName}"
                return@launch
            }
            _exportStatus.value = "Exporting ${entry.episodeName}..."
            val result = OfflineVideoExporter.exportToMovies(
                context = context,
                sourceFile = file,
                seriesTitle = entry.seriesTitle,
                episodeName = entry.episodeName,
            )
            _exportStatus.value = if (result.success) {
                "Saved to ${result.displayPath}"
            } else {
                result.errorMessage ?: "Export failed"
            }
        }
    }

    private suspend fun loadOfflineVaultEntries(): List<OfflineVaultEntry> {
        val ids = offlineDownloader.listDownloadedEpisodeIds()
        if (ids.isEmpty()) return emptyList()
        val entries = ArrayList<OfflineVaultEntry>(ids.size)
        for (episodeId in ids) {
            val file = offlineDownloader.getDownloadedFile(episodeId) ?: continue
            val chapter = getChapter.await(episodeId)
            val manga = chapter?.let { getManga.await(it.mangaId) }
            entries.add(
                OfflineVaultEntry(
                    episodeId = episodeId,
                    mangaId = manga?.id ?: chapter?.mangaId,
                    seriesTitle = manga?.title?.ifBlank { "Offline Donghua" } ?: "Offline Donghua",
                    episodeName = chapter?.name?.ifBlank { "Episode $episodeId" } ?: "Episode $episodeId",
                    sizeBytes = file.length(),
                    formatExt = file.extension.uppercase().ifBlank { "MP4" },
                ),
            )
        }
        return entries.sortedWith(
            compareBy<OfflineVaultEntry> { it.seriesTitle.lowercase() }
                .thenBy { it.episodeName.lowercase() },
        )
    }

    fun startDownloads() {
        downloadManager.startDownloads()
    }

    fun pauseDownloads() {
        viewModelScope.launch { downloadManager.pauseDownloads() }
    }

    fun clearQueue() {
        viewModelScope.launch { downloadManager.clearQueue() }
    }

    fun reorder(downloads: List<Download>) {
        viewModelScope.launch { downloadManager.reorderQueue(downloads) }
    }

    fun cancel(downloads: List<Download>) {
        viewModelScope.launch { downloadManager.cancelQueuedDownloads(downloads) }
    }

    /**
     * Moves [download] to the top or bottom of its section.
     */
    fun move(download: Download, toTop: Boolean) {
        reorder(
            state.value.flatMap { section ->
                if (download in section.downloads) {
                    val others = section.downloads - download
                    if (toTop) listOf(download) + others else others + download
                } else {
                    section.downloads
                }
            },
        )
    }

    /**
     * Moves all the downloads of the manga of [download] to the top or bottom of the queue.
     */
    fun moveSeries(download: Download, toTop: Boolean) {
        val (selectedSeries, otherSeries) = state.value
            .flatMap { it.downloads }
            .partition { it.manga.id == download.manga.id }
        reorder(if (toTop) selectedSeries + otherSeries else otherSeries + selectedSeries)
    }

    fun cancelSeries(download: Download) {
        val allDownloadsForSeries = state.value
            .flatMap { it.downloads }
            .filter { it.manga.id == download.manga.id }
        if (allDownloadsForSeries.isNotEmpty()) {
            cancel(allDownloadsForSeries)
        }
    }

    /**
     * Sorts the downloads of every section by [selector].
     */
    fun <R : Comparable<R>> reorderQueue(selector: (Download) -> R?, reverse: Boolean = false) {
        reorder(
            state.value.flatMap { section ->
                section.downloads.sortedBy(selector).let { if (reverse) it.reversed() else it }
            },
        )
    }
}

/**
 * Downloads of the queue from one source.
 */
@Immutable
data class DownloadQueueSection(
    val id: Long,
    val name: String,
    val downloads: List<Download>,
)

@Immutable
data class OfflineVaultEntry(
    val episodeId: Long,
    val mangaId: Long?,
    val seriesTitle: String,
    val episodeName: String,
    val sizeBytes: Long,
    val formatExt: String,
)
