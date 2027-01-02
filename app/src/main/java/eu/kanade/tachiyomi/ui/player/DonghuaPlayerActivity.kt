package eu.kanade.tachiyomi.ui.player

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import eu.kanade.presentation.more.RsiFeedbackDialog
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.rsi.RsiFeedbackCategory
import eu.kanade.tachiyomi.source.model.SubtitleTrack
import eu.kanade.tachiyomi.source.model.Video
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.ui.player.engine.AbLoopState
import eu.kanade.tachiyomi.ui.player.engine.AssStyledCue
import eu.kanade.tachiyomi.ui.player.engine.AssSubtitleParser
import eu.kanade.tachiyomi.ui.player.engine.ChapterMarkerSkipParser
import eu.kanade.tachiyomi.ui.player.engine.CinemaAudioEngine
import eu.kanade.tachiyomi.ui.player.engine.CinemaAudioPreset
import eu.kanade.tachiyomi.ui.player.engine.CinemaColorPreset
import eu.kanade.tachiyomi.ui.player.engine.DonghuaFidelityEnhancer
import eu.kanade.tachiyomi.ui.player.engine.DragGestureAxis
import eu.kanade.tachiyomi.ui.player.engine.DualSubtitleController
import eu.kanade.tachiyomi.ui.player.engine.DualSubtitleCue
import eu.kanade.tachiyomi.ui.player.engine.FidelityPreset
import eu.kanade.tachiyomi.ui.player.engine.FpsPreferenceMode
import eu.kanade.tachiyomi.ui.player.engine.FrameCaptureHelper
import eu.kanade.tachiyomi.ui.player.engine.HlsSegmentPrefetcher
import eu.kanade.tachiyomi.ui.player.engine.IdmStreamTelemetry
import eu.kanade.tachiyomi.ui.player.engine.LearnedOpWindow
import eu.kanade.tachiyomi.ui.player.engine.LocalCastProxyServer
import eu.kanade.tachiyomi.ui.player.engine.MirrorFailoverController
import eu.kanade.tachiyomi.ui.player.engine.OfflineDownloadTask
import eu.kanade.tachiyomi.ui.player.engine.PlaybackDiagnosticHistory
import eu.kanade.tachiyomi.ui.player.engine.PlaybackLoopController
import eu.kanade.tachiyomi.ui.player.engine.PlaybackResilienceController
import eu.kanade.tachiyomi.ui.player.engine.PlayerGestureHelper
import eu.kanade.tachiyomi.ui.player.engine.PlayerMediaSessionController
import eu.kanade.tachiyomi.ui.player.engine.PlayerOrientationMode
import eu.kanade.tachiyomi.ui.player.engine.ResolutionCap
import eu.kanade.tachiyomi.ui.player.engine.SceneBookmarkStore
import eu.kanade.tachiyomi.ui.player.engine.SeriesWatchProfileStore
import eu.kanade.tachiyomi.ui.player.engine.SleepTimerPreset
import eu.kanade.tachiyomi.ui.player.engine.SmartSkipController
import eu.kanade.tachiyomi.ui.player.engine.StreamDiagnosticsHelper
import eu.kanade.tachiyomi.ui.player.engine.StreamQualityMode
import eu.kanade.tachiyomi.ui.player.engine.SubtitleEdgeStyle
import eu.kanade.tachiyomi.ui.player.engine.SyncOffsetController
import eu.kanade.tachiyomi.ui.player.engine.ThermalCasGuard
import eu.kanade.tachiyomi.ui.player.engine.TrackSelectorHelper
import eu.kanade.tachiyomi.ui.player.engine.VideoOptimizationEngine
import eu.kanade.tachiyomi.ui.player.engine.WarmFilterPreset
import eu.kanade.tachiyomi.ui.player.engine.WebViewStreamSniffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import okhttp3.Headers
import tachiyomi.domain.chapter.model.Chapter
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@OptIn(UnstableApi::class)
class DonghuaPlayerActivity : BaseActivity() {

    private val viewModel by viewModels<DonghuaPlayerViewModel> { appGraph.viewModelFactory }
    private var exoPlayer: ExoPlayer? = null
    private var hlsPrefetcher: HlsSegmentPrefetcher? = null
    private var pendingHlsPrefetchUrl: String? = null
    private var pendingHlsPrefetchHeaders: Headers? = null
    private val cinemaAudioEngine = CinemaAudioEngine()
    private val mediaSessionController = PlayerMediaSessionController()
    private var thermalCasGuard: ThermalCasGuard? = null
    private var castProxyServer: LocalCastProxyServer? = null
    private var backgroundAudioEnabled: Boolean = false
    private var isInPipMode by mutableStateOf(false)
    private var isPortraitMode by mutableStateOf(false)
    private var orientationMode by mutableStateOf(PlayerOrientationMode.AUTO)
    private var pipActionReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exitedPlayer.set(false)
        isPortraitMode = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        orientationMode = loadSavedOrientationMode()
        requestedOrientation = orientationMode.toActivityInfoOrientation()
        enableEdgeToEdge()
        hideSystemBars()
        registerPipActionReceiver()

