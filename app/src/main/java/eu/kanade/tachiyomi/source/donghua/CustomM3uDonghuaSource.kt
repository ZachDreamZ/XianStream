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
import okhttp3.Request
import okhttp3.Response

/**
 * Built-in Custom Donghua Feed Source (M3U / M3U8 Playlist Catalog).
 *
 * Point this source at any lawful M3U/M3U8 playlist URL (e.g., personal NAS catalog,
 * open donghua streams, or curated direct-link playlist). Entries are automatically
 * grouped by `group-title` into Donghua series with artwork (`tvg-logo`) and playable episodes.
 */
@Inject
@SingleIn(AppScope::class)
class CustomM3uDonghuaSource(
    context: Context,
) : BaseDonghuaVideoSource(), ConfigurableSource {

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(preferenceKey(), Context.MODE_PRIVATE)
    }

    override val name: String = "Custom Donghua Feed (M3U/M3U8)"
    override val lang: String = "all"
    override val baseUrl: String
        get() = prefs.getString(PREF_PLAYLIST_URL, "").orEmpty().trim()

    @Volatile
    private var cachedEntries: List<M3uEntry> = emptyList()

    override fun popularMangaRequest(page: Int): Request = buildPlaylistRequest()

    override fun latestUpdatesRequest(page: Int): Request = buildPlaylistRequest()

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request {
        return Request.Builder()
            .url(baseUrl.ifBlank { "https://localhost/empty.m3u" })
            .tag(query)
            .build()
    }

    override fun popularMangaParse(response: Response): MangasPage {
        val entries = parseAndCache(response)
        val series = groupToSeries(entries)
        return MangasPage(series, hasNextPage = false)
    }

    override fun latestUpdatesParse(response: Response): MangasPage {
        val entries = parseAndCache(response)
        val series = groupToSeries(entries).reversed()
        return MangasPage(series, hasNextPage = false)
    }

    override fun searchMangaParse(response: Response): MangasPage {
        val query = (response.request.tag() as? String).orEmpty().trim()
        val entries = parseAndCache(response)
        val filtered = groupToSeries(entries).filter {
            query.isBlank() || it.title.contains(query, ignoreCase = true)
        }
        return MangasPage(filtered, hasNextPage = false)
    }

    override fun mangaDetailsRequest(manga: SManga): Request {
        return Request.Builder()
            .url(baseUrl.ifBlank { "https://localhost/empty.m3u" })
            .headers(headers)
            .tag(manga.url)
            .build()
    }

    override fun mangaDetailsParse(response: Response): SManga {
        val seriesKey = (response.request.tag() as? String).orEmpty()
        val entries = parseAndCache(response)
        val matching = if (seriesKey.isNotBlank()) {
            entries.filter { it.group == seriesKey }
        } else {
            entries
        }
        val first = matching.firstOrNull() ?: entries.firstOrNull()
        return SManga.create().apply {
            title = first?.group ?: seriesKey.ifBlank { "Donghua Feed" }
            thumbnail_url = matching.firstOrNull { !it.logo.isNullOrBlank() }?.logo ?: first?.logo
            description = "Custom M3U/M3U8 Donghua feed (${matching.size} episodes loaded)."
        }
    }

    override fun chapterListRequest(manga: SManga): Request {
        return Request.Builder()
            .url(baseUrl.ifBlank { "https://localhost/empty.m3u" })
            .tag(manga.url)
            .build()
    }

    override fun chapterListParse(response: Response): List<SChapter> {
        val seriesKey = (response.request.tag() as? String).orEmpty()
        val entries = parseAndCache(response)
        val matching = entries.filter { it.group == seriesKey || seriesKey.isBlank() }
        return matching.mapIndexed { idx, entry ->
            SChapter.create().apply {
                url = entry.streamUrl
                name = entry.title
                chapter_number = (idx + 1).toFloat()
            }
        }.reversed()
    }

    override suspend fun getVideoList(chapter: SChapter): List<Video> {
        val streamUrl = chapter.url
        if (streamUrl.isBlank()) return emptyList()
        val label = if (streamUrl.contains(".m3u8", ignoreCase = true)) {
            "HLS Stream (IDM Parallel)"
        } else {
            "Direct Stream (IDM 8x)"
        }
        return listOf(
            Video(
                url = streamUrl,
                quality = label,
                videoUrl = streamUrl,
                headers = headers,
            ),
        )
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        EditTextPreference(screen.context).apply {
            key = PREF_PLAYLIST_URL
            title = "M3U / M3U8 Feed URL"
            summary = "Enter a direct URL to your M3U playlist containing donghua episode streams"
        }.let(screen::addPreference)
    }

    private fun buildPlaylistRequest(): Request {
        val target = baseUrl.ifBlank { "https://localhost/empty.m3u" }
        return Request.Builder().url(target).headers(headers).build()
    }

    private fun parseAndCache(response: Response): List<M3uEntry> {
        if (!response.isSuccessful) return cachedEntries
        val body = response.body.string()
        val lines = body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val parsed = mutableListOf<M3uEntry>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXTINF")) {
                val title = line.substringAfterLast(',', "Episode ${parsed.size + 1}").trim()
                val group = GROUP_REGEX.find(line)?.groupValues?.getOrNull(1)?.ifBlank { null } ?: "Donghua Feed"
                val logo = LOGO_REGEX.find(line)?.groupValues?.getOrNull(1)?.ifBlank { null }
                val nextUrl = lines.getOrNull(i + 1)
                if (nextUrl != null && !nextUrl.startsWith("#")) {
                    parsed += M3uEntry(group = group, title = title, logo = logo, streamUrl = nextUrl)
                    i += 2
                    continue
                }
            }
            i++
        }
        cachedEntries = parsed
        return parsed
    }

    private fun groupToSeries(entries: List<M3uEntry>): List<SManga> {
        return entries.groupBy { it.group }.map { (groupName, groupItems) ->
            SManga.create().apply {
                url = groupName
                title = groupName
                thumbnail_url = groupItems.firstOrNull { !it.logo.isNullOrBlank() }?.logo
                description = "${groupItems.size} episodes available in custom feed."
            }
        }
    }

    private data class M3uEntry(
        val group: String,
        val title: String,
        val logo: String?,
        val streamUrl: String,
    )

    companion object {
        private const val PREF_PLAYLIST_URL = "playlist_url"
        private val GROUP_REGEX = Regex("group-title=\"([^\"]*)\"")
        private val LOGO_REGEX = Regex("tvg-logo=\"([^\"]*)\"")
    }
}
