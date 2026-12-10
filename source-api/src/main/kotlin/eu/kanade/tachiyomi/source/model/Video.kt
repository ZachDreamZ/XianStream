package eu.kanade.tachiyomi.source.model

import okhttp3.Headers

data class SubtitleTrack(
    val url: String,
    val lang: String,
)

data class Video(
    val url: String,
    val quality: String = "Default",
    val videoUrl: String? = url,
    val headers: Headers? = null,
    val subtitleTracks: List<SubtitleTrack> = emptyList(),
)
