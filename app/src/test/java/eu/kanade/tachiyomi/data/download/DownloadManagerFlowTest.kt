package eu.kanade.tachiyomi.data.download

import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.online.HttpSource
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.util.concurrent.atomic.AtomicInteger

class DownloadManagerFlowTest {

    @Test
    fun `statusFlow emits downloading downloads on collection start`() = runTest {
        val source = source()
        val downloading = download(1, source).apply { status = Download.State.DOWNLOADING }
        val queued = download(2, source).apply { status = Download.State.QUEUE }
        val alsoDownloading = download(3, source).apply { status = Download.State.DOWNLOADING }
        val downloaded = download(4, source).apply { status = Download.State.DOWNLOADED }
        val queue = MutableStateFlow(listOf(downloading, queued, alsoDownloading, downloaded))

        val emissions = collectInto(downloadManager(queue).statusFlow())
        runCurrent()

        emissions shouldBe listOf(downloading, alsoDownloading)
    }

    @Test
    fun `statusFlow emits subsequent changes for existing and newly queued downloads`() = runTest {
        val source = source()
        val first = download(1, source).apply { status = Download.State.QUEUE }
        val second = download(2, source).apply { status = Download.State.QUEUE }
        val queue = MutableStateFlow(listOf(first))

        val emissions = collectInto(downloadManager(queue).statusFlow())
        runCurrent()
        emissions shouldBe emptyList()

        first.status = Download.State.DOWNLOADING
        runCurrent()
        first.status = Download.State.DOWNLOADED
        runCurrent()
        emissions shouldBe listOf(first, first)

        queue.value = listOf(first, second)
        runCurrent()
        emissions shouldBe listOf(first, first)

        second.status = Download.State.DOWNLOADING
        runCurrent()
        first.status = Download.State.ERROR
        runCurrent()
        emissions shouldBe listOf(first, first, second, first)
    }

    @Test
    fun `queue edits do not resubscribe or emit existing downloads`() = runTest {
        val downloads = List(4) { fakeDownload(it.toLong()) }
        val added = fakeDownload(4)
        val queue = MutableStateFlow(downloads.map { it.download })
        val manager = downloadManager(queue)

        val emissions = collectInto(manager.statusFlow())
        runCurrent()
        downloads.forEach { it.statuses.subscriptions.get() shouldBe 1 }

        queue.value = queue.value.drop(1) + queue.value.first()
        runCurrent()
        queue.value = queue.value.reversed()
        runCurrent()

        downloads.forEach {
            it.statuses.subscriptions.get() shouldBe 1
            it.statuses.active.get() shouldBe 1
        }
        emissions shouldBe emptyList()

        queue.value = queue.value + added.download
        runCurrent()
        added.statuses.subscriptions.get() shouldBe 1
        added.statuses.active.get() shouldBe 1
        downloads.forEach { it.statuses.subscriptions.get() shouldBe 1 }

        downloads.first().state.value = Download.State.DOWNLOADING
        runCurrent()
        emissions shouldBe listOf(downloads.first().download)
    }

    @Test
    fun `removed downloads are unsubscribed and no longer emitted`() = runTest {
        val removed = fakeDownload(1)
        val kept = fakeDownload(2)
        val queue = MutableStateFlow(listOf(removed.download, kept.download))
        val manager = downloadManager(queue)

        val emissions = collectInto(manager.statusFlow())
        runCurrent()
        removed.statuses.active.get() shouldBe 1
        kept.statuses.active.get() shouldBe 1

        queue.value = listOf(kept.download)
        runCurrent()
        removed.statuses.active.get() shouldBe 0
        kept.statuses.active.get() shouldBe 1
        kept.statuses.subscriptions.get() shouldBe 1

        removed.state.value = Download.State.DOWNLOADING
        runCurrent()
        kept.state.value = Download.State.DOWNLOADING
        runCurrent()
        emissions shouldBe listOf(kept.download)
    }

    @Test
    fun `replacing a download with an equal instance subscribes to the new instance`() = runTest {
        val source = source()
        val original = download(1, source).apply { status = Download.State.QUEUE }
        val replacement = original.copy()
        val other = download(2, source).apply { status = Download.State.QUEUE }
        val queue = MutableStateFlow(listOf(original))

        val emissions = collectInto(downloadManager(queue).statusFlow())
        runCurrent()

        queue.value = listOf(replacement, other)
        runCurrent()

        original.status = Download.State.DOWNLOADING
        runCurrent()
        emissions shouldBe emptyList()

        replacement.status = Download.State.DOWNLOADING
        runCurrent()
        emissions shouldBe listOf(replacement)
    }

