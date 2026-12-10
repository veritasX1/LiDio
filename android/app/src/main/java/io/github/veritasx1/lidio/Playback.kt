package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken

/** Plays in the background: ExoPlayer in a MediaSessionService – Android shows its controls on the lock screen and in
 *  the notification, headphones and Bluetooth buttons work, other apps' sound pauses LiDio (audio focus). */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var crossfade: Crossfade? = null
    private var lockReceiver: android.content.BroadcastReceiver? = null

    override fun onCreate() {
        super.onCreate()
        // The phone's own decoders first, FFmpeg's (AC3, DTS, TrueHD, ALAC …) where the phone has none.
        // Winamp's EQ, balance and analyzer sit in the audio path (card 6e42f66e).
        Dsp.load(this)
        Radio.init(this)
        val player = buildPlayer(null, focus = true)
        // Card cfbba4ad, point 8: „Überblenden“ with a second, quiet player for the next title's beginning.
        crossfade = Crossfade(this, player) {
            val processor = WinampProcessor(main = false)
            buildPlayer(processor, focus = false) to processor
        }.also { it.start() }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        sessionFor(player, open)
    }

    /** The player – the main one (`second` null: its processor follows the titles, the audio focus is its own), or the second one
     *  of a blend. */
    private fun buildPlayer(second: WinampProcessor?, focus: Boolean): ExoPlayer {
        val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: android.content.Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink {
                val sink = androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(second ?: WinampProcessor()))
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
                // BoundarySink: where one title ends and the next begins, for „Lautstärke anpassen“ (card cfbba4ad).
                return if (second == null) BoundarySink(sink) else sink
            }
        }
            .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        return ExoPlayer.Builder(this, renderers)
            // Downloads and heard titles first, the server only for what isn't stored (card 3).
            // Card af556d77: radio stations past the caches (a live stream is no file to keep), their own User-Agent.
            .setMediaSourceFactory(RadioSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(Offline.playerSource(this)),
                androidx.media3.exoplayer.source.DefaultMediaSourceFactory(RadioLive.source())))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), focus)
            .setHandleAudioBecomingNoisy(focus)   // headphones out → pause, like the iPhone
            .setWakeMode(C.WAKE_MODE_NETWORK)
            // Card c16e4957: the lock screen's and the headphones' ±15 s for podcasts and audio books.
            .setSeekBackIncrementMs(SKIP_MS).setSeekForwardIncrementMs(SKIP_MS)
            // Olaf 05.10.2026 "blitzschnell": start after half a second of sound instead of ExoPlayer's 2.5 s – the rest
            // keeps coming while it plays; after a stall 1.5 s, so it does not stutter on.
            .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder()
                // Card 567ef35c: 250 ms (Michelle: from the address to the sound always ~0.9 s, half a second of it this buffer).
                .setBufferDurationsMs(15_000, 60_000, 250, 1_500).build())
            .build()
            // The next title's first seconds are fetched ahead, so "Weiter" and the change of title sound at once.
            .apply { if (focus) preloadConfiguration = ExoPlayer.PreloadConfiguration(10_000_000L) }
    }

    private fun sessionFor(player: ExoPlayer, open: PendingIntent) {
        // Olaf 12.11.2026: „man soll die app von bluetooth kopfhörern aus steuern können“ – also after a pause, after the service
        // ended or the phone started anew: Play on the headphones brings back the last queue at its place (Apple Music does so),
        // instead of handing the button to another player.
        // Card c16e4957: with a podcast episode or audio book, „next“/„previous“ from outside the app (notification, lock screen,
        // headphones, car) jump 15 s like Apple Podcasts; the lock screen shows ⟲15 / 15⟳ instead of ⏮ / ⏭. Music as before.
        fun spoken() = player.currentMediaItem?.mediaId?.let { Spoken.isSpoken(this, it) } == true
        // Card 444f277b: as far as set (10–60 s), read at each press – the settings may change while the service runs.
        val settings = Settings(this)
        val shown = object : androidx.media3.common.ForwardingPlayer(player) {
            private fun by(ms: Long) { val end = player.duration.takeIf { it > 0 }?.let { (it - 500).coerceAtLeast(0) } ?: Long.MAX_VALUE
                player.seekTo((player.currentPosition + ms).coerceIn(0L, end)) }
            override fun seekForward() = by(settings.skipForward * 1000L)
            override fun seekBack() = by(-settings.skipBack * 1000L)
            override fun getSeekForwardIncrement() = settings.skipForward * 1000L
            override fun getSeekBackIncrement() = settings.skipBack * 1000L
            // Card af556d77: a station paused lets go of its stream (no data for nothing); Play is live again, not where it stopped.
            override fun pause() { super.pause(); if (Radio.isRadio(player.currentMediaItem)) player.stop() }
            override fun play() {
                if (Radio.isRadio(player.currentMediaItem) && player.playbackState == Player.STATE_IDLE) { live.reset(); player.prepare() }
                super.play()
            }
            override fun seekToNext() { if (spoken()) seekForward() else super.seekToNext() }
            override fun seekToPrevious() { if (spoken()) seekBack() else super.seekToPrevious() }
        }
        jump = { forward -> if (forward) shown.seekForward() else shown.seekBack() }
        live = RadioLive(this, player)
        SleepTimer.player = player
        session = MediaSession.Builder(this, shown).setSessionActivity(open).setCallback(object : MediaSession.Callback {
            // Michelle 26.11. (c16e4957): with one episode in the queue there is no „next“ – the session dropped the headphones'
            // NEXT (also the double press). For spoken word both keys are taken here before that check: 15 s ahead / back.
            override fun onMediaButtonEvent(session: MediaSession, controller: MediaSession.ControllerInfo, intent: Intent): Boolean {
                val key = androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
                    ?: return false
                if (!spoken()) return false
                val forward = when (key.keyCode) {
                    android.view.KeyEvent.KEYCODE_MEDIA_NEXT, android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> true
                    android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS, android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> false
                    else -> return false
                }
                if (key.action == android.view.KeyEvent.ACTION_DOWN && key.repeatCount == 0) jump(forward)
                return true
            }
            override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo) =
                com.google.common.util.concurrent.Futures.immediateFuture(Resume.load(this@PlaybackService)
                    ?: MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L))
        }).build()
        // Winamp on the lock screen (when switched on): screen off while playing → LockActivity over the lock.
        lockReceiver = LockScreen.receiver { player.isPlaying }
        registerReceiver(lockReceiver, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF))
        // Card 483109af: Music Haptics follows the playing when it is switched on (it stops itself when switched off).
        MusicHaptics.follow(this) { player.isPlaying }
        player.addListener(object : Player.Listener {
            /** The title playing until the last change (card b9812a3d). */
            var before: MediaItem? = player.currentMediaItem
            // „Lautstärke anpassen“: the processor learns what plays now and what comes next (the next one gapless, at its first sample).
            override fun onEvents(p: Player, events: Player.Events) {
                val next = p.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let { p.getMediaItemAt(it) }
                Dsp.keys(Loudness.key(p.currentMediaItem), Loudness.key(next))
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) MusicHaptics.follow(this@PlaybackService) { player.isPlaying }
                else { Resume.save(this@PlaybackService, player); Loudness.save(this@PlaybackService)   // paused: the place to come back to
                    Spoken.paused(this@PlaybackService, player.currentMediaItem, player.currentPosition)
                    SleepTimer.paused(player) }
                buttons(spoken())     // the jump may have been set anew meanwhile
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                live.changed(item)
                // Card b9812a3d: the episode before ran to its end by itself – heard.
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) Spoken.ended(this@PlaybackService, before)
                before = item
                item?.let { Played.note(this@PlaybackService, it); Offline.keep(this@PlaybackService, it) }
                buttons(spoken())
                Resume.save(this@PlaybackService, player)
                Loudness.save(this@PlaybackService)
            }
        })
        buttons(spoken())
    }

    private var jump: (Boolean) -> Unit = {}
    private lateinit var live: RadioLive
    private var spokenButtons: Triple<Boolean, Int, Int>? = null
    /** The lock screen's buttons beside play: ⟲N / N⟳ for spoken word (as far as set), the default ⏮ / ⏭ for music. */
    private fun buttons(spoken: Boolean) {
        val settings = Settings(this)
        val now = Triple(spoken, settings.skipBack, settings.skipForward)
        if (spokenButtons == now) return
        spokenButtons = now
        val s = session ?: return
        val back = when (now.second) { 10 -> CommandButton.ICON_SKIP_BACK_10; 15 -> CommandButton.ICON_SKIP_BACK_15; 30 -> CommandButton.ICON_SKIP_BACK_30; else -> CommandButton.ICON_SKIP_BACK }
        val ahead = when (now.third) { 10 -> CommandButton.ICON_SKIP_FORWARD_10; 15 -> CommandButton.ICON_SKIP_FORWARD_15; 30 -> CommandButton.ICON_SKIP_FORWARD_30; else -> CommandButton.ICON_SKIP_FORWARD }
        s.setMediaButtonPreferences(if (!spoken) emptyList() else listOf(
            CommandButton.Builder(back).setPlayerCommand(Player.COMMAND_SEEK_BACK).setDisplayName(tr("{n} Sekunden zurück", "n" to now.second))
                .setSlots(CommandButton.SLOT_BACK).build(),
            CommandButton.Builder(ahead).setPlayerCommand(Player.COMMAND_SEEK_FORWARD).setDisplayName(tr("{n} Sekunden vor", "n" to now.third))
                .setSlots(CommandButton.SLOT_FORWARD).build()))
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiped away from the recent apps while paused: stop entirely (nothing left running). */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        player?.let { Resume.save(this, it) }          // Michelle 12.11.: the place, before the service goes
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        if (::live.isInitialized) live.release()
        SleepTimer.off(); SleepTimer.player = null
        crossfade?.release(); crossfade = null
        session?.player?.let { Resume.save(this, it) }
        Loudness.save(this)
        lockReceiver?.let { runCatching { unregisterReceiver(it) } }
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}

