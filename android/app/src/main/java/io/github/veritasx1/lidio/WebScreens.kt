package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.graphicsLayer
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
 *  what is available, where it comes from, what is happening right now – and load single titles, not only lists. */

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
fun WebLoadButton(hit: WebHit, state: AppState? = null, playlistId: String? = null, line: String? = null, position: Int? = null) {
    val ink = Ink
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val job = WebDownloads.jobFor(hit.key)
    // Card a984b806: ↓ asks where to – this phone or the own server (LiDio-Lader on the Pi), like an iOS action sheet.
    var asking by remember { mutableStateOf(false) }
    var laderThere by remember { mutableStateOf<Boolean?>(null) }
    val server = Lader.jobs[hit.key]
    // Olaf 11.11.: after "Alle laden" titles still showed ↓ – those the own server had come onto the phone from there, not from the
    // internet, so the internet's queue knew nothing of them. Their row now shows that download (ring, then ✓) like any other.
    val copy = if (job == null) OwnCopy.of(context, hit.key) else null
    if (copy != null) {
        Offline.revision.intValue
        val loading = copy in Offline.live
        if (loading || Index.entry(context, copy) != null) {
            Box(Modifier.size(36.dp).semantics { contentDescription = if (loading) tr("Wird vom Server geladen") else tr("Geladen") }, contentAlignment = Alignment.Center) {
                if (loading) ProgressRing(Offline.live[copy], ink.tint) else SymbolIcon(Symbol.Check, ink.secondary, 18.dp, weight = 2.4f)
            }
            return
        }
    }
    // The phone's own copy comes first (it plays at once); the server's state shows only when there is no phone job.
    if (server != null && job == null) {
        val (st, note) = server
        LaunchedEffect(st) {
            while (state != null && st !in setOf("fertig", "fehler")) {
                kotlinx.coroutines.delay(3000)
                val a = state.account ?: break
                withContext(Dispatchers.IO) { Lader.poll(a, state.address) }
                if (Lader.jobs[hit.key]?.first != st) break
            }
            if (st == "fertig") { Keep.onServer(context, hit.key); state?.generation = (state?.generation ?: 0) + 1 }
        }
        Box(Modifier.size(36.dp).semantics { contentDescription = when (st) { "fertig" -> tr("Auf dem Server"); "fehler" -> tr("Auf den Server laden ging nicht: {note}", "note" to note); else -> tr("Wird auf den Server geladen") } },
            contentAlignment = Alignment.Center) {
            when (st) {
                "fertig" -> SymbolIcon(Symbol.Server, ink.secondary, 18.dp)
                "fehler" -> Label("!", 20f, 700, Red)
                else -> ProgressRing(null, ink.tint)
            }
        }
        return
    }
    if (asking && state != null) MenuSheet(tr("Laden"), hit.title, { asking = false }) {
        MenuRow(tr("Auf dieses Gerät"), Symbol.Downloaded) { asking = false; WebDownloads.add(context, listOf(hit)) }
        val ok = laderThere == true
        ListRow(if (playlistId != null) tr("Auf den Server – in diese Playlist") else tr("Auf den Server"),
            if (ok) tr("In deine Mediathek auf dem Server") else if (laderThere == null) tr("Prüft …") else tr("Braucht den LiDio-Lader auf dem Pi"),
            separator = false, height = 60.dp, titleColor = if (ok) ink.label else ink.tertiary,
            onClick = if (!ok) null else ({
                asking = false
                val a = state.account ?: return@ListRow
                scope.launch {
                    val err = withContext(Dispatchers.IO) { runCatching { Lader.load(a, state.address, hit, playlistId, line, position) }.exceptionOrNull() }
                    if (err != null) state.notice = err.message ?: tr("Der Lader hat abgelehnt.")
                }
            }), trailing = { SymbolIcon(Symbol.Server, if (ok) ink.label else ink.tertiary, 20.dp) })
        LaunchedEffect(Unit) { laderThere = withContext(Dispatchers.IO) { Lader.available(state.account, state.address) } }
    }
    val description = when (job?.state) {
        null -> tr("Laden"); WebJob.State.Waiting -> if (WebDownloads.waitsForWifi) tr("Wartet auf WLAN – antippen bricht ab") else tr("Wartet – antippen bricht ab"); WebJob.State.Loading -> tr("Wird geladen – antippen bricht ab")
        WebJob.State.Converting -> tr("Wird umgewandelt"); WebJob.State.Done -> tr("Geladen")
        WebJob.State.Failed -> tr("Fehlgeschlagen: {why} – erneut versuchen", "why" to job.note.substringBefore("\n").ifBlank { tr("Unbekannter Fehler") })
    }
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button) {
        when (job?.state) {
            // Olaf 05.10.2026: ↓ loads onto the phone at once – no question; the own server fetches it quietly in the
            // background when the LiDio-Lader is there (a slow server never keeps the music waiting).
            null -> {
                WebDownloads.add(context, listOf(hit))
                val a = state?.account
                if (Variant.PRIVATE && a != null) scope.launch(Dispatchers.IO) {
                    runCatching { if (Lader.available(a, state.address)) Lader.load(a, state.address, hit, playlistId, line, position) }
                        // Card 7817570f: a failed hand-over was swallowed – now it says so (the phone's copy loads all the same).
                        .onFailure { e -> android.os.Handler(android.os.Looper.getMainLooper()).post { state.notice = tr("Auf den Server laden ging nicht: {why}", "why" to (e.message ?: tr("Unbekannter Fehler"))) } }
                }
            }
            // Card f4b437b7: the "!" says why before it tries again.
            WebJob.State.Failed -> {
                val why = job.note.substringBefore("\n").ifBlank { tr("Unbekannter Fehler") }
                state?.notice = tr("{why} – wird erneut versucht.", "why" to why)
                WebDownloads.retry(context, job.id)
            }
            WebJob.State.Waiting, WebJob.State.Loading -> WebDownloads.remove(context, job.id, deleteFile = true)
            else -> {}
        }
    }.semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        when (job?.state) {
            null -> SymbolIcon(Symbol.Downloaded, LiRed, 26.dp)
            WebJob.State.Done -> SymbolIcon(Symbol.Check, ink.secondary, 18.dp, weight = 2.4f)
            WebJob.State.Failed -> Label("!", 20f, 700, Red)
            WebJob.State.Waiting -> WaitingRing()
            // Card f09acde5: three phases – the address (spinning), the file (filling), saving (full).
            WebJob.State.Converting -> ProgressRing(1f, ink.tint)
            else -> ProgressRing(WebDownloads.progress[job.id], ink.tint)
        }
    }
}

