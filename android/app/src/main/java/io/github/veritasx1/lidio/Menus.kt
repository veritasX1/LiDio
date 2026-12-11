package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Card 81b01b4a, stage B – iOS 26's context menus, "Zur Playlist hinzufügen" and the pins at the top of the library. */

/** Something pinned at the top of the library (up to six, like iOS 26): an album or a playlist. */
internal val menuScope = kotlinx.coroutines.MainScope()

data class Pin(val kind: String, val id: String, val name: String, val cover: String?, val web: Boolean = false)

object Pins {
    const val MAX = 6
    private fun prefs(context: Context) = context.getSharedPreferences("pins", Context.MODE_PRIVATE)
    fun all(context: Context, account: String): List<Pin> = runCatching {
        JSONArray(prefs(context).getString(account, "[]")).objects().map { Pin(it.getString("kind"), it.getString("id"), it.optString("name"), it.str("cover"), it.optBoolean("web")) }
    }.getOrDefault(emptyList())
    fun has(context: Context, account: String, id: String) = all(context, account).any { it.id == id }
    fun toggle(context: Context, account: String, pin: Pin): Boolean {
        val list = all(context, account)
        val next = if (list.any { it.id == pin.id }) list.filter { it.id != pin.id } else (list + pin).takeLast(MAX)
        prefs(context).edit().putString(account, JSONArray(next.map { JSONObject().put("kind", it.kind).put("id", it.id).put("name", it.name)
            .put("cover", it.cover).put("web", it.web) }).toString()).apply()
        return next.any { it.id == pin.id }
    }

    /** Michelle 12.11. (Apple-Music abgleich, gap 6): what a tap on a pin does – open it (as before), play it or shuffle it. */
    val ACTIONS = listOf("oeffnen", "wiedergabe", "zufall")
    fun action(context: Context, account: String, id: String): String = prefs(context).getString("tippen:$account:$id", "oeffnen") ?: "oeffnen"
    fun setAction(context: Context, account: String, id: String, action: String) { prefs(context).edit().putString("tippen:$account:$id", action).apply() }
    fun actionLabel(action: String) = when (action) { "wiedergabe" -> tr("Wiedergabe"); "zufall" -> tr("Zufall"); else -> tr("Öffnen") }

    /** Michelle 12.11. (Apple-Music abgleich, gap 15): a pin may keep itself on the phone – loaded now, and what comes into it
     *  later is loaded after the next start (a while after it, quietly; the downloads keep to „Nur über WLAN laden“). */
    fun autoLoad(context: Context, account: String, id: String) = prefs(context).getBoolean("laden:$account:$id", false)
    fun setAutoLoad(context: Context, account: String, id: String, on: Boolean) { prefs(context).edit().putBoolean("laden:$account:$id", on).apply() }

    /** Blocking. Loads what the auto-loading pins lack on the phone. */
    fun sync(context: Context, account: String, server: MusicServer) {
        for (p in all(context, account).filter { autoLoad(context, account, it.id) && !it.web }) {
            val tracks = runCatching { if (p.kind == "album") server.album(p.id).second else server.playlist(p.id).second }.getOrNull() ?: continue
            val missing = tracks.filter { Offline.stored(context, account, it) == null }
            if (missing.isNotEmpty()) Offline.download(context, account, server, missing)
        }
    }
}

/** Card ac276900: clear margin around a menu in a popup window – the shadow (24 dp) fades out in it instead of being cut off by the
 *  window's straight edges. */
val ShadowRoom = 40.dp

/** An iOS menu as a dialog: a heading, then rows with their symbol on the right.
 *  [done]: a sheet that changes something (Olaf 12.11.: in „freigeben“ he took „Fertig“ and its tick for two buttons, and a tap
 *  beside the sheet threw his changes away without a word) – like iOS, „Abbrechen“ and a bold „Fertig“ as plain words on top;
 *  with [changed] a tap beside it asks first. */
@Composable
fun MenuSheet(title: String, subtitle: String?, onClose: () -> Unit, done: (() -> Unit)? = null, changed: Boolean = false,
              /** Olaf 11.12.: the word of the right button – „Sichern“ for a form; [cancel] false shows only it (a sheet that
               *  saves as it goes, like the wish list). */
              doneLabel: String? = null, doneEnabled: Boolean = true, cancel: Boolean = true,
              content: @Composable () -> Unit) =
    androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides LocalBasePalette.current) {
        MenuSheetIn(title, subtitle, onClose, done, changed, doneLabel ?: tr("Fertig"), doneEnabled, cancel, content)
    }

@Composable
private fun MenuSheetIn(title: String, subtitle: String?, onClose: () -> Unit, done: (() -> Unit)?, changed: Boolean,
                        doneLabel: String, doneEnabled: Boolean, cancel: Boolean, content: @Composable () -> Unit) {
    val ink = Ink
    var asking by remember { mutableStateOf(false) }
    if (asking) Ask(tr("Änderungen verwerfen?"), tr("Was du hier geändert hast, wird nicht gespeichert."), tr("Verwerfen"),
        onYes = { asking = false; onClose() }, onNo = { asking = false }, no = tr("Weiter bearbeiten"))
    androidx.compose.ui.window.Dialog(onDismissRequest = { if (done != null && changed) asking = true else onClose() }) {
        // Michelle 10.12.: a long sheet (an open wheel) must not reach the gesture bar – at most 85 % high, the rest scrolls.
        val most = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.85f).dp
        Column(Modifier.widthIn(max = 320.dp).heightIn(max = most).clip(RoundedCornerShape(14.dp)).background(ink.elevated)) {
            if (done != null) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (cancel) Label(tr("Abbrechen"), 17f, 400, ink.tint, Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClose).padding(8.dp))
                Spacer(Modifier.weight(1f))
                Label(doneLabel, 17f, 600, if (doneEnabled) ink.tint else ink.tertiary,
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, enabled = doneEnabled, onClick = done).padding(8.dp))
            }
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = if (done != null) 0.dp else 16.dp, bottom = 16.dp)) {
                Label(title, 15f, 600, lines = 2)
                subtitle?.let { Label(it, 13f, color = ink.secondary) }
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(ink.separator))
            Column(Modifier.weight(1f, fill = false).verticalScroll(androidx.compose.foundation.rememberScrollState())) { content() }
        }
    }
}

