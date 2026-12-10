package io.github.veritasx1.lidio

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Card b9812a3d (Olaf 26.11.): podcasts and audio books in tabs of their own, out of the music. Pictures with -Pshots=<folder>. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpokenTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val out = System.getProperty("lidio.shots")
    private val server = FakeServer().apply { hasSpoken = true }

    private fun shot(name: String) {
        compose.waitForIdle()
        if (out != null) compose.onAllNodes(androidx.compose.ui.test.isRoot()).onFirst().captureRoboImage("$out/$name.png")
    }

    private fun state(modern: Boolean = false): AppState {
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Navidrome, "http://test", "test", "geheim", "Navidrome (Test)"))
        return AppState(accounts, Playback(context)) { server }.apply { probe = { _, _ -> true }; this.modern = modern }
    }

    @Before @After
    fun clean() {
        context.getSharedPreferences("konten", 0).edit().clear().commit()
        context.getSharedPreferences("lidio-gesprochen", 0).edit().clear().commit()
        Spoken.handSeries.clear()
        context.getSharedPreferences("lidio-gesprochen-offen", 0).edit().clear().commit()
        context.getSharedPreferences("lidio-lesezeichen", 0).edit().clear().commit()
        Bookmarks.byTrack.clear(); Bookmarks.load(context, "-"); Spoken.wanted.clear()
        SleepTimer.off()
        Spoken.places.clear(); Spoken.heard.clear(); LoadCache.clear()
        java.io.File(context.cacheDir, "gesprochen").deleteRecursively()
    }

    @Test fun tabsOnlyWhereTheServerHasThem() {
        val state = state()
        // Card af556d77: „Radio“ is always there (it needs no server) – at the end, so Start and Mediathek keep their places.
        assertEquals(listOf(Tab.Start, Tab.Library, Tab.Radio, Tab.Search), state.tabs())
        state.spokenKinds = setOf(SpokenKind.Podcasts, SpokenKind.Books)
        assertEquals(listOf(Tab.Start, Tab.Library, Tab.Podcasts, Tab.Books, Tab.Radio, Tab.Search), state.tabs())
        // Kept per account: the next start has them at once (and away from home).
        Spoken.keepKinds(context, "test", setOf(SpokenKind.Books))
        assertEquals(setOf(SpokenKind.Books), Spoken.kinds(context, "test"))
    }

    /** Michelle and Claude 26.11. (HIG: at most five): "Neu" is folded into Start – five tabs with podcasts and audio books,
     *  "Neu erschienen" on Start, "Alle anzeigen" opens the page in Start's stack, back leads to Start. */
    @Test fun fiveTabsAndNewInsideStart() {
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.waitUntil(5000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); state.spokenKinds.size == 2 }
        // Card af556d77: with „Radio“ five in the glass bar, Search as its own circle beside it (iOS 26).
        assertEquals(5, state.tabs().count { it != Tab.Search })
        assertTrue(Tab.entries.none { it.label == "Neu" })
        compose.waitUntil(3000) { compose.onAllNodesWithText("Neu erschienen").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(3000) { compose.onAllNodesWithContentDescription("Zweite Welle von Die Testtöne").fetchSemanticsNodes().isNotEmpty() }
        shot("b9812a3d-start-neu-erschienen")
        compose.onAllNodesWithText("Alle anzeigen").onFirst().performClick()
        compose.waitForIdle()
        assertEquals(listOf<Route>(Route.New), state.stacks[Tab.Start])
        assertEquals(Tab.Start, state.tab)
        shot("b9812a3d-neu-seite")
        state.back()
        compose.waitForIdle()
        assertTrue(state.stacks[Tab.Start].isNullOrEmpty())
        compose.onAllNodesWithText("Neu erschienen").onFirst().assertExists()
    }

    @Test fun theAppFindsTheTabs() {
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.waitUntil(5000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); state.spokenKinds.size == 2 }
        compose.waitUntil(3000) { compose.onAllNodesWithContentDescription("Podcasts").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithContentDescription("Hörbücher").fetchSemanticsNodes().isNotEmpty())
        shot("b9812a3d-reiter-klassisch")
        compose.onAllNodesWithContentDescription("Podcasts").onFirst().performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Testfunk").fetchSemanticsNodes().isNotEmpty() }
        shot("b9812a3d-podcasts")
    }

    @Test fun podcastsNewestFirstAndGoOn() {
        val state = state()
        val page = androidx.compose.runtime.mutableStateOf(0)
        compose.setContent { LiDioTheme(dark = page.value == 1) {
            if (page.value == 0) SpokenScreen(state, server, SpokenKind.Podcasts)
            else ShowScreen(state, server, Route.ShowPage("s1", "Testfunk", SpokenKind.Podcasts)) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Testfunk").fetchSemanticsNodes().isNotEmpty() }
        // Begun: under „Weiterhören“ with what is left (25 min, heard to 10 → 15 left).
        compose.onNodeWithText("Weiterhören").assertExists()
        assertTrue(compose.onAllNodesWithText("noch 15 Min.").fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("2 ungespielt").assertExists()
        shot("b9812a3d-podcasts-tab")

        state.open(Route.ShowPage("s1", "Testfunk", SpokenKind.Podcasts))
        page.value = 1
        compose.waitUntil(3000) { compose.onAllNodesWithText("Fortsetzen").fetchSemanticsNodes().isNotEmpty() }
        // The row merges its texts (it is one button): the single texts are read unmerged.
        compose.waitUntil(3000) { compose.onAllNodesWithText("#2 Die zweite Folge", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        val titles = compose.onAllNodesWithText("Folge", substring = true, useUnmergedTree = true).fetchSemanticsNodes().map {
            it.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString() }
        assertEquals(listOf("#2 Die zweite Folge", "#1 Die erste Folge"), titles.filter { it.startsWith("#") })
        shot("b9812a3d-sendung-dunkel")
        compose.onNodeWithText("Fortsetzen").performClick()
        compose.waitForIdle()
        // Played: the episode is spoken word now (out of the music's history and downloads).
        assertTrue(Spoken.isSpoken(context, "e1"))
    }

    @Test fun booksInOrderAndMarking() {
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { ShowScreen(state, server, Route.ShowPage("b1", "Das Testbuch", SpokenKind.Books)) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Kapitel 1").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Wiedergabe").assertExists()
        shot("b9812a3d-hoerbuch")
        val show = server.spoken(SpokenLibrary("hb", "Hörbücher", SpokenKind.Books)).single()
        Spoken.setHeard(context, server, show.episodes[0], true)
        compose.waitForIdle()
        // Heard: „Fortsetzen“ goes to the first chapter not heard; the server learns it too.
        assertEquals(1, Spoken.next(context, show))
        val deadline = System.currentTimeMillis() + 3000
        while (server.heardOnServer["k1"] != true && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(true, server.heardOnServer["k1"])
    }

    @Test fun blurbFoldsAndOpens() {
        // Card 7884e0cc: the blurb under the buttons – four lines first, „Mehr“ shows all, „Weniger“ folds it again.
        server.blurbForTests = (1..12).joinToString(" ") { "Satz $it des Klappentexts, der lang genug ist, um umzubrechen." }
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { ShowScreen(state, server, Route.ShowPage("b1", "Das Testbuch", SpokenKind.Books)) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Mehr").fetchSemanticsNodes().isNotEmpty() }
        shot("7884e0cc-klappentext-zu")
        compose.onNodeWithText("Mehr").performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Weniger").fetchSemanticsNodes().isNotEmpty() }
        shot("7884e0cc-klappentext-offen")
        compose.onNodeWithText("Weniger").performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Mehr").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun genresAndViewsOfTheBooksTab() {
        // Card 0ff92dca: genre capsules with counts filter; „Bücher | Reihen | Autoren“ shows one at a time and is kept.
        server.genresForTests = true; server.longBook = true; server.seriesForTests = true
        context.getSharedPreferences("einstellungen", 0).edit().remove("hoerbuecher_ansicht").commit()
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { SpokenScreen(state, server, SpokenKind.Books) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Fantasy").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Das lange Buch").assertExists()
        assertTrue(compose.onAllNodesWithText("Testreihe").fetchSemanticsNodes().isEmpty())     // „Bücher“ first: no series list
        shot("0ff92dca-buecher")
        compose.onNodeWithText("Fantasy").performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Das lange Buch").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Das Testbuch").assertExists()
        compose.onNodeWithText("Fantasy").performClick()                                           // a second tap: all again
        compose.waitUntil(3000) { compose.onAllNodesWithText("Das lange Buch").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Reihen").performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Testreihe").fetchSemanticsNodes().isNotEmpty() }
        shot("0ff92dca-reihen")
        assertEquals(1, context.getSharedPreferences("einstellungen", 0).getInt("hoerbuecher_ansicht", 0))
        compose.onNodeWithText("Autoren").performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Max Muster").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Erika Muster").assertExists()
        shot("0ff92dca-autoren")
        compose.onNodeWithText("Max Muster").performClick()
        compose.waitForIdle()
        assertEquals(Route.AuthorBooksPage("Max Muster"), state.stack().last())
        context.getSharedPreferences("einstellungen", 0).edit().remove("hoerbuecher_ansicht").commit()
    }

    @Test fun seriesByHand() {
        // Card 5b566a07: „Reihe bearbeiten“ on the book page – name (suggestions from the series there are), volume, „Sichern“.
        server.seriesForTests = true; server.longBook = true
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { ShowScreen(state, server, Route.ShowPage("b1", "Das Testbuch", SpokenKind.Books)) } }
        compose.waitUntil(3000) { compose.onAllNodesWithContentDescription("Mehr").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("Mehr")[0].performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Reihe bearbeiten").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Reihe bearbeiten").performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Reihe entfernen").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Name der Reihe").performTextReplacement("Odyssee")
        compose.onNodeWithContentDescription("Band").performTextReplacement("1")
        shot("5b566a07-reihe-bearbeiten")
        compose.onNodeWithText("Sichern").performClick()
        // Michelle 26.11.: at once – the page says „Odyssee, Band 1“ as the dialog closes, before any reload.
        compose.waitUntil(3000) { compose.onAllNodesWithText("Odyssee, Band 1").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(3000) { server.seriesSet.isNotEmpty() }
        assertEquals(Triple("b1", "Odyssee", 1), server.seriesSet.single())
        compose.waitUntil(3000) { state.notice != null }
        assertEquals("„Das Testbuch“ steht jetzt in der Reihe „Odyssee“.", state.notice)
    }

    @Test fun seriesOnlyForAnAdministrator() {
        server.seriesAnswer = Saved.NotAllowed
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { SeriesDialog(state, server, server.spoken(SpokenLibrary("hb", "Hörbücher", SpokenKind.Books)).first(), listOf("Testreihe")) {} } }
        compose.onNodeWithText("Testreihe").performClick()                         // a suggestion fills the name
        compose.onNodeWithText("Sichern").performClick()
        compose.waitUntil(3000) { state.notice != null }
        assertEquals("Reihen kann nur ein Verwalter des Servers ändern.", state.notice)
        assertEquals("Testreihe", server.seriesSet.single().second)
        assertTrue(Spoken.handSeries.isEmpty())                                      // refused: taken back
    }

    @Test fun theKeptListHasBlurbAndGenres() {
        // Michelle 26.11.: reloading showed the page without its blurb – the list kept on the phone has it (and the genres).
        val show = Show("b9", "Buch", "A", about = "Ein Klappentext.", genres = listOf("Fantasy"))
        SpokenDisk.write(context, "test:gesprochen", listOf(show))
        val back = SpokenDisk.read(context, "test:gesprochen")!!.single()
        assertEquals("Ein Klappentext." to listOf("Fantasy"), back.about to back.genres)
    }

    @Test fun authorIsTheFolderAbove() {
        assertEquals("Mary Shelley", Spoken.authorFolder("/media/x/Hörbücher/Mary Shelley/Frankenstein", "Hörbücher"))
        assertEquals("Leo Tolstoi", Spoken.authorFolder("/media/x/Hörbücher/Leo_Tolstoi/Herr und Knecht", "Hörbücher"))
        assertEquals(null, Spoken.authorFolder("/media/x/Hörbücher/Einzelbuch", "Hörbücher"))
        assertEquals(listOf("Fantasy", "Klassiker"), Spoken.genreTags(listOf("Reihe: X", "Genre: Fantasy", "Genre: Klassiker", "Genre: Fantasy")))
        assertEquals(listOf("Fantasy" to 2, "Krimi" to 1), Spoken.genres(listOf(Show("a", "A", "", genres = listOf("Fantasy", "Krimi")), Show("b", "B", "", genres = listOf("Fantasy")))))
    }

    @Test fun shortBlurbHasNoMore() {
        server.blurbForTests = "Ein kurzer Klappentext."
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { ShowScreen(state, server, Route.ShowPage("b1", "Das Testbuch", SpokenKind.Books)) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Ein kurzer Klappentext.").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Mehr").fetchSemanticsNodes().isEmpty())
    }

    @Test fun placesAndTitles() {
        val e = Episode(Track("x", "Folge", "A", "B", duration = 600), position = 120_000L)
        assertEquals(120_000L, Spoken.resumeAt(context, e))
        assertEquals(0L, Spoken.resumeAt(context, e.copy(position = 595_000L)))   // the last 15 s: from the start
        assertEquals(0L, Spoken.resumeAt(context, e.copy(played = true)))
        Spoken.keepPlace(context, "x", 300_000L)
        assertEquals(300_000L, Spoken.resumeAt(context, e))   // the phone's newer place wins
        assertEquals("#1 Dieser Fall", Spoken.cleanTitle("2026-11-21 - #1 Dieser Fall"))
        assertEquals("Ohne Datum", Spoken.cleanTitle("Ohne Datum"))
        val day = Spoken.date(null, "/Podcasts/Test/2026-11-21 - Folge.mp3", "2026-11-25T10:00:00Z")
        assertEquals(java.time.LocalDate.of(2026, 11, 21), java.time.Instant.ofEpochMilli(day!!).atZone(java.time.ZoneOffset.UTC).toLocalDate())
        val chapters = listOf(3, 1, 2).map { Episode(Track("c$it", "K$it", "", "", number = it)) }
        assertEquals(listOf("c1", "c2", "c3"), Spoken.order(SpokenKind.Books, chapters).map { it.track.id })
    }

    /** Following the player: kept on the phone, heard once it ran to its last 30 s; spoken titles stay out of „Zuletzt gehört“. */
    @Test fun followingThePlayer() {
        val t = Track("f1", "Folge", "A", "B", duration = 600)
        Spoken.mark(context, listOf(t))
        Spoken.follow(context, t, 100_000L, 600_000L, true)
        assertEquals(100_000L, Spoken.localPlace(context, "f1"))
        Spoken.follow(context, t, 590_000L, 600_000L, true)
        Spoken.follow(context, null, 0L, 0L, false)
        assertEquals(true, Spoken.localHeard(context, "f1"))
        assertFalse(Spoken.isSpoken(context, "musik1"))
    }

    /** The music stays in the music library: every music question names it, the podcasts come apart, grouped by their folder. */
    @Test fun embyKeepsMusicApart() {
        val views = """{"Items":[{"Id":"m1","Name":"Musik","CollectionType":"music"},{"Id":"p1","Name":"Podcasts","CollectionType":"audiobooks"},
            {"Id":"h1","Name":"Hörbücher","CollectionType":"audiobooks"},{"Id":"pl","Name":"Wiedergabelisten","CollectionType":"playlists"}]}"""
        val episodes = """{"Items":[
            {"Id":"e1","Name":"2026-11-20 - Erste","ParentId":"f1","Path":"/Podcasts/Testfunk/2026-11-20 - Erste.mp3","RunTimeTicks":6000000000,"Artists":["Redaktion"],
             "UserData":{"Played":true,"PlaybackPositionTicks":0}},
            {"Id":"e2","Name":"Zweite","ParentId":"f1","Path":"/Podcasts/Testfunk/2026-11-21 - Zweite.mp3","RunTimeTicks":6000000000,"Artists":["Redaktion"],
             "UserData":{"Played":false,"PlaybackPositionTicks":1200000000}}],"TotalRecordCount":2}"""
        val seenItems = mutableListOf<String>()
        val http2 = TinyHttp { path -> if (path.endsWith("/Views")) views else """{"Items":[],"TotalRecordCount":0}""" }
        try {
            val server = MediaBrowserServer(ServerKind.Emby, "http://127.0.0.1:${http2.port}", "u1", "tok")
            server.tracks(50, 0); server.albums(AlbumOrder.Newest, 20); server.search("Test"); server.discover(10); server.playlists()
            seenItems += http2.seen.map { it.first }.filter { it.contains("/Users/u1/Items") }
            val music = seenItems.filter { !it.contains("Playlist") && !it.contains("ParentId=p") }
            assertTrue(music.isNotEmpty())
            music.filter { "IncludeItemTypes=Audio" in it || "IncludeItemTypes=MusicAlbum" in it }.forEach { assertTrue(it, it.contains("ParentId=m1")) }
            assertEquals(listOf(SpokenKind.Podcasts, SpokenKind.Books), server.spokenLibraries().map { it.kind })
        } finally { http2.close() }

        val http3 = TinyHttp { path -> when {
            path.endsWith("/Views") -> views
            else -> episodes
        } }
        try {
            val server = MediaBrowserServer(ServerKind.Emby, "http://127.0.0.1:${http3.port}", "u1", "tok")
            val show = server.spoken(SpokenLibrary("p1", "Podcasts", SpokenKind.Podcasts)).single()
            assertEquals(listOf("Zweite", "Erste"), show.episodes.map { it.track.title })   // newest first, the date out of the title
            assertTrue(show.episodes[1].played); assertEquals(120_000L, show.episodes[0].position)
            assertTrue(http3.seen.any { it.first.contains("ParentId=p1") && it.first.contains("Recursive=true") })
        } finally { http3.close() }
    }

    /** Card c16e4957 (Olaf 26.11.): a podcast episode has ⟲15 / 15⟳, its speed from 0.5× and the sleep timer – no sound knobs. */
    @Test fun spokenPlayerJumpsFifteenSeconds() {
        val state = state()
        val episode = server.spoken(SpokenLibrary("p", "Podcasts", SpokenKind.Podcasts)).first().episodes.first().track
        Spoken.mark(context, listOf(episode))
        state.playback.preview(episode, listOf(episode))
        state.nowPlaying = true
        compose.setContent { LiDioTheme(dark = true) { LiDioApp(state) } }
        compose.waitForIdle()
        assertTrue(state.playback.spoken)
        compose.onAllNodesWithContentDescription("15 Sekunden zurück").onFirst().assertExists()
        compose.onAllNodesWithContentDescription("15 Sekunden vor").onFirst().assertExists()
        for (music in listOf("Weiter", "Bassverstärkung aus", "Höhen absenken aus", "Kein Liedtext", "Liedtext"))
            assertEquals(music, 0, compose.onAllNodesWithContentDescription(music).fetchSemanticsNodes().size)
        shot("c16-podcast-player")
        compose.onNodeWithContentDescription("Schlaf-Timer aus").performClick()
        compose.onNodeWithText("Am Ende der Folge").performClick()
        compose.waitForIdle()
        assertTrue(SleepTimer.endOfEpisode)
        compose.onNodeWithContentDescription("Schlaf-Timer: am Ende der Folge").assertExists()
        compose.onNodeWithContentDescription("Geschwindigkeit: 1×").performClick()
        compose.onNodeWithText(speedLabel(0.5f)).assertExists()
        shot("c16-geschwindigkeit")
    }

    /** Music keeps ⏮ / ⏭. */
    @Test fun musicKeepsTitleButtons() {
        val state = state()
        state.playback.preview(server.tracks[2], server.tracks.take(6))
        state.nowPlaying = true
        compose.setContent { LiDioTheme(dark = true) { LiDioApp(state) } }
        compose.waitForIdle()
        assertFalse(state.playback.spoken)
        compose.onNodeWithContentDescription("Weiter").assertExists()
        assertEquals(0, compose.onAllNodesWithContentDescription("15 Sekunden vor").fetchSemanticsNodes().size)
    }

    /** Michelle 26.11.: heard without the server, the place reaches Emby later. */
    @Test fun owedPlacesReachTheServerLater() {
        server.reachable = false
        Spoken.owe(context, "p:e1", 120_000L); Spoken.owe(context, "h:e2", 1L)
        Spoken.flush(context, server)
        assertEquals(2, Spoken.owedCount(context))
        server.reachable = true
        Spoken.flush(context, server)
        assertEquals(0, Spoken.owedCount(context))
        assertEquals(120_000L, server.placesOnServer["e1"])
        assertEquals(true, server.heardOnServer["e2"])
    }

    /** Card 02e36a5c (Olaf 26.11.): the file's chapters when it has them, else parts every 15 minutes. */
    @Test fun chaptersOrPartsEveryFifteenMinutes() {
        val real = listOf(TrackChapter("Prolog", 0), TrackChapter("", 600_000), TrackChapter("Eins", 300_000))
        assertEquals(listOf("Prolog", "Eins", "Kapitel 3"), Spoken.chapters(real, 3_600_000).map { it.title })
        val parts = Spoken.chapters(listOf(TrackChapter("Ganz", 0)), 47 * 60_000L)
        assertEquals(listOf("Teil 1", "Teil 2", "Teil 3", "Teil 4"), parts.map { it.title })
        assertEquals(listOf(0L, 900_000L, 1_800_000L, 2_700_000L), parts.map { it.startMs })
        assertTrue(Spoken.chapters(emptyList(), 14 * 60_000L).isEmpty())
        assertEquals(2, Spoken.chapters(emptyList(), 30 * 60_000L + 1_000L).size)     // no part of one second at the end
        assertEquals(2, Spoken.chapterAt(parts, 2_000_000L))
        assertEquals(-1, Spoken.chapterAt(emptyList(), 5L))
    }

    @Test fun chapterListJumps() {
        val state = state()
        val episode = server.spoken(SpokenLibrary("p", "Podcasts", SpokenKind.Podcasts)).first().episodes.first().track   // 30 min
        Spoken.mark(context, listOf(episode))
        state.playback.preview(episode, listOf(episode))      // at a third: 10:00
        state.nowPlaying = true
        compose.setContent { LiDioTheme(dark = true) { LiDioApp(state) } }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Kapitel: Teil 1").performClick()
        compose.waitForIdle()
        shot("02e-kapitel")
        compose.onNodeWithText("Teil 2").performClick()
        compose.waitForIdle()
        assertEquals(900_000L, state.playback.position)
    }

    /** Card 675bbc17 (Apple Books): hours, how far a book is. */
    @Test fun bookTimesAndProgress() {
        assertEquals("8 Std. 59 Min.", Spoken.minutes(539 * 60_000L))
        assertEquals("1 Std.", Spoken.minutes(60 * 60_000L))
        assertEquals("45 Min.", Spoken.minutes(45 * 60_000L))
        val book = Show("b", "Buch", "A", null, listOf(Episode(Track("x1", "Buch", "A", "Buch", duration = 3600))))
        assertEquals("Neu", Spoken.progressText(context, book))
        Spoken.keepPlace(context, "x1", 900_000L)
        assertEquals("25 %", Spoken.progressText(context, book))
        Spoken.keepHeard(context, "x1", true)
        assertEquals("Beendet", Spoken.progressText(context, book))
    }

    /** Card 675bbc17 (Olaf: „damit man nicht ewig scrollen muss“): a book in one file lists its parts; a tap plays from there. */
    @Test fun oneFileBookShowsItsContents() {
        server.longBook = true
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { ShowScreen(state, server, Route.ShowPage("b2", "Das lange Buch", SpokenKind.Books)) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Teil 4").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Inhalt").assertExists()
        for (n in 1..4) compose.onNodeWithText("Teil $n").assertExists()
        shot("675-inhalt")
        compose.onNodeWithText("Teil 3").performClick()
        compose.waitForIdle()
        assertTrue(Spoken.isSpoken(context, "lang"))
    }

    /** Card fa7c0a73: bookmarks live on the server; set away from it, they reach it later – and one removed here stays removed. */
    @Test fun bookmarksReachTheServerLater() {
        val other = Bookmark("lang", 60_000L, "vom Rechner", made = 1L)
        server.bookmarksOnServer["lang"] = Bookmarks.encodeList(listOf(other))
        Bookmarks.load(context, "test")
        Bookmarks.sync(context, "test", server)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(listOf(other), Bookmarks.byTrack["lang"])
        server.reachable = false
        val mine = Bookmark("lang", 1_234_000L, made = 2L)
        Bookmarks.add(context, "test", server, mine)
        Bookmarks.sync(context, "test", server)
        assertEquals(1, Bookmarks.decodeList(server.bookmarksOnServer["lang"]).size)    // not there yet
        server.reachable = true
        Bookmarks.remove(context, "test", server, other)
        Bookmarks.sync(context, "test", server)
        assertEquals(listOf(mine), Bookmarks.decodeList(server.bookmarksOnServer["lang"]))
    }

    @Test fun bookmarkListOnTheBookPage() {
        server.longBook = true
        server.bookmarksOnServer["lang"] = Bookmarks.encodeList(listOf(Bookmark("lang", 31 * 60_000L, "Der Brief", made = 5L)))
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { ShowScreen(state, server, Route.ShowPage("b2", "Das lange Buch", SpokenKind.Books)) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Lesezeichen").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Lesezeichen").performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("Der Brief").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("31:00 · Teil 3").assertExists()
        shot("fa7-lesezeichen")
    }

    /** Card 444f277b (Apple: Einstellungen → Bücher): the jump is set apart for back and ahead, 10–60 s. */
    @Test fun jumpAsSet() {
        val state = state()
        try {
            state.playback.changeSkip(back = 30, forward = 45)
            assertEquals(30, Settings(context).skipBack); assertEquals(45, Settings(context).skipForward)
            val episode = server.spoken(SpokenLibrary("p", "Podcasts", SpokenKind.Podcasts)).first().episodes.first().track
            Spoken.mark(context, listOf(episode))
            state.playback.preview(episode, listOf(episode))
            state.nowPlaying = true
            compose.setContent { LiDioTheme(dark = true) { LiDioApp(state) } }
            compose.waitForIdle()
            compose.onAllNodesWithContentDescription("30 Sekunden zurück").onFirst().assertExists()
            compose.onAllNodesWithContentDescription("45 Sekunden vor").onFirst().assertExists()
            shot("444-sprung-30-45")
        } finally { state.playback.changeSkip(back = 15, forward = 15) }
    }

    /** Card 444f277b (Apple Books „Reihen“): the books of a series together and in their order. */
    @Test fun seriesInOrder() {
        fun book(id: String, title: String, series: String? = null, volume: Int? = null) = Show(id, title, "A", null, emptyList(), series, volume)
        val shows = listOf(book("3", "Heart of a Hero", "Gentle Giants", 2), book("1", "Erika"), book("2", "Silent Hero", "Gentle Giants", 1), book("4", "Zorro"))
        assertEquals(listOf("Erika", "Silent Hero", "Heart of a Hero", "Zorro"), Spoken.bookOrder(shows).map { it.title })
        val series = Spoken.series(shows).single()
        assertEquals("Gentle Giants", series.first)
        assertEquals(listOf("Silent Hero", "Heart of a Hero"), series.second.map { it.title })
        assertEquals("Gentle Giants, Band 2", Spoken.seriesLine(shows[0]))
        val state = state()
        server.longBook = true; server.seriesForTests = true
        compose.setContent { LiDioTheme(dark = false) { SeriesScreen(state, server, Route.SeriesPage("Testreihe")) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Das lange Buch").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("BAND 1").assertExists(); compose.onNodeWithText("BAND 2").assertExists()
        shot("444-reihe")
    }

    /** Card 444f277b (Apple Books): „Möchte ich hören“ and „Beendet“ as collections in the tab. */
    @Test fun wantedAndFinished() {
        server.longBook = true; server.wantedForTests = true
        (1..3).forEach { Spoken.keepHeard(context, "k$it", true) }      // „Das Testbuch“ heard to the end
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { SpokenScreen(state, server, SpokenKind.Books) } }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Möchte ich hören").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Beendet").onFirst().assertExists()
        shot("444-sammlungen")
        val book = server.spoken(SpokenLibrary("hb", "Hörbücher", SpokenKind.Books)).first { it.id == "b2" }
        assertTrue(Spoken.isWanted(book))
        Spoken.setWanted(server, book, false)
        assertFalse(Spoken.isWanted(book))
    }
}
