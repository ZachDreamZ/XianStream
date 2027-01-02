package eu.kanade.presentation.more.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.ui.more.OnboardingExtensionItem
import eu.kanade.tachiyomi.ui.more.OnboardingUiState
import eu.kanade.tachiyomi.ui.more.OnboardingWizardStep
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.DoneAll
import mihon.icons.materialsymbols.rounded.Explore
import mihon.icons.materialsymbols.rounded.Folder
import mihon.icons.materialsymbols.rounded.Palette
import mihon.icons.materialsymbols.rounded.RocketLaunch
import soup.compose.material.motion.animation.materialSharedAxisX
import soup.compose.material.motion.animation.rememberSlideDistance

@Composable
fun OnboardingScreen(
    state: OnboardingUiState,
    canClose: Boolean,
    onClose: () -> Unit,
    onComplete: () -> Unit,
    onRestoreBackup: () -> Unit,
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
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectAppTheme: (AppTheme) -> Unit,
    onToggleAmoled: (Boolean) -> Unit,
    onToggleNexusRecovery: (Boolean) -> Unit,
    onToggleAutoPlayNext: (Boolean) -> Unit,
    onToggleIdmTurbo: (Boolean) -> Unit,
    onToggleWifiOnlyDownloads: (Boolean) -> Unit,
    onToggleRsiAnonymousSignals: (Boolean) -> Unit,
    onStepViewed: (OnboardingWizardStep) -> Unit = {},
    onQuitAtStep: (OnboardingWizardStep) -> Unit = {},
) {
    val slideDistance = rememberSlideDistance()
    val totalSteps = OnboardingWizardStep.entries.size
    var currentStepIndex by rememberSaveable { mutableIntStateOf(0) }
    val currentStep = OnboardingWizardStep.fromIndex(currentStepIndex)
    val isLastStep = currentStepIndex == totalSteps - 1

    LaunchedEffect(currentStep) {
        onStepViewed(currentStep)
    }

    BackHandler(enabled = currentStepIndex > 0) {
        currentStepIndex--
    }

    val headerMeta = when (currentStep) {
        OnboardingWizardStep.WELCOME -> WizardStepHeaderMeta(
            icon = MaterialSymbols.Rounded.RocketLaunch,
            title = "Welcome to XianStream",
            subtitle = "Quick guided setup so your donghua sources work right away.",
        )
        OnboardingWizardStep.SOURCES -> WizardStepHeaderMeta(
            icon = MaterialSymbols.Rounded.Explore,
            title = "Add Donghua Sources",
            subtitle = "Connect the official catalog and install sources in one tap.",
        )
        OnboardingWizardStep.STORAGE -> WizardStepHeaderMeta(
            icon = MaterialSymbols.Rounded.Folder,
            title = "Storage & Backups",
            subtitle = "Optional folder for automatic library backups and local files.",
        )
        OnboardingWizardStep.EXPERIENCE -> WizardStepHeaderMeta(
            icon = MaterialSymbols.Rounded.Palette,
            title = "Look & Playback",
            subtitle = "Pick your theme and tune smart donghua streaming defaults.",
        )
        OnboardingWizardStep.READY -> WizardStepHeaderMeta(
            icon = MaterialSymbols.Rounded.DoneAll,
            title = "Ready to Watch",
            subtitle = "Review your setup and grant optional background permissions.",
        )
    }

    val primaryLabel = when (currentStep) {
        OnboardingWizardStep.WELCOME -> "Let's set up"
        OnboardingWizardStep.SOURCES -> when {
            state.readiness.installedSourceCount > 0 ->
                "Continue (${state.readiness.installedSourceCount} ready)"
            else -> "Skip for now"
        }
        OnboardingWizardStep.STORAGE -> if (state.storageConfigured) "Continue" else "Skip for now"
        OnboardingWizardStep.EXPERIENCE -> "Continue"
        OnboardingWizardStep.READY -> if (state.readiness.readyToWatch) "Start Watching" else "Enter XianStream"
    }

    val primaryEmphasized = when (currentStep) {
        OnboardingWizardStep.SOURCES -> state.readiness.installedSourceCount > 0
        OnboardingWizardStep.STORAGE -> state.storageConfigured
        else -> true
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                WizardTopHeader(
                    stepIndex = currentStepIndex,
                    totalSteps = totalSteps,
                    meta = headerMeta,
                    canClose = canClose,
                    onClose = {
                        onQuitAtStep(currentStep)
                        onClose()
                    },
                    modifier = Modifier.widthIn(max = 640.dp),
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                AnimatedContent(
                    targetState = currentStepIndex,
                    transitionSpec = {
                        materialSharedAxisX(
                            forward = targetState > initialState,
                            slideDistance = slideDistance,
                        )
                    },
                    label = "onboardingStepContent",
                    modifier = Modifier
                        .widthIn(max = 640.dp)
                        .fillMaxSize(),
                ) { stepIndex ->
                    val scrollState = rememberScrollState()
                    LaunchedEffect(stepIndex) {
                        scrollState.scrollTo(0)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scrollState)
                            .padding(horizontal = 20.dp, vertical = 8.dp)
                            .padding(bottom = 20.dp),
                    ) {
                        when (OnboardingWizardStep.fromIndex(stepIndex)) {
                            OnboardingWizardStep.WELCOME -> WelcomeStepContent(
                                onRestoreBackup = onRestoreBackup,
                            )
                            OnboardingWizardStep.SOURCES -> SourcesStepContent(
                                state = state,
                                onSelectInstallerMode = onSelectInstallerMode,
                                onExpressSetup = onExpressSetup,
                                onConnectOfficialOnly = onConnectOfficialOnly,
                                onAddCustomCatalog = onAddCustomCatalog,
                                onRefreshCatalog = onRefreshCatalog,
                                onInstallStarterPack = onInstallStarterPack,
                                onInstallAll = onInstallAll,
                                onCancelBatch = onCancelBatch,
                                onInstallExtension = onInstallExtension,
                                onCancelExtension = onCancelExtension,
                                onTrustExtension = onTrustExtension,
                            )
                            OnboardingWizardStep.STORAGE -> StorageStepContent(
                                storageConfigured = state.storageConfigured,
                            )
                            OnboardingWizardStep.EXPERIENCE -> AppearancePlaybackStepContent(
                                state = state,
                                onSelectThemeMode = onSelectThemeMode,
                                onSelectAppTheme = onSelectAppTheme,
                                onToggleAmoled = onToggleAmoled,
                                onToggleNexusRecovery = onToggleNexusRecovery,
                                onToggleAutoPlayNext = onToggleAutoPlayNext,
                                onToggleIdmTurbo = onToggleIdmTurbo,
                                onToggleWifiOnlyDownloads = onToggleWifiOnlyDownloads,
                            )
                            OnboardingWizardStep.READY -> ReadyStepContent(
                                state = state,
                                onJumpToStep = { targetStep -> currentStepIndex = targetStep.index },
                                onToggleRsiAnonymousSignals = onToggleRsiAnonymousSignals,
                                onRestoreBackup = onRestoreBackup,
                            )
                        }
                    }
                }
            }

            WizardBottomBar(
                canGoBack = currentStepIndex > 0,
                primaryLabel = primaryLabel,
                primaryEmphasized = primaryEmphasized,
                isFinalStep = isLastStep,
                secondaryLeftLabel = if (currentStepIndex == 0) "Restore" else null,
                onSecondaryLeftClick = if (currentStepIndex == 0) onRestoreBackup else null,
                onBack = {
                    if (currentStepIndex > 0) {
                        currentStepIndex--
                    }
                },
                onPrimaryClick = {
                    if (isLastStep) {
                        onComplete()
                    } else {
                        currentStepIndex++
                    }
                },
            )
        }
    }
}
