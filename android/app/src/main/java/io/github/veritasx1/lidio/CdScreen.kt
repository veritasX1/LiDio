package io.github.veritasx1.lidio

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.veritasx1.lidio.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Card 3ea010a2: the audio CD in the USB drive like an album page – play, shuffle, a title; rip to the phone (FLAC) and,
 *  if wanted, onto the own server; the tags from the CD-Text or typed in. Nothing goes to the internet. */
@Composable
fun CdScreen(state: AppState, server: MusicServer) {
    val ink = Ink
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val inhalt = CdLaufwerk.inhalt
    var bearbeiten by remember { mutableStateOf(false) }
    var ripStand by remember { mutableStateOf<CdRipper.Stand?>(null) }
    var abbruch by remember { mutableStateOf(false) }
    var hochladen by remember { mutableStateOf(false) }
    var aenderung by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { if (CdLaufwerk.inhalt == null && !CdLaufwerk.liest) CdLaufwerk.einlesen(c) }
    val serverDa = Variant.PRIVATE && server.kind != ServerKind.Local && server.kind != ServerKind.Web

    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            largeTitle(inhalt?.album ?: tr("Audio-CD"), topInset = false)
            item {
                val text = when {
                    CdLaufwerk.liest -> tr("Die CD wird gelesen …")
                    inhalt == null -> CdLaufwerk.meldung ?: tr("Laufwerk anschließen und eine Audio-CD einlegen.")
                    else -> listOfNotNull(inhalt.interpret.ifBlank { null },
                        tr("{n} Titel · {zeit}", "n" to inhalt.titel.size, "zeit" to KassettenPlan.mmss(inhalt.titel.sumOf { it.sekunden })),
                        if (!inhalt.mitCdText) tr("ohne CD-Text") else null).joinToString(" · ")
                }
                Label(text, 15f, color = ink.secondary, lines = 3, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            if (inhalt == null) {
                item {
                    ListRow(tr("Erneut lesen"), onClick = if (CdLaufwerk.liest) null else ({ CdLaufwerk.einlesen(c) }), titleColor = ink.tint)
                }
                return@LazyColumn
            }
            item {
                Row(Modifier.padding(16.dp).fillMaxWidth()) {
                    for ((i, wahl) in listOf(tr("Abspielen") to false, tr("Zufällig") to true).withIndex()) {
                        Box(Modifier.weight(1f).padding(start = if (i == 1) 8.dp else 0.dp).height(48.dp).clip(RoundedCornerShape(12.dp)).background(ink.fill)
                            .clickable(role = Role.Button) { state.playback.play(server, inhalt.tracks(), shuffled = wahl.second) },
                            contentAlignment = Alignment.Center) { Label(wahl.first, 17f, 600, ink.tint) }
                    }
                }
            }
            itemsIndexed(inhalt.titel, key = { _, t -> "${t.nummer}-$aenderung" }) { i, t ->
                ListRow("${t.nummer}  ${t.titel}", t.interpret.ifBlank { null }, height = 56.dp, separator = i < inhalt.titel.lastIndex,
                    onClick = { state.playback.play(server, inhalt.tracks(), i) },
                    trailing = { Label(KassettenPlan.mmss(t.sekunden), 15f, color = ink.secondary, tabular = true) })
            }
            item {
                Spacer(Modifier.height(16.dp))
                Label(tr("RIPPEN"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, top = 8.dp, bottom = 6.dp))
                Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                    ListRow(tr("Namen bearbeiten …"), onClick = { bearbeiten = !bearbeiten }, titleColor = ink.tint)
                    if (serverDa) ListRow(tr("Danach auf den Server hochladen"), separator = true,
                        trailing = { IosSwitch(hochladen, tr("Danach auf den Server hochladen")) { hochladen = it } })
                    val laeuft = ripStand
                    ListRow(if (laeuft != null) tr("Titel {n} von {von} … {p} %", "n" to laeuft.titel, "von" to laeuft.von, "p" to (laeuft.anteil * 100).toInt())
                            else tr("Auf das Handy rippen (FLAC)"), separator = false,
                        titleColor = if (laeuft != null) ink.secondary else ink.tint,
                        onClick = if (laeuft != null) ({ abbruch = true }) else ({
                            abbruch = false
                            ripStand = CdRipper.Stand(1, inhalt.titel.size, 0f)
                            scope.launch {
                                val e = withContext(Dispatchers.IO) {
                                    runCatching { CdRipper.rippen(c, inhalt, inhalt.titel, { abbruch }) { s -> scope.launch { ripStand = s } } }
                                }
                                ripStand = null
                                e.onSuccess { (uris, fehler) ->
                                    state.notice = if (fehler > 0) tr("Gerippt – {n} Stellen ließen sich nicht lesen (dort Stille).", "n" to fehler)
                                                   else tr("Gerippt: {n} Titel in Musik/LiDio.", "n" to uris.size)
                                    if (hochladen && serverDa) {
                                        Uploads.add(c, uris)
                                        Uploads.start(c, state, inhalt.album)
                                        state.open(Route.Upload)
                                    }
                                }.onFailure { state.notice = it.message ?: tr("Rippen ging nicht.") }
                            }
                        }))
                }
                Label(tr("Die Titel landen in Musik/LiDio/<Interpret>/<Album> auf dem Handy, mit den Namen von oben. Nichts geht ins Internet."),
                    13f, color = ink.secondary, lines = 3, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 6.dp))
            }
            if (bearbeiten) item {
                Column(Modifier.padding(16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                    Feld(tr("Album"), inhalt.album) { inhalt.album = it; aenderung++ }
                    Feld(tr("Interpret"), inhalt.interpret) { inhalt.interpret = it; aenderung++ }
                    inhalt.titel.forEach { t -> Feld("${t.nummer}", t.titel) { t.titel = it; aenderung++ } }
                }
            }
            item {
                ListRow(tr("Auswerfen"), onClick = { CdLaufwerk.auswerfen(); state.back() }, titleColor = ink.tint)
            }
        }
    }
}

@Composable
private fun Feld(titel: String, wert: String, aendern: (String) -> Unit) {
    val ink = Ink
    var text by remember(wert) { mutableStateOf(wert) }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(titel, 17f, color = ink.secondary, modifier = Modifier.width(80.dp))
        BasicTextField(text, { text = it.take(160); aendern(text) }, singleLine = true, textStyle = style(17f, color = ink.label),
            cursorBrush = SolidColor(ink.tint), modifier = Modifier.weight(1f).semantics { contentDescription = titel })
    }
}