@Composable
fun MenuRow(label: String, symbol: Symbol, last: Boolean = false, color: androidx.compose.ui.graphics.Color = Ink.label, filled: Boolean = false, action: () -> Unit) =
    ListRow(label, onClick = action, separator = !last, titleColor = color, trailing = { SymbolIcon(symbol, color, 20.dp, filled = filled) })

/** Long press on an album or a playlist: play, shuffle, next, last, add to a playlist, pin. The titles come when needed. */
@Composable
fun CollectionMenu(state: AppState, server: MusicServer, pin: Pin, subtitle: String?, mixtape: Boolean? = null, onClose: () -> Unit) {
    val context = LocalContext.current
    // The menu closes at once; what it starts (loading the titles, sharing) must outlive it.
    val scope = menuScope
    var picking by remember { mutableStateOf<List<Track>?>(null) }
    var mixing by remember { mutableStateOf(false) }
    var kassette by remember { mutableStateOf(false) }
    if (kassette) { KassettenSheet(state, server, pin.id, pin.name) { kassette = false; onClose() }; return }
    val account = state.account?.id ?: ""
    fun withTracks(then: (List<Track>) -> Unit) = scope.launch {
        val tracks = withContext(Dispatchers.IO) { runCatching { if (pin.kind == "album") server.album(pin.id).second else server.playlist(pin.id).second }.getOrNull() }
        if (tracks.isNullOrEmpty()) state.notice = tr("„{name}“ ließ sich nicht laden.", "name" to pin.name) else then(tracks)
    }
    picking?.let { PlaylistPicker(state, server, it, mixing) { picking = null; onClose() }; return }
    // Card 6088ff17: own playlists and Mixtapes can go again (iOS: "Aus Mediathek löschen", red, last, with a question first).
    val deletable = pin.kind == "playlist" && (!pin.web || pin.id.startsWith("eigene-"))
    var asking by remember { mutableStateOf(false) }
    // Olaf 12.11.: „wie kann ich playlists umbenennen?“ – like Apple Music, from the menu of a playlist (and on its page under „Bearbeiten“).
    var renaming by remember { mutableStateOf(false) }
    if (renaming) {
        NameDialog(if (mixtape == true) tr("Mixtape umbenennen") else tr("Playlist umbenennen"), pin.name, tr("Umbenennen"), onClose) { n ->
            scope.launch { renamePlaylist(context, state, server, pin, n) }
            onClose()
        }
        return
    }
    // Olaf 12.11.: the tick on ↓ removes nothing any more – a list's downloads go from here, after a question.
    var unloading by remember { mutableStateOf(false) }
    if (unloading) {
        Ask(tr("Downloads entfernen?"), tr("„{name}“ bleibt auf dem Server und lässt sich jederzeit wieder laden.", "name" to pin.name), tr("Entfernen"),
            onYes = {
                withTracks { tracks -> Offline.remove(context, tracks.flatMap { t -> Offline.copies(context, account, t).let { listOfNotNull(it.first, it.second) } })
                    state.notice = tr("„{name}“ ist nicht mehr auf dem Handy.", "name" to pin.name) }
                onClose()
            }, onNo = onClose)
        return
    }
    // Olaf 12.11. („nicht, dass wir versehentlich etwas entfernen was wir nicht wollen“): first who else has it – then either only
    // out of one's own library (it stays for the others), or – nobody else has it – really deleted.
    var plan by remember { mutableStateOf<RemovePlan?>(null) }
    @Composable fun removeAsk(p: RemovePlan) {
        val word = if (mixtape == true) tr("Mixtape") else tr("Playlist")
        if (p.blocked) Ask(tr("Nicht entfernen"),
            tr("„{name}“ ist für alle auf diesem Server freigegeben – entfernen würde sie für alle löschen. Hebe erst die Freigabe auf.", "name" to pin.name),
            tr("OK"), onYes = onClose, onNo = onClose, no = null, destructive = false)
        else if (p.keep) Ask(tr("Aus deiner Mediathek entfernen?"),
            if (p.others.isNotEmpty()) tr("„{name}“ verschwindet nur bei dir. Für {others} bleibt die {kind} erhalten.", "name" to pin.name, "others" to p.others, "kind" to word)
            else tr("„{name}“ verschwindet nur bei dir – andere behalten die {kind}.", "name" to pin.name, "kind" to word),
            tr("Entfernen"),
            onYes = {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { server.hidePlaylist(pin.id, pin.name) }
                    if (ok && Pins.has(context, account, pin.id)) Pins.toggle(context, account, pin)
                    LoadCache.clear(); state.generation++
                    state.notice = if (ok) tr("„{name}“ ist aus deiner Mediathek entfernt.", "name" to pin.name) else tr("„{name}“ ließ sich nicht entfernen.", "name" to pin.name)
                }
                onClose()
            }, onNo = onClose)
        else Ask(if (mixtape == true) tr("Mixtape löschen?") else tr("Playlist löschen?"),
            tr("„{name}“ hat sonst niemand und wird gelöscht. Die Titel bleiben in deiner Mediathek.", "name" to pin.name), tr("Löschen"),
            onYes = {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { server.deletePlaylist(pin.id) }
                    if (ok && Pins.has(context, account, pin.id)) Pins.toggle(context, account, pin)
                    state.generation++
                    state.notice = if (ok) tr("„{name}“ gelöscht.", "name" to pin.name) else tr("„{name}“ ließ sich nicht löschen.", "name" to pin.name)
                }
                onClose()
            }, onNo = onClose)
    }
    if (asking) {
        LaunchedEffect(Unit) { plan = withContext(Dispatchers.IO) { removePlan(server, pin.id) } }
        plan?.let { removeAsk(it) }
        return
    }
    // Card 0c2021e9: a cassette playlist longer than a CD burns as two – „Seite B auf CD brennen …“ only then
    var zweiCds by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(pin.id) {
        if (pin.kind == "playlist") zweiCds = withContext(Dispatchers.IO) {
            runCatching { server.playlist(pin.id).let { (p, tr_) -> Kassette.ausTag(p.kassette)?.let { LiBurnUebergabe.kassettenPosten(tr_, it).size > 1 } ?: false } }.getOrDefault(false)
        }
    }
    MenuSheet(pin.name, subtitle, onClose) {
        MenuRow(tr("Wiedergabe"), Symbol.Play) { withTracks { state.playback.play(server, it) }; onClose() }
        MenuRow(tr("Zufall"), Symbol.Shuffle) { withTracks { state.playback.play(server, it, shuffled = true) }; onClose() }
        MenuRow(tr("Als Nächstes spielen"), Symbol.PlayNext) { withTracks { state.playback.playNextAll(server, it) }; onClose() }
        MenuRow(tr("Zuletzt spielen"), Symbol.PlayLast) { withTracks { state.playback.addAllToQueue(server, it) }; onClose() }
        MenuRow(tr("Zur Playlist hinzufügen …"), Symbol.Playlists) { withTracks { mixing = false; picking = it } }
        // Card 0aaed7d3: an album from the internet onto a Mixtape of the own server, too (LiDio-Lader).
        if (remember(server) { state.addTarget(server) }.hasMixtapes()) MenuRow(tr("Zum Mixtape hinzufügen …"), Symbol.CassetteAdd) { withTracks { mixing = true; picking = it } }
        // Card 0aaed7d3: albums (and playlists from the internet) can be shared like in iOS – as a list link.
        if (pin.kind == "album" || pin.web) MenuRow(tr("Teilen …"), Symbol.Share) {
            withTracks { tracks -> scope.launch { shareList(context, state, server, pin.name, subtitle?.takeIf { pin.kind == "album" }, tracks) } }
            onClose()
        }
        // Card 0c2021e9 (B5): burn the album or playlist as an audio CD with LiBurn (a cassette playlist with its plan)
        MenuRow(tr("Auf CD brennen …"), Symbol.Share) {
            scope.launch {
                val geladen = withContext(Dispatchers.IO) {
                    runCatching { if (pin.kind == "album") null to server.album(pin.id).second else server.playlist(pin.id).let { it.first.kassette to it.second } }.getOrNull()
                }
                val tracks = geladen?.second
                if (tracks.isNullOrEmpty()) { state.notice = tr("„{name}“ ließ sich nicht laden.", "name" to pin.name); return@launch }
                val k = Kassette.ausTag(geladen.first)
                val cds = if (k != null) LiBurnUebergabe.kassettenPosten(tracks, k) else listOf(tracks.map { LiBurnUebergabe.Titel(it, it.title) })
                LiBurnUebergabe.uebergeben(context, state, server, pin.name, cds[0])
                if (cds.size > 1) state.notice = tr("Die Kassette passt nicht auf eine CD – jetzt Seite A, Seite B danach mit „Seite B auf CD brennen …“.")
            }
            onClose()
        }
        // Michelle 18.11.: only for a cassette playlist that needs two CDs (loaded when the menu opens)
        if (zweiCds) MenuRow(tr("Seite B auf CD brennen …"), Symbol.Share) {
            scope.launch {
                val geladen = withContext(Dispatchers.IO) { runCatching { server.playlist(pin.id).let { it.first.kassette to it.second } }.getOrNull() }
                val k = Kassette.ausTag(geladen?.first)
                val cds = if (k != null && geladen != null) LiBurnUebergabe.kassettenPosten(geladen.second, k) else emptyList()
                if (cds.size < 2) state.notice = tr("Diese Kassette passt auf eine CD – „Auf CD brennen …“ nimmt beide Seiten.")
                else LiBurnUebergabe.uebergeben(context, state, server, pin.name + " – " + tr("Seite B"), cds[1])
            }
            onClose()
        }
        if (pin.kind == "playlist" && !pin.web) {
            // Card c9b15c67: the playlist as a link – the Mixtape.
            MenuRow(tr("Als Mixtape-Link senden …"), Symbol.Share) {
                withTracks { tracks -> scope.launch { sendMixtapeLink(context, state, server, pin.id, pin.name, tracks) } }
                onClose()
            }
            // Olaf 06.10.2026: Mixtapes also just for oneself – a playlist is led as a Mixtape or not, sharing is separate.
            if (mixtape != null && (server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin))
                MenuRow(if (mixtape) tr("Kein Mixtape mehr") else tr("Als Mixtape führen"), Symbol.Cassette) {
                    scope.launch { withContext(Dispatchers.IO) { server.markMixtape(pin.id, !mixtape) }; state.generation++
                        state.notice = if (mixtape) tr("„{name}“ ist kein Mixtape mehr.", "name" to pin.name) else tr("„{name}“ steht jetzt bei den Mixtapes.", "name" to pin.name) }
                    onClose()
                }
            // Card dd6a3d1c (Olaf 18.11.): plan the playlist for a cassette – side A and B with the time left
            if (server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin)
                MenuRow(tr("Kassette …"), Symbol.Cassette) { kassette = true }
            // Card 5d1ab4c8: an own cover from the photos, the user picks the square section.
            if (server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin)
                MenuRow(tr("Cover wählen …"), Symbol.Photo) { onClose(); state.open(Route.CoverCrop(pin.id, pin.name)) }
        }
        if (deletable) MenuRow(tr("Umbenennen …"), Symbol.Pencil) { renaming = true }
        val pinned = Pins.has(context, account, pin.id)
        // Michelle 12.11. (gap 6): a pin's tap – open, play or shuffle (Apple Music: „Tippaktion“).
        if (pinned) {
            val now = Pins.action(context, account, pin.id)
            val nextAction = Pins.ACTIONS[(Pins.ACTIONS.indexOf(now) + 1) % Pins.ACTIONS.size]
            MenuRow(tr("Beim Antippen: {action}", "action" to Pins.actionLabel(now)), Symbol.Pin) {
                Pins.setAction(context, account, pin.id, nextAction); state.generation++
                state.notice = tr("Antippen von „{name}“: {action}", "name" to pin.name, "action" to Pins.actionLabel(nextAction)); onClose()
            }
        }
        // Olaf 12.11.: an album's cover set by hand – missing, wrong or not loading (Emby/Jellyfin; playlists have it above).
        if (pin.kind == "album" && !pin.web && (server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin))
            MenuRow(tr("Cover wählen …"), Symbol.Photo) { onClose(); state.open(Route.CoverCrop(pin.id, pin.name)) }
        if (!pin.web && server.kind != ServerKind.Local)
            MenuRow(tr("Downloads entfernen"), Symbol.Trash, color = Red) { unloading = true }
        if (pinned && !pin.web && server.kind != ServerKind.Local) {
            val auto = Pins.autoLoad(context, account, pin.id)
            MenuRow(if (auto) tr("Nicht mehr automatisch laden") else tr("Automatisch laden"), Symbol.Downloaded) {
                Pins.setAutoLoad(context, account, pin.id, !auto); onClose()
                if (!auto) withTracks { tracks -> Offline.download(context, account, server, tracks.filter { Offline.stored(context, account, it) == null }) }
                state.notice = if (auto) tr("„{name}“ wird nicht mehr automatisch geladen.", "name" to pin.name)
                    else tr("„{name}“ bleibt auf dem Handy – auch was später dazukommt.", "name" to pin.name)
            }
        }
        MenuRow(if (pinned) tr("Lösen") else tr("Anheften"), Symbol.Pin, last = !deletable, filled = pinned) {
            val on = Pins.toggle(context, account, pin); state.generation++
            state.notice = if (on) tr("„{name}“ angeheftet – oben in der Mediathek.", "name" to pin.name) else tr("„{name}“ gelöst.", "name" to pin.name); onClose()
        }
        if (deletable) MenuRow(tr("Aus Mediathek entfernen"), Symbol.Trash, last = true, color = Red) { asking = true }
    }
}

