package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Card af556d77 (R1, iOS Music's „Radio“, Audials' range): Meine Sender, Zuletzt gehört, the most liked of the own country and
 *  region, browsing by genre, country and language, a search by name and an address added by hand. */
@Composable
fun RadioScreen(state: AppState) {
    val context = LocalContext.current
    val revision = Radio.revision.intValue
    val favorites = remember(revision) { Radio.favorites(context) }
    val recent = remember(revision) { Radio.recent(context) }
    val home = remember { Radio.homeCountry() }
    val region = remember(revision) { Radio.region(context) }
    val top = rememberStations(StationQuery.Country(home))
    var adding by remember { mutableStateOf(false) }
    if (adding) AddStationSheet(state) { adding = false }
    val recRevision = RadioRecorder.revision.intValue
    val recorded = remember(recRevision) { RadioRecorder.recordings(context).take(10) }
    val running = RadioRecorder.running.values.toList()
    val plans = rememberPlans(state)
    val snippets = remember(recRevision) { RadioRecorder.snippets(context) }
    val wishes = remember(Wishes.revision.intValue) { Wishes.all(context) }
    var wishing by remember { mutableStateOf(false) }
    if (wishing) WishSheet(state) { wishing = false }
    var planning by remember { mutableStateOf<Pair<Station, RadioPlan?>?>(null) }
    planning?.let { (s, p) -> PlanSheet(state, s, p) { planning = null } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
        largeTitle(tr("Radio"), trailing = {
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { adding = true }
                .semantics { contentDescription = tr("Sender-Adresse hinzufügen") }, contentAlignment = Alignment.Center) {
                SymbolIcon(Symbol.Plus, Ink.tint, 22.dp, weight = 2.2f)
            }
        })
        item { Column { RadioSearchField(state) } }
        if (favorites.isNotEmpty()) {
            item { SectionHeader(tr("Meine Sender")) }
            item { StationTiles(state, favorites) }
        }
        if (recent.isNotEmpty()) {
            item { SectionHeader(tr("Zuletzt gehört"), tr("Löschen")) { Radio.forgetRecent(context) } }
            items(recent, key = { "z" + it.id }) { s -> StationRow(state, s, recent) }
        }
        // Card 37c2cccc: the recordings on the phone (running ones first) – a tap plays, a long press deletes.
        if (recorded.isNotEmpty() || running.isNotEmpty()) {
            item { SectionHeader(tr("Aufnahmen")) }
            items(running, key = { "r" + it.key }) { r ->
                val what = listOfNotNull(if (r.want != null) tr("Wunschliste") else if (r.split) tr("Titel einzeln") else null,
                    if (r.endsAt > 0) tr("bis {zeit}", "zeit" to java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date(r.endsAt))) else null)
                ListRow(r.station, (listOf(tr("Nimmt auf")) + what).joinToString(" · "), leading = { Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color(0xFFFF3B30))) } },
                    height = 60.dp, trailing = { Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { RadioRecorder.stop(r.key) }
                        .semantics { contentDescription = tr("Aufnahme beenden") }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(Ink.label)) } })
            }
            items(recorded, key = { "f" + it.file.path }) { f ->
                var asking by remember { mutableStateOf(false) }
                if (asking) MenuSheet(f.station, f.file.nameWithoutExtension, { asking = false }) {
                    MenuRow(tr("Abspielen"), Symbol.Play) { asking = false; state.playback.playRecordings(recorded, recorded.indexOf(f)) }
                    MenuRow(tr("Löschen"), Symbol.Trash, last = true, color = Red) { asking = false; RadioRecorder.delete(f) }
                }
                ListRow(f.station, listOfNotNull(f.file.nameWithoutExtension.substringBefore(" - "), "%.0f MB".format(f.file.length() / 1e6),
                    f.titles.size.takeIf { it > 0 }?.let { tr("{n} Titel", "n" to it) }).joinToString(" · "),
                    onClick = { state.playback.playRecordings(recorded, recorded.indexOf(f)) }, onLongClick = { asking = true },
                    leading = { Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Radio, Ink.tint, 24.dp) } }, height = 60.dp)
            }
        }
        // Card ab24312a: the collection „Radio-Mitschnitte“ – the newest songs, a tap plays them.
        if (snippets.isNotEmpty()) {
            item { SectionHeader(tr("Radio-Mitschnitte"), tr("{n} Titel", "n" to snippets.size)) {} }
            val shown = snippets.take(8).map { f -> RecordedFile(f, RadioRecorder.splitSong(f.nameWithoutExtension).first.ifEmpty { f.parentFile?.name ?: "" }, emptyList()) }
            items(shown, key = { "m" + it.file.path }) { f ->
                val (artist, title) = RadioRecorder.splitSong(f.file.nameWithoutExtension)
                var asking by remember { mutableStateOf(false) }
                if (asking) MenuSheet(title, artist.ifEmpty { null }, { asking = false }) {
                    MenuRow(tr("Abspielen"), Symbol.Play) { asking = false; state.playback.playRecordings(shown, shown.indexOf(f)) }
                    MenuRow(tr("Löschen"), Symbol.Trash, last = true, color = Red) { asking = false; RadioRecorder.delete(f) }
                }
                ListRow(title, artist.ifEmpty { null }, onClick = { state.playback.playRecordings(shown, shown.indexOf(f)) }, onLongClick = { asking = true }, height = 56.dp,
                    leading = { Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Note, Ink.tint, 22.dp) } })
            }
        }
        // Card 0ffe48fb: the wish list – how many wishes, and whether it is listening right now.
        item {
            val n = wishes.size; val on = running.count { it.key.startsWith(Wishes.PREFIX) }
            ListRow(tr("Wunschliste"), when { on > 0 -> tr("Hört {n} Sender ab", "n" to on); n == 0 -> tr("Lieder wünschen und mitschneiden lassen")
                n == 1 -> tr("1 Wunsch"); else -> tr("{n} Wünsche", "n" to n) }, onClick = { wishing = true }, height = 60.dp,
                leading = { Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Star, Ink.tint, 22.dp) } },
                trailing = { Chevron() })
        }
        // Card 37c2cccc: the plans – a tap changes one, a swipe deletes it, a long press pauses it.
        if (plans.isNotEmpty()) {
            item { SectionHeader(tr("Geplante Aufnahmen")) }
            items(plans, key = { "p" + it.id + it.onServer }) { p -> PlanRow(state, p) { planning = p.station to p } }
        }
        if (favorites.isEmpty() && recent.isEmpty()) item {
            Label(tr("Tippe auf einen Sender, um ihn live zu hören. Mit dem Herz kommt er zu „Meine Sender“."), 15f,
                color = Ink.secondary, lines = 4, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
        item { SectionHeader(tr("Stöbern")) }
        item { BrowseRow(Symbol.Sparkles, tr("Genres")) { state.open(Route.RadioFacets(Radio.FacetKind.Genre)) } }
        item { BrowseRow(Symbol.Globe, tr("Länder")) { state.open(Route.RadioFacets(Radio.FacetKind.Country)) } }
        item { BrowseRow(Symbol.Quote, tr("Sprachen")) { state.open(Route.RadioFacets(Radio.FacetKind.Language)) } }
        item {
            BrowseRow(Symbol.Pin, if (region != null) tr("In deiner Region: {name}", "name" to region) else tr("In deiner Region …")) {
                if (region != null) state.open(Route.RadioList(region, StationQuery.Region(home, region)))
                else state.open(Route.RadioFacets(Radio.FacetKind.Region))
            }
        }
        item { BrowseRow(Symbol.Star, tr("Weltweit beliebt"), last = true) { state.open(Route.RadioList(tr("Weltweit beliebt"), StationQuery.Top())) } }
        item {
            SectionHeader(tr("Beliebt in {land}", "land" to Radio.countryShown(home)), tr("Alle")) {
                state.open(Route.RadioList(Radio.countryShown(home), StationQuery.Country(home)))
            }
        }
        stationList(state, top.first, top.second, limit = 15)
        item {
            Label(tr("Senderverzeichnis: radio-browser.info (frei, ohne Konto). LiDio zählt keine Klicks und schickt nur „LiDio“ als Kennung."),
                12f, color = Ink.tertiary, lines = 4, modifier = Modifier.padding(16.dp))
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** Kept stations at once, fresh ones from the catalogue behind them (when older than a day or not there yet). */
@Composable
fun rememberStations(query: StationQuery): Pair<List<Station>?, String?> {
    val context = LocalContext.current
    var stations by remember(query) { mutableStateOf(Radio.keptStations(context, query)) }
    var error by remember(query) { mutableStateOf<String?>(null) }
    LaunchedEffect(query) {
        if (stations != null && !Radio.isStale(context, query)) return@LaunchedEffect
        val fresh = withContext(Dispatchers.IO) { runCatching { Radio.stations(context, query, fresh = true) } }
        fresh.onSuccess { stations = it; error = null }
            .onFailure { if (stations == null) error = tr("Das Senderverzeichnis ist gerade nicht erreichbar.") }
    }
    return stations to error
}

private fun androidx.compose.foundation.lazy.LazyListScope.stationList(state: AppState, stations: List<Station>?, error: String?, limit: Int = Int.MAX_VALUE) {
    when {
        stations != null && stations.isEmpty() -> item { Label(tr("Keine Sender gefunden."), 15f, color = Ink.secondary, modifier = Modifier.padding(16.dp)) }
        stations != null -> { val shown = stations.take(limit); items(shown, key = { "s" + it.id }) { s -> StationRow(state, s, shown) } }
        error != null -> item { Label(error, 15f, color = Ink.secondary, lines = 3, modifier = Modifier.padding(16.dp)) }
        else -> item { Waiting() }
    }
}

/** A list of stations (a genre, a country, a language, a region, a search). */
@Composable
fun RadioListScreen(state: AppState, route: Route.RadioList) {
    val (stations, error) = rememberStations(route.query)
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle(route.title, topInset = false)
            stationList(state, stations, error)
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

fun RadioFacetTitle(kind: Radio.FacetKind) = when (kind) {
    Radio.FacetKind.Genre -> tr("Genres"); Radio.FacetKind.Country -> tr("Länder")
    Radio.FacetKind.Language -> tr("Sprachen"); Radio.FacetKind.Region -> tr("Region wählen")
}

/** Genres, countries, languages – or the regions of the own country, one of which becomes „In deiner Region“. */
@Composable
fun RadioFacetsScreen(state: AppState, route: Route.RadioFacets) {
    val context = LocalContext.current
    val home = remember { Radio.homeCountry() }
    var facets by remember(route) { mutableStateOf<List<RadioFacet>?>(null) }
    var error by remember(route) { mutableStateOf<String?>(null) }
    var filter by remember(route) { mutableStateOf("") }
    var attempt by remember(route) { mutableStateOf(0) }
    LaunchedEffect(route, attempt) {
        withContext(Dispatchers.IO) { runCatching { Radio.facets(context, route.kind, home) } }
            .onSuccess { facets = it }.onFailure { error = tr("Das Senderverzeichnis ist gerade nicht erreichbar.") }
    }
    Column(Modifier.fillMaxSize()) {
    NavBar(state)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
        largeTitle(RadioFacetTitle(route.kind), topInset = false)
        if (route.kind == Radio.FacetKind.Region) item {
            Label(tr("Wähle einmal deine Region – LiDio fragt nicht nach deinem Standort."), 15f, color = Ink.secondary, lines = 3,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        item { FilterField(filter, tr("Filtern")) { filter = it } }
        val list = facets
        when {
            list != null -> {
                val shown = if (filter.isBlank()) list else list.filter { facetName(route.kind, it).contains(filter.trim(), ignoreCase = true) }
                items(shown, key = { it.code + it.name }) { f ->
                    val name = facetName(route.kind, f)
                    ListRow(name, tr("{n} Sender", "n" to f.count), onClick = {
                        when (route.kind) {
                            Radio.FacetKind.Genre -> state.open(Route.RadioList(name, StationQuery.Genre(f.name)))
                            Radio.FacetKind.Country -> state.open(Route.RadioList(name, StationQuery.Country(f.code)))
                            Radio.FacetKind.Language -> state.open(Route.RadioList(name, StationQuery.Language(f.name)))
                            Radio.FacetKind.Region -> { Radio.setRegion(context, f.name); state.open(Route.RadioList(f.name, StationQuery.Region(home, f.name))) }
                        }
                    }, trailing = { SymbolIcon(Symbol.ChevronRight, Ink.tertiary, 14.dp) })
                }
            }
            error != null -> { val why = error ?: ""; item { Failed(why) { error = null; attempt++ } } }
            else -> item { Waiting() }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    }
}

/** Genres come in lower case from the catalogue; countries are shown in the user's language. */
private fun facetName(kind: Radio.FacetKind, f: RadioFacet) = when (kind) {
    Radio.FacetKind.Genre -> f.name.replaceFirstChar { it.titlecase() }
    Radio.FacetKind.Country -> Radio.countryShown(f.code)
    Radio.FacetKind.Language -> f.name.replaceFirstChar { it.titlecase() }
    Radio.FacetKind.Region -> f.name
}

@Composable
private fun BrowseRow(symbol: Symbol, title: String, last: Boolean = false, onClick: () -> Unit) {
    ListRow(title, onClick = onClick, separator = !last,
        leading = { SymbolIcon(symbol, Ink.tint, 24.dp) }, trailing = { SymbolIcon(Symbol.ChevronRight, Ink.tertiary, 14.dp) })
}

@Composable
private fun FilterField(value: String, hint: String, onChange: (String) -> Unit) {
    val ink = Ink
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ink.fill)
        .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SymbolIcon(Symbol.Search, ink.secondary, 18.dp)
        Box(Modifier.weight(1f).padding(start = 6.dp)) {
            if (value.isEmpty()) Label(hint, 17f, color = ink.tertiary)
            BasicTextField(value, onChange, singleLine = true, textStyle = style(17f, color = ink.label), cursorBrush = SolidColor(ink.tint),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint })
        }
    }
}

/** „Sender suchen“: hits come while typing (Michelle 10.12.); „Suchen“ on the keyboard opens the whole list. */
@Composable
private fun RadioSearchField(state: AppState) {
    val ink = Ink
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<Station>>(emptyList()) }
    LaunchedEffect(text) {
        val t = text.trim()
        if (t.length < 2) { hits = emptyList(); return@LaunchedEffect }
        kotlinx.coroutines.delay(350)          // typing on: one question per pause, not per letter
        hits = withContext(kotlinx.coroutines.Dispatchers.IO) { Radio.stations(context, StationQuery.Name(t)) }?.take(6) ?: hits
    }
    val hint = tr("Sender suchen")
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ink.fill)
        .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SymbolIcon(Symbol.Search, ink.secondary, 18.dp)
        Box(Modifier.weight(1f).padding(start = 6.dp)) {
            if (text.isEmpty()) Label(hint, 17f, color = ink.tertiary)
            BasicTextField(text, { text = it.take(80) }, singleLine = true, textStyle = style(17f, color = ink.label), cursorBrush = SolidColor(ink.tint),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (text.isNotBlank()) state.open(Route.RadioList("„${text.trim()}“", StationQuery.Name(text))) }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint })
        }
    }
    if (text.trim().length >= 2) Column {
        hits.forEach { s -> StationRow(state, s, hits) }
        if (hits.isNotEmpty()) ListRow(tr("Alle Treffer für „{asked}“", "asked" to text.trim()), onClick = {
            state.open(Route.RadioList("„${text.trim()}“", StationQuery.Name(text)))
        }, titleColor = ink.tint, trailing = { Chevron() })
    }
}