        setContent {
            TachiyomiTheme {
                val state by viewModel.state.collectAsState()
                val offlineTasks by viewModel.offlineTasks.collectAsState()
                var showDownloadQuality by remember(state.currentEpisode?.id) { mutableStateOf(false) }
                if (showDownloadQuality) {
                    OfflineQualityDialog(
                        loadQualities = viewModel::availableDownloadQualities,
                        onSelect = { quality ->
                            showDownloadQuality = false
                            viewModel.downloadCurrentEpisodeOffline(quality)
                        },
                        onDismiss = { showDownloadQuality = false },
                    )
                }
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
                        val player = exoPlayer
                        if (player != null && player.hasNextMediaItem() &&
                            viewModel.state.value.preloadedNextEpisode != null
                        ) {
                            player.seekToNextMediaItem()
                        } else {
                            viewModel.playEpisodeByOffset(1)
                        }
                    },
                    onGaplessNextTransition = {
                        persistCurrentProgress()
                        viewModel.onGaplessTransitionToNext()
                    },
                    onQueueNextOffline = { count -> viewModel.queueNextEpisodesOffline(count) },
                    onSelectEpisode = { ep ->
                        persistCurrentProgress()
                        viewModel.playEpisode(ep)
                    },
                    onSelectQuality = { idx, posMs -> viewModel.selectVideoQuality(idx, posMs) },
                    onSelectSpeed = { viewModel.setPlaybackSpeed(it) },
                    onDownloadOffline = { showDownloadQuality = true },
                    onPauseOfflineDownload = { viewModel.pauseCurrentEpisodeDownload() },
                    onPlayerCreated = { exoPlayer = it },
                    onPersistProgress = { pos, dur -> viewModel.saveWatchProgress(pos, dur) },
                    onTriggerNextPrebuffer = { viewModel.triggerNextEpisodePrebufferIfNeeded() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val newMangaId = intent.getLongExtra(DonghuaPlayerViewModel.EXTRA_MANGA_ID, -1L)
        val newChapterId = intent.getLongExtra(DonghuaPlayerViewModel.EXTRA_CHAPTER_ID, -1L)
        if (newMangaId > 0L) {
            persistCurrentProgress()
            viewModel.loadByIds(newMangaId, newChapterId)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onPause() {
        super.onPause()
        persistCurrentProgress()
        if (PlaybackResilienceController.shouldPauseOnBackground(isInPictureInPictureMode, backgroundAudioEnabled)) {
            exoPlayer?.pause()
        }
    }

    override fun onStop() {
        super.onStop()
        persistCurrentProgress()
        if (PlaybackResilienceController.shouldPauseOnBackground(isInPictureInPictureMode, backgroundAudioEnabled)) {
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
        unregisterPipActionReceiver()
        cinemaAudioEngine.release()
        mediaSessionController.release()
        thermalCasGuard?.release()
        thermalCasGuard = null
        castProxyServer?.stop()
        castProxyServer = null
        hlsPrefetcher?.release()
        hlsPrefetcher = null
        pendingHlsPrefetchUrl = null
        pendingHlsPrefetchHeaders = null
        exoPlayer?.release()
        exoPlayer = null
        super.onDestroy()
    }

    private fun persistCurrentProgress() {
        val player = exoPlayer ?: return
        // During a transition the player and the queue can briefly refer to different episodes.
        val episodeId = viewModel.state.value.currentEpisode?.id ?: return
        if (player.currentMediaItem?.mediaId?.startsWith("$episodeId:") != true) return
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

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!exitedPlayer.get() && exoPlayer?.isPlaying == true && !isInPictureInPictureMode) {
            enterPipIfSupported()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        isPortraitMode = newConfig.orientation == Configuration.ORIENTATION_PORTRAIT
        if (!isInPipMode) {
            hideSystemBars()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
        isPortraitMode = newConfig.orientation == Configuration.ORIENTATION_PORTRAIT
        if (!isInPictureInPictureMode) {
            hideSystemBars()
        }
    }

    private fun loadSavedOrientationMode(): PlayerOrientationMode {
        val prefs = getSharedPreferences(PREFS_PLAYER_UI, Context.MODE_PRIVATE)
        return PlayerOrientationMode.fromPrefValue(prefs.getString(KEY_ORIENTATION_MODE, null))
    }

    private fun applyOrientationMode(mode: PlayerOrientationMode, persist: Boolean = true) {
        orientationMode = mode
        requestedOrientation = mode.toActivityInfoOrientation()
        if (persist) {
            getSharedPreferences(PREFS_PLAYER_UI, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ORIENTATION_MODE, mode.prefValue)
                .apply()
        }
    }

    private fun PlayerOrientationMode.toActivityInfoOrientation(): Int = when (this) {
        PlayerOrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_USER
        PlayerOrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        PlayerOrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            runCatching {
                enterPictureInPictureMode(buildPipParams(exoPlayer?.isPlaying == true))
            }
        }
    }

    private fun updatePipParams(isPlaying: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            runCatching {
                setPictureInPictureParams(buildPipParams(isPlaying))
            }
        }
    }

    private fun buildPipParams(isPlaying: Boolean): PictureInPictureParams {
        val videoSize = exoPlayer?.videoSize
        val (w, h) = PlaybackResilienceController.clampPipAspectRatio(
            videoSize?.width ?: 0,
            videoSize?.height ?: 0,
        )
        val actions = listOf(
            createPipAction(
                iconRes = android.R.drawable.ic_media_rew,
                title = "Rewind 10s",
                actionCode = PIP_ACTION_REWIND,
                requestCode = 101,
            ),
            createPipAction(
                iconRes = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                title = if (isPlaying) "Pause" else "Play",
                actionCode = PIP_ACTION_PLAY_PAUSE,
                requestCode = 102,
            ),
            createPipAction(
                iconRes = android.R.drawable.ic_media_ff,
                title = "Forward 10s",
                actionCode = PIP_ACTION_FORWARD,
                requestCode = 103,
            ),
        )
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(w, h))
            .setActions(actions)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(isPlaying)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun createPipAction(
        iconRes: Int,
        title: String,
        actionCode: String,
        requestCode: Int,
    ): RemoteAction {
        val intent = Intent(ACTION_PIP_CONTROL)
            .setPackage(packageName)
            .putExtra(EXTRA_PIP_ACTION, actionCode)
        val pendingIntent = PendingIntent.getBroadcast(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return RemoteAction(Icon.createWithResource(this, iconRes), title, title, pendingIntent)
    }

    private fun registerPipActionReceiver() {
        if (pipActionReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ACTION_PIP_CONTROL) return
                val player = exoPlayer ?: return
                when (intent.getStringExtra(EXTRA_PIP_ACTION)) {
                    PIP_ACTION_PLAY_PAUSE -> if (player.isPlaying) player.pause() else player.play()
                    PIP_ACTION_REWIND -> player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                    PIP_ACTION_FORWARD -> {
                        val dur = player.duration.coerceAtLeast(0L)
                        player.seekTo((player.currentPosition + 10_000L).coerceAtMost(dur))
                    }
                }
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                receiver,
                IntentFilter(ACTION_PIP_CONTROL),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            pipActionReceiver = receiver
        }
    }

    private fun unregisterPipActionReceiver() {
        val receiver = pipActionReceiver ?: return
        runCatching { unregisterReceiver(receiver) }
        pipActionReceiver = null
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

    private fun applyWindowRefreshRate(mode: FpsPreferenceMode): String {
        val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        } ?: return mode.label
        val modes = currentDisplay.supportedModes
        val targetHz = TrackSelectorHelper.selectBestRefreshRateHz(modes.map { it.refreshRate }, mode)
        val attrs = window.attributes
        if (targetHz == null) {
            attrs.preferredDisplayModeId = 0
            attrs.preferredRefreshRate = 0f
            window.attributes = attrs
            return "Auto Refresh"
        }
        val bestMode = modes.minByOrNull { kotlin.math.abs(it.refreshRate - targetHz) }
        if (bestMode != null) {
            attrs.preferredDisplayModeId = bestMode.modeId
            attrs.preferredRefreshRate = bestMode.refreshRate
            window.attributes = attrs
            return "${bestMode.refreshRate.toInt()}Hz Display"
        }
        return mode.label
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
        onGaplessNextTransition: () -> Boolean,
        onQueueNextOffline: (Int) -> Unit,
        onSelectEpisode: (Chapter) -> Unit,
        onSelectQuality: (Int, Long) -> Unit,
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
        val batteryManager = remember { getSystemService(Context.BATTERY_SERVICE) as? BatteryManager }
        val haptic = LocalHapticFeedback.current
        val maxVolume = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

        val showTelemetry = remember { videoPrefs.showTelemetryHud.get() }

        val telemetryFlow = remember { MutableStateFlow(IdmStreamTelemetry()) }
        val telemetry by telemetryFlow.collectAsState()

        fun startPendingHlsPrefetch(startPositionMs: Long) {
            val playlistUrl = pendingHlsPrefetchUrl ?: return
            if (hlsPrefetcher != null) return
            val prefetcher = HlsSegmentPrefetcher(
                okHttpClient = cacheManager.videoOkHttpClient,
                cache = cacheManager.simpleCache,
                parallelConnections = videoPrefs.idmParallelConnections.get().coerceIn(2, 16),
                telemetryFlow = telemetryFlow,
            )
            hlsPrefetcher = prefetcher
            prefetcher.startPrefetching(
                playlistUrl = playlistUrl,
                headers = pendingHlsPrefetchHeaders,
                maxSegmentsAhead = videoPrefs.idmReadAheadChunks.get().coerceIn(6, 32),
                startPositionMs = startPositionMs,
            )
            pendingHlsPrefetchUrl = null
            pendingHlsPrefetchHeaders = null
        }

        var controlsVisible by remember { mutableStateOf(true) }
        val accessibilityManager = remember { getSystemService(AccessibilityManager::class.java) }
        var touchExplorationEnabled by remember {
            mutableStateOf(accessibilityManager?.isTouchExplorationEnabled == true)
        }
        DisposableEffect(accessibilityManager) {
            val listener = AccessibilityManager.TouchExplorationStateChangeListener { enabled ->
                touchExplorationEnabled = enabled
                if (enabled) controlsVisible = true
            }
            accessibilityManager?.addTouchExplorationStateChangeListener(listener)
            onDispose { accessibilityManager?.removeTouchExplorationStateChangeListener(listener) }
        }
        var isLocked by remember { mutableStateOf(false) }
        var showEpisodeDrawer by remember { mutableStateOf(false) }
        var subtitlesEnabled by remember { mutableStateOf(true) }
        var audioBoostEnabled by remember { mutableStateOf(false) }
        var resizeModeIndex by remember { mutableIntStateOf(0) }
        var holdSpeedOverride by remember { mutableStateOf<Float?>(null) }
        var lastDoubleTapMs by remember { mutableLongStateOf(0L) }
        var doubleTapAccumMs by remember { mutableLongStateOf(0L) }
        var gestureSeekPreviewMs by remember { mutableStateOf<Long?>(null) }
        var gestureSeekStartMs by remember { mutableLongStateOf(0L) }

        var isPlaying by remember { mutableStateOf(true) }
        var isBuffering by remember { mutableStateOf(true) }
        var currentPositionMs by remember { mutableLongStateOf(0L) }
        var bufferedPositionMs by remember { mutableLongStateOf(0L) }
        var durationMs by remember { mutableLongStateOf(0L) }
        var isScrubbing by remember { mutableStateOf(false) }
        var scrubPositionMs by remember { mutableFloatStateOf(0f) }

        // Gesture feedback banner with custom Nano Banana 3 icons
        var gestureBanner by remember { mutableStateOf<GestureToast?>(null) }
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
        val episodeKey = state.currentEpisode?.id
        var opSkippedForEpisode by remember(episodeKey) { mutableStateOf(false) }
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
        var fpsMode by remember {
            mutableStateOf(FpsPreferenceMode.fromOrdinalSafe(videoPrefs.fpsPreferenceMode.get()))
        }
        var tracksRevision by remember { mutableIntStateOf(0) }
        var audioSyncOffsetMs by remember {
            mutableIntStateOf(SyncOffsetController.clampAudioOffsetMs(videoPrefs.audioSyncOffsetMs.get()))
        }
        val audioSyncOffsetRef = remember { AtomicInteger(audioSyncOffsetMs) }
        var subtitleOffsetMs by remember { mutableIntStateOf(0) }
        var extraSubtitles by remember(episodeKey) { mutableStateOf<List<SubtitleTrack>>(emptyList()) }
        var userSelectedSubtitle by remember(episodeKey) { mutableStateOf(false) }
        // The player listener outlives an episode. Keep its state holders stable and reset on transition.
        var failedMirrorIndices by remember { mutableStateOf<Set<Int>>(emptySet()) }
        var playbackIssue by remember { mutableStateOf<String?>(null) }
        var showReportIssueDialog by remember { mutableStateOf(false) }
        val episodeLoadStartedAtRef = remember { AtomicLong(android.os.SystemClock.elapsedRealtime()) }
        val reportedReadyRef = remember { AtomicBoolean(false) }
        LaunchedEffect(episodeKey) {
            episodeLoadStartedAtRef.set(android.os.SystemClock.elapsedRealtime())
            reportedReadyRef.set(false)
        }
        var retryAttempt by remember(episodeKey) { mutableIntStateOf(0) }
        var checkingLink by remember(episodeKey) { mutableStateOf(false) }
        val latestVideos by rememberUpdatedState(state.videos)
        val latestSelectedVideoIndex by rememberUpdatedState(state.selectedVideoIndex)
        val latestIsPlayingOffline by rememberUpdatedState(state.isPlayingOffline)
        var videoFormatBadge by remember { mutableStateOf<String?>(null) }
        var undoSkipPositionMs by remember { mutableStateOf<Long?>(null) }
        var skipIntroSecState by remember {
            mutableIntStateOf(videoPrefs.skipIntroSeconds.get().coerceIn(15, 180))
        }
        val latestHasNextEpisode by rememberUpdatedState(state.hasNextEpisode)
        val latestPreloadedNextVideo by rememberUpdatedState(state.preloadedNextVideo)
        val latestAutoPlayNext by rememberUpdatedState(autoPlayNextEnabled)
        val latestSleepPreset by rememberUpdatedState(sleepPreset)
        val latestAudioBoost by rememberUpdatedState(audioBoostEnabled)
        var followSystemCaptionStyle by remember { mutableStateOf(videoPrefs.followSystemCaptionStyle.get()) }
        var subtitleGoldState by remember { mutableStateOf(videoPrefs.subtitleGoldAccent.get()) }
        var subtitleScaleState by remember {
            mutableIntStateOf(videoPrefs.subtitleScalePercent.get().coerceIn(75, 150))
        }
        var subtitleEdgeStyle by remember {
            mutableStateOf(SubtitleEdgeStyle.fromOrdinalSafe(videoPrefs.subtitleEdgeStyle.get()))
        }
        var subtitleBottomPaddingPct by remember {
            mutableIntStateOf(videoPrefs.subtitleBottomPaddingPercent.get().coerceIn(5, 25))
        }
        var nightDimmerPercent by remember {
            mutableIntStateOf(videoPrefs.nightDimmerPercent.get().coerceIn(0, 65))
        }
        var warmFilterPreset by remember {
            mutableStateOf(WarmFilterPreset.fromOrdinalSafe(videoPrefs.warmFilterPreset.get()))
        }
        var isCastActive by remember { mutableStateOf(false) }
        var scrubPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
        var sceneBookmarks by remember(episodeKey) {
            mutableStateOf(
                if (episodeKey != null) {
                    SceneBookmarkStore.getBookmarks(this@DonghuaPlayerActivity, episodeKey)
                } else {
                    emptyList()
                },
            )
        }
        var fidelityPreset by remember {
            mutableStateOf(FidelityPreset.fromOrdinalSafe(videoPrefs.videoFidelityPreset.get()))
        }
        var cinemaColorPreset by remember {
            mutableStateOf(CinemaColorPreset.fromOrdinalSafe(videoPrefs.cinemaColorPreset.get()))
        }
        var lastAppliedEffectKey by remember {
            mutableStateOf(
                PlaybackResilienceController.buildEffectKey(
                    FidelityPreset.ORIGINAL.name,
                    CinemaColorPreset.STANDARD.name,
                ),
            )
        }
        var dualSubCues by remember(episodeKey) { mutableStateOf<List<DualSubtitleCue>>(emptyList()) }
        var styledAssCues by remember(episodeKey) { mutableStateOf<List<AssStyledCue>>(emptyList()) }
        var bgAudioState by remember { mutableStateOf(backgroundAudioEnabled) }
        var customSeriesOp by remember(state.donghua?.id) { mutableStateOf<LearnedOpWindow?>(null) }
        var customSeriesEdStartMs by remember(state.donghua?.id) { mutableStateOf<Long?>(null) }
        val hadNetworkErrorRef = remember { AtomicBoolean(false) }
        val diagnosticHistory = remember { PlaybackDiagnosticHistory() }
        var libraryExtensionVersion by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(state.donghua?.source) {
            libraryExtensionVersion = null
            val sourceId = state.donghua?.source
            if (sourceId != null) {
                libraryExtensionVersion = appGraph.extensionManager.getLoadedExtensions()
                    .firstOrNull { ext -> ext.sources.any { it.id == sourceId } }?.versionName
            }
        }
        val lastReconnectAttemptRef = remember { AtomicLong(0L) }
        val isMultiTouchPinchingRef = remember { AtomicBoolean(false) }
        var thermalStatus by remember { mutableIntStateOf(0) }
        var powerSaveActive by remember { mutableStateOf(false) }
        var audioPreset by remember {
            mutableStateOf(CinemaAudioPreset.fromOrdinalSafe(videoPrefs.cinemaAudioPreset.get()))
        }
        val latestAudioPreset by rememberUpdatedState(audioPreset)
        var abLoopState by remember(episodeKey) { mutableStateOf<AbLoopState>(AbLoopState.Inactive) }
        val latestAbLoopState by rememberUpdatedState(abLoopState)
        var showDiagnosticsSheet by remember { mutableStateOf(false) }
        var playerMenu by remember(episodeKey, isInPipMode) { mutableStateOf<PlayerMenu?>(null) }
        var showRemaining by remember { mutableStateOf(false) }
        var controlInteraction by remember { mutableIntStateOf(0) }
        var droppedFrames by remember(episodeKey) { mutableIntStateOf(0) }
        val playerViewRef = remember { AtomicReference<WeakReference<PlayerView>?>(null) }
        var detectedChapterOp by remember(episodeKey) { mutableStateOf<LearnedOpWindow?>(null) }
        var detectedChapterEdStartMs by remember(episodeKey) { mutableStateOf<Long?>(null) }
        val learnedOpWindow = remember(
            state.donghua?.id,
            opSkippedForEpisode,
            detectedChapterOp,
            customSeriesOp,
            state.aniSkipOpWindow,
        ) {
            customSeriesOp
                ?: SmartSkipController.getLearnedSeriesOp(this@DonghuaPlayerActivity, state.donghua?.id)
                ?: detectedChapterOp
                ?: state.aniSkipOpWindow
        }
        val effectiveEdStartMs = customSeriesEdStartMs ?: detectedChapterEdStartMs ?: state.aniSkipEdStartMs

        val activeHeadersRef = remember { AtomicReference<Headers?>(null) }

        val player = remember {
            VideoOptimizationEngine.buildOptimizedPlayer(
                context = this@DonghuaPlayerActivity,
                cacheManager = cacheManager,
                preferences = videoPrefs,
                headersProvider = { activeHeadersRef.get() },
                telemetryFlow = telemetryFlow,
                audioSyncOffsetMsProvider = { audioSyncOffsetRef.get() },
            )
        }

        val pickExternalSubtitle = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri: Uri? ->
            if (uri == null) return@rememberLauncherForActivityResult
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val label = uri.lastPathSegment?.substringAfterLast('/')?.take(18)?.ifBlank { "External" } ?: "External"
            lifecycleScope.launch(Dispatchers.IO) {
                val assDoc = AssSubtitleParser.loadFromUri(this@DonghuaPlayerActivity, uri)
                withContext(Dispatchers.Main) {
                    if (assDoc != null && assDoc.cues.isNotEmpty()) {
                        styledAssCues = assDoc.cues
                        subtitlesEnabled = true
                        gestureBanner = GestureToast(null, "Styled ASS Loaded (${assDoc.cues.size} lines)")
                    } else {
                        styledAssCues = emptyList()
                        extraSubtitles = extraSubtitles + SubtitleTrack(url = uri.toString(), lang = label)
                        userSelectedSubtitle = true
                        subtitlesEnabled = true
                        gestureBanner = GestureToast(null, "Loaded Sub: $label")
                    }
                }
            }
        }

        val pickDualSubtitle = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri: Uri? ->
            if (uri == null) return@rememberLauncherForActivityResult
            lifecycleScope.launch(Dispatchers.IO) {
                val parsed = DualSubtitleController.loadCuesFromUri(this@DonghuaPlayerActivity, uri)
                withContext(Dispatchers.Main) {
                    if (parsed.isNotEmpty()) {
                        dualSubCues = parsed
                        gestureBanner = GestureToast(null, "Dual Sub Loaded (${parsed.size} lines)")
                    } else {
                        gestureBanner = GestureToast(null, "Unsupported Dual Sub (.srt/.vtt)")
                    }
                }
            }
        }

        DisposableEffect(player) {
            onPlayerCreated(player)
            mediaSessionController.attach(
                context = this@DonghuaPlayerActivity,
                player = player,
                onSkipNext = {
                    persistCurrentProgress()
                    viewModel.playEpisodeByOffset(1)
                },
                onSkipPrevious = {
                    persistCurrentProgress()
                    viewModel.playEpisodeByOffset(-1)
                },
            )
            val casGuard = ThermalCasGuard(this@DonghuaPlayerActivity).also { guard ->
                guard.start { status, powerSave ->
                    thermalStatus = status
                    powerSaveActive = powerSave
                }
            }
            thermalCasGuard = casGuard
            val listener = object : Player.Listener {
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!playWhenReady && !isInPipMode && !isLocked) controlsVisible = true
                }

                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                    updatePipParams(playing)
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    videoFormatBadge = TrackSelectorHelper.formatVideoBadge(player.videoFormat)
                    updatePipParams(player.isPlaying)
                }

                override fun onTracksChanged(tracks: Tracks) {
                    tracksRevision += 1
                    videoFormatBadge = TrackSelectorHelper.formatVideoBadge(player.videoFormat)
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (!latestIsPlayingOffline) {
                        val forbidden = generateSequence<Throwable>(error) { it.cause }
                            .filterIsInstance<InvalidResponseCodeException>()
                            .any { it.responseCode == 403 }
                        if (forbidden && viewModel.refreshExpiredStream(player.currentPosition.coerceAtLeast(0L)) {
                                if (player.playerError === error) handleStreamFailure(error)
                            }
                        ) {
                            return
                        }
                    }
                    handleStreamFailure(error)
                }

                private fun handleStreamFailure(error: PlaybackException) {
                    viewModel.recordNexusPlayback(false)
                    diagnosticHistory.recordError(error.errorCode, latestIsPlayingOffline)
                    val httpStatus = generateSequence<Throwable>(error) { it.cause }
                        .filterIsInstance<InvalidResponseCodeException>()
                        .firstOrNull()?.responseCode
                    viewModel.recordPlaybackError(error.errorCode, httpStatus, latestIsPlayingOffline)
                    if (latestIsPlayingOffline) {
                        playbackIssue = "The downloaded file could not be opened. Try downloading this episode again."
                    } else {
                        val updatedFailed = failedMirrorIndices + latestSelectedVideoIndex
                        if (latestVideos.size > 1) {
                            val failover = MirrorFailoverController.pickNextHealthyMirror(
                                videos = latestVideos,
                                currentIndex = latestSelectedVideoIndex,
                                failedIndices = updatedFailed,
                                reason = "Error ${error.errorCode}",
                            )
                            if (failover != null) {
                                diagnosticHistory.recordRecovery(PlaybackDiagnosticHistory.Recovery.MIRROR_SWITCH)
                                viewModel.recordMirrorRecovery(true)
                                failedMirrorIndices = updatedFailed
                                onSelectQuality(failover.nextIndex, player.currentPosition.coerceAtLeast(0L))
                                gestureBanner = GestureToast(XsIcon.BOLT, "Switched to ${failover.nextQuality}")
                                return
                            }
                        }
                        failedMirrorIndices = updatedFailed
                        diagnosticHistory.recordRecovery(PlaybackDiagnosticHistory.Recovery.SOURCE_FALLBACK)
                        viewModel.tryCrossExtensionFallback(player.currentPosition.coerceAtLeast(0L)) { ok, _ ->
                            if (!ok && player.playerError === error) {
                                hadNetworkErrorRef.set(true)
                                playbackIssue = when (httpStatus) {
                                    410 -> "The host has removed this video link. Try another source."
                                    404 -> "The video link was not found. It may have expired or been removed."
                                    403 -> "The host refused this link. It may have expired. Try another source."
                                    else -> "This stream couldn't play. Check your connection or try another source."
                                }
                            }
                        }
                    }
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    if (player.currentMediaItemIndex > 0) {
                        val preloadedVid = latestPreloadedNextVideo
                        if (onGaplessNextTransition()) {
                            activeHeadersRef.set(preloadedVid?.headers)
                            if (player.mediaItemCount > 1) {
                                player.removeMediaItem(0)
                            }
                            gestureBanner = GestureToast(XsIcon.BOLT, "Gapless Next Episode")
                        }
                    }
                }

                override fun onMetadata(metadata: Metadata) {
                    val detected = ChapterMarkerSkipParser.extractFromMetadata(metadata)
                    if (detected.opWindow != null && detectedChapterOp == null) {
                        detectedChapterOp = detected.opWindow
                    }
                    if (detected.edStartMs != null && detectedChapterEdStartMs == null) {
                        detectedChapterEdStartMs = detected.edStartMs
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    isBuffering = playbackState == Player.STATE_BUFFERING
                    if (playbackState == Player.STATE_READY) {
                        if (!checkingLink) playbackIssue = null
                        viewModel.recordNexusPlayback(true)
                        diagnosticHistory.recordRecovery(PlaybackDiagnosticHistory.Recovery.READY)
                        if (reportedReadyRef.compareAndSet(false, true)) {
                            val ttffMs = (android.os.SystemClock.elapsedRealtime() - episodeLoadStartedAtRef.get())
                                .coerceAtLeast(0L)
                            viewModel.recordPlaybackReady(
                                ttffMs = ttffMs,
                                isOffline = latestIsPlayingOffline,
                                recovered = failedMirrorIndices.isNotEmpty(),
                            )
                        }
                        hadNetworkErrorRef.set(false)
                        durationMs = player.duration.coerceAtLeast(0L)
                        videoFormatBadge = TrackSelectorHelper.formatVideoBadge(player.videoFormat)
                        applyAudioDsp(player.audioSessionId, latestAudioPreset, latestAudioBoost)
                        startPendingHlsPrefetch(player.currentPosition)
                    } else if (playbackState == Player.STATE_ENDED) {
                        onPersistProgress(player.duration.coerceAtLeast(0L), player.duration.coerceAtLeast(0L))
                        if (latestSleepPreset == SleepTimerPreset.END_OF_EPISODE) {
                            sleepPreset = SleepTimerPreset.OFF
                            sleepDeadlineMs = 0L
                            player.pause()
                            gestureBanner = GestureToast(XsIcon.MOON, "Sleep Timer: Episode Finished")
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
            val noisyReceiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && player.isPlaying) {
                        player.pause()
                        gestureBanner = GestureToast(XsIcon.HEADPHONES, "Headphones Unplugged · Paused")
                    }
                }
            }
            runCatching {
                ContextCompat.registerReceiver(
                    this@DonghuaPlayerActivity,
                    noisyReceiver,
                    IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }
            val connectivityMgr = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val networkCallback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    runOnUiThread {
                        if (exoPlayer !== player) return@runOnUiThread
                        val now = System.currentTimeMillis()
                        val elapsed = now - lastReconnectAttemptRef.get()
                        if (PlaybackResilienceController.shouldAutoReconnect(
                                isPlayingOffline = latestIsPlayingOffline,
                                hadNetworkFailure = hadNetworkErrorRef.get(),
                                isCurrentlyPlaying = player.isPlaying,
                                elapsedSinceLastAttemptMs = elapsed,
                            )
                        ) {
                            lastReconnectAttemptRef.set(now)
                            hadNetworkErrorRef.set(false)
                            player.prepare()
                            player.play()
                            gestureBanner = GestureToast(XsIcon.BOLT, "Network Restored · Resuming")
                        }
                    }
                }
            }
            runCatching { connectivityMgr?.registerDefaultNetworkCallback(networkCallback) }
            player.addListener(listener)
            player.addAnalyticsListener(analyticsListener)
            onDispose {
                runCatching { unregisterReceiver(noisyReceiver) }
                runCatching { connectivityMgr?.unregisterNetworkCallback(networkCallback) }
                player.removeListener(listener)
                player.removeAnalyticsListener(analyticsListener)
                cinemaAudioEngine.release()
                mediaSessionController.release()
                casGuard.release()
                if (thermalCasGuard === casGuard) {
                    thermalCasGuard = null
                }
                castProxyServer?.stop()
                castProxyServer = null
                scrubPreviewBitmap = null
                hlsPrefetcher?.release()
                hlsPrefetcher = null
                if (exoPlayer === player) {
                    exoPlayer = null
                }
                player.release()
            }
        }