/** Card c16e4957: 15 s, like Apple Podcasts and Apple Books. */
const val SKIP_MS = 15_000L

/** Card c16e4957: the sleep timer of Apple Podcasts – pauses after some minutes or at the end of the episode. It sits with the
 *  service's player, so it runs on with the app closed. */
object SleepTimer {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    internal var player: androidx.media3.exoplayer.ExoPlayer? = null
    /** When it pauses (wall clock), 0 when off or at the end of the episode. */
    var until by mutableLongStateOf(0L)
        private set
    var endOfEpisode by mutableStateOf(false)
        private set
    val on get() = until > 0L || endOfEpisode || chapterEnd > 0L
    private val stop = Runnable { player?.pause(); until = 0L }

    fun minutes(n: Int) {
        off()
        until = System.currentTimeMillis() + n * 60_000L
        main.postDelayed(stop, n * 60_000L)
    }
    fun atEnd() { off(); endOfEpisode = true; player?.pauseAtEndOfMediaItems = true }
    /** Card 675bbc17 (Apple Books „Ende des Kapitels“): pauses when the place reaches the chapter's end – seeks and speed included. */
    var chapterEnd by mutableLongStateOf(0L)
        private set
    private val watch = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (chapterEnd <= 0L) return
            if (p.currentPosition >= chapterEnd - 250L) { p.pause(); chapterEnd = 0L; return }
            main.postDelayed(this, 400L)
        }
    }
    fun atChapterEnd(endMs: Long) { off(); chapterEnd = endMs; main.post(watch) }
    fun off() {
        main.removeCallbacks(watch); chapterEnd = 0L
        main.removeCallbacks(stop); until = 0L
        if (endOfEpisode) { endOfEpisode = false; player?.pauseAtEndOfMediaItems = false }
    }
    /** The player paused: at the end of the episode the timer has done its work. */
    internal fun paused(p: Player) {
        if (endOfEpisode && p.duration > 0 && p.currentPosition >= p.duration - 1_500L) off()
    }
}

/** The title carried in a player item (see Playback.item). */
/** The title a MediaItem carries. Its path travels too – a title from the internet is played from there again (History). */
fun trackOf(item: MediaItem): Track? = item.mediaMetadata.extras?.getString("track")?.let {
    runCatching { org.json.JSONObject(it).let { j -> Index.decode(j).copy(path = j.optString("path").ifEmpty { null }) } }.getOrNull() }