/** A station's logo – the radio waves on grey where it has none. */
@Composable
fun StationLogo(s: Station, size: Dp, corner: Dp = 8.dp) {
    if (s.favicon != null) Cover(s.favicon, Modifier.size(size), corner)
    else Box(Modifier.size(size).clip(RoundedCornerShape(corner)).background(Ink.fill), contentAlignment = Alignment.Center) {
        SymbolIcon(Symbol.Radio, Ink.secondary, size * 0.5f)
    }
}

/** Olaf 10.12. („die aufnahme soll auch still gemacht werden können“): record without playing – the whole show or the
 *  songs one by one – from a station's long-press menu; a running one is ended there. */
@Composable
fun RecordMenuRows(context: android.content.Context, s: Station, close: () -> Unit, plan: () -> Unit) {
    if (RadioRecorder.isRecording(s.id)) MenuRow(tr("Aufnahme beenden"), Symbol.Cassette) { close(); RadioRecorder.stop(s.id) }
    else {
        MenuRow(tr("Aufnehmen, ohne abzuspielen"), Symbol.Cassette) { close(); RadioRecorder.start(context, s) }
        MenuRow(tr("Titel einzeln mitschneiden, ohne abzuspielen"), Symbol.Note) { close(); RadioRecorder.start(context, s, split = true) }
    }
    MenuRow(tr("Aufnahme planen …"), Symbol.Pin) { close(); plan() }
}

