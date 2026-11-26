package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr
import io.github.veritasx1.lidio.i18n.trn
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Card b9812a3d (Olaf 26.11.: „lidio listet die podcasts auf. das ist aber eine musik app … ein podcast reiter … hörbücher auch
 *  in einen eigenen reiter“): podcasts and audio books apart from the music. What is kept on the phone: which titles are spoken
 *  word (they stay out of the music's history and downloads), where listening stopped and what was heard – so „Fortsetzen“
 *  works away from home and without the network; the server gets the place too (every device goes on from there). */
object Spoken {
    /** Card 5b566a07 (Michelle: the old series line stayed 5.4 s): a series set by hand shows at once, everywhere – the server
     *  learns it behind; when it says no, the mark goes and the page is as before. id → (series, volume). */
    val handSeries = androidx.compose.runtime.mutableStateMapOf<String, Pair<String?, Int?>>()
    // In the background (not the main thread's scope: it outlives the dialog, and state may be written from any thread).
    private val behind = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    fun withHand(show: Show): Show = handSeries[show.id]?.let { (s, v) -> show.copy(series = s, volume = if (s == null) null else v) } ?: show
    fun setSeries(state: AppState, server: MusicServer, show: Show, name: String?, volume: Int?) {
        handSeries[show.id] = name to volume
        behind.launch {
            val done = server.setSeries(show.id, name, volume)
            // From this thread through a snapshot of its own (Compose's way for state written off the main thread).
            androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
                if (done != Saved.Ok) handSeries.remove(show.id)
                state.notice = when (done) {
                    Saved.Ok -> if (name == null) tr("„{book}“ gehört zu keiner Reihe mehr.", "book" to show.title)
                        else tr("„{book}“ steht jetzt in der Reihe „{series}“.", "book" to show.title, "series" to name)
                    Saved.NotAllowed -> tr("Reihen kann nur ein Verwalter des Servers ändern.")
                    Saved.Failed -> tr("Die Reihe ließ sich nicht sichern. Ist der Server erreichbar?")
                }
            }
        }
    }
    private fun prefs(context: Context) = context.getSharedPreferences("lidio-gesprochen", Context.MODE_PRIVATE)

    /** What the screens show at once: places and heard marks changed on this phone since the last answer. */
    val places = mutableStateMapOf<String, Long>()
    val heard = mutableStateMapOf<String, Boolean>()

    // ---- the tabs ----

    fun kinds(context: Context, account: String): Set<SpokenKind> =
        prefs(context).getStringSet("arten:$account", emptySet()).orEmpty().mapNotNull { n -> SpokenKind.entries.firstOrNull { it.name == n } }.toSet()

    fun keepKinds(context: Context, account: String, kinds: Set<SpokenKind>) {
        prefs(context).edit().putStringSet("arten:$account", kinds.map { it.name }.toSet()).apply()
    }

    // ---- which titles are spoken word ----

    @Volatile private var known: MutableSet<String>? = null
    @Synchronized private fun ids(context: Context): MutableSet<String> =
        known ?: prefs(context).getStringSet("ids", emptySet()).orEmpty().toMutableSet().also { known = it }

    fun isSpoken(context: Context, id: String): Boolean = id in ids(context)

    @Synchronized fun mark(context: Context, tracks: List<Track>, book: Boolean = false) {
        val all = ids(context)
        if (all.addAll(tracks.map { it.id })) prefs(context).edit().putStringSet("ids", all.toSet()).apply()
        if (book) { val b = books(context); if (b.addAll(tracks.map { it.id })) prefs(context).edit().putStringSet("buecher", b.toSet()).apply() }
    }
    /** Michelle 26.11.: which of them belong to an audio book (the sleep timer says „Buch“, not „Folge“). */
    @Volatile private var knownBooks: MutableSet<String>? = null
    @Synchronized private fun books(context: Context): MutableSet<String> =
        knownBooks ?: prefs(context).getStringSet("buecher", emptySet()).orEmpty().toMutableSet().also { knownBooks = it }
    fun isBook(context: Context, id: String): Boolean = id in books(context)

    // ---- where it stopped, what was heard ----

    /** The place kept on this phone (ms) – null: none here. */
    fun localPlace(context: Context, id: String): Long? = places[id] ?: prefs(context).getLong("p:$id", -1L).takeIf { it >= 0 }

    fun localHeard(context: Context, id: String): Boolean? = heard[id] ?: if (prefs(context).contains("h:$id")) prefs(context).getBoolean("h:$id", false) else null

    fun keepPlace(context: Context, id: String, ms: Long) {
        places[id] = ms; prefs(context).edit().putLong("p:$id", ms).apply()
    }

    fun keepHeard(context: Context, id: String, on: Boolean) {
        heard[id] = on; places[id] = 0L
        prefs(context).edit().putBoolean("h:$id", on).putLong("p:$id", 0L).apply()
    }

    fun isHeard(context: Context, e: Episode): Boolean = localHeard(context, e.track.id) ?: e.played

    fun place(context: Context, e: Episode): Long = localPlace(context, e.track.id) ?: e.position

    /** Where „Wiedergabe“ starts: the kept place – from the start when heard, or when only the last 15 s were left. */
    fun resumeAt(context: Context, e: Episode): Long {
        if (isHeard(context, e)) return 0L
        val at = place(context, e)
        val length = e.track.duration * 1000L
        return if (at < 5_000L || (length > 0 && at > length - 15_000L)) 0L else at
    }

    /** In progress: begun and not heard to the end. */
    fun started(context: Context, e: Episode): Boolean = !isHeard(context, e) && resumeAt(context, e) > 0L

    /** Marks heard or not heard – here at once, on the server in the background. */
    fun setHeard(context: Context, server: MusicServer, e: Episode, on: Boolean) {
        keepHeard(context, e.track.id, on)
        Thread { runCatching { server.setPlayed(e.track, on) } }.start()
    }

    // ---- playing ----

    /** Plays an episode (podcasts: that one) or a book from this chapter on – at the kept place. */
    fun play(state: AppState, server: MusicServer, show: Show, index: Int, kind: SpokenKind) {
        val context = state.accounts.context
        val e = show.episodes.getOrNull(index) ?: return
        val list = if (kind == SpokenKind.Books) show.episodes.drop(index) else listOf(e)
        mark(context, list.map { it.track }, book = kind == SpokenKind.Books)
        state.playback.play(server, list.map { it.track }, 0, at = resumeAt(context, e))
    }

    /** „Fortsetzen“: the episode or chapter begun last – else the newest not heard (podcasts) or the first not heard (books). */
    fun next(context: Context, show: Show): Int? {
        val begun = show.episodes.indexOfFirst { started(context, it) }
        if (begun >= 0) return begun
        return show.episodes.indexOfFirst { !isHeard(context, it) }.takeIf { it >= 0 }
    }

    // ---- following what plays (from the player's refresh and the service) ----

    private var current: String? = null
    private var currentPlace = 0L
    private var currentLength = 0L
    private var sent = 0L
    private var savedAt = 0L
    private var wasPlaying = false

    /** Every refresh of the player (half a second while the app is open): kept on the phone every 5 s, sent every minute, at
     *  a pause and when the title changes; heard when it ran to its last 30 s. */
    fun follow(context: Context, track: Track?, position: Long, length: Long, playing: Boolean) {
        val now = System.currentTimeMillis()
        val id = track?.id
        val before = current
        if (before != null && before != id) leave(context, before)
        if (id == null || !isSpoken(context, id)) { current = null; wasPlaying = false; return }
        if (before != id) { current = id; sent = now; savedAt = 0L }
        currentPlace = position; currentLength = length
        if (now - savedAt > 5_000L && position > 0) { keepPlace(context, id, position); savedAt = now }
        if ((playing && now - sent > 60_000L) || (wasPlaying && !playing)) { send(context, track, position); sent = now }
        wasPlaying = playing
    }

    /** The service saw a pause (also with the app closed). */
    fun paused(context: Context, item: androidx.media3.common.MediaItem?, position: Long) {
        val id = item?.mediaId ?: return
        if (!isSpoken(context, id)) return
        keepPlace(context, id, position)
        trackOf(item)?.let { t -> send(context, t, position) }
    }

    /** The service moved on to the next title by itself: the one before ran to its end – heard. */
    fun ended(context: Context, before: androidx.media3.common.MediaItem?) {
        val id = before?.mediaId ?: return
        if (!isSpoken(context, id)) return
        keepHeard(context, id, true)
        val server = Played.server
        Thread { if (server == null || !runCatching { server.setPlayed(Track(id, "", "", ""), true) }.getOrDefault(false)) owe(context, "h:$id", 1L)
            else flush(context, server) }.start()
    }

    private fun leave(context: Context, id: String) {
        current = null
        if (!isSpoken(context, id)) return
        if (currentLength > 0 && currentPlace > currentLength - 30_000L) keepHeard(context, id, true)
        else if (currentPlace > 0) keepPlace(context, id, currentPlace)
    }

    private fun send(context: Context, track: Track, position: Long) {
        val server = Played.server
        Thread {
            if (server != null && runCatching { server.savePosition(track, position) }.getOrDefault(false)) flush(context, server)
            else owe(context, "p:${track.id}", position)
        }.start()
    }

    // ---- what did not reach the server (Michelle 26.11.: heard offline, Emby kept the place at 0) ----

    private fun owed(context: Context) = context.getSharedPreferences("lidio-gesprochen-offen", Context.MODE_PRIVATE)
    /** Kept until the server is reached again; the newest place of an episode wins. */
    @Synchronized fun owe(context: Context, key: String, value: Long) { owed(context).edit().putLong(key, value).apply() }
    /** Sends what was owed: places and heard marks from while the server was out of reach. Off the main thread. */
    @Synchronized fun flush(context: Context, server: MusicServer) {
        val all = owed(context).all
        if (all.isEmpty()) return
        val done = all.keys.filter { key ->
            val id = key.substringAfter(':')
            val value = (all[key] as? Long) ?: return@filter true
            runCatching { if (key.startsWith("h:")) server.setPlayed(Track(id, "", "", ""), true) else server.savePosition(Track(id, "", "", ""), value) }
                .getOrDefault(false)
        }
        if (done.isNotEmpty()) owed(context).edit().apply { done.forEach { remove(it) } }.apply()
    }
    /** How many places and marks wait for the server (for the tests). */
    fun owedCount(context: Context) = owed(context).all.size

    // ---- chapters (card 02e36a5c, Olaf 26.11.: „vielleicht alle 15 minuten oder so“) ----

    const val PART_MS = 15 * 60_000L
    /** What the server said per title, asked once per title while the app runs (Emby is spared). */
    private val realChapters = java.util.concurrent.ConcurrentHashMap<String, List<TrackChapter>>()
    /** Null when the server did not answer (asked again later – Michelle 26.11.: a failed question kept „Teil 1“ until a restart). */
    fun realChapters(server: MusicServer, track: Track): List<TrackChapter>? = realChapters[track.id]
        ?: runCatching { server.chapters(track) }.getOrNull()?.also { realChapters[track.id] = it }
    /** The file's own chapters when there are at least two; else parts every 15 minutes („Teil 1“ at 0:00, „Teil 2“ at 15:00 …) –
     *  a file shorter than that has none. */
    fun chapters(real: List<TrackChapter>, lengthMs: Long): List<TrackChapter> {
        if (real.size >= 2) return real.sortedBy { it.startMs }.mapIndexed { i, c -> if (c.title.isBlank()) c.copy(title = tr("Kapitel {n}", "n" to i + 1)) else c }
        if (lengthMs <= PART_MS) return emptyList()
        var n = ((lengthMs + PART_MS - 1) / PART_MS).toInt()
        if (n > 1 && lengthMs - (n - 1) * PART_MS < 120_000L) n--      // a rest under 2 min belongs to the part before (30:01 → 2 parts)
        return (0 until n).map { TrackChapter(tr("Teil {n}", "n" to it + 1), it * PART_MS, part = true) }
    }
    /** The chapter playing at this place (the last one begun), -1 when there are none. */
    fun chapterAt(chapters: List<TrackChapter>, positionMs: Long): Int = chapters.indexOfLast { it.startMs <= positionMs + 500 }.coerceAtLeast(if (chapters.isEmpty()) -1 else 0)

    // ---- what the server gives, made readable ----

    /** „2026-11-21 - #1 Dieser Fall“ → „#1 Dieser Fall“ (the date stands above the title). */
    fun cleanTitle(title: String): String = title.replace(Regex("""^\d{4}-\d{2}-\d{2}\s*[-–_]\s*"""), "").ifBlank { title }

    /** The episode's date: the server's premiere date, else the date in the file name, else when it came on the server. */
    fun date(premiere: String?, path: String?, created: String?): Long? {
        fun day(text: String?): Long? = text?.let { Regex("""(\d{4})-(\d{2})-(\d{2})""").find(it) }?.let { m ->
            runCatching { java.time.LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                .atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull() }
        return day(premiere) ?: day(path?.substringAfterLast('/')) ?: day(created)
    }

    /** Card 444f277b (Apple Books „Möchte ich lesen“): changed on this phone, shown at once – the server's mark follows. */
    val wanted = mutableStateMapOf<String, Boolean>()
    fun isWanted(show: Show) = wanted[show.id] ?: show.wanted
    fun setWanted(server: MusicServer, show: Show, on: Boolean) {
        wanted[show.id] = on
        Thread { if (!runCatching { server.setFavoriteItem(ItemKind.Album, show.id, on) }.getOrDefault(false))
            android.os.Handler(android.os.Looper.getMainLooper()).post { wanted[show.id] = !on } }.start()
    }
    /** Beendet: every chapter heard (Apple Books puts a book there by itself at its end, or by hand). */
    fun isFinished(context: Context, show: Show) = show.episodes.isNotEmpty() && show.episodes.all { isHeard(context, it) }
    fun setFinished(context: Context, server: MusicServer, show: Show, on: Boolean) = show.episodes.forEach { setHeard(context, server, it, on) }

    /** Card 444f277b: books of a series together and in their order, the others by title among them. */
    fun bookOrder(shows: List<Show>): List<Show> = shows.sortedWith(compareBy<Show>({ (it.series ?: it.title).lowercase() }, { it.volume ?: 0 }, { it.title.lowercase() }))
    /** The series and how many books each, by name. */
    fun series(shows: List<Show>): List<Pair<String, List<Show>>> = shows.filter { it.series != null }.groupBy { it.series!! }
        .map { (name, books) -> name to books.sortedWith(compareBy<Show>({ it.volume ?: Int.MAX_VALUE }, { it.title.lowercase() })) }.sortedBy { it.first.lowercase() }
    /** Card 0ff92dca: „Hörbücher/<Autor>/<Buch>“ – the author is the folder above the book's (the tags often name the reader,
     *  Frankenstein). Null when the book lies right in the library. */
    fun authorFolder(path: String?, library: String): String? {
        val parts = path?.replace('\\', '/')?.trimEnd('/')?.split('/')?.filter { it.isNotEmpty() } ?: return null
        if (parts.size < 2) return null
        val above = parts[parts.size - 2]
        return above.takeUnless { it.equals(library, ignoreCase = true) || it.equals("Hörbücher", ignoreCase = true) }?.replace('_', ' ')
    }
    /** Card 0ff92dca: „Genre: Fantasy“ → „Fantasy“ (the folder's tags set by the LiDio-Lader). */
    fun genreTags(tags: List<String>): List<String> = tags.filter { it.startsWith("Genre: ") }.map { it.removePrefix("Genre: ").trim() }.filter { it.isNotEmpty() }.distinct()
    /** Card 0ff92dca: the genres with how many books, most first. */
    fun genres(shows: List<Show>): List<Pair<String, Int>> =
        shows.flatMap { it.genres.distinct() }.groupingBy { it }.eachCount().toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
    /** Card 0ff92dca: each author once with the books, by name. */
    fun authors(shows: List<Show>): List<Pair<String, List<Show>>> = shows.filter { it.author.isNotBlank() }.groupBy { it.author }
        .map { (name, books) -> name to bookOrder(books) }.sortedBy { it.first.lowercase() }
    fun seriesLine(show: Show): String? = show.series?.let { s -> show.volume?.let { tr("{series}, Band {n}", "series" to s, "n" to it) } ?: s }

    /** Podcasts newest first; books by part, chapter number, then name. */
    fun order(kind: SpokenKind, episodes: List<Episode>): List<Episode> =
        if (kind == SpokenKind.Podcasts) episodes.sortedWith(compareByDescending<Episode> { it.date ?: 0L }.thenBy { it.track.title })
        else episodes.sortedWith(compareBy<Episode>({ it.track.disc ?: 1 }, { it.track.number ?: Int.MAX_VALUE }, { it.track.path ?: it.track.title }))

    /** Card 675bbc17 (Apple Books): „45 Min.“, „1 Std.“, „8 Std. 59 Min.“ – a book of 9 hours is not „539 Min.“. */
    fun minutes(ms: Long): String {
        val all = (ms / 60_000L).coerceAtLeast(1)
        val h = all / 60; val m = all % 60
        return when { h == 0L -> tr("{n} Min.", "n" to m); m == 0L -> tr("{h} Std.", "h" to h); else -> tr("{h} Std. {m} Min.", "h" to h, "m" to m) }
    }

    /** Card 675bbc17: how far a book is – heard chapters whole, the begun one to its place – as (heard, length) in ms. */
    fun progress(context: Context, show: Show): Pair<Long, Long> {
        val total = show.episodes.sumOf { it.track.duration * 1000L }
        val heard = show.episodes.sumOf { e -> if (isHeard(context, e)) e.track.duration * 1000L else resumeAt(context, e).coerceAtMost(e.track.duration * 1000L) }
        return heard to total
    }
    /** „Neu“, „23 %“ or „Beendet“, like the books in Apple Books. */
    fun progressText(context: Context, show: Show): String {
        if (show.episodes.isNotEmpty() && show.episodes.all { isHeard(context, it) }) return tr("Beendet")
        val (heard, total) = progress(context, show)
        if (heard <= 0L || total <= 0L) return tr("Neu")
        return tr("{p} %", "p" to (heard * 100 / total).coerceIn(1, 99))
    }

    fun day(ms: Long): String = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(ms))
}

