package eu.kanade.tachiyomi.ui.player.engine

import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import eu.kanade.tachiyomi.data.track.myanimelist.dto.MALListItem
import eu.kanade.tachiyomi.data.track.myanimelist.dto.MALManga
import eu.kanade.tachiyomi.data.track.myanimelist.getStatus
import eu.kanade.tachiyomi.data.track.myanimelist.toMyAnimeListStatus
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Empirical regression tests for XianStream v6.4:
 * - Native Anime/Donghua MyAnimeList DTOs & status mapping
 * - AniSkip v2 JSON parsing & cache codec
 * - OfflineVideoExporter filename sanitization & naming
 * - Pure-Kotlin ASS/SSA v4+ styled subtitle parser & cue resolution
 */
class DonghuaV64UpgradeTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `MyAnimeList anime status mapping uses watching and plan_to_watch with legacy fallback`() {
        val watchingTrack = Track.create(1L).apply { status = MyAnimeList.READING }
        val planTrack = Track.create(1L).apply { status = MyAnimeList.PLAN_TO_READ }
        val rewatchTrack = Track.create(1L).apply { status = MyAnimeList.REREADING }

        assertEquals("watching", watchingTrack.toMyAnimeListStatus())
        assertEquals("plan_to_watch", planTrack.toMyAnimeListStatus())
        assertEquals("watching", rewatchTrack.toMyAnimeListStatus())

