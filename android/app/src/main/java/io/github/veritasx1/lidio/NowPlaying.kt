package io.github.veritasx1.lidio

import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.selection.toggleable
import io.github.veritasx1.lidio.i18n.tr

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick

/** Now Playing as on the iPhone: the artwork's colour behind everything, big art that shrinks when paused, the
 *  scrubber, the three big buttons, volume; the queue ("Als Nächstes") with shuffle and repeat behind the list button.
 *  Always light-on-dark, like Apple's. Swipe down (or the grabber) closes it. */
@Composable
fun NowPlaying(state: AppState, server: MusicServer, onClose: () -> Unit) {
    val playback = state.playback
    val track = playback.current
    var tint by remember { mutableStateOf(Color(0xFF3A3A3C)) }
    var showQueue by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    var scrubbing by remember { mutableStateOf<Float?>(null) }
    val white = Color.White
    val soft = Color.White.copy(alpha = 0.55f)

    var video by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    // Lyrics (card 7ac89c11): looked for in the background as soon as a title plays; nothing found = nothing shown.
    var showLyrics by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var lyrics by remember(track?.id) { mutableStateOf<List<LyricLine>?>(null) }
    LaunchedEffect(track?.id) {
        val t = track ?: return@LaunchedEffect
        if (Radio.isRadio(t.id)) { lyrics = null; return@LaunchedEffect }     // card af556d77: a station has no lyrics
        val from = when {
            t.path?.contains("/Aus dem Netz/") == true -> null
            t.path?.startsWith("https://") == true -> null
            else -> server
        }
        lyrics = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { Lyrics.load(context, from, t, state.playback.settings.lyricsOnline) }.getOrNull()
        }
        if (lyrics == null) showLyrics = false
    }
    // "Modern" (card d894cc42): behind everything the cover itself, huge and soft – like iOS 26.
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    if (state.modern && track != null) {
        Cover(server.cover(track, 300), Modifier.fillMaxSize().graphicsLayer { scaleX = 1.8f; scaleY = 1.8f }.blur(60.dp), 0.dp)
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.25f), Color.Black.copy(alpha = 0.6f)))))
    }
    Column(Modifier.fillMaxSize().background(if (state.modern) Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent)) else Brush.verticalGradient(listOf(tint, Color(0xFF111111))))
        .pointerInput(Unit) {
            detectVerticalDragGestures(onDragEnd = { if (drag > 220f) onClose(); drag = 0f }) { _, dy -> drag = (drag + dy).coerceAtLeast(0f) }
        }
        .windowInsetsPadding(WindowInsets.statusBars).windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 28.dp)) {
        Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp).clickable(onClickLabel = tr("Schließen"), onClick = onClose), contentAlignment = Alignment.Center) {
            Box(Modifier.size(36.dp, 5.dp).clip(CircleShape).background(soft))
        }
        if (track == null) { Spacer(Modifier.weight(1f)); return@Column }

        if (showLyrics && lyrics != null) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(server.cover(track, 200), Modifier.size(64.dp), 6.dp, onTint = { tint = it })
                Column(Modifier.weight(1f).padding(start = 12.dp)) { Label(track.title, 17f, 600, white); Label(track.artist, 15f, color = soft) }
            }
            LyricsView(lyrics!!, playback.position, Modifier.weight(1f), playback.current) { ms -> playback.seek(ms); if (!playback.playing) playback.toggle() }
        } else if (showQueue) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(server.cover(track, 200), Modifier.size(64.dp), 6.dp, onTint = { tint = it })
                Column(Modifier.weight(1f).padding(start = 12.dp)) { Label(track.title, 17f, 600, white); Label(track.artist, 15f, color = soft) }
            }
            QueueView(playback, server, Modifier.weight(1f))
        } else {
            // The art: full width while playing, a step smaller when paused (Apple's spring).
            val inset: Dp by animateDpAsState(if (playback.playing) 0.dp else 28.dp, spring(dampingRatio = 0.6f), label = "Cover")
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                // The spring overshoots below zero on the way back – padding must never be negative.
                val artModifier = Modifier.padding(inset.coerceAtLeast(0.dp)).fillMaxWidth().aspectRatio(1f).shadow(if (playback.playing) 24.dp else 10.dp, RoundedCornerShape(if (state.modern) 14.dp else 10.dp))
                if (playback.live) StationArt(server.cover(track, 900), artModifier, if (state.modern) 14.dp else 10.dp, onTint = { tint = it })
                else Cover(server.cover(track, 900), artModifier, if (state.modern) 14.dp else 10.dp, onTint = { tint = it })
            }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (playback.live) {
                        // Card af556d77 (iOS Music's radio): the song the station names, under it the station – or the station alone.
                        Label(playback.liveSong ?: track.title, 22f, 700, white, lines = 2)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LiveBadge()
                            Label(if (playback.liveSong != null) track.title else track.artist, 17f, 400, soft, Modifier.padding(start = 8.dp))
                        }
                        if (playback.reconnecting) Label(tr("Verbindung zum Sender wird wiederhergestellt …"), 15f, 600, Color(0xFFFF6961), lines = 2)
                    } else {
                    Label(track.title, 22f, 700, white)
                    Label(track.artist, 20f, 400, soft, Modifier.clickable(enabled = track.artist.isNotBlank(), onClickLabel = tr("Zum Interpreten")) {
                        onClose(); state.openArtist(track) })
                    }
                    // Card 675bbc17 (Apple Books): the chapter playing and what is left of it.
                    if (playback.spoken) {
                        val chapters = rememberChapters(server, track, playback.length)
                        val at = Spoken.chapterAt(chapters, playback.position)
                        chapters.getOrNull(at)?.let { c ->
                            val end = chapters.getOrNull(at + 1)?.startMs ?: playback.length
                            Label(tr("{chapter} · noch {left}", "chapter" to c.title, "left" to Spoken.minutes((end - playback.position).coerceAtLeast(0))),
                                15f, 500, soft, Modifier.padding(top = 2.dp))
                        }
                    }
                    // Card 567ef35c: why the internet title did not come (the round arrow under it tries again).
                    loadingReason(playback, track)?.let { Label(it, 15f, 600, Color(0xFFFF6961)) }
                }
                // Card af556d77: a station has the heart of „Meine Sender“ instead of ★ and the title's menu.
                if (playback.live) {
                    val station = remember(track.id) { Radio.find(context, track.id.removePrefix(Radio.PREFIX)) ?: playback.station() }
                    val revision = Radio.revision.intValue
                    val mine = remember(revision, track.id) { Radio.isFavorite(context, track.id.removePrefix(Radio.PREFIX)) }
                    // Card 37c2cccc: record the station – a red dot; while it records the time and a square to stop.
                    var planning by remember { mutableStateOf(false) }
                    if (planning && station != null) PlanSheet(state, station) { planning = false }
                    if (station != null) RecordButton(station, white, playback.liveSong) { planning = true }
                    if (station != null) Box(Modifier.padding(start = 10.dp).size(32.dp).clip(CircleShape).background(white.copy(alpha = 0.15f))
                        .clickable(role = Role.Switch) { Radio.toggleFavorite(context, station) }
                        .semantics { contentDescription = tr("Meine Sender"); stateDescription = if (mine) tr("Ein") else tr("Aus") }, contentAlignment = Alignment.Center) {
                        SymbolIcon(Symbol.Heart, white, 16.dp, filled = mine)
                    }
                } else {
                // Like Music on iOS: "•••" opens the title's menu (share, go to the album, the music video).
                var more by remember { mutableStateOf(false) }
                // ★ like iOS: the favourite, kept on the server.
                val fav = playback.isFavorite(track)
                Box(Modifier.padding(end = 10.dp).size(32.dp).clip(CircleShape).background(white.copy(alpha = 0.15f))
                    .clickable(role = Role.Button) { playback.toggleFavorite(track) }
                    .semantics { contentDescription = if (fav) tr("Aus Favoriten entfernen") else tr("Favorit") }, contentAlignment = Alignment.Center) {
                    SymbolIcon(Symbol.Star, white, 16.dp, filled = fav)
                }
                Box {
                    Box(Modifier.size(32.dp).clip(CircleShape).background(white.copy(alpha = 0.15f))
                        .clickable(role = Role.Button, onClickLabel = tr("Mehr")) { more = true }
                        .semantics { contentDescription = tr("Mehr") }, contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Ellipsis, white, 18.dp) }
                    // Card 0aaed7d3: "Zur Playlist …" (false) or "Zum Mixtape …" (true).
                    var adding by remember { mutableStateOf<Boolean?>(null) }
                    if (more) NowPlayingMenu(state, server, track, onVideo = { video = true }, onClose = onClose, onShare = { sharing = true }, onAdd = { adding = it }) { more = false }
                    if (sharing) ShareChoice(state, server, track) { sharing = false }
                    adding?.let { mixtapes -> PlaylistPicker(state, server, listOf(track), mixtapes = mixtapes) { adding = null } }
                }
                }
            }
        }

        // Card af556d77: a station has no time – a full bar with LIVE instead of the scrubber (iOS Music).
        if (playback.live) {
            Box(Modifier.padding(top = 18.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(white.copy(alpha = 0.9f)))
            Box(Modifier.fillMaxWidth().height(18.dp), contentAlignment = Alignment.Center) { Label(tr("LIVE"), 12f, 700, soft) }
        } else {
        // Scrubber with times – live while dragging, the jump happens on release.
        val length = playback.length.coerceAtLeast(1)
        val fraction = scrubbing ?: (playback.position.toFloat() / length).coerceIn(0f, 1f)
        IosSlider(fraction, { scrubbing = it }, tr("Position im Titel"), Modifier.padding(top = 18.dp), fill = white.copy(alpha = 0.9f),
            track = white.copy(alpha = 0.25f), thumb = false, onRelease = { scrubbing?.let { playback.seek((it * length).toLong()) }; scrubbing = null })
        Row(Modifier.fillMaxWidth()) {
            Label(duration(((fraction * length) / 1000).toInt()), 12f, 500, soft, tabular = true)
            Spacer(Modifier.weight(1f))
            Label("-" + duration(((length - fraction * length) / 1000).toInt().coerceAtLeast(0)), 12f, 500, soft, tabular = true)
        }
        }

        var choosingSpeed by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            // Michelle 10.12. (af556d77, like iOS Music's live radio): no ⏮/⏭ and no winding for a station.
            if (playback.spoken) JumpButton(playback, forward = false) else if (playback.live) Spacer(Modifier.size(64.dp)) else SkipButton(playback, forward = false)
            PlayOrLoading(playback, white, 72.dp, 40.dp) {
                Big(if (playback.playing) Symbol.Pause else Symbol.Play, if (playback.playing) tr("Pause") else tr("Wiedergabe"), 52.dp,
                    onLongClick = { choosingSpeed = true }, longLabel = tr("Geschwindigkeit")) { playback.toggle() }
            }
            if (playback.spoken) JumpButton(playback, forward = true) else if (playback.live) Spacer(Modifier.size(64.dp)) else SkipButton(playback, forward = true)
        }
        // Card 483109af: not at 1× – the speed stands small under the buttons; a tap goes back to 1×.
        if (playback.speed != 1f && !playback.spoken) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Label(speedLabel(playback.speed), 13f, 600, white, Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = tr("Normale Geschwindigkeit")) { playback.changeSpeed(1f) }
                .padding(horizontal = 12.dp, vertical = 4.dp), tabular = true)
        }
        if (choosingSpeed) MenuSheet(tr("Geschwindigkeit"), null, { choosingSpeed = false }) {
            // Card c16e4957: podcasts and books from 0.5× to 2× like Apple Podcasts; the music keeps its four steps.
            val speeds = if (playback.spoken) listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f) else listOf(1f, 1.25f, 1.5f, 2f)
            // Michelle 11.11.: a ▶ after each step looked like a play button – like the sort menu, only the chosen one has a tick.
            speeds.forEachIndexed { i, v ->
                ListRow(speedLabel(v), separator = i < speeds.lastIndex, onClick = { playback.changeSpeed(v); choosingSpeed = false },
                    trailing = { if (playback.speed == v) SymbolIcon(Symbol.Check, Ink.tint, 16.dp, weight = 2.4f) })
            }
        }

        // Card 437eb092: with the boost the slider goes to 300 %; the red part glows while the sound really overdrives
        // (heard in Dsp, 0.7 s afterglow), and the level shows under it when switched on.
        var clipping by remember { mutableStateOf(false) }
        var level by remember { mutableFloatStateOf(0f) }
        val meter = playback.meter
        LaunchedEffect(playback.boost, meter, playback.playing) {
            if (!playback.playing || !(playback.boost || meter)) { clipping = false; level = 0f; return@LaunchedEffect }
            var until = 0L
            while (true) {
                val now = androidx.compose.runtime.withFrameMillis { it }
                val heard = Dsp.level()
                if (heard > 1f) until = now + 700
                clipping = now < until
                level = (heard * (playback.volume / Dsp.boost).coerceAtMost(1f)).coerceAtMost(1f).let { if (heard > 1f) -it else it }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SymbolIcon(Symbol.SpeakerLow, soft, 16.dp)
            IosSlider(playback.volume, { playback.changeVolume(it) }, tr("Lautstärke"), Modifier.weight(1f).padding(horizontal = 10.dp),
                fill = white.copy(alpha = 0.9f), track = white.copy(alpha = 0.25f), thumb = false, top = playback.maxVolume, clipping = clipping)
            SymbolIcon(Symbol.SpeakerHigh, soft, 18.dp)
        }
        if (meter) LevelMeter(level, soft, white, Modifier.padding(start = 26.dp, end = 28.dp, top = if (playback.boost) 10.dp else 2.dp))
        // Like iOS's bottom row (lyrics · AirPlay · queue): lyrics · order · Winamp · queue. The music video is in "•••".
        // Card c16e4957: a podcast episode or audio book has Apple Podcasts' row – speed · sleep timer · queue; lyrics, order,
        // the sound knobs and Winamp belong to the music.
        if (playback.spoken) SpokenRow(playback, server, white, soft, showQueue, onBookmark = {
            // Card fa7c0a73: a bookmark at this very place, at once – the note can follow in the book's list.
            val t = playback.current; val account = state.account?.id
            if (t != null && account != null) { val b = Bookmark(t.id, playback.position)
                Bookmarks.add(state.accounts.context, account, server, b); state.notice = tr("{what} gesetzt", "what" to Bookmarks.said(b)) }
        }, { choosingSpeed = true }) { showQueue = !showQueue; showLyrics = false }
        else Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            // No text found: the button stays dim and does nothing – the listener is never disturbed (card 7ac89c11).
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(if (showLyrics) white.copy(alpha = 0.25f) else Color.Transparent)
                .clickable(role = Role.Button, enabled = lyrics != null, onClickLabel = tr("Liedtext")) { showLyrics = !showLyrics; showQueue = false }
                .semantics { contentDescription = if (lyrics != null) tr("Liedtext") else tr("Kein Liedtext") }, contentAlignment = Alignment.Center) {
                SymbolIcon(Symbol.Quote, if (showLyrics) white else if (lyrics != null) soft else white.copy(alpha = 0.2f), 22.dp)
            }
            // Card 208e755b (Olaf 06.10.2026: "nicht drei buttons sondern alles in einem button … ein sauberes UI"): one button
            // for the order – in order → shuffle → repeat all → repeat this title → in order. Its symbol shows the mode; off it
            // stays dim like the others. Autoplay ∞ went to the settings (Wiedergabe).
            val order = playback.order
            if (!playback.live) Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(if (order != Order.InOrder) white.copy(alpha = 0.25f) else Color.Transparent)
                .clickable(role = Role.Button, onClickLabel = tr("Reihenfolge ändern")) { playback.cycleOrder(); state.notice = playback.order.label() }
                .semantics { contentDescription = tr("Reihenfolge: {mode}", "mode" to order.label()) }, contentAlignment = Alignment.Center) {
                SymbolIcon(order.symbol, if (order != Order.InOrder) white else soft, 22.dp)
            }
            BassButton(state, white, soft)
            TrebleButton(state, white, soft)
            // The Winamp view – a gimmick, one tap away; LiDio remembers which view was last. Only with the Winamp-Modus on
            // (card f9a9581e): without it the row is iOS's own – lyrics · order · queue.
            if (state.winamp.mode) Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClickLabel = "Winamp-Ansicht") { state.winamp.on = true; state.winamp.save() }
                .semantics { contentDescription = tr("Winamp-Ansicht") }, contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Bolt, soft, 22.dp) }
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(if (showQueue) white.copy(alpha = 0.25f) else Color.Transparent)
                .clickable(role = Role.Button, onClickLabel = tr("Als Nächstes")) { showQueue = !showQueue; showLyrics = false }.semantics { contentDescription = tr("Als Nächstes") },
                contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Queue, if (showQueue) white else soft, 22.dp) }
        }
    }
    // Card 5ef5e3c8: short hints the first time(s), per help level.
    var hint by remember { mutableStateOf(if (Help.hint(context, "jetztLaeuft")) tr("Nach unten wischen schließt „Jetzt läuft“.") else null) }
    LaunchedEffect(showQueue) { if (showQueue && Help.hint(context, "warteschlange")) hint = tr("Am Griff ≡ ziehen sortiert um, nach links wischen entfernt.") }
    LaunchedEffect(hint) { if (hint != null) { kotlinx.coroutines.delay(4000); hint = null } }
    hint?.let { HintPill(it, Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBars).padding(top = 24.dp)) }
    if (video && track != null) VideoScreen(state, track) { video = false }
    }
}

