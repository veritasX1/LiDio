package io.github.veritasx1.lidio

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.interaction.collectIsDraggedAsState

import io.github.veritasx1.lidio.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.zIndex
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

// ---------- building blocks ----------

/** The navigation bar of a pushed page: "‹ Mediathek" in tint on the left, the title small in the middle. */
@Composable
fun NavBar(state: AppState, title: String = "", clear: Boolean = false, trailing: (@Composable () -> Unit)? = null) {
    val ink = Ink
    val stack = state.stack()
    val previous = stack.getOrNull(stack.size - 2)?.let(::titleOf) ?: state.tab.label
    // iOS 26: back is a round glass button (no text), toolbar buttons sit in glass too.
    if (LocalModern.current) {
        // Michelle 0.4.3z (59ffe2fe): a fixed 180-dp title lay on "Bearbeiten" – it gets the room between back and the buttons on the
        // right: centred while that fits (iOS), otherwise moved beside back, shortened with "…".
        androidx.compose.ui.layout.Layout(content = {
            Box(Modifier.padding(start = 16.dp)) { GlassCircle(Symbol.ChevronLeft, tr("Zurück zu {previous}", "previous" to previous)) { state.back() } }
            Label(title, 17f, 600, align = TextAlign.Center)
            trailing?.let { Box(Modifier.padding(end = 16.dp).height(44.dp).glass(RoundedCornerShape(22.dp), 6.dp)
                .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                androidx.compose.runtime.CompositionLocalProvider(LocalInBarGlass provides true) { it() } } } ?: Box(Modifier)
        }, modifier = Modifier.fillMaxWidth().background(if (clear) Color.Transparent else ink.background)
            .windowInsetsPadding(WindowInsets.statusBars).height(56.dp)) { parts, limits ->
            val loose = limits.copy(minWidth = 0, minHeight = 0)
            val back = parts[0].measure(loose)
            val tail = parts[2].measure(loose)
            val gap = 8.dp.roundToPx()
            val full = limits.maxWidth
            val side = maxOf(back.width, tail.width) + gap
            val (room, from) = if (full - 2 * side >= 96.dp.roundToPx()) (full - 2 * side) to side
                else (full - back.width - tail.width - 2 * gap).coerceAtLeast(0) to (back.width + gap)
            val text = parts[1].measure(androidx.compose.ui.unit.Constraints(maxWidth = room))
            val height = limits.maxHeight
            layout(full, height) {
                back.place(0, (height - back.height) / 2)
                text.place(from + (room - text.width) / 2, (height - text.height) / 2)
                tail.place(full - tail.width, (height - tail.height) / 2)
            }
        }
        return
    }
    Box(Modifier.fillMaxWidth().background(ink.background).windowInsetsPadding(WindowInsets.statusBars).height(44.dp)) {
        Row(Modifier.align(Alignment.CenterStart).clickable(role = Role.Button, onClickLabel = tr("Zurück")) { state.back() }
            .padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SymbolIcon(Symbol.ChevronLeft, ink.tint, 22.dp, weight = 2.4f)
            Label(previous, 17f, 400, ink.tint, Modifier.padding(start = 2.dp).width(120.dp))
        }
        Label(title, 17f, 600, modifier = Modifier.align(Alignment.Center).width(180.dp), align = TextAlign.Center)
        trailing?.let { Box(Modifier.align(Alignment.CenterEnd).padding(end = 12.dp)) { it() } }
    }
}

fun titleOf(route: Route): String = when (route) {
    Route.Library -> tr("Mediathek"); Route.Artists -> tr("Interpreten"); Route.Albums -> tr("Alben"); Route.Tracks -> tr("Titel")
    Route.Playlists -> tr("Playlists"); Route.Servers -> tr("Einstellungen"); Route.Downloaded -> tr("Geladen"); Route.Import -> tr("Importieren"); Route.Upload -> tr("Hochladen"); Route.Cd -> tr("Audio-CD"); Route.Mixtapes -> tr("Mixtapes"); is Route.AddMusic -> route.name; is Route.CoverCrop -> tr("Cover"); Route.Skins -> tr("Skins"); Route.Web -> tr("Aus dem Netz"); Route.Favorites -> tr("Lieblingstitel"); is Route.GenrePage -> GenreNames.local(route.genre.name); is Route.MixPage -> if (route.kind == "favoriten") tr("Lieblings-Mix") else tr("Neu entdecken"); Route.Guide -> tr("Anleitung"); Route.Licenses -> tr("Lizenzen")
    Route.New -> tr("Neu")
    is Route.RemotePage -> route.list.name; is Route.ImportWith -> tr("Importieren")
    is Route.ArtistPage -> route.name; is Route.AlbumPage -> tr("Album"); is Route.PlaylistPage -> route.name
    is Route.ShowPage -> route.title
    is Route.SeriesPage -> route.name
    is Route.AuthorBooksPage -> route.name
    is Route.RadioList -> route.title
    is Route.RadioFacets -> RadioFacetTitle(route.kind)
    Route.RadioRecordings -> tr("Aufnahmen")
    Route.RadioSnippets -> tr("Radio-Mitschnitte")
    Route.RadioPlanList -> tr("Geplante Aufnahmen")
}

fun LazyListScope.largeTitle(text: String, trailing: (@Composable () -> Unit)? = null, topInset: Boolean = true) {
    item {
        // Michelle 11.11. (card f33cfee4): at 200 % „Mediathek“ beside „Bearbeiten“ and the gear became „Media…“ – with big text the
        // buttons get a line of their own above and the title its whole width, breaking if it must (iOS's large title, Dynamic Type).
        if (trailing != null && androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f) {
            Column(Modifier.fillMaxWidth().then(if (topInset) Modifier.windowInsetsPadding(WindowInsets.statusBars) else Modifier)
                .padding(start = 16.dp, end = 16.dp, top = if (topInset) 12.dp else 0.dp, bottom = 6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { trailing() }
                Label(text, 34f, 700, lines = 3, modifier = Modifier.fillMaxWidth().semantics { heading() })
            }
            return@item
        }
        Row(Modifier.fillMaxWidth().then(if (topInset) Modifier.windowInsetsPadding(WindowInsets.statusBars) else Modifier)
            .padding(start = 16.dp, end = 16.dp, top = if (topInset) 12.dp else 0.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
            Label(text, 34f, 700, modifier = Modifier.weight(1f).semantics { heading() })
            trailing?.invoke()
        }
    }
}

@Composable
fun Waiting() = Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { Label(tr("Wird geladen …"), 15f, color = Ink.secondary) }

@Composable
fun Failed(text: String, retry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SymbolIcon(Symbol.Missing, Ink.secondary, 40.dp)
        Label(text, 17f, 500, modifier = Modifier.padding(top = 12.dp), lines = 3, align = TextAlign.Center)
        Label(tr("Erneut versuchen"), 17f, 400, Ink.tint, Modifier.padding(top = 12.dp).clickable(role = Role.Button, onClick = retry))
    }
}

fun <T> LazyListScope.loading(load: Load<T>, retry: () -> Unit, content: LazyListScope.(T) -> Unit) {
    when {
        load.value != null -> content(load.value)
        load.error != null -> item { Failed(load.error, retry) }
        else -> item { Waiting() }
    }
}

/** An album tile: square art, title, artist (Apple Music's grid). */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun AlbumTile(server: MusicServer, album: Album, width: Dp?, state: AppState? = null, onClick: () -> Unit) {
    // Long press: iOS's context menu (play, next, add to a playlist, pin).
    var menu by remember { mutableStateOf(false) }
    if (menu && state != null) CollectionMenu(state, server, Pin("album", album.id, album.title, album.coverId, server.kind == ServerKind.Web), album.artist) { menu = false }
    Column((if (width != null) Modifier.width(width) else Modifier)
        .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = if (state != null) ({ menu = true }) else null, onLongClickLabel = tr("Mehr"))
        .semantics { contentDescription = tr("{title} von {artist}", "title" to album.title, "artist" to album.artist) }) {
        Cover(server.cover(album.coverId, 400), Modifier.fillMaxWidth().aspectRatio(1f), 8.dp,
            fallback = if (album.coverId == null) ({ server.albumCoverFallback(album.id, 400) }) else null)
        Label(album.title, 13f, 500, modifier = Modifier.padding(top = 6.dp))
        Label(album.artist, 13f, color = Ink.secondary)
    }
}

