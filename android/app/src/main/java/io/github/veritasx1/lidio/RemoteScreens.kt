package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Arrangement
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** The source mark: a small neutral capsule with the name (no foreign logos). */
@Composable
fun SourceMark(source: Source) {
    val ink = Ink
    val colour = when (source) { Source.Server -> ink.tint; Source.Deezer -> Color(0xFFA238FF); Source.Spotify -> Color(0xFF1DB954); Source.Mixtape -> Color(0xFFFF9F0A) }
    Box(Modifier.clip(RoundedCornerShape(5.dp)).border(1.dp, colour, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 1.dp)
        .semantics { contentDescription = tr("Quelle: {label}", "label" to source.label) }) { Label(source.label, 11f, 700, colour) }
}

/** Search: "Playlists" from the own server and – when switched on – Deezer and Spotify, each with its mark. */
fun LazyListScope.publicPlaylists(state: AppState, server: MusicServer, query: String, own: List<Playlist>, remote: Load<List<RemoteList>>?, onEnableDeezer: () -> Unit) {
    val hasRemote = state.playback.settings.publicSources().isNotEmpty()
    if (own.isEmpty() && remote?.value.isNullOrEmpty() && hasRemote && remote?.loading != true) return
    item { SectionHeader(tr("Playlists")) }
    items(own, key = { "op" + it.id }) { p ->
        ListRow(p.name, tr("{trackCount} Titel", "trackCount" to p.trackCount), onClick = { state.open(Route.PlaylistPage(p.id, p.name, web = server.kind == ServerKind.Web)) }, height = 68.dp,
            leading = { Cover(server.cover(p.coverId, 160), Modifier.size(56.dp), 6.dp) }, trailing = { SourceMark(Source.Server) })
    }
    remote?.value?.let { list ->
        items(list, key = { "r" + it.source + it.id }) { p ->
            ListRow(p.name, listOfNotNull(p.owner.takeIf { it.isNotEmpty() }, tr("{count} Titel", "count" to p.count)).joinToString(" · "),
                onClick = { state.open(Route.RemotePage(p)) }, height = 68.dp,
                leading = { Cover(p.cover, Modifier.size(56.dp), 6.dp) }, trailing = { SourceMark(p.source) })
        }
    }
    remote?.error?.let { item { Label(it, 13f, color = Red, modifier = Modifier.padding(horizontal = 16.dp), lines = 2) } }
    if (!hasRemote) item {
        Column(Modifier.padding(16.dp).clip(RoundedCornerShape(10.dp)).background(Ink.card).clickable(role = Role.Button, onClick = onEnableDeezer).padding(14.dp)) {
            Label(tr("Auch öffentliche Playlists bei Deezer suchen"), 17f, 400, Ink.tint)
            Label(tr("Deine Suchbegriffe gehen dann an Deezer. Abschalten jederzeit unter Mediathek → Einstellungen (⚙︎) → Deezer durchsuchen."), 13f, color = Ink.secondary, lines = 3)
        }
    }
}

