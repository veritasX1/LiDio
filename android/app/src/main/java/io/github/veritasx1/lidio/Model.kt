package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

/** What a music server offers – the same few things for Navidrome, Jellyfin and Emby, so the screens never ask which one. */
/** What a ★ is on besides a title (card cfbba4ad). */
enum class ItemKind { Album, Playlist, Artist }

data class Artist(val id: String, val name: String, val albumCount: Int = 0, val coverId: String? = null)

data class Album(val id: String, val title: String, val artist: String, val artistId: String? = null, val year: Int? = null,
                 val coverId: String? = null, val trackCount: Int = 0, val duration: Int = 0, val genre: String? = null,
                 val compilation: Boolean = false, val sortName: String? = null)

data class Track(val id: String, val title: String, val artist: String, val album: String, val albumId: String? = null,
                 val duration: Int = 0, val number: Int? = null, val disc: Int? = null, val year: Int? = null,
                 val coverId: String? = null, val path: String? = null, val size: Long = 0, val suffix: String? = null,
                 /** The cover's full address when only that is known (a track rebuilt from the player after a restart). */
                 val artUrl: String? = null,
                 /** The album's artist when it differs from the title's (compilations, featured artists). */
                 val albumArtist: String? = null,
                 /** Marked as a favourite on the server (the ★ in Now Playing); null = not known. */
                 val favorite: Boolean? = null,
                 /** The source says it cannot be played (e.g. removed, not in this country): shown grey, skipped. */
                 val unavailable: Boolean = false,
                 /** Card 121e96f0 (Michelle: „The Middle“ under a heading „T“ amid the M's): the server's sort name (Emby leaves out
                  *  articles, flattens accents) – the A–Z headings follow it like the order does. */
                 val sortName: String? = null)

data class Playlist(val id: String, val name: String, val trackCount: Int = 0, val duration: Int = 0, val coverId: String? = null,
                    /** Titles the playlist should have but the server lacks ("Interpret – Titel"), from its description. */
                    val missing: List<String> = emptyList(),
                    /** Where the playlist comes from (a Deezer/Spotify link in its description) – for "Playlist aktualisieren". */
                    val origin: String? = null,
                    /** Card c9b15c67: shared as a Mixtape (marked on the server) – a cassette under its name, the section "Mixtapes". */
                    val mixtape: Boolean = false,
                    /** The user chose its cover (card 5d1ab4c8) – else a Mixtape shows the drawn cassette. */
                    val ownCover: Boolean = false,
                    /** Card dd6a3d1c: planned for a cassette – „LiDio: Kassette 60 30 7 1“ (see Kassette.kt), the same on Ubuntu. */
                    val kassette: String? = null)

/** What a playlist lacks is kept in its description on the server (Emby/Jellyfin "Overview", Navidrome "comment") – readable in
 *  every app, and LiDio privat offers it for loading (Olaf 05.10.2026). Block format: a heading line, then one "♪ " line each. */
object MissingNote {
    const val HEADING = "Fehlt auf dem Server (LiDio):"
    fun read(text: String?): List<String> = text?.substringAfter(HEADING, "")?.lines()?.map { it.trim() }
        ?.filter { it.startsWith("♪ ") }?.map { it.removePrefix("♪ ").trim() }?.filter { it.isNotEmpty() } ?: emptyList()
    /** The description with the block replaced (or removed when nothing is missing). */
    fun write(text: String?, missing: List<String>): String {
        val rest = (text ?: "").substringBefore(HEADING).trim()
        return if (missing.isEmpty()) rest else (rest + "\n\n" + HEADING + "\n" + missing.joinToString("\n") { "♪ $it" }).trim()
    }
    /** "12 · Interpret – Titel": its place in the playlist (1 = first); older lines have none and go to the end. */
    fun position(line: String): Int? = Regex("""^(\d+) · """).find(line)?.groupValues?.get(1)?.toIntOrNull()
    fun label(line: String): String = line.replace(Regex("""^\d+ · """), "")
    fun wanted(line: String): Wanted = label(line).let { l -> if (" – " in l) l.split(" – ", limit = 2).let { Wanted(it[1], it[0]) } else Wanted(l) }