/** Remembers which server a playing track belongs to, so the service can report "played" (scrobble). */
object Played {
    var server: MusicServer? = null
    /** The listening user – a file's cache key ("datei:…") does not name one (History, card „Zuletzt gehört“). */
    var account: String = ""
    fun note(context: Context, item: MediaItem) {
        // Card af556d77: a station is no title – „Zuletzt gehört“ of the radio has it, the server is not told.
        if (Radio.isRadio(item)) { Radio.stationOf(item)?.let { Radio.heard(context, it) }; return }
        // Card 37c2cccc: a recording of the radio is the phone's own file – no server to tell.
        if (item.mediaId.startsWith(RadioRecorder.PREFIX)) return
        val track = trackOf(item) ?: return
        // The cache key "s:<account>:<id>:…" / "d:<account>:<id>" names the user who is listening. (How long a copy stays on the
        // phone counts from the last hearing – that is housekeeping on the phone, not a history, so it stays with „Hörverlauf“ off.)
        item.localConfiguration?.customCacheKey?.split(":")?.getOrNull(1)?.let { Keep.heard(context, it, track.id) }
        // Card b9812a3d: an episode or chapter is not music – not in „Zuletzt gehört“, and heard only once it ran to its end.
        if (Spoken.isSpoken(context, track.id)) return
        if (!Settings(context).useHistory) return
        val who = item.localConfiguration?.customCacheKey?.split(":")?.takeIf { it.size > 2 && it[0] in setOf("s", "d") }?.get(1) ?: account
        History.note(context, who, track)
        val server = server ?: return
        Thread { server.played(track) }.start()
    }
}

/** The app's side of playback: a MediaController with the state the screens show. */
class Playback(private val context: Context) {
    val settings = Settings(context)
    /** The account in use – part of every title's cache key (the same title id on two servers is not the same file). */
    var accountId = ""
    var controller: MediaController? by mutableStateOf(null)
        private set
    var current by mutableStateOf<Track?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    /** Card 483109af (iOS: voice messages 1×–2× by a long press on play – for spoken word and podcasts): the playing speed; the
     *  pitch stays (Media3 keeps it). Back to 1× with a tap on the small „1,5×“ under the buttons. */
    var speed by mutableStateOf(1f)
        private set
    /** Card c16e4957: a podcast episode or audio book plays – ±15 s instead of title back/next, its own speed, the sleep timer. */
    var spoken by mutableStateOf(false)
        private set
    /** Card 444f277b: how far ⟲ / ⟳ jump (seconds), as set. */
    var skipBack by mutableIntStateOf(settings.skipBack)
        private set
    var skipForward by mutableIntStateOf(settings.skipForward)
        private set
    fun changeSkip(back: Int? = null, forward: Int? = null) {
        back?.let { skipBack = it; settings.skipBack = it }; forward?.let { skipForward = it; settings.skipForward = it }
    }
    fun jump(forward: Boolean) = skip(if (forward) skipForward * 1000L else -skipBack * 1000L)
    private var musicSpeed = 1f
    var buffering by mutableStateOf(false)
        private set
    /** Card 567ef35c: the internet title (its id) being fetched – from the tap until its first sound – and, when it went wrong
     *  or took too long, why (shown instead of spinning on, with "Erneut versuchen"). */
    var loading by mutableStateOf<String?>(null)
        private set
    var loadFailed by mutableStateOf<NetReason?>(null)
    /** Failures in a row without a sound between (the chain stops at two – Michelle 12.11.). */
    private var failedRun = 0
        private set
    private var loadSince = 0L
    /** The title that has sounded – a later stall of it (the network changed) is no tap and shows no indicator. */
    private var sounded: String? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    init { NetLog.init(context); Variant.prewarm(); Radio.init(context) }

    private fun netPage(c: MediaController, i: Int): String? =
        if (i !in 0 until c.mediaItemCount) null
        else c.getMediaItemAt(i).localConfiguration?.uri?.takeIf { it.scheme == NetStream.scheme }?.let(NetStream::page)

    /** The title now in turn is from the internet: the indicator shows at once (in the same frame as the tap). */
    private fun expectSound(c: MediaController) {
        sounded = null
        val i = c.currentMediaItemIndex
        val page = netPage(c, i) ?: run { loading = null; loadFailed = null; return }
        val id = c.getMediaItemAt(i).mediaId
        if (loading == id && loadFailed == null) return
        loading = id; loadFailed = null
        val since = android.os.SystemClock.elapsedRealtime().also { loadSince = it }
        NetLog.tap(page)
        NetStream.startNow(context, page)
        // No endless spinning: after 10 s on WLAN, 15 s on mobile data the reason shows (the player keeps trying behind it).
        main.postDelayed({ if (loading == id && loadSince == since && loadFailed == null) loadFailed = NetReason.Timeout },
            if (settings.unmetered()) 10_000L else 15_000L)
    }

    /** "Erneut versuchen" under a failed internet title. */
    fun retry() {
        val c = controller ?: return
        loading = null; loadFailed = null
        netPage(c, c.currentMediaItemIndex)?.let { NetStream.forget(context, it) }
        expectSound(c)
        c.prepare(); c.play(); refresh()
    }

    /** The next titles of the queue are found ahead once the current one sounds – 3, on WLAN and mobile data alike. */
    private fun prefetchNext(c: MediaController) {
        val n = 3
        val ci = c.currentMediaItemIndex
        val next = if (c.shuffleModeEnabled) listOf(c.nextMediaItemIndex) else (1..n).map { ci + it }
        NetStream.prefetch(context, next.mapNotNull { netPage(c, it) })
    }
    var position by mutableLongStateOf(0L)
    var length by mutableLongStateOf(0L)
        private set
    var queue by mutableStateOf<List<Track>>(emptyList())
        private set
    var index by mutableIntStateOf(0)
        private set
    var shuffle by mutableStateOf(false)
        private set
    var repeat by mutableIntStateOf(Player.REPEAT_MODE_OFF)
        private set
    /** The slider's value: the phone's volume times LiDio's boost – 0…1, with the boost on up to 2 (card 437eb092). */
    var volume by mutableFloatStateOf(1f)
    var boost by mutableStateOf(settings.boost)
        private set
    val maxVolume get() = if (boost) Settings.BOOST_MAX else 1f
    /** The level under the volume slider – a setting, off from the start (Olaf: „sowas gefällt nicht jedem“). */
    var meter by mutableStateOf(settings.meter)
    /** Titles Autoplay added (shown under "Autoplay" in the queue, like iOS). */
    val autoplayed = androidx.compose.runtime.mutableStateListOf<String>()
    var autoplay by mutableStateOf(settings.autoplay)
        private set
    /** ★ changed in this session (the server's answer may come later). */
    val favorites = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()
    private var autoplayFor: String? = null
    var error by mutableStateOf<String?>(null)

