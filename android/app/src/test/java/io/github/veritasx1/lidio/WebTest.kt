package io.github.veritasx1.lidio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Card 1843f577: where a link comes from, and the same title under different addresses. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class WebTest {
    @Test fun sourceByHost() {
        assertEquals(WebSource.YouTubeMusic, WebSource.of("https://music.youtube.com/watch?v=abc"))
        assertEquals(WebSource.YouTube, WebSource.of("https://www.youtube.com/watch?v=abc"))
        assertEquals(WebSource.YouTube, WebSource.of("https://youtu.be/abc"))
        assertEquals(WebSource.SoundCloud, WebSource.of("https://soundcloud.com/a/b"))
        assertEquals(WebSource.Bandcamp, WebSource.of("https://artist.bandcamp.com/album/x"))
        assertEquals(WebSource.Vimeo, WebSource.of("https://vimeo.com/123"))
        assertEquals(WebSource.Other, WebSource.of("https://example.org/x.mp3"))
        assertEquals(WebSource.Other, WebSource.of("kein link"))
    }

    @Test fun sameTitleSameKey() {
        val a = WebHit("https://music.youtube.com/watch?v=znfYwABeSZ0", "t", "a")
        val b = WebHit("https://youtu.be/znfYwABeSZ0?si=abc", "t", "a")
        val c = WebHit("https://www.youtube.com/watch?v=znfYwABeSZ0&list=PL1", "t", "a")
        assertEquals(a.key, b.key); assertEquals(a.key, c.key)
        assertEquals("https://soundcloud.com/a/b", WebHit("https://soundcloud.com/a/b/?in=x", "t", "a").key)
    }

    @Test fun links() {
        assertTrue(isLink("https://youtu.be/x")); assertTrue(isLink(" www.youtube.com/x"))
        assertFalse(isLink("yann tiersen"))
    }

    @Test fun publicVariantHasNoEngine() {
        // Runs for both variants; the public one must never offer loading from the internet.
        if (!Variant.PRIVATE) assertEquals(null, Variant.engine(androidx.test.core.app.ApplicationProvider.getApplicationContext()))
    }
}
