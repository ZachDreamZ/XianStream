package eu.kanade.tachiyomi.ui.more

import androidx.compose.runtime.Immutable
import eu.kanade.domain.base.BasePreferences.ExtensionInstaller
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import mihon.domain.extension.model.ExtensionStore
import java.net.URI

enum class OnboardingWizardStep(
    val index: Int,
) {
    WELCOME(0),
    SOURCES(1),
    STORAGE(2),
    EXPERIENCE(3),
    READY(4),
    ;

    companion object {
        fun fromIndex(index: Int): OnboardingWizardStep {
            return entries.getOrElse(index.coerceIn(0, entries.lastIndex)) { WELCOME }
        }
    }
}

@Immutable
data class OnboardingExtensionItem(
    val pkgName: String,
    val displayName: String,
    val versionName: String,
    val iconUrl: String?,
    val available: Extension.Available?,
    val loaded: Extension.Loaded?,
    val notLoaded: Extension.NotLoaded?,
    val isRecommended: Boolean,
    val installStep: InstallStep,
    val errorMessage: String?,
) {
    val isInstalled: Boolean
        get() = loaded != null || installStep == InstallStep.Installed

    val isInProgress: Boolean
        get() = installStep == InstallStep.Pending ||
            installStep == InstallStep.Downloading ||
            installStep == InstallStep.Installing

    val needsTrust: Boolean
        get() = notLoaded?.reason is Extension.NotLoaded.Reason.Untrusted
}

