package eu.kanade.tachiyomi.ui.player.engine

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class HlsEncryptionKey(
    val method: String,
    val uri: String? = null,
    val iv: ByteArray? = null,
)

data class HlsSegment(
    val url: String,
    val sequenceNumber: Long,
    val key: HlsEncryptionKey? = null,
)

private data class HlsVariant(val url: String, val audioUrl: String?)

private data class HlsStream(val url: String, val quality: Int?, val bandwidth: Long, val audioGroup: String?)

internal data class HlsDownloadPlan(
    val video: ParsedHlsMediaPlaylist,
    val audio: ParsedHlsMediaPlaylist? = null,
)

data class ParsedHlsMediaPlaylist(
    val segments: List<HlsSegment>,
    val initSegmentUrl: String? = null,
)

/**
 * Pure, deterministic helpers for offline video stream probing, HLS playlist parsing
 * (master variants, AES-128-CBC decryption, fMP4 `#EXT-X-MAP` init segments), and
 * downloaded file integrity validation.
 */
object OfflineDownloadHelpers {

    const val MIN_VALID_VIDEO_BYTES: Long = 4_096L

    val VIDEO_EXTENSIONS: Set<String> = setOf("mp4", "mkv", "webm", "mov", "m4v", "ts", "avi")
    val SUBTITLE_EXTENSIONS: Set<String> = setOf("srt", "vtt", "ass", "ssa")

    private val ATTRIBUTE_REGEX = Regex("""(?:^|,)[ \t]*([A-Z0-9-]+)=("[^"]*"|[^,]*)""")
    private val METHOD_REGEX = Regex("""METHOD=([A-Za-z0-9-]+)""")
    private val URI_REGEX = Regex("""URI="([^"]+)"""")
    private val IV_REGEX = Regex("""IV=0[xX]([0-9a-fA-F]+)""")
    private val MEDIA_SEQUENCE_REGEX = Regex("""#EXT-X-MEDIA-SEQUENCE:(\d+)""")

    /**
     * Detects HLS playlists from URL, Content-Type, OR leading `#EXTM3U` magic bytes
     * (handles opaque CDN/proxy URLs that omit `.m3u8`).
     */
    fun isHlsPlaylist(url: String, contentType: String?, leadingBytes: ByteArray): Boolean {
        val cleanUrl = url.substringBefore('?').substringBefore('#')
        if (cleanUrl.endsWith(".m3u8", ignoreCase = true) || url.contains(".m3u8", ignoreCase = true)) {
            return true
        }
        val mime = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (mime.contains("mpegurl")) {
            return true
        }
        val headText = decodeLeadingAscii(leadingBytes)
        return headText.startsWith("#EXTM3U")
    }

    /**
     * Returns a clear error reason if a downloaded response is an HTML/Cloudflare block page,
     * JSON API error, or non-playlist text error instead of real video data.
     */
    fun isRejectedNonMediaPayload(contentType: String?, leadingBytes: ByteArray): String? {
        val mime = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        val headText = decodeLeadingAscii(leadingBytes)
        if (headText.startsWith("#EXTM3U")) return null
        if (mime.startsWith("text/html") ||
            headText.startsWith("<!DOCTYPE", ignoreCase = true) ||
            headText.startsWith("<html", ignoreCase = true)
        ) {
            return "Server returned an HTML page instead of a video stream"
        }
        if (mime.startsWith("application/json") ||
            mime.startsWith("text/json") ||
            (headText.startsWith("{") && headText.contains("\""))
        ) {
            return "Server returned a JSON error instead of a video stream"
        }
        if (mime.startsWith("text/plain") && leadingBytes.isNotEmpty() && leadingBytes.size < MIN_VALID_VIDEO_BYTES) {
            return "Server returned plain text instead of a video stream"
        }
        return null
    }

    /** Check before checkpointing: a CDN can return an error page with HTTP 200. */
    fun requireHlsMediaPayload(contentType: String?, data: ByteArray) {
        if (data.isEmpty()) throw IOException("Empty HLS segment")
        val head = data.copyOf(minOf(data.size, 128))
        if (isHlsPlaylist("", contentType, head)) throw IOException("Expected an HLS segment, got a playlist")
        // Some hosts label binary segments as text/plain.
        val type = contentType?.takeUnless {
            it.startsWith("text/plain", ignoreCase = true) &&
                head.any { byte -> byte.toInt() !in 32..126 && byte.toInt() !in listOf(9, 10, 13) }
        }
        isRejectedNonMediaPayload(type, head)?.let { throw IOException(it) }
    }

    /**
     * Verifies that a local file is a real, non-empty, non-corrupt video file
     * (rejects `.part` files, 0-byte or tiny files, HTML error pages, and saved `.m3u8` text).
     */
    fun isValidDownloadedVideoFile(file: File): Boolean {
        if (!file.isFile) return false
        if (file.name.endsWith(".part", ignoreCase = true)) return false
        if (file.extension.lowercase() !in VIDEO_EXTENSIONS) return false
        if (file.length() < MIN_VALID_VIDEO_BYTES) return false
        val head = ByteArray(64)
        val read = runCatching {
            file.inputStream().use { it.read(head) }
        }.getOrDefault(0)
        if (read <= 0) return false
        val slice = head.copyOf(read)
        val text = decodeLeadingAscii(slice)
        if (text.startsWith("#EXTM3U")) return false
        if (text.startsWith("<!DOCTYPE", ignoreCase = true) || text.startsWith("<html", ignoreCase = true)) {
            return false
        }
        if (text.startsWith("{") && text.contains("\"")) return false
        return true
    }

    fun parseContentRangeTotal(contentRange: String?): Long? {
        if (contentRange.isNullOrBlank()) return null
        val totalStr = contentRange.substringAfter('/', "").trim()
        return totalStr.toLongOrNull()?.takeIf { it > 0L }
    }

    fun computeHlsEtaSeconds(completedSegments: Long, totalSegments: Int, elapsedMs: Long): Long {
        if (completedSegments <= 0L || totalSegments <= 0 || elapsedMs <= 0L) return -1L
        val remaining = (totalSegments.toLong() - completedSegments).coerceAtLeast(0L)
        if (remaining == 0L) return 0L
        val ratePerMs = completedSegments.toDouble() / elapsedMs.toDouble()
        if (ratePerMs <= 0.0) return -1L
        return ((remaining / ratePerMs) / 1000.0).toLong().coerceAtLeast(0L)
    }

    internal fun attributes(line: String): Map<String, String> =
        ATTRIBUTE_REGEX.findAll(line.substringAfter(':')).associate {
            it.groupValues[1] to it.groupValues[2].removeSurrounding("\"")
        }

    private val qualityPattern = Regex("""(?i)\b(\d{3,4})p\b""")

    internal fun sourceQuality(label: String): Int? =
        qualityPattern.findAll(label).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()

    private fun hlsLines(text: String): List<String> {
        val lines = text.removePrefix("\uFEFF").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.firstOrNull() != "#EXTM3U") throw IOException("Invalid HLS playlist")
        return lines
    }

