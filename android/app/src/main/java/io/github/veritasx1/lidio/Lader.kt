package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Card a984b806 / 81da3351: "Auf den Server laden" – LiDio privat asks the LiDio-Lader on the own server (Pi) to load a title
 *  straight into the music library and, from a playlist, to put it in its place there. The Lader checks the Emby key itself.
 *  Address: the Emby address with port 8097 at home, "/lidio-lader" behind the outside address. */
object Lader {
    /** Per page address: the job id and its state ("wartet", "laden", "einlesen", "fertig", "fehler") with a note. */
    val jobs = mutableStateMapOf<String, Pair<String, String>>()
    private val ids = mutableMapOf<String, String>()
    @Volatile private var reachable: Pair<String, Boolean>? = null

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
            if (c.responseCode !in 200..299) throw ServerError(runCatching { JSONObject(c.errorStream.bufferedReader().readText()).optString("error") }.getOrNull() ?: tr("Lader: Fehler {responseCode}", "responseCode" to c.responseCode))
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    /** Is a Lader there (asked once per address; blocking)? */
    fun available(account: Account?, address: String): Boolean {
        if (!Variant.PRIVATE || account == null) return false
        val b = base(account, address) ?: return false
        reachable?.let { if (it.first == b) return it.second }
        val ok = runCatching { request("$b/ping", account); true }.getOrDefault(false)
        reachable = b to ok
        return ok
    }

    /** Hands a title to the Lader (blocking); afterwards its state is followed with poll(). */
    fun load(account: Account, address: String, hit: WebHit, playlistId: String? = null, line: String? = null, position: Int? = null) {
        // One job per title: a second tap or a second screen does not send it again.
        if (jobs[hit.key]?.first.let { it != null && it != "fehler" }) return
        val b = base(account, address) ?: throw ServerError(tr("Nur mit Emby oder Jellyfin."))
        val w = line?.let { MissingNote.wanted(it) }
        // Some imported lists only know the title ("Asereje – Asereje"): then the source's artist is the better one.
        val artist = w?.artist?.takeIf { it.isNotEmpty() && !it.equals(w.title, ignoreCase = true) } ?: hit.artist
        val body = JSONObject().put("url", hit.url).put("artist", artist).put("title", w?.title ?: hit.title)
            .put("album", hit.album ?: "").put("playlistId", playlistId).put("line", line).put("position", position)
        val id = JSONObject(request("$b/laden", account, body.toString())).getString("id")
        ids[hit.key] = id; jobs[hit.key] = "wartet" to ""
    }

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
        fun refusal(code: Int): String = runCatching { JSONObject(c.errorStream.bufferedReader().readText()).optString("error").ifEmpty { null } }.getOrNull()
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
    fun finishUpload(account: Account, address: String, batch: String, albums: List<String>): String {
        val b = base(account, address) ?: throw ServerError(tr("Nur mit Emby oder Jellyfin."))
        val body = JSONObject().put("batch", batch).put("playlist", batch).put("albums", org.json.JSONArray(albums))
        return JSONObject(request("$b/hochladen/fertig", account, body.toString())).getString("id")
    }

    /** One job's state and note, or null. */
    fun status(account: Account, address: String, id: String): Pair<String, String>? {
        val b = base(account, address) ?: return null
        return runCatching { JSONObject(request("$b/status?ids=$id", account)).optJSONObject(id) }.getOrNull()?.let { it.optString("state") to it.optString("note") }
    }

    /** Asks for the states of running jobs (blocking). */
    fun poll(account: Account, address: String) {
        val b = base(account, address) ?: return
        val open = ids.filter { (k, _) -> jobs[k]?.first !in setOf("fertig", "fehler") }
        if (open.isEmpty()) return
        val reply = runCatching { JSONObject(request("$b/status?ids=${open.values.joinToString(",")}", account)) }.getOrNull() ?: return
        open.forEach { (k, id) -> reply.optJSONObject(id)?.let { jobs[k] = it.optString("state") to it.optString("note") } }
    }
}