/** Card 88a28fb0 (Olaf 14.10.: „den bassboost sollte man irgendwie noch im player drinnen haben“): the car radio's bass knob in
 *  the bottom row. A tap turns it on – Aus → 1 → 2 → 3 → Aus – and shows the step for a moment; a long press opens Aus · 1 · 2 · 3
 *  with a tick. Lit like its neighbours while on, the step small at the knob. The same value as in the settings. */
@Composable
private fun BassButton(state: AppState, white: Color, soft: Color) =
    ToneButton(state, white, soft, state.playback.bass, Symbol.Bass, tr("Bassverstärkung"), tr("Bassverstärkung ändern"),
        { l -> if (l == 0) tr("Bassverstärkung aus") else tr("Bassverstärkung, Stufe {n}", "n" to "$l") }) { state.playback.changeBass(it) }

/** Card 109573d2: the treble cut beside the bass knob – the same behaviour, read out as „Höhen absenken, Stufe 2“. */
@Composable
private fun TrebleButton(state: AppState, white: Color, soft: Color) =
    ToneButton(state, white, soft, state.playback.treble, Symbol.Treble, tr("Höhen absenken"), tr("Höhen absenken ändern"),
        { l -> if (l == 0) tr("Höhen absenken aus") else tr("Höhen absenken, Stufe {n}", "n" to "$l") }) { state.playback.changeTreble(it) }

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ToneButton(state: AppState, white: Color, soft: Color, level: Int, symbol: Symbol, title: String, action: String,
                       said: (Int) -> String, change: (Int) -> Unit) {
    fun name(l: Int) = if (l == 0) tr("Aus") else "$l"
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(if (level > 0) white.copy(alpha = 0.25f) else Color.Transparent)
        .combinedClickable(role = Role.Button, onClickLabel = action, onLongClickLabel = tr("Stufe wählen"),
            onLongClick = { menu = true }) { val next = (level + 1) % 4; change(next); state.notice = said(next) }
        .semantics { contentDescription = said(level) }, contentAlignment = Alignment.Center) {
        SymbolIcon(symbol, if (level > 0) white else soft, 22.dp)
        if (level > 0) Label("$level", 10f, 700, white, tabular = true, modifier = Modifier.align(Alignment.BottomEnd).padding(end = 3.dp, bottom = 1.dp))
    }
    if (menu) {
        val ink = Ink
        val room = with(androidx.compose.ui.platform.LocalDensity.current) { ShadowRoom.roundToPx() }
        // The menu stands clear of the knob – it covered the top of the treble symbol (Michelle 0.4.3u: only "↓" left of it).
        val lift = with(androidx.compose.ui.platform.LocalDensity.current) { 52.dp.roundToPx() }
        androidx.compose.ui.window.Popup(alignment = Alignment.BottomCenter, offset = androidx.compose.ui.unit.IntOffset(0, -lift + room),
            onDismissRequest = { menu = false }, properties = androidx.compose.ui.window.PopupProperties(focusable = true, clippingEnabled = false)) {
            Column(Modifier.padding(ShadowRoom).width(200.dp).shadow(24.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
                .background(if (ink.dark) Color(0xFF2C2C2E) else Color(0xFFF2F2F7))) {
                Label(title, 13f, color = ink.secondary, modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 6.dp))
                for (l in 0..3) ListRow(name(l), onClick = { menu = false; change(l) }, separator = l < 3,
                    trailing = { if (l == level) SymbolIcon(Symbol.Check, ink.label, 18.dp) })
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Big(symbol: Symbol, label: String, size: Dp, onLongClick: (() -> Unit)? = null, longLabel: String? = null, onClick: () -> Unit) {
    Box(Modifier.size(size + 24.dp).clip(CircleShape).combinedClickable(role = Role.Button, onClickLabel = label, onClick = onClick,
            onLongClick = onLongClick, onLongClickLabel = longLabel)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) { SymbolIcon(symbol, Color.White, size) }
}

/** Michelle 12.11. (Apple-Music abgleich, gap 4): ⏮ / ⏭ like Music – a tap goes to the title before / after, held they scrub
 *  through the title, faster the longer they are held; letting go plays on from there. TalkBack: the same as actions. */
@Composable
private fun SkipButton(playback: Playback, forward: Boolean) {
    val scope = rememberCoroutineScope()
    val label = if (forward) tr("Weiter") else tr("Zurück")
    Box(Modifier.size(64.dp).clip(CircleShape)
        .pointerInput(forward) {
            detectTapGestures(onPress = {
                var held = false
                val job = scope.launch {
                    kotlinx.coroutines.delay(450); held = true
                    var step = 3_000L; var ticks = 0
                    while (true) {
                        val c = playback.controller ?: break
                        val to = (c.currentPosition + if (forward) step else -step).coerceIn(0L, (c.duration.takeIf { it > 0 } ?: Long.MAX_VALUE) - 500)
                        playback.seek(to)
                        kotlinx.coroutines.delay(200); ticks++
                        if (ticks % 8 == 0) step = (step * 2).coerceAtMost(24_000L)
                    }
                }
                tryAwaitRelease(); job.cancel()
                if (!held) { if (forward) playback.next() else playback.previous() }
            })
        }
        .semantics {
            contentDescription = label; role = Role.Button
            onClick(label) { if (forward) playback.next() else playback.previous(); true }
            customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction(if (forward) tr("10 Sekunden vor") else tr("10 Sekunden zurück")) {
                playback.controller?.let { c -> playback.seek((c.currentPosition + if (forward) 10_000 else -10_000).coerceAtLeast(0)) }; true })
        }, contentAlignment = Alignment.Center) { SymbolIcon(if (forward) Symbol.Forward else Symbol.Backward, Color.White, 40.dp) }
}

/** Card c16e4957 (Apple Podcasts/Books): ⟲15 / 15⟳ – a tap jumps 15 s in the episode. */
@Composable
private fun JumpButton(playback: Playback, forward: Boolean) {
    val seconds = if (forward) playback.skipForward else playback.skipBack
    val label = if (forward) tr("{n} Sekunden vor", "n" to seconds) else tr("{n} Sekunden zurück", "n" to seconds)
    Box(Modifier.size(64.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label) { playback.jump(forward) }
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        JumpIcon(!forward, seconds, Color.White, 40.dp, weight = 2f)
    }
}

/** The bottom row for spoken word: the speed („1,5×“), the sleep timer (moon, lit while on, the minutes left beside it), the queue. */
@Composable
private fun SpokenRow(playback: Playback, server: MusicServer, white: Color, soft: Color, showQueue: Boolean, onBookmark: () -> Unit, onSpeed: () -> Unit, onQueue: () -> Unit) {
    var sleepMenu by remember { mutableStateOf(false) }
    // Card 02e36a5c: the file's chapters (asked once per title) or parts every 15 minutes.
    val track = playback.current
    val chapters = rememberChapters(server, track, playback.length)
    val chapterNow = Spoken.chapterAt(chapters, playback.position)
    var chapterMenu by remember { mutableStateOf(false) }
    // Michelle 26.11.: a book ends as a book – one file: „des Buchs“, a book in many files: each file is a chapter.
    val context = androidx.compose.ui.platform.LocalContext.current
    val book = track?.id?.let { Spoken.isBook(context, it) } == true
    val fileEnd = when { !book -> tr("Am Ende der Folge"); playback.queue.count { Spoken.isBook(context, it.id) } <= 1 -> tr("Am Ende des Buchs"); else -> tr("Am Ende des Kapitels") }
    val partEnd = if (chapters.firstOrNull()?.part == true) tr("Am Ende des Teils") else tr("Am Ende des Kapitels")
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.height(40.dp).widthIn(min = 40.dp).clip(RoundedCornerShape(8.dp)).background(if (playback.speed != 1f) white.copy(alpha = 0.25f) else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = tr("Geschwindigkeit")) { onSpeed() }
            .semantics { contentDescription = tr("Geschwindigkeit: {v}", "v" to speedLabel(playback.speed)) }.padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
            Label(speedLabel(playback.speed), 15f, 600, if (playback.speed != 1f) white else soft, tabular = true)
        }
        val on = SleepTimer.on
        // The minutes left, counted down while the screen is open.
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(SleepTimer.until) { while (SleepTimer.until > 0L) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1_000) } }
        val left = if (SleepTimer.until > 0L) ((SleepTimer.until - now + 59_999L) / 60_000L).coerceAtLeast(1) else 0L
        val said = when { SleepTimer.endOfEpisode -> tr("Schlaf-Timer: {when}", "when" to fileEnd.replaceFirstChar { it.lowercase() }); SleepTimer.chapterEnd > 0L -> tr("Schlaf-Timer: {when}", "when" to partEnd.replaceFirstChar { it.lowercase() }); left > 0 -> tr("Schlaf-Timer: noch {n} Min.", "n" to left); else -> tr("Schlaf-Timer aus") }
        Row(Modifier.height(40.dp).widthIn(min = 40.dp).clip(RoundedCornerShape(8.dp)).background(if (on) white.copy(alpha = 0.25f) else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = tr("Schlaf-Timer")) { sleepMenu = true }
            .semantics(mergeDescendants = true) { contentDescription = said }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SymbolIcon(Symbol.Moon, if (on) white else soft, 22.dp)
            if (left > 0) Label(tr("{n} Min.", "n" to left), 13f, 600, white, Modifier.padding(start = 4.dp), tabular = true)
        }
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = tr("Lesezeichen setzen")) { onBookmark() }
            .semantics { contentDescription = tr("Lesezeichen setzen") }, contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Bookmark, soft, 22.dp) }
        val chapterSaid = chapters.getOrNull(chapterNow)?.let { tr("Kapitel: {name}", "name" to it.title) } ?: tr("Keine Kapitel")
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, enabled = chapters.isNotEmpty(), onClickLabel = tr("Kapitel")) { chapterMenu = true }
            .semantics { contentDescription = chapterSaid }, contentAlignment = Alignment.Center) {
            // The open book – the queue beside it is a list already (Michelle would mix them up).
            SymbolIcon(Symbol.Book, if (chapters.isNotEmpty()) soft else white.copy(alpha = 0.2f), 22.dp)
        }
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(if (showQueue) white.copy(alpha = 0.25f) else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = tr("Als Nächstes")) { onQueue() }.semantics { contentDescription = tr("Als Nächstes") },
            contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Queue, if (showQueue) white else soft, 22.dp) }
    }
    // Like Apple Books: the list with the times, the one playing marked and in view; a tap goes there.
    if (chapterMenu) MenuSheet(tr("Kapitel"), track?.title, { chapterMenu = false }) {
        val list = androidx.compose.foundation.lazy.rememberLazyListState((chapterNow - 2).coerceAtLeast(0))
        LazyColumn(Modifier.heightIn(max = 440.dp), state = list) {
            itemsIndexed(chapters) { i, c ->
                ListRow(c.title, separator = i < chapters.lastIndex, titleColor = if (i == chapterNow) Ink.tint else Ink.label,
                    onClick = { playback.seek(c.startMs); chapterMenu = false },
                    leading = { Box(Modifier.width(18.dp)) { if (i == chapterNow) SymbolIcon(Symbol.Check, Ink.tint, 16.dp, weight = 2.4f) } },
                    trailing = { Label(duration((c.startMs / 1000).toInt()), 15f, color = Ink.secondary, tabular = true) })
            }
        }
    }
    if (sleepMenu) MenuSheet(tr("Schlaf-Timer"), null, { sleepMenu = false }) {
        val tick: @Composable (Boolean) -> Unit = { chosen -> if (chosen) SymbolIcon(Symbol.Check, Ink.tint, 16.dp, weight = 2.4f) }
        ListRow(tr("Aus"), onClick = { SleepTimer.off(); sleepMenu = false }, trailing = { tick(!SleepTimer.on) })
        for (n in listOf(5, 10, 15, 30, 45, 60)) ListRow(if (n == 60) tr("In 1 Stunde") else tr("In {n} Minuten", "n" to n),
            onClick = { SleepTimer.minutes(n); sleepMenu = false })
        // Card 675bbc17 (Apple Books): with chapters also the end of the one playing.
        if (chapterNow >= 0) ListRow(partEnd, onClick = {
            SleepTimer.atChapterEnd(chapters.getOrNull(chapterNow + 1)?.startMs ?: playback.length); sleepMenu = false }, trailing = { tick(SleepTimer.chapterEnd > 0L) })
        ListRow(fileEnd, separator = false, onClick = { SleepTimer.atEnd(); sleepMenu = false }, trailing = { tick(SleepTimer.endOfEpisode) })
    }
}