/** Card b83d7561 (Olaf 13.10.2026): Mixtapes are playlists marked on the server – only Emby and Jellyfin can mark them. */
fun MusicServer.hasMixtapes() = kind == ServerKind.Emby || kind == ServerKind.Jellyfin

/** Card 0aaed7d3 (Olaf 14.10.2026: „von überall aus lieder den playlists und mixtapes hinzufügen“): where "Zur Playlist/Zum Mixtape
 *  hinzufügen" puts titles. Titles from the internet go to the own Emby/Jellyfin server in LiDio privat – the LiDio-Lader brings them
 *  there; otherwise (and while the own server doesn't answer) they stay with their source, the phone's own web playlists. */
fun AppState.addTarget(server: MusicServer): MusicServer {
    if (server.kind != ServerKind.Web || !Variant.PRIVATE || fallback) return server
    val a = account?.takeIf { it.kind == ServerKind.Emby || it.kind == ServerKind.Jellyfin } ?: return server
    return serverFor(a.copy(address = address.ifEmpty { a.address }))
}

/** Puts titles of [source] into a playlist of [target] (blocking). The same server: straight in. Titles from the internet: what the
 *  own library has already goes in at once (Matcher, like an opened link), the rest the LiDio-Lader loads onto the server and puts
 *  at the playlist's end. Returns how many are still being loaded, or null when it didn't work. */
