package eu.kanade.presentation.more.onboarding

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import eu.kanade.presentation.util.rememberRequestPackageInstallsPermissionState
import eu.kanade.tachiyomi.ui.more.OnboardingUiState
import eu.kanade.tachiyomi.ui.more.OnboardingWizardStep
import eu.kanade.tachiyomi.util.system.launchRequestPackageInstallsPermission
import eu.kanade.tachiyomi.util.system.startActivityOrToast
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.OpenInNew
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.DoneAll
import mihon.icons.materialsymbols.rounded.Save
import mihon.icons.materialsymbols.roundedfilled.CheckCircle
import mihon.icons.materialsymbols.roundedfilled.Warning
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun ReadyStepContent(
    state: OnboardingUiState,
    onJumpToStep: (OnboardingWizardStep) -> Unit,
    onToggleRsiAnonymousSignals: (Boolean) -> Unit,
    onRestoreBackup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val installGranted = rememberRequestPackageInstallsPermissionState()
    var notificationGranted by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            } else {
                true
            },
        )
    }
    var batteryGranted by remember {
        mutableStateOf(
            context.getSystemService<PowerManager>()
                ?.isIgnoringBatteryOptimizations(context.packageName) == true,
        )
    }

    DisposableEffect(lifecycleOwner.lifecycle) {
        val observer = object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                notificationGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
                } else {
                    true
                }
                batteryGranted = context.getSystemService<PowerManager>()
                    ?.isIgnoringBatteryOptimizations(context.packageName) == true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val readiness = state.readiness

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Setup Readiness Summary
        WizardHeroCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.DoneAll,
                    contentDescription = null,
                    tint = if (readiness.readyToWatch) WizardJade else WizardGold,
                    modifier = Modifier.size(24.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (readiness.readyToWatch) {
                            "You're Ready to Stream!"
                        } else {
                            "Almost Ready to Stream"
                        },
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = if (readiness.readyToWatch) {
                            "${readiness.installedSourceCount} donghua sources are loaded. " +
                                "Your Home feed will populate as soon as you enter."
                        } else {
                            "No donghua sources installed yet. Tap Sources below to add them " +
                                "in seconds so your Home screen isn't empty."
                        },
                        color = WizardMist,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        WizardSectionLabel(text = "Your Setup Summary")

        WizardCard {
            SummaryStatusRow(
                title = "Donghua Sources",
                subtitle = when {
                    readiness.installedSourceCount > 0 ->
                        "${readiness.installedSourceCount} installed and ready"
                    readiness.catalogConnected ->
                        "Catalog connected · tap to install sources"
                    else ->
                        "Not connected yet · tap to add official catalog"
                },
                isComplete = readiness.installedSourceCount > 0,
                onClick = { onJumpToStep(OnboardingWizardStep.SOURCES) },
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            SummaryStatusRow(
                title = "Extension Installer",
                subtitle = if (readiness.usingPrivateInstaller) {
                    "Instant In-App (Private · signature verified)"
                } else {
                    "System APKs (${state.effectiveInstaller.name.lowercase().replaceFirstChar { it.uppercase() }})"
                },
                isComplete = true,
                onClick = { onJumpToStep(OnboardingWizardStep.SOURCES) },
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            SummaryStatusRow(
                title = "Backup & Local Storage",
                subtitle = if (readiness.storageConfigured) {
                    "Dedicated folder connected"
                } else {
                    "Skipped · offline videos still work (tap to choose)"
                },
                isComplete = readiness.storageConfigured,
                isOptional = true,
                onClick = { onJumpToStep(OnboardingWizardStep.STORAGE) },
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            SummaryStatusRow(
                title = "Playback Engine",
                subtitle = buildString {
                    append(if (readiness.nexusRecoveryEnabled) "Nexus Recovery ON" else "Nexus Recovery OFF")
                    append(" · ")
                    append(if (readiness.idmTurboEnabled) "Turbo Stream ON" else "Standard Stream")
                },
                isComplete = true,
                onClick = { onJumpToStep(OnboardingWizardStep.EXPERIENCE) },
            )
        }

        // 2. Smart Permissions Checklist
        WizardSectionLabel(text = "Permissions (Optional)")

        WizardCard {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val notificationRequester = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                    onResult = { granted -> notificationGranted = granted },
                )
                PermissionActionRow(
                    title = stringResource(MR.strings.onboarding_permission_notifications),
                    subtitle = "See offline download progress, episode updates, and app updates.",
                    granted = notificationGranted,
                    onGrantClick = { notificationRequester.launch(Manifest.permission.POST_NOTIFICATIONS) },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            }

            PermissionActionRow(
                title = stringResource(MR.strings.onboarding_permission_ignore_battery_opts),
                subtitle = "Keep background offline episode downloads from pausing when the screen turns off.",
                granted = batteryGranted,
                onGrantClick = {
                    @SuppressLint("BatteryLife")
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = "package:${context.packageName}".toUri()
                    }
                    context.startActivityOrToast(
                        intent,
                        MR.strings.battery_optimization_setting_activity_not_found,
                    )
                },
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            if (readiness.requiresSystemInstallPermission) {
                PermissionActionRow(
                    title = stringResource(MR.strings.onboarding_permission_install_apps),
                    subtitle = stringResource(MR.strings.onboarding_permission_install_apps_description),
                    granted = installGranted,
                    onGrantClick = { context.launchRequestPackageInstallsPermission() },
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = MaterialSymbols.RoundedFilled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Install Apps Permission Not Needed",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Instant In-App installer verifies and loads extensions inside " +
                                "XianStream automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // 2b. Optional opt-in self-improvement health counters (OFF by default)
        WizardCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Help XianStream Self-Improve (Optional)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Share anonymous setup & playback health counts so broken sources get fixed faster. " +
                            "Never collects titles, watch history, or URLs. Off by default.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.rsiAnonymousSignalsEnabled,
                    onCheckedChange = onToggleRsiAnonymousSignals,
                )
            }
        }

        // 3. Quick links footer
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onRestoreBackup,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Save,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(MR.strings.pref_restore_backup), fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = { uriHandler.openUri(GETTING_STARTED_URL) },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(text = "Guide", fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = MaterialSymbols.AutoMirroredRounded.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun SummaryStatusRow(
    title: String,
    subtitle: String,
    isComplete: Boolean,
    isOptional: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (isComplete) {
                MaterialSymbols.RoundedFilled.CheckCircle
            } else {
                MaterialSymbols.RoundedFilled.Warning
            },
            contentDescription = null,
            tint = when {
                isComplete -> MaterialTheme.colorScheme.primary
                isOptional -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.secondary
            },
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = "Edit",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun PermissionActionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onGrantClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (granted) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Check,
                        contentDescription = "Granted",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        } else {
            FilledTonalButton(
                onClick = onGrantClick,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    text = stringResource(MR.strings.onboarding_permission_action_grant),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
