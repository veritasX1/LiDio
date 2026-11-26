package io.github.veritasx1.lidio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint

/** A server in memory with LiDio's own test music (the same names as the generated test library). */
/** [more]: further made-up artists with their albums (e.g. shared credits, card a2888dc6). */
/** [prefixSearch]: artists are found only by the start of their name, like Emby's search (card a2888dc6). */
class FakeServer(private val more: List<Pair<Artist, List<Album>>> = emptyList(), private val prefixSearch: Boolean = false) : MusicServer {
    override val kind = ServerKind.Navidrome
    private val colours = mapOf("a1" to 0xFFFA2D48.toInt(), "a2" to 0xFFFF9500.toInt(), "a3" to 0xFF34C759.toInt(), "a4" to 0xFF007AFF.toInt(), "a5" to 0xFFAF52DE.toInt())
    val albums = listOf(
        Album("a1", "Sinus & Söhne", "Die Testtöne", "r1", 2021, "a1", 6, 93, "Testmusik"),
        Album("a2", "Zweite Welle", "Die Testtöne", "r1", 2023, "a2", 5, 75, "Testmusik"),
        Album("a3", "Rundgang", "Kreis Quartett", "r2", 2019, "a3", 7, 119, "Testmusik"),
        Album("a4", "Rauschen", "Erika Analog", "r3", 2024, "a4", 3, 42, "Testmusik"),
        Album("a5", "Sampler Nr. 1", "Verschiedene", "r4", 2020, "a5", 4, 58, "Testmusik", compilation = true))
    private val names = mapOf("a1" to listOf("Erster Ton", "Kammerton A", "Quinte", "Oktave", "Schwebung", "Abendlied"),
        "a2" to listOf("Morgen", "Dur", "Moll", "Sekunde", "Terz"), "a3" to listOf("Kreis", "Spirale", "Bogen", "Welle", "Kurve", "Ellipse", "Zirkel"),
        "a4" to listOf("Weißes Rauschen", "Rosa", "Brumm"), "a5" to listOf("Mix eins", "Mix zwei", "Mix drei", "Mix vier"))
    val tracks = albums.flatMap { album ->
        names.getValue(album.id).mapIndexed { i, title ->
            Track("${album.id}t${i + 1}", title, if (album.compilation) listOf("Die Testtöne", "Kreis Quartett", "Erika Analog")[i % 3] else album.artist,
                album.title, album.id, 12 + i, i + 1, 1, album.year, album.id)
        }
    }

