package io.github.veritasx1.lidio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Card 567ef35c: the "LiDioNetz" lines, the addresses kept on the phone, the reasons the indicator shows. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class NetStreamTest {
    private val page = "https://music.youtube.com/watch?v=dQw4w9WgXcQ"

    /** Michelle: a title's id tells what someone listens to – the release line carries only the running number. */
    @Test fun releaseLineTellsNothing() {
        val line = NetLog.line("aufloesen", page, debug = false, "quelle" to "ytdlp", "ms" to 1234)
        assertFalse(line, "dQw4w9WgXcQ" in line)
        assertFalse(line, "http" in line || "youtube" in line || "id=" in line)
        assertTrue(line, Regex("^aufloesen n=\\d+ quelle=ytdlp ms=1234$").matches(line))
    }

    @Test fun sameTitleSameNumber() {
        val a = NetLog.number(page); val b = NetLog.number(page); val c = NetLog.number("$page&x=1")
        assertEquals(a, b); assertTrue(c != a)
        assertTrue(NetLog.line("tippen", page, debug = true, "t" to 0).contains(" id=$page"))
    }

    @Test fun addressHoldsUntilItsExpiry() {
        val now = 1_700_000_000_000L
        assertEquals(1_800_000_000_000L - 600_000L, NetStream.until("https://rr1.googlevideo.com/videoplayback?expire=1800000000&ei=x", now))
        assertEquals(1_800_000_000_000L - 600_000L, NetStream.until("https://rr1.googlevideo.com/videoplayback/expire/1800000000/ei/x", now))
        assertEquals(now + 4 * 3600_000L, NetStream.until("https://cf-media.sndcdn.com/a.mp3", now))
    }

    @Test fun keptAcrossARestart() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val far = System.currentTimeMillis() / 1000 + 3600
        context.getSharedPreferences("netstream", 0).edit().putString(page,
            org.json.JSONObject().put("url", "https://x.googlevideo.com/videoplayback?expire=$far").put("headers", org.json.JSONObject())
                .put("until", NetStream.until("https://x.googlevideo.com/videoplayback?expire=$far")).toString())
            .putString("$page&alt", org.json.JSONObject().put("url", "https://x").put("headers", org.json.JSONObject()).put("until", 1L).toString()).commit()
        assertTrue(NetStream.isKnown(context, page))
        assertFalse(NetStream.isKnown(context, "$page&alt"))
        assertEquals(StreamPart("https://x.googlevideo.com/videoplayback?expire=$far", emptyMap()), NetStream.resolve(context, page))
        NetStream.forget(context, page)
        assertFalse(NetStream.isKnown(context, page))
    }

    @Test fun reasons() {
        assertEquals(NetReason.Offline, NetReason.of(java.io.IOException("x", java.net.UnknownHostException("rr1.googlevideo.com"))))
        assertEquals(NetReason.SignIn, NetReason.of(Exception("ERROR: [youtube] x: Sign in to confirm you're not a bot")))
        // Michelle 12.11.: SoundCloud's block is no lost network.
        assertEquals(NetReason.Blocked, NetReason.of(Exception("ERROR: [soundcloud:tracks] 1: Unable to download JSON metadata: HTTP Error 429: Too Many Requests")))
        assertEquals(NetReason.Refused, NetReason.of(Exception("ERROR: [soundcloud:tracks] 1: Unable to download JSON metadata: HTTP Error 401: Unauthorized")))
        // Michelle 12.11.: a title number with 429 in it is no block – a lost network stays a lost network.
        assertEquals(NetReason.Offline, NetReason.of(Exception("ERROR: [soundcloud:tracks:1142950] x: Unable to download: <urlopen error [Errno -3] Temporary failure in name resolution> (keine verbindung)")))
        assertFalse(NetReason.closesSource(Exception("ERROR: [soundcloud:tracks:1142950] x: Temporary failure in name resolution")))
        assertEquals(NetReason.Refused, NetReason.of(Exception("ERROR: [youtube] x: Unable to download: HTTP Error 403: Forbidden")))
        assertFalse(NetReason.closesSource(Exception("ERROR: [youtube] x: HTTP Error 403: Forbidden")))
        assertTrue(NetReason.closesSource(Exception("ERROR: [soundcloud:tracks] 1: HTTP Error 401: Unauthorized")))
        // The pause LiDio keeps itself fails with the same reason.
        assertEquals(NetReason.Blocked, NetReason.of(java.io.IOException("Quelle sperrt gerade (zu viele Anfragen): soundcloud.com")))
        assertEquals(NetReason.Timeout, NetReason.of(java.net.SocketTimeoutException()))
        assertEquals(NetReason.Unavailable, NetReason.of(Exception("Video unavailable")))
    }

    /** A server that answers byte ranges (googlevideo does), and counts its requests. */
    private class RangeServer(val body: ByteArray) {
        val socket = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        val ranges = java.util.Collections.synchronizedList(mutableListOf<String>())
        init {
            kotlin.concurrent.thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val c = runCatching { socket.accept() }.getOrNull() ?: break
                    kotlin.concurrent.thread(isDaemon = true) { runCatching { c.use { serve(it) } } }
                }
            }
        }
        private fun serve(c: java.net.Socket) {
            val input = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            input.readLine() ?: return
            var range: String? = null
            while (true) { val l = input.readLine() ?: break; if (l.isEmpty()) break; if (l.startsWith("Range:", true)) range = l.substringAfter(':').trim() }
            ranges += range ?: "-"
            val out = c.getOutputStream()
            val m = range?.let { Regex("bytes=(\\d+)-(\\d*)").find(it) }
            if (m == null) {
                out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); out.write(body)
            } else {
                val from = m.groupValues[1].toInt(); val to = m.groupValues[2].toIntOrNull()?.coerceAtMost(body.size - 1) ?: (body.size - 1)
                out.write("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $from-$to/${body.size}\r\nContent-Length: ${to - from + 1}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(body, from, to - from + 1)
            }
            out.flush()
        }
    }

    /** Card 567ef35c: a title found ahead starts from its first 64 KB, the rest joins without a seam – the whole file, byte for byte. */
    @Test fun headAndRestMakeTheWholeFile() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val body = ByteArray(300_000) { (it * 31 % 251).toByte() }
        val server = RangeServer(body)
        val page = "https://music.youtube.com/watch?v=kopfundrest"
        val url = "http://127.0.0.1:${server.socket.localPort}/videoplayback?expire=${System.currentTimeMillis() / 1000 + 3600}"
        NetStream.keep(context, page, StreamPart(url, emptyMap()))
        NetStream.prefetch(context, listOf(page))
        val deadline = System.currentTimeMillis() + 5_000
        while (NetStream.head(page, url) == null && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(65_536, NetStream.head(page, url)?.bytes?.size)

        val source = NetDataSource(context)
        val length = source.open(androidx.media3.datasource.DataSpec(android.net.Uri.parse(NetStream.wrap(page))))
        assertEquals(body.size.toLong(), length)
        val read = java.io.ByteArrayOutputStream(); val buf = ByteArray(10_000)
        while (true) { val n = source.read(buf, 0, buf.size); if (n < 0) break; read.write(buf, 0, n) }
        source.close()
        assertTrue(body.contentEquals(read.toByteArray()))
        assertTrue(server.ranges.toString(), "bytes=65536-" in server.ranges)
        server.socket.close()
    }

    @org.junit.Test
    fun aBlockingSourceIsLeftAloneForAWhile() {
        // Michelle 12.11.: after SoundCloud's 429 the next titles ahead must not ask again at once.
        assertEquals("soundcloud.com", NetStream.hostOf("https://m.soundcloud.com/artist/title"))
        val host = "test-sperre.example"
        assertEquals(false, NetStream.blocked(host, now = 1_000L))
        NetStream.block(host, now = 1_000L)
        assertEquals(true, NetStream.blocked(host, now = 1_000L + NetStream.BLOCK_MS - 1))
        assertEquals(false, NetStream.blocked(host, now = 1_000L + NetStream.BLOCK_MS))
        assertEquals(false, NetStream.blocked("youtube.com", now = 2_000L))
    }
}