fun AppState.addAnywhere(source: MusicServer, target: MusicServer, playlistId: String, tracks: List<Track>): Int? {
    if (source === target || source.kind != ServerKind.Web) return if (target.addToPlaylist(playlistId, tracks)) 0 else null
    val a = account ?: return null
    val results = Matcher.run(target, tracks.map { Wanted(it.title, it.artist, it.album) })
    val have = results.filter { it.match != Match.Missing }.mapNotNull { it.track }
    val missing = tracks.filterIndexed { i, _ -> results[i].match == Match.Missing || results[i].track == null }
    if (have.isNotEmpty() && !target.addToPlaylist(playlistId, have)) return null
    if (missing.isEmpty()) return 0
    if (!Lader.available(a, address)) return null
    missing.forEach { t ->
        val hit = t.asHit(source)
        // Loaded before without a playlist: the Lader is asked again, this time for the playlist.
        if (Lader.jobs[hit.key]?.first == "fertig") Lader.jobs.remove(hit.key)
        Lader.load(a, address, hit, playlistId)
    }
    return missing.size
}

/** "Zur Playlist hinzufügen": the own playlists, or a new one (a name, then created with these titles).
 *  mixtapes (card b83d7561): "Zum Mixtape hinzufügen" – only the Mixtapes, a new one is marked as Mixtape. */
