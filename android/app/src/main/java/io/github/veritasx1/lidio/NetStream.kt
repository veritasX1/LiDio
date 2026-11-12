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
    /** The player opened a title again in the middle (a stall, the network changed) – no tap. */
    fun reopen(key: String, position: Long, reason: String) = write("neuoeffnen", key, "grund" to reason, "pos" to position)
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
    Offline, Unavailable, SignIn, Timeout, Blocked, Refused;

    fun text(): String = when (this) {
        Offline -> tr("Kein Netz")
        Unavailable -> tr("Titel nicht verfügbar")
        SignIn -> tr("YouTube verlangt Anmeldung")
        Timeout -> tr("Zeitüberschreitung")
        Blocked -> tr("Quelle sperrt gerade (zu viele Anfragen)")
        Refused -> tr("Quelle lehnt ab")
    }

    companion object {
        /** Whether a failure leaves the whole site alone for a while: its 429 or 401 – a 403 is often one title (a region, an
         *  address run out), so YouTube stays open after one. */
        fun closesSource(e: Throwable?): Boolean {
            var t: Throwable? = e
            while (t != null) {
                val m = (t.message ?: "").lowercase()
                if ("http error 429" in m || "too many requests" in m || "sperrt gerade" in m || "http error 401" in m || "unauthorized" in m || "lehnt ab" in m) return true
                t = t.cause
            }
            return false
        }

        /** Reads the reason out of whatever went wrong (the loader's words, the network's exceptions). */
        fun of(e: Throwable?): NetReason {
            var t: Throwable? = e
            while (t != null) {
                if (t is java.net.UnknownHostException || t is java.net.ConnectException || t is java.net.NoRouteToHostException) return Offline
                if (t is java.net.SocketTimeoutException || t is java.util.concurrent.TimeoutException) return Timeout
                val m = (t.message ?: "").lowercase()
                // Michelle 12.11.: SoundCloud's „HTTP Error 429“ came out as „Kein Netz“ (yt-dlp says „Unable to download …“).
                // Michelle 12.11.: only the HTTP status – „429“ alone also matched title numbers (soundcloud:tracks:1142950).
                if ("http error 429" in m || "too many requests" in m || "sperrt gerade" in m) return Blocked
                // Michelle 12.11.: next SoundCloud answered 401 – the source turns LiDio away; no network fault either. 403 the same
                // (YouTube's usual refusal), but that one does not close the whole source (see closesSource).
                if ("http error 401" in m || "unauthorized" in m || "lehnt ab" in m || "http error 403" in m || "forbidden" in m) return Refused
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

    @Synchronized internal fun keep(context: Context, page: String, part: StreamPart) {
        val until = until(part.url)
        known[page] = Kept(part, until)
        prefs(context).edit().putString(page, JSONObject().put("url", part.url).put("headers", JSONObject(part.headers)).put("until", until).toString()).apply()
    }

    @Synchronized fun forget(context: Context, page: String) { known.remove(page); prefs(context).edit().remove(page).apply() }

    fun isKnown(context: Context, page: String) = cached(context, page) != null

    /** How long a blocking source (HTTP 429) is left alone. */
    const val BLOCK_MS = 10 * 60_000L
    private val blockedUntil = ConcurrentHashMap<String, Long>()
    private val refusedBy = ConcurrentHashMap<String, Boolean>()
    internal fun hostOf(page: String): String = runCatching { java.net.URI(page).host }.getOrNull()?.removePrefix("www.")?.removePrefix("m.") ?: ""
    internal fun block(host: String, now: Long = SystemClock.elapsedRealtime()) { if (host.isNotEmpty()) blockedUntil[host] = now + BLOCK_MS }
    internal fun blocked(host: String, now: Long = SystemClock.elapsedRealtime()): Boolean {
        val until = blockedUntil[host] ?: return false
        if (now < until) return true
        blockedUntil.remove(host, until); return false
    }

    /** The sound's address – from the phone, or the one being fetched already, or fetched now (blocking). */
    fun resolve(context: Context, page: String, early: Boolean = false): StreamPart {
        cached(context, page)?.let { NetLog.resolved(page, "speicher", 0, early); return it }
        // Michelle 12.11. (SoundCloud 429): a source that blocks is left alone for a while – asking on (the next titles ahead,
        // the next tap) only keeps the block up. Fails at once with the same reason.
        val host = hostOf(page)
        refusedBy[host]?.let { if (blocked(host)) throw java.io.IOException(if (it) "Quelle lehnt ab: $host" else "Quelle sperrt gerade (zu viele Anfragen): $host") }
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
            val why = NetReason.of(e)
            if (NetReason.closesSource(e)) { refusedBy[host] = why == NetReason.Refused; block(host) }
            NetLog.failed(page, why, SystemClock.elapsedRealtime() - start)
            mine.completeExceptionally(e)
            throw e
        } finally { running.remove(page, mine) }
    }

    /** The first 64 KB of a title found ahead (Michelle 10.11.: from the address to the sound ~0.9 s, mostly the TLS to googlevideo):
     *  the player starts from these at once while the rest is opened behind them. Kept for at most 6 titles, in memory only. */
    class Head(val url: String, val bytes: ByteArray, val total: Long)
    private val heads = object : LinkedHashMap<String, Head>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Head>?) = size > 6
    }
    @Synchronized fun head(page: String, url: String): Head? = heads[page]?.takeIf { it.url == url }
    @Synchronized private fun hasHead(page: String) = heads.containsKey(page)
    @Synchronized private fun keepHead(page: String, head: Head) { heads[page] = head }

    private fun fetchHead(page: String, part: StreamPart) {
        if (head(page, part.url) != null) return
        val c = java.net.URL(part.url).openConnection() as java.net.HttpURLConnection
        try {
            c.connectTimeout = 8_000; c.readTimeout = 8_000
            part.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setRequestProperty("Range", "bytes=0-65535")
            if (c.responseCode != 206) return
            val total = c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: return
            val bytes = c.inputStream.use { it.readBytes() }
            if (bytes.isNotEmpty() && bytes.size < total) keepHead(page, Head(part.url, bytes, total))
        } finally { c.disconnect() }
    }

    /** The tapped title: its address is asked for in the same moment, not only when the player gets round to opening it
     *  (Michelle 10.11.: after the app's start that came ~0.9 s after the tap). The player then joins this fetch. */
    fun startNow(context: Context, page: String) {
        val app = context.applicationContext
        if (cached(app, page) != null || running.containsKey(page)) return
        Thread({ runCatching { resolve(app, page) } }, "LiDioNetz-jetzt").apply { isDaemon = true }.start()
    }

    /** Finds these addresses ahead, quietly, two at a time. Michelle's measurement (10.11.): with the loader (yt-dlp) every
     *  address costs the phone ~10 s of a full core – battery and warmth. So ahead in number only with a light finder;
     *  with the loader alone at most one title. The same on WLAN and mobile data (Olaf 10.11.: unlimited data, every function
     *  fully in both networks). */
    fun prefetch(context: Context, pages: List<String>) {
        val app = context.applicationContext
        val allowed = if (Variant.lightFinder) pages.distinct() else pages.distinct().take(1)
        // A title whose address is already kept still gets its first 64 KB (the test found it skipped).
        allowed.filter { (cached(app, it) == null || !hasHead(it)) && !running.containsKey(it) }.forEach { page ->
            ahead.execute {
                try { fetchHead(page, resolve(app, page, early = true)) }
                catch (e: Throwable) {
                    // Michelle 10.11.: right after the WLAN came back three of them failed as "offline" – once more, a little later.
                    val why = NetReason.of(e)
                    if (why == NetReason.Offline || why == NetReason.Timeout) runCatching {
                        Thread.sleep(3_000); fetchHead(page, resolve(app, page, early = true))
                    }
                }
            }
        }
    }
}

