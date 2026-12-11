package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Card 37c2cccc (R2): record a station on the phone – the stream as it comes (no re-encoding, original quality). The titles the
 *  station sends (ICY) are noted with their time beside the file (<name>.titel.json): chapters, and where card ab24312a (R3) cuts.
 *  A broken connection is taken up again, the gap noted, the part kept. The same steps as Ubuntu's recorder.py. */
class Recording(val stationId: String, val station: String, val url: String, var file: File,
                /** A planned one ends by itself (epoch ms); 0 = when stopped. */ val endsAt: Long = 0L,
                /** Card ab24312a: one file per song instead of the whole stream. */ val split: Boolean = false,
                /** Where it is kept in [RadioRecorder.running]: the station's id, a plan's „plan:<id>“ (Michelle 10.12.: a plan also
                 *  runs while the same station is recorded by hand – a second stream). */ val key: String = stationId,
                /** Card 0ffe48fb: only the songs this wants are kept (the wish list); null = every song. */
                val want: ((String, String) -> Boolean)? = null,
                /** Card 0ffe48fb: told of every song kept (artist, title). */
                val onSong: ((String, String) -> Unit)? = null,
                /** Card b11efaae: the genre the songs are filed under (Radio-Mitschnitte/<Genre>/<Interpret>/) and tagged with. */
                val genre: String? = null) {
    /** The songs saved (split). */
    val snippets = mutableListOf<Stored>()
    /** Card de5c53aa: where the finished file goes (null: it stays beside [file] – tests), and its folder there (the show). */
    @Volatile var store: Ablage? = null
    var folder: String = ""
    val started = System.currentTimeMillis()
    val titles = mutableListOf<Pair<Int, String>>()
    val gaps = mutableListOf<Pair<Int, Double>>()
    @Volatile var size = 0L
    @Volatile var done = false
    internal val stop = AtomicBoolean(false)
    /** Stopped by the listener (not by its planned end or a lost station). */
    @Volatile var byHand = false
    fun seconds() = ((System.currentTimeMillis() - started) / 1000).toInt()
    fun sidecar(): File = File(file.parentFile, file.nameWithoutExtension + ".titel.json")
    fun saveTitles() = runCatching {
        sidecar().writeText(JSONObject().put("sender", station).put("url", url).put("beginn", started / 1000.0)
            .put("titel", JSONArray(titles.map { JSONObject().put("s", it.first).put("t", it.second) }))
            .put("luecken", JSONArray(gaps.map { JSONObject().put("s", it.first).put("dauer", it.second) })).toString(1))
    }
}

/** Card ab24312a (R3): cuts the stream at the station's title changes into one file per song, in the collection
 *  „Radio-Mitschnitte“. Left out (Claude 10.12.): the first piece (the song had begun), the last (stopped in it), anything under
 *  [min] seconds (jingles, adverts), pieces without a real title (talk, adverts – Radio.songOf) and songs already there. */
class Splitter(private val rec: Recording, private val kind: String, private val store: Ablage, private val clock: () -> Long = System::currentTimeMillis) {
    constructor(rec: Recording, kind: String, root: File, clock: () -> Long = System::currentTimeMillis) : this(rec, kind, FileAblage(root, "Test"), clock)
    private class Piece(val out: FileOutputStream, val file: File, var song: String?, val began: Long, val whole: Boolean) {
        var bytes = 0L
        /** Where a title that is no song (the station's name, an advert) came in the middle – the song may have ended there. */
        var mark = -1L
        var markAt = 0L
        /** Where [tail] seconds after the mark ran out – the song is over by then at the latest. */
        var cut = -1L
    }
    /** The last [pre] seconds of sound – a station names a song a little after it began. */
    private val recent = ArrayDeque<Pair<Long, ByteArray>>()
    /** The station named a title since (re)connecting – only a change after that makes a whole song. */
    private var named = false
    private var piece: Piece? = null
    private var n = 0
    val saved = mutableListOf<Stored>()

    private fun open(song: String?, whole: Boolean) {
        n++
        val f = File(rec.file.parentFile, "${rec.file.nameWithoutExtension}.stueck$n.part")
        val p = Piece(FileOutputStream(f), f, song, clock(), whole)
        if (whole) recent.forEach { (_, c) -> p.out.write(c); p.bytes += c.size }
        piece = p
    }

