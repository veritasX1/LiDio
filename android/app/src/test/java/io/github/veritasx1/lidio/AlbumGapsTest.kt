package io.github.veritasx1.lidio

import org.junit.Assert.assertEquals
import org.junit.Test

/** Card ca190b71: the source names a title "Lied (Neue Version)", the server file just "Lied" – it counts as there, the album
 *  shows it once. A real gap stays missing, and one server file never covers two of the source's titles. Made-up names only. */
class AlbumGapsTest {
    private fun t(title: String, number: Int? = null, duration: Int = 0) = Track(id = title, title = title, artist = "Testband", album = "Testalbum", number = number, duration = duration)

    @Test fun additionsInBracketsAreIgnoredWhenNumberOrLengthAgree() {
        val online = listOf(t("Morgenlied (Neue Version)", 1, 200), t("Abendlied (Neue Version)", 2, 180), t("Nachtlied [Remastered]", 3, 240))
        val server = listOf(t("Morgenlied", 1, 210), t("Abendlied", null, 181), t("Nachtlied", null, 0))
        assertEquals(setOf(0, 1, 2), AlbumGaps.present(online, server))
    }

    /** Michelle 13.10.: the medley's parts stand in brackets at the source, without them on the server – same length. */
    @Test fun bracketsThatHoldTheTitleItself() {
        val online = listOf(t("Wandersegment: (Ich geh) [den Weg / Bergauf / Talab] [Neue Version]", 12, 172), t("Bergauf (Neue Version)", 13, 200))
        val server = listOf(t("Wandersegment: (Ich geh) den Weg / Bergauf / Talab", 12, 172), t("Talab", 7, 300))
        assertEquals(setOf(0), AlbumGaps.present(online, server))
    }

    @Test fun aRealGapStaysMissing() {
        val online = listOf(t("Morgenlied (Neue Version)", 1, 200), t("Abendlied (Neue Version)", 2, 180), t("Mittagslied", 3, 150))
        val server = listOf(t("Morgenlied", 1, 200), t("Abendlied", 2, 180))
        assertEquals(setOf(0, 1), AlbumGaps.present(online, server))
    }

    @Test fun differentNumberAndLengthIsAnotherRecording() {
        val online = listOf(t("Morgenlied (Neue Version)", 4, 300))
        val server = listOf(t("Morgenlied", 1, 200))
        assertEquals(emptySet<Int>(), AlbumGaps.present(online, server))
    }

    @Test fun oneServerFileCoversOneTitle() {
        val online = listOf(t("Morgenlied", 1, 200), t("Morgenlied (Remix)", 9, 200))
        val server = listOf(t("Morgenlied", 1, 200))
        assertEquals(setOf(0), AlbumGaps.present(online, server))
    }

    @Test fun serverFileWithoutAdditionTakesItsPlaceFromTheSource() {
        val online = listOf(t("Morgenlied (Neue Version)"), t("Abendlied (Neue Version)"))
        val order = online.withIndex().associate { (i, x) -> "core:" + AlbumGaps.core(x.title) to i + 1 }
        val sorted = AlbumGaps.sorted(listOf(t("Abendlied"), t("Morgenlied")), order)
        assertEquals(listOf("Morgenlied", "Abendlied"), sorted.map { it.title })
    }
}
