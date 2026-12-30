package eu.kanade.tachiyomi.data.download

import com.hippo.unifile.UniFile
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class DownloaderPageIndexTest {

    @Test
    fun `indexes downloaded page files matching prefix and double-page rules while skipping tmp`() {
        val page1 = fakeFile("001.jpg")
        val page1Dup = fakeFile("001__001.png")
        val page2Split = fakeFile("002__001.webp")
        val page3Tmp = fakeFile("003.jpg.tmp")
        val page4Multi = fakeFile("004__002.jpg")
        val page5Dot = fakeFile("005.part.png")

        val indexed = indexDownloadedPageFiles(
            arrayOf(page1, page1Dup, page2Split, page3Tmp, page4Multi, page5Dot),
        )

        assertSame(page1, indexed["001"])
        assertSame(page2Split, indexed["002"])
        assertNull(indexed["003"])
        assertNull(indexed["004"])
        assertSame(page5Dot, indexed["005"])
        assertEquals(4, indexed.size)
    }

    private fun fakeFile(fileName: String): UniFile = mockk {
        every { name } returns fileName
    }
}