fun LazyListScope.albumGrid(state: AppState, server: MusicServer, albums: List<Album>) {
    val shown = if (state.playback.settings.hideDuplicates) Duplicates.albums(albums) else albums
    // Card 121e96f0 (Michelle: after a jump the albums slid back to „-Q-“): rows with keys, so rows put in front keep the place.
    items(shown.chunked(2), key = { row -> "albenzeile-" + row.first().id }) { row ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            row.forEach { album -> Box(Modifier.weight(1f)) { AlbumTile(server, album, null, state) { state.open(Route.AlbumPage(album.id, web = server.kind == ServerKind.Web)) } } }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/** A title row: art (or the number on album pages), title, artist; the playing one marked in tint. */
@Composable
fun TrackRow(state: AppState, server: MusicServer, track: Track, number: Int? = null, showArt: Boolean = true,
             subtitle: String? = if (number == null) track.artist else null,
             /** Off in rows that are swiped through sideways (pages of titles): there a sideways swipe turns the page. */
             swipeable: Boolean = true,
             /** Cards d1799111/ebe507ed: "Aus Playlist entfernen", "Download entfernen" … – red in the menu, and the swipe to the left. */
             remove: Pair<String, () -> Unit>? = null, onClick: () -> Unit) {
    val ink = Ink
    // Card ff0a17f0: a title from the internet that plays from the own server is playing all the same.
    val playing = state.playback.current?.id.let { id -> id != null && (id == track.id ||
        (server.kind == ServerKind.Web && OwnMatches.found.isNotEmpty() && OwnMatches.found[track.asHit(server).key]?.id == id)) }
    // Card 2c35cd98 / Olaf 05.10.2026: what the source cannot deliver is grey and does not pretend to play or load.
    val unavailable = state.playback.isUnavailable(track)
    var menu by remember { mutableStateOf(false) }
    if (menu) TrackMenu(state, server, track, remove) { menu = false }
    // iOS: swipe a title to the right → "Als Nächstes", to the left → "Zuletzt spielen" – or, where it can go, red: remove it.
    var swipe by remember(track.id) { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val limit = with(androidx.compose.ui.platform.LocalDensity.current) { 96.dp.toPx() }
    Box(Modifier.fillMaxWidth().pointerInput(track.id, swipeable) {
        if (!swipeable) return@pointerInput
        detectHorizontalDragGestures(onDragEnd = {
            if (swipe > limit) { state.playback.playNext(server, track); state.notice = tr("„{title}“ kommt als Nächstes.", "title" to track.title) }
            else if (swipe < -limit && remove != null) remove.second()
            else if (swipe < -limit) { state.playback.addToQueue(server, track); state.notice = tr("„{title}“ kommt zuletzt.", "title" to track.title) }
            swipe = 0f
        }, onDragCancel = { swipe = 0f }) { _, dx -> swipe = (swipe + dx).coerceIn(-limit * 1.4f, limit * 1.4f) }
    }) {
        if (swipe != 0f) Row(Modifier.matchParentSize().background(if (swipe > 0) Color(0xFF5856D6) else if (remove != null) Red else Color(0xFFFF9500)).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (swipe > 0) Arrangement.Start else Arrangement.End) {
            SymbolIcon(if (swipe > 0) Symbol.PlayNext else if (remove != null) Symbol.Trash else Symbol.PlayLast, Color.White, 22.dp)
        }
        Box(Modifier.graphicsLayer { translationX = swipe }.background(if (swipe != 0f) ink.background else Color.Transparent)) {
    // Michelle 11.11. (200 %): in very large text the three symbols go under the title and the title may take two lines.
    val big = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f
    val context = androidx.compose.ui.platform.LocalContext.current
    val places: @Composable (compact: Boolean) -> Unit = { compactPlaces ->
            // Card 2aaf09ce: loading → a filling ring, waiting → a still dotted ring, loaded → the small arrow.
            val key = state.account?.let { Offline.downloadKey(it.id, track) }
            Offline.revision.intValue   // card 8df487e8: redraw when a download is removed
            // Card 5f02495f (Olaf 11.11.2026): always three symbols – phone · server · internet, red where the title is, grey where
            // not. Only what LiDio knows already; nothing is asked per row. A grey phone loads it onto this phone, the ring shows there.
            when {
                unavailable -> {}
                // Card 567ef35c: this title is being fetched – spinning until its first sound, "!" with the reason if that failed.
                RowLoading(state.playback, track, ink.secondary, 16.dp) -> Box(Modifier.padding(end = 4.dp))
                else -> {
                    val web = server.kind == ServerKind.Web
                    val hitKey = if (web) track.asHit(server).key else null
                    // Card b226dc81: an internet row asks the own server once, quietly, whether it has the title.
                    if (web && Variant.PRIVATE) LaunchedEffect(hitKey) { OwnMatches.want(state, server, track) }
                    val ownCopy = hitKey?.let { OwnMatches.found[it] }
                    val onPhone = server.kind == ServerKind.Local || (web && WebDownloads.fileFor(track) != null) || WebDownloads.copyOf(track) != null ||
                        (ownCopy != null && state.account?.let { Offline.stored(context, it.id, ownCopy) } != null) ||
                        (!web && state.account?.let { Offline.stored(context, it.id, track) } != null)
                    val live = if (!web && key != null && key in Offline.live) (Offline.live[key] ?: Float.NaN) else null
                    val onServer = when {
                        !web && server.kind != ServerKind.Local -> Have.Yes
                        hitKey != null && (Keep.isOnServer(context, hitKey) || OwnCopy.of(context, hitKey) != null || hitKey in OwnMatches.found) -> Have.Yes
                        hitKey != null && OwnMatches.checked[hitKey] == true -> Have.No
                        else -> Have.Unknown
                    }
                    val onWeb = if (web) Have.Yes else Have.Unknown
                    PlaceSymbols(
                        Place(if (onPhone) Have.Yes else Have.No, live,
                            onTap = if (!web) ({ state.account?.let { a -> Offline.download(context, a.id, server, listOf(track)) }; Unit }) else null,
                            tapLabel = tr("Auf dieses Telefon laden")),
                        if (hitKey != null && onServer != Have.Yes) serverPlace(context, hitKey, onServer) else Place(onServer),
                        if (Variant.PRIVATE) Place(onWeb) else null,
                        compact = compactPlaces)
                }
            }
    }
    ListRow(track.title, if (unavailable) tr("Nicht verfügbar") else subtitle, titleLines = if (big) 2 else 1,
        onClick = if (unavailable) ({ state.notice = tr("„{title}“ ist zurzeit nicht verfügbar.", "title" to track.title) }) else onClick,
        onLongClick = { if (!unavailable) menu = true },
        titleColor = if (unavailable) ink.tertiary else if (playing) ink.tint else ink.label, height = if (showArt) 60.dp else 48.dp,
        leading = {
            if (showArt) Cover(server.cover(track, 120), Modifier.size(48.dp).graphicsLayer { alpha = if (unavailable) 0.35f else 1f }, 5.dp)
            // Michelle 11.11. (200 %): "10" and up showed only "…" – the column grows with the text.
            else Box(Modifier.widthIn(min = NumberColumn), contentAlignment = Alignment.Center) {
                if (playing) SymbolIcon(Symbol.SpeakerHigh, ink.tint, 16.dp)
                else Label("${number ?: ""}", 15f, color = ink.secondary, tabular = true)
            }
        },
        below = if (big) ({ Box(Modifier.padding(top = 4.dp)) { places(false) } }) else null,
        // Card cb121663 (Olaf: „titel … zu stark abgeschnitten“): the symbols small in front of the artist; in lists with covers
        // (playlists, the internet's lists) no length either – like Apple Music. Album pages keep it.
        subtitlePrefix = if (!big) ({ places(true) }) else null,
        trailing = {
            if (track.duration > 0 && !big && !showArt) Label(duration(track.duration), 13f, color = ink.secondary, tabular = true)
            // From the internet: tap plays (streamed), ↓ loads it into "Aus dem Netz" (card 6c9ba022).
            if (server.kind == ServerKind.Web && !unavailable) Box(Modifier.padding(start = 4.dp)) { WebLoadButton(track.asHit(server), state) }
        })
        }
    }
}

// ---------- tabs ----------

@Composable
fun StartScreen(state: AppState, server: MusicServer) {
    // Michelle 12.11.: with „Hörverlauf verwenden“ off, Start shows nothing that comes from one's listening.
    val history = state.playback.settings.useHistory
    val (recent, retryRecent) = rememberLoad(server, state.generation, history) { if (history) server.albums(AlbumOrder.Recent, 20) else emptyList() }
    val (newest, retryNewest) = rememberLoad(server, state.generation) { server.albums(AlbumOrder.Newest, 20) }
    val (frequent, _) = rememberLoad(server, state.generation, history) { if (history) server.albums(AlbumOrder.Frequent, 20) else emptyList() }
    val (lists, retryLists) = rememberLoad(server, state.generation) { if (server.kind == ServerKind.Web) server.playlists() else emptyList() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
        largeTitle(tr("Start"))
        newReleases(state, server)
        item { SectionHeader(tr("Top-Auswahl für dich")) }
        item { TopPicks(state, server, recent.value.orEmpty()) }
        if (recent.value?.isNotEmpty() == true) { item { SectionHeader(tr("Zuletzt gespielt")) }; item { AlbumRow(state, server, recent.value) } }
        if (server.kind == ServerKind.Web) {
            // LiDio privat without server (card d1f83bf9): what is current – the charts and the web source's playlists first.
            item { SectionHeader(tr("Charts & Playlists")) }
            loading(lists, retryLists) { item { PlaylistRow(state, server, it) } }
        }
        // iOS 26 "Top-Auswahl für dich": tall cards – the mixes made from the own library, then what was played lately.
        item { SectionHeader(if (server.kind == ServerKind.Web) "Neuerscheinungen" else tr("Neu hinzugefügt")) }
        if (newest.error == null || recent.error == null) loading(newest, retryNewest) { item { AlbumRow(state, server, it) } }
        if (frequent.value?.isNotEmpty() == true && frequent.value != recent.value) { item { SectionHeader(tr("Oft gehört")) }; item { AlbumRow(state, server, frequent.value) } }
        if (recent.error != null && newest.error != null) item {
            Failed(recent.error, retryRecent)
            Label(tr("Geladene Musik ansehen"), 17f, 400, Ink.tint, Modifier.fillMaxWidth().clickable(role = Role.Button) {
                state.tab = Tab.Library; state.stacks[Tab.Library] = listOf(Route.Library, Route.Downloaded) }.padding(8.dp), align = TextAlign.Center)
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** Card b9812a3d (Michelle and Claude 26.11.: five tabs, as the HIG wants): what was the "Neu" tab is a row at the top of
 *  Start – the newest albums of the same source as the "Neu" page (same cache, so the page opens filled), "Alle anzeigen" opens
 *  it. While it loads, tiles stand there breathing – never an empty gap. */
fun LazyListScope.newReleases(state: AppState, server: MusicServer) {
    item(key = "neu-erschienen") {
        val context = androidx.compose.ui.platform.LocalContext.current
        // Under Robolectric the own (made-up) server: the web source would ask the internet from every Start test.
        val source = remember(server) { if (server.kind == ServerKind.Web || UnderTest) server else Variant.webServer(context) ?: server }
        val (albums, retry) = rememberCachedLoad("neu:alben:${source.kind}", source, state.generation) { source.albums(AlbumOrder.Newest, 30) }
        Column {
            SectionHeader(tr("Neu erschienen"), tr("Alle anzeigen")) { state.open(Route.New) }
            when {
                albums.value != null -> if (albums.value.isNotEmpty()) AlbumStrip(state, source, albums.value.take(12))
                    else Label(tr("Noch nichts Neues."), 15f, color = Ink.secondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                albums.error != null -> Failed(albums.error, retry)
                else -> TilesWaiting()
            }
        }
    }
}

/** Squares that breathe while a row of albums loads (Olaf 25.10.: waiting is never a still picture). */
@Composable
fun TilesWaiting(count: Int = 4) {
    val ink = Ink
    val glow = if (UnderTest) remember { androidx.compose.runtime.mutableFloatStateOf(0.5f) }
        else androidx.compose.animation.core.rememberInfiniteTransition(label = "Kacheln").animateFloat(0.35f, 0.8f,
            androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900), androidx.compose.animation.core.RepeatMode.Reverse), label = "Atem")
    val label = tr("Wird geladen")
    Row(Modifier.padding(horizontal = 16.dp).semantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(count) {
            Column(Modifier.width(160.dp)) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f).graphicsLayer { alpha = glow.value }.background(ink.fill, RoundedCornerShape(8.dp)))
                Box(Modifier.padding(top = 8.dp).width(110.dp).height(10.dp).graphicsLayer { alpha = glow.value }.background(ink.fill, RoundedCornerShape(5.dp)))
                Box(Modifier.padding(top = 6.dp).width(70.dp).height(10.dp).graphicsLayer { alpha = glow.value * 0.7f }.background(ink.fill, RoundedCornerShape(5.dp)))
            }
        }
    }
}

/** Card aa4e2bc5 (Apple Music): a row starts with its first tile on the left – what comes in at the front later (before anyone
 *  swiped) stands there fully, instead of the row holding on to the tile it showed first. */
@Composable
fun rememberRowAtStart(first: Any?): androidx.compose.foundation.lazy.LazyListState {
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(dragged) { if (dragged) touched = true }
    LaunchedEffect(first) { if (!touched && first != null) list.scrollToItem(0) }
    return list
}

@Composable
private fun AlbumRow(state: AppState, server: MusicServer, all: List<Album>) {
    val albums = if (state.playback.settings.hideDuplicates) Duplicates.albums(all) else all
    LazyRow(state = rememberRowAtStart(albums.firstOrNull()?.id), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(albums, key = { it.id }) { album -> AlbumTile(server, album, 160.dp, state) { state.open(Route.AlbumPage(album.id, web = server.kind == ServerKind.Web)) } }
    }
}

/** Playlists as tiles, two per row down the page (a category with nothing else on it). */
fun LazyListScope.playlistGrid(state: AppState, server: MusicServer, lists: List<Playlist>) {
    items(lists.chunked(2), key = { row -> "pg" + row.first().id }) { row ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { p ->
                Column(Modifier.weight(1f).clickable(role = Role.Button) { state.open(Route.PlaylistPage(p.id, p.name, web = server.kind == ServerKind.Web)) }) {
                    Cover(server.playlistCover(p, 400), Modifier.fillMaxWidth().aspectRatio(1f), 8.dp)
                    Label(p.name, 15f, 500, modifier = Modifier.padding(top = 6.dp), lines = 2)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                    if (p.mixtape) { SymbolIcon(Symbol.Cassette, Ink.secondary, 14.dp); Box(Modifier.width(4.dp)) }
                    Label(listOfNotNull(if (p.mixtape) tr("Mixtape") else null, if (p.trackCount > 0) tr("{trackCount} Titel", "trackCount" to p.trackCount) else null).joinToString(" · "),
                        13f, color = Ink.secondary)
                }
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/** Playlists as large tiles in a row. */
@Composable
fun PlaylistRow(state: AppState, server: MusicServer, lists: List<Playlist>) {
    LazyRow(state = rememberRowAtStart(lists.firstOrNull()?.id), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(lists, key = { it.id }) { p ->
            Column(Modifier.width(160.dp).clickable(role = Role.Button) { state.open(Route.PlaylistPage(p.id, p.name, web = server.kind == ServerKind.Web)) }) {
                Cover(server.playlistCover(p, 320), Modifier.size(160.dp), 8.dp)
                Label(p.name, 15f, 500, modifier = Modifier.padding(top = 6.dp), lines = 2)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (p.mixtape) { SymbolIcon(Symbol.Cassette, Ink.secondary, 14.dp); Box(Modifier.width(4.dp)) }
                    Label(listOfNotNull(if (p.mixtape) tr("Mixtape") else null, if (p.trackCount > 0) tr("{trackCount} Titel", "trackCount" to p.trackCount) else null).joinToString(" · "),
                        13f, color = Ink.secondary)
                }
            }
        }
    }
}

@Composable
fun LibraryScreen(state: AppState, server: MusicServer) {
    val ink = Ink
    val (newest, retry) = rememberLoad(server, state.generation) { server.albums(AlbumOrder.Newest, 24) }
    // iOS: "Bearbeiten" – which sections the library shows (kept on the phone).
    val prefs = remember { state.accounts.context.getSharedPreferences("einstellungen", android.content.Context.MODE_PRIVATE) }
    var hidden by remember { mutableStateOf(prefs.getStringSet("mediathekAus", emptySet()).orEmpty()) }
    var editing by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
        largeTitle(tr("Mediathek"), trailing = {
            // Card 230b252e: glass like „Zurück“ (Modern).
            TopTextButton(if (editing) tr("Fertig") else tr("Bearbeiten"), bold = editing) { editing = !editing }
            Box(Modifier.width(8.dp))
            // Olaf 05.10.2026: the settings behind a gear, not a server symbol.
            TopSymbolButton(Symbol.Gear, tr("Einstellungen")) { state.open(Route.Servers) }
        })
        // iOS 26: what is pinned stands above everything (long press on an album or a playlist → Anheften).
        item { PinnedGrid(state, server) }
        val entries = listOf(Triple(Symbol.Playlists, tr("Playlists"), Route.Playlists), Triple(Symbol.Cassette, tr("Mixtapes"), Route.Mixtapes), Triple(Symbol.Artists, tr("Interpreten"), Route.Artists),
            Triple(Symbol.Albums, tr("Alben"), Route.Albums), Triple(Symbol.Note, tr("Titel"), Route.Tracks), Triple(Symbol.Star, tr("Lieblingstitel"), Route.Favorites), Triple(Symbol.Downloaded, tr("Geladen"), Route.Downloaded)) +
            (if (Variant.PRIVATE) listOf(Triple(Symbol.Globe, tr("Aus dem Netz"), Route.Web)) else emptyList()) +
            // card 3ea010a2: a USB CD drive is plugged in
            (if (CdLaufwerk.angeschlossen) listOf(Triple(Symbol.Albums, tr("Audio-CD"), Route.Cd)) else emptyList()) +
            // Card e1f44cfb: own music (ripped CDs) onto the server – where the LiDio-Lader is there (Emby/Jellyfin).
            (if (Variant.PRIVATE && server.kind != ServerKind.Local && server.kind != ServerKind.Web) listOf(Triple(Symbol.PhoneUpload, tr("Musik hochladen"), Route.Upload)) else emptyList())
        items(if (editing) entries else entries.filter { it.second !in hidden }) { (symbol, label, route) ->
            if (editing) ListRow(label, height = 48.dp,
                leading = { Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) { SymbolIcon(symbol, ink.tint, 24.dp) } },
                trailing = { IosSwitch(label !in hidden, label) { on -> hidden = if (on) hidden - label else hidden + label; prefs.edit().putStringSet("mediathekAus", hidden).apply() } })
            else ListRow(label, onClick = { state.open(route) }, height = 48.dp,
                leading = { Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) { SymbolIcon(symbol, ink.tint, 24.dp) } },
                trailing = { Chevron() }, titleColor = ink.label)
        }
        item { SectionHeader(tr("Zuletzt hinzugefügt")) }
        loading(newest, retry) { albumGrid(state, server, it) }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ArtistsScreen(state: AppState, server: MusicServer) {
    // Card 1bf8600b: the list from last time shows at once (even after a restart), the fresh one replaces it quietly.
    val (artists, retry) = rememberCachedLoad("${state.account?.id}:${server.kind}:interpreten", server, state.generation, disk = ArtistsDisk) { server.artists() }
    // Card cfbba4ad (Apple Music, point 7): „Nur Favoriten“ – the ★ of the artists' pages, remembered.
    val prefs = remember { state.accounts.context.getSharedPreferences("einstellungen", android.content.Context.MODE_PRIVATE) }
    val canFavorites = server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin || server.kind == ServerKind.Navidrome
    var favOnly by remember { mutableStateOf(canFavorites && prefs.getBoolean("interpretenNurFavoriten", false)) }
    if (canFavorites) LaunchedEffect(server) { state.playback.loadFavoriteItems(server) }
    val favs = state.playback.favoriteItems.filterValues { it }.keys
    // Card 121e96f0: like Apple Music – sorted without the punctuation in front, sections A–Z and „#“, the index on the right,
    // no › (Apple Music has none with an index).
    val sections = remember(artists.value, favOnly, favs) { artists.value?.let { list -> Alpha.sections(if (favOnly) list.filter { it.id in favs } else list) { it.name } } }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    Column(Modifier.fillMaxSize()) {
        NavBar(state, trailing = if (!canFavorites) null else { { FavoritesFilter(favOnly) { favOnly = !favOnly; prefs.edit().putBoolean("interpretenNurFavoriten", favOnly).apply() } } })
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().padding(end = if (sections != null) 18.dp else 0.dp), state = list, contentPadding = chromePadding()) {
                largeTitle(tr("Interpreten"), topInset = false)
                loading(artists, retry) { _ ->
                    if (favOnly && sections.isNullOrEmpty()) item { EmptyState(Symbol.Star, tr("Noch keine Lieblingsinterpreten"), tr("Tippe oben auf der Seite eines Interpreten auf ★.")) }
                    sections?.forEach { (letter, rows) ->
                        stickyHeader(key = "abschnitt-$letter") { SectionLetter(letter) }
                        items(rows, key = { it.id }) { artist ->
                            ListRow(artist.name, onClick = { state.open(Route.ArtistPage(artist.id, artist.name, web = server.kind == ServerKind.Web)) }, height = 60.dp,
                                leading = { Cover(server.cover(artist.coverId, 120), Modifier.size(48.dp), 24.dp) })
                        }
                    }
                }
            }
            if (sections != null && sections.size > 1) {
                val total = sections.sumOf { it.second.size + 1 }
                AlphaIndex(list, { letter ->
                    var i = 0
                    sections.firstNotNullOfOrNull { (l, rows) -> (if (l == letter) i else null).also { i += rows.size + 1 } }
                        ?.let { it + (list.layoutInfo.totalItemsCount - total) }
                }, Modifier.align(Alignment.CenterEnd).padding(bottom = LocalBottomChrome.current))
            }
        }
    }
}

@Composable
fun AlbumsScreen(state: AppState, server: MusicServer) {
    val prefs = remember { state.accounts.context.getSharedPreferences("einstellungen", android.content.Context.MODE_PRIVATE) }
    var order by remember { mutableStateOf(runCatching { AlbumOrder.valueOf(prefs.getString("albenSortierung", "")!!) }.getOrDefault(AlbumOrder.Newest)) }
    var sortMenu by remember { mutableStateOf(false) }
    // Card cfbba4ad (Apple Music, point 7): „Nur Favoriten“ beside the order, remembered like it.
    val canFavorites = server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin || server.kind == ServerKind.Navidrome
    var favOnly by remember { mutableStateOf(canFavorites && prefs.getBoolean("albenNurFavoriten", false)) }
    val favorites = state.playback.favoriteItems.count { it.value }
    val (favLoad, favRetry) = rememberCachedLoad("${state.account?.id}:${server.kind}:favalben:$order:$favOnly:$favorites:${state.generation}", server, order, favOnly, favorites) {
        if (!favOnly) emptyList() else server.favoriteAlbums(order)
    }
    val pages = rememberPages(server, state.generation, order) { offset, size -> server.albums(order, size, offset) }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    // Michelle 11.11.: at the very top a pull moves nothing, so no scroll comes – the pull past the start (the user's own finger,
    // nothing the list does by itself) asks for the page before.
    val pullUp = rememberPullUp(pages, list)
    val jumpJob = remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // Michelle 11.11.: M, then W 0.3 s later – M won. Only the letter last asked for may move the list, one jump at a time.
    val wanted = remember { mutableStateOf("") }
    val jumpLock = remember { kotlinx.coroutines.sync.Mutex() }
    // Near the end: the next page.
    LaunchedEffect(list, pages) {
        androidx.compose.runtime.snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last -> if (last >= list.layoutInfo.totalItemsCount - 6) pages.more() }
    }
    Column(Modifier.fillMaxSize()) {
        // iOS: "Sortieren" in the navigation bar opens a menu with a tick at the chosen order; LiDio remembers it.
        // Michelle 12.11.: „Nur Favoriten“ in the same place on every list – the ★ at the top right, beside „Sortieren“ here.
        NavBar(state, trailing = { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (canFavorites) FavoritesFilter(favOnly) { favOnly = !favOnly; prefs.edit().putBoolean("albenNurFavoriten", favOnly).apply() }
            Box(Modifier.clickable(role = Role.Button, onClickLabel = tr("Sortieren")) { sortMenu = true }.semantics { contentDescription = tr("Sortieren nach {label}", "label" to order.label) }) {
                Label(tr("Sortieren"), 17f, color = Ink.tint)
            }
        } })
        if (sortMenu) MenuSheet(tr("Sortieren nach"), null, { sortMenu = false }) {
            val choices = listOf(AlbumOrder.Newest, AlbumOrder.Recent, AlbumOrder.Alphabetical, AlbumOrder.Artist, AlbumOrder.Year)
            choices.forEachIndexed { i, o ->
                ListRow(o.label, separator = i < choices.lastIndex, onClick = { order = o; prefs.edit().putString("albenSortierung", o.name).apply(); sortMenu = false },
                    trailing = { if (o == order) SymbolIcon(Symbol.Check, Ink.tint, 16.dp, weight = 2.4f) })
            }
        }
        // Card 121e96f0: in alphabetical order the A–Z index on the right; a letter not loaded yet is asked of the server.
        val canJump = !favOnly && order == AlbumOrder.Alphabetical && (server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin)
        val albumStarts = remember(server, order, state.generation) { java.util.concurrent.ConcurrentHashMap<String, Int>() }
        val albumSections = remember(pages.items) {
            val out = ArrayList<Pair<String, MutableList<Album>>>()
            for (a in pages.items) {
                val l = Alpha.serverSection(a.sortName ?: a.title)
                val last = out.lastOrNull()
                if (last == null || (l != last.first && Alpha.SERVER_ORDER.indexOf(l) > Alpha.SERVER_ORDER.indexOf(last.first))) out += l to mutableListOf(a)
                else last.second += a
            }
            out
        }
        val scope = rememberCoroutineScope()
        LaunchedEffect(list, pages) {
            androidx.compose.runtime.snapshotFlow { listOf(list.firstVisibleItemIndex, if (list.isScrollInProgress && list.lastScrolledBackward) 1 else 0, if (pages.loading) 1 else 0, pages.start) }
                .collect { (first, up, loading, start) -> if (up == 1 && loading == 0 && first <= 3 && start > 0) keepPlace(list) { pages.less() } }
        }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().padding(end = if (canJump) 18.dp else 0.dp).nestedScroll(pullUp), state = list, contentPadding = chromePadding()) {
                largeTitle(tr("Alben"), topInset = false)
                item { Label(if (favOnly) tr("Favoriten · {order}", "order" to order.label) else order.label, 13f, color = Ink.secondary, modifier = Modifier.padding(horizontal = 16.dp)) }
                if (favOnly) {
                    loading(favLoad, favRetry) { albums ->
                        if (albums.isEmpty()) item { EmptyState(Symbol.Star, tr("Noch keine Lieblingsalben"), tr("Tippe oben auf einer Albumseite auf ★.")) }
                        else albumGrid(state, server, albums)
                    }
                }
                // Card 121e96f0 (Michelle: no headings in the grid): alphabetical – a heading per letter in the server's order.
                else if (order == AlbumOrder.Alphabetical) albumSections.forEach { (letter, albums) ->
                    item(key = "abschnitt-$letter-${albums.first().id}") { SectionLetter(letter) }
                    albumGrid(state, server, albums)
                } else albumGrid(state, server, pages.items)
                if (!favOnly) pageFooter(pages)
            }
            // Michelle 11.11.: a second tap shortly after a jump got lost – while the jump loaded, the list was empty for a moment
            // and the index left with it. It stays now.
            if (canJump) AlphaIndex(list, { letter ->
                // The list index of the letter's heading: everything before it – headings and rows of two.
                var index = -1; var at = 0
                for ((l, albums) in albumSections) { if (l == letter) { index = at; break }; at += 1 + (albums.size + 1) / 2 }
                if (index < 0) null else index + (list.layoutInfo.totalItemsCount - albumSections.sumOf { 1 + (it.second.size + 1) / 2 } - (if (pages.loading || pages.error != null) 1 else 0))
            }, Modifier.align(Alignment.CenterEnd).padding(bottom = LocalBottomChrome.current)) { letter ->
                // Michelle 11.11.: a tap during a search was lost – the last tap wins, the one before is called off.
                jumpJob.value?.cancel(); wanted.value = letter
                jumpJob.value = scope.launch {
                    // Olaf's Emby on a Pi needs a moment for the ~14 looks – it says so at once (laden verschleiern), and a letter found
                    // is kept for this list.
                    val ctx = state.accounts.context; val acc = state.account?.id
                    val known = albumStarts[letter] ?: AzStore.get(ctx, acc, "alben", letter)
                    // Said only when it takes a while – the note lay over the index and swallowed the next tap.
                    val note = if (known == null) scope.launch { kotlinx.coroutines.delay(700); state.notice = tr("Sucht „{letter}“ …", "letter" to letter) } else null
                    val at = known ?: quickPlace(letter, pages, { it.sortName ?: it.title }, { server.albumGuess(letter) }, { server.albumOffset(letter) })
                        ?.also { AzStore.put(ctx, acc, "alben", letter, it) }
                    at?.let { albumStarts[letter] = it }
                    note?.cancel()
                    android.util.Log.i("LiDioAZ", "alben buchstabe=$letter ziel=$at geladen=${pages.start}+${pages.items.size}")
                    if (at == null) { state.notice = tr("„{letter}“ ließ sich gerade nicht finden.", "letter" to letter); return@launch }
                    if (wanted.value != letter) return@launch
                    if (at - pages.start in pages.items.indices) {
                        // Already loaded: to the heading of the album's letter section.
                        var index = 0
                        for ((l, albums) in albumSections) { if (albums.any { it === pages.items[at - pages.start] }) break; index += 1 + (albums.size + 1) / 2 }
                        list.scrollToItem(index + (list.layoutInfo.totalItemsCount - albumSections.sumOf { 1 + (it.second.size + 1) / 2 } - (if (pages.loading || pages.error != null) 1 else 0)))
                        return@launch
                    }
                    jumpLock.withLock {
                        if (wanted.value != letter) return@launch
                        pages.jump(at)
                        if (wanted.value == letter) list.scrollToItem(2)
                    }
                }
            }
        }
    }
}