/** Card 02e36a5c/675bbc17: the chapters of a title – the file's own (asked once) or parts every 15 minutes. */
@Composable
fun rememberChapters(server: MusicServer, track: Track?, lengthMs: Long): List<TrackChapter> {
    var real by remember(track?.id) { mutableStateOf<List<TrackChapter>>(emptyList()) }
    androidx.compose.runtime.LaunchedEffect(track?.id) {
        val t = track ?: run { real = emptyList(); return@LaunchedEffect }
        // Not answered: the parts meanwhile, asked again after 15 s, 30 s, 60 s … (at most every 2 minutes).
        var wait = 15_000L
        while (true) {
            val got = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Spoken.realChapters(server, t) }
            if (got != null) { real = got; break }
            real = emptyList(); kotlinx.coroutines.delay(wait); wait = (wait * 2).coerceAtMost(120_000L)
        }
    }
    return remember(real, lengthMs) { Spoken.chapters(real, lengthMs) }
}

/** The last list of shows or books, so the tab shows at once and away from home (Android may clear the cache – then it loads again). */
object SpokenDisk : DiskCache<List<Show>> {
    private fun file(context: Context, key: String) =
        java.io.File(java.io.File(context.cacheDir, "gesprochen").apply { mkdirs() }, SubsonicServer.md5(key) + ".json")
    override fun read(context: Context, key: String): List<Show>? = runCatching {
        JSONArray(file(context, key).readText()).objects().map { s ->
            Show(s.getString("id"), s.optString("title"), s.optString("author"), s.str("cover"), s.getJSONArray("episodes").objects().map { e ->
                Episode(Index.decode(e.getJSONObject("track")), e.optBoolean("played"), e.optLong("position"), e.optLong("date", -1L).takeIf { it >= 0 })
            }, s.str("series"), s.optInt("volume", -1).takeIf { it >= 0 }, s.optBoolean("wanted"),
                // Michelle 26.11.: the blurb and the genres are kept too – reloading showed the page without them for a moment.
                about = s.str("about"), genres = s.optJSONArray("genres")?.let { g -> (0 until g.length()).map { g.optString(it) } }.orEmpty())
        }
    }.getOrNull()
    override fun write(context: Context, key: String, value: List<Show>) {
        runCatching {
            file(context, key).writeText(JSONArray(value.map { s -> JSONObject().put("id", s.id).put("title", s.title).put("author", s.author)
                .put("series", s.series).put("volume", s.volume ?: -1).put("wanted", s.wanted)
                .put("about", s.about).put("genres", JSONArray(s.genres))
                .put("cover", s.coverId).put("episodes", JSONArray(s.episodes.map { e ->
                    JSONObject().put("track", Index.encode(e.track).put("path", e.track.path)).put("played", e.played)
                        .put("position", e.position).put("date", e.date ?: -1L) })) }).toString())
        }
    }
}

