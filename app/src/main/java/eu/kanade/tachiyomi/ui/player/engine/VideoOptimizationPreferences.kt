package eu.kanade.tachiyomi.ui.player.engine

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

/**
 * Video optimization & IDM v3 multi-connection streaming preferences for XianStream.
 * Replaces legacy manga image-optimization settings with zero-buffer video tuning,
 * Donghua OP/ED smart-skip, subtitle studio styling, 60 FPS smooth pacing, Bluetooth sync, and offline binge.
 */
@Inject
@SingleIn(AppScope::class)
class VideoOptimizationPreferences(
    preferenceStore: PreferenceStore,
) {
    /** Enable IDM v3 adaptive parallel multi-connection byte-range & HLS segment prefetching */
    val nexusRecovery = preferenceStore.getBoolean("video_nexus_recovery", true)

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

    /** Pre-buffer the next episode in the background once current episode reaches 65% */
    val nextEpisodePrebuffer: Preference<Boolean> =
        preferenceStore.getBoolean("video_next_episode_prebuffer", true)

    /** Prefer hardware MediaCodec with asynchronous buffer queueing for smooth frame pacing */
    val hardwareAsyncDecoding: Preference<Boolean> =
        preferenceStore.getBoolean("video_hardware_async_decoding", true)

    /** Show live IDM speed, connection count, and buffer telemetry pill in the player HUD */
    val showTelemetryHud: Preference<Boolean> =
        preferenceStore.getBoolean("video_show_telemetry_hud", true)

    /** Skip OP / Intro duration in seconds (default 85s for Donghua openings) */
    val skipIntroSeconds: Preference<Int> =
        preferenceStore.getInt("video_skip_intro_seconds", 85)

    /** Automatically skip OP intro when an episode starts */
    val autoSkipIntro: Preference<Boolean> =
        preferenceStore.getBoolean("video_auto_skip_intro", false)

    /** Opt in to Android system caption style for standard player tracks. */
    val followSystemCaptionStyle: Preference<Boolean> =
        preferenceStore.getBoolean("video_follow_system_caption_style", false)

    /** Subtitle font scale percentage (75% – 150%) */
    val subtitleScalePercent: Preference<Int> =
        preferenceStore.getInt("video_subtitle_scale_percent", 100)

    /** Render subtitles in high-contrast Xianxia Gold (#E8C06A) instead of crisp White */
    val subtitleGoldAccent: Preference<Boolean> =
        preferenceStore.getBoolean("video_subtitle_gold_accent", false)

    /** Subtitle edge/background style ordinal (0 = Outline, 1 = Drop Shadow, 2 = Clean No-Box) */
    val subtitleEdgeStyle: Preference<Int> =
        preferenceStore.getInt("video_subtitle_edge_style", SubtitleEdgeStyle.OUTLINE.ordinal)

    /** Subtitle bottom vertical margin percentage (5% – 25%, default 8%) */
    val subtitleBottomPaddingPercent: Preference<Int> =
        preferenceStore.getInt("video_subtitle_bottom_padding_pct", 8)

    /** Extra night dimmer scrim percentage (0, 25, 45, 65) below hardware brightness floor */
    val nightDimmerPercent: Preference<Int> =
        preferenceStore.getInt("video_night_dimmer_percent", 0)

    /** Eye-care warm color temperature overlay ordinal (0 = Off, 1 = Warm, 2 = Deep Amber) */
    val warmFilterPreset: Preference<Int> =
        preferenceStore.getInt("video_warm_filter_preset", WarmFilterPreset.OFF.ordinal)

    /** Frame-rate & display refresh preference ordinal (0 = Auto, 1 = 60fps Priority, 2 = Max Hz) */
    val fpsPreferenceMode: Preference<Int> =
        preferenceStore.getInt("video_fps_preference_mode", FpsPreferenceMode.SMOOTH_60.ordinal)

    /** Persisted Bluetooth / A-V lip-sync audio offset in milliseconds (-500 to +500 ms) */
    val audioSyncOffsetMs: Preference<Int> =
        preferenceStore.getInt("video_audio_sync_offset_ms", 0)

    /** Real-time GPU Cinema Color Grading preset ordinal (0 = Standard, 1 = Xianxia Vivid, 2 = OLED Deep, 3 = Shadow Lift) */
    val cinemaColorPreset: Preference<Int> =
        preferenceStore.getInt("video_cinema_color_preset", CinemaColorPreset.STANDARD.ordinal)

    /** Automatically start the next episode after a 5-second Up Next countdown */
    val autoPlayNextEpisode: Preference<Boolean> =
        preferenceStore.getBoolean("video_auto_play_next_episode", true)

    /** GPU Video Fidelity preset ordinal (0 = Original, 1 = Crisp 360p+, 2 = Cinema Vivid, 3 = De-Band Clean) */
    val videoFidelityPreset: Preference<Int> =
        preferenceStore.getInt("video_fidelity_preset", FidelityPreset.ORIGINAL.ordinal)

    /** Persisted playback speed across episodes (0.5x – 2.0x) */
    val defaultPlaybackSpeed: Preference<Float> =
        preferenceStore.getFloat("video_default_playback_speed", 1.0f)

    /** Cinema Audio DSP preset ordinal (0 = Flat, 1 = Voice, 2 = Night, 3 = Cinema OST) */
    val cinemaAudioPreset: Preference<Int> =
        preferenceStore.getInt("video_cinema_audio_preset", CinemaAudioPreset.STANDARD.ordinal)

    /** Auto-download next N unwatched episodes when current episode finishes (0 = Off) */
    val autoDownloadNextCount: Preference<Int> =
        preferenceStore.getInt("video_auto_download_next_count", 0)

    /** Restrict auto-download binge queue to unmetered Wi-Fi connections */
    val autoDownloadWifiOnly: Preference<Boolean> =
        preferenceStore.getBoolean("video_auto_download_wifi_only", true)

    /** Automatically delete locally downloaded episode files after reaching 85% watched */
    val autoDeleteWatchedOffline: Preference<Boolean> =
        preferenceStore.getBoolean("video_auto_delete_watched_offline", false)
}
