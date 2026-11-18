package io.github.veritasx1.lidio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.veritasx1.lidio.i18n.tr
import io.github.veritasx1.lidio.i18n.trn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Rot = Color(0xFFFF3B30)

/**
 * Card dd6a3d1c (Olaf 18.11.2026): the cassette view of a playlist on the phone – side A and B with time, bar and the time
 * left, the side's end as a line, what reaches over it in red („passt nicht mehr (1:12 zu lang)“), each title to the other side
 * with ⇄, and „Seiten optimal füllen“ with a preview. Burning stays on Ubuntu (that's where the burner is).
 */
fun LazyListScope.kassettenRows(state: AppState, server: MusicServer, playlist: Playlist, tracks: List<Track>, k: Kassette,
                                fuellen: () -> Unit, einstellen: () -> Unit, verschieben: (Int, String) -> Unit) {
    val pause = Kassette.PAUSE_S
    item {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(tr("{band} · je Seite {seite} · Reserve {reserve} · Pause {pause} s", "band" to k.name, "seite" to KassettenPlan.mmss(k.seiteS),
                "reserve" to KassettenPlan.mmss(k.reserveS), "pause" to pause.toString()), 13f, color = Ink.secondary, modifier = Modifier.weight(1f), lines = 2)
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClick = einstellen)
                .semantics { contentDescription = tr("Kassette …") }, contentAlignment = Alignment.Center) { SymbolIcon(Symbol.Gear, Ink.tint, 22.dp) }
        }
        ListRow(tr("Seiten optimal füllen …"), onClick = fuellen, titleColor = Ink.tint, separator = false,
            leading = { SymbolIcon(Symbol.Sparkles, Ink.tint, 22.dp) })
    }
    for (s in KassettenPlan.seiten(tracks, k, pause)) {
        item(key = "kopf-${s.name}") {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(tr("Seite {seite}", "seite" to s.name), 20f, 700, modifier = Modifier.weight(1f))
                    val text = tr("{belegt} von {max}", "belegt" to KassettenPlan.mmss(s.belegtS), "max" to KassettenPlan.mmss(s.kapazitaetS)) + " · " +
                        (if (s.ueber.isEmpty()) tr("noch {frei}", "frei" to KassettenPlan.mmss(s.freiS))
                         else trn("{n} Titel passt nicht mehr", "{n} Titel passen nicht mehr", s.ueber.size))
                    Label(text, 13f, color = if (s.ueber.isEmpty()) Ink.secondary else Rot)
                }
                // The bar: how full the side is
                Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Ink.fill.copy(alpha = 0.18f))) {
                    Box(Modifier.fillMaxWidth(minOf(1f, s.belegtS.toFloat() / maxOf(1, s.kapazitaetS))).height(4.dp).background(Ink.tint))
                }
            }
        }
        if (s.titel.isEmpty()) item { Label(tr("Noch leer"), 15f, color = Ink.secondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) }
        var grenze = false
        s.titel.forEachIndexed { n, (i, t) ->
            val ueber = s.ueber[i]
            if (ueber != null && !grenze) {
                grenze = true
                item(key = "grenze-${s.name}") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).height(1.dp).background(Rot))
                        Label(tr("Ende Seite {seite}", "seite" to s.name), 12f, 600, Rot, Modifier.padding(horizontal = 8.dp))
                        Box(Modifier.weight(1f).height(1.dp).background(Rot))
                    }
                }
            }
            item(key = "${s.name}-$i-${t.id}") {
                ListRow(t.title, if (ueber != null) tr("passt nicht mehr ({zeit} zu lang)", "zeit" to KassettenPlan.mmss(ueber)) else t.artist,
                    onClick = { state.playback.play(server, tracks, i) }, titleColor = if (ueber != null) Rot else Ink.label, height = 56.dp,
                    leading = { Label("${s.name}${n + 1}", 15f, 600, Ink.secondary, Modifier.widthIn(min = 36.dp)) },
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Label(KassettenPlan.mmss(t.duration), 15f, color = Ink.secondary)
                            val ziel = if (s.name == "A") "B" else "A"
                            Box(Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).clickable(role = Role.Button) { verschieben(i, ziel) }
                                .semantics { contentDescription = tr("Auf Seite {seite}", "seite" to ziel) }, contentAlignment = Alignment.Center) {
                                Label("⇄", 18f, 600, Ink.tint)
                            }
                        }
                    })
            }
        }
    }
}

