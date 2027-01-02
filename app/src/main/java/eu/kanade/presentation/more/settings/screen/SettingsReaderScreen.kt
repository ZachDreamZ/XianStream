package eu.kanade.presentation.more.settings.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.tachiyomi.ui.player.engine.FidelityPreset
import eu.kanade.tachiyomi.ui.player.engine.SmartSkipController
import eu.kanade.tachiyomi.ui.player.engine.VideoOptimizationPreferences
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import mihon.app.di.appGraph
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.util.collectAsState
import java.util.Locale

/**
 * XianStream One-Tap Auto-Setup, Video Optimization & IDM Zero-Buffer Settings screen.
 */
@Serializable
data object SettingsReaderScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.pref_category_reader

    @Composable
    override fun getPreferences(): List<Preference> {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val videoPrefs = remember { context.appGraph.videoOptimizationPreferences }
        val cacheManager = remember { context.appGraph.videoCacheManager }
        val offlineDownloader = remember { context.appGraph.idmOfflineVideoDownloader }
        val autoTuner = remember { context.appGraph.autoVideoTuner }
        val lanDiscovery = remember { context.appGraph.lanDonghuaServerDiscovery }
        val selfHostedSource = remember { context.appGraph.selfHostedDonghuaSource }

        var cacheBytes by remember { mutableLongStateOf(cacheManager.getCacheSizeBytes()) }
        var offlineBytes by remember { mutableLongStateOf(offlineDownloader.getTotalOfflineStorageBytes()) }
        var tuneStatus by remember {
            mutableStateOf("Tap to auto-configure IDM, cache, and buffer for your device & network")
        }
        var discoveryStatus by remember {
            mutableStateOf("Tap to auto-find Jellyfin / Emby servers on your Wi-Fi (no IP typing)")
        }

        return listOf(
            Preference.PreferenceGroup(
                title = "One-Tap Auto-Setup",
                preferenceItems = listOf(
                    Preference.PreferenceItem.TextPreference(
                        title = "Auto-Optimize for This Device & Network",
                        subtitle = tuneStatus,
                        onClick = {
                            val result = autoTuner.autoOptimizeNow()
                            tuneStatus = "✓ Applied: ${result.profileName}"
                        },
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = "Auto-Scan Wi-Fi for Donghua Server",
                        subtitle = discoveryStatus,
                        onClick = {
                            discoveryStatus = "Scanning Wi-Fi (UDP 7359)..."
                            scope.launch {
                                val servers = lanDiscovery.discoverServers()
                                val first = servers.firstOrNull()
                                if (first != null) {
                                    selfHostedSource.saveDiscoveredServer(first.address)
                                    discoveryStatus = "✓ Connected: ${first.name} (${first.address})"
                                } else {
                                    discoveryStatus = "No Jellyfin/Emby server found on this Wi-Fi"
                                }
                            }
                        },
                    ),
                ),
            ),
            getIdmEngineGroup(videoPrefs),
            getQualityAndBufferGroup(videoPrefs),
            getOfflineBingeGroup(
                videoPrefs = videoPrefs,
                offlineBytes = offlineBytes,
                onClearOffline = {
                    offlineDownloader.clearAllDownloads()
                    offlineBytes = offlineDownloader.getTotalOfflineStorageBytes()
                },
            ),
            getCacheAndHardwareGroup(
                videoPrefs = videoPrefs,
                cacheBytes = cacheBytes,
                onClearCache = {
                    cacheManager.clearCache()
                    cacheBytes = cacheManager.getCacheSizeBytes()
                },
            ),
        )
    }

    @Composable
    private fun getIdmEngineGroup(prefs: VideoOptimizationPreferences): Preference.PreferenceGroup {
        val idmEnabled by prefs.idmTurboEnabled.collectAsState()
        return Preference.PreferenceGroup(
            title = "IDM Multi-Connection Accelerator",
            preferenceItems = listOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = prefs.nexusRecovery,
                    title = "Automatic mirror recovery",
                    subtitle = "Refresh expired streams and try matching episodes on other enabled extensions",
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = prefs.idmTurboEnabled,
                    title = "Enable IDM Multi-Stream Engine",
                    subtitle = "Splits video streams and HLS segments across parallel HTTP connections " +
                        "to eliminate buffering on slow networks",
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = prefs.idmParallelConnections,
                    visible = idmEnabled,
                    entries = mapOf(
                        4 to "4 parallel connections (Balanced)",
                        8 to "8 parallel connections (IDM Turbo — Recommended)",
                        12 to "12 parallel connections (Aggressive)",
                        16 to "16 parallel connections (Maximum)",
                    ),
                    title = "Parallel HTTP connections",
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = prefs.idmChunkSizeKb,
                    visible = idmEnabled,
                    entries = mapOf(
                        512 to "512 KB (Fastest first-frame on slow links)",
                        1024 to "1 MB (Optimal throughput & seek latency)",
                        2048 to "2 MB (High-bitrate 1080p/4K donghua)",
                    ),
                    title = "IDM chunk size",
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = prefs.idmReadAheadChunks,
                    visible = idmEnabled,
                    entries = mapOf(
                        6 to "6 chunks ahead",
                        12 to "12 chunks ahead (Recommended)",
                        20 to "20 chunks ahead (Zero-buffer extreme)",
                        32 to "32 chunks ahead (Max pre-fetch)",
                    ),
                    title = "Parallel read-ahead window",
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = prefs.showTelemetryHud,
                    title = "Show live IDM telemetry HUD",
                    subtitle = "Displays active connections, aggregate speed, and buffered seconds inside the player",
                ),
            ),
        )
    }

    @Composable
    private fun getQualityAndBufferGroup(prefs: VideoOptimizationPreferences): Preference.PreferenceGroup {
        val context = LocalContext.current
        return Preference.PreferenceGroup(
            title = "Lossless Quality & Zero-Buffer Control",
            preferenceItems = listOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = prefs.losslessQualityLock,
                    title = "Lossless Quality Lock",
                    subtitle = "Locks playback to the highest bitrate & resolution — disables ABR quality drops " +
                        "on slow networks",
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = prefs.maxBufferSeconds,
                    entries = mapOf(
                        60 to "60 seconds",
                        120 to "120 seconds (2 min)",
                        180 to "180 seconds (3 min — Zero-Buffer Default)",
                        300 to "300 seconds (5 min)",
                    ),
                    title = "Forward playback buffer",
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = prefs.nextEpisodePrebuffer,
                    title = "Auto pre-buffer next episode",
                    subtitle = "Pre-fetches the start of the next episode into disk cache once current episode " +
                        "reaches 75%",
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = prefs.skipIntroSeconds,
                    entries = mapOf(
                        60 to "60 seconds",
                        85 to "85 seconds (Standard Donghua OP)",
                        90 to "90 seconds",
                        120 to "120 seconds",
                    ),
                    title = "Skip OP / Intro duration",
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = prefs.autoSkipIntro,
                    title = "Universal Auto-Skip OP",
                    subtitle = "Automatically skips intros using per-series learned timestamps",
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = prefs.autoPlayNextEpisode,
                    title = "Auto-Play Next Episode",
                    subtitle = "Shows a 5-second Up Next card and launches the next episode",
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = prefs.videoFidelityPreset,
                    entries = mapOf(
                        FidelityPreset.ORIGINAL.ordinal to "Original (Unprocessed GPU)",
                        FidelityPreset.CRISP_360P.ordinal to "Crisp 360p+ (Lifts low-res haze)",
                        FidelityPreset.CINEMA_VIVID.ordinal to "Cinema Vivid (Rich Donghua VFX)",
                    ),
                    title = "GPU Video Fidelity Preset",
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = prefs.defaultPlaybackSpeed,
                    entries = mapOf(
                        0.75f to "0.75x",
                        1.0f to "1.0x (Normal)",
                        1.25f to "1.25x",
                        1.5f to "1.5x",
                        2.0f to "2.0x",
                    ),
                    title = "Default playback speed",
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = prefs.subtitleGoldAccent,
                    title = "Jade Gold subtitles",
                    subtitle = "Renders captions in high-contrast Xianxia Gold over bright VFX",
                ),
                Preference.PreferenceItem.TextPreference(
                    title = "Reset learned intro timestamps",
                    subtitle = "Clears per-series Skip OP memory for all donghua",
                    onClick = { SmartSkipController.clearAllLearnedOps(context) },
                ),
            ),
        )
    }

    @Composable
    private fun getOfflineBingeGroup(
        videoPrefs: VideoOptimizationPreferences,
        offlineBytes: Long,
        onClearOffline: () -> Unit,
    ): Preference.PreferenceGroup {
        val formattedOffline = String.format(Locale.US, "%.1f MB saved offline", offlineBytes / (1024.0 * 1024.0))
        return Preference.PreferenceGroup(
            title = "Offline Binge Queue",
            preferenceItems = listOf(
                Preference.PreferenceItem.ListPreference(
                    preference = videoPrefs.autoDownloadNextCount,
                    entries = mapOf(
                        0 to "Off",
                        1 to "Next 1 episode",
                        2 to "Next 2 episodes",
                        3 to "Next 3 episodes",
                        5 to "Next 5 episodes",
                    ),
                    title = "Auto-download next episodes",
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = videoPrefs.autoDownloadWifiOnly,
                    title = "Wi-Fi only auto-download",
                    subtitle = "Queues next episodes automatically only on unmetered Wi-Fi",
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = videoPrefs.autoDeleteWatchedOffline,
                    title = "Auto-delete watched offline episodes",
                    subtitle = "Removes local episode files automatically once 85% watched",
                ),
                Preference.PreferenceItem.TextPreference(
                    title = "Clear all offline episodes",
                    subtitle = formattedOffline,
                    onClick = onClearOffline,
                ),
            ),
        )
    }

    @Composable
    private fun getCacheAndHardwareGroup(
        videoPrefs: VideoOptimizationPreferences,
        cacheBytes: Long,
        onClearCache: () -> Unit,
    ): Preference.PreferenceGroup {
        val formattedSize = String.format(Locale.US, "%.1f MB used", cacheBytes / (1024.0 * 1024.0))
        return Preference.PreferenceGroup(
            title = "Disk Cache & Hardware Decoding",
            preferenceItems = listOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = videoPrefs.hardwareAsyncDecoding,
                    title = "Hardware async MediaCodec decoding",
                    subtitle = "Uses asynchronous hardware buffer queueing for silky 24/60fps donghua playback",
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = videoPrefs.diskCacheSizeMb,
                    entries = mapOf(
                        512 to "512 MB",
                        1024 to "1 GB",
                        2048 to "2 GB (Recommended)",
                        4096 to "4 GB",
                    ),
                    title = "Persistent video disk cache limit",
                ),
                Preference.PreferenceItem.TextPreference(
                    title = "Clear video stream cache",
                    subtitle = formattedSize,
                    onClick = onClearCache,
                ),
            ),
        )
    }
}