    private val tracks = mutableMapOf<String, Track>()

    /** Titles that failed to play from the internet this session (card 2c35cd98): grey from then on, skipped. */
    val unplayable = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()

    fun isUnavailable(track: Track) = track.unavailable || unplayable[track.id] == true

    /** Finds a title's sound address ahead of time (internet titles; blocking – call off the main thread). */
    fun warm(server: MusicServer, track: Track) = warm(server, listOf(track))
    /** Card 567ef35c: several at once (the first hits of a search, the top of a list) – quietly, two at a time. */
    fun warm(server: MusicServer, tracks: List<Track>) {
        NetStream.prefetch(context, tracks.map { Uri.parse(server.streamUrl(it, 0)) }.filter { it.scheme == NetStream.scheme }.map(NetStream::page))
    }

    fun connect() {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = refresh()
                override fun onPlayerError(e: androidx.media3.common.PlaybackException) {
                    // Card af556d77: a station's lost connection is taken up again by the service – no message, no skipping.
                    if (Radio.isRadio(c.currentMediaItem)) { error = null; refresh(); return }
                    // A title from the internet that cannot be fetched (removed, blocked here): it turns grey and the
                    // next one plays – quietly, the listener goes on (Olaf 05.10.2026). A lost connection is not its fault.
                    val now = current
                    val network = e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                        e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                    // Card 567ef35c: the indicator ends with a reason, not an endless spin.
                    val reason = if (network) NetReason.Offline else NetReason.of(e)
                    if (now != null && loading == now.id) loadFailed = reason
                    // Michelle 12.11. (SoundCloud 429): the skipping must not become a chain – 18 titles in 73 s, Pause did not
                    // hold it, and every try raised the source's block. Paused → no next title; a source that blocks, or the
                    // second failure in a row without a sound between, ends it with one clear message.
                    failedRun++
                    if (now != null && now.path?.startsWith("https://") == true && (!c.playWhenReady || NetReason.closesSource(e) || failedRun >= 2)) {
                        if (c.playWhenReady) c.pause()
                        if (loading == now.id) loading = null
                        error = if (reason == NetReason.Refused && NetReason.closesSource(e)) tr("Wiedergabe angehalten: Die Quelle lehnt LiDio gerade ab. Meist hilft ein Update – bis dahin andere Quellen nutzen.")
                            else if (reason == NetReason.Blocked) tr("Wiedergabe angehalten: Die Quelle sperrt gerade (zu viele Anfragen). Bitte in ein paar Minuten erneut versuchen.")
                            else tr("Wiedergabe angehalten: „{title}“ – {why}.", "title" to now.title, "why" to reason.text())
                        return
                    }
                    if (now != null && !network && now.path?.startsWith("https://") == true) {
                        // Grey only when the source itself confirms it (a refused download can be passing) – asked quietly.
                        val server = Played.server
                        if (server != null) Thread { if (now.id in runCatching { server.unplayable(listOf(now)) }.getOrDefault(emptySet()))
                            context.mainExecutor.execute { unplayable[now.id] = true } }.start()
                        if (c.hasNextMediaItem()) {
                            if (loading == now.id) error = tr("„{title}“ übersprungen: {why}", "title" to now.title, "why" to reason.text())
                            c.seekToNextMediaItem(); c.prepare(); c.play(); expectSound(c); return
                        }
                        if (loading == now.id) { error = null; return }
                    }
                    error = tr("Wiedergabe nicht möglich – {if}.", "if" to (if (e.errorCode in 2000..2999) tr("keine Verbindung zum Server") else tr("Format nicht unterstützt")))
                }
            })
            refresh()
        }, context.mainExecutor)
    }

    fun release() { controller?.release(); controller = null }

    /** Tests and previews: shows a title as playing without a player behind it. */
    fun preview(track: Track, list: List<Track> = listOf(track), playing: Boolean = true) {
        list.forEach { tracks[it.id] = it }
        current = track; queue = list; index = list.indexOf(track).coerceAtLeast(0); this.playing = playing
        spoken = Spoken.isSpoken(context, track.id)
        length = track.duration * 1000L; position = length / 3
    }

    /** Reads the controller's state into Compose state (also called every half second for the position). */
    fun refresh() {
        val c = controller ?: return
        playing = c.isPlaying
        if (c.isPlaying && c.playbackState == Player.STATE_READY) failedRun = 0
        buffering = c.playbackState == Player.STATE_BUFFERING
        position = c.currentPosition.coerceAtLeast(0)
        length = c.duration.takeIf { it > 0 } ?: ((current?.duration ?: 0) * 1000L)
        index = c.currentMediaItemIndex
        shuffle = c.shuffleModeEnabled
        repeat = c.repeatMode
        volume = systemVolume() * Dsp.boost
        val items = (0 until c.mediaItemCount).map { c.getMediaItemAt(it) }
        // The whole title travels in the item's extras – a second screen (the lock screen) gets it complete, length too.
        queue = items.map { tracks.getOrPut(it.mediaId) { trackOf(it) ?: fromMetadata(it) } }
        current = c.currentMediaItem?.let { tracks.getOrPut(it.mediaId) { trackOf(it) ?: fromMetadata(it) } }
        // Card 567ef35c: the indicator ends with the first sound; a title that came on by itself (the one before ended)
        // shows it too while it is fetched.
        val page = netPage(c, c.currentMediaItemIndex)
        val now = current
        if (page == null || now == null) { loading = null; loadFailed = null }
        else if (c.isPlaying && c.playbackState == Player.STATE_READY) {
            if (loading != null) { NetLog.firstSound(page); loading = null; loadFailed = null; prefetchNext(c) }
            sounded = now.id
        } else if (loading != now.id && sounded != now.id && c.playWhenReady && c.playbackState == Player.STATE_BUFFERING) expectSound(c)
        live = Radio.isRadio(c.currentMediaItem)
        if (live) {
            val station = Radio.stationOf(c.currentMediaItem)?.name
            liveSong = c.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() && it != station }
            length = 0L
            val lost = c.playerError != null && c.playWhenReady
            if (!lost) radioLostSince = 0L else if (radioLostSince == 0L) radioLostSince = System.currentTimeMillis()
            // The service tries for three minutes; after that it says so.
            reconnecting = lost && System.currentTimeMillis() - radioLostSince < 3 * 60_000L
            if (lost && !reconnecting) error = tr("Der Sender ist gerade nicht erreichbar.")
        } else { liveSong = null; reconnecting = false }
        Spoken.follow(context, current, position, length, playing)
        val nowSpoken = current?.id?.let { Spoken.isSpoken(context, it) } == true
        if (nowSpoken != spoken) {
            spoken = nowSpoken
            val want = if (nowSpoken) settings.spokenSpeed else musicSpeed
            if (want != c.playbackParameters.speed) c.setPlaybackSpeed(want)
            speed = want
        }
        autoplayIfNeeded()
    }

    /** Autoplay ∞: the last title is playing and nothing repeats – similar titles are put behind it, quietly (no message on failure). */
    private fun autoplayIfNeeded() {
        val now = current ?: return
        val server = Played.server ?: return
        if (!autoplay || repeat != Player.REPEAT_MODE_OFF || queue.isEmpty() || index != queue.lastIndex || autoplayFor == now.id) return
        // Card 444f277b (Apple Books/Podcasts): after the last chapter or an episode it is quiet – no „similar music“ after a book.
        if (spoken || Spoken.isSpoken(context, now.id)) return
        if (Radio.isRadio(now.id)) return            // card af556d77: after a station nothing is added
        autoplayFor = now.id
        val known = queue.map { it.id }.toSet()
        Thread {
            val more = Fewer.filter(context, accountId, runCatching { server.similar(now, 25) }.getOrDefault(emptyList()).filter { it.id !in known })
            if (more.isEmpty()) return@Thread
            context.mainExecutor.execute {
                val c = controller ?: return@execute
                if (c.currentMediaItem?.mediaId != now.id) return@execute
                more.forEach { tracks[it.id] = it }
                c.addMediaItems(more.map { item(server, it, settings.bitrate()) })
                autoplayed.addAll(more.map { it.id })
                refresh()
            }
        }.start()
    }

    fun toggleAutoplay() { autoplay = !autoplay; settings.autoplay = autoplay; if (autoplay) { autoplayFor = null; refresh() } }

    /** Drag in the queue: a title moves to another place. */
    fun move(from: Int, to: Int) { controller?.run { if (from in 0 until mediaItemCount && to in 0 until mediaItemCount) moveMediaItem(from, to) }; refresh() }

    fun isFavorite(track: Track) = favorites[track.id] ?: track.favorite ?: false

    /** Card cfbba4ad (Apple Music, point 7): the ★ of albums, playlists and artists – asked of the server once per server, then
     *  changed here at once and on the server behind it (like the titles' ★). */
    val favoriteItems = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()
    var favoriteItemsFor by mutableStateOf<MusicServer?>(null)
        private set
    /** ★ tapped while the server's list was on its way – the tap wins over that (older) answer (test aFavouriteAlbumIsFilteredInAlben). */
    private val touchedItems = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    fun loadFavoriteItems(server: MusicServer) {
        if (favoriteItemsFor === server) return
        favoriteItemsFor = server
        touchedItems.clear(); favoriteItems.clear()
        Thread {
            val ids = runCatching { server.favoriteItems() }.getOrNull() ?: return@Thread
            context.mainExecutor.execute {
                if (favoriteItemsFor !== server) return@execute
                favoriteItems.keys.filter { it !in touchedItems && it !in ids }.forEach { favoriteItems.remove(it) }
                ids.filter { it !in touchedItems }.forEach { favoriteItems[it] = true }
            }
        }.start()
    }
    fun isFavoriteItem(id: String) = favoriteItems[id] == true
    fun toggleFavoriteItem(server: MusicServer, kind: ItemKind, id: String) {
        val on = !isFavoriteItem(id)
        touchedItems += id
        favoriteItems[id] = on
        Thread { if (!runCatching { server.setFavoriteItem(kind, id, on) }.getOrDefault(false)) context.mainExecutor.execute { favoriteItems[id] = !on } }.start()
    }
    /** ★: at once on screen, then on the server (Played.server – the one the title came from). */
    fun toggleFavorite(track: Track, server: MusicServer? = Played.server) {
        val on = !isFavorite(track)
        favorites[track.id] = on
        val s = server ?: return
        Thread { if (!runCatching { s.setFavorite(track, on) }.getOrDefault(false)) context.mainExecutor.execute { favorites[track.id] = !on } }.start()
    }

    /** Plays these tracks from `start` on (Apple Music: tap a title → the album or list from there). */
    /** Called before the first song starts – MainActivity asks for notifications there, once (card 8b325217). */
    var beforeFirstPlay: (() -> Unit)? = null

    /** Counts the plays the user started (not the queue moving on) – the search keeps its term on one (card 059d9e4a). */
    var started by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    /** at: where the first title starts (ms) – card b9812a3d, an episode goes on where it stopped. */
    fun play(server: MusicServer, all: List<Track>, start: Int = 0, shuffled: Boolean = false, at: Long = 0L) {
        // Another app picks a title (card 0c46e9ed): hand the tapped one back, play nothing
        Picking.choose?.let { choose -> all.getOrNull(if (shuffled) 0 else start)?.let { choose(server, it) }; return }
        started++
        beforeFirstPlay?.invoke(); beforeFirstPlay = null
        val c = controller ?: return
        // Grey titles are left out; the tapped one keeps its place among the rest.
        val wanted = all.getOrNull(start)
        if (wanted != null && isUnavailable(wanted) && !shuffled) return
        val list = all.filterNot { isUnavailable(it) }
        if (list.isEmpty()) return
        @Suppress("NAME_SHADOWING") val start = wanted?.let { w -> list.indexOfFirst { it.id == w.id } }?.coerceAtLeast(0) ?: 0
        Played.server = server; Played.account = accountId
        list.forEach { tracks[it.id] = it }
        val kbit = settings.bitrate()
        autoplayed.clear(); autoplayFor = null
        c.setMediaItems(list.map { item(server, it, kbit) }, if (shuffled) 0 else start, at.coerceAtLeast(0L))
        c.shuffleModeEnabled = shuffled
        c.prepare()
        c.play()
        error = null
        expectSound(c)
        refresh()
    }

    /** Card af556d77: plays stations – the tapped one, the others of its list behind it (⏮ / ⏭ change the station). */
    fun playStations(stations: List<Station>, start: Int = 0) {
        val s = stations.getOrNull(start) ?: return
        Picking.choose?.let { return }
        started++
        beforeFirstPlay?.invoke(); beforeFirstPlay = null
        val c = controller ?: return
        stations.forEach { tracks[Radio.PREFIX + it.id] = it.track() }
        autoplayed.clear(); autoplayFor = s.id
        loading = null; loadFailed = null; error = null; radioLostSince = 0L
        // Olaf 24.10. (nie warten): the station shows as playing in the same frame as the tap, the sound follows.
        current = s.track(); liveSong = null
        c.setMediaItems(stations.map(Radio::item), start, 0L)
        c.shuffleModeEnabled = false; c.repeatMode = Player.REPEAT_MODE_OFF
        c.prepare(); c.play()
        refresh()
    }
    /** Card 37c2cccc: plays the radio's recordings on the phone (files; they can be wound like titles). */
    fun playRecordings(list: List<RecordedFile>, start: Int = 0) {
        val c = controller ?: return
        if (list.isEmpty()) return
        started++
        beforeFirstPlay?.invoke(); beforeFirstPlay = null
        val shown = list.map { it.track() }
        shown.forEach { tracks[it.id] = it }
        autoplayed.clear(); autoplayFor = null; error = null
        current = shown.getOrNull(start); liveSong = null
        c.setMediaItems(shown.map { t -> MediaItem.Builder().setMediaId(t.id).setUri(Uri.parse(t.path)).setCustomCacheKey(t.id).setTag(t)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album)
                .setIsPlayable(true).setIsBrowsable(false)
                .setExtras(Bundle().apply { putString("track", Index.encode(t).put("path", t.path).toString()) }).build()).build() }, start, 0L)
        c.shuffleModeEnabled = false
        c.prepare(); c.play()
        refresh()
    }

    /** The station playing (card af556d77), from the player's item. */
    fun station(): Station? = Radio.stationOf(controller?.currentMediaItem)
    /** A station plays (card af556d77): LIVE instead of the time bar, no ±/seek, ⏮ / ⏭ change the station. */
    var live by mutableStateOf(false)
        private set
    /** The song the station names right now (ICY), null when it names none. */
    var liveSong by mutableStateOf<String?>(null)
        private set
    /** The connection to the station is lost and comes back by itself – „Verbinde neu …“ instead of an error. */
    var reconnecting by mutableStateOf(false)
        private set
    private var radioLostSince = 0L

    /** The network changed (WLAN ↔ away): every queued address moves to the other server address; the playing title
     *  goes on where it was. */
    fun moveTo(old: String, new: String) {
        val c = controller ?: return
        if (old.isEmpty() || new.isEmpty() || old == new) return
        val current = c.currentMediaItemIndex; val position = c.currentPosition; val wasPlaying = c.playWhenReady
        for (i in 0 until c.mediaItemCount) {
            val item = c.getMediaItemAt(i)
            val uri = item.localConfiguration?.uri?.toString() ?: continue
            if (!uri.startsWith(old)) continue
            c.replaceMediaItem(i, item.buildUpon().setUri(new + uri.removePrefix(old))
                .setMediaMetadata(item.mediaMetadata.buildUpon().setArtworkUri(item.mediaMetadata.artworkUri?.toString()?.replace(old, new)?.let { Uri.parse(it) }).build()).build())
        }
        if (c.currentMediaItemIndex == current) { c.seekTo(current, position); c.playWhenReady = wasPlaying }
        refresh()
    }

    fun changeSpeed(value: Float) {
        speed = value; if (spoken) settings.spokenSpeed = value else musicSpeed = value
        controller?.setPlaybackSpeed(value)
    }
    /** Card c16e4957 (Apple Podcasts/Books): 15 s back or ahead in the episode, never past its start or end. */
    fun skip(ms: Long) {
        controller?.run {
            val end = duration.takeIf { it > 0 }?.let { (it - 500).coerceAtLeast(0) } ?: Long.MAX_VALUE
            val to = (currentPosition + ms).coerceIn(0L, end)
            seekTo(to); position = to
        }
    }
    fun toggle() { failedRun = 0; controller?.run { if (isPlaying || (live && playWhenReady)) pause() else { if (playbackState == Player.STATE_IDLE) prepare(); play() } }; refresh() }
    fun next() { failedRun = 0; controller?.run { seekToNextMediaItem(); expectSound(this) }; refresh() }
    /** Back: to the start of the title, or – within the first 3 seconds – to the one before (iPhone behaviour). */
    fun previous() { controller?.run { if (currentPosition > 3000 && !live) seekTo(0) else { seekToPreviousMediaItem(); expectSound(this) } }; refresh() }
    /** Michelle 12.11. (Apple-Music abgleich, gap 3): „Löschen“ in „Als Nächstes“ – every title after the playing one goes
     *  (what Autoplay brought, too); the playing one plays on. */
    fun clearUpcoming() {
        val c = controller
        if (c == null) { queue = queue.take(index + 1); return }
        val from = c.currentMediaItemIndex + 1
        if (from < c.mediaItemCount) c.removeMediaItems(from, c.mediaItemCount)
        autoplayed.clear(); refresh()
    }

    /** Swiping the mini player to the right (Apple Music): the title before – not the start of this one. */
    fun previousTitle() { controller?.run { if (hasPreviousMediaItem()) { seekToPreviousMediaItem(); expectSound(this) } else seekTo(0) }; refresh() }
    fun seek(ms: Long) { controller?.seekTo(ms); position = ms }
    fun jump(i: Int) { controller?.run { seekTo(i, 0); expectSound(this) }; refresh() }
    fun remove(i: Int) {
        val c = controller
        // Without a controller (preview, tests) the queue itself – Michelle 11.11.: TalkBack's „Entfernen“ is checked in a test.
        if (c == null) { if (i in queue.indices && i != index) { queue = queue.filterIndexed { k, _ -> k != i }; if (i < index) index-- }; return }
        if (i in 0 until c.mediaItemCount) c.removeMediaItem(i)
        refresh()
    }
    /** Card 208e755b: the play order as one setting – shuffle and repeat together, one button cycles through them. */
    val order: Order get() = when {
        repeat == Player.REPEAT_MODE_ONE -> Order.RepeatOne
        repeat == Player.REPEAT_MODE_ALL -> Order.RepeatAll
        shuffle -> Order.Shuffle
        else -> Order.InOrder
    }
    fun cycleOrder() {
        controller?.run {
            when (order) {
                Order.InOrder -> { shuffleModeEnabled = true; repeatMode = Player.REPEAT_MODE_OFF }
                Order.Shuffle -> { shuffleModeEnabled = false; repeatMode = Player.REPEAT_MODE_ALL }
                Order.RepeatAll -> { shuffleModeEnabled = false; repeatMode = Player.REPEAT_MODE_ONE }
                Order.RepeatOne -> { shuffleModeEnabled = false; repeatMode = Player.REPEAT_MODE_OFF }
            }
        }
        refresh()
    }

    fun toggleShuffle() { controller?.run { shuffleModeEnabled = !shuffleModeEnabled }; refresh() }
    /** Off → whole list → this title → off (Apple Music's repeat button). */
    fun cycleRepeat() {
        controller?.run { repeatMode = when (repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF } }
        refresh()
    }
    /** The slider is the phone's music volume – the same as the volume keys (like on the iPhone). */
    private val audio = context.getSystemService(android.media.AudioManager::class.java)
    private fun systemVolume(): Float = audio?.let { it.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() /
        it.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1) } ?: 1f
    /** Up to 100 % the phone's volume; past it (boost on) the phone stays at full and LiDio amplifies itself. */
    fun changeVolume(v: Float) {
        val value = v.coerceIn(0f, maxVolume)
        val phone = value.coerceAtMost(1f)
        audio?.let { it.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, Math.round(phone * it.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)), 0) }
        if (boost) { Dsp.boost(value.coerceAtLeast(1f), true); settings.boostLevel = Dsp.boost }
        volume = value
    }
    /** Off: back to the phone's 100 % at most, LiDio adds nothing. */
    fun changeBoost(on: Boolean) {
        boost = on; settings.boost = on
        Dsp.boost(settings.boostNow(), on)
        volume = systemVolume() * Dsp.boost
    }
    var bass by mutableStateOf(settings.bass)
        private set
    fun changeBass(level: Int) { bass = level; settings.bass = level; Dsp.bass(level) }
    var treble by mutableStateOf(settings.treble)
        private set
    fun changeTreble(level: Int) { treble = level; settings.treble = level; Dsp.treble(level) }
    var bassTame by mutableStateOf(settings.bassTame)
    fun changeBassTame(on: Boolean) { bassTame = on; settings.bassTame = on; Dsp.bassTame(on) }
    /** Card cfbba4ad, point 14: Apple Music's „Lautstärke anpassen“. */
    var soundCheck by mutableStateOf(settings.soundCheck)
        private set
    fun changeSoundCheck(on: Boolean) { soundCheck = on; settings.soundCheck = on; Dsp.soundCheck(on) }
    /** Card cfbba4ad, point 8: Apple Music's „Überblenden“ – the service reads it at every change of title. */
    var crossfade by mutableStateOf(settings.crossfade)
        private set
    var crossfadeSeconds by mutableIntStateOf(settings.crossfadeSeconds)
        private set
    fun changeCrossfade(on: Boolean) { crossfade = on; settings.crossfade = on }
    fun changeCrossfadeSeconds(s: Int) { crossfadeSeconds = s.coerceIn(1, 12); settings.crossfadeSeconds = crossfadeSeconds }
    fun playNext(server: MusicServer, track: Track) { tracks[track.id] = track; controller?.run { addMediaItem((currentMediaItemIndex + 1).coerceAtMost(mediaItemCount), item(server, track, settings.bitrate())) }; refresh() }
    fun playNextAll(server: MusicServer, list: List<Track>) {
        list.forEach { tracks[it.id] = it }
        controller?.run { if (mediaItemCount == 0) { play(server, list); return } ; addMediaItems((currentMediaItemIndex + 1).coerceAtMost(mediaItemCount), list.map { item(server, it, settings.bitrate()) }) }; refresh()
    }
    fun addAllToQueue(server: MusicServer, list: List<Track>) {
        list.forEach { tracks[it.id] = it }
        controller?.run { if (mediaItemCount == 0) { play(server, list); return } ; addMediaItems(list.map { item(server, it, settings.bitrate()) }) }; refresh()
    }
    fun addToQueue(server: MusicServer, track: Track) { tracks[track.id] = track; controller?.addMediaItem(item(server, track, settings.bitrate())); refresh() }

    /** A title for the player: from the store when it's there (no network needed), else streamed under its own key. */
    fun item(given: MusicServer, track: Track, kbit: Int = 0): MediaItem {
        // card 3ea010a2: a title of the audio CD plays from the drive, never through a cache
        if (track.path?.startsWith(CdLaufwerk.SCHEMA + ":") == true) return item(given, track, kbit, "cd:" + track.id, track.path)
        // One list, many places (Olaf 05.10.2026): a title from the internet inside a server playlist streams from
        // the internet source – or plays its file when it was loaded onto the phone.
        val server = if (given.kind != ServerKind.Web && track.path?.startsWith("https://") == true) Variant.webServer(context) ?: given else given
        val stored = Offline.stored(context, accountId, track)
        // A title from the internet that was loaded onto the phone plays from its file – at once, without the network.
        // Card 66bd0f1b: also a server title whose song was loaded from the internet onto this phone before the server had it.
        val loaded = if (stored != null) null else if (server.kind == ServerKind.Web) WebDownloads.fileFor(track) else WebDownloads.copyOf(track)
        if (loaded != null) return item(server, track, kbit, "datei:" + loaded.path, Uri.fromFile(loaded).toString())
        return item(server, track, kbit, stored?.first ?: Offline.streamKey(accountId, track, kbit), stored?.second)
    }

    companion object {
        /** The app was closed while the service kept playing: the titles come back from the player's own metadata. */
        fun fromMetadata(item: MediaItem): Track {
            val m = item.mediaMetadata
            return Track(item.mediaId, m.title?.toString() ?: "", m.artist?.toString() ?: "", m.albumTitle?.toString() ?: "",
                m.extras?.getString("albumId"), number = m.trackNumber, artUrl = m.artworkUri?.toString())
        }

        fun item(server: MusicServer, track: Track, kbit: Int, key: String, uri: String? = null): MediaItem = MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(Uri.parse(uri ?: server.streamUrl(track, kbit)))
            .setCustomCacheKey(key)
            .setTag(track)
            .setMediaMetadata(MediaMetadata.Builder()
                .setTitle(track.title).setArtist(track.artist).setAlbumTitle(track.album)
                .setArtworkUri((track.coverId?.let { server.coverUrl(it, 600) } ?: track.artUrl)?.let { Uri.parse(it) })
                .setTrackNumber(track.number)
                .setIsPlayable(true).setIsBrowsable(false)
                // The whole title travels in the extras: a tag does not survive the way from the app to the service.
                .setExtras(Bundle().apply { putString("albumId", track.albumId); putString("track", Index.encode(track).put("path", track.path).toString()) })
                .build())
            .build()
    }
}