/** A ring like iOS's: grey track, tint arc for the progress (none = waiting/converting), a small stop square in the middle. */
@Composable
fun ProgressRing(progress: Float?, color: Color, size: androidx.compose.ui.unit.Dp = 26.dp) {
    val ink = Ink
    // No number yet (starting, converting): a short arc going round – like the App Store's "preparing".
    val spin = if (progress == null || progress <= 0f) androidx.compose.animation.core.rememberInfiniteTransition(label = "Ring").animateFloat(0f, 360f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing)), label = "Drehung").value else 0f
    Canvas(Modifier.size(size)) {
        val w = 2.5.dp.toPx()
        val r = Size(this.size.width - w, this.size.height - w)
        // Card 1092956d: the track in the ring's own colour, faint – on a coloured album page ink.fill was as light as the
        // arc, and the progress could not be seen.
        drawArc(color.copy(alpha = 0.22f), 0f, 360f, false, Offset(w / 2, w / 2), r, style = Stroke(w))
        if (progress != null && progress > 0f) drawArc(color, -90f, 360f * progress.coerceIn(0f, 1f), false, Offset(w / 2, w / 2), r, style = Stroke(w, cap = StrokeCap.Round))
        else drawArc(color, -90f + spin, 60f, false, Offset(w / 2, w / 2), r, style = Stroke(w, cap = StrokeCap.Round))
        val s = this.size.width * 0.3f
        drawRect(color, Offset((this.size.width - s) / 2, (this.size.height - s) / 2), Size(s, s))
    }
}

/** Waiting in line: a grey dotted circle, still – the App Store's "waiting" (card 2aaf09ce). */
@Composable
fun WaitingRing(size: androidx.compose.ui.unit.Dp = 26.dp) {
    val ink = Ink
    Canvas(Modifier.size(size).semantics { contentDescription = tr("Wartet") }) {
        val w = 2.dp.toPx()
        val r = Size(this.size.width - w, this.size.height - w)
        drawArc(ink.secondary, 0f, 360f, false, Offset(w / 2, w / 2), r,
            style = Stroke(w, cap = StrokeCap.Round, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(w * 0.1f, w * 2.2f))))
    }
}

@Composable
fun WebHitRow(hit: WebHit, showSource: Boolean = true) {
    val ink = Ink
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = tr("Laden")) {
            if (WebDownloads.jobFor(hit.key).let { it == null || it.state == WebJob.State.Failed }) WebDownloads.add(context, listOf(hit)) }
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

/** "Im Netz" with a site or a link (the loader): every title plays at once – streamed, like Apple Music – and loads
 *  only with ↓ (card 6c9ba022: listen first, so nothing fills the phone or the server by mistake). */
fun LazyListScope.webSearch(state: AppState, asked: String, source: WebSource, results: Load<Pair<String, List<WebHit>>>, retry: () -> Unit) {
    if (asked.isEmpty()) {
        item {
            Label(Variant.text("netz-hinweis"),
                15f, color = Ink.secondary, lines = 6, modifier = Modifier.padding(16.dp))
        }
        return
    }
    loading(results, retry) { (title, hits) ->
        if (hits.isEmpty()) item { Label(tr("Bei {if} nichts zu „{asked}“.", "if" to (if (isLink(asked)) "diesem Link" else source.label), "asked" to asked), 17f, color = Ink.secondary, modifier = Modifier.padding(16.dp)) }
        else if (isLink(asked) && hits.size > 1) item {
            val context = LocalContext.current
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Label(title, 22f, 700, lines = 2)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    SourceBadge(hits.first().source)
                    Label(tr("{size} Titel", "size" to hits.size), 13f, color = Ink.secondary, modifier = Modifier.padding(start = 8.dp))
                }
                val open = hits.filter { h -> WebDownloads.jobFor(h.key).let { it == null || it.state == WebJob.State.Failed } }
                Capsule(Symbol.Downloaded, if (open.isEmpty()) tr("Alle in der Warteschlange") else tr("Alle {size} laden", "size" to open.size), Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    WebDownloads.add(context, open)
                }
            }
        }
        else item {
            Label(tr("Gefunden bei {if}. Antippen spielt, ↓ lädt.", "if" to (if (isLink(asked)) hits.first().source.label else source.label)),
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
    // Card bbf4542d: the old list stays while the folder is read again (it was empty for a moment – the page jumped up), and a
    // removed title goes at once, the rows below moving up in place.
    val (load, _) = rememberCachedLoad("aus-dem-netz", generation) { library.scan(); library.tracks(10000).sortedByDescending { java.io.File(android.net.Uri.parse(it.path).path ?: "").lastModified() } }
    val gone = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    var version by remember { mutableStateOf<String?>(null) }
    var updating by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { version = withContext(Dispatchers.IO) { runCatching { engine.version() }.getOrNull() } }
    val open = WebDownloads.jobs.filter { it.state != WebJob.State.Done }
    val done = WebDownloads.jobs.count { it.state == WebJob.State.Done }
    var askAll by remember { mutableStateOf(false) }
    if (askAll) load.value.orEmpty().let { all ->
        Ask(tr("Alle {count} geladenen Titel entfernen?", "count" to all.size), tr("Sie werden von diesem Telefon gelöscht. Im Netz bleiben sie und lassen sich wieder laden."),
            tr("Alle entfernen"), onYes = { askAll = false; WebDownloads.delete(context, all.mapNotNull(WebDownloads::fileOf)) }, onNo = { askAll = false })
    }
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle(tr("Aus dem Netz"), topInset = false)
            if (open.isNotEmpty() || done > 0) item { SectionHeader("Downloads", if (done > 0) tr("Fertige ausblenden") else null) { WebDownloads.clearDone(context) } }
            items(open, key = { "j" + it.id }) { job -> JobRow(job) }
            if (open.isEmpty() && done > 0) item {
                Label(tr("Alles geladen."), 15f, color = ink.secondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            val tracks = load.value.orEmpty().filter { it.id !in gone }
            // Card ebe507ed: like iOS, what is loaded can go again – each title (menu, swipe left) or all at once, after asking.
            item { SectionHeader(tr("Geladen"), if (tracks.isNotEmpty()) tr("Alle entfernen") else null) { askAll = true } }
            if (tracks.isEmpty() && !load.loading) item {
                Label(Variant.text("netz-leer"),
                    15f, color = ink.secondary, lines = 4, modifier = Modifier.padding(horizontal = 16.dp))
            } else if (tracks.isNotEmpty()) item { PlayButtons(state, library, tracks) }
            itemsIndexed(tracks, key = { _, t -> "t" + t.id }) { i, track ->
                val file = WebDownloads.fileOf(track)
                TrackRow(state, library, track, subtitle = listOf(track.artist, track.album).filter { it.isNotEmpty() }.joinToString(" · "),
                    remove = file?.let { f -> tr("Download entfernen") to {
                        gone += track.id
                        WebDownloads.delete(context, listOf(f)); state.notice = tr("„{title}“ ist nicht mehr auf diesem Telefon.", "title" to track.title) } }) {
                    state.playback.play(library, tracks, i) }
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 24.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                    ListRow(Variant.text("lader"), version ?: "…", height = 56.dp, trailing = {
                        Label(if (updating) tr("Wird aktualisiert …") else "Aktualisieren", 17f, color = ink.tint, modifier = Modifier.clickable(role = Role.Button, enabled = !updating) {
                            updating = true
                            scope.launch { version = withContext(Dispatchers.IO) { runCatching { engine.update() }.getOrElse { tr("Aktualisieren ging nicht") } }; updating = false }
                        })
                    })
                    ListRow("Speicherort", WebDownloads.folder(context).absolutePath.substringAfter("/Android/").let { tr("Android/{it}", "it" to it) }, height = 56.dp, separator = false)
                }
                Label(tr("Nur für den privaten Gebrauch. Die Seiten ändern sich oft – geht etwas nicht mehr, hilft meist „Aktualisieren“."),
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
                    WebJob.State.Waiting -> if (WebDownloads.waitsForWifi) tr("Wartet auf WLAN") else tr("Wartet")
                    WebJob.State.Failed -> "Fehlgeschlagen"
                    else -> WebDownloads.progress[job.id].let { WebDownloads.noteOf(job) }
                }, 13f, color = if (job.state == WebJob.State.Failed) Red else ink.secondary, modifier = Modifier.padding(start = 6.dp))
            }
            // The reason in German; the loader's own line stays in the queue file for questions.
            if (job.state == WebJob.State.Failed) Label(job.note.substringBefore("\n"), 13f, color = ink.secondary, lines = 3)
        }
        WebLoadButton(job.hit)
        if (job.state == WebJob.State.Failed) Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button) { WebDownloads.remove(context, job.id) }
            .semantics { contentDescription = tr("Aus der Liste nehmen") }, contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Close, ink.secondary, 14.dp) }
    }
}