/** „1×“, „1,25×“, „1,5×“, „2×“ – with the decimal sign of the language. */
fun speedLabel(v: Float): String = java.text.DecimalFormat("0.##", java.text.DecimalFormatSymbols(java.util.Locale.getDefault())).format(v) + "×"

/** Card 6a4d3294: where the "•••" menu goes – its bottom-right at the button (as before), pushed back inside the window. */
internal fun menuPlace(anchor: androidx.compose.ui.unit.IntRect, window: androidx.compose.ui.unit.IntSize, size: androidx.compose.ui.unit.IntSize, room: Int) =
    androidx.compose.ui.unit.IntOffset(
        (anchor.right - size.width + room).coerceIn(0, maxOf(0, window.width - size.width)),
        (anchor.bottom - size.height - 120 + room).coerceIn(0, maxOf(0, window.height - size.height)))

/** The "•••" menu of Now Playing, shaped like an iOS menu: rounded, rows with a symbol on the right, a thin line between. */
@Composable
private fun NowPlayingMenu(state: AppState, server: MusicServer, track: Track, onVideo: () -> Unit, onClose: () -> Unit, onShare: () -> Unit = {}, onAdd: (Boolean) -> Unit = {}, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val ink = Ink
    // Card ac276900: the popup window cuts the shadow off with straight edges – a clear margin around the menu lets it fade
    // out softly; the offset makes up for the margin, so the menu stays exactly where it was.
    val room = with(androidx.compose.ui.platform.LocalDensity.current) { ShadowRoom.roundToPx() }
    // Michelle 6a4d3294 (200 % Schrift): bottom-right at the "•••" as before, but pushed back inside the window when it is too tall
    // or too wide – it may then cover the button, never leave the screen.
    val place = androidx.compose.runtime.remember(room) {
        object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
                                           layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize) =
                menuPlace(anchorBounds, windowSize, popupContentSize, room)
        }
    }
    androidx.compose.ui.window.Popup(popupPositionProvider = place,
        onDismissRequest = onDismiss, properties = androidx.compose.ui.window.PopupProperties(focusable = true, clippingEnabled = false)) {
        // Michelle 6a4d3294 (200 % Schrift): the menu grew past the top of the screen ("Teilen …" above it) – wider with big text,
        // as iOS's menus, and never taller than the room above its place; the rest scrolls.
        val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val screen = androidx.compose.ui.platform.LocalConfiguration.current
        val width = (250.dp * scale.coerceIn(1f, 1.3f)).coerceAtMost((screen.screenWidthDp - 32).dp)
        val tallest = (screen.screenHeightDp - 48).dp.coerceAtLeast(160.dp)
        Column(Modifier.padding(ShadowRoom).width(width).heightIn(max = tallest).shadow(24.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
            .background(if (ink.dark) Color(0xFF2C2C2E) else Color(0xFFF2F2F7)).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            @Composable fun row(label: String, symbol: Symbol, last: Boolean = false, action: () -> Unit) {
                ListRow(label, onClick = { onDismiss(); action() }, separator = !last, trailing = { SymbolIcon(symbol, ink.label, 20.dp) }, titleLines = 2)
            }
            // Titles from "Aus dem Netz" have no album on the server – there the entry would lead nowhere.
            val album = track.albumId?.takeIf { track.path?.contains("/Aus dem Netz/") != true }
            row(tr("Teilen …"), Symbol.Share) { onShare() }
            if (album != null) row(tr("Zum Album"), Symbol.Albums) {
                onClose(); state.tab = Tab.Library; state.stacks[Tab.Library] = listOf(Route.Library, Route.AlbumPage(album, web = track.path?.startsWith("https://") == true))
            }
            // Card 17610c01 (Olaf 05.10.2026): load what is playing right from the player.
            val fromNet = track.path?.startsWith("https://") == true
            val account = state.account
            if (fromNet) {
                val hit = track.asHit(server)
                val onPhone = WebDownloads.fileFor(track) != null
                val laderJob = Lader.jobs[hit.key]?.first
                // From the internet: like the ↓ in a list – onto this phone at once, onto the own server in the background.
                if (!onPhone) row(tr("Laden"), Symbol.Downloaded) {
                    WebDownloads.add(context, listOf(hit))
                    account?.let { a -> scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { if (Lader.available(a, state.address)) Lader.load(a, state.address, hit, null, null, null) } } }
                }
                // Already on the phone, not yet on the server: one button sends it there (LiDio-Lader).
                else if (Variant.PRIVATE && account != null && laderJob == null) row(tr("Auf den Server übertragen"), Symbol.Server) {
                    scope.launch {
                        val err = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { if (!Lader.available(account, state.address)) throw ServerError(tr("Braucht den LiDio-Lader auf dem Pi")); Lader.load(account, state.address, hit, null, null, null) }.exceptionOrNull() }
                        state.notice = err?.message ?: tr("Wird auf den Server übertragen …")
                    }
                }
            } else if (account != null && server.kind != ServerKind.Local && server.kind != ServerKind.Web && Offline.stored(context, account.id, track)?.first?.startsWith("d:") != true)
                // From the own server: onto this phone for good (plays from there, also without the network) – also when it
                // is only kept as "heard", which may be cleared again.
                row(tr("Aufs Telefon laden"), Symbol.Downloaded) { Offline.download(context, account.id, server, listOf(track)); state.notice = tr("Wird aufs Telefon geladen …") }
            // Card b83d7561 (Olaf 13.10.2026): what is playing straight onto a Mixtape. Card 0aaed7d3 (Olaf 13.10. with photos): onto a
            // playlist, too, like every title's menu – and from the internet as well (onto the own server, LiDio-Lader).
            row(tr("Zur Playlist hinzufügen …"), Symbol.Playlists) { onAdd(false) }
            if (androidx.compose.runtime.remember(server) { state.addTarget(server) }.hasMixtapes()) row(tr("Zum Mixtape hinzufügen …"), Symbol.CassetteAdd) { onAdd(true) }
            if (track.artist.isNotBlank()) row(tr("Zum Interpreten"), Symbol.Artists) { onClose(); state.openArtist(track) }
            // iOS: AirPlay. Android: its output picker (phone speaker, Bluetooth, cast devices).
            row(tr("Ausgabegerät …"), Symbol.SpeakerHigh) { showOutputSwitcher(context) }
            if (Milk.loaded) row(tr("Milkdrop-Visualisierung"), Symbol.Sparkles, last = !Variant.PRIVATE) { onClose(); state.milk = true }
            if (Variant.PRIVATE) row(tr("Musikvideo"), Symbol.Video, last = true, action = onVideo)
        }
    }
}

