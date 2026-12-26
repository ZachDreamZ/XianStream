package eu.kanade.tachiyomi.ui.player.engine

/**
 * Real-time empirical stream & hardware telemetry snapshot ("Stats for Nerds").
 */
data class StreamDiagnosticsSnapshot(
    val videoSpec: String,
    val videoCodec: String,
    val videoBitrate: String,
    val audioSpec: String,
    val audioCodec: String,
    val droppedFrames: Int,
    val transportSpec: String,
    val bufferAheadSec: Long,
    val hedgedSaves: Int,
    val fidelityLabel: String,
    val audioPresetLabel: String,
)

internal object StreamDiagnosticsReport {
    fun formatClipboardReport(
        s: StreamDiagnosticsSnapshot,
        appVersion: String? = null,
        libraryExtensionVersion: String? = null,
        history: PlaybackDiagnosticHistory? = null,
    ): String = buildString {
        appendLine("XianStream Cinema Telemetry Report")
        appendLine("Video: ${s.videoSpec} (${s.videoCodec}, ${s.videoBitrate})")
        appendLine("Audio: ${s.audioSpec} (${s.audioCodec}) · DSP: ${s.audioPresetLabel}")
        appendLine("Transport: ${s.transportSpec}")
        appendLine("Buffer: +${s.bufferAheadSec}s · Hedged Saves: ${s.hedgedSaves} · Dropped: ${s.droppedFrames}")
        appendLine("Fidelity: ${s.fidelityLabel}")
        appendLine("App version: ${PlaybackDiagnosticHistory.safeVersion(appVersion)}")
        appendLine(
            "Library source extension version: ${PlaybackDiagnosticHistory.safeVersion(libraryExtensionVersion)}",
        )
        appendLine("Recent playback events (current session only):")
        val events = history?.snapshot().orEmpty()
        if (events.isEmpty()) append("None recorded") else append(events.joinToString("\n"))
    }
}
