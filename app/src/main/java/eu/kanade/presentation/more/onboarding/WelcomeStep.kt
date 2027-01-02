package eu.kanade.presentation.more.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.tachiyomi.R
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Autorenew
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Save
import mihon.icons.materialsymbols.rounded.VerifiedUser

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WelcomeStepContent(
    onRestoreBackup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        WizardHeroCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = WizardJade.copy(alpha = 0.14f),
                    modifier = Modifier.size(54.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_ascension_home),
                            contentDescription = null,
                            tint = WizardJade,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "DONGHUA STREAMING",
                        color = WizardGold,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.8.sp,
                    )
                    Text(
                        text = "Your Donghua Sanctuary",
                        color = Color.White,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }

            Text(
                text = "Set up verified donghua sources, offline downloads, and your preferred " +
                    "look in under 30 seconds — so you land straight into episodes instead of " +
                    "an empty screen.",
                color = WizardMist,
                style = MaterialTheme.typography.bodyMedium,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WizardBadgePill(
                    text = "10+ Donghua Sources",
                    containerColor = WizardJade.copy(alpha = 0.16f),
                    contentColor = WizardJade,
                )
                WizardBadgePill(
                    text = "Zero Telemetry",
                    containerColor = WizardGold.copy(alpha = 0.16f),
                    contentColor = WizardGold,
                )
                WizardBadgePill(
                    text = "Offline Binge",
                    containerColor = Color.White.copy(alpha = 0.10f),
                    contentColor = Color.White,
                )
            }
        }

        WizardSectionLabel(text = "Built for Donghua")

        WizardCard {
            WizardFeatureRow(
                icon = MaterialSymbols.Rounded.Autorenew,
                iconTint = MaterialTheme.colorScheme.primary,
                iconContainer = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                title = "Nexus Automatic Recovery",
                description = "If a host removes an older episode or stalls out, XianStream " +
                    "automatically recovers from working mirrors.",
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            WizardFeatureRow(
                icon = MaterialSymbols.Rounded.Download,
                iconTint = MaterialTheme.colorScheme.tertiary,
                iconContainer = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f),
                title = "Turbo Offline Downloads",
                description = "Multi-connection HLS and direct video downloads with audio and " +
                    "subtitles ready whenever you're offline.",
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            WizardFeatureRow(
                icon = MaterialSymbols.Rounded.VerifiedUser,
                iconTint = MaterialTheme.colorScheme.secondary,
                iconContainer = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                title = "Private & Local First",
                description = "Zero analytics SDKs, zero tracking by default, and full cryptographic " +
                    "signature verification on every installed extension.",
            )
        }

        WizardCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Save,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Returning to XianStream?",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Restore your library, watch history, and sources from a backup right away.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            OutlinedButton(
                onClick = onRestoreBackup,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Save,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = "Restore Backup", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