/** Lyrics like Music on iOS: big bold lines, the one being sung bright, the others dim; the list follows the song and a tap on a
 *  line jumps there. Unsynchronised texts simply scroll. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun LyricsView(lines: List<LyricLine>, position: Long, modifier: Modifier, track: Track?, onSeek: (Long) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val synced = lines.any { it.ms != null }
    val current = if (synced) Lyrics.current(lines, position) else -1
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    // Michelle 12.11. (Apple-Music abgleich, gap 10): larger text („Aa“, kept), and a line held down is shared with title and artist.
    val prefs = remember { context.getSharedPreferences("liedtext", android.content.Context.MODE_PRIVATE) }
    var big by remember { mutableStateOf(prefs.getBoolean("gross", false)) }
    val grow = if (big) 1.3f else 1f
    LaunchedEffect(current) {
        if (current >= 0) list.animateScrollToItem((current - 1).coerceAtLeast(0))
    }
    Box(modifier.fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 12.dp, bottom = 160.dp)) {
            itemsIndexed(lines) { i, line ->
                val now = i == current
                val alpha by androidx.compose.animation.core.animateFloatAsState(if (!synced || now) 1f else 0.35f, label = "Zeile")
                Label(line.text.ifEmpty { "♪" }, (if (synced) 26f else 22f) * grow, 700, Color.White.copy(alpha = alpha),
                    Modifier.fillMaxWidth().combinedClickable(enabled = line.text.isNotBlank() || line.ms != null,
                        onLongClickLabel = tr("Zeile teilen"), onLongClick = { if (line.text.isNotBlank()) shareLine(context, line.text, track) }) { line.ms?.let(onSeek) }
                        .padding(vertical = 8.dp), lines = 6)
            }
        }
        Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = if (big) 0.9f else 0.16f))
            .toggleable(value = big, role = Role.Switch, onValueChange = { big = it; prefs.edit().putBoolean("gross", it).apply() })
            .semantics { contentDescription = tr("Größerer Text") }, contentAlignment = Alignment.Center) {
            Label("Aa", 15f, 700, if (big) Color(0xFF1C1C1E) else Color.White)
        }
    }
}

/** A line of the lyrics to others – „…“ with title and artist, through Android's share sheet. */
private fun shareLine(context: android.content.Context, text: String, track: Track?) {
    val body = "„$text“" + (track?.let { "\n— ${it.artist}, „${it.title}“" } ?: "")
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, body)
    context.startActivity(android.content.Intent.createChooser(send, tr("Zeile teilen")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** The queue like Music on iOS (card 81b01b4a): "Verlauf" above (scroll up), "Als Nächstes", then what Autoplay added.
 *  ≡ on the right drags a title to another place; swiping a title to the left removes it. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun QueueView(playback: Playback, server: MusicServer, modifier: Modifier) {
    val white = Color.White
    val soft = Color.White.copy(alpha = 0.55f)
    val queue = playback.queue
    val now = playback.index
    val history = queue.withIndex().take(now).toList()
    val upcoming = queue.withIndex().drop(now + 1).toList()
    val next = upcoming.filter { it.value.id !in playback.autoplayed }
    val auto = upcoming.filter { it.value.id in playback.autoplayed }
    val context = androidx.compose.ui.platform.LocalContext.current
    val heard = remember(playback.current?.id) {
        if (history.isNotEmpty()) emptyList() else History.titles(context, playback.accountId)
            .filter { it.id != playback.current?.id }.take(20).reversed()
    }
    val above = if (history.isNotEmpty()) history.size else heard.size
    val list = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = if (above == 0) 0 else above + 1)
    var dragging by remember { mutableStateOf<Int?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 60.dp.toPx() }
    @Composable fun row(i: Int, t: Track, dim: Boolean, movable: Boolean) {
        var swipe by remember(i, t.id) { mutableFloatStateOf(0f) }
        val y = if (dragging == i) dragY else 0f
        Box(Modifier.fillMaxWidth().height(60.dp).graphicsLayer { translationY = y }.zIndex(if (dragging == i) 1f else 0f)) {
            if (swipe < 0f) Box(Modifier.matchParentSize().background(Color(0xFFFF3B30)), contentAlignment = Alignment.CenterEnd) {
                Label(tr("Entfernen"), 15f, 600, white, Modifier.padding(end = 16.dp))
            }
            Row(Modifier.fillMaxSize().graphicsLayer { translationX = swipe }.background(if (swipe < 0f) Color(0xFF1C1C1E) else Color.Transparent)
                .pointerInput(i, t.id) {
                    detectHorizontalDragGestures(onDragEnd = { if (swipe < -size.width * 0.35f) playback.remove(i); swipe = 0f },
                        onDragCancel = { swipe = 0f }) { _, dx -> swipe = (swipe + dx).coerceIn(-size.width.toFloat(), 0f) }
                }
                .clickable { playback.jump(i) }.semantics {
                    contentDescription = tr("{title} von {artist}", "title" to t.title, "artist" to t.artist)
                    // Michelle 11.11. (3391e845): „Entfernen“ was only a swipe – for TalkBack it is an action of the row too.
                    customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction(tr("Entfernen")) { playback.remove(i); true })
                },
                verticalAlignment = Alignment.CenterVertically) {
                Cover(server.cover(t, 120), Modifier.size(44.dp).graphicsLayer { alpha = if (dim) 0.5f else 1f }, 5.dp)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Label(t.title, 15f, 500, if (dim) soft else white); Label(t.artist, 13f, color = soft)
                }
                if (movable) Box(Modifier.size(44.dp).pointerInput(i) {
                        detectDragGestures(onDragStart = { dragging = i; dragY = 0f },
                            onDragEnd = {
                                val to = (i + Math.round(dragY / rowPx)).coerceIn(now + 1, queue.lastIndex)
                                dragging = null; dragY = 0f
                                if (to != i) playback.move(i, to)
                            }, onDragCancel = { dragging = null; dragY = 0f }) { _, d -> dragY += d.y }
                    }.semantics { contentDescription = tr("Verschieben") }, contentAlignment = Alignment.Center) {
                    SymbolIcon(Symbol.Grip, soft, 20.dp)
                }
            }
        }
    }
    LazyColumn(modifier.fillMaxWidth(), state = list) {
        if (history.isNotEmpty()) {
            // Michelle 11.11.: the heading went out of sight while its rows were still there – it sticks on top like in Music.
            stickyHeader(key = "verlauf") { VerlaufHeading(white) }
            items(history, key = { "h${it.index}-${it.value.id}" }) { (i, t) -> row(i, t, dim = true, movable = false) }
        } else if (heard.isNotEmpty()) {
            // Michelle 11.11. (3391e845): at the start of a list there was no history – like Apple Music, what was heard last (a tap
            // plays it). Scrolled up to see it; the list opens at „Als Nächstes“.
            // Michelle 11.11.: the heading went out of sight while its rows were still there – it sticks on top like in Music.
            stickyHeader(key = "verlauf") { VerlaufHeading(white) }
            items(heard, key = { "z-${it.id}" }) { t ->
                Row(Modifier.fillMaxWidth().height(60.dp).clickable { playback.play(server, listOf(t)) }
                    .semantics { contentDescription = tr("{title} von {artist}", "title" to t.title, "artist" to t.artist) },
                    verticalAlignment = Alignment.CenterVertically) {
                    Cover(server.cover(t, 120), Modifier.size(44.dp).graphicsLayer { alpha = 0.5f }, 5.dp)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) { Label(t.title, 15f, 500, soft); Label(t.artist, 13f, color = soft) }
                }
            }
        }
        // Michelle 11.11. (3391e845, Apple Music iOS 26/27): beside „Als Nächstes“ the three capsules Zufall · Wiederholen · Autoplay.
        item { Column {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(tr("Als Nächstes"), 17f, 700, white, Modifier.weight(1f))
                QueueCapsule(Symbol.Shuffle, tr("Zufall"), playback.shuffle) { playback.toggleShuffle() }
                QueueCapsule(if (playback.repeat == Player.REPEAT_MODE_ONE) Symbol.RepeatOne else Symbol.Repeat, tr("Wiederholen"),
                    playback.repeat != Player.REPEAT_MODE_OFF) { playback.cycleRepeat() }
                QueueCapsule(Symbol.Infinity, tr("Autoplay"), playback.autoplay) { playback.toggleAutoplay() }
            }
            // Michelle 12.11.: „Löschen“ up here, like Music – at the end of a long queue nobody would reach it.
            if (next.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(summary(next.size, next.sumOf { it.value.duration }), 13f, color = soft, modifier = Modifier.weight(1f))
                Label(tr("Löschen"), 15f, 600, white, Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.16f))
                    .clickable(role = Role.Button, onClickLabel = tr("Warteschlange leeren")) { playback.clearUpcoming() }.padding(horizontal = 12.dp, vertical = 5.dp))
            }
        } }
        if (next.isEmpty()) item { Label(if (playback.autoplay) tr("Danach geht es mit Ähnlichem weiter.") else tr("Nichts mehr in der Warteschlange."), 13f, color = soft, modifier = Modifier.padding(bottom = 8.dp)) }
        items(next, key = { "n${it.index}-${it.value.id}" }) { (i, t) -> row(i, t, dim = false, movable = true) }
        if (auto.isNotEmpty()) {
            item {
                Column(Modifier.padding(top = 12.dp, bottom = 6.dp)) {
                    Label(tr("Autoplay"), 17f, 700, white)
                    Label(tr("Ähnliche Titel – läuft weiter, wenn die Warteschlange zu Ende ist"), 13f, color = soft, lines = 2)
                }
            }
            items(auto, key = { "a${it.index}-${it.value.id}" }) { (i, t) -> row(i, t, dim = false, movable = true) }
        }
    }
}

