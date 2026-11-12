package io.github.veritasx1.lidio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Card 1843f577: links to public playlists, and the public variant offers no loading from the internet. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class WebTest {
    @Test fun playlistSites() {
        assertEquals(WebSource.Deezer, WebSource.of("https://www.deezer.com/de/playlist/123"))
        assertEquals(WebSource.Spotify, WebSource.of("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertEquals(WebSource.Other, WebSource.of("kein link"))
    }

    @Test fun links() {
        assertTrue(isLink("https://www.deezer.com/playlist/1")); assertTrue(isLink(" www.example.org/x"))
        assertFalse(isLink("yann tiersen"))
    }

    @Test fun publicVariantHasNoEngine() {
        // Runs for both variants; the public one must never offer loading from the internet.
        if (!Variant.PRIVATE) assertEquals(null, Variant.engine(androidx.test.core.app.ApplicationProvider.getApplicationContext()))
    }

    /** Card f5344b63: the Lader's German sentences (Pi, lader.py) come back in parts – German in, the same German out; unknown as it is. */
    @Test fun laderSentences() {
        for (t in listOf("Lädt …", "Emby liest 12 Titel ein …", "Emby liest ein … 3/12", "Vergleicht mit der Mediathek …",
                "11 von 12 Titeln in der Mediathek, 1 schlechtere Fassung(en) ersetzt, 2 schon in gleicher oder besserer Qualität da (behalten), Playlist „Sommer, Sonne“",
                "12 von 12 Titeln in der Mediathek, 3 Playlists", "Etwas ganz anderes"))
            assertEquals(t, Lader.localize(t))
    }

    /** Card d46a54bc: an album's titles without a number go to the Lader with their place at the source – once each. */
    @Test fun titlesWithoutNumberGetTheirPlace() {
        val lader = TinyHttp { p -> if (p.endsWith("/nummern")) """{"ok":true}""" else null }
        val account = Account("n1", ServerKind.Emby, "http://127.0.0.1:${lader.port}", "u", "tok", userId = "a".repeat(32))
        val tracks = listOf(Track("e1", "Drei (Live)", "Band", ""), Track("e2", "Vier", "Band", "", number = 4), Track("e3", "Fremd", "Band", ""))
        val order = mapOf("drei" to 3, "vier" to 4)
        assertEquals(1, Lader.numbers(account, account.address, tracks, order))
        assertEquals(0, Lader.numbers(account, account.address, tracks, order))
        assertEquals(1, lader.seen.count { it.first.endsWith("/nummern") })
    }
}