    const val ORIGIN = "Quelle: "
    fun origin(text: String?): String? = text?.lines()?.map { it.trim() }?.firstOrNull { it.startsWith(ORIGIN) }?.removePrefix(ORIGIN)?.trim()
    /** The description with a "Quelle:" line set (kept above the missing block). */
    fun withOrigin(text: String?, origin: String): String {
        val lines = (text ?: "").lines().filterNot { it.trim().startsWith(ORIGIN) }
        return (listOf(ORIGIN + origin) + lines).joinToString("\n").trim()
    }
}

/** Card f3cba42b: who may use a playlist. level: "none", "read" (listen), "write" (also change it). */
data class ShareUser(val id: String, val name: String, val level: String)
/** What a server can share: per user (Emby, Jellyfin) and/or "everyone on this server" (all three). */
data class Sharing(val users: List<ShareUser>, val everyone: Boolean, val perUser: Boolean, val canManage: Boolean = true,
                   /** Card 7efa5c90 (Olaf 11.11.): another account made it – the server lets only its maker share it (Emby: 403). */
                   val foreign: Boolean = false)

/** An artist's page like Apple Music's: the picture, the top titles, albums, singles & EPs, playlists, the text about them and
 *  similar artists – each from the source's own data (nothing is looked up elsewhere). */
data class ArtistInfo(val artist: Artist, val top: List<Track> = emptyList(), val albums: List<Album> = emptyList(),
                      val singles: List<Album> = emptyList(), val playlists: List<Playlist> = emptyList(), val about: String? = null,
                      val similar: List<Artist> = emptyList(), val picture: String? = null)

/** Card a2888dc6: a credit naming several artists ("A & B", "A feat. B", "A, B", "A x B") – its single names, in order. */
object Credits {
    private val separators = Regex("""\s*(?:,|;|\s/\s|\s&\s|\s(?:feat\.?|ft\.?|featuring|x)\s)\s*""", RegexOption.IGNORE_CASE)
    fun names(credit: String): List<String> = credit.split(separators).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
    private val libraries = java.util.WeakHashMap<MusicServer, Pair<Long, List<Artist>>>()
    /** All artists of [server], asked once per server connection (Olaf 13.10.2026: the app stays quick) – a restart or a
     *  switch of server asks again. An artist's page and the choice of artists look through them for shared credits. */
    fun library(server: MusicServer): List<Artist> {
        if (server.kind == ServerKind.Web) return emptyList()   // the web source has no whole list: its search answers
        synchronized(libraries) { libraries[server]?.let { (_, list) -> return list } }
        val list = runCatching { server.artistNames() }.getOrDefault(emptyList())
        synchronized(libraries) { libraries[server] = System.currentTimeMillis() to list }
        return list
    }
}

/** The pages of the shared credits naming [artist] (card a2888dc6) – only their titles, albums and singles, fetched side by side
 *  (card 76af351b: one after the other they held up the artist's page). */
fun MusicServer.sharedPages(artist: Artist): List<ArtistInfo> {
    val credits = sharedCredits(artist).take(6)
    if (credits.isEmpty()) return emptyList()
    val pool = java.util.concurrent.Executors.newFixedThreadPool(credits.size)
    return try {
        credits.map { c -> pool.submit<ArtistInfo?> { runCatching { sharedPage(c.id) }.getOrNull() } }.mapNotNull { it.get() }
    } finally { pool.shutdown() }
}

/** Card d1799111 ("Widerrufen"): puts [track] back at [index], so that the playlist is [before] again – added at the end,
 *  then moved. Michelle 13.10.: on Emby a middle title stayed at the end, the fresh entry wasn't where the move looked for
 *  it yet. So it reads the server's order again and moves until it is [before] (a few tries, about 4 s at most). An extension,
 *  so that it always uses the server's own add, read and move. */
fun MusicServer.putBack(playlistId: String, track: Track, index: Int, before: List<String>, pause: Long = 600): Boolean {
    if (!addToPlaylist(playlistId, listOf(track))) return false
    repeat(7) { attempt ->
        if (attempt > 0) Thread.sleep(pause)
        val ids = runCatching { playlist(playlistId).second.map { it.id } }.getOrNull() ?: return@repeat
        if (ids == before) return true
        val from = ids.lastIndexOf(track.id)
        if (from >= 0 && from != index && ids.size == before.size) movePlaylistItem(playlistId, from, index, track.id)
    }
    return false
}

