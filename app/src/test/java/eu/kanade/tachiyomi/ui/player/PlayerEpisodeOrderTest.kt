package eu.kanade.tachiyomi.ui.player

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class PlayerEpisodeOrderTest {
    private fun queue(vararg numbers: Double) = numbers.mapIndexed { index, number ->
        Chapter.create().copy(id = index.toLong(), chapterNumber = number)
    }

    @Test
    fun oldestFirstProviderPlaysEpisodeTwoAfterEpisodeOne() {
        val reversed = queue(219.0, 3.0, 2.0, 1.0)
        assertEquals(reversed.reversed(), reversed.inSourcePlaybackOrder())
    }

    @Test
    fun alreadyAscendingQueueAndSeasonResetsArePreserved() {
        for (episodes in listOf(queue(1.0, 2.0, 3.0), queue(3.0, 2.0, 1.0, 3.0, 2.0, 1.0))) {
            assertEquals(episodes, episodes.inSourcePlaybackOrder())
        }
    }

    @Test
    fun specialsDoNotMaskDescendingEpisodes() {
        val episodes = queue(3.0, -1.0, 2.5, 2.0, 1.0)
        assertEquals(episodes.reversed(), episodes.inSourcePlaybackOrder())
    }

    @Test
    fun ambiguousOrMissingNumbersDoNotReorderEpisodes() {
        for (episodes in listOf(queue(), queue(-1.0, 0.0, Double.NaN), queue(1.0, 1.0), queue(1.0, -1.0))) {
            assertEquals(episodes, episodes.inSourcePlaybackOrder())
        }
    }
}