    fun write(b: ByteArray, len: Int) {
        val p = piece ?: run { open(null, false); piece!! }
        val now = clock()
        if (p.mark >= 0 && p.cut < 0 && now - p.markAt >= tail * 1000L) p.cut = p.bytes
        p.out.write(b, 0, len); p.bytes += len
        if (pre > 0) { recent.addLast(now to b.copyOf(len)); while (recent.isNotEmpty() && recent.first().first <= now - pre * 1000L) recent.removeFirst() }
    }

    /** „Interpret - Titel“ that is no programme note: a title without an artist, or one that begins with the station's own
     *  name (Michelle 10.12., „1LIVE Plan B“), is a show. */
    private fun isSong(song: String?): Boolean {
        if (song == null) return false
        val artist = RadioRecorder.splitSong(song).first
        val core = rec.station.split(Regex("[|(\\[–—]| - ")).first().trim()
        return artist.isNotEmpty() && !(core.length >= 3 && song.startsWith(core, ignoreCase = true))
    }

    fun title(raw: String) {
        val song = Radio.songOf(raw, rec.station)
        if (!named) { named = true; val p = piece; if (p != null) p.song = song else open(song, false); return }
        val p = piece
        if (p != null && song == p.song) { p.mark = -1; return }          // the song's title came back: what lay between belongs to it
        // Michelle 11.12. (b11efaae): 1LIVE names only itself 120 s into a song that still runs, and changes titles once a
        // minute – so the station's name ends a song only when another song follows (cut there), or after [tail] seconds.
        if (p != null && isSong(p.song) && !isSong(song)) { if (p.mark < 0) { p.mark = p.bytes; p.markAt = clock() }; return }
        finish(true); open(song, true)
    }

    fun finish(complete: Boolean) {
        if (!complete) named = false
        val p = piece ?: return
        piece = null
        runCatching { p.out.close() }
        // A song followed by a title that is no song is over – also when the recording stops after it.
        val ended = p.mark >= 0
        if (p.cut >= 0) runCatching { java.io.RandomAccessFile(p.file, "rw").use { it.setLength(p.cut) } }
        val (artist, title) = RadioRecorder.splitSong(p.song ?: "")
        val keep = (complete || ended) && p.whole && isSong(p.song) && (if (ended) p.markAt else clock()) - p.began >= min * 1000L &&
            rec.want?.invoke(artist, title) != false &&
            !RadioRecorder.isKnown(store, artist, title)
        if (!keep) { p.file.delete(); return }
        // Card de5c53aa (Olaf 11.12.): Mitschnitte/[<Genre>/]<Interpret>/, the wish list's catches in Wunschliste/<Interpret>/.
        val who = RadioRecorder.clean(artist.ifEmpty { "Unbekannt" })
        val folders = if (rec.genre != null) listOf(Ablage.CAPTURES, RadioRecorder.clean(rec.genre), who)
            else if (rec.want != null) listOf(Ablage.WISHES, who) else listOf(Ablage.CAPTURES, who)
        val dest = try {
            store.put(folders, RadioRecorder.clean((if (artist.isNotEmpty()) "$artist - " else "") + title, 150) + ".$kind") { o ->
                if (kind == "mp3" || kind == "aac") o.write(RadioRecorder.id3(artist, title, "Radio-Mitschnitte",
                    rec.station + " · " + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date()), rec.genre ?: "Radio"))
                p.file.inputStream().use { it.copyTo(o) }
            }
        } catch (e: IOException) {
            // the place is gone (a card taken out): keep the song beside the recording – it is listed and moves later
            val keepIt = File(p.file.parentFile, RadioRecorder.clean("$artist - $title", 150) + ".$kind")
            if (!p.file.renameTo(keepIt)) p.file.delete()
            return
        }
        p.file.delete()
        RadioRecorder.known(store) += RadioRecorder.songKey(artist, title)
        saved += dest
        rec.onSong?.let { runCatching { it(artist, title) } }
    }

    companion object {
        @Volatile var min = 60
        /** Seconds of sound before a title change that go with the new song. */
        @Volatile var pre = 10
        /** Seconds a song may go on after the station named only itself. */
        @Volatile var tail = 120
    }
}

