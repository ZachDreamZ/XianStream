package eu.kanade.tachiyomi.ui.player.engine

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.util.Locale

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

object StreamDiagnosticsHelper {

    @OptIn(UnstableApi::class)
    fun inspect(
        player: ExoPlayer,
        telemetry: IdmStreamTelemetry,
        bufferedAheadSec: Long,
        droppedFrames: Int,
        isPlayingOffline: Boolean,
        fidelityPreset: FidelityPreset,
        audioPreset: CinemaAudioPreset,
    ): StreamDiagnosticsSnapshot {
        val vFmt = player.videoFormat
        val aFmt = player.audioFormat

        val videoSpec = if (vFmt != null && vFmt.width > 0 && vFmt.height > 0) {
            val fps = if (vFmt.frameRate > 0f) " @ ${formatFps(vFmt.frameRate)}fps" else ""
            "${vFmt.width}x${vFmt.height}$fps"
        } else {
            "Detecting..."
        }

        val videoCodec = formatCodecName(vFmt?.sampleMimeType, vFmt?.codecs)
        val videoBitrate = formatBitrate(vFmt?.bitrate ?: C.LENGTH_UNSET.toInt())

        val audioSpec = if (aFmt != null) {
            val ch = formatChannelLayout(aFmt.channelCount)
            val rate = if (aFmt.sampleRate > 0) " · ${aFmt.sampleRate / 1000}kHz" else ""
            "$ch$rate"
        } else {
            "Detecting..."
        }
        val audioCodec = formatCodecName(aFmt?.sampleMimeType, aFmt?.codecs)

        val transportSpec = if (isPlayingOffline) {
            "Offline Local Disk (0ms net)"
        } else {
            val speed = formatSpeedBps(telemetry.speedBytesPerSec)
            "${telemetry.modeLabel} (${telemetry.activeConnections}/${telemetry.maxConnections}) · $speed"
        }

        return StreamDiagnosticsSnapshot(
            videoSpec = videoSpec,
            videoCodec = videoCodec,
            videoBitrate = videoBitrate,
            audioSpec = audioSpec,
            audioCodec = audioCodec,
            droppedFrames = droppedFrames.coerceAtLeast(0),
            transportSpec = transportSpec,
            bufferAheadSec = bufferedAheadSec.coerceAtLeast(0L),
            hedgedSaves = telemetry.hedgedSaves,
            fidelityLabel = fidelityPreset.label,
            audioPresetLabel = audioPreset.label,
        )
    }

    fun formatCodecName(mimeType: String?, codecs: String?): String {
        val raw = (codecs?.takeIf { it.isNotBlank() } ?: mimeType.orEmpty()).lowercase()
        return when {
            raw.contains("av01") || raw.contains("av1") -> "AV1"
            raw.contains("hvc1") || raw.contains("hev1") || raw.contains("hevc") -> "HEVC / H.265"
            raw.contains("avc") || raw.contains("h264") -> "AVC / H.264"
            raw.contains("vp9") || raw.contains("vp09") -> "VP9"
            raw.contains("opus") -> "Opus"
            raw.contains("mp4a") || raw.contains("aac") -> "AAC"
            raw.contains("ac-3") || raw.contains("eac3") -> "Dolby Digital"
            raw.contains("flac") -> "FLAC"
            raw.isBlank() -> "Unknown"
            else -> raw.substringAfter('/').uppercase()
        }
    }

    fun formatBitrate(bitrateBps: Int): String {
        if (bitrateBps <= 0) return "VBR / Auto"
        val mbps = bitrateBps / 1_000_000.0
        return if (mbps >= 1.0) String.format(Locale.US, "%.2f Mbps", mbps) else "${bitrateBps / 1000} kbps"
    }

    fun formatChannelLayout(channelCount: Int): String = when (channelCount) {
        1 -> "Mono (1.0)"
        2 -> "Stereo (2.0)"
        6 -> "Surround (5.1)"
        8 -> "Surround (7.1)"
        in 3..16 -> "${channelCount}ch"
        else -> "Auto"
    }

    fun formatFps(fps: Float): String {
        val rounded = (fps * 10f).toInt() / 10f
        return if (rounded % 1f == 0f) rounded.toInt().toString() else String.format(Locale.US, "%.1f", rounded)
    }

    private fun formatSpeedBps(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 KB/s"
        val mb = bytesPerSec / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format(Locale.US, "%.1f MB/s", mb) else "${bytesPerSec / 1024L} KB/s"
    }

    fun formatClipboardReport(s: StreamDiagnosticsSnapshot): String = buildString {
        appendLine("XianStream Cinema Telemetry Report")
        appendLine("Video: ${s.videoSpec} (${s.videoCodec}, ${s.videoBitrate})")
        appendLine("Audio: ${s.audioSpec} (${s.audioCodec}) · DSP: ${s.audioPresetLabel}")
        appendLine("Transport: ${s.transportSpec}")
        appendLine("Buffer: +${s.bufferAheadSec}s · Hedged Saves: ${s.hedgedSaves} · Dropped: ${s.droppedFrames}")
        append("Fidelity: ${s.fidelityLabel}")
    }
}