/** Card a841e821: [block] on its own thread at once; [get] waits for it and throws what it threw (a ServerError stays one). */
class Later<T>(block: () -> T) {
    private val task = java.util.concurrent.FutureTask(block).also { Thread(it, "lidio-later").apply { isDaemon = true }.start() }
    fun get(): T = try { task.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
}

/** [info] with the shared credits' titles, albums and singles added. */
fun withShared(info: ArtistInfo, shared: List<ArtistInfo>): ArtistInfo = if (shared.isEmpty()) info else
    info.copy(top = (info.top + shared.flatMap { it.top }).distinctBy { it.id },
        albums = (info.albums + shared.flatMap { it.albums }).distinctBy { it.id }.sortedByDescending { it.year ?: 0 },
        singles = (info.singles + shared.flatMap { it.singles }).distinctBy { it.id }.sortedByDescending { it.year ?: 0 })

/** An artist's page together with the shared credits naming them (card a2888dc6): the duet's titles, albums and singles are
 *  also shown at each of its artists. */
fun MusicServer.artistPageWithShared(id: String): ArtistInfo = artistPage(id).let { joined(withShared(it, sharedPages(it.artist))) }

/** [info]'s albums and singles with the parts of one album joined (card 358c962b: at Jackson 5 "Immortal" came from three
 *  duets' pages) – sorted again into albums and singles & EPs by the titles they now have together. */
fun MusicServer.joined(info: ArtistInfo): ArtistInfo {
    val all = info.albums + info.singles
    val one = runCatching { joinParts(all) }.getOrDefault(all)
    if (one.size == all.size) return info
    val (singles, full) = one.partition { it.trackCount in 1..3 }
    return info.copy(albums = full.sortedByDescending { it.year ?: 0 }, singles = singles.sortedByDescending { it.year ?: 0 })
}

/** Text from a server's description as plain text: without HTML tags and the "Read more on Last.fm" link. */
fun plainText(html: String?): String? = html?.replace(Regex("(?is)<a\\b[^>]*>.*?</a>"), "")?.replace(Regex("(?i)<br\\s*/?>"), "\n")
    ?.replace(Regex("<[^>]+>"), "")?.replace("&amp;", "&")?.replace("&quot;", "\"")?.replace("&#39;", "'")?.replace("&nbsp;", " ")
    ?.trim()?.ifEmpty { null }

/** A genre or mood for the search's start page (card 81b01b4a); colour: the source's own, else from the name. */
/** [same]: other tags of the same genre (another spelling or language) shown on one tile – their albums count too (aa4935bb). */
data class Genre(val id: String, val name: String, val color: Long? = null, val same: List<Genre> = emptyList())

/** The search results, in Apple Music's order. */
/** Michelle 26.11.: an audio book or podcast found by the search – it opens the book's or show's page. */
data class SpokenHit(val id: String, val title: String, val author: String, val coverId: String?, val kind: SpokenKind)

data class SearchResult(val artists: List<Artist> = emptyList(), val albums: List<Album> = emptyList(), val tracks: List<Track> = emptyList())

/** How albums are listed (Apple Music: "Zuletzt hinzugefügt", alphabetical; plus "Zuletzt gespielt"). */
enum class AlbumOrder(val label: String) { Newest(tr("Zuletzt hinzugefügt")), Recent(tr("Zuletzt gespielt")), Alphabetical(io.github.veritasx1.lidio.i18n.trc("Sortierung", "Titel")), Frequent(tr("Oft gespielt")),
    /** iOS's "Sortieren nach": also by artist and by year (card 81b01b4a). */
    Artist(tr("Interpret")), Year(tr("Erscheinungsjahr")) }

/** A music server: every call is made off the main thread and throws ServerError when it fails. */
interface MusicServer {
    val kind: ServerKind

    /** Titles of [tracks] the source cannot play right now (only sources from the internet check this; quick, in the
     *  background – the list is shown before, grey rows follow quietly). */
    fun unplayable(tracks: List<Track>): Set<String> = emptySet()

