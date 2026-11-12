package io.github.veritasx1.lidio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Card 4: reading lists in every format and comparing tolerantly. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportTest {
    @Test
    fun m3uWithAndWithoutInfo() {
        val list = Lists.read("#EXTM3U\n#EXTINF:187,Die Testtöne - Quinte\nmusik/03 Quinte.mp3\n/sd/Kreis%20Quartett%20-%20Spirale.flac\n", "liste.m3u8")
        assertEquals(listOf(Wanted("Quinte", "Die Testtöne", seconds = 187), Wanted("Spirale", "Kreis Quartett")), list)
    }

    @Test
    fun plsXspfCsvText() {
        assertEquals(listOf(Wanted("Moll", "Die Testtöne", seconds = 14)),
            Lists.read("[playlist]\nFile1=x.mp3\nTitle1=Die Testtöne - Moll\nLength1=14\nNumberOfEntries=1\n"))
        assertEquals(listOf(Wanted("Bogen", "Kreis Quartett", "Rundgang", 15)), Lists.read("""<?xml version="1.0"?><playlist version="1" xmlns="http://xspf.org/ns/0/"><trackList>
            <track><title>Bogen</title><creator>Kreis Quartett</creator><album>Rundgang</album><duration>15000</duration></track></trackList></playlist>"""))
        // Exportify (Spotify): quoted cells with commas, several artists separated by ";".
        assertEquals(listOf(Wanted("Mix eins", "Erika Analog, Kreis Quartett", "Sampler, Nr. 1", 13)), Lists.read(
            "\"Track URI\",\"Track Name\",\"Artist Name(s)\",\"Album Name\",\"Duration (ms)\"\n\"spotify:track:1\",\"Mix eins\",\"Erika Analog;Kreis Quartett\",\"Sampler, Nr. 1\",\"13000\"\n", "x.csv"))
        assertEquals(listOf(Wanted("Quinte", "Die Testtöne"), Wanted("Spirale", "Kreis Quartett"), Wanted("Nur ein Titel")),
            Lists.read("1. Die Testtöne – Quinte\nKreis Quartett\tSpirale\n# Kommentar\nNur ein Titel\n"))
    }

    @Test
    fun tolerantComparison() {
        assertEquals(Matcher.normal("Kammerton A"), Matcher.normal("kammerton a (Remastered 2011)"))
        assertEquals(Matcher.normal("Weisses Rauschen"), Matcher.normal("Weißes Rauschen"))
        assertEquals(Matcher.normal("Morgen"), Matcher.normal("Morgen (feat. Erika Analog)"))
        assertEquals(Matcher.normal("Abendlied"), Matcher.normal("Abendlied - Live"))
        assertTrue(Matcher.similar("Schwebung", "Schwebnug") > 0.75)   // typo
    }

    @Test
    fun anotherArtistIsMissingNotUnsure() {
        // Card edc1d71b: „Stand by Me“ wanted from Seal, the server has Otis Redding's – no maybe, missing (still offered to choose).
        val otis = Track("o1", "Stand by Me", "Otis Redding", "Otis Blue", duration = 180)
        val r = Matcher.judge(Wanted("Stand by Me", "Seal"), listOf(otis))
        assertEquals(Match.Missing, r.match)
        assertEquals(listOf("o1"), r.choices.map { it.id })
        assertEquals(Match.Found, Matcher.judge(Wanted("Stand by Me", "Otis Redding"), listOf(otis)).match)
    }

    @Test
    fun judgeFoundUnsureMissing() {
        val server = FakeServer()
        fun judge(w: Wanted) = Matcher.judge(w, server.tracks)
        assertEquals(Match.Found, judge(Wanted("Quinte", "Die Testtöne")).match)
        assertEquals(Match.Found, judge(Wanted("Spirale (Remastered 2011)", "Kreis Quartett feat. Jemand")).match)
        // Card edc1d71b: close title but another artist is missing (offered to choose), not unsure.
        judge(Wanted("Spiralen", "Ganz Andere")).let { assertEquals(Match.Missing, it.match); assertTrue(it.choices.isNotEmpty()) }
        assertEquals(Match.Missing, judge(Wanted("Bohemian Rhapsody", "Queen")).match)
        // A wildly different length lowers the score.
        assertTrue(Matcher.score(Wanted("Quinte", "Die Testtöne", seconds = 400), server.tracks[2]) < Matcher.score(Wanted("Quinte", "Die Testtöne"), server.tracks[2]))
    }

    @Test
    fun runAgainstTheServerAndListTheMissing() {
        val results = Matcher.run(FakeServer(), listOf(Wanted("Quinte", "Die Testtöne"), Wanted("Gibt es nicht", "Niemand")))
        assertEquals(listOf(Match.Found, Match.Missing), results.map { it.match })
        assertEquals("Niemand – Gibt es nicht", Matcher.missingText(results))
    }

    /** Card 492deb31: 84 titles were looked up one after the other (minutes over 5G) – now several at once, each result handed on
     *  as soon as it is there, the list in the lines' order. */
    @Test
    fun runSearchesSeveralAtOnce() {
        val slow = object : MusicServer by FakeServer() {
            val running = java.util.concurrent.atomic.AtomicInteger(); var most = 0
            override fun searchTracks(query: String): List<Track> {
                val now = running.incrementAndGet(); synchronized(this) { most = maxOf(most, now) }
                Thread.sleep(50); running.decrementAndGet()
                return FakeServer().search(query).tracks
            }
        }
        val wanted = List(24) { i -> if (i % 2 == 0) Wanted("Quinte", "Die Testtöne") else Wanted("Gibt es nicht $i", "Niemand") }
        val heard = java.util.Collections.synchronizedList(mutableListOf<Int>())
        var last = 0
        val started = System.nanoTime()
        val results = Matcher.run(slow, wanted, progress = { last = it }) { i, _ -> heard += i }
        val ms = (System.nanoTime() - started) / 1_000_000
        assertEquals(wanted.map { if (it.title == "Quinte") Match.Found else Match.Missing }, results.map { it.match })
        assertEquals((0 until 24).toList(), heard.sorted())
        assertEquals(24, last)
        assertTrue("höchstens 6 gleichzeitig, waren ${slow.most}", slow.most in 2..6)
        assertTrue("dauerte $ms ms", ms < 24 * 3 * 50 / 2)
    }

    @Test
    fun duplicatesHidden() {
        val a = Track("1", "Kammerton A", "Die Testtöne", "Sinus & Söhne", duration = 14)
        val b = a.copy(id = "2", album = "Sinus & Söhne (Doppelt)", duration = 15)
        val c = a.copy(id = "3", title = "Kammerton B")
        assertEquals(listOf("1", "3"), Duplicates.tracks(listOf(a, b, c)).map { it.id })
        // the same playlist entry twice (2Pac Top 30: California Love)
        assertEquals(listOf("1", "3"), Duplicates.tracks(listOf(a, c, a)).map { it.id })
        val albums = listOf(Album("x", "Sinus & Söhne", "Die Testtöne", trackCount = 1), Album("y", "Sinus & Söhne", "Die Testtöne", trackCount = 6),
            Album("z", "Rundgang", "Kreis Quartett", trackCount = 7))
        assertEquals(listOf("y", "z"), Duplicates.albums(albums).map { it.id })
    }

    /** Card 2957450e (Michelle 0.4.4): „Coldplay Yellow“ – the title by that artist comes first, not 6th. */
    @Test fun artistAndTitleComeFirst() {
        fun t(id: String, title: String, artist: String, album: String = "") = Track(id, title, artist, album)
        val list = listOf(t("1", "Yellow", "Joongle"), t("2", "Yellowblue", "Ein Testband"), t("3", "Yellow Hearts", "Testsängerin"),
            t("4", "Coldplay auf der Autobahn", "Testkapelle"), t("5", "Yellow Submarine", "Testquartett"), t("6", "Yellow", "Coldplay", "Parachutes"))
        val ranked = SearchRank.tracks("Coldplay Yellow", list)
        assertEquals("6", ranked.first().id)
        assertEquals("1", ranked[1].id)                     // the plain "Yellow" next, then the rest in the server's order
        assertEquals(listOf("6", "1", "3", "4", "5", "2"), ranked.map { it.id })
    }

    /** Card 2957450e: the artist's own title is found even when the title search alone doesn't bring it. */
    @Test fun theArtistsOwnTitleIsFound() {
        val yellow = Track("c5", "Yellow", "Coldplay", "Parachutes", duration = 269)
        val server = object : MusicServer by FakeServer() {
            override fun searchTracks(query: String) = List(50) { Track("y$it", "Yellow $it", "Andere Band $it", "") }
            override fun artistTitles(artist: String, title: String) = if (artist == "Coldplay") listOf(yellow) else emptyList()
        }
        val r = Matcher.run(server, listOf(Wanted("Yellow", "Coldplay", "Parachutes", 269))).single()
        assertEquals(Match.Found, r.match); assertEquals("c5", r.track?.id)
    }

    /** Card 2957450e (Olaf: „immer das echte Albumcover – YouTube nur als rückfallebene“): Deezer's album cover of the fitting title,
     *  the own album before a compilation; nothing that fits → null (YouTube's picture stays). */
    @Test fun theRealAlbumCover() {
        val http = TinyHttp { path -> if (path.endsWith("/search")) """{"data":[
            {"title":"Yellow","artist":{"name":"Ganz Andere"},"album":{"title":"Gelb","cover_xl":"https://x/andere"}},
            {"title":"Yellow","artist":{"name":"Coldplay"},"album":{"title":"Hits 2008","cover_xl":"https://x/sampler"}},
            {"title":"Yellow","artist":{"name":"Coldplay"},"album":{"title":"Parachutes","cover_xl":"https://x/parachutes"}}]}""" else null }
        try {
            val base = "http://127.0.0.1:${http.port}"
            assertEquals("https://x/parachutes", RealCover.find("Coldplay", "Yellow", "Parachutes", base))
            assertEquals("https://x/sampler", RealCover.find("Coldplay", "Yellow", null, base))
            assertEquals(null, RealCover.find("Niemand Bekanntes", "Yellow", null, base))
            assertTrue(http.seen.first().first.let { "Coldplay" in it && "artist" !in it })
        } finally { http.close() }
        assertEquals("https://e-cdns-images.dzcdn.net/images/cover/abc/1000x1000-000000-80-0-0.jpg",
            RealCover.largest("https://e-cdns-images.dzcdn.net/images/cover/abc/250x250-000000-80-0-0.jpg"))
    }

    /** Card 93acbe19 (Olaf 12.11., Solarpunk „dauert ewig“): a missing title gets no 3-hour mix, and the fitting hit wins. */
    @Test
    fun aMissingTitleGetsNoLongMix() {
        val w = Wanted("Zerofuturism", "Solarpunk Collective")
        val mix = Track("m", "Zerofuturism – full album", "Solarpunk Collective", "", duration = 3 * 3600)
        val other = Track("o", "Something else", "Nobody", "", duration = 200)
        val song = Track("s", "Zerofuturism", "Solarpunk Collective", "", duration = 245)
        assertEquals("s", MissingHits.pick(w, listOf(mix, other, song))?.id)
        assertEquals(null, MissingHits.pick(w, listOf(mix)))
    }

    /** Michelle 12.11. (b957ca48): the search compared 20 net hits with 39 own titles in 3.1–3.5 s on the phone – every pattern
     *  was compiled anew per pair. Now far below that (here on the computer: 780 pairs well under a second, also the first time). */
    @Test
    fun manyComparisonsAreQuick() {
        val net = (1..20).map { Wanted("Wish You Were Here (2011 Remaster) Teil $it", "Pink Floyd feat. Gast $it", seconds = 200 + it) }
        val own = (1..39).map { Track("o$it", "Shine On You Crazy Diamond (Pts. $it)", "Pink Floyd & Freunde", "", duration = 300 + it) }
        val t0 = System.nanoTime()
        repeat(3) { net.forEach { w -> own.forEach { Matcher.score(w, it) } } }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("$ms ms", ms < 1500)
        assertEquals(1.0, Matcher.score(Wanted("Time (2011 Remaster)", "Pink Floyd"), Track("x", "Time", "Pink Floyd", "")), 0.0001)
    }
}