fun LazyListScope.pageFooter(pages: Pages<*>) {
    when {
        pages.error != null -> item { Failed(pages.error!!) { } }
        pages.loading -> item { Waiting() }
    }
}

/** Card 121e96f0: the title list with a heading per letter, in the server's order, from the sort name („The Middle“ sorts as
 *  „Middle“ and stands under M) – only forwards, so a title the server sorts its own way never opens a heading twice. */
fun sectionRows(tracks: List<Track>): List<Any> {
    val out = ArrayList<Any>(tracks.size + 30)
    var current = ""
    for (t in tracks) {
        val letter = Alpha.serverSection(t.sortName ?: t.title)
        if (current.isEmpty() || (letter != current && Alpha.SERVER_ORDER.indexOf(letter) > Alpha.SERVER_ORDER.indexOf(current))) { out += letter; current = letter }
        out += t
    }
    return out
}

/** Card 121e96f0 (Michelle: the first jump to M took ~21 s, W ~27 s – 15 halving looks on the Pi): one counting question guesses the
 *  place, the list loads around it at once, and the letter's first entry is looked for in that page – exact, without the halving.
 *  Only when the boundary is not in the page (the guess far off) the halving follows. Returns the exact place. */
@Suppress("UNUSED_PARAMETER")
suspend fun <T> quickPlace(letter: String, pages: Pages<T>, sortName: (T) -> String, guess: () -> Int?, exact: () -> Int?): Int? {
    // Michelle 11.11.: the counting question was exact in every measurement (titles M, W, K; albums M), while correcting it in the
    // page made it worse (Emby orders within a letter its own way) – the count is taken as it is; the halving only when it fails.
    val g = withContext(Dispatchers.IO) { guess() }
    android.util.Log.i("LiDioAZ", "zaehlung buchstabe=$letter ziel=$g")
    return g ?: withContext(Dispatchers.IO) { exact() }
}

/** The user pulls past the top of a list that starts in the middle (after a jump): the page before comes – once per pull. */
@Composable
fun <T> rememberPullUp(pages: Pages<T>, list: androidx.compose.foundation.lazy.LazyListState): androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
    val scope = rememberCoroutineScope()
    return remember(pages, list) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPostScroll(consumed: androidx.compose.ui.geometry.Offset, available: androidx.compose.ui.geometry.Offset,
                                      source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput && available.y > 0f &&
                    !list.canScrollBackward && pages.start > 0 && !pages.loading)
                    scope.launch { keepPlace(list) { pages.less() } }
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
}

/** Card 121e96f0 (Michelle: after loading upwards the list jumped by itself into L): rows put in front must not move what is on
 *  screen – if the list did not keep its first visible row, it is moved down by the number of rows that came in front. */
suspend fun keepPlace(list: androidx.compose.foundation.lazy.LazyListState, insert: suspend () -> Int) {
    val before = list.layoutInfo.totalItemsCount
    val first = list.firstVisibleItemIndex
    val offset = list.firstVisibleItemScrollOffset
    val key = list.layoutInfo.visibleItemsInfo.firstOrNull()?.key
    if (insert() <= 0) return
    val after = kotlinx.coroutines.withTimeoutOrNull(1000) {
        androidx.compose.runtime.snapshotFlow { list.layoutInfo.totalItemsCount }.first { it != before }
    } ?: return
    if (list.layoutInfo.visibleItemsInfo.firstOrNull()?.key != key) list.scrollToItem(first + (after - before), offset)
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun TracksScreen(state: AppState, server: MusicServer) {
    val pages = rememberPages(server, state.generation) { offset, size ->
        server.tracks(size, offset).let { if (state.playback.settings.hideDuplicates) Duplicates.tracks(it) else it }
    }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    // Michelle 11.11.: at the very top a pull moves nothing, so no scroll comes – the pull past the start (the user's own finger,
    // nothing the list does by itself) asks for the page before.
    val pullUp = rememberPullUp(pages, list)
    val jumpJob = remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // Michelle 11.11.: M, then W 0.3 s later – M won. Only the letter last asked for may move the list, one jump at a time.
    val wanted = remember { mutableStateOf("") }
    val jumpLock = remember { kotlinx.coroutines.sync.Mutex() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(list, pages) {
        androidx.compose.runtime.snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last -> if (last >= list.layoutInfo.totalItemsCount - 10) pages.more() }
    }
    // Card 121e96f0: after a jump of the index the list starts in the middle – scrolled up to its first row, the page before.
    // Michelle 11.11.: after a jump scrolling up loaded nothing – the "at the top" came while the jump was still loading and was
    // dropped; now it is looked at again when loading ends.
    LaunchedEffect(list, pages) {
        // Michelle 11.11.: after a jump 36 pages came upwards by themselves (~1/s, nobody scrolled) – the same loop as on Ubuntu, and
        // load on the Pi. Upwards only while the user himself scrolls up near the top; keeping the place after inserting is no scroll.
        androidx.compose.runtime.snapshotFlow { listOf(list.firstVisibleItemIndex, if (list.isScrollInProgress && list.lastScrolledBackward) 1 else 0, if (pages.loading) 1 else 0, pages.start) }
            .collect { (first, up, loading, start) -> if (up == 1 && loading == 0 && first <= 3 && start > 0) keepPlace(list) { pages.less() } }
    }
    // Michelle 11.11.: a jump to a letter took 2.6–6 s – where each letter starts is asked once, in the background, when the list
    // opens; a jump then only loads its page.
    val starts = remember(server, state.generation) { java.util.concurrent.ConcurrentHashMap<String, Int>() }
    // Michelle 11.11.: no asking ahead – with the halving that would be ~430 questions when the list opens, too much for Olaf's
    // Emby on a Pi (a Ubuntu loading loop had already made it hang). A letter is looked for when it is tapped, and kept.
    // Card 121e96f0 (Michelle: 34 654 titles, much swiping): a heading per letter, like Apple Music; only forwards, so a title the
    // server sorts differently (its own rules for articles) stays under the heading before instead of opening one twice.
    val rows = remember(pages.items) { sectionRows(pages.items) }
    val canJump = server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().padding(end = if (canJump) 18.dp else 0.dp).nestedScroll(pullUp), state = list, contentPadding = chromePadding()) {
                largeTitle(tr("Titel"), topInset = false)
                if (pages.items.isNotEmpty()) item { PlayButtons(state, server, pages.items) }
                itemsIndexed(rows, key = { i, r -> if (r is Track) "t-${r.id}" else "abschnitt-$r-${(rows.getOrNull(i + 1) as? Track)?.id}" }) { _, r ->
                    if (r is Track) TrackRow(state, server, r) { state.playback.play(server, pages.items, pages.items.indexOf(r).coerceAtLeast(0)) }
                    else SectionLetter(r as String)
                }
                pageFooter(pages)
            }
            // Michelle 11.11.: a second tap shortly after a jump got lost – while the jump loaded, the list was empty for a moment
            // and the index left with it. It stays now.
            if (canJump) AlphaIndex(list, { letter ->
                val i = rows.indexOfFirst { it == letter }
                if (i < 0) null else i + (list.layoutInfo.totalItemsCount - rows.size - (if (pages.loading || pages.error != null) 1 else 0))
            }, Modifier.align(Alignment.CenterEnd).padding(bottom = LocalBottomChrome.current)) { letter ->
                // Michelle 11.11.: a tap during a search was lost – the last tap wins, the one before is called off.
                jumpJob.value?.cancel(); wanted.value = letter
                jumpJob.value = scope.launch {
                    // Michelle 11.11.: once a tap on M moved nothing – a failed search now says so, and a place already loaded is
                    // scrolled to instead of being left silently.
                    val ctx = state.accounts.context; val acc = state.account?.id
                    val known = starts[letter] ?: AzStore.get(ctx, acc, "titel", letter)
                    // Said only when it takes a while – the note lay over the index and swallowed the next tap.
                    val note = if (known == null) scope.launch { kotlinx.coroutines.delay(700); state.notice = tr("Sucht „{letter}“ …", "letter" to letter) } else null
                    val at = known ?: quickPlace(letter, pages, { it.sortName ?: it.title }, { server.trackGuess(letter) }, { server.trackOffset(letter) })
                        ?.also { AzStore.put(ctx, acc, "titel", letter, it) }
                    at?.let { starts[letter] = it }
                    note?.cancel()
                    android.util.Log.i("LiDioAZ", "titel buchstabe=$letter ziel=$at geladen=${pages.start}+${pages.items.size}")
                    if (at == null) { state.notice = tr("„{letter}“ ließ sich gerade nicht finden.", "letter" to letter); return@launch }
                    if (wanted.value != letter) return@launch
                    val loaded = at - pages.start
                    if (loaded in pages.items.indices) {
                        val track = pages.items[loaded]
                        val i = rows.indexOfFirst { it === track }
                        if (i >= 0) list.scrollToItem(i + (list.layoutInfo.totalItemsCount - rows.size - (if (pages.loading || pages.error != null) 1 else 0)))
                        return@launch
                    }
                    jumpLock.withLock {
                        if (wanted.value != letter) return@launch
                        pages.jump(at)
                        if (wanted.value == letter) list.scrollToItem(2)
                    }
                }
            }
        }
    }
}

private val mixtapeScope = kotlinx.coroutines.MainScope()

/** A sheet asking for a name (new Mixtape …). */
@Composable
fun NameSheet(title: String, hint: String, onClose: () -> Unit, onDone: (String) -> Unit) =
    // Michelle 12.11. (HIG): like iOS's alert with a text field – „Abbrechen“ and the action side by side, the action right and bold.
    NameDialog(title, "", tr("Anlegen"), onClose, hint = hint) { onDone(it) }

@Composable
fun PlaylistsScreen(state: AppState, server: MusicServer, mixtapes: Boolean = false) {
    // mixtapes: the section "Mixtapes" (card c9b15c67) – the same list, only the playlists shared as a Mixtape.
    val (all, retry) = rememberCachedLoad("${state.account?.id}:${server.kind}:playlists", server, state.generation) { server.playlists() }
    // Card cfbba4ad (Apple Music, point 7): „Nur Favoriten“ – the ★ of the playlists' pages, remembered.
    val prefs = remember { state.accounts.context.getSharedPreferences("einstellungen", android.content.Context.MODE_PRIVATE) }
    val canFavorites = !mixtapes && (server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin)
    var favOnly by remember { mutableStateOf(canFavorites && prefs.getBoolean("playlistsNurFavoriten", false)) }
    if (canFavorites) LaunchedEffect(server) { state.playback.loadFavoriteItems(server) }
    val favs = state.playback.favoriteItems.filterValues { it }.keys
    val lists = if (mixtapes) Load(all.value?.filter { it.mixtape }, all.error, all.loading)
        else if (favOnly) Load(all.value?.filter { it.id in favs }, all.error, all.loading) else all
    val context = androidx.compose.ui.platform.LocalContext.current
    // Michelle 12.11. (card c3186684, „welche sieht Erika?“): the list knows every playlist's sharing, not only of those opened –
    // asked once a day in the background, one playlist a second (Emby on the Pi stays free), each answer kept at once.
    var seenTick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    if (server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin || server.kind == ServerKind.Navidrome)
        LaunchedEffect(all.value?.size, state.account?.id) {
            val acc = state.account?.id ?: return@LaunchedEffect
            all.value.orEmpty().forEach { p ->
                if (SharedSeen.fresh(context, acc, p.id)) return@forEach
                kotlinx.coroutines.delay(1000)
                val got = withContext(Dispatchers.IO) { runCatching { server.sharing(p.id) } }
                if (got.isSuccess) { SharedSeen.put(context, acc, p.id, sharedLine(got.getOrNull())); seenTick++ }
            }
        }
    val deezerUser = remember { state.playback.settings.deezerUser }
    var allDeezer by remember { mutableStateOf(false) }
    var allSpotify by remember { mutableStateOf(false) }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val spotifyIn = remember(state.generation) { SpotifyLogin.signedIn(appContext) }
    val (spotifyLists, retrySpotify) = rememberLoad(spotifyIn, state.generation) { if (!spotifyIn) emptyList() else SpotifyLogin.myPlaylists(appContext) }
    val (deezerLists, retryDeezer) = rememberLoad(deezerUser) { if (deezerUser.isEmpty()) emptyList() else DeezerPlaylists().userPlaylists(deezerUser) }
    var naming by remember { mutableStateOf(false) }
    // Michelle 12.11. (Apple-Music abgleich, gap 1): like Music, „Neue Playlist …“ on top of the list – an empty one, filled with
    // „Musik hinzufügen“ on its page or „Zur Playlist hinzufügen“ anywhere.
    var newList by remember { mutableStateOf(false) }
    if (newList) NameSheet(tr("Neue Playlist"), tr("Name der Playlist"), { newList = false }) { name ->
        newList = false
        mixtapeScope.launch {
            val made = withContext(Dispatchers.IO) { runCatching { server.createPlaylist(name, emptyList()) }.getOrNull() }
            state.notice = if (made != null) tr("Playlist „{n}“ angelegt.", "n" to name) else tr("Die Playlist ließ sich nicht anlegen.")
            state.generation++
            if (made != null) state.open(Route.PlaylistPage(made.id, made.name, web = server.kind == ServerKind.Web))
        }
    }
    if (naming) NameSheet(tr("Neues Mixtape"), tr("Name des Mixtapes"), { naming = false }) { name ->
        naming = false
        mixtapeScope.launch {
            val made = withContext(Dispatchers.IO) { runCatching { server.createPlaylist(name, emptyList()).also { server.markMixtape(it.id) } }.getOrNull() }
            state.notice = if (made != null) tr("Mixtape „{name}“ angelegt – lange auf Titel drücken → Zur Playlist hinzufügen.", "name" to name) else tr("Das Mixtape ließ sich nicht anlegen.")
            state.generation++
        }
    }
    Column(Modifier.fillMaxSize()) {
        NavBar(state, trailing = if (!canFavorites) null else { { FavoritesFilter(favOnly) { favOnly = !favOnly; prefs.edit().putBoolean("playlistsNurFavoriten", favOnly).apply() } } })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            if (mixtapes) largeTitle(tr("Mixtapes"), topInset = false, trailing = {
                // A new Mixtape just for oneself: a name, an empty playlist marked as Mixtape – fill it with "Zur Playlist hinzufügen".
                TopSymbolButton(Symbol.Plus, tr("Neues Mixtape")) { naming = true }
            }) else largeTitle(tr("Playlists"), topInset = false, trailing = {
                TopSymbolButton(Symbol.Plus, tr("Playlist importieren")) { state.open(Route.Import) }
            })
            // Card ad6de1a3: signed in at Spotify – the own playlists, private ones too.
            if (!mixtapes && spotifyIn) {
                item { SectionHeader(tr("Deine Spotify-Playlists")) }
                loading(spotifyLists, retrySpotify) { list ->
                    val shown = if (allSpotify || list.size <= 6) list else list.take(5)
                    items(shown, key = { "sp-" + it.id }) { rl ->
                        ListRow(rl.name, listOfNotNull("Spotify", rl.count.takeIf { it > 0 }?.let { tr("{it} Titel", "it" to it) }).joinToString(" · "),
                            onClick = { state.open(Route.RemotePage(rl)) }, height = 68.dp,
                            leading = { Cover(rl.cover, Modifier.size(56.dp), 6.dp) })
                    }
                    if (shown.size < list.size) item {
                        ListRow(tr("Alle {n} zeigen", "n" to list.size), onClick = { allSpotify = true }, titleColor = Ink.tint, height = 48.dp)
                    }
                }
            }
            // Card ad6de1a3: the own Deezer profile's public playlists – at the top (Michelle: at the bottom after ~11 screens nobody found them).
            if (!mixtapes && deezerUser.isNotEmpty()) {
                item { SectionHeader(tr("Deine Deezer-Playlists")) }
                loading(deezerLists, retryDeezer) { list ->
                    if (list.isEmpty()) item { Label(tr("Dein Deezer-Profil hat keine öffentlichen Playlists."), 15f, color = Ink.secondary, lines = 2, modifier = Modifier.padding(16.dp)) }
                    val shown = if (allDeezer || list.size <= 6) list else list.take(5)
                    items(shown, key = { "dz-" + it.id }) { rl ->
                        ListRow(rl.name, listOfNotNull("Deezer", rl.count.takeIf { it > 0 }?.let { tr("{it} Titel", "it" to it) }).joinToString(" · "),
                            onClick = { state.open(Route.RemotePage(rl)) }, height = 68.dp,
                            leading = { Cover(rl.cover, Modifier.size(56.dp), 6.dp) })
                    }
                    if (shown.size < list.size) item {
                        ListRow(tr("Alle {n} zeigen", "n" to list.size), onClick = { allDeezer = true }, titleColor = Ink.tint, height = 48.dp)
                    }
                }
            }
            // With Deezer/Spotify above, the server's own get their heading.
            if (!mixtapes && (spotifyIn || deezerUser.isNotEmpty())) item { SectionHeader(tr("Auf deinem Server")) }
            if (!mixtapes) item {
                ListRow(tr("Neue Playlist …"), onClick = { newList = true }, titleColor = Ink.tint, height = 68.dp,
                    leading = { Box(Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)).background(Ink.fill.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                        SymbolIcon(Symbol.Plus, Ink.tint, 24.dp, weight = 2.2f) } })
            }
            loading(lists, retry) { list ->
                if (list.isEmpty()) item {
                    if (mixtapes) EmptyState(Symbol.Cassette, tr("Noch keine Mixtapes"), tr("„+“ oben legt eins an, oder eine Playlist lange drücken → „Als Mixtape-Link senden“."))
                    else if (favOnly) EmptyState(Symbol.Star, tr("Noch keine Lieblingsplaylists"), tr("Tippe oben auf der Seite einer Playlist auf ★."))
                    else EmptyState(Symbol.Playlists, tr("Noch keine Playlists"), tr("„+“ oben holt eine Playlist von Deezer oder aus einer Datei auf deinen Server."))
                }
                items(list, key = { it.id }) { playlist ->
                    var menu by remember { mutableStateOf(false) }
                    if (menu) CollectionMenu(state, server, Pin("playlist", playlist.id, playlist.name, playlist.coverId, server.kind == ServerKind.Web), null, playlist.mixtape) { menu = false }
                    // Card c3186684: „Geteilt mit Erika“ in the list, as far as LiDio knows it from the playlist's page.
                    seenTick
                    val shared = SharedSeen.get(context, state.account?.id ?: "", playlist.id)
                    ListRow(playlist.name, listOfNotNull(if (playlist.mixtape) tr("Mixtape") else null, shared, playlist.trackCount.takeIf { it > 0 }?.let { tr("{it} Titel", "it" to it) })
                        .joinToString(" · ").ifEmpty { null }, subtitleSymbol = if (playlist.mixtape) Symbol.Cassette else if (shared != null) Symbol.People else null,
                        onClick = { state.open(Route.PlaylistPage(playlist.id, playlist.name, web = server.kind == ServerKind.Web)) },
                        onLongClick = { menu = true }, height = 68.dp,
                        leading = { Cover(server.playlistCover(playlist, 160), Modifier.size(56.dp), 6.dp) }, trailing = { Chevron() })
                }
                // Olaf 12.11.: what one took out of one's library comes back from here (it stayed on the server for the others).
                if (!mixtapes && (server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin)) item { HiddenPlaylistsRow(state, server) }
            }
        }
    }
}