/** A title of a source in the internet as something to load ("Aus dem Netz"). */
fun Track.asHit(server: MusicServer) = WebHit(path ?: Variant.watch(id), title, artist, album.ifEmpty { null }, duration,
    server.cover(this, 544))

/** Album/playlist from the internet: the App Store's ↓ in the navigation bar loads all its titles; a ring while they come in. */
@Composable
fun WebListButton(hits: List<WebHit>, state: AppState? = null, playlist: String? = null, cover: String? = null,
                  /** Card 3130d2bc (Olaf: „Alle laden“ on Leaf Dog – Photosynthesis landed on the phone, not on the server): an
                   *  album offers the same choice as a playlist – phone, or the server, where it comes as this album. */
                  album: Album? = null) {
    val ink = Ink
    val context = LocalContext.current
    val jobs = hits.mapNotNull { WebDownloads.jobFor(it.key) }
    val done = jobs.count { it.state == WebJob.State.Done }
    val busy = jobs.any { it.state == WebJob.State.Waiting || it.state == WebJob.State.Loading || it.state == WebJob.State.Converting }
    val name = playlist ?: album?.title
    val search = name?.let { ListToServer.searching[it] }
    // Olaf 05.10.2026: a list that is loading can be stopped – a tap asks, like the server lists' button.
    var asking by remember { mutableStateOf(false) }
    if (asking) Ask(tr("Laden abbrechen?"), tr("Was schon geladen ist, bleibt auf dem Telefon."), tr("Laden stoppen"), onYes = {
        asking = false
        // Waiting ones first, so the loader doesn't pick up the next title while the running one is stopped.
        val open = jobs.filter { it.state != WebJob.State.Done && it.state != WebJob.State.Failed }
        open.sortedBy { if (it.state == WebJob.State.Waiting) 0 else 1 }.forEach { WebDownloads.remove(context, it.id, deleteFile = true) }
    }, onNo = { asking = false })
    // Card 55744d14 (Olaf 06.10.2026): a playlist from the internet can come along as a playlist on the own server – switch on
    // by default. Only where the own server can take it (Emby/Jellyfin with the LiDio-Lader).
    val account = state?.account
    val canServer = name != null && Variant.PRIVATE && account != null && (account.kind == ServerKind.Emby || account.kind == ServerKind.Jellyfin)
    var choosing by remember { mutableStateOf(false) }
    // Card 492deb31: "Nur über WLAN laden" is on from the start – on mobile data the server's titles waited silently. Off WLAN the
    // sheet says so and lets them come over mobile data now (the same switch as in the settings).
    val settings = remember { Settings(context) }
    val waitsForWifi = choosing && settings.wifiOnly && !settings.unmetered()
    var mobile by remember { mutableStateOf(false) }
    // Card baed7aed (Olaf 10.11.: „eigenen knopf“): Michelle tapped „Alle 5 laden“ believing it loads onto the phone only, and the
    // playlist and its titles landed on the server. Now two buttons: onto the phone only (what the server has comes from there, the
    // rest from the internet – nothing changes on the server), and the server's own one: playlist in this order with picture, the
    // missing titles into the library through the LiDio-Lader.
    val albumHits = if (album != null) hits.map { it.copy(album = album.title) } else hits
    if (choosing && state != null && name != null) MenuSheet(tr("Laden"), name, { choosing = false }) {
        if (waitsForWifi) ListRow(tr("Auch über Mobilfunk laden"), tr("Sonst wartet es auf WLAN"), height = 60.dp,
            trailing = { IosSwitch(mobile, tr("Auch über Mobilfunk laden")) { mobile = it } })
        MenuRow(tr("Alle {size} aufs Telefon laden", "size" to hits.size), Symbol.Downloaded) {
            choosing = false
            if (waitsForWifi && mobile) Offline.allowMobile(context)
            ListToServer.start(context, state, name, cover, albumHits, toServer = false)
        }
        MenuRow(if (album != null) tr("Auf den Server laden") else tr("Auf den Server übernehmen"), Symbol.Server, last = true) {
            choosing = false
            if (waitsForWifi && mobile) Offline.allowMobile(context)
            ListToServer.start(context, state, name, cover, albumHits, toServer = true, asPlaylist = album == null, albumArtist = album?.artist)
        }
        Label(if (album != null) tr("„Auf den Server laden“ holt die Titel, die dein Server noch nicht hat, über den LiDio-Lader als Album „{album}“ in deine Mediathek – und aufs Telefon.", "album" to album.title)
            else tr("„Auf den Server übernehmen“ legt die Playlist in dieser Reihenfolge und mit Bild auf deinem Server an und lädt fehlende Titel über den LiDio-Lader in deine Mediathek – und aufs Telefon."),
            13f, color = Ink.secondary, lines = 10, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
    }
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button, enabled = search == null && (busy || done < hits.size)) {
        if (busy) asking = true else if (canServer) choosing = true else WebDownloads.add(context, hits) }
        .semantics { contentDescription = when { search != null -> tr("Sucht die Titel auf deinem Server …"); done == hits.size -> tr("Alle geladen"); busy -> tr("Wird geladen, {done} von {size} – antippen bricht ab", "done" to done, "size" to hits.size); else -> tr("Alle {size} laden", "size" to hits.size) } },
        contentAlignment = Alignment.Center) {
        when {
            search != null -> ProgressRing(search.first.toFloat() / search.second.coerceAtLeast(1), ink.tint)
            hits.isNotEmpty() && done == hits.size -> SymbolIcon(Symbol.Check, ink.secondary, 18.dp, weight = 2.4f)
            busy -> ProgressRing(done.toFloat() / hits.size.coerceAtLeast(1), ink.tint)
            else -> SymbolIcon(Symbol.Downloaded, LiRed, 26.dp)
        }
    }
}

