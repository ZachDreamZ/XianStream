package eu.kanade.tachiyomi.ui.player.engine

import eu.kanade.tachiyomi.source.model.SManga
import tachiyomi.domain.library.model.LibraryManga
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

data class ContinueWatchingEntry(
    val libraryManga: LibraryManga,
    val watchedEpisodes: Long,
    val totalEpisodes: Long,
    val progressFraction: Float,
    val nextEpisodeNumber: Long,
)

data class AiringScheduleDay(
    val dayOfWeek: DayOfWeek,
    val shortLabel: String,
    val entries: List<LibraryManga>,
)

/**
 * Pure aggregation helpers for XianStream's Home Hub:
 * - "Continue Watching" hero rail sorted by most recent playback activity.
 * - Mon–Sun Weekly Donghua Airing Schedule inferred from ongoing series upload cadence.
 */
object DonghuaScheduleHelper {

    fun buildContinueWatchingList(
        items: List<LibraryManga>,
        limit: Int = 8,
    ): List<ContinueWatchingEntry> {
        if (items.isEmpty() || limit <= 0) return emptyList()
        return items
            .asSequence()
            .distinctBy { it.id }
            .filter { it.totalChapters > 0L && (it.lastRead != null || it.readCount > 0L) }
            .sortedWith(
                compareByDescending<LibraryManga> { it.unreadCount > 0L }
                    .thenByDescending { it.lastRead?.toEpochMilliseconds() ?: 0L }
                    .thenByDescending { it.latestUpload?.toEpochMilliseconds() ?: 0L },
            )
            .take(limit)
            .map { lm ->
                val watched = lm.readCount.coerceIn(0L, lm.totalChapters)
                val fraction = (watched.toFloat() / lm.totalChapters.toFloat()).coerceIn(0f, 1f)
                val nextEp = (watched + 1L).coerceAtMost(lm.totalChapters)
                ContinueWatchingEntry(
                    libraryManga = lm,
                    watchedEpisodes = watched,
                    totalEpisodes = lm.totalChapters,
                    progressFraction = fraction,
                    nextEpisodeNumber = nextEp,
                )
            }
            .toList()
    }

    fun buildWeeklyAiringSchedule(
        items: List<LibraryManga>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<AiringScheduleDay> {
        val ongoing = items
            .asSequence()
            .distinctBy { it.id }
            .filter { it.manga.status == SManga.ONGOING.toLong() }
            .toList()

        val grouped = LinkedHashMap<DayOfWeek, MutableList<LibraryManga>>()
        DayOfWeek.entries.forEach { grouped[it] = mutableListOf() }

        for (lm in ongoing) {
            val timestamp = lm.latestUpload ?: lm.chapterFetchedAt ?: continue
            val day = Instant.ofEpochMilli(timestamp.toEpochMilliseconds())
                .atZone(zoneId)
                .dayOfWeek
            grouped[day]?.add(lm)
        }

        return DayOfWeek.entries.map { day ->
            val sorted = grouped[day]
                .orEmpty()
                .sortedByDescending { it.latestUpload?.toEpochMilliseconds() ?: 0L }
            AiringScheduleDay(
                dayOfWeek = day,
                shortLabel = shortDayLabel(day),
                entries = sorted,
            )
        }
    }

    fun shortDayLabel(day: DayOfWeek): String = when (day) {
        DayOfWeek.MONDAY -> "MON"
        DayOfWeek.TUESDAY -> "TUE"
        DayOfWeek.WEDNESDAY -> "WED"
        DayOfWeek.THURSDAY -> "THU"
        DayOfWeek.FRIDAY -> "FRI"
        DayOfWeek.SATURDAY -> "SAT"
        DayOfWeek.SUNDAY -> "SUN"
    }
}