/** All shows or books of the server's libraries of this kind – shown at once from the last time, the fresh answer follows. */
@Composable
private fun rememberShows(state: AppState, server: MusicServer, kind: SpokenKind): Pair<Load<List<Show>>, () -> Unit> {
    val (load, retry) = rememberCachedLoad("${state.account?.id}:gesprochen:$kind", server, state.generation, kind, disk = SpokenDisk) {
        if (server.kind == ServerKind.Web) throw ServerError(tr("Der eigene Server ist gerade nicht erreichbar."))
        Spoken.flush(state.accounts.context, server)
        server.spokenLibraries().filter { it.kind == kind }.flatMap { server.spoken(it) }
    }
    // Card 5b566a07: a series set by hand counts at once (reading the map here recomposes when it changes).
    val hand = Spoken.handSeries.toMap()
    val shown = remember(load, hand) { if (hand.isEmpty() || load.value == null) load else Load(load.value.map { Spoken.withHand(it) }, load.error, load.loading) }
    return shown to retry
}

/** The tab „Podcasts“ or „Hörbücher“ (Apple Podcasts, Apple Books): what was begun on top, then the shows or books as tiles,
 *  for podcasts the newest episodes below. */
@Composable
fun SpokenScreen(state: AppState, server: MusicServer, kind: SpokenKind) {
    val context = LocalContext.current
    val (load, retry) = rememberShows(state, server, kind)
    val podcasts = kind == SpokenKind.Podcasts
    val prefs = remember { context.getSharedPreferences("einstellungen", android.content.Context.MODE_PRIVATE) }
    var bookView by remember { androidx.compose.runtime.mutableIntStateOf(prefs.getInt("hoerbuecher_ansicht", 0).coerceIn(0, 2)) }
    var bookGenre by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
        largeTitle(if (podcasts) tr("Podcasts") else tr("Hörbücher"))
        loading(load, retry) { shows ->
            if (shows.isEmpty()) {
                item { EmptyState(if (podcasts) Symbol.Podcast else Symbol.Book, if (podcasts) tr("Keine Podcasts") else tr("Keine Hörbücher"),
                    if (podcasts) tr("Auf dem Server liegen noch keine Podcast-Folgen.") else tr("Auf dem Server liegen noch keine Hörbücher.")) }
                return@loading
            }
            val begun = shows.flatMap { s -> s.episodes.mapIndexedNotNull { i, e -> if (Spoken.started(context, e)) Triple(s, i, e) else null } }
                .sortedByDescending { it.third.date ?: 0L }.take(5)
            if (begun.isNotEmpty()) {
                item { SectionHeader(tr("Weiterhören")) }
                // Card 675bbc17: books once each with cover and how far (Apple Books), episodes as episodes.
                if (podcasts) items(begun, key = { "w" + it.third.track.id }) { (show, i, e) ->
                    EpisodeRow(state, server, show, i, e, kind, showName = true)
                } else items(begun.distinctBy { it.first.id }, key = { "w" + it.first.id }) { (show, i, _) -> BookRow(state, server, show, i) }
            }
            // Card 444f277b (Apple Books „Möchte ich lesen“): what one wants to hear next, not begun yet.
            val wantedBooks = if (podcasts) emptyList() else shows.filter { Spoken.isWanted(it) && !Spoken.isFinished(context, it) }
            if (wantedBooks.isNotEmpty()) {
                item { SectionHeader(tr("Möchte ich hören")) }
                items(wantedBooks, key = { "m" + it.id }) { show -> BookRow(state, server, show, Spoken.next(context, show) ?: 0) }
            }
            // Card 0ff92dca (Olaf 26.11.: „man muss ganz schön lang scrollen, bis man bei den büchern ist“): genre capsules, then
            // „Bücher | Reihen | Autoren“ – only the chosen one below (Apple Books' library); the choice is kept.
            val genres = if (podcasts) emptyList() else Spoken.genres(shows)
            val genre = bookGenre.takeIf { g -> genres.any { it.first == g } }
            val shown = if (genre == null) shows else shows.filter { genre in it.genres }
            if (genres.isNotEmpty()) item { GenreBar(genres, shows.size, genre) { bookGenre = it } }
            if (!podcasts) item {
                Segmented(listOf(tr("Bücher"), tr("Reihen"), tr("Autoren")), bookView, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { v ->
                    bookView = v; prefs.edit().putInt("hoerbuecher_ansicht", v).apply()
                }
            }
            if (!podcasts && bookView == 1) {
                // Card 444f277b (Apple Books „Reihen“): each series once, its books in order behind a tap.
                val series = Spoken.series(shown)
                if (series.isEmpty()) item { Label(tr("Keine Reihen"), 15f, color = Ink.secondary, modifier = Modifier.padding(16.dp)) }
                items(series, key = { "r" + it.first }) { (name, books) -> SeriesRow(state, server, name, books) }
            } else if (!podcasts && bookView == 2) {
                val authors = Spoken.authors(shown)
                items(authors, key = { "a" + it.first }) { (name, books) -> AuthorRow(state, server, name, books) }
            } else {
                if (podcasts) item { SectionHeader(tr("Sendungen")) }
                items(shown.chunked(2), key = { row -> "sz-" + row.first().id }) { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        row.forEach { show -> Box(Modifier.weight(1f)) { ShowTile(state, server, show, kind) } }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            // Card 444f277b (Apple Books „Beendet“): the books heard to the end, at the bottom.
            val finished = if (podcasts || bookView != 0) emptyList() else shown.filter { Spoken.isFinished(context, it) }
            if (finished.isNotEmpty()) {
                item { SectionHeader(tr("Beendet")) }
                items(finished, key = { "f" + it.id }) { show -> BookRow(state, server, show, 0) }
            }
            if (podcasts) {
                val newest = shows.flatMap { s -> s.episodes.mapIndexed { i, e -> Triple(s, i, e) } }.sortedByDescending { it.third.date ?: 0L }.take(20)
                item { SectionHeader(tr("Neueste Folgen")) }
                items(newest, key = { "n" + it.third.track.id }) { (show, i, e) -> EpisodeRow(state, server, show, i, e, kind, showName = true) }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun ShowTile(state: AppState, server: MusicServer, show: Show, kind: SpokenKind) {
    val context = LocalContext.current
    val open = show.episodes.count { !Spoken.isHeard(context, it) }
    // Card 675bbc17: a book says how far it is – „Neu“, „23 %“, „Beendet“ (Apple Books), not „0 von 1 Kapiteln“.
    val line = if (kind == SpokenKind.Podcasts) (if (open > 0) tr("{n} ungespielt", "n" to open) else tr("Alles gehört"))
        else Spoken.progressText(context, show)
    val (heard, total) = if (kind == SpokenKind.Books) Spoken.progress(context, show) else 0L to 0L
    var menu by remember { mutableStateOf(false) }
    if (menu && kind == SpokenKind.Books) BookMenu(server, show) { menu = false }
    Column(Modifier.combinedClickable(role = Role.Button, onClick = { state.open(Route.ShowPage(show.id, show.title, kind)) },
            onLongClick = if (kind == SpokenKind.Books) ({ menu = true }) else null, onLongClickLabel = tr("Mehr"))
        .semantics(mergeDescendants = true) { contentDescription = "${show.title}, $line" }) {
        Cover(show.coverId?.let { server.cover(it, 400) } ?: show.episodes.firstOrNull()?.let { server.cover(it.track, 400) },
            Modifier.fillMaxWidth().aspectRatio(1f), 10.dp)
        if (heard > 0L && total > 0L && heard < total) Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Ink.fill)) {
            Box(Modifier.fillMaxWidth((heard.toFloat() / total).coerceIn(0.02f, 1f)).height(3.dp).background(Ink.tint))
        }
        Label(show.title, 13f, 500, modifier = Modifier.padding(top = 6.dp), lines = 2)
        Spoken.seriesLine(show)?.let { Label(it, 12f, color = Ink.secondary, lines = 1) }
        Label(line, 13f, color = Ink.secondary)
    }
}

/** A show's or book's page: cover, name, author, „Fortsetzen“ and the download, then the episodes or chapters. */
@Composable
fun ShowScreen(state: AppState, server: MusicServer, route: Route.ShowPage) {
    val ink = Ink
    val context = LocalContext.current
    val (load, retry) = rememberShows(state, server, route.kind)
    val show = load.value?.firstOrNull { it.id == route.id }
    var bookMenu by remember { mutableStateOf(false) }
    val trailing: (@Composable () -> Unit)? = show?.let { s -> { TopGroup {
        DownloadButton(state, server, s.episodes.map { it.track }, s.title)
        if (route.kind == SpokenKind.Books) TopSymbolButton(Symbol.Ellipsis, tr("Mehr")) { bookMenu = true }
    } } }
    var seriesEdit by remember { mutableStateOf(false) }
    if (bookMenu && show != null) BookMenu(server, show, onEditSeries = { seriesEdit = true }) { bookMenu = false }
    if (seriesEdit && show != null) SeriesDialog(state, server, show, Spoken.series(load.value.orEmpty()).map { it.first }) { seriesEdit = false }
    // The downloads are spoken word too (not the music's „Geladen“).
    androidx.compose.runtime.LaunchedEffect(show?.id) { show?.let { s -> Spoken.mark(context, s.episodes.map { it.track }, book = route.kind == SpokenKind.Books) } }
    var bookTab by androidx.compose.runtime.saveable.rememberSaveable(route.id) { androidx.compose.runtime.mutableIntStateOf(0) }
    // Card fa7c0a73: the bookmarks as the server has them now (once per opening).
    val account = state.account?.id ?: ""
    androidx.compose.runtime.LaunchedEffect(route.id, account) {
        Bookmarks.load(context, account)
        if (route.kind == SpokenKind.Books) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Bookmarks.sync(context, account, server) }
    }
    Column(Modifier.fillMaxSize()) {
        NavBar(state, trailing = trailing)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            loading(load, retry) { _ ->
                if (show == null) { item { EmptyState(Symbol.Missing, tr("Nicht mehr da"), tr("Diese Sendung liegt nicht mehr auf dem Server.")) }; return@loading }
                item {
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Cover(show.coverId?.let { server.cover(it, 600) } ?: show.episodes.firstOrNull()?.let { server.cover(it.track, 600) }, Modifier.size(220.dp), 12.dp)
                        Label(show.title, 22f, 700, modifier = Modifier.padding(top = 16.dp, start = 24.dp, end = 24.dp), lines = 3, align = TextAlign.Center)
                        if (show.author.isNotBlank()) Label(show.author, 17f, 400, ink.secondary, Modifier.padding(horizontal = 24.dp), lines = 2, align = TextAlign.Center)
                        // Card 444f277b: the series, a tap shows its books in order.
                        Spoken.seriesLine(show)?.let { line -> Label(line, 15f, 500, ink.tint, Modifier.padding(top = 4.dp, start = 24.dp, end = 24.dp)
                            .clickable(role = Role.Button, onClickLabel = tr("Reihe zeigen")) { state.open(Route.SeriesPage(show.series!!)) }, lines = 2, align = TextAlign.Center) }
                    }
                }
                item {
                    val next = Spoken.next(context, show)
                    val begun = next != null && Spoken.started(context, show.episodes[next])
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Capsule(Symbol.Play, if (begun) tr("Fortsetzen") else tr("Wiedergabe"), Modifier.weight(1f), enabled = show.episodes.isNotEmpty()) {
                            Spoken.play(state, server, show, next ?: 0, route.kind)
                        }
                    }
                }
                // Card 7884e0cc (Olaf 26.11.): the blurb under the buttons, a few lines first – „Mehr“ shows all (Apple Books).
                show.about?.let { text -> item { Blurb(text) } }
                // Card 444f277b: the booklet / the book to read along, when the book's folder has one.
                if (route.kind == SpokenKind.Books) item { Companions(state, show) }
                item { Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp).background(ink.separator)) }
                // Card 675bbc17 (Olaf 26.11.: „damit man nicht ewig scrollen muss“): a book in one file shows its contents – the
                // file's chapters or parts every 15 minutes; a tap plays from there.
                val single = show.episodes.singleOrNull()?.takeIf { route.kind == SpokenKind.Books }
                // Card fa7c0a73: a book has „Inhalt“ and „Lesezeichen“ side by side.
                if (route.kind == SpokenKind.Books) item {
                    Segmented(listOf(tr("Inhalt"), tr("Lesezeichen")), bookTab, Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) { bookTab = it }
                }
                if (route.kind == SpokenKind.Books && bookTab == 1) item { BookmarkList(state, server, show) }
                else if (single != null) item { BookContents(state, server, show, single) }
                else items(show.episodes.size, key = { "e" + show.episodes[it].track.id }) { i ->
                    EpisodeRow(state, server, show, i, show.episodes[i], route.kind, showName = false)
                }
                // Card 675bbc17: a book says its length („8 Std. 59 Min.“), not „1 Titel, 539 Minuten“.
                item { Label(if (route.kind == SpokenKind.Books) Spoken.minutes(show.episodes.sumOf { it.track.duration } * 1000L)
                    else summary(show.episodes.size, show.episodes.sumOf { it.track.duration }), 13f, color = ink.secondary, modifier = Modifier.padding(16.dp)) }
            }
        }
    }
}

