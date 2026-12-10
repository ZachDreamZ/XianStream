package eu.kanade.tachiyomi.source.donghua

import eu.kanade.tachiyomi.source.VideoSource
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.Video
import eu.kanade.tachiyomi.source.online.HttpSource
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Reusable base class for built-in Donghua video sources in XianStream.
 *
 * Implements [HttpSource] + [VideoSource] so subclasses only need to implement catalog
 * browsing, episode listing, and [getVideoList] stream resolution (MP4, MKV, HLS, DASH).
 */
abstract class BaseDonghuaVideoSource : HttpSource(), VideoSource {

    override val supportsLatest: Boolean = true

    override fun pageListParse(response: Response): List<Page> = emptyList()

    override fun imageUrlParse(response: Response): String = ""

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        // Expose resolved video URLs through Page as a fallback for any generic caller
        return getVideoList(chapter).mapIndexed { index, video ->
            Page(index = index, url = video.url, imageUrl = video.videoUrl ?: video.url)
        }
    }

    protected fun fetchDocument(url: String): Document {
        val request = Request.Builder()
            .url(url)
            .headers(headers)
            .build()
        return client.newCall(request).execute().use { response ->
            Jsoup.parse(response.body.string(), url)
        }
    }

    protected fun fetchString(url: String): String {
        val request = Request.Builder()
            .url(url)
            .headers(headers)
            .build()
        return client.newCall(request).execute().use { response ->
            response.body.string()
        }
    }
}
