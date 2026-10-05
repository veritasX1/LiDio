package io.github.veritasx1.lidio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Im Netz" in Suchen and "Aus dem Netz" in the Mediathek – only "LiDio privat" (card 1843f577). Olaf: the user must always see
 *  what is available, where it comes from (YouTube …), what is happening right now – and load single titles, not only lists. */

fun isLink(text: String) = text.trim().let { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("www.") }

/** Where a title comes from: a small coloured mark with the source's name – on every result and every download. */
@Composable
fun SourceBadge(source: WebSource, modifier: Modifier = Modifier) {
    Row(modifier.clip(RoundedCornerShape(4.dp)).background(source.color.copy(alpha = 0.16f)).padding(horizontal = 5.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(source.color))
        Label(source.label, 11f, 600, if (Ink.dark && source == WebSource.Dailymotion) Ink.label else source.color, Modifier.padding(start = 4.dp))
    }
}

/** The App Store's download button: arrow → ring filling up (tap stops) → tick; red "!" when it failed (tap tries again). */
@Composable
fun WebLoadButton(hit: WebHit) {
    val ink = Ink
    val context = LocalContext.current
    val job = WebDownloads.jobs.lastOrNull { it.hit.key == hit.key }
    val description = when (job?.state) {
        null -> "Laden"; WebJob.State.Waiting -> "Wartet – antippen bricht ab"; WebJob.State.Loading -> "Wird geladen – antippen bricht ab"
        WebJob.State.Converting -> "Wird umgewandelt"; WebJob.State.Done -> "Geladen"; WebJob.State.Failed -> "Fehlgeschlagen – erneut versuchen"
    }
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button) {
        when (job?.state) {
            null -> WebDownloads.add(context, listOf(hit))
            WebJob.State.Failed -> WebDownloads.retry(context, job.id)
            WebJob.State.Waiting, WebJob.State.Loading -> WebDownloads.remove(context, job.id, deleteFile = true)
            else -> {}
        }
    }.semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        when (job?.state) {
            null -> SymbolIcon(Symbol.Downloaded, ink.tint, 26.dp)
            WebJob.State.Done -> SymbolIcon(Symbol.Check, ink.secondary, 18.dp, weight = 2.4f)
            WebJob.State.Failed -> Label("!", 20f, 700, Red)
            else -> ProgressRing(if (job.state == WebJob.State.Loading) job.progress else null, ink.tint)
        }
    }
}

/** A ring like iOS's: grey track, tint arc for the progress (none = waiting/converting), a small stop square in the middle. */
@Composable
fun ProgressRing(progress: Float?, color: Color) {
    val ink = Ink
    Canvas(Modifier.size(26.dp)) {
        val w = 2.5.dp.toPx()
        val r = Size(size.width - w, size.height - w)
        drawArc(ink.fill, 0f, 360f, false, Offset(w / 2, w / 2), r, style = Stroke(w))
        if (progress != null && progress > 0f) drawArc(color, -90f, 360f * progress.coerceIn(0f, 1f), false, Offset(w / 2, w / 2), r, style = Stroke(w, cap = StrokeCap.Round))
        else drawArc(color, -90f, 60f, false, Offset(w / 2, w / 2), r, style = Stroke(w, cap = StrokeCap.Round))
        val s = 8.dp.toPx()
        drawRect(color, Offset((size.width - s) / 2, (size.height - s) / 2), Size(s, s))
    }
}

@Composable
fun WebHitRow(hit: WebHit, showSource: Boolean = true) {
    val ink = Ink
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Laden") {
            if (WebDownloads.jobs.none { it.hit.key == hit.key && it.state != WebJob.State.Failed }) WebDownloads.add(context, listOf(hit)) }
        .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(hit.thumbnail, Modifier.size(48.dp), 5.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            Label(hit.title, 17f)
            Label(listOfNotNull(hit.artist.ifEmpty { null }, hit.album).joinToString(" · "), 13f, color = ink.secondary)
            if (showSource) SourceBadge(hit.source, Modifier.padding(top = 3.dp))
        }
        if (hit.duration > 0) Label(duration(hit.duration), 13f, color = ink.secondary, tabular = true, modifier = Modifier.padding(end = 4.dp))
        WebLoadButton(hit)
    }
}