/** Card 7884e0cc: the book's blurb – four lines, „Mehr“ only when there is more; a tap opens and closes it. */
@Composable
private fun Blurb(text: String) {
    val ink = Ink
    var open by androidx.compose.runtime.saveable.rememberSaveable(text) { mutableStateOf(false) }
    var cut by remember(text) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().then(if (cut || open) Modifier.clickable(role = Role.Button,
            onClickLabel = if (open) tr("Weniger") else tr("Mehr")) { open = !open } else Modifier)
        .padding(horizontal = 16.dp, vertical = 4.dp)) {
        Label(text, 15f, color = ink.secondary, lines = if (open) Int.MAX_VALUE else 4, onOverflow = { if (!open) cut = it })
        if (cut || open) Label(if (open) tr("Weniger") else tr("Mehr"), 15f, 600, ink.tint, Modifier.padding(top = 2.dp))
    }
}

/** Card 675bbc17: a begun book in „Weiterhören“ – cover, title, author, how far and what is left; a tap goes on listening. */
@Composable
private fun BookRow(state: AppState, server: MusicServer, show: Show, index: Int) {
    val ink = Ink
    val context = LocalContext.current
    val (heard, total) = Spoken.progress(context, show)
    val left = (total - heard).coerceAtLeast(0)
    val line = listOf(Spoken.progressText(context, show), if (left > 0) tr("noch {left}", "left" to Spoken.minutes(left)) else "").filter { it.isNotEmpty() }.joinToString(" · ")
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = tr("Fortsetzen")) { Spoken.play(state, server, show, index, SpokenKind.Books) }
        .semantics(mergeDescendants = true) { contentDescription = "${show.title}, $line" }
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(show.coverId?.let { server.cover(it, 160) } ?: show.episodes.firstOrNull()?.let { server.cover(it.track, 160) }, Modifier.size(64.dp), 8.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Label(show.title, 17f, 600, lines = 2)
            if (show.author.isNotBlank()) Label(show.author, 15f, color = ink.secondary)
            if (total > 0) Box(Modifier.padding(top = 6.dp).fillMaxWidth(0.6f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(ink.fill)) {
                Box(Modifier.fillMaxWidth((heard.toFloat() / total).coerceIn(0.02f, 1f)).height(4.dp).background(ink.tint))
            }
            Label(line, 13f, 500, ink.tint, Modifier.padding(top = 2.dp))
        }
        SymbolIcon(Symbol.Play, ink.tint, 18.dp, filled = true)
    }
}