/** A recording that lies on the phone: the file, the station (its folder), the titles noted. */
data class RecordedFile(val file: Stored, val station: String, val titles: List<Pair<Int, String>>) {
    fun track(): Track = if (!Regex("^\\d{4}-\\d{2}-\\d{2}").containsMatchIn(file.name)) RadioRecorder.splitSong(file.nameWithoutExtension).let { (a, t) ->
        // Card ab24312a: a song of „Radio-Mitschnitte“ – its own artist and title.
        Track(RadioRecorder.PREFIX + file.path, t, a.ifEmpty { station }, tr("Radio-Mitschnitte"), path = file.path,
            size = file.length(), suffix = file.extension) }
    else Track(RadioRecorder.PREFIX + file.path, file.nameWithoutExtension.substringBefore(" - "), station,
        tr("Radio-Aufnahmen"), path = file.path, size = file.length(), suffix = file.extension)
}

object RadioRecorder {
    const val PREFIX = "aufnahme:"
    private val KINDS = mapOf("audio/mpeg" to "mp3", "audio/mp3" to "mp3", "audio/aac" to "aac", "audio/aacp" to "aac", "audio/x-aac" to "aac",
        "audio/ogg" to "ogg", "application/ogg" to "ogg", "audio/opus" to "opus", "audio/flac" to "flac", "audio/x-flac" to "flac",
        "video/mp2t" to "ts", "audio/mp4" to "m4a")