    /** Checks address and login; returns the server's own name/version for the account list. */
    fun check(): String
    fun artists(): List<Artist>
    /** All artists by name only, for shared credits (card 76af351b) – a server may give them quicker than [artists]. */
    fun artistNames(): List<Artist> = artists()
    /** A shared credit's part of an artist's page (card 76af351b): its titles, albums and singles – no text, no similar artists. */
    fun sharedPage(id: String): ArtistInfo = artistPage(id)
    /** Albums a server split in parts (Emby: one per album-artist tag, card 358c962b) as one – for lists put together from
     *  several answers. Asks the server; by default nothing to join. */
    fun joinParts(albums: List<Album>): List<Album> = albums
    fun artist(id: String): Pair<Artist, List<Album>>
    /** The artist's page; by default the albums, split into albums and singles & EPs (up to three titles). */
    fun artistPage(id: String): ArtistInfo = artist(id).let { (artist, albums) ->
        val (singles, full) = albums.partition { it.trackCount in 1..3 }
        ArtistInfo(artist, albums = full, singles = singles)
    }
    /** Card 492deb31: only the titles of a search, for matching lists – a server may answer them with one question instead of three. */
    fun searchTracks(query: String): List<Track> = search(query).tracks
    /** Card 2957450e: the titles of an artist whose name fits [artist] and whose title fits [title] – for servers that search
     *  names only (Emby: "Coldplay Yellow" finds the title among many other "Yellow"s); empty where the server can't. */
    fun artistTitles(artist: String, title: String): List<Track> = emptyList()
    /** Card a6ffa818: titles for "Musik hinzufügen" – like iOS, found by their title, artist or album. A server whose search
     *  already looks at all three (Navidrome, the phone's own files) answers with its search. */
    fun addMusicSearch(query: String): List<Track> = search(query).tracks
    /** Card a841e821: the quick part of the page (name, picture, text, top titles), shown before [artistPage] is done; null: none apart. */
    fun artistHead(id: String): ArtistInfo? = null
    /** Card a841e821: the similar artists asked apart, after the page; null: they come with [artistPage]. */
    fun similarArtists(id: String): List<Artist>? = null
    /** An artist's id by name (a title only knows the name): the search's artist of exactly that name. */
    fun findArtist(name: String): String? = search(name).artists.let { found ->
        found.firstOrNull { Matcher.normal(it.name) == Matcher.normal(name) }?.id ?: found.firstOrNull()?.id }
    /** Card a2888dc6: the single artists of a shared credit ("Michael Jackson & Janet Jackson") the library knows by exactly
     *  that name – a band like "Simon & Garfunkel" stays whole, its halves aren't artists here. */
    fun creditedArtists(credit: String): List<Artist> {
        val names = Credits.names(credit)
        if (names.size < 2) return emptyList()
        // The whole list when the server gives it (card 76af351b: a search per name took seconds each tap), else its search.
        val all = Credits.library(this)
        return names.mapNotNull { name -> (all.ifEmpty { runCatching { search(name).artists }.getOrDefault(emptyList()) })
            .firstOrNull { Matcher.normal(it.name) == Matcher.normal(name) } }.distinctBy { it.id }
    }
    /** Card a2888dc6: shared credits that name [artist] ("Michael Jackson & Janet Jackson" for Michael Jackson) – their titles
     *  belong on the artist's page too, like in Apple Music. */
    /** The whole artist list (kept a few minutes), since a server's search may not find "Electric Callboy, FiNCH" for "FiNCH". */
    fun sharedCredits(artist: Artist): List<Artist> = Credits.library(this).ifEmpty { runCatching { search(artist.name).artists }.getOrDefault(emptyList()) }
        .filter { other -> other.id != artist.id && Credits.names(other.name).let { names -> names.size > 1 &&
            names.any { Matcher.normal(it) == Matcher.normal(artist.name) } } }
    fun albums(order: AlbumOrder, size: Int = 60, offset: Int = 0): List<Album>
    fun album(id: String): Pair<Album, List<Track>>
    fun tracks(size: Int = 500, offset: Int = 0): List<Track>
    /** Card 121e96f0: where the titles beginning with [letter] start in [tracks]' order (A–Z index); null: not known. */
    fun trackOffset(letter: String): Int? = null
    /** Card 121e96f0: the same for the albums in alphabetical order. */
    fun albumOffset(letter: String): Int? = null
    /** Card 121e96f0: a quick guess of [trackOffset]/[albumOffset] – one question, corrected on the phone. */
    fun trackGuess(letter: String): Int? = null
    fun albumGuess(letter: String): Int? = null
    fun playlists(): List<Playlist>
    fun playlist(id: String): Pair<Playlist, List<Track>>
    fun search(query: String): SearchResult
    /** Playlists for a search (card 324583b9); a server's own by name, the web source's from its search. */
    /** "Neu entdecken" (Start → Mixe für dich): titles not played yet, at random. */
    fun discover(count: Int = 50): List<Track> = emptyList()