@Composable
fun PlaylistPicker(state: AppState, server: MusicServer, tracks: List<Track>, mixtapes: Boolean = false, onClose: () -> Unit) {
    val ink = Ink
    val scope = rememberCoroutineScope()
    // Card 0aaed7d3: titles from the internet into the own server's playlists (LiDio-Lader) where there is one.
    val target = remember(server, state.account?.id) { state.addTarget(server) }
    val (lists, _) = rememberLoad(target, if (mixtapes) "picker-mixtapes" else "picker") {
        target.playlists().filter { (target.kind != ServerKind.Web || it.id.startsWith("eigene-")) && it.mixtape == mixtapes } }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    fun done(text: String) { state.notice = text; state.generation++; onClose() }
    /** What the notice adds when titles still come through the Lader. */
    fun later(loading: Int) = if (loading == 0) "" else " " + if (loading == 1) tr("Der Titel wird erst auf den Server geladen.")
        else tr("{n} Titel werden erst auf den Server geladen.", "n" to loading)
    /** Card 5e74e833: the notice says what really happened – a server may keep a title only once, then nothing came. */
    fun add(p: Playlist, these: List<Track>, before: Int?) {
        scope.launch {
            val loading = withContext(Dispatchers.IO) { runCatching { state.addAnywhere(server, target, p.id, these) }.getOrNull() }
            if (loading == null) { done(tr("„{name}“ lässt sich hier nicht ändern.", "name" to p.name)); return@launch }
            val after = if (before == null) null else withContext(Dispatchers.IO) { runCatching { target.playlist(p.id).second.size }.getOrNull() }
            done(if (before != null && after != null && after <= before && loading == 0) tr("„{name}“ nimmt diesen Titel nur einmal auf – es kam nichts hinzu.", "name" to p.name)
                 else tr("Zu „{name}“ hinzugefügt.", "name" to p.name) + later(loading))
        }
    }
    // Card 5e74e833 (iOS Music): a title already in the list – asked first, "Trotzdem hinzufügen" / "Nicht hinzufügen".
    var twice by remember { mutableStateOf<Triple<Playlist, List<Track>, Int>?>(null) }
    twice?.let { (p, dup, count) ->
        val single = dup.size == 1
        // Michelle 0.4.3u: Emby (and Jellyfin) keep a title only once in a playlist – "Trotzdem" said "hinzugefügt" and nothing came.
        // There the alert only tells it, with "OK"; what was not in the list yet still goes in.
        val once = target.kind == ServerKind.Emby || target.kind == ServerKind.Jellyfin
        val rest = tracks.filter { t -> dup.none { it.id == t.id } }
        if (once) {
            Ask(tr("Bereits vorhanden"),
                (if (single) (if (mixtapes) tr("„{title}“ ist bereits in diesem Mixtape.", "title" to dup[0].title) else tr("„{title}“ ist bereits in dieser Playlist.", "title" to dup[0].title))
                 else tr("{n} der Titel sind bereits in „{name}“.", "n" to dup.size, "name" to p.name)) + " " + tr("Dein Server nimmt jeden Titel nur einmal auf."),
                tr("OK"), destructive = false, no = null,
                onYes = { twice = null; if (rest.isEmpty()) onClose() else add(p, rest, null) }, onNo = { twice = null; onClose() })
            return
        }
        Ask(tr("Bereits vorhanden"),
            if (single) (if (mixtapes) tr("„{title}“ ist bereits in diesem Mixtape.", "title" to dup[0].title) else tr("„{title}“ ist bereits in dieser Playlist.", "title" to dup[0].title))
            else tr("{n} der Titel sind bereits in „{name}“.", "n" to dup.size, "name" to p.name),
            tr("Trotzdem hinzufügen"), destructive = false, no = tr("Nicht hinzufügen"),
            onYes = { twice = null; add(p, tracks, count) },
            onNo = { twice = null; val rest = tracks.filter { t -> dup.none { it.id == t.id } }; if (rest.isEmpty()) onClose() else add(p, rest, null) })
        return
    }
    MenuSheet(if (mixtapes) tr("Zum Mixtape hinzufügen") else tr("Zur Playlist hinzufügen"), if (tracks.size == 1) tracks[0].title else tr("{size} Titel", "size" to tracks.size), onClose) {
        @Suppress("NAME_SHADOWING") val ink = Ink    // the sheet's colours, not the page's (card 6a4d3294: „Neues Mixtape …“ red / white)
        if (naming) {
            val hint = if (mixtapes) tr("Name des Mixtapes") else tr("Name der Playlist")
            Row(Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ink.grouped).padding(10.dp)) {
                Box(Modifier.weight(1f)) {
                    if (name.isEmpty()) Label(hint, 17f, color = ink.tertiary)
                    BasicTextField(name, { name = it }, singleLine = true, textStyle = style(17f, color = ink.label), cursorBrush = SolidColor(ink.tint),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint })
                }
            }
            // Card 6a4d3294 (HIG): naming has its own way back.
            MenuRow(tr("Abbrechen"), Symbol.Close) { naming = false; name = "" }
            MenuRow(tr("Anlegen"), Symbol.Plus, last = true, color = ink.tint) {
                val n = name.trim().ifEmpty { if (mixtapes) tr("Neues Mixtape") else tr("Neue Playlist") }
                scope.launch {
                    val loading = withContext(Dispatchers.IO) { runCatching {
                        if (target === server) { server.createPlaylist(n, tracks).also { if (mixtapes) server.markMixtape(it.id) }; 0 }
                        else target.createPlaylist(n, emptyList()).let { p -> if (mixtapes) target.markMixtape(p.id); state.addAnywhere(server, target, p.id, tracks) }
                    }.getOrNull() }
                    val ok = loading != null
                    done(if (mixtapes) { if (ok) tr("Mixtape „{name}“ angelegt.", "name" to n) + later(loading!!) else tr("Das Mixtape ließ sich nicht anlegen.") }
                         else if (ok) tr("Playlist „{n}“ angelegt.", "n" to n) + later(loading!!) else tr("Die Playlist ließ sich nicht anlegen."))
                }
            }
            return@MenuSheet
        }
        MenuRow(if (mixtapes) tr("Neues Mixtape …") else tr("Neue Playlist …"), Symbol.Plus, color = ink.tint) { naming = true }
        LazyColumn(Modifier.heightIn(max = 360.dp)) {
            items(lists.value.orEmpty(), key = { it.id }) { p ->
                ListRow(p.name, onClick = {
                    scope.launch {
                        val have = withContext(Dispatchers.IO) { runCatching { target.playlist(p.id).second }.getOrNull() }
                        val dup = tracks.filter { t -> have.orEmpty().any { it.id == t.id || (it.title.equals(t.title, true) && it.artist.equals(t.artist, true)) } }
                        if (dup.isNotEmpty() && have != null) twice = Triple(p, dup, have.size) else add(p, tracks, null)
                    }
                }, leading = { Cover(target.cover(p.coverId, 120), Modifier.size(40.dp), 5.dp) }, height = 56.dp)
            }
        }
    }
}

