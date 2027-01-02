package eu.kanade.tachiyomi.ui.more

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.base.BasePreferences.ExtensionInstaller
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.tachiyomi.data.rsi.RsiEventType
import eu.kanade.tachiyomi.data.rsi.RsiSignalClient
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.ui.player.engine.VideoOptimizationPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.domain.extension.interactor.AddExtensionStore
import mihon.domain.extension.interactor.GetExtensionStores
import mihon.domain.extension.model.ExtensionStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.storage.service.StoragePreferences
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

@Immutable
data class OnboardingUiState(
    val stores: List<ExtensionStore> = emptyList(),
    val hasOfficialCatalog: Boolean = false,
    val extensions: List<OnboardingExtensionItem> = emptyList(),
    val starterRemainingCount: Int = 0,
    val allRemainingCount: Int = 0,
    val isConnectingCatalog: Boolean = false,
    val isRefreshingCatalog: Boolean = false,
    val catalogError: String? = null,
    val batchProgress: OnboardingBatchProgress? = null,
    val effectiveInstaller: ExtensionInstaller = ExtensionInstaller.PRIVATE,
    val storageConfigured: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val appTheme: AppTheme = AppTheme.DEFAULT,
    val amoled: Boolean = false,
    val nexusRecovery: Boolean = true,
    val autoPlayNext: Boolean = true,
    val wifiOnlyDownloads: Boolean = true,
    val idmTurboEnabled: Boolean = true,
    val rsiAnonymousSignalsEnabled: Boolean = false,
    val readiness: OnboardingSetupReadiness = OnboardingSetupReadiness(
        catalogConnected = false,
        installedSourceCount = 0,
        availableSourceCount = 0,
        storageConfigured = false,
        usingPrivateInstaller = true,
        requiresSystemInstallPermission = false,
        nexusRecoveryEnabled = true,
        idmTurboEnabled = true,
    ),
)

private data class CatalogSnapshot(
    val stores: List<ExtensionStore> = emptyList(),
    val available: List<Extension.Available> = emptyList(),
    val loaded: List<Extension.Loaded> = emptyList(),
    val notLoaded: List<Extension.NotLoaded> = emptyList(),
)

private data class TransientWizardState(
    val installSteps: Map<String, InstallStep> = emptyMap(),
    val recentlyInstalledPkgs: Set<String> = emptySet(),
    val errorsByPkg: Map<String, String> = emptyMap(),
    val isConnectingCatalog: Boolean = false,
    val isRefreshingCatalog: Boolean = false,
    val catalogError: String? = null,
    val batchProgress: OnboardingBatchProgress? = null,
)

