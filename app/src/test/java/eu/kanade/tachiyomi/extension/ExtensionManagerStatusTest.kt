package eu.kanade.tachiyomi.extension

import eu.kanade.tachiyomi.extension.model.Extension
import mihon.domain.extension.model.ContentWarning
import mihon.domain.extension.model.ExtensionStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Locale
import kotlin.system.measureNanoTime

class ExtensionManagerStatusTest {

    @Test
    fun `grouped lookup matches unindexed scan for updates obsolete status and store priority`() {
        val storeA = ExtensionStore(
            indexUrl = "https://a.example/index.min.json",
            name = "Store A",
            badgeLabel = "A",
            signingKey = "sig1",
            contact = ExtensionStore.Contact(website = "https://a.example", discord = null),
            isLegacy = false,
            extensionListUrl = null,
            iconUrl = null,
        )
        val storeB = ExtensionStore(
            indexUrl = "https://b.example/index.min.json",
            name = "Store B",
            badgeLabel = "B",
            signingKey = "sig1",
            contact = ExtensionStore.Contact(website = "https://b.example", discord = null),
            isLegacy = false,
            extensionListUrl = null,
            iconUrl = null,
        )
        val stores = listOf(storeA, storeB)
        val available = listOf(
            availableExt("ext.update", 5L, 1.4, storeB),
            availableExt("ext.current", 2L, 1.4, storeA),
            availableExt("ext.lib", 2L, 1.5, storeB),
        )
        val installed = listOf(
            loadedExt("ext.update", 4L, 1.4, listOf("sig1")),
            loadedExt("ext.current", 2L, 1.4, listOf("sig1")),
            loadedExt("ext.lib", 2L, 1.4, listOf("sig1")),
            loadedExt("ext.obsolete", 1L, 1.4, listOf("sig1")),
        )

        val byPkg = available.groupBy { it.pkgName }
        for (ext in installed) {
            val pkgListings = byPkg[ext.pkgName].orEmpty()
            val fastListing = ext.findListing(pkgListings)
            val oldListing = ext.findListing(available)
            assertEquals(oldListing, fastListing)
            assertEquals(ext.findUpdate(available) != null, ext.hasUpdateFrom(fastListing))
            assertEquals(storeB, pickExtensionStore(installed[0], byPkg["ext.update"].orEmpty(), stores))
            assertEquals(storeA, pickExtensionStore(installed[1], byPkg["ext.current"].orEmpty(), stores))
            assertEquals(storeA, pickExtensionStore(installed[3], byPkg["ext.obsolete"].orEmpty(), stores))
        }
        assertTrue(installed[0].hasUpdateFrom(byPkg["ext.update"]?.let(installed[0]::findListing)))
        assertFalse(installed[1].hasUpdateFrom(byPkg["ext.current"]?.let(installed[1]::findListing)))
        assertTrue(installed[2].hasUpdateFrom(byPkg["ext.lib"]?.let(installed[2]::findListing)))
        assertFalse(installed[3].hasUpdateFrom(byPkg["ext.obsolete"]?.let(installed[3]::findListing)))
    }

    @Test
    fun `grouped lookup scales linearly across 50 installed and 2000 available extensions`() {
        val store = ExtensionStore(
            indexUrl = "https://s.example/index.min.json",
            name = "Store",
            badgeLabel = "S",
            signingKey = "sig1",
            contact = ExtensionStore.Contact(website = "https://s.example", discord = null),
            isLegacy = false,
            extensionListUrl = null,
            iconUrl = null,
        )
        val stores = listOf(store)
        val available = (0 until 2_000).map { i -> availableExt("ext.$i", 2L, 1.4, store) }
        val installed = (0 until 50).map { i -> loadedExt("ext.${i * 30}", 1L, 1.4, listOf("sig1")) }

        // Warm up
        available.groupBy { it.pkgName }

        val oldNs = measureNanoTime {
            repeat(20) {
                for (ext in installed) {
                    ext.findListing(available)
                    ext.findUpdate(available)
                    val listedBy = available.filter { it.pkgName == ext.pkgName }.mapTo(HashSet()) { it.store.indexUrl }
                    stores.firstOrNull { it.indexUrl in listedBy }
                }
            }
        }
        val newNs = measureNanoTime {
            repeat(20) {
                val byPkg = available.groupBy { it.pkgName }
                for (ext in installed) {
                    val pkgListings = byPkg[ext.pkgName].orEmpty()
                    val listing = ext.findListing(pkgListings)
                    ext.hasUpdateFrom(listing)
                    pickExtensionStore(ext, pkgListings, stores)
                }
            }
        }
        println(
            "EXT_STATUS_BENCH old_ms=${String.format(Locale.US, "%.2f", oldNs / 1_000_000.0)} " +
                "new_ms=${String.format(Locale.US, "%.2f", newNs / 1_000_000.0)}",
        )
        assertTrue(newNs < oldNs)
    }

    private fun availableExt(pkg: String, versionCode: Long, libVersion: Double, store: ExtensionStore) =
        Extension.Available(
            name = pkg,
            pkgName = pkg,
            versionName = "1.0",
            versionCode = versionCode,
            libVersion = libVersion,
            lang = "en",
            contentWarning = ContentWarning.SAFE,
            sources = emptyList(),
            apkUrl = "https://example.invalid/$pkg.apk",
            iconUrl = "https://example.invalid/$pkg.png",
            store = store,
        )

    private fun loadedExt(pkg: String, versionCode: Long, libVersion: Double, sigs: List<String>) =
        Extension.Loaded(
            name = pkg,
            pkgName = pkg,
            versionName = "1.0",
            versionCode = versionCode,
            libVersion = libVersion,
            lang = "en",
            contentWarning = ContentWarning.SAFE,
            isShared = true,
            signatures = sigs,
            pkgFactory = null,
            sources = emptyList(),
        )
}
