package io.github.veritasx1.lidio

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Card „Lied teilen“: the link and what the receiving LiDio does with it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShareTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before fun clean() { context.getSharedPreferences("konten", 0).edit().clear().commit(); context.getSharedPreferences("serverkennung", 0).edit().clear().commit() }

    @Test
    fun linkRoundTrip() {
        val shared = Shared("ae0c2c1c", "t42", "Weißes Rauschen & mehr", "Erika Analog", "Rauschen #1")
        val link = shared.link()
        assertTrue(link.startsWith("https://lisoftware.de/lidio/t#"))
        assertEquals(shared, Shared.parse(Uri.parse(link)))
        assertTrue("Text: $link", shared.text().contains("„Weißes Rauschen & mehr“ von Erika Analog"))
        // The details are in the fragment: a browser never sends them to the web server.
        assertEquals("/lidio/t", Uri.parse(link).path)
    }

    @Test
    fun otherLinksAreNotOurs() {
        assertNull(Shared.parse(Uri.parse("https://example.com/t#n=x")))
        assertNull(Shared.parse(Uri.parse("https://exampleserver.lisoftware.de/lidio/")))
        assertEquals("Quinte", Shared.parse(Uri.parse("lidio://t#n=Quinte&a=Die%20Testt%C3%B6ne"))?.title)
    }

    @Test
    fun sameServerPlaysThatTitle() = runBlocking {
        val server = FakeServer()
        val accounts = Accounts(context)
        accounts.save(Account("a1", ServerKind.Navidrome, "http://test", "u", "p"))
        val state = AppState(accounts, Playback(context)) { server }.apply { probe = { _, _ -> true } }
        val id = state.shareId(accounts.active()!!, server)
        state.openShared(Shared(id, "a3t2", "Spirale", "Kreis Quartett"))
        assertEquals(true, state.nowPlaying)
        assertEquals(null, state.notice)
    }

    @Test
    fun otherServerFindsTheSongByName() = runBlocking {
        val server = FakeServer()
        val accounts = Accounts(context)
        accounts.save(Account("a1", ServerKind.Navidrome, "http://test", "u", "p"))
        val state = AppState(accounts, Playback(context)) { server }.apply { probe = { _, _ -> true } }
        state.openShared(Shared("fremder-server", "x9", "Spirale", "Kreis Quartett"))
        assertEquals(true, state.nowPlaying)
        state.nowPlaying = false
        state.openShared(Shared("fremder-server", "x9", "Bohemian Rhapsody", "Queen"))
        assertEquals(false, state.nowPlaying)
        assertEquals("„Bohemian Rhapsody“ von Queen ist nicht in deiner Mediathek.", state.notice)
    }

    /** Card 0aaed7d3: an album or an artist's titles as a list link – no playlist id, so the receiver rebuilds it from the own library. */
    @Test
    fun albumTravelsAsListLink() {
        val shared = SharedList("ae0c2c1c", "", "Rundgang", listOf(Wanted("Kreis", "Kreis Quartett"), Wanted("Spirale", "Kreis Quartett")))
        val text = shared.text("Kreis Quartett")
        assertTrue(text, text.startsWith("„Rundgang“ von Kreis Quartett – 2 Titel"))
        val back = SharedList.parse(Uri.parse(text.substringAfter("\n")))
        assertEquals(shared.items, back?.items)
        assertEquals("", back?.id)
        assertTrue(shared.text(null).startsWith("„Rundgang“ – 2 Titel"))
    }

    /** Card 0aaed7d3: a title from the internet into a playlist of the own server – what the library has already goes straight in. */
    @Test
    fun netTitleTheLibraryHasGoesStraightIn() {
        val fake = FakeServer()
        val added = mutableListOf<Pair<String, List<Track>>>()
        val own = object : MusicServer by fake {
            override fun addToPlaylist(playlistId: String, tracks: List<Track>): Boolean { added += playlistId to tracks; return true }
        }
        val web = object : MusicServer by FakeServer() { override val kind = ServerKind.Web }
        val accounts = Accounts(context)
        accounts.save(Account("a1", ServerKind.Navidrome, "http://test", "u", "p"))
        val state = AppState(accounts, Playback(context)) { own }.apply { probe = { _, _ -> true } }
        val fromNet = Track("yt1", "Spirale", "Kreis Quartett", "", path = "https://music.youtube.com/watch?v=yt1")
        assertEquals(0, state.addAnywhere(web, own, "p1", listOf(fromNet)))
        assertEquals(listOf("p1" to listOf("a3t2")), added.map { (p, t) -> p to t.map { it.id } })
        // Not in the library and no LiDio-Lader (Navidrome / LiDio): it doesn't pretend to have worked.
        val unknown = Track("yt2", "Gibt es nicht", "Niemand", "", path = "https://music.youtube.com/watch?v=yt2")
        assertNull(state.addAnywhere(web, own, "p1", listOf(unknown)))
        // Titles of the own server go in as they are.
        assertEquals(0, state.addAnywhere(own, own, "p1", listOf(fake.tracks[0])))
        assertEquals("a1t1", added.last().second.single().id)
        // A Navidrome account keeps titles from the internet with their source (no Lader there).
        assertTrue(state.addTarget(web) === web)
    }
}
