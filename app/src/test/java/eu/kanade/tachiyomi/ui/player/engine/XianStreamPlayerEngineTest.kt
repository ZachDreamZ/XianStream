package eu.kanade.tachiyomi.ui.player.engine

import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.Video
import io.kotest.matchers.shouldBe
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import java.io.File
import java.time.DayOfWeek
import java.time.ZoneOffset
import java.util.Locale
import kotlin.time.Instant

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
        FidelityPreset.CINEMA_VIVID.next() shouldBe FidelityPreset.DEBAND_CLEAN
        FidelityPreset.DEBAND_CLEAN.next() shouldBe FidelityPreset.ORIGINAL
        FidelityPreset.fromOrdinalSafe(99) shouldBe FidelityPreset.ORIGINAL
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
        TrackSelectorHelper.formatVideoBadge(1080, "video/hevc", "hvc1.1.6.L120") shouldBe "1080p · HEVC"
        TrackSelectorHelper.formatVideoBadge(720, "video/avc", "avc1.64001f") shouldBe "720p · H.264"
        TrackSelectorHelper.formatVideoBadge(2160, "video/av01", "av01.0.12M.10") shouldBe "4K · AV1"
        TrackSelectorHelper.formatVideoBadge(0, null, null) shouldBe null
        TrackSelectorHelper.formatVideoBadge(544, "video/avc", null, width = 1280) shouldBe "720p · H.264"
        TrackSelectorHelper.formatVideoBadge(804, null, null, width = 1920) shouldBe "1080p"
        TrackSelectorHelper.formatVideoBadge(480, null, null, width = 854) shouldBe "480p"
        TrackSelectorHelper.formatVideoBadge(480, null, null, width = 1280) shouldBe "480p"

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
    fun `invalid chapter timestamps cannot trigger automatic playback skips`() {
        val parsed = ChapterMarkerSkipParser.parseNamedChapters(
            listOf(
                NamedChapterMarker("Opening", -15_000L, 65_000L),
                NamedChapterMarker("Ending", Long.MIN_VALUE, Long.MIN_VALUE + 60_000L),
                NamedChapterMarker("OP", 180_000L, 120_000L),
                NamedChapterMarker("ED", 300_000L, 300_000L),
            ),
        )
        parsed.opWindow shouldBe null
        parsed.edStartMs shouldBe null

        val validAfterInvalid = ChapterMarkerSkipParser.parseNamedChapters(
            listOf(
                NamedChapterMarker("Opening", -15_000L, 65_000L),
                NamedChapterMarker("Ending", -10_000L, 80_000L),
                NamedChapterMarker("OP", 20_000L, 90_000L),
                NamedChapterMarker("ED", 1_200_000L, 1_260_000L),
            ),
        )
        validAfterInvalid.opWindow shouldBe LearnedOpWindow(startMs = 20_000L, skipSeconds = 70)
        validAfterInvalid.edStartMs shouldBe 1_200_000L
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

    @Test
    fun `v6_0 DonghuaScheduleHelper builds Continue Watching rail and Weekly Airing Calendar accurately`() {
        // 2026-12-07T12:00:00Z is Monday; 2026-12-09T12:00:00Z is Wednesday
        val mon = Instant.parse("2026-12-07T12:00:00Z")
        val wed = Instant.parse("2026-12-09T12:00:00Z")
        val older = Instant.parse("2026-12-01T12:00:00Z")

        val m1 = Manga.create().copy(id = 1L, title = "Renegade Immortal", status = SManga.ONGOING.toLong())
        val m2 = Manga.create().copy(id = 2L, title = "Swallowed Star", status = SManga.ONGOING.toLong())
        val m3 = Manga.create().copy(id = 3L, title = "Completed Show", status = SManga.COMPLETED.toLong())

        val items = listOf(
            LibraryManga(m1, listOf(0L), totalChapters = 100, readCount = 40, bookmarkCount = 0, wed, wed, wed),
            LibraryManga(m2, listOf(0L), totalChapters = 80, readCount = 80, bookmarkCount = 0, mon, mon, mon),
            LibraryManga(m3, listOf(0L), totalChapters = 24, readCount = 12, bookmarkCount = 0, older, older, older),
        )

        val cw = DonghuaScheduleHelper.buildContinueWatchingList(items, limit = 5)
        cw.size shouldBe 3
        // Unread items rank ahead of caught-up items, sorted by lastRead descending
        cw[0].libraryManga.id shouldBe 1L
        cw[0].nextEpisodeNumber shouldBe 41L
        cw[1].libraryManga.id shouldBe 3L
        cw[2].libraryManga.id shouldBe 2L

        val schedule = DonghuaScheduleHelper.buildWeeklyAiringSchedule(items, ZoneOffset.UTC)
        schedule.size shouldBe 7
        schedule.first { it.dayOfWeek == DayOfWeek.MONDAY }.entries.map { it.id } shouldBe listOf(2L)
        schedule.first { it.dayOfWeek == DayOfWeek.WEDNESDAY }.entries.map { it.id } shouldBe listOf(1L)
        schedule.first { it.dayOfWeek == DayOfWeek.FRIDAY }.entries.isEmpty() shouldBe true
    }

    @Test
    fun `v6_0 SceneBookmarkStore deduplicates, sorts, sanitizes, and round-trips scene bookmarks`() {
        val raw = listOf(
            SceneBookmark(id = 2L, episodeId = 7L, positionMs = 90_000L, label = "Boss|Fight\nEpic", createdAtMs = 2L),
            SceneBookmark(id = 1L, episodeId = 7L, positionMs = 15_000L, label = "Opening Clash", createdAtMs = 1L),
        )
        val encoded = SceneBookmarkStore.serialize(raw)
        val decoded = SceneBookmarkStore.deserialize(7L, encoded)
        decoded.size shouldBe 2
        decoded[0].positionMs shouldBe 15_000L
        decoded[1].label shouldBe "Boss Fight Epic"

        // Merging a bookmark within 1.5s replaces the nearby marker instead of duplicating
        val merged = SceneBookmarkStore.mergeBookmark(
            decoded,
            SceneBookmark(id = 3L, episodeId = 7L, positionMs = 15_800L, label = "Updated Clash", createdAtMs = 3L),
        )
        merged.size shouldBe 2
        merged[0].label shouldBe "Updated Clash"
    }

    @Test
    fun `v6_0 LocalCastProxyServer parses HTTP byte ranges and serves local files with 206 Partial Content`() {
        LocalCastProxyServer.parseByteRange("bytes=0-9", 100L) shouldBe (0L to 9L)
        LocalCastProxyServer.parseByteRange("bytes=50-", 100L) shouldBe (50L to 99L)
        LocalCastProxyServer.parseByteRange("bytes=-20", 100L) shouldBe (80L to 99L)
        LocalCastProxyServer.parseByteRange("invalid", 100L) shouldBe null
        LocalCastProxyServer.inferMimeType("https://cdn.example/video.m3u8?token=1") shouldBe
            "application/vnd.apple.mpegurl"

        val tmp = File.createTempFile("xianstream_cast_test", ".mp4")
        val payload = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".toByteArray(Charsets.US_ASCII)
        tmp.writeBytes(payload)
        val client = OkHttpClient()
        val server = LocalCastProxyServer(client)
        try {
            val session = server.startOrUpdate(tmp.toURI().toString(), null, bindHost = "127.0.0.1")
            val req = Request.Builder().url(session.streamUrl).header("Range", "bytes=0-9").build()
            client.newCall(req).execute().use { resp ->
                resp.code shouldBe 206
                resp.header("Content-Range") shouldBe "bytes 0-9/${payload.size}"
                resp.body.string() shouldBe "0123456789"
            }
            // Wrong token returns 404
            val badUrl = session.streamUrl.replace(session.token, "wrongtoken00")
            client.newCall(Request.Builder().url(badUrl).build()).execute().use { resp ->
                resp.code shouldBe 404
            }
        } finally {
            server.stop()
            tmp.delete()
        }
    }

    @Test
    fun `v6_0 SubtitleEdgeStyle, Night Dimmer, and subtitle vertical padding cycle deterministically`() {
        SubtitleEdgeStyle.OUTLINE.next() shouldBe SubtitleEdgeStyle.DROP_SHADOW
        SubtitleEdgeStyle.DROP_SHADOW.next() shouldBe SubtitleEdgeStyle.CLEAN
        SubtitleEdgeStyle.CLEAN.next() shouldBe SubtitleEdgeStyle.OUTLINE
        SubtitleEdgeStyle.fromOrdinalSafe(99) shouldBe SubtitleEdgeStyle.OUTLINE

        TrackSelectorHelper.nextNightDimmerPercent(0) shouldBe 25
        TrackSelectorHelper.nextNightDimmerPercent(25) shouldBe 45
        TrackSelectorHelper.nextNightDimmerPercent(45) shouldBe 65
        TrackSelectorHelper.nextNightDimmerPercent(65) shouldBe 0

        TrackSelectorHelper.nextSubtitlePaddingPercent(8) shouldBe 14
        TrackSelectorHelper.nextSubtitlePaddingPercent(14) shouldBe 20
        TrackSelectorHelper.nextSubtitlePaddingPercent(20) shouldBe 5
        TrackSelectorHelper.nextSubtitlePaddingPercent(5) shouldBe 8
    }

    @Test
    fun `v6_1 PlayerGestureHelper locks drag axis, accumulates double-tap, and computes speed-adjusted finish clock`() {
        // Axis lock prevents horizontal/vertical gesture crosstalk
        PlayerGestureHelper.lockDragAxis(10f, 8f, 100f, 1000f) shouldBe DragGestureAxis.NONE
        PlayerGestureHelper.lockDragAxis(40f, 10f, 100f, 1000f) shouldBe DragGestureAxis.HORIZONTAL_SEEK
        PlayerGestureHelper.lockDragAxis(10f, -45f, 200f, 1000f) shouldBe DragGestureAxis.LEFT_BRIGHTNESS
        PlayerGestureHelper.lockDragAxis(10f, 45f, 800f, 1000f) shouldBe DragGestureAxis.RIGHT_VOLUME

        // Horizontal swipe seek: half-screen right adds +45s, clamped cleanly to duration
        PlayerGestureHelper.computeHorizontalSeekTargetMs(60_000L, 500f, 1000f, 300_000L) shouldBe 105_000L
        PlayerGestureHelper.computeHorizontalSeekTargetMs(10_000L, -500f, 1000f, 300_000L) shouldBe 0L

        // Accumulating double-tap stacks within 850ms and resets on direction change or expiry
        val t1 = PlayerGestureHelper.computeAccumulatedDoubleTapMs(0L, 0L, 1_000L, isForward = true)
        t1 shouldBe 10_000L
        val t2 = PlayerGestureHelper.computeAccumulatedDoubleTapMs(t1, 1_000L, 1_400L, isForward = true)
        t2 shouldBe 20_000L
        val t3 = PlayerGestureHelper.computeAccumulatedDoubleTapMs(t2, 1_400L, 1_600L, isForward = false)
        t3 shouldBe -10_000L
        val t4 = PlayerGestureHelper.computeAccumulatedDoubleTapMs(t2, 1_400L, 3_000L, isForward = true)
        t4 shouldBe 10_000L

        // Warm Eye-Care filter cycles cleanly
        WarmFilterPreset.OFF.next() shouldBe WarmFilterPreset.WARM_EYE_CARE
        WarmFilterPreset.WARM_EYE_CARE.next() shouldBe WarmFilterPreset.AMBER_NIGHT
        WarmFilterPreset.AMBER_NIGHT.next() shouldBe WarmFilterPreset.OFF
        WarmFilterPreset.fromOrdinalSafe(99) shouldBe WarmFilterPreset.OFF

        // Live status strip adjusts episode finish clock for 2.0x playback speed
        val baseMs = Instant.parse("2026-12-11T13:00:00Z").toEpochMilliseconds()
        PlayerGestureHelper.formatLiveStatusStrip(
            nowEpochMs = baseMs,
            batteryPercent = 84,
            remainingMs = 20 * 60_000L,
            playbackSpeed = 2.0f,
            zoneId = ZoneOffset.UTC,
        ) shouldBe "13:00 · 84% · Ends 13:10"
    }

    @Test
    fun `v6_1_1 quality picker resolution matching, 60fps badge, and refresh selector work deterministically`() {
        // Video format badge includes live FPS when available
        TrackSelectorHelper.formatVideoBadge(1080, "video/hevc", "hvc1.1.6.L120", 60.0f) shouldBe
            "1080p · 60fps · HEVC"
        TrackSelectorHelper.formatVideoBadge(720, "video/avc", "avc1.64001f", 24.0f) shouldBe
            "720p · 24fps · H.264"

        // Multi-source Video resolution & 60fps matching
        val sources = listOf(
            Video("u1", "1080p - Server A", "u1"),
            Video("u2", "1080p 60fps - Server B", "u2"),
            Video("u3", "720p Smooth", "u3"),
            Video("u4", "480p Saver", "u4"),
        )
        TrackSelectorHelper.findBestVideoIndexForCap(sources, ResolutionCap.FHD_1080P, prefer60Fps = true) shouldBe 1
        TrackSelectorHelper.findBestVideoIndexForCap(sources, ResolutionCap.HD_720P, prefer60Fps = true) shouldBe 2
        TrackSelectorHelper.findBestVideoIndexForCap(sources, ResolutionCap.SD_480P, prefer60Fps = false) shouldBe 3
        TrackSelectorHelper.isSixtyFpsLabel("1080p 60fps - Server B") shouldBe true
        TrackSelectorHelper.isSixtyFpsLabel("720p Smooth") shouldBe false

        // Display refresh rate selection for 60 FPS & Max Hz modes
        val rates = listOf(60.0f, 90.0f, 120.0f)
        TrackSelectorHelper.selectBestRefreshRateHz(rates, FpsPreferenceMode.AUTO) shouldBe null
        TrackSelectorHelper.selectBestRefreshRateHz(rates, FpsPreferenceMode.SMOOTH_60) shouldBe 60.0f
        TrackSelectorHelper.selectBestRefreshRateHz(rates, FpsPreferenceMode.HIGH_REFRESH) shouldBe 120.0f
        TrackSelectorHelper.selectBestRefreshRateHz(listOf(90.0f, 120.0f), FpsPreferenceMode.SMOOTH_60) shouldBe 120.0f

        FpsPreferenceMode.AUTO.next() shouldBe FpsPreferenceMode.SMOOTH_60
        FpsPreferenceMode.SMOOTH_60.next() shouldBe FpsPreferenceMode.HIGH_REFRESH
        FpsPreferenceMode.HIGH_REFRESH.next() shouldBe FpsPreferenceMode.AUTO
        FpsPreferenceMode.fromOrdinalSafe(99) shouldBe FpsPreferenceMode.SMOOTH_60
    }

    @Test
    fun `v6_2 auto-failover, Bluetooth sync, SRT shifting, de-band shader, and series profiles work cleanly`() {
        // 1. Auto-Failover Mirror Switching picks highest-quality untried mirror and detects 8s stalls
        val mirrors = listOf(
            Video("m1", "1080p - Server A", "m1"),
            Video("m2", "720p - Server B", "m2"),
            Video("m3", "1080p 60fps - Server C", "m3"),
        )
        val fail1 = MirrorFailoverController.pickNextHealthyMirror(mirrors, 0, emptySet(), "Error 2004")
        fail1?.nextIndex shouldBe 2
        fail1?.nextQuality shouldBe "1080p 60fps - Server C"

        val fail2 = MirrorFailoverController.pickNextHealthyMirror(mirrors, 2, setOf(0), "8s Stall")
        fail2?.nextIndex shouldBe 1

        MirrorFailoverController.pickNextHealthyMirror(mirrors, 1, setOf(0, 2), "8s Stall") shouldBe null
        MirrorFailoverController.shouldTriggerStallFailover(true, 7_999L, 3, 0) shouldBe false
        MirrorFailoverController.shouldTriggerStallFailover(true, 8_000L, 3, 0) shouldBe true
        MirrorFailoverController.shouldTriggerStallFailover(true, 8_000L, 3, 2) shouldBe false

        // 2. Bluetooth Audio Sync & SRT/VTT Subtitle Timing Offset
        SyncOffsetController.stepAudioOffsetMs(0, -4) shouldBe -100
        SyncOffsetController.stepAudioOffsetMs(-500, -1) shouldBe -500
        SyncOffsetController.stepSubtitleOffsetMs(0, 5) shouldBe 500
        SyncOffsetController.formatOffsetBadge("BT Sync", -150) shouldBe "BT Sync: -150ms"
        SyncOffsetController.formatOffsetBadge("Sub", 1200) shouldBe "Sub: +1.2s"
        SyncOffsetController.formatOffsetBadge("Sub", 0) shouldBe "Sub: 0ms"

        val sampleSrt = "1\n00:00:01,500 --> 00:00:03,000\nHello Daoist\n"
        SyncOffsetController.shiftSrtOrVttContent(sampleSrt, 500) shouldBe
            "1\n00:00:02,000 --> 00:00:03,500\nHello Daoist\n"
        SyncOffsetController.shiftSrtOrVttContent(sampleSrt, -2_000) shouldBe
            "1\n00:00:00,000 --> 00:00:01,000\nHello Daoist\n"

        // 3. De-Band & Dark-Scene Denoise GLSL Effect
        DebandDenoiseEffect(1.5f).clampedStrength shouldBe 1.0f
        DebandDenoiseEffect(-0.2f).clampedStrength shouldBe 0.0f
        DonghuaFidelityEnhancer.buildEffects(FidelityPreset.DEBAND_CLEAN)
            .any { it is DebandDenoiseEffect } shouldBe true
        DonghuaFidelityEnhancer.buildEffects(FidelityPreset.CRISP_360P).any { it is DebandDenoiseEffect } shouldBe true

        // 4. Per-Series Watch Profile round-trip
        val profile = SeriesWatchProfile(
            mangaId = 77L,
            preferredQualityHint = "1080p 60fps|Server B",
            playbackSpeed = 1.25f,
            skipIntroSeconds = 110,
            subtitleOffsetMs = -300,
            preferredAudioLabel = "Chinese",
            preferredSubtitleLabel = "English",
        )
        val encoded = SeriesWatchProfileStore.serialize(profile)
        val decoded = SeriesWatchProfileStore.deserialize(77L, encoded)
        decoded?.preferredQualityHint shouldBe "1080p 60fps Server B"
        decoded?.playbackSpeed shouldBe 1.25f
        decoded?.skipIntroSeconds shouldBe 110
        decoded?.subtitleOffsetMs shouldBe -300
        decoded?.preferredAudioLabel shouldBe "Chinese"
        decoded?.preferredSubtitleLabel shouldBe "English"
    }

    @Test
    fun `v6_3 color studio, dual subs, OP-ED markers, resilience guards, and watch stats work`() {
        // 1. Cinema Color Studio GLSL shader & effect chaining
        CinemaColorPreset.STANDARD.next() shouldBe CinemaColorPreset.XIANXIA_VIVID
        CinemaColorPreset.SHADOW_LIFT.next() shouldBe CinemaColorPreset.STANDARD
        CinemaColorPreset.fromOrdinalSafe(99) shouldBe CinemaColorPreset.STANDARD
        val colorFx = CinemaColorEffect(shadowLift = 0.9f, contrast = 2.0f, saturation = 0.1f, warmth = -0.5f)
        colorFx.clampedShadowLift shouldBe 0.35f
        colorFx.clampedContrast shouldBe 1.40f
        colorFx.clampedSaturation shouldBe 0.60f
        colorFx.clampedWarmth shouldBe -0.15f
        DonghuaFidelityEnhancer.buildEffects(FidelityPreset.ORIGINAL, CinemaColorPreset.XIANXIA_VIVID)
            .any { it is CinemaColorEffect } shouldBe true
        DonghuaFidelityEnhancer.buildEffects(FidelityPreset.ORIGINAL, CinemaColorPreset.STANDARD)
            .isEmpty() shouldBe true

        // 2. Dual-Language Subtitles SRT/VTT parsing & offset-aware binary search
        val rawSubs = """
            1
            00:00:01,000 --> 00:00:03,500
            <i>道友请留步</i>

            2
            00:00:05.000 --> 00:00:08.000
            {\an8}Fellow Daoist, hold on!
        """.trimIndent()
        val cues = DualSubtitleController.parseSrtOrVtt(rawSubs)
        cues.size shouldBe 2
        DualSubtitleController.findActiveCueText(cues, 2_000L, offsetMs = 0) shouldBe "道友请留步"
        DualSubtitleController.findActiveCueText(cues, 4_000L, offsetMs = 0) shouldBe null
        DualSubtitleController.findActiveCueText(cues, 5_500L, offsetMs = 500) shouldBe "Fellow Daoist, hold on!"

        // 3. Custom Per-Series OP/ED markers round-trip & LearnedOpWindow conversion
        val markerProfile = SeriesWatchProfile(
            mangaId = 99L,
            customOpStartMs = 30_000L,
            customOpEndMs = 115_000L,
            customEdStartMs = 1_280_000L,
        )
        val markerDecoded = SeriesWatchProfileStore.deserialize(99L, SeriesWatchProfileStore.serialize(markerProfile))
        markerDecoded?.toLearnedOpWindow() shouldBe LearnedOpWindow(startMs = 30_000L, skipSeconds = 85)
        markerDecoded?.customEdStartMs shouldBe 1_280_000L

        // 4. Playback Resilience Guards (Auto-Reconnect & Background Audio)
        PlaybackResilienceController.shouldAutoReconnect(false, true, false, 3_000L) shouldBe true
        PlaybackResilienceController.shouldAutoReconnect(false, true, false, 1_000L) shouldBe false
        PlaybackResilienceController.shouldAutoReconnect(true, true, false, 5_000L) shouldBe false
        PlaybackResilienceController.shouldPauseOnBackground(false, false) shouldBe true
        PlaybackResilienceController.shouldPauseOnBackground(false, true) shouldBe false
        PlaybackResilienceController.shouldPauseOnBackground(true, false) shouldBe false

        // 5. Watch Stats & Cultivation Realm progression
        val s0 = WatchStatsSnapshot()
        val s1 = WatchStatsStore.applySession(s0, 6 * 3_600_000L, completedEpisode = true, todayIso = "2026-12-10")
        s1.episodesCompleted shouldBe 1
        s1.currentStreakDays shouldBe 1
        // Session delta clamped safely at 4h per call
        s1.totalWatchMs shouldBe 4 * 3_600_000L
        s1.realm shouldBe CultivationRealm.QI_CONDENSATION

        val s2 = WatchStatsStore.applySession(s1, 2 * 3_600_000L, completedEpisode = true, todayIso = "2026-12-11")
        s2.currentStreakDays shouldBe 2
        s2.episodesCompleted shouldBe 2
        s2.realm shouldBe CultivationRealm.FOUNDATION
        s2.formattedHours() shouldBe "6.0h"
    }

    @Test
    fun `v6_3_1 player bug-fix invariants prevent HFR quality clobber, scrub lock, mediaId drift, and HUD overlap`() {
        // 1. pickAutoHfrTrack never overwrites a manual video track selection and obeys resolutionCap
        val tracks = listOf(
            VideoTrackOption(0, 0, 1920, 1080, 60f, 5_000_000, "1080p 60fps", false),
            VideoTrackOption(0, 1, 1920, 1080, 30f, 3_500_000, "1080p", true),
            VideoTrackOption(0, 2, 1280, 720, 60f, 2_500_000, "720p 60fps", false),
            VideoTrackOption(0, 3, 854, 480, 30f, 900_000, "480p", false),
        )
        // Manual override active -> must return null so user's chosen track is never overwritten
        TrackSelectorHelper.pickAutoHfrTrack(tracks, 1080, hasManualVideoOverride = true) shouldBe null
        // Adaptive mode + no cap -> picks 1080p 60fps matching current height
        TrackSelectorHelper.pickAutoHfrTrack(tracks, 1080, hasManualVideoOverride = false)?.height shouldBe 1080
        // Adaptive mode + 720p cap -> picks 720p 60fps, never upgrades to 1080p 60fps
        TrackSelectorHelper.pickAutoHfrTrack(
            tracks,
            1080,
            hasManualVideoOverride = false,
            maxAllowedHeight = ResolutionCap.HD_720P.maxHeight,
        )?.height shouldBe 720
        // Adaptive mode + 480p cap (no 480p 60fps track) -> returns null instead of breaking cap
        TrackSelectorHelper.pickAutoHfrTrack(
            tracks,
            480,
            hasManualVideoOverride = false,
            maxAllowedHeight = ResolutionCap.SD_480P.maxHeight,
        ) shouldBe null

        // 2. Controls never auto-hide while the user is actively scrubbing the seekbar
        PlaybackResilienceController.shouldAutoHideControls(
            controlsVisible = true,
            isPlaying = true,
            anySheetOpen = false,
            isScrubbing = true,
        ) shouldBe false
        PlaybackResilienceController.shouldAutoHideControls(
            controlsVisible = true,
            isPlaying = true,
            anySheetOpen = false,
            isScrubbing = false,
        ) shouldBe true

        // 3. Dual-language secondary subtitle clears top bar and gesture toast banner
        PlaybackResilienceController.computeDualSubTopPaddingDp(false, false, false) shouldBe 14
        PlaybackResilienceController.computeDualSubTopPaddingDp(true, false, false) shouldBe 96
        PlaybackResilienceController.computeDualSubTopPaddingDp(true, false, true) shouldBe 104
        PlaybackResilienceController.computeDualSubTopPaddingDp(true, true, false) shouldBe 14
    }

    @Test
    fun `subtitle normalization maps Dailymotion localized labels and never yields blank pills`() {
        val cases = listOf(
            "Français" to Triple("fr", "French", false),
            "Español" to Triple("es", "Spanish", false),
            "Português" to Triple("pt", "Portuguese", false),
            "Русский язык" to Triple("ru", "Russian", false),
            "Türkçe" to Triple("tr", "Turkish", false),
            "Polski" to Triple("pl", "Polish", false),
            "العربية" to Triple("ar", "Arabic", false),
            "বাংলা" to Triple("bn", "Bengali", false),
            "فارسى" to Triple("fa", "Persian", false),
            "Bahasa Indonesia" to Triple("id", "Indonesian", false),
            "in" to Triple("id", "Indonesian", false),
            "tiếng việt (autogenerated)" to Triple("vi", "Vietnamese (Auto)", false),
            "vi-auto" to Triple("vi", "Vietnamese (Auto)", false),
            "English (autogenerated)" to Triple("en", "English (Auto)", true),
            "en-auto_2" to Triple("en", "English (Auto)", true),
            "en-US" to Triple("en", "English", true),
            "eng" to Triple("en", "English", true),
            "sv" to Triple("sv", "Swedish", false),
        )
        for ((raw, expected) in cases) {
            val meta = TrackSelectorHelper.normalizeSubtitleMeta(rawLanguage = raw, fallbackIndex = 1)
            meta.languageCode shouldBe expected.first
            meta.label shouldBe expected.second
            meta.isEnglish shouldBe expected.third
        }

        // HLS ASSOC-LANGUAGE="en" exposes null language and label="English (autogenerated)"
        val hlsAutoEn = TrackSelectorHelper.normalizeSubtitleMeta(
            rawLanguage = null,
            rawLabel = "English (autogenerated)",
            fallbackIndex = 1,
        )
        hlsAutoEn.languageCode shouldBe "en"
        hlsAutoEn.label shouldBe "English (Auto)"
        hlsAutoEn.isEnglish shouldBe true
        hlsAutoEn.isAutoGenerated shouldBe true

        // Distinct qualifiers survive without repeating language names; generic/und tokens never go blank
        TrackSelectorHelper.normalizeSubtitleMeta("en", "English (SDH)").label shouldBe "English (SDH)"
        TrackSelectorHelper.normalizeSubtitleMeta("en", "Signs & Songs").label shouldBe "English (Signs & Songs)"
        TrackSelectorHelper.normalizeSubtitleMeta("fr", "Français").label shouldBe "French"
        TrackSelectorHelper.normalizeSubtitleMeta("und", null, fallbackIndex = 3).label shouldBe "Sub 3"
        TrackSelectorHelper.normalizeSubtitleMeta("", "", fallbackIndex = 2).label shouldBe "Sub 2"
        TrackSelectorHelper.normalizeSubtitleMeta("Sub", null, fallbackIndex = 1).let { meta ->
            meta.languageCode shouldBe null
            meta.label shouldBe "Sub"
            meta.isEnglish shouldBe false
        }
    }

    @Test
    fun `subtitle default selection prefers English and never forces foreign tracks over hardsubs`() {
        // Multi-language list with English after Indonesian -> picks English
        TrackSelectorHelper.pickDefaultSubtitleIndex(
            listOf("Bahasa Indonesia", "Français", "English"),
        ) shouldBe 2

        // Human English beats auto-generated English regardless of order
        TrackSelectorHelper.pickDefaultSubtitleIndex(
            listOf("English (autogenerated)", "Français", "English"),
        ) shouldBe 2

        // Auto-generated English still wins over non-English tracks when no human English exists
        TrackSelectorHelper.pickDefaultSubtitleIndex(
            listOf("Français", "English (autogenerated)", "Español"),
        ) shouldBe 1

        // Anime4i hardsubbed episode with only Vietnamese auto-subs -> returns null (keep off)
        TrackSelectorHelper.pickDefaultSubtitleIndex(
            listOf("tiếng việt (autogenerated)"),
        ) shouldBe null

        // DonghuaStream scraped list with 10 non-English tracks -> returns null
        TrackSelectorHelper.pickDefaultSubtitleIndex(
            listOf("Français", "Español", "Bahasa Indonesia", "العربية"),
        ) shouldBe null

        // Single generic local/offline sidecar ("Sub") still defaults on when allowSingleGenericFallback = true
        TrackSelectorHelper.pickDefaultSubtitleIndex(
            listOf("Sub"),
            allowSingleGenericFallback = true,
        ) shouldBe 0
        // Single known foreign offline sidecar ("vi-auto") does NOT default on
        TrackSelectorHelper.pickDefaultSubtitleIndex(
            listOf("vi-auto"),
            allowSingleGenericFallback = true,
        ) shouldBe null
    }

    @Test
    fun `subtitle deduplication and auto-selection policy handle HLS duplicates and user overrides`() {
        val dupTracks = listOf(
            MediaTrackOption(0, 0, "French", isSelected = false, trackType = 3, languageCode = "fr"),
            MediaTrackOption(
                1,
                0,
                "English (Auto)",
                isSelected = false,
                trackType = 3,
                languageCode = "en",
                isEnglish = true,
                isAutoGenerated = true,
            ),
            MediaTrackOption(2, 0, "French", isSelected = true, trackType = 3, languageCode = "fr"),
            MediaTrackOption(
                3,
                0,
                "English",
                isSelected = false,
                trackType = 3,
                languageCode = "en",
                isEnglish = true,
                isAutoGenerated = false,
            ),
        )
        val deduped = TrackSelectorHelper.deduplicateSubtitleTracks(dupTracks)
        deduped.map { it.label } shouldBe listOf("English", "English (Auto)", "French")
        deduped.first { it.label == "French" }.isSelected shouldBe true

        // Auto-selection prefers human English over selected French when user has not manually chosen
        TrackSelectorHelper.resolveAutoSubtitleSelection(
            tracks = dupTracks,
            subtitlesEnabled = true,
            hasUserChoice = false,
        ) shouldBe SubtitleAutoSelection.SelectTrack(dupTracks[3])

        // Respects manual user override and subtitles-off toggle
        TrackSelectorHelper.resolveAutoSubtitleSelection(
            tracks = dupTracks,
            subtitlesEnabled = true,
            hasUserChoice = true,
        ) shouldBe SubtitleAutoSelection.KeepCurrent
        TrackSelectorHelper.resolveAutoSubtitleSelection(
            tracks = dupTracks,
            subtitlesEnabled = false,
            hasUserChoice = false,
        ) shouldBe SubtitleAutoSelection.KeepCurrent

        // Suppresses auto-selected non-English track when no English track is available
        val foreignOnly = listOf(
            MediaTrackOption(0, 0, "Vietnamese (Auto)", isSelected = true, trackType = 3, languageCode = "vi"),
        )
        TrackSelectorHelper.resolveAutoSubtitleSelection(
            tracks = foreignOnly,
            subtitlesEnabled = true,
            hasUserChoice = false,
        ) shouldBe SubtitleAutoSelection.SuppressNonEnglish

        // Keeps generic single local track (languageCode == null)
        val genericLocal = listOf(
            MediaTrackOption(0, 0, "Sub", isSelected = true, trackType = 3, languageCode = null),
        )
        TrackSelectorHelper.resolveAutoSubtitleSelection(
            tracks = genericLocal,
            subtitlesEnabled = true,
            hasUserChoice = false,
        ) shouldBe SubtitleAutoSelection.KeepCurrent
    }
}