        assertEquals(MyAnimeList.READING, getStatus("watching"))
        assertEquals(MyAnimeList.PLAN_TO_READ, getStatus("plan_to_watch"))
        // Legacy fallback stays safe
        assertEquals(MyAnimeList.READING, getStatus("reading"))
        assertEquals(MyAnimeList.PLAN_TO_READ, getStatus("plan_to_read"))
    }

    @Test
    fun `MyAnimeList anime DTOs deserialize num_episodes, num_episodes_watched, and studios`() {
        val searchPayload = """
            {
              "id": 51916,
              "title": "Xian Ni",
              "num_episodes": 76,
              "mean": 8.42,
              "status": "currently_airing",
              "media_type": "ona",
              "start_date": "2023-09-25",
              "studios": [{"id": 123, "name": "BUILD DREAM"}]
            }
        """.trimIndent()
        val parsedSearch = json.decodeFromString<MALManga>(searchPayload)
        assertEquals(51916L, parsedSearch.id)
        assertEquals(76L, parsedSearch.numEpisodes)
        assertEquals(listOf("BUILD DREAM"), parsedSearch.studios.map { it.name })

        val listPayload = """
            {
              "num_episodes": 76,
              "my_list_status": {
                "is_rewatching": false,
                "status": "watching",
                "num_episodes_watched": 42,
                "score": 9
              }
            }
        """.trimIndent()
        val parsedList = json.decodeFromString<MALListItem>(listPayload)
        assertEquals(76L, parsedList.numEpisodes)
        assertEquals(42.0, parsedList.myListStatus?.numEpisodesWatched)
        assertEquals("watching", parsedList.myListStatus?.status)
    }

    @Test
    fun `AniSkipClient parses valid OP and ED intervals and rejects invalid or empty payloads`() {
        val validJson = """
            {
              "found": true,
              "results": [
                {
                  "interval": {"startTime": 12.5, "endTime": 102.5},
                  "skipType": "op",
                  "episodeLength": 1200.0
                },
                {
                  "interval": {"startTime": 1105.0, "endTime": 1195.0},
                  "skipType": "ed",
                  "episodeLength": 1200.0
                }
              ]
            }
        """.trimIndent()

        val parsed = AniSkipClient.parseSkipTimesJson(validJson)
        assertTrue(parsed.hasAny)
        assertNotNull(parsed.op)
        assertEquals(12_500L, parsed.op?.startMs)
        assertEquals(102_500L, parsed.op?.endMs)
        assertEquals(90, parsed.op?.durationSeconds)
        assertEquals(1_105_000L, parsed.ed?.startMs)
        assertEquals(1_195_000L, parsed.ed?.endMs)

        // Cache round-trip
        val encoded = AniSkipClient.encodeCachedEntry(parsed)
        val decoded = AniSkipClient.decodeCachedEntry(encoded)
        assertEquals(parsed, decoded)

        // Not found / malformed
        assertFalse(AniSkipClient.parseSkipTimesJson("""{"found":false,"results":[]}""").hasAny)
        assertFalse(AniSkipClient.parseSkipTimesJson("not-json").hasAny)
        assertFalse(
            AniSkipClient.parseSkipTimesJson(
                """{"found":true,"results":[{"interval":{"startTime":100,"endTime":50},"skipType":"op"}]}""",
            ).hasAny,
        )
    }

    @Test
    fun `OfflineVideoExporter sanitizes illegal filename characters and preserves valid extension`() {
        assertEquals(
            "Renegade Immortal - Ep 42 Nascent Soul.mp4",
            OfflineVideoExporter.buildExportFileName(
                seriesTitle = "Renegade: Immortal / 仙逆?",
                episodeName = "Ep 42: Nascent*Soul",
                sourceExtension = ".MP4",
            ).replace(" 仙逆", ""),
        )
        val tsExport = OfflineVideoExporter.buildExportFileName(
            seriesTitle = "Swallowed Star",
            episodeName = "Swallowed Star Episode 120",
            sourceExtension = "ts",
        )
        assertEquals("Swallowed Star Episode 120.ts", tsExport)
        val fallbackExt = OfflineVideoExporter.buildExportFileName(
            seriesTitle = "???",
            episodeName = "///",
            sourceExtension = "exe",
        )
        assertTrue(fallbackExt.endsWith(".mp4"))
    }

    @Test
    fun `AssSubtitleParser parses PlayRes, V4+ styles, BGR colors, pos(x,y), alignment, and strips drawings`() {
        val sampleAss = """
            [Script Info]
            Title: Xian Ni Ep 1
            PlayResX: 1280
            PlayResY: 720

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: Default,Arial,44,&H00FFFFFF,&H000000FF,&H00000000,&H80000000,0,0,0,0,100,100,0,0,1,2,0,2,10,10,20,1
            Style: Sign,Arial,36,&H0000D7FF,&H000000FF,&H00101010,&H80000000,-1,0,0,0,100,100,0,0,1,2,0,8,10,10,10,1

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:05.00,0:00:09.50,Default,,0,0,0,,{\i1}Wang Lin,{\i0} step forward!\NDo not falter.
            Dialogue: 0,0:00:06.00,0:00:09.00,Sign,,0,0,0,,{\an8\pos(640,144)\c&H006AC0E8&}Heng Yue Sect
            Dialogue: 0,0:00:07.00,0:00:08.00,Sign,,0,0,0,,{\p1}m 0 0 l 100 0 100 100 0 100
        """.trimIndent()

        assertTrue(AssSubtitleParser.isAssContent(sampleAss))
        val doc = AssSubtitleParser.parse(sampleAss)
        assertEquals(1280, doc.playResX)
        assertEquals(720, doc.playResY)
        // Vector drawing line (\p1) must be excluded, leaving 2 text cues
        assertEquals(2, doc.cues.size)

        val dialogue = doc.cues[0]
        assertEquals(5_000L, dialogue.startMs)
        assertEquals(9_500L, dialogue.endMs)
        assertEquals("Wang Lin, step forward!\nDo not falter.", dialogue.text)
        assertEquals(2, dialogue.alignment)
        assertNull(dialogue.posXFraction)

        val sign = doc.cues[1]
        assertEquals("Heng Yue Sect", sign.text)
        assertEquals(8, sign.alignment)
        assertTrue(sign.bold)
        assertEquals(0.5f, sign.posXFraction!!, 0.001f)
        assertEquals(0.2f, sign.posYFraction!!, 0.001f)
        // &H006AC0E8& (BGR: B=6A, G=C0, R=E8) -> ARGB 0xFFE8C06A
        assertEquals(0xFFE8C06AL, sign.primaryColorArgb)

        // Both cues active at 7.0s
        val activeAt7s = AssSubtitleParser.resolveActiveCues(doc.cues, positionMs = 7_000L, offsetMs = 0L)
        assertEquals(2, activeAt7s.size)

        // DualSubtitleController also seamlessly parses ASS content
        val dualCues = DualSubtitleController.parseSrtOrVtt(sampleAss)
        assertEquals(2, dualCues.size)
        assertEquals("Heng Yue Sect", dualCues[1].text)
    }

    @Test
    fun `AssSubtitleParser does not render 0ms cues early under positive delay and SyncOffsetController shifts ASS`() {
        val zeroStartAss = """
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:00.00,0:00:03.00,Default,,0,0,0,,Opening Title
        """.trimIndent()
        val doc = AssSubtitleParser.parse(zeroStartAss)
        assertEquals(1, doc.cues.size)

        // Positive +1000ms delay: cue must stay hidden at 0ms, 500ms, 999ms and appear at 1000ms
        assertTrue(AssSubtitleParser.resolveActiveCues(doc.cues, positionMs = 0L, offsetMs = 1_000L).isEmpty())
        assertTrue(AssSubtitleParser.resolveActiveCues(doc.cues, positionMs = 500L, offsetMs = 1_000L).isEmpty())
        assertTrue(AssSubtitleParser.resolveActiveCues(doc.cues, positionMs = 999L, offsetMs = 1_000L).isEmpty())
        assertEquals(1, AssSubtitleParser.resolveActiveCues(doc.cues, positionMs = 1_000L, offsetMs = 1_000L).size)

        // SyncOffsetController.shiftAssContent shifts Dialogue timestamps accurately
        val shifted = SyncOffsetController.shiftAssContent(zeroStartAss, offsetMs = 1_500)
        assertTrue(shifted.contains("Dialogue: 0,0:00:01.50,0:00:04.50,Default,,0,0,0,,Opening Title"))
    }
}
