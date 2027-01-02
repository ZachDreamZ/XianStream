package eu.kanade.tachiyomi.ui.player.engine

import eu.kanade.tachiyomi.source.model.Video
import okhttp3.Headers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NexusTest {
    private val resolver = CrossExtensionMirrorResolver

    @Test
    fun `archive mirrors skip a shared provider even after the CDN token changes`() {
        val old = Video("https://www.dailymotion.com/embed/video/x123", "720p", "https://cdn.test/old.m3u8")
        val duplicate = old.copy(videoUrl = "https://cdn.test/new.m3u8")
        val hd = Video("https://cdn.test/hd.mp4", "720p", null)
        val full = Video("https://cdn.test/full.mp4", "1080p", null)
        assertEquals(listOf(hd, full), listOf(duplicate, full, hd).freshMirrors(listOf(old), 720))
        assertEquals(
            2,
            MirrorFailoverController.pickNextHealthyMirror(listOf(old, full, hd), 0, emptySet(), "403")?.nextIndex,
        )
    }

    @Test
    fun `archive matching keeps part and season distinct`() {
        assertEquals(0.0, resolver.scoreTitleMatch("Renegade (Part 2)", "Renegade Season 2"))
        assertEquals(0.0, resolver.scoreTitleMatch("Renegade (Part 2)", "Renegade (Part 1)"))
        assertFalse(resolver.matchesEpisode(1f, "Part 1 Episode 1", 1f, "Part 2 Episode 1"))
    }

    @Test
    fun `same stream with a different required referer remains available`() {
        val first = Video("https://cdn.test/ep.m3u8", "[One] Auto", null)
        val second = first.copy(quality = "[Two] Auto", headers = Headers.headersOf("Referer", "https://two.test/"))
        val matches = listOf(
            NexusMatch("One", "Episode 1", listOf(first), 10),
            NexusMatch("Two", "Episode 1", listOf(second), 20),
        )
        assertEquals(listOf(first, second), matches.fallbackVideos())
    }

    @Test
    fun `direct fallback comes before embed pages and shared mirrors are tried once`() {
        val page = Video("https://one.test/episode/1", "[One] WebView", null)
        val hls = Video("https://two.test/ep.m3u8", "[Two] 1080p", null)
        val mp4 = Video("https://two.test/ep.mp4", "[Two] 720p", null)
        val videos = listOf(
            NexusMatch("One", "Episode 1", listOf(page), 10),
            NexusMatch("Two", "Episode 1", listOf(hls, mp4), 20),
            NexusMatch("Three", "Episode 1", listOf(hls.copy(quality = "[Three] Auto")), 30),
        ).fallbackVideos()

        assertEquals(listOf(hls, mp4, page), videos)
        assertEquals("Two", videos.first().nexusSourceName)
    }

    @Test
    fun `joins equivalent releases without merging sequels remakes or specials`() {
        val series = "Battle Through the Heavens Season 5"
        assertEquals(1.0, resolver.scoreTitleMatch(series, "Battle Through the Heavens (5th Season)"))
        assertEquals(
            1.0,
            resolver.scoreTitleMatch(series, "Battle Through the Heavens S05 Episode 221 English Subtitles"),
        )
        assertEquals(1.0, resolver.scoreTitleMatch("仙逆", "仙逆 [Eng Sub]"))
        assertEquals(0.0, resolver.scoreTitleMatch(series, "$series (Special)"))
        assertEquals(0.0, resolver.scoreTitleMatch("Soul Land", "Soul Land 2"))
        assertEquals(0.0, resolver.scoreTitleMatch("Soul Land (2020)", "Soul Land (2024)"))
        assertEquals(0.0, resolver.scoreTitleMatch("[Eng Sub]", ""))
    }

    @Test
    fun `episode labels outrank unreliable website metadata`() {
        assertEquals(4f, resolver.extractEpisodeNumber("S02E04", 204f))
        assertTrue(resolver.matchesEpisode(4f, "Season 2 Episode 4", 204f, "S02E04"))
        assertFalse(resolver.matchesEpisode(4f, "S02E04", 4f, "Season 3 Episode 4"))
        assertFalse(resolver.matchesEpisode(5f, "Ep 5", 5f, "Episode 50"))
        assertFalse(resolver.matchesEpisode(5f, "Ep 5", 5f, "Episode 5 Preview"))
        assertTrue(resolver.matchesEpisode(5.5f, "Ep 5.5", -1f, "第5.5集"))
    }

    @Test
    fun `manual episode correction requires a numbered match`() {
        assertFalse(resolver.matchesEpisode(12f, "Awakening", -1f, "Awakening"))
        assertTrue(resolver.matchesEpisode(12f, "Awakening", -1f, "Ep. 12"))
        assertTrue(resolver.matchesEpisode(null, "Awakening", -1f, "Awakening [English Sub]"))
    }
}
