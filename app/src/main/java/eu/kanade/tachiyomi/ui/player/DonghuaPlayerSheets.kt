package eu.kanade.tachiyomi.ui.player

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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import eu.kanade.tachiyomi.source.model.Video
import eu.kanade.tachiyomi.ui.player.engine.AbLoopState
import eu.kanade.tachiyomi.ui.player.engine.CinemaAudioPreset
import eu.kanade.tachiyomi.ui.player.engine.CinemaColorPreset
import eu.kanade.tachiyomi.ui.player.engine.FidelityPreset
import eu.kanade.tachiyomi.ui.player.engine.FpsPreferenceMode
import eu.kanade.tachiyomi.ui.player.engine.OfflineDownloadStatus
import eu.kanade.tachiyomi.ui.player.engine.OfflineDownloadTask
import eu.kanade.tachiyomi.ui.player.engine.PlaybackLoopController
import eu.kanade.tachiyomi.ui.player.engine.ResolutionCap
import eu.kanade.tachiyomi.ui.player.engine.SceneBookmark
import eu.kanade.tachiyomi.ui.player.engine.StreamDiagnosticsSnapshot
import eu.kanade.tachiyomi.ui.player.engine.SubtitleEdgeStyle
import eu.kanade.tachiyomi.ui.player.engine.SyncOffsetController
import eu.kanade.tachiyomi.ui.player.engine.TrackSelectorHelper
import eu.kanade.tachiyomi.ui.player.engine.VideoTrackOption
import eu.kanade.tachiyomi.ui.player.engine.WarmFilterPreset
import tachiyomi.domain.chapter.model.Chapter
import java.util.Locale

private fun Modifier.sheetAction(onClick: () -> Unit): Modifier =
    sizeIn(minWidth = 48.dp, minHeight = 48.dp).clickable(role = Role.Button, onClick = onClick)

