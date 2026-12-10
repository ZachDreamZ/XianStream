package eu.kanade.presentation.theme.colorscheme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Colors for XianStream Default theme (Jade & Ink — Guochao / Donghua palette)
 *
 * Key colors:
 * Primary (Imperial Jade) #1F9D78 / #5EE6B8
 * Secondary (Antique Gold) #E8C06A / #9A6F18
 * Tertiary (Celadon) #7CE2A6
 * Neutral (Deep Ink) #0D1214
 */
internal object TachiyomiColorScheme : BaseColorScheme() {

    override val darkScheme = darkColorScheme(
        primary = Color(0xFF5EE6B8),
        onPrimary = Color(0xFF003828),
        primaryContainer = Color(0xFF0E513D),
        onPrimaryContainer = Color(0xFFA9F7DA),
        inversePrimary = Color(0xFF0F6B50),
        secondary = Color(0xFFE8C06A), // Unwatched episode badge
        onSecondary = Color(0xFF3E2D00), // Unwatched episode badge text
        secondaryContainer = Color(0xFF163D32), // Navigation bar selector pill & progress indicator
        onSecondaryContainer = Color(0xFFC2F5E1), // Navigation bar selector icon
        tertiary = Color(0xFF7CE2A6), // Downloaded episode badge
        onTertiary = Color(0xFF00391D), // Downloaded episode badge text
        tertiaryContainer = Color(0xFF0A5230),
        onTertiaryContainer = Color(0xFFA8F7C6),
        background = Color(0xFF0D1214),
        onBackground = Color(0xFFE6ECEA),
        surface = Color(0xFF0D1214),
        onSurface = Color(0xFFE6ECEA),
        surfaceVariant = Color(0xFF141C1F), // Navigation bar background (ThemePrefWidget)
        onSurfaceVariant = Color(0xFFBFCBC7),
        surfaceTint = Color(0xFF5EE6B8),
        inverseSurface = Color(0xFFE6ECEA),
        inverseOnSurface = Color(0xFF0D1214),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF889691),
        outlineVariant = Color(0xFF3B4A45),
        surfaceContainerLowest = Color(0xFF090D0F),
        surfaceContainerLow = Color(0xFF11181A),
        surfaceContainer = Color(0xFF141C1F), // Navigation bar background
        surfaceContainerHigh = Color(0xFF1C272B),
        surfaceContainerHighest = Color(0xFF243237),
    )

    override val lightScheme = lightColorScheme(
        primary = Color(0xFF0F6B50),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFA9F7DA),
        onPrimaryContainer = Color(0xFF002117),
        inversePrimary = Color(0xFF5EE6B8),
        secondary = Color(0xFF9A6F18), // Unwatched episode badge
        onSecondary = Color(0xFFFFFFFF), // Unwatched episode badge text
        secondaryContainer = Color(0xFFCFF3E4), // Navigation bar selector pill & progress indicator
        onSecondaryContainer = Color(0xFF06291E), // Navigation bar selector icon
        tertiary = Color(0xFF1B6B3A), // Downloaded episode badge
        onTertiary = Color(0xFFFFFFFF), // Downloaded episode badge text
        tertiaryContainer = Color(0xFFA8F7C6),
        onTertiaryContainer = Color(0xFF00210E),
        background = Color(0xFFF6F9F7),
        onBackground = Color(0xFF141C1A),
        surface = Color(0xFFF6F9F7),
        onSurface = Color(0xFF141C1A),
        surfaceVariant = Color(0xFFE9F0EC), // Navigation bar background (ThemePrefWidget)
        onSurfaceVariant = Color(0xFF3E4B47),
        surfaceTint = Color(0xFF0F6B50),
        inverseSurface = Color(0xFF29322F),
        inverseOnSurface = Color(0xFFEBF2EE),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        outline = Color(0xFF6E7B76),
        outlineVariant = Color(0xFFBFCBC7),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF0F5F2),
        surfaceContainer = Color(0xFFE9F0EC), // Navigation bar background
        surfaceContainerHigh = Color(0xFFE2EAE5),
        surfaceContainerHighest = Color(0xFFDBE4DF),
    )
}