/** Card 55744d14: a whole playlist from the internet onto the phone and the own server, optionally as a playlist there. What the
 *  server has comes from the server (no second copy); what it lacks comes from the internet onto the phone and – through the
 *  LiDio-Lader – into the library, at its place in the new playlist. Runs in the background; short notes at the top. */
/** Card ff0a17f0 (Olaf: "vorhandene verweisen trotzdem auf YouTube statt auf den server … too sweet ist definitiv schon auf dem
 *  Server gewesen"): a playlist from the internet is looked up on the own server as soon as it is opened – once per title and run,
 *  in the background, like "Alle laden" does. What the server has plays from the server, and its row's server symbol turns red
 *  (card 5f02495f); what it lacks stays the internet's. Kept for the run only – the server may get a title any time. */
object OwnMatches {
    private val scope = kotlinx.coroutines.MainScope()
    /** Internet key → the own server's title; a key in [checked] without an entry here: the server does not have it. */
    val found = androidx.compose.runtime.mutableStateMapOf<String, Track>()
    val checked = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()
    @Volatile var own: Pair<String, MusicServer>? = null
    private val running = mutableSetOf<String>()

    fun ownServer(state: AppState): MusicServer? {
        val account = state.account ?: return null
        if (!Variant.PRIVATE || account.kind == ServerKind.Web || account.kind == ServerKind.Local) return null
        own?.let { (id, server) -> if (id == account.id) return server }
        return state.serverFor(account.copy(address = state.address.ifEmpty { account.address })).also { own = account.id to it }
    }

    fun check(state: AppState, web: MusicServer, tracks: List<Track>) {
        val hits = tracks.map { it.asHit(web) }.filter { it.key !in checked }
        val batch = hits.joinToString("|") { it.key }.hashCode().toString()
        if (hits.isEmpty() || state.account == null || !synchronized(running) { running.add(batch) }) return
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        scope.launch(Dispatchers.IO) {
            runCatching {
                val own = ownServer(state) ?: return@runCatching
                // Quiet, in the background: two at a time – nobody waits for it, and the server is a small Pi.
                Matcher.run(own, hits.map { Wanted(it.title, it.artist, it.album ?: "", it.duration) }, parallel = 2, each = { i, r ->
                    val track = r.track?.takeIf { r.match == Match.Found }
                    main.post { if (track != null) found[hits[i].key] = track; checked[hits[i].key] = true }
                })
            }
            synchronized(running) { running.remove(batch) }
        }
    }

    private val waiting = java.util.LinkedHashMap<String, Track>()
    private var gathering = false

    /** Card b226dc81 (Michelle: under Neu → Top-Titel and in the search the server was grey though nobody had looked – it read
     *  „nicht geprüft“ but looked like „fehlt“): every internet row that shows asks once; rows that come within 0.3 s go
     *  together, like a playlist (ff0a17f0). */
    fun want(state: AppState, web: MusicServer, track: Track) {
        val key = track.asHit(web).key
        if (key in checked) return
        synchronized(waiting) { waiting[key] = track; if (gathering) return; gathering = true }
        scope.launch {
            kotlinx.coroutines.delay(300)
            val batch = synchronized(waiting) { waiting.values.toList().also { waiting.clear(); gathering = false } }
            check(state, web, batch)
        }
    }

    /** The playlist as it plays: the server's copy where there is one, else the internet's (with its address, so the player
     *  streams it from the internet inside the server's queue). Null: nothing is on the server – play it as it is. */
    fun queue(state: AppState, web: MusicServer, tracks: List<Track>): Pair<MusicServer, List<Track>>? {
        val own = own?.second?.takeIf { own?.first == state.account?.id } ?: return null
        if (tracks.none { it.asHit(web).key in found }) return null
        return own to tracks.map { t -> found[t.asHit(web).key] ?: t.copy(path = t.path ?: t.asHit(web).url) }
    }
}

/** A title from the internet that came onto the phone from the own server instead: its download's key, per internet key. */
object OwnCopy {
    private fun prefs(context: android.content.Context) = context.getSharedPreferences("eigene-kopie", android.content.Context.MODE_PRIVATE)
    fun remember(context: android.content.Context, webKey: String, downloadKey: String) { prefs(context).edit().putString(webKey, downloadKey).apply() }
    fun of(context: android.content.Context, webKey: String): String? = prefs(context).getString(webKey, null)
}

object ListToServer {
    private val scope = kotlinx.coroutines.MainScope()
    /** Card 492deb31: the playlists whose titles are being looked up on the server – titles checked, of all – for the ↓ ring. */
    val searching = androidx.compose.runtime.mutableStateMapOf<String, Pair<Int, Int>>()

