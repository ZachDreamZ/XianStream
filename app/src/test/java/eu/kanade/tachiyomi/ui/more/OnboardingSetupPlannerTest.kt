package eu.kanade.tachiyomi.ui.more

import eu.kanade.domain.base.BasePreferences.ExtensionInstaller
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import mihon.domain.extension.model.ContentWarning
import mihon.domain.extension.model.ExtensionStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OnboardingSetupPlannerTest {

    private val officialStore = ExtensionStore(
        indexUrl = OnboardingSetupPlanner.OFFICIAL_CATALOG_REPO_URL,
        name = "XianStream Video Extensions",
        badgeLabel = "XianStream",
        signingKey = OnboardingSetupPlanner.OFFICIAL_CATALOG_SIGNING_KEY,
        contact = ExtensionStore.Contact(
            website = "https://github.com/ZachDreamZ/xianstream-extensions",
            discord = null,
        ),
        isLegacy = true,
        extensionListUrl = OnboardingSetupPlanner.OFFICIAL_CATALOG_INDEX_URL,
        iconUrl = null,
    )

    private val customStore = ExtensionStore(
        indexUrl = "https://example.com/custom/repo.json",
        name = "Custom Catalog",
        badgeLabel = "Custom",
        signingKey = "abcdef0123456789",
        contact = ExtensionStore.Contact(website = "https://example.com", discord = null),
        isLegacy = true,
        extensionListUrl = null,
        iconUrl = null,
    )

    private fun availableExt(pkg: String, name: String): Extension.Available {
        return Extension.Available(
            name = name,
            pkgName = pkg,
            versionName = "2.0.15",
            versionCode = 15L,
            libVersion = 2.0,
            lang = "en",
            contentWarning = ContentWarning.SAFE,
            sources = listOf(
                Extension.Available.Source(
                    id = pkg.hashCode().toLong(),
                    lang = "en",
                    name = OnboardingSetupPlanner.cleanExtensionDisplayName(name),
                    baseUrl = "https://example.com",
                ),
            ),
            apkUrl = "https://example.com/$pkg.apk",
            iconUrl = "https://example.com/$pkg.png",
            store = officialStore,
        )
    }

    private fun loadedExt(pkg: String, name: String): Extension.Loaded {
        return Extension.Loaded(
            name = name,
            pkgName = pkg,
            versionName = "2.0.15",
            versionCode = 15L,
            libVersion = 2.0,
            lang = "en",
            contentWarning = ContentWarning.SAFE,
            isShared = false,
            signatures = listOf(officialStore.signingKey),
            pkgFactory = null,
            sources = emptyList(),
            store = officialStore,
        )
    }

    @Test
    fun `normalizes valid catalog URLs and rejects invalid schemes or bare domains`() {
        assertEquals(
            OnboardingSetupPlanner.OFFICIAL_CATALOG_INDEX_URL,
            OnboardingSetupPlanner.normalizeCatalogUrl("  https://github.com/ZachDreamZ/xianstream-extensions/  "),
        )
        assertEquals(
            "https://example.com/extensions/index.min.json",
            OnboardingSetupPlanner.normalizeCatalogUrl("  https://example.com/extensions/index.min.json "),
        )
        assertNull(OnboardingSetupPlanner.normalizeCatalogUrl(""))
        assertNull(OnboardingSetupPlanner.normalizeCatalogUrl("   "))
        assertNull(OnboardingSetupPlanner.normalizeCatalogUrl("https://example.com"))
        assertNull(OnboardingSetupPlanner.normalizeCatalogUrl("https://example.com/"))
        assertNull(OnboardingSetupPlanner.normalizeCatalogUrl("file:///sdcard/index.min.json"))
        assertNull(OnboardingSetupPlanner.normalizeCatalogUrl("javascript:alert(1)"))
    }

    @Test
    fun `detects official catalog by signing key or repository URL`() {
        assertTrue(OnboardingSetupPlanner.hasOfficialCatalog(listOf(officialStore)))
        assertTrue(
            OnboardingSetupPlanner.hasOfficialCatalog(
                listOf(customStore.copy(signingKey = OnboardingSetupPlanner.OFFICIAL_CATALOG_SIGNING_KEY)),
            ),
        )
        assertTrue(
            OnboardingSetupPlanner.hasOfficialCatalog(
                listOf(customStore.copy(indexUrl = OnboardingSetupPlanner.OFFICIAL_CATALOG_INDEX_URL)),
            ),
        )
        assertFalse(OnboardingSetupPlanner.hasOfficialCatalog(listOf(customStore)))
        assertFalse(OnboardingSetupPlanner.hasOfficialCatalog(emptyList()))
    }

    @Test
    fun `cleans redundant XianStream prefix from extension display names`() {
        assertEquals("DonghuaStream", OnboardingSetupPlanner.cleanExtensionDisplayName("XianStream: DonghuaStream"))
        assertEquals("AnimeKhor", OnboardingSetupPlanner.cleanExtensionDisplayName("Xianstream:  AnimeKhor "))
        assertEquals("Narul Donghua", OnboardingSetupPlanner.cleanExtensionDisplayName("Narul Donghua"))
    }

    @Test
    fun `selects starter pack in priority order and skips already installed packages`() {
        val catalog = listOf(
            availableExt("app.xianstream.extension.all.anime4i", "XianStream: Anime4i"),
            availableExt("app.xianstream.extension.all.donghuafans", "XianStream: DonghuaFans"),
            availableExt("app.xianstream.extension.all.misterdonghua", "XianStream: Mister Donghua"),
            availableExt("app.xianstream.extension.all.mydonghua", "XianStream: MyDonghua"),
            availableExt("app.xianstream.extension.all.donghuastream", "XianStream: DonghuaStream"),
            availableExt("app.xianstream.extension.all.animekhor", "XianStream: AnimeKhor"),
            availableExt("app.xianstream.extension.all.luciferdonghua", "XianStream: Lucifer Donghua"),
        )

        val picked = OnboardingSetupPlanner.selectStarterExtensions(
            available = catalog,
            installedPkgNames = setOf("app.xianstream.extension.all.donghuastream"),
            maxCount = 5,
        )

        assertEquals(
            listOf(
                "app.xianstream.extension.all.misterdonghua",
                "app.xianstream.extension.all.mydonghua",
                "app.xianstream.extension.all.animekhor",
                "app.xianstream.extension.all.donghuafans",
                "app.xianstream.extension.all.anime4i",
            ),
            picked.map { it.pkgName },
        )
    }

    @Test
    fun `builds sorted extension items preserving recently installed state without flicker`() {
        val mister = availableExt("app.xianstream.extension.all.misterdonghua", "XianStream: Mister Donghua")
        val anime4i = availableExt("app.xianstream.extension.all.anime4i", "XianStream: Anime4i")
        val stream = availableExt("app.xianstream.extension.all.donghuastream", "XianStream: DonghuaStream")

        val items = OnboardingSetupPlanner.buildExtensionItems(
            available = listOf(anime4i, stream, mister),
            loaded = listOf(loadedExt(mister.pkgName, mister.name)),
            notLoaded = emptyList(),
            installSteps = mapOf(anime4i.pkgName to InstallStep.Error),
            recentlyInstalledPkgs = setOf(stream.pkgName),
            errorsByPkg = mapOf(anime4i.pkgName to "Install failed. Tap Retry."),
        )

        assertEquals(listOf("Mister Donghua", "DonghuaStream", "Anime4i"), items.map { it.displayName })
        assertTrue(items[0].isInstalled)
        assertTrue(items[0].isRecommended)
        assertTrue(items[1].isInstalled)
        assertFalse(items[2].isInstalled)
        assertEquals("Install failed. Tap Retry.", items[2].errorMessage)
    }

    @Test
    fun `defaults to PRIVATE installer on fresh install while respecting explicit user selection`() {
        assertEquals(
            ExtensionInstaller.PRIVATE,
            OnboardingSetupPlanner.resolvePreferredInstallerForQuickSetup(
                current = ExtensionInstaller.PACKAGEINSTALLER,
                isExplicitlySet = false,
            ),
        )
        assertEquals(
            ExtensionInstaller.SHIZUKU,
            OnboardingSetupPlanner.resolvePreferredInstallerForQuickSetup(
                current = ExtensionInstaller.SHIZUKU,
                isExplicitlySet = true,
            ),
        )
        assertEquals(
            ExtensionInstaller.LEGACY,
            OnboardingSetupPlanner.resolvePreferredInstallerForQuickSetup(
                current = ExtensionInstaller.LEGACY,
                isExplicitlySet = true,
            ),
        )
    }

    @Test
    fun `computes readiness summary accurately for private vs system installers`() {
        val mister = availableExt("app.xianstream.extension.all.misterdonghua", "XianStream: Mister Donghua")
        val items = OnboardingSetupPlanner.buildExtensionItems(
            available = listOf(mister),
            loaded = listOf(loadedExt(mister.pkgName, mister.name)),
            notLoaded = emptyList(),
            installSteps = emptyMap(),
            recentlyInstalledPkgs = emptySet(),
            errorsByPkg = emptyMap(),
        )

        val privateReadiness = OnboardingSetupPlanner.computeReadiness(
            stores = listOf(officialStore),
            items = items,
            storageConfigured = false,
            effectiveInstaller = ExtensionInstaller.PRIVATE,
            nexusRecoveryEnabled = true,
            idmTurboEnabled = true,
        )
        assertTrue(privateReadiness.readyToWatch)
        assertTrue(privateReadiness.usingPrivateInstaller)
        assertFalse(privateReadiness.requiresSystemInstallPermission)
        assertEquals(1, privateReadiness.installedSourceCount)

        val systemReadiness = OnboardingSetupPlanner.computeReadiness(
            stores = emptyList(),
            items = emptyList(),
            storageConfigured = true,
            effectiveInstaller = ExtensionInstaller.PACKAGEINSTALLER,
            nexusRecoveryEnabled = false,
            idmTurboEnabled = false,
        )
        assertFalse(systemReadiness.readyToWatch)
        assertFalse(systemReadiness.usingPrivateInstaller)
        assertTrue(systemReadiness.requiresSystemInstallPermission)
        assertTrue(systemReadiness.storageConfigured)
    }

    @Test
    fun `formats network errors into readable messages`() {
        assertTrue(
            OnboardingSetupPlanner.formatFailureMessage(
                RuntimeException("Unable to resolve host raw.githubusercontent.com"),
            )
                .contains("No internet connection", ignoreCase = true),
        )
        assertTrue(
            OnboardingSetupPlanner.formatFailureMessage(RuntimeException("HTTP 404 Not Found"))
                .contains("404"),
        )
        assertTrue(
            OnboardingSetupPlanner.formatFailureMessage(null).isNotBlank(),
        )
    }
}
