package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Card af556d77 (R1, Olaf 10.12.: „radiofunktion … wie audials“): a live internet radio station.
 *  id: radio-browser's stationuuid, or „eigen-<hash>“ for an address added by hand. */
data class Station(val id: String, val name: String, val url: String, val favicon: String? = null, val country: String = "",
                   val countryCode: String = "", val state: String = "", val language: String = "", val tags: List<String> = emptyList(),
                   val codec: String = "", val bitrate: Int = 0, val hls: Boolean = false, val homepage: String? = null) {
    /** „Jazz · 128 kbit/s · Deutschland“ – what a row shows under the name. */
    fun line(): String = listOfNotNull(tags.firstOrNull()?.replaceFirstChar { it.titlecase() },
        listOfNotNull(codec.takeIf { it.isNotBlank() && it != "UNKNOWN" }, bitrate.takeIf { it > 0 }?.let { "$it kbit/s" }).joinToString(" ").ifBlank { null },
        (countryCode.takeIf { it.length == 2 }?.let { Radio.countryShown(it) } ?: country).ifBlank { null }).joinToString(" · ")

    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("url", url).put("favicon", favicon ?: "")
        .put("country", country).put("countryCode", countryCode).put("state", state).put("language", language)
        .put("tags", JSONArray(tags)).put("codec", codec).put("bitrate", bitrate).put("hls", hls).put("homepage", homepage ?: "")

    /** As a title for the player and the screens (no length: live). */
    fun track(): Track = Track(Radio.PREFIX + id, name, line().ifBlank { "Radio" }, "Radio", artUrl = favicon, path = url)

    companion object {
        fun of(j: JSONObject): Station = Station(j.optString("id"), j.optString("name"), j.optString("url"), j.optString("favicon").ifBlank { null },
            j.optString("country"), j.optString("countryCode"), j.optString("state"), j.optString("language"),
            j.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
            j.optString("codec"), j.optInt("bitrate"), j.optBoolean("hls"), j.optString("homepage").ifBlank { null })

        /** One entry of radio-browser's /json/stations/…: its own address only as url_resolved (no /json/url click). */
        fun fromCatalog(j: JSONObject): Station? {
            val url = j.optString("url_resolved").ifBlank { j.optString("url") }.trim()
            if (!url.startsWith("http://") && !url.startsWith("https://")) return null
            return Station(j.optString("stationuuid").ifBlank { return null }, j.optString("name").trim().ifBlank { return null }, url,
                j.optString("favicon").trim().takeIf { it.startsWith("https://") || it.startsWith("http://") },
                j.optString("country"), j.optString("countrycode"), j.optString("state"), j.optString("language"),
                j.optString("tags").split(',').map { it.trim() }.filter { it.isNotEmpty() && it.length <= 30 }.take(6),
                j.optString("codec"), j.optInt("bitrate"), j.optInt("hls") == 1 || url.contains(".m3u8"),
                j.optString("homepage").ifBlank { null })
        }
    }
}

/** A choice to browse by – a genre (tag), a country, a language or a region (state) – with its number of stations. */
data class RadioFacet(val name: String, val code: String, val count: Int)

/** Card af556d77: the catalogue (radio-browser.info – free, no account, mirrors), „Meine Sender“, „Zuletzt gehört“ and stations
 *  added by hand. Privacy (Kompass rank 1): no click counting (never /json/url), no votes, the User-Agent only „LiDio/<version>“,
 *  nothing added to a station's address. Lists are kept on the phone (stale-while-revalidate), so browsing is there at once. */
object Radio {
    const val PREFIX = "radio:"
    fun isRadio(id: String?) = id?.startsWith(PREFIX) == true
    fun isRadio(item: MediaItem?) = isRadio(item?.mediaId)

    /** Mirrors known at the time of writing – used when the list of servers cannot be fetched. */
    private val FALLBACK = listOf("de1.api.radio-browser.info", "de2.api.radio-browser.info", "fi1.api.radio-browser.info")
    @Volatile private var mirrors: List<String>? = null
    @Volatile var userAgent = "LiDio"
        internal set