    init {
        colours.forEach { (id, colour) ->
            Covers.fixed[coverUrl(id, 0)] = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).apply {
                val canvas = Canvas(this); canvas.drawColor(colour)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f; color = 0xFFFFFFFF.toInt() }
                for (r in 0 until 5) canvas.drawCircle(150f, 150f, 110f - r * 14f, paint)
            }
        }
    }

    override fun check() = "Navidrome (Test)"
    override fun artists() = listOf(Artist("r3", "Erika Analog", 1), Artist("r1", "Die Testtöne", 2), Artist("r2", "Kreis Quartett", 1), Artist("r4", "Verschiedene", 1)) +
        more.map { it.first }
    override fun artist(id: String) = more.firstOrNull { it.first.id == id } ?: (artists().first { it.id == id } to albums.filter { it.artistId == id })
    override fun albums(order: AlbumOrder, size: Int, offset: Int) = when (order) {
        AlbumOrder.Alphabetical -> albums.sortedBy { it.title }
        AlbumOrder.Recent -> albums.take(2)
        else -> albums
    }.drop(offset).take(size)
    override fun album(id: String) = albums.first { it.id == id } to tracks.filter { it.albumId == id }
    override fun tracks(size: Int, offset: Int) = tracks.sortedBy { it.title }.drop(offset).take(size)
    override fun playlists() = listOf(Playlist("p1", "Lieblingstöne", 4, 60, "a3"))
    override fun playlist(id: String) = playlists().first() to tracks.filter { it.title.length < 6 }.take(4)
    /** How often the search was asked (card 76af351b). */
    var searches = 0
    override fun search(query: String): SearchResult {
        searches++
        return SearchResult(artists().filter { if (prefixSearch) it.name.startsWith(query, true) else it.name.contains(query, true) },
            albums.filter { it.title.contains(query, true) },
            // Like real servers: titles are found by their title, artist or album.
            tracks.filter { t -> listOf(t.title, t.artist, t.album, "${t.artist} ${t.title}").any { it.contains(query, true) } })
    }
    override fun streamUrl(track: Track, maxBitrate: Int) = "fake://stream/${track.id}"
    val created = mutableListOf<Pair<String, List<Track>>>()
    override fun createPlaylist(name: String, tracks: List<Track>) = Playlist("neu${created.size}", name, tracks.size).also { created += name to tracks }
    // Size is left out on purpose: every size of a cover is the same test picture.
    override fun coverUrl(coverId: String, size: Int) = "fake://cover/$coverId"

    // Card b9812a3d: made-up podcasts and audio books (test data only).
    var hasSpoken = false
    val heardOnServer = mutableMapOf<String, Boolean>()
    val placesOnServer = mutableMapOf<String, Long>()
    override fun spokenLibraries() = if (!hasSpoken) emptyList() else
        listOf(SpokenLibrary("pod", "Podcasts", SpokenKind.Podcasts), SpokenLibrary("hb", "Hörbücher", SpokenKind.Books))
    override fun spoken(library: SpokenLibrary): List<Show> = when (library.kind) {
        SpokenKind.Podcasts -> listOf(Show("s1", "Testfunk", "Redaktion Test", "a1", listOf(
            Episode(Track("e2", "#2 Die zweite Folge", "Redaktion Test", "Testfunk", duration = 1800), date = 1795600000000L),
            Episode(Track("e1", "#1 Die erste Folge", "Redaktion Test", "Testfunk", duration = 1500), played = false, position = 600_000L, date = 1795000000000L))))
        SpokenKind.Books -> listOf(Show("b1", "Das Testbuch", "Erika Muster", "a2", (1..3).map { n ->
            Episode(Track("k$n", "Kapitel $n", "Erika Muster", "Das Testbuch", duration = 900, number = n)) },
            series = if (seriesForTests) "Testreihe" else null, volume = if (seriesForTests) 1 else null, about = blurbForTests,
            genres = if (genresForTests) listOf("Fantasy", "Liebesroman") else emptyList())) +
            (if (longBook) listOf(Show("b2", "Das lange Buch", "Max Muster", "a3", listOf(Episode(Track("lang", "Das lange Buch", "Max Muster", "Das lange Buch", duration = 47 * 60))),
                series = if (seriesForTests) "Testreihe" else null, volume = if (seriesForTests) 2 else null, wanted = wantedForTests,
                genres = if (genresForTests) listOf("Krimi & Thriller") else emptyList())) else emptyList())
    }
    /** Card 7884e0cc: the blurb of „Das Testbuch“ (null: none). */
    var blurbForTests: String? = null
    /** Card fa7c0a73: the bookmarks the server keeps (as Emby's DisplayPreferences). */
    val bookmarksOnServer = mutableMapOf<String, String>()
    override fun bookmarks(): Map<String, String>? = if (!reachable) null else bookmarksOnServer.toMap()
    override fun saveBookmarks(all: Map<String, String>): Boolean { if (!reachable) return false; bookmarksOnServer.clear(); bookmarksOnServer.putAll(all); return true }
    /** Card 675bbc17: a book that is one file of 47 minutes (as the new audio books come). */
    var longBook = false
    /** Card 444f277b: both books in the series „Testreihe“ (1, 2). */
    var seriesForTests = false
    /** Card 444f277b: „Das lange Buch“ is on „Möchte ich hören“. */
    var wantedForTests = false
    /** Card 0ff92dca: „Das Testbuch“ Fantasy + Liebesroman, „Das lange Buch“ Krimi & Thriller. */
    var genresForTests = false
    /** Card 5b566a07: what „Reihe bearbeiten“ sent, and what the server answers. */
    val seriesSet = mutableListOf<Triple<String, String?, Int?>>()
    var seriesAnswer = Saved.Ok
    override fun setSeries(bookId: String, name: String?, volume: Int?): Saved { seriesSet += Triple(bookId, name, volume); return seriesAnswer }
    override fun setFavoriteItem(kind: ItemKind, id: String, on: Boolean): Boolean = reachable
    override fun setPlayed(track: Track, played: Boolean): Boolean { if (!reachable) return false; heardOnServer[track.id] = played; return true }
    /** Card b9812a3d: false while „offline“, like Emby out of reach. */
    var reachable = true
    /** Card 02e36a5c: chapters per title, as Emby reads them from an m4b. */
    var chapterList = mapOf<String, List<TrackChapter>>()
    override fun chapters(track: Track): List<TrackChapter> = chapterList[track.id].orEmpty()
    override fun savePosition(track: Track, positionMs: Long): Boolean { if (!reachable) return false; placesOnServer[track.id] = positionMs; return true }
}