    /** [toServer] false: only onto the phone – the server is only asked what it has, nothing is made or loaded there (card baed7aed). */
    fun start(context: android.content.Context, state: AppState, name: String, cover: String?, hits: List<WebHit>, toServer: Boolean,
              /** false: an album (card 3130d2bc) – no playlist on the server, the titles come as that album. */
              asPlaylist: Boolean = toServer, albumArtist: String? = null) {
        val account = state.account ?: return
        if (name in searching) return
        state.notice = tr("Sucht die Titel auf deinem Server …")
        searching[name] = 0 to hits.size
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching {
                    val address = state.address.ifEmpty { account.address }
                    val own = state.serverFor(account.copy(address = address))
                    // Card 492deb31: each title starts loading as soon as it is checked – on the phone the server's copy of what it
                    // has, the internet's of the rest – so the rows show their rings at once instead of after the whole search.
                    val results = Matcher.run(own, hits.map { Wanted(it.title, it.artist, it.album ?: "", it.duration) },
                        progress = { n -> main.post { if (name in searching) searching[name] = n to hits.size } }) { i, r ->
                        val track = r.track?.takeIf { r.match == Match.Found }
                        if (track != null) { OwnCopy.remember(context, hits[i].key, Offline.downloadKey(account.id, track)); Offline.download(context, account.id, own, listOf(track)) }
                        else WebDownloads.add(context, listOf(hits[i]))
                    }
                    val found = results.mapIndexedNotNull { i, r -> r.track?.takeIf { r.match == Match.Found }?.let { i to it } }
                    val missing = hits.indices.filter { i -> found.none { it.first == i } }
                    val lader = toServer && Lader.available(account, address)
                    var made: Playlist? = null
                    // Card 492deb31: started again (Olaf tapped more than once) – the playlist that is there already stays the only one.
                    val there = asPlaylist && runCatching { own.playlists().any { Matcher.normal(it.name) == Matcher.normal(name) } }.getOrDefault(false)
                    if (asPlaylist && !there) {
                        made = own.createPlaylist(name, found.map { it.second })
                        val lines = missing.map { i -> "${i + 1} · ${hits[i].artist} – ${hits[i].title}" }
                        if (lines.isNotEmpty()) own.noteMissing(made.id, lines)
                        cover?.let { url -> runCatching { java.net.URL(url).openStream().use { it.readBytes() } }.getOrNull()?.let { own.setPlaylistCover(made.id, it) } }
                    }
                    // The missing ones into the library – in ascending order, so each lands at its place in the playlist.
                    if (lader) missing.forEach { i ->
                        val line = "${i + 1} · ${hits[i].artist} – ${hits[i].title}"
                        runCatching { Lader.load(account, address, hits[i], made?.id, if (made != null) line else null, if (made != null) i + 1 else null,
                            albumArtist = albumArtist, track = if (!asPlaylist) i + 1 else null) }
                    }
                    // Card 492deb31: "Nur über WLAN laden" holds the internet's titles as well, so all of them wait.
                    val waiting = !WebDownloads.mayLoad(context)
                    withContext(Dispatchers.Main) {
                        state.notice = (if (made != null) tr("„{name}“ auf dem Server angelegt", "name" to name) + " – "
                            else if (there) tr("„{name}“ gibt es auf dem Server schon", "name" to name) + " – " else "") +
                            tr("{found} vom Server, {missing} aus dem Netz", "found" to found.size, "missing" to missing.size) +
                            (if (toServer && missing.isNotEmpty() && !lader) tr(" (der Server lädt nichts nach – kein LiDio-Lader)") else "") +
                            if (waiting) tr(" – wartet auf WLAN") else ""
                        state.generation++
                    }
                }.exceptionOrNull()
            }
            searching.remove(name)
            if (error != null) state.notice = error.message ?: tr("Laden ging nicht.")
        }
    }
}

/** The playlist's titles with the missing ones put back in their places (line "12 · …" = 12th); lines without a place at the end. */
fun withMissing(tracks: List<Track>, missing: List<String>): List<Any> {
    val out = tracks.toMutableList<Any>()
    missing.mapNotNull { l -> MissingNote.position(l)?.let { it to l } }.sortedBy { it.first }
        .forEach { (pos, l) -> out.add((pos - 1).coerceIn(0, out.size), l) }
    out.addAll(missing.filter { MissingNote.position(it) == null })
    return out
}

/** Found once, kept: the best web title for a missing line (cover, length, address), on the phone (card 02ec07ef). */
object MissingHits {
    private val memory = java.util.concurrent.ConcurrentHashMap<String, Track>()
    private val none = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private fun file(context: android.content.Context) = java.io.File(java.io.File(context.filesDir, "netz").apply { mkdirs() }, "treffer.json")
    @Volatile private var loaded = false
    @Synchronized private fun load(context: android.content.Context) {
        if (loaded) return
        loaded = true
        runCatching { org.json.JSONObject(file(context).readText()).let { j -> j.keys().forEach { k -> memory[k] = Index.decode(j.getJSONObject(k)).copy(path = j.getJSONObject(k).str("path")) } } }
    }
    @Synchronized private fun save(context: android.content.Context) {
        val j = org.json.JSONObject(); memory.forEach { (k, t) -> j.put(k, Index.encode(t).put("path", t.path)) }
        runCatching { file(context).writeText(j.toString()) }
    }
    fun known(context: android.content.Context, line: String): Track? { load(context); return memory[MissingNote.label(line)] }
    fun nothing(line: String) = MissingNote.label(line) in none
    /** A title already known from the source (an album's list): no search needed. */
    fun remember(context: android.content.Context, line: String, track: Track) {
        load(context); if (memory.put(MissingNote.label(line), track) == null) save(context)
    }
    /** Blocking: looks the title up at the music source (only where the variant has one). */
    fun find(context: android.content.Context, line: String): Track? {
        known(context, line)?.let { return it }
        val server = Variant.webServer(context) ?: return null
        val w = MissingNote.wanted(line)
        val t = runCatching { server.search(listOf(w.artist, w.title).filter { it.isNotEmpty() }.joinToString(" ")).tracks.firstOrNull() }.getOrNull()
            // Card 2957450e (Olaf: „nicht das echte Cover“): the album's own cover where Deezer knows it, YouTube's picture only else.
            ?.let { found -> RealCover.find(w.artist.ifEmpty { found.artist }, found.title, found.album)?.let { found.copy(artUrl = it) } ?: found }
        if (t == null) none += MissingNote.label(line) else { memory[MissingNote.label(line)] = t; save(context) }
        return t
    }
}

