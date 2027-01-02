package eu.kanade.presentation.manga

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class EpisodeListTitleTest {
    private val series = "One Hundred Thousand Years of Qi Refining"

    @Test
    fun `keeps episode numbers and subtitles visible without repeating the series`() {
        assertEquals("Episode 345 English Sub", episodeListTitle(series, "$series Episode 345 English Sub"))
        assertEquals("Ep. 12.5 — Return", episodeListTitle(series, "$series - Ep. 12.5 — Return"))
    }

    @Test
    fun `preserves specials and unmatched titles without guessing numbers`() {
        for (title in listOf("$series Special", "$series Season 2 Episode 7", "Other Episode 4", series)) {
            assertEquals(title, episodeListTitle(series, title))
        }
    }
}
