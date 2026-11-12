package io.github.veritasx1.lidio

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Card 2: the three servers' APIs against canned answers – login, headers, paths and reading the replies. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerApiTest {
    private val answers = mutableMapOf<String, String>()
    private lateinit var http: TinyHttp
    private val seen get() = http.seen
    private val base get() = "http://127.0.0.1:${http.port}"

    @Before
    fun start() { http = TinyHttp { path -> answers.entries.firstOrNull { path.endsWith(it.key) }?.value } }

    @After
    fun stop() = http.close()

    @Test
    fun navidromeWithToken() {
        answers["/rest/ping"] = """{"subsonic-response":{"status":"ok","version":"1.16.1","type":"navidrome","serverVersion":"0.64.2"}}"""
        answers["/rest/getAlbum"] = """{"subsonic-response":{"status":"ok","album":{"id":"al1","name":"Sinus & Söhne","artist":"Die Testtöne","artistId":"ar1",
            "year":2021,"coverArt":"al-1","songCount":2,"duration":27,"song":[
            {"id":"s1","title":"Erster Ton","artist":"Die Testtöne","album":"Sinus & Söhne","albumId":"al1","duration":13,"track":1,"coverArt":"al-1"},
            {"id":"s2","title":"Kammerton A","artist":"Die Testtöne","album":"Sinus & Söhne","albumId":"al1","duration":14,"track":2}]}}}"""
        val server = SubsonicServer(base, "test", "geheim", salt = "abc")
        assertEquals("Navidrome 0.64.2", server.check())
        val (album, tracks) = server.album("al1")
        assertEquals("Sinus & Söhne", album.title); assertEquals(2021, album.year)
        assertEquals(listOf("Erster Ton", "Kammerton A"), tracks.map { it.title })
        val url = seen.first().first
        assertTrue(url.contains("t=" + SubsonicServer.md5("geheimabc")) && url.contains("s=abc"))
        assertFalse("Passwort im Klartext", seen.any { it.first.contains("geheim") })
    }

    @Test
    fun navidromeWrongPassword() {
        answers["/rest/ping"] = """{"subsonic-response":{"status":"failed","error":{"code":40,"message":"Wrong username or password"}}}"""
        val error = runCatching { SubsonicServer(base, "test", "falsch").check() }.exceptionOrNull()
        assertEquals("Anmeldung abgelehnt – Benutzername oder Passwort stimmen nicht.", error?.message)
    }

    @Test
    fun embyLoginAndAlbum() {
        answers["/emby/Users/AuthenticateByName"] = """{"User":{"Id":"u1","Name":"otto"},"AccessToken":"tok-1"}"""
        answers["/emby/Users/u1/Items/al1"] = """{"Id":"al1","Name":"Rundgang","AlbumArtist":"Kreis Quartett","AlbumArtists":[{"Name":"Kreis Quartett","Id":"ar2"}],
            "ProductionYear":2019,"ImageTags":{"Primary":"x"},"ChildCount":2,"Genres":["Testmusik"]}"""
        answers["/emby/Users/u1/Items"] = """{"Items":[
            {"Id":"t1","Name":"Kreis","Artists":["Kreis Quartett"],"Album":"Rundgang","AlbumId":"al1","AlbumPrimaryImageTag":"x","RunTimeTicks":120000000,"IndexNumber":1},
            {"Id":"t2","Name":"Spirale","Artists":["Kreis Quartett"],"Album":"Rundgang","AlbumId":"al1","RunTimeTicks":130000000,"IndexNumber":2}],"TotalRecordCount":2}"""
        val (userId, token) = MediaBrowserServer.login(ServerKind.Emby, base, "otto", "pw", "geraet-1")
        assertEquals("u1" to "tok-1", userId to token)
        val login = seen.first()
        assertTrue(login.first.startsWith("/emby/Users/AuthenticateByName"))
        assertTrue(login.second.entries.any { it.key.equals("X-Emby-Authorization", true) && it.value.contains("DeviceId=\"geraet-1\"") })

        val server = MediaBrowserServer(ServerKind.Emby, base, userId, token, "geraet-1")
        val (album, tracks) = server.album("al1")
        assertEquals("Rundgang", album.title); assertEquals("Kreis Quartett", album.artist); assertEquals("ar2", album.artistId)
        assertEquals(listOf(12, 13), tracks.map { it.duration })
        assertEquals("al1", tracks[0].coverId)   // the album's picture for a track without its own
        assertTrue(seen.last().second.entries.any { it.key.equals("X-Emby-Token", true) && it.value == "tok-1" })
        assertTrue(server.streamUrl(tracks[0]).contains("/emby/Audio/t1/universal?") && server.streamUrl(tracks[0]).contains("api_key=tok-1"))
        assertTrue(server.streamUrl(tracks[0], 192).contains("MaxStreamingBitrate=192000"))
    }

    @Test
    fun jellyfinCamelCaseAndApiKey() {
        answers["/Users/u9/Items"] = """{"items":[{"id":"t1","name":"Welle","artists":["Kreis Quartett"],"album":"Rundgang","albumId":"al1",
            "imageTags":{"Primary":"y"},"runTimeTicks":150000000,"indexNumber":4}],"totalRecordCount":1}"""
        val server = MediaBrowserServer(ServerKind.Jellyfin, base, "u9", "tok-9", "geraet-9")
        val tracks = server.tracks()
        assertEquals("Welle", tracks.single().title); assertEquals(15, tracks.single().duration); assertEquals("t1", tracks.single().coverId)
        assertTrue(seen.last().first.startsWith("/Users/u9/Items"))
        assertTrue(seen.last().second.entries.any { it.key.equals("Authorization", true) && it.value.contains("Token=\"tok-9\"") })
        assertTrue(server.streamUrl(tracks[0]).contains("ApiKey=tok-9")); assertFalse(server.streamUrl(tracks[0]).contains("api_key"))
        assertTrue(server.coverUrl("t1", 300).contains("ApiKey=tok-9"))
    }

    @Test
    fun unreachableServerSaysSo() {
        val error = runCatching { SubsonicServer("http://127.0.0.1:1", "a", "b").check() }.exceptionOrNull()
        assertEquals("Keine Verbindung zum Server.", error?.message)
    }

    @Test
    fun playlistsAreCreatedInChunks() {
        answers["/rest/createPlaylist"] = """{"subsonic-response":{"status":"ok","playlist":{"id":"pl1","name":"Import"}}}"""
        answers["/rest/updatePlaylist"] = """{"subsonic-response":{"status":"ok"}}"""
        val tracks = (1..150).map { Track("s$it", "T$it", "A", "") }
        val made = SubsonicServer(base, "test", "pw").createPlaylist("Import", tracks)
        assertEquals("pl1", made.id); assertEquals(150, made.trackCount)
        assertEquals(100, Regex("songId=").findAll(seen[0].first).count())
        assertEquals(50, Regex("songIdToAdd=").findAll(seen[1].first).count())

        answers["/emby/Playlists"] = """{"Id":"epl"}"""
        answers["/emby/Playlists/epl/Items"] = ""
        val emby = MediaBrowserServer(ServerKind.Emby, base, "u1", "tok").createPlaylist("Import", tracks)
        assertEquals("epl", emby.id)
        assertTrue(seen.any { it.first.startsWith("/emby/Playlists?Name=Import") && it.first.contains("MediaType=Audio") })
        assertTrue(seen.any { it.first.startsWith("/emby/Playlists/epl/Items?Ids=s101,") })
    }

    /** Card 29f2d48d: moving a title – Emby by its entry id (the second "s2" is the one touched), Navidrome sets the list anew. */
    @Test
    fun playlistTitlesMove() {
        answers["/emby/Playlists/epl/Items"] = """{"Items":[{"Id":"s1","PlaylistItemId":"e1"},{"Id":"s2","PlaylistItemId":"e2"},{"Id":"s3","PlaylistItemId":"e3"},
            {"Id":"s2","PlaylistItemId":"e4"},{"Id":"s5","PlaylistItemId":"e5"}]}"""
        answers["/emby/Playlists/epl/Items/e4/Move/0"] = ""
        val emby = MediaBrowserServer(ServerKind.Emby, base, "u1", "tok")
        assertTrue(emby.movePlaylistItem("epl", 3, 0, "s2"))
        assertTrue(seen.any { it.first.startsWith("/emby/Playlists/epl/Items/e4/Move/0") })
        // Changed meanwhile (another title at that place): nothing is moved.
        val before = seen.size
        assertFalse(emby.movePlaylistItem("epl", 3, 0, "s5"))
        assertFalse(seen.drop(before).any { "/Move/" in it.first })

        answers["/rest/getPlaylist"] = """{"subsonic-response":{"status":"ok","playlist":{"id":"pl1","name":"Kassette","entry":[
            {"id":"s1","title":"Eins"},{"id":"s2","title":"Zwei"},{"id":"s3","title":"Drei"},{"id":"s4","title":"Vier"},{"id":"s5","title":"Fünf"}]}}}"""
        answers["/rest/createPlaylist"] = """{"subsonic-response":{"status":"ok"}}"""
        assertTrue(SubsonicServer(base, "test", "pw").movePlaylistItem("pl1", 4, 0, "s5"))
        val set = seen.last { it.first.startsWith("/rest/createPlaylist") }.first
        assertTrue(set.contains("playlistId=pl1"))
        assertEquals(listOf("s5", "s1", "s2", "s3", "s4"), Regex("songId=([^&]+)").findAll(set).map { it.groupValues[1] }.toList())
    }

    /** Card d1799111: removing a title – Emby by its entry id (only the touched "s2" of two goes), Navidrome by its place. */
    @Test
    fun playlistTitlesGo() {
        answers["/emby/Playlists/epl/Items"] = """{"Items":[{"Id":"s1","PlaylistItemId":"e1"},{"Id":"s2","PlaylistItemId":"e2"},{"Id":"s3","PlaylistItemId":"e3"},
            {"Id":"s2","PlaylistItemId":"e4"}]}"""
        val emby = MediaBrowserServer(ServerKind.Emby, base, "u1", "tok")
        assertTrue(emby.removeFromPlaylist("epl", 3, "s2"))
        val delete = seen.last()
        assertTrue(delete.first.startsWith("/emby/Playlists/epl/Items?EntryIds=e4"))
        assertEquals("DELETE", delete.second[":method"])
        // Changed meanwhile: nothing goes.
        val before = seen.size
        assertFalse(emby.removeFromPlaylist("epl", 2, "s2"))
        assertFalse(seen.drop(before).any { it.second[":method"] == "DELETE" })

        answers["/rest/getPlaylist"] = """{"subsonic-response":{"status":"ok","playlist":{"id":"pl1","name":"Kassette","entry":[
            {"id":"s1","title":"Eins"},{"id":"s2","title":"Zwei"},{"id":"s3","title":"Drei"}]}}}"""
        answers["/rest/updatePlaylist"] = """{"subsonic-response":{"status":"ok"}}"""
        val navidrome = SubsonicServer(base, "test", "pw")
        assertTrue(navidrome.removeFromPlaylist("pl1", 1, "s2"))
        val update = seen.last { it.first.startsWith("/rest/updatePlaylist") }.first
        assertTrue(update.contains("playlistId=pl1") && update.contains("songIndexToRemove=1"))
        assertFalse(navidrome.removeFromPlaylist("pl1", 1, "s3"))
    }

    /** Olaf 12.11.2026: „wie kann ich playlists umbenennen?“ – Emby/Jellyfin save the item with its new name, Navidrome updatePlaylist. */
    @Test
    fun playlistsCanBeRenamed() {
        answers["/emby/Users/u1/Items/epl"] = """{"Id":"epl","Name":"Alt","Type":"Playlist"}"""
        answers["/emby/Items/epl"] = ""
        assertTrue(MediaBrowserServer(ServerKind.Emby, base, "u1", "tok").renamePlaylist("epl", "Solarpunk"))
        val save = seen.last()
        assertEquals("/emby/Items/epl", save.first.substringBefore('?'))
        assertEquals("POST", save.second[":method"])

        answers["/rest/updatePlaylist"] = """{"subsonic-response":{"status":"ok"}}"""
        assertTrue(SubsonicServer(base, "test", "pw").renamePlaylist("pl1", "Neu & gut"))
        assertTrue(seen.last().first.let { it.startsWith("/rest/updatePlaylist") && it.contains("playlistId=pl1") && it.contains("name=Neu") })
    }

    /** Card 6088ff17: a playlist itself goes – Emby/Jellyfin as an item (DELETE /Items/{id}), Navidrome with deletePlaylist. */
    @Test
    fun playlistsGo() {
        answers["/emby/Items/epl"] = "{}"
        assertTrue(MediaBrowserServer(ServerKind.Emby, base, "u1", "tok").deletePlaylist("epl"))
        val delete = seen.last()
        assertEquals("/emby/Items/epl", delete.first.substringBefore('?'))
        assertEquals("DELETE", delete.second[":method"])

        answers["/rest/deletePlaylist"] = """{"subsonic-response":{"status":"ok"}}"""
        assertTrue(SubsonicServer(base, "test", "pw").deletePlaylist("pl1"))
        assertTrue(seen.last().first.let { it.startsWith("/rest/deletePlaylist") && it.contains("id=pl1") })
        answers["/rest/deletePlaylist"] = """{"subsonic-response":{"status":"failed","error":{"code":50,"message":"not allowed"}}}"""
        assertFalse(SubsonicServer(base, "test", "pw").deletePlaylist("pl1"))
    }

    @Test
    fun formatsThePhoneCantOpenComeConverted() {
        val server = SubsonicServer("http://x", "u", "p")
        assertFalse(server.streamUrl(Track("1", "a", "b", "", suffix = "flac")).contains("format="))
        assertTrue(server.streamUrl(Track("2", "a", "b", "", suffix = "wma")).contains("format=mp3"))
        assertTrue(server.streamUrl(Track("3", "a", "b", "", suffix = "APE"), 128).contains("maxBitRate=128"))
        assertTrue(server.streamUrl(Track("4", "a", "b", "", suffix = "wv")).contains("maxBitRate=320"))
        assertTrue(Formats.playable("Opus") && Formats.playable(null) && !Formats.playable("dsf"))
    }

    /** Card ad6de1a3 (Olaf: also sign in at Spotify): PKCE as RFC 7636 says, the code exchanged for tokens, the own playlists. */
    @Test
    fun spotifySignInWithPkce() {
        // RFC 7636, Appendix B.
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", SpotifyLogin.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        SpotifyLogin.signOut(context)
        val page = SpotifyLogin.start(context, "test-client", base)
        assertEquals("S256", page.getQueryParameter("code_challenge_method")); assertEquals(SpotifyLogin.REDIRECT, page.getQueryParameter("redirect_uri"))
        answers["/api/token"] = """{"access_token":"zugang-1","refresh_token":"erneuern-1","expires_in":3600}"""
        SpotifyLogin.finish(context, android.net.Uri.parse("lidio://spotify?code=abc"), base)
        assertTrue(SpotifyLogin.signedIn(context))
        val sent = seen.last { it.first.contains("/api/token") }
        assertTrue(sent.first.contains("/api/token"))
        answers["/v1/me/playlists"] = """{"items":[{"id":"p1","name":"Meine Testliste","owner":{"display_name":"Tester"},"tracks":{"total":7},"images":[{"url":"https://example.invalid/c.jpg"}]}],"next":null}"""
        val mine = SpotifyLogin.myPlaylists(context, base)
        assertEquals(listOf("Meine Testliste"), mine.map { it.name }); assertEquals(7, mine.single().count)
        assertEquals("Bearer zugang-1", seen.last { it.first.contains("/v1/me/playlists") }.second["Authorization"])
        SpotifyLogin.signOut(context); assertFalse(SpotifyLogin.signedIn(context))
    }

    /** Card ad6de1a3 (Olaf: also sign in at Deezer): the own profile from its link or number; its public playlists. */
    @Test
    fun deezerProfilePlaylists() {
        assertEquals("1234567", DeezerPlaylists.profileId("https://www.deezer.com/de/profile/1234567"))
        assertEquals("1234567", DeezerPlaylists.profileId(" 1234567 "))
        assertEquals(null, DeezerPlaylists.profileId("Olaf"))
        answers["/user/1234567/playlists"] = """{"data":[{"id":11,"title":"Testliste","nb_tracks":12,"picture_xl":"https://example.invalid/x.jpg","creator":{"name":"Tester"}}],"total":1}"""
        val lists = DeezerPlaylists(base).userPlaylists("1234567")
        assertEquals(listOf("Testliste"), lists.map { it.name })
        assertEquals(12, lists.single().count); assertEquals("Tester", lists.single().owner); assertEquals(Source.Deezer, lists.single().source)
    }

    /** Card 121e96f0 (Michelle: M landed at „…Baby One More Time“): the A–Z place is searched in the list as Emby sorts it –
     *  signs first, then digits, then letters – and lands on the first album of the letter. */
    @Test
    fun embyLetterPlaceInTheSortedList() {
        val names = listOf("…Baby One More Time", "¡UNO!", "-Q-", "!I'll Be Back!", "1999", "Abba Gold", "Bad", "Lucia", "Madonna", "Mötley",
            "Nevermind", "Thriller", "Zaz")
        http.close()
        http = TinyHttp { path ->
            if (!path.contains("/Items")) null else {
                // TinyHttp hands over the path without its query – the whole address is the last one it saw.
                val full = http.seen.last().first
                val q = full.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
                val start = q["StartIndex"]?.toIntOrNull() ?: 0; val limit = q["Limit"]?.toIntOrNull() ?: names.size
                val items = names.drop(start).take(limit).joinToString(",") { """{"Id":"${it.hashCode()}","Name":"$it","SortName":"${it.lowercase()}"}""" }
                """{"Items":[$items],"TotalRecordCount":${names.size}}"""
            }
        }
        val emby = MediaBrowserServer(ServerKind.Emby, base, "u1", "tok-1", "geraet-1")
        assertEquals(names.indexOf("Madonna"), emby.albumOffset("M"))
        assertEquals(names.indexOf("Abba Gold"), emby.albumOffset("A"))
        assertEquals(names.indexOf("Zaz"), emby.albumOffset("Z"))
        assertEquals(0, emby.albumOffset(Alpha.OTHER))
    }

    @Test
    fun embyArtistListWithoutTitleCounts() {
        // Card 1bf8600b: ChildCount made Emby's list of thousands take ~15 s; the pictures stay.
        answers["/emby/Artists/AlbumArtists"] = """{"Items":[{"Id":"ar1","Name":"Die Testtöne","ImageTags":{"Primary":"x"}},{"Id":"ar2","Name":"Kreis Quartett"}]}"""
        val server = MediaBrowserServer(ServerKind.Emby, base, "u1", "tok-1", "geraet-1")
        val artists = server.artists()
        assertEquals(listOf("Die Testtöne", "Kreis Quartett"), artists.map { it.name })
        assertEquals(listOf("ar1", null), artists.map { it.coverId })
        val asked = seen.single { it.first.contains("/Artists/AlbumArtists") }.first
        assertTrue(!asked.contains("ChildCount") && asked.contains("EnableImageTypes=Primary"))
    }

    @Test
    fun embyArtistPageHeadFirstSimilarApart() {
        // Card a841e821: the page stayed empty 2–3 s while Emby answered four questions one after the other.
        answers["/emby/Users/u1/Items/ar1"] = """{"Id":"ar1","Name":"Die Testtöne","Type":"MusicArtist","Overview":"Eine Band.","ImageTags":{"Primary":"x"}}"""
        answers["/emby/Users/u1/Items"] = """{"Items":[{"Id":"a1","Name":"Nordlicht","Type":"MusicAlbum","AlbumArtist":"Die Testtöne","ProductionYear":2020,"ChildCount":9}]}"""
        answers["/emby/Artists/ar1/Similar"] = """{"Items":[{"Id":"ar2","Name":"Kreis Quartett"}]}"""
        val server = MediaBrowserServer(ServerKind.Emby, base, "u1", "tok-1", "geraet-1")
        val head = server.artistHead("ar1")
        assertEquals("Die Testtöne", head.artist.name)
        assertEquals("Eine Band.", head.about)
        assertEquals(1, head.top.size)
        assertTrue(seen.none { it.first.contains("MusicAlbum") || it.first.contains("Similar") })
        val page = server.artistPage("ar1")
        assertEquals(listOf("a1"), page.albums.map { it.id })
        assertEquals(emptyList<Artist>(), page.similar)
        assertTrue(seen.none { it.first.contains("Similar") })
        assertEquals(listOf("Kreis Quartett"), server.similarArtists("ar1").map { it.name })
    }

    @Test
    fun embyArtistTakenForVariousArtists() {
        // Card e05d2e1f: Emby gave an artist the ids, picture and text of "Various Artists" – neither shows; the namesake's picture does.
        val va = """"ProviderIds":{"MusicBrainzArtist":"89ad4ac3-39f7-470e-963a-56509c546377","DiscogsArtist":"194"}"""
        answers["/emby/Users/u1/Items/ar1"] = """{"Id":"ar1","Name":"Die Testtöne","Overview":"Eine Kompilation ist …","ImageTags":{"Primary":"x"},
            "BackdropImageTags":["b"],$va}"""
        answers["/emby/Users/u1/Items"] = """{"Items":[]}"""
        answers["/emby/Artists/AlbumArtists"] = """{"Items":[{"Id":"ar1","Name":"Die Testtöne","ImageTags":{"Primary":"x"},$va},
            {"Id":"ar2","Name":"die testtöne","ImageTags":{"Primary":"y"},"ProviderIds":{"MusicBrainzArtist":"0000"}},
            {"Id":"ar3","Name":"Various Artists","ImageTags":{"Primary":"z"},$va}]}"""
        answers["/emby/Artists/ar2/Similar"] = """{"Items":[{"Id":"ar3","Name":"Various Artists",$va},{"Id":"ar4","Name":"Kreis Quartett"},
            {"Id":"ar1","Name":"Die Testtöne",$va}]}"""
        val server = MediaBrowserServer(ServerKind.Emby, base, "u1", "tok-1", "geraet-1")
        assertEquals(listOf(null, "ar2", "ar3"), server.artists().map { it.coverId })   // "Various Artists" itself keeps its picture
        assertEquals(listOf(null, "ar2", "ar3"), server.search("Testtöne").artists.map { it.coverId })
        assertTrue(seen.filter { it.first.contains("/Artists/AlbumArtists") }.all { it.first.contains("Fields=ProviderIds") })
        val head = server.artistHead("ar1")
        assertEquals(null, head.about)
        assertTrue(head.picture!!.contains("/Items/ar2/Images/Primary"))
        assertEquals(listOf("Kreis Quartett", "Die Testtöne"), server.similarArtists("ar2").map { it.name })
    }
    @Test
    fun embyArtistWithANamesakesText() {
        // Card ff2a0e0d: Emby gave the rapper FiNCH the US band's MusicBrainz id, picture and text; his albums carry the right id,
        // and Emby's second entry with that id has the right text – that one shows (made-up names and ids here).
        answers["/emby/Users/u1/Items/ar1"] = """{"Id":"ar1","Name":"Testfink","Overview":"Eine Band aus Kalifornien …","ImageTags":{"Primary":"x"},
            "BackdropImageTags":["b"],"ProviderIds":{"MusicBrainzArtist":"band"}}"""
        answers["/emby/Users/u1/Items"] = """{"Items":[{"Id":"al1","Name":"Erstes","Type":"MusicAlbum","ProviderIds":{"MusicBrainzAlbumArtist":"rapper"}},
            {"Id":"al2","Name":"Zweites","Type":"MusicAlbum","ProviderIds":{}}]}"""
        answers["/emby/Artists"] = """{"Items":[{"Id":"ar1","Name":"Testfink","ProviderIds":{"MusicBrainzArtist":"band"}},
            {"Id":"ar5","Name":"Testfink Asozial","ImageTags":{"Primary":"q"},"Overview":"Ein Rapper.","ProviderIds":{"MusicBrainzArtist":"rapper"}},
            {"Id":"ar2","Name":"Testfink","ImageTags":{"Primary":"y"},"Overview":"Ein Rapper aus Frankfurt (Oder).","ProviderIds":{"MusicBrainzArtist":"rapper"}}]}"""
        answers["/emby/Artists/ar1/Similar"] = """{"Items":[{"Id":"ar2","Name":"testfink"},{"Id":"ar7","Name":"Andere Band"}]}"""
        answers["/emby/Artists/ar2/Similar"] = """{"Items":[{"Id":"ar1","Name":"Testfink"},{"Id":"ar4","Name":"Kreis Quartett"}]}"""
        val server = MediaBrowserServer(ServerKind.Emby, base, "u1", "tok-1", "geraet-1")
        val head = server.artistHead("ar1")
        assertEquals("Ein Rapper aus Frankfurt (Oder).", head.about)
        assertTrue(head.picture!!.contains("/Items/ar2/Images/Primary"))
        assertEquals("Testfink", head.artist.name)
        assertEquals(listOf("Kreis Quartett"), server.similarArtists("ar1").map { it.name })
        // The same albums under the artist's own id: all fits, Emby's text stays.
        answers["/emby/Users/u1/Items/ar1"] = """{"Id":"ar1","Name":"Testfink","Overview":"Ein Rapper.","ProviderIds":{"MusicBrainzArtist":"rapper"}}"""
        assertEquals("Ein Rapper.", server.artistHead("ar1").about)
    }
    @Test
    fun embyAddMusicFindsByArtistAndAlbum() {
        // Card a6ffa818: "Stranglers" found nothing in "Musik hinzufügen" – Emby's title search looks at the names only.
        answers["/emby/Artists"] = """{"Items":[{"Id":"ar9","Name":"The Stranglers"}]}"""
        answers["/emby/Users/u1/Items"] = """{"Items":[{"Id":"t1","Name":"Golden Brown","Artists":["The Stranglers"],"AlbumId":"al9","Type":"Audio"}]}"""
        val server = MediaBrowserServer(ServerKind.Emby, base, "u1", "tok-1", "geraet-1")
        assertEquals(listOf("Golden Brown"), server.addMusicSearch("Stranglers").map { it.title })   // once, though three answers name it
        val asked = seen.map { it.first }
        assertTrue(asked.any { it.contains("/Artists?") && it.contains("SearchTerm=Stranglers") })
        assertTrue(asked.any { it.contains("ArtistIds=ar9") && it.contains("IncludeItemTypes=Audio") })
        assertTrue(asked.any { it.contains("ParentId=t1") })   // the album search's answer, here the same canned list
        assertFalse(asked.any { it.contains("/Artists/AlbumArtists") })
    }

    /** Card 7efa5c90 (Olaf 11.11.): Emby says 403 for a playlist another account made – that is "not yours", which LiDio offers
     *  to copy, not "this server cannot share" (and not a wrong password). Its own playlist still reads the people as before. */
    @Test
    fun aPlaylistOfAnotherAccountIsNotYours() {
        answers["/Users/ItemAccess"] = "status:403:Dir wurde kein Zugriff gewährt"
        val server = MediaBrowserServer(ServerKind.Emby, base, "u1", "tok-1", "geraet-1")
        val s = server.sharing("pl9")!!
        assertTrue(s.foreign); assertFalse(s.canManage)
        answers["/Users/ItemAccess"] = """{"Items":[{"Id":"u1","Name":"Olaf","UserItemShareLevel":"ManageDelete"},{"Id":"u2","Name":"Testperson","UserItemShareLevel":"None"}],"TotalRecordCount":2}"""
        val own = server.sharing("pl1")!!
        assertFalse(own.foreign); assertTrue(own.canManage); assertEquals(listOf("none"), own.users.map { it.level })
        assertEquals("edc1d71b: the Lader counts from 1", 1, ladderPlace(0))
    }
}
