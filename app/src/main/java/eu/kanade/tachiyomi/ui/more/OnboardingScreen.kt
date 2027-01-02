package eu.kanade.tachiyomi.ui.more

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.more.onboarding.OnboardingScreen
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.presentation.more.settings.screen.SettingsDataScreen
import eu.kanade.presentation.more.settings.screen.openSettings
import mihon.app.di.appGraph
import mihon.core.navigation.LocalNavigator
import mihon.presentation.core.util.isTabletUi
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

@Composable
fun OnboardingScreen() {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val isTabletUi = isTabletUi()

    val basePreferences = remember { context.appGraph.basePreferences }
    val shownOnboardingFlow by basePreferences.shownOnboardingFlow.collectAsState()
    val viewModel = metroViewModel<OnboardingViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()

    val finishOnboarding: () -> Unit = {
        viewModel.recordSetupCompleted()
        basePreferences.shownOnboardingFlow.set(true)
        navigator.pop()
    }

    val restoreSettingKey = stringResource(SettingsDataScreen.restorePreferenceKeyString)

    BackHandler(enabled = !shownOnboardingFlow) {
        // Prevent exiting on first run before finishing setup
    }

    OnboardingScreen(
        state = state,
        canClose = shownOnboardingFlow,
        onClose = { navigator.pop() },
        onComplete = finishOnboarding,
        onRestoreBackup = {
            finishOnboarding()
            SearchableSettings.highlightKey = restoreSettingKey
            navigator.openSettings(SettingsDataScreen, isTabletUi)
        },
        onSelectInstallerMode = viewModel::setInstallerMode,
        onExpressSetup = { viewModel.connectOfficialCatalog(autoInstallStarterPack = true) },
        onConnectOfficialOnly = { viewModel.connectOfficialCatalog(autoInstallStarterPack = false) },
        onAddCustomCatalog = viewModel::connectCustomCatalog,
        onRefreshCatalog = viewModel::refreshCatalog,
        onInstallStarterPack = viewModel::installStarterPack,
        onInstallAll = viewModel::installAllAvailable,
        onCancelBatch = viewModel::cancelBatchInstall,
        onInstallExtension = viewModel::installExtension,
        onCancelExtension = viewModel::cancelInstall,
        onTrustExtension = viewModel::trustExtension,
        onSelectThemeMode = viewModel::setThemeMode,
        onSelectAppTheme = viewModel::setAppTheme,
        onToggleAmoled = viewModel::setAmoled,
        onToggleNexusRecovery = viewModel::setNexusRecovery,
        onToggleAutoPlayNext = viewModel::setAutoPlayNext,
        onToggleIdmTurbo = viewModel::setIdmTurboEnabled,
        onToggleWifiOnlyDownloads = viewModel::setWifiOnlyDownloads,
        onToggleRsiAnonymousSignals = viewModel::setRsiAnonymousSignals,
        onStepViewed = viewModel::recordStepViewed,
        onQuitAtStep = viewModel::recordSetupQuit,
    )
}
