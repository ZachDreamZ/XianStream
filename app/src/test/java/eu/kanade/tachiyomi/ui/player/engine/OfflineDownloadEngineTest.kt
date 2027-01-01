package eu.kanade.tachiyomi.ui.player.engine

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.nio.file.Path
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class OfflineDownloadEngineTest {
    @Test
    fun `OK mirror accepts only the requested movie and trusted playlist hosts`() {
        assertEquals("52", OkVideoMirror.embedId("https://ok.ru/videoembed/52"))
        assertNull(OkVideoMirror.embedId("https://ok.ru.example/videoembed/52"))
        val url = "https://ok6-1.vkuser.net/video.m3u8?one=1&two=2"
        val data = """{"flashvars":{"metadata":{"movie":{"id":"52"},"hlsManifestUrl":"$url"}}}"""
        val html = """<div data-module="OKVideo" data-options='${data.replace("&", "&amp;")}'></div>"""
        assertEquals(url, OkVideoMirror.parse(html, "52")?.playlist)
        assertNull(OkVideoMirror.parse(html, "51"))
        assertNull(OkVideoMirror.parse(html.replace("vkuser.net", "example.com"), "52"))
        assertNull(OkVideoMirror.parse("<html>Deleted</html>", "52"))
        val streams = OkVideoMirror.Streams(url, mapOf("low" to "small", "full" to "large"))
        val master = "#EXT-X-STREAM-INF:QUALITY=low,RESOLUTION=426x180\n" +
            "#EXT-X-STREAM-INF:QUALITY=full,RESOLUTION=1920x816"
        assertEquals("small", streams.direct(master, 180))
        assertEquals("large", streams.direct(master, null))
        assertNull(streams.direct(master, 720))
    }

    @Test
    fun `isHlsPlaylist detects m3u8 URLs, mpegurl Content-Type, and opaque proxy EXTM3U magic bytes`() {
        assertTrue(
            OfflineDownloadHelpers.isHlsPlaylist(
                url = "https://cdn.example.com/donghua/ep01/master.m3u8?token=abc",
                contentType = null,
                leadingBytes = ByteArray(0),
            ),
        )
        assertTrue(
            OfflineDownloadHelpers.isHlsPlaylist(
                url = "https://worker.example.com/stream/84912",
                contentType = "application/vnd.apple.mpegurl; charset=utf-8",
                leadingBytes = ByteArray(0),
            ),
        )
        assertTrue(
            OfflineDownloadHelpers.isHlsPlaylist(
                url = "https://worker.example.com/stream/opaque",
                contentType = "application/octet-stream",
                leadingBytes = "\uFEFF#EXTM3U\n#EXT-X-VERSION:3\n".toByteArray(),
            ),
        )
        assertFalse(
            OfflineDownloadHelpers.isHlsPlaylist(
                url = "https://cdn.example.com/video/ep01.mp4",
                contentType = "video/mp4",
                leadingBytes = byteArrayOf(0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70),
            ),
        )
    }

    @Test
    fun `isRejectedNonMediaPayload catches HTML Cloudflare pages and JSON errors while allowing video and HLS`() {
        assertNotNull(
            OfflineDownloadHelpers.isRejectedNonMediaPayload(
                contentType = "text/html; charset=UTF-8",
                leadingBytes = "<!DOCTYPE html><html><body>Just a moment...</body></html>".toByteArray(),
            ),
        )
        assertNotNull(
            OfflineDownloadHelpers.isRejectedNonMediaPayload(
                contentType = "application/octet-stream",
                leadingBytes = "<html><title>403 Forbidden</title></html>".toByteArray(),
            ),
        )
        assertNotNull(
            OfflineDownloadHelpers.isRejectedNonMediaPayload(
                contentType = "application/json",
                leadingBytes = """{"error":"token expired"}""".toByteArray(),
            ),
        )
        assertNull(
            OfflineDownloadHelpers.isRejectedNonMediaPayload(
                contentType = "video/mp4",
                leadingBytes = byteArrayOf(0x00, 0x00, 0x00, 0x20, 0x66, 0x74, 0x79, 0x70),
            ),
        )
        assertNull(
            OfflineDownloadHelpers.isRejectedNonMediaPayload(
                contentType = "text/plain",
                leadingBytes = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n".toByteArray(),
            ),
        )
    }

    @Test
    fun `isValidDownloadedVideoFile rejects empty, tiny, part, HTML, and saved m3u8 files and accepts real video`(
        @TempDir tempDir: Path,
    ) {
        val emptyFile = File(tempDir.toFile(), "empty.mp4").apply { writeBytes(ByteArray(0)) }
        val tinyFile = File(tempDir.toFile(), "tiny.mp4").apply { writeBytes(ByteArray(512) { 0x47 }) }
        val partFile = File(tempDir.toFile(), "episode.mp4.part").apply { writeBytes(ByteArray(8192) { 0x47 }) }
        val htmlInMp4 = File(tempDir.toFile(), "html.mp4").apply {
            writeBytes(("<!DOCTYPE html><html>" + "x".repeat(5000)).toByteArray())
        }
        val m3u8InMp4 = File(tempDir.toFile(), "playlist.mp4").apply {
            writeBytes(("#EXTM3U\n" + "#EXTINF:6.0,\nseg.ts\n".repeat(400)).toByteArray())
        }
        val validMp4 = File(tempDir.toFile(), "episode.mp4").apply {
            val payload = ByteArray(16_384) { 0x11 }
            payload[0] = 0x00
            payload[1] = 0x00
            payload[2] = 0x00
            payload[3] = 0x18
            payload[4] = 'f'.code.toByte()
            payload[5] = 't'.code.toByte()
            payload[6] = 'y'.code.toByte()
            payload[7] = 'p'.code.toByte()
            writeBytes(payload)
        }

        assertFalse(OfflineDownloadHelpers.isValidDownloadedVideoFile(emptyFile))
        assertFalse(OfflineDownloadHelpers.isValidDownloadedVideoFile(tinyFile))
        assertFalse(OfflineDownloadHelpers.isValidDownloadedVideoFile(partFile))
        assertFalse(OfflineDownloadHelpers.isValidDownloadedVideoFile(htmlInMp4))
        assertFalse(OfflineDownloadHelpers.isValidDownloadedVideoFile(m3u8InMp4))
        assertTrue(OfflineDownloadHelpers.isValidDownloadedVideoFile(validMp4))
    }

    @Test
    fun `HLS rejects error responses before caching but tolerates mislabeled binary segments`() {
        for (payload in listOf("", "  <html>blocked", "{\"error\":403}", "#EXTM3U\n#EXTINF:1")) {
            assertThrows<IOException> {
                OfflineDownloadHelpers.requireHlsMediaPayload("application/octet-stream", payload.toByteArray())
            }
        }
        assertThrows<IOException> {
            OfflineDownloadHelpers.requireHlsMediaPayload("text/plain", "Access denied".toByteArray())
        }
        OfflineDownloadHelpers.requireHlsMediaPayload("text/plain", byteArrayOf(0x47, 0x40, 0, 0x10))
    }

    @Test
    fun `resolveHls selects highest bandwidth variant and resolves relative URLs`() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=1280x720
            720p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4800000,RESOLUTION=1920x1080,FRAME-RATE=60.000
            1080p60/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=854x480
            480p/index.m3u8
        """.trimIndent()

        val url = "https://cdn.example.com/donghua/ep12/master.m3u8"
        val plan = OfflineDownloadHelpers.resolveHls(url) { request ->
            request to if (request == url) master else "#EXTM3U\nseg.ts"
        }
        assertEquals("https://cdn.example.com/donghua/ep12/1080p60/seg.ts", plan.video.segments.single().url)
        assertNull(plan.audio)
    }

    @Test
    fun `download options use the source tiers and the requested rendition keeps its own audio`() {
        val url = "https://cdn.example/master.m3u8"
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="low",DEFAULT=YES,URI="low-audio.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=100,RESOLUTION=1280x536,NAME="720",AUDIO="low"
            low.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=400,RESOLUTION=1920x1080
            high.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=200,RESOLUTION=1280x720,AUDIO="low"
            better.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=40
            unknown.m3u8
        """.trimIndent()
        assertEquals(listOf(1080, 720), OfflineDownloadHelpers.hlsQualities(url, master))
        val plan = OfflineDownloadHelpers.resolveHls(url, quality = 720) { request ->
            request to if (request == url) master else "#EXTM3U\n#EXTINF:1,\n${request.removeSuffix(".m3u8")}.ts"
        }
        assertEquals("https://cdn.example/better.ts", plan.video.segments.single().url)
        assertEquals("https://cdn.example/low-audio.ts", plan.audio?.segments?.single()?.url)
        assertThrows<IOException> {
            OfflineDownloadHelpers.resolveHls(url, quality = 480) { it to master }
        }
    }

    @Test
    fun `unlabelled media cannot silently replace a selected quality`() {
        val url = "https://cdn.example/media.m3u8"
        val media = "#EXTM3U\n#EXTINF:1,\nvideo.ts"
        assertNull(OfflineDownloadHelpers.sourceQuality("Mirror 1080 • Auto HLS"))
        assertEquals(720, OfflineDownloadHelpers.sourceQuality("Mirror 1 • 720p MP4"))
        assertTrue(OfflineDownloadHelpers.hlsQualities(url, media).isEmpty())
        assertThrows<IOException> {
            OfflineDownloadHelpers.resolveHls(url, quality = 720) { it to media }
        }
        val plan = OfflineDownloadHelpers.resolveHls(url, quality = 720, sourceQuality = 720) { it to media }
        assertEquals(1, plan.video.segments.size)
    }

    @Test
    fun `resolveHls follows redirects and pairs the selected quality with its default audio`() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="low",DEFAULT=YES,URI="low.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="high",AUTOSELECT=YES,URI="alt.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="high",NAME="Main, English",DEFAULT=YES,URI="audio.m3u8?sig=a,b"
            #EXT-X-STREAM-INF:BANDWIDTH=100,AUDIO="low"
            low-video.m3u8
            #EXT-X-STREAM-INF:CODECS="mp4a.40.2,avc1.64001f",BANDWIDTH=500,AUDIO="high"
            video.m3u8
        """.trimIndent()
        val plan = OfflineDownloadHelpers.resolveHls("https://example.org/start") { url ->
            when (url) {
                "https://example.org/start" -> "https://cdn.test/master" to master
                "https://cdn.test/video.m3u8" -> "https://cdn.test/v/index" to "#EXTM3U\n0.m4s"
                "https://cdn.test/audio.m3u8?sig=a,b" ->
                    "https://cdn.test/a/index" to "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n0.m4s"
                else -> error("Unexpected URL: $url")
            }
        }
        assertEquals("https://cdn.test/v/0.m4s", plan.video.segments.single().url)
        assertEquals("https://cdn.test/a/init.mp4", plan.audio?.initSegmentUrl)
        assertEquals("https://cdn.test/a/0.m4s", plan.audio?.segments?.single()?.url)
    }

    @Test
    fun `resolveHls allows in-band audio but rejects unavailable external audio`() {
        val url = "https://cdn.test/index"
        fun resolve(uri: String) = OfflineDownloadHelpers.resolveHls(url) { request ->
            request to when (request) {
                url -> """
                    #EXTM3U
                    #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="main"$uri
                    #EXT-X-STREAM-INF:BANDWIDTH=200,AUDIO="main"
                    video.m3u8
                """.trimIndent()
                "https://cdn.test/video.m3u8" -> "#EXTM3U\nvideo.ts"
                else -> "<html>Unavailable</html>"
            }
        }
        assertNull(resolve("").audio)
        assertThrows<IOException> { resolve(",URI=\"audio.m3u8\"") }
        assertThrows<IOException> {
            OfflineDownloadHelpers.resolveHls(url) {
                it to
                    "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nindex"
            }
        }
    }

    @Test
    fun `parseMediaPlaylist handles fMP4 EXT-X-MAP, AES-128 keys, explicit IV, sequence IV, and METHOD NONE`() {
        val playlist = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-MEDIA-SEQUENCE:42
            #EXT-X-MAP:URI="init.mp4"
            #EXT-X-KEY:METHOD=AES-128,URI="keys/ep12.key"
            #EXTINF:6.0,
            seg_001.m4s
            #EXT-X-KEY:METHOD=AES-128,URI="keys/ep12.key",IV=0x000000000000000000000000000000FF
            #EXTINF:6.0,
            seg_002.m4s
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:6.0,
            seg_003.m4s
        """.trimIndent()

        val parsed = OfflineDownloadHelpers.parseMediaPlaylist(
            playlistUrl = "https://cdn.example.com/donghua/ep12/1080p/index.m3u8",
            playlistText = playlist,
        )

        assertEquals("https://cdn.example.com/donghua/ep12/1080p/init.mp4", parsed.initSegmentUrl)
        assertEquals(3, parsed.segments.size)

        // Segment 0: AES-128 with implicit sequence IV (mediaSequence = 42)
        assertEquals(42L, parsed.segments[0].sequenceNumber)
        assertEquals("AES-128", parsed.segments[0].key?.method)
        assertEquals("https://cdn.example.com/donghua/ep12/1080p/keys/ep12.key", parsed.segments[0].key?.uri)
        assertNull(parsed.segments[0].key?.iv)

        // Segment 1: AES-128 with explicit hex IV ending in 0xFF
        assertEquals(43L, parsed.segments[1].sequenceNumber)
        val explicitIv = parsed.segments[1].key?.iv
        assertNotNull(explicitIv)
        assertEquals(16, explicitIv!!.size)
        assertEquals(0xFF.toByte(), explicitIv[15])

        // Segment 2: METHOD=NONE clears encryption key
        assertEquals(44L, parsed.segments[2].sequenceNumber)
        assertNull(parsed.segments[2].key)
    }

    @Test
    fun `AES-128-CBC HLS decryption round-trips cleanly with both sequence IV and explicit hex IV`() {
        val keyBytes = ByteArray(16) { (it + 1).toByte() }
        val plainSegment = ByteArray(188 * 4) { idx ->
            if (idx % 188 == 0) 0x47.toByte() else (idx and 0xFF).toByte()
        }

        // 1. Sequence-based IV (RFC 8216)
        val seqIv = OfflineDownloadHelpers.buildSequenceIv(105L)
        val cipher1 = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher1.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(seqIv))
        val encrypted1 = cipher1.doFinal(plainSegment)
        val decrypted1 = OfflineDownloadHelpers.decryptAes128Segment(encrypted1, keyBytes, seqIv)
        assertArrayEquals(plainSegment, decrypted1)

        // 2. Explicit hex IV
        val hexIv = OfflineDownloadHelpers.parseHexIv("0102030405060708090a0b0c0d0e0f10")
        val cipher2 = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher2.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(hexIv))
        val encrypted2 = cipher2.doFinal(plainSegment)
        val decrypted2 = OfflineDownloadHelpers.decryptAes128Segment(encrypted2, keyBytes, hexIv)
        assertArrayEquals(plainSegment, decrypted2)
    }

    @Test
    fun `parseContentRangeTotal and computeHlsEtaSeconds handle valid and edge inputs`() {
        assertEquals(524_288_000L, OfflineDownloadHelpers.parseContentRangeTotal("bytes 0-511/524288000"))
        assertNull(OfflineDownloadHelpers.parseContentRangeTotal("bytes 0-511/*"))
        assertNull(OfflineDownloadHelpers.parseContentRangeTotal(null))

        // 50 of 100 segments done in 10 seconds -> ~10 seconds left
        assertEquals(10L, OfflineDownloadHelpers.computeHlsEtaSeconds(50L, 100, 10_000L))
        assertEquals(0L, OfflineDownloadHelpers.computeHlsEtaSeconds(100L, 100, 20_000L))
        assertEquals(-1L, OfflineDownloadHelpers.computeHlsEtaSeconds(0L, 100, 5_000L))
    }
}
