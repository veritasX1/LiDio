package io.github.veritasx1.lidio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Card 6e42f66e: the equalizer, balance and analyzer in the audio path. */
class DspTest {
    private val rate = 44100

    /** A stereo sine of `hz` at half scale, through the processor; returns the output's peak per channel. */
    private fun run(hz: Float, seconds: Float = 0.5f): Pair<Int, Int> {
        val processor = WinampProcessor()
        processor.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        val frames = (rate * seconds).toInt()
        val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) { val v = (sin(2 * PI * hz * i / rate) * 16000).toInt().toShort(); input.putShort(v); input.putShort(v) }
        input.flip()
        processor.queueInput(input)
        val out = processor.output
        var l = 0; var r = 0
        var i = 0
        while (out.remaining() >= 4) {
            val a = abs(out.getShort().toInt()); val b = abs(out.getShort().toInt())
            if (i > frames / 2) { l = maxOf(l, a); r = maxOf(r, b) }   // after the filters have settled
            i++
        }
        return l to r
    }

    @Test
    fun flatIsUntouched() {
        Dsp.set(false, 0f, List(10) { 0f }, 0f)
        val (l, r) = run(1000f)
        assertTrue("$l", abs(l - 16000) <= 2); assertEquals(l, r)
    }

    @Test
    fun bandBoostsItsFrequencyOnly() {
        Dsp.set(true, 0f, List(10) { if (it == 4) 6f else 0f }, 0f)       // +6 dB at 1 kHz
        val (boosted, _) = run(1000f)
        assertTrue("1 kHz: $boosted", boosted in 30000..32768)          // ×2
        val (other, _) = run(60f, 1f)
        assertTrue("60 Hz: $other", abs(other - 16000) < 1600)
        Dsp.set(true, -6f, List(10) { 0f }, 0f)
        val (quieter, _) = run(1000f)
        assertTrue("Vorverstärkung −6 dB: $quieter", abs(quieter - 8019) < 60)
    }

    @Test
    fun balanceTurnsOneSideDown() {
        Dsp.set(false, 0f, List(10) { 0f }, 0.5f)
        val (l, r) = run(440f)
        assertTrue("$l / $r", abs(l - 8000) < 10 && abs(r - 16000) <= 2)
    }

    /** Card 437eb092: the boost is louder for every title – without the Winamp-Modus and on top of its preamp – up to 300 %; what
     *  would go over full scale the limiter holds back instead of cutting it off, and the level still knows it. */
    @Test
    fun boostIsLouderAndMayOverdrive() {
        try {
            Dsp.set(false, 0f, List(10) { 0f }, 0f)
            Dsp.boost(1.5f)
            val (l, r) = run(1000f)
            assertTrue("150 %: $l", abs(l - 24000) < 10); assertEquals(l, r)
            Dsp.set(true, -6f, List(10) { 0f }, 0f)                    // Winamp's preamp −6 dB stays its own
            val (both, _) = run(1000f)
            assertTrue("150 % und −6 dB: $both", abs(both - 12028) < 60)
            Dsp.set(false, 0f, List(10) { 0f }, 0f)
            Dsp.boost(2f)
            val (loud, _) = run(1000f)
            assertTrue("200 %: $loud", abs(loud - 32000) < 10)              // just under the limiter: untouched
            Dsp.boost(3.5f)                                                // never past 300 %
            assertEquals(3f, Dsp.boost)
            val (held, _) = run(1000f)
            assertTrue("300 % gehalten: $held", held in 31900..32112)       // 48000 would be too much: held at −0.2 dB
            Dsp.boost(2f)
            run(1000f, 1f)
            assertTrue("Pegel: ${Dsp.level()}", Dsp.level() in 0.97f..1.0f)
            Dsp.set(true, 6f, List(10) { 0f }, 0f)                     // and the preamp +6 dB on top: over full scale
            val (over, _) = run(1000f, 1f)
            assertTrue("gehalten statt abgeschnitten: $over", over in 31900..32112)
            assertTrue("Pegel übersteuert: ${Dsp.level()}", Dsp.level() > 1.9f)
        } finally { Dsp.boost(1f); Dsp.set(false, 0f, List(10) { 0f }, 0f) }
        run(1000f, 1f)
        assertTrue("ohne Boost: ${Dsp.level()}", Dsp.level() in 0.47f..0.5f)
    }

    /** Card 88a28fb0: bass Aus · 1 · 2 · 3 – the lows rise against the mids; without the boost nothing gets louder, with it the bass overdrives. */
    @Test
    fun bassStepsAndRoom() {
        try {
            Dsp.set(false, 0f, List(10) { 0f }, 0f)
            for (level in 1..3) {
                Dsp.bass(level)
                val (low, _) = run(30f, 1f); val (mid, _) = run(1000f)
                val db = 20 * kotlin.math.log10(low.toDouble() / mid)
                assertTrue("Stufe $level: $db dB", abs(db - Dsp.BASS_DB[level]) < 1.0)
                assertTrue("ohne Boost nicht lauter: $low", low <= 16000 + 2)
            }
            Dsp.boost(1f, true)                                            // boost on (at 100 %): no room made, the bass goes over …
            val (over, _) = run(30f, 1f)
            assertTrue("mit Boost: $over", over in 31900..32112)             // … the limiter holds it …
            assertTrue("Pegel zählt den Bass: ${Dsp.level()}", Dsp.level() > 1.5f)   // … and the level knows
        } finally { Dsp.bass(0); Dsp.boost(1f, false) }
    }

    /** Card 437eb092 (Olaf 14.10.): the bass taming – up to 200 % the full bass, at 300 % a third; and the rumble cut. */
    @Test
    fun bassTamedPastTwoHundred() {
        try {
            Dsp.set(false, 0f, List(10) { 0f }, 0f)
            Dsp.bass(3); Dsp.boost(2f, true)
            assertEquals(10f, Dsp.bassDb()); Dsp.bassTame(true); assertEquals(10f, Dsp.bassDb())
            Dsp.boost(2.5f); assertEquals(10f * 2 / 3, Dsp.bassDb(), 0.01f)
            Dsp.boost(3f); assertEquals(10f / 3, Dsp.bassDb(), 0.01f)
            Dsp.boost(3f, false); assertEquals(10f, Dsp.bassDb())          // only with the boost on
            Dsp.bass(0); Dsp.bassTame(false); Dsp.boost(1f, true)
            val (plain, _) = run(25f, 1f)
            Dsp.bassTame(true)
            val (cut, _) = run(25f, 1f)
            assertTrue("Rumpeln: $plain → $cut", cut < plain * 0.55)
            val (mid, _) = run(1000f)
            assertTrue("Mitten bleiben: $mid", abs(mid - 16000) < 100)
        } finally { Dsp.bass(0); Dsp.bassTame(false); Dsp.boost(1f, false) }
    }

    @Test
    fun analyzerShowsTheToneInItsBand() {
        Dsp.set(false, 0f, List(10) { 0f }, 0f)
        run(1000f, 1f)
        val a = Analyzer()
        repeat(3) { a.step(playing = true) }
        val top = a.bars.indices.maxBy { a.bars[it] }
        // 1 kHz on a log scale 40 Hz…16 kHz over 19 bars: bar 10.
        assertEquals(10, top)
        assertTrue(a.bars.joinToString(), a.bars[top] > 12f && a.bars[2] < 4f)
        // Thin bands: 75 bars of one pixel; 1 kHz lands on bar 40.
        val thin = Analyzer(75)
        repeat(3) { thin.step(playing = true) }
        assertEquals(40, thin.bars.indices.maxBy { thin.bars[it] })
        // Stopped: everything falls to the floor.
        repeat(120) { a.step(playing = false) }   // two seconds: peaks hold, then sink
        assertTrue(a.peaks.joinToString(), a.quiet)
        assertArrayEquals(FloatArray(76), a.wave, 0f)
    }
}
