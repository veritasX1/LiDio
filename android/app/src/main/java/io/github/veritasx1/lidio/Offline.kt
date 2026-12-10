@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.app.Notification
import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.scheduler.Scheduler
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Music without network (card 3). Two stores in the app's own storage:
 *   - "Geladen": what the user downloads on purpose – never cleared by itself (Media3 DownloadManager).
 *   - "Zuletzt gehört": what was played, fetched completely in the background – limited, the longest unheard goes first.
 *  The stream addresses carry changing logins, so every title has its own cache key; the quality is part of the key so
 *  that parts of different conversions are never mixed. A small index keeps the titles' details for browsing offline. */
object Offline {
    private var downloads: SimpleCache? = null
    private var played: SimpleCache? = null
    private var database: StandaloneDatabaseProvider? = null
    private var manager: DownloadManager? = null
    private val background = Executors.newSingleThreadExecutor()
    const val CHANNEL = "laden"

    @Synchronized fun database(context: Context) = database ?: StandaloneDatabaseProvider(context.applicationContext).also { database = it }

    @Synchronized fun downloads(context: Context): SimpleCache = downloads
        ?: SimpleCache(File(context.filesDir, "geladen"), NoOpCacheEvictor(), database(context)).also { downloads = it }

    /** The limit is read when LiDio starts; a new limit applies from the next start (said in the settings). */
    @Synchronized fun played(context: Context): SimpleCache = played
        ?: SimpleCache(File(context.filesDir, "gehoert"), LeastRecentlyUsedCacheEvictor(Settings(context).keepLimitMb * 1024L * 1024L), database(context))
            .also { played = it }

    private val http: DataSource.Factory = DefaultHttpDataSource.Factory().setUserAgent("LiDio").setAllowCrossProtocolRedirects(true)

    /** For the player: the downloads first, then what was heard, then the server (which also fills "Zuletzt gehört"). */
    fun playerSource(context: Context): DataSource.Factory {
        val cached = CacheDataSource.Factory().setCache(downloads(context)).setCacheWriteDataSinkFactory(null)
            .setUpstreamDataSourceFactory(CacheDataSource.Factory().setCache(played(context)).setUpstreamDataSourceFactory(http))
        val direct = androidx.media3.datasource.DefaultDataSource.Factory(context, http)
        // Local files (and FFmpeg's) past the caches, server streams through them.
        return DataSource.Factory { RoutingDataSource(context, cached.createDataSource(), direct.createDataSource()) }
    }

    @Synchronized fun manager(context: Context): DownloadManager = manager ?: DownloadManager(context.applicationContext, database(context),
        downloads(context), http, Executors.newFixedThreadPool(2)).apply {
        // Olaf 06.10.2026 (card 1092956d): "Downloadgrenze wieder auf max 2 downloads setzen" – two at a time (05.10. it was one).
        maxParallelDownloads = 2
        requirements = requirements(context)
        addListener(object : DownloadManager.Listener {
            override fun onDownloadChanged(manager: DownloadManager, download: Download, error: Exception?) {
                if (download.state == Download.STATE_COMPLETED) { Index.add(context, download.request.id, String(download.request.data), Index.DOWNLOADED); changed() }
            }
            override fun onDownloadRemoved(manager: DownloadManager, download: Download) = removed(context, download.request.id)
        })
    }.also { manager = it }

    /** Card 8df487e8: counts the downloads that arrived or were removed. Title rows read it, so they show the server again as
     *  soon as "Download entfernen" is done, not only when the page is opened anew. Changed on the main thread only. */
    val revision = androidx.compose.runtime.mutableIntStateOf(0)
    private fun changed() { revision.intValue++ }

    /** A download is gone from the phone (the download manager calls this on the main thread). */
    fun removed(context: Context, key: String) { Index.remove(context, key); changed() }

    /** Card 2aaf09ce: what is loading right now, per download key – queued (waiting) or its percentage. Read by every title row. */
    val live = androidx.compose.runtime.mutableStateMapOf<String, Float?>()

