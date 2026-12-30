package eu.kanade.tachiyomi.ui.player.engine

import androidx.annotation.OptIn
import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.ChapterFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame

data class NamedChapterMarker(
    val title: String,
    val startMs: Long,
    val endMs: Long,
)

data class DetectedChapterMarkers(
    val opWindow: LearnedOpWindow? = null,
    val edStartMs: Long? = null,
)

/**
 * Pure, unit-tested parser for embedded MKV/MP4/ID3 intro (OP) and outro (ED) chapter markers.
 * Enables zero-tap Episode-1 auto-skip whenever a media file carries Opening/Ending chapters.
 */
@OptIn(UnstableApi::class)
object ChapterMarkerSkipParser {

    private val OP_KEYWORDS = listOf("opening", "intro", "theme song", "片头", "op")
    private val ED_KEYWORDS = listOf("ending", "outro", "credits", "片尾", "ed")

    fun extractFromMetadata(metadata: Metadata): DetectedChapterMarkers {
        val markers = mutableListOf<NamedChapterMarker>()
        for (i in 0 until metadata.length()) {
            val entry = metadata.get(i)
            if (entry is ChapterFrame) {
                val title = extractChapterTitle(entry) ?: entry.chapterId
                val startMs = entry.startTimeMs.toLong()
                val endMs = entry.endTimeMs.toLong()
                if (endMs > startMs) {
                    markers.add(NamedChapterMarker(title = title, startMs = startMs, endMs = endMs))
                }
            }
        }
        return parseNamedChapters(markers)
    }

    fun parseNamedChapters(markers: List<NamedChapterMarker>): DetectedChapterMarkers {
        var opWindow: LearnedOpWindow? = null
        var edStartMs: Long? = null

        for (marker in markers) {
            if (marker.startMs < 0L || marker.endMs <= marker.startMs) continue
            val durMs = marker.endMs - marker.startMs
            if (durMs < 15_000L || durMs > 240_000L) continue
            val normalized = marker.title.trim().lowercase()
            if (opWindow == null && isMarkerMatch(normalized, OP_KEYWORDS)) {
                val skipSec = (durMs / 1_000L).toInt().coerceIn(15, 180)
                opWindow = LearnedOpWindow(startMs = marker.startMs, skipSeconds = skipSec)
            } else if (edStartMs == null && isMarkerMatch(normalized, ED_KEYWORDS)) {
                edStartMs = marker.startMs
            }
        }
        return DetectedChapterMarkers(opWindow = opWindow, edStartMs = edStartMs)
    }

    private fun extractChapterTitle(frame: ChapterFrame): String? {
        for (i in 0 until frame.subFrameCount) {
            val sub = frame.getSubFrame(i)
            if (sub is TextInformationFrame && sub.values.isNotEmpty()) {
                return sub.values.firstOrNull()?.takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    private fun isMarkerMatch(normalizedTitle: String, keywords: List<String>): Boolean {
        if (normalizedTitle.isBlank()) return false
        return keywords.any { kw ->
            if (kw.length <= 2) {
                normalizedTitle == kw ||
                    normalizedTitle.startsWith("$kw ") ||
                    normalizedTitle.endsWith(" $kw") ||
                    normalizedTitle.contains(" $kw ")
            } else {
                normalizedTitle.contains(kw)
            }
        }
    }
}
