package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** How many of these titles are downloaded, and how many are on their way (checked every second while visible). */
@Composable
fun rememberDownloadState(account: String, tracks: List<Track>): Pair<Int, Int> {
    val context = LocalContext.current
    var done by remember(tracks) { mutableIntStateOf(0) }
    var running by remember(tracks) { mutableIntStateOf(0) }
    LaunchedEffect(tracks, account) {
        while (true) {
            val keys = tracks.map { Offline.downloadKey(account, it) }.toSet()
            done = keys.count { Index.entry(context, it) != null }
            running = runCatching { Offline.manager(context).currentDownloads.count { it.request.id in keys } }.getOrDefault(0)
            delay(1000)
        }
    }
    return done to running
}

/** Apple Music's download button for an album or playlist: arrow → progress → check (tap again to remove). */
@Composable
fun DownloadButton(state: AppState, server: MusicServer, tracks: List<Track>, name: String? = null) {
    val ink = Ink
    val context = LocalContext.current
    val account = state.account?.id ?: return
    val (done, running) = rememberDownloadState(account, tracks)
    var asking by remember { mutableStateOf(false) }
    // A title may stand twice in a playlist – it is one download (2Pac Top 30: 26 rows, 25 titles), so count distinct titles.
    val total = remember(tracks) { tracks.distinctBy { it.id }.size }
    val complete = total > 0 && done >= total
    // Card 492deb31 (Michelle: ↓ on a server playlist off WLAN – no sheet, „0/4“, dashed rings, not a word of WLAN): like the
    // internet's lists, a sheet says it waits for WLAN and offers mobile data now ("Nur über WLAN laden" is on from the start).
    val settings = remember { Settings(context) }
    val waits = !complete && settings.wifiOnly && !settings.unmetered()
    var offering by remember { mutableStateOf(false) }
    var mobile by remember { mutableStateOf(false) }
    val label = when {
        // Olaf 12.11.: „ein haken ist eine "entfernen" funktion. sowas darf nicht sein.“ – the tick only says it; removing is in
        // the long-press menu („Download entfernen“, with a question).
        complete -> tr("Alle geladen")
        waits && running > 0 -> tr("Wartet auf WLAN, {done} von {total}", "done" to done, "total" to total)
        running > 0 -> tr("Wird geladen, {done} von {total}", "done" to done, "total" to total)
        else -> tr("Laden")
    }
    if (offering) MenuSheet(tr("Laden"), name, { offering = false }) {
        ListRow(tr("Auch über Mobilfunk laden"), tr("Sonst wartet es auf WLAN"), height = 60.dp,
            trailing = { IosSwitch(mobile, tr("Auch über Mobilfunk laden")) { mobile = it } })
        MenuRow(tr("Alle {size} laden", "size" to total), Symbol.Downloaded, last = running == 0 && done == 0) {
            offering = false
            if (mobile) Offline.allowMobile(context) else state.notice = tr("Wartet auf WLAN – lädt von selbst, sobald WLAN da ist")
            Offline.download(context, account, server, tracks)
        }
        if (running > 0) MenuRow(tr("Laden stoppen"), Symbol.Close, last = true, color = Color(0xFFFF3B30)) { offering = false; asking = true }
    }
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label) {
        // Like the App Store: tapping while it loads stops it (and removes what was loaded of this list) – off WLAN the sheet first.
        if (waits) offering = true
        // Card c69d9935 (Michelle: Sublime showed „1/3“ for good, though nothing loaded – Olaf took it for a running download):
        // like Apple Music, partly loaded with nothing running is ↓ again, and a tap loads the rest; the count only while it loads.
        else if (complete) Unit
        else if (running > 0) asking = true
        else Offline.download(context, account, server, tracks.filter { Offline.stored(context, account, it) == null })
    }.semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        when {
            complete -> SymbolIcon(Symbol.Check, ink.tint, 20.dp, weight = 2.6f)
            running > 0 -> Label("$done/$total", 12f, 600, ink.tint, tabular = true)
            // Card 5f02495f: ↓ is red everywhere – except in the glass capsule at the top, where it takes the writing's colour like the
            // ★ and „Teilen“ beside it (Michelle 12.11.: on a red cover it vanished).
            else -> SymbolIcon(Symbol.Downloaded, if (LocalOnGlassCapsule.current) ink.label else LiRed, 24.dp)
        }
    }
    if (asking) Ask(if (complete) tr("Geladene Titel entfernen?") else tr("Laden abbrechen?"),
        if (complete) tr("Sie bleiben auf dem Server und lassen sich jederzeit wieder laden.") else tr("Was schon geladen ist, wird wieder entfernt. Auf dem Server bleibt alles."),
        if (complete) tr("Entfernen") else tr("Laden stoppen"),
        onYes = { asking = false; Offline.remove(context, tracks.map { Offline.downloadKey(account, it) }) }, onNo = { asking = false })
}