/** How the queue plays (card 208e755b). */
enum class Order(val symbol: Symbol) {
    InOrder(Symbol.Repeat), Shuffle(Symbol.Shuffle), RepeatAll(Symbol.Repeat), RepeatOne(Symbol.RepeatOne);
    fun label() = when (this) {
        InOrder -> tr("Der Reihe nach"); Shuffle -> tr("Zufällig"); RepeatAll -> tr("Alle wiederholen"); RepeatOne -> tr("Diesen Titel wiederholen")
    }
}

/** Card 4521aad4 (Olaf: „… soll man den song vorhören können, um zu überprüfen ob es das richtige Lied ist“): a title heard
 *  for a moment in "Musik hinzufügen". Its own small player, so the queue stays as it is; what was playing pauses and goes on
 *  afterwards. From a third into the song (where it is itself, not its intro), at most [SECONDS], like Apple Music's previews. */
object Sample {
    const val SECONDS = 30
    /** The title being heard, for the row's sign. */
    var playing by mutableStateOf<String?>(null)
        private set
    private var player: ExoPlayer? = null
    private var paused: Playback? = null
    private var failed: ((String) -> Unit)? = null
    private var heard = ""
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val end = Runnable { stop() }

    /** A tap: hear this title – or stop when it is the one being heard. On the main thread. */
    fun toggle(context: Context, playback: Playback, server: MusicServer, track: Track, onError: (String) -> Unit) {
        if (playing == track.id) { stop(); return }
        val p = player ?: ExoPlayer.Builder(context.applicationContext)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(Offline.playerSource(context.applicationContext)))
            // No audio focus of its own: that would stop the music for good. The music is paused here and goes on in stop().
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            .build().also { made ->
                player = made
                made.addListener(object : Player.Listener {
                    // The 30 seconds count from the first sound, not from the tap (a slow network).
                    override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying && playing != null) { main.removeCallbacks(end); main.postDelayed(end, SECONDS * 1000L) } }
                    override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) stop() }
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        val tell = failed; val title = heard
                        stop()
                        tell?.invoke(tr("„{title}“ lässt sich gerade nicht vorhören.", "title" to title))
                    }
                })
            }
        if (playing == null && playback.playing) { paused = playback; playback.controller?.pause() }
        main.removeCallbacks(end)
        failed = onError; heard = track.title
        playing = track.id
        p.setMediaItem(playback.item(server, track, playback.settings.bitrate()), if (track.duration > 90) track.duration / 3 * 1000L else 0L)
        p.prepare(); p.play()
    }

    /** Ends the hearing and gives the player back (nothing keeps running); the music that was paused for it goes on. */
    fun stop() {
        main.removeCallbacks(end)
        player?.release(); player = null
        playing = null; failed = null
        paused?.let { paused = null; it.controller?.play() }
    }

    /** The page is left. */
    fun release() = stop()
}