        LaunchedEffect(player, fidelityPreset, cinemaColorPreset, thermalStatus, powerSaveActive) {
            val resolution = ThermalCasGuard.resolveEffectivePreset(
                requested = fidelityPreset,
                thermalStatus = thermalStatus,
                isPowerSaveMode = powerSaveActive,
            )
            val effectiveColor = if (resolution.throttled && resolution.effectivePreset == FidelityPreset.ORIGINAL) {
                CinemaColorPreset.STANDARD
            } else {
                cinemaColorPreset
            }
            val effectKey = PlaybackResilienceController.buildEffectKey(
                resolution.effectivePreset.name,
                effectiveColor.name,
            )
            if (lastAppliedEffectKey != effectKey) {
                val ok = DonghuaFidelityEnhancer.apply(player, resolution.effectivePreset, effectiveColor)
                lastAppliedEffectKey = if (ok) effectKey else "ORIGINAL:STANDARD"
                val hasGpuEffect =
                    resolution.effectivePreset != FidelityPreset.ORIGINAL ||
                        effectiveColor != CinemaColorPreset.STANDARD
                if (!ok && hasGpuEffect) {
                    gestureBanner = GestureToast(XsIcon.SPARKLE, "GPU shader unsupported on this device")
                } else if (resolution.throttled && resolution.reason != null) {
                    gestureBanner = GestureToast(
                        XsIcon.THERMAL,
                        "${resolution.reason}: GPU → ${resolution.effectivePreset.badge}",
                    )
                }
            }
        }

        // A single mirror (or the last one left) can buffer indefinitely without an error.
        LaunchedEffect(isBuffering, episodeKey, state.activeVideo, retryAttempt, checkingLink) {
            if (!isBuffering || checkingLink || state.activeVideo == null) return@LaunchedEffect
            delay(25_000L)
            if (player.playbackState == Player.STATE_BUFFERING) {
                viewModel.recordPlaybackStall(25, state.isPlayingOffline)
                playbackIssue = "Playback is taking longer than usual. You can wait or retry."
            }
        }

        // Auto-failover watchdog: if online stream stalls buffering >8s, hot-swap to next healthy mirror
        LaunchedEffect(isBuffering, episodeKey, state.selectedVideoIndex, state.videos.size) {
            if (!isBuffering || checkingLink || state.isPlayingOffline || state.videos.size <= 1) return@LaunchedEffect
            delay(MirrorFailoverController.STALL_FAILOVER_THRESHOLD_MS)
            if (MirrorFailoverController.shouldTriggerStallFailover(
                    isBuffering = isBuffering,
                    bufferingElapsedMs = MirrorFailoverController.STALL_FAILOVER_THRESHOLD_MS,
                    mirrorCount = state.videos.size,
                    failedCount = failedMirrorIndices.size,
                )
            ) {
                val updatedFailed = failedMirrorIndices + state.selectedVideoIndex
                val failover = MirrorFailoverController.pickNextHealthyMirror(
                    videos = state.videos,
                    currentIndex = state.selectedVideoIndex,
                    failedIndices = updatedFailed,
                    reason = "8s Stall",
                )
                if (failover != null) {
                    failedMirrorIndices = updatedFailed
                    onSelectQuality(failover.nextIndex, player.currentPosition.coerceAtLeast(0L))
                    gestureBanner = GestureToast(XsIcon.BOLT, "Switched to ${failover.nextQuality}")
                } else {
                    failedMirrorIndices = updatedFailed
                    viewModel.tryCrossExtensionFallback(player.currentPosition.coerceAtLeast(0L))
                }
            }
        }

