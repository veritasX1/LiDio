package io.github.veritasx1.lidio

import org.junit.Assert.assertEquals
import org.junit.Test

/** Card aa4935bb: the same genre in several spellings and languages is one tile, its page has the albums of all of them –
 *  the seven tags of Richard's Ubuntu case (and Michelle's test music). */
class GenreNamesTest {
    private val tags = listOf("Pop", "Поп", "Electronic", "Elektronisch", "Электронная музыка", "электроника", "Volksmusik")
        .mapIndexed { i, name -> Genre("g$i", name) }

    @Test fun oneTilePerShownName() {
        val shown = GenreNames.shown(tags)
        assertEquals(listOf("Pop", "Elektronisch", "Volksmusik"), shown.map { GenreNames.local(it.name) })
    }

    @Test fun eachTileCarriesTheOtherSpellings() {
        val shown = GenreNames.shown(tags).associateBy { GenreNames.local(it.name) }
        assertEquals(listOf("Поп"), shown.getValue("Pop").same.map { it.name })
        assertEquals(listOf("Elektronisch", "Электронная музыка", "электроника"), shown.getValue("Elektronisch").same.map { it.name })
        assertEquals(emptyList<String>(), shown.getValue("Volksmusik").same.map { it.name })
    }

    @Test fun unknownCyrillicIsNotShown() {
        assertEquals(emptyList<Genre>(), GenreNames.shown(listOf(Genre("x", "Неизвестный жанр"))))
    }
}
