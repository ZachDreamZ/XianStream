package eu.kanade.tachiyomi.ui.player.engine

import eu.kanade.tachiyomi.data.backup.BackupReader
import eu.kanade.tachiyomi.data.backup.BackupWriter
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BooleanPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.IntPreferenceValue
import io.kotest.matchers.shouldBe
import kotlinx.serialization.protobuf.ProtoBuf
import okio.Buffer
import org.junit.jupiter.api.Test
import java.util.Locale
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class XianStreamPlayerEngineTest {

    @Test
    fun `formatVideoTimestamp formats seconds accurately without Page labels`() {
        SmartSkipController.formatVideoTimestamp(-5L) shouldBe "0:00"
        SmartSkipController.formatVideoTimestamp(0L) shouldBe "0:00"
        SmartSkipController.formatVideoTimestamp(59L) shouldBe "0:59"
        SmartSkipController.formatVideoTimestamp(224L) shouldBe "3:44"
        SmartSkipController.formatVideoTimestamp(3735L) shouldBe "1:02:15"
    }

    @Test
    fun `resolveAutoSkipTargetMs is level-triggered inside learned OP and never overshoots`() {
        val learned = LearnedOpWindow(startMs = 25_000L, skipSeconds = 85)
        val durationMs = 1_440_000L // 24 min episode

        // Before OP starts -> null
        SmartSkipController.resolveAutoSkipTargetMs(10_000L, durationMs, false, learned, 85) shouldBe null

        // Crossing OP start -> lands cleanly at 25s + 85s = 110s
        SmartSkipController.resolveAutoSkipTargetMs(25_000L, durationMs, false, learned, 85) shouldBe 110_000L

        // Toggling Auto-OP ON mid-intro (01:35) -> jumps to 110s without overshooting
        SmartSkipController.resolveAutoSkipTargetMs(95_000L, durationMs, false, learned, 85) shouldBe 110_000L

        // Past OP end -> null
        SmartSkipController.resolveAutoSkipTargetMs(115_000L, durationMs, false, learned, 85) shouldBe null

        // Already skipped -> null
        SmartSkipController.resolveAutoSkipTargetMs(25_000L, durationMs, true, learned, 85) shouldBe null

        // Short clips (< 4 min) -> never skip
        SmartSkipController.resolveAutoSkipTargetMs(25_000L, 90_000L, false, learned, 85) shouldBe null
    }

    @Test
    fun `sleep timer fade curve attenuates smoothly in final 5 seconds`() {
        SmartSkipController.computeSleepFadeVolume(10_000L) shouldBe 1.0f
        SmartSkipController.computeSleepFadeVolume(5_000L) shouldBe 1.0f
        SmartSkipController.computeSleepFadeVolume(2_500L) shouldBe 0.5f
        SmartSkipController.computeSleepFadeVolume(0L) shouldBe 0.05f
    }

    @Test
    fun `stream quality and fidelity presets cycle deterministically`() {
        StreamQualityMode.AUTO.next() shouldBe StreamQualityMode.SMOOTH_1MBPS
        StreamQualityMode.SMOOTH_1MBPS.next() shouldBe StreamQualityMode.CINEMA_HIFI
        StreamQualityMode.CINEMA_HIFI.next() shouldBe StreamQualityMode.AUTO

        FidelityPreset.ORIGINAL.next() shouldBe FidelityPreset.CRISP_360P
        FidelityPreset.CRISP_360P.next() shouldBe FidelityPreset.CINEMA_VIVID
        FidelityPreset.CINEMA_VIVID.next() shouldBe FidelityPreset.ORIGINAL
        FidelityPreset.fromOrdinalSafe(99) shouldBe FidelityPreset.ORIGINAL
    }

    @Test
    fun `backup export and import round-trips watched seconds, video prefs, and extension store`() {
        val original = Backup(
            backupManga = listOf(
                BackupManga(
                    source = 42L,
                    url = "/details/ElephantsDream",
                    title = "Elephants Dream",
                    chapters = listOf(
                        BackupChapter(
                            url = "/download/ElephantsDream/ed_hd.mp4",
                            name = "Episode 1",
                            read = false,
                            lastPageRead = 224L,
                        ),
                    ),
                ),
            ),
            backupPreferences = listOf(
                BackupPreference("video_auto_skip_intro", BooleanPreferenceValue(true)),
                BackupPreference("video_skip_intro_seconds", IntPreferenceValue(85)),
                BackupPreference("video_fidelity_preset", IntPreferenceValue(FidelityPreset.CRISP_360P.ordinal)),
            ),
            backupExtensionStores = listOf(
                BackupExtensionStore(
                    indexUrl = "https://raw.githubusercontent.com/ZachDreamZ/xianstream-extensions/main/index.min.json",
                    name = "XianStream Video Extensions",
                    badgeLabel = null,
                    signingKey = "2816e62fcb030110289a4b6e8d4f9803134d8f9337a58c75fdb0dd5013fa4d26",
                    contactWebsite = "https://github.com/ZachDreamZ/xianstream-extensions",
                    contactDiscord = null,
                    isLegacy = false,
                    extensionListUrl = null,
                    iconUrl = null,
                ),
            ),
        )

        val sink = Buffer()
        val writer = BackupWriter(sink, ProtoBuf)
        original.backupManga.forEach(writer::writeEntry)
        writer.writeMetadata(original.copy(backupManga = emptyList()))

        val reader = BackupReader(Buffer().write(sink.readByteArray()), ProtoBuf)
        val restoredEntries = buildList {
            while (reader.nextEntry()) add(reader.readEntry())
        }
        val restoredMeta = reader.readMetadata()

        restoredEntries.size shouldBe 1
        restoredEntries.first().chapters.first().lastPageRead shouldBe 224L
        restoredMeta.backupPreferences.size shouldBe 3
        restoredMeta.backupExtensionStores.first().name shouldBe "XianStream Video Extensions"
    }

    @Test
    fun `watch progress tracker syncs external trackers once at 85 percent and never double-counts`() {
        val durationMs = 1_440_000L // 24 min episode

        // Mid-episode (224s): saves watched seconds, not completed, does not sync tracker
        val mid = WatchProgressTracker.evaluate(
            positionMs = 224_000L,
            durationMs = durationMs,
            rawSessionDeltaMs = 12_000L,
            alreadySyncedTracker = false,
        )
        mid.isCompleted shouldBe false
        mid.secondsWatched shouldBe 224
        mid.shouldSyncTracker shouldBe false
        mid.clampedSessionDeltaMs shouldBe 12_000L

        // Crosses 85% threshold (1224s): marks watched, clears paused seconds, triggers tracker sync once
        val done = WatchProgressTracker.evaluate(
            positionMs = 1_224_000L,
            durationMs = durationMs,
            rawSessionDeltaMs = 45_000L,
            alreadySyncedTracker = false,
        )
        done.isCompleted shouldBe true
        done.secondsWatched shouldBe 0
        done.shouldSyncTracker shouldBe true

        // Subsequent save on already-synced episode -> never spams tracker API twice
        val repeat = WatchProgressTracker.evaluate(
            positionMs = 1_350_000L,
            durationMs = durationMs,
            rawSessionDeltaMs = -500L,
            alreadySyncedTracker = true,
        )
        repeat.isCompleted shouldBe true
        repeat.shouldSyncTracker shouldBe false
        repeat.clampedSessionDeltaMs shouldBe 0L

        // Unloaded episodes (durationMs <= 0) never wipe saved resume timestamps
        WatchProgressTracker.shouldPersistProgress(0L) shouldBe false
        WatchProgressTracker.shouldPersistProgress(-1L) shouldBe false
        WatchProgressTracker.shouldPersistProgress(durationMs) shouldBe true

        // Episode number fallback for unnumbered sources
        WatchProgressTracker.resolveSyncEpisodeNumber(12.0, 11) shouldBe 12.0
        WatchProgressTracker.resolveSyncEpisodeNumber(-1.0, 4) shouldBe 5.0
    }

    @Test
    fun `resolution cap, video codec telemetry badge, and offline download ETA compute accurately`() {
        ResolutionCap.HD_720P.maxHeight shouldBe 720
        ResolutionCap.LITE_360P.maxHeight shouldBe 360
        ResolutionCap.FHD_1080P.maxBitrateBps shouldBe Int.MAX_VALUE

        TrackSelectorHelper.formatVideoBadge(1080, "video/hevc", "hvc1.1.6.L120") shouldBe "1080p · HEVC"
        TrackSelectorHelper.formatVideoBadge(720, "video/avc", "avc1.64001f") shouldBe "720p · H.264"
        TrackSelectorHelper.formatVideoBadge(2160, "video/av01", "av01.0.12M.10") shouldBe "4K · AV1"
        TrackSelectorHelper.formatVideoBadge(0, null, null) shouldBe null

        OfflineDownloadTask.computeEtaSeconds(50_000_000L, 100_000_000L, 5_000_000L) shouldBe 10L
        OfflineDownloadTask.computeEtaSeconds(100_000_000L, 100_000_000L, 5_000_000L) shouldBe 0L
        OfflineDownloadTask.computeEtaSeconds(0L, 100_000_000L, 0L) shouldBe -1L
    }

    @Test
    fun `GPU CAS sharpening effect and embedded OP ED chapter marker parser work deterministically`() {
        CasSharpenEffect(1.8f).clampedSharpness shouldBe 1.0f
        CasSharpenEffect(-0.5f).clampedSharpness shouldBe 0.0f
        DonghuaFidelityEnhancer.buildEffects(FidelityPreset.CRISP_360P).any { it is CasSharpenEffect } shouldBe true
        DonghuaFidelityEnhancer.buildEffects(FidelityPreset.ORIGINAL).isEmpty() shouldBe true

        val parsed = ChapterMarkerSkipParser.parseNamedChapters(
            listOf(
                NamedChapterMarker("Prologue", 0L, 20_000L),
                NamedChapterMarker("片头 Opening", 20_000L, 105_000L),
                NamedChapterMarker("Main Battle", 105_000L, 1_320_000L),
                NamedChapterMarker("Ending Credits", 1_320_000L, 1_410_000L),
            ),
        )
        parsed.opWindow shouldBe LearnedOpWindow(startMs = 20_000L, skipSeconds = 85)
        parsed.edStartMs shouldBe 1_320_000L

        // Invalid or too-short chapter ranges are ignored safely
        val empty = ChapterMarkerSkipParser.parseNamedChapters(
            listOf(NamedChapterMarker("OP", 50_000L, 55_000L)),
        )
        empty.opWindow shouldBe null
    }

    @Test
    fun `CinemaAudioEngine maps DSP curves and safe loudness gain across hardware bands`() {
        CinemaAudioPreset.fromOrdinalSafe(99) shouldBe CinemaAudioPreset.STANDARD
        CinemaAudioPreset.STANDARD.next() shouldBe CinemaAudioPreset.VOICE
        CinemaAudioPreset.EPIC_OST.next() shouldBe CinemaAudioPreset.STANDARD

        // Loudness gain stacks preset + extra boost and clamps safely at +1100 mB
        CinemaAudioEngine.computeLoudnessGainMb(CinemaAudioPreset.STANDARD, false) shouldBe 0
        CinemaAudioEngine.computeLoudnessGainMb(CinemaAudioPreset.NIGHT, false) shouldBe 650
        CinemaAudioEngine.computeLoudnessGainMb(CinemaAudioPreset.NIGHT, true) shouldBe 1100

        // Voice preset boosts 1-4kHz dialogue and trims sub-bass
        CinemaAudioEngine.computeBandLevelMb(60, CinemaAudioPreset.VOICE) shouldBe -250
        CinemaAudioEngine.computeBandLevelMb(2000, CinemaAudioPreset.VOICE) shouldBe 350

        // Night mode attenuates low rumble and harsh treble while lifting vocals
        CinemaAudioEngine.computeBandLevelMb(80, CinemaAudioPreset.NIGHT) shouldBe -400
        CinemaAudioEngine.computeBandLevelMb(1500, CinemaAudioPreset.NIGHT) shouldBe 300
        CinemaAudioEngine.computeBandLevelMb(10000, CinemaAudioPreset.NIGHT) shouldBe -150

        // Epic OST lifts sub-bass and orchestral air
        CinemaAudioEngine.computeBandLevelMb(60, CinemaAudioPreset.EPIC_OST) shouldBe 350
        CinemaAudioEngine.computeBandLevelMb(8000, CinemaAudioPreset.EPIC_OST) shouldBe 300
    }

    @Test
    fun `PlaybackLoopController handles A-B scene loops, auto-swap, and frame-accurate stepping`() {
        val s1 = PlaybackLoopController.togglePoint(AbLoopState.Inactive, 45_000L, 1_200_000L)
        s1 shouldBe AbLoopState.MarkingA(45_000L)

        // Marking B earlier than A auto-swaps cleanly
        val s2 = PlaybackLoopController.togglePoint(s1, 30_000L, 1_200_000L)
        s2 shouldBe AbLoopState.Active(startMs = 30_000L, endMs = 45_000L)
        PlaybackLoopController.resolveLoopSeekTargetMs(s2, 44_900L) shouldBe null
        PlaybackLoopController.resolveLoopSeekTargetMs(s2, 45_000L) shouldBe 30_000L
        PlaybackLoopController.formatBadge(s2) shouldBe "LOOP 0:30-0:45"

        // Third tap clears loop
        PlaybackLoopController.togglePoint(s2, 35_000L, 1_200_000L) shouldBe AbLoopState.Inactive

        // Frame stepping computes exact 24fps (42ms) and 60fps (17ms) deltas and clamps bounds
        PlaybackLoopController.computeFrameStepMs(24f) shouldBe 42L
        PlaybackLoopController.computeFrameStepMs(60f) shouldBe 17L
        PlaybackLoopController.computeFrameStepMs(0f) shouldBe PlaybackLoopController.DEFAULT_FRAME_STEP_MS
        PlaybackLoopController.stepPositionMs(10_000L, 60_000L, 25f, true) shouldBe 10_040L
        PlaybackLoopController.stepPositionMs(10L, 60_000L, 25f, false) shouldBe 0L
    }

    @Test
    fun `FrameCaptureHelper sanitizes filenames and StreamDiagnosticsHelper formats telemetry`() {
        FrameCaptureHelper.buildCaptureFileName(
            seriesTitle = "Renegade Immortal (仙逆)!",
            episodeName = "Ep. 42: Nascent Soul",
            positionMs = 754_000L,
        ) shouldBe "XianStream_Renegade_Immortal_Ep_42_Nascent_Soul_12m34s.png"

        FrameCaptureHelper.buildCaptureFileName(null, "", -100L) shouldBe "XianStream_Donghua_Ep_0m00s.png"

        StreamDiagnosticsHelper.formatCodecName("video/hevc", "hvc1.1.6.L120") shouldBe "HEVC / H.265"
        StreamDiagnosticsHelper.formatCodecName("audio/mp4a-latm", "mp4a.40.2") shouldBe "AAC"
        StreamDiagnosticsHelper.formatBitrate(4_500_000) shouldBe "4.50 Mbps"
        StreamDiagnosticsHelper.formatBitrate(320_000) shouldBe "320 kbps"
        StreamDiagnosticsHelper.formatBitrate(-1) shouldBe "VBR / Auto"
        StreamDiagnosticsHelper.formatChannelLayout(6) shouldBe "Surround (5.1)"
        StreamDiagnosticsHelper.formatFps(23.976f) shouldBe "23.9"
        StreamDiagnosticsHelper.formatFps(60.0f) shouldBe "60"
    }

    @Test
    fun `ThermalCasGuard resolves thermal and battery-saver CAS throttling cleanly`() {
        val orig = ThermalCasGuard.resolveEffectivePreset(FidelityPreset.ORIGINAL, 4, true)
        orig.effectivePreset shouldBe FidelityPreset.ORIGINAL
        orig.throttled shouldBe false

        val normal = ThermalCasGuard.resolveEffectivePreset(FidelityPreset.CINEMA_VIVID, 0, false)
        normal.effectivePreset shouldBe FidelityPreset.CINEMA_VIVID
        normal.throttled shouldBe false

        val warm = ThermalCasGuard.resolveEffectivePreset(FidelityPreset.CINEMA_VIVID, 2, false)
        warm.effectivePreset shouldBe FidelityPreset.CRISP_360P
        warm.throttled shouldBe true
        warm.reason shouldBe "Warm Device"

        val severe = ThermalCasGuard.resolveEffectivePreset(FidelityPreset.CRISP_360P, 3, false)
        severe.effectivePreset shouldBe FidelityPreset.ORIGINAL
        severe.throttled shouldBe true
        severe.reason shouldBe "Thermal Guard"

        val battery = ThermalCasGuard.resolveEffectivePreset(FidelityPreset.CRISP_360P, 0, true)
        battery.effectivePreset shouldBe FidelityPreset.ORIGINAL
        battery.throttled shouldBe true
        battery.reason shouldBe "Battery Saver"
    }

    @Test
    fun `v5_5_2 resolution cap and stream quality mode stay bidirectionally synchronized`() {
        TrackSelectorHelper.syncResolutionCapForMode(StreamQualityMode.CINEMA_HIFI) shouldBe ResolutionCap.FHD_1080P
        TrackSelectorHelper.syncResolutionCapForMode(StreamQualityMode.SMOOTH_1MBPS) shouldBe ResolutionCap.SD_480P
        TrackSelectorHelper.syncResolutionCapForMode(StreamQualityMode.AUTO) shouldBe ResolutionCap.AUTO

        TrackSelectorHelper.syncModeForResolutionCap(ResolutionCap.FHD_1080P) shouldBe StreamQualityMode.CINEMA_HIFI
        TrackSelectorHelper.syncModeForResolutionCap(ResolutionCap.HD_720P) shouldBe StreamQualityMode.AUTO
        TrackSelectorHelper.syncModeForResolutionCap(ResolutionCap.SD_480P) shouldBe StreamQualityMode.SMOOTH_1MBPS
        TrackSelectorHelper.syncModeForResolutionCap(ResolutionCap.LITE_360P) shouldBe StreamQualityMode.SMOOTH_1MBPS
        TrackSelectorHelper.syncModeForResolutionCap(ResolutionCap.AUTO) shouldBe StreamQualityMode.AUTO
    }

    @Test
    fun `v5_5_2 chapter-marker ED start triggers Skip ED pill accurately`() {
        val durationMs = 1_440_000L // 24m
        val edStartMs = 1_300_000L // 21m40s (140s before end, earlier than default 90s window)

        // Before chapter ED marker -> hidden
        SmartSkipController.shouldShowSkipEdPill(1_295_000L, durationMs, true, edStartMs) shouldBe false
        // At chapter ED marker -> shown even though >90s remain
        SmartSkipController.shouldShowSkipEdPill(1_300_000L, durationMs, true, edStartMs) shouldBe true
        // Final 5 seconds -> hidden (tail guard)
        SmartSkipController.shouldShowSkipEdPill(1_436_000L, durationMs, true, edStartMs) shouldBe false
        // No next episode -> hidden
        SmartSkipController.shouldShowSkipEdPill(1_320_000L, durationMs, false, edStartMs) shouldBe false
        // Fallback without chapter marker -> default 90s window
        SmartSkipController.shouldShowSkipEdPill(1_300_000L, durationMs, true, null) shouldBe false
        SmartSkipController.shouldShowSkipEdPill(1_360_000L, durationMs, true, null) shouldBe true
    }

    @Test
    fun `v5_5_2 formatters remain strictly ASCII and dot-decimal under non-US locales`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            StreamDiagnosticsHelper.formatBitrate(4_500_000) shouldBe "4.50 Mbps"
            StreamDiagnosticsHelper.formatFps(23.976f) shouldBe "23.9"
            PlaybackLoopController.formatBadge(AbLoopState.Active(5_000L, 65_000L)) shouldBe "LOOP 0:05-1:05"
            FrameCaptureHelper.buildCaptureFileName("Soul Land", "Ep 1", 65_000L) shouldBe
                "XianStream_Soul_Land_Ep_1_1m05s.png"
        } finally {
            Locale.setDefault(previous)
        }
    }
}
