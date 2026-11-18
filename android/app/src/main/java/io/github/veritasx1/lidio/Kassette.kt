package io.github.veritasx1.lidio

import java.math.BigInteger

/**
 * Card dd6a3d1c (Olaf 18.11.2026): a playlist planned for a cassette – the same as Ubuntu's kassette.py, the same tag on the
 * server: „LiDio: Kassette <minutes> <reserve s> <first B> <silence>“, e.g. „LiDio: Kassette 60 30 7 1“.
 *
 * A side holds half the tape minus the reserve; between titles counts the gap chosen for burning (Ubuntu's setting, 2 s by
 * default – the phone does not burn, it plans). „Seiten optimal füllen“: exact two-sided knapsack over whole seconds.
 */
/** [stille]: how the tape is recorded on Ubuntu – 1 synchronous with auto-reverse (default), 2 turned by hand, 0 no silence. */
data class Kassette(val minuten: Double = 60.0, val reserveS: Int = RESERVE_S, val bAb: Int = 0, val stille: Int = SYNCHRON) {
    val seiteS: Int get() = (minuten * 30).toInt() - reserveS

    val name: String get() =
        if (minuten % 1.0 == 0.0 && minuten.toInt() in BAENDER) "C-${minuten.toInt()}"
        else "${if (minuten % 1.0 == 0.0) minuten.toInt().toString() else minuten.toString()} min"

    fun tag(): String = "$PREFIX${if (minuten % 1.0 == 0.0) minuten.toInt().toString() else minuten.toString()} $reserveS $bAb $stille"

    companion object {
        const val PREFIX = "LiDio: Kassette "
        val BAENDER = listOf(15, 30, 46, 60, 74, 90, 100, 120)
        const val RESERVE_S = 30
        const val PAUSE_S = 2
        const val SYNCHRON = 1
        const val VON_HAND = 2
        const val KEINE = 0

        fun ausTag(tag: String?): Kassette? {
            if (tag == null || !tag.startsWith(PREFIX)) return null
            val t = tag.removePrefix(PREFIX).trim().split(Regex("\\s+"))
            return runCatching { Kassette(t[0].toDouble(), t[1].toInt(), t[2].toInt(), t[3].toInt().coerceIn(0, 2)) }.getOrNull()
        }
    }
}

/** One side: its titles (index in the playlist, track), what fits, what is left, and what reaches over the end (index → s). */
data class Seite(val name: String, val titel: List<Pair<Int, Track>>, val belegtS: Int, val freiS: Int, val kapazitaetS: Int,
                 val ueber: Map<Int, Int>)

object KassettenPlan {
    fun seiten(tracks: List<Track>, k: Kassette, pauseS: Int = Kassette.PAUSE_S): List<Seite> {
        val b = if (k.bAb in 1..tracks.size) k.bAb else ersteTeilung(tracks, k, pauseS)
        val alle = tracks.withIndex().map { it.index to it.value }
        return listOf("A" to alle.take(b), "B" to alle.drop(b)).map { (name, teil) ->
            var zeit = 0; var belegt = 0
            val ueber = linkedMapOf<Int, Int>()
            teil.forEachIndexed { n, (i, t) ->
                zeit += (if (n > 0) pauseS else 0) + t.duration
                if (zeit > k.seiteS) ueber[i] = if (ueber.isEmpty()) zeit - k.seiteS else t.duration + (if (n > 0) pauseS else 0)
                else belegt = zeit
            }
            Seite(name, teil, belegt, k.seiteS - belegt, k.seiteS, ueber)
        }
    }

    fun ersteTeilung(tracks: List<Track>, k: Kassette, pauseS: Int): Int {
        var zeit = 0
        tracks.forEachIndexed { i, t -> zeit += (if (i > 0) pauseS else 0) + t.duration; if (zeit > k.seiteS) return i }
        return tracks.size
    }

    private fun belegt(teil: List<Track>, pauseS: Int) = teil.sumOf { it.duration } + pauseS * maxOf(0, teil.size - 1)