/** Card 675bbc17: the contents of a book that is one file (Apple Books' „Inhalt“) – each chapter with its length; the one playing
 *  marked; a tap plays the book from there. */
@Composable
private fun BookContents(state: AppState, server: MusicServer, show: Show, e: Episode) {
    val ink = Ink
    val context = LocalContext.current
    val length = e.track.duration * 1000L
    val chapters = rememberChapters(server, e.track, length)
    val playing = state.playback.current?.id == e.track.id
    val place = if (playing) state.playback.position else Spoken.resumeAt(context, e)
    val now = if (place > 0 || playing) Spoken.chapterAt(chapters, place) else -1
    if (chapters.isEmpty()) { EpisodeRow(state, server, show, 0, e, SpokenKind.Books, showName = false); return }
    Column {
        chapters.forEachIndexed { i, c ->
            val end = chapters.getOrNull(i + 1)?.startMs ?: length
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                if (playing) state.playback.seek(c.startMs)
                else { Spoken.mark(context, listOf(e.track), book = true); state.playback.play(server, listOf(e.track), 0, at = c.startMs) }
            }.semantics(mergeDescendants = true) { if (i == now) stateDescription = tr("Wird gerade gehört") }
                .padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(22.dp)) { if (i == now) SymbolIcon(if (playing && state.playback.playing) Symbol.SpeakerHigh else Symbol.Play, ink.tint, 14.dp, filled = true) }
                Label(c.title, 17f, if (i == now) 600 else 400, if (i == now) ink.tint else if (end <= place && place > 0) ink.secondary else ink.label, Modifier.weight(1f), lines = 2)
                Label(Spoken.minutes(end - c.startMs), 15f, color = ink.secondary, tabular = true)
            }
            Box(Modifier.fillMaxWidth().padding(start = 38.dp).height(0.5.dp).background(ink.separator))
        }
    }
}