/** A public playlist: its titles as the source lists them; "Übertragen" compares them with the own server (card 4). */
@Composable
fun RemoteScreen(state: AppState, server: MusicServer, route: Route.RemotePage) {
    val ink = Ink
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val (load, retry) = rememberLoad(route.list.source, route.list.id) { RemoteTracks.load(state.playback.settings, route.list) }
    // A pasted or shared link knows only the id – name, owner and picture come with the titles.
    val list = load.value?.first ?: route.list
    val web = androidx.compose.runtime.remember { Variant.webServer(context) }
    /** Card c9b15c67: LiDio privat looks in the own library first – what is there plays from the own server, only the rest
     *  comes from the internet (before, a received Mixtape played every title from the internet, sometimes the wrong song). */
    val wantedList = load.value?.second
    var own by remember(wantedList) { mutableStateOf<Map<Int, Track>?>(null) }
    fun ownOf(wanted: List<Wanted>): Map<Int, Track> = if (server.kind == ServerKind.Web) emptyMap()
        else Matcher.run(server, wanted).withIndex().mapNotNull { (i, r) -> r.track?.takeIf { r.match == Match.Found }?.let { i to it } }.toMap()
    if (web != null && wantedList != null) androidx.compose.runtime.LaunchedEffect(wantedList) {
        own = withContext(Dispatchers.IO) { runCatching { ownOf(wantedList) }.getOrDefault(emptyMap()) }
    }
    /** Card 970f3578: playing from here – through the variant's music source (one title found after the other, the first plays at once);
     *  the public LiDio from the own server, as far as it has the titles. [started] already plays: the titles from [from] on follow it. */
    fun playAll(wanted: List<Wanted>, from: Int = 0, shuffled: Boolean = false, started: Track? = null) {
        val order = wanted.indices.toList().let { if (shuffled) it.shuffled() else if (started != null) it.drop(from) else it.drop(from) + it.take(from) }
        scope.launch {
            if (web != null) {
                val mine = own ?: withContext(Dispatchers.IO) { runCatching { ownOf(wanted) }.getOrDefault(emptyMap()) }
                suspend fun pick(i: Int): Pair<MusicServer, Track>? = mine[i]?.let { server to it }
                    ?: withContext(Dispatchers.IO) { MissingHits.find(context, wanted[i].toString()) }?.let { web to it }
                var rest = order
                if (started == null) {
                    var first: Pair<MusicServer, Track>? = null
                    while (first == null && rest.isNotEmpty()) { first = pick(rest.first()); rest = rest.drop(1) }
                    if (first == null) { state.notice = tr("Bei {MUSIC} nichts davon gefunden.", "MUSIC" to Variant.MUSIC); return@launch }
                    state.playback.play(first.first, listOf(first.second))
                }
                rest.forEach { i -> pick(i)?.let { (source, t) -> if (state.playback.current != null) state.playback.addToQueue(source, t) } }
            } else {
                val tracks = order.map { wanted[it] }
                state.notice = tr("Sucht die Titel auf deinem Server …")
                val found = withContext(Dispatchers.IO) { Matcher.run(server, tracks) }.filter { it.match == Match.Found }.mapNotNull { it.track }
                if (found.isEmpty()) state.notice = tr("Keiner dieser Titel liegt auf deinem Server.") else state.playback.play(server, found)
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        // The transfer is a small symbol now, like ↓ on an album: the server with an arrow (Olaf 05.10.2026).
        // Michelle 11.11.: the button came only once the titles were loaded (~6 s for a Deezer list) – the first taps went into nothing.
        // It is there at once; a tap while loading is kept and opens the transfer as soon as the titles are there.
        var wantsTransfer by remember { mutableStateOf(false) }
        fun transfer(wanted: List<Wanted>) { wantsTransfer = false; state.open(Route.ImportWith(list.name, wanted, list.cover, mixtape = list.source == Source.Mixtape)) }
        androidx.compose.runtime.LaunchedEffect(load.value) { val w = load.value?.second; if (wantsTransfer && w != null) transfer(w) }
        NavBar(state, trailing = {
            Box(Modifier.size(36.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .clickable(role = Role.Button, onClickLabel = tr("Auf den Server übertragen")) {
                    val w = load.value?.second
                    if (w != null) transfer(w) else { wantsTransfer = true; state.notice = tr("Playlist wird noch geladen …") }
                }
                .semantics { contentDescription = tr("Auf den Server übertragen") }, contentAlignment = Alignment.Center) {
                SymbolIcon(Symbol.ServerDown, if (load.value == null) ink.tertiary else ink.tint, 24.dp)
            }
        })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Cover(list.cover, Modifier.size(240.dp), 10.dp)
                    Label(list.name, 22f, 700, modifier = Modifier.padding(top = 16.dp, start = 24.dp, end = 24.dp), lines = 2, align = TextAlign.Center)
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SourceMark(list.source)
                        if (list.owner.isNotEmpty()) Label(tr("  von {owner}", "owner" to list.owner), 13f, color = ink.secondary)
                    }
                }
            }
            loading(load, retry) { (_, wanted) ->
                item {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Capsule(Symbol.Play, tr("Wiedergabe"), Modifier.weight(1f)) { playAll(wanted) }
                        Capsule(Symbol.Shuffle, tr("Zufall"), Modifier.weight(1f)) { playAll(wanted, shuffled = true) }
                    }
                    Label(if (web != null) tr("Was in deiner Mediathek liegt, spielt von deinem Server, die übrigen Titel über {MUSIC}, ↓ lädt sie. Oben rechts überträgst du die ganze Playlist auf deinen Server.", "MUSIC" to Variant.MUSIC)
                        else tr("Antippen spielt einen Titel von deinem Server, wenn er dort liegt. Oben rechts überträgst du die Playlist auf deinen Server."),
                        13f, color = ink.secondary, lines = 3, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
                }
                val mine = own
                if (web != null && mine != null) item {
                    // Covers and lengths of the missing ones come in one after the other in the background, without tapping.
                    androidx.compose.runtime.LaunchedEffect(wanted, mine) {
                        wanted.forEachIndexed { i, w -> if (i !in mine && MissingHits.known(context, w.toString()) == null) {
                            withContext(Dispatchers.IO) { MissingHits.find(context, w.toString()) }; MissingTick.value.intValue++ } }
                    }
                }
                // Until the own library has answered, the titles as sent – neither from the server nor from the internet yet.
                if (web != null && mine == null) itemsIndexed(wanted, key = { i, w -> "s$i$w" }) { i, w ->
                    ListRow(w.title, w.artist, height = 60.dp, leading = { Cover(w.cover, Modifier.size(48.dp), 5.dp) })
                }
                if (web != null && mine != null) itemsIndexed(wanted, key = { i, w -> "w$i$w" }) { i, w ->
                    // Like a playlist in Apple Music: cover, title, artist – no numbers, own and internet rows alike.
                    val t = mine[i]
                    if (t != null) TrackRow(state, server, t) { state.playback.play(server, listOf(t)); playAll(wanted, from = i + 1, started = t) }
                    else MissingTrackRow(state, w.toString(), dim = false, cover = w.cover) { t -> state.playback.play(web, listOf(t)); playAll(wanted, from = i + 1, started = t) }
                }
                if (web == null) itemsIndexed(wanted) { i, w -> ListRow(w.title, w.artist, height = 60.dp, leading = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Label("${i + 1}", 15f, color = ink.secondary, tabular = true, modifier = Modifier.padding(end = 10.dp))
                            Cover(w.cover, Modifier.size(48.dp), 5.dp)
                        } },
                    onClick = {
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { Matcher.run(server, listOf(w)) }.first()
                            val t = r.track
                            if (r.match != Match.Missing && t != null) state.playback.play(server, listOf(t)) else state.notice = tr("„{title}“ liegt nicht auf deinem Server.", "title" to w.title)
                        }
                    },
                    trailing = {
                        // Card 5f02495f: not on the server (that is why it is listed here), not on the phone; LiDio öffentlich has no internet.
                        PlaceSymbols(Place(Have.No), Place(Have.No), if (Variant.PRIVATE) Place(Have.Unknown) else null, Modifier.padding(end = 6.dp))
                        if (w.seconds > 0) Label(duration(w.seconds), 13f, color = ink.secondary, tabular = true)
                    }) }
            }
        }
    }
}

