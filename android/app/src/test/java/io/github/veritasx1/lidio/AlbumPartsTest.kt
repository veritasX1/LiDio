package io.github.veritasx1.lidio

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Card 358c962b: Emby splits an album by its album-artist tags ("Immortal" eight times) – LiDio shows it once, with all titles;
 *  two albums of the same name from different folders stay two. Test data only (made-up names). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlbumPartsTest {
    private lateinit var http: TinyHttp
    private val base get() = "http://127.0.0.1:${http.port}"
    private val asked get() = http.seen.map { it.first }

    private fun album(id: String, name: String, artist: String, year: Int) =
        """{"Id":"$id","Name":"$name","AlbumArtist":"$artist","AlbumArtists":[{"Name":"$artist","Id":"ar-$id"}],"ProductionYear":$year}"""
    private fun track(id: String, album: String, n: Int, artist: String, folder: String) =
        """{"Id":"$id","Name":"Ton $n","Artists":["$artist"],"Album":"x","AlbumId":"$album","IndexNumber":$n,"ParentIndexNumber":1,"Path":"$folder/$n.mp3"}"""

    private val albums = listOf(album("a1", "Unsterblich", "Die Testtöne", 2011), album("a2", "Unsterblich", "Die Testtöne, Kreis Quartett", 2011),
        album("a3", "Unsterblich", "Kreis Quartett", 2011), album("g1", "Beste Töne", "Die Testtöne", 2000), album("g2", "Beste Töne", "Sinus Trio", 2000))
    private val tracks = listOf(track("t1", "a1", 1, "Die Testtöne", "/m/Unsterblich"), track("t3", "a1", 3, "Die Testtöne", "/m/Unsterblich"),
        track("t2", "a2", 2, "Die Testtöne, Kreis Quartett", "/m/Unsterblich"), track("t4", "a3", 4, "Kreis Quartett", "/m/Unsterblich"),
        track("t5", "g1", 1, "Die Testtöne", "/m/Beste A"), track("t6", "g2", 1, "Sinus Trio", "/m/Beste B"))

    @Before
    fun start() {
        http = TinyHttp { path ->
            val query = http.seen.last().first.substringAfter('?', "")
            fun param(name: String) = query.split('&').firstOrNull { it.startsWith("$name=") }?.substringAfter('=')?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            when {
                path.contains("/Users/u1/Items/") -> albums.first { it.contains("\"Id\":\"${path.substringAfterLast('/')}\"") }
                path.endsWith("/Users/u1/Items") && param("Ids") != null ->
                    """{"Items":[${albums.filter { a -> param("Ids")!!.split(',').any { a.contains("\"Id\":\"$it\"") } }.joinToString(",")}]}"""
                path.endsWith("/Users/u1/Items") && param("AlbumIds") != null -> {
                    val ids = param("AlbumIds")!!.split(',')
                    """{"Items":[${tracks.filter { t -> ids.any { t.contains("\"AlbumId\":\"$it\"") } }.joinToString(",")}]}"""
                }
                path.endsWith("/Users/u1/Items") && param("SearchTerm") == "Unsterblich" -> """{"Items":[${albums.take(3).joinToString(",")}]}"""
                path.endsWith("/Users/u1/Items") -> """{"Items":[${albums.joinToString(",")}]}"""
                else -> null
            }
        }
    }

    @After
    fun stop() = http.close()

    @Test
    fun partsOfOneFolderAreOneAlbum() {
        val list = MediaBrowserServer(ServerKind.Emby, base, "u1", "tok").albums(AlbumOrder.Newest, 20, 0)
        assertEquals(listOf("Unsterblich", "Beste Töne", "Beste Töne"), list.map { it.title })
        val immortal = list[0]
        assertEquals("a1+a2+a3", immortal.id)
        assertEquals("Die Testtöne", immortal.artist)            // most parts name them first
        assertEquals("ar-a1", immortal.artistId)
        assertEquals(listOf("g1", "g2"), list.drop(1).map { it.id })   // same name, other folders: two albums
    }

    @Test
    fun aPartOpensTheWholeAlbum() {
        val server = MediaBrowserServer(ServerKind.Emby, base, "u1", "tok")
        val (album, titles) = server.album("a3")
        assertEquals(listOf("t1", "t2", "t3", "t4"), titles.map { it.id })
        assertEquals("Die Testtöne", album.artist)
        assertEquals(4, album.trackCount)
        assertTrue(asked.any { it.contains("SearchTerm=Unsterblich") && it.contains("Years=2011") })
        // Opened by its merged id: the parts come straight, no search.
        http.seen.clear()
        assertEquals(listOf("t1", "t2", "t3", "t4"), server.album("a1+a2+a3").second.map { it.id })
        assertTrue(asked.none { it.contains("SearchTerm") })
    }
}