        // Restore Per-Series Watch Profile (speed, skip-OP seconds, subtitle offset, preferred mirror)
        LaunchedEffect(episodeKey, state.videos.isNotEmpty()) {
            if (state.videos.isEmpty()) return@LaunchedEffect
            val profile = SeriesWatchProfileStore.getProfile(this@DonghuaPlayerActivity, state.donghua?.id)
                ?: return@LaunchedEffect
            profile.playbackSpeed?.let { savedSpeed ->
                if (savedSpeed != state.playbackSpeed) onSelectSpeed(savedSpeed)
            }
            profile.skipIntroSeconds?.let { savedOp ->
                skipIntroSecState = savedOp
            }
            profile.subtitleOffsetMs?.let { savedSubOff ->
                subtitleOffsetMs = savedSubOff
            }
            customSeriesOp = profile.toLearnedOpWindow()
            customSeriesEdStartMs = profile.customEdStartMs
            val hint = profile.preferredQualityHint
            if (!hint.isNullOrBlank() && state.videos.size > 1 && failedMirrorIndices.isEmpty()) {
                val matchedIdx = state.videos.indexOfFirst { it.quality.equals(hint, ignoreCase = true) }
                if (matchedIdx >= 0 && matchedIdx != state.selectedVideoIndex) {
                    onSelectQuality(matchedIdx, state.resumePositionMs)
                }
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
                gestureBanner = GestureToast(XsIcon.BOLT, "$sourceTag-Skipped OP")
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
                    gestureBanner = GestureToast(XsIcon.MOON, "Sleep Timer Paused")
                    break
                }
                player.volume = SmartSkipController.computeSleepFadeVolume(rem)
                delay(500L)
            }
        }

        // Auto-dismiss gesture feedback toast
        LaunchedEffect(gestureBanner) {
            if (gestureBanner != null && holdSpeedOverride == null) {
                delay(1000L)
                gestureBanner = null
            }
        }

        // Sync MediaSession metadata for lock-screen / Bluetooth / PiP display
        LaunchedEffect(state.donghua?.title, state.currentEpisode?.name, durationMs) {
            mediaSessionController.updateMetadata(
                seriesTitle = state.donghua?.title.orEmpty(),
                episodeTitle = state.currentEpisode?.name.orEmpty(),
                durationMs = durationMs,
            )
        }

        // Surface cross-extension or WebView-sniffer fallback toast
        LaunchedEffect(state.fallbackBannerMessage) {
            val msg = state.fallbackBannerMessage ?: return@LaunchedEffect
            gestureBanner = GestureToast(XsIcon.BOLT, msg)
            viewModel.clearFallbackBanner()
        }

        LaunchedEffect(
            episodeKey,
            state.activeVideo,
            state.selectedVideoIndex,
            extraSubtitles,
            subtitleOffsetMs,
            retryAttempt,
        ) {
            val video = state.activeVideo ?: return@LaunchedEffect
            playbackIssue = null
            checkingLink = false
            val rawUrl = video.videoUrl ?: video.url
            if (!state.isPlayingOffline &&
                WebViewStreamSniffer.isLikelyEmbedOrPageUrl(video)
            ) {
                player.pause()
                checkingLink = true
                viewModel.sniffAndSelectEmbedVideo(
                    index = state.selectedVideoIndex,
                    // The player may not have a media item yet. Keep the episode's pending seek.
                    preservePositionMs = state.resumePositionMs,
                ) { ok, _ ->
                    if (!ok) {
                        val failed = failedMirrorIndices + state.selectedVideoIndex
                        failedMirrorIndices = failed
                        val next = MirrorFailoverController.pickNextHealthyMirror(
                            state.videos,
                            state.selectedVideoIndex,
                            failed,
                            "Embed unavailable",
                        )
                        if (next != null) {
                            onSelectQuality(next.nextIndex, state.resumePositionMs)
                        } else {
                            viewModel.tryCrossExtensionFallback(state.resumePositionMs) { found, _ ->
                                if (!found) {
                                    checkingLink = false
                                    playbackIssue = "No working video link was found. The video may have been " +
                                        "removed or the host may be temporarily unavailable."
                                }
                            }
                        }
                    }
                }
                return@LaunchedEffect
            }
            val headersChanged = activeHeadersRef.getAndSet(video.headers) != video.headers
            val streamUrl = rawUrl
            autoNextCountdown = 0

            hlsPrefetcher?.release()
            hlsPrefetcher = null
            pendingHlsPrefetchUrl = null
            pendingHlsPrefetchHeaders = null
            if (!state.isPlayingOffline && videoPrefs.idmTurboEnabled.get() &&
                streamUrl.contains(".m3u8", ignoreCase = true)
            ) {
                // Prefetch starts after STATE_READY so the first segments are not
                // competing with the playhead on a shared last-mile pipe.
                pendingHlsPrefetchUrl = streamUrl
                pendingHlsPrefetchHeaders = video.headers
            }

            val targetMediaId = PlaybackResilienceController.buildMediaId(
                episodeId = state.currentEpisode?.id,
                streamUrl = streamUrl,
                subtitleOffsetMs = subtitleOffsetMs,
                extraSubtitleCount = extraSubtitles.size,
            )
            if (player.currentMediaItem?.mediaId == targetMediaId && !headersChanged && player.playerError == null) {
                return@LaunchedEffect
            }
            val sameEpisodeStream = player.currentMediaItem?.mediaId
                ?.startsWith("${state.currentEpisode?.id ?: 0L}:$streamUrl:") == true
            val seekTargetMs = if (sameEpisodeStream) {
                player.currentPosition.coerceAtLeast(0L)
            } else {
                state.resumePositionMs
            }
            val mediaItem = withContext(Dispatchers.IO) {
                buildMediaItem(video, state.currentEpisode?.id, extraSubtitles, subtitleOffsetMs)
            }
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .build()
            if (seekTargetMs > 0L) {
                player.setMediaItem(mediaItem, seekTargetMs)
            } else {
                player.setMediaItem(mediaItem)
            }
            player.prepare()
            player.playWhenReady = true
        }

        // Reset transient scrub & seekbar state cleanly whenever switching episodes
        LaunchedEffect(episodeKey) {
            failedMirrorIndices = emptySet()
            playbackIssue = null
            isScrubbing = false
            gestureSeekPreviewMs = null
            currentPositionMs = 0L
            bufferedPositionMs = 0L
            durationMs = 0L
            scrubPreviewBitmap = null
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .build()
        }

        // Queue preloaded next episode directly into ExoPlayer playlist for <150ms gapless transition
        LaunchedEffect(state.preloadedNextEpisode?.id, state.preloadedNextVideo, subtitleOffsetMs) {
            val nextEp = state.preloadedNextEpisode ?: return@LaunchedEffect
            val nextVid = state.preloadedNextVideo ?: return@LaunchedEffect
            val nextUrl = nextVid.videoUrl ?: nextVid.url
            val nextId = PlaybackResilienceController.buildMediaId(
                episodeId = nextEp.id,
                streamUrl = nextUrl,
                subtitleOffsetMs = subtitleOffsetMs,
                extraSubtitleCount = 0,
            )
            if (player.mediaItemCount == 1 && player.currentMediaItem?.mediaId != nextId) {
                val nextItem = withContext(Dispatchers.IO) {
                    buildMediaItem(nextVid, nextEp.id, emptyList(), subtitleOffsetMs)
                }
                if (player.mediaItemCount == 1 && player.currentMediaItem?.mediaId != nextId) {
                    player.addMediaItem(1, nextItem)
                }
            }
        }

        // Extract local video scrub preview thumbnail asynchronously while scrubbing offline/local episodes
        LaunchedEffect(isScrubbing, scrubPositionMs, state.activeVideo) {
            if (!isScrubbing) {
                scrubPreviewBitmap = null
                return@LaunchedEffect
            }
            val activeVid = state.activeVideo ?: return@LaunchedEffect
            val url = activeVid.videoUrl ?: activeVid.url
            val isLocal = url.startsWith("file:", ignoreCase = true) || url.startsWith("content:", ignoreCase = true)
            val isAdaptiveManifest = url.contains(".m3u8", ignoreCase = true) || url.contains(".mpd", ignoreCase = true)
            if (!isLocal && isAdaptiveManifest) return@LaunchedEffect
            delay(if (isLocal) 120L else 280L)
            val targetUs = scrubPositionMs.toLong().coerceAtLeast(0L) * 1_000L
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    val retriever = MediaMetadataRetriever()
                    try {
                        if (isLocal) {
                            retriever.setDataSource(this@DonghuaPlayerActivity, url.toUri())
                        } else {
                            val hdrMap = HashMap<String, String>()
                            activeVid.headers?.let { hdrs ->
                                for (i in 0 until hdrs.size) {
                                    hdrMap[hdrs.name(i)] = hdrs.value(i)
                                }
                            }
                            retriever.setDataSource(url, hdrMap)
                        }
                        retriever.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?.let { raw ->
                                val scaled = Bitmap.createScaledBitmap(raw, 320, 180, true)
                                if (scaled !== raw) raw.recycle()
                                scaled
                            }
                    } finally {
                        runCatching { retriever.release() }
                    }
                }.getOrNull()
            }
            if (bmp != null) {
                scrubPreviewBitmap = bmp
            }
        }

        // Apply playback speed (or 0.5x Slow-Mo / 2.0x Fast-Forward while long-pressing)
        LaunchedEffect(state.playbackSpeed, holdSpeedOverride) {
            val activeSpeed = holdSpeedOverride ?: state.playbackSpeed
            player.playbackParameters = PlaybackParameters(activeSpeed)
        }

        // Apply 60 FPS / High-Refresh display lock & HFR video track priority (respecting manual quality/cap)
        LaunchedEffect(player, fpsMode, tracksRevision, resolutionCap) {
            applyWindowRefreshRate(fpsMode)
            TrackSelectorHelper.applyFpsPreference(player, fpsMode, resolutionCap)
        }

        // Toggle subtitles via Media3 TrackSelectionParameters
        LaunchedEffect(subtitlesEnabled) {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitlesEnabled)
                .build()
        }

        // Prefer English subtitles by default and avoid auto-selecting foreign tracks over hardsubs
        LaunchedEffect(player, tracksRevision, subtitlesEnabled, userSelectedSubtitle) {
            TrackSelectorHelper.applyPreferredSubtitleTrack(
                player = player,
                subtitlesEnabled = subtitlesEnabled,
                hasUserChoice = userSelectedSubtitle,
            )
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
                        VideoOptimizationEngine.seekExact(player, loopTarget)
                        currentPositionMs = loopTarget
                    }
                    if (durationMs > 0L && currentPositionMs >= (durationMs * 0.65).toLong()) {
                        onTriggerNextPrebuffer()
                    }
                }
                delay(if (latestAbLoopState is AbLoopState.Active) 150L else 500L)
            }
        }

        // Safety guard: if controls ever hide mid-scrub, never leave isScrubbing stranded true
        LaunchedEffect(controlsVisible) {
            if (!controlsVisible && isScrubbing) {
                isScrubbing = false
            }
        }

        // Auto-hide controls while playing, and auto-hide Lock pill 5s after locking or tapping
        val drawerOpen = showEpisodeDrawer || showCinemaSettings || showQualitySheet || showDiagnosticsSheet
        val anySheetOpen = drawerOpen || playerMenu != null
        BackHandler(enabled = drawerOpen) {
            showEpisodeDrawer = false
            showCinemaSettings = false
            showQualitySheet = false
            showDiagnosticsSheet = false
        }

        LaunchedEffect(
            controlsVisible,
            isPlaying,
            isLocked,
            isScrubbing,
            anySheetOpen,
            controlInteraction,
            touchExplorationEnabled,
        ) {
            if (isLocked && controlsVisible && !touchExplorationEnabled) {
                delay(5_000L)
                controlsVisible = false
            } else if (PlaybackResilienceController.shouldAutoHideControls(
                    controlsVisible = controlsVisible,
                    isPlaying = isPlaying,
                    anySheetOpen = anySheetOpen,
                    isScrubbing = isScrubbing,
                    touchExplorationEnabled = touchExplorationEnabled,
                )
            ) {
                delay(3_500L)
                controlsVisible = false
            }
        }

        val bufferedAheadSeconds = ((bufferedPositionMs - currentPositionMs).coerceAtLeast(0L) / 1000L)
        val currentResizeMode = RESIZE_MODES[resizeModeIndex % RESIZE_MODES.size]
        val currentEpisodeId = state.currentEpisode?.id
        val currentDownloadTask = currentEpisodeId?.let { offlineTasks[it] }
        val latestAnySheetOpen by rememberUpdatedState(anySheetOpen)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .then(
                    if (touchExplorationEnabled && !controlsVisible && !isInPipMode) {
                        Modifier.semantics {
                            onClick(label = "Show playback controls") {
                                controlsVisible = true
                                true
                            }
                        }
                    } else {
                        Modifier
                    },
                )
                .pointerInput(isLocked, episodeKey, isInPipMode) {
                    detectTapGestures(
                        onTap = {
                            when {
                                showEpisodeDrawer -> showEpisodeDrawer = false
                                showCinemaSettings -> showCinemaSettings = false
                                showQualitySheet -> showQualitySheet = false
                                showDiagnosticsSheet -> showDiagnosticsSheet = false
                                playerMenu != null -> playerMenu = null
                                else -> controlsVisible = !controlsVisible
                            }
                        },
                        onDoubleTap = { offset ->
                            if (!isLocked && !latestAnySheetOpen) {
                                val isForward = offset.x >= size.width / 2f
                                val now = System.currentTimeMillis()
                                val accum = PlayerGestureHelper.computeAccumulatedDoubleTapMs(
                                    currentAccumMs = doubleTapAccumMs,
                                    lastTapMs = lastDoubleTapMs,
                                    nowMs = now,
                                    isForward = isForward,
                                )
                                doubleTapAccumMs = accum
                                lastDoubleTapMs = now
                                val step = if (isForward) 10_000L else -10_000L
                                val maxDur = durationMs.coerceAtLeast(0L)
                                val target = (player.currentPosition + step).coerceIn(0L, maxDur)
                                player.seekTo(target)
                                currentPositionMs = target
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val secs = accum / 1000L
                                val sign = if (secs >= 0L) "+" else ""
                                gestureBanner = GestureToast(
                                    if (isForward) XsIcon.FORWARD else XsIcon.REWIND,
                                    "${sign}${secs}s",
                                )
                            }
                        },
                        onPress = {
                            if (!isLocked && !latestAnySheetOpen) {
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    if (holdSpeedOverride != null) {
                                        holdSpeedOverride = null
                                        gestureBanner = null
                                    }
                                }
                            }
                        },
                        onLongPress = { offset ->
                            if (!isLocked && !latestAnySheetOpen) {
                                val (speed, label) = PlayerGestureHelper.resolveLongPressHoldSpeed(
                                    isLeftHalf = offset.x < size.width / 2f,
                                )
                                holdSpeedOverride = speed
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                gestureBanner = GestureToast(XsIcon.BOLT, label)
                            }
                        },
                    )
                }
                .pointerInput(isLocked) {
                    var activeAxis = DragGestureAxis.NONE
                    var startX = 0f
                    var totalDx = 0f
                    var totalDy = 0f
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            activeAxis = DragGestureAxis.NONE
                            startX = startOffset.x
                            totalDx = 0f
                            totalDy = 0f
                            gestureSeekStartMs = player.currentPosition.coerceAtLeast(0L)
                        },
                        onDragEnd = {
                            if (!isMultiTouchPinchingRef.get() && activeAxis == DragGestureAxis.HORIZONTAL_SEEK) {
                                gestureSeekPreviewMs?.let { target ->
                                    player.seekTo(target)
                                    currentPositionMs = target
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            }
                            activeAxis = DragGestureAxis.NONE
                            gestureSeekPreviewMs = null
                        },
                        onDragCancel = {
                            activeAxis = DragGestureAxis.NONE
                            gestureSeekPreviewMs = null
                        },
                        onDrag = { _, dragAmount ->
                            if (isLocked || latestAnySheetOpen || isMultiTouchPinchingRef.get()) {
                                gestureSeekPreviewMs = null
                                return@detectDragGestures
                            }
                            totalDx += dragAmount.x
                            totalDy += dragAmount.y
                            if (activeAxis == DragGestureAxis.NONE) {
                                activeAxis = PlayerGestureHelper.lockDragAxis(
                                    totalDx = totalDx,
                                    totalDy = totalDy,
                                    startX = startX,
                                    screenWidthPx = size.width.toFloat(),
                                )
                            }
                            when (activeAxis) {
                                DragGestureAxis.HORIZONTAL_SEEK -> {
                                    gestureSeekPreviewMs = PlayerGestureHelper.computeHorizontalSeekTargetMs(
                                        startPosMs = gestureSeekStartMs,
                                        totalDx = totalDx,
                                        screenWidthPx = size.width.toFloat(),
                                        durationMs = durationMs,
                                    )
                                }
                                DragGestureAxis.LEFT_BRIGHTNESS -> {
                                    val delta = -dragAmount.y / (size.height.coerceAtLeast(1) * 0.8f)
                                    brightnessLevel = (brightnessLevel + delta).coerceIn(0.05f, 1.0f)
                                    setScreenBrightness(brightnessLevel)
                                    gestureBanner = GestureToast(
                                        XsIcon.BRIGHTNESS,
                                        "${(brightnessLevel * 100).toInt()}%",
                                    )
                                }
                                DragGestureAxis.RIGHT_VOLUME -> {
                                    val delta = -dragAmount.y / (size.height.coerceAtLeast(1) * 0.8f)
                                    volumeFraction = (volumeFraction + delta).coerceIn(0f, 1f)
                                    val targetVol = (volumeFraction * maxVolume).toInt().coerceIn(0, maxVolume)
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                    gestureBanner = GestureToast(
                                        XsIcon.VOLUME,
                                        "${(volumeFraction * 100).toInt()}%",
                                    )
                                }
                                DragGestureAxis.NONE -> Unit
                            }
                        },
                    )
                }
                .pointerInput(isLocked) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var zoomAccum = 1f
                        var pinchHandled = false
                        try {
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.size >= 2) {
                                    isMultiTouchPinchingRef.set(true)
                                    gestureSeekPreviewMs = null
                                }
                                if (!isLocked && !latestAnySheetOpen && event.changes.size >= 2 && !pinchHandled) {
                                    zoomAccum *= event.calculateZoom()
                                    if (zoomAccum >= 1.18f) {
                                        resizeModeIndex = 1 // Crop (Fill)
                                        pinchHandled = true
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        gestureBanner = GestureToast(null, "Pinch: Fill Screen")
                                    } else if (zoomAccum <= 0.85f) {
                                        resizeModeIndex = 0 // Fit
                                        pinchHandled = true
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        gestureBanner = GestureToast(null, "Pinch: Fit Screen")
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            isMultiTouchPinchingRef.set(false)
                        }
                    }
                },
        ) {
            if (state.activeVideo != null) {
                val captionStyle = remember(subtitleGoldState, subtitleEdgeStyle) {
                    TrackSelectorHelper.buildCaptionStyle(subtitleGoldState, subtitleEdgeStyle)
                }
                val captionKey = remember(
                    subtitleGoldState,
                    subtitleScaleState,
                    subtitleEdgeStyle,
                    subtitleBottomPaddingPct,
                    followSystemCaptionStyle,
                ) {
                    val base = (if (subtitleGoldState) 1 else 0) * 100_000 + subtitleEdgeStyle.ordinal * 10_000
                    base + subtitleScaleState * 100 + subtitleBottomPaddingPct +
                        if (followSystemCaptionStyle) 1_000_000 else 0
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            this.player = player
                            useController = false
                            resizeMode = currentResizeMode.first
                            subtitleView?.apply {
                                if (followSystemCaptionStyle) {
                                    setUserDefaultStyle()
                                    setUserDefaultTextSize()
                                } else {
                                    setStyle(captionStyle)
                                    setFractionalTextSize(
                                        SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * (subtitleScaleState / 100f),
                                    )
                                }
                                setBottomPaddingFraction(subtitleBottomPaddingPct / 100f)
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
                                if (followSystemCaptionStyle) {
                                    setUserDefaultStyle()
                                    setUserDefaultTextSize()
                                } else {
                                    setStyle(captionStyle)
                                    setFractionalTextSize(
                                        SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * (subtitleScaleState / 100f),
                                    )
                                }
                                setBottomPaddingFraction(subtitleBottomPaddingPct / 100f)
                            }
                        }
                    },
                    onRelease = { view ->
                        playerViewRef.set(null)
                        view.player = null
                    },
                )
            }

            if (warmFilterPreset != WarmFilterPreset.OFF) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(warmFilterPreset.overlayArgb)),
                )
            }

            if (nightDimmerPercent > 0) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = nightDimmerPercent / 100f)),
                )
            }

            // Styled ASS/SSA Subtitle Overlay (9-point alignment + \pos(x,y) + colors + bold/italic)
            if (subtitlesEnabled && styledAssCues.isNotEmpty()) {
                val activeAssCues = AssSubtitleParser.resolveActiveCues(
                    cues = styledAssCues,
                    positionMs = currentPositionMs,
                    offsetMs = subtitleOffsetMs.toLong(),
                )
                if (activeAssCues.isNotEmpty()) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp, vertical = 18.dp),
                    ) {
                        val boxWidth = maxWidth
                        val boxHeight = maxHeight
                        activeAssCues.forEach { cue ->
                            val cueModifier = if (cue.posXFraction != null && cue.posYFraction != null) {
                                Modifier.offset(
                                    x = (boxWidth * cue.posXFraction - 80.dp)
                                        .coerceIn(0.dp, (boxWidth - 120.dp).coerceAtLeast(0.dp)),
                                    y = (boxHeight * cue.posYFraction - 16.dp)
                                        .coerceIn(0.dp, (boxHeight - 40.dp).coerceAtLeast(0.dp)),
                                )
                            } else {
                                val alignment = when (cue.alignment) {
                                    1 -> Alignment.BottomStart
                                    3 -> Alignment.BottomEnd
                                    4 -> Alignment.CenterStart
                                    5 -> Alignment.Center
                                    6 -> Alignment.CenterEnd
                                    7 -> Alignment.TopStart
                                    8 -> Alignment.TopCenter
                                    9 -> Alignment.TopEnd
                                    else -> Alignment.BottomCenter
                                }
                                Modifier.align(alignment)
                            }
                            Text(
                                text = cue.text,
                                color = Color(cue.primaryColorArgb),
                                fontSize = (18f * (subtitleScaleState / 100f)).coerceIn(12f, 34f).sp,
                                fontWeight = if (cue.bold) FontWeight.Bold else FontWeight.SemiBold,
                                fontStyle = if (cue.italic) FontStyle.Italic else FontStyle.Normal,
                                textAlign = TextAlign.Center,
                                style = TextStyle(
                                    shadow = Shadow(
                                        color = Color(cue.outlineColorArgb),
                                        offset = Offset(1.5f, 1.5f),
                                        blurRadius = 4f,
                                    ),
                                ),
                                modifier = cueModifier.padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            // Dual-Language Secondary Subtitle Overlay
            if (subtitlesEnabled && dualSubCues.isNotEmpty()) {
                val activeDualLine = DualSubtitleController.findActiveCueText(
                    cues = dualSubCues,
                    positionMs = currentPositionMs,
                    offsetMs = subtitleOffsetMs,
                )
                if (!activeDualLine.isNullOrBlank()) {
                    val dualSubTopPad = PlaybackResilienceController.computeDualSubTopPaddingDp(
                        controlsVisible = controlsVisible,
                        isLocked = isLocked,
                        hasGestureBanner = gestureBanner != null,
                    ).dp
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xAA09100F),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = dualSubTopPad, start = 28.dp, end = 28.dp),
                    ) {
                        Text(
                            text = activeDualLine,
                            color = if (subtitleGoldState) Color(0xFF5EEAD4) else Color(0xFFE8C06A),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            // Live Horizontal Swipe-to-Scrub Floating Center HUD
            val swipeTarget = gestureSeekPreviewMs
            if (swipeTarget != null && !isLocked) {
                val delta = swipeTarget - gestureSeekStartMs
                val sign = if (delta >= 0L) "+" else "-"
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xEE09100F),
                    border = BorderStroke(1.dp, Color(0x995EEAD4)),
                    modifier = Modifier.align(Alignment.Center),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "${formatTime(swipeTarget)} / ${formatTime(durationMs)}",
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "$sign${formatTime(kotlin.math.abs(delta))}",
                            color = Color(0xFF5EEAD4),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            if (state.isLoading ||
                ((checkingLink || isBuffering) && state.errorMessage == null && playbackIssue == null)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            // Floating Skip ED Pill (floating Skip OP removed to keep playback unobtrusive)
            val showSkipEd =
                !isLocked && !isInPipMode && playerMenu == null &&
                    SmartSkipController.shouldShowSkipEdPill(
                        positionMs = currentPositionMs,
                        durationMs = durationMs,
                        hasNextEpisode = state.hasNextEpisode,
                        detectedEdStartMs = effectiveEdStartMs,
                    )
            AnimatedVisibility(
                visible = showSkipEd,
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
                    .padding(
                        end = 24.dp,
                        bottom = if (controlsVisible) (if (isPortraitMode) 248.dp else 112.dp) else 28.dp,
                    ),
            ) {
                JadeActionPill(
                    label = "SKIP ED · NEXT EP",
                    goldRim = true,
                    onClick = onNextEpisode,
                )
            }

            // Gesture Feedback Pill (Brightness / Volume / Double-Tap Seek / 2x Hold)
            AnimatedVisibility(
                visible = gestureBanner != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = if (isPortraitMode) 176.dp else 64.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xCC0D1214),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        gestureBanner?.icon?.let { icon ->
                            XianStreamIcon(icon = icon, size = 18.dp)
                        }
                        Text(
                            text = gestureBanner?.text.orEmpty(),
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            // Screen Lock Floating Unlock Pill
            AnimatedVisibility(
                visible = !isInPipMode && isLocked && controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 24.dp),
            ) {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        isLocked = false
                    },
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondary,
                        contentColor = MaterialTheme.colorScheme.onSecondary,
                    ),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        XianStreamIcon(icon = XsIcon.UNLOCK, size = 18.dp)
                        Text("Unlock Screen", fontWeight = FontWeight.Bold)
                    }
                }
            }

            // 4-Second Undo Skip OP Pill
            AnimatedVisibility(
                visible = !isInPipMode && undoSkipPositionMs != null && !isLocked && playerMenu == null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(
                        start = 24.dp,
                        bottom = if (controlsVisible) (if (isPortraitMode) 248.dp else 112.dp) else 28.dp,
                    ),
            ) {
                JadeActionPill(
                    label = "UNDO SKIP",
                    goldRim = false,
                    onClick = {
                        val rewindTo = undoSkipPositionMs ?: return@JadeActionPill
                        undoSkipPositionMs = null
                        player.seekTo(rewindTo)
                        gestureBanner = GestureToast(XsIcon.REWIND, "REWOUND TO OP")
                    },
                )
            }

            // Netflix-Style Up Next Episode Countdown Card
            val nextEpisodeTitle = remember(state.episodes, state.currentEpisode) {
                val idx = state.episodes.indexOfFirst { it.id == state.currentEpisode?.id }
                if (idx >= 0 && idx + 1 < state.episodes.size) state.episodes[idx + 1].name else "Next Episode"
            }
            AnimatedVisibility(
                visible = !isInPipMode && autoNextCountdown > 0 && state.hasNextEpisode,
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
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    XianStreamIcon(icon = XsIcon.PLAY, size = 14.dp)
                                    Text("Play Next")
                                }
                            }
                            OutlinedButton(onClick = { autoNextCountdown = 0 }) {
                                Text("Cancel", color = Color.White)
                            }
                        }
                    }
                }
            }

            // Full Interactive HUD Overlay (hidden when locked)
            AnimatedVisibility(
                visible = !isInPipMode && controlsVisible && !isLocked && state.errorMessage == null &&
                    !showEpisodeDrawer && !showCinemaSettings && !showQualitySheet && !showDiagnosticsSheet,
                modifier = Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        controlInteraction++
                    }
                },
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
                    isScrubbing = isScrubbing,
                    scrubDeltaMs = scrubPositionMs.toLong() - currentPositionMs,
                    scrubPreviewBitmap = scrubPreviewBitmap,
                    scrubChapterLabel = run {
                        val posMs = scrubPositionMs.toLong()
                        val op = learnedOpWindow
                        val edStart = effectiveEdStartMs
                            ?: if (durationMs >= 240_000L) (durationMs - 90_000L).coerceAtLeast(0L) else null
                        val nearBookmark = sceneBookmarks.firstOrNull {
                            kotlin.math.abs(it.positionMs - posMs) <= 8_000L
                        }
                        when {
                            nearBookmark != null -> nearBookmark.label
                            op != null && posMs in op.startMs..(op.startMs + op.skipSeconds * 1000L) -> "Opening (OP)"
                            edStart != null && posMs >= edStart -> "Ending (ED)"
                            else -> null
                        }
                    },
                    bufferedPositionMs = bufferedPositionMs,
                    durationMs = durationMs,
                    playbackSpeed = state.playbackSpeed,
                    videos = state.videos,
                    selectedVideoIndex = state.selectedVideoIndex,
                    hasPreviousEpisode = state.hasPreviousEpisode,
                    hasNextEpisode = state.hasNextEpisode,
                    showTelemetry = showTelemetry,
                    showIntro = !opSkippedForEpisode &&
                        currentPositionMs <= (learnedOpWindow?.startMs ?: 0L) + 180_000L,
                    menu = playerMenu,
                    showRemaining = showRemaining,
                    modeLabel = streamQualityMode.badge,
                    autoSkipEnabled = autoSkipEnabled,
                    sleepLabel = if (sleepPreset == SleepTimerPreset.OFF) {
                        null
                    } else {
                        SmartSkipController.formatSleepCountdown(sleepPreset, sleepRemainingMs).removePrefix("Sleep: ")
                    },
                    onMenu = { playerMenu = it },
                    onToggleRemaining = { showRemaining = !showRemaining },
                    onChangeMode = {
                        val next = streamQualityMode.next()
                        streamQualityMode = next
                        resolutionCap = TrackSelectorHelper.syncResolutionCapForMode(next)
                        TrackSelectorHelper.applyStreamQualityMode(player, next)
                    },
                    onToggleAutoSkip = {
                        autoSkipEnabled = !autoSkipEnabled
                        videoPrefs.autoSkipIntro.set(autoSkipEnabled)
                    },
                    onCycleSleep = {
                        val next = sleepPreset.next()
                        sleepPreset = next
                        sleepDeadlineMs = if (next.durationMs > 0L) System.currentTimeMillis() + next.durationMs else 0L
                    },
                    onCinema = { showCinemaSettings = true },
                    skipIntroSec = skipIntroSecState,
                    subtitlesEnabled = subtitlesEnabled,
                    audioBoostEnabled = audioBoostEnabled,
                    isPortrait = isPortraitMode,
                    resizeLabel = currentResizeMode.second,
                    videoFormatBadge = videoFormatBadge,
                    fidelityBadge = if (fidelityPreset != FidelityPreset.ORIGINAL) fidelityPreset.badge else null,
                    liveStatusStrip = PlayerGestureHelper.formatLiveStatusStrip(
                        nowEpochMs = System.currentTimeMillis(),
                        batteryPercent = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
                        remainingMs = (durationMs - currentPositionMs).coerceAtLeast(0L),
                        playbackSpeed = state.playbackSpeed,
                    ),
                    sceneBookmarkFractions = if (durationMs > 0L) {
                        sceneBookmarks.map { (it.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) }
                    } else {
                        emptyList()
                    },
                    opRangeFraction = if (durationMs > 0L && learnedOpWindow != null) {
                        val s = (learnedOpWindow.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        val opEndMs = learnedOpWindow.startMs + learnedOpWindow.skipSeconds * 1000L
                        val e = (opEndMs.toFloat() / durationMs.toFloat()).coerceIn(s, 1f)
                        s..e
                    } else {
                        null
                    },
                    edStartFraction = if (durationMs >= 240_000L) {
                        val edMs = effectiveEdStartMs ?: (durationMs - 90_000L)
                        (edMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    } else {
                        null
                    },
                    telemetry = telemetry,
                    onBack = onBack,
                    onEnterPiP = onEnterPiP,
                    onLockScreen = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        isLocked = true
                        controlsVisible = true
                    },
                    onOpenEpisodeDrawer = { showEpisodeDrawer = true },
                    onToggleSubtitles = {
                        subtitlesEnabled = !subtitlesEnabled
                        gestureBanner = GestureToast(
                            null,
                            if (subtitlesEnabled) "CC Subtitles On" else "CC Subtitles Off",
                        )
                    },
                    onToggleAudioBoost = {
                        audioBoostEnabled = !audioBoostEnabled
                        gestureBanner = GestureToast(
                            XsIcon.VOLUME,
                            if (audioBoostEnabled) "200% Boost On" else "Boost Off",
                        )
                    },
                    onCycleResizeMode = {
                        resizeModeIndex = (resizeModeIndex + 1) % RESIZE_MODES.size
                        gestureBanner = GestureToast(null, "Aspect: ${RESIZE_MODES[resizeModeIndex].second}")
                    },
                    onToggleOrientation = {
                        val nextMode = PlayerOrientationMode.toggleFromCurrent(isPortraitMode)
                        applyOrientationMode(nextMode)
                        gestureBanner = GestureToast(null, "Orientation: ${nextMode.label}")
                    },
                    onDownloadOffline = onDownloadOffline,
                    onPauseOfflineDownload = onPauseOfflineDownload,
                    onTogglePlayPause = {
                        if (player.isPlaying) player.pause() else player.play()
                    },
                    onSeekBackward = {
                        val target = (player.currentPosition - 10_000L).coerceAtLeast(0L)
                        player.seekTo(target)
                        currentPositionMs = target
                    },
                    onSeekForward = {
                        val target = (player.currentPosition + 10_000L).coerceAtMost(durationMs.coerceAtLeast(0L))
                        player.seekTo(target)
                        currentPositionMs = target
                    },
                    onStepFrame = { forward ->
                        val fps = player.videoFormat?.frameRate ?: 0f
                        val target = PlaybackLoopController.stepPositionMs(
                            currentPosMs = player.currentPosition,
                            durationMs = durationMs,
                            frameRateHz = fps,
                            forward = forward,
                        )
                        VideoOptimizationEngine.seekExact(player, target)
                        currentPositionMs = target
                        gestureBanner = GestureToast(
                            if (forward) XsIcon.FORWARD else XsIcon.REWIND,
                            if (forward) "+1 Frame" else "-1 Frame",
                        )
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
                        val skipTarget = (startPos + skipIntroSecState * 1000L)
                            .coerceAtMost(durationMs.coerceAtLeast(0L))
                        player.seekTo(skipTarget)
                        currentPositionMs = skipTarget
                        gestureBanner = GestureToast(XsIcon.FORWARD, "SKIPPED OP +${skipIntroSecState}s · LEARNED")
                    },
                    onScrub = { value ->
                        isScrubbing = true
                        scrubPositionMs = value
                    },
                    onScrubFinished = {
                        val target = scrubPositionMs.toLong().coerceIn(0L, durationMs.coerceAtLeast(0L))
                        player.seekTo(target)
                        currentPositionMs = target
                        isScrubbing = false
                    },
                    onPreviousEpisode = onPreviousEpisode,
                    onNextEpisode = onNextEpisode,
                    onOpenQualitySheet = {
                        showQualitySheet = true
                        showCinemaSettings = false
                    },
                    onSelectSpeed = { spd ->
                        onSelectSpeed(spd)
                        SeriesWatchProfileStore.updateProfile(this@DonghuaPlayerActivity, state.donghua?.id) {
                            it.copy(playbackSpeed = spd)
                        }
                    },
                )
            }

            CinemaSettingsSheet(
                visible = showCinemaSettings && !isLocked,
                skipIntroSecState = skipIntroSecState,
                subtitleGoldState = subtitleGoldState,
                followSystemCaptionStyle = followSystemCaptionStyle,
                autoPlayNextEnabled = autoPlayNextEnabled,
                subtitleScaleState = subtitleScaleState,
                subtitleEdgeStyle = subtitleEdgeStyle,
                subtitleBottomPaddingPct = subtitleBottomPaddingPct,
                nightDimmerPercent = nightDimmerPercent,
                warmFilterPreset = warmFilterPreset,
                isCastActive = isCastActive,
                fidelityPreset = fidelityPreset,
                audioPreset = audioPreset,
                abLoopState = abLoopState,
                cinemaColorPreset = cinemaColorPreset,
                dualSubLoaded = dualSubCues.isNotEmpty(),
                backgroundAudioEnabled = bgAudioState,
                audioSyncOffsetMs = audioSyncOffsetMs,
                subtitleOffsetMs = subtitleOffsetMs,
                showDiagnosticsSheet = showDiagnosticsSheet,
                onClose = { showCinemaSettings = false },
                onSelectSkipIntro = { sec ->
                    skipIntroSecState = sec
                    videoPrefs.skipIntroSeconds.set(sec)
                    SeriesWatchProfileStore.updateProfile(this@DonghuaPlayerActivity, state.donghua?.id) {
                        it.copy(skipIntroSeconds = sec)
                    }
                    gestureBanner = GestureToast(XsIcon.FORWARD, "Skip OP set to ${sec}s")
                },
                onToggleSystemCaptionStyle = {
                    followSystemCaptionStyle = !followSystemCaptionStyle
                    videoPrefs.followSystemCaptionStyle.set(followSystemCaptionStyle)
                },
                onToggleSubtitleGold = {
                    subtitleGoldState = !subtitleGoldState
                    videoPrefs.subtitleGoldAccent.set(subtitleGoldState)
                    gestureBanner = GestureToast(
                        null,
                        if (subtitleGoldState) "Subtitles: Jade Gold" else "Subtitles: White",
                    )
                },
                onToggleAutoPlayNext = {
                    autoPlayNextEnabled = !autoPlayNextEnabled
                    videoPrefs.autoPlayNextEpisode.set(autoPlayNextEnabled)
                    gestureBanner = GestureToast(null, if (autoPlayNextEnabled) "Up Next: ON" else "Up Next: OFF")
                },
                onCycleSubtitleScale = {
                    val nextScale = when (subtitleScaleState) {
                        in 0..90 -> 100
                        in 91..110 -> 120
                        in 111..130 -> 140
                        else -> 85
                    }
                    subtitleScaleState = nextScale
                    videoPrefs.subtitleScalePercent.set(nextScale)
                    gestureBanner = GestureToast(null, "Sub Size: $nextScale%")
                },
                onCycleSubtitleEdgeStyle = {
                    val next = subtitleEdgeStyle.next()
                    subtitleEdgeStyle = next
                    videoPrefs.subtitleEdgeStyle.set(next.ordinal)
                    gestureBanner = GestureToast(null, "Sub Style: ${next.label}")
                },
                onCycleSubtitlePadding = {
                    val next = TrackSelectorHelper.nextSubtitlePaddingPercent(subtitleBottomPaddingPct)
                    subtitleBottomPaddingPct = next
                    videoPrefs.subtitleBottomPaddingPercent.set(next)
                    gestureBanner = GestureToast(null, "Sub Height: $next%")
                },
                onCycleNightDimmer = {
                    val next = TrackSelectorHelper.nextNightDimmerPercent(nightDimmerPercent)
                    nightDimmerPercent = next
                    videoPrefs.nightDimmerPercent.set(next)
                    gestureBanner = GestureToast(
                        XsIcon.MOON,
                        if (next > 0) "Night Dimmer: $next%" else "Night Dimmer: OFF",
                    )
                },
                onCycleWarmFilter = {
                    val next = warmFilterPreset.next()
                    warmFilterPreset = next
                    videoPrefs.warmFilterPreset.set(next.ordinal)
                    gestureBanner = GestureToast(XsIcon.MOON, "Eye-Care: ${next.label}")
                },
                onAddSceneBookmark = {
                    val epId = state.currentEpisode?.id
                    if (epId != null) {
                        sceneBookmarks = SceneBookmarkStore.addBookmark(
                            context = this@DonghuaPlayerActivity,
                            episodeId = epId,
                            positionMs = player.currentPosition,
                        )
                        gestureBanner = GestureToast(
                            XsIcon.SPARKLE,
                            "Bookmarked ${formatTime(player.currentPosition)}",
                        )
                    }
                },
                onCastToTv = {
                    val activeVid = state.activeVideo
                    if (isCastActive) {
                        castProxyServer?.stop()
                        castProxyServer = null
                        isCastActive = false
                        gestureBanner = GestureToast(null, "Cast Proxy Stopped")
                    } else if (activeVid != null) {
                        val proxy = castProxyServer
                            ?: LocalCastProxyServer(cacheManager.videoOkHttpClient).also { castProxyServer = it }
                        val url = activeVid.videoUrl ?: activeVid.url
                        val session = proxy.startOrUpdate(url, activeVid.headers)
                        isCastActive = true
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("XianStream Cast URL", session.streamUrl))
                        showCinemaSettings = false
                        gestureBanner = GestureToast(XsIcon.CLIPBOARD, "Cast URL Copied · Launching TV")
                        runCatching {
                            val castIntent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(session.streamUrl.toUri(), LocalCastProxyServer.inferMimeType(url))
                                val series = state.donghua?.title.orEmpty()
                                val epName = state.currentEpisode?.name.orEmpty()
                                val titleText = "$series - $epName"
                                putExtra("title", titleText)
                            }
                            startActivity(Intent.createChooser(castIntent, "Cast / Open on TV or Player"))
                        }
                    }
                },
                onSelectFidelity = { preset ->
                    fidelityPreset = preset
                    videoPrefs.videoFidelityPreset.set(preset.ordinal)
                    val res = ThermalCasGuard.resolveEffectivePreset(preset, thermalStatus, powerSaveActive)
                    if (!res.throttled) {
                        gestureBanner = GestureToast(XsIcon.SPARKLE, "Fidelity: ${preset.label}")
                    }
                },
                onSelectAudioPreset = { preset ->
                    audioPreset = preset
                    videoPrefs.cinemaAudioPreset.set(preset.ordinal)
                    gestureBanner = GestureToast(XsIcon.HEADPHONES, "Audio DSP: ${preset.label}")
                },
                onToggleAbLoop = {
                    val next = PlaybackLoopController.togglePoint(
                        abLoopState,
                        player.currentPosition,
                        durationMs,
                    )
                    abLoopState = next
                    gestureBanner = GestureToast(XsIcon.LOOP, PlaybackLoopController.formatBadge(next))
                },
                onCaptureFrame = {
                    showCinemaSettings = false
                    FrameCaptureHelper.captureFrame(
                        context = this@DonghuaPlayerActivity,
                        playerView = playerViewRef.get()?.get(),
                        seriesTitle = state.donghua?.title,
                        episodeName = state.currentEpisode?.name,
                        positionMs = player.currentPosition,
                        scope = lifecycleScope,
                    ) { _, msg ->
                        gestureBanner = GestureToast(XsIcon.CAMERA, msg)
                    }
                },
                onToggleDiagnostics = {
                    showCinemaSettings = false
                    showDiagnosticsSheet = !showDiagnosticsSheet
                },
                onStepAudioSync = { delta ->
                    val next = SyncOffsetController.stepAudioOffsetMs(audioSyncOffsetMs, delta)
                    audioSyncOffsetMs = next
                    audioSyncOffsetRef.set(next)
                    videoPrefs.audioSyncOffsetMs.set(next)
                    gestureBanner = GestureToast(
                        XsIcon.HEADPHONES,
                        SyncOffsetController.formatOffsetBadge("BT Audio Sync", next),
                    )
                },
                onResetAudioSync = {
                    audioSyncOffsetMs = 0
                    audioSyncOffsetRef.set(0)
                    videoPrefs.audioSyncOffsetMs.set(0)
                    gestureBanner = GestureToast(XsIcon.HEADPHONES, "BT Audio Sync: 0ms")
                },
                onStepSubtitleSync = { delta ->
                    val next = SyncOffsetController.stepSubtitleOffsetMs(subtitleOffsetMs, delta)
                    subtitleOffsetMs = next
                    SeriesWatchProfileStore.updateProfile(this@DonghuaPlayerActivity, state.donghua?.id) {
                        it.copy(subtitleOffsetMs = next)
                    }
                    gestureBanner = GestureToast(
                        null,
                        SyncOffsetController.formatOffsetBadge("Subtitle Sync", next),
                    )
                },
                onResetSubtitleSync = {
                    subtitleOffsetMs = 0
                    SeriesWatchProfileStore.updateProfile(this@DonghuaPlayerActivity, state.donghua?.id) {
                        it.copy(subtitleOffsetMs = 0)
                    }
                    gestureBanner = GestureToast(null, "Subtitle Sync: 0ms")
                },
                onLoadExternalSubtitle = {
                    showCinemaSettings = false
                    pickExternalSubtitle.launch(arrayOf("*/*"))
                },
                onSelectColorPreset = { preset ->
                    cinemaColorPreset = preset
                    videoPrefs.cinemaColorPreset.set(preset.ordinal)
                    gestureBanner = GestureToast(XsIcon.SPARKLE, "Color: ${preset.label}")
                },
                onLoadOrClearDualSub = {
                    if (dualSubCues.isNotEmpty()) {
                        dualSubCues = emptyList()
                        gestureBanner = GestureToast(null, "Dual Sub Cleared")
                    } else {
                        showCinemaSettings = false
                        pickDualSubtitle.launch(arrayOf("*/*"))
                    }
                },
                onMarkOpStart = {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val updated = SeriesWatchProfileStore.updateProfile(
                        this@DonghuaPlayerActivity,
                        state.donghua?.id,
                    ) {
                        val fallbackEnd = pos + skipIntroSecState * 1000L
                        val end = it.customOpEndMs?.takeIf { e -> e > pos + 15_000L } ?: fallbackEnd
                        it.copy(customOpStartMs = pos, customOpEndMs = end)
                    }
                    customSeriesOp = updated?.toLearnedOpWindow()
                    gestureBanner = GestureToast(XsIcon.FORWARD, "OP Start: ${formatTime(pos)}")
                },
                onMarkOpEnd = {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val updated = SeriesWatchProfileStore.updateProfile(
                        this@DonghuaPlayerActivity,
                        state.donghua?.id,
                    ) {
                        val start = it.customOpStartMs?.takeIf { s -> s < pos - 15_000L }
                            ?: (pos - skipIntroSecState * 1000L).coerceAtLeast(0L)
                        it.copy(customOpStartMs = start, customOpEndMs = pos)
                    }
                    customSeriesOp = updated?.toLearnedOpWindow()
                    gestureBanner = GestureToast(XsIcon.FORWARD, "OP End: ${formatTime(pos)}")
                },
                onMarkEdStart = {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    SeriesWatchProfileStore.updateProfile(this@DonghuaPlayerActivity, state.donghua?.id) {
                        it.copy(customEdStartMs = pos)
                    }
                    customSeriesEdStartMs = pos
                    gestureBanner = GestureToast(XsIcon.FORWARD, "ED Start: ${formatTime(pos)}")
                },
                onClearCustomMarkers = {
                    SeriesWatchProfileStore.updateProfile(this@DonghuaPlayerActivity, state.donghua?.id) {
                        it.copy(customOpStartMs = null, customOpEndMs = null, customEdStartMs = null)
                    }
                    customSeriesOp = null
                    customSeriesEdStartMs = null
                    gestureBanner = GestureToast(null, "OP/ED Markers Cleared")
                },
                onToggleBackgroundAudio = {
                    bgAudioState = !bgAudioState
                    backgroundAudioEnabled = bgAudioState
                    gestureBanner = GestureToast(
                        XsIcon.HEADPHONES,
                        if (bgAudioState) "Background Audio: ON" else "Background Audio: OFF",
                    )
                },
            )

            val abLoopBottomPad = when {
                undoSkipPositionMs != null -> if (controlsVisible) 168.dp else 84.dp
                controlsVisible -> 112.dp
                else -> 28.dp
            }
            AnimatedVisibility(
                visible = !isInPipMode && abLoopState !is AbLoopState.Inactive && !isLocked,
                enter = fadeIn() + scaleIn(initialScale = 0.92f),
                exit = fadeOut() + scaleOut(targetScale = 0.92f),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 24.dp, bottom = abLoopBottomPad),
            ) {
                JadeActionPill(
                    label = PlaybackLoopController.formatBadge(abLoopState),
                    leadingIcon = XsIcon.LOOP,
                    goldRim = abLoopState is AbLoopState.Active,
                    onClick = {
                        val next = PlaybackLoopController.togglePoint(
                            abLoopState,
                            player.currentPosition,
                            durationMs,
                        )
                        abLoopState = next
                        gestureBanner = GestureToast(XsIcon.LOOP, PlaybackLoopController.formatBadge(next))
                    },
                )
            }

            if (showDiagnosticsSheet && !isLocked) {
                val diag = StreamDiagnosticsHelper.inspect(
                    player = player,
                    telemetry = telemetry,
                    bufferedAheadSec = bufferedAheadSeconds,
                    droppedFrames = droppedFrames,
                    isPlayingOffline = state.isPlayingOffline,
                    fidelityPreset = fidelityPreset,
                    audioPreset = audioPreset,
                )
                StreamDiagnosticsSheet(
                    visible = true,
                    snapshot = diag,
                    onCopyReport = {
                        val report = StreamDiagnosticsHelper.formatClipboardReport(
                            diag,
                            BuildConfig.VERSION_NAME,
                            libraryExtensionVersion,
                            diagnosticHistory,
                        )
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("XianStream Telemetry", report))
                        gestureBanner = GestureToast(XsIcon.CLIPBOARD, "Telemetry copied")
                    },
                    onClose = { showDiagnosticsSheet = false },
                )
            }

            QualityResolutionSheet(
                visible = showQualitySheet && !isLocked,
                nexus = {
                    if (!state.isPlayingOffline) {
                        NexusPanel(
                            episodeId = state.currentEpisode?.id,
                            searching = state.nexusSearching,
                            matches = state.nexusMatches,
                            onFind = viewModel::findSources,
                            onSelect = { video ->
                                viewModel.selectNexus(video, player.currentPosition.coerceAtLeast(0L))
                                showQualitySheet = false
                            },
                        )
                    }
                },
                player = player,
                tracksRevision = tracksRevision,
                videos = state.videos,
                selectedVideoIndex = state.selectedVideoIndex,
                resolutionCap = resolutionCap,
                fpsMode = fpsMode,
                subtitlesEnabled = subtitlesEnabled,
                onClose = { showQualitySheet = false },
                onSelectVideoSource = { idx, video ->
                    onSelectQuality(idx, player.currentPosition.coerceAtLeast(0L))
                    SeriesWatchProfileStore.updateProfile(this@DonghuaPlayerActivity, state.donghua?.id) {
                        it.copy(preferredQualityHint = video.quality)
                    }
                    gestureBanner = GestureToast(null, "SOURCE: ${video.quality}")
                    showQualitySheet = false
                },
                onSelectVideoTrack = { track ->
                    TrackSelectorHelper.selectVideoTrack(player, track)
                    resolutionCap = ResolutionCap.AUTO
                    gestureBanner = GestureToast(null, "QUALITY: ${track.label.uppercase()}")
                    showQualitySheet = false
                },
                onSelectAutoVideoTrack = {
                    TrackSelectorHelper.clearVideoTrackOverride(player)
                    resolutionCap = ResolutionCap.AUTO
                    streamQualityMode = StreamQualityMode.AUTO
                    gestureBanner = GestureToast(null, "QUALITY: AUTO ABR")
                    showQualitySheet = false
                },
                onSelectResolutionCap = { cap ->
                    resolutionCap = cap
                    streamQualityMode = TrackSelectorHelper.syncModeForResolutionCap(cap)
                    TrackSelectorHelper.applyResolutionCap(player, cap)
                    val adaptiveTracks = TrackSelectorHelper.listVideoTracks(player)
                    if (adaptiveTracks.size <= 1 && state.videos.size > 1) {
                        val prefer60 = fpsMode != FpsPreferenceMode.AUTO
                        val matchedIdx = TrackSelectorHelper.findBestVideoIndexForCap(state.videos, cap, prefer60)
                        if (matchedIdx != null && matchedIdx != state.selectedVideoIndex) {
                            onSelectQuality(matchedIdx, player.currentPosition.coerceAtLeast(0L))
                        }
                    }
                    gestureBanner = GestureToast(null, "QUALITY: ${cap.label.uppercase()}")
                    showQualitySheet = false
                },
                onSelectFpsMode = { mode ->
                    fpsMode = mode
                    videoPrefs.fpsPreferenceMode.set(mode.ordinal)
                    val hzLabel = applyWindowRefreshRate(mode)
                    TrackSelectorHelper.applyFpsPreference(player, mode, resolutionCap)
                    if (mode != FpsPreferenceMode.AUTO && state.videos.size > 1) {
                        val hfrIdx = state.videos.indexOfFirst { TrackSelectorHelper.isSixtyFpsLabel(it.quality) }
                        if (hfrIdx >= 0 && hfrIdx != state.selectedVideoIndex) {
                            onSelectQuality(hfrIdx, player.currentPosition.coerceAtLeast(0L))
                        }
                    }
                    gestureBanner = GestureToast(XsIcon.BOLT, "${mode.badge.uppercase()} · $hzLabel")
                    showQualitySheet = false
                },
                onDisableSubtitles = {
                    userSelectedSubtitle = true
                    subtitlesEnabled = false
                    gestureBanner = GestureToast(null, "SUBTITLES: OFF")
                    showQualitySheet = false
                },
                onSelectSubtitleTrack = { label ->
                    userSelectedSubtitle = true
                    subtitlesEnabled = true
                    gestureBanner = GestureToast(null, "SUB: ${label.uppercase()}")
                    showQualitySheet = false
                },
                onSelectAudioTrack = { label ->
                    gestureBanner = GestureToast(XsIcon.HEADPHONES, "AUDIO: ${label.uppercase()}")
                    showQualitySheet = false
                },
            )

            val issue = state.errorMessage ?: playbackIssue
            if (issue != null && !showQualitySheet && !state.isLoading) {
                Surface(
                    modifier = Modifier.align(Alignment.Center).padding(16.dp).widthIn(max = 440.dp),
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFA141C1F),
                ) {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = if (state.isPlayingOffline) "Download unavailable" else "Video unavailable",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = issue,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFE6ECEA),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (state.errorMessage == null) {
                                Button(onClick = {
                                    failedMirrorIndices = emptySet()
                                    playbackIssue = null
                                    val video = state.activeVideo
                                    if (video != null && !state.isPlayingOffline &&
                                        WebViewStreamSniffer.isLikelyEmbedOrPageUrl(video)
                                    ) {
                                        retryAttempt++
                                    } else {
                                        player.stop()
                                        player.prepare()
                                        player.play()
                                        retryAttempt++
                                    }
                                }) { Text("Retry") }
                                if (!state.isPlayingOffline) {
                                    OutlinedButton(onClick = {
                                        isLocked = false
                                        showQualitySheet = true
                                        viewModel.findSources(null)
                                    }) { Text("Find sources") }
                                }
                            } else if (state.currentEpisode != null) {
                                Button(onClick = {
                                    viewModel.tryCrossExtensionFallback(state.resumePositionMs, forceRetry = true) {
                                            ok,
                                            msg,
                                        ->
                                        gestureBanner = GestureToast(XsIcon.BOLT, if (ok) "Backup: $msg" else msg)
                                    }
                                }) { Text("Try other sources") }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onBack) { Text("Back to donghua") }
                            TextButton(onClick = { showReportIssueDialog = true }) { Text("Report issue") }
                        }
                    }
                }
            }

            if (showReportIssueDialog) {
                RsiFeedbackDialog(
                    onDismissRequest = { showReportIssueDialog = false },
                    initialCategory = if (state.isPlayingOffline) {
                        RsiFeedbackCategory.DOWNLOAD
                    } else {
                        RsiFeedbackCategory.PLAYBACK
                    },
                    initialSourceTag = viewModel.activeSourceTag(),
                    diagnostics = diagnosticHistory.snapshot(),
                )
            }

            val offlineStorageBytes = remember(offlineTasks, showEpisodeDrawer) {
                if (showEpisodeDrawer) viewModel.getTotalOfflineStorageBytes() else 0L
            }
            EpisodeQuickSwitcherDrawer(
                visible = showEpisodeDrawer,
                episodes = state.episodes,
                currentEpisodeId = state.currentEpisode?.id,
                offlineTasks = offlineTasks,
                offlineStorageBytes = offlineStorageBytes,
                sceneBookmarks = sceneBookmarks,
                isEpisodeDownloaded = { viewModel.isEpisodeDownloaded(it) },
                onQueueNextOffline = { count ->
                    onQueueNextOffline(count)
                    gestureBanner = GestureToast(XsIcon.DOWNLOAD, "Queued Next $count Offline")
                },
                onJumpToBookmark = { posMs ->
                    VideoOptimizationEngine.seekExact(player, posMs)
                    currentPositionMs = posMs
                    showEpisodeDrawer = false
                    gestureBanner = GestureToast(XsIcon.FORWARD, "Jumped to ${formatTime(posMs)}")
                },
                onRemoveBookmark = { bmId ->
                    val epId = state.currentEpisode?.id
                    if (epId != null) {
                        sceneBookmarks = SceneBookmarkStore.removeBookmark(this@DonghuaPlayerActivity, epId, bmId)
                    }
                },
                onClose = { showEpisodeDrawer = false },
                onSelectEpisode = { ep ->
                    showEpisodeDrawer = false
                    onSelectEpisode(ep)
                },
            )
        }
    }

    @OptIn(UnstableApi::class)
    private fun buildMediaItem(
        video: Video,
        episodeId: Long? = null,
        extraSubtitles: List<SubtitleTrack> = emptyList(),
        subtitleOffsetMs: Int = 0,
    ): MediaItem {
        val streamUrl = video.videoUrl ?: video.url
        val isLocalOrOffline = streamUrl.startsWith("file:", ignoreCase = true) ||
            streamUrl.startsWith("content:", ignoreCase = true)
        val scrapedCount = video.subtitleTracks.size
        val defaultScrapedIndex = if (extraSubtitles.isEmpty()) {
            TrackSelectorHelper.pickDefaultSubtitleIndex(
                langs = video.subtitleTracks.map { it.lang },
                allowSingleGenericFallback = isLocalOrOffline,
            )
        } else {
            null
        }
        val allSubs = video.subtitleTracks + extraSubtitles
        val lastIndex = allSubs.lastIndex
        val subtitleConfigs = allSubs.mapIndexed { idx, sub ->
            val ext = sub.url.lowercase().substringBefore('?').substringAfterLast('.')
            val mimeType = when (ext) {
                "vtt" -> MimeTypes.TEXT_VTT
                "ass", "ssa" -> MimeTypes.TEXT_SSA
                else -> MimeTypes.APPLICATION_SUBRIP
            }
            val rawUri = sub.url.toUri()
            val finalUri = if (subtitleOffsetMs != 0 &&
                (
                    sub.url.startsWith("file:", ignoreCase = true) ||
                        sub.url.startsWith("content:", ignoreCase = true) ||
                        sub.url.startsWith("http://", ignoreCase = true) ||
                        sub.url.startsWith("https://", ignoreCase = true)
                    )
            ) {
                SyncOffsetController.writeShiftedSubtitleFile(
                    context = this,
                    sourceUri = rawUri,
                    offsetMs = subtitleOffsetMs,
                    extensionHint = ext,
                    okHttpClient = appGraph.videoCacheManager.videoOkHttpClient,
                    headers = video.headers,
                ) ?: rawUri
            } else {
                rawUri
            }
            val isExtra = idx >= scrapedCount
            val meta = TrackSelectorHelper.normalizeSubtitleMeta(
                rawLanguage = sub.lang,
                fallbackIndex = idx + 1,
            )
            val selectionFlags = when {
                isExtra && idx == lastIndex -> C.SELECTION_FLAG_DEFAULT
                !isExtra && idx == defaultScrapedIndex -> C.SELECTION_FLAG_DEFAULT
                else -> 0
            }
            MediaItem.SubtitleConfiguration.Builder(finalUri)
                .setMimeType(mimeType)
                .setLabel(meta.label)
                .apply {
                    if (meta.languageCode != null) {
                        setLanguage(meta.languageCode)
                    }
                }
                .setSelectionFlags(selectionFlags)
                .build()
        }
        return MediaItem.Builder()
            .setMediaId(
                PlaybackResilienceController.buildMediaId(
                    episodeId = episodeId,
                    streamUrl = streamUrl,
                    subtitleOffsetMs = subtitleOffsetMs,
                    extraSubtitleCount = extraSubtitles.size,
                ),
            )
            .setUri(streamUrl.toUri())
            .setCustomCacheKey(streamUrl)
            .setSubtitleConfigurations(subtitleConfigs)
            .build()
    }

    companion object {
        private const val PREFS_PLAYER_UI = "xianstream_player_ui_prefs"
        private const val KEY_ORIENTATION_MODE = "player_orientation_mode"
        private const val ACTION_PIP_CONTROL = "eu.kanade.tachiyomi.action.PIP_CONTROL"
        private const val EXTRA_PIP_ACTION = "pip_action"
        private const val PIP_ACTION_PLAY_PAUSE = "play_pause"
        private const val PIP_ACTION_REWIND = "rewind"
        private const val PIP_ACTION_FORWARD = "forward"

        private val exitedPlayer = AtomicBoolean(false)

        fun consumeExitedPlayerFlag(): Boolean = exitedPlayer.getAndSet(false)

        internal val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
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
