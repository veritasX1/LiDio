@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Card 567ef35c: one line per step and title under the tag "LiDioNetz", for Michelle's measurement (tap → sound).
 *  The release build writes only a running number per app start (n=1, 2 …) – a title's id would tell what someone listens to;
 *  the id itself only in debug builds. The number lives in memory only and is never stored. */
object NetLog {
    const val TAG = "LiDioNetz"
    private val numbers = HashMap<String, Int>()
    private val taps = ConcurrentHashMap<String, Long>()
    private var next = 0
    /** Debug build (the app is debuggable): the line carries the title's id, too. */
    @Volatile var debug = false
    fun init(context: Context) { debug = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 }

    @Synchronized fun number(key: String): Int = numbers.getOrPut(key) { ++next }

    /** The line itself, without Android – also what the privacy test checks. */
    fun line(step: String, key: String, debug: Boolean, vararg fields: Pair<String, Any>): String =
        buildString {
            append(step).append(" n=").append(number(key))
            if (debug) append(" id=").append(key)
            fields.forEach { (k, v) -> append(' ').append(k).append('=').append(v) }
        }

    private fun write(step: String, key: String, vararg fields: Pair<String, Any>) {
        runCatching { android.util.Log.i(TAG, line(step, key, debug, *fields)) }
    }

    fun tap(key: String) { taps[key] = SystemClock.elapsedRealtime(); write("tippen", key, "t" to 0) }
    fun resolved(key: String, source: String, ms: Long, ahead: Boolean) =
        if (ahead) write("aufloesen", key, "quelle" to source, "ms" to ms, "vorab" to 1) else write("aufloesen", key, "quelle" to source, "ms" to ms)
    /** The fast way failed for this title; the loader tries next (its own "aufloesen" line follows). */
    fun fallback(key: String, reason: NetReason) = write("rueckfall", key, "grund" to reason.name.lowercase())
    fun failed(key: String, reason: NetReason, ms: Long) = write("fehler", key, "grund" to reason.name.lowercase(), "ms" to ms)
    fun firstSound(key: String) {
        val since = taps.remove(key) ?: return
        write("ersterTon", key, "ms" to SystemClock.elapsedRealtime() - since)
    }
}

/** Why an internet title could not be fetched – the reasons the loading indicator shows instead of spinning on. */
enum class NetReason {
    Offline, Unavailable, SignIn, Timeout;

    fun text(): String = when (this) {
        Offline -> tr("Kein Netz")
        Unavailable -> tr("Titel nicht verfügbar")
        SignIn -> tr("YouTube verlangt Anmeldung")
        Timeout -> tr("Zeitüberschreitung")
    }

    companion object {
        /** Reads the reason out of whatever went wrong (the loader's words, the network's exceptions). */
        fun of(e: Throwable?): NetReason {
            var t: Throwable? = e
            while (t != null) {
                if (t is java.net.UnknownHostException || t is java.net.ConnectException || t is java.net.NoRouteToHostException) return Offline
                if (t is java.net.SocketTimeoutException || t is java.util.concurrent.TimeoutException) return Timeout
                val m = (t.message ?: "").lowercase()
                if ("sign in" in m || "not a bot" in m || "anmeld" in m) return SignIn
                if ("unable to resolve host" in m || "network is unreachable" in m || "keine verbindung" in m || "kein netz" in m) return Offline
                if ("timed out" in m || "timeout" in m || "zeitüberschreitung" in m) return Timeout
                t = t.cause
            }
            return Unavailable
        }
    }
}

/** Listening before loading (card 6c9ba022), LiDio privat: a title from the internet is "lidionetz:<page address>". Only when the
 *  player opens it the loader finds the sound's real address.
 *  Card 567ef35c: an address is kept on the phone until it runs out (YouTube's "expire=", else 4 h), so it survives a restart;
 *  a title asked for twice at the same time (ahead of its turn and by the player) is fetched once; the next titles of the queue
 *  are found ahead, two at a time. */
object NetStream {
    const val scheme = "lidionetz"
    fun wrap(page: String): String = "$scheme:" + Uri.encode(page)
    fun page(uri: Uri): String = Uri.decode(uri.schemeSpecificPart)

