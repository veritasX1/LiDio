package io.github.veritasx1.lidio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/** Card cfbba4ad, point 14 („Lautstärke anpassen“): the loudness as BS.1770 measures it, and the gain changing exactly at the
 *  first sample of the next title (gapless) – the same numbers as on Ubuntu (linux/tests/test_loudness.py). */
class LoudnessTest {
    private val rate = 48000

    @Before fun clean() { Dsp.set(false, 0f, List(10) { 0f }, 0f); Dsp.loudness.clear(); Dsp.soundCheck(false); Dsp.keys(null, null) }
    @After fun after() = clean()

    /** 997 Hz in both channels at `dbfs` peak. */
    private fun tone(dbfs: Double, seconds: Double, from: Int = 0): ShortArray {
        val a = 10.0.pow(dbfs / 20) * 32767
        val n = (seconds * rate).toInt()
        return ShortArray(n * 2) { val v = (a * sin(2 * PI * 997 * (from + it / 2) / rate)).toInt().toShort(); v }
    }

    private fun buffer(s: ShortArray): ByteBuffer {
        val b = ByteBuffer.allocateDirect(s.size * 2).order(ByteOrder.nativeOrder())
        for (v in s) b.putShort(v)
        b.flip(); return b
    }

    private fun through(p: WinampProcessor, s: ShortArray): ShortArray {
        p.queueInput(buffer(s))
        val out = p.output
        return ShortArray(out.remaining() / 2) { out.getShort() }
    }

    private fun processor() = WinampProcessor().apply {
        configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT)); flush()
    }

    @Test
    fun aSineAtMinus20IsMinus20Lufs() {
        val m = LoudnessMeter(); m.configure(rate, 2)
        for (s in tone(-20.0, 10.0).toList().chunked(2)) { m.add(0, s[0] / 32768f); m.add(1, s[1] / 32768f); m.endFrame() }
        assertEquals(-20f, m.integrated(), 0.05f)
        assertEquals(9.7f, m.seconds, 0.05f)
    }

    @Test
    fun aKnownTitleGetsItsGainAtItsFirstSample() {
        Dsp.loudness["k:b"] = floatArrayOf(-8f, 200f)          // −8 LUFS → −6 dB
        Dsp.soundCheck(true)
        Dsp.keys("k:a", "k:b")
        val p = processor()
        val a = tone(-20.0, 1.0)
        val outA = through(p, a)
        assertTrue("an unknown title starts untouched", abs(outA[2000] - a[2000]) <= 1)
        Dsp.boundary = true                                    // BoundarySink: the next buffer is the next title
        val b = tone(-8.0, 0.5)
        val outB = through(p, b)
        val factor = 10f.pow(-6f / 20f)
        for (i in listOf(0, 1, 2, 3, 40, 401, 9001)) assertEquals("sample $i", b[i] * factor, outB[i].toFloat(), 1.5f)
    }

    @Test
    fun aFirstHearingIsMeasuredSlowlyAndRemembered() {
        Dsp.soundCheck(true)
        Dsp.keys("k:loud", "k:next")
        val p = processor()
        val loud = tone(-8.0, 25.0)
        val out = through(p, loud)
        // 3 s measured (the first 400 ms block ends at 0.4 s, so from 3.4 s), then 1 dB a second towards −6 dB: at 8 s −4.7 dB.
        fun gainAt(s: Double): Double { val i = (s * rate).toInt() * 2; var top = 0; var src = 0
            for (k in i until i + 200) { top = maxOf(top, abs(out[k].toInt())); src = maxOf(src, abs(loud[k].toInt())) }
            return 20 * kotlin.math.log10(top.toDouble() / src) }
        assertEquals(0.0, gainAt(2.0), 0.1)
        assertEquals(-4.7, gainAt(8.0), 0.2)
        assertEquals(-6.0, gainAt(24.0), 0.1)
        Dsp.boundary = true
        through(p, tone(-20.0, 0.2))
        assertEquals(-8f, Dsp.loudness["k:loud"]!![0], 0.05f)
    }

    @Test
    fun afterASeekToAnotherTitleThePlayersWordCounts() {
        Dsp.loudness["k:c"] = floatArrayOf(-20f, 200f)         // −20 LUFS → +6 dB
        Dsp.soundCheck(true)
        Dsp.keys("k:a", "k:b")
        val p = processor()
        through(p, tone(-20.0, 0.5))
        Dsp.sinkFlushed = true; p.flush()                      // a jump to another title
        Dsp.keys("k:c", null)
        val c = tone(-20.0, 0.5)
        val out = through(p, c)
        // Towards +6 dB within 150 ms (40 dB a second), not a click.
        val end = c.size - 4
        assertEquals(c[end] * 10f.pow(6f / 20f), out[end].toFloat(), 2f)
        assertTrue("no jump at the first sample", abs(out[1].toFloat()) <= abs(c[1].toFloat()) * 1.05f + 1f)
    }

    @Test
    fun theKeyIgnoresTheBitRate() {
        assertEquals("acc:42", Loudness.key("s:acc:42:320", "42"))
        assertEquals("acc:42", Loudness.key("d:acc:42", "42"))
        assertEquals("datei:/Musik/a.flac", Loudness.key("datei:/Musik/a.flac", "a"))
    }
}
