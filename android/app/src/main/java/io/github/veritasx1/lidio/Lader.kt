package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Card a984b806 / 81da3351: "Auf den Server laden" – LiDio privat asks the LiDio-Lader on the own server (Pi) to load a title
 *  straight into the music library and, from a playlist, to put it in its place there. The Lader checks the Emby key itself.
 *  Address: the Emby address with port 8097 at home, "/lidio-lader" behind the outside address. */
object Lader {
    /** Card f5344b63: the Lader on the Pi writes its progress in German; the app says it in its own language. The Pi stays as it is –
     *  its seven sentences are read back into their parts. Anything unknown is shown as it came. */
    private val FIXED: Map<String, () -> String> = mapOf(
        "Geladen, aber Emby hat die Datei noch nicht eingelesen." to { tr("Geladen, aber Emby hat die Datei noch nicht eingelesen.") },
        "Hochgeladen, aber Emby hat noch nichts eingelesen." to { tr("Hochgeladen, aber Emby hat noch nichts eingelesen.") },
        "Im Netz gab es nur ein langes Mix- oder Album-Video (über 20 Minuten) – nicht geladen." to { tr("Im Netz gab es nur ein langes Mix- oder Album-Video (über 20 Minuten) – nicht geladen.") },
        "Laden dauerte über 10 Minuten – abgebrochen." to { tr("Laden dauerte über 10 Minuten – abgebrochen.") },
        "ZIP zu groß." to { tr("ZIP zu groß.") },
        "yt-dlp hat keine Datei geliefert und keinen Grund genannt." to { tr("yt-dlp hat keine Datei geliefert und keinen Grund genannt.") },
        "Datei zu groß." to { tr("Datei zu groß.") },
        "Diese Quelle lädt der Lader nicht." to { tr("Diese Quelle lädt der Lader nicht.") },
        "Keine Musikdateien in diesem Stapel." to { tr("Keine Musikdateien in diesem Stapel.") },
        "Nicht angemeldet." to { tr("Nicht angemeldet.") },
        "Nur Musikdateien, Cover-Bilder oder ZIP." to { tr("Nur Musikdateien, Cover-Bilder oder ZIP.") },
        "Stapel oder Name fehlt." to { tr("Stapel oder Name fehlt.") },
        "Bitte einen Namen für die Sammlung eingeben." to { tr("Bitte einen Namen für die Sammlung eingeben.") },
        "Titel fehlt." to { tr("Titel fehlt.") },
        "Übertragung abgebrochen." to { tr("Übertragung abgebrochen.") },
        "Emby antwortet gerade nicht – wartet …" to { tr("Emby antwortet gerade nicht – wartet …") }
    )

    fun localize(note: String): String {
        val t = note.trim()
        when (t) {
            "Lädt …" -> return tr("Lädt …")
            "Emby liest ein …" -> return tr("Emby liest ein …")
            "Vergleicht mit der Mediathek …" -> return tr("Vergleicht mit der Mediathek …")
        }
        // Michelle 12.11. (f5344b63): the Lader's reasons, too – known sentences translated, "Laden ging nicht: …" keeps yt-dlp's words.
        FIXED[t]?.let { return it() }
        if (t.startsWith("Laden ging nicht: ")) return tr("Laden ging nicht: {why}", "why" to localize(t.removePrefix("Laden ging nicht: ")))
        Regex("^Emby liest (\\d+) Titel ein …$").find(t)?.let { return tr("Emby liest {n} Titel ein …", "n" to it.groupValues[1]) }
        Regex("^Emby liest ein … (\\d+)/(\\d+)$").find(t)?.let { return tr("Emby liest ein … {a}/{b}", "a" to it.groupValues[1], "b" to it.groupValues[2]) }
        val m = Regex("^(\\d+) von (\\d+) Titeln in der Mediathek(.*)$").find(t) ?: return note
        val parts = mutableListOf(tr("{a} von {b} Titeln in der Mediathek", "a" to m.groupValues[1], "b" to m.groupValues[2]))
        var rest = m.groupValues[3]
        Regex("^, (\\d+) schlechtere Fassung\\(en\\) ersetzt").find(rest)?.let { parts += tr("{n} schlechtere Fassung(en) ersetzt", "n" to it.groupValues[1]); rest = rest.substring(it.range.last + 1) }
        Regex("^, (\\d+) schon in gleicher oder besserer Qualität da \\(behalten\\)").find(rest)?.let { parts += tr("{n} schon in gleicher oder besserer Qualität da (behalten)", "n" to it.groupValues[1]); rest = rest.substring(it.range.last + 1) }
        Regex("^, Playlist „(.*)“$").find(rest)?.let { parts += tr("Playlist „{name}“", "name" to it.groupValues[1]); rest = "" }
        Regex("^, (\\d+) Playlists$").find(rest)?.let { parts += tr("{n} Playlists", "n" to it.groupValues[1]); rest = "" }
        return if (rest.isEmpty()) parts.joinToString(", ") else note
    }