    /** Genres/moods for the search's start page, most used first. */
    fun genres(): List<Genre> = emptyList()
    /** A genre's albums (own library) – or, for the web source's moods, its playlists. */
    fun genreAlbums(genre: Genre): List<Album> = emptyList()
    fun genrePlaylists(genre: Genre): List<Playlist> = emptyList()
    /** A picture for the genre's tile (Apple's category tiles show a cover): the first album's or playlist's. */
    /** A picture for the category's tile. Card ef701805 (Olaf: "Bilder, die sich alle 10 Stunden ändern"): slot = which one of
     *  the category's covers – the tile asks with a new slot every 10 hours. */
    fun genreCover(genre: Genre, slot: Int = 0): String? {
        val covers = (runCatching { genreAlbums(genre).mapNotNull { it.coverId } }.getOrDefault(emptyList()) +
            runCatching { genrePlaylists(genre).mapNotNull { it.coverId } }.getOrDefault(emptyList())).distinct().take(24)
        return covers.takeIf { it.isNotEmpty() }?.let { cover(it[Math.floorMod(slot, it.size)], 600) }
    }
    fun searchPlaylists(query: String): List<Playlist> = playlists().filter { Matcher.normal(it.name).contains(Matcher.normal(query)) }

    /** Where the player streams the track from (address with login, so ExoPlayer needs no extra headers). */
    fun streamUrl(track: Track, maxBitrate: Int = 0): String
    fun coverUrl(coverId: String, size: Int): String

    /** The title as an MP3 file to pass on ("als Datei teilen"); null when the server cannot make one. */
    fun mp3Url(track: Track): String? = null

    /** An album without its own picture: the picture of one of its titles (embedded cover), when there is one. */
    fun albumCoverFallback(albumId: String, size: Int): String? = null

    /** One title by its id (a shared link), or null when the server doesn't know it. */
    fun track(id: String): Track? = null

    /** Who this server is – the same for its WLAN and its outside address (shared links find the right server). */
    fun serverId(): String = ""

    /** Creates a playlist on the server from these titles (card 4: imported lists). */
    fun createPlaylist(name: String, tracks: List<Track>): Playlist
    /** Notes in the playlist's description what it lacks (see MissingNote); false where the server can't. */
    fun noteMissing(playlistId: String, missing: List<String>): Boolean = false
    /** Gives a playlist its picture (JPEG); false where the server can't (Navidrome). */
    /** own = chosen by the user (card 5d1ab4c8): it is marked on the server, and automatic pictures (Deezer, internet lists)
     *  never replace a marked one (Olaf 06.10.2026: „selbst gewählte Playlist-Cover haben immer Vorrang“). */
    fun setPlaylistCover(playlistId: String, jpeg: ByteArray, own: Boolean = false): Boolean = false
    /** Olaf 12.11.2026: „wenn ein cover nicht existiert oder geladen werden kann, soll man es selber setzen können“ – the picture
     *  of an album, artist, playlist or Mixtape; null when it is set, else why not (in words). */
    fun setCover(itemId: String, jpeg: ByteArray): String? =
        if (setPlaylistCover(itemId, jpeg, own = true)) null else tr("Das Cover ließ sich nicht setzen.")
    /** Marks a playlist as a Mixtape on the server (Emby/Jellyfin tag). */
    fun markMixtape(playlistId: String, on: Boolean = true): Boolean = false
    /** Card dd6a3d1c: the playlist's cassette plan as one tag (null = no cassette any more). */
    fun setKassette(playlistId: String, tag: String?): Boolean = false
    /** Card f3cba42b: the playlist's sharing (null = this server can't share). */
    fun sharing(playlistId: String): Sharing? = null
    /** Sets who may use it: per user (id → level) and "everyone". */
    fun share(playlistId: String, users: Map<String, String>, everyone: Boolean): Boolean = false