/** Opens a "lidionetz:" title: finds its address, then reads it like any web address (with the headers the site wants). */
class NetDataSource(private val context: Context) : DataSource {
    private var inner: DataSource? = null
    private val listeners = mutableListOf<TransferListener>()
    override fun addTransferListener(transferListener: TransferListener) { listeners += transferListener }
    private var head: NetStream.Head? = null
    private var headAt = 0
    private var rest: java.util.concurrent.Future<DataSource>? = null
    private var uri: Uri? = null

    private fun connect(part: StreamPart, spec: DataSpec): Pair<DataSource, Long> {
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(part.headers)
            .setConnectTimeoutMs(8_000).setReadTimeoutMs(8_000)
            .apply { part.headers["User-Agent"]?.let { setUserAgent(it) } }.createDataSource()
        listeners.forEach(http::addTransferListener)
        return http to http.open(spec.buildUpon().setUri(Uri.parse(part.url)).build())
    }

    /** Card 567ef35c: only an address that has run out or belongs to another network (403/410 – after WLAN ↔ mobile data) is
     *  asked for once more, at the same position; any other error is the title's or the network's. */
    private fun open(page: String, spec: DataSpec, known: StreamPart? = null): Pair<DataSource, Long> =
        try { connect(known ?: NetStream.resolve(context, page), spec) }
        catch (e: HttpDataSource.InvalidResponseCodeException) {
            if (e.responseCode != 403 && e.responseCode != 410) throw e
            NetLog.reopen(page, spec.position, "netz")
            NetStream.forget(context, page)
            connect(NetStream.resolve(context, page), spec)
        }

    override fun open(dataSpec: DataSpec): Long {
        val page = NetStream.page(dataSpec.uri)
        uri = dataSpec.uri
        if (dataSpec.position > 0) NetLog.reopen(page, dataSpec.position, "position")
        val part = NetStream.resolve(context, page)
        val found = if (dataSpec.position == 0L && dataSpec.length == androidx.media3.common.C.LENGTH_UNSET.toLong()) NetStream.head(page, part.url) else null
        if (found != null) {
            // A title found ahead: its first 64 KB are here – the sound starts from them, the rest connects meanwhile.
            head = found; headAt = 0
            val restSpec = dataSpec.buildUpon().setPosition(found.bytes.size.toLong()).build()
            rest = opener.submit<DataSource> { open(page, restSpec, part).first }
            return found.total
        }
        val (http, length) = open(page, dataSpec, part)
        inner = http
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val h = head
        if (h != null && headAt < h.bytes.size) {
            val n = minOf(length, h.bytes.size - headAt)
            System.arraycopy(h.bytes, headAt, buffer, offset, n); headAt += n
            return n
        }
        if (inner == null) rest?.let { f ->
            inner = try { f.get() } catch (e: java.util.concurrent.ExecutionException) { throw (e.cause as? java.io.IOException) ?: java.io.IOException(e.cause) }
        }
        return inner?.read(buffer, offset, length) ?: androidx.media3.common.C.RESULT_END_OF_INPUT
    }
    override fun getUri(): Uri? = inner?.uri ?: uri
    override fun close() {
        rest?.let { f -> if (!f.cancel(true) && inner == null) runCatching { f.get().close() } }
        rest = null; head = null
        inner?.close(); inner = null
    }

    private companion object {
        val opener: java.util.concurrent.ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "LiDioNetz-rest").apply { isDaemon = true } }
    }
    override fun getResponseHeaders(): Map<String, List<String>> = inner?.responseHeaders ?: emptyMap()
}