    /** How old a kept list may be before it is fetched anew behind the shown one. */
    private const val FRESH_MS = 24 * 3600_000L

    fun init(context: Context) {
        if (userAgent != "LiDio") return
        val v = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        // Only the version, without „-privat“: the variant is nobody's business.
        userAgent = "LiDio/" + (v?.substringBefore('-') ?: "")
    }

    // ------------------------------------------------------------------ the network

    internal fun open(url: String, timeoutMs: Int = 6000): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = timeoutMs; readTimeout = timeoutMs; instanceFollowRedirects = true
        setRequestProperty("User-Agent", userAgent)
    }

    private fun fetch(url: String, limit: Int = 4 shl 20): String {
        val c = open(url)
        try {
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
            val bytes = c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16 * 1024)
                while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > limit) break }
                out.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally { c.disconnect() }
    }

    /** radio-browser's own list of mirrors (all.api.radio-browser.info), shuffled; the known ones when it cannot be had. */
    private fun mirrors(): List<String> = mirrors ?: run {
        val found = runCatching {
            val a = JSONArray(fetch("https://all.api.radio-browser.info/json/servers"))
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name")?.takeIf { n -> n.endsWith(".radio-browser.info") } }.distinct()
        }.getOrDefault(emptyList())
        (found.ifEmpty { FALLBACK }).shuffled().also { mirrors = it }
    }

    /** Asks the catalogue (path with query), trying the next mirror when one does not answer. Blocking. */
    internal var ask: (String) -> String = { path ->
        // Tests never reach the real catalogue (they set their own answers).
        if (android.os.Build.FINGERPRINT == "robolectric") throw java.io.IOException("kein Netz in Tests")
        var last: Exception? = null
        var answer: String? = null
        for (host in mirrors().take(3)) {
            try { answer = fetch("https://$host$path"); break } catch (e: Exception) { last = e; mirrors = mirrors?.let { it - host + host } }
        }
        answer ?: throw (last ?: java.io.IOException("radio-browser"))
    }

    private fun enc(s: String) = Uri.encode(s)

    /** Stations of a query – each list comes from the phone's copy when there is one; fresh = also when it is new enough. */
    fun stations(context: Context, query: StationQuery, fresh: Boolean = false): List<Station>? {
        val path = query.path()
        kept(context, path)?.let { (age, text) -> if (!fresh || age < FRESH_MS) return parseStations(text) }
        return runCatching { ask(path).also { keep(context, path, it) } }.map(::parseStations)
            .getOrElse { kept(context, path)?.second?.let(::parseStations) ?: throw it }
    }

    /** The phone's copy only (null when there is none) – shown at once, before asking. */
    fun keptStations(context: Context, query: StationQuery): List<Station>? = kept(context, query.path())?.second?.let(::parseStations)
    /** Whether the kept copy is older than a day (then it is fetched anew behind it). */
    fun isStale(context: Context, query: StationQuery) = (kept(context, query.path())?.first ?: Long.MAX_VALUE) >= FRESH_MS

    internal fun parseStations(text: String): List<Station> {
        val a = JSONArray(text)
        val seen = HashSet<String>()
        // radio-browser lists the same station several times (one per stream); the first (the most liked) of a name stays.
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Station::fromCatalog) }
            .filter { seen.add(it.name.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")) }
    }

    /** Genres, countries, languages or the regions of a country – kept like the stations. */
    fun facets(context: Context, kind: FacetKind, country: String = ""): List<RadioFacet> {
        val path = when (kind) {
            FacetKind.Genre -> "/json/tags?order=stationcount&reverse=true&hidebroken=true&limit=120"
            FacetKind.Country -> "/json/countries?order=stationcount&reverse=true&hidebroken=true"
            FacetKind.Language -> "/json/languages?order=stationcount&reverse=true&hidebroken=true&limit=120"
            FacetKind.Region -> "/json/states/${enc(countryName(country))}/?order=stationcount&reverse=true&hidebroken=true"
        }
        val text = kept(context, path)?.takeIf { it.first < 7 * FRESH_MS }?.second
            ?: runCatching { ask(path).also { keep(context, path, it) } }.getOrElse { kept(context, path)?.second ?: throw it }
        val a = JSONArray(text)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { j ->
            val name = j.optString("name").trim()
            val count = j.optInt("stationcount")
            // Regions: the country itself is listed among them („Germany“ with all its stations) – left out.
            if (name.isEmpty() || count < (if (kind == FacetKind.Region) 2 else 5) || (kind == FacetKind.Region && name.equals(countryName(country), true))) null
            else RadioFacet(name, if (kind == FacetKind.Country) j.optString("iso_3166_1").ifBlank { name } else name, count)
        }.distinctBy { it.name.lowercase() }
    }

    enum class FacetKind { Genre, Country, Language, Region }

    /** The country of the phone's region setting (not its location – no permission needed). */
    fun homeCountry(): String = java.util.Locale.getDefault().country.ifBlank { "DE" }.uppercase()
    /** radio-browser names a country in English (its /states/ list wants that name). */
    fun countryName(code: String): String = region(code)?.getDisplayCountry(java.util.Locale.ENGLISH) ?: code
    /** The country's name as the user reads it. */
    fun countryShown(code: String): String = region(code)?.getDisplayCountry(java.util.Locale.getDefault())?.ifBlank { null } ?: code
    private fun region(code: String) = runCatching { java.util.Locale.Builder().setRegion(code).build() }.getOrNull()

    // ------------------------------------------------------------------ the phone's copies of lists

    private fun dir(context: Context) = java.io.File(context.cacheDir, "radio").apply { mkdirs() }
    private fun file(context: Context, path: String) = java.io.File(dir(context), Integer.toHexString(path.hashCode()) + "-" + path.length + ".json")
    private fun kept(context: Context, path: String): Pair<Long, String>? = file(context, path).takeIf { it.isFile }?.let {
        runCatching { System.currentTimeMillis() - it.lastModified() to it.readText() }.getOrNull() }
    private fun keep(context: Context, path: String, text: String) {
        runCatching { val f = file(context, path); val tmp = java.io.File(f.path + ".tmp"); tmp.writeText(text); tmp.renameTo(f) }
    }

    // ------------------------------------------------------------------ Meine Sender, Zuletzt gehört, Region

    private fun prefs(context: Context) = context.getSharedPreferences("radio", Context.MODE_PRIVATE)
    private fun list(context: Context, key: String): List<Station> = runCatching {
        val a = JSONArray(prefs(context).getString(key, "[]")); (0 until a.length()).map { Station.of(a.getJSONObject(it)) } }.getOrDefault(emptyList())
    private fun save(context: Context, key: String, l: List<Station>) {
        prefs(context).edit().putString(key, JSONArray(l.map { it.json() }).toString()).apply(); revision.intValue++
    }

    /** Counts the changes of the lists below – screens read it to follow them. */
    val revision = androidx.compose.runtime.mutableIntStateOf(0)

    fun favorites(context: Context): List<Station> = list(context, "meine")
    fun isFavorite(context: Context, id: String) = favorites(context).any { it.id == id }
    fun toggleFavorite(context: Context, s: Station) {
        val l = favorites(context)
        save(context, "meine", if (l.any { it.id == s.id }) l.filter { it.id != s.id } else l + s)
    }
    fun moveFavorite(context: Context, from: Int, to: Int) {
        val l = favorites(context).toMutableList()
        if (from !in l.indices || to !in l.indices) return
        l.add(to, l.removeAt(from)); save(context, "meine", l)
    }

    fun recent(context: Context): List<Station> = list(context, "zuletzt")
    /** Called when a station starts – the newest first, ten kept. */
    fun heard(context: Context, s: Station) {
        if (!Settings(context).useHistory) return
        save(context, "zuletzt", (listOf(s) + recent(context).filter { it.id != s.id }).take(10))
    }
    fun forgetRecent(context: Context) = save(context, "zuletzt", emptyList())

    /** „In deiner Region“: chosen once by the user (no location access). */
    fun region(context: Context): String? = prefs(context).getString("region", null)
    fun setRegion(context: Context, name: String?) { prefs(context).edit().putString("region", name).apply(); revision.intValue++ }

    /** The own stations (Meine Sender, then Zuletzt gehört) whose name contains the text – for the general search, without the net. */
    fun ownMatching(context: Context, text: String): List<Station> {
        val t = text.trim()
        return (favorites(context) + recent(context)).distinctBy { it.id }.filter { it.name.contains(t, ignoreCase = true) }
    }

    /** A station by its id, from the lists on the phone (the player brings back only the id after a restart). */
    fun find(context: Context, id: String): Station? = (favorites(context) + recent(context)).firstOrNull { it.id == id }

    // ------------------------------------------------------------------ addresses added by hand

    /** A stream address or a playlist (.m3u/.pls) given by hand – resolved to the stream (blocking). Null when it is none. */
    fun ownStation(address: String, name: String): Station? {
        val given = address.trim().let { if (!it.contains("://")) "http://$it" else it }
        if (!given.startsWith("http://") && !given.startsWith("https://")) return null
        val url = resolve(given) ?: return null
        val id = "eigen-" + Integer.toHexString(given.hashCode()) + Integer.toHexString(given.length)
        return Station(id, name.trim().ifBlank { Uri.parse(given).host ?: given }, url, hls = url.contains(".m3u8"))
    }

    /** A playlist (.pls / .m3u, by its name or its content type) gives its first stream; a stream stays as it is. HLS (.m3u8)
     *  is played as such. Blocking; null when nothing answers. */
    fun resolve(url: String, depth: Int = 0): String? {
        val path = Uri.parse(url).path?.lowercase() ?: ""
        if (path.endsWith(".m3u8")) return url
        val c = runCatching { open(url, 5000).apply { setRequestProperty("Icy-MetaData", "0") } }.getOrNull() ?: return null
        try {
            val code = runCatching { c.responseCode }.getOrDefault(-1)
            if (code !in 200..299) return null
            val type = (c.contentType ?: "").lowercase()
            val list = path.endsWith(".pls") || path.endsWith(".m3u") || path.endsWith(".asx") ||
                type.contains("scpls") || type.contains("mpegurl") || type.contains("x-ms-asf")
            if (!list) return c.url.toString()           // a stream: after any redirect
            if (type.contains("application/vnd.apple.mpegurl") || type.contains("application/x-mpegurl") && !path.endsWith(".m3u")) return c.url.toString()
            val text = c.inputStream.use { input -> val b = ByteArray(64 * 1024); var n = 0
                while (n < b.size) { val r = input.read(b, n, b.size - n); if (r < 0) break; n += r }; String(b, 0, n, Charsets.UTF_8) }
            if (text.contains("#EXT-X-")) return c.url.toString()      // an HLS list named .m3u
            val next = playlistEntries(text).firstOrNull() ?: return null
            return if (depth < 2 && next.substringBefore('?').lowercase().let { it.endsWith(".pls") || it.endsWith(".m3u") }) resolve(next, depth + 1) else next
        } finally { c.disconnect() }
    }

    /** The stream addresses in a .pls (File1=…), .m3u (one per line) or .asx (href="…"). */
    internal fun playlistEntries(text: String): List<String> {
        val pls = Regex("(?im)^\\s*File\\d+\\s*=\\s*(\\S+)").findAll(text).map { it.groupValues[1] }.toList()
        if (pls.isNotEmpty()) return pls.filter { it.startsWith("http") }
        val asx = Regex("(?i)href\\s*=\\s*\"(https?://[^\"]+)\"").findAll(text).map { it.groupValues[1] }.toList()
        if (asx.isNotEmpty()) return asx
        return text.lines().map { it.trim() }.filter { it.startsWith("http://") || it.startsWith("https://") }
    }

    // ------------------------------------------------------------------ the player

    /** A player item for a station: its own key (the service plays it past the caches, card af556d77), HLS marked as such,
     *  the station in the extras (the lock screen's title becomes the song once the station names it). */
    fun item(s: Station): MediaItem = MediaItem.Builder()
        .setMediaId(PREFIX + s.id)
        .setUri(Uri.parse(s.url))
        .setCustomCacheKey(PREFIX + s.id)
        .apply { if (s.hls) setMimeType(MimeTypes.APPLICATION_M3U8) }
        .setMediaMetadata(MediaMetadata.Builder()
            .setTitle(s.name).setArtist(tr("Live-Radio")).setStation(s.name)
            .setArtworkUri(s.favicon?.let { Uri.parse(it) })
            .setIsPlayable(true).setIsBrowsable(false)
            .setExtras(Bundle().apply { putString("station", s.json().toString()); putString("track", Index.encode(s.track()).put("path", s.url).toString()) })
            .build())
        .build()

    fun stationOf(item: MediaItem?): Station? = item?.mediaMetadata?.extras?.getString("station")?.let { runCatching { Station.of(JSONObject(it)) }.getOrNull() }

    /** „Interpret - Titel“ from a station's stream metadata (ICY StreamTitle) – null for empty ones, adverts' noise and the
     *  station's own name repeated. */
    fun songOf(icy: String?, station: String = ""): String? {
        var t = icy?.trim()?.trim('-', ' ', '|')?.takeIf { it.length >= 2 } ?: return null
        // Michelle 11.12. (b11efaae): Virgin Radio Italy sends raw fields „Interpret~Titel~Album~Jahr~~Sekunden~…“.
        if (t.count { it == '~' } >= 3) t.split('~').map { it.trim() }.let { f -> if (f[0].isNotEmpty() && f[1].isNotEmpty()) t = f[0] + " - " + f[1] }
        if (t.equals(station, ignoreCase = true)) return null
        // Michelle 11.12.: „Virgin Radio - Style Rock“ on „Virgin Radio Italy“ – a jingle whose „artist“ is the station itself.
        val artist = RadioRecorder.splitSong(t).first
        if (artist.length >= 3 && station.trim().startsWith(artist, ignoreCase = true)) return null
        // Michelle 10.12. (af556d77): „Deutschlandfunk“ as the title of „Deutschlandfunk | DLF | MP3 128k“ – the station's own name.
        val core = station.split(Regex("[|(\\[–—]| - ")).first().trim()
        if (station.startsWith(t, ignoreCase = true) || (core.length >= 3 && t.equals(core, ignoreCase = true))) return null
        if (Regex("(?i)^(unknown|n/?a|-+|\\.+|advert.*|werbung)$").matches(t)) return null
        return t
    }
}