    private fun streams(masterUrl: String, lines: List<String>): List<HlsStream> =
        lines.indices.filter { lines[it].startsWith("#EXT-X-STREAM-INF:") }
            .mapNotNull { index ->
                val next = lines.getOrNull(index + 1)?.takeUnless { it.startsWith('#') } ?: return@mapNotNull null
                val url = resolveRelativeUrl(masterUrl, next) ?: return@mapNotNull null
                val attrs = attributes(lines[index])
                // Widescreen encodes can have a cropped height (e.g. 1280x536 is marketed as 720p).
                val tier = attrs["NAME"]?.removeSuffix("p")?.toIntOrNull()?.takeIf { it in 100..9999 }
                    ?: attrs["RESOLUTION"]?.substringAfter('x', "")?.toIntOrNull()?.takeIf { it > 0 }
                HlsStream(url, tier, attrs["BANDWIDTH"]?.toLongOrNull() ?: 0L, attrs["AUDIO"])
            }

    internal fun hlsQualities(masterUrl: String, text: String): List<Int> =
        streams(masterUrl, hlsLines(text)).mapNotNull { it.quality }.distinct().sortedDescending()

    private fun pickVariant(masterUrl: String, lines: List<String>, quality: Int?): HlsVariant? {
        val variants = streams(masterUrl, lines)
        if (variants.isEmpty()) return null
        val best = variants.filter { quality == null || it.quality == quality }
            .maxByOrNull { it.bandwidth } ?: throw IOException("${quality}p is unavailable on this stream")
        val group = best.audioGroup ?: return HlsVariant(best.url, null)
        val rendition = lines.asSequence().filter { it.startsWith("#EXT-X-MEDIA:") }
            .map(::attributes)
            .filter { it["TYPE"] == "AUDIO" && it["GROUP-ID"] == group }
            .maxByOrNull {
                when {
                    it["DEFAULT"] == "YES" -> 2
                    it["AUTOSELECT"] == "YES" -> 1
                    else -> 0
                }
            } ?: throw IOException("Missing audio group in HLS playlist")
        // A rendition without a URI is already carried by the selected variant.
        val audio = rendition["URI"]?.let {
            if (it.isBlank()) throw IOException("Empty HLS audio URL")
            resolveRelativeUrl(masterUrl, it) ?: throw IOException("Invalid HLS audio URL")
        }
        return HlsVariant(best.url, audio)
    }

