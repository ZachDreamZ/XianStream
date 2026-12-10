package tachiyomi.source.local.io

import com.hippo.unifile.UniFile
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.storage.nameWithoutExtension

object VideoFile {

    private val SUPPORTED_VIDEO_EXTENSIONS = setOf(
        "mp4",
        "mkv",
        "webm",
        "mov",
        "m4v",
        "ts",
        "avi",
        "flv",
        "m3u8",
    )

    private val SUPPORTED_SUBTITLE_EXTENSIONS = setOf(
        "srt",
        "vtt",
        "ass",
        "ssa",
    )

    fun isSupported(file: UniFile): Boolean {
        if (!file.isFile) return false
        return file.extension?.lowercase() in SUPPORTED_VIDEO_EXTENSIONS
    }

    /**
     * Finds sidecar subtitle files (e.g. Episode01.srt, Episode01.en.vtt, Episode01.ass)
     * in the same directory as the local video episode.
     */
    fun findSidecarSubtitles(videoFile: UniFile): List<UniFile> {
        val parent = videoFile.parentFile ?: return emptyList()
        val baseName = videoFile.nameWithoutExtension?.lowercase() ?: return emptyList()
        return parent.listFiles().orEmpty().filter { candidate ->
            candidate.isFile &&
                candidate.extension?.lowercase() in SUPPORTED_SUBTITLE_EXTENSIONS &&
                candidate.nameWithoutExtension?.lowercase()?.startsWith(baseName) == true
        }
    }
}