/** "Geladen" in the Mediathek: what is on the phone – works without network. */
@Composable
fun DownloadedScreen(state: AppState, server: MusicServer) {
    val ink = Ink
    val context = LocalContext.current
    val account = state.account?.id ?: return
    var kind by remember { mutableIntStateOf(0) }
    var version by remember { mutableIntStateOf(0) }
    val titles = remember(account, kind, version) {
        if (kind == 1) History.titles(context, account)
        else Offline.titles(context, account).filter { it.second == Index.DOWNLOADED }.map { it.first }.filterNot { Spoken.isSpoken(context, it.id) }   // b9812a3d: episodes are in their own tabs
    }
    LaunchedEffect(Unit) { while (true) { delay(2000); version++ } }
    // "Geladen": albums in the order they came in, their titles by number (disc, then track); a heading only for albums with
    // more than one title – a single title under its own album heading looked like the same song twice (card 29c6affc).
    // "Zuletzt gehört": simply the titles, last heard first, like iOS. Single titles go via the long-press menu.
    val albums = if (kind == 1) titles.map { listOf(it) }
        else titles.groupBy { it.albumId ?: it.album }.values.map { list -> list.sortedWith(compareBy({ it.disc ?: 1 }, { it.number ?: 0 })) }
    val ordered = albums.flatten()
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle(tr("Geladen"), topInset = false)
            item {
                Segmented(listOf(tr("Geladen"), tr("Zuletzt gehört")), kind, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { kind = it }
            }
            if (titles.isEmpty()) item {
                if (kind == 0) EmptyState(Symbol.Downloaded, tr("Noch nichts geladen"), tr("Tippe auf einem Album oder einer Playlist auf den Pfeil."))
                else EmptyState(Symbol.Phone, tr("Noch nichts gehört"), tr("Hier steht, was du zuletzt gehört hast – das Neueste oben."))
            } else item {
                PlayButtons(state, server, ordered)
                // "Zuletzt gehört" is the history now – not everything in it is on the phone, so no removing hint there.
                if (kind == 0) Label(tr("Halte einen Titel gedrückt, um ihn vom Gerät zu entfernen."), 13f, color = ink.secondary, lines = 2,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            albums.forEach { list ->
                if (list.size > 1) item(key = "h" + list.first().id) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Cover(server.cover(list.first(), 160), Modifier.size(44.dp), 6.dp)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Label(list.first().album.ifEmpty { tr("Einzelne Titel") }, 17f, 600)
                            Label(list.first().albumArtist ?: list.first().artist, 13f, color = ink.secondary)
                        }
                        Label(tr("Entfernen"), 15f, 400, Red, Modifier.clickable(role = Role.Button) {
                            Offline.remove(context, list.mapNotNull { t -> Offline.stored(context, account, t)?.first })
                            version++
                        })
                    }
                }
                items(list, key = { "t" + it.id }) { track ->
                    TrackRow(state, server, track, subtitle = if (list.size > 1) track.artist else listOf(track.artist, track.album).filter { it.isNotEmpty() }.joinToString(" · ")) {
                        state.playback.play(server, ordered, ordered.indexOf(track)) }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** The offline part of the settings (Server page). */
@Composable
fun OfflineSettings(state: AppState) {
    val ink = Ink
    val context = LocalContext.current
    val settings = state.playback.settings
    var keep by remember { mutableStateOf(settings.keepPlayed) }
    var wifi by remember { mutableStateOf(settings.wifiOnly) }
    var limit by remember { mutableIntStateOf(settings.keepLimitMb) }
    var usage by remember { mutableStateOf(0L to 0L) }
    LaunchedEffect(Unit) { while (true) { usage = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Offline.usage(context) }; delay(2000) } }
    // Card 208e755b: Autoplay ∞ left the player (one order button there) – a setting one makes once.
    var autoplay by remember { mutableStateOf(state.playback.autoplay) }
    Label(tr("WIEDERGABE"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, bottom = 6.dp))
    Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
        var history by remember { mutableStateOf(settings.useHistory) }
        ListRow(tr("Hörverlauf verwenden"), tr("„Zuletzt gehört“ und was dein Server als gespielt zählt"), height = 60.dp,
            trailing = { IosSwitch(history, tr("Hörverlauf verwenden")) { history = it; settings.useHistory = it } })
        // Card cfbba4ad, point 14 (Apple Music „Lautstärke anpassen“): LiDio measures each title as it plays and remembers it.
        ListRow(tr("Lautstärke anpassen"), tr("Alle Titel gleich laut – LiDio misst jeden Titel beim ersten Hören"), height = 60.dp,
            trailing = { IosSwitch(state.playback.soundCheck, tr("Lautstärke anpassen")) { state.playback.changeSoundCheck(it) } })
        // Card cfbba4ad, point 8 (Apple Music „Überblenden“): a switch, and under it how long (1–12 s).
        ListRow(tr("Überblenden"), tr("Das Ende eines Titels geht in den Anfang des nächsten über"), height = 60.dp,
            trailing = { IosSwitch(state.playback.crossfade, tr("Überblenden")) { state.playback.changeCrossfade(it) } })
        if (state.playback.crossfade) Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(tr("1 s"), 13f, color = ink.secondary)
            IosSlider((state.playback.crossfadeSeconds - 1) / 11f, { state.playback.changeCrossfadeSeconds(1 + kotlin.math.round(it * 11).toInt()) },
                tr("Dauer der Überblendung"), Modifier.weight(1f).padding(horizontal = 10.dp))
            Label(tr("12 s"), 13f, color = ink.secondary)
            Label("${state.playback.crossfadeSeconds} s", 15f, modifier = Modifier.padding(start = 10.dp).widthIn(min = 34.dp))
        }
        // Card 444f277b (Apple: Einstellungen → Bücher „Vorspulen/Zurückspulen“): how far ⟲ / ⟳ jump in audio books and podcasts.
        for (forward in listOf(false, true)) {
            Label(if (forward) tr("Vorspringen") else tr("Zurückspringen"), 17f, modifier = Modifier.padding(start = 16.dp, top = 10.dp))
            Label(tr("Bei Hörbüchern und Podcasts"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 16.dp))
            Segmented(Settings.SKIPS.map { tr("{n} s", "n" to it) },
                Settings.SKIPS.indexOf(if (forward) state.playback.skipForward else state.playback.skipBack).coerceAtLeast(0),
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { i ->
                if (forward) state.playback.changeSkip(forward = Settings.SKIPS[i]) else state.playback.changeSkip(back = Settings.SKIPS[i]) }
            Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp).background(ink.separator))
        }
        ListRow(tr("Autoplay"), tr("Am Ende der Warteschlange geht es mit ähnlicher Musik weiter"), height = 60.dp,
            trailing = { IosSwitch(autoplay, tr("Autoplay")) { autoplay = it; if (it != state.playback.autoplay) state.playback.toggleAutoplay() } })
        // Card 437eb092 (Olaf 14.10.): the volume past 100 % – off from the start, a word of caution before it goes on.
        var askBoost by remember { mutableStateOf(false) }
        ListRow(tr("Lautstärke-Boost"), tr("Lautstärke bis 300 %"), height = 60.dp,
            trailing = { IosSwitch(state.playback.boost, tr("Lautstärke-Boost")) { if (it) askBoost = true else state.playback.changeBoost(false) } })
        if (askBoost) Ask(tr("Lautstärke-Boost einschalten?"), tr("Über 100 % verstärkt LiDio selbst. Laute Stellen können dann verzerren (übersteuern) – ab wo, zeigt der Regler: Ab der Marke bei 100 % wird er rot. Schone deine Ohren und deine Lautsprecher."),
            tr("Einschalten"), onYes = { askBoost = false; state.playback.changeBoost(true) }, onNo = { askBoost = false })
        ListRow(tr("Pegelanzeige"), tr("Balken unter dem Lautstärkeregler"), height = 60.dp,
            trailing = { IosSwitch(state.playback.meter, tr("Pegelanzeige")) { state.playback.meter = it; settings.meter = it } })
        // Card 437eb092 (Olaf 14.10.): past 200 % the bass goes down by itself, so the boost has room – switchable, off from the start.
        ListRow(tr("Bass bei hohem Boost anpassen"), tr("Ab 200 % weniger Bass, dafür lauter"), height = 60.dp,
            trailing = { IosSwitch(state.playback.bassTame, tr("Bass bei hohem Boost anpassen")) { state.playback.changeBassTame(it) } })
        // Card 483109af (iOS 18 Music Haptics): the beats as vibration – for people who hear little, or to feel it.
        if (MusicHaptics.available(context)) {
            var haptics by remember { mutableStateOf(settings.musicHaptics) }
            ListRow(tr("Musik-Haptik"), tr("Das Handy vibriert im Takt der Musik"), height = 60.dp,
                trailing = { IosSwitch(haptics, tr("Musik-Haptik")) { haptics = it; settings.musicHaptics = it; if (it) MusicHaptics.follow(context) { state.playback.playing } } })
        }
        // Card 88a28fb0: bass like the old Sony car radios' knob (Off · 1 · 2 · 3) – in iOS a segmented control.
        Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 10.dp)) {
            Label(tr("Bassverstärkung"), 17f, modifier = Modifier.padding(bottom = 6.dp))
            Segmented(listOf(tr("Aus"), "1", "2", "3"), state.playback.bass) { state.playback.changeBass(it) }
            Label(tr("Mehr Tiefen – ohne Boost wird es dafür etwas leiser, damit nichts verzerrt"), 13f, color = ink.secondary, lines = 3,
                modifier = Modifier.padding(top = 6.dp))
        }
        // Card 109573d2: the treble cut under the bass, the same control.
        Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 10.dp)) {
            Label(tr("Höhen absenken"), 17f, modifier = Modifier.padding(bottom = 6.dp))
            Segmented(listOf(tr("Aus"), "1", "2", "3"), state.playback.treble) { state.playback.changeTreble(it) }
            Label(tr("Weniger Schärfe in den Höhen – für helle Aufnahmen oder Kopfhörer"), 13f, color = ink.secondary, lines = 3,
                modifier = Modifier.padding(top = 6.dp))
        }
    }
    Spacer(Modifier.height(24.dp))
    Label(tr("OFFLINE"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, bottom = 6.dp))
    Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
        ListRow(tr("Gehörtes behalten"), tr("Was du hörst, wird im Hintergrund ganz geladen"), height = 60.dp,
            trailing = { IosSwitch(keep, tr("Gehörtes behalten")) { keep = it; settings.keepPlayed = it } })
        if (keep) Column(Modifier.padding(start = 16.dp, end = 12.dp, bottom = 10.dp)) {
            Label(tr("Höchstens"), 15f, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))
            Segmented(Settings.LIMITS.map(Settings::size), Settings.LIMITS.indexOf(limit).coerceAtLeast(0)) { limit = Settings.LIMITS[it]; settings.keepLimitMb = limit }
        }
        val account = state.account?.id ?: ""
        var days by remember(account) { mutableIntStateOf(Keep.days(context, account)) }
        Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 10.dp)) {
            Label(tr("Auf dem Handy behalten"), 17f, modifier = Modifier.padding(bottom = 6.dp))
            Segmented(Keep.DAYS.map(Keep::label), Keep.DAYS.indexOf(days).coerceAtLeast(0)) { days = Keep.DAYS[it]; Keep.setDays(context, account, days) }
            Label(if (days == 0) tr("Geladenes und Gehörtes bleibt auf dem Handy.")
                else tr("Was du so lange nicht gehört hast, liegt danach nur noch auf dem Server. Lieblingstitel bleiben, solange sie Lieblingstitel sind."),
                13f, color = ink.secondary, lines = 3, modifier = Modifier.padding(top = 6.dp))
        }
        ListRow(tr("Nur über WLAN laden"), height = 48.dp, trailing = { IosSwitch(wifi, tr("Nur über WLAN laden")) {
            wifi = it; Offline.allowMobile(context, !it) } })
        ListRow(tr("Belegt"), tr("Geladen {mb} · Gehört {mb2}", "mb" to (mb(usage.first)), "mb2" to (mb(usage.second))), height = 60.dp, separator = true)
        // Michelle 12.11. (card f8eaec41): „Zuletzt gehört“ is the history now – the copies and the list are two things, each
        // with its own words; the history goes only after a question, like „Verlauf löschen“ in Apple Music.
        // Michelle 12.11. (HIG): deleting asks first.
        var askClear by remember { mutableStateOf(false) }
        ListRow(tr("Gehörte Kopien löschen"), onClick = { askClear = true }, titleColor = Color(0xFFFF3B30), separator = true)
        if (askClear) Ask(tr("Gehörte Kopien löschen?"), tr("Was du gehört hast, liegt dann nur noch auf dem Server. Geladene Titel bleiben."),
            tr("Löschen"), onYes = { askClear = false; Offline.clearHeard(context) }, onNo = { askClear = false })
        var askHistory by remember { mutableStateOf(false) }
        ListRow(tr("Verlauf löschen"), onClick = { askHistory = true }, titleColor = Color(0xFFFF3B30), separator = false)
        if (askHistory) Ask(tr("Verlauf löschen?"), tr("„Zuletzt gehört“ wird leer. Geladene Titel und gehörte Kopien bleiben auf dem Handy."),
            tr("Verlauf löschen"), onYes = { askHistory = false; History.clear(context, account) }, onNo = { askHistory = false })
    }
    Label(tr("Eine neue Höchstgrenze gilt ab dem nächsten Start von LiDio. Aufgeräumt wird einmal am Tag beim Start."), 13f, color = ink.secondary,
        lines = 3, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 6.dp, bottom = 20.dp))
    // Olaf 11.12.: listening (wish list) and genre captures also over mobile data – off from the start.
    var radioMobile by remember { mutableStateOf(Wishes.mobileAllowed(context)) }
    Label(tr("RADIO"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, bottom = 6.dp))
    Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
        StoragePlaceRow()   // card de5c53aa
        ListRow(tr("Mitschnitte auch über Mobilfunk"), height = 48.dp, separator = false,
            trailing = { IosSwitch(radioMobile, tr("Mitschnitte auch über Mobilfunk")) { radioMobile = it; Wishes.allowMobile(context, it) } })
    }
    Label(tr("Aufnahmen, Mitschnitte und Wunschliste liegen in den Ordnern Aufnahmen, Mitschnitte und Wunschliste – auch für andere Apps sichtbar. Mobilfunk gilt für Abhören (Wunschliste) und Genre-Mitschnitt, etwa 1 MB pro Minute je Sender; einzelne und geplante Aufnahmen laufen immer über jedes Netz."),
        13f, color = ink.secondary, lines = 6, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 6.dp, bottom = 20.dp))
}

