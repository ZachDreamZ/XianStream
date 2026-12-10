package eu.kanade.tachiyomi.ui.player.engine

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

/**
 * Video optimization & IDM multi-connection streaming preferences for XianStream.
 * Replaces legacy manga image-optimization settings with zero-buffer video tuning.
 */
@Inject
@SingleIn(AppScope::class)
class VideoOptimizationPreferences(
    preferenceStore: PreferenceStore,
) {
    /** Enable IDM-style parallel multi-connection byte-range & HLS segment prefetching */
    val idmTurboEnabled: Preference<Boolean> =
        preferenceStore.getBoolean("video_idm_turbo_enabled", true)

    /** Number of concurrent HTTP connections per stream (IDM-style parallelism) */
    val idmParallelConnections: Preference<Int> =
        preferenceStore.getInt("video_idm_parallel_connections", 8)

    /** Adaptive chunk size in KB for range-based IDM downloads (512, 1024, 2048) */
    val idmChunkSizeKb: Preference<Int> =
        preferenceStore.getInt("video_idm_chunk_size_kb", 1024)

    /** Number of chunks / HLS segments to pre-buffer ahead of the playhead */
    val idmReadAheadChunks: Preference<Int> =
        preferenceStore.getInt("video_idm_read_ahead_chunks", 12)

    /** Lock to highest available video bitrate/resolution (no ABR quality drops on slow networks) */
    val losslessQualityLock: Preference<Boolean> =
        preferenceStore.getBoolean("video_lossless_quality_lock", true)

    /** Maximum in-memory + ExoPlayer forward buffer duration in seconds */
    val maxBufferSeconds: Preference<Int> =
        preferenceStore.getInt("video_max_buffer_seconds", 180)

    /** Persistent disk LRU cache budget in MB (512 MB – 4096 MB) */
    val diskCacheSizeMb: Preference<Int> =
        preferenceStore.getInt("video_disk_cache_size_mb", 2048)

    /** Pre-buffer the next episode in the background once current episode reaches 75% */
    val nextEpisodePrebuffer: Preference<Boolean> =
        preferenceStore.getBoolean("video_next_episode_prebuffer", true)

    /** Prefer hardware MediaCodec with asynchronous buffer queueing for smooth frame pacing */
    val hardwareAsyncDecoding: Preference<Boolean> =
        preferenceStore.getBoolean("video_hardware_async_decoding", true)

    /** Show live IDM speed, connection count, and buffer telemetry pill in the player HUD */
    val showTelemetryHud: Preference<Boolean> =
        preferenceStore.getBoolean("video_show_telemetry_hud", true)

    /** Skip OP / Intro duration in seconds */
    val skipIntroSeconds: Preference<Int> =
        preferenceStore.getInt("video_skip_intro_seconds", 85)
}
