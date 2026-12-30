package mihon.domain.source.interactor

import eu.kanade.domain.chapter.interactor.SyncChaptersWithSource
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRemoteUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import kotlin.time.Instant

class UpdateMangaFromRemoteTest {

    private val sourceManager = mockk<SourceManager>(relaxed = true)
    private val chapterRepository = mockk<ChapterRepository>(relaxed = true)
    private val mangaRepository = mockk<MangaRepository>(relaxed = true)
    private val syncChaptersWithSource = mockk<SyncChaptersWithSource>(relaxed = true)
    private val coverCache = mockk<CoverCache>(relaxed = true)
    private val libraryPreferences = LibraryPreferences(InMemoryPreferenceStore())
    private val downloadManager = mockk<DownloadManager>(relaxed = true)
    private val source = mockk<Source>(relaxed = true)

    private val interactor = UpdateMangaFromRemote(
        sourceManager = sourceManager,
        chapterRepository = chapterRepository,
        mangaRepository = mangaRepository,
        syncChaptersWithSource = syncChaptersWithSource,
        coverCache = coverCache,
        libraryPreferences = libraryPreferences,
        downloadManager = downloadManager,
    )

    private val localManga = Manga.create().copy(
        id = 1L,
        source = 1L,
        url = "https://example.com/manga/1",
        title = "Local title",
        initialized = true,
        favoriteAt = Instant.fromEpochMilliseconds(1_700_000_000_000),
        thumbnailUrl = "https://example.com/cover/old.jpg",
        author = "Local author",
        artist = "Local artist",
        description = "Local description",
        genre = listOf("Action"),
        status = SManga.ONGOING.toLong(),
        memo = buildJsonObject { put("source", "local") },
    )

    private val newChapter = Chapter.create().copy(
        id = 10L,
        mangaId = localManga.id,
        url = "/chapter/10",
        name = "Chapter 10",
    )

    private fun sourceChapter(url: String = "/chapter/10"): SChapter = SChapter.create().apply {
        this.url = url
        name = "Chapter 10"
        chapter_number = 10f
    }

    private fun remoteDetails(
        title: String = "Remote title",
        thumbnailUrl: String = "https://example.com/cover/new.jpg",
        memo: JsonObject = buildJsonObject { put("source", "remote") },
    ): SManga = SManga.create().apply {
        url = localManga.url
        this.title = title
        thumbnail_url = thumbnailUrl
        author = "Remote author"
        artist = "Remote artist"
        description = "Remote description"
        genre = "Action, Comedy"
        status = SManga.COMPLETED
        update_strategy = UpdateStrategy.ONLY_FETCH_ONCE
        initialized = true
        this.memo = memo
    }

    private fun stubLocalData() {
        coEvery { chapterRepository.getChapterByMangaId(localManga.id, false) } returns emptyList()
        coEvery { syncChaptersWithSource.await(any(), any(), any(), false, null) } returns listOf(newChapter)
        coEvery { syncChaptersWithSource.await(any(), any(), any(), true, null) } returns listOf(newChapter)
        coEvery { mangaRepository.getMangaById(localManga.id) } returns localManga
    }

    private fun stubSourceEchoingLocal(onRemoteManga: (SManga) -> Unit = {}) {
        coEvery { source.getMangaUpdate(any(), any(), any(), any()) } answers {
            val fetchDetails = arg<Boolean>(2)
            val inputManga = firstArg<SManga>()
            val inputChapters = secondArg<List<SChapter>>()
            if (fetchDetails) {
                SMangaUpdate(remoteDetails(), inputChapters)
            } else {
                onRemoteManga(inputManga)
                SMangaUpdate(inputManga, inputChapters)
            }
        }
    }

    @Test
    fun `skips details fetch and remote update for initialized manga when details are not requested`() = runTest {
        stubLocalData()
        val sourceChapters = listOf(sourceChapter())
        coEvery { source.getMangaUpdate(any(), any(), any(), any()) } answers {
            SMangaUpdate(firstArg<SManga>(), sourceChapters)
        }
        val updateSlot = slot<MangaRemoteUpdate>()
        coEvery { mangaRepository.updateRemote(capture(updateSlot)) } returns true

        val result = interactor(
            source = source,
            manga = localManga,
            updateDetails = false,
            updateChapters = true,
        )

        assertTrue(result.isSuccess, result.exceptionOrNull()?.toString())
        coVerify(exactly = 1) { source.getMangaUpdate(any(), any(), fetchDetails = false, fetchChapters = true) }
        coVerify(exactly = 0) { mangaRepository.updateRemote(any()) }
        coVerify(exactly = 1) {
            syncChaptersWithSource.await(
                rawSourceChapters = sourceChapters,
                manga = localManga,
                source = source,
                manualFetch = false,
                fetchWindow = null,
            )
        }
        assertEquals(listOf(newChapter), result.getOrThrow().newChapters)
    }