@Composable
private fun HiddenPlaylistsRow(state: AppState, server: MusicServer) {
    val (hidden, _) = rememberLoad(server, state.generation) { server.hiddenPlaylists() }
    val map = hidden.value?.takeIf { it.isNotEmpty() } ?: return
    var open by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    ListRow(tr("Aus der Mediathek entfernt ({n})", "n" to map.size), onClick = { open = true }, titleColor = Ink.tint, height = 48.dp)
    if (open) MenuSheet(tr("Aus der Mediathek entfernt"), tr("Für andere sind sie weiter da. Antippen holt sie zurück."), { open = false }) {
        map.entries.forEachIndexed { i, (id, name) ->
            MenuRow(name, Symbol.Plus, last = i == map.size - 1, color = Ink.tint) {
                open = false
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { server.hidePlaylist(id, name, hidden = false) }
                    LoadCache.clear(); state.generation++
                    state.notice = if (ok) tr("„{name}“ ist wieder in deiner Mediathek.", "name" to name) else tr("„{name}“ ließ sich nicht zurückholen.", "name" to name)
                }
            }
        }
    }
}

@Composable
fun PlayButtons(state: AppState, server: MusicServer, tracks: List<Track>) {
    // Olaf 05.10.2026: from the internet, every title is checked in the background – what cannot be played turns grey,
    // so fast that the user notices nothing (about a second for a long list).
    if (server.kind == ServerKind.Web) LaunchedEffect(tracks.map { it.id }) {
        val bad = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { server.unplayable(tracks) }.getOrDefault(emptySet()) }
        bad.forEach { state.playback.unplayable[it] = true }
        // "Wiedergabe" starts with the first title: its sound address is found now, so the tap plays at once – card 567ef35c:
        // also while something else plays. The player finds the next ones ahead itself once a title sounds.
        val first = tracks.firstOrNull { !state.playback.isUnavailable(it) }
        if (first != null) runCatching { state.playback.warm(server, first) }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        // Card ff0a17f0: from the internet, what the own server has plays from there.
        fun go(shuffled: Boolean) {
            if (tracks.isEmpty()) return
            val mixed = if (server.kind == ServerKind.Web) OwnMatches.queue(state, server, tracks) else null
            if (mixed != null) state.playback.play(mixed.first, mixed.second, shuffled = shuffled) else state.playback.play(server, tracks, shuffled = shuffled)
        }
        Capsule(Symbol.Play, tr("Wiedergabe"), Modifier.weight(1f), enabled = tracks.isNotEmpty()) { go(false) }
        Capsule(Symbol.Shuffle, tr("Zufall"), Modifier.weight(1f), enabled = tracks.isNotEmpty()) { go(true) }
    }
}

// ---------- pages ----------

@Composable
fun AlbumScreen(state: AppState, server: MusicServer, route: Route.AlbumPage) {
    val ink = Ink
    val hide = state.playback.settings.hideDuplicates
    val (load, retry) = rememberCachedLoad("${state.account?.id}:${server.kind}:al:${route.id}:$hide", server, route.id) {
        server.album(route.id).let { (a, t) -> a to if (hide) Duplicates.tracks(t) else t }
    }
    val modern = LocalModern.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val gapsOf = remember(route.id) { mutableStateOf(AlbumGaps.Gaps()) }
    LaunchedEffect(load.value) {
        val (album, tracks) = load.value ?: return@LaunchedEffect
        if (Variant.PRIVATE) gapsOf.value = withContext(Dispatchers.IO) {
            AlbumGaps.find(context, server, album, tracks).also { g ->
                // Card d46a54bc: titles without a number get the album's in their files (the Lader) – every app sorts them alike then.
                state.account?.let { a -> runCatching { Lader.numbers(a, state.address, tracks, g.order) } }
            }
        }
    }
    var ground by remember(route.id) { mutableStateOf<Color?>(null) }
    val trailing: (@Composable () -> Unit)? = load.value?.takeIf { server.kind != ServerKind.Local }?.let { {
        if (server.kind == ServerKind.Web) WebListButton(it.second.filter { t -> !state.playback.isUnavailable(t) }.map { t -> t.asHit(server) }, state, album = it.first)
        else TopGroup { FavoriteStar(state, server, ItemKind.Album, it.first.id); DownloadButton(state, server, it.second, it.first.title) } } }
    PageFrame(state, modern, ground, trailing, title = load.value?.first?.title ?: "") {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            loading(load, retry) { (album, all) ->
                val discs = all.mapNotNull { it.disc }.toSet().size > 1
                // Titles the LiDio-Lader brought have no number: in the album's order from the source (card 66bd0f1b).
                val tracks = if (discs) all else AlbumGaps.sorted(all, gapsOf.value.order)
                if (modern) item {
                    ImmersiveHeader(server.cover(album.coverId, 900), album.title, album.artist,
                        listOfNotNull(album.genre?.let { GenreNames.local(it) }, album.year?.toString()).joinToString(" · "), ground,
                        onSubtitle = album.artist.takeIf { it.isNotBlank() }?.let { { state.openCredit(Route.ArtistPage(album.artistId ?: "", album.artist, web = server.kind == ServerKind.Web)) } },
                        fallback = { tracks.firstOrNull { it.coverId != null }?.let { server.cover(it, 900) } }) { ground = it }
                } else item {
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Cover(server.cover(album.coverId, 600) ?: tracks.firstOrNull { it.coverId != null }?.let { server.cover(it, 600) },
                            Modifier.size(260.dp), 10.dp)
                        Label(album.title, 22f, 700, modifier = Modifier.padding(top = 16.dp, start = 24.dp, end = 24.dp), lines = 2, align = TextAlign.Center)
                        Label(album.artist, 22f, 400, ink.tint, Modifier.clickable(enabled = album.artist.isNotBlank()) {
                            state.openCredit(Route.ArtistPage(album.artistId ?: "", album.artist, web = server.kind == ServerKind.Web)) })
                        Label(listOfNotNull(album.genre?.let { GenreNames.local(it) }, album.year?.toString()).joinToString(" · "), 13f, 600, ink.secondary, Modifier.padding(top = 4.dp))
                    }
                }
                item { PlayButtons(state, server, tracks) }
                item { Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp).background(ink.separator)) }
                // Card c569f2c1: an incomplete album shows what the server lacks, grey at its place (LiDio privat).
                val gaps = if (discs) emptyList() else gapsOf.value.missing
                if (gaps.isNotEmpty()) item { MissingHeader(state, gaps, album = album) }
                val rows = withMissing(tracks, gaps)
                fun queue(): List<Track> = rows.mapNotNull { r -> if (r is Track) r else MissingHits.known(context, r as String) }
                itemsIndexed(rows, key = { i, r -> if (r is Track) r.id else "m$i-$r" }) { i, r ->
                    if (r is Track) {
                        val t = tracks.indexOf(r)
                        if (discs && (t == 0 || tracks[t - 1].disc != r.disc)) Label("CD ${r.disc}", 15f, 600, ink.secondary, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
                        TrackRow(state, server, r, number = if (gaps.isEmpty()) r.number ?: (t + 1) else i + 1, showArt = false,
                            subtitle = r.artist.takeIf { album.compilation || it != album.artist }) {
                            if (gaps.isEmpty()) state.playback.play(server, tracks, t) else queue().let { q -> state.playback.play(server, q, q.indexOf(r)) } }
                    } else MissingTrackRow(state, r as String, number = i + 1, showArt = false, albumArtist = album.artist.takeUnless { album.compilation }, onPlay = { found ->
                        val q = queue().let { list -> if (list.none { it.id == found.id }) list + found else list }
                        state.playback.play(server, q, q.indexOfFirst { it.id == found.id }.coerceAtLeast(0))
                    })
                }
                item {
                    Column(Modifier.padding(16.dp)) {
                        album.year?.let { Label(tr("Erschienen {it}", "it" to it), 13f, color = ink.secondary) }
                        Label(summary(tracks.size, tracks.sumOf { it.duration }), 13f, color = ink.secondary)
                    }
                }
                // Michelle 18.11. (card 0c2021e9): from the album's page too – burn it as an audio CD with LiBurn
                item {
                    ListRow(tr("Auf CD brennen …"), titleColor = ink.tint, separator = false, onClick = {
                        albumBurnScope.launch { LiBurnUebergabe.uebergeben(context, state, server, album.title, tracks.map { LiBurnUebergabe.Titel(it, it.title) }) }
                    })
                }
            }
        }
    }
}

/** Handing an album to LiBurn outlives the page (fetching the files takes a while). */
private val albumBurnScope = kotlinx.coroutines.MainScope()

/** Sharing outlives the page it starts from. */
private val artistShareScope = kotlinx.coroutines.MainScope()

@Composable
fun ArtistScreen(state: AppState, server: MusicServer, route: Route.ArtistPage) {
    val ink = Ink
    val modern = LocalModern.current
    // A title only knows its artist's name: then the page looks the artist up first (route.id empty).
    // A shared credit no single artist of which is known here: the credit itself, else its first name (as before a2888dc6).
    fun artistId() = route.id.ifEmpty { server.findArtist(route.name) ?: Credits.names(route.name).drop(1).firstOrNull()
        ?.let { server.findArtist(Credits.names(route.name).first()) } ?: throw ServerError(tr("Zu „{name}“ gibt es keine Interpretenseite.", "name" to route.name)) }
    val key = "${state.account?.id}:${server.kind}:ar:${route.id}:${route.name}"
    val (load, retry) = rememberCachedLoad(key, server, route.id, route.name) { server.artistPage(artistId()) }
    // Card a841e821: name, picture and top titles first (Emby < 0.3 s), the albums come quietly after – no empty page.
    val (headLoad, _) = rememberCachedLoad(if (load.value == null) "$key:kopf" else null, server, route.id, route.name) {
        if (load.value == null) server.artistHead(artistId()) else null
    }
    val shown = load.value ?: headLoad.value
    // … and the similar artists after that, where the server asks for them apart (Emby 1.3–1.9 s).
    val (similarLoad, _) = rememberCachedLoad("$key:aehnlich", shown?.artist?.id, server) {
        shown?.artist?.id?.let { server.similarArtists(it) }
    }
    // Card 76af351b: the shared credits' titles come quietly after – the page itself shows at once.
    val (sharedLoad, _) = rememberCachedLoad("${state.account?.id}:${server.kind}:ar-mit:${route.id}:${route.name}", shown?.artist, server) {
        shown?.artist?.let { server.sharedPages(it) }.orEmpty()
    }
    // Card 358c962b: an album split over the duets' pages (Jackson 5: three "Immortal"s) once – the shared ones show when joined.
    val (joinedLoad, _) = rememberLoad(server, load.value, sharedLoad.value) {
        val own = load.value; val shared = sharedLoad.value
        if (own == null || shared.isNullOrEmpty()) null else server.joined(withShared(own, shared))
    }
    var ground by remember(route.id, route.name) { mutableStateOf<Color?>(null) }
    val web = server.kind == ServerKind.Web
    // Card e0f5b181 (Olaf 06.10.2026: "man sieht nur das, was der Server hat"): LiDio privat adds the artist's page at its
    // music source – top titles, and the albums and singles the own server doesn't have – below the own ones.
    val context = androidx.compose.ui.platform.LocalContext.current
    val netServer = remember { if (web) null else Variant.webServer(context) }
    val (netLoad, _) = rememberLoad(route.name, netServer) {
        val net = netServer ?: return@rememberLoad null
        runCatching { net.findArtist(route.name)?.let { net.artistPage(it) } }.getOrNull()
    }
    // Card 0aaed7d3: "Teilen" like iOS's artist page – the top titles as a list link the receiver's LiDio rebuilds.
    val shareable = shown?.top.orEmpty().filter { !it.unavailable }
    // Olaf 12.11.: the artist's picture set by hand (Emby/Jellyfin) – beside „Teilen“ in one capsule.
    val canPicture = server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin
    val trailing: (@Composable () -> Unit)? = if (shareable.isEmpty() && !canPicture && server.kind != ServerKind.Navidrome) null else { {
        TopGroup {
            if (server.kind != ServerKind.Web) FavoriteStar(state, server, ItemKind.Artist, route.id)
            if (canPicture) Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button) {
                state.open(Route.CoverCrop(route.id, shown?.artist?.name?.ifEmpty { null } ?: route.name))
            }.semantics { contentDescription = tr("Bild wählen …") }, contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Photo, Ink.tint, 22.dp) }
            if (shareable.isNotEmpty()) Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button) {
                val name = shown?.artist?.name?.ifEmpty { null } ?: route.name
                artistShareScope.launch { shareList(context, state, server, name, null, shareable) }
            }.semantics { contentDescription = tr("Teilen") }, contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Share, Ink.tint, 22.dp) }
        }
    } }
    PageFrame(state, modern, ground, trailing, title = route.name) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            if (!modern) largeTitle(route.name, topInset = false)
            loading(Load(shown, load.error.takeIf { shown == null }, load.loading), retry) { own ->
                val complete = load.value != null
                val info = (joinedLoad.value ?: sharedLoad.value?.let { own.copy(top = withShared(own, it).top) } ?: own).let { i -> similarLoad.value?.let { i.copy(similar = it) } ?: i }
                val playable = if (state.playback.settings.hideDuplicates) Duplicates.tracks(info.top) else info.top
                val net = netLoad.value
                val ownTitles = (info.albums + info.singles).map { Matcher.normal(it.title) }.toSet()
                val netAlbums = net?.albums.orEmpty().filter { Matcher.normal(it.title) !in ownTitles }
                val netSingles = net?.singles.orEmpty().filter { Matcher.normal(it.title) !in ownTitles }
                val ownSongs = playable.map { Matcher.normal(it.title) }.toSet()
                val netTop = net?.top.orEmpty().filter { !it.unavailable && Matcher.normal(it.title) !in ownSongs }
                val picture = info.picture ?: server.cover(info.artist.coverId, 1200) ?: net?.let { n -> n.picture ?: netServer?.cover(n.artist.coverId, 1200) }
                if (modern) item {
                    ArtistHero(picture, info.artist.name.ifEmpty { route.name }, ground,
                        onPlay = playable.takeIf { it.isNotEmpty() }?.let { { state.playback.play(server, it) } }) { ground = it }
                } else if (picture != null) item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Cover(picture, Modifier.size(180.dp), 90.dp)
                    }
                }
                if (playable.isNotEmpty()) {
                    item { SectionHeader(tr("Top-Titel")) }
                    item { TrackPages(state, server, playable) }
                }
                // Card bffbdecd: what stands stays – until the albums are there, their place is held by empty tiles, and the
                // sections below them (the music source's, "Über …", similar artists) only come once everything above is in.
                val netDone = netServer == null || !netLoad.loading
                if (!complete) {
                    item { SectionHeader(tr("Alben")) }
                    item { AlbumStripPlaceholder() }
                }
                if (info.albums.isNotEmpty()) {
                    item { SectionHeader(tr("Alben")) }
                    item { AlbumStrip(state, server, info.albums) }
                }
                if (info.singles.isNotEmpty()) {
                    item { SectionHeader(tr("Singles & EPs")) }
                    item { AlbumStrip(state, server, info.singles) }
                }
                if (netServer != null && complete) {
                    if (netTop.isNotEmpty()) {
                        item { SectionHeader(if (playable.isEmpty()) tr("Top-Titel") else tr("Weitere Titel im Netz")) }
                        item { TrackPages(state, netServer, netTop) }
                    }
                    if (netAlbums.isNotEmpty()) {
                        item { SectionHeader(if (info.albums.isEmpty()) tr("Alben") else tr("Weitere Alben im Netz")) }
                        item { AlbumStrip(state, netServer, netAlbums) }
                    }
                    if (netSingles.isNotEmpty()) {
                        item { SectionHeader(if (info.singles.isEmpty()) tr("Singles & EPs") else tr("Weitere Singles & EPs im Netz")) }
                        item { AlbumStrip(state, netServer, netSingles) }
                    }
                }
                if (info.playlists.isNotEmpty() && complete && netDone) {
                    item { SectionHeader(tr("Playlists")) }
                    item { PlaylistRow(state, server, info.playlists) }
                }
                (info.about ?: net?.about)?.takeIf { complete && netDone }?.let { text ->
                    item { SectionHeader(tr("Über {name}", "name" to info.artist.name.ifEmpty { route.name })) }
                    item { AboutCard(text) }
                }
                // The own server's similar artists, else the music source's (they open as its pages).
                val ownSimilarDone = complete && !similarLoad.loading
                val similarFrom = if (info.similar.isEmpty() && ownSimilarDone && net != null && netServer != null) netServer else server
                val similar = if (similarFrom === server) info.similar else net?.similar.orEmpty()
                if (similar.isNotEmpty() && complete && netDone) {
                    item { SectionHeader(tr("Ähnliche Künstler:innen")) }
                    item {
                        LazyRow(state = rememberRowAtStart(similar.firstOrNull()?.id), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(similar, key = { "aehnlich" + it.id }) { a ->
                                Column(Modifier.width(112.dp).clickable(role = Role.Button) { state.open(Route.ArtistPage(a.id, a.name, similarFrom.kind == ServerKind.Web)) },
                                    horizontalAlignment = Alignment.CenterHorizontally) {
                                    Cover(similarFrom.cover(a.coverId, 300), Modifier.size(112.dp), 56.dp)
                                    Label(a.name, 13f, 500, modifier = Modifier.padding(top = 6.dp), lines = 2, align = TextAlign.Center)
                                }
                            }
                        }
                    }
                }
                if (complete && playable.isEmpty() && info.albums.isEmpty() && info.singles.isEmpty() && info.about == null && netTop.isEmpty() && netAlbums.isEmpty())
                    item { Label(tr("Zu diesem Interpreten gibt es hier noch nichts."), 15f, color = ink.secondary, modifier = Modifier.padding(16.dp)) }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

