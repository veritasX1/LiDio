package io.github.veritasx1.lidio

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.media3.common.MimeTypes
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Card af556d77 (R1): internet radio – the catalogue's answers, playlists, the player's item, Meine Sender and the tab.
 *  Pictures with -Pshots=<folder>. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RadioTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val out = System.getProperty("lidio.shots")
    private val asked = mutableListOf<String>()

    private val catalog = """[
      {"stationuuid":"u1","name":"Testwelle Nord","url":"http://example.org/listen.pls","url_resolved":"https://stream.example.org/nord.mp3",
       "favicon":"","country":"Germany","countrycode":"DE","state":"Schleswig-Holstein","language":"german","tags":"pop,news",
       "codec":"MP3","bitrate":128,"hls":0},
      {"stationuuid":"u2","name":"Testwelle Nord ","url":"https://stream.example.org/nord-aac","url_resolved":"https://stream.example.org/nord-aac",
       "codec":"AAC","bitrate":64,"hls":0},
      {"stationuuid":"u3","name":"Kulturfunk","url":"https://example.org/k/master.m3u8","url_resolved":"https://example.org/k/master.m3u8",
       "favicon":"https://example.org/k.png","country":"Germany","tags":"culture","codec":"AAC","bitrate":96,"hls":1},
      {"stationuuid":"u4","name":"Kaputt","url":"ftp://nope","url_resolved":""}
    ]"""

    @Before @After
    fun clean() {
        context.getSharedPreferences("radio", 0).edit().clear().commit()
        java.io.File(context.cacheDir, "radio").deleteRecursively()
        context.getSharedPreferences("konten", 0).edit().clear().commit()
        LoadCache.clear()
    }

    @Before fun answers() {
        asked.clear()
        Radio.ask = { path -> asked += path; when {
            path.startsWith("/json/stations/") -> catalog
            path.startsWith("/json/tags") -> """[{"name":"jazz","stationcount":900},{"name":"x","stationcount":2}]"""
            path.startsWith("/json/states/") -> """[{"name":"Schleswig-Holstein","stationcount":40}]"""
            else -> "[]"
        } }
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        if (out != null) compose.onAllNodes(androidx.compose.ui.test.isRoot()).onFirst().captureRoboImage("$out/$name.png")
    }

    @Test fun theCatalogueGivesStationsWithoutClicks() {
        val list = Radio.stations(context, StationQuery.Country("DE"))!!
        // The stream as resolved by the catalogue; a second stream of the same station and a broken entry are left out.
        assertEquals(listOf("Testwelle Nord", "Kulturfunk"), list.map { it.name })
        assertEquals("https://stream.example.org/nord.mp3", list[0].url)
        assertTrue(list[1].hls)
        assertEquals("Pop · MP3 128 kbit/s · Germany", list[0].line())
        // Privacy (Kompass): never the click-counting /json/url, never a vote; only the catalogue's lists.
        assertTrue(asked.none { it.contains("/json/url") || it.contains("/json/vote") })
        assertTrue(asked.all { it.contains("hidebroken=true") })
        // The second time from the phone's copy – nothing asked.
        asked.clear()
        assertEquals(2, Radio.stations(context, StationQuery.Country("DE"))!!.size)
        assertTrue(asked.isEmpty())
    }

    @Test fun theKeptListServesWhenTheCatalogueIsAway() {
        Radio.stations(context, StationQuery.Genre("jazz"))
        Radio.ask = { throw java.io.IOException("weg") }
        assertEquals(2, Radio.stations(context, StationQuery.Genre("jazz"), fresh = true)!!.size)
    }

    @Test fun genresWithFewStationsAreLeftOut() {
        assertEquals(listOf("jazz"), Radio.facets(context, Radio.FacetKind.Genre).map { it.name })
        assertEquals("Schleswig-Holstein", Radio.facets(context, Radio.FacetKind.Region, "DE").single().name)
        assertTrue(asked.last().startsWith("/json/states/Germany/"))
    }

    @Test fun playlistsGiveTheirStreams() {
        assertEquals(listOf("http://a.example/1", "http://a.example/2"),
            Radio.playlistEntries("[playlist]\nNumberOfEntries=2\nFile1=http://a.example/1\nTitle1=x\nFile2=http://a.example/2\n"))
        assertEquals(listOf("https://b.example/live.aac"), Radio.playlistEntries("#EXTM3U\n#EXTINF:-1,Test\nhttps://b.example/live.aac\n"))
        assertEquals(listOf("http://c.example/s"), Radio.playlistEntries("<asx><entry><ref href=\"http://c.example/s\"/></entry></asx>"))
    }

    @Test fun theStationsOwnNameIsNoSong() {
        assertEquals(null, Radio.songOf("Deutschlandfunk", "Deutschlandfunk | DLF | MP3 128k"))
        assertEquals(null, Radio.songOf("NDR 2", "NDR 2 (Hamburg)"))
        assertEquals("Adele - Hello", Radio.songOf("Adele - Hello", "Deutschlandfunk | DLF | MP3 128k"))
    }

    @Test fun theStationsSongIsShownOnlyWhenItIsOne() {
        assertEquals("Testband - Testlied", Radio.songOf(" Testband - Testlied ", "Testwelle"))
        assertNull(Radio.songOf("Testwelle", "Testwelle"))
        assertNull(Radio.songOf(" - ", "Testwelle"))
        assertNull(Radio.songOf("Werbung", "Testwelle"))
        assertNull(Radio.songOf(null))
        // Michelle 11.12.: a jingle named after the station, raw fields of Virgin Radio Italy
        assertNull(Radio.songOf("Virgin Radio - Style Rock", "Virgin Radio Italy"))
        assertEquals("LEAP - BLOODLINES", Radio.songOf("LEAP~BLOODLINES~BLOODLINES – SINGLE~2026~~182~~Virgin Radio.mp3", "Virgin Radio Italy"))
    }

    @Test fun aStationsItemGoesPastTheCaches() {
        val s = Radio.stations(context, StationQuery.Country("DE"))!!
        val item = Radio.item(s[1])
        assertTrue(Radio.isRadio(item))
        assertEquals("radio:u3", item.localConfiguration!!.customCacheKey)
        assertEquals(MimeTypes.APPLICATION_M3U8, item.localConfiguration!!.mimeType)
        assertEquals(s[1], Radio.stationOf(item))
        // The player's title: the station, as a title without length (live) – trackOf brings it back after a restart.
        assertEquals("Kulturfunk", trackOf(item)!!.title)
        assertEquals(0, trackOf(item)!!.duration)
    }

    @Test fun meineSenderAndZuletztGehoert() {
        val (a, b) = Radio.stations(context, StationQuery.Country("DE"))!!
        Radio.toggleFavorite(context, a); Radio.toggleFavorite(context, b)
        assertEquals(listOf("u1", "u3"), Radio.favorites(context).map { it.id })
        Radio.moveFavorite(context, 1, 0)
        assertEquals(listOf("u3", "u1"), Radio.favorites(context).map { it.id })
        Radio.toggleFavorite(context, b)
        assertEquals(listOf("u1"), Radio.favorites(context).map { it.id })
        repeat(12) { i -> Radio.heard(context, a.copy(id = "z$i")) }
        Radio.heard(context, a.copy(id = "z3"))
        assertEquals(10, Radio.recent(context).size)
        assertEquals("z3", Radio.recent(context).first().id)
        assertEquals(1, Radio.recent(context).count { it.id == "z3" })
        // „Hörverlauf“ off: nothing is noted.
        Radio.forgetRecent(context); Settings(context).useHistory = false
        Radio.heard(context, a)
        assertTrue(Radio.recent(context).isEmpty())
        Settings(context).useHistory = true
        // The general search looks only on the phone: by name, each station once.
        assertEquals(listOf("u1"), Radio.ownMatching(context, a.name.substring(1, 4).uppercase()).map { it.id })
        assertTrue(Radio.ownMatching(context, "gibt es nicht").isEmpty())
    }

    @Test fun theRadioTab() {
        val (a, _) = Radio.stations(context, StationQuery.Country("DE"))!!
        Radio.toggleFavorite(context, a)
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Navidrome, "http://test", "test", "geheim", "Navidrome (Test)"))
        val state = AppState(accounts, Playback(context)) { FakeServer() }.apply { probe = { _, _ -> true } }
        state.tab = Tab.Radio
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Meine Sender").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Kulturfunk").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithText("Stöbern").fetchSemanticsNodes().isNotEmpty())
        shot("af556d77-radio")
        // The heart takes a station into „Meine Sender“.
        compose.onAllNodesWithText("Kulturfunk").onFirst().assertExists()
        assertFalse(Radio.isFavorite(context, "u3"))
        compose.onAllNodesWithContentDescription("Meine Sender").fetchSemanticsNodes().size.let { assertTrue(it >= 2) }
        compose.onAllNodesWithText("Genres").onFirst().performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Jazz").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf<Route>(Route.RadioFacets(Radio.FacetKind.Genre)), state.stacks[Tab.Radio])
        shot("af556d77-genres")
        compose.onAllNodesWithText("Jazz").onFirst().performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Testwelle Nord").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(asked.any { it.contains("tag=jazz") })
        shot("af556d77-jazz")
    }
}