/** Card 444f277b (Apple Books „PDF ansehen“): the PDFs and EPUBs beside the book on the server – a tap fetches one and hands it to
 *  the phone's reader (PDF viewer, e-book app). Nothing shows when there are none or the Lader cannot tell. */
@Composable
private fun Companions(state: AppState, show: Show) {
    val ink = Ink
    val context = LocalContext.current
    val account = state.account ?: return
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var files by remember(show.id) { mutableStateOf<List<Pair<String, Long>>>(emptyList()) }
    androidx.compose.runtime.LaunchedEffect(show.id, account.id) {
        files = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Lader.companions(account, state.address.ifEmpty { account.address }, show.id) }
    }
    if (files.isEmpty()) return
    // Michelle 26.11.: a PDF opens in LiDio itself (the chooser offered a drawing app and a browser); EPUB goes to an e-book app.
    var reading by remember { mutableStateOf<Pair<java.io.File, String>?>(null) }
    fun handOn(file: java.io.File, pdf: Boolean, kind: String) {
        val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".teilen", file)
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, if (pdf) "application/pdf" else "application/epub+zip")
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(android.content.Intent.createChooser(view, kind).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { state.notice = if (pdf) tr("Auf dem Handy ist keine App für PDFs.") else tr("Auf dem Handy ist keine App für E-Books.") }
    }
    reading?.let { (file, name) -> PdfViewer(file, name, onShare = { handOn(file, true, tr("Begleitheft")) }) { reading = null } }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
        files.forEachIndexed { i, (name, size) ->
            val pdf = name.endsWith(".pdf", ignoreCase = true)
            val kind = if (pdf) tr("Begleitheft") else tr("Buch zum Mitlesen")
            ListRow(name.substringBeforeLast('.'), "$kind · ${if (pdf) "PDF" else "EPUB"} · ${android.text.format.Formatter.formatShortFileSize(context, size)}",
                height = 60.dp, separator = i < files.lastIndex, leading = { SymbolIcon(Symbol.Book, ink.tint, 22.dp) },
                onClick = {
                    scope.launch {
                        state.notice = tr("Wird geöffnet …")
                        val dir = java.io.File(context.cacheDir, "teilen/beilagen").apply { mkdirs() }
                        val file = java.io.File(dir, name.replace('/', '_'))
                        val ok = (file.exists() && file.length() == size) || kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            Lader.fetchCompanion(account, state.address.ifEmpty { account.address }, show.id, name, file) }
                        if (!ok) { state.notice = tr("Die Datei ließ sich nicht holen."); return@launch }
                        state.notice = null
                        if (pdf) reading = file to name.substringBeforeLast('.') else handOn(file, false, kind)
                    }
                })
        }
    }
}

/** Card 444f277b: what one does with a book – „Möchte ich hören“ and „Beendet“, like Apple Books' menu. */
@Composable
private fun BookMenu(server: MusicServer, show: Show, onEditSeries: (() -> Unit)? = null, onClose: () -> Unit) {
    val context = LocalContext.current
    val wanted = Spoken.isWanted(show)
    val finished = Spoken.isFinished(context, show)
    MenuSheet(show.title, show.author.ifBlank { null }, onClose) {
        // Card 5b566a07: the series by hand, in the app (Olaf 26.11.: the Odyssee).
        if (onEditSeries != null) ListRow(tr("Reihe bearbeiten"), separator = true, onClick = { onClose(); onEditSeries() })
        ListRow(if (wanted) tr("Aus „Möchte ich hören“ entfernen") else tr("Zu „Möchte ich hören“ hinzufügen"), separator = true,
            onClick = { Spoken.setWanted(server, show, !wanted); onClose() })
        ListRow(if (finished) tr("Als nicht beendet markieren") else tr("Als beendet markieren"), separator = false,
            onClick = { Spoken.setFinished(context, server, show, !finished); onClose() })
    }
}

/** Card 444f277b: a series in the list – the first book's cover, the name, how many books. */
@Composable
private fun SeriesRow(state: AppState, server: MusicServer, name: String, books: List<Show>) {
    val ink = Ink
    // Card 0ff92dca: a series with one book here says which volume it is.
    val count = if (books.size == 1) books.single().volume?.let { tr("Band {n}", "n" to it) } ?: tr("1 Buch") else tr("{n} Bücher", "n" to books.size)
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { state.open(Route.SeriesPage(name)) }
        .semantics(mergeDescendants = true) { contentDescription = "$name, $count" }
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val first = books.first()
        Cover(first.coverId?.let { server.cover(it, 160) } ?: first.episodes.firstOrNull()?.let { server.cover(it.track, 160) }, Modifier.size(56.dp), 8.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Label(name, 17f, 600, lines = 2)
            Label(count, 15f, color = ink.secondary)
        }
        SymbolIcon(Symbol.ChevronRight, ink.tertiary, 14.dp)
    }
}

/** Card 5b566a07: „Reihe bearbeiten“ – the series' name (with the series there are as suggestions) and the volume; „Sichern“
 *  writes the book folder's tags on the server, „Reihe entfernen“ takes them away. Like iOS's alert with text fields. */