/** "Im Netz" with YouTube, SoundCloud or a link (yt-dlp): every title plays at once – streamed, like Apple Music – and loads
 *  only with ↓ (card 6c9ba022: listen first, so nothing fills the phone or the server by mistake). */
fun LazyListScope.webSearch(state: AppState, asked: String, source: WebSource, results: Load<Pair<String, List<WebHit>>>, retry: () -> Unit) {
    if (asked.isEmpty()) {
        item {
            Label("Suche bei YouTube Music, YouTube oder SoundCloud – oder füge einen Link ein: Titel, Album oder Playlist von YouTube, " +
                "SoundCloud, Bandcamp, Vimeo, Mixcloud, Audiomack und vielen mehr. Antippen spielt, ↓ lädt in „Aus dem Netz“.",
                15f, color = Ink.secondary, lines = 6, modifier = Modifier.padding(16.dp))
        }
        return
    }
    loading(results, retry) { (title, hits) ->
        if (hits.isEmpty()) item { Label("Bei ${if (isLink(asked)) "diesem Link" else source.label} nichts zu „$asked“.", 17f, color = Ink.secondary, modifier = Modifier.padding(16.dp)) }
        else if (isLink(asked) && hits.size > 1) item {
            val context = LocalContext.current
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Label(title, 22f, 700, lines = 2)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    SourceBadge(hits.first().source)
                    Label("${hits.size} Titel", 13f, color = Ink.secondary, modifier = Modifier.padding(start = 8.dp))
                }
                val open = hits.filter { h -> WebDownloads.jobs.none { it.hit.key == h.key && it.state != WebJob.State.Failed } }
                Capsule(Symbol.Downloaded, if (open.isEmpty()) "Alle in der Warteschlange" else "Alle ${open.size} laden", Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    WebDownloads.add(context, open)
                }
            }
        }
        else item {
            Label("Gefunden bei ${if (isLink(asked)) hits.first().source.label else source.label}. Antippen spielt, ↓ lädt.",
                13f, color = Ink.secondary, lines = 2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        val tracks = hits.map { it.asTrack() }
        itemsIndexed(tracks, key = { _, t -> "w" + t.id }) { i, track ->
            val context = LocalContext.current
            val web = remember { Variant.webServer(context) } ?: return@itemsIndexed
            TrackRow(state, web, track) { state.playback.play(web, tracks, i) }
        }
    }
}

/** A found title as a title of the player (the page address is its path; the stream comes when it plays). */
fun WebHit.asTrack() = Track(key, title, artist, album ?: "", duration = duration, path = url, artUrl = thumbnail)