/** Card bffbdecd: the albums' place while they load – empty tiles of [AlbumStrip]'s size, so nothing below has to move. */
@Composable
fun AlbumStripPlaceholder() {
    LazyRow(Modifier.clearAndSetSemantics { }, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        userScrollEnabled = false) {
        items(3) {
            Column(Modifier.width(160.dp)) {
                Cover(null, Modifier.fillMaxWidth().aspectRatio(1f), 8.dp)
                Label(" ", 13f, 500, modifier = Modifier.padding(top = 6.dp))
                Label(" ", 13f)
            }
        }
    }
}

/** "Über …": the text in a card, a few lines first; a tap shows all of it (like Apple Music). */
@Composable
private fun AboutCard(text: String) {
    val ink = Ink
    var open by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ink.card)
        .clickable(role = Role.Button) { open = !open }.padding(16.dp)) {
        Label(text, 15f, color = ink.label, lines = if (open) Int.MAX_VALUE else 5)
        if (!open) Label(tr("Mehr"), 15f, 600, ink.tint, Modifier.padding(top = 6.dp))
    }
}

@Composable
fun PlaylistScreen(state: AppState, server: MusicServer, route: Route.PlaylistPage) {
    val ink = Ink
    val context = androidx.compose.ui.platform.LocalContext.current
    val hide = state.playback.settings.hideDuplicates
    // The whole list is kept – "Bearbeiten" moves by the position on the server; doubles are left out only when shown.
    val key = "${state.account?.id}:${server.kind}:pl:${route.id}"
    val (load, retry) = rememberCachedLoad(key, server, route.id, state.generation, disk = PlaylistDisk) {
        server.playlist(route.id)
    }
    // Card d1799111: a removed title disappears at once; the server's answer replaces this as soon as it is there.
    var shown by remember(route.id) { mutableStateOf<Pair<Playlist, List<Track>>?>(null) }
    LaunchedEffect(load.value) { shown = null }
    // Card 29f2d48d (Olaf: „Titel in den Mixtapes verschieben“): like Apple Music, "Bearbeiten" → drag the ≡ on the right.
    val editable = server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin || server.kind == ServerKind.Navidrome
    var editing by remember(route.id) { mutableStateOf(false) }
    // Olaf 12.11.: „wie kann ich playlists umbenennen?“ – like Apple Music, under „Bearbeiten“ the name is a field; „Fertig“ keeps it.
    var newName by remember(route.id) { mutableStateOf<String?>(null) }
    // Card c3186684: with whom the playlist is shared – asked once per opening (one question, no swarm over all playlists).
    var shareState by remember(route.id) { mutableStateOf<Sharing?>(null) }
    var shareAsked by remember(route.id) { androidx.compose.runtime.mutableIntStateOf(0) }
    if (server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin || server.kind == ServerKind.Navidrome)
        LaunchedEffect(route.id, shareAsked) {
            val got = withContext(Dispatchers.IO) { runCatching { server.sharing(route.id) } }
            shareState = got.getOrNull()
            // Only a real answer changes what the list shows (an error says nothing about the sharing).
            if (got.isSuccess) SharedSeen.put(context, state.account?.id ?: "", route.id, sharedLine(shareState))
        }
    var order by remember(route.id) { mutableStateOf<List<Track>?>(null) }
    var moved by remember(route.id) { mutableStateOf(false) }
    val drag = remember { Reorder() }
    val scope = rememberCoroutineScope()
    fun move(from: Int, to: Int) {
        val list = order ?: return
        if (from == to || to !in list.indices) return
        val track = list[from]
        order = list.toMutableList().apply { add(to, removeAt(from)) }; moved = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) { server.movePlaylistItem(route.id, from, to, track.id) }
            if (!ok) { order = list; state.notice = tr("„{title}“ ließ sich nicht verschieben.", "title" to track.title) }
        }
    }
    /** Card d1799111 (Michelle: a title added by mistake stayed for good): takes the title at [index] of the whole list out –
     *  on the server at once, like a move – with "Widerrufen" (puts it back at its place). */
    fun remove(index: Int) {
        val (playlist, all) = shown ?: load.value ?: return
        val track = all.getOrNull(index) ?: return
        val without = all.toMutableList().apply { removeAt(index) }
        shown = playlist to without
        if (editing) order = order?.let { o -> if (o.getOrNull(index)?.id == track.id) o.toMutableList().apply { removeAt(index) } else o }
        moved = moved || editing
        val text = if (playlist.mixtape) tr("„{title}“ aus dem Mixtape entfernt.", "title" to track.title) else tr("„{title}“ aus der Playlist entfernt.", "title" to track.title)
        scope.launch {
            val ok = withContext(Dispatchers.IO) { server.removeFromPlaylist(route.id, index, track.id) }
            if (!ok) { shown = null; order = if (editing) all else order; state.notice = tr("„{title}“ ließ sich nicht entfernen.", "title" to track.title); return@launch }
            LoadCache.put(key, playlist to without); retry()
            state.notice(text) {
                shown = playlist to all; if (editing) order = all
                scope.launch {
                    val back = withContext(Dispatchers.IO) { server.putBack(route.id, track, index, all.map { it.id }) }
                    if (!back) state.notice = tr("„{title}“ ließ sich nicht wieder einfügen.", "title" to track.title)
                    LoadCache.put(key, playlist to all); retry()
                }
            }
        }
    }
    // Card dd6a3d1c: the cassette's settings and „Seiten optimal füllen“ (as sheets over the page)
    var kassetteOffen by remember(route.id) { mutableStateOf(false) }
    var optimal by remember(route.id) { mutableStateOf<Pair<Playlist, List<Track>>?>(null) }
    if (kassetteOffen) KassettenSheet(state, server, route.id, route.name) { kassetteOffen = false }
    optimal?.let { (p, all) -> Kassette.ausTag(p.kassette)?.let { k -> OptimalSheet(state, server, p, all, k) { optimal = null } } }
    Column(Modifier.fillMaxSize()) {
        // Card f3cba42b: "Freigeben" next to ↓ (own server playlists only).
        var sharing by remember { mutableStateOf(false) }
        if (sharing) load.value?.first?.let { ShareSheet(state, server, it) { sharing = false; shareState = null; shareAsked++ } }
        // Olaf 12.11. („teilen ist für gewöhnlich ein abgerundeter kasten mit einem pfeil aus ihm heraus“): ONE share button
        // (square.and.arrow.up) – with people on the own server, or as a Mixtape link.
        var teilen by remember { mutableStateOf(false) }
        if (teilen) load.value?.let { (p, all) ->
            MenuSheet(tr("Teilen"), p.name, { teilen = false }) {
                MenuRow(tr("Mit Personen auf deinem Server teilen …"), Symbol.People) { teilen = false; sharing = true }
                MenuRow(tr("Als Mixtape-Link senden …"), Symbol.Share, last = true) {
                    teilen = false; scope.launch { sendMixtapeLink(context, state, server, p.id, p.name, all) } }
            }
        }
        val modern = LocalModern.current
        var ground by remember(route.id) { mutableStateOf<Color?>(null) }
        PageFrame(state, modern, ground, title = route.name, trailing = load.value?.takeIf { server.kind != ServerKind.Local }?.let { {
            TopGroup {
                if (editable) TopTextButton(if (editing) tr("Fertig") else tr("Bearbeiten"), bold = editing, inGroup = true) {
                        if (editing) {
                            editing = false; order = null; if (moved) { moved = false; state.generation++ }
                            val n = newName?.trim(); newName = null
                            if (!n.isNullOrEmpty() && n != it.first.name) scope.launch {
                                renamePlaylist(context, state, server, Pin("playlist", it.first.id, it.first.name, null, server.kind == ServerKind.Web), n)
                            }
                        }
                        else { order = it.second; newName = it.first.name; editing = true }
                    }
                if (editing) return@TopGroup
                FavoriteStar(state, server, ItemKind.Playlist, it.first.id)
                if (server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin || server.kind == ServerKind.Navidrome)
                    Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button) { teilen = true }.semantics { contentDescription = tr("Teilen") },
                        contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Share, Ink.tint, 24.dp) }
                // Card 492deb31: "Alle 8 laden" counted the 3 titles that aren't available – only what can come is offered.
                if (server.kind == ServerKind.Web) WebListButton(it.second.filter { t -> !state.playback.isUnavailable(t) }.map { t -> t.asHit(server) }, state, it.first.name,
                    server.cover(it.first.coverId ?: it.second.firstOrNull()?.coverId, 900)) else DownloadButton(state, server, it.second, it.first.name)
            } } }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            loading(shown?.let { Load(it, null, false) } ?: load, retry) { (playlist, all) ->
                val tracks = if (hide) Duplicates.tracks(all) else all
                if (modern) item {
                    ImmersiveHeader(server.playlistCover(playlist, 900, tracks.firstOrNull()?.coverId), playlist.name, null,
                        summary(tracks.size, tracks.sumOf { it.duration }), ground) { ground = it }
                } else item {
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Cover(server.playlistCover(playlist, 600, tracks.firstOrNull()?.coverId), Modifier.size(240.dp), 10.dp)
                        Label(playlist.name, 22f, 700, modifier = Modifier.padding(top = 16.dp, start = 24.dp, end = 24.dp), lines = 2, align = TextAlign.Center)
                        Label(summary(tracks.size, tracks.sumOf { it.duration }), 13f, color = ink.secondary, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                val list = order
                if (editing && list != null) {
                    item {
                        val hint = if (playlist.mixtape) tr("Name des Mixtapes") else tr("Name der Playlist")
                        // Michelle 12.11.: the label sat on an empty node of its own – now the field and its words are one.
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ink.card)
                            .semantics(mergeDescendants = true) { contentDescription = hint }.padding(12.dp)) {
                            androidx.compose.foundation.text.BasicTextField(newName ?: playlist.name, { newName = it }, singleLine = true,
                                textStyle = style(17f, color = ink.label), cursorBrush = androidx.compose.ui.graphics.SolidColor(ink.tint),
                                modifier = Modifier.fillMaxWidth())
                        }
                    }
                    editRows(server, list, drag, hide, ::move, ::remove)
                    return@loading
                }
                sharedLine(shareState)?.let { line -> item {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp).semantics(mergeDescendants = true) { }, horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically) {
                        // Michelle 12.11.: the page's colours as the header uses them (Ink here, not the one read before the page
                        // took on the cover's colours) – grey on the dark cover edge was hardly readable.
                        SymbolIcon(Symbol.People, Ink.secondary, 16.dp)
                        Label(line, 13f, 600, Ink.secondary, modifier = Modifier.padding(start = 6.dp), lines = 2)
                    }
                } }
                item {
                    PlayButtons(state, server, tracks)
                    // Card ff0a17f0: a playlist from the internet – what the own server has plays from there (looked up once, quietly).
                    if (server.kind == ServerKind.Web) LaunchedEffect(tracks) { OwnMatches.check(state, server, tracks) }
                }
                // Card eea4ee65 (Olaf: „in einem leeren Mixtape kann man keine Lieder hinzufügen“): like Apple Music, every own
                // playlist has "Musik hinzufügen" – a search over the own library, ＋ adds at once.
                if (server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin || server.kind == ServerKind.Navidrome) item {
                    ListRow(tr("Musik hinzufügen"), onClick = { state.open(Route.AddMusic(playlist.id, playlist.name, playlist.mixtape)) }, titleColor = Ink.tint, height = 52.dp,
                        leading = { Box(Modifier.size(48.dp).clip(RoundedCornerShape(5.dp)).background(Ink.fill.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                            if (playlist.mixtape) SymbolIcon(Symbol.CassetteAdd, Ink.tint, 26.dp) else SymbolIcon(Symbol.Plus, Ink.tint, 22.dp, weight = 2.2f) } })
                }
                // Card dd6a3d1c: a cassette playlist shows side A and B with the time left instead of the plain list
                Kassette.ausTag(playlist.kassette)?.let { k ->
                    kassettenRows(state, server, playlist, all, k, fuellen = { optimal = playlist to all }, einstellen = { kassetteOffen = true },
                        verschieben = { von, ziel ->
                            val (nach, neu) = kassetteVerschieben(all, k, von, ziel)
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    (nach == von || server.movePlaylistItem(playlist.id, von, nach, all[von].id)) && server.setKassette(playlist.id, neu.tag())
                                }
                                if (!ok) state.notice = tr("Die Kassette ließ sich nicht speichern.")
                                state.generation++
                            }
                        })
                    return@loading
                }
                // Card f23bb4f0: what the server lacks stands in its place, greyed, like an unavailable title in Apple Music.
                val rows = withMissing(tracks, playlist.missing)
                if (playlist.missing.isNotEmpty()) item { MissingHeader(state, playlist.missing, playlistId = playlist.id) }
                // Olaf 05.10.2026: the playlist plays through in its order – server titles and the missing ones that
                // were found in the internet or loaded onto the phone; the rest is skipped.
                fun queue(): List<Track> = rows.mapNotNull { r -> if (r is Track) r else MissingHits.known(context, r as String) }
                itemsIndexed(rows, key = { i, r -> if (r is Track) "$i-${r.id}" else "m$i-$r" }) { _, r ->
                    if (r is Track) TrackRow(state, server, r, remove = if (!editable) null else
                        (if (playlist.mixtape) tr("Aus Mixtape entfernen") else tr("Aus Playlist entfernen")) to { all.indexOfFirst { it === r }.takeIf { it >= 0 }?.let(::remove) }) {
                        val q = queue(); val i = q.indexOf(r)
                        val mixed = if (server.kind == ServerKind.Web) OwnMatches.queue(state, server, q) else null
                        if (mixed != null) state.playback.play(mixed.first, mixed.second, i) else state.playback.play(server, q, i) }
                    else MissingTrackRow(state, r as String, playlist.id, onPlay = { found ->
                        val q = queue().let { list -> if (list.none { it.id == found.id }) list + found else list }
                        state.playback.play(server, q, q.indexOfFirst { it.id == found.id }.coerceAtLeast(0))
                    })
                }
            }
        }
        }
    }
}

/** Card 29f2d48d: a playlist in "Bearbeiten" – the ≡ on the right drags a title (as in the queue); without dragging,
 *  the accessibility actions "Nach oben"/"Nach unten" move it one place. Every row is as high as a title row (60 dp). */
private class Reorder { var dragging by mutableStateOf<Int?>(null); var dragY by mutableFloatStateOf(0f)
    /** Card d1799111: the row whose red minus was tapped – it shows "Entfernen" on the right (iOS). */
    var armed by mutableStateOf<Int?>(null) }

private fun LazyListScope.editRows(server: MusicServer, list: List<Track>, drag: Reorder, hide: Boolean, move: (Int, Int) -> Unit, remove: (Int) -> Unit) {
    // Michelle (29f2d48d): "Bearbeiten" shows 5 rows, the head says "4 Titel" – moving needs every entry of the server's list,
    // so the hidden doubles stay, but say what they are (Duplicates.tracks keeps the order, so one walk finds them).
    val doubles = HashSet<Int>()
    if (hide) { val kept = Duplicates.tracks(list); var k = 0; list.forEachIndexed { i, t -> if (k < kept.size && kept[k] === t) k++ else doubles += i } }
    itemsIndexed(list, key = { i, t -> "e$i-${t.id}" }) { i, t ->
        val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 60.dp.toPx() }
        val lifted = drag.dragging == i
        Box(Modifier.zIndex(if (lifted) 1f else 0f).graphicsLayer { translationY = if (lifted) drag.dragY else 0f }
            .background(if (lifted) Ink.background else Color.Transparent)
            .semantics { customActions = listOfNotNull(
                if (i > 0) CustomAccessibilityAction(tr("Nach oben")) { move(i, i - 1); true } else null,
                if (i < list.lastIndex) CustomAccessibilityAction(tr("Nach unten")) { move(i, i + 1); true } else null,
                CustomAccessibilityAction(tr("Entfernen")) { remove(i); true }) }) {
            val armed = drag.armed == i
            ListRow(t.title, if (i in doubles) tr("{artist} · doppelt, sonst ausgeblendet", "artist" to t.artist) else t.artist, height = 60.dp,
                leading = { Row(verticalAlignment = Alignment.CenterVertically) {
                    // iOS: the red minus in front – tapped, the row offers "Entfernen" on the right; tapped again, it doesn't.
                    Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button) { drag.armed = if (armed) null else i }
                        .semantics { contentDescription = tr("„{title}“ entfernen", "title" to t.title) }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(22.dp).clip(CircleShape).background(Red), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(width = 11.dp, height = 2.dp).clip(RoundedCornerShape(1.dp)).background(Color.White))
                        }
                    }
                    Box(Modifier.width(8.dp))
                    Cover(server.cover(t, 120), Modifier.size(48.dp), 5.dp)
                } },
                trailing = {
                    if (armed) Box(Modifier.fillMaxHeight().background(Red).clickable(role = Role.Button) { drag.armed = null; remove(i) }
                        .padding(horizontal = 16.dp), contentAlignment = Alignment.Center) { Label(tr("Entfernen"), 17f, 400, Color.White) }
                    else Box(Modifier.size(44.dp).pointerInput(i, list) {
                        detectDragGestures(onDragStart = { drag.dragging = i; drag.dragY = 0f },
                            onDragEnd = {
                                val to = (i + Math.round(drag.dragY / rowPx)).coerceIn(0, list.lastIndex)
                                drag.dragging = null; drag.dragY = 0f
                                move(i, to)
                            }, onDragCancel = { drag.dragging = null; drag.dragY = 0f }) { change, d -> change.consume(); drag.dragY += d.y }
                    }.semantics { contentDescription = tr("Verschieben") }, contentAlignment = Alignment.Center) {
                        SymbolIcon(Symbol.Grip, Ink.secondary, 20.dp)
                    }
                })
        }
    }
}

