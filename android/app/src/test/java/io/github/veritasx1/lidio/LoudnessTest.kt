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
        // 3 s measured (the first 400 ms block ends at 0.4 s, so from 3.4 s), then down fast (10 dB/s) to −6 dB.
        fun gainAt(s: Double): Double { val i = (s * rate).toInt() * 2; var top = 0; var src = 0
            for (k in i until i + 200) { top = maxOf(top, abs(out[k].toInt())); src = maxOf(src, abs(loud[k].toInt())) }
            return 20 * kotlin.math.log10(top.toDouble() / src) }
        assertEquals(0.0, gainAt(2.0), 0.1)
        assertEquals(-6.0, gainAt(5.0), 0.1)
        assertEquals(-6.0, gainAt(24.0), 0.1)
        Dsp.boundary = true
        through(p, tone(-20.0, 0.2))
        assertEquals(-8f, Dsp.loudness["k:loud"]!![0], 0.05f)
    }

    /** Michelle 13.11. (PUR „Bleib mir“): a quiet beginning raised the gain, the loud part then came boosted. Up slowly now
     *  (0.5 dB/s), down fast, and never so far up that the moment (400 ms) comes out more than 3 dB over the target. */
    @Test
    fun aLoudPartAfterAQuietBeginningIsNotBoosted() {
        Dsp.soundCheck(true)
        Dsp.keys("k:pur", null)
        val p = processor()
        val quiet = tone(-30.0, 12.0)
        val outQ = through(p, quiet)
        fun gain(out: ShortArray, src: ShortArray, s: Double): Double { val i = (s * rate).toInt() * 2; var top = 0; var t = 0
            for (k in i until i + 200) { top = maxOf(top, abs(out[k].toInt())); t = maxOf(t, abs(src[k].toInt())) }
            return 20 * kotlin.math.log10(top.toDouble() / t) }
        assertEquals("slowly up: 0.5 dB a second from 3.4 s", 0.5 * (11.0 - 3.4), gain(outQ, quiet, 11.0), 0.3)
        val loud = tone(-10.0, 3.0, from = quiet.size / 2)
        val outL = through(p, loud)
        // −10 LUFS loud: at most −14 + 3 − (−10) = −1 dB as soon as its first 400 ms block is measured – down 10 dB a second.
        assertTrue("loud part after 1.2 s: ${gain(outL, loud, 1.2)}", gain(outL, loud, 1.2) <= 0.0)
        assertTrue("loud part after 2.9 s: ${gain(outL, loud, 2.9)}", gain(outL, loud, 2.9) <= -0.5)
    }

    @Test
    fun afterTheLimitTheGainHoldsBeforeGoingUp() {
        // Michelle 13.11. (GEIGIX): the limit came and went every second, the gain swayed. Now 3 s without it before going up again.
        Dsp.soundCheck(true)
        Dsp.keys("k:wechsel", null)
        val p = processor()
        through(p, tone(-30.0, 12.0))                          // quiet: slowly up
        through(p, tone(-10.0, 1.0))                           // a loud moment: down
        val after = tone(-30.0, 4.0)
        val out = through(p, after)
        fun gain(s: Double): Double { val i = (s * rate).toInt() * 2; var top = 0; var t = 0
            for (k in i until i + 200) { top = maxOf(top, abs(out[k].toInt())); t = maxOf(t, abs(after[k].toInt())) }
            return 20 * kotlin.math.log10(top.toDouble() / t) }
        assertEquals("held for 3 s", gain(0.8), gain(2.8), 0.05)
        assertTrue("then up again (0.5 dB a second): ${gain(2.8)} → ${gain(3.9)}", gain(3.9) > gain(2.8) + 0.1)
    }

    @Test
    fun aKnownTitleAfterAJumpHasItsValueAtTheFirstSound() {
        Dsp.loudness["k:c"] = floatArrayOf(-10f, 200f)         // −10 LUFS → −4 dB
        Dsp.soundCheck(true)
        Dsp.keys("k:a", "k:b")
        val p = processor()
        through(p, tone(-20.0, 0.5))
        Dsp.sinkFlushed = true; p.flush()                      // „Zurück“ to a known title: the player says it before its first sound
        Dsp.keys("k:c", null)
        val c = tone(-10.0, 0.3)
        val out = through(p, c)
        val f = 10f.pow(-4f / 20f)
        for (i in listOf(2, 3, 40, 401)) assertEquals("sample $i", c[i] * f, out[i].toFloat(), 1.5f)
    }

    @Test
    fun aJumpOntoAnUnknownTitleStartsAtZero() {
        // Michelle 13.11. (0.4.116): „Weiter“ onto an unknown title kept the last one's +3.6 dB.
        Dsp.loudness["k:a"] = floatArrayOf(-20f, 200f)         // +6 dB
        Dsp.soundCheck(true)
        Dsp.keys("k:a", "k:b")
        val p = processor()
        through(p, tone(-20.0, 0.5))
        Dsp.sinkFlushed = true; p.flush()
        Dsp.keys("k:neu", null)
        val c = tone(-20.0, 2.0)
        val out = through(p, c)
        for (i in listOf(2, 3, 401, 90001)) assertEquals("sample $i", c[i].toFloat(), out[i].toFloat(), 1.5f)
    }

    @Test
    fun aJumpAfterTheMeasurementKeepsIt() {
        // Michelle 13.11. (0.4.115): „Weiter“ after 35 s – the output is set up anew, the measurement was lost before it was kept.
        Dsp.keys("k:weiter", "k:next")
        val p = processor()
        through(p, tone(-12.0, 22.0))
        p.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT)); p.flush()
        assertEquals(-12f, Dsp.loudness["k:weiter"]!![0], 0.05f)
    }

    @Test
    fun theKeyIgnoresTheBitRate() {
        assertEquals("acc:42", Loudness.key("s:acc:42:320", "42"))
        assertEquals("acc:42", Loudness.key("d:acc:42", "42"))
        assertEquals("datei:/Musik/a.flac", Loudness.key("datei:/Musik/a.flac", "a"))
    }
}
