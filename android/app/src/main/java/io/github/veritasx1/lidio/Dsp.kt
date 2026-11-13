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
        Settings(context).let { boost(it.boostNow(), it.boost); bass(it.bass); bassTame(it.bassTame); treble(it.treble); soundCheck(it.soundCheck) }
        Loudness.load(context)
    }

    // --- Card cfbba4ad, point 14 (Apple Music „Lautstärke anpassen“ / Sound Check): every title at the same loudness ---
    /** Off from the start, as in Music on the iPhone. */
    @Volatile var soundCheck = false
        private set
    fun soundCheck(on: Boolean) { soundCheck = on; version++ }
    /** What the titles are brought to (LUFS, as YouTube and most streaming services) and how far LiDio goes for it. */
    const val TARGET_LUFS = -14f
    const val MAX_UP_DB = 6f
    const val MAX_DOWN_DB = -12f
    /** The gain in dB for a title of this loudness. */
    fun soundCheckDb(lufs: Float): Float = if (lufs.isNaN()) 0f else (TARGET_LUFS - lufs).coerceIn(MAX_DOWN_DB, MAX_UP_DB)

    /** Measured loudness per title (key → LUFS and seconds measured), kept by [Loudness]. Read by the audio thread. */
    val loudness = java.util.concurrent.ConcurrentHashMap<String, FloatArray>()
    @Volatile var loudnessChanged = false
    internal fun measured(key: String, lufs: Float, seconds: Float) {
        val old = loudness[key]
        if (old != null && old[1] > seconds + 1f) return            // a longer hearing already knows better (a seek heard only a part)
        loudness[key] = floatArrayOf(lufs, seconds); loudnessChanged = true
    }

    /** Which title plays now and which comes next – told by the player (main thread), read by the processor. */
    @Volatile var nowKey: String? = null
        private set
    @Volatile var nextKey: String? = null
        private set
    @Volatile var keysVersion = 0
        private set
    fun keys(now: String?, next: String?) {
        if (now == nowKey && next == nextKey) return
        nowKey = now; nextKey = next; keysVersion++
    }
    /** Set by [BoundarySink] on the player's thread: the next buffer is the first of the next title (gapless) – or, after a
     *  flush (a seek, a jump to another title), whatever the player says is playing now. */
    internal var boundary = false
    internal var sinkFlushed = false

    /** Michelle 13.11. (the gain sits in the PCM, audio_flinger cannot see it): one line per step under „LiDioLautheit“ –
     *  start, messen (every 5 s while a title is measured), titel (after a seek), ende. Like „LiDioNetz“ only the running number n
     *  (the same as there), never the title. */
    internal fun note(key: String?, step: String, vararg fields: Pair<String, Any?>) {
        runCatching {
            android.util.Log.i("LiDioLautheit", buildString {
                append(step).append(" n=").append(key?.let { NetLog.number(it.substringAfterLast(':')) } ?: 0)   // n as in „LiDioNetz“ (by the title's id)
                fields.forEach { (k, v) -> append(' ').append(k).append('=').append(if (v is Float) String.format(java.util.Locale.ROOT, "%.1f", v) else v ?: "-") }
            })
        }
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
class WinampProcessor(private val main: Boolean = true) : BaseAudioProcessor() {
    /** For the second player of a blend (card cfbba4ad, point 8): its one title, given by [Crossfade]. It neither measures nor
     *  feeds the analyzer – the main player does. */
    @Volatile var fixedKey: String? = null
    private companion object { const val BANDS = 13; const val CEILING = 0.98f; const val RELEASE_S = 0.2 }
    private var channels = 2
    private var rate = 44100
    private var version = -1
    private var gain = 1f
    private var left = 1f; private var right = 1f
    private var active = 0
    private var samples = FloatArray(2)   // one frame, before the limiter
    private var limit = 1f                 // the limiter's gain now (1 = not catching)
    // „Lautstärke anpassen“ (card cfbba4ad, point 14): the title being processed, its loudness so far, the gain for it.
    private val meter = LoudnessMeter()
    private var segKey: String? = null
    private var seenKeys = -1
    private var mayRelabel = true          // since a flush the player's word on what plays counts (a seek to another title)
    private var known = false               // the loudness came from an earlier hearing – no creeping, the gain stands
    private var scDb = 0f; private var scTarget = 0f; private var scLin = 1f
    private var fastStep = 0f
    private var segFrames = 0L; private var nextNote = 0L
    private var ended = true                 // the segment's measurement is kept already (before a reconfiguration)
    private var seenBlocks = -1L
    private var upStep = 0f; private var downStep = 0f
    private var capped = false               // the moment's limit holds the gain down (for the log)
    private var heldUntil = 0L               // no going up before this frame (the limit held the gain down until 3 s ago)
    private var release = 0f              // how much of the way back to 1 it goes per frame
    // Coefficients per band: b0 b1 b2 a1 a2 (normalised); state per band and channel: x1 x2 y1 y2. Band 10 is the bass shelf, 11 the rumble cut of the bass taming.
    private val coef = Array(BANDS) { FloatArray(5) }
    private var state = Array(BANDS) { Array(2) { FloatArray(4) } }

    override fun onConfigure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (format.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(format)
        channels = format.channelCount; rate = format.sampleRate; version = -1
        samples = FloatArray(max(2, channels)); release = (1 - kotlin.math.exp(-1.0 / (RELEASE_S * rate))).toFloat()
        if (main) Dsp.rate(rate)
        // Michelle 13.11. (0.4.115): „Weiter“ after 35 s gave „ende … sekunden=0.0“ – the jump reconfigures the output, and the meter
        // was emptied here before the title's measurement was kept. Kept first now.
        if (main) endSegment()
        meter.configure(rate, channels)
        // dB per frame: 40 dB/s to a known value after a seek; measuring for the first time up slowly (0.5 dB/s), down fast (10 dB/s).
        fastStep = (40.0 / rate).toFloat(); upStep = (0.5 / rate).toFloat(); downStep = (10.0 / rate).toFloat()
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

    /** Where a title begins in what is processed: what was heard of the last one is kept for next time. */
    /** The title's measurement is kept (from 20 s) – once per segment. */
    private fun endSegment() {
        val old = segKey
        if (ended || old == null) return
        ended = true
        val keep = meter.seconds >= 20f
        if (keep) Dsp.measured(old, meter.integrated(), meter.seconds)
        Dsp.note(old, "ende", "lufs" to meter.integrated(), "sekunden" to meter.seconds, "gespeichert" to if (keep) "ja" else "nein",
            "t_ms" to segFrames * 1000 / rate)
    }

    private fun startSegment(key: String?, snap: Boolean = true) {
        endSegment()
        meter.reset(); segKey = key; lookUp(snap)          // after a seek the gain stays where it is (same title, or the player says)
        ended = false; seenBlocks = -1
        segFrames = 0; nextNote = 5L * rate; capped = false; heldUntil = 0L
        Dsp.note(key, if (snap) "start" else "start-nach-sprung", "an" to Dsp.soundCheck, "bekannt" to known,
            "lufs" to segKey?.let { Dsp.loudness[it]?.get(0) }, "gain_db" to scDb, "ziel_db" to scTarget)
    }

    private fun lookUp(snap: Boolean) {
        val l = segKey?.let { Dsp.loudness[it] }
        known = l != null
        if (known || !Dsp.soundCheck) scTarget = if (Dsp.soundCheck && l != null) Dsp.soundCheckDb(l[0]) else 0f
        else if (snap) scTarget = 0f
        if (snap) { scDb = if (known) scTarget else 0f; scLin = 10f.pow(scDb / 20f) }   // the gapless change: at its first sample
    }

    private fun followTitles() {
        if (!main) { if (fixedKey != segKey) { segKey = fixedKey; lookUp(snap = true) }; return }
        if (Dsp.sinkFlushed) { Dsp.sinkFlushed = false; Dsp.boundary = false; startSegment(segKey, snap = false); mayRelabel = true; seenKeys = -1 }
        else if (Dsp.boundary) { Dsp.boundary = false; startSegment(Dsp.nextKey); mayRelabel = false }
        if (Dsp.keysVersion != seenKeys) {
            seenKeys = Dsp.keysVersion
            val k = Dsp.nowKey
            // A segment that began at a flush is whatever the player now plays; one that began at a gapless change keeps its title
            // (the player tells of the change only when it is heard, a buffer later).
            if (k != null && k != segKey && (segKey == null || mayRelabel)) {
                // Michelle 13.11.: back to a known title, its first sound came at the last title's gain and glided from there. The
                // player's word comes before or just after the new title's first sound – its value at once then.
                // Michelle 13.11. (0.4.116): „Weiter“ onto an unknown title kept the last one's gain (+3.6 dB) and went on up. An unknown
                // one starts at 0 dB, as at a natural change of title.
                segKey = k; mayRelabel = false; ended = false; lookUp(snap = segFrames < rate * 3 / 10)
                if (!known) scTarget = 0f
                Dsp.note(k, "titel", "an" to Dsp.soundCheck, "bekannt" to known, "lufs" to Dsp.loudness[k]?.get(0), "gain_db" to scDb, "ziel_db" to scTarget,
                    "t_ms" to segFrames * 1000 / rate)
            }
        }
    }

    /** The gain for the title (1 = none): towards its target – at once at a change of title, slowly while its loudness is measured. */
    private fun known(k: String) = Dsp.loudness.containsKey(k)

    /** After every block: a title heard for the first time goes towards its loudness so far – but never so far up that the moment
     *  now would come out more than 3 dB over the target (Michelle 13.11., PUR „Bleib mir“: a quiet beginning, then the loud part came
     *  boosted by 6 dB). Apple measures ahead and never adjusts while playing; LiDio does that only the first time. */
    private fun soundCheckTarget() {
        if (known || !Dsp.soundCheck || meter.allBlocks == seenBlocks) return
        seenBlocks = meter.allBlocks
        if (meter.seconds < 3f) return
        val short = meter.momentary()
        val free = Dsp.soundCheckDb(meter.integrated())
        val t = if (short.isNaN()) free else min(free, Dsp.TARGET_LUFS + 3f - short)
        // Michelle 13.11. (GEIGIX, quietly mastered): the limit came and went every 0.5–1.5 s, the gain swayed by up to 0.9 dB. Like a
        // limiter's hold: after it held the gain down, up again only when it has not for 3 s.
        if (t < free - 0.05f) heldUntil = segFrames + 3L * rate
        scTarget = if (t > scDb && segFrames < heldUntil) scDb.coerceAtMost(free) else t.coerceIn(Dsp.MAX_DOWN_DB, Dsp.MAX_UP_DB)
        // Michelle 13.11.: a line when the limit begins and ends to hold the gain down, so it can be checked on a fresh title.
        val now = t < free - 0.05f
        if (now != capped) {
            capped = now
            Dsp.note(segKey, if (now) "grenze" else "grenze-ende", "t_ms" to segFrames * 1000 / rate, "moment" to short,
                "lufs" to meter.integrated(), "gain_db" to scDb, "ziel_db" to scTarget, "ohne_grenze_db" to free)
        }
    }

    private fun soundCheckStep() {
        if (!Dsp.soundCheck) scTarget = 0f
        if (scDb == scTarget) return
        val step = if (known || !Dsp.soundCheck) fastStep else if (scDb < scTarget) upStep else downStep
        scDb = if (scDb < scTarget) min(scTarget, scDb + step) else max(scTarget, scDb - step)
        scLin = 10f.pow(scDb / 20f)
    }

    override fun queueInput(input: ByteBuffer) {
        if (version != Dsp.version) { prepare(); if (segKey != null) lookUp(snap = false) }
        followTitles()
        val size = input.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        val src = input.order(ByteOrder.nativeOrder())
        val frames = size / 2 / channels
        val touch = active > 0 || gain != 1f || left != 1f || right != 1f
        for (frame in 0 until frames) {
            var mono = 0f
            var peak = 0f
            soundCheckStep()
            for (ch in 0 until channels) {
                var x = src.getShort().toFloat() / 32768f
                if (main) meter.add(ch, x)
                if (scDb != 0f) x *= scLin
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
            if (main) { meter.endFrame(); segFrames++; if (meter.allBlocks != seenBlocks) soundCheckTarget() }
            // The limiter: down at once to what fits, back up slowly.
            val fits = if (peak > CEILING) CEILING / peak else 1f
            limit = if (fits < limit) fits else min(fits, limit + (1f - limit) * release)
            for (ch in 0 until channels) {
                val x = samples[ch] * limit
                mono += x
                out.putShort((x.coerceIn(-1f, 0.99997f) * 32768f).toInt().toShort())
            }
            if (main) Dsp.hear(mono / channels, peak)
        }
        if (main && segFrames >= nextNote) {
            nextNote = segFrames + 5L * rate
            Dsp.note(segKey, "messen", "t_ms" to segFrames * 1000 / rate, "lufs" to meter.integrated(), "moment" to meter.momentary(), "sekunden" to meter.seconds,
                "gain_db" to scDb, "ziel_db" to scTarget, "bekannt" to known)
        }
        out.flip()
    }
}

/** EBU R 128 / ITU-R BS.1770 integrated loudness of one title, measured as libebur128 does: K-weighting (a high shelf near
 *  1.7 kHz and a high pass at 38 Hz), 400 ms blocks every 100 ms, a gate at −70 LUFS and one 10 LU below their mean. A histogram
 *  of the blocks keeps it small for a title of any length. (Card cfbba4ad, point 14 – the same on Ubuntu, linux/lidio/loudness.py.) */
class LoudnessMeter {
    private companion object { const val BINS = 800; const val FLOOR = -70.0 }   // 0.1 LU per bin, −70…+10 LUFS
    private var channels = 2
    private val f = DoubleArray(10)                          // b0 b1 b2 a1 a2 of the shelf, then of the high pass
    private var z = Array(6) { DoubleArray(8) }               // per channel: x1 x2 y1 y2 of both stages
    private var frameEnergy = 0.0
    private var subFrames = 0; private var subLength = 4410; private var subEnergy = 0.0
    private val subs = DoubleArray(4); private var subCount = 0
    private val energy = DoubleArray(BINS); private val count = IntArray(BINS)
    private var blocks = 0
    private val recent = DoubleArray(30); private var recentCount = 0     // the last 3 s of blocks, gated or not
    /** Every finished block (also below the gate) – to know when something new was measured. */
    var allBlocks = 0L
        private set

    /** Seconds of the title that counted (blocks above −70 LUFS, 0.1 s each). */
    val seconds get() = blocks / 10f

    fun configure(rate: Int, channels: Int) {
        this.channels = channels; subLength = max(1, rate / 10)
        var k = kotlin.math.tan(PI * 1681.974450955533 / rate); val q = 0.7071752369554196
        val vh = 10.0.pow(3.999843853973347 / 20); val vb = vh.pow(0.4996667741545416)
        var a0 = 1 + k / q + k * k
        f[0] = (vh + vb * k / q + k * k) / a0; f[1] = 2 * (k * k - vh) / a0; f[2] = (vh - vb * k / q + k * k) / a0
        f[3] = 2 * (k * k - 1) / a0; f[4] = (1 - k / q + k * k) / a0
        k = kotlin.math.tan(PI * 38.13547087602444 / rate); val q2 = 0.5003270373238773
        a0 = 1 + k / q2 + k * k
        f[5] = 1.0; f[6] = -2.0; f[7] = 1.0; f[8] = 2 * (k * k - 1) / a0; f[9] = (1 - k / q2 + k * k) / a0
        z = Array(max(2, channels)) { DoubleArray(8) }
        reset()
    }

    fun reset() {
        for (s in z) s.fill(0.0)
        frameEnergy = 0.0; subFrames = 0; subEnergy = 0.0; subCount = 0; subs.fill(0.0)
        energy.fill(0.0); count.fill(0); blocks = 0; recent.fill(0.0); recentCount = 0
    }

    /** Loudness of the last 400 ms block (EBU momentary), NaN before the first one. (The 3 s short-term was too slow: a loud part
     *  came boosted for 2 s before it showed.) */
    fun momentary(): Float {
        if (recentCount == 0) return Float.NaN
        return (-0.691 + 10 * kotlin.math.log10(max(recent[(recentCount - 1) % recent.size], 1e-12))).toFloat()
    }

    /** One sample of channel `ch` (−1…1). The LFE (4th of 6) does not count, the surrounds count 1.41 times. */
    fun add(ch: Int, x: Float) {
        if (ch >= z.size || (channels == 6 && ch == 3)) return
        val s = z[ch]
        val y1 = f[0] * x + f[1] * s[0] + f[2] * s[1] - f[3] * s[2] - f[4] * s[3]
        s[1] = s[0]; s[0] = x.toDouble(); s[3] = s[2]; s[2] = y1
        val y2 = f[5] * y1 + f[6] * s[4] + f[7] * s[5] - f[8] * s[6] - f[9] * s[7]
        s[5] = s[4]; s[4] = y1; s[7] = s[6]; s[6] = y2
        frameEnergy += y2 * y2 * (if (channels == 6 && ch >= 4) 1.41 else 1.0)
    }

    fun endFrame() {
        subEnergy += frameEnergy; frameEnergy = 0.0
        if (++subFrames < subLength) return
        subs[subCount and 3] = subEnergy / subLength; subCount++; subEnergy = 0.0; subFrames = 0
        if (subCount < 4) return
        val e = (subs[0] + subs[1] + subs[2] + subs[3]) / 4
        recent[recentCount % recent.size] = e; recentCount++; allBlocks++
        val l = -0.691 + 10 * kotlin.math.log10(max(e, 1e-12))
        if (l < FLOOR) return
        val bin = ((l - FLOOR) * 10).toInt().coerceIn(0, BINS - 1)
        energy[bin] += e; count[bin]++; blocks++
    }

    /** The title's loudness so far in LUFS (NaN while nothing counted). */
    fun integrated(): Float {
        if (blocks == 0) return Float.NaN
        var sum = 0.0
        for (i in 0 until BINS) sum += energy[i]
        val relative = -0.691 + 10 * kotlin.math.log10(sum / blocks) - 10
        val from = ((relative - FLOOR) * 10).toInt().coerceIn(0, BINS - 1)
        var e = 0.0; var n = 0
        for (i in from until BINS) { e += energy[i]; n += count[i] }
        return if (n == 0) Float.NaN else (-0.691 + 10 * kotlin.math.log10(e / n)).toFloat()
    }
}

/** Between the player and its audio output: tells the processor where one title ends and the next begins. The renderer moves its
 *  output offset when the first sample of the next title comes (gapless); a flush is a seek or a jump to another title. All of it
 *  runs on the player's own thread, as the processor does. */
class BoundarySink(sink: androidx.media3.exoplayer.audio.AudioSink) : androidx.media3.exoplayer.audio.ForwardingAudioSink(sink) {
    private var offset = Long.MIN_VALUE
    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        if (offset != Long.MIN_VALUE && outputStreamOffsetUs != offset && !Dsp.sinkFlushed) Dsp.boundary = true
        offset = outputStreamOffsetUs
        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }
    override fun flush() { Dsp.sinkFlushed = true; Dsp.boundary = false; super.flush() }
    override fun reset() { Dsp.sinkFlushed = true; Dsp.boundary = false; offset = Long.MIN_VALUE; super.reset() }
}

/** The measured loudness per title, kept on the phone (a few bytes each; card cfbba4ad, point 14). */
object Loudness {
    private const val MAX = 20_000
    fun load(context: Context) {
        if (Dsp.loudness.isNotEmpty()) return
        val p = context.getSharedPreferences("lautheit", Context.MODE_PRIVATE)
        for ((k, v) in p.all) (v as? String)?.split(';')?.let { s ->
            val l = s.getOrNull(0)?.toFloatOrNull(); val sec = s.getOrNull(1)?.toFloatOrNull()
            if (l != null && sec != null) Dsp.loudness[k] = floatArrayOf(l, sec)
        }
    }
    fun save(context: Context) {
        if (!Dsp.loudnessChanged) return
        Dsp.loudnessChanged = false
        val p = context.getSharedPreferences("lautheit", Context.MODE_PRIVATE)
        val e = p.edit()
        if (Dsp.loudness.size > MAX) { e.clear(); Dsp.loudness.keys.take(Dsp.loudness.size - MAX).forEach { Dsp.loudness.remove(it) } }
        for ((k, v) in Dsp.loudness) e.putString(k, "${v[0]};${v[1]}")
        e.apply()
    }
    /** The title's key: account and id from its cache key („s:<account>:<id>:<kbit>“ while streamed, „d:<account>:<id>“ as a
     *  download), so every quality of it and its download share one value. */
    fun key(item: androidx.media3.common.MediaItem?): String? =
        item?.let { key(it.localConfiguration?.customCacheKey, it.mediaId) }
    fun key(cacheKey: String?, mediaId: String): String? {
        val c = cacheKey ?: return mediaId.ifEmpty { null }
        val parts = c.split(':')
        return if (parts.size >= 3 && parts[0] in setOf("s", "d")) parts[1] + ":" + parts[2] else c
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
