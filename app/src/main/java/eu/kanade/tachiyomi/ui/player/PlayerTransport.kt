package eu.kanade.tachiyomi.ui.player

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.SkipNext
import mihon.icons.materialsymbols.rounded.SkipPrevious
import mihon.icons.materialsymbols.roundedfilled.Pause
import mihon.icons.materialsymbols.roundedfilled.PlayArrow
import kotlin.math.abs

internal val PlayerMint = Color(0xFF71F1CE)
internal val PlayerInk = Color(0xFF06241E)

@Composable
internal fun PlayerTransport(
    playing: Boolean,
    compact: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onBackTen: () -> Unit,
    onForwardTen: () -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.widthIn(max = if (compact) 332.dp else 386.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onPrevious, enabled = hasPrevious) {
            Icon(
                MaterialSymbols.Rounded.SkipPrevious,
                "Previous episode",
                Modifier.size(29.dp),
                tint = Color.White.copy(alpha = if (hasPrevious) 1f else 0.33f),
            )
        }
        SeekButton(forward = false, onClick = onBackTen)
        val fill by animateColorAsState(if (playing) Color.White else PlayerMint)
        Box(
            modifier = Modifier.size(if (compact) 62.dp else 72.dp)
                .clip(CircleShape)
                .background(fill)
                .clickable(role = Role.Button, onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (playing) MaterialSymbols.RoundedFilled.Pause else MaterialSymbols.RoundedFilled.PlayArrow,
                if (playing) "Pause" else "Play",
                Modifier.size(if (compact) 36.dp else 42.dp),
                tint = PlayerInk,
            )
        }
        SeekButton(forward = true, onClick = onForwardTen)
        IconButton(onClick = onNext, enabled = hasNext) {
            Icon(
                MaterialSymbols.Rounded.SkipNext,
                "Next episode",
                Modifier.size(29.dp),
                tint = Color.White.copy(alpha = if (hasNext) 1f else 0.33f),
            )
        }
    }
}

@Composable
private fun SeekButton(forward: Boolean, onClick: () -> Unit) {
    val label = if (forward) "Seek forward 10 seconds" else "Seek backward 10 seconds"
    Box(
        modifier = Modifier.size(50.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(26.dp)) {
            scale(if (forward) 1f else -1f, 1f) {
                val stroke = 2.dp.toPx()
                drawArc(Color.White, -32f, 307f, false, style = Stroke(stroke, cap = StrokeCap.Round))
                val tip = Offset(size.width * 0.56f, 0f)
                drawLine(Color.White, tip, tip + Offset(-4.dp.toPx(), 3.5.dp.toPx()), stroke, StrokeCap.Round)
                drawLine(Color.White, tip, tip + Offset(-4.dp.toPx(), -3.5.dp.toPx()), stroke, StrokeCap.Round)
            }
        }
        Text(
            "10",
            Modifier.clearAndSetSemantics {},
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
internal fun PlayerTimeline(
    position: Long,
    duration: Long,
    buffered: Long,
    scrubbing: Boolean,
    bookmarks: List<Float>,
    opening: ClosedFloatingPointRange<Float>?,
    ending: Float?,
    onScrub: (Float) -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val range = duration.coerceAtLeast(1L).toFloat()
    val headSize by animateDpAsState(if (scrubbing) 20.dp else 13.dp)
    val railHeight by animateDpAsState(if (scrubbing) 7.dp else 4.dp)
    val progress = position.toFloat().coerceIn(0f, range)
    val state = key(range) { rememberSliderState(value = progress, trackRange = 0f..range) }
    state.value = progress
    Slider(
        state = state,
        enabled = duration > 0L,
        onValueChange = onScrub,
        onValueChangeFinished = onFinish,
        modifier = modifier.semantics {
            contentDescription = "Playback position"
            stateDescription = "${formatTime(position)} of ${formatTime(duration)}"
        },
        thumb = {
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(headSize).background(PlayerMint, CircleShape))
            }
        },
        track = { slider ->
            Canvas(Modifier.fillMaxWidth().height(railHeight)) {
                fun rail(from: Float, to: Float, color: Color) {
                    if (to <= from) return
                    drawLine(
                        color,
                        Offset(size.width * from, center.y),
                        Offset(size.width * to, center.y),
                        size.height,
                        StrokeCap.Round,
                    )
                }
                rail(0f, 1f, Color.White.copy(alpha = 0.22f))
                rail(0f, (buffered / range).coerceIn(0f, 1f), Color.White.copy(alpha = 0.35f))
                val chapter = Color(0xFFDDBB78)
                opening?.let { rail(it.start, it.endInclusive, chapter) }
                ending?.let { rail(it, 1f, chapter.copy(alpha = 0.72f)) }
                rail(0f, slider.value / range, PlayerMint)
                bookmarks.forEach {
                    val point = Offset(it * size.width, center.y)
                    drawCircle(PlayerInk, 4.dp.toPx(), point)
                    drawCircle(Color.White, 2.5.dp.toPx(), point)
                }
            }
        },
    )
}

@Composable
internal fun ScrubReadout(
    bitmap: Bitmap?,
    position: Long,
    delta: Long,
    chapter: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.widthIn(max = 224.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(160.dp, 90.dp).clip(RoundedCornerShape(12.dp)),
            )
        }
        if (!chapter.isNullOrBlank()) {
            Text(chapter, color = Color(0xFFFFD487), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val sign = if (delta < 0L) "−" else "+"
        Text(
            "${formatTime(position)}    $sign${formatTime(abs(delta))}",
            color = PlayerMint,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