/** „Verlauf“ above the played titles – a heading for TalkBack, sticking on top while its rows show. */
@Composable
private fun VerlaufHeading(white: Color) {
    Label(tr("Verlauf"), 17f, 700, white, Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.35f)).padding(top = 4.dp, bottom = 6.dp)
        .semantics { heading() })
}

/** A capsule beside „Als Nächstes“: on = white with the symbol dark, off = a light glass with the symbol white (Apple Music). */
@Composable
private fun QueueCapsule(symbol: Symbol, label: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.padding(start = 8.dp).size(48.dp, 32.dp).clip(RoundedCornerShape(16.dp))
        .background(if (on) Color.White else Color.White.copy(alpha = 0.16f))
        // Michelle 11.11. (3391e845): TalkBack/uiautomator saw no state – toggleable makes it checkable/checked like a switch.
        .toggleable(value = on, role = Role.Switch, onValueChange = { onClick() })
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        SymbolIcon(symbol, if (on) Color(0xFF1C1C1E) else Color.White, 18.dp, weight = 2.2f)
    }
}

/** Android's output picker (Android 14+: MediaRouter2; before: System UI's media output dialog). */
fun showOutputSwitcher(context: android.content.Context) {
    if (android.os.Build.VERSION.SDK_INT >= 34 && runCatching { android.media.MediaRouter2.getInstance(context).showSystemOutputSwitcher() }.getOrDefault(false)) return
    runCatching {
        context.sendBroadcast(android.content.Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").setPackage("com.android.systemui")
            .putExtra("package_name", context.packageName))
    }
}


