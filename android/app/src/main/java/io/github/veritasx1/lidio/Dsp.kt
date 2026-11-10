package io.github.veritasx1.lidio

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/*
 * Card 6e42f66e: Winamp's equalizer, balance and spectrum – in the player's own audio path, so the analyzer
 * needs no microphone permission (Android's Visualizer would) and the EQ works for every format and server.
 */

/** What the sound is set to, and what the analyzer last heard. Shared between the player and the screen (same process). */
object Dsp {
    val FREQUENCIES = floatArrayOf(60f, 170f, 310f, 600f, 1000f, 3000f, 6000f, 12000f, 14000f, 16000f)

    @Volatile var eqOn = false
    @Volatile var preamp = 0f
    @Volatile var bands = FloatArray(10)
    @Volatile var balance = 0f
    /** Card 437eb092: LiDio's own gain past the phone's 100 % (1…3 = 100…300 %), for every title and without the Winamp-Modus. */
    @Volatile var boost = 1f
        private set
    /** With the boost on, overdriving is allowed; off, the bass makes room for itself (below). */
    @Volatile var boostOn = false
        private set
    /** Card 88a28fb0, like the old Sony car radios' knob: 0 = Aus, 1–3. A low shelf at [BASS_HZ]. */
    @Volatile var bass = 0
        private set
    val BASS_DB = floatArrayOf(0f, 4f, 7f, 10f)
    const val BASS_HZ = 100f
    /** Bumped on every change, so the processor recomputes its filters once. */
    @Volatile var version = 0

    fun boost(factor: Float, on: Boolean = boostOn) { boost = factor.coerceIn(1f, Settings.BOOST_MAX); boostOn = on; version++ }
    fun bass(level: Int) { bass = level.coerceIn(0, 3); version++ }
    /** Card 109573d2 (Olaf: „einen treble knopf … in die andere richtung … den treble entsprechend absenken“): the counterpart of the
     *  bass – only down, a high shelf at [TREBLE_HZ]. A cut takes no headroom, so no level correction. */
    @Volatile var treble = 0
        private set
    val TREBLE_DB = floatArrayOf(0f, -3f, -6f, -9f)
    const val TREBLE_HZ = 7000f
    fun treble(level: Int) { treble = level.coerceIn(0, 3); version++ }
    /** Card 437eb092 (Olaf 14.10.: „ab 200% ein bisschen automatisch den bass herunter regeln“, switchable, off from the start):
     *  with the boost past 200 % the bass shrinks evenly in dB to a third at 300 %, and a low shelf of [RUMBLE_DB] at [RUMBLE_HZ] takes away the
     *  rumble below the speakers' reach, which only eats headroom (the same on Ubuntu). */
    @Volatile var bassTame = false
        private set
    const val RUMBLE_HZ = 38f
    const val RUMBLE_DB = -12f
    fun bassTame(on: Boolean) { bassTame = on; version++ }
    /** The bass in dB now – full up to 200 %, a third at 300 % when [bassTame] is on and the boost too. */
    fun bassDb(): Float {
        val full = BASS_DB[bass]
        if (!bassTame || !boostOn || boost <= 2f) return full
        return full * (1f - (boost - 2f).coerceAtMost(1f) * 2f / 3f)
    }

    fun set(eqOn: Boolean, preamp: Float, bands: List<Float>, balance: Float) {
        this.eqOn = eqOn; this.preamp = preamp; this.bands = bands.toFloatArray(); this.balance = balance; version++
    }

    /** The player may start before any screen: it reads the stored settings itself. */
    fun load(context: Context) {
        val p = context.getSharedPreferences("winamp", Context.MODE_PRIVATE)
        // Winamp-Modus off (card f9a9581e): its equalizer and balance must not colour the sound unseen.
        val mode = WinampSettings.modeAtStart(p)
        set(mode && p.getBoolean("eqAn", false), p.getFloat("pre", 0f), (0 until 10).map { p.getFloat("b$it", 0f) }, if (mode) p.getFloat("balance", 0f) else 0f)
        Settings(context).let { boost(it.boostNow(), it.boost); bass(it.bass); bassTame(it.bassTame); treble(it.treble) }
    }