/** Settings: Deezer on/off, Spotify's own app. */
@Composable
fun PublicSettings(state: AppState) {
    val ink = Ink
    val settings = state.playback.settings
    var deezer by remember { mutableStateOf(settings.deezer) }
    var profile by remember { mutableStateOf(settings.deezerUser) }
    var id by remember { mutableStateOf(settings.spotifyId) }
    var secret by remember { mutableStateOf(settings.spotifySecret) }
    Label(tr("ÖFFENTLICHE PLAYLISTS"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, bottom = 6.dp))
    Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
        ListRow(tr("Deezer durchsuchen"), tr("Ohne Konto – Suchbegriffe gehen an Deezer"), height = 60.dp,
            trailing = { IosSwitch(deezer, tr("Deezer durchsuchen")) { deezer = it; settings.deezer = it } })
        // Michelle 12.11. (card ac77686d): the cover question to Deezer, on its own switch (LiDio privat only – only it fetches from the net).
        if (Variant.PRIVATE) {
            var covers by remember { mutableStateOf(settings.realCovers) }
            ListRow(tr("Echte Albumcover (Deezer)"), tr("Für Titel aus dem Netz: Interpret und Titel gehen an Deezer"), height = 60.dp,
                trailing = { IosSwitch(covers, tr("Echte Albumcover (Deezer)")) { covers = it; settings.realCovers = it } })
        }
        // Card ad6de1a3: the own Deezer profile – its public playlists under Mediathek › Playlists.
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(tr("Dein Deezer-Profil"), 15f, modifier = Modifier.padding(end = 12.dp))
            Box(Modifier.weight(1f)) {
                if (profile.isEmpty()) Label(tr("Link oder Nummer"), 15f, color = ink.tertiary)
                BasicTextField(profile, { v -> profile = v; settings.deezerUser = DeezerPlaylists.profileId(v) ?: "" }, singleLine = true,
                    textStyle = style(15f, color = ink.label), cursorBrush = SolidColor(ink.tint),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = tr("Dein Deezer-Profil") })
            }
        }
        for ((label, value, set) in listOf(Triple("Spotify-Client-ID", id, { v: String -> id = v; settings.spotifyId = v }),
            Triple("Spotify-Secret", secret, { v: String -> secret = v; settings.spotifySecret = v }))) {
            Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(label, 15f, modifier = Modifier.padding(end = 12.dp))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Label(tr("leer"), 15f, color = ink.tertiary)
                    BasicTextField(value, set, singleLine = true, textStyle = style(15f, color = ink.label), cursorBrush = SolidColor(ink.tint),
                        visualTransformation = if (label.endsWith("Secret")) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label })
                }
            }
        }
    }
    // Card ad6de1a3: signing in at Spotify with the own app (PKCE) – the own playlists, private ones too.
    val context = androidx.compose.ui.platform.LocalContext.current
    var signedIn by remember { mutableStateOf(SpotifyLogin.signedIn(context)) }
    if (id.isNotBlank()) Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
        ListRow(if (signedIn) tr("Bei Spotify abmelden") else tr("Bei Spotify anmelden"),
            if (signedIn) tr("Deine Spotify-Playlists stehen unter Playlists") else tr("Öffnet Spotify im Browser"), height = 60.dp, titleColor = ink.tint,
            onClick = {
                if (signedIn) { SpotifyLogin.signOut(context); signedIn = false }
                else context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, SpotifyLogin.start(context, id.trim())))
            })
    }
    if (id.isNotBlank()) Label(tr("In deiner Spotify-App (developer.spotify.com) muss als Redirect URI {uri} eingetragen sein.", "uri" to SpotifyLogin.REDIRECT),
        13f, color = ink.secondary, lines = 3, modifier = Modifier.padding(start = 32.dp, end = 32.dp, bottom = 6.dp))
    // Olaf 08.10.2026: „mit dem Hinweis, dass der Datenfluss an Deezer oder Spotify außerhalb des scopes der app liegt und in der
    // Verantwortung des Nutzers ist“.
    Label(tr("Was du hier mit Deezer oder Spotify verbindest, geht an diese Dienste – das liegt außerhalb von LiDio und in deiner Verantwortung. Dein Deezer-Profil: in Deezer unter Profil › Teilen den Link kopieren, nur öffentliche Playlists erscheinen."),
        13f, color = ink.secondary, lines = 6, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 6.dp))
    Label(tr("Für Spotify brauchst du eine eigene App unter developer.spotify.com (Client-ID und Secret). Spotifys eigene Redaktions-Playlists sind für neue Apps gesperrt, Playlists von Nutzern gehen. Das Secret bleibt verschlüsselt auf dem Gerät."),
        13f, color = ink.secondary, lines = 6, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 6.dp, bottom = 20.dp))
}