    @Test
    fun `progressFlow emits downloading snapshot and subsequent progress updates`() = runTest {
        val downloading = fakeDownload(1, Download.State.DOWNLOADING)
        val queued = fakeDownload(2)
        val added = fakeDownload(3)
        val queue = MutableStateFlow(listOf(downloading.download, queued.download))
        val manager = downloadManager(queue)

        val emissions = collectInto(manager.progressFlow())
        runCurrent()
        emissions shouldBe listOf(downloading.download)
        downloading.progresses.subscriptions.get() shouldBe 1
        queued.progresses.subscriptions.get() shouldBe 1
        emissions.clear()

        queue.value = queue.value.reversed()
        runCurrent()
        emissions shouldBe emptyList()
        downloading.progresses.subscriptions.get() shouldBe 1
        queued.progresses.subscriptions.get() shouldBe 1

        downloading.progress.value = 40
        runCurrent()
        queue.value = queue.value + added.download
        runCurrent()
        queued.progress.value = 20
        runCurrent()
        added.progress.value = 10
        runCurrent()

        emissions shouldBe listOf(downloading.download, queued.download, added.download)
        added.progresses.subscriptions.get() shouldBe 1
        added.progresses.active.get() shouldBe 1
        queued.progresses.subscriptions.get() shouldBe 1
    }

    @Test
    fun `removed downloads are unsubscribed from progressFlow`() = runTest {
        val removed = fakeDownload(1)
        val kept = fakeDownload(2)
        val queue = MutableStateFlow(listOf(removed.download, kept.download))
        val manager = downloadManager(queue)

        val emissions = collectInto(manager.progressFlow())
        runCurrent()

        queue.value = listOf(kept.download)
        runCurrent()
        removed.progresses.active.get() shouldBe 0
        kept.progresses.active.get() shouldBe 1

        removed.progress.value = 50
        runCurrent()
        kept.progress.value = 30
        runCurrent()
        emissions shouldBe listOf(kept.download)
    }

    @Test
    fun `cancelling collection cleans up status and progress collectors`() = runTest {
        val downloads = List(3) { fakeDownload(it.toLong()) }
        val queue = MutableStateFlow(downloads.map { it.download })
        val manager = downloadManager(queue)

        val statusJob = collectJob(manager.statusFlow())
        val progressJob = collectJob(manager.progressFlow())
        runCurrent()
        downloads.forEach {
            it.statuses.active.get() shouldBe 1
            it.progresses.active.get() shouldBe 1
        }

        statusJob.cancelAndJoin()
        progressJob.cancelAndJoin()
        runCurrent()

        downloads.forEach {
            it.statuses.active.get() shouldBe 0
            it.progresses.active.get() shouldBe 0
        }
    }

    private fun TestScope.collectInto(flow: Flow<Download>): MutableList<Download> {
        val emissions = mutableListOf<Download>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            flow.collect { emissions += it }
        }
        return emissions
    }

    private fun TestScope.collectJob(flow: Flow<Download>): Job =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            flow.collect {}
        }

    private fun source(): HttpSource = mockk(relaxed = true)

    private fun download(id: Long, source: HttpSource): Download = Download(
        source = source,
        manga = Manga.create().copy(id = id),
        chapter = Chapter.create().copy(id = id, mangaId = id, url = "/chapter/$id", name = "Chapter $id"),
    )

    private fun downloadManager(queue: MutableStateFlow<List<Download>>): DownloadManager {
        val downloader = mockk<Downloader>(relaxed = true)
        every { downloader.queueState } returns queue
        return DownloadManager(
            context = mockk(relaxed = true),
            provider = mockk(relaxed = true),
            cache = mockk(relaxed = true),
            getCategories = mockk(relaxed = true),
            getManga = mockk(relaxed = true),
            getChapter = mockk(relaxed = true),
            sourceManager = mockk(relaxed = true),
            downloadPreferences = mockk(relaxed = true),
            downloader = downloader,
            pendingDeleter = mockk(relaxed = true),
            offlineDownloader = mockk(relaxed = true),
        )
    }

    private fun fakeDownload(
        id: Long,
        initialStatus: Download.State = Download.State.QUEUE,
    ): FakeDownload {
        val state = MutableStateFlow(initialStatus)
        val statuses = TrackedStateFlow(state)
        val progress = MutableStateFlow(0)
        val progresses = TrackedFlow<Int>(progress)
        val download = mockk<Download>(relaxed = true)
        every { download.status } answers { state.value }
        every { download.statusFlow } returns statuses
        every { download.progressFlow } returns progresses
        return FakeDownload(download, state, statuses, progress, progresses)
    }

    private class FakeDownload(
        val download: Download,
        val state: MutableStateFlow<Download.State>,
        val statuses: TrackedStateFlow<Download.State>,
        val progress: MutableStateFlow<Int>,
        val progresses: TrackedFlow<Int>,
    )

    private class TrackedFlow<T>(private val delegate: Flow<T>) : Flow<T> {
        val subscriptions = AtomicInteger()
        val active = AtomicInteger()

        override suspend fun collect(collector: FlowCollector<T>) {
            subscriptions.incrementAndGet()
            active.incrementAndGet()
            try {
                delegate.collect(collector)
            } finally {
                active.decrementAndGet()
            }
        }
    }

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private class TrackedStateFlow<T>(private val delegate: MutableStateFlow<T>) : StateFlow<T> {
        val subscriptions = AtomicInteger()
        val active = AtomicInteger()

        override val value: T
            get() = delegate.value
        override val replayCache: List<T>
            get() = delegate.replayCache

        override suspend fun collect(collector: FlowCollector<T>): Nothing {
            subscriptions.incrementAndGet()
            active.incrementAndGet()
            try {
                delegate.collect(collector)
            } finally {
                active.decrementAndGet()
            }
        }
    }
}