@Composable
internal fun BoxScope.CinemaSettingsSheet(
    visible: Boolean,
    skipIntroSecState: Int,
    subtitleGoldState: Boolean,
    followSystemCaptionStyle: Boolean,
    autoPlayNextEnabled: Boolean,
    subtitleScaleState: Int,
    subtitleEdgeStyle: SubtitleEdgeStyle,
    subtitleBottomPaddingPct: Int,
    nightDimmerPercent: Int,
    warmFilterPreset: WarmFilterPreset,
    isCastActive: Boolean,
    fidelityPreset: FidelityPreset,
    audioPreset: CinemaAudioPreset,
    abLoopState: AbLoopState,
    cinemaColorPreset: CinemaColorPreset,
    dualSubLoaded: Boolean,
    backgroundAudioEnabled: Boolean,
    audioSyncOffsetMs: Int,
    subtitleOffsetMs: Int,
    showDiagnosticsSheet: Boolean,
    onClose: () -> Unit,
    onSelectSkipIntro: (Int) -> Unit,
    onToggleSubtitleGold: () -> Unit,
    onToggleSystemCaptionStyle: () -> Unit,
    onToggleAutoPlayNext: () -> Unit,
    onCycleSubtitleScale: () -> Unit,
    onCycleSubtitleEdgeStyle: () -> Unit,
    onCycleSubtitlePadding: () -> Unit,
    onCycleNightDimmer: () -> Unit,
    onCycleWarmFilter: () -> Unit,
    onAddSceneBookmark: () -> Unit,
    onCastToTv: () -> Unit,
    onSelectFidelity: (FidelityPreset) -> Unit,
    onSelectAudioPreset: (CinemaAudioPreset) -> Unit,
    onToggleAbLoop: () -> Unit,
    onCaptureFrame: () -> Unit,
    onToggleDiagnostics: () -> Unit,
    onStepAudioSync: (Int) -> Unit,
    onResetAudioSync: () -> Unit,
    onStepSubtitleSync: (Int) -> Unit,
    onResetSubtitleSync: () -> Unit,
    onLoadExternalSubtitle: () -> Unit,
    onSelectColorPreset: (CinemaColorPreset) -> Unit,
    onLoadOrClearDualSub: () -> Unit,
    onMarkOpStart: () -> Unit,
    onMarkOpEnd: () -> Unit,
    onMarkEdStart: () -> Unit,
    onClearCustomMarkers: () -> Unit,
    onToggleBackgroundAudio: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(top = 12.dp, end = 20.dp, bottom = 12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color(0xF50B1211),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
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
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .clickable(role = Role.Button, onClickLabel = "Close settings", onClick = onClose)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(60, 85, 90, 120).forEach { sec ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (skipIntroSecState == sec) Color(0xDD0F6B50) else Color(0xFF141C1F),
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { selected = skipIntroSecState == sec }
                                .clickable(role = Role.Button) { onSelectSkipIntro(sec) },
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
                TextButton(onClick = onToggleSystemCaptionStyle) {
                    val label = if (followSystemCaptionStyle) {
                        "System caption style: ON (standard tracks)"
                    } else {
                        "System caption style: OFF"
                    }
                    Text(label)
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (subtitleGoldState) Color(0xDD0F6B50) else Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onToggleSubtitleGold),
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
                        modifier = Modifier.sheetAction(onClick = onToggleAutoPlayNext),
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
                        modifier = Modifier.sheetAction(onClick = onCycleSubtitleScale),
                    ) {
                        Text(
                            text = "Size: $subtitleScaleState%",
                            color = Color(0xFF5EEAD4),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FidelityPreset.entries.forEach { preset ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (fidelityPreset == preset) Color(0xDD0F6B50) else Color(0xFF141C1F),
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { selected = fidelityPreset == preset }
                                .clickable(role = Role.Button) { onSelectFidelity(preset) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                XianStreamIcon(icon = XsIcon.SPARKLE, size = 14.dp)
                                Text(
                                    text = preset.badge,
                                    color = if (fidelityPreset == preset) Color(0xFFE8C06A) else Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CinemaAudioPreset.entries.forEach { preset ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (audioPreset == preset) Color(0xDD0F6B50) else Color(0xFF141C1F),
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { selected = audioPreset == preset }
                                .clickable(role = Role.Button) { onSelectAudioPreset(preset) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                XianStreamIcon(icon = XsIcon.HEADPHONES, size = 14.dp)
                                Text(
                                    text = preset.badge,
                                    color = if (audioPreset == preset) Color(0xFFE8C06A) else Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (abLoopState !is AbLoopState.Inactive) {
                            Color(0xDD0F6B50)
                        } else {
                            Color(0xFF141C1F)
                        },
                        modifier = Modifier.sheetAction(onClick = onToggleAbLoop),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            XianStreamIcon(icon = XsIcon.LOOP, size = 14.dp)
                            Text(
                                text = PlaybackLoopController.formatBadge(abLoopState),
                                color = if (abLoopState !is AbLoopState.Inactive) {
                                    Color(0xFFE8C06A)
                                } else {
                                    Color(0xFF5EEAD4)
                                },
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onCaptureFrame),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            XianStreamIcon(icon = XsIcon.CAMERA, size = 14.dp)
                            Text(
                                text = "Frame",
                                color = Color(0xFF5EEAD4),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (showDiagnosticsSheet) Color(0xDD0F6B50) else Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onToggleDiagnostics),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            XianStreamIcon(icon = XsIcon.STATS, size = 14.dp)
                            Text(
                                text = "Stats",
                                color = Color(0xFFE8C06A),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onCycleSubtitleEdgeStyle),
                    ) {
                        Text(
                            text = "Sub: ${subtitleEdgeStyle.badge}",
                            color = Color(0xFF5EEAD4),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onCycleSubtitlePadding),
                    ) {
                        Text(
                            text = "Pos: $subtitleBottomPaddingPct%",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (nightDimmerPercent > 0) Color(0xDD0F6B50) else Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onCycleNightDimmer),
                    ) {
                        Text(
                            text = if (nightDimmerPercent > 0) "Dim: $nightDimmerPercent%" else "Dim: OFF",
                            color = if (nightDimmerPercent > 0) Color(0xFFE8C06A) else Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (warmFilterPreset != WarmFilterPreset.OFF) {
                            Color(0xDD0F6B50)
                        } else {
                            Color(0xFF141C1F)
                        },
                        modifier = Modifier.sheetAction(onClick = onCycleWarmFilter),
                    ) {
                        Text(
                            text = warmFilterPreset.badge,
                            color = if (warmFilterPreset != WarmFilterPreset.OFF) Color(0xFFE8C06A) else Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onAddSceneBookmark),
                    ) {
                        Text(
                            text = "+ Mark",
                            color = Color(0xFF5EEAD4),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isCastActive) Color(0xDD0F6B50) else Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onCastToTv),
                    ) {
                        Text(
                            text = if (isCastActive) "Cast: ON" else "Cast TV",
                            color = if (isCastActive) Color(0xFFE8C06A) else Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF141C1F),
                        modifier = Modifier.sheetAction { onStepAudioSync(-1) },
                    ) {
                        Text(
                            text = "-25ms",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (audioSyncOffsetMs != 0) Color(0xDD0F6B50) else Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onResetAudioSync),
                    ) {
                        Text(
                            text = SyncOffsetController.formatOffsetBadge("BT Sync", audioSyncOffsetMs),
                            color = if (audioSyncOffsetMs != 0) Color(0xFFE8C06A) else Color(0xFF5EEAD4),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF141C1F),
                        modifier = Modifier.sheetAction { onStepAudioSync(1) },
                    ) {
                        Text(
                            text = "+25ms",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF141C1F),
                        modifier = Modifier.sheetAction { onStepSubtitleSync(-1) },
                    ) {
                        Text(
                            text = "-0.1s",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (subtitleOffsetMs != 0) Color(0xDD0F6B50) else Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onResetSubtitleSync),
                    ) {
                        Text(
                            text = SyncOffsetController.formatOffsetBadge("Sub", subtitleOffsetMs),
                            color = if (subtitleOffsetMs != 0) Color(0xFFE8C06A) else Color(0xFF5EEAD4),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF141C1F),
                        modifier = Modifier.sheetAction { onStepSubtitleSync(1) },
                    ) {
                        Text(
                            text = "+0.1s",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF142220),
                        modifier = Modifier.sheetAction(onClick = onLoadExternalSubtitle),
                    ) {
                        Text(
                            text = "+ Load Sub",
                            color = Color(0xFFE8C06A),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (dualSubLoaded) Color(0xDD0F6B50) else Color(0xFF142220),
                        modifier = Modifier.sheetAction(onClick = onLoadOrClearDualSub),
                    ) {
                        Text(
                            text = if (dualSubLoaded) "Dual: ON ✕" else "+ Dual Sub",
                            color = if (dualSubLoaded) Color(0xFFE8C06A) else Color(0xFF5EEAD4),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CinemaColorPreset.entries.forEach { preset ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (cinemaColorPreset == preset) Color(0xDD0F6B50) else Color(0xFF141C1F),
                            modifier = Modifier.sheetAction { onSelectColorPreset(preset) },
                        ) {
                            Text(
                                text = preset.badge,
                                color = if (cinemaColorPreset == preset) Color(0xFFE8C06A) else Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onMarkOpStart),
                    ) {
                        Text(
                            text = "OP Start",
                            color = Color(0xFF5EEAD4),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onMarkOpEnd),
                    ) {
                        Text(
                            text = "OP End",
                            color = Color(0xFF5EEAD4),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onMarkEdStart),
                    ) {
                        Text(
                            text = "ED Start",
                            color = Color(0xFFE8C06A),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onClearCustomMarkers),
                    ) {
                        Text(
                            text = "Clear",
                            color = Color(0xFFA9C4BE),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (backgroundAudioEnabled) Color(0xDD0F6B50) else Color(0xFF141C1F),
                        modifier = Modifier.sheetAction(onClick = onToggleBackgroundAudio),
                    ) {
                        Text(
                            text = if (backgroundAudioEnabled) "Bg Audio: ON" else "Bg Audio: OFF",
                            color = if (backgroundAudioEnabled) Color(0xFFE8C06A) else Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.StreamDiagnosticsSheet(
    visible: Boolean,
    snapshot: StreamDiagnosticsSnapshot,
    onCopyReport: () -> Unit,
    onClose: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + scaleIn(initialScale = 0.94f),
        exit = fadeOut() + scaleOut(targetScale = 0.94f),
        modifier = Modifier
            .align(Alignment.TopStart)
            .statusBarsPadding()
            .padding(start = 20.dp, top = 88.dp),
    ) {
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
                        modifier = Modifier.sizeIn(
                            minWidth = 48.dp,
                            minHeight = 48.dp,
                        ).clickable(role = Role.Button, onClickLabel = "Copy telemetry report", onClick = onCopyReport),
                    )
                    Text(
                        text = "✕",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.sizeIn(
                            minWidth = 48.dp,
                            minHeight = 48.dp,
                        ).clickable(role = Role.Button, onClickLabel = "Close telemetry", onClick = onClose),
                    )
                }
                Text(
                    text = "Video: ${snapshot.videoSpec} · ${snapshot.videoCodec} · ${snapshot.videoBitrate}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(
                    text = "Audio: ${snapshot.audioSpec} · ${snapshot.audioCodec} · DSP ${snapshot.audioPresetLabel}",
                    color = Color(0xFFB5CEC9),
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(
                    text = "Net: ${snapshot.transportSpec} · +${snapshot.bufferAheadSec}s",
                    color = Color(0xFF5EEAD4),
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(
                    text = "GPU: ${snapshot.fidelityLabel} · Dropped: ${snapshot.droppedFrames} · " +
                        "Stalls Killed: ${snapshot.hedgedSaves}",
                    color = Color(0xFFE8C06A),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun BoxScope.QualityResolutionSheet(
    visible: Boolean,
    nexus: @Composable () -> Unit,
    player: ExoPlayer,
    tracksRevision: Int,
    videos: List<Video>,
    selectedVideoIndex: Int,
    resolutionCap: ResolutionCap,
    fpsMode: FpsPreferenceMode,
    subtitlesEnabled: Boolean,
    onClose: () -> Unit,
    onSelectVideoSource: (Int, Video) -> Unit,
    onSelectVideoTrack: (VideoTrackOption) -> Unit,
    onSelectAutoVideoTrack: () -> Unit,
    onSelectResolutionCap: (ResolutionCap) -> Unit,
    onSelectFpsMode: (FpsPreferenceMode) -> Unit,
    onDisableSubtitles: () -> Unit,
    onSelectSubtitleTrack: (String) -> Unit,
    onSelectAudioTrack: (String) -> Unit,
) {
    // Re-read tracks whenever tracksRevision increments on player.onTracksChanged
    val videoTracks = if (tracksRevision >= 0) TrackSelectorHelper.listVideoTracks(player) else emptyList()
    val audioTracks = if (tracksRevision >= 0) {
        TrackSelectorHelper.listMediaTracks(player, C.TRACK_TYPE_AUDIO)
    } else {
        emptyList()
    }
    val subTracks = if (tracksRevision >= 0) {
        TrackSelectorHelper.listMediaTracks(player, C.TRACK_TYPE_TEXT)
    } else {
        emptyList()
    }

    AnimatedVisibility(
        visible = visible,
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
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(top = 12.dp, end = 20.dp, bottom = 12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color(0xF509100F),
            modifier = Modifier.widthIn(min = 280.dp, max = 420.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Quality & 60 FPS",
                        color = Color(0xFF5EEAD4),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "✕",
                        color = Color(0xFFA9C4BE),
                        modifier = Modifier
                            .clickable(onClick = onClose)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                nexus()
                if (videos.size > 1) {
                    Text(
                        text = "STREAM SOURCE (${videos.size})",
                        color = Color(0xFF8FA8A2),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        videos.forEachIndexed { idx, video ->
                            val active = idx == selectedVideoIndex
                            JadeCinemaPill(
                                label = video.quality.uppercase(),
                                accent = if (active) PillAccent.GOLD else PillAccent.NEUTRAL,
                                onClick = { onSelectVideoSource(idx, video) },
                            )
                        }
                    }
                }
                if (videoTracks.size > 1) {
                    Text(
                        text = "VIDEO TRACKS (${videoTracks.size})",
                        color = Color(0xFF8FA8A2),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val hasOverride = player.trackSelectionParameters.overrides.values.any {
                            it.type == C.TRACK_TYPE_VIDEO
                        }
                        JadeCinemaPill(
                            label = "AUTO",
                            accent = if (!hasOverride) PillAccent.GOLD else PillAccent.NEUTRAL,
                            onClick = onSelectAutoVideoTrack,
                        )
                        videoTracks.forEach { track ->
                            JadeCinemaPill(
                                label = track.label.uppercase(),
                                accent = if (track.isSelected) PillAccent.JADE else PillAccent.NEUTRAL,
                                onClick = { onSelectVideoTrack(track) },
                            )
                        }
                    }
                }
                Text(
                    text = "RESOLUTION CAP",
                    color = Color(0xFF8FA8A2),
                    style = MaterialTheme.typography.labelSmall,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ResolutionCap.entries.forEach { cap ->
                        JadeCinemaPill(
                            label = cap.badge.uppercase(),
                            accent = if (resolutionCap == cap) PillAccent.JADE else PillAccent.NEUTRAL,
                            onClick = { onSelectResolutionCap(cap) },
                        )
                    }
                }
                Text(
                    text = "FPS & DISPLAY REFRESH",
                    color = Color(0xFF8FA8A2),
                    style = MaterialTheme.typography.labelSmall,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FpsPreferenceMode.entries.forEach { mode ->
                        JadeCinemaPill(
                            label = mode.badge.uppercase(),
                            accent = if (fpsMode == mode) PillAccent.GOLD else PillAccent.NEUTRAL,
                            onClick = { onSelectFpsMode(mode) },
                        )
                    }
                }
                if (audioTracks.size > 1) {
                    Text(
                        text = "AUDIO TRACK",
                        color = Color(0xFF8FA8A2),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        audioTracks.forEach { track ->
                            JadeCinemaPill(
                                label = track.label.ifBlank { "Audio" }.take(20).uppercase(),
                                accent = if (track.isSelected) PillAccent.JADE else PillAccent.NEUTRAL,
                                onClick = {
                                    TrackSelectorHelper.selectMediaTrack(player, track)
                                    onSelectAudioTrack(track.label)
                                },
                            )
                        }
                    }
                }
                if (subTracks.isNotEmpty()) {
                    Text(
                        text = "SUBTITLES",
                        color = Color(0xFF8FA8A2),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        JadeCinemaPill(
                            label = "OFF",
                            accent = if (!subtitlesEnabled) PillAccent.GOLD else PillAccent.NEUTRAL,
                            onClick = onDisableSubtitles,
                        )
                        subTracks.forEach { track ->
                            JadeCinemaPill(
                                label = track.label.ifBlank { "Sub" }.take(20).uppercase(),
                                accent = if (subtitlesEnabled && track.isSelected) {
                                    PillAccent.JADE
                                } else {
                                    PillAccent.NEUTRAL
                                },
                                onClick = {
                                    TrackSelectorHelper.selectMediaTrack(player, track)
                                    onSelectSubtitleTrack(track.label)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.EpisodeQuickSwitcherDrawer(
    visible: Boolean,
    episodes: List<Chapter>,
    currentEpisodeId: Long?,
    offlineTasks: Map<Long, OfflineDownloadTask>,
    offlineStorageBytes: Long,
    sceneBookmarks: List<SceneBookmark>,
    isEpisodeDownloaded: (Long) -> Boolean,
    onQueueNextOffline: (Int) -> Unit,
    onJumpToBookmark: (Long) -> Unit,
    onRemoveBookmark: (Long) -> Unit,
    onClose: () -> Unit,
    onSelectEpisode: (Chapter) -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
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
                        text = "Episodes (${episodes.size})",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    TextButton(onClick = onClose) {
                        Text("Close ✕", color = Color.White)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val storageMb = String.format(Locale.US, "%.1f MB offline", offlineStorageBytes / (1024.0 * 1024.0))
                    Text(
                        text = storageMb,
                        color = Color(0xFF9EB5B0),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xDD0F6B50),
                        modifier = Modifier.clickable { onQueueNextOffline(3) },
                    ) {
                        Text(
                            text = "Queue +3 Offline",
                            color = Color(0xFFE8C06A),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                if (sceneBookmarks.isNotEmpty()) {
                    Text(
                        text = "SCENE BOOKMARKS",
                        color = Color(0xFFE8C06A),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        sceneBookmarks.take(5).forEach { bm ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF142220),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onJumpToBookmark(bm.positionMs) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${formatTime(bm.positionMs)} · ${bm.label}",
                                        color = Color(0xFF5EEAD4),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "✕",
                                        color = Color(0xFFA9C4BE),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier
                                            .clickable { onRemoveBookmark(bm.id) }
                                            .padding(start = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                val currentIndex = remember(episodes, currentEpisodeId) {
                    episodes.indexOfFirst { it.id == currentEpisodeId }.coerceAtLeast(0)
                }
                LazyColumn(
                    state = rememberLazyListState(initialFirstVisibleItemIndex = currentIndex),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(episodes, key = { it.id }) { ep ->
                        val isCurrent = ep.id == currentEpisodeId
                        val isOffline = offlineTasks[ep.id]?.status == OfflineDownloadStatus.COMPLETED ||
                            isEpisodeDownloaded(ep.id)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isCurrent) Color(0xFF0E513D) else Color(0xFF141C1F),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectEpisode(ep) },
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