/** "Aus dem Netz" in the Mediathek: what is being loaded right now (with source and progress) and everything loaded. */
@Composable
fun WebScreen(state: AppState) {
    val ink = Ink
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { Variant.engine(context) } ?: return
    LaunchedEffect(Unit) { WebDownloads.load(context); WebDownloads.start(context) }
    val library = remember { WebLibrary.get(context) }
    val generation = WebLibrary.generation
    val (load, _) = rememberLoad(generation) { library.scan(); library.tracks(10000).sortedByDescending { java.io.File(android.net.Uri.parse(it.path).path ?: "").lastModified() } }
    var version by remember { mutableStateOf<String?>(null) }
    var updating by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { version = withContext(Dispatchers.IO) { runCatching { engine.version() }.getOrNull() } }
    val open = WebDownloads.jobs.filter { it.state != WebJob.State.Done }
    val done = WebDownloads.jobs.count { it.state == WebJob.State.Done }
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle("Aus dem Netz", topInset = false)
            if (open.isNotEmpty() || done > 0) item { SectionHeader("Downloads", if (done > 0) "Fertige ausblenden" else null) { WebDownloads.clearDone(context) } }
            items(open, key = { "j" + it.id }) { job -> JobRow(job) }
            if (open.isEmpty() && done > 0) item {
                Label("Alles geladen.", 15f, color = ink.secondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            val tracks = load.value.orEmpty()
            item { SectionHeader("Geladen") }
            if (tracks.isEmpty() && !load.loading) item {
                Label("Noch nichts. Unter Suchen → „Im Netz“ findest du Titel bei YouTube Music, YouTube und SoundCloud oder fügst einen Link ein.",
                    15f, color = ink.secondary, lines = 4, modifier = Modifier.padding(horizontal = 16.dp))
            } else if (tracks.isNotEmpty()) item { PlayButtons(state, library, tracks) }
            itemsIndexed(tracks, key = { _, t -> "t" + t.id }) { i, track ->
                TrackRow(state, library, track, subtitle = listOf(track.artist, track.album).filter { it.isNotEmpty() }.joinToString(" · ")) {
                    state.playback.play(library, tracks, i) }
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 24.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                    ListRow("Lader (yt-dlp)", version ?: "…", height = 56.dp, trailing = {
                        Label(if (updating) "Wird aktualisiert …" else "Aktualisieren", 17f, color = ink.tint, modifier = Modifier.clickable(role = Role.Button, enabled = !updating) {
                            updating = true
                            scope.launch { version = withContext(Dispatchers.IO) { runCatching { engine.update() }.getOrElse { "Aktualisieren ging nicht" } }; updating = false }
                        })
                    })
                    ListRow("Speicherort", WebDownloads.folder(context).absolutePath.substringAfter("/Android/").let { "Android/$it" }, height = 56.dp, separator = false)
                }
                Label("Nur für den privaten Gebrauch. Die Seiten ändern sich oft – geht etwas nicht mehr, hilft meist „Aktualisieren“.",
                    13f, color = ink.secondary, lines = 3, modifier = Modifier.padding(start = 32.dp, end = 32.dp, bottom = 24.dp))
            }
        }
    }
}

/** One title in the queue: cover, title, source and what is happening ("37 % · noch 12 s", "Wartet", the error in words). */
@Composable
private fun JobRow(job: WebJob) {
    val ink = Ink
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(job.hit.thumbnail, Modifier.size(48.dp), 5.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            Label(job.hit.title, 17f)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                SourceBadge(job.hit.source)
                Label(when (job.state) {
                    WebJob.State.Waiting -> "Wartet"
                    WebJob.State.Failed -> "Fehlgeschlagen"
                    else -> job.note
                }, 13f, color = if (job.state == WebJob.State.Failed) Red else ink.secondary, modifier = Modifier.padding(start = 6.dp))
            }
            // The reason in German; yt-dlp's own line stays in the queue file for questions.
            if (job.state == WebJob.State.Failed) Label(job.note.substringBefore("\n"), 13f, color = ink.secondary, lines = 3)
        }
        WebLoadButton(job.hit)
        if (job.state == WebJob.State.Failed) Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button) { WebDownloads.remove(context, job.id) }
            .semantics { contentDescription = "Aus der Liste nehmen" }, contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Close, ink.secondary, 14.dp) }
    }
}

/** A title of a source in the internet as something to load ("Aus dem Netz"). */
fun Track.asHit(server: MusicServer) = WebHit(path ?: "https://music.youtube.com/watch?v=$id", title, artist, album.ifEmpty { null }, duration,
    server.cover(this, 544))