    /** "Zur Playlist hinzufügen" (card 81b01b4a); false where the server can't. */
    fun addToPlaylist(playlistId: String, tracks: List<Track>): Boolean = false
    /** Card 29f2d48d: moves the title at position [from] to [to] (0-based, the whole playlist); [trackId] guards against a
     *  playlist changed meanwhile. False where the server can't (or the title is no longer there). */
    fun movePlaylistItem(playlistId: String, from: Int, to: Int, trackId: String): Boolean = false
    /** Card d1799111: takes the title at [index] (0-based, the whole playlist) out; [trackId] guards against a playlist changed
     *  meanwhile. False where the server can't (or the title is no longer there). */
    fun removeFromPlaylist(playlistId: String, index: Int, trackId: String): Boolean = false
    /** Card 6088ff17: deletes the playlist (or Mixtape) itself – its titles stay in the library. False where the server can't. */
    fun deletePlaylist(playlistId: String): Boolean = false
    /** Olaf 12.11.2026: „wie kann ich playlists umbenennen? das scheint bisher nicht zu gehen“ – false where it cannot. */
    fun renamePlaylist(playlistId: String, name: String): Boolean = false
    /** Olaf 12.11.2026: „wenn wir playlists löschen, sollen sie nur dem konto nicht mehr zugeordnet sein … für mich selber noch
     *  sichtbar sein, für sie aber nicht mehr“. Playlists this user took out of their library (id → name), kept on the server per
     *  user, so every device of theirs leaves them out; the playlist itself stays for everyone else. */
    fun hiddenPlaylists(): Map<String, String> = emptyMap()
    fun hidePlaylist(playlistId: String, name: String, hidden: Boolean = true): Boolean = false

    /** The song's text as the server has it (.lrc beside the file, embedded …), as LRC or plain text; null when none (card 7ac89c11). */
    fun lyrics(track: Track): String? = null
    /** Keeps a found text on the server, where the server allows it. */
    fun saveLyrics(track: Track, lrc: String): Boolean = false

    /** The ★ (card 81b01b4a): keeps a title as favourite on the server. False where it can't. */
    fun setFavorite(track: Track, on: Boolean): Boolean = false
    /** The favourite titles ("Lieblingstitel" in the Mediathek). */
    fun favorites(): List<Track> = emptyList()
    /** Card cfbba4ad (Apple Music, point 7): the ★ on albums, playlists and artists, kept on the server. False where it can't. */
    fun setFavoriteItem(kind: ItemKind, id: String, on: Boolean): Boolean = false
    /** Card 5b566a07: a book's series by hand – the folder's tags „Reihe: …“, „Band: n“ (null name: none). */
    fun setSeries(bookId: String, name: String?, volume: Int?): Saved = Saved.Failed
    /** The ids of the favourite albums, playlists and artists – for „Nur Favoriten“ in the Mediathek. Null where the server keeps none. */
    fun favoriteItems(): Set<String>? = null
    /** „Nur Favoriten“ in Alben: the favourite albums in this order (there are few – no pages). */
    fun favoriteAlbums(order: AlbumOrder): List<Album> = emptyList()
    /** Autoplay ∞: titles like this one, to go on with when the queue ends. */
    fun similar(track: Track, count: Int = 30): List<Track> = emptyList()

    /** Tells the server a track was played (its "zuletzt gespielt" and play counts). Best effort. */
    fun played(track: Track) {}