@Composable
fun SearchScreen(state: AppState, server: MusicServer) {
    val ink = Ink
    // Michelle 12.11. (b957ca48, 25 ms per frame while typing): the text is read only by the field – every letter recomposed the
    // whole page (all its loads and the list) because the page itself read it here. The page follows the text through a flow
    // and asks with it 300 ms after the last letter; whether the field is empty is a derived state that changes rarely.
    val queryState = remember { mutableStateOf(state.searchFor ?: state.searchQuery) }
    val suchFokus = remember { androidx.compose.ui.focus.FocusRequester() }
    var query by queryState
    var asked by remember { mutableStateOf(queryState.value.trim()) }
    val queryEmpty by remember { androidx.compose.runtime.derivedStateOf { queryState.value.isEmpty() } }
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { queryState.value }.collectLatest { q: String -> state.searchQuery = q; delay(300); asked = q.trim() }
    }
    LaunchedEffect(state.searchFor) { state.searchFor?.let { query = it; asked = it; state.searchFor = null } }
    // LiDio privat: "Im Netz" beside the own library, like Apple Music's "Apple Music | Deine Mediathek" (card 1843f577).
    val context = androidx.compose.ui.platform.LocalContext.current
    val engine = remember { Variant.engine(context) }
    // Without an own server (the web source is the library) everything is "Im Netz" – no scope to choose.
    val onlyWeb = server.kind == ServerKind.Web
    // Olaf 05.10.2026: one big library, no "Deine Mediathek | Im Netz" – the own server's hits come first, the internet adds
    // what we don't have yet (a title already on the server is left out there).
    val unified = engine != null && !onlyWeb
    val web = engine != null
    val prefs = remember { context.getSharedPreferences("netz", android.content.Context.MODE_PRIVATE) }
    var source by remember { mutableStateOf(runCatching { WebSource.valueOf(prefs.getString("quelle", "")!!) }.getOrDefault(WebSource.All)) }
    // Apple Music's search: one bar of scopes below the field – "Top-Treffer", then each kind on its own (card 324583b9).
    var scope by state::searchScope
    val webServer = remember { Variant.webServer(context) }
    val everywhere = web && source == WebSource.All
    val musicSearch = web && (source == WebSource.Music || everywhere) && !isLink(asked)
    // "Alle Quellen": video and sound sites (titles) and Deezer, Spotify (playlists) besides the music source – side by side.
    val (more, _) = rememberCachedLoad("suche:${state.account?.id}:1:${asked}:${web}:${everywhere}", asked, web, everywhere) {
        if (!web || !everywhere || asked.isEmpty() || isLink(asked) || engine == null) Triple(emptyList<WebHit>(), emptyList<WebHit>(), emptyList<RemoteList>())
        else kotlinx.coroutines.runBlocking(Dispatchers.IO) {
            // Michelle 12.11. (b957ca48): with yt-dlp each letter typed started two Python processes (8 for „pink“, ~50 s of CPU,
            // the whole phone stalled) – only the in-app search here; nothing found is better than a stalled phone.
            val yt = async { runCatching { engine.quickSearch(WebSource.Video, asked, 8) }.getOrDefault(emptyList()) }
            val sc = async { runCatching { engine.quickSearch(WebSource.Sounds, asked, 8) }.getOrDefault(emptyList()) }
            val dz = async { runCatching { DeezerPlaylists().search(asked).take(8) }.getOrDefault(emptyList()) }
            val sp = async { runCatching { state.playback.settings.publicSources().firstOrNull { it.source == Source.Spotify }?.search(asked)?.take(8) }.getOrNull().orEmpty() }
            Triple(yt.await(), sc.await(), dz.await() + sp.await())
        }
    }
    // Deezer / Spotify in "Im Netz": their playlists (card 146a2d74).
    val playlistSource = web && !isLink(asked) && (source == WebSource.Deezer || source == WebSource.Spotify)
    val (found, foundRetry) = rememberCachedLoad("suche:${state.account?.id}:2:${asked}:${source}:${playlistSource}", asked, source, playlistSource) {
        if (!playlistSource || asked.isEmpty()) emptyList() else when (source) {
            WebSource.Deezer -> DeezerPlaylists().search(asked)
            else -> state.playback.settings.publicSources().firstOrNull { it.source == Source.Spotify }?.search(asked)
                ?: throw ServerError(tr("Die Spotify-Suche braucht eine eigene, kostenlose Spotify-App (Client-ID) unter Mediathek → Server. Links gehen auch ohne: einfügen oder aus Spotify teilen."))
        }
    }
    // A Deezer or Spotify playlist link (pasted, or shared from their apps): open it right away.
    // Card 675f037d (Michelle: back reopened the same playlist for good): the remembered search text is emptied here and now – the
    // effect that copies the field into it no longer runs once the page has changed, so "Zurück" found the link again.
    LaunchedEffect(asked) { Links.parse(asked)?.let { (src, id) -> query = ""; asked = ""; state.searchQuery = ""; state.searchFor = null
        state.open(Route.RemotePage(RemoteList(src, id, ""))) } }
    val searchServer = if (musicSearch) webServer ?: server else server
    val (result, retry) = rememberCachedLoad("suche:${state.account?.id}:3:${searchServer.kind}:${asked}:${web}:${musicSearch}", searchServer, asked, web, musicSearch) {
        if (asked.isEmpty() || (web && !musicSearch)) SearchResult()
        // Without the internet the own library still answers.
        else runCatching { searchServer.search(asked) }.getOrElse { if (unified) SearchResult() else throw it }
            .let { if (searchServer.kind == ServerKind.Web) it else it.copy(tracks = SearchRank.tracks(asked, it.tracks)) }
    }
    // Card 567ef35c: the first two internet hits are found ahead while one reads the list (WLAN and mobile data alike,
    // Olaf 10.11.), so a tap on one of them plays at once.
    val firstHits = result.value?.tracks.orEmpty().take(2)
    LaunchedEffect(firstHits.map { it.id }) {
        if (searchServer.kind == ServerKind.Web && firstHits.isNotEmpty())
            runCatching { state.playback.warm(searchServer, firstHits.filterNot { state.playback.isUnavailable(it) }) }
    }
    val ownAsked = unified && asked.isNotEmpty() && !isLink(asked)
    val hideTwice = state.playback.settings.hideDuplicates
    val (ownLoad, _) = rememberCachedLoad("suche:${state.account?.id}:4:${server.kind}:${asked}:${ownAsked}:${hideTwice}", server, asked, ownAsked, hideTwice) {
        if (!ownAsked) SearchResult() else runCatching { server.search(asked) }.getOrDefault(SearchResult())
            .let { it.copy(tracks = SearchRank.tracks(asked, it.tracks)) }
            .let { if (hideTwice) it.copy(tracks = Duplicates.tracks(it.tracks)) else it }
    }
    val own = ownLoad
    val (ownLists, _) = rememberCachedLoad("suche:${state.account?.id}:5:${server.kind}:${asked}:${ownAsked}", server, asked, ownAsked) { if (!ownAsked) emptyList() else runCatching { server.searchPlaylists(asked) }.getOrDefault(emptyList()) }
    // Card af556d77: the own stations (Meine Sender, Zuletzt gehört) by name – on the phone only: what one searches for in the music
    // does not go to the station directory (Kompass); „Im Senderverzeichnis suchen“ asks it when tapped.
    val radioContext = androidx.compose.ui.platform.LocalContext.current
    val radioRevision = Radio.revision.intValue
    val radioHits = remember(asked, radioRevision) { if (asked.length < 2 || isLink(asked)) emptyList() else Radio.ownMatching(radioContext, asked) }
    val (spokenHits, _) = rememberCachedLoad("suche:${state.account?.id}:8:${server.kind}:${asked}:${ownAsked}", server, asked, ownAsked) { if (!ownAsked) emptyList() else runCatching { server.searchSpoken(asked) }.getOrDefault(emptyList()) }
    val (lists, _) = rememberCachedLoad("suche:${state.account?.id}:6:${searchServer.kind}:${asked}:${web}:${musicSearch}", searchServer, asked, web, musicSearch) {
        if (asked.isEmpty() || (web && !musicSearch)) emptyList() else searchServer.searchPlaylists(asked)
    }
    // Video and sound sites and links: the loader's list; every title plays at once (streamed) and loads with ↓.
    val (webResult, webRetry) = rememberCachedLoad("suche:${state.account?.id}:7:${asked}:${source}:${web}:${musicSearch}", asked, source, web, musicSearch) {
        when {
            engine == null || !web || musicSearch || asked.isEmpty() -> "" to emptyList()
            isLink(asked) -> engine.open(if (asked.startsWith("www.")) "https://$asked" else asked)
            else -> "" to engine.search(source, asked)
        }
    }
    var sourcesOn by remember { mutableStateOf(state.playback.settings.publicSources().size) }
    val (remote, _) = rememberCachedLoad("suche:${state.account?.id}:8:${asked}:${sourcesOn}:${web}", asked, sourcesOn, web) {
        if (asked.isEmpty() || web) emptyList() else state.playback.settings.publicSources().flatMap { src -> runCatching { src.search(asked) }.getOrElse { throw it } }
    }
    // Start page (card 81b01b4a): recent searches (a search counts when it stood for 2 s) and genres.
    val recentPrefs = remember { context.getSharedPreferences("suchen", android.content.Context.MODE_PRIVATE) }
    var recent by remember { mutableStateOf(recentPrefs.getString("zuletzt", "")!!.split("\n").filter { it.isNotBlank() }) }
    // Michelle 12.11. (card 059d9e4a): „solarpu“ and „solarpun“ were kept – every pause of 2 s counted. Now a search counts when it
    // was used: the search key, a hit played, or the page left with a term that stood (like iOS); and the beginnings of a kept term
    // ("solarpu" before "solarpunk") go.
    val stoodSince = remember { longArrayOf(0L) }
    LaunchedEffect(asked) { stoodSince[0] = System.currentTimeMillis() }
    fun keep(term: String) {
        if (term.length < 3 || isLink(term)) return
        recent = (listOf(term) + recent.filter { !it.equals(term, true) && !term.startsWith(it, ignoreCase = true) }).take(10)
        recentPrefs.edit().putString("zuletzt", recent.joinToString("\n")).apply()
    }
    // Michelle 12.11.: only a title the user started from here counts – not the next one the queue moves on to by itself.
    val started = state.playback.started
    val startedBefore = remember { intArrayOf(started) }
    LaunchedEffect(started) { if (started != startedBefore[0]) { startedBefore[0] = started; keep(asked) } }
    val leaving = androidx.compose.runtime.rememberUpdatedState(asked)
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { if (System.currentTimeMillis() - stoodSince[0] >= 2000) keep(leaving.value) }
    }
    val genreServer = if (web) webServer ?: server else server
    // Card f2c5617f: kept on the phone, refreshed quietly at most once a day.
    val (genres, _) = rememberCachedLoad("${state.account?.id}:${genreServer.kind}:genres", genreServer, disk = GenresDisk, fresh = 24 * 3_600_000L) { genreServer.genres() }
    // Card 7956c03d: like iOS the keyboard goes when a hit is tapped (it covered the mini player) and when the list is scrolled.
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val playingId = state.playback.current?.id
    val loadingId = state.playback.loading
    // Only a change while the page is open (not what already played when it opened).
    val before = remember { arrayOf(playingId, loadingId) }
    LaunchedEffect(playingId, loadingId) {
        if (playingId != before[0] || loadingId != before[1]) { keyboard?.hide(); focus.clearFocus() }
        before[0] = playingId; before[1] = loadingId
    }
    // Only a finger dragging the list – focusing the field scrolls it into view by itself, and that must not take the focus away.
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) { keyboard?.hide(); focus.clearFocus() } }
    // Michelle 12.11. (search 0.4.90: 52 % janky frames, „Pink Floyd“ after 6.8 s): every net hit was compared with every own one
    // (Matcher.score, regex and Levenshtein) inside the list's content – on the main thread, again at every recomposition. Now
    // once per answer, off the main thread; the net's part waits for it (a few ms), the own part shows at once.
    val netOnly by androidx.compose.runtime.produceState<SearchResult?>(null, result.value, own.value) {
        val net = result.value; val mine = own.value ?: SearchResult()
        value = if (net == null) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val t0 = System.nanoTime()
            val names = mine.artists.map { Matcher.normal(it.name) }.toSet()
            SearchResult(
                net.artists.filter { a -> Matcher.normal(a.name) !in names },
                net.albums.filter { a -> mine.albums.none { Matcher.similar(it.title, a.title) >= 0.9 && Matcher.artistScore(a.artist, it.artist) >= 0.9 } },
                net.tracks.filter { t -> val w = Wanted(t.title, t.artist, seconds = t.duration); mine.tracks.none { Matcher.score(w, it) >= 0.9 } })
                .also { android.util.Log.i("LiDioSuche", "abgleich ms=${(System.nanoTime() - t0) / 1_000_000} netz=${net.tracks.size} eigen=${mine.tracks.size}") }
        }
    }
    val allIn = result.value != null && !ownLoad.loading && netOnly != null && !lists.loading && !more.loading
    val waitedEnough by androidx.compose.runtime.produceState(false, asked, result.value != null) {
        value = false
        if (result.value != null) { kotlinx.coroutines.delay(1200); value = true }
    }
    val settled = allIn || waitedEnough
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = chromePadding()) {
        largeTitle(tr("Suchen"))
        item {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ink.fill.copy(alpha = if (ink.dark) 0.5f else 0.25f))
                .padding(horizontal = 8.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                SymbolIcon(Symbol.Search, ink.secondary, 18.dp)
                Box(Modifier.weight(1f).padding(start = 6.dp)) {
                    if (query.isEmpty()) Label(if (web) tr("Interpreten, Alben, Titel oder Link") else tr("Interpreten, Alben, Titel, Playlists"), 17f, color = ink.secondary)
                    BasicTextField(query, { query = it }, singleLine = true, textStyle = style(17f, color = ink.label), cursorBrush = SolidColor(ink.tint),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { asked = query.trim(); keep(asked); keyboard?.hide() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(suchFokus).semantics { contentDescription = tr("Suchbegriff") })
                    // Card 0c46e9ed (Michelle): picking for another app – the keyboard opens at once
                    if (Picking.aktiv) LaunchedEffect(Unit) { delay(250); runCatching { suchFokus.requestFocus() }; keyboard?.show() }
                }
                if (query.isNotEmpty()) Box(Modifier.clickable(role = Role.Button, onClickLabel = tr("Löschen")) { query = "" }) { SymbolIcon(Symbol.Close, ink.secondary, 16.dp) }
            }
        }
        if (!isLink(asked) && (web || asked.isNotEmpty())) item {
            ScopeBar(scope, if (asked.isEmpty() || (web && !musicSearch)) listOf(SearchScope.Top) else SearchScope.entries, if (web) source else null,
                onSource = { source = it; prefs.edit().putString("quelle", it.name).apply() }) { scope = it }
        }
        if (asked.isEmpty() && queryEmpty) searchStart(state, genreServer, recent, genres.value.orEmpty(), onRecent = { query = it; asked = it },
            onClear = { recent = emptyList(); recentPrefs.edit().remove("zuletzt").apply() })
        else if (playlistSource) {
            if (asked.isNotEmpty()) loading(found, foundRetry) { lists ->
                if (lists.isEmpty()) item { Label(tr("Bei {label} keine Playlist zu „{asked}“.", "label" to source.label, "asked" to asked), 17f, color = ink.secondary, modifier = Modifier.padding(16.dp)) }
                else item { SectionHeader(tr("Playlists")) }
                items(lists, key = { "r" + it.source + it.id }) { p ->
                    ListRow(p.name, listOfNotNull(p.owner.takeIf { it.isNotEmpty() }, if (p.count > 0) tr("{count} Titel", "count" to p.count) else null).joinToString(" · "),
                        onClick = { state.open(Route.RemotePage(p)) }, height = 68.dp,
                        leading = { Cover(p.cover, Modifier.size(56.dp), 6.dp) }, trailing = { Chevron() })
                }
            }
        }
        else if (web && !musicSearch) webSearch(state, asked, source, webResult, webRetry)
        // Michelle 12.11. (b957ca48, trace 0.4.96: ~35 ms of layout and recording for each partial answer): the results are put
        // in at once – when the net, the own server and the comparison are all in (at most 1.2 s after the net) – not piece by piece.
        else if (asked.isNotEmpty() && result.error == null && !settled) item {
            // Moving, not a still „Wird geladen“ (Olaf 25.10.: waiting never as a standstill).
            Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { WaitingRing() }
        }
        else if (asked.isNotEmpty()) loading(result, retry) { netFound ->
            val playlists = lists.value.orEmpty()
            val top = scope == SearchScope.Top
            val mine = own.value ?: SearchResult()
            val myLists = ownLists.value.orEmpty()
            // What the own server has is shown once – as ours; the internet's copy of it is left out (worked out above, off the main thread).
            val found = netOnly ?: SearchResult()
            if (mine.tracks.isNotEmpty() && (top || scope == SearchScope.Titel)) {
                val shown = if (top) mine.tracks.take(4) else mine.tracks
                item { SectionHeader(tr("In deiner Mediathek")) }
                itemsIndexed(shown, key = { _, t -> "mt" + t.id }) { i, track -> TrackRow(state, server, track) { state.playback.play(server, shown, i) } }
            }
            // Michelle 26.11.: audio books and podcasts have a section of their own (they are kept out of the music).
            val spokenFound = spokenHits.value.orEmpty()
            if (spokenFound.isNotEmpty() && top) {
                item { SectionHeader(tr("Hörbücher und Podcasts")) }
                items(spokenFound.take(6), key = { "sp" + it.id }) { h ->
                    ListRow(h.title, listOf(if (h.kind == SpokenKind.Books) tr("Hörbuch") else tr("Podcast"), h.author).filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = { state.open(Route.ShowPage(h.id, h.title, h.kind)) }, height = 68.dp,
                        leading = { Cover(h.coverId?.let { server.cover(it, 160) }, Modifier.size(56.dp), 6.dp) }, trailing = { Chevron() })
                }
            }
            if (top && asked.length >= 3 && !isLink(asked)) {
                item { SectionHeader(tr("Radiosender")) }
                val shown = radioHits.take(3)
                items(shown, key = { "rs" + it.id }) { st -> StationRow(state, st, shown) }
                item { ListRow(tr("„{asked}“ im Senderverzeichnis suchen", "asked" to asked), onClick = {
                    state.open(Route.RadioList("„$asked“", StationQuery.Name(asked))) },
                    leading = { SymbolIcon(Symbol.Radio, Ink.tint, 24.dp) }, trailing = { Chevron() }) }
            }
            if (mine.albums.isNotEmpty() && (top || scope == SearchScope.Alben)) {
                if (mine.tracks.isEmpty()) item { SectionHeader(tr("In deiner Mediathek")) }
                items(if (top) mine.albums.take(3) else mine.albums, key = { "mb" + it.id }) { album ->
                    ListRow(album.title, listOfNotNull(album.artist.ifEmpty { null }, album.year?.toString()).joinToString(" · "),
                        onClick = { state.open(Route.AlbumPage(album.id)) }, height = 68.dp,
                        leading = { Cover(server.cover(album.coverId, 160), Modifier.size(56.dp), 6.dp,
                            fallback = if (album.coverId == null) ({ server.albumCoverFallback(album.id, 160) }) else null) }, trailing = { Chevron() })
                }
            }
            if (myLists.isNotEmpty() && (top || scope == SearchScope.Playlists)) {
                if (mine.tracks.isEmpty() && mine.albums.isEmpty()) item { SectionHeader(tr("In deiner Mediathek")) }
                items(if (top) myLists.take(3) else myLists, key = { "mp" + it.id }) { p ->
                    ListRow(p.name, tr("{trackCount} Titel", "trackCount" to p.trackCount), onClick = { state.open(Route.PlaylistPage(p.id, p.name)) },
                        height = 68.dp, leading = { Cover(server.playlistCover(p, 160), Modifier.size(56.dp), 6.dp) }, trailing = { Chevron() })
                }
            }
            if (mine.artists.isNotEmpty() && (top || scope == SearchScope.Interpreten)) {
                if (mine.tracks.isEmpty() && mine.albums.isEmpty() && myLists.isEmpty()) item { SectionHeader(tr("In deiner Mediathek")) }
                items(if (top) mine.artists.take(2) else mine.artists, key = { "ma" + it.id }) { artist ->
                    ListRow(artist.name, onClick = { state.open(Route.ArtistPage(artist.id, artist.name)) }, height = 60.dp,
                        leading = { Cover(server.cover(artist.coverId, 120), Modifier.size(48.dp), 24.dp) }, trailing = { Chevron() })
                }
            }
            val nothingOwn = mine.tracks.isEmpty() && mine.albums.isEmpty() && mine.artists.isEmpty() && myLists.isEmpty()
            if (nothingOwn && found.artists.isEmpty() && found.albums.isEmpty() && found.tracks.isEmpty() && playlists.isEmpty() && !lists.loading)
                item { Label(if (everywhere) tr("Nirgends etwas zu „{asked}“.", "asked" to asked) else if (web) tr("Bei {MUSIC} nichts zu „{asked}“.", "MUSIC" to Variant.MUSIC, "asked" to asked) else tr("Auf deinem Server nichts zu „{asked}“.", "asked" to asked), 17f, color = ink.secondary, modifier = Modifier.padding(16.dp)) }
            val tracks = if (top) found.tracks.take(6) else found.tracks
            if ((top || scope == SearchScope.Titel) && tracks.isNotEmpty()) {
                item { SectionHeader(tr("Titel"), if (top && found.tracks.size > 6) tr("Alle anzeigen") else null) { scope = SearchScope.Titel } }
                itemsIndexed(tracks, key = { _, t -> "t" + t.id }) { i, track -> TrackRow(state, searchServer, track, subtitle = if (everywhere) "${track.artist} · ${Variant.MUSIC}" else track.artist) { state.playback.play(searchServer, tracks, i) } }
            }
            more.value?.let { (yt, sc, _) ->
                val others = (if (top) yt.take(3) + sc.take(3) else yt + sc).map { it to it.asTrack() }
                if ((top || scope == SearchScope.Titel) && others.isNotEmpty()) {
                    if (tracks.isEmpty()) item { SectionHeader(tr("Titel")) }
                    items(others, key = { "o" + it.second.id }) { (hit, t) ->
                        TrackRow(state, searchServer, t, subtitle = "${t.artist} · ${hit.source.label}") { state.playback.play(searchServer, others.map { it.second }, others.indexOfFirst { it.second.id == t.id }) }
                    }
                }
            }
            val albums = if (top) found.albums.take(4) else found.albums
            if ((top || scope == SearchScope.Alben) && albums.isNotEmpty()) {
                item { SectionHeader(tr("Alben"), if (top && found.albums.size > 4) tr("Alle anzeigen") else null) { scope = SearchScope.Alben } }
                items(albums, key = { "b" + it.id }) { album ->
                    ListRow(album.title, listOfNotNull(album.artist.ifEmpty { null }, album.year?.toString()).joinToString(" · "),
                        onClick = { state.open(Route.AlbumPage(album.id, web = searchServer.kind == ServerKind.Web)) }, height = 68.dp,
                        leading = { Cover(searchServer.cover(album.coverId, 160), Modifier.size(56.dp), 6.dp,
                            fallback = if (album.coverId == null) ({ searchServer.albumCoverFallback(album.id, 160) }) else null) }, trailing = { Chevron() })
                }
            }
            if (top || scope == SearchScope.Playlists) {
                if (web) {
                    val shown = if (top) playlists.take(4) else playlists
                    if (shown.isNotEmpty()) item { SectionHeader(tr("Playlists"), if (top && playlists.size > 4) tr("Alle anzeigen") else null) { scope = SearchScope.Playlists } }
                    items(shown, key = { "p" + it.id }) { p ->
                        ListRow(p.name, listOfNotNull(if (p.trackCount > 0) tr("{trackCount} Titel", "trackCount" to p.trackCount) else "Playlist", if (everywhere) Variant.MUSIC else null).joinToString(" · "),
                            onClick = { state.open(Route.PlaylistPage(p.id, p.name, web = true)) },
                            height = 68.dp, leading = { Cover(searchServer.cover(p.coverId, 160), Modifier.size(56.dp), 6.dp) }, trailing = { Chevron() })
                    }
                    val remoteLists = more.value?.third.orEmpty().let { if (top) it.take(4) else it }
                    if (remoteLists.isNotEmpty() && shown.isEmpty()) item { SectionHeader(tr("Playlists")) }
                    items(remoteLists, key = { "r" + it.source + it.id }) { p ->
                        ListRow(p.name, listOfNotNull(p.owner.takeIf { it.isNotEmpty() }, if (p.count > 0) tr("{count} Titel", "count" to p.count) else null, p.source.label).joinToString(" · "),
                            onClick = { state.open(Route.RemotePage(p)) }, height = 68.dp, leading = { Cover(p.cover, Modifier.size(56.dp), 6.dp) }, trailing = { Chevron() })
                    }
                } else publicPlaylists(state, server, asked, if (top) playlists.take(4) else playlists, if (sourcesOn > 0) remote else null) {
                    state.playback.settings.deezer = true; sourcesOn = state.playback.settings.publicSources().size
                }
            }
            val artists = if (top) found.artists.take(3) else found.artists
            if ((top || scope == SearchScope.Interpreten) && artists.isNotEmpty()) {
                item { SectionHeader(tr("Interpreten"), if (top && found.artists.size > 3) tr("Alle anzeigen") else null) { scope = SearchScope.Interpreten } }
                items(artists, key = { "a" + it.id }) { artist ->
                    ListRow(artist.name, onClick = { state.open(Route.ArtistPage(artist.id, artist.name, web = searchServer.kind == ServerKind.Web)) }, height = 60.dp,
                        leading = { Cover(searchServer.cover(artist.coverId, 120), Modifier.size(48.dp), 24.dp) }, trailing = { Chevron() })
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** The scopes of a search, as in Music on iOS. */
enum class SearchScope(val label: String) { Top(tr("Top-Treffer")), Titel(tr("Titel")), Alben(tr("Alben")), Playlists(tr("Playlists")), Interpreten(tr("Interpreten")) }

/** The bar below the search field: in "Im Netz" first the source as a pull-down button (HIG), then the scopes as capsules. */
@Composable
private fun ScopeBar(scope: SearchScope, scopes: List<SearchScope>, source: WebSource?, onSource: (WebSource) -> Unit, onScope: (SearchScope) -> Unit) {
    val ink = Ink
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (source != null) Box {
            Row(Modifier.clip(RoundedCornerShape(16.dp)).background(ink.fill.copy(alpha = if (ink.dark) 0.5f else 0.25f))
                .clickable(role = Role.DropdownList, onClickLabel = tr("Quelle wählen")) { menu = true }.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(source.color))
                Label(source.label, 15f, 600, modifier = Modifier.padding(start = 6.dp, end = 4.dp))
                SymbolIcon(Symbol.ChevronDown, ink.secondary, 12.dp, weight = 2.6f)
            }
            // Card ac276900: room for the shadow, as in the Now Playing menu.
            val room = with(androidx.compose.ui.platform.LocalDensity.current) { ShadowRoom.roundToPx() }
            if (menu) androidx.compose.ui.window.Popup(onDismissRequest = { menu = false }, offset = androidx.compose.ui.unit.IntOffset(-room, 110 - room),
                properties = androidx.compose.ui.window.PopupProperties(focusable = true, clippingEnabled = false)) {
                Column(Modifier.padding(ShadowRoom).width(230.dp).shadow(24.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
                    .background(if (ink.dark) Color(0xFF2C2C2E) else Color(0xFFF2F2F7))) {
                    val all = WebSource.entries.filter { it.searchable }
                    all.forEachIndexed { i, s ->
                        ListRow(s.label, separator = i < all.lastIndex, onClick = { menu = false; onSource(s) },
                            leading = { Box(Modifier.width(18.dp), contentAlignment = Alignment.Center) { if (s == source) SymbolIcon(Symbol.Check, ink.label, 16.dp, weight = 2.4f) } },
                            trailing = { Box(Modifier.size(8.dp).clip(CircleShape).background(s.color)) })
                    }
                }
            }
        }
        if (scopes.size > 1) scopes.forEach { s ->
            val on = s == scope
            Box(Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) ink.tint else ink.fill.copy(alpha = if (ink.dark) 0.5f else 0.25f))
                .clickable(role = Role.Tab) { onScope(s) }.padding(horizontal = 14.dp, vertical = 6.dp)) {
                Label(s.label, 15f, 600, if (on) Color.White else ink.label)
            }
        }
    }
}

@Composable
fun ServersScreen(state: AppState) {
    val ink = Ink
    var all by remember(state.account) { mutableStateOf(state.accounts.all()) }
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize().background(ink.grouped), contentPadding = chromePadding()) {
            largeTitle(tr("Einstellungen"), topInset = false)
            item { Label(tr("SERVER"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, top = 16.dp, bottom = 6.dp)) }
            item {
                Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                    all.forEachIndexed { i, account ->
                        ListRow(account.name.ifEmpty { account.address }, if (account.kind == ServerKind.Local) tr("{count} Ordner", "count" to (LocalLibrary.decode(account.address).size))
                            else listOf(account.kind.label, account.user).filter { it.isNotBlank() }.joinToString(" · "), height = 60.dp,
                            separator = i < all.lastIndex, onClick = { state.use(account) },
                            leading = { SymbolIcon(Symbol.Server, ink.tint, 24.dp) },
                            trailing = { if (account.id == state.account?.id) SymbolIcon(Symbol.Check, ink.tint, 18.dp, weight = 2.4f) })
                    }
                }
            }
            state.account?.takeIf { it.kind != ServerKind.Local }?.let { account -> item { AddressSettings(state, account) } }
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 20.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                    ListRow(tr("Server hinzufügen"), onClick = { state.adding = true }, titleColor = ink.tint, separator = true)
                    ListRow(tr("Ordner auf diesem Gerät hinzufügen"), onClick = { state.pickFolder() }, titleColor = ink.tint, separator = true)
                    if (state.account?.kind == ServerKind.Local) {
                        val scope = androidx.compose.runtime.rememberCoroutineScope()
                        val context = androidx.compose.ui.platform.LocalContext.current
                        ListRow(tr("Ordner neu durchsuchen"), onClick = { state.account?.let { a -> scope.launch { scanLocal(state, a) } } }, titleColor = ink.tint, separator = true)
                        LocalLibrary.decode(state.account?.address ?: "").forEach { folder ->
                            val name = android.net.Uri.decode(folder.lastPathSegment ?: "").substringAfterLast(':').ifEmpty { tr("Ordner") }
                            ListRow(name, tr("Ordner auf diesem Gerät"), height = 56.dp, trailing = {
                                Label(tr("Entfernen"), 15f, 400, Red, Modifier.clickable(role = Role.Button) {
                                    // Give the grant back to Android, then read what's left (or drop the source when nothing is).
                                    runCatching { context.contentResolver.releasePersistableUriPermission(folder, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                                    val account = state.account ?: return@clickable
                                    val rest = LocalLibrary.decode(account.address) - folder
                                    if (rest.isEmpty()) { state.accounts.remove(account.id); java.io.File(context.filesDir, "lokal/${account.id}.json").delete()
                                        state.account = state.accounts.active(); state.stacks.clear(); state.generation++; all = state.accounts.all() }
                                    else scope.launch { scanLocal(state, account.copy(address = LocalLibrary.encode(rest))) }
                                })
                            })
                        }
                    }
                    // Michelle 26.11.: one tap signed off Erika's Emby on 12.11. – she heard only the internet for two weeks unnoticed.
                    // Now asked first, like every destructive action on iOS; the last own server says what goes with it.
                    var askSignOff by remember { mutableStateOf(false) }
                    ListRow(tr("Diesen Server abmelden"), onClick = { askSignOff = true },
                        titleColor = androidx.compose.ui.graphics.Color(0xFFFF3B30), separator = false)
                    if (askSignOff) {
                        val current = state.account
                        val last = current != null && current.kind != ServerKind.Web && current.kind != ServerKind.Local &&
                            all.none { it.id != current.id && it.kind != ServerKind.Web && it.kind != ServerKind.Local }
                        Ask(tr("„{name}“ abmelden?", "name" to (current?.name?.ifEmpty { current.address } ?: "")),
                            if (last) tr("Das ist dein einziger eigener Server. Danach spielt LiDio nur noch aus dem Netz – deine Mediathek, Playlists, Podcasts und Hörbücher sind weg, bis du den Server mit Benutzername und Passwort wieder hinzufügst.")
                            else tr("Du kannst ihn jederzeit mit Benutzername und Passwort wieder hinzufügen."),
                            tr("Abmelden"), onYes = {
                                askSignOff = false
                                state.account?.let { state.accounts.remove(it.id) }
                                state.playback.controller?.stop()
                                all = state.accounts.all(); state.account = state.accounts.active(); state.stacks.clear(); state.generation++
                            }, onNo = { askSignOff = false })
                    }
                }
            }
            item {
                var wifi by remember { mutableStateOf(state.playback.settings.wifiBitrate) }
                var mobile by remember { mutableStateOf(state.playback.settings.mobileBitrate) }
                Label(tr("AUDIOQUALITÄT (KBIT/S)"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, bottom = 6.dp))
                Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card).padding(vertical = 6.dp)) {
                    for ((label, value, set) in listOf(Triple(tr("WLAN"), wifi, { v: Int -> wifi = v; state.playback.settings.wifiBitrate = v }),
                        Triple(tr("Mobile Daten"), mobile, { v: Int -> mobile = v; state.playback.settings.mobileBitrate = v }))) {
                        Label(label, 15f, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
                        Segmented(Settings.BITRATES.map(Settings::label), Settings.BITRATES.indexOf(value).coerceAtLeast(0),
                            Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { set(Settings.BITRATES[it]) }
                    }
                }
                Label(tr("„Original“ spielt die Datei, wie sie auf dem Server liegt. Kleinere Werte lässt der Server umrechnen – das spart Datenvolumen."),
                    13f, color = ink.secondary, lines = 4, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 6.dp, bottom = 20.dp))
            }
            item {
                var hide by remember { mutableStateOf(state.playback.settings.hideDuplicates) }
                Label(tr("MEDIATHEK"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, bottom = 6.dp))
                Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                    ListRow(tr("Duplikate ausblenden"), tr("Gleicher Titel vom gleichen Interpreten nur einmal"), height = 60.dp,
                        trailing = { IosSwitch(hide, tr("Duplikate ausblenden")) { hide = it; state.playback.settings.hideDuplicates = it; state.generation++ } })
                    // Card 7ac89c11: lyrics from LRCLIB when the server has none.
                    var lyricsOnline by remember { mutableStateOf(state.playback.settings.lyricsOnline) }
                    ListRow(tr("Liedtexte aus dem Netz"), tr("Fehlt der Text auf dem Server, fragt LiDio LRCLIB"), height = 60.dp, separator = false,
                        trailing = { IosSwitch(lyricsOnline, tr("Liedtexte aus dem Netz")) { lyricsOnline = it; state.playback.settings.lyricsOnline = it } })
                }
                Label(tr("Für Liedtexte gehen Titel und Interpret an lrclib.net – frei, ohne Konto und Werbung."), 13f, color = ink.secondary, lines = 2,
                    modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 6.dp))
                Spacer(Modifier.height(20.dp))
            }
            item {
                Label(tr("HILFE"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, bottom = 6.dp))
                Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                    ListRow(tr("Anleitung"), tr("Rundgang, Kapitel, PDF, Datenschutz"), height = 60.dp, onClick = { state.open(Route.Guide) }, trailing = { Chevron() })
                    // Rechtliches like Apple's Einstellungen › Info (card 93f6a101): what LiDio ships, with its licences.
                    ListRow(tr("Lizenzen"), separator = false, onClick = { state.open(Route.Licenses) }, trailing = { Chevron() })
                }
                Spacer(Modifier.height(20.dp))
            }
            item {
                val w = state.winamp
                Label(tr("DARSTELLUNG"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, bottom = 6.dp))
                Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                    // Card d894cc42: "Klassisch" or "Modern" (iOS 26) – independent of the Winamp view.
                    Label(tr("Erscheinungsbild"), 15f, modifier = Modifier.padding(start = 16.dp, top = 10.dp))
                    Segmented(listOf(tr("Klassisch"), tr("Modern")), if (state.modern) 1 else 0, Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        state.modern = it == 1; state.playback.settings.modern = it == 1
                    }
                    Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(ink.separator))
                    // Language: like the system or chosen here – takes effect at the next start.
                    Label(tr("Sprache"), 15f, modifier = Modifier.padding(start = 16.dp, top = 10.dp))
                    val i18n = io.github.veritasx1.lidio.i18n.I18n
                    val codes = listOf<String?>(null) + i18n.LANGUAGES.keys
                    Segmented(listOf(tr("System")) + i18n.LANGUAGES.values, codes.indexOf(i18n.chosen).coerceAtLeast(0), Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        i18n.chosen = codes[it]; state.notice = tr("Die Sprache wechselt beim nächsten Start von LiDio.")
                    }
                    Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(ink.separator))
                    val context = androidx.compose.ui.platform.LocalContext.current
                    var allowed by remember { mutableStateOf(LockScreen.allowed(context)) }
                    LaunchedEffect(Unit) { while (true) { allowed = LockScreen.allowed(context); kotlinx.coroutines.delay(1000) } }
                    fun permission() = runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + context.packageName))) }
                    // Card f9a9581e (Olaf 08.10.): Winamp as a whole on or off – off from the start. Off, nothing of it shows, and
                    // Android's "display over other apps" is never asked for.
                    ListRow(tr("Winamp-Modus"), tr("Winamp-2-Ansicht mit Skins, Equalizer und Playlist"), height = 60.dp, titleColor = ink.label,
                        separator = w.mode, trailing = { IosSwitch(w.mode, tr("Winamp-Modus")) { on -> w.switchMode(on) } })
                    if (w.mode) {
                        ListRow(tr("Winamp auf dem Sperrbildschirm"), if (w.lockScreen && !allowed) tr("Erlaubnis fehlt – hier antippen") else tr("Wenn Musik läuft und Winamp offen war"),
                            height = 60.dp, titleColor = ink.label, onClick = if (w.lockScreen && !allowed) ({ permission() }) else null,
                            trailing = { IosSwitch(w.lockScreen, tr("Winamp auf dem Sperrbildschirm")) { on ->
                                w.lockScreen = on; w.save(); if (on && !LockScreen.allowed(context)) permission() } })
                        ListRow(tr("Winamp-Skin"), height = 48.dp, separator = Milk.loaded, onClick = { state.open(Route.Skins) }, trailing = {
                            Label(SkinLibrary.nameOf(state.accounts.context, w.skin), 17f, color = ink.secondary, modifier = Modifier.padding(end = 6.dp)); Chevron() })
                        // Milkdrop's presets (card 93611f35): loaded only on request, deletable here at any time.
                        if (Milk.loaded) {
                            var askDelete by remember { mutableStateOf(false) }
                            // Michelle 12.11. (Hinweis = Knopf): the row only shows; deleting is its own red „Löschen“, after a question.
                            ListRow(tr("Milkdrop-Presets"), if (state.milkPresets) tr("Geladen") else tr("Nicht geladen – kommen auf Wunsch von projectM"),
                                height = 60.dp, separator = false, titleColor = ink.label,
                                onClick = if (state.milkPresets) null else ({ state.withMilkPresets { } }),
                                trailing = if (state.milkPresets) ({ Label(tr("Löschen"), 17f, 400, Color(0xFFFF3B30),
                                    Modifier.clickable(role = Role.Button) { askDelete = true }.padding(8.dp)) }) else null)
                            if (askDelete) androidx.compose.ui.window.Dialog(onDismissRequest = { askDelete = false }) {
                                Column(Modifier.clip(RoundedCornerShape(14.dp)).background(ink.elevated).padding(16.dp)) {
                                    Label(tr("Milkdrop-Presets löschen?"), 17f, 600)
                                    Label(tr("Sie lassen sich jederzeit wieder laden."), 15f, lines = 3, modifier = Modifier.padding(top = 8.dp))
                                    Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) {
                                        Label(tr("Abbrechen"), 17f, color = ink.tint, modifier = Modifier.clickable(role = Role.Button) { askDelete = false }.padding(8.dp))
                                        Label(tr("Löschen"), 17f, 600, color = Color(0xFFFF3B30), modifier = Modifier.clickable(role = Role.Button) {
                                            MilkPresets.remove(state.accounts.context); state.milkPresets = false; state.milk = false; askDelete = false }.padding(8.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                Label(tr("„Modern“ sieht aus wie Musik unter iOS 27: Glas, schwebende Leiste, Suche als eigener Knopf. ") +
                    if (w.mode) tr("Der Blitz unten in „Jetzt läuft“ wechselt in die Winamp-Ansicht, der Blitz im Winamp-Fenster wieder zurück. LiDio merkt sich, welche Ansicht du zuletzt hattest.")
                    else tr("Mit dem Winamp-Modus bekommt „Jetzt läuft“ einen Blitz für die Ansicht im Stil von Winamp 2."),
                    13f, color = ink.secondary, lines = 3, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 6.dp, bottom = 20.dp))
            }
            item { OfflineSettings(state) }
            item { PublicSettings(state) }
            item { Label(tr("LiDio spricht nur mit den Servern, die du hier einträgst. Passwörter bleiben verschlüsselt auf diesem Gerät."),
                13f, color = ink.secondary, lines = 4, modifier = Modifier.padding(horizontal = 32.dp)) }
        }
    }
}

/** Both addresses of the server in use, and which one is in use now. */
@Composable
fun AddressSettings(state: AppState, account: Account) {
    val ink = Ink
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var home by remember(account.id) { mutableStateOf(account.address) }
    var away by remember(account.id) { mutableStateOf(account.external) }
    fun save() {
        val clean = { a: String -> a.trim().trimEnd('/').let { if (it.isEmpty() || it.startsWith("http")) it else "https://$it" } }
        val next = account.copy(address = clean(home).ifEmpty { account.address }, external = clean(away))
        if (next != account) { state.accounts.save(next); state.account = next; scope.launch { state.resolve() } }
    }
    Label(tr("ADRESSEN"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, top = 20.dp, bottom = 6.dp))
    Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
        for ((label, value, set) in listOf(Triple(tr("Im WLAN"), home, { v: String -> home = v }), Triple(tr("Unterwegs"), away, { v: String -> away = v }))) {
            Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(label, 15f, modifier = Modifier.width(96.dp))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Label(tr("optional"), 15f, color = ink.tertiary)
                    BasicTextField(value, set, singleLine = true, textStyle = style(15f, color = ink.label), cursorBrush = SolidColor(ink.tint),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = tr("Adresse {label}", "label" to label) }
                            .onFocusChanged { if (!it.isFocused) save() })
                }
                if (Reach.normal(state.address) == Reach.normal(value) && value.isNotEmpty())
                    Label(tr("in Benutzung"), 13f, 600, Green, Modifier.padding(start = 8.dp))
            }
        }
    }
    Label(tr("Im WLAN nimmt LiDio die schnelle Adresse, sonst die für unterwegs – beim Start und bei jedem Netzwechsel, auch während der Wiedergabe."),
        13f, color = ink.secondary, lines = 3, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 6.dp))
}