    internal fun resolveHls(
        playlistUrl: String,
        quality: Int? = null,
        sourceQuality: Int? = null,
        fetch: (String) -> Pair<String, String>,
    ): HlsDownloadPlan {
        fun resolve(url: String, depth: Int, audioOnly: Boolean): HlsDownloadPlan {
            if (depth >= 4) throw IOException("Too many nested HLS playlists")
            val (effectiveUrl, text) = fetch(url)
            val lines = hlsLines(text)
            val variant = pickVariant(effectiveUrl, lines, quality.takeIf { depth == 0 })
            if (variant == null) {
                if (depth == 0 && quality != null && sourceQuality != quality) {
                    throw IOException("${quality}p is unavailable on this stream")
                }
                val media = parseMediaPlaylist(effectiveUrl, text.removePrefix("\uFEFF"))
                if (media.segments.isEmpty()) throw IOException("Empty HLS media playlist")
                return HlsDownloadPlan(media)
            }
            val selected = resolve(variant.url, depth + 1, audioOnly)
            if (audioOnly || selected.audio != null || variant.audioUrl == null) return selected
            return selected.copy(audio = resolve(variant.audioUrl, depth + 1, true).video)
        }

        return resolve(playlistUrl, 0, false)
    }

    fun parseMediaPlaylist(playlistUrl: String, playlistText: String): ParsedHlsMediaPlaylist {
        val lines = playlistText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        var mediaSequence = 0L
        var activeKey: HlsEncryptionKey? = null
        var initSegmentUrl: String? = null
        val segments = mutableListOf<HlsSegment>()
        var segmentOffset = 0L

        for (line in lines) {
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    mediaSequence = MEDIA_SEQUENCE_REGEX.find(line)
                        ?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                }
                line.startsWith("#EXT-X-MAP:") -> {
                    val uri = URI_REGEX.find(line)?.groupValues?.getOrNull(1)
                    if (uri != null && initSegmentUrl == null) {
                        initSegmentUrl = resolveRelativeUrl(playlistUrl, uri)
                    }
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    val method = METHOD_REGEX.find(line)?.groupValues?.getOrNull(1)?.uppercase() ?: "NONE"
                    if (method == "NONE") {
                        activeKey = null
                    } else {
                        val rawUri = URI_REGEX.find(line)?.groupValues?.getOrNull(1)
                        val resolvedUri = rawUri?.let { resolveRelativeUrl(playlistUrl, it) }
                        val ivHex = IV_REGEX.find(line)?.groupValues?.getOrNull(1)
                        val ivBytes = ivHex?.let { parseHexIv(it) }
                        activeKey = HlsEncryptionKey(method = method, uri = resolvedUri, iv = ivBytes)
                    }
                }
                !line.startsWith("#") -> {
                    val resolved = resolveRelativeUrl(playlistUrl, line)
                    if (resolved != null) {
                        segments.add(
                            HlsSegment(
                                url = resolved,
                                sequenceNumber = mediaSequence + segmentOffset,
                                key = activeKey,
                            ),
                        )
                        segmentOffset++
                    }
                }
            }
        }
        return ParsedHlsMediaPlaylist(segments = segments, initSegmentUrl = initSegmentUrl)
    }

    fun buildSequenceIv(sequenceNumber: Long): ByteArray {
        val buf = ByteBuffer.allocate(16)
        buf.putLong(0L)
        buf.putLong(sequenceNumber)
        return buf.array()
    }

    fun parseHexIv(hex: String): ByteArray {
        val padded = hex.padStart(32, '0').takeLast(32)
        return ByteArray(16) { idx ->
            padded.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
    }

    fun decryptAes128Segment(encrypted: ByteArray, keyBytes: ByteArray, iv: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(encrypted)
    }

    fun resolveRelativeUrl(baseUrl: String, relative: String): String? {
        if (relative.startsWith("http://") || relative.startsWith("https://")) return relative
        return baseUrl.toHttpUrlOrNull()?.resolve(relative)?.toString()
    }

    private fun decodeLeadingAscii(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val start = if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            3
        } else {
            0
        }
        return bytes.decodeToString(startIndex = start, endIndex = bytes.size).trimStart()
    }
}
