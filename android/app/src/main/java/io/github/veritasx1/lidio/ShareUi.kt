package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shares a title as a link through Android's share sheet (Signal, mail …) – only where the user sends it. */
suspend fun shareTrack(context: Context, state: AppState, server: MusicServer, track: Track) {
    val account = state.account ?: return
    val id = withContext(Dispatchers.IO) { state.shareId(account, server) }
    val shared = Shared.of(id, track)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shared.text())
        .putExtra(Intent.EXTRA_SUBJECT, tr("„{title}“ in LiDio", "title" to track.title))
    context.startActivity(Intent.createChooser(send, tr("Lied teilen")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Card 0aaed7d3: an album or an artist's top titles as a list link (like a Mixtape, but without touching the server) – the
 *  receiver's LiDio rebuilds it from the own library. Only where the user sends it. */
suspend fun shareList(context: Context, state: AppState, server: MusicServer, name: String, by: String?, tracks: List<Track>) {
    val account = state.account ?: return
    val id = withContext(Dispatchers.IO) { state.shareId(account, server) }
    val shared = SharedList(id, "", name, tracks.map { Wanted(it.title, it.artist) })
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shared.text(by))
        .putExtra(Intent.EXTRA_SUBJECT, tr("„{title}“ in LiDio", "title" to name))
    context.startActivity(Intent.createChooser(send, tr("Teilen")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** "Als Datei teilen" (Olaf 05.10.2026): the song itself as "Interpret - Titel.mp3" with its details inside. Card da219e16:
 *  it failed now and then, because only the server's MP3 conversion was tried (slow or refused for some files) and a title on
 *  the phone was fetched again. Now in this order, the first that works: the file on the phone (download, completely heard,
 *  or loaded from the internet) → the server's MP3 → the original file from the server. Only to the chosen app. */
/** The title's file on the phone (card 0c2021e9: also for burning with LiBurn) – the first that works: the file on the phone
 *  (download, completely heard, loaded from the internet) → the server's MP3 → the original file from the server. */
suspend fun titleFile(context: Context, state: AppState, server: MusicServer, track: Track, dir: java.io.File, name: String): java.io.File? =
    withContext(Dispatchers.IO) {
        val suffix = (track.suffix ?: "mp3").lowercase().takeIf { it.matches(Regex("[a-z0-9]{2,5}")) } ?: "mp3"
        fun fetch(url: String, out: java.io.File) = runCatching {
            val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 180_000
            try {
                if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
                c.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
            } finally { c.disconnect() }
            out.takeIf { it.length() > 0 }
        }.onFailure { android.util.Log.w("LiDio", "Teilen als Datei: $url", it) }.getOrNull()
        val account = state.account
        val local = WebDownloads.fileFor(track)
            ?: track.path?.takeIf { server.kind == ServerKind.Local || it.startsWith("/") }?.let { java.io.File(it) }?.takeIf { it.isFile }
        val picked = track.path?.takeIf { server.kind == ServerKind.Local && it.startsWith("content:") }?.let { path ->
            runCatching { java.io.File(dir, "$name.$suffix").also { out ->
                context.contentResolver.openInputStream(android.net.Uri.parse(path))!!.use { i -> out.outputStream().use { i.copyTo(it) } } } }.getOrNull() }
        local?.let { java.io.File(dir, "$name.${it.extension}").also { out -> it.copyTo(out, overwrite = true) } }
            ?: picked
            ?: account?.let { Offline.stored(context, it.id, track) }?.let { (key, uri) ->
                java.io.File(dir, "$name.$suffix").takeIf { Offline.copyOut(context, key, uri, it) } }
            ?: server.mp3Url(track)?.let { fetch(it, java.io.File(dir, "$name.mp3")) }
            ?: server.streamUrl(track, 0).takeIf { it.startsWith("http") }?.let { fetch(it, java.io.File(dir, "$name.$suffix")) }
    }

suspend fun shareFile(context: Context, state: AppState, server: MusicServer, track: Track) {
    val name = "${track.artist} - ${track.title}".replace(Regex("""[\\/:*?"<>|]+"""), "_").trim().take(120)
    val dir = java.io.File(context.cacheDir, "teilen").apply { mkdirs(); listFiles()?.filter { it.isFile }?.forEach { it.delete() } }
    state.notice = tr("Wird vorbereitet …")
    val file = titleFile(context, state, server, track, dir, name)
    if (file == null || file.length() == 0L) { state.notice = tr("Die Datei ließ sich nicht holen."); return }
    state.notice = null
    val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".teilen", file)
    val send = Intent(Intent.ACTION_SEND).setType(if (file.extension == "mp3") "audio/mpeg" else "audio/*")
        .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, tr("Lied teilen")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Sharing outlives the menu it starts from (the menu closes at once; preparing a file takes a few seconds). */
private val shareScope = kotlinx.coroutines.MainScope()

/** Teilen: as a link to LiDio, or as the song file – like a small iOS sheet. */
@Composable
fun ShareChoice(state: AppState, server: MusicServer, track: Track, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = shareScope
    MenuSheet(tr("Teilen"), "${track.artist} – ${track.title}", onClose) {
        MenuRow(tr("Link teilen"), Symbol.Share) { onClose(); scope.launch { shareTrack(context, state, server, track) } }
        MenuRow(tr("Als Datei teilen"), Symbol.Downloaded) { onClose(); scope.launch { shareFile(context, state, server, track) } }
    }
}

/** The context menu of a title (long press), like iOS: play next, play last, share, remove the download. */
@Composable
fun TrackMenu(state: AppState, server: MusicServer, track: Track, remove: Pair<String, () -> Unit>? = null, onClose: () -> Unit) {
    val ink = Ink
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var info by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (info) { TrackInfo(state, server, track, onClose); return }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose) {
        Column(Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(14.dp)).background(ink.elevated)) {
            Column(Modifier.padding(16.dp)) {
                Label(track.title, 15f, 600, lines = 2)
                Label(track.artist, 13f, color = ink.secondary)
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(ink.separator))
            ListRow(tr("Als Nächstes spielen"), onClick = { state.playback.playNext(server, track); onClose() }, trailing = { SymbolIcon(Symbol.PlayNext, ink.label, 20.dp) })
            // Michelle 12.11. (Apple-Music abgleich, gap 11): „Sender starten“ – this title, then similar music without end (Autoplay).
            ListRow(tr("Sender starten"), onClick = {
                onClose()
                menuScope.launch {
                    val similar = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { server.similar(track, 30) }.getOrDefault(emptyList()) }
                    state.playback.play(server, listOf(track) + Fewer.filter(context, state.account?.id ?: "", similar.filter { it.id != track.id }))
                    if (!state.playback.autoplay) state.playback.toggleAutoplay()
                    state.notice = tr("Sender zu „{title}“", "title" to track.title)
                }
            }, trailing = { SymbolIcon(Symbol.Sparkles, ink.label, 20.dp) })
            // Michelle 12.11. (Apple-Music abgleich, gap 12): this artist less in Autoplay, stations and mixes – and back again.
            val account = state.account?.id ?: ""
            val fewer = Fewer.has(context, account, track)
            if (track.artist.isNotBlank()) ListRow(if (fewer) tr("{artist} wieder vorschlagen", "artist" to track.artist) else tr("{artist} weniger vorschlagen", "artist" to track.artist),
                onClick = { Fewer.set(context, account, track, !fewer)
                    state.notice = if (fewer) tr("{artist} kommt wieder in Mixen und Autoplay.", "artist" to track.artist)
                        else tr("{artist} kommt nicht mehr in Mixen, Sendern und Autoplay.", "artist" to track.artist); onClose() },
                trailing = { SymbolIcon(if (fewer) Symbol.Plus else Symbol.Close, ink.label, 20.dp) })
            // Olaf 12.11.: a title's cover is its album's – set by hand when it is missing or wrong.
            if (track.albumId != null && (server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin))
                ListRow(tr("Cover wählen …"), onClick = { onClose(); state.open(Route.CoverCrop(track.albumId, track.album.ifEmpty { track.title })) },
                    trailing = { SymbolIcon(Symbol.Albums, ink.label, 20.dp) })
            // Michelle 12.11. (Apple-Music abgleich, gap 9): „Titelinfos“ – what the title is and where it is.
            ListRow(tr("Titelinfos"), onClick = { info = true }, trailing = { SymbolIcon(Symbol.Note, ink.label, 20.dp) })
            ListRow(tr("Zuletzt spielen"), onClick = { state.playback.addToQueue(server, track); onClose() }, trailing = { SymbolIcon(Symbol.PlayLast, ink.label, 20.dp) })
            var picking by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            var mixing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            if (picking) { PlaylistPicker(state, server, listOf(track), mixing) { picking = false; onClose() } }
            ListRow(tr("Zur Playlist hinzufügen …"), onClick = { mixing = false; picking = true }, trailing = { SymbolIcon(Symbol.Playlists, ink.label, 20.dp) })
            // Card b83d7561 (Olaf 13.10.2026): a single title onto a Mixtape, too. Card 0aaed7d3: a title from the internet as well –
            // onto a Mixtape of the own server (LiDio-Lader), e.g. the "Weitere Titel im Netz" on an artist's page.
            if (androidx.compose.runtime.remember(server) { state.addTarget(server) }.hasMixtapes()) ListRow(tr("Zum Mixtape hinzufügen …"), onClick = { mixing = true; picking = true }, trailing = { SymbolIcon(Symbol.CassetteAdd, ink.label, 20.dp) })
            if (server.kind != ServerKind.Local && server.kind != ServerKind.Web && state.account?.let { Offline.stored(context, it.id, track) } == null)
                ListRow(tr("Aufs Telefon laden"), onClick = { state.account?.let { Offline.download(context, it.id, server, listOf(track)) }; onClose() },
                    trailing = { SymbolIcon(Symbol.Downloaded, ink.label, 20.dp) })
            // Card 0aaed7d3 / 95e28659: a title from the internet loads from its menu, too – onto this phone, and onto the own server.
            if (server.kind == ServerKind.Web && track.path?.startsWith("https://") == true && WebDownloads.fileFor(track) == null) {
                val hit = track.asHit(server)
                if (WebDownloads.jobFor(hit.key).let { it == null || it.state == WebJob.State.Failed })
                    ListRow(tr("Laden"), onClick = {
                        WebDownloads.add(context, listOf(hit))
                        state.account?.let { a -> shareScope.launch(Dispatchers.IO) { runCatching { if (Lader.available(a, state.address)) Lader.load(a, state.address, hit) } } }
                        onClose()
                    }, trailing = { SymbolIcon(Symbol.Downloaded, ink.label, 20.dp) })
            }
            val fav = state.playback.isFavorite(track)
            ListRow(if (fav) tr("Aus Favoriten entfernen") else tr("Favorit"), onClick = { state.playback.toggleFavorite(track, server); onClose() },
                trailing = { SymbolIcon(Symbol.Star, ink.label, 20.dp, filled = fav) })
            // Card ebe507ed: a title from the internet loaded onto this phone can go again, too.
            val web = if (server.kind == ServerKind.Web && remove == null) WebDownloads.fileFor(track) else null
            // Michelle 12.11.: say which copy goes – the download, the heard one, or both („Vom Handy entfernen“ takes both).
            val (loaded, heard) = state.account?.let { Offline.copies(context, it.id, track) } ?: (null to null)
            val removeLocal = when {
                loaded != null && heard != null -> tr("Vom Handy entfernen") to { Offline.remove(context, listOf(loaded, heard)) }
                loaded != null -> tr("Download entfernen") to { Offline.remove(context, listOf(loaded)) }
                heard != null -> tr("Gehörte Kopie entfernen") to { Offline.remove(context, listOf(heard)) }
                else -> null
            }
            val red = listOfNotNull(remove, removeLocal,
                web?.let { tr("Download entfernen") to { WebDownloads.delete(context, listOf(it)) } })
            var sharing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            if (sharing) ShareChoice(state, server, track) { sharing = false; onClose() }
            ListRow(tr("Teilen …"), separator = red.isNotEmpty(), onClick = { sharing = true },
                trailing = { SymbolIcon(Symbol.Share, ink.label, 20.dp) })
            // Like iOS: what takes the title away in red, last ("Aus Playlist entfernen", "Download entfernen").
            red.forEachIndexed { i, (label, run) ->
                ListRow(label, separator = i < red.lastIndex, titleColor = Red, onClick = { run(); onClose() },
                    trailing = { SymbolIcon(Symbol.Trash, Red, 20.dp) })
            }
        }
    }
}


/** „Titelinfos“ like Music's „Informationen“: name, artist, album, year, length, format, size, and where the title is. */
@Composable
fun TrackInfo(state: AppState, server: MusicServer, track: Track, onClose: () -> Unit) {
    val ink = Ink
    val context = androidx.compose.ui.platform.LocalContext.current
    val (full, _) = rememberLoad(track.id, server) { runCatching { server.track(track.id) }.getOrNull() ?: track }
    val t = full.value ?: track
    val onPhone = state.account?.let { Offline.stored(context, it.id, t) } != null || WebDownloads.fileFor(t) != null
    val rows = listOfNotNull(
        io.github.veritasx1.lidio.i18n.trc("Titelinfo", "Titel") to t.title, tr("Interpret") to t.artist, t.album.takeIf { it.isNotBlank() }?.let { tr("Album") to it },
        (t.albumArtist?.takeIf { it.isNotBlank() && it != t.artist })?.let { tr("Albuminterpret") to it },
        t.number?.let { tr("Nummer") to (t.disc?.takeIf { d -> d > 1 }?.let { d -> "$d-$it" } ?: it.toString()) },
        t.year?.let { tr("Jahr") to it.toString() },
        t.duration.takeIf { it > 0 }?.let { tr("Dauer") to duration(it) },
        t.suffix?.takeIf { it.isNotBlank() }?.let { tr("Format") to it.uppercase() },
        t.size.takeIf { it > 0 }?.let { tr("Größe") to mb(it) },
        tr("Liegt") to listOfNotNull(if (onPhone) tr("auf dem Handy") else null,
            if (server.kind != ServerKind.Web && server.kind != ServerKind.Local) tr("auf dem Server") else null,
            if (server.kind == ServerKind.Web || t.path?.startsWith("https://") == true) tr("im Netz") else null).joinToString(", "))
    MenuSheet(tr("Titelinfos"), t.title, onClose) {
        rows.forEachIndexed { i, (k, v) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).semantics(mergeDescendants = true) { }) {
                Label(k, 15f, color = ink.secondary, modifier = Modifier.width(110.dp))
                Label(v, 15f, lines = 3, modifier = Modifier.weight(1f))
            }
            if (i < rows.size - 1) Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp).background(ink.separator))
        }
        Spacer(Modifier.height(8.dp))
    }
}


/** Picking mode (ACTION_GET_CONTENT from another app, card 0c46e9ed): a tapped title is handed back instead of played. */
object Picking {
    /** Shown as a lasting bar (Michelle: a 3-s notice was missed, the start page looked like normal LiDio). */
    var aktiv by androidx.compose.runtime.mutableStateOf(false)
    var choose: ((MusicServer, Track) -> Unit)? = null
        set(v) { field = v; aktiv = v != null }

    /** The title as a file in the cache for the calling app; null when it cannot be fetched (the notice says so). */
    suspend fun file(context: Context, state: AppState, server: MusicServer, track: Track): java.io.File? {
        val name = "${track.artist} - ${track.title}".replace(Regex("""[\\/:*?"<>|]+"""), "_").trim().take(120)
        val dir = java.io.File(context.cacheDir, "teilen").apply { mkdirs(); listFiles()?.filter { it.isFile }?.forEach { it.delete() } }
        state.notice = tr("Wird vorbereitet …")
        val f = titleFile(context, state, server, track, dir, name)
        if (f == null || f.length() == 0L) { state.notice = tr("Die Datei ließ sich nicht holen."); return null }
        state.notice = null
        return f
    }
}