/** Olaf 12.11. (Bluetooth headphones): the queue as it stands – each title's address, cache key and data, which title, where in
 *  it – kept on the phone, so Play brings it back after the service ended or a restart (MediaSession.onPlaybackResumption). */
object Resume {
    private const val MAX = 500
    private fun prefs(context: Context) = context.getSharedPreferences("fortsetzen", Context.MODE_PRIVATE)

    fun save(context: Context, player: Player) {
        val n = player.mediaItemCount
        // Michelle 12.11.: after swiping LiDio away the title came back at 0:00 – a stopped player (idle) reports 0 and must not
        // overwrite the place kept at the pause.
        if (n == 0 || player.playbackState == Player.STATE_IDLE) return
        val now = player.currentMediaItemIndex
        val from = (now - MAX / 2).coerceAtLeast(0); val to = (from + MAX).coerceAtMost(n)
        val items = org.json.JSONArray()
        for (i in from until to) {
            val it = player.getMediaItemAt(i)
            val c = it.localConfiguration ?: continue
            items.put(org.json.JSONObject().put("id", it.mediaId).put("uri", c.uri.toString()).put("key", c.customCacheKey)
                .put("track", it.mediaMetadata.extras?.getString("track")).put("albumId", it.mediaMetadata.extras?.getString("albumId"))
                .put("art", it.mediaMetadata.artworkUri?.toString()).put("station", it.mediaMetadata.extras?.getString("station")))
        }
        prefs(context).edit().putString("liste", items.toString()).putInt("index", now - from)
            .putLong("position", player.currentPosition.coerceAtLeast(0)).apply()
    }