/** "Lieblingstitel": everything marked with ★, from the server (Emby/Jellyfin favourites, Navidrome stars). */
@Composable
fun FavoritesScreen(state: AppState, server: MusicServer) {
    val hide = state.playback.settings.hideDuplicates
    val (load, retry) = rememberCachedLoad("${state.account?.id}:${server.kind}:favoriten:$hide", server, state.generation) {
        server.favorites().let { if (hide) Duplicates.tracks(it) else it } }
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle(tr("Lieblingstitel"), topInset = false)
            loading(load, retry) { all ->
                val tracks = all.filter { state.playback.isFavorite(it) }
                if (tracks.isEmpty()) item {
                    EmptyState(Symbol.Star, tr("Noch keine Lieblingstitel"),
                        tr("Tippe in „Jetzt läuft“ auf ★ oder halte einen Titel gedrückt → Favorit."))
                } else item { PlayButtons(state, server, tracks) }
                itemsIndexed(tracks, key = { _, t -> "f" + t.id }) { i, t -> TrackRow(state, server, t) { state.playback.play(server, tracks, i) } }
            }
        }
    }
}

/** A genre/mood: its albums (own library) or playlists (web source), as tiles. */
@Composable
fun GenreScreen(state: AppState, server: MusicServer, genre: Genre) {
    val (albums, retry) = rememberCachedLoad("${state.account?.id}:${server.kind}:genre:${genre.id}", server, genre.id) {
        // a tile for several spellings: the albums of all of them (aa4935bb)
        (listOf(genre) + genre.same).flatMap { server.genreAlbums(it) }.distinctBy { it.id }
    }
    val (lists, _) = rememberLoad(server, genre.id) { server.genrePlaylists(genre) }
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle(GenreNames.local(genre.name), topInset = false)
            // Card 8fa32042: a mood from the web has only playlists – then they fill the page as a grid (like Apple's
            // category pages) instead of one row to the right with nothing below it.
            val onlyLists = albums.value?.isEmpty() == true || server.kind == ServerKind.Web
            lists.value?.takeIf { it.isNotEmpty() }?.let {
                item { SectionHeader(tr("Playlists")) }
                if (onlyLists) playlistGrid(state, server, it) else item { PlaylistRow(state, server, it) }
            }
            loading(albums, retry) { a -> if (a.isNotEmpty()) { item { SectionHeader(tr("Alben")) }; albumGrid(state, server, a) } }
        }
    }
}

