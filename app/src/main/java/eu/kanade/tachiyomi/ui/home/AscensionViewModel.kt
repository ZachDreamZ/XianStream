package eu.kanade.tachiyomi.ui.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.tachiyomi.ui.player.engine.CrossExtensionMirrorResolver
import eu.kanade.tachiyomi.ui.player.engine.NexusSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mihon.domain.manga.model.toDomainManga
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.history.interactor.GetNextChapters
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga

internal data class WatchCard(val manga: Manga, val chapter: Chapter, val durationSeconds: Int)
internal data class HomeShelf(val label: String, val titles: List<Manga>)
internal data class AscensionState(
    val featured: List<Manga> = emptyList(),
    val watching: List<WatchCard> = emptyList(),
    val shelves: List<HomeShelf> = emptyList(),
    val loading: Boolean = true,
    val hasSources: Boolean = false,
    val discoveryFailed: Boolean = false,
)

private data class WatchHistory(val titles: List<Manga>, val watching: List<WatchCard>)
private data class Discovery(
    val popular: Map<Long, List<Manga>> = emptyMap(),
    val recent: Map<Long, List<Manga>> = emptyMap(),
    val hasSources: Boolean = false,
    val loading: Boolean = true,
)

internal fun Manga.seriesKey() = CrossExtensionMirrorResolver.normalizeSeriesTitle(title).ifBlank { "$source:$url" }

internal fun recommendations(history: List<Manga>, catalog: List<Manga>): List<Manga> {
    val seen = history.mapTo(hashSetOf()) { it.seriesKey() }
    val interests = history.flatMap { it.genre.orEmpty() }.groupingBy { it.lowercase() }.eachCount()
    return catalog.filterNot { it.seriesKey() in seen }
        .map { title -> title to title.genre.orEmpty().sumOf { interests[it.lowercase()] ?: 0 } }
        .filter { it.second > 0 }
        .sortedByDescending { it.second }.map { it.first }.distinctBy { it.seriesKey() }.take(12)
}

private fun Map<Long, List<Manga>>.interleaved(): List<Manga> =
    values.flatMap { items -> items.mapIndexed { index, manga -> index to manga } }
        .sortedBy { it.first }.map { it.second }.distinctBy { it.seriesKey() }

private fun buildHome(library: List<LibraryManga>, history: WatchHistory, feed: Discovery): AscensionState {
    val saved = library.map { it.manga }
    val preferred = (history.titles + saved).distinctBy { it.seriesKey() }.associateBy { it.seriesKey() }
    fun canonical(items: List<Manga>) = items.map { preferred[it.seriesKey()] ?: it }.distinctBy { it.seriesKey() }
    val popular = canonical(feed.popular.interleaved())
    val recent = canonical(
        feed.recent.interleaved() + library.filter { it.latestUpload != null }
            .sortedByDescending { it.latestUpload }.map { it.manga },
    )
    val catalog = canonical(popular + recent + saved)
    val picks = recommendations(history.titles, catalog)
    val featured = (picks.take(2) + catalog).distinctBy { it.seriesKey() }
        .sortedBy { it.thumbnailUrl.isNullOrBlank() }.take(5)
    val shelves = buildList {
        if (popular.isNotEmpty()) add(HomeShelf("Trending now", popular.take(12)))
        if (picks.isNotEmpty()) add(HomeShelf("For you", picks))
        if (recent.isNotEmpty()) add(HomeShelf("Recently released", recent.take(16)))
        val gems = popular.drop(12).filterNot { it.seriesKey() in preferred || it in picks || it in recent.take(16) }
        if (gems.isNotEmpty()) add(HomeShelf("Hidden gems", gems.takeLast(12)))
        if (popular.isEmpty() && saved.isNotEmpty()) add(HomeShelf("In your library", saved.take(16)))
    }
    return AscensionState(
        featured,
        history.watching,
        shelves,
        feed.loading,
        feed.hasSources,
        !feed.loading && feed.hasSources && feed.popular.isEmpty() && feed.recent.isEmpty(),
    )
}

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class AscensionViewModel(
    context: Context,
    nexus: NexusSources,
    library: GetLibraryManga,
    history: GetHistory,
    getManga: GetManga,
    nextChapters: GetNextChapters,
    private val networkToLocal: NetworkToLocalManga,
) : ViewModel() {
    private val refresh = MutableStateFlow(0)
    private val discovery = MutableStateFlow(Discovery())
    private val durations = context.getSharedPreferences("episode_durations", Context.MODE_PRIVATE)

    private val watchHistory = history.subscribe("").mapLatest { rows ->
        val titles = mutableListOf<Manga>()
        val cards = mutableListOf<WatchCard>()
        for (row in rows.asSequence().distinctBy { it.mangaId }.take(12)) {
            val manga = getManga.await(row.mangaId) ?: continue
            titles += manga
            val chapters = nextChapters.await(row.mangaId, fromChapterId = row.chapterId, onlyUnread = false)
            val next = chapters.firstOrNull { !it.read } ?: continue
            cards += WatchCard(manga, next, durations.getInt(next.id.toString(), 0))
        }
        WatchHistory(titles, cards.distinctBy { it.manga.seriesKey() })
    }

    internal val state = combine(library.subscribe(), watchHistory, discovery, ::buildHome)
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AscensionState())

    init {
        viewModelScope.launch(Dispatchers.IO) {
            combine(nexus.enabled, refresh) { sources, _ -> sources }.collectLatest { sources ->
                discovery.value = Discovery(hasSources = sources.isNotEmpty())
                val slots = Semaphore(3)
                supervisorScope {
                    for (source in sources) {
                        launch {
                            slots.withPermit {
                                for (latest in listOf(false, true)) {
                                    if (latest && !source.supportsLatest) continue
                                    val items = try {
                                        withTimeoutOrNull(7_000) {
                                            val page = if (latest) {
                                                source.getLatestUpdates(1)
                                            } else {
                                                source.getPopularManga(1)
                                            }
                                            page.mangas.take(24).map { it.toDomainManga(source.id) }
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        null
                                    }
                                    if (items.isNullOrEmpty()) continue
                                    discovery.update {
                                        if (latest) {
                                            it.copy(recent = it.recent + (source.id to items))
                                        } else {
                                            it.copy(popular = it.popular + (source.id to items))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                discovery.update { it.copy(loading = false) }
            }
        }
    }

    fun retry() = refresh.update { it + 1 }

    suspend fun localId(manga: Manga): Long = withContext(Dispatchers.IO) {
        if (manga.id > 0) manga.id else networkToLocal(manga).id
    }
}
