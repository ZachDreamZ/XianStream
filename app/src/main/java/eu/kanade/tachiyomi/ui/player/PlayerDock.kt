package eu.kanade.tachiyomi.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.tachiyomi.ui.player.engine.OfflineDownloadStatus
import eu.kanade.tachiyomi.ui.player.engine.OfflineDownloadTask
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowBack
import mihon.icons.materialsymbols.automirroredrounded.FormatListBulleted
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.Settings
import mihon.icons.materialsymbols.rounded.SkipNext
import mihon.icons.materialsymbols.roundedfilled.Pause

@Composable
internal fun PlayerHeader(
    title: String,
    subtitle: String,
    multiline: Boolean,
    skipSeconds: Int?,
    onSkip: () -> Unit,
    onBack: () -> Unit,
    onPip: () -> Unit,
    onTools: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(MaterialSymbols.AutoMirroredRounded.ArrowBack, "Back", tint = Color.White)
        }
        Column(Modifier.weight(1f).padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                color = Color.White,
                fontSize = if (multiline) 19.sp else 17.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = if (multiline) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                color = PlayerMint,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (skipSeconds != null) SkipOpening(skipSeconds, onSkip)
        IconButton(onClick = onPip, modifier = Modifier.semantics { contentDescription = "Picture in picture" }) {
            ScreenGlyph(pip = true)
        }
        IconButton(onClick = onTools) {
            Icon(MaterialSymbols.Rounded.Settings, "Playback tools", tint = Color.White)
        }
    }
}

@Composable
internal fun SkipOpening(seconds: Int, onSkip: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClick = onSkip),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(Color.White.copy(alpha = 0.12f), CircleShape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Skip intro · ${seconds}s", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Icon(MaterialSymbols.Rounded.SkipNext, null, modifier = Modifier.size(17.dp), tint = Color.White)
        }
    }
}

@Composable
internal fun PlayerDock(
    stacked: Boolean,
    quality: String,
    speed: Float,
    portrait: Boolean,
    offline: Boolean,
    task: OfflineDownloadTask?,
    onEpisodes: () -> Unit,
    onQuality: () -> Unit,
    onSpeed: () -> Unit,
    onSave: () -> Unit,
    onPauseSave: () -> Unit,
    onRotate: () -> Unit,
) {
    Row(
        modifier = Modifier.widthIn(max = 780.dp).fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DockAction("Episodes", "Episodes", stacked, onClick = onEpisodes) {
            Icon(MaterialSymbols.AutoMirroredRounded.FormatListBulleted, null, tint = it)
        }
        DockAction(quality, "Quality and sources: $quality", stacked, onClick = onQuality) {
            ScreenGlyph(color = it)
        }
        DockAction("$speed×", "Playback speed: $speed×", stacked, onClick = onSpeed) { color ->
            Canvas(Modifier.size(21.dp)) {
                val stroke = 2.dp.toPx()
                drawArc(color, 150f, 240f, false, style = Stroke(stroke, cap = StrokeCap.Round))
                drawLine(color, center, Offset(size.width * 0.76f, size.height * 0.24f), stroke, StrokeCap.Round)
                drawCircle(color, 2.dp.toPx(), center)
            }
        }
        val saved = offline || task?.status == OfflineDownloadStatus.COMPLETED
        val saving = task?.status == OfflineDownloadStatus.DOWNLOADING
        val queued = task?.status == OfflineDownloadStatus.QUEUED
        val paused = task?.status == OfflineDownloadStatus.PAUSED
        val failed = task?.status == OfflineDownloadStatus.FAILED
        val label = when {
            saved -> "Saved"
            saving -> "${task.progressPercent}%"
            queued -> "Queued"
            paused -> "Resume"
            failed -> "Retry"
            else -> "Download"
        }
        val description = when {
            saved -> "Available offline"
            saving -> "Pause offline download, $label"
            queued -> "Download queued"
            paused -> "Resume offline download. ${task.errorMessage.orEmpty()}"
            failed -> "Retry offline download"
            else -> "Save offline"
        }
        DockAction(
            label,
            description,
            stacked,
            enabled = !saved && !queued,
            accent = saved || saving || paused,
            onClick = if (saving) onPauseSave else onSave,
        ) {
            val icon = when {
                saved -> MaterialSymbols.Rounded.Check
                saving -> MaterialSymbols.RoundedFilled.Pause
                failed || paused -> MaterialSymbols.Rounded.Refresh
                else -> MaterialSymbols.Rounded.Download
            }
            Icon(icon, null, tint = it)
        }
        val orientation = if (portrait) "Landscape" else "Portrait"
        DockAction(if (portrait) "Expand" else "Portrait", orientation, stacked, onClick = onRotate) {
            OrientationGlyph(portrait = portrait, color = it)
        }
    }
}

@Composable
private fun RowScope.DockAction(
    label: String,
    description: String,
    stacked: Boolean,
    enabled: Boolean = true,
    accent: Boolean = false,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    val color = when {
        accent -> PlayerMint
        !enabled -> Color.LightGray
        else -> Color(0xFFF1F5F5)
    }
    val button = Modifier.weight(1f).heightIn(min = if (stacked) 62.dp else 48.dp)
        .clip(RoundedCornerShape(14.dp))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = description }
    val text: @Composable () -> Unit = {
        Text(
            label,
            fontSize = if (stacked) 11.sp else 13.sp,
            fontWeight = FontWeight.Medium,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (stacked) {
        Column(button, Arrangement.spacedBy(5.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { icon(color) }
            text()
        }
    } else {
        Row(button, Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            icon(color)
            text()
        }
    }
}

@Composable
private fun ScreenGlyph(pip: Boolean = false, color: Color = Color.White) {
    Canvas(Modifier.size(21.dp, 16.dp)) {
        val radius = CornerRadius(2.5.dp.toPx())
        drawRoundRect(color, cornerRadius = radius, style = Stroke(1.9.dp.toPx()))
        if (pip) {
            drawRoundRect(color, Offset(size.width * 0.48f, center.y), Size(size.width * 0.40f, size.height * 0.35f))
        } else {
            drawLine(
                color,
                Offset(size.width * 0.32f, size.height * 0.72f),
                Offset(size.width * 0.68f, size.height * 0.72f),
                1.8.dp.toPx(),
                StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun OrientationGlyph(portrait: Boolean, color: Color) {
    Canvas(Modifier.size(18.dp)) {
        val leg = 5.dp.toPx()
        val outer = if (portrait) Offset.Zero else Offset(leg, leg)
        repeat(4) {
            rotate(it * 90f) {
                drawLine(color, outer, Offset(leg - outer.x, outer.y), 2.dp.toPx(), StrokeCap.Round)
                drawLine(color, outer, Offset(outer.x, leg - outer.y), 2.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}
