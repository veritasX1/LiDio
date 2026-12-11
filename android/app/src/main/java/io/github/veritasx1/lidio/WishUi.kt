package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction

/** Card 0ffe48fb: the wish list – add, remove, and „Abhören“ several stations for a while. */
@Composable
fun WishSheet(state: AppState, onClose: () -> Unit) {
    val context = LocalContext.current
    val revision = Wishes.revision.intValue
    val recRevision = RadioRecorder.revision.intValue
    val wishes = remember(revision) { Wishes.all(context) }
    val listening = remember(recRevision) { Wishes.listening() }
    val favorites = remember { Radio.favorites(context) }
    var text by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(favorites.take(Wishes.MAX_STATIONS).map { it.id }.toSet()) }
    var hours by remember { mutableStateOf(2) }
    var wheel by remember { mutableStateOf(false) }
    val mobile = remember(revision) { Wishes.mobileAllowed(context) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun addTyped() { Wishes.parse(text)?.let { Wishes.add(context, it); text = "" } }
    // Olaf 11.12.: „Fertig“ on top (the list saves as it goes, so no „Abbrechen“).
    MenuSheet(tr("Wunschliste"), tr("Nur diese Lieder werden mitgeschnitten"), onClose, done = onClose, cancel = false) {
        Caption(tr("Wünsche"))
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Ink.grouped).padding(10.dp)) {
            Box(Modifier.fillMaxWidth()) {
                if (text.isEmpty()) Label(tr("Interpret – Titel oder nur Interpret"), 17f, color = Ink.tertiary)
                BasicTextField(text, { text = it.take(120) }, singleLine = true, textStyle = style(17f, color = Ink.label), cursorBrush = SolidColor(Ink.tint),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { addTyped() }),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = tr("Wunsch hinzufügen") })
            }
        }
        if (text.isNotBlank()) MenuRow(tr("Hinzufügen"), Symbol.Plus, color = Ink.tint) { addTyped() }
        if (wishes.isEmpty()) Label(tr("Noch keine Wünsche. Tipp: In „Jetzt läuft“ bietet ● an, das laufende Lied auf die Liste zu setzen."), 13f,
            color = Ink.secondary, lines = 3, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        wishes.forEach { w ->
            ListRow(w.title.ifEmpty { w.artist }, if (w.title.isEmpty()) tr("Alle Lieder") else w.artist,
                leading = { SymbolIcon(if (w.title.isEmpty()) Symbol.Artists else Symbol.Note, Ink.tint, 20.dp) },
                trailing = { Box(Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button) { Wishes.remove(context, w) }
                    .semantics { contentDescription = tr("„{wish}“ entfernen", "wish" to w.label()) }, contentAlignment = Alignment.Center) {
                    SymbolIcon(Symbol.Close, Ink.tertiary, 16.dp) } })
        }
        Caption(tr("Abhören"))
        if (listening.isNotEmpty()) {
            val until = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date(listening.maxOf { it.endsAt }))
            Label(tr("Hört {n} Sender ab, bis {zeit}: {sender}", "n" to listening.size, "zeit" to until, "sender" to listening.joinToString(", ") { it.station }),
                15f, color = Ink.label, lines = 4, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            MenuRow(tr("Abhören beenden"), Symbol.Close, last = true, color = Red) { Wishes.stop() }
        } else {
            if (favorites.isEmpty()) Label(tr("Erst Sender zu „Meine Sender“ hinzufügen – aus ihnen wählst du hier."), 13f,
                color = Ink.secondary, lines = 3, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            favorites.forEach { s ->
                CheckRow(s.name, s.id in chosen) {
                    chosen = if (s.id in chosen) chosen - s.id else if (chosen.size < Wishes.MAX_STATIONS) chosen + s.id else chosen
                }
            }
            if (favorites.size > Wishes.MAX_STATIONS) Label(tr("Höchstens {n} Sender gleichzeitig.", "n" to Wishes.MAX_STATIONS), 13f,
                color = Ink.secondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            ValueRow(tr("Dauer"), RadioPlans.duration(hours * 60), open = wheel) { wheel = !wheel }
            if (wheel) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Wheel((1..12).map { "$it" }, hours - 1, Modifier.width(64.dp)) { hours = it + 1 }
                Label(tr("Std."), 17f, color = Ink.label)
            }
            // Olaf 11.12.: the setting itself (Einstellungen → Radio) – changed here, it is changed there.
            ListRow(tr("Mitschnitte auch über Mobilfunk"), tr("Ein Sender braucht etwa 1 MB pro Minute"),
                trailing = { IosSwitch(mobile, tr("Mitschnitte auch über Mobilfunk")) { Wishes.allowMobile(context, it) } })
            problem?.let { Label(it, 15f, color = Red, lines = 3, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            MenuRow(tr("Abhören starten"), Symbol.Radio, last = true, color = Ink.tint) {
                val picked = favorites.filter { it.id in chosen }
                problem = Wishes.listen(context, picked, hours * 60, !mobile)
                // Michelle 10.12.: an answer at once – the sheet closes and says what runs now.
                if (problem == null) {
                    val until = java.time.LocalTime.now().plusHours(hours.toLong())
                    state.notice = tr("Hört {n} Sender ab, bis {zeit}", "n" to picked.size.coerceAtMost(Wishes.MAX_STATIONS), "zeit" to "%02d:%02d".format(until.hour, until.minute))
                    onClose()
                }
            }
        }
    }
}
