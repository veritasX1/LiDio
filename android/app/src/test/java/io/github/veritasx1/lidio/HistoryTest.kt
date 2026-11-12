package io.github.veritasx1.lidio

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Olaf 12.11.2026: „die ‚Zuletzt gehört‘ Liste stimmt nicht“ – it is the history now: every source, the last heard on top, once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HistoryTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun track(id: String, path: String? = null) = Track(id, "Titel $id", "Interpret", "Album", path = path)
    private fun item(t: Track, key: String) = Playback.item(FakeServer(), t, 0, key, "https://server/$key")

    @Before fun clean() { History.forget(); context.getSharedPreferences("verlauf", 0).edit().clear().commit() }

    @Test
    fun heardAgainComesBackOnTop() {
        Played.account = "bea"
        listOf("a", "b", "c").forEach { Played.note(context, item(track(it), "s:bea:$it:0")) }
        Played.note(context, item(track("a"), "s:bea:a:0"))
        assertEquals(listOf("a", "c", "b"), History.titles(context, "bea").map { it.id })
    }

    @Test
    fun filesAndTitlesFromTheInternetCountToo() {
        Played.account = "bea"
        Played.note(context, item(track("geladen"), "d:bea:geladen"))
        // A title from the internet played from its file: the key names nobody – the listening user is Played.account.
        Played.note(context, item(track("yt1", "https://music.youtube.com/watch?v=yt1"), "datei:/x/yt1.m4a"))
        val l = History.titles(context, "bea")
        assertEquals(listOf("yt1", "geladen"), l.map { it.id })
        assertEquals("https://music.youtube.com/watch?v=yt1", l[0].path)   // so it plays from the internet again
    }

    @Test
    fun perUserAndKeptAfterARestart() {
        Played.note(context, item(track("x"), "s:carl:x:0"))
        History.forget()                                   // the app started anew – read back from the file
        assertEquals(listOf("x"), History.titles(context, "carl").map { it.id })
        assertEquals(emptyList<String>(), History.titles(context, "bea").map { it.id })
    }

    @Test
    fun keepsTheNewest() {
        (1..History.MAX + 5).forEach { History.note(context, "bea", track("t$it"), at = it.toLong()) }
        val l = History.titles(context, "bea")
        assertEquals(History.MAX, l.size); assertEquals("t${History.MAX + 5}", l.first().id)
    }

    @Test
    fun clearedStaysClearedAfterARestart() {
        History.note(context, "bea", track("a")); History.note(context, "carl", track("c"))
        History.clear(context, "bea"); History.forget()
        assertEquals(emptyList<String>(), History.titles(context, "bea").map { it.id })
        assertEquals(listOf("c"), History.titles(context, "carl").map { it.id })   // only one's own history goes
    }

    /** Michelle 12.11. (Apple-Music abgleich, gap 12): an artist suggested less stays out of the suggestions – only for this user. */
    @Test
    fun fewerSuggestionsPerUser() {
        val a = Track("1", "A", "Las Ketchup", ""); val b = Track("2", "B", "Coldplay", "")
        Fewer.set(context, "bea", a, true)
        assertEquals(listOf("2"), Fewer.filter(context, "bea", listOf(a, b)).map { it.id })
        assertEquals(listOf("1", "2"), Fewer.filter(context, "carl", listOf(a, b)).map { it.id })
        Fewer.set(context, "bea", Track("3", "C", "las ketchup", ""), false)      // the same artist, written differently
        assertEquals(listOf("1", "2"), Fewer.filter(context, "bea", listOf(a, b)).map { it.id })
    }

    /** Michelle 12.11.: the menu says which copy goes – so both copies of a title are known. */
    @Test
    fun bothCopiesAreKnown() {
        val t = track("k1")
        assertEquals(null to null, Offline.copies(context, "bea", t))
        Index.add(context, Offline.downloadKey("bea", t), Index.encode(t).toString(), Index.DOWNLOADED)
        Index.add(context, "s:bea:k1:0", Index.encode(t).toString(), Index.HEARD)
        assertEquals(Offline.downloadKey("bea", t) to "s:bea:k1:0", Offline.copies(context, "bea", t))
    }

    /** Olaf 12.11. (Bluetooth headphones): Play after a restart brings back the queue at its title and place. */
    @Test
    fun theQueueComesBack() {
        assertEquals(null, Resume.load(context))
        val t = Index.encode(track("r1")).toString()
        context.getSharedPreferences("fortsetzen", 0).edit()
            .putString("liste", org.json.JSONArray().put(org.json.JSONObject().put("id", "r0").put("uri", "https://server/a").put("key", "s:bea:r0:0").put("track", t))
                .put(org.json.JSONObject().put("id", "r1").put("uri", "https://server/b").put("key", "s:bea:r1:0").put("track", t)).toString())
            .putInt("index", 1).putLong("position", 42_000L).commit()
        val back = Resume.load(context)!!
        assertEquals(listOf("r0", "r1"), back.mediaItems.map { it.mediaId })
        assertEquals(1, back.startIndex); assertEquals(42_000L, back.startPositionMs)
        assertEquals("s:bea:r1:0", back.mediaItems[1].localConfiguration?.customCacheKey)
        assertEquals("r1", trackOf(back.mediaItems[1])?.id)      // the title travels on, so Played.note and the rows know it
    }
}