    /** Called twice a second while LiDio is open: waiting = null, loading = 0..1. */
    fun refreshLive(context: Context) {
        val now = runCatching { manager(context).currentDownloads }.getOrDefault(emptyList())
        val fresh = now.associate { d -> d.request.id to (if (d.state == Download.STATE_DOWNLOADING) (d.percentDownloaded.takeIf { it >= 0 } ?: 0f) / 100f else null) }
        live.keys.filter { it !in fresh }.forEach { live.remove(it) }
        fresh.forEach { (k, v) -> if (live[k] != v || k !in live) live[k] = v }
    }

    fun requirements(context: Context) = Requirements(if (Settings(context).wifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)

    /** Card 492deb31: "Auch über Mobilfunk laden" in a "Laden" sheet – the same switch as "Nur über WLAN laden" in the settings,
     *  so the server's downloads and the internet's queue go on over mobile data at once. */
    fun allowMobile(context: Context, allowed: Boolean = true) {
        Settings(context).wifiOnly = !allowed
        // Only a manager that is there – a new one reads the setting when it is made.
        synchronized(this) { manager }?.let { m -> runCatching { m.requirements = requirements(context) } }
        WebDownloads.start(context)
    }

    fun downloadKey(account: String, track: Track) = "d:$account:${track.id}"
    fun streamKey(account: String, track: Track, kbit: Int) = "s:$account:${track.id}:$kbit"

    /** Downloads these titles (an album, a playlist) in the original quality – or the WLAN setting. */
    fun download(context: Context, account: String, server: MusicServer, tracks: List<Track>) {
        val kbit = Settings(context).wifiBitrate
        tracks.forEach { track ->
            val key = downloadKey(account, track)
            val request = DownloadRequest.Builder(key, Uri.parse(server.streamUrl(track, kbit))).setCustomCacheKey(key)
                .setData(Index.encode(track).toString().toByteArray()).build()
            DownloadService.sendAddDownload(context, Downloads::class.java, request, false)
        }
        // The covers too, so the list and Now Playing show them offline.
        val covers = tracks.mapNotNull { it.coverId }.distinct()
        background.execute { covers.forEach { id -> kotlinx.coroutines.runBlocking { Covers.load(context, server.coverUrl(id, 600)) } } }
    }

    fun remove(context: Context, keys: List<String>) = keys.forEach { key ->
        if (key.startsWith("d:")) DownloadService.sendRemoveDownload(context, Downloads::class.java, key, false)
        else { runCatching { played(context).removeResource(key) }; removed(context, key) }
    }

    /** Michelle 12.11.: every copy of a title on the phone – the download and the heard one (keys), so „remove“ can say which. */
    fun copies(context: Context, account: String, track: Track): Pair<String?, String?> =
        Index.entry(context, downloadKey(account, track))?.let { downloadKey(account, track) } to
            Index.heard(context, "s:$account:${track.id}:")?.first

    /** How a title can be played without the network right now (download or completely heard), or null. */
    fun stored(context: Context, account: String, track: Track): Pair<String, String>? {
        val download = downloadKey(account, track)
        Index.entry(context, download)?.let { return download to it.optString("uri") }
        return Index.heard(context, "s:$account:${track.id}:")?.let { (key, e) -> key to e.optString("uri") }
    }

    /** Card da219e16: copies a title that is on the phone (download or completely heard) out of the cache into a file, e.g.
     *  to share it – no network needed. The bytes are those the phone plays (the original or what the server sent). */
    fun copyOut(context: Context, key: String, uri: String, out: File): Boolean = runCatching {
        val cache = if (key.startsWith("d:")) downloads(context) else played(context)
        val source = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR).createDataSource()
        source.open(DataSpec.Builder().setUri(uri).setKey(key).build())
        try {
            out.outputStream().use { o ->
                val buffer = ByteArray(64 * 1024)
                while (true) { val n = source.read(buffer, 0, buffer.size); if (n == androidx.media3.common.C.RESULT_END_OF_INPUT) break; o.write(buffer, 0, n) }
            }
        } finally { source.close() }
        out.length() > 0
    }.getOrDefault(false)

