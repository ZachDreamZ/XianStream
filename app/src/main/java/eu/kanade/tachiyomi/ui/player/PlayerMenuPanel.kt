package eu.kanade.tachiyomi.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.KeyboardArrowRight

internal enum class PlayerMenu { TOOLS, SPEED }

@Composable
internal fun PlayerMenuPanel(
    menu: PlayerMenu,
    portrait: Boolean,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val title = if (menu == PlayerMenu.SPEED) "Playback speed" else "Playback tools"
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.52f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(12.dp),
        contentAlignment = if (portrait) Alignment.BottomCenter else Alignment.CenterEnd,
    ) {
        Column(
            Modifier.widthIn(max = 412.dp).fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF10191A))
                .pointerInput(Unit) { detectTapGestures {} }
                .semantics {
                    isTraversalGroup = true
                    paneTitle = title
                }
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    modifier = Modifier.weight(1f).padding(start = 6.dp),
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                IconButton(onClick = onDismiss) {
                    Icon(MaterialSymbols.Rounded.Close, "Close", tint = Color.White)
                }
            }
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
internal fun SpeedOptions(speed: Float, onSelect: (Float) -> Unit) {
    DonghuaPlayerActivity.SPEED_OPTIONS.chunked(3).forEach { speeds ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            speeds.forEach { option ->
                val active = option == speed
                Box(
                    Modifier.weight(1f).heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(if (active) PlayerMint else Color.White.copy(alpha = 0.07f))
                        .semantics { selected = active }
                        .clickable(role = Role.RadioButton) { onSelect(option) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "$option×",
                        color = if (active) PlayerInk else Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
internal fun RowScope.ToolCell(
    label: String,
    value: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        Modifier.weight(1f)
            .clip(RoundedCornerShape(15.dp))
            .background(if (active) PlayerMint.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.055f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, color = Color(0xFFBAC8C8), fontSize = 12.sp)
        Text(
            value,
            color = if (active) PlayerMint else Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun ToolLink(label: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (detail.isNotBlank()) {
                Text(detail, color = Color(0xFFA5B9B8), fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
        Icon(MaterialSymbols.Rounded.KeyboardArrowRight, null, tint = PlayerMint)
    }
}