/** The pins at the top of the library: up to six tiles in two rows of three (iOS 26). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun PinnedGrid(state: AppState, server: MusicServer) {
    val context = LocalContext.current
    val pins = remember(state.generation, state.account?.id) { Pins.all(context, state.account?.id ?: "") }
    if (pins.isEmpty()) return
    var menu by remember { mutableStateOf<Pin?>(null) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        pins.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { p ->
                    val tap = Pins.action(context, state.account?.id ?: "", p.id)
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).combinedClickable(role = Role.Button, onLongClick = { menu = p }, onLongClickLabel = tr("Mehr"),
                        onClickLabel = Pins.actionLabel(tap)) {
                        if (tap == "oeffnen") state.open(if (p.kind == "album") Route.AlbumPage(p.id, web = p.web) else Route.PlaylistPage(p.id, p.name, web = p.web))
                        else menuScope.launch {
                            val tracks = withContext(Dispatchers.IO) { runCatching { if (p.kind == "album") server.album(p.id).second else server.playlist(p.id).second }.getOrNull() }
                            if (tracks.isNullOrEmpty()) state.notice = tr("„{name}“ ließ sich nicht laden.", "name" to p.name)
                            else state.playback.play(server, tracks, shuffled = tap == "zufall")
                        }
                    }) {
                        Cover(p.cover?.let { server.cover(it, 300) }, Modifier.fillMaxWidth().aspectRatio(1f), 10.dp,
                            fallback = if (p.kind == "album") ({ server.albumCoverFallback(p.id, 300) }) else null)
                        Label(p.name, 12f, 500, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    menu?.let { CollectionMenu(state, server, it, null) { menu = null } }
}

/** Card f3cba42b: "Freigeben" – a playlist stays private unless shared: with everyone on this server or with chosen people,
 *  each to listen ("Hören") or also to change it ("Bearbeiten"), as far as the server can (Navidrome: only everyone). */
@Composable
fun ShareSheet(state: AppState, server: MusicServer, original: Playlist, onClose: () -> Unit) {
    // Card 7efa5c90: after "Als eigene Kopie anlegen" the sheet goes on with the copy.
    var playlist by remember(original.id) { mutableStateOf(original) }
    ShareSheetFor(state, server, playlist, { playlist = it }, onClose)
}