/** Michelle 11.11. (card 0020b3ff): the decimal mark of the app's language – „1,7 GB“ in German, „1.7 GB“ in English. */
fun mb(bytes: Long) = if (bytes >= 1024L * 1024 * 1024)
    String.format(java.util.Locale.forLanguageTag(io.github.veritasx1.lidio.i18n.I18n.language()), "%.1f GB", bytes / 1073741824.0) else "${bytes / 1048576} MB"

/** An iOS alert with two choices. */
@Composable
fun Ask(title: String, body: String, yes: String, onYes: () -> Unit, onNo: () -> Unit, no: String? = tr("Abbrechen"), destructive: Boolean = true) {
    val ink = Ink
    androidx.compose.ui.window.Dialog(onDismissRequest = onNo) {
        Column(Modifier.clip(RoundedCornerShape(14.dp)).background(ink.elevated), horizontalAlignment = Alignment.CenterHorizontally) {
            Label(title, 17f, 600, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp), lines = 2)
            Label(body, 13f, modifier = Modifier.padding(16.dp), lines = 6, align = androidx.compose.ui.text.style.TextAlign.Center)
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(ink.separator))
            Row(Modifier.fillMaxWidth()) {
                if (no != null) Label(no, 17f, 400, ink.tint, Modifier.weight(1f).clickable(role = Role.Button, onClick = onNo).padding(vertical = 12.dp),
                    align = androidx.compose.ui.text.style.TextAlign.Center)
                Label(yes, 17f, 600, if (destructive) Color(0xFFFF3B30) else ink.tint, Modifier.weight(1f).clickable(role = Role.Button, onClick = onYes).padding(vertical = 12.dp),
                    align = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}
