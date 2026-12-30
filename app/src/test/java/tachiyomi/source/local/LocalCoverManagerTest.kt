package tachiyomi.source.local

import android.content.Context
import com.hippo.unifile.UniFile
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import tachiyomi.source.local.image.LocalCoverManager
import tachiyomi.source.local.io.LocalSourceFileSystem

class LocalCoverManagerTest {

    @Test
    fun `find overloads reuse directory or pre-listed files without calling fileSystem findFile`() {
        val context = mockk<Context>(relaxed = true)
        val fileSystem = mockk<LocalSourceFileSystem>(relaxed = true)
        val cover = mockk<UniFile> {
            every { isFile } returns true
            every { name } returns "cover.jpg"
        }
        val chapter = mockk<UniFile> {
            every { isFile } returns true
            every { name } returns "ep01.mp4"
        }
        val mangaDir = mockk<UniFile> {
            every { listFiles() } returns arrayOf(chapter, cover)
        }
        val manager = LocalCoverManager(context, fileSystem)

        assertSame(cover, manager.find(mangaDir))
        assertSame(cover, manager.find(listOf(chapter, cover)))
        verify(exactly = 0) { fileSystem.getFilesInMangaDirectory(any()) }
        verify(exactly = 0) { fileSystem.getMangaDirectory(any()) }
        verify(exactly = 1) { mangaDir.listFiles() }
    }
}
