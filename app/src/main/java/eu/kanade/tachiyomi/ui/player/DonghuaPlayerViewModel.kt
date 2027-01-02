package eu.kanade.tachiyomi.ui.player

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactoryKey
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.track.interactor.TrackChapter
import eu.kanade.tachiyomi.data.rsi.RsiBeaconSanitizer
import eu.kanade.tachiyomi.data.rsi.RsiEventType
import eu.kanade.tachiyomi.data.rsi.RsiSignalClient
import eu.kanade.tachiyomi.source.VideoSource
import eu.kanade.tachiyomi.source.model.SubtitleTrack
import eu.kanade.tachiyomi.source.model.Video
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.player.engine.AniSkipClient
import eu.kanade.tachiyomi.ui.player.engine.ConnectionPreWarmer
import eu.kanade.tachiyomi.ui.player.engine.IdmOfflineVideoDownloader
import eu.kanade.tachiyomi.ui.player.engine.LearnedOpWindow
import eu.kanade.tachiyomi.ui.player.engine.NexusMatch
import eu.kanade.tachiyomi.ui.player.engine.NexusSources
import eu.kanade.tachiyomi.ui.player.engine.OfflineTransferGuard
import eu.kanade.tachiyomi.ui.player.engine.PlaybackDiagnosticHistory
import eu.kanade.tachiyomi.ui.player.engine.TrackSelectorHelper
import eu.kanade.tachiyomi.ui.player.engine.VideoCacheManager
import eu.kanade.tachiyomi.ui.player.engine.VideoOptimizationPreferences
import eu.kanade.tachiyomi.ui.player.engine.WatchProgressTracker
import eu.kanade.tachiyomi.ui.player.engine.WatchStatsStore
import eu.kanade.tachiyomi.ui.player.engine.WebViewStreamSniffer
import eu.kanade.tachiyomi.ui.player.engine.fallbackVideos
import eu.kanade.tachiyomi.ui.player.engine.freshMirrors
import eu.kanade.tachiyomi.ui.player.engine.nexusSourceName
import eu.kanade.tachiyomi.ui.player.engine.providerId
import eu.kanade.tachiyomi.ui.player.engine.streamKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.storage.nameWithoutExtension
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.history.interactor.UpsertHistory
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.source.local.LocalSource
import tachiyomi.source.local.io.Format
import tachiyomi.source.local.io.VideoFile
import kotlin.time.Clock