/** Card c569f2c1 (Olaf 06.10.2026: "die fehlenden Lieder müssen gelistet werden und zum download angeboten werden"):
 *  LiDio privat looks the album up at its music source; what the own server lacks of it stands grey at its place, like the
 *  missing titles of a playlist ("3 · Interpret – Titel"). The source's own titles are remembered, so cover and length are
 *  there at once and a tap plays exactly that version. Kept per album for the session. */
object AlbumGaps {
    /** What the server lacks ("3 · Interpret – Titel") and every title's place on the album (normalised title → 1, 2, …) –
     *  titles the LiDio-Lader brought have no track number, the order comes from the source then. */
    data class Gaps(val missing: List<String> = emptyList(), val order: Map<String, Int> = emptyMap())
    private val memory = java.util.concurrent.ConcurrentHashMap<String, Gaps>()

    /** Blocking. Empty when the variant has no music source, the album isn't found there, or nothing is missing. */
    fun find(context: android.content.Context, server: MusicServer, album: Album, tracks: List<Track>): Gaps {
        if (server.kind == ServerKind.Web || album.title.isBlank()) return Gaps()
        val cacheKey = "${album.id}:${tracks.size}"
        memory[cacheKey]?.let { return it }
        val web = Variant.webServer(context) ?: return Gaps()
        val artist = album.artist.ifBlank { tracks.firstOrNull()?.artist ?: "" }
        val title = Matcher.normal(album.title)
        val match = runCatching { web.search("$artist ${album.title}").albums }.getOrDefault(emptyList())
            .filter { Matcher.similar(it.title, album.title) >= 0.85 || (title.length >= 4 && Matcher.normal(it.title).startsWith(title)) }
            .maxByOrNull { Matcher.similar(it.title, album.title) + Matcher.artistScore(artist, it.artist) }
            ?.takeIf { Matcher.artistScore(artist, it.artist) >= 0.5 } ?: return Gaps().also { memory[cacheKey] = it }
        val online = runCatching { web.album(match.id).second }.getOrDefault(emptyList())
        val found = present(online, tracks)
        val missing = online.withIndex().filter { (i, _) -> i !in found }
            .map { (i, t) -> "${i + 1} · ${t.artist.ifBlank { artist }} – ${t.title}" to t }
        missing.forEach { (line, t) -> MissingHits.remember(context, line, t) }
        // The server's file may lack the source's addition ("Dangerous" for "Dangerous (Immortal Version)") – its place
        // then comes from the core title.
        val order = online.withIndex().reversed().flatMap { (i, t) -> cores(t.title).map { "core:$it" to i + 1 } }.toMap() +
            online.withIndex().associate { (i, t) -> Matcher.normal(t.title) to i + 1 }
        return Gaps(missing.map { it.first }, order).also { memory[cacheKey] = it }
    }

    /** Card ca190b71: the title without additions in brackets, after " - " or "feat." ("(Immortal Version)",
     *  "[Remastered]") – source and server often name the same recording differently. */
    fun core(title: String): String = Matcher.normal(title
        .replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "")
        .replace(Regex("""\s+-\s+.*$"""), "")
        .replace(Regex("""\s+(feat\.?|ft\.?|featuring)\s.*$""", RegexOption.IGNORE_CASE), ""))

    /** Card ca190b71 (Michelle 13.10.): brackets can hold the title itself – "The Mime Segment: (I Like) [the Way You Love Me / …]
     *  [Immortal Version]" against the file "The Mime Segment: (I Like) the Way You Love Me / …". So besides [core] the title
     *  with only its last bracket at the end taken off, the other brackets' words kept. */
    fun cores(title: String): Set<String> =
        setOf(core(title), Matcher.normal(title.replace(Regex("""\s*[(\[][^)\]]*[)\]]\s*$"""), ""))).filter { it.isNotEmpty() }.toSet()

    /** Which of the source's titles (by index) the server has. Each server file counts once: first the same title, then
     *  the same core title when track number or length (±2 s) agree, or neither is known – so an album holding both
     *  "Dangerous" and "Dangerous (Remix)" still shows the one the server lacks. */
    fun present(online: List<Track>, tracks: List<Track>): Set<Int> {
        val free = tracks.toMutableList()
        val found = mutableSetOf<Int>()
        fun take(i: Int, pick: (Track) -> Boolean) { if (i !in found) free.firstOrNull(pick)?.let { free.remove(it); found += i } }
        online.forEachIndexed { i, t -> take(i) { Matcher.normal(it.title) == Matcher.normal(t.title) } }
        online.forEachIndexed { i, t -> take(i) { Matcher.similar(it.title, t.title) >= 0.9 } }
        online.forEachIndexed { i, t ->
            val c = cores(t.title)
            take(i) { h ->
                val numbers = h.number != null && t.number != null
                val lengths = h.duration > 0 && t.duration > 0
                cores(h.title).any { it in c } && ((numbers && h.number == t.number) ||
                    (lengths && kotlin.math.abs(h.duration - t.duration) <= 2) || (!numbers && !lengths))
            }
        }
        return found
    }

    /** The server's titles in the album's order: their own number first, else their place at the source. */
    fun sorted(tracks: List<Track>, order: Map<String, Int>): List<Track> =
        if (order.isEmpty() || tracks.all { it.number != null }) tracks
        else tracks.withIndex().sortedBy { (i, t) -> order[Matcher.normal(t.title)] ?: cores(t.title).firstNotNullOfOrNull { order["core:$it"] } ?: t.number ?: (1000 + i) }.map { it.value }
}

