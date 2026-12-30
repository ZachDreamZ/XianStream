package eu.kanade.tachiyomi.ui.player.engine

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.File

class OfflineTransferPolicyTest {
    @Test
    fun `wifi only blocks metered wifi and cellular but permits unmetered wifi`() {
        assertNull(OfflineTransferPolicy.networkBlock(true, true, false, true))
        assertEquals(OfflineTransferBlock.WIFI_REQUIRED, OfflineTransferPolicy.networkBlock(true, true, true, true))
        assertEquals(OfflineTransferBlock.WIFI_REQUIRED, OfflineTransferPolicy.networkBlock(true, false, false, true))
        assertNull(OfflineTransferPolicy.networkBlock(true, false, true, false))
        assertEquals(OfflineTransferBlock.NO_NETWORK, OfflineTransferPolicy.networkBlock(false, false, true, false))
    }

    @TempDir
    lateinit var directory: File

    @Test
    fun `low storage leaves already verified bytes intact`() {
        val partial = File(directory, "episode.part").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val reserve = OfflineTransferPolicy.STORAGE_RESERVE_BYTES
        assertThrows(OfflineTransferPaused::class.java) {
            OfflineTransferPolicy.writeWithReserve({ reserve + 1 }, 2) { partial.appendBytes(byteArrayOf(4, 5)) }
        }
        assertArrayEquals(byteArrayOf(1, 2, 3), partial.readBytes())
        OfflineTransferPolicy.writeWithReserve({ reserve + 2 }, 2) { partial.appendBytes(byteArrayOf(4, 5)) }
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), partial.readBytes())
    }

    @Test
    fun `checkpoint never reuses chunks from a changed mirror or representation`() {
        val first = OfflineTransferPolicy.checkpointIdentity("https://fixture.invalid/video", "etag-1", "12", "4")
        val changed = OfflineTransferPolicy.checkpointIdentity("https://fixture.invalid/video", "etag-2", "12", "4")
        val saved = listOf(first, "0", "2", "2", "-1", "3", "bad")
        assertEquals(setOf(0, 2), OfflineTransferPolicy.completedChunkIndices(saved, first, 12, 12, 3))
        assertNull(OfflineTransferPolicy.completedChunkIndices(saved, changed, 12, 12, 3))
        assertNull(OfflineTransferPolicy.completedChunkIndices(saved, first, 11, 12, 3))
        assertFalse(first.contains("fixture"))
    }

    @Test
    fun `misdirected range responses are not accepted as completed chunks`() {
        assertTrue(OfflineTransferPolicy.matchesContentRange("bytes 4-7/12", 4, 7, 12))
        assertFalse(OfflineTransferPolicy.matchesContentRange("bytes 0-3/12", 4, 7, 12))
        assertFalse(OfflineTransferPolicy.matchesContentRange("bytes 4-7/16", 4, 7, 12))
        assertFalse(OfflineTransferPolicy.matchesContentRange(null, 4, 7, 12))
    }

    @Test
    fun `network transition discards partial prefetch and permits complete retry`() {
        var checks = 0
        val bytes = ByteArray(100_000) { 7 }
        assertNull(readGuardedPrefetch(ByteArrayInputStream(bytes), { ++checks < 3 }, bytes.size))
        assertArrayEquals(bytes, readGuardedPrefetch(ByteArrayInputStream(bytes), { true }, bytes.size))
        assertNull(readGuardedPrefetch(ByteArrayInputStream(bytes), { true }, bytes.size - 1))
    }
}