    // --- what was heard: a mono ring, written by the audio thread, read by the screen ---
    private const val RING = 1 shl 15
    private val ring = FloatArray(RING)
    /** The loudest channel per frame before clipping (1 = full scale) – for the level meter and the boost's glow (card 437eb092). */
    private val loud = FloatArray(RING)
    @Volatile private var written = 0L
    @Volatile var sampleRate = 44100
        private set

    internal fun hear(sample: Float, peak: Float = kotlin.math.abs(sample)) {
        val at = (written and (RING - 1).toLong()).toInt(); ring[at] = sample; loud[at] = peak; written++
    }
    internal fun rate(r: Int) { sampleRate = r }

    /** The audio is processed ahead of what's heard by about the sink's buffer (Media3: 250 ms for PCM). */
    private const val AHEAD_SECONDS = 0.25

    /** The peak of what is being heard now, over the last `seconds` (> 1: it is overdriving, the sink clips it). */
    fun level(seconds: Double = 1.0 / 30): Float {
        val end = written - (AHEAD_SECONDS * sampleRate).toLong()
        val n = (seconds * sampleRate).toInt().coerceIn(1, RING / 2)
        var top = 0f
        for (i in 0 until n) {
            val at = end - n + i
            if (at >= 0 && written - at <= RING) top = max(top, loud[(at and (RING - 1).toLong()).toInt()])
        }
        return top
    }

    /** The last `n` samples that are being heard now (oldest first). */
    fun recent(n: Int, out: FloatArray = FloatArray(n)): FloatArray {
        val end = written - (AHEAD_SECONDS * sampleRate).toLong()
        for (i in 0 until n) {
            val at = end - n + i
            out[i] = if (at < 0 || written - at > RING) 0f else ring[(at and (RING - 1).toLong()).toInt()]
        }
        return out
    }
}

/** RBJ peaking filters (one per band and channel), preamp, boost, balance – on 16-bit PCM, as Media3 hands it to processors.
 *  What would go past full scale is caught by a soft limiter (card 437eb092, Olaf 14.10.: „gefühlt ist der boost nicht 200%“):
 *  the hard clip only cut the peaks, so loud masters grew rougher, not louder. The limiter turns the whole frame down at once
 *  and comes back up over [RELEASE_S] – louder instead of scratchier. The level still counts what it caught, so the glow shows it. */
class WinampProcessor : BaseAudioProcessor() {
    private companion object { const val BANDS = 13; const val CEILING = 0.98f; const val RELEASE_S = 0.2 }
    private var channels = 2
    private var rate = 44100
    private var version = -1
    private var gain = 1f
    private var left = 1f; private var right = 1f
    private var active = 0
    private var samples = FloatArray(2)   // one frame, before the limiter
    private var limit = 1f                 // the limiter's gain now (1 = not catching)
    private var release = 0f              // how much of the way back to 1 it goes per frame
    // Coefficients per band: b0 b1 b2 a1 a2 (normalised); state per band and channel: x1 x2 y1 y2. Band 10 is the bass shelf, 11 the rumble cut of the bass taming.
    private val coef = Array(BANDS) { FloatArray(5) }
    private var state = Array(BANDS) { Array(2) { FloatArray(4) } }

    override fun onConfigure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (format.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(format)
        channels = format.channelCount; rate = format.sampleRate; version = -1
        samples = FloatArray(max(2, channels)); release = (1 - kotlin.math.exp(-1.0 / (RELEASE_S * rate))).toFloat()
        Dsp.rate(rate)
        return format
    }

    override fun onFlush() { state = Array(BANDS) { Array(max(2, channels)) { FloatArray(4) } }; limit = 1f }