    private fun platziert(tracks: List<Track>, b: Int, k: Kassette, pauseS: Int): Int {
        val a = tracks.take(b)
        if (belegt(a, pauseS) > k.seiteS) return -1
        var zeit = 0; var musik = a.sumOf { it.duration }
        for ((n, t) in tracks.drop(b).withIndex()) {
            zeit += (if (n > 0) pauseS else 0) + t.duration
            if (zeit > k.seiteS) break
            musik += t.duration
        }
        return musik
    }

    /** The best place to turn over without changing the order: the most music on the tape, then side A fuller. */
    fun teilungInReihenfolge(tracks: List<Track>, k: Kassette, pauseS: Int = Kassette.PAUSE_S): Int =
        (0..tracks.size).maxWith(compareBy<Int>({ platziert(tracks, it, k, pauseS) }, { belegt(tracks.take(it), pauseS) }))

    /** Free order: (side A, side B, left over) as indices in their old relative order – exact, like kassette.optimal. */
    fun optimal(tracks: List<Track>, k: Kassette, pauseS: Int = Kassette.PAUSE_S): Triple<List<Int>, List<Int>, List<Int>> {
        val cap = k.seiteS + pauseS
        if (cap <= 0) return Triple(emptyList(), emptyList(), tracks.indices.toList())
        val groesse = tracks.map { it.duration + pauseS }
        val maske = BigInteger.ONE.shiftLeft(cap + 1).subtract(BigInteger.ONE)
        fun schritt(reach: Array<BigInteger>, g: Int): Array<BigInteger> {
            val neu = reach.copyOf()
            for (a in 0..cap) {
                val r = reach[a]
                if (r.signum() == 0) continue
                neu[a] = neu[a].or(r.shiftLeft(g).and(maske))        // onto B
                if (a + g <= cap) neu[a + g] = neu[a + g].or(r)        // onto A
            }
            return neu
        }
        // Michelle 18.11.: one table per title is 1.6 MB at C-120 – only every √n-th is kept, the way back recomputes a stretch.
        val n = tracks.size
        val k = maxOf(1, kotlin.math.sqrt(n.toDouble()).toInt())
        val start = Array(cap + 1) { BigInteger.ZERO }.also { it[0] = BigInteger.ONE }
        val marken = hashMapOf(0 to start)
        var reach = start
        groesse.forEachIndexed { i, g ->
            reach = schritt(reach, g)
            if ((i + 1) % k == 0 && i + 1 < n) marken[i + 1] = reach
        }
        var best = Triple(-1, 0, 0)
        for (a in 0..cap) {
            val r = reach[a]
            if (r.signum() == 0) continue
            val b = r.bitLength() - 1
            if (a + b > best.first || (a + b == best.first && a > best.second)) best = Triple(a + b, a, b)
        }
        var a = best.second; var b = best.third
        val seiteA = ArrayList<Int>(); val seiteB = ArrayList<Int>(); val rest = ArrayList<Int>()
        var ende = n
        while (ende > 0) {
            val anfang = (ende - 1) / k * k
            val tabellen = arrayListOf(marken.getValue(anfang))
            for (i in anfang until ende - 1) tabellen.add(schritt(tabellen.last(), groesse[i]))
            for (i in ende - 1 downTo anfang) {
                val g = groesse[i]; val vorher = tabellen[i - anfang]
                when {
                    vorher[a].testBit(b) -> rest.add(i)
                    a - g >= 0 && vorher[a - g].testBit(b) -> { seiteA.add(i); a -= g }
                    else -> { seiteB.add(i); b -= g }
                }
            }
            ende = anfang
        }
        return Triple(seiteA.sorted(), seiteB.sorted(), rest.sorted())
    }

    fun mmss(s: Int): String = "${if (s < 0) "-" else ""}${kotlin.math.abs(s) / 60}:${"%02d".format(kotlin.math.abs(s) % 60)}"
}