@Composable
private fun ShareSheetFor(state: AppState, server: MusicServer, playlist: Playlist, onCopy: (Playlist) -> Unit, onClose: () -> Unit) {
    val ink = Ink
    val scope = rememberCoroutineScope()
    var copying by remember { mutableStateOf(false) }
    val (load, _) = rememberLoad(server, playlist.id, "freigabe") { server.sharing(playlist.id) ?: throw ServerError(tr("Dieser Server kann Playlists nicht freigeben.")) }
    var everyone by remember(playlist.id) { mutableStateOf<Boolean?>(null) }
    val levels = remember(playlist.id) { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    val s = load.value
    if (s != null && everyone == null) { everyone = s.everyone; s.users.forEach { levels[it.id] = it.level } }
    fun save() {
        val sh = s ?: return
        scope.launch {
            val ok = withContext(Dispatchers.IO) { server.share(playlist.id, levels.toMap(), everyone == true) }
            val shared = everyone == true || levels.values.any { it != "none" }
            state.notice = when {
                !ok -> tr("Die Freigabe ließ sich nicht speichern.")
                !shared -> tr("„{name}“ ist jetzt nur für dich.", "name" to playlist.name)
                everyone == true -> tr("„{name}“ ist für alle auf diesem Server freigegeben.", "name" to playlist.name)
                else -> tr("„{name}“ ist freigegeben für {value}.", "name" to playlist.name, "value" to (sh.users.filter { levels[it.id] != "none" }.joinToString(", ") { it.name }))
            }
            onClose()
        }
    }
    val editable = s != null && !s.foreign && s.canManage
    val changed = s != null && (everyone != s.everyone || s.users.any { (levels[it.id] ?: "none") != it.level })
    MenuSheet(tr("„{name}“ freigeben", "name" to playlist.name), tr("Ohne Freigabe ist die Playlist nur für dich."), onClose,
        done = if (editable) ({ save() }) else null, changed = changed) {
        when {
            load.loading -> Label(tr("Wird geladen …"), 15f, color = ink.secondary, modifier = Modifier.padding(16.dp))
            load.error != null -> Label(load.error, 15f, color = ink.secondary, lines = 3, modifier = Modifier.padding(16.dp))
            // Olaf 11.11. ("an Erika freigeben … nicht möglich"): another account made it – Emby lets only its maker share it,
            // even an administrator. A copy of one's own can be shared at once, like "Zur Mediathek hinzufügen" in Apple Music.
            s != null && s.foreign -> {
                Label(tr("Diese Playlist hat ein anderes Konto angelegt – freigeben kann sie nur, wer sie angelegt hat. Eine eigene Kopie kannst du sofort freigeben."),
                    15f, color = ink.secondary, lines = 4, modifier = Modifier.padding(16.dp))
                MenuRow(if (copying) tr("Kopie wird angelegt …") else tr("Als eigene Kopie anlegen und freigeben"), Symbol.Share, last = true, color = ink.tint) {
                    if (copying) return@MenuRow
                    copying = true
                    scope.launch {
                        val copy = withContext(Dispatchers.IO) { runCatching { server.createPlaylist(playlist.name, server.playlist(playlist.id).second) }.getOrNull() }
                        copying = false
                        if (copy == null) state.notice = tr("Die Kopie ließ sich nicht anlegen.")
                        else { LoadCache.clear(); state.notice = tr("„{name}“ ist jetzt deine eigene Playlist.", "name" to copy.name); onCopy(copy) }
                    }
                }
            }
            s != null && !s.canManage -> Label(tr("Diese Playlist gehört jemand anderem – freigeben kann nur, wer sie angelegt hat."), 15f,
                color = ink.secondary, lines = 3, modifier = Modifier.padding(16.dp))
            s != null -> {
                ListRow(tr("Alle auf diesem Server"), tr("Jeder Benutzer darf zuhören"), height = 60.dp,
                    trailing = { IosSwitch(everyone == true, tr("Alle auf diesem Server")) { on -> everyone = on
                        if (on) s.users.forEach { if (levels[it.id] == "none") levels[it.id] = "read" } } })
                if (s.perUser) LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(s.users, key = { it.id }) { u ->
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Label(u.name, 17f)
                            val options = listOf("none", "read", "write")
                            Segmented(listOf(tr("Aus"), tr("Hören"), tr("Bearbeiten")), options.indexOf(levels[u.id] ?: "none").coerceAtLeast(0), Modifier.padding(top = 4.dp)) {
                                levels[u.id] = options[it]; if (options[it] == "none") everyone = false
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Card a2888dc6: a title or album by several artists – like Apple Music, a tap on the artist offers each of them. Shown once
 *  the server has answered; a credit none of whose parts is an artist here (a band like "Earth, Wind & Fire") opens directly,
 *  as before. When only some are known ("Electric Callboy, FiNCH" with FiNCH alone), the credit itself is offered too. */
@Composable
fun ArtistChoiceSheet(state: AppState, server: MusicServer, route: Route.ArtistPage) {
    val (load, _) = rememberLoad(route, server) { server.creditedArtists(route.name) }
    val close = { state.artistChoice = null }
    androidx.compose.runtime.LaunchedEffect(load.loading, load.value) {
        if (!load.loading && load.value.isNullOrEmpty()) { close(); state.open(route) }
    }
    val found = load.value.orEmpty()
    if (found.isEmpty()) return
    val whole = found.size < Credits.names(route.name).size
    MenuSheet(route.name, null, close) {
        found.forEachIndexed { i, artist ->
            MenuRow(artist.name, Symbol.Artists, last = !whole && i == found.lastIndex) { close(); state.open(Route.ArtistPage(artist.id, artist.name, route.web)) }
        }
        if (whole) MenuRow(route.name, Symbol.Artists, last = true) { close(); state.open(route) }
    }
}


/** Olaf 12.11.2026: renames a playlist on its server; a pin keeps up with the new name. Says how it went. */
suspend fun renamePlaylist(context: android.content.Context, state: AppState, server: MusicServer, pin: Pin, name: String): Boolean {
    val n = name.trim()
    if (n.isEmpty() || n == pin.name) return false
    val ok = withContext(Dispatchers.IO) { server.renamePlaylist(pin.id, n) }
    val account = state.account?.id ?: ""
    if (ok && Pins.has(context, account, pin.id)) { Pins.toggle(context, account, pin); Pins.toggle(context, account, pin.copy(name = n)) }
    state.generation++
    state.notice = if (ok) tr("„{old}“ heißt jetzt „{name}“.", "old" to pin.name, "name" to n) else tr("„{name}“ ließ sich nicht umbenennen.", "name" to pin.name)
    return ok
}

/** A name to type, like iOS's alert with a text field: Abbrechen · [action]. */
@Composable
fun NameDialog(title: String, start: String, action: String, onClose: () -> Unit, hint: String? = null, onDone: (String) -> Unit) {
    val ink = Ink
    var name by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(start, androidx.compose.ui.text.TextRange(0, start.length))) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose) {
        Column(Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(14.dp)).background(ink.elevated), horizontalAlignment = Alignment.CenterHorizontally) {
            Label(title, 17f, 600, modifier = Modifier.padding(top = 18.dp, start = 16.dp, end = 16.dp))
            Box(Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ink.grouped).padding(10.dp)) {
                if (name.text.isEmpty() && hint != null) Label(hint, 17f, color = ink.tertiary)
                BasicTextField(name, { name = it.copy(text = it.text.take(80)) }, singleLine = true, textStyle = style(17f, color = ink.label), cursorBrush = SolidColor(ink.tint),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (name.text.isNotBlank()) onDone(name.text.trim()) }),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint ?: title })
            }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(ink.separator))
            Row(Modifier.fillMaxWidth().height(44.dp)) {
                Box(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, onClick = onClose), contentAlignment = Alignment.Center) { Label(tr("Abbrechen"), 17f, 400, ink.tint) }
                Box(Modifier.width(0.5.dp).fillMaxHeight().background(ink.separator))
                Box(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, enabled = name.text.isNotBlank()) { onDone(name.text.trim()) }, contentAlignment = Alignment.Center) {
                    Label(action, 17f, 600, if (name.text.isNotBlank()) ink.tint else ink.tertiary) }
            }
        }
    }
}


