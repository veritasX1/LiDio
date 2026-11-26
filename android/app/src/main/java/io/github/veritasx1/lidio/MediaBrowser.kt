package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import org.json.JSONObject

/** Emby and Jellyfin – Jellyfin began as a fork of Emby, so both speak the same "MediaBrowser" API. Differences: Emby lives
 *  under /emby and takes the token as X-Emby-Token; Jellyfin under / with "Authorization: MediaBrowser … Token=". */
class MediaBrowserServer(override val kind: ServerKind, address: String, private val userId: String, private val token: String,
                         private val deviceId: String = DEVICE) : MusicServer {
    private val base = root(kind, address)

    private val headers get() = auth(kind, deviceId, token)
    /** The token in an address (stream, cover): Emby takes api_key; Jellyfin 12 refuses it (401) and wants ApiKey. */
    private val keyParam = if (kind == ServerKind.Emby) "api_key" else "ApiKey"

    /** Card b9812a3d (Olaf 26.11.: "das ist aber eine musik app"): podcasts and audio books are libraries of their own on the
     *  server ("Podcasts", "Hörbücher", type audiobooks), their episodes are Audio like songs – every music query is kept inside
     *  the music library. Several music libraries (or none): not narrowed, as before. Asked once per server and user. */
    private fun musicLibrary(): String? {
        val key = "$base|$userId"
        LIBRARIES[key]?.let { return it.ifEmpty { null } }
        // Not answered (offline, busy): not kept, asked again after a minute – not before every question (that would double each wait).
        if (System.currentTimeMillis() - (MISSED[key] ?: 0L) < 60_000L) return null
        val music = runCatching { views().filter { it.str("CollectionType") == "music" }.mapNotNull { it.str("Id") } }.getOrNull()
            ?: run { MISSED[key] = System.currentTimeMillis(); return null }
        return music.singleOrNull().orEmpty().also { LIBRARIES[key] = it }.ifEmpty { null }
    }

    private fun views(): List<JSONObject> = get("/Users/$userId/Views").arr("Items").objects()

    private fun inMusic(path: String, params: Array<out Pair<String, Any?>>): Array<out Pair<String, Any?>> {
        val music = path == "/Users/$userId/Items" || path.startsWith("/Artists") && !path.contains("/Similar") || path == "/Genres" || path == "/MusicGenres"
        if (!music || params.any { it.first in NARROWED }) return params
        val types = params.firstOrNull { it.first == "IncludeItemTypes" }?.second?.toString().orEmpty()
        if (types.contains("Playlist") || types.contains("Folder") || params.any { it.first == "Recursive" && it.second == false }) return params
        val lib = musicLibrary() ?: return params
        return arrayOf(*params, "ParentId" to lib)
    }

    private fun get(path: String, vararg given: Pair<String, Any?>): JSONObject {
        val params = inMusic(path, given)
        val query = params.filter { it.second != null }.joinToString("&") { (k, v) -> "$k=${Http.encode(v.toString())}" }
        return JSONObject(Http.get("$base$path${if (query.isEmpty()) "" else "?$query"}", headers))
    }

    private fun items(vararg params: Pair<String, Any?>): List<JSONObject> =
        get("/Users/$userId/Items", "Recursive" to true, *(if (params.any { it.first == "Fields" }) params else arrayOf("Fields" to FIELDS, *params)))
            .arr("Items").objects()

    override fun check(): String {
        val info = get("/System/Info")
        return "${kind.label} ${info.str("Version") ?: ""}".trim()
    }

    /** Card 1bf8600b: without the title counts (nothing shows them) – those took Emby ~15 s for a library of thousands. */
    override fun artists(): List<Artist> =
        get("/Artists/AlbumArtists", "UserId" to userId, "Recursive" to true, "SortBy" to "SortName", "EnableImageTypes" to "Primary",
            "ImageTypeLimit" to 1, "EnableUserData" to false, "Fields" to "ProviderIds")
            .arr("Items").objects().map(::artist)

    /** A shared credit's albums and titles only (card 76af351b) – two questions instead of the page's four. */
    override fun sharedPage(id: String): ArtistInfo {
        val albums = items("IncludeItemTypes" to "MusicAlbum", "Fields" to "$ALBUM_FIELDS,ChildCount", "AlbumArtistIds" to id,
            "SortBy" to "ProductionYear,SortName", "SortOrder" to "Descending").let(::albums)
        val top = runCatching { items("IncludeItemTypes" to "Audio", "ArtistIds" to id, "SortBy" to "PlayCount,SortName",
            "SortOrder" to "Descending", "Limit" to 20).map(::track) }.getOrDefault(emptyList())
        val (singles, full) = albums.partition { it.trackCount in 1..3 }
        return ArtistInfo(Artist(id, ""), top, full, singles)
    }

    /** Without the title counts and pictures – those make Emby's list of thousands slow (card 76af351b). */
    override fun artistNames(): List<Artist> =
        get("/Artists/AlbumArtists", "UserId" to userId, "Recursive" to true, "EnableImages" to false, "EnableUserData" to false)
            .arr("Items").objects().map(::artist)

    override fun artist(id: String): Pair<Artist, List<Album>> {
        val artist = artist(get("/Users/$userId/Items/$id"))
        val albums = items("IncludeItemTypes" to "MusicAlbum", "Fields" to ALBUM_FIELDS, "AlbumArtistIds" to id, "SortBy" to "ProductionYear,SortName",
            "SortOrder" to "Descending").let(::albums)
        return artist to albums
    }

    /** The artist's page: the text about them (the server's own, e.g. from its metadata), the most played titles, the
     *  albums with their title count (singles & EPs apart) and the backdrop. Card a841e821: the three questions at once, not
     *  one after the other (Michael Jackson 3.6 s → 1.4 s); the similar artists (Emby 1.3–1.9 s) come apart, [similarArtists]. */
    override fun artistPage(id: String): ArtistInfo {
        val head = Later { artistHead(id) }
        val albums = items("IncludeItemTypes" to "MusicAlbum", "Fields" to "$ALBUM_FIELDS,ChildCount", "AlbumArtistIds" to id,
            "SortBy" to "ProductionYear,SortName", "SortOrder" to "Descending").let(::albums)
        val (singles, full) = albums.partition { it.trackCount in 1..3 }
        return head.get().copy(albums = full, singles = singles)
    }

    /** Card a841e821: name, picture, text and top titles – Emby answers them in under 0.3 s, so the page shows before its albums. */
    override fun artistHead(id: String): ArtistInfo {
        val top = Later { runCatching { items("IncludeItemTypes" to "Audio", "ArtistIds" to id, "SortBy" to "PlayCount,SortName",
            "SortOrder" to "Descending", "Limit" to 20).map(::track) }.getOrDefault(emptyList()) }
        val item = get("/Users/$userId/Items/$id", "Fields" to "Overview,BackdropImageTags")
        val artist = artist(item)
        val mistaken = mistaken(item)
        // Card ff2a0e0d: FiNCH showed the US band Finch – Emby's own picture and text belong to another MusicBrainz artist than the
        // albums do. Then the entry Emby got right speaks for it (or nothing does); the server itself stays as it is.
        val right = if (mistaken) null else rightBrainz(id, item)
        if (right != null) {
            val other = namesakeByBrainz(artist.name, id, right)
            val pic = other?.takeIf { it.obj("ImageTags")?.has("Primary") == true }?.id()
            return ArtistInfo(artist.copy(coverId = pic), top.get(), about = other?.let { plainText(it.str("Overview")) },
                picture = pic?.let { coverUrl(it, 1200) })
        }
        val backdrop = if (!mistaken && (item.arr("BackdropImageTags")?.length() ?: 0) > 0)
            "$base/Items/$id/Images/Backdrop/0?maxWidth=1200&quality=90&$keyParam=${Http.encode(token)}" else null
        val namesake = if (mistaken) namesakePicture(artist) else null
        return ArtistInfo(artist, top.get(), about = if (mistaken) null else plainText(item.str("Overview")),
            picture = artist.coverId?.let { coverUrl(it, 1200) } ?: namesake?.let { coverUrl(it, 1200) } ?: backdrop)
    }

    /** Card ff2a0e0d: the MusicBrainz id the artist's albums carry when Emby gave the artist itself another one; else null. */
    private fun rightBrainz(id: String, item: JSONObject): String? = runCatching {
        val own = item.obj("ProviderIds")?.optString("MusicBrainzArtist")?.takeIf { it.isNotEmpty() } ?: return null
        val theirs = items("IncludeItemTypes" to "MusicAlbum", "ArtistIds" to id, "Fields" to "ProviderIds", "Limit" to 60)
            .flatMap { (it.obj("ProviderIds")?.optString("MusicBrainzAlbumArtist") ?: "").split('/', ';', ',').map(String::trim).filter(String::isNotEmpty) }
        if (theirs.isEmpty() || own in theirs) null else theirs.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    }.getOrNull()

    /** The entry with that MusicBrainz id (the same name first, else e.g. "FiNCH ASOZiAL" – the same person). */
    private fun namesakeByBrainz(name: String, id: String, brainz: String): JSONObject? = runCatching {
        get("/Artists", "UserId" to userId, "SearchTerm" to name, "Fields" to "ProviderIds,Overview", "Limit" to 30).arr("Items").objects()
            .filter { it.id() != id && it.obj("ProviderIds")?.optString("MusicBrainzArtist") == brainz }
            .sortedByDescending { it.str("Name").equals(name, true) }.firstOrNull()
    }.getOrNull()

    /** Card e05d2e1f: a mistaken artist's picture from a namesake Emby got right (Janet Jackson twice, the second one right). */
    private fun namesakePicture(artist: Artist): String? = runCatching {
        get("/Artists/AlbumArtists", "UserId" to userId, "SearchTerm" to artist.name, "Fields" to "ProviderIds", "Limit" to 10).arr("Items").objects()
            .firstOrNull { it.id() != artist.id && it.str("Name").equals(artist.name, true) && !mistaken(it) }?.let(::artist)?.coverId
    }.getOrNull()

    /** Card e05d2e1f: not "Various Artists" (Emby's own similar artists name it, Michael Jackson's twice). */
    override fun similarArtists(id: String): List<Artist> = runCatching {
        // Card ff2a0e0d: not the artist itself under its second Emby entry (FiNCH was "similar" to FiNCH).
        val item = runCatching { get("/Users/$userId/Items/$id") }.getOrNull()
        val name = item?.str("Name")
        // Michelle 11.11.: FiNCH's similar artists were still the US band's – then the right entry's, or none.
        val right = item?.takeIf { !mistaken(it) }?.let { rightBrainz(id, it) }
        val asked = if (right == null) id else name?.let { namesakeByBrainz(it, id, right) }?.id() ?: return@runCatching emptyList()
        get("/Artists/$asked/Similar", "UserId" to userId, "Limit" to 14, "Fields" to "ProviderIds").arr("Items").objects()
            .filterNot(::various).filterNot { name != null && it.str("Name").equals(name, true) }.map(::artist).take(12) }.getOrDefault(emptyList())

    override fun albums(order: AlbumOrder, size: Int, offset: Int): List<Album> {
        // Olaf 12.11. (card 3c35d35b, „lickety jams … seit wochen nicht gehört“): Emby keeps no play state for albums (LiDio reports
        // titles), so „DatePlayed“ on albums was frozen. Recent and frequent come from the titles, their albums in that order.
        if (order == AlbumOrder.Recent || order == AlbumOrder.Frequent) return albumsByTitles(order == AlbumOrder.Recent, size, offset)
        val (sort, direction) = when (order) {
            AlbumOrder.Newest -> "DateCreated" to "Descending"
            AlbumOrder.Recent -> "DatePlayed" to "Descending"
            AlbumOrder.Alphabetical -> "SortName" to "Ascending"
            AlbumOrder.Frequent -> "PlayCount" to "Descending"
            AlbumOrder.Artist -> "AlbumArtist,SortName" to "Ascending"
            AlbumOrder.Year -> "ProductionYear,SortName" to "Descending"
        }
        return items("IncludeItemTypes" to "MusicAlbum", "Fields" to ALBUM_FIELDS, "SortBy" to sort, "SortOrder" to direction, "Limit" to size, "StartIndex" to offset)
            .let(::albums)
    }

    private fun albumsByTitles(recent: Boolean, size: Int, offset: Int): List<Album> {
        val ids = LinkedHashSet<String>()
        var start = 0
        // The titles in that order, a few hundred at most, until there are enough different albums.
        while (ids.size < offset + size && start < 1000) {
            val page = items("IncludeItemTypes" to "Audio", "Filters" to "IsPlayed", "SortBy" to (if (recent) "DatePlayed" else "PlayCount,DatePlayed"),
                "SortOrder" to "Descending", "Fields" to "AlbumId", "Limit" to 200, "StartIndex" to start)
            page.forEach { j -> j.str("AlbumId")?.let(ids::add) }
            if (page.size < 200) break
            start += 200
        }
        val wanted = ids.drop(offset).take(size)
        if (wanted.isEmpty()) return emptyList()
        // Michelle 12.11.: Emby 4.9 answers „Ids=…“ only with the type given (else 0 for a single id).
        val byId = items("Ids" to wanted.joinToString(","), "IncludeItemTypes" to "MusicAlbum", "Fields" to ALBUM_FIELDS).let(::albums).associateBy { it.id }
        return wanted.mapNotNull { byId[it] }
    }

    /** A merged album ("a+b+c", card 358c962b) brings all its parts, and so does a part opened on its own (from a title, an
     *  artist's page): its namesakes are always looked up too – a list of twenty may have held only some parts (Michelle 13.10.:
     *  Immortal from the start page 16 of 24 titles). Only titles in the folder of the opened parts belong to it. */
    override fun album(id: String): Pair<Album, List<Track>> {
        val ids = id.split('+')
        val first = album(get("/Users/$userId/Items/${ids[0]}"))
        val given = if (ids.size > 1) runCatching { items("Ids" to ids.drop(1).joinToString(","), "Fields" to ALBUM_FIELDS).map(::album) }
            .getOrDefault(emptyList()) else emptyList()
        val searched = runCatching {
            items("IncludeItemTypes" to "MusicAlbum", "Fields" to ALBUM_FIELDS, "SearchTerm" to first.title, "Limit" to 50,
                "EnableImages" to false, "EnableUserData" to false).map(::album).filter { key(it) == key(first) }
        }.getOrDefault(emptyList())
        val namesakes = (given + searched).filter { it.id != first.id }.distinctBy { it.id }
        if (namesakes.isEmpty()) {
            val tracks = items("ParentId" to ids[0], "IncludeItemTypes" to "Audio", "SortBy" to "ParentIndexNumber,IndexNumber,SortName").map(::track)
            return first.copy(trackCount = tracks.size, duration = tracks.sumOf { it.duration }) to tracks
        }
        val found = items("AlbumIds" to (listOf(first) + namesakes).joinToString(",") { it.id }, "IncludeItemTypes" to "Audio",
            "SortBy" to "ParentIndexNumber,IndexNumber,SortName")
        val home = found.filter { it.str("AlbumId") in ids }.mapNotNull(::folder).toSet()
        val tracks = found.filter { folder(it) in home }.map(::track).distinctBy { it.id }
            .sortedWith(compareBy({ it.disc ?: 1 }, { it.number ?: Int.MAX_VALUE }))
        val have = tracks.mapNotNull { it.albumId }.toSet()
        val album = merged(listOf(first) + namesakes.filter { it.id in have }, keepFirst = true)
        return album.copy(trackCount = tracks.size, duration = tracks.sumOf { it.duration }) to tracks
    }

    /** Card 358c962b: Emby makes an album per album-artist tag – Olaf's upload "Immortal", whose titles name their guests
     *  ("Michael Jackson, Siedah Garrett", "Jackson 5"), became eight "Immortal"s side by side. Namesakes whose titles lie in one
     *  folder are one album, as in Apple Music; its id joins the parts ("a+b+c"). Two "Greatest Hits" from different folders
     *  stay two. One extra question, and only when a list has namesakes. */
    private fun albums(list: List<JSONObject>): List<Album> = joinParts(list.map(::album))

    /** Also for lists put together from several answers – an artist's page with its shared credits (Jackson 5: three
     *  "Immortal"s, one from each duet's page). Parts already joined ("a+b") join further. */
    override fun joinParts(albums: List<Album>): List<Album> {
        val twins = albums.groupBy { key(it) }.values.filter { it.size > 1 }.flatten()
        if (twins.isEmpty()) return albums
        val folders = runCatching {
            items("AlbumIds" to twins.flatMap { it.id.split('+') }.distinct().joinToString(","), "IncludeItemTypes" to "Audio", "Fields" to "Path",
                "EnableImages" to false, "EnableUserData" to false)
                .mapNotNull { t -> t.str("AlbumId")?.let { a -> folder(t)?.let { a to it } } }.distinctBy { it.first }.toMap()
        }.getOrDefault(emptyMap())
        val groups = LinkedHashMap<Any, MutableList<Album>>()
        albums.forEach { a -> groups.getOrPut(folders[a.id.substringBefore('+')]?.let { key(a) to it } ?: a.id) { mutableListOf() }.add(a) }
        return groups.values.map { merged(it) }
    }

    /** Only the name: the folder decides – the parts of one upload need not carry the same year. */
    private fun key(a: Album) = a.title.trim().lowercase()
    /** A title's folder; "CD 1", "Disc 2" … count as the album's folder (a double album in two folders is one). */
    private fun folder(track: JSONObject) = track.str("Path")?.replace('\\', '/')?.substringBeforeLast('/', "")?.ifEmpty { null }
        ?.let { f -> if (DISC_FOLDER.matches(f.substringAfterLast('/'))) f.substringBeforeLast('/', f) else f }

    /** One album of its parts: under the artist most parts name first (Michael Jackson); without one, "Verschiedene Interpreten". */
    private fun merged(parts: List<Album>, keepFirst: Boolean = false): Album {
        if (parts.size == 1) return parts[0]
        fun lead(a: Album) = Credits.names(a.artist).firstOrNull()?.lowercase() ?: ""
        val (lead, count) = parts.groupingBy(::lead).eachCount().maxBy { it.value }
        val various = count * 2 < parts.size || parts.any { it.compilation }
        val main = parts.firstOrNull { it.artist.equals(lead, true) } ?: parts.first { lead(it) == lead }
        val head = if (keepFirst) parts[0] else main
        val ordered = listOf(head) + parts.filter { it.id != head.id }
        return main.copy(id = ordered.joinToString("+") { it.id },
            artist = if (various) tr("Verschiedene Interpreten") else Credits.names(main.artist).first(),
            artistId = if (various || !main.artist.equals(lead, true)) null else main.artistId,
            coverId = main.coverId ?: parts.firstNotNullOfOrNull { it.coverId },
            trackCount = parts.sumOf { it.trackCount }, duration = parts.sumOf { it.duration }, compilation = various)
    }

    override fun tracks(size: Int, offset: Int): List<Track> =
        items("IncludeItemTypes" to "Audio", "SortBy" to "SortName", "Limit" to size, "StartIndex" to offset, "Fields" to "$FIELDS,SortName").map(::track)

    /** Card 121e96f0 (Michelle: M landed at „…Baby One More Time“ – NameLessThan counts by the name, the list is in SortName
     *  order): the place is searched in the sorted list itself, halving – each look is one item, about 13 for 37 000. */
    private fun firstAtOrAfter(type: String, letter: String): Int? = runCatching {
        if (letter == Alpha.OTHER) return 0
        fun page(start: Int, limit: Int) = get("/Users/$userId/Items", "Recursive" to true, "IncludeItemTypes" to type, "SortBy" to "SortName",
            "SortOrder" to "Ascending", "StartIndex" to start, "Limit" to limit, "Fields" to "SortName", "EnableImages" to false, "EnableUserData" to false)
        val total = page(0, 0).optInt("TotalRecordCount", 0)
        val want = letter.lowercase()
        var lo = 0; var hi = total; var steps = 0
        while (lo < hi) {
            steps++
            val mid = (lo + hi) / 2
            val name = page(mid, 1).arr("Items").objects().firstOrNull()?.let { it.str("SortName") ?: it.str("Name") }?.lowercase() ?: ""
            // As Emby orders: a name starting with a sign („…Baby“, „¡UNO!“) stands before every letter – by code point „…“ is past „z“.
            val before = beforeLetter(name, letter)
            if (before) lo = mid + 1 else hi = mid
        }
        android.util.Log.i("LiDioAZ", "suche $type buchstabe=$letter ergebnis=$lo von $total in $steps schritten")
        lo
    }.getOrNull()

    /** Card 121e96f0: a quick guess where a letter starts – one counting question (Limit 0); off by the few names that begin with a
     *  sign. Corrected on the phone in the loaded page. */
    private fun guess(type: String, letter: String): Int? = if (letter == Alpha.OTHER) 0 else runCatching {
        get("/Users/$userId/Items", "Recursive" to true, "IncludeItemTypes" to type, GUESS_PARAM to letter, "Limit" to 0,
            "EnableImages" to false, "EnableUserData" to false).optInt("TotalRecordCount", -1).takeIf { it >= 0 }
            ?.let { n -> if (GUESS_PARAM == "NameLessThan") n else total(type)?.minus(n) }
    }.getOrNull()
    private fun total(type: String): Int? = runCatching {
        get("/Users/$userId/Items", "Recursive" to true, "IncludeItemTypes" to type, "Limit" to 0, "EnableImages" to false, "EnableUserData" to false)
            .optInt("TotalRecordCount", -1).takeIf { it >= 0 }
    }.getOrNull()
    override fun albumGuess(letter: String): Int? = guess("MusicAlbum", letter)
    override fun trackGuess(letter: String): Int? = guess("Audio", letter)

    override fun albumOffset(letter: String): Int? = firstAtOrAfter("MusicAlbum", letter)
    override fun trackOffset(letter: String): Int? = firstAtOrAfter("Audio", letter)

    /** Card 5902afb5: the playlists without their title count – on Olaf's Emby (95 playlists, 10 000 entries) "ChildCount" took
     *  12.6 s, without it 50 ms. Apple's list shows only cover and name anyway; the count is on the playlist's own page. */
    /** Emby and Jellyfin keep a user's own settings per client (DisplayPreferences) – the list of hidden playlists lives there. */
    private val HIDDEN = "/DisplayPreferences/lidio-ausgeblendet"
    private fun hiddenPrefs(): JSONObject = runCatching { get(HIDDEN, "userId" to userId, "client" to "lidio") }.getOrDefault(JSONObject())
    override fun hiddenPlaylists(): Map<String, String> = hiddenPrefs().optJSONObject("CustomPrefs")?.let { cp ->
        cp.keys().asSequence().filter { it.startsWith("aus:") }.associate { it.removePrefix("aus:") to cp.optString(it) } } ?: emptyMap()
    override fun hidePlaylist(playlistId: String, name: String, hidden: Boolean): Boolean = runCatching {
        val p = hiddenPrefs().put("Id", "lidio-ausgeblendet").put("Client", "lidio")
        val cp = p.optJSONObject("CustomPrefs") ?: JSONObject().also { p.put("CustomPrefs", it) }
        if (hidden) cp.put("aus:$playlistId", name) else cp.remove("aus:$playlistId")
        Http.post("$base$HIDDEN?userId=$userId&client=lidio", p.toString(), headers)
        hiddenPlaylists().containsKey(playlistId) == hidden     // read back: really kept
    }.getOrDefault(false)

    override fun playlists(): List<Playlist> {
        val hidden = runCatching { hiddenPlaylists().keys }.getOrDefault(emptySet())
        return allPlaylists().filter { it.id !in hidden }
    }

    private fun allPlaylists(): List<Playlist> {
        val folder = runCatching { get("/Users/$userId/Views").arr("Items").objects().firstOrNull { it.str("CollectionType") == "playlists" }?.id() }.getOrNull()
        val items = if (folder != null) get("/Users/$userId/Items", "ParentId" to folder, "SortBy" to "SortName", "Fields" to "MediaType,Tags")
            else get("/Users/$userId/Items", "Recursive" to true, "IncludeItemTypes" to "Playlist", "SortBy" to "SortName", "Fields" to "MediaType,Tags")
        return items.arr("Items").objects().filter { it.str("MediaType") != "Video" && (it.str("Type") ?: "Playlist") == "Playlist" }.map(::playlist)
    }

    override fun playlist(id: String): Pair<Playlist, List<Track>> {
        val playlist = playlist(get("/Users/$userId/Items/$id"))
        val tracks = get("/Playlists/$id/Items", "UserId" to userId, "Fields" to FIELDS).arr("Items").objects().map(::track)
        return playlist.copy(trackCount = tracks.size, duration = tracks.sumOf { it.duration }) to tracks
    }

    override fun searchTracks(query: String): List<Track> = items("IncludeItemTypes" to "Audio", "SearchTerm" to query, "Limit" to 50).map(::track)

    override fun artistTitles(artist: String, title: String): List<Track> {
        val ids = get("/Artists", "UserId" to userId, "SearchTerm" to artist, "Limit" to 3, "EnableImages" to false, "EnableUserData" to false)
            .arr("Items").objects().mapNotNull { it.id() }
        return ids.flatMap { id -> runCatching { items("IncludeItemTypes" to "Audio", "ArtistIds" to id, "SearchTerm" to title, "Limit" to 20).map(::track) }
            .getOrDefault(emptyList()) }
    }

    /** Card a6ffa818: Emby's SearchTerm on titles looks at their names only ("Stranglers" found nothing, "Golden" did). So the
     *  titles of the artists (also those only on single titles) and albums the search finds come after the own hits, all at once. */
    override fun addMusicSearch(query: String): List<Track> {
        val artists = Later { runCatching { get("/Artists", "UserId" to userId, "SearchTerm" to query, "Limit" to 3, "EnableImages" to false,
            "EnableUserData" to false).arr("Items").objects().mapNotNull { it.id() } }.getOrDefault(emptyList()) }
        val albums = Later { runCatching { items("IncludeItemTypes" to "MusicAlbum", "Fields" to "SortName", "SearchTerm" to query,
            "Limit" to 3).mapNotNull { it.id() } }.getOrDefault(emptyList()) }
        val titles = items("IncludeItemTypes" to "Audio", "SearchTerm" to query, "Limit" to 50).map(::track)
        val byArtist = artists.get().map { id -> Later { runCatching { items("IncludeItemTypes" to "Audio", "ArtistIds" to id,
            "SortBy" to "PlayCount,SortName", "SortOrder" to "Descending", "Limit" to 50).map(::track) }.getOrDefault(emptyList()) } }
        val byAlbum = albums.get().map { id -> Later { runCatching { items("ParentId" to id, "IncludeItemTypes" to "Audio",
            "SortBy" to "ParentIndexNumber,IndexNumber,SortName").map(::track) }.getOrDefault(emptyList()) } }
        return (titles + byArtist.flatMap { it.get() } + byAlbum.flatMap { it.get() }).distinctBy { it.id }.take(150)
    }

    override fun search(query: String): SearchResult {
        // Michelle 12.11. (Olaf: „viel zu schwerfällig … fühlt sich an als würde die app abstürzen“): the questions went one after
        // the other (50–165 ms each, up to five) – now side by side; together they take as long as the slowest.
        val words = query.trim().split(Regex("\\s+"))
        val pool = java.util.concurrent.Executors.newFixedThreadPool(5)
        try {
            val artists = pool.submit<List<Artist>> { get("/Artists/AlbumArtists", "UserId" to userId, "SearchTerm" to query, "Limit" to 10, "Fields" to "ProviderIds").arr("Items").objects().map(::artist) }
            val albums = pool.submit<List<Album>> { items("IncludeItemTypes" to "MusicAlbum", "Fields" to ALBUM_FIELDS, "SearchTerm" to query, "Limit" to 20).let(::albums) }
            val tracks = pool.submit<List<Track>> { items("IncludeItemTypes" to "Audio", "SearchTerm" to query, "Limit" to 50).map(::track) }
            // Card 2957450e: "Coldplay Yellow" – Emby looks at names only, so the artist's own title may be missing among 50 "Yellow"s;
            // the first word(s) as the artist and the rest as the title ask for it directly (the order comes from SearchRank).
            val split = (1..minOf(2, words.size - 1)).map { k ->
                pool.submit<List<Track>> { runCatching { artistTitles(words.take(k).joinToString(" "), words.drop(k).joinToString(" ")) }.getOrDefault(emptyList()) } }
            fun <T> got(f: java.util.concurrent.Future<T>): T = try { f.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
            return SearchResult(got(artists), got(albums), (split.flatMap { got(it) } + got(tracks)).distinctBy { it.id })
        } finally { pool.shutdownNow() }
    }

    /** The "universal" stream: the original file when the phone plays it, else the server converts (e.g. WMA → MP3). */
    override fun streamUrl(track: Track, maxBitrate: Int): String {
        val params = listOf("UserId" to userId, "DeviceId" to deviceId, keyParam to token,
            "Container" to "mp3,aac,m4a|aac,m4b|aac,mp4|aac,flac,alac,m4a|alac,ogg,oga,opus,webm|opus,wav,mka",
            "TranscodingContainer" to "mp3", "TranscodingProtocol" to "http", "AudioCodec" to "mp3",
            "MaxStreamingBitrate" to (if (maxBitrate > 0) maxBitrate * 1000 else 140_000_000))
        return "$base/Audio/${track.id}/universal?" + params.joinToString("&") { (k, v) -> "$k=${Http.encode(v.toString())}" }
    }

    /** As an MP3 to pass on: an MP3 original as it is (at once), anything else converted by the server (320 kbit/s, with tags). */
    override fun mp3Url(track: Track): String {
        val params = listOf(keyParam to token, "UserId" to userId, "DeviceId" to deviceId) +
            if (track.suffix.equals("mp3", ignoreCase = true)) listOf("Static" to "true") else listOf("AudioCodec" to "mp3", "AudioBitRate" to "320000", "Static" to "false")
        return "$base/Audio/${track.id}/stream.mp3?" + params.joinToString("&") { (k, v) -> "$k=${Http.encode(v)}" }
    }

    /** "id#tag": the picture's tag makes a new address when the picture changes (e.g. a Deezer cover set on the server), so the
     *  phone's cover store loads it again instead of showing the old one forever. */
    override fun coverUrl(coverId: String, size: Int): String {
        val id = coverId.substringBefore('#'); val tag = coverId.substringAfter('#', "")
        return "$base/Items/$id/Images/Primary?maxHeight=$size&maxWidth=$size&quality=90" + (if (tag.isNotEmpty()) "&tag=$tag" else "") +
            "&$keyParam=${Http.encode(token)}"
    }

    override fun track(id: String): Track? = runCatching { track(get("/Users/$userId/Items/$id", "Fields" to FIELDS)) }.getOrNull()

    override fun serverId(): String = runCatching { JSONObject(Http.get("$base/System/Info/Public")).str("Id") ?: "" }.getOrDefault("")

    override fun createPlaylist(name: String, tracks: List<Track>): Playlist {
        val chunks = tracks.map { it.id }.chunked(100)
        val first = chunks.firstOrNull().orEmpty()
        // An empty "Ids=" makes Emby fail ("Unrecognized Guid format") – a new, empty Mixtape leaves it out.
        val query = listOf("Name" to name, "Ids" to first.joinToString(","), "UserId" to userId, "MediaType" to "Audio")
            .filter { it.first != "Ids" || it.second.isNotEmpty() }.joinToString("&") { (k, v) -> "$k=${Http.encode(v)}" }
        val body = JSONObject().put("Name", name).apply { if (first.isNotEmpty()) put("Ids", org.json.JSONArray(first)) }
            .put("UserId", userId).put("MediaType", "Audio").toString()
        val id = JSONObject(Http.post("$base/Playlists?$query", body, headers)).str("Id") ?: throw ServerError(tr("Die Playlist wurde nicht angelegt."))
        chunks.drop(1).forEach { chunk -> Http.post("$base/Playlists/$id/Items?Ids=${chunk.joinToString(",")}&UserId=$userId", "{}", headers) }
        return Playlist(id, name, tracks.size, tracks.sumOf { it.duration })
    }

    /** Emby often has the cover in the titles (embedded) but none on the album – then the first title with one (of all parts). */
    override fun albumCoverFallback(albumId: String, size: Int): String? = runCatching {
        items("AlbumIds" to albumId.replace('+', ','), "IncludeItemTypes" to "Audio", "Limit" to 5, "Fields" to "PrimaryImageAspectRatio")
            .firstOrNull { it.obj("ImageTags")?.has("Primary") == true }?.let { coverUrl(it.id(), size) }
    }.getOrNull()

    /** Jellyfin 10.9+: /Audio/{id}/Lyrics (start in 100-ns ticks). Emby: an .lrc beside the file shows up as a subtitle stream. */
    override fun lyrics(track: Track): String? {
        if (kind == ServerKind.Jellyfin) {
            val reply = runCatching { get("/Audio/${track.id}/Lyrics") }.getOrNull() ?: return null
            val lines = reply.arr("Lyrics").objects().map { LyricLine(if (it.has("Start") && !it.isNull("Start")) it.optLong("Start") / 10_000 else null, it.optString("Text")) }
            return if (lines.isEmpty()) null else Lyrics.toLrc(lines)
        }
        val item = runCatching { get("/Users/$userId/Items/${track.id}", "Fields" to "MediaStreams,MediaSources") }.getOrNull() ?: return null
        val source = item.arr("MediaSources").objects().firstOrNull() ?: return null
        // Card 75f13efd (Michelle: „Burning Love“ had an embedded text – every SRT time 00:00:00 – and the .lrc beside the file with real
        // times; LiDio took the first): all text streams, the external .lrc first, and the first one with real times wins.
        val streams = (source.arr("MediaStreams").objects() + item.arr("MediaStreams").objects())
            .filter { it.optString("Type") == "Subtitle" || it.optString("Type") == "Lyrics" }.distinctBy { it.optInt("Index") }
            .sortedByDescending { (if (it.optBoolean("IsExternal")) 2 else 0) + (if (it.optString("Codec").equals("lrc", true)) 1 else 0) }
        if (streams.isEmpty()) return null
        var plain: String? = null
        for (stream in streams) {
            // Emby hands an .lrc out empty as "Stream.lrc" – as SRT it keeps the times (checked on Olaf's Emby 05.10.2026).
            val stream0 = "$base/Videos/${track.id}/${source.optString("Id")}/Subtitles/${stream.optInt("Index")}/Stream"
            val timed = runCatching { Http.get("$stream0.srt", headers) }.getOrNull()?.let(Lyrics::fromSrt)?.takeIf { it.isNotEmpty() }
            if (timed != null && Lyrics.isTimed(timed)) return Lyrics.toLrc(timed)
            if (plain == null) plain = timed?.joinToString("\n") { it.text }
                ?: runCatching { Http.get("$stream0.txt", headers) }.getOrNull()?.removePrefix("\uFEFF")?.takeIf { it.isNotBlank() }
        }
        return plain
    }

    /** Jellyfin keeps an uploaded text as .lrc beside the file (needs the right to manage lyrics); Emby has no upload. */
    override fun saveLyrics(track: Track, lrc: String): Boolean = kind == ServerKind.Jellyfin &&
        runCatching { Http.text("$base/Audio/${track.id}/Lyrics?fileName=${Http.encode(track.title)}.lrc", lrc, headers) }.isSuccess

    override fun played(track: Track) { runCatching { Http.post("$base/Users/$userId/PlayedItems/${track.id}", "{}", headers) } }

    // ---- Card b9812a3d: podcasts and audio books ----

    /** Emby's and Jellyfin's libraries of type "audiobooks": a name with "Podcast" holds podcasts, the others audio books. */
    override fun spokenLibraries(): List<SpokenLibrary> = views().filter { it.str("CollectionType") == "audiobooks" }.mapNotNull { o ->
        val id = o.str("Id") ?: return@mapNotNull null
        val name = o.str("Name") ?: ""
        SpokenLibrary(id, name, if (name.contains("podcast", ignoreCase = true)) SpokenKind.Podcasts else SpokenKind.Books)
    }

    /** One question for all episodes of the library (Olaf's: 50 and 104), grouped by their folder – a show or a book is a
     *  folder ("Podcasts/<Sendung>/2026-11-21 - Titel.mp3", "Hörbücher/<Autor>/<Buch>/01 - 1. Kapitel.mp3"). A second
     *  question asks the folders' names and pictures. */
    override fun spoken(library: SpokenLibrary): List<Show> {
        val items = get("/Users/$userId/Items", "ParentId" to library.id, "Recursive" to true, "IncludeItemTypes" to "Audio",
            "Fields" to "$FIELDS,ParentId,PremiereDate,SortName", "SortBy" to "SortName", "Limit" to 5000).arr("Items").objects()
        val groups = items.groupBy { it.str("ParentId") ?: it.str("AlbumId") ?: "" }
        // Card 444f277b: the albums' tags („Reihe: Gentle Giants“, „Band: 2“) – one question for the whole library.
        val albums = if (library.kind != SpokenKind.Books) emptyMap() else runCatching {
            get("/Users/$userId/Items", "ParentId" to library.id, "Recursive" to true, "IncludeItemTypes" to "MusicAlbum", "Fields" to "Tags",
                "EnableUserData" to false, "EnableImages" to false, "Limit" to 5000).arr("Items").objects()
                // Michelle 26.11.: Emby keeps them as „TagItems“ ({Name}), Jellyfin as „Tags“ (strings) – both are read.
                .associate { a -> (a.str("Id") ?: "") to ((a.arr("TagItems")?.let { t -> (0 until t.length()).mapNotNull { t.optJSONObject(it)?.optString("Name") } } ?: emptyList()) +
                    (a.arr("Tags")?.let { t -> (0 until t.length()).map { t.optString(it) } } ?: emptyList())) }
        }.getOrDefault(emptyMap())
        val folders = groups.keys.filter { it.isNotEmpty() }.chunked(100).flatMap { ids ->
            runCatching { get("/Users/$userId/Items", "Ids" to ids.joinToString(","), "Fields" to "SortName,Overview,Tags,Path", "EnableUserData" to false).arr("Items").objects() }
                .getOrDefault(emptyList()) }.associateBy { it.str("Id") ?: "" }
        return groups.map { (id, list) ->
            val episodes = list.map { j ->
                val user = j.obj("UserData")
                val track = track(j).let { t -> if (library.kind == SpokenKind.Podcasts) t.copy(title = Spoken.cleanTitle(t.title)) else t }
                Episode(track, user?.optBoolean("Played") == true, (user?.optLong("PlaybackPositionTicks") ?: 0L) / 10_000L,
                    Spoken.date(j.str("PremiereDate"), j.str("Path"), j.str("DateCreated")))
            }
            val folder = folders[id]
            val title = folder?.str("Name") ?: list.firstNotNullOfOrNull { it.str("Album") } ?: tr("Unbekannt")
            val author = (if (library.kind == SpokenKind.Books) Spoken.authorFolder(folder?.str("Path"), library.name) else null)
                ?: episodes.map { it.track.artist }.filter { it.isNotBlank() && it != tr("Unbekannt") }.groupingBy { it }.eachCount()
                .maxByOrNull { it.value }?.key ?: ""
            val cover = if (folder?.obj("ImageTags")?.has("Primary") == true) id else episodes.firstNotNullOfOrNull { it.track.coverId }
            // Card 5b566a07: the folder's own tags (set in LiDio by hand, „Reihe bearbeiten“) come before the album's.
            val folderTags = (folder?.arr("TagItems")?.let { t -> (0 until t.length()).mapNotNull { t.optJSONObject(it)?.optString("Name") } } ?: emptyList()) +
                (folder?.arr("Tags")?.let { t -> (0 until t.length()).map { t.optString(it) } } ?: emptyList())
            val albumTags = episodes.firstNotNullOfOrNull { e -> e.track.albumId?.let { albums[it] } }.orEmpty()
            val tags = if (folderTags.any { it.startsWith("Reihe: ") }) folderTags else albumTags
            Show(id, title, author, cover, Spoken.order(library.kind, episodes),
                series = tags.firstOrNull { it.startsWith("Reihe: ") }?.removePrefix("Reihe: ")?.trim()?.ifEmpty { null },
                volume = tags.firstOrNull { it.startsWith("Band: ") }?.removePrefix("Band: ")?.trim()?.toIntOrNull(),
                wanted = folder?.obj("UserData")?.optBoolean("IsFavorite") == true,
                about = plainText(folder?.str("Overview")),
                // Emby keeps no genres on a plain folder – the LiDio-Lader sets them as its tags „Genre: …“ (Emby TagItems, Jellyfin Tags).
                genres = Spoken.genreTags(folderTags))
        }.let { shows -> if (library.kind == SpokenKind.Podcasts) shows.sortedByDescending { it.newest } else Spoken.bookOrder(shows) }
    }

    override fun setPlayed(track: Track, played: Boolean): Boolean = runCatching {
        Http.send(if (played) "POST" else "DELETE", "$base/Users/$userId/PlayedItems/${track.id}", if (played) "" else null, "application/json", headers)
    }.isSuccess

    /** Like any Emby player: "playing" and "stopped" at this place – the server keeps it as the place to go on from (and past
     *  90 % counts it as heard). */
    override fun savePosition(track: Track, positionMs: Long): Boolean {
        val body = JSONObject().put("ItemId", track.id).put("PositionTicks", positionMs * 10_000L).put("CanSeek", true)
            .put("PlayMethod", "DirectStream").put("PlaySessionId", "lidio-spoken-${track.id}").toString()
        runCatching { Http.post("$base/Sessions/Playing", body, headers) }
        return runCatching { Http.post("$base/Sessions/Playing/Stopped", body, headers) }.isSuccess
    }

    /** Michelle 26.11. („Reckoning“ found only music): titles of the spoken-word libraries by name, each as its book or show
     *  (the folder it lies in) – one question per library. */
    override fun searchSpoken(query: String): List<SpokenHit> {
        val hits = spokenLibraries().flatMap { lib ->
            runCatching { get("/Users/$userId/Items", "ParentId" to lib.id, "Recursive" to true, "IncludeItemTypes" to "Audio", "SearchTerm" to query,
                "Fields" to "$FIELDS,ParentId", "Limit" to 30).arr("Items").objects() }.getOrDefault(emptyList()).mapNotNull { j ->
                val folder = j.str("ParentId") ?: return@mapNotNull null
                val t = track(j)
                SpokenHit(folder, Spoken.cleanTitle(t.album.ifBlank { t.title }), t.artist, t.coverId, lib.kind)
            }
        }.distinctBy { it.id }.take(12)
        // Michelle 26.11. („Frankenstein“ showed „13 Frankenstein“): the book or show by its folder's name, as on its page – one question.
        val names = if (hits.isEmpty()) emptyMap() else runCatching {
            get("/Users/$userId/Items", "Ids" to hits.joinToString(",") { it.id }, "Fields" to "SortName", "EnableUserData" to false).arr("Items").objects()
                .associate { (it.str("Id") ?: "") to Pair(it.str("Name"), it.obj("ImageTags")?.has("Primary") == true) }
        }.getOrDefault(emptyMap())
        return hits.map { h -> names[h.id]?.let { (name, picture) -> h.copy(title = name ?: h.title, coverId = if (picture) h.id else h.coverId) } ?: h }
    }

    /** Card 02e36a5c: Emby/Jellyfin read the chapters of an m4b; „StartPositionTicks“ are 100 ns. */
    override fun chapters(track: Track): List<TrackChapter> = get("/Users/$userId/Items/${track.id}", "Fields" to "Chapters")
        .arr("Chapters").objects().map { TrackChapter(it.str("Name") ?: "", it.optLong("StartPositionTicks") / 10_000L) }

    /** Card fa7c0a73: Emby and Jellyfin keep a small record per user and app („DisplayPreferences“) – there the bookmarks live, the
     *  same for the phone and Ubuntu, nothing else on the server needed. */
    private fun bookmarkPath() = "$base/DisplayPreferences/lidio-lesezeichen?userId=$userId&client=lidio"
    override fun bookmarks(): Map<String, String>? = runCatching {
        val prefs = JSONObject(Http.get(bookmarkPath(), headers)).optJSONObject("CustomPrefs") ?: JSONObject()
        prefs.keys().asSequence().associateWith { prefs.optString(it) }
    }.getOrNull()
    override fun saveBookmarks(all: Map<String, String>): Boolean = runCatching {
        val body = JSONObject().put("Id", "lidio-lesezeichen").put("Client", "lidio").put("SortOrder", "Ascending")
            .put("CustomPrefs", JSONObject().apply { all.forEach { (k, v) -> put(k, v) } })
        Http.post(bookmarkPath(), body.toString(), headers)
    }.isSuccess

    private fun artist(j: JSONObject) = Artist(j.id(), j.str("Name") ?: tr("Unbekannt"), (j.int("ChildCount") ?: 0),
        if (j.obj("ImageTags")?.has("Primary") == true && !mistaken(j)) j.id() else null)

    private fun album(j: JSONObject): Album {
        val artist = j.arr("AlbumArtists").objects().firstOrNull()
        return Album(j.id(), j.str("Name") ?: tr("Unbekanntes Album"), j.str("AlbumArtist") ?: artist?.str("Name") ?: tr("Unbekannt"),
            artist?.str("Id"), j.int("ProductionYear"), if (j.obj("ImageTags")?.has("Primary") == true) j.id() else null,
            (j.int("ChildCount") ?: 0), ticks(j), j.arr("Genres")?.optString(0)?.takeIf { it.isNotEmpty() },
            (j.str("AlbumArtist") ?: "").equals("Various Artists", true) || (j.str("AlbumArtist") ?: "").equals("Verschiedene Interpreten", true),
            j.str("SortName"))
    }

    private fun track(j: JSONObject): Track {
        val artists = j.arr("Artists")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val cover = when {
            j.obj("ImageTags")?.has("Primary") == true -> j.id()
            j.str("AlbumPrimaryImageTag") != null -> j.str("AlbumId")
            else -> null
        }
        val source = j.arr("MediaSources").objects().firstOrNull()
        return Track(j.id(), j.str("Name") ?: tr("Unbekannt"), artists.joinToString(", ").ifEmpty { j.str("AlbumArtist") ?: tr("Unbekannt") },
            j.str("Album") ?: "", j.str("AlbumId"), ticks(j), j.int("IndexNumber"), j.int("ParentIndexNumber"), j.int("ProductionYear"),
            cover, j.str("Path"), source?.long("Size") ?: 0, j.str("Container"),
            favorite = j.obj("UserData")?.optBoolean("IsFavorite"), sortName = j.str("SortName"))
    }

    override fun setFavorite(track: Track, on: Boolean): Boolean = runCatching {
        Http.send(if (on) "POST" else "DELETE", "$base/Users/$userId/FavoriteItems/${track.id}", if (on) "" else null, "application/json", headers)
    }.isSuccess

    override fun setFavoriteItem(kind: ItemKind, id: String, on: Boolean): Boolean = runCatching {
        Http.send(if (on) "POST" else "DELETE", "$base/Users/$userId/FavoriteItems/$id", if (on) "" else null, "application/json", headers)
    }.isSuccess

    override fun favoriteAlbums(order: AlbumOrder): List<Album> {
        val (sort, direction) = when (order) {
            AlbumOrder.Alphabetical -> "SortName" to "Ascending"
            AlbumOrder.Artist -> "AlbumArtist,SortName" to "Ascending"
            AlbumOrder.Year -> "ProductionYear,SortName" to "Descending"
            else -> "DateCreated" to "Descending"
        }
        return items("IncludeItemTypes" to "MusicAlbum", "Filters" to "IsFavorite", "Fields" to ALBUM_FIELDS, "SortBy" to sort, "SortOrder" to direction)
            .let(::albums)
    }

    /** Albums and playlists from the items, album artists from their own list (Emby keeps artists apart). */
    override fun favoriteItems(): Set<String>? = runCatching {
        val items = items("IncludeItemTypes" to "MusicAlbum,Playlist", "Filters" to "IsFavorite", "Fields" to "", "EnableImages" to false).map { it.id() }
        val artists = get("/Artists/AlbumArtists", "UserId" to userId, "Recursive" to true, "Filters" to "IsFavorite", "EnableImages" to false,
            "EnableUserData" to false).arr("Items").objects().map { it.id() }
        (items + artists).toSet()
    }.getOrNull()

    override fun favorites(): List<Track> =
        items("IncludeItemTypes" to "Audio", "Filters" to "IsFavorite", "SortBy" to "DatePlayed,SortName", "SortOrder" to "Descending").map(::track)

    /** Emby's and Jellyfin's "Instant Mix": similar titles from the own library. */
    override fun similar(track: Track, count: Int): List<Track> {
        val mix = get("/Items/${track.id}/InstantMix", "UserId" to userId, "Limit" to count, "Fields" to FIELDS).arr("Items").objects().map(::track)
            .filter { it.id != track.id }
        // Card b9812a3d: the mix may reach into podcasts and audio books – only what lies in the music library goes on.
        val lib = musicLibrary() ?: return mix
        if (mix.isEmpty()) return mix
        val inMusic = runCatching { get("/Users/$userId/Items", "Ids" to mix.joinToString(",") { it.id }, "ParentId" to lib, "Recursive" to true,
            "Fields" to "", "EnableImages" to false, "EnableUserData" to false).arr("Items").objects().mapNotNull { it.str("Id") }.toSet() }.getOrNull() ?: return mix
        return mix.filter { it.id in inMusic }
    }

    private fun playlist(j: JSONObject) = Playlist(j.id(), j.str("Name") ?: "Playlist", (j.int("ChildCount") ?: 0), ticks(j),
        j.obj("ImageTags")?.str("Primary")?.let { tag -> "${j.id()}#$tag" }, MissingNote.read(j.str("Overview")),
        MissingNote.origin(j.str("Overview")),
        mixtape = MIXTAPE in tagsOf(j), ownCover = OWN_COVER in tagsOf(j),
        kassette = tagsOf(j).firstOrNull { it.startsWith(Kassette.PREFIX) })

    override fun discover(count: Int): List<Track> =
        items("IncludeItemTypes" to "Audio", "Filters" to "IsUnplayed", "SortBy" to "Random", "Limit" to count).map(::track)

    /** Emby lists the genres most used first – the first 24. */
    override fun genres(): List<Genre> =
        get("/MusicGenres", "UserId" to userId, "Recursive" to true, "Limit" to 24).arr("Items").objects().map { Genre(it.id(), it.str("Name") ?: "") }

    override fun genreAlbums(genre: Genre): List<Album> =
        items("IncludeItemTypes" to "MusicAlbum", "Fields" to ALBUM_FIELDS, "GenreIds" to genre.id, "SortBy" to "DateCreated", "SortOrder" to "Descending", "Limit" to 200).let(::albums)

    override fun addToPlaylist(playlistId: String, tracks: List<Track>): Boolean = runCatching {
        tracks.map { it.id }.chunked(100).forEach { Http.post("$base/Playlists/$playlistId/Items?Ids=${it.joinToString(",")}&UserId=$userId", "{}", headers) }
    }.isSuccess

    /** Emby and Jellyfin move by the entry id ("PlaylistItemId") – the same title twice moves only the one touched. */
    override fun movePlaylistItem(playlistId: String, from: Int, to: Int, trackId: String): Boolean = runCatching {
        val entry = get("/Playlists/$playlistId/Items", "UserId" to userId).arr("Items").objects().getOrNull(from)
            ?.takeIf { it.id() == trackId }?.str("PlaylistItemId") ?: return false
        Http.post("$base/Playlists/$playlistId/Items/${Http.encode(entry)}/Move/$to", "{}", headers)
    }.isSuccess

    /** Card d1799111: Emby and Jellyfin remove by the entry id – of the same title twice only the one touched goes. */
    override fun removeFromPlaylist(playlistId: String, index: Int, trackId: String): Boolean = runCatching {
        val entry = get("/Playlists/$playlistId/Items", "UserId" to userId).arr("Items").objects().getOrNull(index)
            ?.takeIf { it.id() == trackId }?.str("PlaylistItemId") ?: return false
        Http.send("DELETE", "$base/Playlists/$playlistId/Items?EntryIds=${Http.encode(entry)}", null, "application/json", headers)
    }.isSuccess

    /** Olaf 12.11.: the name through the API (Emby writes its playlist files itself – never touch those, lesson of 05.10.). */
    /** Card 5b566a07 (Olaf 26.11.: „odyssee als reihe eintragen“ – in the app, not by hand on the Pi): the book's folder gets the
     *  tags „Reihe: …“ and „Band: n“ (the same the albums carry), the other tags stay; locked, so no refresh takes them away.
     *  One item by its id – never a library scan. Only an administrator may change an item (Emby/Jellyfin answer 401/403). */
    override fun setSeries(bookId: String, name: String?, volume: Int?): Saved = try {
        val item = get("/Users/$userId/Items/$bookId")
        fun mine(t: String) = t.startsWith("Reihe: ") || t.startsWith("Band: ")
        val add = listOfNotNull(name?.trim()?.ifEmpty { null }?.let { "Reihe: $it" }, volume?.takeIf { name != null && it > 0 }?.let { "Band: $it" })
        val tagItems = item.optJSONArray("TagItems")
        if (tagItems != null || item.optJSONArray("Tags") == null) {
            val keep = (0 until (tagItems?.length() ?: 0)).mapNotNull { tagItems?.optJSONObject(it) }.filter { !mine(it.optString("Name")) }
            item.put("TagItems", org.json.JSONArray(keep + add.map { JSONObject().put("Name", it) }))
        }
        item.optJSONArray("Tags")?.let { t -> item.put("Tags", org.json.JSONArray((0 until t.length()).map { t.optString(it) }.filter { !mine(it) } + add)) }
        val locked = item.optJSONArray("LockedFields") ?: org.json.JSONArray().also { item.put("LockedFields", it) }
        if ((0 until locked.length()).none { locked.optString(it) == "Tags" }) locked.put("Tags")
        Http.post("$base/Items/$bookId", item.toString(), headers)
        Saved.Ok
    } catch (e: ServerError) {
        if (e.status == 401 || e.status == 403) Saved.NotAllowed else Saved.Failed
    } catch (e: Exception) { Saved.Failed }

    override fun renamePlaylist(playlistId: String, name: String): Boolean = runCatching {
        val item = get("/Users/$userId/Items/$playlistId")
        item.put("Name", name).put("SortName", name)
        Http.post("$base/Items/$playlistId", item.toString(), headers)
    }.isSuccess

    /** Card 6088ff17: a playlist is an item – DELETE /Items/{id} (Jellyfin, Emby 4.8+); older Emby only knows POST …/Delete. */
    override fun deletePlaylist(playlistId: String): Boolean =
        runCatching { Http.send("DELETE", "$base/Items/$playlistId", null, "application/json", headers) }.isSuccess ||
            runCatching { Http.post("$base/Items/$playlistId/Delete", "{}", headers) }.isSuccess

    /** Emby 4.9: per-item access (None/Read/Write/Manage…); Jellyfin 10.9: the playlist's Shares + OpenAccess. */
    override fun sharing(playlistId: String): Sharing? = runCatching {
        if (kind == ServerKind.Emby) {
            // Card 7efa5c90 (Olaf 11.11.: "an Erika freigeben … nicht möglich"): Emby answers 403 when another account made the
            // playlist – even to an administrator. That is "not yours", not "the server cannot share".
            val all = try { get("/Users/ItemAccess", "ItemId" to playlistId).arr("Items").objects() }
                catch (e: ServerError) { if (e.status == 403) return@runCatching Sharing(emptyList(), false, true, canManage = false, foreign = true) else throw e }
            val me = all.firstOrNull { it.id() == userId }?.optString("UserItemShareLevel") ?: "None"
            val users = all.filter { it.id() != userId }.map { u ->
                ShareUser(u.id(), u.str("Name") ?: "?", when (u.optString("UserItemShareLevel")) { "Read" -> "read"; "None", "" -> "none"; else -> "write" })
            }
            Sharing(users, everyone = users.isNotEmpty() && users.all { it.level != "none" }, perUser = true, canManage = me.startsWith("Manage"))
        } else {
            val p = get("/Playlists/$playlistId")
            val shares = p.arr("Shares").objects().associate { it.str("UserId").orEmpty() to (if (it.optBoolean("CanEdit")) "write" else "read") }
            val people = runCatching { JSONObject("{\"Items\":" + Http.get("$base/Users", headers) + "}").arr("Items").objects() }.getOrNull()
                ?: JSONObject("{\"Items\":" + Http.get("$base/Users/Public", headers) + "}").arr("Items").objects()
            Sharing(people.filter { it.id() != userId }.map { ShareUser(it.id(), it.str("Name") ?: "?", shares[it.id()] ?: "none") },
                everyone = p.optBoolean("OpenAccess"), perUser = true)
        }
    }.getOrNull()

    override fun share(playlistId: String, users: Map<String, String>, everyone: Boolean): Boolean = runCatching {
        if (kind == ServerKind.Emby) {
            // "Everyone": every other user may listen (those who may change it keep that).
            val wanted = if (everyone) users.mapValues { (_, l) -> if (l == "none") "read" else l } else users
            wanted.entries.groupBy { it.value }.forEach { (level, list) ->
                val body = JSONObject().put("ItemIds", org.json.JSONArray(listOf(playlistId))).put("UserIds", org.json.JSONArray(list.map { it.key }))
                    .put("ItemAccess", when (level) { "read" -> "Read"; "write" -> "Write"; else -> "None" })
                Http.post("$base/Items/Access", body.toString(), headers)
            }
        } else {
            val body = JSONObject().put("OpenAccess", everyone).put("Users", org.json.JSONArray(users.filter { it.value != "none" }.map { (id, l) ->
                JSONObject().put("UserId", id).put("CanEdit", l == "write") }))
            Http.post("$base/Playlists/$playlistId", body.toString(), headers)
        }
    }.isSuccess

    /** Emby and Jellyfin take the picture base64-encoded. */
    override fun setPlaylistCover(playlistId: String, jpeg: ByteArray, own: Boolean): Boolean = runCatching {
        val marked = OWN_COVER in tagsOf(get("/Users/$userId/Items/$playlistId"))
        if (!own && marked) return@runCatching false
        Http.send("POST", "$base/Items/$playlistId/Images/Primary", android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP), "image/jpeg", headers)
        if (own && !marked) addTag(playlistId, OWN_COVER)
        true
    }.getOrDefault(false)

    /** Any item's picture (album, artist, playlist): marked as LiDio's own, so the automatic covers leave it alone. Emby lets only
     *  accounts that may manage the library set pictures – that is said plainly (Michelle 12.11.: erikamusik is no admin). */
    override fun setCover(itemId: String, jpeg: ByteArray): String? = try {
        Http.send("POST", "$base/Items/$itemId/Images/Primary", android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP), "image/jpeg", headers)
        runCatching { if (OWN_COVER !in tagsOf(get("/Users/$userId/Items/$itemId"))) addTag(itemId, OWN_COVER) }
        null
    } catch (e: ServerError) {
        if (e.status == 401 || e.status == 403) tr("Dein Konto darf auf dem Server keine Bilder setzen – das kann nur ein Konto mit Verwaltungsrechten.")
        else e.message ?: tr("Das Cover ließ sich nicht setzen.")
    }

    private val OWN_COVER = "LiDio: eigenes Cover"
    private val MIXTAPE = "LiDio: Mixtape"

    override fun setKassette(playlistId: String, tag: String?): Boolean = runCatching {
        val item = get("/Users/$userId/Items/$playlistId")
        if (kind == ServerKind.Emby) {
            val alt = item.optJSONArray("TagItems")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
            item.put("TagItems", org.json.JSONArray(alt.filter { !it.optString("Name").startsWith(Kassette.PREFIX) } +
                listOfNotNull(tag?.let { JSONObject().put("Name", it) })))
        } else {
            val alt = item.optJSONArray("Tags")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            item.put("Tags", org.json.JSONArray(alt.filter { !it.startsWith(Kassette.PREFIX) } + listOfNotNull(tag)))
        }
        Http.send("POST", "$base/Items/$playlistId", item.toString(), "application/json", headers)
        true
    }.getOrDefault(false)

    override fun markMixtape(playlistId: String, on: Boolean): Boolean = runCatching { if (on) addTag(playlistId, MIXTAPE) else removeTag(playlistId, MIXTAPE); true }.getOrDefault(false)

    /** Tags: Emby keeps them as "TagItems" ({Name}), Jellyfin as "Tags" (strings). */
    private fun tagsOf(j: JSONObject): Set<String> =
        ((j.optJSONArray("TagItems")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("Name") } } ?: emptyList()) +
            (j.optJSONArray("Tags")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList())).toSet()

    private fun removeTag(itemId: String, tag: String) {
        val item = get("/Users/$userId/Items/$itemId")
        if (tag !in tagsOf(item)) return
        item.optJSONArray("TagItems")?.let { a -> item.put("TagItems", org.json.JSONArray((0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("Name") != tag })) }
        item.optJSONArray("Tags")?.let { a -> item.put("Tags", org.json.JSONArray((0 until a.length()).map { a.optString(it) }.filter { it != tag })) }
        Http.send("POST", "$base/Items/$itemId", item.toString(), "application/json", headers)
    }

    private fun addTag(itemId: String, tag: String) {
        val item = get("/Users/$userId/Items/$itemId")
        if (tag in tagsOf(item)) return
        if (kind == ServerKind.Emby) item.put("TagItems", (item.optJSONArray("TagItems") ?: org.json.JSONArray()).put(JSONObject().put("Name", tag)))
        else item.put("Tags", (item.optJSONArray("Tags") ?: org.json.JSONArray()).put(tag))
        Http.send("POST", "$base/Items/$itemId", item.toString(), "application/json", headers)
    }

    override fun noteMissing(playlistId: String, missing: List<String>): Boolean = runCatching {
        val item = get("/Users/$userId/Items/$playlistId")
        item.put("Overview", MissingNote.write(item.str("Overview"), missing))
        val locked = item.optJSONArray("LockedFields") ?: org.json.JSONArray()
        if ((0 until locked.length()).none { locked.optString(it) == "Overview" }) locked.put("Overview")
        item.put("LockedFields", locked)
        Http.post("$base/Items/$playlistId", item.toString(), headers)
    }.isSuccess

    private fun ticks(j: JSONObject) = (j.long("RunTimeTicks") / 10_000_000L).toInt()

    companion object {
        /** Album lists need no title counts, paths or media data – with them Emby took 6.7 s for 826 albums, without 0.2 s (05.10.2026). */
        /** Which counting question guesses best – set after Michelle's measurement on Olaf's Emby (11.11.). */
        const val GUESS_PARAM = "NameLessThan"
        /** Card b9812a3d: the music library per server and user ("" = not narrowed). */
        val LIBRARIES = java.util.concurrent.ConcurrentHashMap<String, String>()
        private val MISSED = java.util.concurrent.ConcurrentHashMap<String, Long>()
        /** These already name what is asked for – no library on top. */
        val NARROWED = setOf("ParentId", "Ids", "AlbumIds", "ArtistIds", "AlbumArtistIds")
        const val ALBUM_FIELDS = "ProductionYear,Genres,AlbumArtist,AlbumArtists,DateCreated,SortName"
        private val DISC_FOLDER = Regex("(?i)(cd|disc|disk|teil|part)[ ._-]*\\d+")
        const val FIELDS = "ChildCount,Genres,ProductionYear,Path,MediaSources,DateCreated,AlbumArtist,AlbumArtists,Artists"
        /** MusicBrainz's and Discogs' "Various Artists". */
        private const val VARIOUS_MBID = "89ad4ac3-39f7-470e-963a-56509c546377"
        private const val VARIOUS_DISCOGS = "194"
        private val VARIOUS_NAMES = setOf("various artists", "various", "va", "verschiedene interpreten", "varios artistas", "diverse interpreten", "artistes divers")

        /** Carries the ids of "Various Artists" (MusicBrainz, Discogs) – the real one or one Emby mistook for it. */
        fun variousIds(j: JSONObject): Boolean = j.obj("ProviderIds")?.let {
            it.optString("MusicBrainzArtist") == VARIOUS_MBID || it.optString("DiscogsArtist") == VARIOUS_DISCOGS } == true

        /** "Various Artists" itself, under one of its names. */
        fun various(j: JSONObject): Boolean = (j.str("Name") ?: "").trim().lowercase() in VARIOUS_NAMES

        /** Card e05d2e1f: Emby took ten of Olaf's artists (Janet Jackson, Billie Eilish, Calexico …) for "Various Artists" and gave
         *  them its picture, a "VA – Compilations" word cloud, and its text. LiDio shows neither; the placeholder or a namesake's picture. */
        fun mistaken(j: JSONObject): Boolean = variousIds(j) && !various(j)

        /** Replaced by the app with this installation's own id (Accounts/App); servers list the device under it. */
        var DEVICE = "lidio-test"

        fun root(kind: ServerKind, address: String): String {
            val clean = address.trim().trimEnd('/').let { if (it.startsWith("http")) it else "http://$it" }
            return if (kind == ServerKind.Emby && !clean.endsWith("/emby", true)) "$clean/emby" else clean
        }

        fun auth(kind: ServerKind, device: String, token: String?): Map<String, String> {
            val header = "MediaBrowser Client=\"LiDio\", Device=\"Android\", DeviceId=\"$device\", Version=\"0.1\"" +
                (token?.let { ", Token=\"$it\"" } ?: "")
            return if (kind == ServerKind.Emby) mapOf("X-Emby-Authorization" to header) + (token?.let { mapOf("X-Emby-Token" to it) } ?: emptyMap())
            else mapOf("Authorization" to header)
        }

        /** Signs in with name and password; returns the user's id and the access token (the password is not kept). */
        fun login(kind: ServerKind, address: String, user: String, password: String, device: String = DEVICE): Pair<String, String> {
            val body = JSONObject().put("Username", user).put("Pw", password).toString()
            val reply = JSONObject(Http.post("${root(kind, address)}/Users/AuthenticateByName", body, auth(kind, device, null)))
            val token = reply.str("AccessToken") ?: throw ServerError(tr("Anmeldung abgelehnt."))
            return (reply.obj("User")?.id() ?: throw ServerError(tr("Anmeldung abgelehnt."))) to token
        }
    }
}
