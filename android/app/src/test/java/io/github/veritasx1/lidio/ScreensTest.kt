@file:OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)

package io.github.veritasx1.lidio

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.swipeUp
import org.robolectric.shadows.ShadowLooper
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Card 1: the screens after Apple Music, light and dark. Pictures with -Pshots=<folder>. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val out = System.getProperty("lidio.shots")
    private val server = FakeServer()

    private fun shot(name: String) {
        compose.waitForIdle()
        if (out != null) compose.onAllNodes(androidx.compose.ui.test.isRoot()).onFirst().captureRoboImage("$out/$name.png")
    }

    private fun state(): AppState {
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Navidrome, "http://test", "test", "geheim", "Navidrome (Test)"))
        // "Klassisch" unless a test switches to "Modern" itself (Modern is the default since 05.10.2026).
        return AppState(accounts, Playback(context)) { server }.apply { probe = { _, _ -> true }; modern = false }
    }

    @Before
    fun clean() { context.getSharedPreferences("konten", 0).edit().clear().commit(); LoadCache.clear() }

    /** Card b83d7561 (Olaf 13.10.2026): a single title onto a Mixtape – the menu offers only the Mixtapes, a new one is marked. */
    @Test
    fun aTitleGoesOntoAMixtape() {
        val added = mutableListOf<Pair<String, List<Track>>>()
        val marked = mutableListOf<String>()
        val emby = object : MusicServer by server {
            override val kind = ServerKind.Emby
            override fun playlists() = listOf(Playlist("p1", "Lieblingstöne", 4), Playlist("m1", "Testkassette", 2, mixtape = true))
            override fun addToPlaylist(playlistId: String, tracks: List<Track>) = added.add(playlistId to tracks)
            override fun markMixtape(playlistId: String, on: Boolean) = marked.add(playlistId)
        }
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        val track = server.tracks.first()
        val open = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent { LiDioTheme(dark = false) { if (open.value) TrackMenu(state, emby, track) { open.value = false } } }
        compose.onNodeWithText("Zur Playlist hinzufügen …").assertExists()
        compose.onNodeWithText("Zum Mixtape hinzufügen …").performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Testkassette").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Lieblingstöne").assertCountEquals(0)
        shot("23-zum-mixtape")
        compose.onNodeWithText("Testkassette").performClick()
        compose.waitUntil(3000) { added.isNotEmpty() }
        assertEquals("m1" to listOf(track), added.single())

        // A new Mixtape from the same menu: created with the title, then marked as Mixtape on the server.
        // The menu closes itself after adding (off the main thread) – reopened before that, the late close shut it again (flaky on Mike).
        compose.waitUntil(3000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); !open.value }
        compose.runOnUiThread { open.value = true }
        compose.waitUntil(3000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); compose.onAllNodesWithText("Zum Mixtape hinzufügen …").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Zum Mixtape hinzufügen …").performClick()
        // The picker comes after the titles are fetched on the main dispatcher – wait for it as the first time does.
        compose.waitUntil(3000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); compose.onAllNodesWithText("Neues Mixtape …").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Neues Mixtape …").performClick()
        compose.onNodeWithContentDescription("Name des Mixtapes").performTextInput("Zweite Kassette")
        compose.onNodeWithText("Anlegen").performClick()
        compose.waitUntil(3000) { marked.isNotEmpty() }
        assertEquals("Zweite Kassette" to listOf(track), server.created.last())
        assertEquals(listOf("neu0"), marked)
        compose.waitUntil(3000) { state.notice == "Mixtape „Zweite Kassette“ angelegt." }
    }

    /** Card 29f2d48d (Olaf 13.10.2026): titles in a Mixtape move – "Bearbeiten", then the ≡ (dragged) or, without dragging,
     *  the accessibility action "Nach oben"; the server gets each move with the title's old and new place. */
    @Test
    fun mixtapeTitlesMove() {
        val five = server.tracks.take(5)
        val moves = mutableListOf<List<Any>>()
        val emby = object : MusicServer by server {
            override val kind = ServerKind.Emby
            override fun playlist(id: String) = Playlist("m1", "Testkassette", 5, mixtape = true) to five
            override fun movePlaylistItem(playlistId: String, from: Int, to: Int, trackId: String) = moves.add(listOf(playlistId, from, to, trackId))
        }
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        compose.setContent { LiDioTheme(dark = false) { PlaylistScreen(state, emby, Route.PlaylistPage("m1", "Testkassette")) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Bearbeiten").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Bearbeiten").performClick()
        compose.onAllNodesWithContentDescription("Verschieben").assertCountEquals(5)
        compose.onAllNodesWithText("Musik hinzufügen").assertCountEquals(0)
        shot("24-mixtape-bearbeiten")

        // Without dragging: the fifth one place up.
        val fifth = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))[4].fetchSemanticsNode()
        compose.runOnUiThread { fifth.config[SemanticsActions.CustomActions].first { it.label == "Nach oben" }.action() }
        compose.waitUntil(3000) { moves.isNotEmpty() }
        assertEquals(listOf("m1", 4, 3, five[4].id), moves.single())

        // Dragging the ≡ of the (now) fourth row three rows up puts it first.
        val rowPx = with(compose.density) { 60.dp.toPx() }
        compose.onAllNodesWithContentDescription("Verschieben")[3].performTouchInput {
            down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, -rowPx), 50); moveBy(androidx.compose.ui.geometry.Offset(0f, -rowPx), 50)
            moveBy(androidx.compose.ui.geometry.Offset(0f, -rowPx), 50); up() }
        compose.waitUntil(3000) { moves.size == 2 }
        assertEquals(listOf("m1", 3, 0, five[4].id), moves[1])
        compose.onNodeWithText("Fertig").performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Bearbeiten").fetchSemanticsNodes().isNotEmpty() }
    }

    /** Card baed7aed (Olaf 10.11.: „eigenen knopf“): the ↓ of a playlist from the internet offers "onto the phone" and, as its own
     *  button, "Auf den Server übernehmen" – no switch; onto the phone makes nothing on the server. */
    @Test
    fun aTitleFromTheOwnServerShowsItsDownload() {
        // Olaf 11.11.: after "Alle laden" the titles the server had still showed ↓ – they came onto the phone from the server.
        val fake = FakeServer()
        val hit = fake.tracks.first().let { WebHit("https://example.invalid/${it.id}", it.title, it.artist, it.album, it.duration, null) }
        val key = Offline.downloadKey("test", fake.tracks.first())
        OwnCopy.remember(context, hit.key, key)
        compose.setContent { LiDioTheme(dark = true) { WebLoadButton(hit) } }
        compose.onNodeWithContentDescription("Laden").assertExists()     // remembered, but not on the phone (yet): ↓ as before
        compose.runOnUiThread { Offline.live[key] = 0.4f }
        compose.onNodeWithContentDescription("Wird vom Server geladen").assertExists()
        compose.runOnUiThread { Offline.live.remove(key); Index.add(context, key, Index.encode(fake.tracks.first()).toString(), Index.DOWNLOADED); Offline.revision.intValue++ }
        compose.onNodeWithContentDescription("Geladen").assertExists()
        compose.runOnUiThread { Index.remove(context, key) }
    }

    /** Olaf 12.11.2026: „lieber nur einen button, der sowohl auf das handy als auch auf den server lädt“ – one tap, no sheet:
     *  the playlist comes onto the server (made there) and onto the phone. */
    @Test
    fun aNetPlaylistHasOneButtonForPhoneAndServer() {
        val fake = FakeServer()
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        Settings(context).wifiOnly = false
        val emby = object : MusicServer by fake { override val kind = ServerKind.Emby }
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        val hits = fake.tracks.take(2).map { WebHit("https://example.invalid/${it.id}", it.title, it.artist, it.album, it.duration, null) }
        compose.setContent { LiDioTheme(dark = false) { WebListButton(hits, state, "Testliste aus dem Netz") } }
        compose.onNodeWithContentDescription("Alle 2 aufs Telefon und auf den Server laden").performClick()
        compose.onAllNodesWithText("Alle 2 aufs Telefon laden").assertCountEquals(0)     // no choice any more
        compose.onAllNodesWithText("Auf den Server übernehmen").assertCountEquals(0)
        compose.waitUntil(5000) { ShadowLooper.idleMainLooper(); fake.created.isNotEmpty() }
        assertEquals("Testliste aus dem Netz", fake.created.first().first)
    }

    /** Off WLAN with „Nur über WLAN laden“ the one button asks once: now over mobile data, or wait. */
    @Test
    fun offWifiTheOneButtonAsksNowOrWait() {
        val fake = FakeServer()
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        Settings(context).wifiOnly = true
        val emby = object : MusicServer by fake { override val kind = ServerKind.Emby }
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        val hits = fake.tracks.take(2).map { WebHit("https://example.invalid/${it.id}", it.title, it.artist, it.album, it.duration, null) }
        compose.setContent { LiDioTheme(dark = false) { WebListButton(hits, state, "Testliste ohne WLAN") } }
        compose.onNodeWithContentDescription("Alle 2 aufs Telefon und auf den Server laden").performClick()
        if (!Settings(context).unmetered()) {
            compose.onNodeWithText("Auf WLAN warten").assertExists()
            compose.onNodeWithText("Jetzt laden").assertExists()
        }
        Settings(context).wifiOnly = false
    }

    /** Card 59ffe2fe (Michelle 0.4.3z, „60er – Alle Hits“): once the head has scrolled away a bar lies under back and the buttons,
     *  and the small title keeps clear of "Bearbeiten". */
    @Test
    fun playlistBarAfterScrolling() {
        val many = List(40) { i -> server.tracks[i % server.tracks.size] }
        val emby = object : MusicServer by server {
            override val kind = ServerKind.Emby
            override fun playlist(id: String) = Playlist("p6", "60er – Alle Hits", many.size) to many
        }
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = true }
        compose.setContent { LiDioTheme(dark = true) {
            androidx.compose.runtime.CompositionLocalProvider(LocalModern provides true) {
                PlaylistScreen(state, emby, Route.PlaylistPage("p6", "60er – Alle Hits")) } } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Bearbeiten").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithTag("Seitenleiste").assertCountEquals(0)
        repeat(3) { compose.onAllNodes(androidx.compose.ui.test.isRoot()).onFirst().performTouchInput { swipeUp(bottom * 0.9f, top + 20f, 300) } }
        ShadowLooper.idleMainLooper(); compose.waitForIdle()
        compose.onAllNodesWithTag("Seitenleiste").assertCountEquals(1)
        shot("26-playlist-leiste")
        val title = compose.onAllNodesWithText("60er – Alle Hits").fetchSemanticsNodes().minBy { it.boundsInRoot.top }.boundsInRoot
        val edit = compose.onNodeWithText("Bearbeiten").fetchSemanticsNode().boundsInRoot
        assertTrue("Titel $title liegt auf Bearbeiten $edit", title.right <= edit.left)
    }

    /** Card d1799111 (Michelle: a title added by mistake could not go again): "Bearbeiten" → red minus → "Entfernen" takes it
     *  out on the server at once; "Widerrufen" puts it back at its place (added, then moved). */
    @Test
    fun mixtapeTitlesGo() {
        val five = server.tracks.take(5)
        val list = five.toMutableList()   // the server's playlist
        val removed = mutableListOf<List<Any>>(); val added = mutableListOf<String>(); val moves = mutableListOf<List<Any>>()
        val emby = object : MusicServer by server {
            override val kind = ServerKind.Emby
            override fun playlist(id: String) = Playlist("m1", "Testkassette", 5, mixtape = true) to list.toList()
            override fun removeFromPlaylist(playlistId: String, index: Int, trackId: String) =
                removed.add(listOf(playlistId, index, trackId)).also { list.removeAt(index) }
            override fun addToPlaylist(playlistId: String, tracks: List<Track>) = added.addAll(tracks.map { it.id }).also { list += tracks }
            override fun movePlaylistItem(playlistId: String, from: Int, to: Int, trackId: String) =
                moves.add(listOf(playlistId, from, to, trackId)).also { list.add(to, list.removeAt(from)) }
        }
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        compose.setContent { LiDioTheme(dark = false) { PlaylistScreen(state, emby, Route.PlaylistPage("m1", "Testkassette")) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Bearbeiten").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Bearbeiten").performClick()
        compose.onNodeWithContentDescription("„${five[1].title}“ entfernen").performClick()
        shot("26-mixtape-entfernen")
        compose.onNodeWithText("Entfernen").performClick()
        compose.waitUntil(3000) { removed.isNotEmpty() }
        assertEquals(listOf("m1", 1, five[1].id), removed.single())
        compose.onAllNodesWithContentDescription("Verschieben").assertCountEquals(4)
        compose.waitUntil(3000) { state.undo != null }
        assertEquals("„${five[1].title}“ aus dem Mixtape entfernt.", state.notice)
        compose.runOnUiThread { state.undo!!.second() }
        compose.waitUntil(3000) { moves.isNotEmpty() }
        assertEquals(listOf(five[1].id), added)
        assertEquals(listOf("m1", 4, 1, five[1].id), moves.single())
        compose.waitUntil(3000) { list == five }
    }

    /** Card fc184653 (Olaf: „wir halten uns hier an apple“): taking a loaded title out of a Mixtape only changes the list –
     *  the download stays on the phone, also once the title is in the Mixtape again. */
    @Test
    fun aRemovedTitleKeepsItsDownload() {
        val five = server.tracks.take(5)
        val list = five.toMutableList()
        val emby = object : MusicServer by server {
            override val kind = ServerKind.Emby
            override fun playlist(id: String) = Playlist("m1", "Testkassette", list.size, mixtape = true) to list.toList()
            override fun removeFromPlaylist(playlistId: String, index: Int, trackId: String) = list.removeAt(index).let { true }
            override fun addToPlaylist(playlistId: String, tracks: List<Track>) = list.addAll(tracks)
        }
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        val key = Offline.downloadKey("test", five[1])
        Index.add(context, key, Index.encode(five[1]).put("uri", "http://download").toString(), Index.DOWNLOADED)
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        compose.setContent { LiDioTheme(dark = false) { PlaylistScreen(state, emby, Route.PlaylistPage("m1", "Testkassette")) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Bearbeiten").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("Auf dem Handy und auf dem Server", substring = true).assertCountEquals(1)
        compose.onNodeWithText("Bearbeiten").performClick()
        compose.onNodeWithContentDescription("„${five[1].title}“ entfernen").performClick()
        compose.onNodeWithText("Entfernen").performClick()
        compose.waitUntil(3000) { list.size == 4 }
        compose.onNodeWithText("Fertig").performClick()
        assertTrue(Index.entry(context, key) != null)
        emby.addToPlaylist("m1", listOf(five[1]))   // "Musik hinzufügen" puts it in again
        compose.runOnUiThread { LoadCache.clear(); state.generation++ }
        compose.waitUntil(3000) { compose.onAllNodesWithText(five[1].title).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("Auf dem Handy und auf dem Server", substring = true).assertCountEquals(1)
        Index.remove(context, key)
    }

    /** Card ff0a17f0 (Olaf: „too sweet ist definitiv schon auf dem Server gewesen“): a playlist from the internet plays what the
     *  own server has from the server; the rest stays the internet's – with its address, so it streams in the same queue. */
    @Test
    fun aPlaylistFromTheInternetPlaysTheServersCopy() {
        val st = state()
        val web = object : MusicServer by server { override val kind = ServerKind.Web }
        val net = listOf(Track("yt1", "Too Sweet", "Hozier", "Unheard"), Track("yt2", "Fremd", "Niemand", ""))
        OwnMatches.found.clear()
        assertTrue(OwnMatches.queue(st, web, net) == null)                     // nothing known on the server: plays as it is
        OwnMatches.own = st.account!!.id to server
        OwnMatches.found[net[0].asHit(web).key] = server.tracks.first()
        val (own, queue) = OwnMatches.queue(st, web, net)!!
        assertTrue(own === server)
        assertEquals(server.tracks.first(), queue[0])
        assertTrue(queue[1].path!!.startsWith("https://"))
        OwnMatches.found.clear(); OwnMatches.own = null
    }

    /** Card 121e96f0 (Michelle: after a jump scrolling up loaded nothing): a jump starts the list in the middle, less() puts the
     *  page before it in front – down to the first title – and more() goes on after it. */
    @Test
    fun aJumpLoadsBothWays() = kotlinx.coroutines.runBlocking {
        val all = (0 until 1000).map { "T$it" }
        val pages = Pages<String>(200) { offset, size -> all.drop(offset).take(size) }
        pages.jump(650)
        // Michelle 11.11.: a jump shows a small first page (40) at once.
        assertEquals(650, pages.start); assertEquals("T650", pages.items.first()); assertEquals(40, pages.items.size)
        assertEquals(200, pages.less())
        assertEquals(450, pages.start); assertEquals("T450", pages.items.first())
        pages.less(); pages.less(); pages.less()
        assertEquals(0, pages.start); assertEquals("T0", pages.items.first()); assertEquals(0, pages.less())
        assertEquals("T689", pages.items.last())
        while (!pages.done) pages.more()
        assertEquals(1000, pages.items.size); assertEquals("T999", pages.items.last())
    }

    /** Card f2c5617f (Olaf: the categories loaded anew every time): kept on the phone with their colours and kin; a value younger
     *  than a day is not asked again. */
    @Test
    fun categoriesAreKept() {
        val genres = listOf(Genre("g1", "Rock", 0xFFFA2D48, listOf(Genre("g2", "Hardrock"))), Genre("g3", "Jazz"))
        GenresDisk.write(context, "test:genres", genres)
        assertEquals(genres, GenresDisk.read(context, "test:genres"))
        TextDisk.write(context, "test:kachel", null); assertEquals(null, TextDisk.read(context, "test:kachel"))
        LoadAge.mark(context, "test:genres")
        assertTrue(LoadAge.youngerThan(context, "test:genres", 24 * 3_600_000L)); assertFalse(LoadAge.youngerThan(context, "test:nie", 24 * 3_600_000L))
    }

    /** Card 121e96f0 (Michelle: „The Middle“ had a heading „T“ amid the M's): headings come from the server's sort name. */
    @Test
    fun headingsFollowTheSortName() {
        val tracks = listOf(Track("t0", "_ : Leoncavallo", "Testband", "", sortName = "_ : leoncavallo"),
            Track("t1", "Madonna Song", "Testband", "", sortName = "madonna song"),
            Track("t2", "The Middle", "Testband", "", sortName = "middle"),
            Track("t3", "Mötley", "Testband", "", sortName = "motley"),
            Track("t4", "Nevermind", "Testband", "", sortName = "nevermind"))
        val headings = sectionRows(tracks).filterIsInstance<String>()
        assertEquals(listOf("#", "M", "N"), headings)
        val rows = sectionRows(tracks)
        assertTrue(rows.indexOf("M") < rows.indexOfFirst { (it as? Track)?.id == "t2" } && rows.indexOfFirst { (it as? Track)?.id == "t2" } < rows.indexOf("N"))
    }

    /** Card 121e96f0 (Michelle: the first jump took 21–27 s; the counting question was exact every time, correcting it made it
     *  worse): the count is the place; only when it fails the halving is asked. */
    @Test
    fun theCountIsThePlace() = kotlinx.coroutines.runBlocking {
        val pages = Pages<String>(200) { offset, size -> List(size) { "x${offset + it}" } }
        var slow = 0
        assertEquals(19965, quickPlace("M", pages, { it }, { 19965 }, { slow++; 0 })); assertEquals(0, slow)
        assertEquals(303, quickPlace("M", pages, { it }, { null }, { slow++; 303 })); assertEquals(1, slow)
    }

    /** Card 483109af (iOS 18 Music Haptics): a kick every half second is found as a beat each time; a steady hum and the cymbals'
     *  hiss are not. */
    @Test
    fun beatsAreFoundInTheLowEnd() {
        val rate = 44100
        val finder = BeatFinder { rate }
        val n = (rate * 0.046).toInt()
        fun window(t: Long): FloatArray = FloatArray(n) { i ->
            val time = t / 1000.0 - (n - i).toDouble() / rate
            val sinceKick = time - Math.floor(time / 0.5) * 0.5
            val kick = if (sinceKick < 0.06) 0.8 * Math.sin(2 * Math.PI * 60 * sinceKick) * (1 - sinceKick / 0.06) else 0.0
            val hiss = 0.05 * Math.sin(2 * Math.PI * 9000 * time)
            val hum = 0.03 * Math.sin(2 * Math.PI * 100 * time)
            (kick + hiss + hum).toFloat()
        }
        var beats = 0
        var t = 0L
        while (t < 4000) { if (finder.look(window(t), t) != null) beats++; t += 23 }
        assertTrue("found $beats beats in 4 s at 120 bpm", beats in 6..9)
    }

    /** Card 121e96f0 (Michelle: „-M-“, „“Weird Al”“, „[.que]“, „@“, „*NSYNC“ stood first): like Apple Music, punctuation in
     *  front is passed over, accents count as their letter, digits and signs go under „#“ at the end. */
    @Test
    fun artistsSortLikeAppleMusic() {
        val names = listOf("-M-", "\u201cWeird Al\u201d Yankovic", "[.que]", "@", "*NSYNC", "Ärzte", "Abba", "2Pac", "Zaz", "Mötley Crüe")
        val sections = Alpha.sections(names) { it }
        assertEquals(listOf("A", "M", "N", "Q", "W", "Z", "#"), sections.map { it.first })
        assertEquals(listOf("Abba", "Ärzte"), sections.first().second)
        assertEquals(listOf("-M-", "Mötley Crüe"), sections[1].second)
        assertEquals(setOf("2Pac", "@"), sections.last().second.toSet())
    }

    /** Card 483109af (iOS: 1×–2× by a long press on play): the speed reads with the language's decimal sign. */
    @Test
    fun speedsReadLikeTheLanguage() {
        val before = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.GERMANY)
        assertEquals(listOf("1×", "1,25×", "1,5×", "2×"), listOf(1f, 1.25f, 1.5f, 2f).map { speedLabel(it) })
        java.util.Locale.setDefault(before)
    }

    /** Card e10b7a49 (Michelle: start page, dark cover „Russian Trance“ beside light ones – „Mediathek“ 3.1:1): the bars' glass
     *  picks light or dark glass and a tint so the writing keeps 4.5:1 over the worst fifth of what lies behind. */
    @Test
    fun theBarsGlassKeepsItsWritingReadable() {
        val white = List(160) { floatArrayOf(0.97f, 0.97f, 0.97f) }
        val darkCover = List(40) { floatArrayOf(0.08f, 0.05f, 0.12f) }
        // All light: light glass, the usual tint.
        assertEquals(false, GlassTone.decide(white, current = false).first)
        // A fifth dark cover under light glass: black writing would fail at the usual tint – either light glass gets stronger
        // or the glass turns dark; whatever is chosen gives 4.5:1 over the worst fifth.
        val (dark, tint) = GlassTone.decide(white + darkCover, current = false)
        val worst = if (dark) floatArrayOf(0.97f, 0.97f, 0.97f) else floatArrayOf(0.08f, 0.05f, 0.12f)
        val glass = if (dark) floatArrayOf(0x2C / 255f, 0x2C / 255f, 0x2E / 255f) else floatArrayOf(1f, 1f, 1f)
        val mixed = FloatArray(3) { tint * glass[it] + (1 - tint) * worst[it] }
        // The grey second line (GreyOnGlass of the writing) is the hardest – it keeps 4.5:1 (Michelle: „Joongle“ 3.0:1 / 2.6:1).
        val text = if (dark) floatArrayOf(0xEB / 255f, 0xEB / 255f, 0xF5 / 255f) else floatArrayOf(0x3C / 255f, 0x3C / 255f, 0x43 / 255f)
        val grey = FloatArray(3) { GreyOnGlass * text[it] + (1 - GreyOnGlass) * mixed[it] }
        assertTrue(GlassTone.contrast(GlassTone.luminance(mixed), GlassTone.luminance(grey)) >= 4.5f)
        assertTrue(tint > 0.35f || dark)
        // All dark under dark glass stays dark (no flicker).
        assertEquals(true, GlassTone.decide(darkCover, current = true).first)
        // Olaf 11.11.: the bars keep the theme's kind of glass – over a dark fifth the light glass only gets more tint, enough for 4.5:1.
        val t = GlassTone.tintFor(white + darkCover, dark = false)
        val mixedLight = FloatArray(3) { t * 1f + (1 - t) * floatArrayOf(0.08f, 0.05f, 0.12f)[it] }
        val greyLine = FloatArray(3) { GreyOnGlass * floatArrayOf(0x3C / 255f, 0x3C / 255f, 0x43 / 255f)[it] + (1 - GreyOnGlass) * mixedLight[it] }
        assertTrue(t > 0.35f && GlassTone.contrast(GlassTone.luminance(mixedLight), GlassTone.luminance(greyLine)) >= 4.5f)
        assertEquals(0.35f, GlassTone.tintFor(white, dark = false), 0.001f)
        // Michelle 11.11. (194fe99a): over white, dark glass turns light at once – it no longer stays because it still carries.
        assertEquals(false, GlassTone.decide(white, current = true).first)
        // A mid grey keeps whatever it is (no flicker in between).
        val midGrey = List(200) { floatArrayOf(0.62f, 0.62f, 0.62f) }
        assertEquals(true, GlassTone.decide(midGrey, current = true).first); assertEquals(false, GlassTone.decide(midGrey, current = false).first)
    }

    /** Card cb121663: the symbols small in front of the artist line – the grey phone's area is 48 × 30 dp but reaches only
     *  downwards, so it is easy to hit and never covers the title above (Michelle 11.11.). */
    @Test
    fun theSmallPhoneIsStillEasyToHit() {
        var tapped = 0
        compose.setContent { LiDioTheme(dark = true) {
            PlaceSymbols(Place(Have.No, onTap = { tapped++ }, tapLabel = "Auf dieses Telefon laden"), Place(Have.Yes), Place(Have.Unknown), compact = true)
        } }
        val phone = compose.onNodeWithContentDescription("Auf dieses Telefon laden").assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(30.dp)
        // It starts just above the symbol (2 dp) and reaches down – never up into a title above the line.
        val symbols = compose.onNodeWithContentDescription("Auf dem Server", substring = true).getUnclippedBoundsInRoot()
        val area = phone.getUnclippedBoundsInRoot()
        assertTrue(area.top >= symbols.top - 2.dp - 0.5.dp && area.bottom > symbols.bottom + 10.dp)
        phone.performClick()
        compose.waitForIdle()
        assertEquals(1, tapped)
    }

    /** Card 7817570f (Olaf: after ↓ the server symbol stayed grey, though the Lader had put the title there): the server's place
     *  follows the Lader's job – grey, a ring while it loads, red once it is done. */
    @Test
    fun theServerSymbolFollowsTheLader() {
        val key = "https://music.youtube.com/watch?v=lader-test"
        assertEquals(Have.No, serverPlace(context, key, Have.No).have)
        Lader.jobs[key] = "laden" to ""
        assertTrue(serverPlace(context, key, Have.No).loading?.isNaN() == true)
        Lader.jobs[key] = "fertig" to ""
        assertEquals(Have.Yes, serverPlace(context, key, Have.No).have)
        Lader.jobs[key] = "fehler" to "kaputt"
        assertEquals(Have.Unknown, serverPlace(context, key, Have.Unknown).have)
        Lader.jobs.remove(key)
    }

    /** Michelle 11.11. (card 7efa5c90): TalkBack must hear which of „Aus · Hören · Bearbeiten“ is chosen. */
    @Test
    fun theChosenSegmentIsSaid() {
        val chosen = androidx.compose.runtime.mutableIntStateOf(1)
        compose.setContent { LiDioTheme(dark = false) { Segmented(listOf("Aus", "Hören", "Bearbeiten"), chosen.intValue) { chosen.intValue = it } } }
        compose.onNodeWithText("Hören").assertIsSelected()
        compose.onNodeWithText("Aus").assertIsNotSelected()
        compose.onNodeWithText("Bearbeiten").performClick()
        compose.onNodeWithText("Bearbeiten").assertIsSelected()
        compose.onNodeWithText("Hören").assertIsNotSelected()
    }

    /** Michelle 11.11. (0.4.48): a missing line said "Auf dem Server …" – the title had been there once and was deleted. In a
     *  missing line only a load finished now counts; its place comes from "3 · " (Sean Paul before HIM). */
    @Test
    fun aMissingLineIsNotOnTheServer() {
        val key = "https://music.youtube.com/watch?v=einst-da"
        Keep.onServer(context, key)
        assertEquals(Have.Yes, serverPlace(context, key, Have.No).have)
        assertEquals(Have.No, serverPlace(context, key, Have.No, remembered = false).have)
        Lader.jobs[key] = "fertig" to ""
        assertEquals(Have.Yes, serverPlace(context, key, Have.No, remembered = false).have)
        Lader.jobs.remove(key)
        // Michelle 11.11.: a title once done may go to the Lader again (deleted since, or wanted in another playlist) – only a job
        // on its way blocks a second one.
        Lader.jobs[key] = "laden" to ""; assertTrue(Lader.running(key))
        Lader.jobs[key] = "fertig" to ""; assertFalse(Lader.running(key))
        Lader.jobs[key] = "fehler" to "x"; assertFalse(Lader.running(key))
        Lader.jobs.remove(key)
        val line = missingLine(0, Wanted("Get Busy", "Sean Paul"))
        assertEquals(1, MissingNote.position(line)); assertEquals("Sean Paul", MissingNote.wanted(line).artist)
    }

    /** Card 5f02495f (Olaf 11.11.): three symbols, said in words – red/grey alone is not enough for TalkBack. */
    @Test
    fun threePlacesInWords() {
        assertEquals("Auf dem Handy und im Netz, nicht auf dem Server", placesSentence(Have.Yes, Have.No, Have.Yes))
        assertEquals("Auf dem Server, nicht auf dem Handy, nicht geprüft: Netz", placesSentence(Have.No, Have.Yes, Have.Unknown))
        assertEquals("Weder auf dem Handy noch auf dem Server", placesSentence(Have.No, Have.No, null))
        // Michelle 11.11. (a folder on this phone): the unknown ones apart, not to be read as „auf dem Server“.
        assertEquals("Auf dem Handy, nicht geprüft: Server und Netz", placesSentence(Have.Yes, Have.Unknown, Have.Unknown))
        assertEquals("Weder auf dem Handy noch auf dem Server noch im Netz", placesSentence(Have.No, Have.No, Have.No))
        assertEquals("Wird aufs Handy geladen, auf dem Server, nicht geprüft: Netz", placesSentence(Have.Yes, Have.Yes, Have.Unknown, loadingPhone = true))
    }

    /** Card 5f02495f: a server title not on the phone – grey phone; a tap loads it, and its ring stands in the phone's place. */
    @Test
    fun aGreyPhoneLoadsOntoThePhone() {
        var tapped = 0
        var live by mutableStateOf<Float?>(null)
        compose.setContent { LiDioTheme(dark = true) {
            PlaceSymbols(Place(Have.No, live, onTap = { tapped++; live = Float.NaN }, tapLabel = "Auf dieses Telefon laden"), Place(Have.Yes), Place(Have.Unknown))
        } }
        compose.onNodeWithContentDescription("Auf dem Server, nicht auf dem Handy, nicht geprüft: Netz").assertExists()
        compose.onNodeWithContentDescription("Auf dieses Telefon laden").performClick()
        compose.waitForIdle()
        assertEquals(1, tapped)
        compose.onAllNodesWithContentDescription("Auf dieses Telefon laden").assertCountEquals(0)   // loading: no second download
    }

    /** Card d1799111: on an own playlist the title's menu ends in red with "Aus Playlist entfernen". */
    @Test
    fun playlistMenuRemoves() {
        var gone = false
        compose.setContent { LiDioTheme(dark = false) { TrackMenu(state(), server, server.tracks.first(), "Aus Playlist entfernen" to { gone = true }) { } } }
        compose.onNodeWithText("Aus Playlist entfernen").performClick()
        assertTrue(gone)
    }

    /** Card 6088ff17 (Michelle: a playlist made by mistake stayed for ever): long press → red "Aus Mediathek löschen" last →
     *  the question → "Löschen" deletes it on the server and takes its pin away; "Abbrechen" leaves everything as it is. */
    @Test
    fun playlistsCanGo() {
        val deleted = mutableListOf<String>()
        val emby = object : MusicServer by server {
            override val kind = ServerKind.Emby
            override fun deletePlaylist(playlistId: String) = deleted.add(playlistId)
            // Olaf 12.11.: really deleted only when nobody else has it.
            override fun sharing(playlistId: String) = Sharing(listOf(ShareUser("a", "Erika", "none")), everyone = false, perUser = true)
        }
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        val pin = Pin("playlist", "p1", "Testplaylist", null)
        Pins.toggle(context, "test", pin)
        var open by mutableStateOf(true)
        compose.setContent { LiDioTheme(dark = false) { if (open) CollectionMenu(state, emby, pin, null, mixtape = false) { open = false } } }
        compose.onNodeWithText("Aus Mediathek entfernen").performScrollTo().performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Playlist löschen?").fetchSemanticsNodes().isNotEmpty() }
        shot("27-playlist-loeschen")
        compose.onNodeWithText("Abbrechen").performClick()
        compose.waitForIdle()
        assertTrue(deleted.isEmpty())
        compose.runOnUiThread { open = true }
        compose.waitForIdle()
        compose.onNodeWithText("Aus Mediathek entfernen").performScrollTo().performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Löschen").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Löschen").performClick()
        // The deleting runs on the main dispatcher (menuScope outlives the menu) – Robolectric's main looper must turn.
        compose.waitUntil(3000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); deleted.isNotEmpty() }
        compose.waitUntil(3000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); state.notice == "„Testplaylist“ gelöscht." }
        assertEquals(listOf("p1"), deleted)
        assertFalse(Pins.has(context, "test", "p1"))
    }

    /** Olaf 12.11. („wenn erika jetzt wild playlists entfernt, sollen sie für mich selber noch sichtbar sein“): a playlist others have
     *  only leaves one's own library – never deleted for them; one not made by oneself, or when the server cannot tell, the same. */
    @Test
    fun aSharedPlaylistOnlyLeavesOnesOwnLibrary() {
        val deleted = mutableListOf<String>(); val gone = mutableListOf<String>()
        var share: Sharing? = Sharing(listOf(ShareUser("a", "Erika", "write")), everyone = false, perUser = true)
        val emby = object : MusicServer by server {
            override val kind = ServerKind.Emby
            override fun deletePlaylist(playlistId: String) = deleted.add(playlistId)
            override fun hidePlaylist(playlistId: String, name: String, hidden: Boolean): Boolean { if (hidden) gone.add(playlistId); return true }
            override fun sharing(playlistId: String) = share
        }
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        val pin = Pin("playlist", "p1", "Testplaylist", null)
        var open by mutableStateOf(true)
        compose.setContent { LiDioTheme(dark = false) { if (open) CollectionMenu(state, emby, pin, null, mixtape = false) { open = false } } }
        compose.onNodeWithText("Aus Mediathek entfernen").performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Aus deiner Mediathek entfernen?").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Für Erika bleibt", substring = true).assertExists()
        compose.onNodeWithText("Entfernen").performClick()
        compose.waitUntil(3000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); gone.isNotEmpty() }
        assertEquals(listOf("p1"), gone); assertTrue(deleted.isEmpty())
        // The server cannot say who has it: the safe way.
        assertTrue(removePlan(object : MusicServer by emby { override fun sharing(playlistId: String): Sharing? = throw ServerError("weg") }, "p1").keep)
        share = Sharing(emptyList(), everyone = false, perUser = true, canManage = false, foreign = true)
        assertTrue(removePlan(emby, "p1").keep)
    }

    /** Card 5e74e833 (iOS Music): a title already in the playlist – asked first; "Nicht hinzufügen" adds nothing. */
    @Test
    fun aTitleTwiceIsAskedFirst() {
        val added = mutableListOf<String>()
        val emby = object : MusicServer by server {
            override val kind = ServerKind.Emby
            override fun playlists() = listOf(Playlist("p1", "Testplaylist", 4))
            override fun addToPlaylist(playlistId: String, tracks: List<Track>): Boolean { added += tracks.map { it.id }; return true }
        }
        val state = AppState(Accounts(context), Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        val already = server.playlist("p1").second.first()
        var open by mutableStateOf(true)
        compose.setContent { LiDioTheme(dark = false) { if (open) PlaylistPicker(state, emby, listOf(already)) { open = false } } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Testplaylist").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Testplaylist").performClick()
        compose.waitUntil(3000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); compose.onAllNodesWithText("Bereits vorhanden").fetchSemanticsNodes().isNotEmpty() }
        shot("28-bereits-vorhanden")
        // Emby keeps a title once (Michelle 0.4.3u): no "Trotzdem", only the honest "OK".
        compose.onAllNodesWithText("Trotzdem hinzufügen").assertCountEquals(0)
        compose.onNodeWithText("OK").performClick()
        compose.waitForIdle()
        assertTrue(added.isEmpty())
        assertFalse(open)
    }

    /** Card 6088ff17: Mixtapes have their own "Zum Mixtape hinzufügen" – "Zur Playlist hinzufügen" lists only the playlists. */
    @Test
    fun noMixtapesAmongThePlaylists() {
        val emby = object : MusicServer by server {
            override val kind = ServerKind.Emby
            override fun playlists() = listOf(Playlist("p1", "Testplaylist", 3), Playlist("m1", "Testkassette", 2, mixtape = true))
        }
        val state = AppState(Accounts(context), Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        compose.setContent { LiDioTheme(dark = false) { PlaylistPicker(state, emby, server.tracks.take(1)) { } } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Testplaylist").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Testkassette").assertCountEquals(0)
    }

    /** Card b83d7561: Navidrome cannot mark Mixtapes – there the title's menu stays as it was. */
    @Test
    fun noMixtapeRowWithoutMixtapes() {
        compose.setContent { LiDioTheme(dark = false) { TrackMenu(state(), server, server.tracks.first()) { } } }
        compose.onNodeWithText("Zur Playlist hinzufügen", substring = true).assertExists()
        compose.onAllNodesWithText("Zum Mixtape hinzufügen", substring = true).assertCountEquals(0)
    }

    /** Card 4521aad4 (Olaf 13.10.2026): in "Musik hinzufügen" a tap on the row hears the title, a tap on another switches,
     *  once more stops; ＋ still adds, and the queue stays untouched. */
    @Test
    fun addMusicHearsATitleFirst() {
        val added = mutableListOf<Pair<String, List<Track>>>()
        val emby = object : MusicServer by server {
            override val kind = ServerKind.Emby
            override fun addToPlaylist(playlistId: String, tracks: List<Track>) = added.add(playlistId to tracks)
        }
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        compose.setContent { LiDioTheme(dark = false) { AddMusicScreen(state, emby, Route.AddMusic("m1", "Testkassette", mixtape = true)) } }
        val (first, second) = server.tracks.sortedBy { it.title }.take(2)
        compose.waitUntil(3000) { compose.onAllNodesWithText(first.title).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(first.title).onFirst().performClick()
        compose.waitUntil(3000) { Sample.playing == first.id }
        compose.onAllNodes(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
            "Wird vorgehört – antippen beendet")).assertCountEquals(1)
        shot("25-musik-hinzufuegen-vorhoeren")
        compose.onAllNodesWithText(second.title).onFirst().performClick()
        compose.waitUntil(3000) { Sample.playing == second.id }
        compose.onAllNodesWithText(second.title).onFirst().performClick()
        compose.waitUntil(3000) { Sample.playing == null }
        compose.onAllNodesWithContentDescription("Hinzufügen").onFirst().performClick()
        compose.waitForIdle()
        compose.waitUntil(3000) { added.isNotEmpty() }
        assertEquals("m1", added.single().first)
        assertEquals(emptyList<Track>(), state.playback.queue)
        compose.runOnUiThread { Sample.release() }
    }

    /** Card a6ffa818: a search in "Musik hinzufügen" without a match says so, with the word. */
    @Test
    fun addMusicSaysWhenNothingIsFound() {
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        val emby = object : MusicServer by server { override val kind = ServerKind.Emby }
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        compose.setContent { LiDioTheme(dark = false) { AddMusicScreen(state, emby, Route.AddMusic("m1", "Testkassette", mixtape = true)) } }
        compose.onNodeWithContentDescription("Suchen").performTextInput("xyzq")
        compose.waitUntil(3000) { compose.onAllNodesWithText("Auf deinem Server nichts zu „xyzq“.").fetchSemanticsNodes().isNotEmpty() }
    }

    /** Card 8df487e8: a title row shows the server again as soon as its download is removed, without reopening the page. */
    @Test
    fun aRowNoticesTheRemovedDownload() {
        val track = Track("t1", "Moll", "Die Testtöne", "Zweite Welle", "al2", 14, 3, 1, 2023, "al2")
        Index.add(context, "d:acc1:t1", Index.encode(track).put("uri", "http://download").toString(), Index.DOWNLOADED)
        compose.setContent {
            Offline.revision.intValue
            androidx.compose.foundation.text.BasicText(if (Offline.stored(context, "acc1", track) != null) "Telefon" else "Server")
        }
        compose.onNodeWithText("Telefon").assertExists()
        compose.runOnUiThread { Offline.removed(context, "d:acc1:t1") }   // what the download manager calls when it is done
        compose.onNodeWithText("Server").assertExists()
        context.getSharedPreferences("offline", 0).edit().clear().commit()
    }

    /** Card bffbdecd: on the artist's page what stands stays – while the albums load, empty tiles hold their place under the
     *  top titles, and "Über …" only comes below them once they are in (before, it stood there first and was pushed down). */
    @Test
    fun artistPageKeepsItsOrderWhileLoading() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val slow = object : MusicServer by server {
            override fun artistHead(id: String) = ArtistInfo(Artist("r2", "Kreis Quartett"), server.tracks.take(3), about = "Ein Testquartett.")
            override fun artistPage(id: String): ArtistInfo { gate.await(); return server.artistPage(id).copy(top = server.tracks.take(3), about = "Ein Testquartett.") }
        }
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Navidrome, "http://test", "test", "geheim", "Navidrome (Test)"))
        val state = AppState(accounts, Playback(context)) { slow }.apply { probe = { _, _ -> true }; modern = false }
        state.tab = Tab.Library; state.stacks[Tab.Library] = listOf(Route.Library, Route.ArtistPage("r2", "Kreis Quartett"))
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Top-Titel").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Alben").assertExists()   // the placeholder's place
        compose.onAllNodesWithText("Über Kreis Quartett").assertCountEquals(0)
        shot("22-interpret-laedt")
        gate.countDown()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Über Kreis Quartett").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("Rundgang von Kreis Quartett").assertCountEquals(1)
        compose.onNodeWithText("Top-Titel").assertExists()
        shot("23-interpret-fertig")
    }

    @Test
    fun welcomeAsksForAServer() {
        // The private variant has no welcome form (its own test).
        org.junit.Assume.assumeFalse(Variant.PRIVATE)
        val state = AppState(Accounts(context), Playback(context)) { server }.apply { probe = { _, _ -> true } }
        compose.setContent { LiDioTheme(dark = true) { LiDioApp(state) } }
        compose.onNodeWithText("Willkommen bei LiDio").assertExists()
        compose.onNodeWithText("Emby").assertExists()
        shot("01-willkommen")
        // Without address the form says what is missing instead of trying.
        compose.onNodeWithText("Verbinden").performClick()
        compose.onNodeWithText("Bitte Adresse und Benutzername eintragen.").assertExists()
    }

    @Test
    fun startAndLibrary() {
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.onNodeWithText("Neu erschienen").assertExists()   // card b9812a3d: "Neu" folded into Start, at the top
        compose.onNodeWithText("Zuletzt gespielt").assertExists()
        shot("02-start-hell")
        compose.onNodeWithContentDescription("Mediathek").performClick()
        compose.onNodeWithText("Interpreten").assertExists()
        shot("03-mediathek-hell")
        compose.onNodeWithText("Interpreten").performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Kreis Quartett").fetchSemanticsNodes().isNotEmpty() }   // loads in the background
        compose.onAllNodesWithText("Mediathek").assertCountEquals(2)   // the way back in the nav bar, and the tab
        shot("04-interpreten-hell")
    }

    /** Card d894cc42: "Modern" – glass tab bar with Search as its own circle, back as a round button (no text). */
    @Test
    fun modernLook() {
        val state = state()
        state.modern = true
        compose.setContent { LiDioTheme(dark = true) { LiDioApp(state) } }
        compose.onNodeWithText("Neu erschienen").assertExists()
        compose.onNodeWithContentDescription("Suchen").assertExists()
        shot("20-modern-start")
        compose.onNodeWithContentDescription("Mediathek").performClick()
        compose.onNodeWithText("Interpreten").performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Kreis Quartett").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Zurück zu Mediathek").assertExists()
        compose.onAllNodesWithText("Mediathek").assertCountEquals(1)   // only the tab – the back button has no text in iOS 26
        shot("21-modern-interpreten")
        compose.onNodeWithContentDescription("Zurück zu Mediathek").performClick()
        compose.onNodeWithText("Interpreten").assertExists()
    }

    /** Card 100fe1a1: the bar shrinks over several frames (no swap in one frame) and a tap on the circle brings it back. */
    @Test
    fun modernBarShrinksSoftly() {
        val state = state()
        state.modern = true
        compose.setContent { LiDioTheme(dark = true) { LiDioApp(state) } }
        compose.onNodeWithText("Neu erschienen").assertExists()
        compose.mainClock.autoAdvance = false
        state.chromeSmall = true
        for (ms in listOf(0, 60, 120, 180)) {
            compose.mainClock.advanceTimeBy(if (ms == 0) 16 else 60)
            if (out != null) compose.onAllNodes(androidx.compose.ui.test.isRoot()).onFirst().captureRoboImage("$out/22-leiste-$ms.png")
        }
        compose.mainClock.advanceTimeBy(400)
        compose.mainClock.autoAdvance = true
        shot("22-leiste-klein")
        compose.onNodeWithContentDescription("Start – Leiste zeigen").performClick()
        compose.waitForIdle()
        assert(!state.chromeSmall)
        compose.onNodeWithContentDescription("Mediathek").assertExists()
        compose.onAllNodesWithContentDescription("Start – Leiste zeigen").assertCountEquals(0)
    }

    @Test
    fun albumPlaysFromTheTappedTitle() {
        val state = state()
        compose.setContent { LiDioTheme(dark = true) { LiDioApp(state) } }
        compose.onAllNodesWithContentDescription("Sinus & Söhne von Die Testtöne").onFirst().performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Wiedergabe").fetchSemanticsNodes().isNotEmpty() }   // loads in the background
        compose.onNodeWithText("Wiedergabe").assertExists()
        state.playback.preview(server.tracks[2], server.tracks.take(6))
        shot("05-album-dunkel")
    }

    /** Card cfbba4ad (Apple Music, point 7): ★ on an album page, then „Nur Favoriten“ in Alben shows only that album. */
    @Test
    fun aFavouriteAlbumIsFilteredInAlben() {
        val starred = java.util.concurrent.CopyOnWriteArrayList<Triple<ItemKind, String, Boolean>>()
        val fav = object : MusicServer by server {
            override fun setFavoriteItem(kind: ItemKind, id: String, on: Boolean) = starred.add(Triple(kind, id, on))
            override fun favoriteItems(): Set<String> = emptySet()
            override fun favoriteAlbums(order: AlbumOrder) = server.albums(order).filter { a -> starred.any { it.second == a.id && it.third } }
        }
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Navidrome, "http://test", "test", "geheim", "Navidrome (Test)"))
        val state = AppState(accounts, Playback(context)) { fav }.apply { probe = { _, _ -> true }; modern = false }
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        state.open(Route.AlbumPage("a5"))
        compose.waitUntil(3000) { compose.onAllNodesWithContentDescription("Favorit").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Favorit").performClick()
        compose.waitUntil(3000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); starred.isNotEmpty() }
        assertEquals(Triple(ItemKind.Album, "a5", true), starred.single())
        compose.onNodeWithContentDescription("Aus Favoriten entfernen").assertExists()

        state.open(Route.Albums)
        // Michelle 12.11.: the filter is the ★ at the top right on every list.
        compose.waitUntil(3000) { compose.onAllNodesWithContentDescription("Nur Favoriten").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Nur Favoriten").performClick()
        compose.waitUntil(3000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); compose.onAllNodesWithText("Sampler Nr. 1").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, compose.onAllNodesWithText(server.albums(AlbumOrder.Newest).first { it.id != "a5" }.title).fetchSemanticsNodes().size)
        state.accounts.context.getSharedPreferences("einstellungen", 0).edit().remove("albenNurFavoriten").commit()
    }

    @Test
    fun compilationShowsTheArtists() {
        val state = state()
        compose.setContent { LiDioTheme(dark = true) { LiDioApp(state) } }
        state.open(Route.AlbumPage("a5"))
        compose.waitUntil(3000) { compose.onAllNodesWithText("Kreis Quartett").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Kreis Quartett").onFirst().assertExists()
    }

    @Test
    fun nowPlaying() {
        val state = state()
        state.playback.preview(server.tracks[2], server.tracks.take(6))
        state.nowPlaying = true
        compose.setContent { LiDioTheme(dark = true) { LiDioApp(state) } }
        compose.onNodeWithContentDescription("Pause").assertExists()
        compose.onNodeWithContentDescription("Position im Titel").assertExists()
        shot("06-wiedergabe")
        // Card ac276900: the "•••" menu – its shadow fades out softly (picture of the whole screen, the menu is a window of its own).
        compose.onNodeWithContentDescription("Mehr").performClick()
        compose.onNodeWithText("Ausgabegerät", substring = true).assertExists()
        // Card 0aaed7d3: like every title's menu, "Zur Playlist hinzufügen …" (no Mixtapes on Navidrome).
        compose.onNodeWithText("Zur Playlist hinzufügen", substring = true).assertExists()
        compose.onAllNodesWithText("Zum Mixtape hinzufügen", substring = true).assertCountEquals(0)
        compose.waitForIdle()
        if (out != null) com.github.takahirom.roborazzi.captureScreenRoboImage("$out/06b-mehr-menue.png")
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithContentDescription("Als Nächstes").performClick()
        compose.onNodeWithText("Oktave").assertExists()
        shot("07-als-naechstes")
    }

    /** Michelle 11.11.: an empty playlist has „Wiedergabe“/„Zufall“ greyed – nothing to play. */
    @Test
    fun nothingToPlayIsGreyed() {
        compose.setContent { LiDioTheme(dark = false) { PlayButtons(state(), server, emptyList()) } }
        compose.onNodeWithText("Wiedergabe").assertIsNotEnabled()
        compose.onNodeWithText("Zufall").assertIsNotEnabled()
    }

    /** Card 77d30692 on Android: an empty page shows a symbol, a heading and how something gets there (iOS ContentUnavailableView). */
    @Test
    fun anEmptyPageSaysWhatBelongsThere() {
        compose.setContent { LiDioTheme(dark = false) { EmptyState(Symbol.Star, "Noch keine Lieblingstitel", "Tippe auf ★.") } }
        compose.onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Heading)).assertExists()
        compose.onNodeWithText("Noch keine Lieblingstitel", substring = true).assertExists()
        compose.onNodeWithText("Tippe auf ★.", substring = true).assertExists()
    }

    /** Card 3130d2bc (Olaf: Leaf Dog – Photosynthesis landed on the phone, not on the server): the ↓ of an album from the internet
     *  brings it onto the phone and the server (Olaf 12.11.: one button). */
    @Test
    fun anAlbumFromTheInternetCanGoOntoTheServer() {
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        val state = AppState(accounts, Playback(context)) { server }.apply { probe = { _, _ -> true }; modern = false }
        val album = Album("w1", "Photosynthesis", "Leaf Dog")
        val hits = listOf(WebHit("https://music.youtube.com/watch?v=aaaaaaaaaaa", "Erstes Blatt", "Leaf Dog"),
            WebHit("https://music.youtube.com/watch?v=bbbbbbbbbbb", "Zweites Blatt", "Leaf Dog"))
        Settings(context).wifiOnly = false
        compose.setContent { LiDioTheme(dark = false) { WebListButton(hits, state, album = album) } }
        // Olaf 12.11.: one button – it says what it does, and there is no sheet with two ways any more.
        compose.onNodeWithContentDescription("Alle 2 aufs Telefon und auf den Server laden").assertExists()
        compose.onAllNodesWithText("Auf den Server laden").assertCountEquals(0)
    }

    /** Card f33cfee4 (Michelle 11.11., 200 %): the row grows with the text – the subtitle stays whole inside it – and a large title
     *  with buttons beside it keeps its whole word. */
    @Test
    fun bigTextKeepsRowsAndTitlesWhole() {
        compose.setContent {
            val d = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 2f)) {
                LiDioTheme(dark = false) {
                    androidx.compose.foundation.lazy.LazyColumn {
                        largeTitle("Mediathek", trailing = { Label("Bearbeiten", 17f) })
                        item { ListRow("Claude Tag-Test", "Mixtape", height = 68.dp, subtitleSymbol = Symbol.Cassette, modifier = androidx.compose.ui.Modifier.testTag("row")) }
                    }
                }
            }
        }
        val row = compose.onNode(androidx.compose.ui.test.hasTestTag("row")).fetchSemanticsNode().boundsInRoot
        val sub = compose.onNodeWithText("Mixtape").fetchSemanticsNode().boundsInRoot
        assertTrue("Unterzeile $sub in Zeile $row", sub.bottom <= row.bottom + 0.5f)
        val title = compose.onNodeWithText("Mediathek").fetchSemanticsNode()
        val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        title.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
        assertFalse("„Mediathek“ gekürzt", layout.first().hasVisualOverflow)
    }

    /** Card 3391e845 (Michelle 11.11., no TalkBack on Olaf's phone): a title in „Als Nächstes“ offers „Entfernen“ as an action of
     *  its own, and it takes the title out; the capsules are switches that say on/off. */
    @Test
    fun theQueueSaysRemoveAndSwitches() {
        val state = state()
        state.playback.preview(server.tracks[2], server.tracks.take(6))
        state.nowPlaying = true
        compose.setContent { LiDioTheme(dark = true) { LiDioApp(state) } }
        compose.onNodeWithContentDescription("Als Nächstes").performClick()
        compose.waitForIdle()
        val next = server.tracks[3]
        compose.onNodeWithText(next.title).assertExists()
        val node = compose.onAllNodes(SemanticsMatcher("Entfernen für ${next.title}") { n ->
            n.config.getOrElseNullable(SemanticsActions.CustomActions) { null }?.any { it.label == "Entfernen" } == true &&
                n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { null }?.any { next.title in it } == true
        }).onFirst().fetchSemanticsNode()
        compose.runOnUiThread { node.config[SemanticsActions.CustomActions].first { it.label == "Entfernen" }.action() }
        compose.waitForIdle()
        assertFalse(state.playback.queue.any { it.id == next.id })
        compose.onAllNodesWithText(next.title).assertCountEquals(0)
        for (name in listOf("Zufall", "Autoplay")) {
            compose.onNodeWithContentDescription(name).assert(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.ToggleableState))
        }
    }

    /** Card 6a4d3294 (Michelle, 200 % Schrift): the "•••" menu stays on the screen – "Teilen …" is not pushed above its top. */
    @Test
    fun nowPlayingMenuWithBigText() {
        val state = state()
        state.playback.preview(server.tracks[2], server.tracks.take(6))
        state.nowPlaying = true
        compose.setContent {
            val d = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 2f)) {
                LiDioTheme(dark = true) { LiDioApp(state) } }
        }
        compose.onNodeWithContentDescription("Mehr").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Teilen", substring = true).assertExists()
        // Robolectric doesn't place popup windows as the phone does – the placing itself is checked as a calculation:
        val window = androidx.compose.ui.unit.IntSize(1080, 2400)
        val tall = menuPlace(androidx.compose.ui.unit.IntRect(800, 1900, 1000, 2000), window, androidx.compose.ui.unit.IntSize(900, 2600), 30)
        assertEquals(androidx.compose.ui.unit.IntOffset(130, 0), tall)                 // taller than the window: from its top
        val small = menuPlace(androidx.compose.ui.unit.IntRect(800, 1900, 1000, 2000), window, androidx.compose.ui.unit.IntSize(700, 900), 30)
        assertEquals(androidx.compose.ui.unit.IntOffset(330, 1010), small)             // as before: bottom-right at the button
        val wide = menuPlace(androidx.compose.ui.unit.IntRect(100, 1900, 300, 2000), window, androidx.compose.ui.unit.IntSize(900, 900), 30)
        assertEquals(0, wide.x)
        if (out != null) com.github.takahirom.roborazzi.captureScreenRoboImage("$out/06c-mehr-menue-200.png")
        androidx.test.espresso.Espresso.pressBack()
    }

    /** Card 88a28fb0 (Olaf 14.10.): the bass knob in Now Playing – a tap turns it on step by step, a long press offers all four. */
    @Test
    fun nowPlayingBass() {
        try {
            val state = state()
            state.playback.changeBass(0)
            state.playback.preview(server.tracks[2], server.tracks.take(6))
            state.nowPlaying = true
            compose.setContent { LiDioTheme(dark = true) { LiDioApp(state) } }
            compose.onNodeWithContentDescription("Bassverstärkung aus").performClick()
            assertEquals(1, Dsp.bass); assertEquals(1, Settings(context).bass)
            compose.onNodeWithContentDescription("Bassverstärkung, Stufe 1").performClick()
            assertEquals(2, Dsp.bass)
            shot("06c-bass-stufe-2")
            compose.onNodeWithContentDescription("Bassverstärkung, Stufe 2").performTouchInput { longClick() }
            compose.onNodeWithText("3").assertExists()
            compose.waitForIdle()
            if (out != null) com.github.takahirom.roborazzi.captureScreenRoboImage("$out/06d-bass-menue.png")
            compose.onNodeWithText("3").performClick()
            assertEquals(3, Dsp.bass)
            compose.onNodeWithContentDescription("Bassverstärkung, Stufe 3").performClick()   // 3 → Aus
            assertEquals(0, Dsp.bass)
        } finally { Dsp.bass(0) }
    }

    /** Card 109573d2: the treble cut beside the bass knob – a tap steps Aus → 1 …, the same value as Dsp's. */
    @Test
    fun nowPlayingTreble() {
        try {
            val state = state()
            state.playback.changeTreble(0)
            state.playback.preview(server.tracks[0])
            state.nowPlaying = true
            compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
            compose.onNodeWithContentDescription("Höhen absenken aus").performClick()
            assertEquals(1, Dsp.treble)
            compose.onNodeWithContentDescription("Höhen absenken, Stufe 1").assertExists()
            shot("06e-hoehen")
        } finally { Dsp.treble(0); Settings(context).treble = 0 }
    }

    @Test
    fun search() {
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.onNodeWithContentDescription("Suchen").performClick()
        compose.onNodeWithContentDescription("Suchbegriff").performTextInput("Kreis")
        compose.mainClock.advanceTimeBy(600)
        compose.waitUntil(3000) { compose.onAllNodesWithText("Kreis Quartett").fetchSemanticsNodes().isNotEmpty() }
        shot("08-suche-hell")
    }

    @Test
    fun miniPlayerOpensNowPlaying() {
        val state = state()
        state.playback.preview(server.tracks[0])
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.onNodeWithText("Erster Ton").assertExists()
        compose.onNodeWithText("Erster Ton").performClick()
        assertEquals(true, state.nowPlaying)
    }

    @Test
    fun importPastedList() {
        val state = state()
        state.tab = Tab.Library; state.stacks[Tab.Library] = listOf(Route.Library, Route.Playlists, Route.Import)
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.onNodeWithContentDescription("Liste").performTextInput("Die Testtöne – Quinte\nKreis Quartett – Spiralen\nQueen – Bohemian Rhapsody")
        compose.onNodeWithText("3 Titel mit dem Server abgleichen").performClick()
        // 10 s: on Mike the whole class shares one JVM with background work of the tests before (12.11.: 5 s once ran out).
        compose.waitUntil(10_000) { compose.onAllNodesWithText("2 gefunden").fetchSemanticsNodes().isNotEmpty() }   // "Spiralen" found via the artist
        compose.onNodeWithText("1 fehlen").assertExists()
        shot("09-import-hell")
        compose.onNodeWithText("Als Playlist anlegen (2 Titel)").performClick()
        compose.waitUntil(3000) { server.created.isNotEmpty() }
        assertEquals(listOf("Quinte", "Spirale"), server.created.single().second.map { it.title })
    }

    /** Olaf 12.11. (Michelle's card): in „freigeben“ „Fertig“ and its tick looked like two buttons, a tap beside the sheet dropped the
     *  changes. Now like iOS: „Abbrechen“ and „Fertig“ as words on top, no tick row; „Fertig“ saves. */
    @Test
    fun theShareSheetHasCancelAndDoneOnTop() {
        val saved = mutableListOf<Pair<Map<String, String>, Boolean>>()
        val emby = object : MusicServer by server {
            override val kind = ServerKind.Emby
            override fun sharing(playlistId: String) = Sharing(listOf(ShareUser("a", "Erika", "none")), everyone = false, perUser = true)
            override fun share(playlistId: String, users: Map<String, String>, everyone: Boolean) = saved.add(users to everyone)
        }
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        var closed = false
        compose.setContent { LiDioTheme(dark = false) { if (!closed) ShareSheet(state, emby, Playlist("p1", "Solarpunk", 3)) { closed = true } } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Erika").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Abbrechen").assertExists()
        compose.onAllNodesWithText("Fertig").assertCountEquals(1)
        compose.onNodeWithText("Hören").performClick()
        compose.onNodeWithText("Fertig").performClick()
        compose.waitUntil(3000) { saved.isNotEmpty() }
        assertEquals(mapOf("a" to "read") to false, saved.single())
    }

    /** Olaf 12.11. (cards c3186684, d2c41dcd): one share button (square.and.arrow.up) with both ways, and the page says with whom
     *  the playlist is shared. */
    @Test
    fun aPlaylistSaysWithWhomItIsSharedAndHasOneShareButton() {
        val emby = object : MusicServer by server {
            override val kind = ServerKind.Emby
            override fun playlist(id: String) = Playlist("p1", "Solarpunk", 2) to server.tracks.take(2)
            override fun sharing(playlistId: String) = Sharing(listOf(ShareUser("a", "Erika", "read"), ShareUser("b", "Bea", "none")), everyone = false, perUser = true)
        }
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        compose.setContent { LiDioTheme(dark = false) { PlaylistScreen(state, emby, Route.PlaylistPage("p1", "Solarpunk")) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Geteilt mit Erika").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("Freigeben").assertCountEquals(0)
        assertEquals("Geteilt mit Erika", SharedSeen.get(context, "test", "p1"))    // the list shows it from now on
        compose.onNodeWithContentDescription("Teilen").performClick()
        compose.onNodeWithText("Mit Personen auf deinem Server teilen …").assertExists()
        compose.onNodeWithText("Als Mixtape-Link senden …").assertExists()
    }

    /** Michelle 12.11. (c3186684 ✘): the list knows the sharing of playlists never opened – asked in the background, kept. */
    @Test
    fun theListLearnsTheSharingByItself() {
        val emby = object : MusicServer by server {
            override val kind = ServerKind.Emby
            override fun playlists() = listOf(Playlist("q1", "City Pop", 3), Playlist("q2", "Nur meins", 2))
            override fun sharing(playlistId: String) =
                Sharing(listOf(ShareUser("a", "erikamusik", if (playlistId == "q1") "read" else "none")), everyone = false, perUser = true)
        }
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Emby, "http://test", "test", "geheim", "Emby (Test)"))
        val state = AppState(accounts, Playback(context)) { emby }.apply { probe = { _, _ -> true }; modern = false }
        compose.setContent { LiDioTheme(dark = false) { PlaylistsScreen(state, emby) } }
        compose.waitUntil(8000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); SharedSeen.fresh(context, "test", "q2") }
        assertEquals("Geteilt mit erikamusik", SharedSeen.get(context, "test", "q1"))
        assertEquals(null, SharedSeen.get(context, "test", "q2"))
        compose.waitUntil(3000) { compose.onAllNodesWithText("Geteilt mit erikamusik", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }
}