/** Album/playlist from the internet: the App Store's ↓ in the navigation bar loads all its titles; a ring while they come in. */
@Composable
fun WebListButton(hits: List<WebHit>) {
    val ink = Ink
    val context = LocalContext.current
    val jobs = WebDownloads.jobs.filter { j -> hits.any { it.key == j.hit.key } }
    val done = jobs.count { it.state == WebJob.State.Done }
    val busy = jobs.any { it.state == WebJob.State.Waiting || it.state == WebJob.State.Loading || it.state == WebJob.State.Converting }
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button, enabled = !busy && done < hits.size) { WebDownloads.add(context, hits) }
        .semantics { contentDescription = when { done == hits.size -> "Alle geladen"; busy -> "Wird geladen, $done von ${hits.size}"; else -> "Alle ${hits.size} laden" } },
        contentAlignment = Alignment.Center) {
        when {
            hits.isNotEmpty() && done == hits.size -> SymbolIcon(Symbol.Check, ink.secondary, 18.dp, weight = 2.4f)
            busy -> ProgressRing(done.toFloat() / hits.size.coerceAtLeast(1), ink.tint)
            else -> SymbolIcon(Symbol.Downloaded, ink.tint, 26.dp)
        }
    }
}

/** Below a playlist: what it should have but the server lacks (from its description, MissingNote). LiDio privat offers each title
 *  from the sources – a tap plays the best YouTube Music match, ↓ loads it, "Alle laden" all of them (Olaf 05.10.2026: then I
 *  load the missing ones myself). The public LiDio only lists them. */
fun LazyListScope.missingSection(state: AppState, missing: List<String>) {
    item {
        val context = LocalContext.current
        var asking by remember { mutableStateOf<String?>(null) }
        SectionHeader("Fehlt auf dem Server", if (Variant.PRIVATE) asking ?: "Alle laden" else null) {
            if (asking == null) {
                asking = "Sucht …"
                WebDownloads.addSearched(context, missing.map(MissingNote::wanted)) { done, total ->
                    asking = if (done < total) "Sucht … $done/$total" else "In der Warteschlange"
                }
            }
        }
        Label("${missing.size} Titel sind in dieser Playlist vorgesehen, liegen aber nicht auf dem Server." +
            if (Variant.PRIVATE) " Antippen spielt sie aus dem Netz, ↓ lädt sie." else "",
            13f, color = Ink.secondary, lines = 3, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }
    items(missing, key = { "m$it" }) { line -> MissingRow(state, line) }
}

@Composable
private fun MissingRow(state: AppState, line: String) {
    val ink = Ink
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wanted = remember(line) { MissingNote.wanted(line) }
    var found by remember(line) { mutableStateOf<Track?>(null) }
    var looking by remember(line) { mutableStateOf(false) }
    var none by remember(line) { mutableStateOf(false) }
    val web = remember { Variant.webServer(context) }
    /** The best YouTube Music match, looked for only when wanted (a tap), then remembered. */
    suspend fun find(): Track? = found ?: run {
        val server = web ?: return null
        looking = true
        val t = withContext(Dispatchers.IO) { runCatching { server.search(listOf(wanted.artist, wanted.title).filter { it.isNotEmpty() }.joinToString(" ")).tracks.firstOrNull() }.getOrNull() }
        looking = false; none = t == null; found = t; t
    }
    Row(Modifier.fillMaxWidth().clickable(enabled = web != null, role = Role.Button, onClickLabel = "Aus dem Netz spielen") {
            scope.launch { find()?.let { t -> web?.let { state.playback.play(it, listOf(t)) } } } }
        .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(5.dp)).background(ink.fill.copy(alpha = 0.3f)), contentAlignment = Alignment.Center) {
            found?.let { t -> Cover(web?.cover(t, 120), Modifier.size(48.dp), 5.dp) } ?: SymbolIcon(Symbol.Missing, ink.secondary, 22.dp)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            Label(wanted.title, 17f, color = ink.secondary)
            Label(when { none -> "Bei YouTube Music nicht gefunden"; found != null -> "${found!!.artist} · YouTube Music"; else -> wanted.artist }, 13f, color = ink.secondary)
        }
        if (web != null) when {
            looking -> ProgressRing(null, ink.tint)
            found != null -> WebLoadButton(found!!.asHit(web))
            !none -> Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button) {
                    scope.launch { find()?.let { t -> WebDownloads.add(context, listOf(t.asHit(web))) } } }
                .semantics { contentDescription = "Aus dem Netz laden" }, contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Downloaded, ink.tint, 26.dp) }
        }
    }
}
