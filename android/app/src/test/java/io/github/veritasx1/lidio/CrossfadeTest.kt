package io.github.veritasx1.lidio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Card cfbba4ad, point 8: which changes of title are blended – an album played in order stays gapless, as in Apple's Musik. */
class CrossfadeTest {
    private fun t(album: String?, number: Int?, disc: Int? = null) = Track("i$number", "T", "A", "Al", album, number = number, disc = disc)

    @Test fun theNextTitleOfTheAlbumStaysGapless() {
        assertTrue(Crossfade.follows(t("a", 3), t("a", 4)))
        assertTrue(Crossfade.follows(t("a", 12, 1), t("a", 1, 2)))     // onto the next disc
    }

    @Test fun everythingElseIsBlended() {
        assertFalse(Crossfade.follows(t("a", 3), t("a", 5)))           // shuffled or skipped
        assertFalse(Crossfade.follows(t("a", 4), t("a", 3)))
        assertFalse(Crossfade.follows(t("a", 3), t("b", 4)))           // another album
        assertFalse(Crossfade.follows(t(null, 3), t(null, 4)))         // no album known
        assertFalse(Crossfade.follows(t("a", null), t("a", 1)))
    }
}
