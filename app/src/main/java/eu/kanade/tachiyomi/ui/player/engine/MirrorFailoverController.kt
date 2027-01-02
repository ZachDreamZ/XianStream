package eu.kanade.tachiyomi.ui.player.engine

import eu.kanade.tachiyomi.source.model.Video

data class MirrorFailoverResult(
    val nextIndex: Int,
    val nextQuality: String,
    val reason: String,
)

/**
 * Automatic stream-mirror failover controller for multi-server donghua extensions.
 * Hot-swaps to the next healthy mirror when a server stalls past [STALL_FAILOVER_THRESHOLD_MS]
 * or throws a network/HTTP error (403/502/timeout), preserving playback position.
 */
object MirrorFailoverController {

    const val STALL_FAILOVER_THRESHOLD_MS = 8_000L

    /**
     * Picks the next untried mirror from [videos], excluding [currentIndex] and [failedIndices].
     * Prefers the current resolution, then the highest remaining resolution so quality stays crisp after failover.
     */
    fun pickNextHealthyMirror(
        videos: List<Video>,
        currentIndex: Int,
        failedIndices: Set<Int>,
        reason: String,
    ): MirrorFailoverResult? {
        if (videos.size <= 1) return null
        val excluded = failedIndices + currentIndex
        val candidates = videos.indices.filter { it !in excluded }
        if (candidates.isEmpty()) return null

        val preferred = TrackSelectorHelper.parseQualityHeight(videos.getOrNull(currentIndex)?.quality.orEmpty())
        val bestIdx = candidates.maxWithOrNull(
            compareBy<Int> { preferred > 0 && TrackSelectorHelper.parseQualityHeight(videos[it].quality) == preferred }
                .thenBy { TrackSelectorHelper.parseQualityHeight(videos[it].quality) }
                .thenBy { if (TrackSelectorHelper.isSixtyFpsLabel(videos[it].quality)) 1 else 0 }
                .thenByDescending { it },
        ) ?: candidates.first()

        val label = videos[bestIdx].quality.ifBlank { "Mirror ${bestIdx + 1}" }
        return MirrorFailoverResult(
            nextIndex = bestIdx,
            nextQuality = label,
            reason = reason,
        )
    }

    fun shouldTriggerStallFailover(
        isBuffering: Boolean,
        bufferingElapsedMs: Long,
        mirrorCount: Int,
        failedCount: Int,
    ): Boolean {
        if (!isBuffering) return false
        if (mirrorCount <= 1) return false
        if (failedCount >= mirrorCount - 1) return false
        return bufferingElapsedMs >= STALL_FAILOVER_THRESHOLD_MS
    }
}