    /** Running recordings by station id – the page and the bar follow it. */
    val running = mutableStateMapOf<String, Recording>()
    /** Counts finished recordings (the list on the radio page reloads). */
    val revision = mutableIntStateOf(0)
    /** Opens a connection – tests swap it. */
    internal var open: (String, Boolean) -> HttpURLConnection = { url, icy ->
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000; readTimeout = 15000; instanceFollowRedirects = true
            setRequestProperty("User-Agent", Radio.userAgent)
            if (icy) setRequestProperty("Icy-MetaData", "1")
        }
    }

    /** Card de5c53aa: a running recording lies in the app's own buffer; finished, it goes to [Ablage.current]. */
    fun folder(context: Context): File = File(context.getExternalFilesDir(null) ?: context.filesDir, "Radio-Puffer")
    /** The titles a recording noted – kept in the app (a .json does not belong among the songs of Music/LiDio). */
    fun titlesFile(context: Context, show: String, base: String): File = File(File(File(context.filesDir, "Radio-Titel"), show), "$base.titel.json")

    fun clean(text: String, n: Int = 80): String =
        text.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]+"""), " ").replace(Regex("\\s+"), " ").trim(' ', '.').take(n).trim().ifEmpty { "Radio" }

    fun kindOf(contentType: String?, url: String, codec: String = ""): String {
        KINDS[contentType?.substringBefore(';')?.trim()?.lowercase()]?.let { return it }
        val ext = URL(url).path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        if (ext in setOf("mp3", "aac", "ogg", "opus", "flac", "m4a")) return ext
        return mapOf("MP3" to "mp3", "AAC" to "aac", "AAC+" to "aac", "OGG" to "ogg", "OPUS" to "opus", "FLAC" to "flac")[codec.uppercase()] ?: "mp3"
    }

    fun icyTitle(block: ByteArray): String? {
        val text = runCatching { String(block, Charsets.UTF_8) }.getOrDefault(String(block, Charsets.ISO_8859_1))
        val raw = Regex("StreamTitle='(.*?)';", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1) ?: return null
        return if (raw.contains('�')) Regex("StreamTitle='(.*?)';", RegexOption.DOT_MATCHES_ALL)
            .find(String(block, Charsets.ISO_8859_1))?.groupValues?.get(1)?.trim() else raw.trim()
    }

    /** Splits an ICY stream: the sound to [write], each title to [onTitle]. Returns when the stream ends or [stop] is set. */
    fun readIcy(input: InputStream, metaint: Int, write: (ByteArray, Int) -> Unit, onTitle: (String) -> Unit, stop: AtomicBoolean) {
        val buf = ByteArray(16384)
        while (!stop.get()) {
            var left = metaint
            while (left > 0) {
                val n = input.read(buf, 0, minOf(left, buf.size))
                if (n < 0) return
                write(buf, n); left -= n
            }
            val len = input.read()
            if (len < 0) return
            val size = len * 16
            if (size == 0) continue
            val block = ByteArray(size); var got = 0
            while (got < size) { val n = input.read(block, got, size - got); if (n < 0) return; got += n }
            icyTitle(block)?.let(onTitle)
        }
    }

    fun isRecording(stationId: String) = running.containsKey(stationId)


    /** „Interpret - Titel“ → (Interpret, Titel); without a dash the whole is the title. */
    fun splitSong(song: String): Pair<String, String> {
        for (sep in listOf(" - ", " – ", " — ", " / ")) if (song.contains(sep)) return song.substringBefore(sep).trim() to song.substringAfter(sep).trim()
        return "" to song.trim()
    }

    fun songKey(artist: String, title: String): String {
        fun norm(x: String) = x.lowercase().replace(Regex("\\W+"), " ").trim()
        return norm(artist) + "|" + norm(title)
    }

    /** Every song in the collection – also in the genre folders (card b11efaae): no doubles across all stations and genres. */
    private val knownCache = HashMap<String, MutableSet<String>>()
    /** The songs already in Mitschnitte/ and Wunschliste/ of [store] – read once, then kept up to date. */
    fun known(store: Ablage): MutableSet<String> = synchronized(knownCache) {
        knownCache.getOrPut(store.id) { java.util.Collections.synchronizedSet(HashSet(
            (store.list(Ablage.CAPTURES) + store.list(Ablage.WISHES)).map { splitSong(it.nameWithoutExtension).let { (a, t) -> songKey(a, t) } })) }
    }
    fun isKnown(store: Ablage, artist: String, title: String) = songKey(artist, title) in known(store)
    /** The place changed or files moved: read again. */
    fun forget() = synchronized(knownCache) { knownCache.clear() }

    fun knownSongs(root: File): Set<String> = songFiles(root).map { splitSong(it.nameWithoutExtension).let { (a, t) -> songKey(a, t) } }.toSet()

    /** The songs under <root>/<Interpret>/ and <root>/<Genre>/<Interpret>/. */
    fun songFiles(root: File): List<File> = root.walkTopDown().maxDepth(4)
        .filter { it.isFile && it.extension != "part" && it.parentFile != root }.toList()

    /** An ID3v2.3 tag (UTF-16 text) – before MP3 or AAC (ADTS) frames players read it like the file's own tags. */
    fun id3(artist: String, title: String, album: String, comment: String = "", genre: String = "Radio"): ByteArray {
        val bom = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        fun utf16(v: String) = bom + v.toByteArray(Charsets.UTF_16LE)
        fun frame(id: String, body: ByteArray) = id.toByteArray() + java.nio.ByteBuffer.allocate(4).putInt(body.size).array() + byteArrayOf(0, 0) + body
        fun text(id: String, v: String) = frame(id, byteArrayOf(1) + utf16(v))
        var frames = text("TPE1", artist) + text("TIT2", title) + text("TALB", album) + text("TCON", genre)
        if (comment.isNotEmpty()) frames += frame("COMM", byteArrayOf(1) + "deu".toByteArray() + utf16("") + byteArrayOf(0, 0) + utf16(comment))
        val n = frames.size
        return "ID3".toByteArray() + byteArrayOf(3, 0, 0, ((n shr 21) and 0x7F).toByte(), ((n shr 14) and 0x7F).toByte(), ((n shr 7) and 0x7F).toByte(), (n and 0x7F).toByte()) + frames
    }

    /** The collection „Radio-Mitschnitte“ on the phone, newest first. */
    fun snippets(context: Context): List<Stored> = Ablage.current(context).let { it.list(Ablage.CAPTURES) + it.list(Ablage.WISHES) }
        .sortedByDescending { it.lastModified() }

    /** Card b11efaae: the genre a song was filed under – null for one beside the genres (<root>/<Interpret>/). */
    fun genreOf(f: Stored): String? = when {
        f.folders.firstOrNull() == Ablage.WISHES -> tr("Wunschliste")
        f.folders.size >= 3 -> f.folders[1]
        else -> null
    }

    /** Starts recording the station (in the foreground service, so it goes on with the app closed). */
    fun start(context: Context, s: Station, show: String = s.name, endsAt: Long = 0L, keep: Int = 0, split: Boolean = false, key: String = s.id,
              want: ((String, String) -> Boolean)? = null, onSong: ((String, String) -> Unit)? = null, genre: String? = null) {
        if (running.containsKey(key)) return
        val app = context.applicationContext
        val dir = File(folder(app), clean(show)).apply { mkdirs() }
        val name = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.ROOT).format(Date()) + " - " + clean(show)
        var file = File(dir, "$name.part"); var n = 2
        while (file.exists()) { file = File(dir, "$name ($n).part"); n++ }
        val rec = Recording(s.id, s.name, s.url, file, endsAt, split, key, want, onSong, genre)
        val store = Ablage.current(app)
        rec.store = store; rec.folder = clean(show)
        // Card 37c2cccc: „behalten: letzte N“ – the oldest of this show go when the new one begins.
        if (keep > 0) Thread {
            runCatching { store.list(Ablage.RECORDINGS).filter { it.folders.getOrNull(1) == rec.folder }.sortedByDescending { it.lastModified() }
                .drop(keep - 1).forEach { f -> store.delete(f); titlesFile(app, rec.folder, f.nameWithoutExtension).delete() } }
            revision.intValue++
        }.start()
        running[key] = rec
        marker(app)
        runCatching {
            val i = Intent(app, RecordService::class.java)
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i) else app.startService(i)
        }
        Thread({ run(app, rec, s.codec, s.hls) }, "Aufnahme ${s.name}").start()
    }

    /** Michelle 11.12.: one plain sign that something records (before installing over it): Android/data/…/files/Radio-Puffer/
     *  nimmt-auf.txt – a line per recording while any runs, gone when none does. */
    fun marker(context: Context) = runCatching {
        val f = File(folder(context).apply { mkdirs() }, "nimmt-auf.txt")
        val now = running.values.toList()
        if (now.isEmpty()) f.delete()
        else f.writeText(now.joinToString("\n") { r -> "${r.key}\t${r.station}\tseit " +
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(r.started)) } + "\n")
    }

    fun stop(stationId: String) { running[stationId]?.let { it.byHand = true; it.stop.set(true) } }

    /** Card 37c2cccc: a planned recording that ended early (the station was gone for three minutes) – what to tell, or null. */
    fun failure(rec: Recording, now: Long = System.currentTimeMillis()): Pair<String, String>? {
        if (rec.endsAt <= 0 || rec.byHand || rec.want != null || rec.genre != null || now >= rec.endsAt - 30_000) return null
        val show = rec.file.nameWithoutExtension.substringAfter(" - ", rec.station).substringBefore(" (")
        val minutes = ((now - rec.started) / 60_000).toInt()
        return if (rec.size <= 0 && rec.snippets.isEmpty())
            tr("Aufnahme „{show}“ fehlgeschlagen", "show" to show) to tr("{station} war nicht erreichbar.", "station" to rec.station)
        else tr("Aufnahme „{show}“ unvollständig", "show" to show) to
            tr("{station} war nicht mehr erreichbar – gespeichert sind die ersten {min} Min.", "station" to rec.station, "min" to minutes)
    }

    private fun tellFailure(context: Context, title: String, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(FAILED) == null)
            manager.createNotificationChannel(NotificationChannel(FAILED, tr("Fehlgeschlagene Aufnahmen"), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 1, context.packageManager.getLaunchIntentForPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE)
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, FAILED) else Notification.Builder(context))
            .setSmallIcon(R.drawable.media3_notification_small_icon).setAutoCancel(true).setContentIntent(open)
            .setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).build()
        runCatching { manager.notify(("fehler" + title).hashCode(), n) }
    }
    private const val FAILED = "aufnahme-fehler"


    internal fun run(context: Context?, rec: Recording, codec: String, hls: Boolean) {
        var splitter: Splitter? = null
        if (rec.endsAt > 0) Thread({
            while (!rec.done && !rec.stop.get()) { if (System.currentTimeMillis() >= rec.endsAt) rec.stop.set(true); Thread.sleep(1000) }
        }, "Aufnahme-Ende").apply { isDaemon = true }.start()
        var kind: String? = null
        var out: FileOutputStream? = null
        var lost = 0L
        try {
            while (!rec.stop.get()) {
                try {
                    if (hls || rec.url.substringBefore('?').endsWith(".m3u8")) {
                        kind = kind ?: "aac"
                        out = out ?: FileOutputStream(rec.file, true)
                        hls(rec, out!!)
                    } else {
                        val c = open(rec.url, true)
                        try {
                            if (kind == null) kind = kindOf(c.contentType, rec.url, codec)
                            val o = out ?: FileOutputStream(rec.file, true).also { out = it }
                            if (lost != 0L) { rec.gaps += ((lost - rec.started) / 1000).toInt() to (System.currentTimeMillis() - lost) / 1000.0; lost = 0L; splitter?.finish(false) }
                            if (rec.split && splitter == null) splitter = Splitter(rec, kind!!, rec.store ?: FileAblage(File(rec.file.parentFile, "LiDio"), "Test"))
                            val sp = splitter
                            val write = { b: ByteArray, n: Int -> if (sp != null) sp.write(b, n) else o.write(b, 0, n); rec.size += n }
                            val metaint = c.getHeaderField("icy-metaint")?.toIntOrNull() ?: 0
                            c.inputStream.use { input ->
                                if (metaint > 0) readIcy(input, metaint, write, { t ->
                                    sp?.title(t)
                                    if (t.isNotEmpty() && rec.titles.lastOrNull()?.second != t) { rec.titles += rec.seconds() to t; if (!rec.split) rec.saveTitles() }
                                }, rec.stop)
                                else { val buf = ByteArray(16384); while (!rec.stop.get()) { val n = input.read(buf); if (n < 0) break; write(buf, n) } }
                            }
                        } finally { c.disconnect() }
                    }
                } catch (_: IOException) { }
                if (rec.stop.get()) break
                if (lost == 0L) lost = System.currentTimeMillis()
                if (System.currentTimeMillis() - lost > 180_000) break        // like listening: after three minutes it gives up
                repeat(30) { if (!rec.stop.get()) Thread.sleep(100) }
            }
        } finally {
            runCatching { out?.close() }
            splitter?.let { runCatching { it.finish(false) }; rec.snippets += it.saved; rec.size = 0L }
            if (rec.size > 0) {
                val k = kind ?: "mp3"
                var final = File(rec.file.parentFile, rec.file.nameWithoutExtension + ".$k"); var n = 2
                while (final.exists()) { final = File(rec.file.parentFile, "${rec.file.nameWithoutExtension} ($n).$k"); n++ }
                if (rec.file.renameTo(final)) rec.file = final
                rec.saveTitles()
                rec.store?.let { store -> context?.let { publish(it, rec, store) } }
            } else {
                // Michelle 11.12.: a cut-up recording leaves nothing in „Radio-Aufnahmen“ – no lone .titel.json, no empty folder.
                rec.file.delete(); rec.sidecar().delete()
                rec.file.parentFile?.takeIf { (it.list() ?: arrayOf("x")).isEmpty() }?.delete()
            }
            val failed = failure(rec)
            rec.done = true
            running.remove(rec.key)
            context?.let { marker(it) }
            if (failed != null) context?.let { runCatching { tellFailure(it, failed.first, failed.second) } }
            revision.intValue++
            if (running.isEmpty()) context?.let { runCatching { it.stopService(Intent(it, RecordService::class.java)) } }
        }
    }

    /** Card de5c53aa: the finished recording goes from the buffer to Aufnahmen/<Sendung>/ – to the standard place when the
     *  chosen one is gone; when that fails too it stays in the buffer (listed, moved at the next start). Never thrown away. */
    private fun publish(context: Context, rec: Recording, store: Ablage) {
        val staged = rec.file
        for (to in listOf(store, Ablage.standard(context)).distinctBy { it.id }) {
            val done = runCatching {
                to.put(listOf(Ablage.RECORDINGS, rec.folder), staged.name, staged.length()) { o -> staged.inputStream().use { it.copyTo(o) } }
            }.getOrNull() ?: continue
            if (done.size >= 0 && done.size != staged.length()) { runCatching { to.delete(done) }; continue }
            val titles = titlesFile(context, rec.folder, done.nameWithoutExtension)
            titles.parentFile?.mkdirs()
            rec.sidecar().takeIf { it.isFile }?.let { runCatching { it.copyTo(titles, true) }; it.delete() }
            staged.delete()
            staged.parentFile?.takeIf { (it.list() ?: arrayOf("x")).isEmpty() }?.delete()
            return
        }
    }

    /** HLS: the segments one after the other as they come (the first variant of a master list). */
    private fun hls(rec: Recording, out: FileOutputStream) {
        val seen = HashSet<String>()
        var url = rec.url
        while (!rec.stop.get()) {
            val text = open(url, false).let { c -> try { c.inputStream.bufferedReader().readText() } finally { c.disconnect() } }
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) { url = URL(URL(url), lines.first { !it.startsWith("#") }).toString(); continue }
            val target = lines.firstOrNull { it.startsWith("#EXT-X-TARGETDURATION:") }?.substringAfter(':')?.toDoubleOrNull()?.toInt()?.coerceAtLeast(1) ?: 6
            for (l in lines) {
                if (l.startsWith("#") || !seen.add(l)) continue
                val c = open(URL(URL(url), l).toString(), false)
                try { c.inputStream.use { val b = it.readBytes(); out.write(b); rec.size += b.size } } finally { c.disconnect() }
            }
            if ("#EXT-X-ENDLIST" in lines) return
            repeat(target * 5) { if (!rec.stop.get()) Thread.sleep(100) }
        }
    }

    /** What lies in Aufnahmen/ of the place, newest first – and a finished one that could not leave the buffer. */
    fun recordings(context: Context): List<RecordedFile> {
        val store = Ablage.current(context)
        fun titles(f: File) = runCatching {
            val a = JSONObject(f.readText()).getJSONArray("titel")
            (0 until a.length()).map { a.getJSONObject(it).let { o -> o.getInt("s") to o.getString("t") } }
        }.getOrDefault(emptyList())
        val placed = runCatching { store.list(Ablage.RECORDINGS) }.getOrDefault(emptyList()).map { f ->
            val show = f.folders.getOrNull(1) ?: ""
            RecordedFile(f, show, titles(titlesFile(context, show, f.nameWithoutExtension)))
        }
        val buffer = folder(context)
        val left = (buffer.listFiles() ?: emptyArray()).filter { it.isDirectory }.onEach { dir ->
            // Michelle 11.12.: older cut-up recordings left a lone .titel.json behind – tidy it (never while one is running there).
            val files = dir.listFiles() ?: emptyArray()
            if (files.none { it.extension != "json" }) { files.forEach { it.delete() }; dir.delete() }
        }.filter { it.exists() }.flatMap { dir ->
            (dir.listFiles() ?: emptyArray()).filter { it.isFile && it.extension != "part" && it.extension != "json" }.map { f ->
                RecordedFile(Stored(android.net.Uri.fromFile(f), f.name, listOf(Ablage.RECORDINGS, dir.name), f.length(), f.lastModified(), file = f),
                    dir.name, titles(File(dir, f.nameWithoutExtension + ".titel.json")))
            }
        }
        return (placed + left).sortedByDescending { it.file.lastModified() }
    }

    fun delete(context: Context, r: RecordedFile) {
        val f = r.file
        if (f.file != null && f.file.absolutePath.startsWith(folder(context).absolutePath)) {
            f.file.delete(); File(f.file.parentFile, f.nameWithoutExtension + ".titel.json").delete()
        } else {
            Ablage.current(context).delete(f)
            if (f.folders.firstOrNull() == Ablage.RECORDINGS) titlesFile(context, f.folders.getOrNull(1) ?: "", f.nameWithoutExtension).delete()
        }
        forget()
        revision.intValue++
    }
}

/** Keeps the recordings going with the app closed: a quiet notification while one runs. */
class RecordService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Michelle 11.12.: „Beenden“ in the notification ends every recording the normal way (the files are finished).
        if (intent?.action == STOP) { RadioRecorder.running.keys.toList().forEach(RadioRecorder::stop); return START_NOT_STICKY }
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Radio-Aufnahmen"), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        val names = RadioRecorder.running.values.joinToString(", ") { it.station }
        val n: Notification = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this))
            .setSmallIcon(R.drawable.media3_notification_small_icon).setOngoing(true).setContentIntent(open)
            .setContentTitle(tr("Nimmt auf")).setContentText(names)
            .addAction(Notification.Action.Builder(null, tr("Beenden"),
                PendingIntent.getService(this, 3, Intent(this, RecordService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build())
            .build()
        // Michelle 11.12.: Android 15 allows dataSync only 6 h in 24 h and then ends the app hard – a recording left its .part.
        // From Android 14 the service is of its own kind (special use, no daily limit).
        if (Build.VERSION.SDK_INT >= 34) startForeground(9, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else if (Build.VERSION.SDK_INT >= 29) startForeground(9, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(9, n)
        if (RadioRecorder.running.isEmpty()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        return START_NOT_STICKY
    }

    /** Should Android still set a time limit: end the recordings properly instead of being ended under them. */
    override fun onTimeout(startId: Int, fgsType: Int) { RadioRecorder.running.keys.toList().forEach(RadioRecorder::stop); stopSelf() }

    companion object { const val CHANNEL = "aufnahmen"; const val STOP = "beenden" }
}