/** Card c9b15c67: a playlist as a link – the Mixtape. Everyone on this server may add to it (Olaf 06.10.2026); the link goes out
 *  through Android's share sheet. */
suspend fun sendMixtapeLink(context: Context, state: AppState, server: MusicServer, playlistId: String, name: String, tracks: List<Track>) {
    val acc = state.account ?: return
    val id = withContext(Dispatchers.IO) {
        runCatching { server.sharing(playlistId)?.let { sh -> server.share(playlistId, sh.users.associate { it.id to "write" }, everyone = true) } }
        runCatching { server.markMixtape(playlistId) }
        withContext(Dispatchers.Main) { state.generation++ }
        state.shareId(acc, server)
    }
    val shared = SharedList(id, playlistId, name, tracks.map { Wanted(it.title, it.artist) })
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, shared.text())
        .putExtra(android.content.Intent.EXTRA_SUBJECT, tr("Mixtape „{name}“", "name" to name))
    context.startActivity(android.content.Intent.createChooser(send, tr("Mixtape teilen")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Card c3186684 (Olaf 12.11.: „wenn eine playlist geteilt ist, sollte man es sehen können“): who else has it, in words. */
fun sharedLine(s: Sharing?): String? = when {
    s == null -> null
    s.foreign -> tr("Von einem anderen Konto geteilt")
    s.everyone -> tr("Geteilt mit allen auf diesem Server")
    s.users.any { it.level != "none" } -> tr("Geteilt mit {names}", "names" to s.users.filter { it.level != "none" }.joinToString(", ") { it.name })
    else -> null
}


/** What „Aus Mediathek entfernen“ does with a playlist (Olaf 12.11.): [keep] – only out of this user's library, because [others]
 *  have it (or it is not theirs, or that cannot be told); else it is deleted, nobody else had it. */
class RemovePlan(val keep: Boolean, val others: String = "",
                 /** Michelle 12.11.: Navidrome cannot hide per user – a public playlist is not deleted for everyone, it says why. */
                 val blocked: Boolean = false)

/** Blocking. Where the server can hide per user (Emby/Jellyfin) the safe way wins whenever anything is unsure. */
fun removePlan(server: MusicServer, playlistId: String): RemovePlan {
    val canHide = server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin
    if (server.kind == ServerKind.Navidrome) {
        val s = runCatching { server.sharing(playlistId) }.getOrNull() ?: return RemovePlan(false, blocked = true)
        return if (s.everyone || s.foreign || !s.canManage) RemovePlan(false, blocked = true) else RemovePlan(false)
    }
    if (!canHide) return RemovePlan(false)
    val s = runCatching { server.sharing(playlistId) }.getOrNull() ?: return RemovePlan(true)
    val names = s.users.filter { it.level != "none" }.map { it.name }
    return when {
        s.foreign || !s.canManage -> RemovePlan(true)
        s.everyone -> RemovePlan(true, tr("alle auf diesem Server"))
        names.isNotEmpty() -> RemovePlan(true, names.joinToString(", "))
        else -> RemovePlan(false)
    }
}


/** Card c3186684: what a playlist's page learned about its sharing, kept on the phone – the list shows it without asking the
 *  server about every playlist (Olaf's Emby: 145 of them; no swarm of questions). Refreshed whenever a page is opened. */
object SharedSeen {
    private fun prefs(context: Context) = context.getSharedPreferences("geteilt", Context.MODE_PRIVATE)
    fun put(context: Context, account: String, playlistId: String, line: String?) {
        val e = prefs(context).edit(); val k = "$account:$playlistId"
        if (line == null) e.remove(k) else e.putString(k, line)
        e.putLong("zeit:$k", System.currentTimeMillis()); e.apply()
    }
    /** Asked within the last day. */
    fun fresh(context: Context, account: String, playlistId: String): Boolean =
        System.currentTimeMillis() - prefs(context).getLong("zeit:$account:$playlistId", 0L) < 24 * 3_600_000L
    fun get(context: Context, account: String, playlistId: String): String? = prefs(context).getString("$account:$playlistId", null)
}
