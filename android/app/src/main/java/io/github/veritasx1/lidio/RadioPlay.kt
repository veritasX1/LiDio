@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.veritasx1.lidio

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.TextInformationFrame

/** Card af556d77: stations go to their own source – straight to the station, never into „Zuletzt gehört“'s cache or the
 *  downloads (a live stream has no end); everything else as before. */
class RadioSourceFactory(private val normal: MediaSource.Factory, private val radio: MediaSource.Factory) : MediaSource.Factory {
    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory = apply {
        normal.setDrmSessionManagerProvider(provider); radio.setDrmSessionManagerProvider(provider) }
    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory = apply {
        normal.setLoadErrorHandlingPolicy(policy); radio.setLoadErrorHandlingPolicy(policy) }
    override fun getSupportedTypes(): IntArray = normal.supportedTypes
    override fun createMediaSource(mediaItem: MediaItem): MediaSource = (if (Radio.isRadio(mediaItem)) radio else normal).createMediaSource(mediaItem)
}

/** Card af556d77, in the playing service: the song a station names (ICY StreamTitle, HLS ID3) becomes the lock screen's title;
 *  a station is not fetched ahead (the next one in the list would hold a stream open for nothing); a lost connection comes back
 *  by itself – after a pause that grows to 15 s, at once when another network is there (WLAN ↔ mobile data) – quietly. */
class RadioLive(private val context: Context, private val player: ExoPlayer) {
    private val main = Handler(Looper.getMainLooper())
    private var station: String? = null
    private var song: String? = null
    private var tries = 0
    private var failingSince = 0L
    private var network: Network? = null
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    private val listener = object : Player.Listener {
        override fun onMetadata(metadata: Metadata) = heard(metadata)
        override fun onPlayerError(error: PlaybackException) = lost()
        override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) { tries = 0; failingSince = 0L } }
    }
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) {
            main.post {
                val before = network
                network = n
                if (!Radio.isRadio(player.currentMediaItem) || !player.playWhenReady) return@post
                // Another network than the one the stream came over: the old connection is dead, it only has not said so yet.
                if (player.playerError != null || (before != null && before != n)) again()
            }
        }
    }

    init {
        player.addListener(listener)
        runCatching { connectivity?.registerDefaultNetworkCallback(callback) }
        changed(player.currentMediaItem)
    }

    fun release() {
        main.removeCallbacksAndMessages(null)
        player.removeListener(listener)
        runCatching { connectivity?.unregisterNetworkCallback(callback) }
    }

    /** A Play after a pause: counting starts anew. */
    fun reset() { tries = 0; failingSince = 0L; main.removeCallbacksAndMessages(null) }

    /** Another item is current (or the same one with a new song – then nothing changes here). */
    fun changed(item: MediaItem?) {
        val id = item?.mediaId
        if (Radio.isRadio(id)) {
            if (id != station) { station = id; song = null; reset() }
            player.preloadConfiguration = ExoPlayer.PreloadConfiguration.DEFAULT
        } else {
            station = null; song = null
            player.preloadConfiguration = ExoPlayer.PreloadConfiguration(10_000_000L)
        }
    }

    private fun heard(metadata: Metadata) {
        val item = player.currentMediaItem ?: return
        if (!Radio.isRadio(item)) return
        val s = Radio.stationOf(item) ?: return
        var title: String? = null; var artist: String? = null
        for (i in 0 until metadata.length()) when (val e = metadata.get(i)) {
            is IcyInfo -> title = e.title
            is TextInformationFrame -> when (e.id) { "TIT2" -> title = e.values.firstOrNull(); "TPE1" -> artist = e.values.firstOrNull() }
        }
        if (title == null && artist == null) return
        val now = Radio.songOf(listOfNotNull(artist, title).joinToString(" - "), s.name)
        if (now == song) return
        song = now
        val index = player.currentMediaItemIndex
        val meta = item.mediaMetadata.buildUpon()
            .setTitle(now ?: s.name).setArtist(if (now != null) s.name else io.github.veritasx1.lidio.i18n.tr("Live-Radio"))
            .build()
        // Same address and key: the player keeps playing, only the shown title changes (Media3's replaceMediaItem).
        player.replaceMediaItem(index, item.buildUpon().setMediaMetadata(meta).build())
    }

    private fun lost() {
        if (!Radio.isRadio(player.currentMediaItem)) return
        val now = System.currentTimeMillis()
        if (failingSince == 0L) failingSince = now
        // Three minutes without sound: it stays quiet (the app says why) until the next Play.
        if (now - failingSince > 3 * 60_000L) return
        tries++
        val wait = (1000L shl (tries - 1).coerceAtMost(4)).coerceAtMost(15_000L)
        main.removeCallbacksAndMessages(null)
        main.postDelayed({ if (player.playerError != null && player.playWhenReady && Radio.isRadio(player.currentMediaItem)) player.prepare() }, wait)
    }

    private fun again() {
        main.removeCallbacksAndMessages(null)
        if (player.playerError != null) { player.prepare(); return }
        player.stop(); player.prepare()
    }

    companion object {
        /** Straight to the station: its own User-Agent only, redirects between http and https followed (many stations do so). */
        fun source(): DataSource.Factory = DefaultHttpDataSource.Factory().setUserAgent(Radio.userAgent)
            .setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(6_000).setReadTimeoutMs(10_000)
    }
}