/** Above the playlist when titles are missing: how many, and (LiDio privat) "Alle laden". */
@Composable
fun MissingHeader(state: AppState, missing: List<String>,
                  /** Card 3130d2bc (Olaf: „der hinweis … sollte dann auch dem knopf entsprechen“): the button loads what the line says
                   *  is missing onto the server – into this playlist at its place, or into this album with its number. */
                  playlistId: String? = null, album: Album? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf<String?>(null) }
    // Covers and lengths of the missing titles come in at once, one after the other, in the background (card 02ec07ef).
    LaunchedEffect(missing) {
        if (Variant.PRIVATE) missing.forEach { line ->
            if (MissingHits.known(context, line) == null) { withContext(Dispatchers.IO) { MissingHits.find(context, line) }; MissingTick.value.intValue++ }
        }
    }
    // Whether the own server can take them (Emby/Jellyfin with the LiDio-Lader) – else the button says honestly: onto the phone.
    val account = state.account
    var lader by remember(account?.id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(account?.id, state.address) {
        lader = if (!Variant.PRIVATE || account == null || (account.kind != ServerKind.Emby && account.kind != ServerKind.Jellyfin)) false
            else withContext(Dispatchers.IO) { runCatching { Lader.available(account, state.address) }.getOrDefault(false) }
    }
    val toServer = lader == true
    val web = remember { Variant.webServer(context) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Label("${missing.size} " + (if (missing.size == 1) tr("Titel fehlt") else tr("Titel fehlen")) + tr(" auf dem Server") +
            if (!Variant.PRIVATE) tr(" – grau") else if (toServer) tr(" – Server grau, mit ↓ zum Laden") else tr(" – grau, mit ↓ aufs Telefon"),
            13f, color = Ink.secondary, lines = 2, modifier = Modifier.weight(1f))
        // Michelle 11.11.: "In der Warteschlange" stayed for good – once queued, the label follows the jobs themselves.
        val shown = if (asking != QUEUED) asking ?: (if (toServer) tr("Alle auf den Server") else tr("Alle aufs Telefon")) else {
            WebDownloads.jobs; Offline.revision.intValue
            val keys = missing.mapNotNull { MissingHits.known(context, it) }.map { t -> Variant.key(t.path ?: Variant.watch(t.id)) }
            val done = if (toServer) keys.count { Lader.jobs[it]?.first == "fertig" } else keys.count { WebDownloads.jobFor(it)?.state == WebJob.State.Done }
            if (keys.isNotEmpty() && done == keys.size) (if (toServer) tr("Auf dem Server") else tr("Geladen"))
            else if (toServer) tr("{done} von {total} auf dem Server", "done" to done, "total" to missing.size)
            else tr("{done} von {total} geladen", "done" to done, "total" to missing.size)
        }
        if (Variant.PRIVATE && lader != null) Label(shown, 15f, 400, LiRed, Modifier.clickable(role = Role.Button, enabled = asking == null) {
            asking = tr("Sucht …")
            if (!toServer) {
                WebDownloads.addSearched(context, missing.map(MissingNote::wanted)) { done, total -> asking = if (done < total) "$done/$total" else QUEUED }
                return@clickable
            }
            val a = account ?: return@clickable
            val address = state.address.ifEmpty { a.address }
            scope.launch {
                var failed: Throwable? = null
                missing.forEachIndexed { i, line ->
                    withContext(Dispatchers.IO) {
                        val t = MissingHits.known(context, line) ?: MissingHits.find(context, line)
                        val w = web
                        if (t != null && w != null) {
                            val hit = t.asHit(w).let { h -> if (album != null) h.copy(album = album.title) else h }
                            val place = MissingNote.position(line)
                            runCatching { Lader.load(a, address, hit, playlistId, line, if (playlistId != null) place else null,
                                albumArtist = album?.artist, track = if (album != null) place else null) }.onFailure { failed = it }
                        }
                    }
                    asking = "${i + 1}/${missing.size}"
                }
                Lader.app?.let { Lader.followJobs(it, a, address) }
                asking = QUEUED
                state.notice = failed?.let { tr("Auf den Server laden ging nicht: {why}", "why" to (it.message ?: tr("Unbekannter Fehler"))) }
                    ?: io.github.veritasx1.lidio.i18n.trn("Der LiDio-Lader holt {n} Titel in deine Mediathek.", "Der LiDio-Lader holt {n} Titel in deine Mediathek.", missing.size)
            }
        }.padding(start = 12.dp))
    }
}

private const val QUEUED = "\u0000eingereiht"

/** Bumped when found covers arrive, so the grey rows redraw. */
object MissingTick { val value = androidx.compose.runtime.mutableIntStateOf(0) }

