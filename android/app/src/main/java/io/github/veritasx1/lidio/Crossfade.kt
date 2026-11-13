package io.github.veritasx1.lidio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Card cfbba4ad, point 8 (Apple Music „Überblenden“, 1–12 s): the end of one title and the beginning of the next sound together.
 *
 * One ExoPlayer cannot overlap two titles, so a second one plays the next title's beginning, quietly and without the session
 * (the lock screen, the headphones and the audio focus stay with the main player). The main player plays its title to the end
 * without a break and turns down; at its change of title it jumps to where the second one is and takes over with a short
 * blend, while the second one still sounds – the jump is never heard.
 *
 * Not blended: titles that follow each other on the same album (live albums and classical music go on without a gap, as
 * Apple's Musik does), Wiederholen „Titel“, another speed than 1×, titles shorter than twice the time plus 5 s.
 */
class Crossfade(private val context: Context, private val main: ExoPlayer, private val build: () -> Pair<ExoPlayer, WinampProcessor>) {
    private enum class Phase { Idle, Ready, Fading, Handing }
    private val handler = Handler(Looper.getMainLooper())
    private val settings = Settings(context)
    private var phase = Phase.Idle
    private var other: ExoPlayer? = null
    private var forIndex = C.INDEX_UNSET       // the main player's title the blend belongs to
    private var nextIndex = C.INDEX_UNSET
    private var skipIndex = C.INDEX_UNSET      // a blend given up for this title (paused, jumped) – not again
    private var fadeMs = 6000L
    private var fadeStart = 0L; private var fadeLength = 1L; private var handStart = 0L

    private var ticking = false
    private val tick = object : Runnable {
        override fun run() {
            runCatching { step() }.onFailure { cancel() }
            // Only while it plays or a blend is under way – nothing runs in a paused app.
            ticking = main.isPlaying || phase != Phase.Idle
            if (ticking) handler.postDelayed(this, if (phase == Phase.Idle) 250L else 30L)
        }
    }
    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) { if (!ticking) { ticking = true; handler.post(tick) } }
    }

    fun start() { main.addListener(listener) }
    fun release() { main.removeListener(listener); handler.removeCallbacks(tick); cancel() }

    private fun remaining(): Long {
        val d = main.duration
        return if (d == C.TIME_UNSET || d <= 0) Long.MAX_VALUE else d - main.currentPosition
    }

    private fun eligible(): Boolean {
        if (!settings.crossfade || !main.isPlaying || main.repeatMode == Player.REPEAT_MODE_ONE) return false
        if (main.playbackParameters.speed != 1f) return false
        val next = main.nextMediaItemIndex
        if (next == C.INDEX_UNSET || main.currentMediaItemIndex == skipIndex) return false
        val d = main.duration
        if (d == C.TIME_UNSET || d < fadeMs * 2 + 5000) return false
        return !sameAlbumFollowing(main.currentMediaItem, main.getMediaItemAt(next))
    }

    private fun step() {
        when (phase) {
            Phase.Idle -> {
                fadeMs = settings.crossfadeSeconds * 1000L
                if (skipIndex != C.INDEX_UNSET && main.currentMediaItemIndex != skipIndex) skipIndex = C.INDEX_UNSET   // the next title may blend again
                if (!eligible()) return
                val rem = remaining()
                if (rem > fadeMs + 300 && rem <= fadeMs + 5000) prepare()
            }
            Phase.Ready -> {
                if (main.currentMediaItemIndex != forIndex || main.nextMediaItemIndex != nextIndex || !eligible()) { giveUp(); return }
                val rem = remaining()
                if (rem > fadeMs + 6000) { cancel(); return }            // went back in the title: later again
                if (rem <= fadeMs) { other?.play(); fadeStart = SystemClock.elapsedRealtime(); fadeLength = rem.coerceAtLeast(300); phase = Phase.Fading }
            }
            Phase.Fading -> {
                val o = other ?: return cancel()
                if (!main.playWhenReady) { giveUp(); return }
                when (main.currentMediaItemIndex) {
                    forIndex -> {
                        if (remaining() > fadeMs + 1000) { giveUp(); return }     // went back in the title during the blend
                        val t = ((SystemClock.elapsedRealtime() - fadeStart).toFloat() / fadeLength).coerceIn(0f, 1f)
                        main.volume = cos(t * PI / 2).toFloat(); o.volume = sin(t * PI / 2).toFloat()   // equal power
                    }
                    nextIndex -> {
                        // The main player came to the next title (by itself, or „Weiter“): to where the second one is now.
                        main.volume = 0f; o.volume = 1f
                        main.seekTo(o.currentPosition + 120)
                        handStart = 0L; phase = Phase.Handing
                    }
                    else -> giveUp()
                }
            }
            Phase.Handing -> {
                val o = other ?: return cancel()
                if (main.currentMediaItemIndex != nextIndex || !main.playWhenReady) { giveUp(); return }
                if (!main.isPlaying || main.playbackState != Player.STATE_READY) return
                val now = SystemClock.elapsedRealtime()
                if (handStart == 0L) handStart = now
                val t = ((now - handStart) / 250f).coerceIn(0f, 1f)
                main.volume = t; o.volume = 1f - t
                if (t >= 1f) finish()
            }
        }
    }

    private fun prepare() {
        val next = main.nextMediaItemIndex
        val (p, processor) = build()
        val item = main.getMediaItemAt(next)
        processor.fixedKey = Loudness.key(item)
        p.setMediaItem(item); p.volume = 0f; p.playWhenReady = false; p.prepare()
        other = p; forIndex = main.currentMediaItemIndex; nextIndex = next; phase = Phase.Ready
    }

    /** Paused or jumped elsewhere: the second player goes, the main one is full again – and this title is not blended any more. */
    private fun giveUp() { skipIndex = forIndex; cancel() }

    private fun cancel() {
        // Michelle 13.11. (0.4.113): paused during the blend, the next title still sounded 0.2–0.5 s while stop/release took – silent
        // and paused at once first.
        other?.let { runCatching { it.volume = 0f; it.pause(); it.stop(); it.release() } }
        other = null; main.volume = 1f; phase = Phase.Idle
    }

    private fun finish() {
        other?.let { runCatching { it.stop(); it.release() } }
        other = null; main.volume = 1f; phase = Phase.Idle; skipIndex = C.INDEX_UNSET
    }

    companion object {
        /** Two titles of one album, the second straight after the first (same disc, next number) – they stay gapless. */
        fun sameAlbumFollowing(a: MediaItem?, b: MediaItem?): Boolean {
            val x = a?.let { trackOf(it) } ?: return false
            val y = b?.let { trackOf(it) } ?: return false
            return follows(x, y)
        }
        fun follows(x: Track, y: Track): Boolean {
            if (x.albumId == null || x.albumId != y.albumId) return false
            val n = x.number ?: return false
            return (y.disc ?: 1) == (x.disc ?: 1) && y.number == n + 1 || (y.disc ?: 1) == (x.disc ?: 1) + 1 && y.number == 1
        }
    }
}