    @Test
    fun `marks uninitialized manga as initialized when details are not requested`() = runTest {
        stubLocalData()
        stubSourceEchoingLocal()
        val uninitialized = localManga.copy(initialized = false)
        coEvery { mangaRepository.getMangaById(uninitialized.id) } returns uninitialized.copy(initialized = true)
        val updateSlot = slot<MangaRemoteUpdate>()
        coEvery { mangaRepository.updateRemote(capture(updateSlot)) } returns true

        val result = interactor(
            source = source,
            manga = uninitialized,
            updateDetails = false,
            updateChapters = true,
        )

        assertTrue(result.isSuccess, result.exceptionOrNull()?.toString())
        coVerify(exactly = 1) { source.getMangaUpdate(any(), any(), fetchDetails = false, fetchChapters = true) }
        coVerify(exactly = 1) { mangaRepository.updateRemote(any()) }
        assertTrue(updateSlot.captured.initialized)
        assertEquals(uninitialized.memo, updateSlot.captured.memo)
    }

    @Test
    fun `persists changed memo when details are not requested`() = runTest {
        stubLocalData()
        val newMemo = buildJsonObject { put("source", "updated") }
        stubSourceEchoingLocal { inputManga -> inputManga.memo = newMemo }
        val updateSlot = slot<MangaRemoteUpdate>()
        coEvery { mangaRepository.updateRemote(capture(updateSlot)) } returns true

        val result = interactor(
            source = source,
            manga = localManga,
            updateDetails = false,
            updateChapters = true,
        )

        assertTrue(result.isSuccess, result.exceptionOrNull()?.toString())
        coVerify(exactly = 1) { source.getMangaUpdate(any(), any(), fetchDetails = false, fetchChapters = true) }
        coVerify(exactly = 1) { mangaRepository.updateRemote(any()) }
        assertEquals(newMemo, updateSlot.captured.memo)
        assertTrue(updateSlot.captured.initialized)
        assertNull(updateSlot.captured.coverLastModified)
    }

    @Test
    fun `updates metadata, cover and title when details are requested`() = runTest {
        stubLocalData()
        libraryPreferences.updateMangaTitles.set(true)
        val remoteMemo = buildJsonObject { put("source", "remote") }
        val remote = remoteDetails(memo = remoteMemo)
        val sourceChapters = listOf(sourceChapter("/chapter/11"))
        coEvery { source.getMangaUpdate(any(), any(), any(), any()) } answers {
            SMangaUpdate(remote, sourceChapters)
        }
        every { coverCache.hasCustomCover(localManga.id) } returns false
        val updatedManga = localManga.copy(title = remote.title, thumbnailUrl = remote.thumbnail_url)
        coEvery { mangaRepository.getMangaById(localManga.id) } returns updatedManga
        val updateSlot = slot<MangaRemoteUpdate>()
        coEvery { mangaRepository.updateRemote(capture(updateSlot)) } returns true

        val result = interactor(
            source = source,
            manga = localManga,
            updateDetails = true,
            updateChapters = true,
        )

        assertTrue(result.isSuccess, result.exceptionOrNull()?.toString())
        coVerify(exactly = 1) { source.getMangaUpdate(any(), any(), fetchDetails = true, fetchChapters = true) }
        coVerify(exactly = 1) { mangaRepository.updateRemote(any()) }
        val update = updateSlot.captured
        assertEquals("Remote title", update.title)
        assertEquals("https://example.com/cover/new.jpg", update.thumbnailUrl)
        assertNotNull(update.coverLastModified)
        assertEquals("Remote author", update.author)
        assertEquals("Remote artist", update.artist)
        assertEquals("Remote description", update.description)
        assertEquals(listOf("Action", "Comedy"), update.genre)
        assertEquals(SManga.COMPLETED.toLong(), update.status)
        assertEquals(UpdateStrategy.ONLY_FETCH_ONCE, update.updateStrategy)
        assertTrue(update.initialized)
        assertEquals(remoteMemo, update.memo)
        verify(exactly = 1) { coverCache.deleteFromCache(localManga, false) }
        coVerify(exactly = 1) { downloadManager.renameManga(localManga, "Remote title") }
        assertEquals(updatedManga, result.getOrThrow().manga)
        coVerify(exactly = 1) {
            syncChaptersWithSource.await(
                rawSourceChapters = sourceChapters,
                manga = localManga,
                source = source,
                manualFetch = false,
                fetchWindow = null,
            )
        }
    }

    @Test
    fun `keeps manual fetch cover refresh when details are not requested`() = runTest {
        stubLocalData()
        stubSourceEchoingLocal()
        every { coverCache.hasCustomCover(localManga.id) } returns false
        val updateSlot = slot<MangaRemoteUpdate>()
        coEvery { mangaRepository.updateRemote(capture(updateSlot)) } returns true

        val result = interactor(
            source = source,
            manga = localManga,
            updateDetails = false,
            updateChapters = true,
            manualFetch = true,
        )

        assertTrue(result.isSuccess, result.exceptionOrNull()?.toString())
        coVerify(exactly = 1) { source.getMangaUpdate(any(), any(), fetchDetails = false, fetchChapters = true) }
        coVerify(exactly = 1) { mangaRepository.updateRemote(any()) }
        assertNotNull(updateSlot.captured.coverLastModified)
        assertEquals(localManga.thumbnailUrl, updateSlot.captured.thumbnailUrl)
        verify(exactly = 1) { coverCache.deleteFromCache(localManga, false) }
    }
}
