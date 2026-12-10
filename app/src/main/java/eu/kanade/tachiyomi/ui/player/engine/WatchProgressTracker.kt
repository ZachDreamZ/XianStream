package eu.kanade.tachiyomi.ui.player.engine

/**
 * Snapshot of evaluated episode watch progress & tracker-sync eligibility.
 */
data class WatchProgressEvaluation(
    val secondsWatched: Int,
    val isCompleted: Boolean,
    val shouldSyncTracker: Boolean,
    val clampedSessionDeltaMs: Long,
)

/**
 * Pure, unit-tested watch-progress & tracker-sync engine for XianStream.
 *
 * Prevents two common player tracking bugs:
 * 1. Double-counting session watch time across periodic pause/background saves.
 * 2. Duplicate AniList/MAL/Bangumi tracker sync calls once an episode crosses 85%.
 */
object WatchProgressTracker {

    const val WATCHED_THRESHOLD = 0.85
    private const val MIN_COMPLETABLE_DURATION_MS = 15_000L
    private const val MAX_SINGLE_SESSION_DELTA_MS = 4L * 60L * 60L * 1000L

    /** Returns false when playback never loaded (durationMs <= 0) so saved resume timestamps aren't wiped. */
    fun shouldPersistProgress(durationMs: Long): Boolean = durationMs > 0L

    fun evaluate(
        positionMs: Long,
        durationMs: Long,
        rawSessionDeltaMs: Long,
        alreadySyncedTracker: Boolean,
    ): WatchProgressEvaluation {
        val safePos = positionMs.coerceAtLeast(0L)
        val isCompleted = durationMs >= MIN_COMPLETABLE_DURATION_MS &&
            safePos >= (durationMs * WATCHED_THRESHOLD).toLong()
        val secondsWatched = if (isCompleted) 0 else (safePos / 1000L).toInt()
        val shouldSync = isCompleted && !alreadySyncedTracker
        val clampedDelta = rawSessionDeltaMs.coerceIn(0L, MAX_SINGLE_SESSION_DELTA_MS)
        return WatchProgressEvaluation(
            secondsWatched = secondsWatched,
            isCompleted = isCompleted,
            shouldSyncTracker = shouldSync,
            clampedSessionDeltaMs = clampedDelta,
        )
    }

    /**
     * Resolves the episode number to push to external trackers (AniList/MAL/Kitsu/Bangumi).
     * Uses the parsed chapter/episode number when positive; otherwise falls back to 1-based index.
     */
    fun resolveSyncEpisodeNumber(chapterNumber: Double, episodeIndex: Int): Double {
        return if (chapterNumber > 0.0) {
            chapterNumber
        } else {
            (episodeIndex.coerceAtLeast(0) + 1).toDouble()
        }
    }
}
