package eu.kanade.presentation.manga

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import kotlin.time.Instant

class EpisodeListTitleTest {
    private val series = "One Hundred Thousand Years of Qi Refining"

    @Test
    fun `blank cached titles use the episode path rather than a season or query number`() {
        val chapter = Chapter.create().copy(
            name = " \u200B ",
            url = "/a-will-eternal-season-4-episode-25-multiple-subtitles/?next=/episode-99",
            chapterNumber = 4.0,
        )
        assertTrue(chapter.hasMissingEpisodeTitle("A Will Eternal Season 4"))
        assertEquals("25", chapter.episodeLabelNumber())
        assertEquals("28", chapter.copy(url = "/watch/season-2.html/28").episodeLabelNumber())
        assertEquals("42", chapter.copy(url = "/watch/apotheosis/42?lang=en").episodeLabelNumber())
        assertFalse(chapter.copy(name = "Special").hasMissingEpisodeTitle(series))
        assertTrue(chapter.copy(name = series).hasMissingEpisodeTitle(series))
    }

    @Test
    fun `uses stored fractions but never guesses from source order`() {
        val chapter = Chapter.create().copy(url = "/season-4/", chapterNumber = 12.5)
        assertEquals("12.5", chapter.episodeLabelNumber())
        assertNull(chapter.copy(chapterNumber = -1.0).episodeLabelNumber())
    }

    @Test
    fun `distinguishes sync timestamps from older upload dates`() {
        val chapter = Chapter.create().copy(
            dateFetch = Instant.fromEpochMilliseconds(100023),
            dateUpload = Instant.fromEpochMilliseconds(100000),
        )
        assertTrue(chapter.hasEstimatedEpisodeDate())
        assertFalse(chapter.copy(dateUpload = Instant.fromEpochMilliseconds(1000)).hasEstimatedEpisodeDate())
    }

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
