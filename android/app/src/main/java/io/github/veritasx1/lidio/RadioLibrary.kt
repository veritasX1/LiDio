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

/** Olaf 11.12. (af556d77): the recordings on their own page under „Stöbern“ – running ones first (a ■ ends one), then the
 *  recordings on the phone: a tap plays, a long press plays or deletes. */
@Composable
fun RadioRecordingsScreen(state: AppState) {
    val recRevision = RadioRecorder.revision.intValue
    val context = LocalContext.current
    val recorded = remember(recRevision) { RadioRecorder.recordings(context) }
    val running = RadioRecorder.running.values.toList()
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle(tr("Aufnahmen"), topInset = false)
            items(running, key = { "r" + it.key }) { r ->
                val what = listOfNotNull(if (r.genre != null) tr("Genre {g}", "g" to r.genre) else if (r.want != null) tr("Wunschliste") else if (r.split) tr("Titel einzeln") else null,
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
                    MenuRow(tr("Löschen"), Symbol.Trash, last = true, color = Red) { asking = false; RadioRecorder.delete(context, f) }
                }
                ListRow(f.station, listOfNotNull(f.file.nameWithoutExtension.substringBefore(" - "), "%.0f MB".format(f.file.length() / 1e6),
                    f.titles.size.takeIf { it > 0 }?.let { tr("{n} Titel", "n" to it) }).joinToString(" · "),
                    onClick = { state.playback.playRecordings(recorded, recorded.indexOf(f)) }, onLongClick = { asking = true },
                    leading = { Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Radio, Ink.tint, 24.dp) } }, height = 60.dp)
            }
            if (recorded.isEmpty() && running.isEmpty()) item {
                Label(tr("Noch keine Aufnahmen. ● in „Jetzt läuft“ oder langes Drücken auf einen Sender nimmt auf."), 15f, color = Ink.secondary,
                    lines = 3, modifier = Modifier.padding(16.dp))
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** Olaf 11.12.: the collection „Radio-Mitschnitte“ on its own page, newest first; a long press plays or deletes. */
@Composable
fun RadioSnippetsScreen(state: AppState) {
    val recRevision = RadioRecorder.revision.intValue
    val context = LocalContext.current
    val snippets = remember(recRevision) { RadioRecorder.snippets(context) }
    val shown = remember(snippets) { snippets.map { f -> RecordedFile(f, RadioRecorder.splitSong(f.nameWithoutExtension).first.ifEmpty { f.folders.lastOrNull() ?: "" }, emptyList()) } }
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle(tr("Radio-Mitschnitte"), topInset = false)
            // Card b11efaae: grouped by genre with a count – songs beside the genres (single captures, wishes) first.
            val groups = shown.groupBy { RadioRecorder.genreOf(it.file) ?: "" }.toSortedMap()
            groups.forEach { (g, list) ->
            if (groups.size > 1 || g.isNotEmpty()) item(key = "g$g") { SectionHeader(g.ifEmpty { tr("Ohne Genre") }, "${list.size}") {} }
            items(list, key = { "m" + it.file.path }) { f ->
                val (artist, title) = RadioRecorder.splitSong(f.file.nameWithoutExtension)
                var asking by remember { mutableStateOf(false) }
                if (asking) MenuSheet(title, artist.ifEmpty { null }, { asking = false }) {
                    MenuRow(tr("Abspielen"), Symbol.Play) { asking = false; state.playback.playRecordings(shown, shown.indexOf(f)) }
                    MenuRow(tr("Löschen"), Symbol.Trash, last = true, color = Red) { asking = false; RadioRecorder.delete(context, f) }
                }
                ListRow(title, artist.ifEmpty { null }, onClick = { state.playback.playRecordings(shown, shown.indexOf(f)) }, onLongClick = { asking = true }, height = 56.dp,
                    leading = { Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Note, Ink.tint, 22.dp) } })
            }
            }
            if (shown.isEmpty()) item {
                Label(tr("Noch keine Mitschnitte."), 15f, color = Ink.secondary, modifier = Modifier.padding(16.dp))
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** Olaf 11.12.: the plans on their own page – a tap changes one, a swipe deletes it, a long press pauses it. */
@Composable
fun RadioPlanListScreen(state: AppState) {
    val plans = rememberPlans(state)
    var planning by remember { mutableStateOf<Pair<Station, RadioPlan?>?>(null) }
    planning?.let { (s, p) -> PlanSheet(state, s, p) { planning = null } }
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle(tr("Geplante Aufnahmen"), topInset = false)
            items(plans, key = { "p" + it.id + it.onServer }) { p -> PlanRow(state, p) { planning = p.station to p } }
            if (plans.isEmpty()) item {
                Label(tr("Keine geplanten Aufnahmen. Langes Drücken auf einen Sender → „Aufnahme planen …“."), 15f, color = Ink.secondary,
                    lines = 3, modifier = Modifier.padding(16.dp))
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
