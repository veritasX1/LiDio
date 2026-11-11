package io.github.veritasx1.lidio

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelTest {
    @Test
    fun durations() {
        assertEquals("0:07", duration(7))
        assertEquals("3:07", duration(187))
        assertEquals("1:02:45", duration(3765))
        assertEquals("12 Titel, 48 Minuten", summary(12, 2880))
        assertEquals("1 Titel, 1 Minute", summary(1, 61))
        assertEquals("20 Titel, 1 Std. 5 Min.", summary(20, 3900))
        // Michelle 11.11.: under 30 s it said „0 Minuten“ – Music rounds a short list up to a minute; nothing known stays 0.
        assertEquals("1 Titel, 1 Minute", summary(1, 20))
        assertEquals("3 Titel, 0 Minuten", summary(3, 0))
        assertEquals("Keine Titel", summary(0, 0))
    }

    @Test
    fun coverCacheIgnoresTheLogin() {
        val a = "http://s/rest/getCoverArt?u=x&t=abc&s=111&id=al-1&size=300"
        val b = "http://s/rest/getCoverArt?u=x&t=def&s=222&id=al-1&size=300"
        assertEquals(Covers.cacheKey(a), Covers.cacheKey(b))
        assertEquals(Covers.cacheKey("http://e/Items/1/Images/Primary?maxHeight=300&api_key=A"), Covers.cacheKey("http://e/Items/1/Images/Primary?maxHeight=300&api_key=B"))
    }

    @Test
    fun subsonicTokenLogin() {
        // Subsonic: t = md5(password + salt) – the password itself never goes over the wire.
        assertEquals("26719a1196d2a940705a59634eb18eab", SubsonicServer.md5("sesame" + "c19b2d"))
    }

    @Test
    fun accountsKeepTheSecretSealed() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val accounts = Accounts(context)
        accounts.save(Account("1", ServerKind.Emby, "https://musik", "otto", "token-123", "Emby 4.9", "u1"))
        assertEquals("token-123", Accounts(context).active()?.secret)
        val raw = context.getSharedPreferences("konten", 0).getString("list", "")!!
        assertEquals(false, raw.contains("token-123"))
    }
    /** Card d1799111 (Michelle 13.10.): "Widerrufen" on a middle title left it at the end on Emby – the fresh entry wasn't
     *  listed yet when the move looked for it, and a move could be undone once more by the server. */
    @Test
    fun putBackWaitsForTheServer() {
        val fake = FakeServer()
        val (a, b, c) = fake.tracks.take(3)
        val list = mutableListOf(a, c)   // b was removed from the middle
        var reads = 0; var moves = 0
        val server = object : MusicServer by fake {
            override fun addToPlaylist(playlistId: String, tracks: List<Track>) = true
            override fun playlist(id: String): Pair<Playlist, List<Track>> {
                reads++
                if (reads == 2) list += b                       // the entry shows only on the second read
                if (reads == 3 && moves == 1) { list.remove(b); list += b }   // the server puts it back at the end once
                return Playlist("p1", "Test") to list.toList()
            }
            override fun movePlaylistItem(playlistId: String, from: Int, to: Int, trackId: String): Boolean {
                moves++; if (list[from].id != trackId) return false
                list.add(to, list.removeAt(from)); return true
            }
        }
        assertEquals(true, server.putBack("p1", b, 1, listOf(a.id, b.id, c.id), pause = 1))
        assertEquals(listOf(a, b, c), list)
        assertEquals(2, moves)
        val never = object : MusicServer by fake {
            override fun addToPlaylist(playlistId: String, tracks: List<Track>) = true
            override fun playlist(id: String) = Playlist("p1", "Test") to listOf(a, c)
        }
        assertEquals(false, never.putBack("p1", b, 1, listOf(a.id, b.id, c.id), pause = 1))
    }
}
