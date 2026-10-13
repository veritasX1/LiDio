package io.github.veritasx1.lidio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Olaf 05.10.2026: a tap on the artist opens their page like in Apple Music – albums apart from singles & EPs, the text about them readable. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtistPageTest {
    @Test fun singlesAndEpsStandApartFromAlbums() {
        val server = FakeServer()
        val page = server.artistPage("r3")
        assertEquals(listOf("a4"), page.singles.map { it.id })     // "Rauschen" has three titles: an EP
        assertEquals(emptyList<String>(), page.albums.map { it.id })
        assertEquals(listOf("a1", "a2"), server.artistPage("r1").albums.map { it.id })
    }

    @Test fun anArtistIsFoundByName() {
        assertEquals("r2", FakeServer().findArtist("Kreis Quartett"))
    }

    @Test fun serverTextBecomesPlainText() {
        assertEquals("Eine Band aus Köln.\nSeit 1999 & mehr.",
            plainText("Eine Band aus Köln.<br/>Seit 1999 &amp; mehr. <a href=\"https://www.last.fm/music/x\">Read more on Last.fm</a>"))
        assertNull(plainText("  <p></p> "))
        assertNull(plainText(null))
    }

    // Card a2888dc6 (Olaf 13.10.2026): a title by "Michael Jackson & Janet Jackson" belongs to each of them – made-up artists here.
    private fun credits(prefixSearch: Boolean = false) = FakeServer(prefixSearch = prefixSearch, more = listOf(
        Artist("x1", "Alma Nord") to listOf(Album("xa1", "Nordlicht", "Alma Nord", "x1", 2020, trackCount = 9)),
        Artist("x2", "Bert Süd") to listOf(Album("xa2", "Südwind", "Bert Süd", "x2", 2018, trackCount = 10)),
        Artist("x3", "Alma Nord & Bert Süd") to listOf(Album("xa3", "Zusammen", "Alma Nord & Bert Süd", "x3", 2022, trackCount = 2)),
        Artist("x4", "Alma Nord feat. Bert Süd") to listOf(Album("xa4", "Gast", "Alma Nord feat. Bert Süd", "x4", 2023, trackCount = 1)),
        Artist("x5", "Funk & Funke") to emptyList(), Artist("x6", "Cleo West") to emptyList(),
        Artist("x7", "Erde, Wind & Feuer") to emptyList(),
        Artist("x8", "Zora Ost, Bert Süd") to listOf(Album("xa8", "Raumfahrer", "Zora Ost, Bert Süd", "x8", 2024, trackCount = 1))))

    @Test fun aCreditIsSplitIntoItsNames() {
        assertEquals(listOf("A", "B"), Credits.names("A & B"))
        assertEquals(listOf("A", "B"), Credits.names("A feat. B"))
        assertEquals(listOf("A", "B", "C"), Credits.names("A, B ft. C"))
        assertEquals(listOf("A", "B"), Credits.names("A x B"))
        assertEquals(listOf("AC/DC"), Credits.names("AC/DC"))
        assertEquals(listOf("Erika Analog"), Credits.names("Erika Analog"))
    }

    @Test fun aSharedCreditOffersEachKnownArtist() {
        val server = credits()
        assertEquals(listOf("x1", "x2"), server.creditedArtists("Alma Nord & Bert Süd").map { it.id })
        assertEquals(listOf("x1", "x2"), server.creditedArtists("Alma Nord feat. Bert Süd").map { it.id })
        // A band whose halves aren't artists here stays whole: nothing to choose.
        assertEquals(emptyList<String>(), server.creditedArtists("Funk & Funke").map { it.id })
        assertEquals(emptyList<String>(), server.creditedArtists("Alma Nord").map { it.id })
        // Olaf 13.10.2026: also split at commas and "ft." – "A, B & C", "A ft. B"; a band's name with a comma stays whole.
        assertEquals(listOf("x1", "x2", "x6"), server.creditedArtists("Alma Nord, Bert Süd & Cleo West").map { it.id })
        assertEquals(listOf("x1", "x6"), server.creditedArtists("Alma Nord ft. Cleo West").map { it.id })
        assertEquals(listOf("x2", "x6"), server.creditedArtists("Bert Süd featuring Cleo West").map { it.id })
        assertEquals(emptyList<String>(), server.creditedArtists("Erde, Wind & Feuer").map { it.id })
    }

    @Test fun theSharedTitlesAppearAtEachArtist() {
        val server = credits()
        assertEquals(listOf("xa1"), server.artistPageWithShared("x1").albums.map { it.id })
        assertEquals(listOf("xa4", "xa3"), server.artistPageWithShared("x1").singles.map { it.id })
        assertEquals(listOf("xa8", "xa4", "xa3"), server.artistPageWithShared("x2").singles.map { it.id })
        // An artist without shared credits keeps the page as it was.
        assertEquals(server.artistPage("r1"), server.artistPageWithShared("r1"))
    }

    // Michelle 13.10.2026 ("Electric Callboy, FiNCH"): only one part is an artist of its own – it is offered, the credit too.
    @Test fun oneKnownPartIsOffered() {
        assertEquals(listOf("x2"), credits().creditedArtists("Zora Ost, Bert Süd").map { it.id })
    }

    // … and the duet appears at that artist even when the server's search only finds names by their start (Emby).
    @Test fun sharedCreditsAreFoundWithoutTheSearch() {
        val server = credits(prefixSearch = true)
        assertEquals(listOf("xa8", "xa4", "xa3"), server.artistPageWithShared("x2").singles.map { it.id })
    }

    // Card 76af351b (Michelle: 5.5 s per tap): with the whole artist list at hand, a tap asks no search – the list once.
    @Test fun aTapAsksNoSearch() {
        val server = credits()
        server.creditedArtists("Alma Nord & Bert Süd")
        server.artistPageWithShared("x1")
        server.creditedArtists("Zora Ost, Bert Süd")
        assertEquals(0, server.searches)
    }
}
