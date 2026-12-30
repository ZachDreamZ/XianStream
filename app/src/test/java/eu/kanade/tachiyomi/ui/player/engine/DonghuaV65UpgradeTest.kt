package eu.kanade.tachiyomi.ui.player.engine

import eu.kanade.tachiyomi.source.model.Video
import okhttp3.Headers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Unit tests for XianStream v6.5 upgrades:
 * - WebViewStreamSniffer URL classification, ad filtering, header forwarding, and scoring
 * - CrossExtensionMirrorResolver title normalization, fuzzy matching, and episode matching
 * - PlaybackResilienceController Picture-in-Picture aspect ratio clamping
 */
class DonghuaV65UpgradeTest {

    @Test
    fun `WebViewStreamSniffer distinguishes direct streams from embed WebView pages`() {
        assertTrue(WebViewStreamSniffer.isDirectMediaUrl("https://cdn.example.com/ep1/master.m3u8?token=abc"))
        assertTrue(WebViewStreamSniffer.isDirectMediaUrl("https://cdn.example.com/video.mp4"))
        assertTrue(WebViewStreamSniffer.isDirectMediaUrl("file:///storage/emulated/0/ep1.mp4"))
        assertFalse(WebViewStreamSniffer.isDirectMediaUrl("https://rumble.com/embed/v5abc12/"))
        assertFalse(WebViewStreamSniffer.isDirectMediaUrl("https://ok.ru/videoembed/987654321"))

        val rumbleEmbed = Video(
            url = "https://rumble.com/embed/v5abc12/",
            quality = "Rumble Embed (WebView)",
            videoUrl = "https://rumble.com/embed/v5abc12/",
        )
        val directHls = Video(
            url = "https://cdn.example.com/hls/1080p.m3u8",
            quality = "Dailymotion 1080p",
            videoUrl = "https://cdn.example.com/hls/1080p.m3u8",
        )
        assertTrue(WebViewStreamSniffer.isLikelyEmbedOrPageUrl(rumbleEmbed))
        assertFalse(WebViewStreamSniffer.isLikelyEmbedOrPageUrl(directHls))
    }

    @Test
    fun `WebViewStreamSniffer filters ad trackers and non-media assets while matching streams`() {
        assertTrue(WebViewStreamSniffer.isSniffedMediaRequest("https://stream.host/v1/playlist.m3u8?hd=1"))
        assertTrue(
            WebViewStreamSniffer.isSniffedMediaRequest(
                url = "https://cdn.host/opaque-stream-endpoint",
                contentType = "application/vnd.apple.mpegurl",
            ),
        )
        assertFalse(WebViewStreamSniffer.isSniffedMediaRequest("https://cdn.host/seg-001.ts"))
        assertFalse(WebViewStreamSniffer.isSniffedMediaRequest("https://cdn.host/player.js"))
        assertFalse(WebViewStreamSniffer.isSniffedMediaRequest("https://google-analytics.com/collect.mp4"))

        assertTrue(
            WebViewStreamSniffer.scoreStreamUrl("https://a.com/master.m3u8") >
                WebViewStreamSniffer.scoreStreamUrl("https://a.com/video.mp4"),
        )
    }

    @Test
    fun `WebViewStreamSniffer merges forwarded headers with base headers and Referer fallback`() {
        val base = Headers.Builder()
            .add("User-Agent", "CustomAgent/1.0")
            .add("X-Custom", "123")
            .build()
        val merged = WebViewStreamSniffer.buildForwardedHeaders(
            baseHeaders = base,
            requestHeaders = mapOf("Origin" to "https://embed.example.com"),
            cookieHeader = "cf_clearance=xyz",
            pageUrl = "https://embed.example.com/e/1",
        )
        assertEquals("CustomAgent/1.0", merged["User-Agent"])
        assertEquals("123", merged["X-Custom"])
        assertEquals("https://embed.example.com", merged["Origin"])
        assertEquals("cf_clearance=xyz", merged["Cookie"])
        assertEquals("https://embed.example.com/e/1", merged["Referer"])
    }

    @Test
    fun `CrossExtensionMirrorResolver normalizes titles and scores matches accurately`() {
        assertEquals(
            "renegade immortal",
            CrossExtensionMirrorResolver.normalizeSeriesTitle("Renegade Immortal (Xian Ni) [Donghua Eng Sub]"),
        )
        assertEquals(
            1.0,
            CrossExtensionMirrorResolver.scoreTitleMatch(
                "Battle Through the Heavens",
                "Battle Through the Heavens [4K]",
            ),
        )
        assertTrue(
            CrossExtensionMirrorResolver.scoreTitleMatch(
                "Soul Land 2",
                "Soul Land 2: The Peerless Tang Clan",
            ) >= 0.75,
        )
        assertTrue(CrossExtensionMirrorResolver.scoreTitleMatch("Swallowed Star", "Perfect World") < 0.3)
    }

    @Test
    fun `CrossExtensionMirrorResolver extracts and matches episode numbers across formats`() {
        assertEquals(42f, CrossExtensionMirrorResolver.extractEpisodeNumber("Episode 42 - Awakening", -1f))
        assertEquals(12.5f, CrossExtensionMirrorResolver.extractEpisodeNumber("Ep. 12.5 Special", -1f))
        assertEquals(88f, CrossExtensionMirrorResolver.extractEpisodeNumber("第88集", -1f))
        assertEquals(15f, CrossExtensionMirrorResolver.extractEpisodeNumber("Random Name", 15f))
        assertNull(CrossExtensionMirrorResolver.extractEpisodeNumber("PV Trailer", -1f))

        assertTrue(CrossExtensionMirrorResolver.matchesEpisode(42f, "Episode 42", 42f, "Ep 42 Eng Sub"))
        assertFalse(CrossExtensionMirrorResolver.matchesEpisode(42f, "Episode 42", 43f, "Ep 43 Eng Sub"))
    }

    @Test
    fun `PlaybackResilienceController clamps PiP aspect ratios within Android bounds`() {
        assertEquals(16 to 9, PlaybackResilienceController.clampPipAspectRatio(0, 0))
        assertEquals(1920 to 1080, PlaybackResilienceController.clampPipAspectRatio(1920, 1080))
        assertEquals(9 to 20, PlaybackResilienceController.clampPipAspectRatio(100, 500))
        assertEquals(235 to 100, PlaybackResilienceController.clampPipAspectRatio(1000, 100))
    }

    @Test
    fun `PlayerOrientationMode defaults to AUTO and toggles cleanly between portrait and landscape`() {
        assertEquals(PlayerOrientationMode.AUTO, PlayerOrientationMode.fromPrefValue(null))
        assertEquals(PlayerOrientationMode.AUTO, PlayerOrientationMode.fromPrefValue("unknown"))
        assertEquals(PlayerOrientationMode.PORTRAIT, PlayerOrientationMode.fromPrefValue("portrait"))
        assertEquals(PlayerOrientationMode.LANDSCAPE, PlayerOrientationMode.fromPrefValue("landscape"))
        assertEquals(
            PlayerOrientationMode.LANDSCAPE,
            PlayerOrientationMode.toggleFromCurrent(isCurrentlyPortrait = true),
        )
        assertEquals(
            PlayerOrientationMode.PORTRAIT,
            PlayerOrientationMode.toggleFromCurrent(isCurrentlyPortrait = false),
        )
    }
}