/** What a list of stations asks the catalogue for. */
sealed interface StationQuery {
    fun path(): String
    /** The most listened to of a country (radio-browser's click count – read, never raised). */
    data class Country(val code: String, val limit: Int = 100) : StationQuery {
        override fun path() = "/json/stations/search?countrycode=$code&hidebroken=true&order=clickcount&reverse=true&limit=$limit"
    }
    data class Region(val code: String, val state: String, val limit: Int = 100) : StationQuery {
        override fun path() = "/json/stations/search?countrycode=$code&state=${Uri.encode(state)}&stateExact=true&hidebroken=true&order=clickcount&reverse=true&limit=$limit"
    }
    /** Card b11efaae: [country] narrows a genre to one country (the genre capture's „nur Sender aus …“). */
    data class Genre(val tag: String, val limit: Int = 100, val country: String? = null) : StationQuery {
        override fun path() = "/json/stations/search?tag=${Uri.encode(tag)}&tagExact=true&hidebroken=true&order=clickcount&reverse=true&limit=$limit" +
            (country?.let { "&countrycode=$it" } ?: "")
    }
    data class Language(val name: String, val limit: Int = 100) : StationQuery {
        override fun path() = "/json/stations/search?language=${Uri.encode(name)}&languageExact=true&hidebroken=true&order=clickcount&reverse=true&limit=$limit"
    }
    data class Name(val text: String, val limit: Int = 60) : StationQuery {
        override fun path() = "/json/stations/search?name=${Uri.encode(text.trim())}&hidebroken=true&order=clickcount&reverse=true&limit=$limit"
    }
    /** The most liked worldwide. */
    data class Top(val limit: Int = 100) : StationQuery {
        override fun path() = "/json/stations/search?hidebroken=true&order=clickcount&reverse=true&limit=$limit"
    }
}