@Immutable
data class OnboardingBatchProgress(
    val completed: Int,
    val total: Int,
    val failed: Int,
    val currentName: String?,
) {
    val fraction: Float
        get() = if (total > 0) (completed.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
}

@Immutable
data class OnboardingSetupReadiness(
    val catalogConnected: Boolean,
    val installedSourceCount: Int,
    val availableSourceCount: Int,
    val storageConfigured: Boolean,
    val usingPrivateInstaller: Boolean,
    val requiresSystemInstallPermission: Boolean,
    val nexusRecoveryEnabled: Boolean,
    val idmTurboEnabled: Boolean,
) {
    val readyToWatch: Boolean
        get() = installedSourceCount > 0
}

object OnboardingSetupPlanner {

    const val OFFICIAL_CATALOG_INDEX_URL =
        "https://raw.githubusercontent.com/ZachDreamZ/xianstream-extensions/main/index.min.json"
    const val OFFICIAL_CATALOG_REPO_URL =
        "https://raw.githubusercontent.com/ZachDreamZ/xianstream-extensions/main/repo.json"
    const val OFFICIAL_CATALOG_SIGNING_KEY =
        "2816e62fcb030110289a4b6e8d4f9803134d8f9337a58c75fdb0dd5013fa4d26"
    private const val OFFICIAL_CATALOG_HOST_PATH = "raw.githubusercontent.com/ZachDreamZ/xianstream-extensions"
    private const val OFFICIAL_GITHUB_REPO_URL = "https://github.com/ZachDreamZ/xianstream-extensions"

    /**
     * Ordered priority starter pack covering independent donghua hosts and mirrors
     * so Nexus automatic recovery works immediately after first-run setup.
     */
    val STARTER_PACK_PACKAGES: List<String> = listOf(
        "app.xianstream.extension.all.misterdonghua",
        "app.xianstream.extension.all.donghuastream",
        "app.xianstream.extension.all.mydonghua",
        "app.xianstream.extension.all.animekhor",
        "app.xianstream.extension.all.donghuafans",
    )

    private val starterPriorityByPkg: Map<String, Int> =
        STARTER_PACK_PACKAGES.withIndex().associate { (index, pkg) -> pkg to index }

    fun normalizeCatalogUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        val expanded = if (
            trimmed.equals(OFFICIAL_GITHUB_REPO_URL, ignoreCase = true) ||
            trimmed.equals("$OFFICIAL_GITHUB_REPO_URL/", ignoreCase = true)
        ) {
            OFFICIAL_CATALOG_INDEX_URL
        } else {
            trimmed
        }

        val parsed = runCatching { URI(expanded) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        if (parsed.host.isNullOrBlank()) return null

        val path = parsed.path.orEmpty()
        if (path.isBlank() || path == "/") return null

        return expanded
    }

    fun isOfficialCatalogStore(store: ExtensionStore): Boolean {
        return store.signingKey.equals(OFFICIAL_CATALOG_SIGNING_KEY, ignoreCase = true) ||
            store.indexUrl.contains(OFFICIAL_CATALOG_HOST_PATH, ignoreCase = true) ||
            store.indexUrl.equals(OFFICIAL_CATALOG_REPO_URL, ignoreCase = true) ||
            store.indexUrl.equals(OFFICIAL_CATALOG_INDEX_URL, ignoreCase = true)
    }

    fun hasOfficialCatalog(stores: List<ExtensionStore>): Boolean {
        return stores.any(::isOfficialCatalogStore)
    }

    fun cleanExtensionDisplayName(rawName: String): String {
        val stripped = rawName
            .removePrefix("XianStream:")
            .removePrefix("Xianstream:")
            .trim()
        return stripped.ifEmpty { rawName.trim() }
    }

    fun isRecommendedPackage(pkgName: String): Boolean {
        return pkgName in starterPriorityByPkg
    }

    fun selectStarterExtensions(
        available: List<Extension.Available>,
        installedPkgNames: Set<String>,
        maxCount: Int = STARTER_PACK_PACKAGES.size,
    ): List<Extension.Available> {
        if (available.isEmpty() || maxCount <= 0) return emptyList()

        val candidates = available
            .distinctBy { it.pkgName }
            .filterNot { it.pkgName in installedPkgNames }
        if (candidates.isEmpty()) return emptyList()

        val prioritized = candidates
            .filter { it.pkgName in starterPriorityByPkg }
            .sortedBy { starterPriorityByPkg[it.pkgName] ?: Int.MAX_VALUE }

        if (prioritized.size >= maxCount) {
            return prioritized.take(maxCount)
        }

        val prioritizedPkgs = prioritized.mapTo(HashSet()) { it.pkgName }
        val extras = candidates
            .filterNot { it.pkgName in prioritizedPkgs }
            .sortedBy { cleanExtensionDisplayName(it.name).lowercase() }

        return (prioritized + extras).take(maxCount)
    }

    fun buildExtensionItems(
        available: List<Extension.Available>,
        loaded: List<Extension.Loaded>,
        notLoaded: List<Extension.NotLoaded>,
        installSteps: Map<String, InstallStep>,
        recentlyInstalledPkgs: Set<String>,
        errorsByPkg: Map<String, String>,
    ): List<OnboardingExtensionItem> {
        val loadedByPkg = loaded.associateBy { it.pkgName }
        val notLoadedByPkg = notLoaded.associateBy { it.pkgName }
        val availableByPkg = available.associateBy { it.pkgName }
        val allPkgs = LinkedHashSet<String>().apply {
            addAll(availableByPkg.keys)
            addAll(loadedByPkg.keys)
            addAll(notLoadedByPkg.keys)
        }

        return allPkgs.map { pkgName ->
            val avail = availableByPkg[pkgName]
            val load = loadedByPkg[pkgName]
            val notLoad = notLoadedByPkg[pkgName]
            val rawName = avail?.name ?: load?.name ?: notLoad?.name ?: pkgName
            val rawStep = installSteps[pkgName] ?: InstallStep.Idle
            val effectiveStep = when {
                load != null -> InstallStep.Installed
                pkgName in recentlyInstalledPkgs && rawStep == InstallStep.Idle -> InstallStep.Installed
                else -> rawStep
            }

            OnboardingExtensionItem(
                pkgName = pkgName,
                displayName = cleanExtensionDisplayName(rawName),
                versionName = avail?.versionName ?: load?.versionName ?: notLoad?.versionName.orEmpty(),
                iconUrl = avail?.iconUrl,
                available = avail,
                loaded = load,
                notLoaded = notLoad,
                isRecommended = isRecommendedPackage(pkgName),
                installStep = effectiveStep,
                errorMessage = if (effectiveStep == InstallStep.Error) errorsByPkg[pkgName] else null,
            )
        }.sortedWith(
            compareBy<OnboardingExtensionItem> { starterPriorityByPkg[it.pkgName] ?: Int.MAX_VALUE }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.displayName },
        )
    }

    /**
     * On first run, prefer XianStream's built-in signature-verified PRIVATE installer
     * so users never hit system unknown-app prompts or per-APK install dialogs.
     * Existing users who explicitly chose another installer keep their choice.
     */
    fun resolvePreferredInstallerForQuickSetup(
        current: ExtensionInstaller,
        isExplicitlySet: Boolean,
    ): ExtensionInstaller {
        return if (isExplicitlySet) current else ExtensionInstaller.PRIVATE
    }

    fun computeReadiness(
        stores: List<ExtensionStore>,
        items: List<OnboardingExtensionItem>,
        storageConfigured: Boolean,
        effectiveInstaller: ExtensionInstaller,
        nexusRecoveryEnabled: Boolean,
        idmTurboEnabled: Boolean,
    ): OnboardingSetupReadiness {
        return OnboardingSetupReadiness(
            catalogConnected = stores.isNotEmpty(),
            installedSourceCount = items.count { it.isInstalled },
            availableSourceCount = items.size,
            storageConfigured = storageConfigured,
            usingPrivateInstaller = effectiveInstaller == ExtensionInstaller.PRIVATE,
            requiresSystemInstallPermission = effectiveInstaller.requiresSystemPermission,
            nexusRecoveryEnabled = nexusRecoveryEnabled,
            idmTurboEnabled = idmTurboEnabled,
        )
    }

    fun formatFailureMessage(throwable: Throwable?): String {
        val raw = throwable?.message?.trim().orEmpty()
        return when {
            raw.contains("Unable to resolve host", ignoreCase = true) ||
                raw.contains("UnknownHostException", ignoreCase = true) ->
                "No internet connection. Check your network and try again."
            raw.contains("timeout", ignoreCase = true) ||
                raw.contains("timed out", ignoreCase = true) ->
                "Connection timed out while contacting the catalog. Tap Retry."
            raw.contains("404", ignoreCase = true) ->
                "Catalog URL was not found (HTTP 404). Verify the link and try again."
            raw.contains("not valid", ignoreCase = true) ->
                "Invalid extension catalog format. Use a valid index.min.json or repo.json URL."
            raw.isNotEmpty() -> raw
            else -> "Could not connect to the catalog. Check your internet connection and retry."
        }
    }
}