    private fun prepare() {
        version = Dsp.version
        val bands = Dsp.bands
        active = 0
        if (Dsp.eqOn) for (i in 0 until 10) {
            val f = Dsp.FREQUENCIES[i]
            if (f >= rate * 0.45f || bands[i] == 0f) { coef[i][0] = Float.NaN; continue }
            // Peaking EQ, Q 1.4 – Winamp's bands sit close at the top (12k, 14k, 16k).
            val a = 10.0.pow(bands[i] / 40.0); val w = 2 * PI * f / rate; val alpha = sin(w) / (2 * 1.4)
            val a0 = 1 + alpha / a
            coef[i][0] = ((1 + alpha * a) / a0).toFloat(); coef[i][1] = (-2 * cos(w) / a0).toFloat(); coef[i][2] = ((1 - alpha * a) / a0).toFloat()
            coef[i][3] = (-2 * cos(w) / a0).toFloat(); coef[i][4] = ((1 - alpha / a) / a0).toFloat()
            active++
        } else for (i in 0 until 10) coef[i][0] = Float.NaN
        // Bass (card 88a28fb0): RBJ low shelf, slope 1 – no bump, at most +G dB. Without the boost everything goes down by G,
        // so it never overdrives; with it, overdriving is allowed and the level meter counts the bass.
        val g = Dsp.bassDb()
        shelf(10, g, Dsp.BASS_HZ)
        shelf(11, if (Dsp.bassTame && Dsp.boostOn) Dsp.RUMBLE_DB else 0f, Dsp.RUMBLE_HZ)
        highShelf(12, Dsp.TREBLE_DB[Dsp.treble], Dsp.TREBLE_HZ)
        gain = (if (Dsp.eqOn) 10f.pow(Dsp.preamp / 20f) else 1f) * Dsp.boost * (if (Dsp.boostOn) 1f else 10f.pow(-g / 20f))
        val b = Dsp.balance
        left = min(1f, 1f - b); right = min(1f, 1f + b)
        if (state[0].size < channels) state = Array(BANDS) { Array(max(2, channels)) { FloatArray(4) } }
    }

    /** RBJ high shelf, slope 1 – `db` above `hz` (card 109573d2, the treble cut; 0 dB: the band is skipped). */
    private fun highShelf(i: Int, db: Float, hz: Float) {
        if (db == 0f || hz >= rate * 0.45f) { coef[i][0] = Float.NaN; return }
        val a = 10.0.pow(db / 40.0); val w = 2 * PI * hz / rate; val c = cos(w); val alpha = sin(w) / 2 * kotlin.math.sqrt(2.0)
        val r = 2 * kotlin.math.sqrt(a) * alpha
        val a0 = (a + 1) - (a - 1) * c + r
        coef[i][0] = (a * ((a + 1) + (a - 1) * c + r) / a0).toFloat(); coef[i][1] = (-2 * a * ((a - 1) + (a + 1) * c) / a0).toFloat()
        coef[i][2] = (a * ((a + 1) + (a - 1) * c - r) / a0).toFloat()
        coef[i][3] = (2 * ((a - 1) - (a + 1) * c) / a0).toFloat(); coef[i][4] = (((a + 1) - (a - 1) * c - r) / a0).toFloat()
        active++
    }

    /** RBJ low shelf, slope 1 – no bump, `db` below `hz` (0 dB: the band is skipped). */
    private fun shelf(i: Int, db: Float, hz: Float) {
        if (db == 0f) { coef[i][0] = Float.NaN; return }
        val a = 10.0.pow(db / 40.0); val w = 2 * PI * hz / rate; val c = cos(w); val alpha = sin(w) / 2 * kotlin.math.sqrt(2.0)
        val r = 2 * kotlin.math.sqrt(a) * alpha
        val a0 = (a + 1) + (a - 1) * c + r
        coef[i][0] = (a * ((a + 1) - (a - 1) * c + r) / a0).toFloat(); coef[i][1] = (2 * a * ((a - 1) - (a + 1) * c) / a0).toFloat()
        coef[i][2] = (a * ((a + 1) - (a - 1) * c - r) / a0).toFloat()
        coef[i][3] = (-2 * ((a - 1) + (a + 1) * c) / a0).toFloat(); coef[i][4] = (((a + 1) + (a - 1) * c - r) / a0).toFloat()
        active++
    }