    /** "Gehörtes behalten": fetches the whole title in the background while (or after) it plays. */
    fun keep(context: Context, item: MediaItem) {
        val settings = Settings(context)
        if (!settings.keepPlayed) return
        val config = item.localConfiguration ?: return
        val key = config.customCacheKey ?: return
        if (config.uri.scheme?.startsWith("http") != true) return   // a file on the phone needs no copy
        if (Radio.isRadio(item)) return                              // card af556d77: a live station has no end to keep
        if (!key.startsWith("s:") || Index.entry(context, key) != null) return
        if (settings.wifiOnly && !settings.unmetered()) return
        val track = trackOf(item) ?: return
        background.execute {
            runCatching {
                val source = CacheDataSource.Factory().setCache(played(context)).setUpstreamDataSourceFactory(http).createDataSource()
                CacheWriter(source, DataSpec.Builder().setUri(config.uri).setKey(key).build(), null, null).cache()
                Index.add(context, key, Index.encode(track).put("uri", config.uri.toString()).toString(), Index.HEARD)
            }
        }
    }

    /** Bytes in use: downloads and heard titles. */
    fun usage(context: Context): Pair<Long, Long> = downloads(context).cacheSpace to played(context).cacheSpace

    fun clearHeard(context: Context) {
        val cache = played(context)
        cache.keys.toList().forEach { runCatching { cache.removeResource(it) } }
        Index.all(context).filter { it.first.startsWith("s:") }.forEach { Index.remove(context, it.first) }
    }

    /** The titles known offline, newest first; heard ones that the limit pushed out are left out. */
    fun titles(context: Context, account: String): List<Pair<Track, String>> {
        val heard = played(context).keys
        return Index.all(context).filter { (key, _) -> key.split(":").getOrNull(1) == account && (key.startsWith("d:") || key in heard) }
            .sortedByDescending { it.second.optLong("at") }.map { (key, e) -> Index.decode(e) to e.optString("kind") }
    }
}

/** "Zuletzt gehört" (Olaf 12.11.2026: „die ‚Zuletzt gehört‘ Liste stimmt nicht“; Michelle: four causes). Before, the list was the
 *  copies "Gehörtes behalten" had fetched: a title heard again kept its old place, the time was when the copy was complete,
 *  files and titles from the internet never came in, and with „Nur über WLAN“ or the switch off it stayed empty. Now it is what
 *  the word says, like Apple Music's history: every title as it starts playing, from every source, the last one on top, once
 *  each – per user (account). Whether a copy is on the phone only the place symbols tell. */
object History {
    const val MAX = 200
    private fun prefs(context: Context) = context.getSharedPreferences("verlauf", Context.MODE_PRIVATE)
    private val memory = HashMap<String, MutableList<JSONObject>>()

    @Synchronized private fun list(context: Context, account: String): MutableList<JSONObject> = memory.getOrPut(account) {
        val saved = prefs(context).getString("a:$account", null)
        if (saved != null) runCatching { org.json.JSONArray(saved).let { a -> (0 until a.length()).map { a.getJSONObject(it) }.toMutableList() } }
            .getOrDefault(mutableListOf())
        // The first time: what was heard before (the kept copies), by when it was last heard.
        else Offline.titles(context, account).filter { it.second == Index.HEARD }.map { it.first }
            .map { t -> Index.encode(t).put("path", t.path).put("at", Keep.lastHeard(context, account, t.id)) }
            .sortedByDescending { it.optLong("at") }.take(MAX).toMutableList()
    }

    @Synchronized fun note(context: Context, account: String, track: Track, at: Long = System.currentTimeMillis()) {
        if (account.isEmpty()) return
        val l = list(context, account)
        l.removeAll { it.optString("id") == track.id }
        l.add(0, Index.encode(track).put("path", track.path).put("at", at))
        while (l.size > MAX) l.removeAt(l.size - 1)
        prefs(context).edit().putString("a:$account", org.json.JSONArray(l).toString()).apply()
    }

    /** Last heard first. */
    @Synchronized fun titles(context: Context, account: String): List<Track> =
        list(context, account).map { j -> Index.decode(j).copy(path = j.optString("path").ifEmpty { null }) }

    @Synchronized fun clear(context: Context, account: String) { memory.remove(account); prefs(context).edit().putString("a:$account", "[]").apply() }
    @Synchronized internal fun forget() = memory.clear()
}

