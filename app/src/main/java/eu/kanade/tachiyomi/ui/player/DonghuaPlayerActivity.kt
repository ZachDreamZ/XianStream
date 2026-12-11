package eu.kanade.tachiyomi.ui.player

import android.app.PictureInPictureParams
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.tachiyomi.source.model.Video
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.ui.player.engine.AbLoopState
import eu.kanade.tachiyomi.ui.player.engine.ChapterMarkerSkipParser
import eu.kanade.tachiyomi.ui.player.engine.CinemaAudioEngine
import eu.kanade.tachiyomi.ui.player.engine.CinemaAudioPreset
import eu.kanade.tachiyomi.ui.player.engine.DonghuaFidelityEnhancer
import eu.kanade.tachiyomi.ui.player.engine.FidelityPreset
import eu.kanade.tachiyomi.ui.player.engine.FrameCaptureHelper
import eu.kanade.tachiyomi.ui.player.engine.HlsSegmentPrefetcher
import eu.kanade.tachiyomi.ui.player.engine.IdmStreamTelemetry
import eu.kanade.tachiyomi.ui.player.engine.LearnedOpWindow
import eu.kanade.tachiyomi.ui.player.engine.OfflineDownloadStatus
import eu.kanade.tachiyomi.ui.player.engine.OfflineDownloadTask
import eu.kanade.tachiyomi.ui.player.engine.PlaybackLoopController
import eu.kanade.tachiyomi.ui.player.engine.ResolutionCap
import eu.kanade.tachiyomi.ui.player.engine.SleepTimerPreset
import eu.kanade.tachiyomi.ui.player.engine.SmartSkipController
import eu.kanade.tachiyomi.ui.player.engine.StreamDiagnosticsHelper
import eu.kanade.tachiyomi.ui.player.engine.StreamQualityMode
import eu.kanade.tachiyomi.ui.player.engine.TrackSelectorHelper
import eu.kanade.tachiyomi.ui.player.engine.VideoOptimizationEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import mihon.app.di.appGraph
import okhttp3.Headers
import tachiyomi.domain.chapter.model.Chapter
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class DonghuaPlayerActivity : BaseActivity() {

    private val viewModel by viewModels<DonghuaPlayerViewModel> { appGraph.viewModelFactory }
    private var exoPlayer: ExoPlayer? = null
    private var hlsPrefetcher: HlsSegmentPrefetcher? = null
    private val cinemaAudioEngine = CinemaAudioEngine()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        enableEdgeToEdge()
        hideSystemBars()

        setContent {
            TachiyomiTheme {
                val state by viewModel.state.collectAsState()
                val offlineTasks by viewModel.offlineTasks.collectAsState()
                DonghuaPlayerScreen(
                    state = state,
                    offlineTasks = offlineTasks,
                    onBack = { finish() },
                    onEnterPiP = { enterPipIfSupported() },
                    onPreviousEpisode = {
                        persistCurrentProgress()
                        viewModel.playEpisodeByOffset(-1)
                    },
                    onNextEpisode = {
                        persistCurrentProgress()
                        viewModel.playEpisodeByOffset(1)
                    },
                    onSelectEpisode = { ep ->
                        persistCurrentProgress()
                        viewModel.playEpisode(ep)
                    },
                    onSelectQuality = { viewModel.selectVideoQuality(it) },
                    onSelectSpeed = { viewModel.setPlaybackSpeed(it) },
                    onDownloadOffline = { viewModel.downloadCurrentEpisodeOffline() },
                    onPauseOfflineDownload = { viewModel.pauseCurrentEpisodeDownload() },
                    onPlayerCreated = { exoPlayer = it },
                    onPersistProgress = { pos, dur -> viewModel.saveWatchProgress(pos, dur) },
                    onTriggerNextPrebuffer = { viewModel.triggerNextEpisodePrebufferIfNeeded() },
                )
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onPause() {
        super.onPause()
        if (!isInPictureInPictureMode) {
            persistCurrentProgress()
            exoPlayer?.pause()
        }
    }

    override fun finish() {
        exitedPlayer.set(true)
        restoreOrientationAndSystemBars(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
        super.finish()
    }

    override fun onDestroy() {
        restoreOrientationAndSystemBars(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
        persistCurrentProgress()
        cinemaAudioEngine.release()
        hlsPrefetcher?.release()
        hlsPrefetcher = null
        exoPlayer?.release()
        exoPlayer = null
        super.onDestroy()
    }

    private fun persistCurrentProgress() {
        val player = exoPlayer ?: return
        viewModel.saveWatchProgress(
            positionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = player.duration.coerceAtLeast(0L),
        )
    }

    private fun restoreOrientationAndSystemBars(targetOrientation: Int) {
        requestedOrientation = targetOrientation
        runCatching {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }
    }

    private fun setScreenBrightness(fraction: Float) {
        val clamped = fraction.coerceIn(0.05f, 1.0f)
        window.attributes = window.attributes.apply {
            screenBrightness = clamped
        }
    }

    private fun applyAudioDsp(
        audioSessionId: Int,
        preset: CinemaAudioPreset,
        extraBoostEnabled: Boolean,
    ) {
        cinemaAudioEngine.apply(audioSessionId, preset, extraBoostEnabled)
    }

    @OptIn(UnstableApi::class)
    @Composable
    private fun DonghuaPlayerScreen(
        state: DonghuaPlayerViewModel.State,
        offlineTasks: Map<Long, OfflineDownloadTask>,
        onBack: () -> Unit,
        onEnterPiP: () -> Unit,
        onPreviousEpisode: () -> Unit,
        onNextEpisode: () -> Unit,
        onSelectEpisode: (Chapter) -> Unit,
        onSelectQuality: (Int) -> Unit,
        onSelectSpeed: (Float) -> Unit,
        onDownloadOffline: () -> Unit,
        onPauseOfflineDownload: () -> Unit,
        onPlayerCreated: (ExoPlayer) -> Unit,
        onPersistProgress: (Long, Long) -> Unit,
        onTriggerNextPrebuffer: () -> Unit,
    ) {
        val videoPrefs = remember { appGraph.videoOptimizationPreferences }
        val cacheManager = remember { appGraph.videoCacheManager }
        val audioManager = remember { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
        val maxVolume = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

        val showTelemetry = remember { videoPrefs.showTelemetryHud.get() }

        val telemetryFlow = remember { MutableStateFlow(IdmStreamTelemetry()) }
        val telemetry by telemetryFlow.collectAsState()

        var controlsVisible by remember { mutableStateOf(true) }
        var isLocked by remember { mutableStateOf(false) }
        var showEpisodeDrawer by remember { mutableStateOf(false) }
        var subtitlesEnabled by remember { mutableStateOf(true) }
        var audioBoostEnabled by remember { mutableStateOf(false) }
        var resizeModeIndex by remember { mutableIntStateOf(0) }
        var isLongPress2x by remember { mutableStateOf(false) }

        var isPlaying by remember { mutableStateOf(true) }
        var isBuffering by remember { mutableStateOf(true) }
        var currentPositionMs by remember { mutableLongStateOf(0L) }
        var bufferedPositionMs by remember { mutableLongStateOf(0L) }
        var durationMs by remember { mutableLongStateOf(0L) }
        var isScrubbing by remember { mutableStateOf(false) }
        var scrubPositionMs by remember { mutableFloatStateOf(0f) }

        // Gesture feedback banner (e.g. "☀ 72%", "🔊 85%", "⏩ +10s", "⚡ 2.0x Hold")
        var gestureBanner by remember { mutableStateOf<String?>(null) }
        var brightnessLevel by remember {
            mutableFloatStateOf(
                window.attributes.screenBrightness.takeIf { it > 0f } ?: 0.5f,
            )
        }
        var volumeFraction by remember {
            mutableFloatStateOf(
                audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume.toFloat(),
            )
        }

        // Auto-play next episode countdown
        var autoNextCountdown by remember { mutableIntStateOf(0) }
        var opSkippedForEpisode by remember(state.activeVideo) { mutableStateOf(false) }
        var sleepPreset by remember { mutableStateOf(SleepTimerPreset.OFF) }
        var sleepDeadlineMs by remember { mutableLongStateOf(0L) }
        var sleepRemainingMs by remember { mutableLongStateOf(0L) }
        var streamQualityMode by remember {
            mutableStateOf(
                if (videoPrefs.losslessQualityLock.get()) StreamQualityMode.CINEMA_HIFI else StreamQualityMode.AUTO,
            )
        }
        var autoSkipEnabled by remember { mutableStateOf(videoPrefs.autoSkipIntro.get()) }
        var autoPlayNextEnabled by remember { mutableStateOf(videoPrefs.autoPlayNextEpisode.get()) }
        var showCinemaSettings by remember { mutableStateOf(false) }
        var showQualitySheet by remember { mutableStateOf(false) }
        var resolutionCap by remember { mutableStateOf(ResolutionCap.AUTO) }
        var videoFormatBadge by remember { mutableStateOf<String?>(null) }
        var undoSkipPositionMs by remember { mutableStateOf<Long?>(null) }
        var skipIntroSecState by remember {
            mutableIntStateOf(videoPrefs.skipIntroSeconds.get().coerceIn(15, 180))
        }
        val latestHasNextEpisode by rememberUpdatedState(state.hasNextEpisode)
        val latestAutoPlayNext by rememberUpdatedState(autoPlayNextEnabled)
        val latestSleepPreset by rememberUpdatedState(sleepPreset)
        val latestAudioBoost by rememberUpdatedState(audioBoostEnabled)
        var subtitleGoldState by remember { mutableStateOf(videoPrefs.subtitleGoldAccent.get()) }
        var subtitleScaleState by remember {
            mutableIntStateOf(videoPrefs.subtitleScalePercent.get().coerceIn(75, 150))
        }
        var fidelityPreset by remember {
            mutableStateOf(FidelityPreset.fromOrdinalSafe(videoPrefs.videoFidelityPreset.get()))
        }
        var audioPreset by remember {
            mutableStateOf(CinemaAudioPreset.fromOrdinalSafe(videoPrefs.cinemaAudioPreset.get()))
        }
        val latestAudioPreset by rememberUpdatedState(audioPreset)
        var abLoopState by remember(state.activeVideo) { mutableStateOf<AbLoopState>(AbLoopState.Inactive) }
        val latestAbLoopState by rememberUpdatedState(abLoopState)
        var showDiagnosticsSheet by remember { mutableStateOf(false) }
        var droppedFrames by remember(state.activeVideo) { mutableIntStateOf(0) }
        val playerViewRef = remember { AtomicReference<WeakReference<PlayerView>?>(null) }
        var detectedChapterOp by remember(state.activeVideo) { mutableStateOf<LearnedOpWindow?>(null) }
        val learnedOpWindow = remember(state.donghua?.id, opSkippedForEpisode, detectedChapterOp) {
            SmartSkipController.getLearnedSeriesOp(this@DonghuaPlayerActivity, state.donghua?.id)
                ?: detectedChapterOp
        }

        val activeHeadersRef = remember { AtomicReference<Headers?>(null) }

        val player = remember {
            VideoOptimizationEngine.buildOptimizedPlayer(
                context = this@DonghuaPlayerActivity,
                cacheManager = cacheManager,
                preferences = videoPrefs,
                headersProvider = { activeHeadersRef.get() },
                telemetryFlow = telemetryFlow,
            ).also { built ->
                val savedFidelity = FidelityPreset.fromOrdinalSafe(videoPrefs.videoFidelityPreset.get())
                if (savedFidelity != FidelityPreset.ORIGINAL) {
                    DonghuaFidelityEnhancer.apply(built, savedFidelity)
                }
            }
        }

        DisposableEffect(player) {
            onPlayerCreated(player)
            val listener = object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    videoFormatBadge = TrackSelectorHelper.formatVideoBadge(player.videoFormat)
                }

                override fun onMetadata(metadata: Metadata) {
                    val detected = ChapterMarkerSkipParser.extractFromMetadata(metadata)
                    if (detected.opWindow != null && detectedChapterOp == null) {
                        detectedChapterOp = detected.opWindow
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    isBuffering = playbackState == Player.STATE_BUFFERING
                    if (playbackState == Player.STATE_READY) {
                        durationMs = player.duration.coerceAtLeast(0L)
                        videoFormatBadge = TrackSelectorHelper.formatVideoBadge(player.videoFormat)
                        applyAudioDsp(player.audioSessionId, latestAudioPreset, latestAudioBoost)
                    } else if (playbackState == Player.STATE_ENDED) {
                        onPersistProgress(player.duration.coerceAtLeast(0L), player.duration.coerceAtLeast(0L))
                        if (latestSleepPreset == SleepTimerPreset.END_OF_EPISODE) {
                            sleepPreset = SleepTimerPreset.OFF
                            sleepDeadlineMs = 0L
                            player.pause()
                            gestureBanner = "🌙 Sleep Timer: Episode Finished"
                        } else if (latestHasNextEpisode && latestAutoPlayNext) {
                            autoNextCountdown = 5
                        }
                    }
                }
            }
            val analyticsListener = object : AnalyticsListener {
                override fun onDroppedVideoFrames(
                    eventTime: AnalyticsListener.EventTime,
                    droppedCount: Int,
                    elapsedMs: Long,
                ) {
                    droppedFrames += droppedCount
                }
            }
            player.addListener(listener)
            player.addAnalyticsListener(analyticsListener)
            onDispose {
                player.removeListener(listener)
                player.removeAnalyticsListener(analyticsListener)
                cinemaAudioEngine.release()
                hlsPrefetcher?.release()
                hlsPrefetcher = null
                if (exoPlayer === player) {
                    exoPlayer = null
                }
                player.release()
            }
        }

        // Handle 5-second auto-next countdown
        LaunchedEffect(autoNextCountdown) {
            if (autoNextCountdown > 0) {
                delay(1000L)
                if (autoNextCountdown == 1) {
                    autoNextCountdown = 0
                    onNextEpisode()
                } else {
                    autoNextCountdown -= 1
                }
            }
        }

        // Universal Auto-Skip OP (level-triggered inside learned or default OP window)
        LaunchedEffect(
            currentPositionMs,
            durationMs,
            opSkippedForEpisode,
            autoSkipEnabled,
            learnedOpWindow,
            skipIntroSecState,
        ) {
            if (!autoSkipEnabled) return@LaunchedEffect
            val targetMs = SmartSkipController.resolveAutoSkipTargetMs(
                positionMs = currentPositionMs,
                durationMs = durationMs,
                opAlreadySkipped = opSkippedForEpisode,
                learnedWindow = learnedOpWindow,
                fallbackSkipSeconds = skipIntroSecState,
            )
            if (targetMs != null) {
                opSkippedForEpisode = true
                undoSkipPositionMs = player.currentPosition
                player.seekTo(targetMs)
                val sourceTag = if (learnedOpWindow != null) "Learned" else "Auto"
                gestureBanner = "⚡ $sourceTag-Skipped OP"
            }
        }

        // Auto-clear Undo Skip pill after 4 seconds
        LaunchedEffect(undoSkipPositionMs) {
            if (undoSkipPositionMs != null) {
                delay(4_000L)
                undoSkipPositionMs = null
            }
        }

        // Sleep Timer countdown & smooth 5-second audio fade-out
        LaunchedEffect(sleepPreset, sleepDeadlineMs) {
            if (sleepPreset == SleepTimerPreset.OFF || sleepPreset == SleepTimerPreset.END_OF_EPISODE) {
                sleepRemainingMs = 0L
                player.volume = 1.0f
                return@LaunchedEffect
            }
            while (sleepDeadlineMs > 0L) {
                val rem = sleepDeadlineMs - System.currentTimeMillis()
                sleepRemainingMs = rem.coerceAtLeast(0L)
                if (rem <= 0L) {
                    player.pause()
                    player.volume = 1.0f
                    sleepPreset = SleepTimerPreset.OFF
                    sleepDeadlineMs = 0L
                    gestureBanner = "🌙 Sleep Timer Paused"
                    break
                }
                player.volume = SmartSkipController.computeSleepFadeVolume(rem)
                delay(500L)
            }
        }

        // Auto-dismiss gesture feedback toast
        LaunchedEffect(gestureBanner) {
            if (gestureBanner != null && !isLongPress2x) {
                delay(1000L)
                gestureBanner = null
            }
        }

        // Load active video & launch parallel HLS prefetcher if stream is .m3u8
        LaunchedEffect(state.activeVideo) {
            val video = state.activeVideo ?: return@LaunchedEffect
            activeHeadersRef.set(video.headers)
            val streamUrl = video.videoUrl ?: video.url
            autoNextCountdown = 0

            hlsPrefetcher?.release()
            hlsPrefetcher = null
            if (!state.isPlayingOffline && videoPrefs.idmTurboEnabled.get() &&
                streamUrl.contains(".m3u8", ignoreCase = true)
            ) {
                val prefetcher = HlsSegmentPrefetcher(
                    okHttpClient = cacheManager.videoOkHttpClient,
                    cache = cacheManager.simpleCache,
                    parallelConnections = videoPrefs.idmParallelConnections.get().coerceIn(2, 16),
                    telemetryFlow = telemetryFlow,
                )
                hlsPrefetcher = prefetcher
                prefetcher.startPrefetching(
                    playlistUrl = streamUrl,
                    headers = video.headers,
                    maxSegmentsAhead = videoPrefs.idmReadAheadChunks.get().coerceIn(6, 32),
                )
            }

            val mediaItem = buildMediaItem(video)
            player.setMediaItem(mediaItem)
            player.prepare()
            if (state.resumePositionMs > 0L) {
                player.seekTo(state.resumePositionMs)
            }
            player.playWhenReady = true
        }

        // Apply playback speed (or 2.0x while long-pressing)
        LaunchedEffect(state.playbackSpeed, isLongPress2x) {
            val activeSpeed = if (isLongPress2x) 2.0f else state.playbackSpeed
            player.playbackParameters = PlaybackParameters(activeSpeed)
        }

        // Toggle subtitles via Media3 TrackSelectionParameters
        LaunchedEffect(subtitlesEnabled) {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitlesEnabled)
                .build()
        }

        // Apply Cinema Audio DSP preset & 200% Loudness Boost
        LaunchedEffect(audioPreset, audioBoostEnabled) {
            applyAudioDsp(player.audioSessionId, audioPreset, audioBoostEnabled)
        }

        // Poll position, enforce A-B loop, buffer ahead, and trigger 65% next-episode pre-buffering
        LaunchedEffect(player, isPlaying) {
            while (true) {
                if (!isScrubbing) {
                    currentPositionMs = player.currentPosition.coerceAtLeast(0L)
                    bufferedPositionMs = player.bufferedPosition.coerceAtLeast(currentPositionMs)
                    durationMs = player.duration.coerceAtLeast(0L)
                    val loopTarget = PlaybackLoopController.resolveLoopSeekTargetMs(
                        latestAbLoopState,
                        currentPositionMs,
                    )
                    if (loopTarget != null) {
                        player.seekTo(loopTarget)
                        currentPositionMs = loopTarget
                    }
                    if (durationMs > 0L && currentPositionMs >= (durationMs * 0.65).toLong()) {
                        onTriggerNextPrebuffer()
                    }
                }
                delay(if (latestAbLoopState is AbLoopState.Active) 150L else 500L)
            }
        }

        // Auto-hide controls while playing
        LaunchedEffect(
            controlsVisible,
            isPlaying,
            showEpisodeDrawer,
            showCinemaSettings,
            showQualitySheet,
            showDiagnosticsSheet,
        ) {
            val anySheetOpen = showEpisodeDrawer ||
                showCinemaSettings ||
                showQualitySheet ||
                showDiagnosticsSheet
            if (controlsVisible && isPlaying && !anySheetOpen) {
                delay(3500L)
                controlsVisible = false
            }
        }

        val bufferedAheadSeconds = ((bufferedPositionMs - currentPositionMs).coerceAtLeast(0L) / 1000L)
        val currentResizeMode = RESIZE_MODES[resizeModeIndex % RESIZE_MODES.size]
        val currentEpisodeId = state.currentEpisode?.id
        val currentDownloadTask = currentEpisodeId?.let { offlineTasks[it] }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(isLocked) {
                    detectTapGestures(
                        onTap = {
                            when {
                                showEpisodeDrawer -> showEpisodeDrawer = false
                                showCinemaSettings -> showCinemaSettings = false
                                showQualitySheet -> showQualitySheet = false
                                else -> controlsVisible = !controlsVisible
                            }
                        },
                        onDoubleTap = { offset ->
                            if (!isLocked) {
                                val isLeft = offset.x < size.width / 2f
                                if (isLeft) {
                                    player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                                    gestureBanner = "⏪ -10s"
                                } else {
                                    player.seekTo(
                                        (player.currentPosition + 10_000L).coerceAtMost(durationMs.coerceAtLeast(0L)),
                                    )
                                    gestureBanner = "⏩ +10s"
                                }
                            }
                        },
                        onPress = {
                            if (!isLocked) {
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    if (isLongPress2x) {
                                        isLongPress2x = false
                                        gestureBanner = null
                                    }
                                }
                            }
                        },
                        onLongPress = {
                            if (!isLocked) {
                                isLongPress2x = true
                                gestureBanner = "⚡ 2.0x Hold"
                            }
                        },
                    )
                }
                .pointerInput(isLocked) {
                    detectVerticalDragGestures { change, dragAmount ->
                        if (isLocked) return@detectVerticalDragGestures
                        val delta = -dragAmount / (size.height.coerceAtLeast(1) * 0.8f)
                        val isLeftHalf = change.position.x < size.width / 2f
                        if (isLeftHalf) {
                            brightnessLevel = (brightnessLevel + delta).coerceIn(0.05f, 1.0f)
                            setScreenBrightness(brightnessLevel)
                            gestureBanner = "☀ ${(brightnessLevel * 100).toInt()}%"
                        } else {
                            volumeFraction = (volumeFraction + delta).coerceIn(0f, 1f)
                            val targetVol = (volumeFraction * maxVolume).toInt().coerceIn(0, maxVolume)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                            gestureBanner = "🔊 ${(volumeFraction * 100).toInt()}%"
                        }
                    }
                },
        ) {
            if (state.activeVideo != null) {
                val captionStyle = remember(subtitleGoldState) {
                    TrackSelectorHelper.buildCaptionStyle(subtitleGoldState)
                }
                val captionKey = remember(subtitleGoldState, subtitleScaleState) {
                    (if (subtitleGoldState) 1 else 0) * 1000 + subtitleScaleState
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            this.player = player
                            useController = false
                            resizeMode = currentResizeMode.first
                            subtitleView?.apply {
                                setStyle(captionStyle)
                                setFractionalTextSize(
                                    SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * (subtitleScaleState / 100f),
                                )
                                setBottomPaddingFraction(0.08f)
                            }
                            tag = captionKey
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                        }.also { playerViewRef.set(WeakReference(it)) }
                    },
                    update = { view ->
                        if (view.player !== player) {
                            view.player = player
                        }
                        if (view.resizeMode != currentResizeMode.first) {
                            view.resizeMode = currentResizeMode.first
                        }
                        if (view.tag != captionKey) {
                            view.tag = captionKey
                            view.subtitleView?.apply {
                                setStyle(captionStyle)
                                setFractionalTextSize(
                                    SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * (subtitleScaleState / 100f),
                                )
                            }
                        }
                    },
                    onRelease = { view ->
                        playerViewRef.set(null)
                        view.player = null
                    },
                )
            }

            if (state.isLoading || (isBuffering && state.errorMessage == null)) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            // Floating Smart Donghua OP/ED Skip Pill (visible even when controls are hidden)
            val showSkipOp =
                !isLocked &&
                    SmartSkipController.shouldShowSkipOpPill(currentPositionMs, durationMs, opSkippedForEpisode)
            val showSkipEd =
                !isLocked && !showSkipOp &&
                    SmartSkipController.shouldShowSkipEdPill(currentPositionMs, durationMs, state.hasNextEpisode)
            AnimatedVisibility(
                visible = showSkipOp || showSkipEd,
                enter = fadeIn() + scaleIn(
                    initialScale = 0.90f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium,
                    ),
                ),
                exit = fadeOut() + scaleOut(targetScale = 0.92f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 24.dp, bottom = if (controlsVisible) 112.dp else 28.dp),
            ) {
                JadeActionPill(
                    label = if (showSkipOp) {
                        "SKIP OP +${skipIntroSecState}s"
                    } else {
                        "SKIP ED · NEXT EP"
                    },
                    goldRim = true,
                    onClick = {
                        if (showSkipOp) {
                            opSkippedForEpisode = true
                            val startPos = player.currentPosition
                            undoSkipPositionMs = startPos
                            val skipSec = learnedOpWindow?.skipSeconds ?: skipIntroSecState
                            SmartSkipController.recordSeriesOp(
                                context = this@DonghuaPlayerActivity,
                                mangaId = state.donghua?.id,
                                startMs = startPos,
                                skipSeconds = skipSec,
                            )
                            val targetMs = (startPos + skipSec * 1000L)
                                .coerceAtMost(durationMs.coerceAtLeast(0L))
                            player.seekTo(targetMs)
                            gestureBanner = "SKIPPED OP +${skipSec}s · LEARNED"
                        } else {
                            onNextEpisode()
                        }
                    },
                )
            }

            // Flagship Frosted Obsidian Glass Quick-Control Dock (Quality · Mode · Auto-OP · Cinema · Sleep)
            AnimatedVisibility(
                visible = controlsVisible && !isLocked,
                enter = fadeIn() + scaleIn(initialScale = 0.94f),
                exit = fadeOut() + scaleOut(targetScale = 0.94f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 54.dp, end = 20.dp),
            ) {
                JadeCinemaDock {
                    val qualityPillLabel = if (resolutionCap != ResolutionCap.AUTO) {
                        resolutionCap.badge.uppercase()
                    } else {
                        videoFormatBadge?.substringBefore(" · ")?.uppercase() ?: "QUALITY"
                    }
                    JadeCinemaPill(
                        label = qualityPillLabel,
                        accent = if (showQualitySheet || resolutionCap != ResolutionCap.AUTO) {
                            PillAccent.GOLD
                        } else {
                            PillAccent.NEUTRAL
                        },
                        onClick = {
                            showQualitySheet = !showQualitySheet
                            if (showQualitySheet) showCinemaSettings = false
                        },
                    )
                    JadeDockDivider()
                    val modeAccent = when (streamQualityMode) {
                        StreamQualityMode.AUTO -> PillAccent.NEUTRAL
                        StreamQualityMode.SMOOTH_1MBPS -> PillAccent.JADE
                        StreamQualityMode.CINEMA_HIFI -> PillAccent.GOLD
                    }
                    JadeCinemaPill(
                        label = streamQualityMode.badge.uppercase(),
                        accent = modeAccent,
                        onClick = {
                            val next = streamQualityMode.next()
                            streamQualityMode = next
                            TrackSelectorHelper.applyStreamQualityMode(player, next)
                            gestureBanner = next.label.uppercase()
                        },
                    )
                    JadeDockDivider()
                    JadeCinemaPill(
                        label = "AUTO-OP",
                        accent = if (autoSkipEnabled) PillAccent.JADE else PillAccent.NEUTRAL,
                        onClick = {
                            autoSkipEnabled = !autoSkipEnabled
                            videoPrefs.autoSkipIntro.set(autoSkipEnabled)
                            gestureBanner = if (autoSkipEnabled) "AUTO-SKIP OP · ON" else "AUTO-SKIP OP · OFF"
                        },
                    )
                    JadeDockDivider()
                    JadeCinemaPill(
                        label = "CINEMA",
                        accent = if (showCinemaSettings) PillAccent.GOLD else PillAccent.NEUTRAL,
                        onClick = {
                            showCinemaSettings = !showCinemaSettings
                            if (showCinemaSettings) showQualitySheet = false
                        },
                    )
                    JadeDockDivider()
                    JadeCinemaPill(
                        label = SmartSkipController.formatSleepCountdown(sleepPreset, sleepRemainingMs).uppercase(),
                        accent = if (sleepPreset == SleepTimerPreset.OFF) PillAccent.NEUTRAL else PillAccent.JADE,
                        onClick = {
                            val next = sleepPreset.next()
                            sleepPreset = next
                            sleepDeadlineMs = if (next.durationMs > 0L) {
                                System.currentTimeMillis() + next.durationMs
                            } else {
                                0L
                            }
                            gestureBanner = SmartSkipController
                                .formatSleepCountdown(next, next.durationMs)
                                .uppercase()
                        },
                    )
                }
            }

            // Gesture Feedback Pill (Brightness / Volume / Double-Tap Seek / 2x Hold)
            AnimatedVisibility(
                visible = gestureBanner != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 64.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xCC0D1214),
                ) {
                    Text(
                        text = gestureBanner.orEmpty(),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }
            }

            // Screen Lock Floating Unlock Pill
            AnimatedVisibility(
                visible = isLocked && controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 24.dp),
            ) {
                Button(
                    onClick = { isLocked = false },
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondary,
                        contentColor = MaterialTheme.colorScheme.onSecondary,
                    ),
                ) {
                    Text("🔓 Unlock Screen", fontWeight = FontWeight.Bold)
                }
            }

            // 4-Second Undo Skip OP Pill
            AnimatedVisibility(
                visible = undoSkipPositionMs != null && !isLocked,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 24.dp, bottom = if (controlsVisible) 112.dp else 28.dp),
            ) {
                JadeActionPill(
                    label = "UNDO SKIP",
                    goldRim = false,
                    onClick = {
                        val rewindTo = undoSkipPositionMs ?: return@JadeActionPill
                        undoSkipPositionMs = null
                        player.seekTo(rewindTo)
                        gestureBanner = "REWOUND TO OP"
                    },
                )
            }

            // Netflix-Style Up Next Episode Countdown Card
            val nextEpisodeTitle = remember(state.episodes, state.currentEpisode) {
                val idx = state.episodes.indexOfFirst { it.id == state.currentEpisode?.id }
                if (idx >= 0 && idx + 1 < state.episodes.size) state.episodes[idx + 1].name else "Next Episode"
            }
            AnimatedVisibility(
                visible = autoNextCountdown > 0 && state.hasNextEpisode,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(24.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xF20B1211),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "UP NEXT · ${autoNextCountdown}s",
                            color = Color(0xFFE8C06A),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = nextEpisodeTitle,
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    autoNextCountdown = 0
                                    onNextEpisode()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                            ) {
                                Text("▶ Play Next")
                            }
                            OutlinedButton(onClick = { autoNextCountdown = 0 }) {
                                Text("Cancel", color = Color.White)
                            }
                        }
                    }
                }
            }

            // Crunchyroll-Style In-Player Cinema Settings Overlay
            AnimatedVisibility(
                visible = showCinemaSettings && !isLocked,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 20.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xF50B1211),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "Cinema Settings",
                                color = Color(0xFF5EEAD4),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "✕",
                                color = Color(0xFFA9C4BE),
                                modifier = Modifier
                                    .clickable { showCinemaSettings = false }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(60, 85, 90, 120).forEach { sec ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (skipIntroSecState == sec) Color(0xDD0F6B50) else Color(0xFF141C1F),
                                    modifier = Modifier.clickable {
                                        skipIntroSecState = sec
                                        videoPrefs.skipIntroSeconds.set(sec)
                                        gestureBanner = "⏩ Skip OP set to ${sec}s"
                                    },
                                ) {
                                    Text(
                                        text = "OP ${sec}s",
                                        color = if (skipIntroSecState == sec) Color(0xFFE8C06A) else Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (subtitleGoldState) Color(0xDD0F6B50) else Color(0xFF141C1F),
                                modifier = Modifier.clickable {
                                    subtitleGoldState = !subtitleGoldState
                                    videoPrefs.subtitleGoldAccent.set(subtitleGoldState)
                                    gestureBanner = if (subtitleGoldState) {
                                        "Subtitles: Jade Gold"
                                    } else {
                                        "Subtitles: White"
                                    }
                                },
                            ) {
                                Text(
                                    text = if (subtitleGoldState) "Subs: Gold" else "Subs: White",
                                    color = if (subtitleGoldState) Color(0xFFE8C06A) else Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (autoPlayNextEnabled) Color(0xDD0F6B50) else Color(0xFF141C1F),
                                modifier = Modifier.clickable {
                                    autoPlayNextEnabled = !autoPlayNextEnabled
                                    videoPrefs.autoPlayNextEpisode.set(autoPlayNextEnabled)
                                    gestureBanner = if (autoPlayNextEnabled) "Up Next: ON" else "Up Next: OFF"
                                },
                            ) {
                                Text(
                                    text = if (autoPlayNextEnabled) "Up Next: ON" else "Up Next: OFF",
                                    color = if (autoPlayNextEnabled) Color(0xFF5EEAD4) else Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF141C1F),
                                modifier = Modifier.clickable {
                                    val nextScale = when (subtitleScaleState) {
                                        in 0..90 -> 100
                                        in 91..110 -> 120
                                        in 111..130 -> 140
                                        else -> 85
                                    }
                                    subtitleScaleState = nextScale
                                    videoPrefs.subtitleScalePercent.set(nextScale)
                                    gestureBanner = "Sub Size: $nextScale%"
                                },
                            ) {
                                Text(
                                    text = "Size: $subtitleScaleState%",
                                    color = Color(0xFF5EEAD4),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FidelityPreset.entries.forEach { preset ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (fidelityPreset == preset) Color(0xDD0F6B50) else Color(0xFF141C1F),
                                    modifier = Modifier.clickable {
                                        fidelityPreset = preset
                                        videoPrefs.videoFidelityPreset.set(preset.ordinal)
                                        val ok = DonghuaFidelityEnhancer.apply(player, preset)
                                        gestureBanner = if (ok) {
                                            "✨ Fidelity: ${preset.label}"
                                        } else {
                                            "✨ Fidelity unsupported on this GPU"
                                        }
                                    },
                                ) {
                                    Text(
                                        text = "✨ ${preset.badge}",
                                        color = if (fidelityPreset == preset) Color(0xFFE8C06A) else Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CinemaAudioPreset.entries.forEach { preset ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (audioPreset == preset) Color(0xDD0F6B50) else Color(0xFF141C1F),
                                    modifier = Modifier.clickable {
                                        audioPreset = preset
                                        videoPrefs.cinemaAudioPreset.set(preset.ordinal)
                                        gestureBanner = "🎧 Audio DSP: ${preset.label}"
                                    },
                                ) {
                                    Text(
                                        text = "🎧 ${preset.badge}",
                                        color = if (audioPreset == preset) Color(0xFFE8C06A) else Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (abLoopState !is AbLoopState.Inactive) {
                                    Color(0xDD0F6B50)
                                } else {
                                    Color(0xFF141C1F)
                                },
                                modifier = Modifier.clickable {
                                    val next = PlaybackLoopController.togglePoint(
                                        abLoopState,
                                        player.currentPosition,
                                        durationMs,
                                    )
                                    abLoopState = next
                                    gestureBanner = PlaybackLoopController.formatBadge(next)
                                },
                            ) {
                                Text(
                                    text = "🔁 ${PlaybackLoopController.formatBadge(abLoopState)}",
                                    color = if (abLoopState !is AbLoopState.Inactive) {
                                        Color(0xFFE8C06A)
                                    } else {
                                        Color(0xFF5EEAD4)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF141C1F),
                                modifier = Modifier.clickable {
                                    showCinemaSettings = false
                                    FrameCaptureHelper.captureFrame(
                                        context = this@DonghuaPlayerActivity,
                                        playerView = playerViewRef.get()?.get(),
                                        seriesTitle = state.donghua?.title,
                                        episodeName = state.currentEpisode?.name,
                                        positionMs = player.currentPosition,
                                        scope = lifecycleScope,
                                    ) { _, msg ->
                                        gestureBanner = "📸 $msg"
                                    }
                                },
                            ) {
                                Text(
                                    text = "📸 Frame",
                                    color = Color(0xFF5EEAD4),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (showDiagnosticsSheet) Color(0xDD0F6B50) else Color(0xFF141C1F),
                                modifier = Modifier.clickable {
                                    showCinemaSettings = false
                                    showDiagnosticsSheet = !showDiagnosticsSheet
                                },
                            ) {
                                Text(
                                    text = "📊 Stats",
                                    color = Color(0xFFE8C06A),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Floating A-B Loop Indicator Pill (quick tap to mark B or clear loop)
            AnimatedVisibility(
                visible = abLoopState !is AbLoopState.Inactive && !isLocked,
                enter = fadeIn() + scaleIn(initialScale = 0.92f),
                exit = fadeOut() + scaleOut(targetScale = 0.92f),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 24.dp, bottom = 112.dp),
            ) {
                JadeActionPill(
                    label = "🔁 ${PlaybackLoopController.formatBadge(abLoopState)}",
                    goldRim = abLoopState is AbLoopState.Active,
                    onClick = {
                        val next = PlaybackLoopController.togglePoint(
                            abLoopState,
                            player.currentPosition,
                            durationMs,
                        )
                        abLoopState = next
                        gestureBanner = PlaybackLoopController.formatBadge(next)
                    },
                )
            }

            // Frosted Obsidian Stream Diagnostics Pro Sheet ("Stats for Nerds")
            AnimatedVisibility(
                visible = showDiagnosticsSheet && !isLocked,
                enter = fadeIn() + scaleIn(initialScale = 0.94f),
                exit = fadeOut() + scaleOut(targetScale = 0.94f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 20.dp, top = 88.dp),
            ) {
                val diag = StreamDiagnosticsHelper.inspect(
                    player = player,
                    telemetry = telemetry,
                    bufferedAheadSec = bufferedAheadSeconds,
                    droppedFrames = droppedFrames,
                    isPlayingOffline = state.isPlayingOffline,
                    fidelityPreset = fidelityPreset,
                    audioPreset = audioPreset,
                )
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xF209100F),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "Cinema Telemetry Pro",
                                color = Color(0xFF5EEAD4),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "Copy",
                                color = Color(0xFFE8C06A),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable {
                                    val report = StreamDiagnosticsHelper.formatClipboardReport(diag)
                                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("XianStream Telemetry", report))
                                    gestureBanner = "📋 Telemetry copied"
                                },
                            )
                            Text(
                                text = "✕",
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.clickable { showDiagnosticsSheet = false },
                            )
                        }
                        Text(
                            text = "Video: ${diag.videoSpec} · ${diag.videoCodec} · ${diag.videoBitrate}",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Text(
                            text = "Audio: ${diag.audioSpec} · ${diag.audioCodec} · DSP ${diag.audioPresetLabel}",
                            color = Color(0xFFB5CEC9),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Text(
                            text = "Net: ${diag.transportSpec} · +${diag.bufferAheadSec}s",
                            color = Color(0xFF5EEAD4),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Text(
                            text = "GPU: ${diag.fidelityLabel} · Dropped: ${diag.droppedFrames} · " +
                                "Stalls Killed: ${diag.hedgedSaves}",
                            color = Color(0xFFE8C06A),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }

            // Frosted Obsidian Quality & Resolution Picker Sheet (Variants + Live ABR Resolution Cap)
            AnimatedVisibility(
                visible = showQualitySheet && !isLocked,
                enter = fadeIn() + scaleIn(
                    initialScale = 0.92f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium,
                    ),
                ),
                exit = fadeOut() + scaleOut(targetScale = 0.94f),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 20.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xF509100F),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "Quality & Resolution",
                                color = Color(0xFF5EEAD4),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "✕",
                                color = Color(0xFFA9C4BE),
                                modifier = Modifier
                                    .clickable { showQualitySheet = false }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        if (state.videos.size > 1) {
                            Text(
                                text = "STREAM SOURCE",
                                color = Color(0xFF8FA8A2),
                                style = MaterialTheme.typography.labelSmall,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                state.videos.take(4).forEachIndexed { idx, video ->
                                    val active = idx == state.selectedVideoIndex
                                    JadeCinemaPill(
                                        label = video.quality.take(12).uppercase(),
                                        accent = if (active) PillAccent.GOLD else PillAccent.NEUTRAL,
                                        onClick = {
                                            onSelectQuality(idx)
                                            gestureBanner = "SOURCE: ${video.quality}"
                                            showQualitySheet = false
                                        },
                                    )
                                }
                            }
                        }
                        Text(
                            text = "RESOLUTION CAP",
                            color = Color(0xFF8FA8A2),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ResolutionCap.entries.forEach { cap ->
                                JadeCinemaPill(
                                    label = cap.badge.uppercase(),
                                    accent = if (resolutionCap == cap) PillAccent.JADE else PillAccent.NEUTRAL,
                                    onClick = {
                                        resolutionCap = cap
                                        TrackSelectorHelper.applyResolutionCap(player, cap)
                                        gestureBanner = "QUALITY: ${cap.label.uppercase()}"
                                        showQualitySheet = false
                                    },
                                )
                            }
                        }
                        val audioTracks = TrackSelectorHelper.listMediaTracks(player, C.TRACK_TYPE_AUDIO)
                        if (audioTracks.size > 1) {
                            Text(
                                text = "AUDIO TRACK",
                                color = Color(0xFF8FA8A2),
                                style = MaterialTheme.typography.labelSmall,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                audioTracks.take(4).forEach { track ->
                                    JadeCinemaPill(
                                        label = track.label.take(12).uppercase(),
                                        accent = if (track.isSelected) PillAccent.JADE else PillAccent.NEUTRAL,
                                        onClick = {
                                            TrackSelectorHelper.selectMediaTrack(player, track)
                                            gestureBanner = "AUDIO: ${track.label.uppercase()}"
                                            showQualitySheet = false
                                        },
                                    )
                                }
                            }
                        }
                        val subTracks = TrackSelectorHelper.listMediaTracks(player, C.TRACK_TYPE_TEXT)
                        if (subTracks.isNotEmpty()) {
                            Text(
                                text = "SUBTITLES",
                                color = Color(0xFF8FA8A2),
                                style = MaterialTheme.typography.labelSmall,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                JadeCinemaPill(
                                    label = "OFF",
                                    accent = if (!subtitlesEnabled) PillAccent.GOLD else PillAccent.NEUTRAL,
                                    onClick = {
                                        subtitlesEnabled = false
                                        gestureBanner = "SUBTITLES: OFF"
                                        showQualitySheet = false
                                    },
                                )
                                subTracks.take(3).forEach { track ->
                                    JadeCinemaPill(
                                        label = track.label.take(10).uppercase(),
                                        accent = if (subtitlesEnabled && track.isSelected) {
                                            PillAccent.JADE
                                        } else {
                                            PillAccent.NEUTRAL
                                        },
                                        onClick = {
                                            subtitlesEnabled = true
                                            TrackSelectorHelper.selectMediaTrack(player, track)
                                            gestureBanner = "SUB: ${track.label.uppercase()}"
                                            showQualitySheet = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (state.errorMessage != null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xEE141C1F),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Playback Unavailable",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = state.errorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFE6ECEA),
                        )
                        Button(
                            onClick = onBack,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        ) {
                            Text("Back to Donghua")
                        }
                    }
                }
            }

            // Full Interactive HUD Overlay (hidden when locked)
            AnimatedVisibility(
                visible = controlsVisible && !isLocked && state.errorMessage == null && !showEpisodeDrawer,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                PlayerControlsOverlay(
                    donghuaTitle = state.donghua?.title.orEmpty(),
                    episodeTitle = state.currentEpisode?.name.orEmpty(),
                    isPlaying = isPlaying,
                    isPlayingOffline = state.isPlayingOffline,
                    downloadTask = currentDownloadTask,
                    currentPositionMs = if (isScrubbing) scrubPositionMs.toLong() else currentPositionMs,
                    bufferedAheadSeconds = bufferedAheadSeconds,
                    durationMs = durationMs,
                    playbackSpeed = state.playbackSpeed,
                    videos = state.videos,
                    selectedVideoIndex = state.selectedVideoIndex,
                    hasPreviousEpisode = state.hasPreviousEpisode,
                    hasNextEpisode = state.hasNextEpisode,
                    showTelemetry = showTelemetry,
                    losslessLocked = streamQualityMode == StreamQualityMode.CINEMA_HIFI,
                    skipIntroSec = skipIntroSecState,
                    subtitlesEnabled = subtitlesEnabled,
                    audioBoostEnabled = audioBoostEnabled,
                    resizeLabel = currentResizeMode.second,
                    videoFormatBadge = videoFormatBadge,
                    fidelityBadge = if (fidelityPreset != FidelityPreset.ORIGINAL) fidelityPreset.badge else null,
                    telemetry = telemetry,
                    onBack = onBack,
                    onEnterPiP = onEnterPiP,
                    onLockScreen = {
                        isLocked = true
                        controlsVisible = true
                    },
                    onOpenEpisodeDrawer = { showEpisodeDrawer = true },
                    onToggleSubtitles = {
                        subtitlesEnabled = !subtitlesEnabled
                        gestureBanner = if (subtitlesEnabled) "CC Subtitles On" else "CC Subtitles Off"
                    },
                    onToggleAudioBoost = {
                        audioBoostEnabled = !audioBoostEnabled
                        gestureBanner = if (audioBoostEnabled) "🔊 200% Boost On" else "🔊 Boost Off"
                    },
                    onCycleResizeMode = {
                        resizeModeIndex = (resizeModeIndex + 1) % RESIZE_MODES.size
                        gestureBanner = "Aspect: ${RESIZE_MODES[resizeModeIndex].second}"
                    },
                    onDownloadOffline = onDownloadOffline,
                    onPauseOfflineDownload = onPauseOfflineDownload,
                    onTogglePlayPause = {
                        if (player.isPlaying) player.pause() else player.play()
                    },
                    onSeekBackward = {
                        player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                    },
                    onSeekForward = {
                        player.seekTo((player.currentPosition + 10_000L).coerceAtMost(durationMs.coerceAtLeast(0L)))
                    },
                    onStepFrame = { forward ->
                        val fps = player.videoFormat?.frameRate ?: 0f
                        val target = PlaybackLoopController.stepPositionMs(
                            currentPosMs = player.currentPosition,
                            durationMs = durationMs,
                            frameRateHz = fps,
                            forward = forward,
                        )
                        player.seekTo(target)
                        currentPositionMs = target
                        gestureBanner = if (forward) "+1 Frame" else "-1 Frame"
                    },
                    onTelemetryClick = {
                        showDiagnosticsSheet = !showDiagnosticsSheet
                        if (showDiagnosticsSheet) {
                            showCinemaSettings = false
                            showQualitySheet = false
                        }
                    },
                    onSkipIntro = {
                        opSkippedForEpisode = true
                        val startPos = player.currentPosition
                        undoSkipPositionMs = startPos
                        SmartSkipController.recordSeriesOp(
                            context = this@DonghuaPlayerActivity,
                            mangaId = state.donghua?.id,
                            startMs = startPos,
                            skipSeconds = skipIntroSecState,
                        )
                        player.seekTo(
                            (startPos + skipIntroSecState * 1000L).coerceAtMost(durationMs.coerceAtLeast(0L)),
                        )
                        gestureBanner = "SKIPPED OP +${skipIntroSecState}s · LEARNED"
                    },
                    onScrub = { value ->
                        isScrubbing = true
                        scrubPositionMs = value
                    },
                    onScrubFinished = {
                        player.seekTo(scrubPositionMs.toLong())
                        isScrubbing = false
                    },
                    onPreviousEpisode = onPreviousEpisode,
                    onNextEpisode = onNextEpisode,
                    onSelectQuality = onSelectQuality,
                    onSelectSpeed = onSelectSpeed,
                )
            }

            // Slide-In In-Player Episode Quick Switcher Drawer
            AnimatedVisibility(
                visible = showEpisodeDrawer,
                enter = slideInHorizontally(initialOffsetX = { it }),
                exit = slideOutHorizontally(targetOffsetX = { it }),
                modifier = Modifier.align(Alignment.CenterEnd),
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(320.dp),
                    color = Color(0xF20D1214),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .padding(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Episodes (${state.episodes.size})",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            TextButton(onClick = { showEpisodeDrawer = false }) {
                                Text("Close ✕", color = Color.White)
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(state.episodes, key = { it.id }) { ep ->
                                val isCurrent = ep.id == state.currentEpisode?.id
                                val isOffline = offlineTasks[ep.id]?.status == OfflineDownloadStatus.COMPLETED ||
                                    viewModel.isEpisodeDownloaded(ep.id)
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isCurrent) Color(0xFF0E513D) else Color(0xFF141C1F),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            showEpisodeDrawer = false
                                            onSelectEpisode(ep)
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = ep.name,
                                            color = if (ep.read && !isCurrent) Color(0xFF889691) else Color.White,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (isOffline) {
                                            Text(
                                                text = "✓ Offline",
                                                color = MaterialTheme.colorScheme.secondary,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun PlayerControlsOverlay(
        donghuaTitle: String,
        episodeTitle: String,
        isPlaying: Boolean,
        isPlayingOffline: Boolean,
        downloadTask: OfflineDownloadTask?,
        currentPositionMs: Long,
        bufferedAheadSeconds: Long,
        durationMs: Long,
        playbackSpeed: Float,
        videos: List<Video>,
        selectedVideoIndex: Int,
        hasPreviousEpisode: Boolean,
        hasNextEpisode: Boolean,
        showTelemetry: Boolean,
        losslessLocked: Boolean,
        skipIntroSec: Int,
        subtitlesEnabled: Boolean,
        audioBoostEnabled: Boolean,
        resizeLabel: String,
        videoFormatBadge: String?,
        fidelityBadge: String?,
        telemetry: IdmStreamTelemetry,
        onBack: () -> Unit,
        onEnterPiP: () -> Unit,
        onLockScreen: () -> Unit,
        onOpenEpisodeDrawer: () -> Unit,
        onToggleSubtitles: () -> Unit,
        onToggleAudioBoost: () -> Unit,
        onCycleResizeMode: () -> Unit,
        onDownloadOffline: () -> Unit,
        onPauseOfflineDownload: () -> Unit,
        onTogglePlayPause: () -> Unit,
        onSeekBackward: () -> Unit,
        onSeekForward: () -> Unit,
        onStepFrame: (Boolean) -> Unit,
        onTelemetryClick: () -> Unit,
        onSkipIntro: () -> Unit,
        onScrub: (Float) -> Unit,
        onScrubFinished: () -> Unit,
        onPreviousEpisode: () -> Unit,
        onNextEpisode: () -> Unit,
        onSelectQuality: (Int) -> Unit,
        onSelectSpeed: (Float) -> Unit,
    ) {
        var speedMenuExpanded by remember { mutableStateOf(false) }
        var qualityMenuExpanded by remember { mutableStateOf(false) }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xCC0D1214),
                            Color.Transparent,
                            Color.Transparent,
                            Color(0xE00D1214),
                        ),
                    ),
                ),
        ) {
            // Top bar: Back, Title, Offline Download, Speed, Quality, Episodes, PiP
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .align(Alignment.TopCenter),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onBack) {
                        Text("← Back", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = donghuaTitle,
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = episodeTitle,
                            color = Color(0xFFBFCBC7),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // One-Tap IDM Offline Download button
                    val dlLabel = when {
                        isPlayingOffline || downloadTask?.status == OfflineDownloadStatus.COMPLETED -> "✓ Offline"
                        downloadTask?.status == OfflineDownloadStatus.DOWNLOADING -> {
                            val eta = if (downloadTask.etaSeconds > 0L) " · ${downloadTask.etaSeconds}s" else ""
                            "⬇ ${downloadTask.progressPercent}% (${downloadTask.activeConnections}x$eta)"
                        }
                        downloadTask?.status == OfflineDownloadStatus.PAUSED -> "▶ Resume DL"
                        else -> "⬇ Save Offline"
                    }
                    TextButton(
                        onClick = {
                            if (downloadTask?.status == OfflineDownloadStatus.DOWNLOADING) {
                                onPauseOfflineDownload()
                            } else if (!isPlayingOffline && downloadTask?.status != OfflineDownloadStatus.COMPLETED) {
                                onDownloadOffline()
                            }
                        },
                    ) {
                        Text(
                            text = dlLabel,
                            color = if (isPlayingOffline || downloadTask?.status == OfflineDownloadStatus.COMPLETED) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.secondary
                            },
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    // Speed selector
                    Box {
                        TextButton(onClick = { speedMenuExpanded = true }) {
                            Text("${playbackSpeed}x", color = MaterialTheme.colorScheme.primary)
                        }
                        DropdownMenu(
                            expanded = speedMenuExpanded,
                            onDismissRequest = { speedMenuExpanded = false },
                        ) {
                            SPEED_OPTIONS.forEach { speed ->
                                DropdownMenuItem(
                                    text = { Text("${speed}x") },
                                    onClick = {
                                        speedMenuExpanded = false
                                        onSelectSpeed(speed)
                                    },
                                )
                            }
                        }
                    }

                    // Quality selector
                    if (videos.size > 1) {
                        Box {
                            TextButton(onClick = { qualityMenuExpanded = true }) {
                                Text(
                                    text = videos.getOrNull(selectedVideoIndex)?.quality ?: "Quality",
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }
                            DropdownMenu(
                                expanded = qualityMenuExpanded,
                                onDismissRequest = { qualityMenuExpanded = false },
                            ) {
                                videos.forEachIndexed { idx, video ->
                                    DropdownMenuItem(
                                        text = { Text(video.quality) },
                                        onClick = {
                                            qualityMenuExpanded = false
                                            onSelectQuality(idx)
                                        },
                                    )
                                }
                            }
                        }
                    }

                    TextButton(onClick = onOpenEpisodeDrawer) {
                        Text("☰ Episodes", color = Color.White)
                    }

                    TextButton(onClick = onEnterPiP) {
                        Text("PiP", color = Color.White)
                    }
                }

                // Live Animated Frosted-Glass Telemetry Pill
                if (showTelemetry) {
                    val fmtPart = videoFormatBadge?.let { "$it · " }.orEmpty()
                    val fidelityPart = fidelityBadge?.let { " · $it" }.orEmpty()
                    val pillText = if (isPlayingOffline) {
                        "${fmtPart}OFFLINE LOCAL · 0ms BUF$fidelityPart"
                    } else {
                        val speedText = formatSpeed(telemetry.speedBytesPerSec)
                        val qualityPart = if (losslessLocked) " · HI-FI" else ""
                        val hedgePart = if (telemetry.hedgedSaves > 0) {
                            " · ${telemetry.hedgedSaves} STALLS KILLED"
                        } else {
                            ""
                        }
                        val conns = "${telemetry.activeConnections}/${telemetry.maxConnections}"
                        "$fmtPart${telemetry.modeLabel} ($conns) · $speedText · " +
                            "+${bufferedAheadSeconds}s$qualityPart$fidelityPart$hedgePart"
                    }
                    JadeLiveTelemetryPill(
                        text = pillText,
                        isActive = isPlayingOffline || telemetry.isIdmActive,
                        modifier = Modifier.padding(start = 12.dp, top = 2.dp),
                        onClick = onTelemetryClick,
                    )
                }
            }

            // Center playback controls (with -1f / +1f frame-step pills when paused)
            Row(
                modifier = Modifier.align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color(0x88141C1F),
                    modifier = Modifier.clickable(onClick = onSeekBackward),
                ) {
                    Text(
                        text = "-10s",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }

                if (!isPlaying) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xAA09100F),
                        modifier = Modifier.clickable { onStepFrame(false) },
                    ) {
                        Text(
                            text = "-1f",
                            color = Color(0xFF5EEAD4),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(64.dp)
                        .clickable(onClick = onTogglePlayPause),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (isPlaying) "❚❚" else "▶",
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                if (!isPlaying) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xAA09100F),
                        modifier = Modifier.clickable { onStepFrame(true) },
                    ) {
                        Text(
                            text = "+1f",
                            color = Color(0xFF5EEAD4),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = Color(0x88141C1F),
                    modifier = Modifier.clickable(onClick = onSeekForward),
                ) {
                    Text(
                        text = "+10s",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }

            // Bottom scrubber + utility controls (Lock, CC, Audio Boost, Aspect Ratio, Skip OP, Prev/Next)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatTime(currentPositionMs),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Slider(
                        value = currentPositionMs.toFloat().coerceIn(0f, durationMs.coerceAtLeast(1L).toFloat()),
                        onValueChange = onScrub,
                        onValueChangeFinished = onScrubFinished,
                        valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = Color(0x55FFFFFF),
                        ),
                    )
                    Text(
                        text = formatTime(durationMs),
                        color = Color(0xFFBFCBC7),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onLockScreen) {
                            Text("🔒", color = Color.White)
                        }
                        TextButton(onClick = onToggleSubtitles) {
                            Text(
                                text = "CC",
                                color = if (subtitlesEnabled) MaterialTheme.colorScheme.primary else Color(0x66FFFFFF),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        TextButton(onClick = onToggleAudioBoost) {
                            Text(
                                text = "🔊 Boost",
                                color = if (audioBoostEnabled) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    Color(
                                        0xAAFFFFFF,
                                    )
                                },
                            )
                        }
                        TextButton(onClick = onCycleResizeMode) {
                            Text(resizeLabel, color = Color.White)
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onPreviousEpisode,
                            enabled = hasPreviousEpisode,
                        ) {
                            Text(
                                text = "⏮ Prev",
                                color = if (hasPreviousEpisode) Color.White else Color(0x55FFFFFF),
                            )
                        }

                        val canSkipOp = durationMs >= 240_000L &&
                            (currentPositionMs + skipIntroSec * 1000L) < (durationMs - 30_000L)
                        if (canSkipOp) {
                            Button(
                                onClick = onSkipIntro,
                                shape = RoundedCornerShape(20.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondary,
                                    contentColor = MaterialTheme.colorScheme.onSecondary,
                                ),
                            ) {
                                Text("Skip OP +${skipIntroSec}s", fontWeight = FontWeight.Bold)
                            }
                        }

                        TextButton(
                            onClick = onNextEpisode,
                            enabled = hasNextEpisode,
                        ) {
                            Text(
                                text = "Next ⏭",
                                color = if (hasNextEpisode) Color.White else Color(0x55FFFFFF),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun buildMediaItem(video: Video): MediaItem {
        val streamUrl = video.videoUrl ?: video.url
        val subtitleConfigs = video.subtitleTracks.map { sub ->
            val mimeType = when (sub.url.lowercase().substringBefore('?').substringAfterLast('.')) {
                "vtt" -> MimeTypes.TEXT_VTT
                "ass", "ssa" -> MimeTypes.TEXT_SSA
                else -> MimeTypes.APPLICATION_SUBRIP
            }
            MediaItem.SubtitleConfiguration.Builder(sub.url.toUri())
                .setMimeType(mimeType)
                .setLanguage(sub.lang)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        }
        return MediaItem.Builder()
            .setUri(streamUrl.toUri())
            .setCustomCacheKey(streamUrl)
            .setSubtitleConfigurations(subtitleConfigs)
            .build()
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        return when {
            bytesPerSec >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
            bytesPerSec >= 1024L -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
            else -> "$bytesPerSec B/s"
        }
    }

    companion object {
        private val exitedPlayer = AtomicBoolean(false)

        fun consumeExitedPlayerFlag(): Boolean = exitedPlayer.getAndSet(false)

        private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        private val RESIZE_MODES = listOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT to "Fit",
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "Crop",
            AspectRatioFrameLayout.RESIZE_MODE_FILL to "Stretch",
            AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH to "Width",
        )

        fun newIntent(context: Context, mangaId: Long?, chapterId: Long?): Intent {
            return Intent(context, DonghuaPlayerActivity::class.java).apply {
                putExtra(DonghuaPlayerViewModel.EXTRA_MANGA_ID, mangaId)
                putExtra(DonghuaPlayerViewModel.EXTRA_CHAPTER_ID, chapterId)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
    }
}
