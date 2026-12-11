package eu.kanade.tachiyomi.source.donghua

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.EditTextPreference
import androidx.preference.PreferenceScreen
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.Video
import eu.kanade.tachiyomi.source.preferenceKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okhttp3.Response
import java.net.URLEncoder

/**
 * Built-in Self-Hosted Donghua Source (Jellyfin / Emby compatible).
 *
 * Streams your personal Donghua library directly from your home server or workstation
 * at original lossless quality (`Static=true`) through XianStream's IDM 8x range engine
 * and offline episode downloader.
 */
@Inject
@SingleIn(AppScope::class)
class SelfHostedDonghuaSource(
    context: Context,
    private val json: Json,
) : BaseDonghuaVideoSource(), ConfigurableSource {

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(preferenceKey(), Context.MODE_PRIVATE)
    }

    override val name: String = "Self-Hosted Donghua (Jellyfin/Emby)"
    override val lang: String = "all"
    override val baseUrl: String
        get() = prefs.getString(PREF_SERVER_URL, DEFAULT_SERVER_URL)
            ?.trimEnd('/')
            .orEmpty()
            .ifBlank { DEFAULT_SERVER_URL }

    private val apiKey: String
        get() = prefs.getString(PREF_API_KEY, "").orEmpty().trim()

    private val userId: String
        get() = prefs.getString(PREF_USER_ID, "").orEmpty().trim()

    fun saveDiscoveredServer(address: String) {
        prefs.edit().putString(PREF_SERVER_URL, address.trimEnd('/')).apply()
    }

    override fun popularMangaRequest(page: Int): Request {
        val startIndex = (page - 1) * PAGE_SIZE
        val url = "$baseUrl/Users/$userId/Items?IncludeItemTypes=Series&Recursive=true" +
            "&SortBy=CommunityRating,SortName&SortOrder=Descending" +
            "&StartIndex=$startIndex&Limit=$PAGE_SIZE&Fields=Overview,Genres"
        return buildAuthedRequest(url, tag = startIndex)
    }

    override fun latestUpdatesRequest(page: Int): Request {
        val startIndex = (page - 1) * PAGE_SIZE
        val url = "$baseUrl/Users/$userId/Items?IncludeItemTypes=Series&Recursive=true" +
            "&SortBy=DateCreated,SortName&SortOrder=Descending" +
            "&StartIndex=$startIndex&Limit=$PAGE_SIZE&Fields=Overview,Genres"
        return buildAuthedRequest(url, tag = startIndex)
    }

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request {
        val startIndex = (page - 1) * PAGE_SIZE
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "$baseUrl/Users/$userId/Items?IncludeItemTypes=Series&Recursive=true" +
            "&SearchTerm=$encoded&StartIndex=$startIndex&Limit=$PAGE_SIZE&Fields=Overview,Genres"
        return buildAuthedRequest(url, tag = startIndex)
    }

    override fun popularMangaParse(response: Response): MangasPage = parseSeriesPage(response)

    override fun latestUpdatesParse(response: Response): MangasPage = parseSeriesPage(response)

    override fun searchMangaParse(response: Response): MangasPage = parseSeriesPage(response)

    override fun mangaDetailsRequest(manga: SManga): Request {
        return buildAuthedRequest("$baseUrl/Users/$userId/Items/${manga.url}?Fields=Overview,Genres,Studios")
    }

    override fun mangaDetailsParse(response: Response): SManga {
        val obj = json.parseToJsonElement(response.body.string()).jsonObject
        return parseSeriesItem(obj)
    }

    override fun chapterListRequest(manga: SManga): Request {
        return buildAuthedRequest(
            "$baseUrl/Shows/${manga.url}/Episodes?UserId=$userId&Fields=Overview,DateCreated",
        )
    }

    override fun chapterListParse(response: Response): List<SChapter> {
        val root = json.parseToJsonElement(response.body.string()).jsonObject
        val items = root["Items"]?.jsonArray ?: return emptyList()
        return items.mapIndexed { idx, element ->
            val obj = element.jsonObject
            val id = obj["Id"]?.jsonPrimitive?.content.orEmpty()
            val epNum = obj["IndexNumber"]?.jsonPrimitive?.content?.toFloatOrNull() ?: (idx + 1).toFloat()
            val title = obj["Name"]?.jsonPrimitive?.content.orEmpty()
            SChapter.create().apply {
                url = id
                name = if (title.isNotBlank()) "Episode ${epNum.toInt()} - $title" else "Episode ${epNum.toInt()}"
                chapter_number = epNum
            }
        }.reversed()
    }

    override suspend fun getVideoList(chapter: SChapter): List<Video> {
        val itemId = chapter.url
        val authQuery = if (apiKey.isNotBlank()) "&api_key=$apiKey" else ""
        // Direct original-quality lossless stream (supports HTTP Range for IDM 8x parallel playback!)
        val directUrl = "$baseUrl/Videos/$itemId/stream?Static=true$authQuery"
        val hlsUrl = "$baseUrl/Videos/$itemId/master.m3u8?MediaSourceId=$itemId$authQuery"
        return listOf(
            Video(
                url = directUrl,
                quality = "Original Lossless (IDM Direct)",
                videoUrl = directUrl,
                headers = headers,
            ),
            Video(
                url = hlsUrl,
                quality = "HLS Adaptive Stream",
                videoUrl = hlsUrl,
                headers = headers,
            ),
        )
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        EditTextPreference(screen.context).apply {
            key = PREF_SERVER_URL
            title = "Server URL (Jellyfin / Emby)"
            summary = "Example: http://192.168.1.100:8096"
            setDefaultValue(DEFAULT_SERVER_URL)
        }.let(screen::addPreference)

        EditTextPreference(screen.context).apply {
            key = PREF_USER_ID
            title = "User ID"
            summary = "Your Jellyfin/Emby User ID"
        }.let(screen::addPreference)

        EditTextPreference(screen.context).apply {
            key = PREF_API_KEY
            title = "API Key / Access Token"
            summary = "Generated in Jellyfin/Emby Dashboard → API Keys"
        }.let(screen::addPreference)
    }

    private fun buildAuthedRequest(url: String, tag: Any? = null): Request {
        val builder = Request.Builder().url(url).headers(headers)
        if (apiKey.isNotBlank()) {
            builder.header("X-Emby-Token", apiKey)
        }
        if (tag != null) {
            builder.tag(tag)
        }
        return builder.build()
    }

    private fun parseSeriesPage(response: Response): MangasPage {
        if (!response.isSuccessful) return MangasPage(emptyList(), false)
        val startIndex = (response.request.tag() as? Int) ?: 0
        val root = json.parseToJsonElement(response.body.string()).jsonObject
        val items = root["Items"]?.jsonArray ?: return MangasPage(emptyList(), false)
        val total = root["TotalRecordCount"]?.jsonPrimitive?.content?.toIntOrNull() ?: items.size
        val list = items.map { parseSeriesItem(it.jsonObject) }
        return MangasPage(list, hasNextPage = list.isNotEmpty() && (startIndex + list.size) < total)
    }

    private fun parseSeriesItem(obj: JsonObject): SManga {
        val id = obj["Id"]?.jsonPrimitive?.content.orEmpty()
        return SManga.create().apply {
            url = id
            title = obj["Name"]?.jsonPrimitive?.content ?: "Untitled Donghua"
            description = obj["Overview"]?.jsonPrimitive?.content
            genre = obj["Genres"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.content }
                ?.joinToString(", ")
            thumbnail_url = "$baseUrl/Items/$id/Images/Primary"
            status = SManga.UNKNOWN
        }
    }

    companion object {
        private const val PREF_SERVER_URL = "server_url"
        private const val PREF_USER_ID = "user_id"
        private const val PREF_API_KEY = "api_key"
        private const val DEFAULT_SERVER_URL = "http://127.0.0.1:8096"
        private const val PAGE_SIZE = 30
    }
}
