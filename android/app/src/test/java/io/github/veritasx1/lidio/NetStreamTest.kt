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
        assertEquals(NetReason.Timeout, NetReason.of(java.net.SocketTimeoutException()))
        assertEquals(NetReason.Unavailable, NetReason.of(Exception("Video unavailable")))
    }
}
