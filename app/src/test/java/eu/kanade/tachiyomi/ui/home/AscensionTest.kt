package eu.kanade.tachiyomi.ui.home

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga

class AscensionTest {
    private val watched = Manga.create().copy(title = "Soul Land", genre = listOf("Action", "Adventure"))

    @Test
    fun `recommendations favor shared genres and exclude watched series and duplicate sources`() {
        val first = watched.copy(title = "Perfect World")
        val second = watched.copy(title = "Renegade Immortal", genre = listOf("action"))
        val catalog = listOf(
            watched.copy(source = 2, title = "Soul Land [Eng Sub]"),
            second,
            first,
            first.copy(source = 3, title = "Perfect World Episode 101 English Subtitles"),
            watched.copy(title = "Other", genre = null),
        )
        assertEquals(listOf(first, second), recommendations(listOf(watched), catalog))
        assertEquals(emptyList<Manga>(), recommendations(emptyList(), catalog))
    }

    @Test
    fun `missing titles stay distinct and sequels remain discoverable`() {
        val missing = Manga.create().copy(title = "", source = 1, url = "/one")
        assertNotEquals(missing.seriesKey(), missing.copy(url = "/two").seriesKey())
        assertNotEquals(watched.seriesKey(), watched.copy(title = "Soul Land 2").seriesKey())
    }
}
