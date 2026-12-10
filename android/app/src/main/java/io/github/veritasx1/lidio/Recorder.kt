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
                /** A planned one ends by itself (epoch ms); 0 = when stopped. */ val endsAt: Long = 0L) {
    val started = System.currentTimeMillis()
    val titles = mutableListOf<Pair<Int, String>>()
    val gaps = mutableListOf<Pair<Int, Double>>()
    @Volatile var size = 0L
    @Volatile var done = false
    internal val stop = AtomicBoolean(false)
    fun seconds() = ((System.currentTimeMillis() - started) / 1000).toInt()
    fun sidecar(): File = File(file.parentFile, file.nameWithoutExtension + ".titel.json")
    fun saveTitles() = runCatching {
        sidecar().writeText(JSONObject().put("sender", station).put("url", url).put("beginn", started / 1000.0)
            .put("titel", JSONArray(titles.map { JSONObject().put("s", it.first).put("t", it.second) }))
            .put("luecken", JSONArray(gaps.map { JSONObject().put("s", it.first).put("dauer", it.second) })).toString(1))
    }
}

/** A recording that lies on the phone: the file, the station (its folder), the titles noted. */
data class RecordedFile(val file: File, val station: String, val titles: List<Pair<Int, String>>) {
    fun track(): Track = Track(RadioRecorder.PREFIX + file.absolutePath, file.nameWithoutExtension.substringBefore(" - "), station,
        tr("Radio-Aufnahmen"), path = android.net.Uri.fromFile(file).toString(), size = file.length(), suffix = file.extension)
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

    fun folder(context: Context): File =
        File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "Radio-Aufnahmen")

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

    /** Starts recording the station (in the foreground service, so it goes on with the app closed). */
    fun start(context: Context, s: Station, show: String = s.name, endsAt: Long = 0L, keep: Int = 0) {
        if (running.containsKey(s.id)) return
        val app = context.applicationContext
        val dir = File(folder(app), clean(show)).apply { mkdirs() }
        val name = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.ROOT).format(Date()) + " - " + clean(show)
        val rec = Recording(s.id, s.name, s.url, File(dir, "$name.part"), endsAt)
        // Card 37c2cccc: „behalten: letzte N“ – the oldest of this show go when the new one begins.
        if (keep > 0) (dir.listFiles() ?: emptyArray()).filter { it.isFile && it.extension !in setOf("part", "json") }
            .sortedByDescending { it.lastModified() }.drop(keep - 1).forEach { f -> f.delete(); File(dir, f.nameWithoutExtension + ".titel.json").delete() }
        running[s.id] = rec
        runCatching {
            val i = Intent(app, RecordService::class.java)
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i) else app.startService(i)
        }
        Thread({ run(app, rec, s.codec, s.hls) }, "Aufnahme ${s.name}").start()
    }

    fun stop(stationId: String) { running[stationId]?.stop?.set(true) }

    internal fun run(context: Context?, rec: Recording, codec: String, hls: Boolean) {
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
                            if (lost != 0L) { rec.gaps += ((lost - rec.started) / 1000).toInt() to (System.currentTimeMillis() - lost) / 1000.0; lost = 0L }
                            val write = { b: ByteArray, n: Int -> o.write(b, 0, n); rec.size += n }
                            val metaint = c.getHeaderField("icy-metaint")?.toIntOrNull() ?: 0
                            c.inputStream.use { input ->
                                if (metaint > 0) readIcy(input, metaint, write, { t ->
                                    if (t.isNotEmpty() && rec.titles.lastOrNull()?.second != t) { rec.titles += rec.seconds() to t; rec.saveTitles() }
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
            if (rec.size > 0) {
                val k = kind ?: "mp3"
                var final = File(rec.file.parentFile, rec.file.nameWithoutExtension + ".$k"); var n = 2
                while (final.exists()) { final = File(rec.file.parentFile, "${rec.file.nameWithoutExtension} ($n).$k"); n++ }
                if (rec.file.renameTo(final)) rec.file = final
                rec.saveTitles()
            } else rec.file.delete()
            rec.done = true
            running.remove(rec.stationId)
            revision.intValue++
            if (running.isEmpty()) context?.let { runCatching { it.stopService(Intent(it, RecordService::class.java)) } }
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

    /** What lies in the recordings folder, newest first. */
    fun recordings(context: Context): List<RecordedFile> {
        val root = folder(context)
        return (root.listFiles() ?: return emptyList()).filter { it.isDirectory }.flatMap { dir ->
            (dir.listFiles() ?: emptyArray()).filter { it.isFile && it.extension != "part" && it.extension != "json" }.map { f ->
                val titles = runCatching {
                    val a = JSONObject(File(dir, f.nameWithoutExtension + ".titel.json").readText()).getJSONArray("titel")
                    (0 until a.length()).map { a.getJSONObject(it).let { o -> o.getInt("s") to o.getString("t") } }
                }.getOrDefault(emptyList())
                RecordedFile(f, dir.name, titles)
            }
        }.sortedByDescending { it.file.lastModified() }
    }

    fun delete(r: RecordedFile) { r.file.delete(); File(r.file.parentFile, r.file.nameWithoutExtension + ".titel.json").delete(); revision.intValue++ }
}

/** Keeps the recordings going with the app closed: a quiet notification while one runs. */
class RecordService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Radio-Aufnahmen"), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        val names = RadioRecorder.running.values.joinToString(", ") { it.station }
        val n: Notification = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this))
            .setSmallIcon(R.drawable.media3_notification_small_icon).setOngoing(true).setContentIntent(open)
            .setContentTitle(tr("Nimmt auf")).setContentText(names).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(9, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(9, n)
        if (RadioRecorder.running.isEmpty()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        return START_NOT_STICKY
    }

    companion object { const val CHANNEL = "aufnahmen" }
}