/** Details of the titles that can be played offline (key → title as JSON, kind, when), in a private file. */
object Index {
    const val DOWNLOADED = "geladen"
    const val HEARD = "gehoert"
    private fun prefs(context: Context) = context.getSharedPreferences("offline", Context.MODE_PRIVATE)

    /** Read once, then kept in memory (card 5902afb5: every title row asks "offline?" – parsing the whole file each time was slow). */
    private var memory: LinkedHashMap<String, JSONObject>? = null
    @Synchronized private fun map(context: Context): LinkedHashMap<String, JSONObject> = memory ?: LinkedHashMap<String, JSONObject>().also { m ->
        prefs(context).all.forEach { (k, v) -> (v as? String)?.let { runCatching { m[k] = JSONObject(it) } } }
        memory = m
        heardKeys.clear(); m.keys.forEach(::noteHeard)
    }
    /** Michelle 12.11. (b957ca48, search jank): "s:account:id:" → its heard key – every row asked, and that walked all entries. */
    private val heardKeys = HashMap<String, String>()
    private fun heardPrefix(key: String): String? {
        if (!key.startsWith("s:")) return null
        val a = key.indexOf(':', 2).takeIf { it > 0 } ?: return null
        val b = key.indexOf(':', a + 1).takeIf { it > 0 } ?: return null
        return key.substring(0, b + 1)
    }
    private fun noteHeard(key: String) { heardPrefix(key)?.let { heardKeys.putIfAbsent(it, key) } }

    @Synchronized fun add(context: Context, key: String, json: String, kind: String) {
        val entry = runCatching { JSONObject(json) }.getOrNull() ?: return
        entry.put("kind", kind).put("at", System.currentTimeMillis())
        map(context)[key] = entry; noteHeard(key)
        prefs(context).edit().putString(key, entry.toString()).apply()
    }
    @Synchronized fun remove(context: Context, key: String) {
        val m = map(context); m.remove(key); prefs(context).edit().remove(key).apply()
        heardPrefix(key)?.let { p -> if (heardKeys[p] == key) { heardKeys.remove(p); m.keys.firstOrNull { it.startsWith(p) }?.let { heardKeys[p] = it } } }
    }
    @Synchronized fun entry(context: Context, key: String): JSONObject? = map(context)[key]
    @Synchronized fun all(context: Context): List<Pair<String, JSONObject>> = map(context).map { (k, v) -> k to v }
    /** The heard copy of a title, without going through all entries. */
    @Synchronized fun heard(context: Context, prefix: String): Pair<String, JSONObject>? {
        val m = map(context)
        // An id with ':' in it does not fit the short prefix – those few still look through the entries.
        if (prefix.count { it == ':' } != 3) return m.entries.firstOrNull { it.key.startsWith(prefix) }?.toPair()
        return heardKeys[prefix]?.let { k -> m[k]?.let { k to it } }
    }

    fun encode(t: Track): JSONObject = JSONObject().put("id", t.id).put("title", t.title).put("artist", t.artist).put("album", t.album)
        .put("albumId", t.albumId).put("duration", t.duration).put("number", t.number).put("disc", t.disc).put("year", t.year)
        .put("coverId", t.coverId).put("artUrl", t.artUrl).put("albumArtist", t.albumArtist)
    fun decode(j: JSONObject) = Track(j.getString("id"), j.optString("title"), j.optString("artist"), j.optString("album"), j.str("albumId"),
        j.optInt("duration"), j.int("number"), j.int("disc"), j.int("year"), j.str("coverId"), artUrl = j.str("artUrl"), albumArtist = j.str("albumArtist"))
}

/** Android's download service for "Laden": a notification with progress while titles come in. */
class Downloads : DownloadService(7, DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL, Offline.CHANNEL, R.string.downloads, R.string.downloads_text) {
    override fun getDownloadManager(): DownloadManager = Offline.manager(this)
    override fun getScheduler(): Scheduler? = null
    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification =
        DownloadNotificationHelper(this, Offline.CHANNEL).buildProgressNotification(this, R.drawable.media3_notification_small_icon, null,
            if (notMetRequirements != 0) tr("Wartet auf WLAN") else null, downloads, notMetRequirements)
}