/** A station in a list: logo, name, genre · quality · country, the heart. A tap plays it (the list behind it for ⏮ / ⏭). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun StationRow(state: AppState, s: Station, list: List<Station>) {
    val context = LocalContext.current
    val revision = Radio.revision.intValue
    val favorite = remember(revision, s.id) { Radio.isFavorite(context, s.id) }
    val playing = state.playback.current?.id == Radio.PREFIX + s.id
    var menu by remember { mutableStateOf(false) }
    var planning by remember { mutableStateOf(false) }
    if (planning) PlanSheet(state, s) { planning = false }
    if (menu) MenuSheet(s.name, s.line().ifBlank { null }, { menu = false }) {
        MenuRow(tr("Abspielen"), Symbol.Play) { menu = false; state.playback.playStations(list, list.indexOf(s).coerceAtLeast(0)) }
        RecordMenuRows(context, s, { menu = false }) { planning = true }
        MenuRow(if (favorite) tr("Aus „Meine Sender“ entfernen") else tr("Zu „Meine Sender“"), Symbol.Heart, last = true) { menu = false; Radio.toggleFavorite(context, s) }
    }
    ListRow(s.name, s.line().ifBlank { null }, onClick = { state.playback.playStations(list, list.indexOf(s).coerceAtLeast(0)) }, onLongClick = { menu = true },
        leading = { StationLogo(s, 44.dp) }, height = 60.dp, titleColor = if (playing) Red else Ink.label,
        trailing = { Heart(favorite) { Radio.toggleFavorite(context, s) } })
}

@Composable
private fun Heart(on: Boolean, toggle: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Switch, onClick = toggle)
        .semantics { contentDescription = tr("Meine Sender"); stateDescription = if (on) tr("Ein") else tr("Aus") }, contentAlignment = Alignment.Center) {
        SymbolIcon(Symbol.Heart, if (on) Red else Ink.tertiary, 22.dp, filled = on)
    }
}

/** „Meine Sender“ as tiles in a row (iOS Music's stations); long press: remove or move to the front. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun StationTiles(state: AppState, favorites: List<Station>) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf<Station?>(null) }
    var planning by remember { mutableStateOf<Station?>(null) }
    planning?.let { s -> PlanSheet(state, s) { planning = null } }
    menu?.let { s ->
        MenuSheet(s.name, s.line().ifBlank { null }, { menu = null }) {
            MenuRow(tr("Abspielen"), Symbol.Play) { menu = null; state.playback.playStations(favorites, favorites.indexOf(s)) }
            RecordMenuRows(context, s, { menu = null }) { planning = s }
            if (favorites.indexOf(s) > 0) MenuRow(tr("Nach vorne"), Symbol.ChevronLeft) { menu = null; Radio.moveFavorite(context, favorites.indexOf(s), 0) }
            MenuRow(tr("Aus „Meine Sender“ entfernen"), Symbol.Trash, last = true, color = Red) { menu = null; Radio.toggleFavorite(context, s) }
        }
    }
    LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(favorites, key = { _, s -> "m" + s.id }) { i, s ->
            val playing = state.playback.current?.id == Radio.PREFIX + s.id
            Column(Modifier.width(104.dp).combinedClickable(role = Role.Button, onClick = { state.playback.playStations(favorites, i) },
                onLongClick = { menu = s }, onLongClickLabel = tr("Mehr")).semantics(mergeDescendants = true) { contentDescription = s.name }) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                    StationLogo(s, 104.dp, 12.dp)
                    if (playing) LiveBadge(Modifier.align(Alignment.BottomStart).padding(6.dp))
                }
                Label(s.name, 13f, 500, modifier = Modifier.padding(top = 6.dp), lines = 2)
            }
        }
    }
}

/** The red „LIVE“ of iOS Music's radio. */
@Composable
fun LiveBadge(modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(4.dp)).background(Red).padding(horizontal = 5.dp, vertical = 1.dp)) {
        UnscaledText { Label(tr("LIVE"), 11f, 700, androidx.compose.ui.graphics.Color.White) }
    }
}

