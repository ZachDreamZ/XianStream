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
}