/** A missing title in its place: greyed like an unavailable title in Apple Music; cover and length as soon as known. LiDio privat:
 *  a tap plays it from the internet, ↓ loads it. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun MissingTrackRow(state: AppState, line: String, playlistId: String? = null, dim: Boolean = true, number: Int? = null,
                    cover: String? = null,
                    /** Card abf3ee19: on an album page no cover – the number, like the album's own titles; the artist only when
                     *  it isn't the album's. */
                    showArt: Boolean = true, albumArtist: String? = null, onPlay: ((Track) -> Unit)? = null) {
    val ink = Ink
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wanted = remember(line) { MissingNote.wanted(line) }
    val tick = MissingTick.value.intValue
    var found by remember(line, tick) { mutableStateOf(MissingHits.known(context, line)) }
    val web = remember { Variant.webServer(context) }
    // Loaded onto this phone (Olaf 05.10.2026): the row is a normal title now – full colour, the phone instead of the
    // cloud, a tap plays the file. It leaves the list of missing ones once the server has it.
    val onPhone = found?.let { WebDownloads.fileFor(it) } != null
    @Suppress("NAME_SHADOWING") val dim = dim && !onPhone
    // On the phone but not yet on the server: the LiDio-Lader fetches it quietly into the library and puts it at its
    // place in the playlist; when it is done, the playlist reloads and the row is an ordinary server title.
    if (onPhone && Variant.PRIVATE && playlistId != null) {
        val hit = found?.let { t -> web?.let { t.asHit(it) } }
        LaunchedEffect(hit?.key) {
            val a = state.account ?: return@LaunchedEffect
            if (hit == null) return@LaunchedEffect
            if (Lader.jobs[hit.key] == null) withContext(Dispatchers.IO) {
                runCatching { if (Lader.available(a, state.address)) Lader.load(a, state.address, hit, playlistId, line, MissingNote.position(line)) }
                        // Card 7817570f: a failed hand-over was swallowed – now it says so (the phone's copy loads all the same).
                        .onFailure { e -> android.os.Handler(android.os.Looper.getMainLooper()).post { state.notice = tr("Auf den Server laden ging nicht: {why}", "why" to (e.message ?: tr("Unbekannter Fehler"))) } }
            }
            while (Lader.jobs[hit.key]?.first.let { it != null && it !in setOf("fertig", "fehler") }) {
                kotlinx.coroutines.delay(4000)
                withContext(Dispatchers.IO) { runCatching { Lader.poll(a, state.address) } }
            }
            if (Lader.jobs[hit.key]?.first == "fertig") { Keep.onServer(context, hit.key); state.generation++ }
        }
    }
    // Card 95e28659 / 0aaed7d3: a long press opens the title's menu (next, last, playlist, Mixtape, load, share) instead of
    // counting as a tap when released – the title is looked up at the music source first, if not known yet.
    var menu by remember { mutableStateOf<Track?>(null) }
    menu?.let { t -> web?.let { w -> TrackMenu(state, w, t) { menu = null } } }
    Box(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().then(if (showArt) Modifier else Modifier.heightIn(min = 48.dp))
        .combinedClickable(enabled = web != null, role = Role.Button, onClickLabel = tr("Spielen und laden"), onLongClickLabel = tr("Mehr"), onLongClick = {
            scope.launch { (found ?: withContext(Dispatchers.IO) { MissingHits.find(context, line) }).let { t ->
                if (t != null) { found = t; menu = t } else state.notice = tr("„{title}“ ist im Netz nicht zu finden.", "title" to wanted.title) } }
        }) {
            scope.launch { (found ?: withContext(Dispatchers.IO) { MissingHits.find(context, line) })?.let { t -> found = t
                if (onPlay != null) onPlay(t) else web?.let { state.playback.play(it, listOf(t)) }
                // Olaf 05.10.2026: a tap on a missing title plays it AND loads it – onto the phone and onto the server.
                web?.let { w ->
                    val hit = t.asHit(w)
                    if (WebDownloads.fileFor(t) == null && WebDownloads.jobFor(hit.key).let { it == null || it.state == WebJob.State.Failed })
                        WebDownloads.add(context, listOf(hit))
                    val a = state.account
                    if (Variant.PRIVATE && a != null && playlistId != null) launch(Dispatchers.IO) {
                        runCatching { if (Lader.available(a, state.address)) Lader.load(a, state.address, hit, playlistId, line, MissingNote.position(line)) }
                        // Card 7817570f: a failed hand-over was swallowed – now it says so (the phone's copy loads all the same).
                        .onFailure { e -> android.os.Handler(android.os.Looper.getMainLooper()).post { state.notice = tr("Auf den Server laden ging nicht: {why}", "why" to (e.message ?: tr("Unbekannter Fehler"))) } }
                    }
                }
            } } }
        .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp).semantics { contentDescription = "${wanted.title}${if (dim) ", fehlt auf dem Server" else ""}" },
        verticalAlignment = Alignment.CenterVertically) {
        // Michelle 11.11. (200 %): like the server's rows – the number column grows, the three symbols go under the title.
        val big = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f
        if (!showArt) Box(Modifier.widthIn(min = NumberColumn), contentAlignment = Alignment.Center) {
            Label("${number ?: ""}", 15f, color = if (dim) ink.tertiary else ink.secondary, tabular = true)
        } else {
            number?.let { Label("$it", 15f, color = ink.secondary, tabular = true, modifier = Modifier.padding(end = 10.dp)) }
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(5.dp)).graphicsLayer { alpha = if (dim) 0.45f else 1f }) {
                Cover(found?.let { t -> web?.cover(t, 120) } ?: cover, Modifier.size(48.dp), 5.dp)
            }
        }
        // Cloud: out in the internet. Crossed out (grey): nowhere to be had – the public LiDio loads nothing from the internet,
        // Nothing found at the music source, or loading failed (e.g. blocked in Germany).
        val failed = found?.let { t -> web?.let { w -> WebDownloads.jobFor(t.asHit(w).key)?.state == WebJob.State.Failed } } == true
        val nowhere = !onPhone && (web == null || MissingHits.nothing(line) || failed)
        // Card 5f02495f: phone · server · internet – missing here means: not on the server; the internet is grey when nothing
        // is to be had there (nothing found, loading failed) and unknown until the search has answered.
        val places: @Composable (Modifier, Boolean) -> Unit = { modifier, compact ->
            PlaceSymbols(Place(if (onPhone) Have.Yes else Have.No), found?.let { t -> web?.let { w -> serverPlace(context, t.asHit(w).key, Have.No, remembered = false) } } ?: Place(Have.No),
                if (web == null) null else Place(if (nowhere) Have.No else if (found != null || onPhone) Have.Yes else Have.Unknown),
                modifier, compact = compact)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            val playing = found?.id != null && state.playback.current?.id == found?.id
            Label(wanted.title, 17f, color = if (playing) ink.tint else if (dim) ink.tertiary else ink.label, lines = if (big) 2 else 1)
            val artist = wanted.artist.ifEmpty { found?.artist ?: "" }.takeIf { it.isNotEmpty() && (albumArtist == null || !it.equals(albumArtist, true)) }
            // Card cb121663 (Olaf: titles cut off too much): the symbols small in front of the artist line, like Apple Music.
            if (big) { artist?.let { Label(it, 13f, color = if (dim) ink.tertiary else ink.secondary) }; places(Modifier.padding(top = 4.dp), false) }
            else Row(verticalAlignment = Alignment.CenterVertically) {
                places(Modifier, true)
                artist?.let { Box(Modifier.width(5.dp)); Label(it, 13f, color = if (dim) ink.tertiary else ink.secondary) }
            }
        }
        // In lists with covers (playlists, the internet's lists) no length – album pages keep it (card cb121663).
        found?.duration?.takeIf { it > 0 && !big && !showArt }?.let { Label(duration(it), 13f, color = if (dim) ink.tertiary else ink.secondary, tabular = true, modifier = Modifier.padding(end = 4.dp)) }
        if (web != null && !onPhone) {
            val hit = found?.asHit(web)
            if (hit != null) WebLoadButton(hit, state, playlistId, line, MissingNote.position(line))
            else if (!MissingHits.nothing(line)) Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button) {
                    scope.launch { withContext(Dispatchers.IO) { MissingHits.find(context, line) }?.let { t -> found = t; WebDownloads.add(context, listOf(t.asHit(web))) } } }
                .semantics { contentDescription = tr("Aus dem Netz laden") }, contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Downloaded, LiRed, 26.dp) }
        }
    }
    // Like the album's own rows: the hairline from the title on.
    // Michelle 11.11.: in playlists (with covers) the internet's rows had no line between them – the server's rows do.
    Box(Modifier.align(Alignment.BottomStart).padding(start = if (showArt) 76.dp else 52.dp).fillMaxWidth().height(0.5.dp).background(ink.separator))
    }
}
