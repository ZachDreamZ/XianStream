package eu.kanade.tachiyomi.ui.player

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.tachiyomi.util.system.animatorDurationScale

enum class PillAccent {
    NEUTRAL,
    JADE,
    GOLD,
}

private val ObsidianGlass = Color(0xDB09100F)
private val ObsidianPillFill = Color(0xCC0D1816)
private val JadeActiveFill = Color(0xE00E3A32)
private val GoldActiveFill = Color(0xE02A2210)
private val JadeGlow = Color(0xFF2DD4BF)
private val ImperialGold = Color(0xFFE8C06A)
private val MutedSlate = Color(0xFF5A736D)
private val DockBorder = Color(0x452DD4BF)
private val DividerTint = Color(0x302DD4BF)

/**
 * Frosted obsidian glass dock housing top-right player quick-control pills with hairline jade rim.
 */
@Composable
fun JadeCinemaDock(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = ObsidianGlass,
        border = BorderStroke(1.dp, DockBorder),
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

@Composable
fun JadeDockDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(14.dp)
            .background(DividerTint),
    )
}

/**
 * Sleek glassmorphic status pill with luminous status dot and hairline rim border (zero raw emojis).
 */
@Composable
fun JadeCinemaPill(
    label: String,
    accent: PillAccent,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accessibilityLabel: String = label,
    accessibilityState: String? = null,
) {
    val fill = when (accent) {
        PillAccent.NEUTRAL -> ObsidianPillFill
        PillAccent.JADE -> JadeActiveFill
        PillAccent.GOLD -> GoldActiveFill
    }
    val rim = when (accent) {
        PillAccent.NEUTRAL -> Color(0x308FA8A2)
        PillAccent.JADE -> Color(0xAA2DD4BF)
        PillAccent.GOLD -> Color(0xAAE8C06A)
    }
    val dotColor = when (accent) {
        PillAccent.NEUTRAL -> MutedSlate
        PillAccent.JADE -> JadeGlow
        PillAccent.GOLD -> ImperialGold
    }
    val textColor = when (accent) {
        PillAccent.NEUTRAL -> Color(0xFFB5C7C2)
        PillAccent.JADE -> Color(0xFFECFEFA)
        PillAccent.GOLD -> Color(0xFFFFF3D6)
    }

    Surface(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .semantics {
                contentDescription = accessibilityLabel
                accessibilityState?.let { stateDescription = it }
            }
            .clickable(role = Role.Button, onClick = onClick),
        shape = CircleShape,
        color = fill,
        border = BorderStroke(1.dp, rim),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = label,
                color = textColor,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp,
            )
        }
    }
}

/**
 * Animated frosted glass telemetry capsule with pulsing jade live indicator dot.
 */
@Composable
fun JadeLiveTelemetryPill(
    text: String,
    isActive: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val motionEnabled = runCatching {
        context.animatorDurationScale > 0f
    }.getOrDefault(true)
    val dotAlpha = if (isActive && motionEnabled) {
        val pulseTransition = rememberInfiniteTransition(label = "jade_pulse")
        val animated by pulseTransition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "jade_pulse_alpha",
        )
        animated
    } else {
        if (isActive) 1f else 0.55f
    }

    Surface(
        modifier = if (onClick !=
            null
        ) {
            modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clickable(role = Role.Button, onClick = onClick)
        } else {
            modifier
        },
        shape = CircleShape,
        color = ObsidianGlass,
        border = BorderStroke(1.dp, if (isActive) Color(0x702DD4BF) else Color(0x408FA8A2)),
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(dotAlpha)
                    .clip(CircleShape)
                    .background(if (isActive) JadeGlow else ImperialGold),
            )
            Text(
                text = text,
                color = Color(0xFFD6F7EE),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.35.sp,
            )
        }
    }
}

/**
 * High-emphasis floating action pill (Skip OP / Skip ED / Undo Skip) with 1.5dp rim and obsidian glass.
 */
@Composable
fun JadeActionPill(
    label: String,
    goldRim: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: XsIcon? = null,
) {
    val accent = if (goldRim) ImperialGold else JadeGlow
    Surface(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(24.dp),
        color = Color(0xE809100F),
        border = BorderStroke(1.5.dp, accent),
        shadowElevation = 10.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (leadingIcon != null) {
                XianStreamIcon(icon = leadingIcon, size = 16.dp)
            }
            Text(
                text = label,
                color = if (goldRim) Color(0xFFFFF5DC) else Color(0xFFECFEFA),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
            )
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
        }
    }
}