    /** Card b9812a3d (Olaf 26.11.): the server's libraries of spoken word – podcasts and audio books get tabs of their own and
     *  stay out of the music. None by default. */
    fun spokenLibraries(): List<SpokenLibrary> = emptyList()
    /** All shows (podcasts) or books of a library with their episodes or chapters – one question for the whole library. */
    fun spoken(library: SpokenLibrary): List<Show> = emptyList()
    /** Marks an episode heard or not heard. */
    fun setPlayed(track: Track, played: Boolean): Boolean = false
    /** Where listening stopped – the server keeps it for every device (Fortsetzen). True when the server has it. */
    fun savePosition(track: Track, positionMs: Long): Boolean = false
    /** Card 02e36a5c: the chapters the file carries (m4b), as the server read them; none when it has none. */
    fun chapters(track: Track): List<TrackChapter> = emptyList()
    /** Card fa7c0a73: the user's bookmarks as kept on the server (title id → list as JSON); null where the server cannot keep them. */
    fun bookmarks(): Map<String, String>? = null
    /** Michelle 26.11.: the search finds audio books and podcasts too (they are kept out of the music). */
    fun searchSpoken(query: String): List<SpokenHit> = emptyList()
    fun saveBookmarks(all: Map<String, String>): Boolean = false
}

/** Card b9812a3d: podcasts or audio books. */
enum class SpokenKind { Podcasts, Books }

/** Card 02e36a5c: a chapter of an audio book or episode – its name and where it begins. */
data class TrackChapter(val title: String, val startMs: Long, /** made up every 15 minutes, not the file's own */ val part: Boolean = false)

data class SpokenLibrary(val id: String, val name: String, val kind: SpokenKind)

/** One episode or chapter: its title, whether it was heard, where it stopped (ms) and its date (podcasts; epoch ms). */
data class Episode(val track: Track, val played: Boolean = false, val position: Long = 0, val date: Long? = null)

/** A podcast show or an audio book: its episodes newest first (podcasts) or chapters in order (books). */
data class Show(val id: String, val title: String, val author: String, val coverId: String? = null, val episodes: List<Episode> = emptyList(),
                /** Card 444f277b: the series and the volume (server tags „Reihe: …“, „Band: n“). */
                val series: String? = null, val volume: Int? = null,
                /** Card 444f277b: on „Möchte ich hören“ (the server's favourite mark on the book's folder). */
                val wanted: Boolean = false,
                /** Card 7884e0cc: the blurb – the server's description of the book's folder (the LiDio-Lader fills it in). */
                val about: String? = null,
                /** Card 0ff92dca: the book's genres (German, set on the book's folder by the LiDio-Lader). */
                val genres: List<String> = emptyList()) {
    val newest: Long get() = episodes.maxOfOrNull { it.date ?: 0L } ?: 0L
}

enum class ServerKind(val label: String) { Navidrome("Navidrome"), Jellyfin("Jellyfin"), Emby("Emby"), Local(tr("Auf diesem Gerät")),
    /** The web source as a source of its own (cards 6c9ba022, d1f83bf9) – only where the variant has one. */
    Web(Variant.MUSIC) }

/** [status]: the HTTP status when the server said no (card 7efa5c90: 403 on a playlist is "not yours", not a wrong password). */
/** Card 5b566a07: how a change on the server went – done, not this user's to make (no admin), or not reached. */
enum class Saved { Ok, NotAllowed, Failed }

class ServerError(message: String, cause: Throwable? = null, val status: Int = 0) : Exception(message, cause)

/** "3:07" or "1:02:45". */
fun duration(seconds: Int): String {
    val h = seconds / 3600; val m = seconds % 3600 / 60; val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** "12 Titel, 48 Minuten" like Apple Music under an album. */
fun summary(tracks: Int, seconds: Int): String {
    if (tracks == 0) return tr("Keine Titel")          // not „0 Titel, 0 Minuten“ (Michelle 11.11.)
    // Michelle 11.11.: under 30 s it said „0 Minuten“ – like Music, a short list is „1 Minute“; the count by CLDR plural („1 song“).
    val minutes = ((seconds + 30) / 60).let { if (seconds > 0 && it == 0) 1 else it }
    val time = when {
        minutes >= 60 -> tr("{value} Std. {value2} Min.", "value" to (minutes / 60), "value2" to (minutes % 60))
        minutes == 1 -> tr("1 Minute")
        else -> tr("{minutes} Minuten", "minutes" to minutes)
    }
    return io.github.veritasx1.lidio.i18n.trn("{n} Titel, {time}", "{n} Titel, {time}", tracks, "time" to time)
}

/** File types LiDio opens on the phone itself (Media3's extractors; decoding by the phone or FFmpeg). Everything else –
 *  WMA, APE, WavPack, DSD, Musepack … – the server converts before sending (card b697496c). */
object Formats {
    val PLAYABLE = setOf("mp3", "m4a", "m4b", "mp4", "aac", "adts", "flac", "ogg", "oga", "opus", "wav", "mka", "webm", "ac3", "eac3", "ec3",
        "dts", "amr", "awb", "3gp", "alac")
    fun playable(suffix: String?) = suffix.isNullOrEmpty() || suffix.lowercase() in PLAYABLE
}