/** Search before typing, like Music on iOS: what was searched lately, then genres and moods as coloured tiles. */
fun LazyListScope.searchStart(state: AppState, server: MusicServer, recent: List<String>, genres: List<Genre>, onRecent: (String) -> Unit, onClear: () -> Unit) {
    if (recent.isNotEmpty()) {
        item { SectionHeader(tr("Zuletzt gesucht"), tr("Löschen"), onClear) }
        items(recent, key = { "r$it" }) { q ->
            ListRow(q, onClick = { onRecent(q) }, height = 44.dp, titleColor = Ink.tint,
                leading = { Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Search, Ink.secondary, 16.dp) } })
        }
    }
    val shown = GenreNames.shown(genres)
    if (shown.isNotEmpty()) {
        item { SectionHeader(tr("Kategorien entdecken")) }
        items(shown.chunked(2), key = { row -> "k" + row.joinToString { it.id } }) { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { g -> GenreTile(state, server, g, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** A category tile like Apple Music (card ef701805, Olaf's template): a picture from the category over the whole tile, toned in
 *  the tile's colour (grey picture, colour on top in "colour" blending – the duotone look), the name at the bottom left. The
 *  picture changes every 10 hours, to another cover of the category. */
@Composable
private fun GenreTile(state: AppState, server: MusicServer, g: Genre, modifier: Modifier) {
    val color = g.color?.let { Color(it.toInt()) } ?: genreColor(g.name)
    val slot = (System.currentTimeMillis() / (10 * 3_600_000L)).toInt()
    val (picture, _) = rememberCachedLoad("${server.kind}:kachel:${g.id}:$slot", server, g.id, slot, disk = TextDisk, fresh = 24 * 3_600_000L) {
        server.genreCover(g, slot + (g.id.hashCode() and 0xff)) }
    val grey = remember { androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f) }) }
    Box(modifier.aspectRatio(1.6f).clip(RoundedCornerShape(12.dp)).background(color)
        .clickable(role = Role.Button) { state.open(Route.GenrePage(g, web = server.kind == ServerKind.Web)) }) {
        picture.value?.let { url ->
            Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(color, blendMode = androidx.compose.ui.graphics.BlendMode.Color)
                    drawRect(color.copy(alpha = 0.18f))
                }) {
                Cover(url, Modifier.fillMaxSize(), 0.dp, colorFilter = grey)
            }
        }
        // A soft shade at the bottom keeps the name readable on any picture.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.5f))))
        Label(GenreNames.local(g.name), 19f, 800, Color.White, lines = 2, shadow = OnArt,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 10.dp, end = 12.dp))
    }
}

/** A steady colour per genre name (Apple's tiles are colourful). */
fun genreColor(name: String): Color {
    val palette = listOf(0xFFE5484D, 0xFFF76B15, 0xFFFFB224, 0xFF30A46C, 0xFF12A594, 0xFF0090FF, 0xFF3E63DD, 0xFF8E4EC6, 0xFFD6409F, 0xFF978365)
    return Color(palette[(name.lowercase().hashCode() and 0x7fffffff) % palette.size])
}

/** A mix tile like Apple's: a colour gradient with the mix's name. */
@Composable
fun MixTile(title: String, subtitle: String, colors: List<Color>, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(Brush.linearGradient(colors)).clickable(role = Role.Button, onClick = onClick)
        .padding(12.dp), verticalArrangement = Arrangement.Bottom) {
        Label(title, 20f, 700, Color.White, lines = 2)
        Label(subtitle, 13f, color = Color.White.copy(alpha = 0.85f), lines = 2)
    }
}

/** A mix's page: its titles, play/shuffle, and "Neu mischen" (a new selection). */
@Composable
fun MixScreen(state: AppState, server: MusicServer, kind: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var round by remember { mutableStateOf(0) }
    val (load, retry) = rememberLoad(server, kind, round) {
        when (kind) {
            "favoriten" -> {
                val favs = server.favorites().shuffled()
                val similar = favs.take(3).flatMap { f -> runCatching { server.similar(f, 15) }.getOrDefault(emptyList()) }
                Fewer.filter(context, state.account?.id ?: "", (favs.take(25) + similar).distinctBy { it.id }).shuffled().take(50)
            }
            else -> Fewer.filter(context, state.account?.id ?: "", server.discover(50))
        }
    }
    Column(Modifier.fillMaxSize()) {
        NavBar(state, trailing = { Label(tr("Neu mischen"), 17f, color = Ink.tint, modifier = Modifier.clickable(role = Role.Button) { round++ }) })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle(if (kind == "favoriten") tr("Lieblings-Mix") else tr("Neu entdecken"), topInset = false)
            loading(load, retry) { tracks ->
                if (tracks.isEmpty()) item {
                    Label(if (kind == "favoriten") tr("Markiere Titel mit ★ – daraus entsteht dein Mix.") else tr("Hier ist gerade nichts Ungehörtes."), 15f,
                        color = Ink.secondary, lines = 3, modifier = Modifier.padding(16.dp))
                } else item { PlayButtons(state, server, tracks) }
                itemsIndexed(tracks, key = { _, t -> "x" + t.id }) { i, t -> TrackRow(state, server, t) { state.playback.play(server, tracks, i) } }
            }
        }
    }
}


/** Card eea4ee65: "Musik hinzufügen" to a playlist – search the own library (or pick from the favourites and what came in lately);
 *  ＋ adds the title at once and turns into a tick. */
@Composable
fun AddMusicScreen(state: AppState, shown: MusicServer, route: Route.AddMusic) {
    val ink = Ink
    // Always the own server – LiDio privat may be on its internet fallback for a moment, and a title can only go into an own
    // playlist from the own library (Olaf: „Musik lässt sich nicht hinzufügen – es gibt sogar eine Meldung“).
    val server = remember(state.account, state.address) {
        state.account?.let { a -> if (a.kind == ServerKind.Local || a.kind == ServerKind.Web) null else state.serverFor(a.copy(address = state.address.ifEmpty { a.address })) } ?: shown
    }
    var query by remember { mutableStateOf("") }
    var asked by remember { mutableStateOf("") }
    LaunchedEffect(query) { delay(300); asked = query.trim() }
    val added = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Sample.release() } }
    val (found, _) = rememberLoad(server, asked) {
        (if (asked.isEmpty()) (runCatching { server.favorites() }.getOrDefault(emptyList()) + runCatching { server.tracks(40, 0) }.getOrDefault(emptyList())).distinctBy { it.id }.take(60)
        else server.addMusicSearch(asked)).let { if (state.playback.settings.hideDuplicates) Duplicates.tracks(it) else it }
    }
    Column(Modifier.fillMaxSize()) {
        NavBar(state, trailing = { Label(tr("Fertig"), 17f, 600, ink.tint, Modifier.clickable(role = Role.Button) { state.generation++; state.back() }) })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle(tr("Musik hinzufügen"), topInset = false)
            item { Label(tr("zu „{name}“", "name" to route.name), 15f, color = ink.secondary, modifier = Modifier.padding(horizontal = 16.dp)) }
            item {
                Row(Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ink.grouped).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    SymbolIcon(Symbol.Search, ink.secondary, 18.dp); Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Label(tr("Interpreten, Alben, Titel"), 17f, color = ink.tertiary)
                        androidx.compose.foundation.text.BasicTextField(query, { query = it }, singleLine = true, textStyle = style(17f, color = ink.label),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(ink.tint), modifier = Modifier.fillMaxWidth().semantics { contentDescription = tr("Suchen") })
                    }
                }
            }
            if (asked.isEmpty()) item { SectionHeader(tr("Lieblingstitel und zuletzt hinzugefügt")) }
            found.value?.let { tracks ->
                // Card a6ffa818: an empty search says so, like the search tab.
                if (tracks.isEmpty() && asked.isNotEmpty()) item { Label(tr("Auf deinem Server nichts zu „{asked}“.", "asked" to asked), 17f,
                    color = ink.secondary, modifier = Modifier.padding(16.dp)) }
                items(tracks, key = { "add" + it.id }) { t ->
                    val done = t.id in added
                    val hearing = Sample.playing == t.id
                    // Card 4521aad4: a tap on the row hears the title for a moment (once more: stop); ＋ adds it.
                    ListRow(t.title, t.artist, height = 60.dp, onClick = { Sample.toggle(context, state.playback, server, t) { state.notice = it } },
                        modifier = Modifier.semantics { if (hearing) stateDescription = tr("Wird vorgehört – antippen beendet") },
                        leading = { Box(contentAlignment = Alignment.Center) {
                            Cover(server.cover(t, 120), Modifier.size(48.dp), 5.dp)
                            if (hearing) Box(Modifier.size(48.dp).clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = 0.45f)),
                                contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Pause, Color.White, 20.dp) }
                        } },
                        trailing = {
                            Box(Modifier.size(36.dp).clip(CircleShape).clickable(enabled = !done, role = Role.Button) {
                                added += t.id
                                addScope.launch {
                                    // One quiet second try (a moment without the network) before the message.
                                    val ok = withContext(Dispatchers.IO) { server.addToPlaylist(route.playlistId, listOf(t)) || run { Thread.sleep(800); server.addToPlaylist(route.playlistId, listOf(t)) } }
                                    if (!ok) { added -= t.id; state.notice = tr("„{title}“ ließ sich nicht hinzufügen.", "title" to t.title) }
                                }
                            }.semantics { contentDescription = if (done) tr("Hinzugefügt") else tr("Hinzufügen") }, contentAlignment = Alignment.Center) {
                                if (done) SymbolIcon(Symbol.Check, ink.secondary, 18.dp, weight = 2.4f)
                                else if (route.mixtape) SymbolIcon(Symbol.CassetteAdd, ink.tint, 26.dp) else SymbolIcon(Symbol.Plus, ink.tint, 22.dp, weight = 2.2f)
                            }
                        })
                }
            }
        }
    }
}

private val addScope = kotlinx.coroutines.MainScope()