@AssistedInject
class DonghuaPlayerViewModel(
    @Assisted savedState: SavedStateHandle,
    private val context: Context,
    private val sourceManager: SourceManager,
    private val nexus: NexusSources,
    private val getIncognitoState: GetIncognitoState,
    private val getManga: GetManga,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val updateChapter: UpdateChapter,
    private val upsertHistory: UpsertHistory,
    private val trackChapter: TrackChapter,
    private val getTracks: GetTracks,
    private val videoCacheManager: VideoCacheManager,
    private val offlineDownloader: IdmOfflineVideoDownloader,
    private val transferGuard: OfflineTransferGuard,
    private val connectionPreWarmer: ConnectionPreWarmer,
    private val videoPrefs: VideoOptimizationPreferences,
    private val rsiSignalClient: RsiSignalClient,
) : ViewModel() {

    @AssistedFactory
    @ViewModelAssistedFactoryKey(DonghuaPlayerViewModel::class)
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ViewModelAssistedFactory {
        override fun create(extras: CreationExtras): DonghuaPlayerViewModel {
            return create(extras.createSavedStateHandle())
        }

        fun create(@Assisted savedState: SavedStateHandle): DonghuaPlayerViewModel
    }

    private val mangaId: Long = savedState.get<Long>(EXTRA_MANGA_ID) ?: -1L
    private val initialChapterId: Long = savedState.get<Long>(EXTRA_CHAPTER_ID) ?: -1L

    private val _state = MutableStateFlow(
        State(playbackSpeed = videoPrefs.defaultPlaybackSpeed.get().coerceIn(0.5f, 2.0f)),
    )
    val state = _state.asStateFlow()

    val offlineTasks = offlineDownloader.tasks

    private var episodeList: List<Chapter> = emptyList()
    private var sessionStartMs: Long = System.currentTimeMillis()
    private var prebufferedNextEpisodeId: Long? = null
    private val syncedEpisodeIds = mutableSetOf<Long>()

    // The queue is a snapshot; returning to an episode can beat the asynchronous DB write.
    private val sessionResumeMs = mutableMapOf<Long, Long>()
    private val autoQueuedEpisodeIds = mutableSetOf<Long>()
    private var attemptedPlaybackFallback = false
    private var loadEpisodeJob: Job? = null
    private var crossExtensionJob: Job? = null
    private var nexusJob: Job? = null
    private var embedJob: Job? = null
    private var lastNexusResult: Pair<String, Boolean>? = null

    @Volatile
    private var activeSourceTagCache: String = ""

    init {
        loadByIds(mangaId, initialChapterId)
    }

    fun loadByIds(targetMangaId: Long, targetChapterId: Long) {
        if (targetMangaId <= 0L) return
        val currentState = _state.value
        if (currentState.donghua?.id == targetMangaId &&
            targetChapterId > 0L &&
            currentState.currentEpisode?.id == targetChapterId &&
            currentState.videos.isNotEmpty()
        ) {
            return
        }
        loadEpisodeJob?.cancel()
        loadEpisodeJob = viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            val donghua = withContext(Dispatchers.IO) { getManga.await(targetMangaId) }
            if (donghua == null) {
                _state.update { it.copy(isLoading = false, errorMessage = "Donghua entry not found.") }
                return@launch
            }
            activeSourceTagCache = withContext(Dispatchers.IO) {
                RsiBeaconSanitizer.sanitizeSourceTag(sourceManager.get(donghua.source)?.name)
            }

            val chapters = withContext(Dispatchers.IO) {
                getChaptersByMangaId.await(donghua.id)
                    .filter { it.mangaId == donghua.id }
                    .sortedWith(getChapterSort(donghua, sortDescending = false))
                    .let { sorted ->
                        if (donghua.sorting == Manga.CHAPTER_SORTING_SOURCE) sorted.inSourcePlaybackOrder() else sorted
                    }
            }
            episodeList = chapters

            val targetEpisode = chapters.firstOrNull { it.id == targetChapterId }
                ?: chapters.firstOrNull { !it.read }
                ?: chapters.firstOrNull()

            if (targetEpisode == null) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        donghua = donghua,
                        episodes = chapters,
                        errorMessage = "No episodes available for this donghua.",
                    )
                }
                return@launch
            }

            loadEpisode(donghua, targetEpisode)
        }
    }

    fun playEpisodeByOffset(offset: Int) {
        val current = _state.value.currentEpisode ?: return
        val donghua = _state.value.donghua ?: return
        val currentIndex = episodeList.indexOfFirst { it.id == current.id }
        val nextEpisode = episodeList.getOrNull(currentIndex + offset) ?: return
        if (nextEpisode.mangaId != donghua.id) return
        loadEpisodeJob?.cancel()
        loadEpisodeJob = viewModelScope.launch {
            loadEpisode(donghua, nextEpisode)
        }
    }

    fun playEpisode(episode: Chapter) {
        val donghua = _state.value.donghua ?: return
        if (episode.mangaId != donghua.id) return
        loadEpisodeJob?.cancel()
        loadEpisodeJob = viewModelScope.launch {
            loadEpisode(donghua, episode)
        }
    }

    suspend fun availableDownloadQualities() = offlineDownloader.availableQualities(_state.value.videos)

    fun downloadCurrentEpisodeOffline(quality: Int?) {
        val donghua = _state.value.donghua ?: return
        val episode = _state.value.currentEpisode ?: return
        val activeVideo = _state.value.activeVideo ?: return
        val fallbacks = _state.value.videos.filter { it.streamKey != activeVideo.streamKey }
        offlineDownloader.startDownload(
            episodeId = episode.id,
            donghuaTitle = donghua.title,
            episodeName = episode.name,
            video = activeVideo,
            recovery = IdmOfflineVideoDownloader.RecoveryEpisode(donghua.source, episode.chapterNumber.toFloat()),
            fallbackVideos = fallbacks,
            quality = quality,
        )
    }

    fun pauseCurrentEpisodeDownload() {
        val episode = _state.value.currentEpisode ?: return
        offlineDownloader.pauseDownload(episode.id)
    }

    fun isEpisodeDownloaded(episodeId: Long): Boolean = offlineDownloader.isDownloaded(episodeId)

    fun getTotalOfflineStorageBytes(): Long = offlineDownloader.getTotalOfflineStorageBytes()

    fun queueNextEpisodesOffline(count: Int, automatic: Boolean = false) {
        if (count <= 0) return
        val current = _state.value.currentEpisode ?: return
        val donghua = _state.value.donghua ?: return
        val currentIndex = episodeList.indexOfFirst { it.id == current.id }
        if (currentIndex < 0) return
        val candidates = episodeList
            .drop(currentIndex + 1)
            .filter { it.mangaId == donghua.id && !it.read && !offlineDownloader.isDownloaded(it.id) }
            .take(count)
        if (candidates.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            for (ep in candidates) {
                transferGuard.networkBlock(automatic)?.let { reason ->
                    _state.update { it.copy(fallbackBannerMessage = reason.message) }
                    return@launch
                }
                val vids = connectionPreWarmer.getCachedVideos(ep.id)
                    ?: resolveVideosForEpisode(donghua, ep).also {
                        connectionPreWarmer.putCachedVideos(ep.id, it)
                    }
                vids.firstOrNull()?.let { video ->
                    offlineDownloader.startDownload(
                        episodeId = ep.id,
                        donghuaTitle = donghua.title,
                        episodeName = ep.name,
                        video = video,
                        recovery = IdmOfflineVideoDownloader.RecoveryEpisode(
                            donghua.source,
                            ep.chapterNumber.toFloat(),
                        ),
                        fallbackVideos = vids.drop(1),
                        automatic = automatic,
                    )
                }
            }
        }
    }

    fun onGaplessTransitionToNext(): Boolean {
        val nextEp = _state.value.preloadedNextEpisode ?: return false
        val nextVid = _state.value.preloadedNextVideo ?: return false
        val donghua = _state.value.donghua ?: return false
        if (nextEp.mangaId != donghua.id) return false
        cancelNexusSearch()
        attemptedPlaybackFallback = false
        refreshedEpisode = null
        val idx = episodeList.indexOfFirst { it.id == nextEp.id }
        val restoredVideos = _state.value.preloadedNextVideos.ifEmpty { listOf(nextVid) }
        val selectedIdx = restoredVideos.indexOfFirst {
            (it.videoUrl ?: it.url) == (nextVid.videoUrl ?: nextVid.url)
        }.coerceAtLeast(0)
        sessionStartMs = System.currentTimeMillis()
        prebufferedNextEpisodeId = null
        _state.update {
            it.copy(
                isLoading = false,
                errorMessage = null,
                currentEpisode = nextEp,
                nexusSearching = false,
                nexusMatches = null,
                videos = restoredVideos,
                selectedVideoIndex = selectedIdx,
                resumePositionMs = 0L,
                hasPreviousEpisode = idx > 0,
                hasNextEpisode = idx >= 0 && idx < episodeList.lastIndex,
                isPlayingOffline = offlineDownloader.isDownloaded(nextEp.id),
                preloadedNextEpisode = null,
                preloadedNextVideo = null,
                preloadedNextVideos = emptyList(),
                aniSkipOpWindow = null,
                aniSkipEdStartMs = null,
            )
        }
        _state.value.donghua?.id?.let { fetchAniSkipForEpisode(it, nextEp) }
        return true
    }

    /**
     * Triggered when playback crosses 75% of the current episode.
     * Pre-caches the start of the next episode into SimpleCache for 0 ms transition.
     */
    fun triggerNextEpisodePrebufferIfNeeded() {
        val current = _state.value.currentEpisode ?: return
        val donghua = _state.value.donghua ?: return
        val currentIndex = episodeList.indexOfFirst { it.id == current.id }
        val nextEpisode = episodeList.getOrNull(currentIndex + 1) ?: return
        if (prebufferedNextEpisodeId == nextEpisode.id) return
        prebufferedNextEpisodeId = nextEpisode.id

        viewModelScope.launch(Dispatchers.IO) {
            val offlineNext = offlineDownloader.getDownloadedVideo(nextEpisode.id)
            if (offlineNext == null && transferGuard.networkBlock(automatic = true) != null) {
                prebufferedNextEpisodeId = null
                return@launch
            }
            val resolvedList = if (offlineNext != null) {
                listOf(offlineNext)
            } else {
                connectionPreWarmer.getCachedVideos(nextEpisode.id)
                    ?: resolveVideosForEpisode(donghua, nextEpisode).also {
                        connectionPreWarmer.putCachedVideos(nextEpisode.id, it)
                    }
            }
            val nextVideo = resolvedList.firstOrNull { !WebViewStreamSniffer.isLikelyEmbedOrPageUrl(it) }
            if (nextVideo != null) {
                if (offlineNext == null && videoPrefs.nextEpisodePrebuffer.get()) {
                    videoCacheManager.prebufferNextEpisode(nextVideo, prebufferBytes = 24L * 1024L * 1024L)
                }
                _state.update { st ->
                    if (st.currentEpisode?.id == current.id) {
                        st.copy(
                            preloadedNextEpisode = nextEpisode,
                            preloadedNextVideo = nextVideo,
                            preloadedNextVideos = resolvedList,
                        )
                    } else {
                        st
                    }
                }
            }
        }
    }

    private var refreshedEpisode: Long? = null
    private var refreshJob: Job? = null

    fun refreshExpiredStream(position: Long, onExhausted: () -> Unit): Boolean {
        val snapshot = _state.value
        val episode = snapshot.currentEpisode ?: return false
        val manga = snapshot.donghua ?: return false
        val old = snapshot.activeVideo ?: return false
        if (!videoPrefs.nexusRecovery.get() || refreshedEpisode == episode.id ||
            snapshot.isPlayingOffline || old.quality.startsWith("[") || WebViewStreamSniffer.isLikelyEmbedOrPageUrl(old)
        ) {
            return false
        }
        refreshedEpisode = episode.id
        refreshJob = viewModelScope.launch(Dispatchers.Main) {
            val refreshed = kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                withContext(Dispatchers.IO) { resolveVideosForEpisode(manga, episode) }
            }.orEmpty()
            val replacement = refreshed.firstOrNull {
                it.providerId == old.providerId && it.quality == old.quality && it.streamKey != old.streamKey &&
                    !WebViewStreamSniffer.isLikelyEmbedOrPageUrl(it)
            }
            val current = _state.value
            if (current.currentEpisode?.id != episode.id || current.activeVideo != old) return@launch
            if (replacement == null) {
                rsiSignalClient.record(
                    type = RsiEventType.NEXUS_RECOVER,
                    props = mapOf(
                        "src" to activeSourceTag(),
                        "ok" to false,
                        "mode" to "refresh_403",
                    ),
                )
                onExhausted()
                return@launch
            }
            rsiSignalClient.record(
                type = RsiEventType.NEXUS_RECOVER,
                props = mapOf(
                    "src" to activeSourceTag(),
                    "ok" to true,
                    "mode" to "refresh_403",
                ),
            )
            val videos = current.videos.toMutableList()
            videos[current.selectedVideoIndex] = replacement
            connectionPreWarmer.putCachedVideos(episode.id, videos)
            _state.update {
                it.copy(videos = videos, resumePositionMs = position, fallbackBannerMessage = "Stream refreshed")
            }
        }
        return true
    }

    private fun cancelNexusSearch() {
        refreshJob?.cancel()
        embedJob?.cancel()
        nexusJob?.cancel()
        crossExtensionJob?.cancel()
        lastNexusResult = null
    }

    fun findSources(number: Float?) {
        val snapshot = _state.value
        val manga = snapshot.donghua ?: return
        val episode = snapshot.currentEpisode ?: return
        if (snapshot.isPlayingOffline || snapshot.nexusSearching) return
        _state.update { it.copy(nexusSearching = true, nexusMatches = null) }
        nexusJob = viewModelScope.launch {
            val matches = nexus.findFallbackMirrors(
                manga.source,
                manga.title,
                episode.name,
                episode.chapterNumber.toFloat(),
                number,
            )
            _state.update {
                if (it.currentEpisode?.id != episode.id) it else it.copy(nexusSearching = false, nexusMatches = matches)
            }
        }
    }

    fun selectNexus(video: Video, positionMs: Long) {
        val snapshot = _state.value
        if (snapshot.nexusMatches?.none { video in it.videos } != false) return
        cancelNexusSearch()
        embedJob = viewModelScope.launch {
            val resolved = if (WebViewStreamSniffer.isLikelyEmbedOrPageUrl(video)) {
                withContext(Dispatchers.IO) { WebViewStreamSniffer.resolveEmbedVideo(context, video) }
            } else {
                video
            }
            if (resolved == null) nexus.recordPlayback(video.quality, false)
            _state.update { st ->
                if (st.currentEpisode?.id != snapshot.currentEpisode?.id) return@update st
                if (resolved == null) {
                    return@update st.copy(
                        fallbackBannerMessage = "Could not open ${video.nexusSourceName}. Try another source.",
                    )
                }
                val index = st.videos.indexOfFirst { it.streamKey == resolved.streamKey }
                st.copy(
                    videos = if (index < 0) st.videos + resolved else st.videos,
                    selectedVideoIndex = if (index < 0) st.videos.size else index,
                    resumePositionMs = positionMs.coerceAtLeast(0L),
                    errorMessage = null,
                    isLoading = false,
                )
            }
        }
    }

    fun activeSourceTag(): String = activeSourceTagCache

    fun recordPlaybackReady(ttffMs: Long, isOffline: Boolean, recovered: Boolean) {
        rsiSignalClient.record(
            type = RsiEventType.PLAY_OK,
            props = mapOf(
                "src" to activeSourceTag(),
                "ttff" to ttffMs.coerceIn(0L, 120_000L).toInt(),
                "off" to isOffline,
                "rec" to recovered,
            ),
        )
    }

    fun recordPlaybackError(errorCode: Int, httpStatus: Int?, isOffline: Boolean) {
        val cat = when (errorCode) {
            2001, 2002 -> PlaybackDiagnosticHistory.Category.CONNECTION
            2003, 2004 -> PlaybackDiagnosticHistory.Category.HTTP
            in 2000..2999 -> PlaybackDiagnosticHistory.Category.IO
            in 3000..3999 -> PlaybackDiagnosticHistory.Category.FORMAT
            in 4000..4999 -> PlaybackDiagnosticHistory.Category.DECODER
            in 6000..6999 -> PlaybackDiagnosticHistory.Category.DRM
            else -> PlaybackDiagnosticHistory.Category.OTHER
        }
        val props = buildMap<String, Any?> {
            put("src", activeSourceTag())
            put("cat", cat.name.lowercase())
            if (httpStatus != null) put("http", httpStatus)
            put("off", isOffline)
        }
        rsiSignalClient.record(type = RsiEventType.PLAY_FAIL, props = props, flushImmediately = true)
    }

    fun recordPlaybackStall(secs: Int, isOffline: Boolean) {
        rsiSignalClient.record(
            type = RsiEventType.PLAY_STALL,
            props = mapOf(
                "src" to activeSourceTag(),
                "secs" to secs,
                "off" to isOffline,
            ),
            flushImmediately = true,
        )
    }

    fun recordMirrorRecovery(ok: Boolean) {
        rsiSignalClient.record(
            type = RsiEventType.NEXUS_RECOVER,
            props = mapOf(
                "src" to activeSourceTag(),
                "ok" to ok,
                "mode" to "mirror",
            ),
        )
    }

    fun recordNexusPlayback(success: Boolean) {
        val video = _state.value.activeVideo ?: return
        val result = (video.videoUrl ?: video.url) to success
        if (lastNexusResult == result) return
        lastNexusResult = result
        nexus.recordPlayback(video.quality, success)
    }

    fun selectVideoQuality(index: Int, preservePositionMs: Long = -1L) {
        val videos = _state.value.videos
        if (index in videos.indices) {
            embedJob?.cancel()
            refreshJob?.cancel()
            _state.update {
                it.copy(
                    selectedVideoIndex = index,
                    resumePositionMs = if (preservePositionMs >= 0L) preservePositionMs else it.resumePositionMs,
                )
            }
        }
    }

    fun sniffAndSelectEmbedVideo(
        index: Int,
        preservePositionMs: Long = -1L,
        onSniffResult: ((Boolean, String) -> Unit)? = null,
    ) {
        val snapshot = _state.value
        val candidate = snapshot.videos.getOrNull(index) ?: return
        val episodeId = snapshot.currentEpisode?.id
        embedJob?.cancel()
        embedJob = viewModelScope.launch(Dispatchers.IO) {
            val sniffed = try {
                WebViewStreamSniffer.resolveEmbedVideo(context, candidate)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            currentCoroutineContext().ensureActive()
            if (sniffed != null) {
                _state.update { st ->
                    if (st.currentEpisode?.id != episodeId) return@update st
                    val updated = st.videos.toMutableList()
                    if (index in updated.indices) {
                        updated[index] = sniffed
                    }
                    st.copy(
                        videos = updated,
                        selectedVideoIndex = index,
                        resumePositionMs = if (preservePositionMs >= 0L) preservePositionMs else st.resumePositionMs,
                        fallbackBannerMessage = "Sniffed ${sniffed.quality}",
                    )
                }
                withContext(Dispatchers.Main) {
                    onSniffResult?.invoke(true, sniffed.quality)
                }
            } else {
                _state.update { st ->
                    if (st.currentEpisode?.id != episodeId) return@update st
                    st.copy(
                        selectedVideoIndex = index,
                        resumePositionMs = if (preservePositionMs >= 0L) preservePositionMs else st.resumePositionMs,
                    )
                }
                withContext(Dispatchers.Main) {
                    onSniffResult?.invoke(false, candidate.quality)
                }
            }
        }
    }

    fun tryCrossExtensionFallback(
        preservePositionMs: Long = -1L,
        forceRetry: Boolean = false,
        onResult: ((Boolean, String) -> Unit)? = null,
    ) {
        if (crossExtensionJob?.isActive == true) {
            onResult?.invoke(false, "Already searching other extensions...")
            return
        }
        val snapshot = _state.value
        val donghua = snapshot.donghua ?: return
        val episode = snapshot.currentEpisode ?: return
        if (!forceRetry && !videoPrefs.nexusRecovery.get()) {
            onResult?.invoke(false, "Automatic recovery disabled")
            return
        }
        if (!forceRetry && attemptedPlaybackFallback) {
            onResult?.invoke(false, "Already searched other extensions")
            return
        }
        attemptedPlaybackFallback = true
        val previousError = snapshot.errorMessage
        if (forceRetry) {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
        }
        crossExtensionJob = viewModelScope.launch(Dispatchers.IO) {
            val fallbackVideos = try {
                kotlinx.coroutines.withTimeoutOrNull(20_000L) {
                    nexus.findFallbackMirrors(
                        currentSourceId = donghua.source,
                        donghuaTitle = donghua.title,
                        episodeName = episode.name,
                        episodeNumber = episode.chapterNumber.toFloat(),
                    ).fallbackVideos()
                }.orEmpty()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            if (fallbackVideos.isNotEmpty()) {
                var firstSource = ""
                var addedCount = 0
                _state.update { st ->
                    if (st.currentEpisode?.id != episode.id) return@update st
                    val fresh = fallbackVideos.freshMirrors(
                        st.videos,
                        TrackSelectorHelper.parseQualityHeight(st.activeVideo?.quality.orEmpty()),
                    )
                    addedCount = fresh.size
                    if (fresh.isEmpty()) {
                        return@update if (forceRetry) {
                            st.copy(isLoading = false, errorMessage = previousError)
                        } else {
                            st
                        }
                    }
                    val newIndex = st.videos.size
                    firstSource = fresh.first().nexusSourceName
                    val combined = st.videos + fresh
                    st.copy(
                        isLoading = false,
                        errorMessage = null,
                        videos = combined,
                        selectedVideoIndex = newIndex,
                        resumePositionMs = if (preservePositionMs >= 0L) preservePositionMs else st.resumePositionMs,
                        fallbackBannerMessage = "Fallback: $firstSource (${fresh.size} mirrors)",
                    )
                }
                withContext(Dispatchers.Main) {
                    rsiSignalClient.record(
                        type = RsiEventType.NEXUS_RECOVER,
                        props = mapOf(
                            "src" to activeSourceTag(),
                            "ok" to (addedCount > 0),
                            "mode" to "cross_ext",
                        ),
                    )
                    if (addedCount > 0) {
                        onResult?.invoke(true, firstSource)
                    } else {
                        onResult?.invoke(false, "No new backup extension mirrors found")
                    }
                }
            } else {
                if (forceRetry) {
                    _state.update { st ->
                        if (st.currentEpisode?.id == episode.id) {
                            st.copy(isLoading = false, errorMessage = previousError)
                        } else {
                            st
                        }
                    }
                }
                withContext(Dispatchers.Main) {
                    rsiSignalClient.record(
                        type = RsiEventType.NEXUS_RECOVER,
                        props = mapOf(
                            "src" to activeSourceTag(),
                            "ok" to false,
                            "mode" to "cross_ext",
                        ),
                    )
                    onResult?.invoke(false, "No backup extension mirrors found")
                }
            }
        }
    }

    fun clearFallbackBanner() {
        _state.update { it.copy(fallbackBannerMessage = null) }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        videoPrefs.defaultPlaybackSpeed.set(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
    }

    private suspend fun loadEpisode(donghua: Manga, episode: Chapter) {
        cancelNexusSearch()
        attemptedPlaybackFallback = false
        refreshedEpisode = null
        val index = episodeList.indexOfFirst { it.id == episode.id }
        sessionStartMs = System.currentTimeMillis()
        prebufferedNextEpisodeId = null
        _state.update {
            it.copy(
                isLoading = true,
                errorMessage = null,
                donghua = donghua,
                episodes = episodeList,
                currentEpisode = episode,
                videos = emptyList(),
                selectedVideoIndex = 0,
                nexusSearching = false,
                nexusMatches = null,
                hasPreviousEpisode = index > 0,
                hasNextEpisode = index >= 0 && index < episodeList.lastIndex,
                resumePositionMs = sessionResumeMs[episode.id] ?: (episode.lastPageRead.coerceAtLeast(0) * 1000L),
                preloadedNextEpisode = null,
                preloadedNextVideo = null,
                preloadedNextVideos = emptyList(),
                aniSkipOpWindow = null,
                aniSkipEdStartMs = null,
            )
        }
        fetchAniSkipForEpisode(donghua.id, episode)

        // Priority 1: Play instantaneously from IDM Offline storage if already downloaded
        val offlineVideo = withContext(Dispatchers.IO) {
            offlineDownloader.getDownloadedVideo(episode.id)
        }
        val resolvedVideos = if (offlineVideo != null) {
            listOf(offlineVideo)
        } else {
            connectionPreWarmer.getCachedVideos(episode.id) ?: withContext(Dispatchers.IO) {
                resolveVideosForEpisode(donghua, episode).also { list ->
                    connectionPreWarmer.putCachedVideos(episode.id, list)
                }
            }
        }

        currentCoroutineContext().ensureActive()
        var finalVideos = resolvedVideos
        var fallbackNotice: String? = null
        if (finalVideos.isEmpty() && offlineVideo == null && videoPrefs.nexusRecovery.get()) {
            attemptedPlaybackFallback = true
            val crossMatches = nexus.findFallbackMirrors(
                currentSourceId = donghua.source,
                donghuaTitle = donghua.title,
                episodeName = episode.name,
                episodeNumber = episode.chapterNumber.toFloat(),
            )
            if (crossMatches.isNotEmpty()) {
                finalVideos = crossMatches.fallbackVideos()
                fallbackNotice = "Cross-extension fallback: ${finalVideos.first().nexusSourceName}"
            }
        }

        currentCoroutineContext().ensureActive()
        if (finalVideos.isEmpty()) {
            _state.update {
                it.copy(
                    isLoading = false,
                    videos = emptyList(),
                    isPlayingOffline = false,
                    fallbackBannerMessage = null,
                    errorMessage = "No working link was found for ${episode.name}. " +
                        "The video may have been removed or the source may be temporarily unavailable.",
                )
            }
        } else if (resolvedVideos.isEmpty() && finalVideos.isNotEmpty()) {
            _state.update {
                it.copy(
                    isLoading = false,
                    videos = finalVideos,
                    selectedVideoIndex = 0,
                    isPlayingOffline = false,
                    fallbackBannerMessage = fallbackNotice,
                    errorMessage = null,
                )
            }
        } else {
            _state.update {
                it.copy(
                    isLoading = false,
                    videos = resolvedVideos,
                    selectedVideoIndex = 0,
                    isPlayingOffline = offlineVideo != null,
                    errorMessage = null,
                )
            }
        }
    }

    private suspend fun resolveVideosForEpisode(donghua: Manga, episode: Chapter): List<Video> {
        return try {
            val source = sourceManager.get(donghua.source) ?: return emptyList()
            val sChapter = episode.toSChapter()

            when (source) {
                is LocalSource -> {
                    val format = source.getFormat(sChapter)
                    if (format is Format.Video) {
                        val subtitles = VideoFile.findSidecarSubtitles(format.file).map { sub ->
                            SubtitleTrack(
                                url = sub.uri.toString(),
                                lang = sub.nameWithoutExtension?.substringAfterLast('.', "Sub") ?: "Sub",
                            )
                        }
                        val ext = format.file.extension?.uppercase() ?: "LOCAL"
                        listOf(
                            Video(
                                url = format.file.uri.toString(),
                                quality = "Local ($ext)",
                                videoUrl = format.file.uri.toString(),
                                subtitleTracks = subtitles,
                            ),
                        )
                    } else {
                        emptyList()
                    }
                }
                is VideoSource -> {
                    source.getVideoList(sChapter)
                }
                else -> {
                    val headers = (source as? HttpSource)?.headers
                    if (isDirectVideoUrl(sChapter.url)) {
                        listOf(
                            Video(
                                url = sChapter.url,
                                quality = "Direct Stream",
                                videoUrl = sChapter.url,
                                headers = headers,
                            ),
                        )
                    } else {
                        val pages = source.getPageList(sChapter)
                        val directVideos = pages
                            .mapNotNull { page ->
                                val candidate = page.imageUrl?.takeIf { it.isNotBlank() } ?: page.url
                                candidate.takeIf { isDirectVideoUrl(it) }
                            }
                            .mapIndexed { idx, url ->
                                Video(
                                    url = url,
                                    quality = "Stream ${idx + 1}",
                                    videoUrl = url,
                                    headers = headers,
                                )
                            }
                        if (directVideos.isNotEmpty()) {
                            directVideos
                        } else {
                            val firstPageUrl = pages.firstOrNull()?.let { p ->
                                p.imageUrl?.takeIf { it.isNotBlank() } ?: p.url
                            } ?: sChapter.url
                            val sniffed = WebViewStreamSniffer.sniffStream(context, firstPageUrl, headers)
                            if (sniffed != null) {
                                listOf(
                                    Video(
                                        url = sniffed.streamUrl,
                                        quality = "WebView Sniffed",
                                        videoUrl = sniffed.streamUrl,
                                        headers = sniffed.headers ?: headers,
                                    ),
                                )
                            } else {
                                emptyList()
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to resolve donghua video for ${episode.name}" }
            emptyList()
        }
    }

    fun saveWatchProgress(positionMs: Long, durationMs: Long) {
        if (!WatchProgressTracker.shouldPersistProgress(durationMs)) return
        val episode = _state.value.currentEpisode ?: return
        val donghua = _state.value.donghua
        val now = System.currentTimeMillis()
        val rawDelta = now - sessionStartMs
        sessionStartMs = now

        val eval = WatchProgressTracker.evaluate(
            positionMs = positionMs,
            durationMs = durationMs,
            rawSessionDeltaMs = rawDelta,
            alreadySyncedTracker = syncedEpisodeIds.contains(episode.id),
        )
        sessionResumeMs[episode.id] = if (eval.isCompleted) 0L else positionMs.coerceIn(0L, durationMs)
        if (eval.shouldSyncTracker) {
            syncedEpisodeIds.add(episode.id)
        }
        val epIndex = episodeList.indexOfFirst { it.id == episode.id }

        viewModelScope.launch(Dispatchers.IO + NonCancellable) {
            try {
                if (getIncognitoState.await(donghua?.source)) return@launch
                WatchStatsStore.recordSession(
                    context = context,
                    sessionDeltaMs = eval.clampedSessionDeltaMs,
                    completedEpisode = eval.shouldSyncTracker,
                )
                val durations = context.getSharedPreferences("episode_durations", Context.MODE_PRIVATE)
                val key = episode.id.toString()
                val editor = durations.edit()
                if (eval.isCompleted) editor.remove(key) else editor.putInt(key, (durationMs / 1000).toInt())
                editor.apply()
                updateChapter.await(
                    ChapterUpdate(episode.id) {
                        lastPageRead = eval.secondsWatched
                        if (eval.isCompleted) {
                            read = true
                        }
                    },
                )
                upsertHistory.await(
                    HistoryUpdate(
                        chapterId = episode.id,
                        readAt = Clock.System.now(),
                        sessionReadDuration = eval.clampedSessionDeltaMs,
                    ),
                )
                if (eval.shouldSyncTracker && donghua != null) {
                    val syncNum = WatchProgressTracker.resolveSyncEpisodeNumber(
                        chapterNumber = episode.chapterNumber,
                        episodeIndex = epIndex,
                    )
                    trackChapter.await(
                        context = context,
                        mangaId = donghua.id,
                        chapterNumber = syncNum,
                        setupJobOnFailure = true,
                    )
                }
                if (eval.isCompleted) {
                    if (videoPrefs.autoDeleteWatchedOffline.get() && offlineDownloader.isDownloaded(episode.id)) {
                        offlineDownloader.deleteDownload(episode.id)
                    }
                    val autoNextCount = videoPrefs.autoDownloadNextCount.get().coerceIn(0, 5)
                    if (autoNextCount > 0 && transferGuard.networkBlock(automatic = true) == null &&
                        autoQueuedEpisodeIds.add(episode.id)
                    ) {
                        queueNextEpisodesOffline(autoNextCount, automatic = true)
                    }
                }
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to save donghua watch progress" }
            }
        }
    }

    private fun fetchAniSkipForEpisode(mangaId: Long, episode: Chapter) {
        val epNum = episode.chapterNumber.toInt()
        if (epNum <= 0) return
        viewModelScope.launch(Dispatchers.IO) {
            val malTrack = getTracks.await(mangaId).firstOrNull { it.trackerId == 1L && it.remoteId > 0L }
                ?: return@launch
            val skipTimes = AniSkipClient.fetchSkipTimes(
                context = context,
                malId = malTrack.remoteId,
                episodeNumber = epNum,
            )
            if (!skipTimes.hasAny) return@launch
            _state.update { st ->
                if (st.currentEpisode?.id == episode.id) {
                    st.copy(
                        aniSkipOpWindow = skipTimes.op?.let {
                            LearnedOpWindow(startMs = it.startMs, skipSeconds = it.durationSeconds)
                        },
                        aniSkipEdStartMs = skipTimes.ed?.startMs,
                    )
                } else {
                    st
                }
            }
        }
    }

    private fun isDirectVideoUrl(url: String): Boolean {
        val lower = url.lowercase().substringBefore('?')
        return VIDEO_URL_EXTENSIONS.any { lower.endsWith(it) } ||
            lower.contains(".m3u8") ||
            lower.contains(".mpd")
    }

    @Immutable
    data class State(
        val isLoading: Boolean = true,
        val donghua: Manga? = null,
        val episodes: List<Chapter> = emptyList(),
        val currentEpisode: Chapter? = null,
        val nexusSearching: Boolean = false,
        val nexusMatches: List<NexusMatch>? = null,
        val videos: List<Video> = emptyList(),
        val selectedVideoIndex: Int = 0,
        val playbackSpeed: Float = 1.0f,
        val resumePositionMs: Long = 0L,
        val hasPreviousEpisode: Boolean = false,
        val hasNextEpisode: Boolean = false,
        val isPlayingOffline: Boolean = false,
        val preloadedNextEpisode: Chapter? = null,
        val preloadedNextVideo: Video? = null,
        val preloadedNextVideos: List<Video> = emptyList(),
        val aniSkipOpWindow: LearnedOpWindow? = null,
        val aniSkipEdStartMs: Long? = null,
        val fallbackBannerMessage: String? = null,
        val errorMessage: String? = null,
    ) {
        val activeVideo: Video?
            get() = videos.getOrNull(selectedVideoIndex)
    }

    companion object {
        const val EXTRA_MANGA_ID = "manga"
        const val EXTRA_CHAPTER_ID = "chapter"
        private val VIDEO_URL_EXTENSIONS = listOf(".mp4", ".m3u8", ".mpd", ".mkv", ".webm", ".mov", ".m4v", ".ts")
    }
}

// Some providers send oldest first. Keep the original order for mixed seasons and unnumbered lists.
internal fun List<Chapter>.inSourcePlaybackOrder(): List<Chapter> {
    var previous: Double? = null
    var descending = false
    for (chapter in this) {
        val number = chapter.chapterNumber
        if (!number.isFinite() || number <= 0.0) continue
        if (previous != null) {
            if (number > previous) return this
            if (number < previous) descending = true
        }
        previous = number
    }
    return if (descending) reversed() else this
}