    override fun queueInput(input: ByteBuffer) {
        if (version != Dsp.version) prepare()
        val size = input.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        val src = input.order(ByteOrder.nativeOrder())
        val frames = size / 2 / channels
        val touch = active > 0 || gain != 1f || left != 1f || right != 1f
        for (frame in 0 until frames) {
            var mono = 0f
            var peak = 0f
            for (ch in 0 until channels) {
                var x = src.getShort().toFloat() / 32768f
                if (touch) {
                    if (ch < 2) for (i in 0 until BANDS) {
                        val c = coef[i]; if (c[0].isNaN()) continue
                        val s = state[i][ch]
                        val y = c[0] * x + c[1] * s[0] + c[2] * s[1] - c[3] * s[2] - c[4] * s[3]
                        s[1] = s[0]; s[0] = x; s[3] = s[2]; s[2] = y; x = y
                    }
                    x *= gain * (if (channels >= 2 && ch == 0) left else if (channels >= 2 && ch == 1) right else 1f)
                }
                samples[ch] = x
                peak = max(peak, kotlin.math.abs(x))
            }
            // The limiter: down at once to what fits, back up slowly.
            val fits = if (peak > CEILING) CEILING / peak else 1f
            limit = if (fits < limit) fits else min(fits, limit + (1f - limit) * release)
            for (ch in 0 until channels) {
                val x = samples[ch] * limit
                mono += x
                out.putShort((x.coerceIn(-1f, 0.99997f) * 32768f).toInt().toShort())
            }
            Dsp.hear(mono / channels, peak)
        }
        out.flip()
    }
}

/** Winamp's analyzer over 76 × 16 – 19 thick or 75 thin bars, with falling peaks – and its oscilloscope. */
class Analyzer(private val count: Int = 19) {
    private val n = 2048   // 21.5 Hz per bin at 44.1 kHz: enough for 75 thin bars down low
    private val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / (n - 1))).toFloat() }
    private val re = FloatArray(n); private val im = FloatArray(n)
    private val samples = FloatArray(n)
    val bars = FloatArray(count)       // 0…16 pixels
    val peaks = FloatArray(count)
    private val peakHold = IntArray(count)
    val wave = FloatArray(76)          // −1…1

    /** One frame: `playing` false lets everything fall to the floor, as when Winamp stops. */
    fun step(playing: Boolean) {
        val target = FloatArray(count)
        if (playing) {
            Dsp.recent(n, samples)
            for (i in 0 until n) { re[i] = samples[i] * window[i]; im[i] = 0f }
            fft(re, im)
            val rate = Dsp.sampleRate.toFloat()
            // Bands spaced logarithmically from 40 Hz to 16 kHz, as Winamp's analyzer looks.
            for (b in 0 until count) {
                val lo = 40.0 * (16000.0 / 40.0).pow(b.toDouble() / count); val hi = 40.0 * (16000.0 / 40.0).pow((b + 1.0) / count)
                val k0 = max(1, (lo / rate * n).toInt()); val k1 = max(k0 + 1, min(n / 2, (hi / rate * n).toInt()))
                var m = 0f
                for (k in k0 until k1) m = max(m, hypot(re[k], im[k]))
                val db = 20 * ln(max(m, 1e-6f)) / ln(10f)          // full-scale sine ≈ +48 dB here
                target[b] = ((db + 12f) / 54f * 16f).coerceIn(0f, 16f)
            }
            val step = n / 76
            for (i in 0 until 76) wave[i] = samples[n - 76 * step + i * step].coerceIn(-1f, 1f)
        } else wave.fill(0f)
        for (b in 0 until count) {
            // Bars jump up and fall back gently; peaks hold, then drop.
            bars[b] = if (target[b] > bars[b]) target[b] else max(target[b], bars[b] - 0.9f)
            if (bars[b] >= peaks[b]) { peaks[b] = bars[b]; peakHold[b] = 18 }
            else if (peakHold[b] > 0) peakHold[b]--
            else peaks[b] = max(0f, peaks[b] - 0.35f)
        }
    }

    val quiet get() = bars.all { it < 0.05f } && peaks.all { it < 0.05f }

    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
