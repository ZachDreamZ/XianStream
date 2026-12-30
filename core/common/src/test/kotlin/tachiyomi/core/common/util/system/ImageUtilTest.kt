package tachiyomi.core.common.util.system

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

class ImageUtilTest {

    @Test
    fun `isImage matches uppercase and mixed-case extensions without opening streams`() {
        var streamOpens = 0
        val opener = {
            streamOpens++
            ByteArrayInputStream(ByteArray(0))
        }

        assertTrue(ImageUtil.isImage("001.JPG", opener))
        assertTrue(ImageUtil.isImage("cover.PNG", opener))
        assertTrue(ImageUtil.isImage("page.WeBp", opener))
        assertTrue(ImageUtil.isImage("frame.AVIF", opener))
        assertEquals(0, streamOpens)
    }
}
