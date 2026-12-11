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
import androidx.compose.foundation.layout.Spacer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import kotlinx.coroutines.withContext

/** Card b11efaae: „Genre-Mitschnitt“ – genres, stations, a time (now for a while, or planned and recurring), the limits. */
@Composable
fun GenreSheet(state: AppState, first: String?, onClose: () -> Unit) {
    val context = LocalContext.current
    val home = remember { Radio.homeCountry() }
    var genres by remember { mutableStateOf(listOfNotNull(first)) }
    var all by remember { mutableStateOf<List<RadioFacet>?>(null) }
    LaunchedEffect(Unit) { all = withContext(Dispatchers.IO) { runCatching { Radio.facets(context, Radio.FacetKind.Genre) }.getOrNull() } }
    var choosing by remember { mutableStateOf(false) }
    var onlyHome by remember { mutableStateOf(false) }
    var stations by remember { mutableStateOf(6) }
    var hours by remember { mutableStateOf(2) }
    var wheel by remember { mutableStateOf(false) }
    val mobile = remember(Wishes.revision.intValue) { Wishes.mobileAllowed(context) }
    var limitGb by remember { mutableStateOf(2) }
    var problem by remember { mutableStateOf<String?>(null) }
    var planning by remember { mutableStateOf(false) }
    if (planning) {
        PlanSheet(state, GenreCapture.planStation(genres), genres = genres, land = if (onlyHome) home else null, stations = stations) { planning = false; onClose() }
        return
    }
    if (choosing) {
        var filter by remember { mutableStateOf("") }
        MenuSheet(tr("Genres"), tr("Bis zu 5"), { choosing = false }, done = { choosing = false }, cancel = false) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Ink.grouped).padding(10.dp)) {
                Box(Modifier.fillMaxWidth()) {
                    if (filter.isEmpty()) Label(tr("Filtern"), 17f, color = Ink.tertiary)
                    BasicTextField(filter, { filter = it.take(40) }, singleLine = true, textStyle = style(17f, color = Ink.label), cursorBrush = SolidColor(Ink.tint),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = tr("Filtern") })
                }
            }
            val list = all
            if (list == null) Label(tr("Lädt …"), 15f, color = Ink.secondary, modifier = Modifier.padding(16.dp))
            else list.filter { GenreCapture.isGenre(it.name) && (filter.isBlank() || it.name.contains(filter.trim(), ignoreCase = true)) }.take(60).forEach { f ->
                CheckRow(GenreCapture.shown(f.name) + "  ·  " + f.count, f.name in genres) {
                    genres = if (f.name in genres) genres - f.name else if (genres.size < 5) genres + f.name else genres
                }
            }
        }
        return
    }
    fun begin() {
        val ends = System.currentTimeMillis() + hours * 3_600_000L
        problem = GenreCapture.start(context, genres, if (onlyHome) home else null, ends, stations, !mobile, limitGb)
        if (problem == null) {
            val t = java.time.LocalTime.now().plusHours(hours.toLong())
            state.notice = tr("Genre-Mitschnitt läuft bis {zeit}", "zeit" to "%02d:%02d".format(t.hour, t.minute))
            onClose()
        }
    }
    MenuSheet(tr("Genre-Mitschnitt"), tr("Lieder verschiedener Genres über einen Zeitraum – benannt und nach Genre abgelegt"), onClose,
        done = { begin() }, changed = genres.size > (if (first != null) 1 else 0), doneLabel = tr("Starten"), doneEnabled = genres.isNotEmpty()) {
        Caption(tr("Genres"))
        genres.forEach { g ->
            ListRow(GenreCapture.shown(g), leading = { SymbolIcon(Symbol.Sparkles, Ink.tint, 20.dp) },
                trailing = { Box(Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button) { genres = genres - g }
                    .semantics { contentDescription = tr("„{wish}“ entfernen", "wish" to GenreCapture.shown(g)) }, contentAlignment = Alignment.Center) {
                    SymbolIcon(Symbol.Close, Ink.tertiary, 16.dp) } })
        }
        if (genres.size < 5) MenuRow(tr("Genre hinzufügen …"), Symbol.Plus, color = Ink.tint) { choosing = true }
        Caption(tr("Sender"))
        ListRow(tr("Nur Sender aus {land}", "land" to Radio.countryShown(home)), trailing = { IosSwitch(onlyHome, tr("Nur Sender aus {land}", "land" to Radio.countryShown(home))) { onlyHome = it } })
        Stepper(tr("Höchstens {n} Sender", "n" to stations), { stations = (stations - 1).coerceAtLeast(1) }, { stations = (stations + 1).coerceAtMost(GenreCapture.MAX_STATIONS) })
        Label(tr("Die beliebtesten Sender je Genre, im Wechsel. Etwa 1 MB pro Minute je Sender – so rund {gb} GB.",
            "gb" to "%.1f".format(stations * hours * 60 / 1000.0)), 13f, color = Ink.secondary, lines = 3, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        Caption(tr("Zeitraum"))
        ValueRow(tr("Dauer"), RadioPlans.duration(hours * 60), open = wheel) { wheel = !wheel }
        if (wheel) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Wheel((1..12).map { "$it" }, hours - 1, Modifier.width(64.dp)) { hours = it + 1 }
            Label(tr("Std."), 17f, color = Ink.label)
        }
        MenuRow(tr("Stattdessen planen, auch wiederkehrend …"), Symbol.Pin, color = Ink.tint) { if (genres.isNotEmpty()) planning = true }
        Caption(tr("Grenzen"))
        ListRow(tr("Mitschnitte auch über Mobilfunk"), trailing = { IosSwitch(mobile, tr("Mitschnitte auch über Mobilfunk")) { Wishes.allowMobile(context, it) } })
        Stepper(tr("Höchstens {n} GB", "n" to limitGb), { limitGb = (limitGb - 1).coerceAtLeast(1) }, { limitGb = (limitGb + 1).coerceAtMost(10) })
        problem?.let { Label(it, 15f, color = Red, lines = 3, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
        Spacer(Modifier.height(8.dp))
    }
}
