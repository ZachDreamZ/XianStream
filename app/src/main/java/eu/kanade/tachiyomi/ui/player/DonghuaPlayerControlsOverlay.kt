package eu.kanade.tachiyomi.ui.player

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.source.model.Video
import eu.kanade.tachiyomi.ui.player.engine.IdmStreamTelemetry
import eu.kanade.tachiyomi.ui.player.engine.OfflineDownloadStatus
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
    isPortrait: Boolean = false,
    orientationLabel: String = "Portrait",
    resizeLabel: String,
    videoFormatBadge: String?,
    fidelityBadge: String?,
    liveStatusStrip: String,
    sceneBookmarkFractions: List<Float>,
    opRangeFraction: ClosedFloatingPointRange<Float>?,
    edStartFraction: Float?,
    telemetry: IdmStreamTelemetry,
    onBack: () -> Unit,
    onEnterPiP: () -> Unit,
    onLockScreen: () -> Unit,
    onOpenEpisodeDrawer: () -> Unit,
    onToggleSubtitles: () -> Unit,
    onToggleAudioBoost: () -> Unit,
    onCycleResizeMode: () -> Unit,
    onToggleOrientation: () -> Unit = {},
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
    var speedMenuExpanded by remember { mutableStateOf(false) }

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
            val isCompletedOffline = isPlayingOffline ||
                downloadTask?.status == OfflineDownloadStatus.COMPLETED
            val dlIcon = when {
                isCompletedOffline -> null
                downloadTask?.status == OfflineDownloadStatus.PAUSED -> XsIcon.PLAY
                else -> XsIcon.DOWNLOAD
            }
            val dlLabel = when {
                isCompletedOffline -> "Offline"
                downloadTask?.status == OfflineDownloadStatus.QUEUED -> "Queued..."
                downloadTask?.status == OfflineDownloadStatus.DOWNLOADING -> {
                    val eta = if (downloadTask.etaSeconds > 0L) " · ${downloadTask.etaSeconds}s" else ""
                    "${downloadTask.progressPercent}% (${downloadTask.activeConnections}x$eta)"
                }
                downloadTask?.status == OfflineDownloadStatus.PAUSED -> when (downloadTask.errorMessage) {
                    "Paused: waiting for unmetered Wi-Fi" -> "Paused: Wi-Fi"
                    "Paused: no network connection" -> "Paused: offline"
                    "Paused: free up storage to continue" -> "Paused: storage"
                    else -> "Resume DL"
                }
                downloadTask?.status == OfflineDownloadStatus.FAILED -> "Retry DL"
                else -> "Save Offline"
            }
            val topActions: @Composable () -> Unit = {
                TextButton(
                    enabled = !isCompletedOffline && downloadTask?.status != OfflineDownloadStatus.QUEUED,
                    modifier = Modifier.semantics {
                        contentDescription = when (downloadTask?.status) {
                            OfflineDownloadStatus.DOWNLOADING -> "Pause offline download"
                            OfflineDownloadStatus.PAUSED, OfflineDownloadStatus.FAILED -> "Resume offline download"
                            else -> "Save offline"
                        }
                        stateDescription = dlLabel
                    },
                    onClick = {
                        if (downloadTask?.status == OfflineDownloadStatus.DOWNLOADING) {
                            onPauseOfflineDownload()
                        } else if (!isCompletedOffline) {
                            onDownloadOffline()
                        }
                    },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (dlIcon != null) {
                            XianStreamIcon(icon = dlIcon, size = 15.dp)
                        }
                        Text(
                            text = dlLabel,
                            color = when {
                                isCompletedOffline -> MaterialTheme.colorScheme.tertiary
                                downloadTask?.status == OfflineDownloadStatus.FAILED -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.secondary
                            },
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Box {
                    TextButton(onClick = { speedMenuExpanded = true }) {
                        Text("${playbackSpeed}x", color = MaterialTheme.colorScheme.primary)
                    }
                    DropdownMenu(
                        expanded = speedMenuExpanded,
                        onDismissRequest = { speedMenuExpanded = false },
                    ) {
                        DonghuaPlayerActivity.SPEED_OPTIONS.forEach { speed ->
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

                TextButton(onClick = onOpenQualitySheet) {
                    Text(
                        text = videoFormatBadge?.substringBefore(" · ")
                            ?: videos.getOrNull(selectedVideoIndex)?.quality?.take(10)
                            ?: "Quality",
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                TextButton(onClick = onOpenEpisodeDrawer) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        XianStreamIcon(icon = XsIcon.EPISODES, size = 15.dp)
                        Text("Episodes", color = Color.White)
                    }
                }
            }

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
                if (!isPortrait) {
                    topActions()
                }
                TextButton(onClick = onEnterPiP) {
                    Text("PiP", color = Color.White)
                }
            }

            if (isPortrait) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    topActions()
                }
            }

            // Live Telemetry Pill + Clock / Battery / Finish-Time Strip (left-aligned, clear of right Jade dock)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 8.dp, top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
                        onClick = onTelemetryClick,
                    )
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }
                if (liveStatusStrip.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xAA09100F),
                        border = BorderStroke(0.75.dp, Color(0x445EEAD4)),
                    ) {
                        Text(
                            text = liveStatusStrip,
                            color = Color(0xFFD5E6E2),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }

        // Center playback controls (with -1f / +1f frame-step pills when paused)
        Row(
            modifier = Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(if (isPortrait) 4.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = Color(0x88141C1F),
                modifier = Modifier.sizeIn(
                    minWidth = 48.dp,
                    minHeight = 48.dp,
                ).clickable(role = Role.Button, onClickLabel = "Seek backward 10 seconds", onClick = onSeekBackward),
            ) {
                Text(
                    text = "-10s",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(
                        horizontal = if (isPortrait) 12.dp else 16.dp,
                        vertical = 12.dp,
                    ),
                )
            }

            if (!isPlaying) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xAA09100F),
                    modifier = Modifier.sizeIn(
                        minWidth = 48.dp,
                        minHeight = 48.dp,
                    ).clickable(role = Role.Button, onClickLabel = "Previous frame") {
                        onStepFrame(false)
                    },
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
                color = Color(0xEE0B1312),
                modifier = Modifier
                    .size(64.dp)
                    .semantics {
                        contentDescription = if (isPlaying) "Pause" else "Play"
                        stateDescription = if (isPlaying) "Playing" else "Paused"
                    }
                    .clickable(role = Role.Button, onClick = onTogglePlayPause),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    XianStreamIcon(
                        icon = if (isPlaying) XsIcon.PAUSE else XsIcon.PLAY,
                        size = 30.dp,
                    )
                }
            }

            if (!isPlaying) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xAA09100F),
                    modifier = Modifier.sizeIn(
                        minWidth = 48.dp,
                        minHeight = 48.dp,
                    ).clickable(role = Role.Button, onClickLabel = "Next frame") {
                        onStepFrame(true)
                    },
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
                modifier = Modifier.sizeIn(
                    minWidth = 48.dp,
                    minHeight = 48.dp,
                ).clickable(role = Role.Button, onClickLabel = "Seek forward 10 seconds", onClick = onSeekForward),
            ) {
                Text(
                    text = "+10s",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(
                        horizontal = if (isPortrait) 12.dp else 16.dp,
                        vertical = 12.dp,
                    ),
                )
            }
        }

        // Bottom scrubber + utility controls (Lock, CC, Audio Boost, Aspect Ratio, Skip OP, Prev/Next)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = if (isPortrait) 12.dp else 20.dp, vertical = 12.dp),
        ) {
            if (isScrubbing) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xEE09100F),
                    border = BorderStroke(1.dp, Color(0x885EEAD4)),
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(bottom = 8.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (scrubPreviewBitmap != null) {
                            Image(
                                bitmap = scrubPreviewBitmap.asImageBitmap(),
                                contentDescription = "Scrub preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .width(160.dp)
                                    .height(90.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                            )
                        }
                        val sign = if (scrubDeltaMs >= 0L) "+" else "-"
                        val absDelta = kotlin.math.abs(scrubDeltaMs)
                        if (!scrubChapterLabel.isNullOrBlank()) {
                            Text(
                                text = scrubChapterLabel,
                                color = Color(0xFFE8C06A),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = "${formatTime(currentPositionMs)}  ($sign${formatTime(absDelta)})",
                            color = Color(0xFF5EEAD4),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatTime(currentPositionMs),
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Slider(
                        value = currentPositionMs.toFloat().coerceIn(0f, durationMs.coerceAtLeast(1L).toFloat()),
                        onValueChange = onScrub,
                        onValueChangeFinished = onScrubFinished,
                        valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Playback position" },
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = Color(0x55FFFFFF),
                        ),
                    )
                    if (sceneBookmarkFractions.isNotEmpty() || opRangeFraction != null || edStartFraction != null) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(12.dp)
                                .padding(horizontal = 10.dp),
                        ) {
                            val cy = size.height / 2f
                            val barH = 4.dp.toPx()
                            val corner = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                            opRangeFraction?.let { range ->
                                val sx = range.start.coerceIn(0f, 1f) * size.width
                                val ex = range.endInclusive.coerceIn(range.start, 1f) * size.width
                                if (ex > sx) {
                                    drawRoundRect(
                                        color = Color(0x665EEAD4),
                                        topLeft = Offset(sx, cy - barH / 2f),
                                        size = Size(ex - sx, barH),
                                        cornerRadius = corner,
                                    )
                                }
                            }
                            edStartFraction?.let { edStart ->
                                val sx = edStart.coerceIn(0f, 1f) * size.width
                                if (size.width > sx) {
                                    drawRoundRect(
                                        color = Color(0x66E8C06A),
                                        topLeft = Offset(sx, cy - barH / 2f),
                                        size = Size(size.width - sx, barH),
                                        cornerRadius = corner,
                                    )
                                }
                            }
                            sceneBookmarkFractions.forEach { frac ->
                                val x = (frac.coerceIn(0f, 1f)) * size.width
                                drawCircle(
                                    color = Color(0xFFE8C06A),
                                    radius = 3.5.dp.toPx(),
                                    center = Offset(x, cy),
                                )
                            }
                        }
                    }
                }
                Text(
                    text = formatTime(durationMs),
                    color = Color(0xFFBFCBC7),
                    style = MaterialTheme.typography.labelMedium,
                )
            }

            val utilityButtons: @Composable () -> Unit = {
                TextButton(
                    onClick = onLockScreen,
                    modifier = Modifier.semantics {
                        contentDescription = "Lock controls"
                    },
                ) {
                    XianStreamIcon(icon = XsIcon.LOCK, size = 18.dp)
                }
                TextButton(
                    onClick = onToggleSubtitles,
                    modifier = Modifier.semantics {
                        contentDescription = "Subtitles"
                        stateDescription =
                            if (subtitlesEnabled) "On" else "Off"
                    },
                ) {
                    Text(
                        text = "CC",
                        color = if (subtitlesEnabled) MaterialTheme.colorScheme.primary else Color(0x66FFFFFF),
                        fontWeight = FontWeight.Bold,
                    )
                }
                TextButton(
                    onClick = onToggleAudioBoost,
                    modifier = Modifier.semantics {
                        contentDescription =
                            "Audio boost"
                        stateDescription = if (audioBoostEnabled) "On" else "Off"
                    },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        XianStreamIcon(icon = XsIcon.VOLUME, size = 15.dp)
                        Text(
                            text = "Boost",
                            color = if (audioBoostEnabled) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                Color(0xAAFFFFFF)
                            },
                        )
                    }
                }
                TextButton(onClick = onCycleResizeMode) {
                    Text(resizeLabel, color = Color.White)
                }
                TextButton(onClick = onToggleOrientation) {
                    Text(
                        text = orientationLabel,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            val episodeNavButtons: @Composable () -> Unit = {
                TextButton(
                    onClick = onPreviousEpisode,
                    enabled = hasPreviousEpisode,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        XianStreamIcon(icon = XsIcon.PREV, size = 15.dp)
                        Text(
                            text = "Prev",
                            color = if (hasPreviousEpisode) Color.White else Color(0x55FFFFFF),
                        )
                    }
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = "Next",
                            color = if (hasNextEpisode) Color.White else Color(0x55FFFFFF),
                        )
                        XianStreamIcon(icon = XsIcon.NEXT, size = 15.dp)
                    }
                }
            }

            if (isPortrait) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    episodeNavButtons()
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    utilityButtons()
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        utilityButtons()
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        episodeNavButtons()
                    }
                }
            }
        }
    }
}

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