/** The level under the volume slider (card 437eb092, switchable): `level` 0…1, negative while it overdrives – then red. */
@Composable
fun LevelMeter(level: Float, dim: Color, track: Color, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label(tr("Pegel"), 12f, color = dim, modifier = Modifier.padding(end = 8.dp))
        androidx.compose.foundation.Canvas(Modifier.weight(1f).height(4.dp).semantics { contentDescription = tr("Pegel") }) {
            val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
            drawRoundRect(track.copy(alpha = 0.22f), cornerRadius = r)
            drawRoundRect(if (level < 0f) ClipRed else dim, size = androidx.compose.ui.geometry.Size(size.width * kotlin.math.abs(level), size.height), cornerRadius = r)
        }
    }
}


/** Card 37c2cccc (R2): the record button of a station in Now Playing (a long press plans a recording). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun RecordButton(station: Station, white: Color, song: String?, plan: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val namesSongs = song != null
    // Card 0ffe48fb: the song playing now onto the wish list – it is caught whole the next time a listened station plays it.
    val wish = song?.let { Wishes.parse(it) }?.takeIf { it.title.isNotEmpty() }
    val rec = RadioRecorder.running[station.id]
    // Card ab24312a: how to record – the whole show or one file per song (only when the station names its songs).
    var choosing by remember { mutableStateOf(false) }
    if (choosing) MenuSheet(tr("Aufnehmen"), station.name, { choosing = false }) {
        MenuRow(tr("Ganze Sendung aufnehmen"), Symbol.Cassette) { choosing = false; RadioRecorder.start(context, station) }
        if (namesSongs) MenuRow(tr("Titel einzeln mitschneiden"), Symbol.Note) { choosing = false; RadioRecorder.start(context, station, split = true) }
        else Label(tr("Dieser Sender meldet keine Titel – nur ganze Aufnahme möglich."), 13f, color = Ink.secondary, lines = 3,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        if (wish != null) MenuRow(tr("„{song}“ auf die Wunschliste", "song" to wish.label()), Symbol.Star) {
            choosing = false; Wishes.add(context, wish)
        }
        MenuRow(tr("Aufnahme planen …"), Symbol.Pin, last = true) { choosing = false; plan() }
    }
    var seconds by remember(rec) { mutableStateOf(rec?.seconds() ?: 0) }
    if (rec != null) androidx.compose.runtime.LaunchedEffect(rec) { while (true) { seconds = rec.seconds(); kotlinx.coroutines.delay(500) } }
    val red = Color(0xFFFF3B30)
    Row(Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(if (rec != null) red else white.copy(alpha = 0.15f))
        .combinedClickable(role = Role.Button, onLongClick = plan, onLongClickLabel = tr("Aufnahme planen …")) {
            if (rec != null) RadioRecorder.stop(station.id) else choosing = true }
        .semantics { contentDescription = if (rec != null) tr("Aufnahme beenden") else tr("Aufnehmen") }
        .padding(horizontal = if (rec != null) 12.dp else 0.dp).let { if (rec == null) it.size(32.dp) else it },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (rec == null) Box(Modifier.size(12.dp).clip(CircleShape).background(red))
        else {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(Color.White))
            Spacer(Modifier.width(8.dp))
            Label("%d:%02d".format(seconds / 60, seconds % 60), 15f, 600, Color.White)
        }
    }
}
