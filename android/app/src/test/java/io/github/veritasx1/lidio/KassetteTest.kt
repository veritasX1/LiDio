package io.github.veritasx1.lidio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Card dd6a3d1c: the same numbers as Ubuntu's tests/test_kassette.py. */
class KassetteTest {
    private fun tr(vararg d: Int) = d.mapIndexed { i, x -> Track("t$i", "Lied $i", "Band", "", duration = x) }

    @Test fun tagHinUndZurueck() {
        val k = Kassette(60.0, 30, 7, Kassette.SYNCHRON)
        assertEquals("LiDio: Kassette 60 30 7 1", k.tag())
        assertEquals(k, Kassette.ausTag(k.tag()))
        assertEquals("52.5 min", Kassette.ausTag("LiDio: Kassette 52.5 0 3 0")!!.name)
        assertNull(Kassette.ausTag("LiDio: Mixtape"))
        assertEquals(1770, k.seiteS)
        assertEquals("C-46", Kassette(46.0).name)
    }

    @Test fun restzeitUndUeberhang() {
        val (a, b) = KassettenPlan.seiten(tr(150, 150, 140, 200, 200, 120), Kassette(15.0, 0, 3), 2)
        assertEquals(444, a.belegtS); assertEquals(6, a.freiS)
        assertEquals(402, b.belegtS)
        assertEquals(mapOf(5 to 74), b.ueber)
    }

    @Test fun reihenfolgeBeibehalten() {
        assertEquals(2, KassettenPlan.teilungInReihenfolge(tr(200, 200, 100, 300, 100), Kassette(15.0, 0), 0))
    }

    /** Against brute force over every assignment (A, B, none). */
    @Test fun optimalGegenBruteForce() {
        val rnd = Random(18)
        repeat(40) {
            val tracks = tr(*IntArray(rnd.nextInt(3, 9)) { rnd.nextInt(90, 421) })
            val k = Kassette(listOf(15.0, 30.0).random(rnd), listOf(0, 30).random(rnd)); val p = listOf(0, 2).random(rnd)
            val (a, b, rest) = KassettenPlan.optimal(tracks, k, p)
            assertEquals(tracks.indices.toList(), (a + b + rest).sorted())
            val sa = a.sumOf { tracks[it].duration + p }; val sb = b.sumOf { tracks[it].duration + p }
            assertTrue(sa <= k.seiteS + p && sb <= k.seiteS + p)
            var best = 0 to 0
            var n = 1; repeat(tracks.size) { n *= 3 }
            for (code in 0 until n) {
                var c = code; var xa = 0; var xb = 0
                for (t in tracks) { when (c % 3) { 1 -> xa += t.duration + p; 2 -> xb += t.duration + p }; c /= 3 }
                if (xa <= k.seiteS + p && xb <= k.seiteS + p) {
                    val cand = (xa + xb) to xa
                    if (cand.first > best.first || (cand.first == best.first && cand.second > best.second)) best = cand
                }
            }
            assertEquals(best, (sa + sb) to sa)
        }
    }

    /** Card 0c2021e9: the CD for LiBurn like Ubuntu's brenn_posten – A, the silence in 4-s tracks to the side's end, B. */
    @Test fun brennPostenWieUbuntu() {
        val a = tr(200, 200, 200, 200, 200, 200, 200, 200)          // 1600 s + 7 × 2 s = 1614 s on side A
        val b = tr(200, 200, 200, 200, 200, 200).map { it.copy(id = "b" + it.id) }
        val k = Kassette(60.0, 30, 8, Kassette.SYNCHRON)
        val cds = LiBurnUebergabe.kassettenPosten(a + b, k)
        assertEquals(1, cds.size)
        val posten = cds[0]
        val stille = posten.filterIsInstance<LiBurnUebergabe.Stille>()
        // silence up to the side's real length (1800 s) + 10 s: 196 s in tracks of 4 s with their 2-s gaps → 32
        assertEquals(32, stille.size)
        assertTrue(stille.all { it.sekunden == 4 })
        assertEquals(listOf("A1 Lied 0", "A8 Lied 7"), posten.take(8).let { listOf(it.first().titel, it.last().titel) })
        assertEquals("B1 Lied 0", posten[8 + 32].titel)
        // too long for one CD: one CD per side
        val lang = KassettenPlan.seiten(tr(*IntArray(14) { 300 }), Kassette(90.0, 30, 7, Kassette.SYNCHRON))
        assertTrue(lang.isNotEmpty())
        assertEquals(2, LiBurnUebergabe.kassettenPosten(tr(*IntArray(14) { 340 }), Kassette(100.0, 30, 7, Kassette.SYNCHRON)).size)
    }
}
