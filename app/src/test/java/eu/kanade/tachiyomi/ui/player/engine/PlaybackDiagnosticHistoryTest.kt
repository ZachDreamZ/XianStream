package eu.kanade.tachiyomi.ui.player.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaybackDiagnosticHistoryTest {
    @Test
    fun `error and recovery uses typed categories only and is bounded`() {
        val history = PlaybackDiagnosticHistory()
        repeat(8) { history.recordError(2001, false) }
        history.recordRecovery(PlaybackDiagnosticHistory.Recovery.MIRROR_SWITCH)
        history.recordRecovery(PlaybackDiagnosticHistory.Recovery.READY)
        history.recordRecovery(PlaybackDiagnosticHistory.Recovery.READY)
        assertEquals(PlaybackDiagnosticHistory.LIMIT, history.snapshot().size)
        assertEquals("Recovery: READY", history.snapshot().last())
        assertEquals(1, history.snapshot().count { it == "Recovery: READY" })
        assertTrue(history.snapshot().any { it == "Error: CONNECTION (online)" })
    }

    @Test
    fun `unexpected version values are redacted`() {
        assertEquals("Unknown", PlaybackDiagnosticHistory.safeVersion("https://fixture.invalid/?token=secret"))
        assertEquals("Unknown", PlaybackDiagnosticHistory.safeVersion("0.1\napi-key"))
        assertEquals("0.21.3.97", PlaybackDiagnosticHistory.safeVersion("0.21.3.97"))
    }

    @Test
    fun `copied report contains version and bounded recovery without unsafe version input`() {
        val history = PlaybackDiagnosticHistory()
        history.recordError(4001, false)
        history.recordRecovery(PlaybackDiagnosticHistory.Recovery.READY)
        val report = StreamDiagnosticsReport.formatClipboardReport(
            StreamDiagnosticsSnapshot(
                videoSpec = "1920x1080 @ 24fps",
                videoCodec = "AVC / H.264",
                videoBitrate = "2 Mbps",
                audioSpec = "Stereo (2.0)",
                audioCodec = "AAC",
                droppedFrames = 2,
                transportSpec = "Offline Local Disk (0ms net)",
                bufferAheadSec = 5,
                hedgedSaves = 0,
                fidelityLabel = "Original",
                audioPresetLabel = "Flat",
            ),
            appVersion = "0.21.3.97",
            libraryExtensionVersion = "https://fixture.invalid/?token=secret",
            history = history,
        )
        assertTrue(report.contains("App version: 0.21.3.97"))
        assertTrue(report.contains("Library source extension version: Unknown"))
        assertTrue(report.contains("Error: DECODER (online)"))
        assertTrue(report.contains("Recovery: READY"))
        assertFalse(report.contains("fixture"))
        assertFalse(report.contains("secret"))
    }
}
