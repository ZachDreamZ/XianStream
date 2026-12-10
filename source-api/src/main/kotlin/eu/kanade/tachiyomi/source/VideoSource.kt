package eu.kanade.tachiyomi.source

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.Video

/**
 * Interface implemented by donghua video sources/extensions that resolve playable
 * video streams (MP4, HLS/m3u8, DASH/mpd, MKV, etc.) for an episode.
 */
interface VideoSource : Source {
    suspend fun getVideoList(chapter: SChapter): List<Video>
}