@Composable
fun SeriesDialog(state: AppState, server: MusicServer, show: Show, known: List<String>, onClose: () -> Unit) {
    val ink = Ink
    var name by remember { mutableStateOf(show.series ?: "") }
    var volume by remember { mutableStateOf(show.volume?.toString() ?: "") }
    val busy = false
    // Michelle 26.11.: at once – the page shows the new series as the dialog closes; the server follows behind.
    fun save(newName: String?, newVolume: Int?) { Spoken.setSeries(state, server, show, newName, newVolume); onClose() }
    val ok = name.isNotBlank() && !busy
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose) {
        Column(Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(14.dp)).background(ink.elevated), horizontalAlignment = Alignment.CenterHorizontally) {
            Label(tr("Reihe bearbeiten"), 17f, 600, modifier = Modifier.padding(top = 18.dp, start = 16.dp, end = 16.dp))
            Label(show.title, 13f, color = ink.secondary, modifier = Modifier.padding(top = 2.dp, start = 16.dp, end = 16.dp), lines = 2, align = TextAlign.Center)
            SeriesField(name, tr("Name der Reihe")) { name = it.take(80) }
            val hints = known.filter { it != name && (name.isBlank() || it.contains(name.trim(), ignoreCase = true)) }.take(6)
            if (hints.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                hints.forEach { h -> Box(Modifier.clip(RoundedCornerShape(14.dp)).background(ink.fill.copy(alpha = if (ink.dark) 0.5f else 0.25f))
                    .clickable(role = Role.Button) { name = h }.padding(horizontal = 12.dp, vertical = 5.dp)) { Label(h, 15f, 500) } }
            }
            SeriesField(volume, tr("Band"), digits = true) { v -> volume = v.filter { it.isDigit() }.take(3) }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(ink.separator))
            if (show.series != null) {
                Box(Modifier.fillMaxWidth().height(44.dp).clickable(role = Role.Button, enabled = !busy) { save(null, null) }, contentAlignment = Alignment.Center) {
                    Label(tr("Reihe entfernen"), 17f, 400, androidx.compose.ui.graphics.Color(0xFFFF3B30)) }
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(ink.separator))
            }
            Row(Modifier.fillMaxWidth().height(44.dp)) {
                Box(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, onClick = onClose), contentAlignment = Alignment.Center) { Label(tr("Abbrechen"), 17f, 400, ink.tint) }
                Box(Modifier.width(0.5.dp).fillMaxHeight().background(ink.separator))
                Box(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, enabled = ok) { save(name.trim(), volume.toIntOrNull()) }, contentAlignment = Alignment.Center) {
                    Label(tr("Sichern"), 17f, 600, if (ok) ink.tint else ink.tertiary) }
            }
        }
    }
}

@Composable
private fun SeriesField(value: String, hint: String, digits: Boolean = false, onChange: (String) -> Unit) {
    val ink = Ink
    // Michelle 26.11. (HIG): a field one sees – white (dark: #1C1C1E), rounded, a hairline around it, as iOS's alert fields.
    Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp))
        .background(if (ink.dark) androidx.compose.ui.graphics.Color(0xFF1C1C1E) else androidx.compose.ui.graphics.Color.White)
        .border(0.5.dp, ink.separator, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 9.dp)) {
        if (value.isEmpty()) Label(hint, 17f, color = ink.tertiary)
        androidx.compose.foundation.text.BasicTextField(value, onChange, singleLine = true, textStyle = style(17f, color = ink.label),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(ink.tint),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = if (digits) androidx.compose.ui.text.input.KeyboardType.Number
                else androidx.compose.ui.text.input.KeyboardType.Text, imeAction = androidx.compose.ui.text.input.ImeAction.Next),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint })
    }
}

/** Card 0ff92dca: the genre capsules – „Alle“ and each genre with how many books; a tap filters, a second tap shows all again. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun GenreBar(genres: List<Pair<String, Int>>, all: Int, chosen: String?, onChoose: (String?) -> Unit) {
    val ink = Ink
    Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp)
        .selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        (listOf<Pair<String?, Int>>(null to all) + genres).forEach { (g, n) ->
            val on = g == chosen
            // Michelle 26.11.: the chosen capsule half out of sight – it is scrolled fully into view.
            // … with the bar's 16 pt to the edge (Michelle: it lay flush at the right edge).
            val seen = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
            var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
            val edge = with(androidx.compose.ui.platform.LocalDensity.current) { 16.dp.toPx() }
            androidx.compose.runtime.LaunchedEffect(on, size) {
                if (on && size.width > 0) seen.bringIntoView(androidx.compose.ui.geometry.Rect(-edge, 0f, size.width + edge, size.height.toFloat()))
            }
            Row(Modifier.bringIntoViewRequester(seen).onSizeChanged { size = it }.clip(RoundedCornerShape(16.dp)).background(if (on) ink.tint else ink.fill.copy(alpha = if (ink.dark) 0.5f else 0.25f))
                .selectable(selected = on, role = Role.Tab) { onChoose(if (on) null else g) }
                .semantics(mergeDescendants = true) { contentDescription = trn("{genre}, {n} Buch", "{genre}, {n} Bücher", n, "genre" to (g ?: tr("Alle"))) }
                .padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(g ?: tr("Alle"), 15f, 600, if (on) Color.White else ink.label)
                Label(n.toString(), 15f, 400, if (on) Color.White.copy(alpha = 0.8f) else ink.secondary, Modifier.padding(start = 6.dp), tabular = true)
            }
        }
    }
}

/** Card 0ff92dca: an author in the list – the first book's cover, the name, how many books. */
@Composable
private fun AuthorRow(state: AppState, server: MusicServer, name: String, books: List<Show>) {
    val ink = Ink
    val count = if (books.size == 1) tr("1 Buch") else tr("{n} Bücher", "n" to books.size)
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { state.open(Route.AuthorBooksPage(name)) }
        .semantics(mergeDescendants = true) { contentDescription = "$name, $count" }
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val first = books.first()
        Cover(first.coverId?.let { server.cover(it, 160) } ?: first.episodes.firstOrNull()?.let { server.cover(it.track, 160) }, Modifier.size(56.dp), 28.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Label(name, 17f, 600, lines = 2)
            Label(count, 15f, color = ink.secondary)
        }
        SymbolIcon(Symbol.ChevronRight, ink.tertiary, 14.dp)
    }
}

/** Card 0ff92dca: the books of one author – series and title order, with cover and how far. */
@Composable
fun AuthorBooksScreen(state: AppState, server: MusicServer, route: Route.AuthorBooksPage) {
    val context = LocalContext.current
    val (load, retry) = rememberShows(state, server, SpokenKind.Books)
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle(route.name)
            loading(load, retry) { shows ->
                val books = Spoken.authors(shows).firstOrNull { it.first == route.name }?.second.orEmpty()
                if (books.isEmpty()) { item { EmptyState(Symbol.Missing, tr("Nicht mehr da"), tr("Von diesem Autor liegt nichts mehr auf dem Server.")) }; return@loading }
                items(books, key = { it.id }) { show ->
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { state.open(Route.ShowPage(show.id, show.title, SpokenKind.Books)) }
                        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Cover(show.coverId?.let { server.cover(it, 200) } ?: show.episodes.firstOrNull()?.let { server.cover(it.track, 200) }, Modifier.size(72.dp), 8.dp)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Spoken.seriesLine(show)?.let { Label(it.uppercase(), 12f, 600, Ink.secondary, lines = 1) }
                            Label(show.title, 17f, 600, lines = 2)
                            Label(Spoken.progressText(context, show), 15f, color = Ink.secondary)
                        }
                    }
                }
            }
        }
    }
}

/** Card 444f277b (Apple Books „Reihen“): the books of a series in their order – „Band 1“ … with cover and how far. */
@Composable
fun SeriesScreen(state: AppState, server: MusicServer, route: Route.SeriesPage) {
    val ink = Ink
    val context = LocalContext.current
    val (load, retry) = rememberShows(state, server, SpokenKind.Books)
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle(route.name)
            loading(load, retry) { shows ->
                val books = Spoken.series(shows).firstOrNull { it.first == route.name }?.second.orEmpty()
                if (books.isEmpty()) { item { EmptyState(Symbol.Missing, tr("Nicht mehr da"), tr("Diese Reihe liegt nicht mehr auf dem Server.")) }; return@loading }
                items(books, key = { it.id }) { show ->
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { state.open(Route.ShowPage(show.id, show.title, SpokenKind.Books)) }
                        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Cover(show.coverId?.let { server.cover(it, 200) } ?: show.episodes.firstOrNull()?.let { server.cover(it.track, 200) }, Modifier.size(72.dp), 8.dp)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            show.volume?.let { Label(tr("Band {n}", "n" to it).uppercase(), 12f, 600, ink.secondary) }
                            Label(show.title, 17f, 600, lines = 2)
                            Label(listOf(show.author, Spoken.progressText(context, show)).filter { it.isNotBlank() }.joinToString(" · "), 15f, color = ink.secondary)
                        }
                    }
                }
            }
        }
    }
}

