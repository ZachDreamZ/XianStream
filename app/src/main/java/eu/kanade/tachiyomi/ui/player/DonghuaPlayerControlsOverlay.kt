package eu.kanade.tachiyomi.ui.player

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.tachiyomi.source.model.Video
import eu.kanade.tachiyomi.ui.player.engine.IdmStreamTelemetry
import eu.kanade.tachiyomi.ui.player.engine.OfflineDownloadTask
import java.util.Locale

@Composable
internal fun PlayerControlsOverlay(
    donghuaTitle: String,
    episodeTitle: String,
    isPlaying: Boolean,
    isPlayingOffline: Boolean,
    downloadTask: OfflineDownloadTask?,
    currentPositionMs: Long,
    isScrubbing: Boolean,
    scrubDeltaMs: Long,
    scrubPreviewBitmap: Bitmap?,
    scrubChapterLabel: String?,
    bufferedPositionMs: Long,
    durationMs: Long,
    playbackSpeed: Float,
    videos: List<Video>,
    selectedVideoIndex: Int,
    hasPreviousEpisode: Boolean,
    hasNextEpisode: Boolean,
    showTelemetry: Boolean,
    skipIntroSec: Int,
    showIntro: Boolean,
    subtitlesEnabled: Boolean,
    audioBoostEnabled: Boolean,
    isPortrait: Boolean,
    resizeLabel: String,
    videoFormatBadge: String?,
    fidelityBadge: String?,
    liveStatusStrip: String,
    sceneBookmarkFractions: List<Float>,
    opRangeFraction: ClosedFloatingPointRange<Float>?,
    edStartFraction: Float?,
    telemetry: IdmStreamTelemetry,
    menu: PlayerMenu?,
    showRemaining: Boolean,
    modeLabel: String,
    autoSkipEnabled: Boolean,
    sleepLabel: String?,
    onMenu: (PlayerMenu?) -> Unit,
    onToggleRemaining: () -> Unit,
    onChangeMode: () -> Unit,
    onToggleAutoSkip: () -> Unit,
    onCycleSleep: () -> Unit,
    onCinema: () -> Unit,
    onBack: () -> Unit,
    onEnterPiP: () -> Unit,
    onLockScreen: () -> Unit,
    onOpenEpisodeDrawer: () -> Unit,
    onToggleSubtitles: () -> Unit,
    onToggleAudioBoost: () -> Unit,
    onCycleResizeMode: () -> Unit,
    onToggleOrientation: () -> Unit,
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
    onOpenQualitySheet: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
) {
    val canSkip = durationMs > 0L && currentPositionMs + skipIntroSec * 1000L < durationMs
    val intro = skipIntroSec.takeIf { canSkip && showIntro }
    val quality = videoFormatBadge?.substringBefore(" · ")
        ?: videos.getOrNull(selectedVideoIndex)?.quality?.let { resolution.find(it)?.value }
        ?: "Quality"
    val bufferSeconds = (bufferedPositionMs - currentPositionMs).coerceAtLeast(0L) / 1000L
    val status = when {
        isPlayingOffline -> "Offline"
        showTelemetry -> "${formatSpeed(telemetry.speedBytesPerSec)}  ·  ${bufferSeconds}s buffered"
        else -> ""
    }
    if (menu != null) {
        PlayerMenuPanel(menu, isPortrait, onDismiss = { onMenu(null) }) {
            if (menu == PlayerMenu.SPEED) {
                SpeedOptions(playbackSpeed) {
                    onSelectSpeed(it)
                    onMenu(null)
                }
            } else {
                val spacing = Arrangement.spacedBy(8.dp)
                Row(horizontalArrangement = spacing) {
                    ToolCell("Subtitles", if (subtitlesEnabled) "On" else "Off", subtitlesEnabled, onToggleSubtitles)
                    ToolCell(
                        "Audio boost",
                        if (audioBoostEnabled) "200%" else "Off",
                        audioBoostEnabled,
                        onToggleAudioBoost,
                    )
                }
                Row(horizontalArrangement = spacing) {
                    ToolCell("Video fit", resizeLabel, onClick = onCycleResizeMode)
                    ToolCell("Touch controls", "Lock screen") {
                        onMenu(null)
                        onLockScreen()
                    }
                }
                Row(horizontalArrangement = spacing) {
                    ToolCell("Auto-skip intro", if (autoSkipEnabled) "On" else "Off", autoSkipEnabled, onToggleAutoSkip)
                    ToolCell("Sleep timer", sleepLabel ?: "Off", sleepLabel != null, onCycleSleep)
                }
                Row(horizontalArrangement = spacing) {
                    ToolCell("Stream mode", modeLabel, onClick = onChangeMode)
                    if (canSkip) {
                        ToolCell("Skip intro", "+${skipIntroSec}s") {
                            onMenu(null)
                            onSkipIntro()
                        }
                    }
                }
                if (!isPlaying && durationMs > 0L) {
                    Row(horizontalArrangement = spacing) {
                        ToolCell("Frame step", "−1 frame") { onStepFrame(false) }
                        ToolCell("Frame step", "+1 frame") { onStepFrame(true) }
                    }
                }
                ToolLink("Cinema settings", "Picture, sound, captions and more") {
                    onMenu(null)
                    onCinema()
                }
                val info = listOfNotNull(videoFormatBadge, fidelityBadge, status.takeIf { it.isNotBlank() })
                ToolLink("Stream diagnostics", info.joinToString(" · ")) {
                    onMenu(null)
                    onTelemetryClick()
                }
                Text(liveStatusStrip, modifier = Modifier.padding(start = 8.dp), color = PlayerMint, fontSize = 12.sp)
            }
        }
        return
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tall = isPortrait && maxHeight >= 560.dp && maxHeight >= maxWidth * 1.45f
        val spacious = tall && maxHeight >= 700.dp
        val stacked = tall || maxWidth < 560.dp
        val headerSkip = intro.takeIf { !tall && maxWidth >= 600.dp }
        val inset = if (tall) 12.dp else 24.dp
        val scrim = if (tall) {
            Brush.verticalGradient(
                0f to Color(0xFF0B191A),
                0.29f to Color.Transparent,
                0.68f to Color.Transparent,
                1f to Color(0xFF0A1719),
            )
        } else {
            Brush.verticalGradient(
                0f to Color(0xE6000000),
                0.38f to Color(0x55000000),
                0.55f to Color(0x55000000),
                1f to Color(0xF5000000),
            )
        }
        val transport: @Composable (Modifier) -> Unit = { modifier ->
            PlayerTransport(
                playing = isPlaying,
                compact = !spacious,
                hasPrevious = hasPreviousEpisode,
                hasNext = hasNextEpisode,
                onPrevious = onPreviousEpisode,
                onNext = onNextEpisode,
                onBackTen = onSeekBackward,
                onForwardTen = onSeekForward,
                onToggle = onTogglePlayPause,
                modifier = modifier,
            )
        }
        Box(
            Modifier.fillMaxSize().background(scrim)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = inset, vertical = if (spacious) 16.dp else 4.dp),
        ) {
            if (!isScrubbing) {
                Column(Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
                    PlayerHeader(
                        title = donghuaTitle,
                        subtitle = listOfNotNull(
                            episodeTitle.takeIf { it.isNotBlank() },
                            sleepLabel,
                            status.takeIf { !tall && it.isNotBlank() },
                        ).joinToString("   ·   "),
                        multiline = tall,
                        skipSeconds = headerSkip,
                        onSkip = onSkipIntro,
                        onBack = onBack,
                        onPip = onEnterPiP,
                        onTools = { onMenu(PlayerMenu.TOOLS) },
                    )
                    if (tall) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                status,
                                Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                    .clickable(
                                        enabled = status.isNotBlank(),
                                        role = Role.Button,
                                        onClick = onTelemetryClick,
                                    )
                                    .padding(vertical = 12.dp),
                                color = Color(0xFFADC0BE),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (intro != null) SkipOpening(intro, onSkipIntro)
                        }
                    }
                }
                if (!tall) transport(Modifier.align(BiasAlignment(0f, -0.12f)))
            } else {
                ScrubReadout(
                    scrubPreviewBitmap,
                    currentPositionMs,
                    scrubDeltaMs,
                    scrubChapterLabel,
                    modifier = Modifier.align(if (tall) Alignment.Center else BiasAlignment(0f, -0.28f))
                        .background(Color(0xEC0C1516), RoundedCornerShape(16.dp))
                        .padding(10.dp),
                )
            }
            Column(
                Modifier.align(Alignment.BottomCenter).widthIn(max = 1060.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        formatTime(currentPositionMs),
                        fontSize = 13.sp,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                    PlayerTimeline(
                        position = currentPositionMs,
                        duration = durationMs,
                        buffered = bufferedPositionMs,
                        scrubbing = isScrubbing,
                        bookmarks = sceneBookmarkFractions,
                        opening = opRangeFraction,
                        ending = edStartFraction,
                        onScrub = onScrub,
                        onFinish = onScrubFinished,
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                    )
                    val endTime = when {
                        durationMs <= 0 -> "--:--"
                        showRemaining -> "−${formatTime(durationMs - currentPositionMs)}"
                        else -> formatTime(durationMs)
                    }
                    Box(
                        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button, onClick = onToggleRemaining)
                            .semantics {
                                contentDescription = if (showRemaining) "Show duration" else "Show time remaining"
                            }
                            .padding(end = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(endTime, fontSize = 13.sp, color = if (showRemaining) PlayerMint else Color.White)
                    }
                }
                if (tall) {
                    Spacer(Modifier.height(if (spacious) 10.dp else 2.dp))
                    transport(Modifier.padding(horizontal = 12.dp))
                    Spacer(Modifier.height(if (spacious) 28.dp else 8.dp))
                }
                PlayerDock(
                    stacked = stacked,
                    quality = quality,
                    speed = playbackSpeed,
                    portrait = isPortrait,
                    offline = isPlayingOffline,
                    task = downloadTask,
                    onEpisodes = onOpenEpisodeDrawer,
                    onQuality = onOpenQualitySheet,
                    onSpeed = { onMenu(PlayerMenu.SPEED) },
                    onSave = onDownloadOffline,
                    onPauseSave = onPauseOfflineDownload,
                    onRotate = onToggleOrientation,
                )
            }
        }
    }
}

private val resolution = Regex("""\b(?:\d{3,4}p|4K)\b""", RegexOption.IGNORE_CASE)

internal fun formatTime(ms: Long): String {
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

internal fun formatSpeed(bytesPerSec: Long): String {
    return when {
        bytesPerSec >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
        bytesPerSec >= 1024L -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
        else -> "$bytesPerSec B/s"
    }
}
