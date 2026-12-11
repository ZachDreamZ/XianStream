package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

enum class CultivationRealm(
    val title: String,
    val minHours: Double,
) {
    QI_CONDENSATION("Qi Condensation", 0.0),
    FOUNDATION("Foundation Est.", 5.0),
    CORE_FORMATION("Core Formation", 15.0),
    NASCENT_SOUL("Nascent Soul", 35.0),
    SOUL_FORMATION("Soul Formation", 70.0),
    VOID_REFINEMENT("Void Refinement", 120.0),
    MAHAYANA("Mahayana", 200.0),
    IMMORTAL_ASCENSION("Immortal Ascension", 350.0),
    ;

    fun nextRealm(): CultivationRealm? = entries.getOrNull(ordinal + 1)
}

data class WatchStatsSnapshot(
    val totalWatchMs: Long = 0L,
    val episodesCompleted: Int = 0,
    val currentStreakDays: Int = 0,
    val lastWatchDateIso: String = "",
    val realm: CultivationRealm = CultivationRealm.QI_CONDENSATION,
    val progressToNextRealm: Float = 0f,
) {
    val totalHours: Double
        get() = totalWatchMs.coerceAtLeast(0L) / 3_600_000.0

    fun formattedHours(): String = String.format(Locale.US, "%.1fh", totalHours)
}

/**
 * Persistent donghua watch statistics & Cultivation Realm progression store.
 * Updated automatically by [DonghuaPlayerViewModel.saveWatchProgress] and displayed in [DonghuaHomeHub].
 */
object WatchStatsStore {

    private const val PREFS_NAME = "xianstream_watch_stats"
    private const val KEY_TOTAL_MS = "total_watch_ms"
    private const val KEY_EPISODES = "episodes_completed"
    private const val KEY_STREAK = "streak_days"
    private const val KEY_LAST_DATE = "last_watch_date"

    fun getSnapshot(context: Context): WatchStatsSnapshot {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val totalMs = prefs.getLong(KEY_TOTAL_MS, 0L).coerceAtLeast(0L)
        val episodes = prefs.getInt(KEY_EPISODES, 0).coerceAtLeast(0)
        val streak = prefs.getInt(KEY_STREAK, 0).coerceAtLeast(0)
        val lastDate = prefs.getString(KEY_LAST_DATE, "").orEmpty()
        return buildSnapshot(totalMs, episodes, streak, lastDate)
    }

    fun recordSession(
        context: Context,
        sessionDeltaMs: Long,
        completedEpisode: Boolean,
        todayIso: String = LocalDate.now().toString(),
    ): WatchStatsSnapshot {
        val current = getSnapshot(context)
        val updated = applySession(current, sessionDeltaMs, completedEpisode, todayIso)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_TOTAL_MS, updated.totalWatchMs)
            .putInt(KEY_EPISODES, updated.episodesCompleted)
            .putInt(KEY_STREAK, updated.currentStreakDays)
            .putString(KEY_LAST_DATE, updated.lastWatchDateIso)
            .apply()
        return updated
    }

    fun applySession(
        current: WatchStatsSnapshot,
        sessionDeltaMs: Long,
        completedEpisode: Boolean,
        todayIso: String,
    ): WatchStatsSnapshot {
        val safeDelta = sessionDeltaMs.coerceIn(0L, 4 * 3_600_000L)
        if (safeDelta <= 0L && !completedEpisode) return current

        val newTotalMs = current.totalWatchMs + safeDelta
        val newEpisodes = current.episodesCompleted + if (completedEpisode) 1 else 0
        val newStreak = computeUpdatedStreak(current.lastWatchDateIso, current.currentStreakDays, todayIso)
        return buildSnapshot(newTotalMs, newEpisodes, newStreak, todayIso)
    }

    fun resolveRealm(totalWatchMs: Long): Pair<CultivationRealm, Float> {
        val hours = totalWatchMs.coerceAtLeast(0L) / 3_600_000.0
        val realm = CultivationRealm.entries.lastOrNull { hours >= it.minHours }
            ?: CultivationRealm.QI_CONDENSATION
        val next = realm.nextRealm() ?: return realm to 1.0f
        val span = (next.minHours - realm.minHours).coerceAtLeast(0.1)
        val progress = ((hours - realm.minHours) / span).toFloat().coerceIn(0f, 1f)
        return realm to progress
    }

    private fun buildSnapshot(
        totalWatchMs: Long,
        episodesCompleted: Int,
        streakDays: Int,
        lastDateIso: String,
    ): WatchStatsSnapshot {
        val (realm, progress) = resolveRealm(totalWatchMs)
        return WatchStatsSnapshot(
            totalWatchMs = totalWatchMs,
            episodesCompleted = episodesCompleted,
            currentStreakDays = streakDays,
            lastWatchDateIso = lastDateIso,
            realm = realm,
            progressToNextRealm = progress,
        )
    }

    private fun computeUpdatedStreak(lastIso: String, currentStreak: Int, todayIso: String): Int {
        if (lastIso.isBlank()) return 1
        if (lastIso == todayIso) return currentStreak.coerceAtLeast(1)
        val gapDays = runCatching {
            ChronoUnit.DAYS.between(LocalDate.parse(lastIso), LocalDate.parse(todayIso))
        }.getOrDefault(99L)
        return when {
            gapDays == 1L -> currentStreak.coerceAtLeast(1) + 1
            gapDays <= 0L -> currentStreak.coerceAtLeast(1)
            else -> 1
        }
    }
}