private data class PreferenceSnapshot(
    val installer: ExtensionInstaller = ExtensionInstaller.PRIVATE,
    val storageConfigured: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val appTheme: AppTheme = AppTheme.DEFAULT,
    val amoled: Boolean = false,
    val nexusRecovery: Boolean = true,
    val autoPlayNext: Boolean = true,
    val wifiOnlyDownloads: Boolean = true,
    val idmTurboEnabled: Boolean = true,
    val rsiAnonymousSignalsEnabled: Boolean = false,
)

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class OnboardingViewModel(
    private val basePreferences: BasePreferences,
    private val uiPreferences: UiPreferences,
    private val storagePreferences: StoragePreferences,
    private val videoOptimizationPreferences: VideoOptimizationPreferences,
    private val getExtensionStores: GetExtensionStores,
    private val addExtensionStore: AddExtensionStore,
    private val extensionManager: ExtensionManager,
    private val rsiSignalClient: RsiSignalClient,
) : ViewModel() {

    private val wizardStartedAtMs = System.currentTimeMillis()

    private val transient = MutableStateFlow(TransientWizardState())
    private val singleInstallJobs = ConcurrentHashMap<String, Job>()
    private var batchJob: Job? = null

    private val catalogFlow = combine(
        getExtensionStores.subscribe(),
        extensionManager.availableExtensionsFlow,
        extensionManager.loadedExtensionsFlow,
        extensionManager.notLoadedExtensionsFlow,
    ) { stores, available, loaded, notLoaded ->
        CatalogSnapshot(
            stores = stores,
            available = available,
            loaded = loaded,
            notLoaded = notLoaded,
        )
    }

    private val appearancePrefsFlow = combine(
        uiPreferences.themeMode.changes(),
        uiPreferences.appTheme.changes(),
        uiPreferences.themeDarkAmoled.changes(),
        basePreferences.extensionInstaller.changes(),
        storagePreferences.baseStorageDirectory.changes(),
    ) { themeMode, appTheme, amoled, installer, _ ->
        val effectiveInstaller = OnboardingSetupPlanner.resolvePreferredInstallerForQuickSetup(
            current = installer,
            isExplicitlySet = basePreferences.extensionInstaller.isSet(),
        )
        PreferenceSnapshot(
            installer = effectiveInstaller,
            storageConfigured = storagePreferences.baseStorageDirectory.isSet(),
            themeMode = themeMode,
            appTheme = appTheme,
            amoled = amoled,
        )
    }

    private val playbackPrefsFlow = combine(
        videoOptimizationPreferences.nexusRecovery.changes(),
        videoOptimizationPreferences.autoPlayNextEpisode.changes(),
        videoOptimizationPreferences.autoDownloadWifiOnly.changes(),
        videoOptimizationPreferences.idmTurboEnabled.changes(),
        basePreferences.rsiAnonymousSignalsEnabled.changes(),
    ) { nexusRecovery, autoPlayNext, wifiOnlyDownloads, idmTurboEnabled, rsiEnabled ->
        PlaybackToggleSnapshot(
            nexusRecovery = nexusRecovery,
            autoPlayNext = autoPlayNext,
            wifiOnlyDownloads = wifiOnlyDownloads,
            idmTurboEnabled = idmTurboEnabled,
            rsiAnonymousSignalsEnabled = rsiEnabled,
        )
    }

    private val prefsFlow = combine(appearancePrefsFlow, playbackPrefsFlow) { appearance, playback ->
        appearance.copy(
            nexusRecovery = playback.nexusRecovery,
            autoPlayNext = playback.autoPlayNext,
            wifiOnlyDownloads = playback.wifiOnlyDownloads,
            idmTurboEnabled = playback.idmTurboEnabled,
            rsiAnonymousSignalsEnabled = playback.rsiAnonymousSignalsEnabled,
        )
    }

    val state: StateFlow<OnboardingUiState> = combine(
        catalogFlow,
        transient,
        prefsFlow,
    ) { catalog, ui, prefs ->
        val items = OnboardingSetupPlanner.buildExtensionItems(
            available = catalog.available,
            loaded = catalog.loaded,
            notLoaded = catalog.notLoaded,
            installSteps = ui.installSteps,
            recentlyInstalledPkgs = ui.recentlyInstalledPkgs,
            errorsByPkg = ui.errorsByPkg,
        )
        val installedPkgs = items.filter { it.isInstalled }.mapTo(HashSet()) { it.pkgName }
        val starterRemaining = OnboardingSetupPlanner.selectStarterExtensions(
            available = catalog.available,
            installedPkgNames = installedPkgs,
        ).size
        val allRemaining = catalog.available
            .distinctBy { it.pkgName }
            .count { it.pkgName !in installedPkgs }

        val readiness = OnboardingSetupPlanner.computeReadiness(
            stores = catalog.stores,
            items = items,
            storageConfigured = prefs.storageConfigured,
            effectiveInstaller = prefs.installer,
            nexusRecoveryEnabled = prefs.nexusRecovery,
            idmTurboEnabled = prefs.idmTurboEnabled,
        )

        OnboardingUiState(
            stores = catalog.stores,
            hasOfficialCatalog = OnboardingSetupPlanner.hasOfficialCatalog(catalog.stores),
            extensions = items,
            starterRemainingCount = starterRemaining,
            allRemainingCount = allRemaining,
            isConnectingCatalog = ui.isConnectingCatalog,
            isRefreshingCatalog = ui.isRefreshingCatalog,
            catalogError = ui.catalogError,
            batchProgress = ui.batchProgress,
            effectiveInstaller = prefs.installer,
            storageConfigured = prefs.storageConfigured,
            themeMode = prefs.themeMode,
            appTheme = prefs.appTheme,
            amoled = prefs.amoled,
            nexusRecovery = prefs.nexusRecovery,
            autoPlayNext = prefs.autoPlayNext,
            wifiOnlyDownloads = prefs.wifiOnlyDownloads,
            idmTurboEnabled = prefs.idmTurboEnabled,
            rsiAnonymousSignalsEnabled = prefs.rsiAnonymousSignalsEnabled,
            readiness = readiness,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5.seconds),
            initialValue = OnboardingUiState(),
        )

    init {
        viewModelScope.launch(Dispatchers.IO) {
            if (getExtensionStores.get().isNotEmpty() && extensionManager.availableExtensionsFlow.value.isEmpty()) {
                extensionManager.findAvailableExtensions()
            }
        }
    }

    fun setInstallerMode(usePrivate: Boolean) {
        val target = if (usePrivate) {
            ExtensionInstaller.PRIVATE
        } else {
            basePreferences.extensionInstaller.defaultValue()
        }
        basePreferences.extensionInstaller.set(target)
    }

    fun setRsiAnonymousSignals(enabled: Boolean) {
        rsiSignalClient.setOptIn(enabled)
    }

    fun recordStepViewed(step: OnboardingWizardStep) {
        rsiSignalClient.record(
            type = RsiEventType.SETUP_STEP,
            props = mapOf("step" to step.name.lowercase()),
        )
    }

    fun recordSetupCompleted() {
        val current = state.value
        val elapsedSec = ((System.currentTimeMillis() - wizardStartedAtMs).coerceAtLeast(0L) / 1000L).toInt()
        rsiSignalClient.record(
            type = RsiEventType.SETUP_DONE,
            props = mapOf(
                "cnt" to current.readiness.installedSourceCount,
                "storage" to current.storageConfigured,
                "installer" to current.effectiveInstaller.name.lowercase(),
                "secs" to elapsedSec,
            ),
            flushImmediately = true,
        )
    }

    fun recordSetupQuit(step: OnboardingWizardStep) {
        val elapsedSec = ((System.currentTimeMillis() - wizardStartedAtMs).coerceAtLeast(0L) / 1000L).toInt()
        rsiSignalClient.record(
            type = RsiEventType.SETUP_QUIT,
            props = mapOf(
                "step" to step.name.lowercase(),
                "secs" to elapsedSec,
            ),
            flushImmediately = true,
        )
    }

    private fun ensureInstallerConfiguredForWizard() {
        if (!basePreferences.extensionInstaller.isSet()) {
            basePreferences.extensionInstaller.set(ExtensionInstaller.PRIVATE)
        }
    }

    fun connectOfficialCatalog(autoInstallStarterPack: Boolean = false) {
        if (transient.value.isConnectingCatalog) return
        ensureInstallerConfiguredForWizard()

        viewModelScope.launch(Dispatchers.IO) {
            transient.update { it.copy(isConnectingCatalog = true, catalogError = null) }
            try {
                val stores = getExtensionStores.get()
                if (!OnboardingSetupPlanner.hasOfficialCatalog(stores)) {
                    val result = addExtensionStore(OnboardingSetupPlanner.OFFICIAL_CATALOG_INDEX_URL)
                    if (result.isFailure) {
                        transient.update {
                            it.copy(
                                isConnectingCatalog = false,
                                catalogError = OnboardingSetupPlanner.formatFailureMessage(result.exceptionOrNull()),
                            )
                        }
                        return@launch
                    }
                }

                extensionManager.findAvailableExtensions()
                val available = withTimeoutOrNull(10_000L) {
                    extensionManager.availableExtensionsFlow.first { it.isNotEmpty() }
                } ?: extensionManager.availableExtensionsFlow.value

                if (available.isEmpty()) {
                    transient.update {
                        it.copy(
                            isConnectingCatalog = false,
                            catalogError = "Catalog connected, but no extensions loaded yet. Tap Refresh to try again.",
                        )
                    }
                    return@launch
                }

                transient.update { it.copy(isConnectingCatalog = false, catalogError = null) }

                if (autoInstallStarterPack) {
                    launchBatchInstall(starterOnly = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                transient.update {
                    it.copy(
                        isConnectingCatalog = false,
                        catalogError = OnboardingSetupPlanner.formatFailureMessage(e),
                    )
                }
            }
        }
    }

    fun connectCustomCatalog(rawUrl: String, onSuccess: () -> Unit = {}) {
        val normalized = OnboardingSetupPlanner.normalizeCatalogUrl(rawUrl)
        if (normalized == null) {
            transient.update {
                it.copy(
                    catalogError = "Enter a valid https:// extension catalog URL ending in " +
                        "index.min.json or repo.json.",
                )
            }
            return
        }

        if (transient.value.isConnectingCatalog) return
        ensureInstallerConfiguredForWizard()

        viewModelScope.launch(Dispatchers.IO) {
            transient.update { it.copy(isConnectingCatalog = true, catalogError = null) }
            val result = addExtensionStore(normalized)
            if (result.isSuccess) {
                extensionManager.findAvailableExtensions()
                transient.update { it.copy(isConnectingCatalog = false, catalogError = null) }
                withContext(Dispatchers.Main) { onSuccess() }
            } else {
                transient.update {
                    it.copy(
                        isConnectingCatalog = false,
                        catalogError = OnboardingSetupPlanner.formatFailureMessage(result.exceptionOrNull()),
                    )
                }
            }
        }
    }

    fun refreshCatalog() {
        if (transient.value.isRefreshingCatalog || transient.value.isConnectingCatalog) return
        viewModelScope.launch(Dispatchers.IO) {
            transient.update { it.copy(isRefreshingCatalog = true, catalogError = null) }
            try {
                extensionManager.findAvailableExtensions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                transient.update {
                    it.copy(catalogError = OnboardingSetupPlanner.formatFailureMessage(e))
                }
            } finally {
                transient.update { it.copy(isRefreshingCatalog = false) }
            }
        }
    }

    fun installExtension(extension: Extension.Available) {
        ensureInstallerConfiguredForWizard()
        singleInstallJobs.remove(extension.pkgName)?.cancel()
        val job = viewModelScope.launch(Dispatchers.IO) {
            if (!runSingleExtensionInstall(extension)) {
                logcat(LogPriority.WARN) {
                    "Onboarding install did not complete for ${extension.pkgName}"
                }
            }
        }
        singleInstallJobs[extension.pkgName] = job
    }

    fun cancelInstall(item: OnboardingExtensionItem) {
        singleInstallJobs.remove(item.pkgName)?.cancel()
        val ext = item.available ?: item.loaded ?: item.notLoaded ?: return
        extensionManager.cancelInstallUpdateExtension(ext)
        transient.update {
            it.copy(
                installSteps = it.installSteps - item.pkgName,
                errorsByPkg = it.errorsByPkg - item.pkgName,
            )
        }
    }

    fun installStarterPack() {
        ensureInstallerConfiguredForWizard()
        launchBatchInstall(starterOnly = true)
    }

    fun installAllAvailable() {
        ensureInstallerConfiguredForWizard()
        launchBatchInstall(starterOnly = false)
    }

    fun cancelBatchInstall() {
        batchJob?.cancel()
        batchJob = null
        val inFlight = state.value.extensions.filter { it.isInProgress }
        inFlight.forEach { item ->
            val ext = item.available ?: return@forEach
            extensionManager.cancelInstallUpdateExtension(ext)
        }
        transient.update {
            it.copy(
                batchProgress = null,
                installSteps = it.installSteps.filterValues { step -> step == InstallStep.Installed },
            )
        }
    }

    fun trustExtension(extension: Extension.NotLoaded) {
        extensionManager.trust(extension)
    }

    fun clearCatalogError() {
        transient.update { it.copy(catalogError = null) }
    }

    fun setThemeMode(mode: ThemeMode) {
        uiPreferences.themeMode.set(mode)
    }

    fun setAppTheme(theme: AppTheme) {
        uiPreferences.appTheme.set(theme)
    }

    fun setAmoled(enabled: Boolean) {
        uiPreferences.themeDarkAmoled.set(enabled)
    }

    fun setNexusRecovery(enabled: Boolean) {
        videoOptimizationPreferences.nexusRecovery.set(enabled)
    }

    fun setAutoPlayNext(enabled: Boolean) {
        videoOptimizationPreferences.autoPlayNextEpisode.set(enabled)
    }

    fun setWifiOnlyDownloads(enabled: Boolean) {
        videoOptimizationPreferences.autoDownloadWifiOnly.set(enabled)
    }

    fun setIdmTurboEnabled(enabled: Boolean) {
        videoOptimizationPreferences.idmTurboEnabled.set(enabled)
    }

    private fun launchBatchInstall(starterOnly: Boolean) {
        if (batchJob?.isActive == true) return
        batchJob = viewModelScope.launch(Dispatchers.IO) {
            val loadedPkgs = extensionManager.getLoadedExtensions().mapTo(HashSet()) { it.pkgName }
            val available = extensionManager.availableExtensionsFlow.value
            val targets = if (starterOnly) {
                OnboardingSetupPlanner.selectStarterExtensions(
                    available = available,
                    installedPkgNames = loadedPkgs,
                )
            } else {
                available
                    .distinctBy { it.pkgName }
                    .filterNot { it.pkgName in loadedPkgs }
                    .sortedBy { OnboardingSetupPlanner.cleanExtensionDisplayName(it.name).lowercase() }
            }

            if (targets.isEmpty()) return@launch

            val isPrivate = basePreferences.extensionInstaller.get() == ExtensionInstaller.PRIVATE
            val concurrency = if (isPrivate) 2 else 1
            val semaphore = Semaphore(concurrency)
            val completedCount = AtomicInteger(0)
            val failedCount = AtomicInteger(0)

            transient.update {
                it.copy(
                    batchProgress = OnboardingBatchProgress(
                        completed = 0,
                        total = targets.size,
                        failed = 0,
                        currentName = OnboardingSetupPlanner.cleanExtensionDisplayName(targets.first().name),
                    ),
                )
            }

            try {
                coroutineScope {
                    targets.map { extension ->
                        async {
                            semaphore.withPermit {
                                val cleanName = OnboardingSetupPlanner.cleanExtensionDisplayName(extension.name)
                                transient.update { state ->
                                    state.copy(
                                        batchProgress = state.batchProgress?.copy(currentName = cleanName),
                                    )
                                }
                                val succeeded = runSingleExtensionInstall(extension)
                                val done = completedCount.incrementAndGet()
                                val failed = if (succeeded) failedCount.get() else failedCount.incrementAndGet()
                                transient.update { state ->
                                    state.copy(
                                        batchProgress = state.batchProgress?.copy(
                                            completed = done,
                                            failed = failed,
                                        ),
                                    )
                                }
                            }
                        }
                    }.awaitAll()
                }
            } finally {
                transient.update { it.copy(batchProgress = null) }
            }
        }
    }

    private suspend fun runSingleExtensionInstall(extension: Extension.Available): Boolean {
        val pkgName = extension.pkgName
        val isPrivate = basePreferences.extensionInstaller.get() == ExtensionInstaller.PRIVATE
        val timeoutMs = if (isPrivate) 90_000L else 180_000L

        transient.update {
            it.copy(
                installSteps = it.installSteps + (pkgName to InstallStep.Pending),
                errorsByPkg = it.errorsByPkg - pkgName,
            )
        }

        var terminalStep: InstallStep = InstallStep.Error
        try {
            val completed = withTimeoutOrNull(timeoutMs) {
                extensionManager.installExtension(extension)
                    .transformWhile { step ->
                        emit(step)
                        !step.isCompleted()
                    }
                    .collect { step ->
                        terminalStep = step
                        transient.update { state ->
                            state.copy(
                                installSteps = state.installSteps + (pkgName to step),
                            )
                        }
                    }
                true
            }

            if (completed == null) {
                extensionManager.cancelInstallUpdateExtension(extension)
                terminalStep = InstallStep.Error
            }
        } catch (e: CancellationException) {
            extensionManager.cancelInstallUpdateExtension(extension)
            transient.update { it.copy(installSteps = it.installSteps - pkgName) }
            throw e
        } catch (_: Exception) {
            terminalStep = InstallStep.Error
        }

        return when (terminalStep) {
            InstallStep.Installed -> {
                transient.update {
                    it.copy(
                        installSteps = it.installSteps - pkgName,
                        recentlyInstalledPkgs = it.recentlyInstalledPkgs + pkgName,
                        errorsByPkg = it.errorsByPkg - pkgName,
                    )
                }
                true
            }
            InstallStep.Idle -> {
                transient.update {
                    it.copy(
                        installSteps = it.installSteps - pkgName,
                        errorsByPkg = it.errorsByPkg - pkgName,
                    )
                }
                false
            }
            else -> {
                transient.update {
                    it.copy(
                        installSteps = it.installSteps + (pkgName to InstallStep.Error),
                        errorsByPkg = it.errorsByPkg + (pkgName to "Install failed. Tap Retry."),
                    )
                }
                false
            }
        }
    }

    override fun onCleared() {
        batchJob?.cancel()
        singleInstallJobs.values.forEach { it.cancel() }
        singleInstallJobs.clear()
    }
}

private data class PlaybackToggleSnapshot(
    val nexusRecovery: Boolean,
    val autoPlayNext: Boolean,
    val wifiOnlyDownloads: Boolean,
    val idmTurboEnabled: Boolean,
    val rsiAnonymousSignalsEnabled: Boolean,
)