    /** Per page address: the job id and its state ("wartet", "laden", "einlesen", "fertig", "fehler") with a note. */
    val jobs = mutableStateMapOf<String, Pair<String, String>>()
    private val ids = mutableMapOf<String, String>()
    @Volatile private var reachable: Triple<String, Boolean, Long>? = null

    private fun base(account: Account, address: String): String? {
        if (account.kind != ServerKind.Emby && account.kind != ServerKind.Jellyfin) return null
        val a = Reach.normal(address)
        return if (Regex(""":8096/?$""").containsMatchIn(a)) a.replace(Regex(""":8096/?$"""), ":8097") else "$a/lidio-lader"
    }

    private fun request(url: String, account: Account, body: String? = null): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 3000; c.readTimeout = 15000
        c.setRequestProperty("X-Emby-Token", account.secret); c.setRequestProperty("X-LiDio-User", account.userId)
        if (body != null) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toByteArray()) } }
        try {
            if (c.responseCode !in 200..299) throw ServerError(runCatching { JSONObject(c.errorStream.bufferedReader().readText()).optString("error").ifEmpty { null } }.getOrNull()
                ?.let(::localize) ?: tr("Lader: Fehler {responseCode}", "responseCode" to c.responseCode))
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    /** Card 37c2cccc (R2): the radio plans on the server – the Lader hands them to the recording service there. Blocking. */
    fun live(account: Account, address: String, method: String, sub: String, body: JSONObject? = null): JSONObject {
        val b = base(account, address) ?: throw ServerError(tr("Kein eigener Server für Aufnahmen."))
        val c = URL("$b/live/$sub").openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 20000; c.requestMethod = method
        c.setRequestProperty("X-Emby-Token", account.secret); c.setRequestProperty("X-LiDio-User", account.userId)
        if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toString().toByteArray()) } }
        try {
            if (c.responseCode !in 200..299) throw ServerError(runCatching { JSONObject(c.errorStream.bufferedReader().readText()).optString("error").ifEmpty { null } }.getOrNull()
                ?: tr("Lader: Fehler {responseCode}", "responseCode" to c.responseCode))
            return JSONObject(c.inputStream.bufferedReader().readText().ifBlank { "{}" })
        } finally { c.disconnect() }
    }

    /** Is a Lader there (asked once per address; blocking)? */
    fun available(account: Account?, address: String): Boolean {
        if (!Variant.PRIVATE || account == null) return false
        val b = base(account, address) ?: return false
        // Card 7817570f (Michelle): a single "no" (Pi busy, outside the home network) was kept for the whole run – now a "yes" is kept,
        // a "no" only for a minute.
        reachable?.let { (addr, ok, at) -> if (addr == b && (ok || System.currentTimeMillis() - at < 60_000)) return ok }
        val ok = runCatching { request("$b/ping", account); true }.getOrDefault(false)
        reachable = Triple(b, ok, System.currentTimeMillis())
        return ok
    }

    private val follow = kotlinx.coroutines.MainScope()
    @Volatile private var following = false

    /** Card 7817570f (Olaf: after ↓ the title was on the phone but LiDio never showed it on the server, though the Lader had put it
     *  there): the jobs are followed here, not by the row – the row followed them only while no phone job was there, i.e. never
     *  after ↓. Each finished title is remembered as on the server, and the rows redraw (server symbol grey → ring → red). */
    fun followJobs(context: Context, account: Account, address: String) {
        synchronized(this) { if (following) return; following = true }
        val app = context.applicationContext
        follow.launch {
            try {
                while (ids.keys.any { jobs[it]?.first !in setOf("fertig", "fehler") }) {
                    kotlinx.coroutines.delay(3000)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { poll(account, address) }
                    ids.keys.filter { jobs[it]?.first == "fertig" }.forEach { Keep.onServer(app, it) }
                    Offline.revision.intValue++
                }
            } finally { synchronized(this@Lader) { following = false } }
        }
    }

    private val numbered = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Card d46a54bc (Olaf 12.11.: albums complete, in order): the album's titles without a number get their place at the source –
     *  the Lader writes it into the files it once loaded (only those, only where none is). Once per title and run; blocking,
     *  quiet – an older Lader without it just says no. Returns how many were sent. */
    fun numbers(account: Account, address: String, tracks: List<Track>, order: Map<String, Int>): Int {
        if (!Variant.PRIVATE || order.isEmpty()) return 0
        val b = base(account, address) ?: return 0
        val items = org.json.JSONArray()
        tracks.filter { it.number == null && it.id !in numbered }.forEach { t ->
            val n = order[Matcher.normal(t.title)] ?: AlbumGaps.cores(t.title).firstNotNullOfOrNull { order["core:$it"] } ?: return@forEach
            items.put(JSONObject().put("id", t.id).put("track", n)); numbered += t.id
        }
        if (items.length() == 0) return 0
        return runCatching { request("$b/nummern", account, JSONObject().put("items", items).toString()); items.length() }.getOrDefault(0)
    }

    /** A job for this title is waiting, loading or being read in (not done, not failed). */
    fun running(key: String): Boolean = jobs[key]?.first.let { it != null && it != "fertig" && it != "fehler" }

    /** Hands a title to the Lader (blocking); afterwards its state is followed with poll(). true: sent now; false: it is on its way
     *  already (Michelle 11.11.: the import said "2 von 2" while nothing had reached the Lader). */
    fun load(account: Account, address: String, hit: WebHit, playlistId: String? = null, line: String? = null, position: Int? = null,
             /** Card 3130d2bc (Olaf: an album from the internet belongs on the server as an album): its artist and the title's
              *  number on it – the Lader writes them into the tags, so the library files it under that album. */
             albumArtist: String? = null, track: Int? = null): Boolean {
        // One job per title while it runs: a second tap or a second screen does not send it again. Michelle 11.11.: once done it
        // may go again – the title may have been deleted since, or it is wanted in another playlist.
        if (running(hit.key)) return false
        val b = base(account, address) ?: throw ServerError(tr("Nur mit Emby oder Jellyfin."))
        val w = line?.let { MissingNote.wanted(it) }
        // Some imported lists only know the title ("Asereje – Asereje"): then the source's artist is the better one.
        val artist = w?.artist?.takeIf { it.isNotEmpty() && !it.equals(w.title, ignoreCase = true) } ?: hit.artist
        val body = JSONObject().put("url", hit.url).put("artist", artist).put("title", w?.title ?: hit.title)
            .put("album", hit.album ?: "").put("playlistId", playlistId).put("line", line).put("position", position)
            .put("albumartist", albumArtist).put("track", track)
        val id = JSONObject(request("$b/laden", account, body.toString())).getString("id")
        ids[hit.key] = id; jobs[hit.key] = "wartet" to ""
        // Kept so poll() can send it once more when the Lader forgot it.
        sent[hit.key] = { runCatching { JSONObject(request("$b/laden", account, body.toString())).getString("id") }.getOrNull() }
        app?.let { followJobs(it, account, address) }
        return true
    }

    /** Set by the app at start, so every job handed over is followed (card 7817570f). */
    @Volatile var app: Context? = null


    /** Card 9ce60f07 (Olaf 26.11.): login and name are checked before the first byte – a refusal in the middle of a file
     *  reached the app only as "Verbindung zum Server abgebrochen". Returns the folder name to send: the Lader's own, or – for a
     *  Lader from before (404), which refuses anything but letters, digits, "-", "." and " " – the name with "_" for the rest
     *  (the playlist keeps the real name). Blocking. */
    fun checkUpload(account: Account, address: String, batch: String): String {
        val b = base(account, address) ?: throw ServerError(tr("Nur mit Emby oder Jellyfin."))
        val c = URL("$b/hochladen/pruefen?batch=${Http.encode(batch)}").openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 15000
        c.setRequestProperty("X-Emby-Token", account.secret); c.setRequestProperty("X-LiDio-User", account.userId)
        try {
            val code = c.responseCode
            if (code == 404) return oldBatch(batch)
            if (code in 200..299) return runCatching { JSONObject(c.inputStream.bufferedReader().readText()).optString("batch") }.getOrNull()?.ifEmpty { null } ?: batch
            throw ServerError(runCatching { JSONObject(c.errorStream.bufferedReader().readText()).optString("error").ifEmpty { null } }.getOrNull()
                ?.let(::localize) ?: tr("Lader: Fehler {responseCode}", "responseCode" to code))
        } finally { c.disconnect() }
    }

    /** Card 444f277b (Apple „View Included PDF“): the booklets and books to read along (PDF/EPUB) beside an audio book's files –
     *  the Lader lists them for the book's folder (Emby id). Empty when there are none or the Lader is older (404). Blocking. */
    fun companions(account: Account, address: String, folderId: String): List<Pair<String, Long>> {
        val b = base(account, address) ?: return emptyList()
        val c = URL("$b/beilagen?id=${Http.encode(folderId)}").openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 15000
        c.setRequestProperty("X-Emby-Token", account.secret); c.setRequestProperty("X-LiDio-User", account.userId)
        return try {
            if (c.responseCode !in 200..299) emptyList()
            else JSONObject(c.inputStream.bufferedReader().readText()).optJSONArray("files")?.let { a ->
                (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optString("name") to it.optLong("size") }.filter { it.first.isNotEmpty() }
            }.orEmpty()
        } catch (e: Exception) { emptyList() } finally { c.disconnect() }
    }

    /** One of them into [target]. Blocking; false when it did not come whole. */
    fun fetchCompanion(account: Account, address: String, folderId: String, name: String, target: java.io.File): Boolean {
        val b = base(account, address) ?: return false
        val c = URL("$b/beilagen/datei?id=${Http.encode(folderId)}&name=${Http.encode(name)}").openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 30000
        c.setRequestProperty("X-Emby-Token", account.secret); c.setRequestProperty("X-LiDio-User", account.userId)
        return try {
            if (c.responseCode !in 200..299) return false
            val part = java.io.File(target.path + ".teil")
            c.inputStream.use { i -> part.outputStream().use { o -> i.copyTo(o) } }
            val whole = c.contentLengthLong.let { it < 0 || it == part.length() }
            if (whole) part.renameTo(target) else part.delete()
            whole
        } catch (e: Exception) { false } finally { c.disconnect() }
    }

    /** What a Lader from before 26.11. takes as a batch name. */
    fun oldBatch(batch: String): String = batch.replace(Regex("""[^\p{L}\p{N}_\-. ]"""), "_").take(80).trim().ifEmpty { "Upload" }

    /** Card e1f44cfb: one file (a song, a cover picture or a ZIP) into the shared upload folder "Hochgeladen/<batch>" on the
     *  server – streamed, with progress 0..1. Blocking. */
    fun upload(account: Account, address: String, batch: String, name: String, size: Long, input: java.io.InputStream, sub: String = "",
               several: Boolean = false, progress: (Float) -> Unit) {
        val b = base(account, address) ?: throw ServerError(tr("Nur mit Emby oder Jellyfin."))
        // sub: the file's folder inside a chosen folder (album folders); several: more than one ZIP – each becomes its own album.
        val c = URL("$b/hochladen?batch=${Http.encode(batch)}&name=${Http.encode(name)}&sub=${Http.encode(sub)}" + if (several) "&several=1" else "")
            .openConnection() as HttpURLConnection
        // Card 14927785: the server unpacks a ZIP before it answers – that may take minutes on the Pi.
        c.connectTimeout = 5000; c.readTimeout = if (name.endsWith(".zip", ignoreCase = true)) 900_000 else 120_000
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("X-Emby-Token", account.secret); c.setRequestProperty("X-LiDio-User", account.userId)
        c.setRequestProperty("Content-Type", "application/octet-stream")
        c.setFixedLengthStreamingMode(size)
        fun refusal(code: Int): String = runCatching { JSONObject(c.errorStream.bufferedReader().readText()).optString("error").ifEmpty { null } }.getOrNull()?.let(::localize)
            ?: if (code == 413) tr("„{name}“ ist zu groß für den Server.", "name" to name) else tr("Lader: Fehler {responseCode}", "responseCode" to code)
        try {
            try {
                c.outputStream.use { out ->
                    val buffer = ByteArray(256 * 1024); var sent = 0L
                    input.use { inp -> while (true) { val n = inp.read(buffer); if (n < 0) break; out.write(buffer, 0, n); sent += n; progress(sent.toFloat() / size.coerceAtLeast(1)) } }
                }
            } catch (e: java.io.IOException) {
                // Card 14927785: a server (or nginx) that refuses the file closes while we still send – "Broken pipe". Its answer says why.
                val code = runCatching { c.responseCode }.getOrNull()
                throw ServerError(if (code != null && code !in 200..299) refusal(code) else tr("„{name}“: Verbindung zum Server abgebrochen.", "name" to name), e)
            }
            if (c.responseCode !in 200..299) throw ServerError(refusal(c.responseCode))
        } finally { c.disconnect() }
    }

    /** The batch is complete: the server reads it in and, with a name, makes a playlist of it. Returns the job id. */
    /** albums: the album folders that should become playlists ("" = the loose files, named after the batch) – none by default. */
    fun finishUpload(account: Account, address: String, batch: String, albums: List<String>, playlist: String = batch): String {
        val b = base(account, address) ?: throw ServerError(tr("Nur mit Emby oder Jellyfin."))
        val body = JSONObject().put("batch", batch).put("playlist", playlist).put("albums", org.json.JSONArray(albums))
        return JSONObject(request("$b/hochladen/fertig", account, body.toString())).getString("id")
    }

    /** One job's state and note, or null. */
    fun status(account: Account, address: String, id: String): Pair<String, String>? {
        val b = base(account, address) ?: return null
        return runCatching { JSONObject(request("$b/status?ids=$id", account)).optJSONObject(id) }.getOrNull()?.let { it.optString("state") to it.optString("note") }
    }

    /** Asks for the states of running jobs (blocking). */
    /** Olaf 12.11.2026: „der download darf dann auch nie hängenbleiben“. A job the Lader no longer knows (it was restarted
     *  before it could keep its jobs) is sent once more by itself; a Lader that does not answer for [SILENT] or a job that
     *  stays unknown ends as an error with its reason – the ring never turns for ever. */
    const val SILENT = 15 * 60_000L
    private val sent = mutableMapOf<String, () -> String?>()
    private val unknown = mutableMapOf<String, Int>()
    private var answered = System.currentTimeMillis()

    fun poll(account: Account, address: String) {
        val b = base(account, address) ?: return
        val open = ids.filter { (k, _) -> jobs[k]?.first !in setOf("fertig", "fehler") }
        if (open.isEmpty()) { answered = System.currentTimeMillis(); return }
        val reply = runCatching { JSONObject(request("$b/status?ids=${open.values.joinToString(",")}", account)) }.getOrNull()
        if (reply == null) {
            if (System.currentTimeMillis() - answered > SILENT)
                open.keys.forEach { jobs[it] = "fehler" to tr("Der LiDio-Lader antwortet nicht.") }
            return
        }
        answered = System.currentTimeMillis()
        open.forEach { (k, id) ->
            val st = reply.optJSONObject(id)
            if (st != null) { unknown.remove(k); jobs[k] = st.optString("state") to localize(st.optString("note")); return@forEach }
            // Unknown twice in a row (not a moment between two answers): once more, then an error.
            val n = (unknown[k] ?: 0) + 1; unknown[k] = n
            if (n < 2) return@forEach
            val again = sent.remove(k)
            val newId = again?.let { runCatching { it() }.getOrNull() }
            if (newId != null) { ids[k] = newId; unknown.remove(k); jobs[k] = "wartet" to tr("Wird erneut geschickt …") }
            else jobs[k] = "fehler" to tr("Der LiDio-Lader kennt den Auftrag nicht mehr – ↓ versucht es erneut.")
        }
    }
}
