package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import androidx.core.content.edit

data class SceneBookmark(
    val id: Long,
    val episodeId: Long,
    val positionMs: Long,
    val label: String,
    val createdAtMs: Long,
)

/**
 * Lightweight, zero-dependency persistent store for per-episode Scene Bookmarks
 * (e.g. favorite fight scenes or breakthrough moments) with deterministic serialization.
 */
object SceneBookmarkStore {

    private const val PREF_NAME = "xianstream_scene_bookmarks"
    private const val KEY_PREFIX = "ep_bookmarks_"
    private const val MAX_BOOKMARKS_PER_EPISODE = 20

    fun getBookmarks(context: Context, episodeId: Long): List<SceneBookmark> {
        if (episodeId <= 0L) return emptyList()
        val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString("$KEY_PREFIX$episodeId", null)
            .orEmpty()
        return deserialize(episodeId, raw)
    }

    fun addBookmark(
        context: Context,
        episodeId: Long,
        positionMs: Long,
        label: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): List<SceneBookmark> {
        if (episodeId <= 0L) return emptyList()
        val clampedPos = positionMs.coerceAtLeast(0L)
        val existing = getBookmarks(context, episodeId)
        val cleanLabel = sanitizeLabel(
            label?.takeIf { it.isNotBlank() }
                ?: "Scene ${SmartSkipController.formatVideoTimestamp(clampedPos / 1000L)}",
        )
        val updated = mergeBookmark(
            existing = existing,
            newBookmark = SceneBookmark(
                id = nowMs,
                episodeId = episodeId,
                positionMs = clampedPos,
                label = cleanLabel,
                createdAtMs = nowMs,
            ),
        )
        persist(context, episodeId, updated)
        return updated
    }

    fun removeBookmark(context: Context, episodeId: Long, bookmarkId: Long): List<SceneBookmark> {
        if (episodeId <= 0L) return emptyList()
        val updated = getBookmarks(context, episodeId).filterNot { it.id == bookmarkId }
        persist(context, episodeId, updated)
        return updated
    }

    fun mergeBookmark(
        existing: List<SceneBookmark>,
        newBookmark: SceneBookmark,
    ): List<SceneBookmark> {
        // Deduplicate bookmarks within 1.5s of an existing scene marker
        val filtered = existing.filterNot { kotlin.math.abs(it.positionMs - newBookmark.positionMs) < 1_500L }
        return (filtered + newBookmark)
            .sortedBy { it.positionMs }
            .take(MAX_BOOKMARKS_PER_EPISODE)
    }

    fun serialize(bookmarks: List<SceneBookmark>): String {
        return bookmarks.joinToString("\n") { b ->
            "${b.id}|${b.positionMs}|${b.createdAtMs}|${sanitizeLabel(b.label)}"
        }
    }

    fun deserialize(episodeId: Long, raw: String): List<SceneBookmark> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence()
            .mapNotNull { line ->
                val parts = line.split("|", limit = 4)
                if (parts.size < 4) return@mapNotNull null
                val id = parts[0].toLongOrNull() ?: return@mapNotNull null
                val pos = parts[1].toLongOrNull()?.coerceAtLeast(0L) ?: return@mapNotNull null
                val created = parts[2].toLongOrNull() ?: 0L
                val label = parts[3].trim().ifBlank { "Scene" }
                SceneBookmark(
                    id = id,
                    episodeId = episodeId,
                    positionMs = pos,
                    label = label,
                    createdAtMs = created,
                )
            }
            .sortedBy { it.positionMs }
            .toList()
    }

    fun sanitizeLabel(input: String): String {
        return input.replace("|", " ")
            .replace("\n", " ")
            .replace("\r", " ")
            .trim()
            .take(48)
            .ifBlank { "Scene" }
    }

    private fun persist(context: Context, episodeId: Long, bookmarks: List<SceneBookmark>) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit {
            if (bookmarks.isEmpty()) {
                remove("$KEY_PREFIX$episodeId")
            } else {
                putString("$KEY_PREFIX$episodeId", serialize(bookmarks))
            }
        }
    }
}
