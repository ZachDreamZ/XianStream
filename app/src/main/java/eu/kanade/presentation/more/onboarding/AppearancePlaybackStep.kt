package eu.kanade.presentation.more.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.presentation.more.settings.widget.AppThemeModePreferenceWidget
import eu.kanade.presentation.more.settings.widget.AppThemePreferenceWidget
import eu.kanade.tachiyomi.ui.more.OnboardingUiState
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Autorenew
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Palette
import mihon.icons.materialsymbols.rounded.RocketLaunch
import mihon.icons.materialsymbols.roundedfilled.PlayArrow

@Composable
internal fun AppearancePlaybackStepContent(
    state: OnboardingUiState,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectAppTheme: (AppTheme) -> Unit,
    onToggleAmoled: (Boolean) -> Unit,
    onToggleNexusRecovery: (Boolean) -> Unit,
    onToggleAutoPlayNext: (Boolean) -> Unit,
    onToggleIdmTurbo: (Boolean) -> Unit,
    onToggleWifiOnlyDownloads: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        WizardSectionLabel(text = "Theme & Palette")

        WizardCard {
            Text(
                text = "Appearance updates live as you pick.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            AppThemeModePreferenceWidget(
                value = state.themeMode,
                onItemClick = onSelectThemeMode,
            )

            AppThemePreferenceWidget(
                value = state.appTheme,
                amoled = state.amoled,
                onItemClick = onSelectAppTheme,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            WizardToggleRow(
                icon = MaterialSymbols.Rounded.Palette,
                title = "Pure Black Dark Mode (AMOLED)",
                subtitle = "True #000000 dark backgrounds for OLED displays.",
                checked = state.amoled,
                onCheckedChange = onToggleAmoled,
            )
        }

        WizardSectionLabel(text = "Playback & Offline Defaults")

        WizardCard {
            Text(
                text = "Smart defaults are already tuned for donghua — adjust anything you like.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            WizardToggleRow(
                icon = MaterialSymbols.Rounded.Autorenew,
                title = "Nexus Automatic Recovery",
                subtitle = "Auto-switch to a working mirror when an older episode or host fails.",
                checked = state.nexusRecovery,
                onCheckedChange = onToggleNexusRecovery,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            WizardToggleRow(
                icon = MaterialSymbols.RoundedFilled.PlayArrow,
                title = "Auto-Play Next Episode",
                subtitle = "Continue smoothly into the next episode after a short countdown.",
                checked = state.autoPlayNext,
                onCheckedChange = onToggleAutoPlayNext,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            WizardToggleRow(
                icon = MaterialSymbols.Rounded.RocketLaunch,
                title = "Turbo Multi-Connection Stream",
                subtitle = "Parallel segment prefetching for faster startup and smoother seeking.",
                checked = state.idmTurboEnabled,
                onCheckedChange = onToggleIdmTurbo,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            WizardToggleRow(
                icon = MaterialSymbols.Rounded.Download,
                title = "Wi-Fi Only Auto-Downloads",
                subtitle = "Keep background episode downloads off mobile data.",
                checked = state.wifiOnlyDownloads,
                onCheckedChange = onToggleWifiOnlyDownloads,
            )
        }
    }
}