    private class Kept(val part: StreamPart, val until: Long)
    private val known = object : LinkedHashMap<String, Kept>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Kept>?) = size > 64
    }
    private val running = ConcurrentHashMap<String, CompletableFuture<StreamPart>>()
    private val ahead = Executors.newFixedThreadPool(2) { r -> Thread(r, "LiDioNetz-vorab").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private var loaded = false

    /** Until when an address holds: YouTube writes it into the address (seconds); 10 minutes are kept back. */
    fun until(url: String, now: Long = System.currentTimeMillis()): Long {
        val expire = Regex("[?&/]expire[=/](\\d{9,11})").find(url)?.groupValues?.get(1)?.toLongOrNull()
        return if (expire != null) expire * 1000 - 10 * 60_000L else now + 4 * 3600_000L
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("netstream", Context.MODE_PRIVATE)

    @Synchronized private fun load(context: Context) {
        if (loaded) return
        loaded = true
        NetLog.init(context)
        val now = System.currentTimeMillis()
        val stale = mutableListOf<String>()
        prefs(context).all.forEach { (page, raw) ->
            val o = runCatching { JSONObject(raw as String) }.getOrNull()
            val until = o?.optLong("until") ?: 0
            if (o == null || until < now) { stale += page; return@forEach }
            val h = o.optJSONObject("headers")
            known[page] = Kept(StreamPart(o.getString("url"), h?.keys()?.asSequence()?.associateWith { h.getString(it) } ?: emptyMap()), until)
        }
        if (stale.isNotEmpty()) prefs(context).edit().apply { stale.forEach { remove(it) } }.apply()
    }

    @Synchronized private fun cached(context: Context, page: String): StreamPart? {
        load(context)
        val k = known[page] ?: return null
        if (k.until > System.currentTimeMillis()) return k.part
        known.remove(page); prefs(context).edit().remove(page).apply()
        return null
    }

    @Synchronized private fun keep(context: Context, page: String, part: StreamPart) {
        val until = until(part.url)
        known[page] = Kept(part, until)
        prefs(context).edit().putString(page, JSONObject().put("url", part.url).put("headers", JSONObject(part.headers)).put("until", until).toString()).apply()
    }

    @Synchronized fun forget(context: Context, page: String) { known.remove(page); prefs(context).edit().remove(page).apply() }

    fun isKnown(context: Context, page: String) = cached(context, page) != null

    /** The sound's address – from the phone, or the one being fetched already, or fetched now (blocking). */
    fun resolve(context: Context, page: String, early: Boolean = false): StreamPart {
        cached(context, page)?.let { NetLog.resolved(page, "speicher", 0, early); return it }
        val mine = CompletableFuture<StreamPart>()
        val other = running.putIfAbsent(page, mine)
        if (other != null) return try { other.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
        val start = SystemClock.elapsedRealtime()
        try {
            val (part, source) = Variant.find(context, page)
            keep(context, page, part)
            NetLog.resolved(page, source, SystemClock.elapsedRealtime() - start, early)
            mine.complete(part)
            return part
        } catch (e: Throwable) {
            NetLog.failed(page, NetReason.of(e), SystemClock.elapsedRealtime() - start)
            mine.completeExceptionally(e)
            throw e
        } finally { running.remove(page, mine) }
    }

    /** Finds these addresses ahead, quietly, two at a time. Michelle's measurement (10.11.): with the loader (yt-dlp) every
     *  address costs the phone ~10 s of a full core – battery and warmth. So ahead in number only with a light finder;
     *  with the loader alone at most one title. The same on WLAN and mobile data (Olaf 10.11.: unlimited data, every function
     *  fully in both networks). */
    fun prefetch(context: Context, pages: List<String>) {
        val app = context.applicationContext
        val allowed = if (Variant.lightFinder) pages.distinct() else pages.distinct().take(1)
        allowed.filter { cached(app, it) == null && !running.containsKey(it) }.forEach { page ->
            ahead.execute { runCatching { resolve(app, page, early = true) } }
        }
    }
}

/** Opens a "lidionetz:" title: finds its address, then reads it like any web address (with the headers the site wants). */
class NetDataSource(private val context: Context) : DataSource {
    private var inner: DataSource? = null
    private val listeners = mutableListOf<TransferListener>()
    override fun addTransferListener(transferListener: TransferListener) { listeners += transferListener }

    override fun open(dataSpec: DataSpec): Long {
        val page = NetStream.page(dataSpec.uri)
        fun attempt(part: StreamPart): Long {
            val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(part.headers)
                .setConnectTimeoutMs(8_000).setReadTimeoutMs(8_000)
                .apply { part.headers["User-Agent"]?.let { setUserAgent(it) } }.createDataSource()
            listeners.forEach(http::addTransferListener)
            inner = http
            return http.open(dataSpec.buildUpon().setUri(Uri.parse(part.url)).build())
        }
        return try { attempt(NetStream.resolve(context, page)) }
        catch (e: HttpDataSource.InvalidResponseCodeException) {
            // Card 567ef35c: only an address that has run out or belongs to another network (403/410) is asked for once more –
            // any other error is the title's or the network's, and a second slow fetch would only hide it.
            if (e.responseCode != 403 && e.responseCode != 410) throw e
            NetStream.forget(context, page)
            attempt(NetStream.resolve(context, page))
        }
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int) = inner?.read(buffer, offset, length) ?: -1
    override fun getUri(): Uri? = inner?.uri
    override fun close() { inner?.close(); inner = null }
    override fun getResponseHeaders(): Map<String, List<String>> = inner?.responseHeaders ?: emptyMap()
}
