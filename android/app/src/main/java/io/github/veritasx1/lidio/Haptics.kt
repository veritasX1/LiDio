package io.github.veritasx1.lidio

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.exp
import kotlin.math.sqrt

/** Card 483109af (iOS 18 „Music Haptics“: the vibration motor plays the music's beats – for people who hear little or nothing):
 *  LiDio listens to what it plays (Dsp's ring, no microphone), finds the beats in the low end and taps them out, strong beats
 *  stronger. Off from the start; Einstellungen → Musik-Haptik. */
class BeatFinder(private val rate: () -> Int) {
    private var average = 0f
    private var lastBeat = -10_000L

    /** One look at the newest [window] samples at time [now] (ms): the strength 0…1 of a beat there, or null. */
    fun look(window: FloatArray, now: Long): Float? {
        // The low end only (one-pole low pass at 150 Hz): kick and bass carry the beat, cymbals would make it nervous.
        val a = exp(-2.0 * Math.PI * 150.0 / rate()).toFloat()
        var y = 0f
        var sum = 0f
        val from = window.size / 2              // the newer half counts; the older one warms the filter up
        for (i in window.indices) {
            y = (1 - a) * window[i] + a * y
            if (i >= from) sum += y * y
        }
        val energy = sqrt(sum / (window.size - from))
        val beat = average > 0f && energy > average * 1.5f && energy > 0.02f && now - lastBeat >= 120
        average = if (average == 0f) energy else average * 0.94f + energy * 0.06f
        if (!beat) return null
        lastBeat = now
        return ((energy / average - 1f) / 2f).coerceIn(0.25f, 1f)
    }
}

object MusicHaptics {
    private val main = Handler(Looper.getMainLooper())
    private var running = false
    private val buffer = FloatArray(2048)
    private val finder = BeatFinder { Dsp.sampleRate }

    fun available(context: Context): Boolean = vibrator(context)?.hasVibrator() == true

    private fun vibrator(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") (context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)

    /** Follows [playing] every 23 ms while switched on; stops by itself when it is switched off. */
    fun follow(context: Context, playing: () -> Boolean) {
        if (running) return
        val app = context.applicationContext
        val settings = Settings(app)
        val motor = vibrator(app) ?: return
        running = true
        val tick = object : Runnable {
            override fun run() {
                if (!settings.musicHaptics) { running = false; return }
                if (playing()) {
                    val n = (Dsp.sampleRate * 0.046).toInt().coerceIn(256, buffer.size)
                    val window = if (n == buffer.size) Dsp.recent(n, buffer) else Dsp.recent(n)
                    finder.look(window, android.os.SystemClock.uptimeMillis())?.let { strength ->
                        val amp = if (motor.hasAmplitudeControl()) (40 + strength * 215).toInt() else VibrationEffect.DEFAULT_AMPLITUDE
                        motor.vibrate(VibrationEffect.createOneShot((18 + strength * 22).toLong(), amp))
                    }
                }
                main.postDelayed(this, 23)
            }
        }
        main.post(tick)
    }
}