/** The new order and turn when title [von] goes to side [ziel] (end of A / start of B) – like Ubuntu's verschieben. */
fun kassetteVerschieben(tracks: List<Track>, k: Kassette, von: Int, ziel: String): Pair<Int, Kassette> {
    val b = if (k.bAb in 1..tracks.size) k.bAb else KassettenPlan.ersteTeilung(tracks, k, Kassette.PAUSE_S)
    return if (ziel == "B") {
        // to the start of B: it goes after the last A title
        val nach = b - 1
        nach to k.copy(bAb = b - 1)
    } else {
        // to the end of A: it goes where B starts
        b to k.copy(bAb = b + 1)
    }
}

/** Card dd6a3d1c point 1/4: tape length, reserve per side, silence to the end of side A (for Ubuntu's burning). */
@Composable
fun KassettenSheet(state: AppState, server: MusicServer, playlistId: String, name: String, onClose: () -> Unit) {
    var k by remember { mutableStateOf<Kassette?>(null) }
    var war by remember { mutableStateOf<Kassette?>(null) }
    var eigen by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(playlistId) {
        val tag = withContext(Dispatchers.IO) { runCatching { server.playlist(playlistId).first.kassette }.getOrNull() }
        war = Kassette.ausTag(tag); k = war ?: Kassette(); eigen = k!!.minuten.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }
    }
    val jetzt = k ?: return
    fun sichern(neu: Kassette?) {
        onClose()
        scope.launch {
            val ok = withContext(Dispatchers.IO) { server.setKassette(playlistId, neu?.tag()) }
            state.generation++
            state.notice = if (!ok) tr("Die Kassette ließ sich nicht speichern.") else if (neu == null) tr("„{name}“ ist keine Kassette mehr.", "name" to name)
                           else tr("„{name}“ ist als {band} geplant.", "name" to name, "band" to neu.name)
        }
    }
    MenuSheet(tr("Kassette"), name, onClose, done = { sichern(jetzt) }, changed = jetzt != war) {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            Label(tr("Bandlänge"), 13f, 600, Ink.secondary, Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
            Kassette.BAENDER.forEach { m ->
                ListRow("C-$m", tr("je Seite {seite}", "seite" to KassettenPlan.mmss(m * 30)), onClick = { k = jetzt.copy(minuten = m.toDouble()); eigen = m.toString() },
                    trailing = { if (jetzt.minuten == m.toDouble()) SymbolIcon(Symbol.Check, Ink.tint, 20.dp) })
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(tr("Eigene Länge (Minuten)"), 15f, modifier = Modifier.weight(1f))
                androidx.compose.foundation.text.BasicTextField(eigen, { e -> eigen = e.filter { it.isDigit() || it == '.' }.take(5)
                        eigen.toDoubleOrNull()?.takeIf { it in 5.0..240.0 }?.let { k = jetzt.copy(minuten = it) } },
                    singleLine = true, textStyle = style(17f, color = Ink.label),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                    modifier = Modifier.width(72.dp).clip(RoundedCornerShape(8.dp)).background(Ink.card).padding(8.dp)
                        .semantics { contentDescription = tr("Eigene Länge (Minuten)") })
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Label(tr("Reserve je Seite: {zeit}", "zeit" to KassettenPlan.mmss(jetzt.reserveS)), 15f, modifier = Modifier.weight(1f))
                for ((zeichen, d) in listOf("−" to -10, "+" to 10)) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).background(Ink.card).clickable(role = Role.Button) {
                        k = jetzt.copy(reserveS = (jetzt.reserveS + d).coerceIn(0, 180)) }
                        .semantics { contentDescription = if (d < 0) tr("Weniger Reserve") else tr("Mehr Reserve") }, contentAlignment = Alignment.Center) {
                        Label(zeichen, 20f, 600, Ink.tint)
                    }
                }
            }
            // Michelle 18.11. (Olaf's Sony CMT-CP33MD): how the burnt CD becomes the tape – Ubuntu burns the silence accordingly
            Label(tr("Wie überspielst du?"), 13f, 600, Ink.secondary, Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
            for ((modus, text) in listOf(Kassette.SYNCHRON to tr("Synchron mit Auto-Reverse"), Kassette.VON_HAND to tr("Von Hand umdrehen"),
                                        Kassette.KEINE to tr("Keine Stille")))
                ListRow(text, onClick = { k = jetzt.copy(stille = modus) },
                    trailing = { if (jetzt.stille == modus) SymbolIcon(Symbol.Check, Ink.tint, 20.dp) })
            if (war != null) MenuRow(tr("Keine Kassette mehr"), Symbol.Trash, last = true, color = Rot) { sichern(null) }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Card dd6a3d1c point 3: the proposal first, as a preview; „Übernehmen“ reorders on the server. */
@Composable
fun OptimalSheet(state: AppState, server: MusicServer, playlist: Playlist, tracks: List<Track>, k: Kassette, onClose: () -> Unit) {
    var halten by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val plan = remember(halten) {
        if (halten) {
            val b = KassettenPlan.teilungInReihenfolge(tracks, k)
            val rest = KassettenPlan.seiten(tracks, k.copy(bAb = maxOf(1, b)), Kassette.PAUSE_S)[1].ueber.keys.toList()
            Triple((0 until b).toList(), (b until tracks.size).filter { it !in rest }, rest)
        } else KassettenPlan.optimal(tracks, k)
    }
    MenuSheet(tr("Seiten optimal füllen"), playlist.name, onClose, done = {
        onClose()
        val reihe = plan.first + plan.second + plan.third
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                var jetzt = tracks.indices.toMutableList()
                var gut = true
                for ((ziel, i) in reihe.withIndex()) {
                    val von = jetzt.indexOf(i)
                    if (von != ziel) {
                        gut = gut && server.movePlaylistItem(playlist.id, von, ziel, tracks[i].id)
                        jetzt.add(ziel, jetzt.removeAt(von))
                    }
                }
                gut && server.setKassette(playlist.id, k.copy(bAb = plan.first.size).tag())
            }
            state.generation++
            state.notice = if (ok) tr("Neu verteilt") else tr("Die Kassette ließ sich nicht speichern.")
        }
    }, changed = true) {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            ListRow(tr("Reihenfolge beibehalten"), tr("Nur die beste Stelle zum Umdrehen suchen"),
                trailing = { IosSwitch(halten, tr("Reihenfolge beibehalten")) { halten = it } })
            for ((name, teil) in listOf("A" to plan.first, "B" to plan.second)) {
                val dauer = teil.sumOf { tracks[it].duration } + Kassette.PAUSE_S * maxOf(0, teil.size - 1)
                Label(tr("Seite {seite}", "seite" to name) + " · " + tr("{belegt} von {max} · noch {frei}", "belegt" to KassettenPlan.mmss(dauer),
                    "max" to KassettenPlan.mmss(k.seiteS), "frei" to KassettenPlan.mmss(k.seiteS - dauer)), 15f, 600,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp))
                teil.forEachIndexed { n, i -> Label("$name${n + 1}  ${tracks[i].title} (${KassettenPlan.mmss(tracks[i].duration)})", 14f,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)) }
            }
            if (plan.third.isNotEmpty()) {
                Label(trn("Passt nicht aufs Band ({n} Titel) – kommt ans Ende:", "Passen nicht aufs Band ({n} Titel) – kommen ans Ende:", plan.third.size),
                    14f, 600, Rot, Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp))
                plan.third.forEach { i -> Label(tracks[i].title, 14f, color = Ink.secondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)) }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