/** Card fa7c0a73: the book's bookmarks – where (and in which chapter), the note, the day; a tap plays from there, swiping left removes,
 *  a long press writes the note. Set in the player with the ribbon. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun BookmarkList(state: AppState, server: MusicServer, show: Show) {
    val ink = Ink
    val context = LocalContext.current
    val account = state.account?.id ?: ""
    val ids = show.episodes.map { it.track.id }
    val marks = Bookmarks.of(ids)
    val single = show.episodes.singleOrNull()
    val chapters = rememberChapters(server, single?.track, (single?.track?.duration ?: 0) * 1000L)
    var editing by remember { mutableStateOf<Bookmark?>(null) }
    if (marks.isEmpty()) {
        EmptyState(Symbol.Bookmark, tr("Keine Lesezeichen"), tr("Im Player setzt das Lesezeichen-Symbol eins an der Stelle, die gerade läuft."))
        return
    }
    Column {
        marks.forEachIndexed { n, b ->
            val i = ids.indexOf(b.track)
            val where = if (single != null) chapters.getOrNull(Spoken.chapterAt(chapters, b.at))?.title else show.episodes.getOrNull(i)?.track?.title
            SwipeToRemove(true, onRemove = { Bookmarks.remove(context, account, server, b) }) {
                Row(Modifier.fillMaxWidth().combinedClickable(role = Role.Button, onClickLabel = tr("Ab hier hören"), onClick = {
                        if (state.playback.current?.id == b.track) state.playback.seek(b.at)
                        else if (i >= 0) { val list = show.episodes.drop(i).map { it.track }; Spoken.mark(context, list, book = true); state.playback.play(server, list, 0, at = b.at) }
                    }, onLongClickLabel = tr("Notiz bearbeiten"), onLongClick = { editing = b })
                    .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(Bookmarks.said(b), where, b.note.ifBlank { null }).joinToString(", ") }
                    .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    SymbolIcon(Symbol.Bookmark, ink.tint, 18.dp, filled = true)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Label(listOfNotNull(Bookmarks.place(b.at), where).joinToString(" · "), 17f, 600, lines = 2)
                        if (b.note.isNotBlank()) Label(b.note, 15f, color = ink.label, lines = 3)
                        Label(Bookmarks.day(b.made), 13f, color = ink.secondary)
                    }
                }
            }
            if (n < marks.lastIndex) Box(Modifier.fillMaxWidth().padding(start = 46.dp).height(0.5.dp).background(ink.separator))
        }
        Label(tr("Nach links wischen entfernt, lange drücken schreibt eine Notiz."), 13f, color = ink.secondary, lines = 2, modifier = Modifier.padding(16.dp))
    }
    editing?.let { b ->
        NameDialog(tr("Notiz"), b.note, tr("Sichern"), { editing = null }, hint = tr("Was hier passiert …")) { text ->
            Bookmarks.setNote(context, account, server, b, text); editing = null
        }
    }
}

/** One episode or chapter (Apple Podcasts): the date above (podcasts), the title in two lines, below the length or what is left
 *  – or „Gespielt“; a dot for not heard; ↓ when it is on the phone. A tap plays, a long press marks or loads it. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun EpisodeRow(state: AppState, server: MusicServer, show: Show, index: Int, e: Episode, kind: SpokenKind, showName: Boolean) {
    val ink = Ink
    val context = LocalContext.current
    val account = state.account?.id ?: ""
    val heard = Spoken.isHeard(context, e)
    val at = Spoken.resumeAt(context, e)
    val length = e.track.duration * 1000L
    val stored = Offline.stored(context, account, e.track) != null
    // Away from the own server only what is on the phone plays (like the music).
    val playable = !state.fallback || stored
    val playing = state.playback.current?.id == e.track.id
    var menu by remember { mutableStateOf(false) }
    if (menu) MenuSheet(e.track.title, show.title, { menu = false }) {
        ListRow(if (heard) tr("Als ungespielt markieren") else tr("Als gespielt markieren"), separator = true,
            onClick = { Spoken.setHeard(context, server, e, !heard); menu = false })
        if (!stored) ListRow(tr("Laden"), separator = false, onClick = {
            Spoken.mark(context, listOf(e.track)); Offline.download(context, account, server, listOf(e.track)); menu = false })
        // Michelle 26.11.: what was loaded can be taken off the phone again, like in Apple Podcasts.
        else ListRow(tr("Download entfernen"), separator = false, titleColor = Red, onClick = {
            Offline.remove(context, listOfNotNull(Offline.stored(context, account, e.track)?.first)); menu = false })
    }
    val status = when {
        heard -> tr("Gespielt")
        at > 0 && length > 0 -> tr("noch {left}", "left" to Spoken.minutes(length - at))
        length > 0 -> Spoken.minutes(length)
        else -> ""
    }
    val top = listOfNotNull(if (kind == SpokenKind.Podcasts) e.date?.let { Spoken.day(it) } else e.track.number?.takeIf { "$it" !in e.track.title }?.let { tr("Kapitel {n}", "n" to it) },
        show.title.takeIf { showName }).joinToString(" · ")
    Row(Modifier.fillMaxWidth().combinedClickable(enabled = playable, role = Role.Button, onClick = { Spoken.play(state, server, show, index, kind) },
            onLongClick = { menu = true }, onLongClickLabel = tr("Mehr"))
        .semantics { stateDescription = status }
        .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        // Not heard yet: Apple's tint dot in front.
        Box(Modifier.width(14.dp), contentAlignment = Alignment.CenterStart) {
            if (!heard && kind == SpokenKind.Podcasts) Box(Modifier.size(8.dp).clip(CircleShape).background(ink.tint))
        }
        if (showName) Cover(show.coverId?.let { server.cover(it, 120) } ?: server.cover(e.track, 120), Modifier.size(52.dp).padding(end = 12.dp), 8.dp)
        Column(Modifier.weight(1f)) {
            if (top.isNotEmpty()) Label(top.uppercase(), 12f, 600, ink.secondary)
            Label(e.track.title, 17f, 600, if (!playable) ink.tertiary else if (playing) ink.tint else ink.label, lines = 2)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                if (at > 0 && length > 0 && !heard) Box(Modifier.width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(ink.fill)) {
                    Box(Modifier.fillMaxWidth((at.toFloat() / length).coerceIn(0.05f, 1f)).height(4.dp).background(ink.tint))
                }
                Label(status, 13f, 500, if (heard) ink.secondary else ink.tint, Modifier.padding(start = if (at > 0 && !heard) 8.dp else 0.dp))
                if (stored) SymbolIcon(Symbol.Downloaded, ink.secondary, 14.dp, modifier = Modifier.padding(start = 6.dp))
            }
        }
        Box(Modifier.size(36.dp).clip(CircleShape).clickable(enabled = playable, role = Role.Button) { Spoken.play(state, server, show, index, kind) }
            .semantics { contentDescription = tr("Wiedergabe") }, contentAlignment = Alignment.Center) {
            SymbolIcon(Symbol.Play, if (playable) ink.tint else ink.tertiary, 18.dp, filled = true)
        }
    }
    Box(Modifier.fillMaxWidth().padding(start = 30.dp).height(0.5.dp).background(ink.separator))
}
