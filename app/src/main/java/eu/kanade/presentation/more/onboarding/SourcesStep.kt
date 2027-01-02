package eu.kanade.presentation.more.onboarding

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.presentation.browse.components.ExtensionIcon
import eu.kanade.presentation.util.rememberRequestPackageInstallsPermissionState
import eu.kanade.presentation.util.rememberResourceBitmapPainter
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.ui.more.OnboardingExtensionItem
import eu.kanade.tachiyomi.ui.more.OnboardingUiState
import eu.kanade.tachiyomi.util.system.launchRequestPackageInstallsPermission
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.MobileGear
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.RocketLaunch
import mihon.icons.materialsymbols.rounded.Verified
import mihon.icons.materialsymbols.rounded.VerifiedUser
import mihon.icons.materialsymbols.roundedfilled.CheckCircle
import mihon.icons.materialsymbols.roundedfilled.Warning

@Composable
internal fun SourcesStepContent(
    state: OnboardingUiState,
    onSelectInstallerMode: (usePrivate: Boolean) -> Unit,
    onExpressSetup: () -> Unit,
    onConnectOfficialOnly: () -> Unit,
    onAddCustomCatalog: (url: String, onSuccess: () -> Unit) -> Unit,
    onRefreshCatalog: () -> Unit,
    onInstallStarterPack: () -> Unit,
    onInstallAll: () -> Unit,
    onCancelBatch: () -> Unit,
    onInstallExtension: (Extension.Available) -> Unit,
    onCancelExtension: (OnboardingExtensionItem) -> Unit,
    onTrustExtension: (Extension.NotLoaded) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val installAppsGranted = rememberRequestPackageInstallsPermissionState()
    var showCustomUrlInput by rememberSaveable { mutableStateOf(false) }
    var customUrl by rememberSaveable { mutableStateOf("") }

    val usePrivateInstaller = state.readiness.usingPrivateInstaller
    val needsInstallPermission = state.readiness.requiresSystemInstallPermission && !installAppsGranted

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Installer mode selector
        WizardSectionLabel(text = "Install Method")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            InstallerModeOptionCard(
                selected = usePrivateInstaller,
                icon = MaterialSymbols.Rounded.VerifiedUser,
                title = "Instant In-App",
                badge = "BEST",
                subtitle = "No popups or extra permissions",
                onClick = { onSelectInstallerMode(true) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
            InstallerModeOptionCard(
                selected = !usePrivateInstaller,
                icon = MaterialSymbols.Rounded.MobileGear,
                title = "System APKs",
                badge = null,
                subtitle = "Standard Android installer",
                onClick = { onSelectInstallerMode(false) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
        }

        // System install permission banner (only if user chose System APKs and lacks permission)
        AnimatedVisibility(visible = needsInstallPermission) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = MaterialSymbols.RoundedFilled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "System APKs require Install Apps permission, or switch to Instant In-App.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = { context.launchRequestPackageInstallsPermission() },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(text = "Allow", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 2. Catalog connection & starter pack hero or connected dashboard
        WizardSectionLabel(text = "Donghua Catalog")

        val untrustedCount = state.extensions.count { it.needsTrust }

        if (state.stores.isEmpty()) {
            WizardHeroCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Public,
                        contentDescription = null,
                        tint = WizardJade,
                        modifier = Modifier.size(24.dp),
                    )
                    Text(
                        text = "Official XianStream Catalog",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = if (untrustedCount > 0) {
                        "Detected $untrustedCount installed extensions on this device. Connect " +
                            "the official catalog to verify and enable them automatically, plus " +
                            "browse new donghua sources."
                    } else {
                        "Connect the official verified catalog to browse and stream from " +
                            "DonghuaStream, Mister Donghua, MyDonghua, AnimeKhor, DonghuaFans, " +
                            "AnimeXin, Narul Donghua, and more."
                    },
                    color = WizardMist,
                    style = MaterialTheme.typography.bodySmall,
                )

                if (state.isConnectingCatalog) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            color = WizardJade,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(22.dp),
                        )
                        Text(
                            text = "Connecting to official donghua catalog…",
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                } else {
                    Button(
                        onClick = onExpressSetup,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = WizardJade,
                            contentColor = WizardInk,
                        ),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.RocketLaunch,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (untrustedCount > 0) {
                                "Connect & Verify Sources"
                            } else {
                                "Connect & Install Top 5 Sources"
                            },
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }

                    OutlinedButton(
                        onClick = onConnectOfficialOnly,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, WizardJade.copy(alpha = 0.45f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Connect catalog & pick sources manually",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        } else {
            // Connected catalog summary + batch install controls
            WizardCard(highlighted = state.readiness.installedSourceCount > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Verified,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                state.hasOfficialCatalog -> "Official Catalog Connected"
                                state.stores.size == 1 -> "1 Catalog Connected"
                                else -> "${state.stores.size} Catalogs Connected"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${state.readiness.installedSourceCount} of " +
                                "${state.extensions.size} donghua sources ready",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (state.isRefreshingCatalog || state.isConnectingCatalog) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp),
                        )
                    } else {
                        IconButton(onClick = onRefreshCatalog, modifier = Modifier.size(36.dp)) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Refresh,
                                contentDescription = "Refresh sources",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                val batch = state.batchProgress
                if (batch != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Installing ${batch.completed + 1} of ${batch.total}" +
                                    (batch.currentName?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = onCancelBatch,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(text = "Cancel")
                            }
                        }
                        LinearProgressIndicator(
                            progress = { batch.fraction.coerceAtLeast(0.08f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape),
                        )
                    }
                } else if (state.allRemainingCount > 0) {
                    val showSplitStarterAndAll =
                        state.starterRemainingCount > 0 &&
                            state.starterRemainingCount < state.allRemainingCount
                    if (showSplitStarterAndAll) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = onInstallStarterPack,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = MaterialSymbols.Rounded.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Starter Pack (${state.starterRemainingCount})",
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            OutlinedButton(
                                onClick = onInstallAll,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = "Install All (${state.allRemainingCount})",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Button(
                            onClick = onInstallAll,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (state.readiness.installedSourceCount == 0) {
                                    "Install All (${state.allRemainingCount})"
                                } else {
                                    "Install Remaining (${state.allRemainingCount})"
                                },
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                } else if (untrustedCount > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = MaterialSymbols.RoundedFilled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "$untrustedCount installed source(s) need Trust below to enable.",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                } else if (state.readiness.installedSourceCount > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = MaterialSymbols.RoundedFilled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "All ${state.readiness.installedSourceCount} donghua sources " +
                                "are installed and ready!",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                if (!state.hasOfficialCatalog) {
                    OutlinedButton(
                        onClick = onConnectOfficialOnly,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = "Also connect Official XianStream Catalog")
                    }
                }
            }
        }

        // Inline catalog error card
        AnimatedVisibility(visible = state.catalogError != null) {
            state.catalogError?.let { errorMsg ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = MaterialSymbols.RoundedFilled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = errorMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onConnectOfficialOnly() }) {
                            Text(
                                text = "Retry",
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }

        // 3. Extension items list
        if (state.extensions.isNotEmpty()) {
            WizardSectionLabel(text = "Available Sources (${state.extensions.size})")
            WizardCard {
                state.extensions.forEachIndexed { index, item ->
                    if (index > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    }
                    OnboardingExtensionRow(
                        item = item,
                        onInstall = { item.available?.let(onInstallExtension) },
                        onCancel = { onCancelExtension(item) },
                        onTrust = { item.notLoaded?.let(onTrustExtension) },
                    )
                }
            }
        }

        // 4. Optional custom catalog URL drawer
        WizardCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { showCustomUrlInput = !showCustomUrlInput }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (showCustomUrlInput) {
                        MaterialSymbols.Rounded.Close
                    } else {
                        MaterialSymbols.Rounded.Add
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Add a custom extension catalog URL",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Optional — paste any compatible index.min.json or repo.json link.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            AnimatedVisibility(visible = showCustomUrlInput) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(top = 6.dp),
                ) {
                    OutlinedTextField(
                        value = customUrl,
                        onValueChange = { customUrl = it },
                        placeholder = { Text("https://.../index.min.json") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                onAddCustomCatalog(customUrl) {
                                    customUrl = ""
                                    showCustomUrlInput = false
                                }
                            },
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            onAddCustomCatalog(customUrl) {
                                customUrl = ""
                                showCustomUrlInput = false
                            }
                        },
                        enabled = customUrl.isNotBlank() && !state.isConnectingCatalog,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = "Add Catalog", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun InstallerModeOptionCard(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    badge: String?,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.weight(1f))
                if (badge != null) {
                    WizardBadgePill(
                        text = badge,
                        containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.22f),
                        contentColor = MaterialTheme.colorScheme.secondary,
                    )
                } else if (selected) {
                    Icon(
                        imageVector = MaterialSymbols.RoundedFilled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun OnboardingExtensionRow(
    item: OnboardingExtensionItem,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onTrust: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            when {
                item.iconUrl != null -> {
                    AsyncImage(
                        model = item.iconUrl,
                        contentDescription = null,
                        placeholder = ColorPainter(Color(0x1F888888)),
                        error = rememberResourceBitmapPainter(id = R.drawable.cover_error),
                        modifier = Modifier.size(40.dp),
                    )
                }
                item.loaded != null -> {
                    ExtensionIcon(
                        extension = item.loaded,
                        modifier = Modifier.size(40.dp),
                    )
                }
                else -> {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Public,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (item.isRecommended) {
                    WizardBadgePill(
                        text = "TOP",
                        containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f),
                        contentColor = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
            Text(
                text = when {
                    item.errorMessage != null -> item.errorMessage
                    item.installStep == InstallStep.Downloading -> "Downloading extension…"
                    item.installStep == InstallStep.Installing -> "Verifying & installing…"
                    item.installStep == InstallStep.Pending -> "Queued…"
                    item.needsTrust -> "Installed — tap Trust to enable"
                    item.versionName.isNotBlank() -> "v${item.versionName} · English Sub"
                    else -> "English Sub"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (item.errorMessage != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        when {
            item.isInstalled -> {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = MaterialSymbols.RoundedFilled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Ready",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
            item.needsTrust -> {
                OutlinedButton(
                    onClick = onTrust,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(text = "Trust", fontWeight = FontWeight.SemiBold)
                }
            }
            item.isInProgress -> {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onCancel),
                ) {
                    Box(
                        modifier = Modifier.padding(8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            item.installStep == InstallStep.Error && item.available != null -> {
                FilledTonalButton(
                    onClick = onInstall,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Text(text = "Retry", fontWeight = FontWeight.Bold)
                }
            }
            item.available != null -> {
                FilledTonalButton(
                    onClick = onInstall,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(text = "Install", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