    fun load(context: Context): MediaSession.MediaItemsWithStartPosition? = runCatching {
        val items = org.json.JSONArray(prefs(context).getString("liste", null) ?: return null).objects().map { j ->
            // Card af556d77: a station comes back as a station (past the caches, HLS as such).
            j.optString("station").takeIf { it.isNotEmpty() && Radio.isRadio(j.optString("id")) }?.let { return@map Radio.item(Station.of(org.json.JSONObject(it))) }
            val track = j.optString("track").takeIf { it.isNotEmpty() }?.let { org.json.JSONObject(it) }
            MediaItem.Builder().setMediaId(j.getString("id")).setUri(j.getString("uri")).setCustomCacheKey(j.optString("key").ifEmpty { null })
                .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(track?.optString("title")).setArtist(track?.optString("artist")).setAlbumTitle(track?.optString("album"))
                    .setArtworkUri(j.optString("art").takeIf { it.isNotEmpty() }?.let { Uri.parse(it) })
                    .setIsPlayable(true).setIsBrowsable(false)
                    .setExtras(Bundle().apply { putString("albumId", j.optString("albumId").ifEmpty { null }); putString("track", j.optString("track").ifEmpty { null }) })
                    .build()).build()
        }
        if (items.isEmpty()) return null
        MediaSession.MediaItemsWithStartPosition(items, prefs(context).getInt("index", 0).coerceIn(0, items.size - 1), prefs(context).getLong("position", 0L))
    }.getOrNull()
}
