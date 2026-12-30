package eu.kanade.tachiyomi.source

import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.source.donghua.BuiltInDonghuaSources
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import mihon.domain.extension.model.ContentWarning
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.repository.StubSourceRepository
import tachiyomi.source.local.LocalSource

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidSourceManagerTest {

    @Test
    fun `skips per-source db reads when subscribeAll already has matching stubs`() = runTest(StandardTestDispatcher()) {
        val extSource = mockk<Source> {
            every { id } returns 101L
            every { lang } returns "en"
            every { name } returns "Ext Source"
        }
        val expectedStub = StubSource(id = 101L, lang = "en", name = "Ext Source")
        val loadedFlow = MutableStateFlow(
            listOf(
                Extension.Loaded(
                    name = "Ext",
                    pkgName = "pkg.ext",
                    versionName = "1.0",
                    versionCode = 1L,
                    libVersion = 1.4,
                    lang = "en",
                    contentWarning = ContentWarning.SAFE,
                    isShared = true,
                    signatures = listOf("sig"),
                    pkgFactory = null,
                    sources = listOf(extSource),
                ),
            ),
        )
        val extensionManager = mockk<ExtensionManager> {
            every { loadedExtensionsFlow } returns loadedFlow
        }
        val repo = mockk<StubSourceRepository>(relaxed = true) {
            every { subscribeAll() } returns MutableStateFlow(listOf(expectedStub))
            coEvery { getStubSource(any()) } returns expectedStub
        }
        val builtIns = mockk<BuiltInDonghuaSources> {
            every { getAll() } returns emptyList()
        }
        val scope = TestScope(testScheduler)
        val manager = AndroidSourceManager(
            scope = scope,
            extensionManager = extensionManager,
            sourceRepository = repo,
            localSource = mockk<LocalSource>(relaxed = true),
            builtInDonghuaSources = builtIns,
            downloadManager = lazy { mockk<DownloadManager>(relaxed = true) },
        )

        advanceUntilIdle()
        assertEquals(listOf(expectedStub), manager.getStubSources())
        coVerify(exactly = 0) { repo.getStubSource(101L) }
    }
}