/** „Sender-Adresse hinzufügen“: a stream or playlist address (.m3u/.pls) and a name – checked, then in „Meine Sender“. */
@Composable
private fun AddStationSheet(state: AppState, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    MenuSheet(tr("Sender-Adresse hinzufügen"), tr("Stream- oder Playlist-Adresse (.m3u, .pls)"), onClose) {
        @Suppress("NAME_SHADOWING") val ink = Ink
        for (field in 0..1) {
            val value = if (field == 0) address else name
            val hint = if (field == 0) tr("Adresse, z. B. https://…/stream.mp3") else tr("Name (freiwillig)")
            val set = { v: String -> if (field == 0) address = v.trim() else name = v }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ink.grouped).padding(10.dp)) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Label(hint, 17f, color = ink.tertiary)
                    BasicTextField(value, { set(it.take(500)) }, singleLine = true, textStyle = style(17f, color = ink.label), cursorBrush = SolidColor(ink.tint),
                        keyboardOptions = if (field == 0) KeyboardOptions(keyboardType = KeyboardType.Uri) else KeyboardOptions.Default,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint })
                }
            }
        }
        problem?.let { Label(it, 15f, color = Red, lines = 3, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        MenuRow(tr("Abbrechen"), Symbol.Close) { onClose() }
        MenuRow(if (busy) tr("Wird geprüft …") else tr("Hinzufügen und abspielen"), Symbol.Plus, last = true, color = ink.tint) {
            if (busy || address.isBlank()) return@MenuRow
            busy = true; problem = null
            scope.launch {
                val s = withContext(Dispatchers.IO) { runCatching { Radio.ownStation(address, name) }.getOrNull() }
                busy = false
                if (s == null) { problem = tr("Unter dieser Adresse antwortet kein Sender."); return@launch }
                if (!Radio.isFavorite(context, s.id)) Radio.toggleFavorite(context, s)
                state.playback.playStations(listOf(s))
                onClose()
            }
        }
    }
}
