package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Card 37c2cccc: where plans live – on the own server when the LiDio-Lader is there (runs with the phone off), else on the phone. */
@Composable
fun rememberPlanPlace(state: AppState): Boolean? {
    val account = state.account
    var server by remember(account?.id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(account?.id, state.address) {
        server = if (!Variant.PRIVATE || account == null || (account.kind != ServerKind.Emby && account.kind != ServerKind.Jellyfin)) false
            else withContext(Dispatchers.IO) { runCatching { Lader.available(account, state.address) }.getOrDefault(false) }
    }
    return server
}

@Composable
private fun Choice(text: String, on: Boolean, click: () -> Unit) {
    Box(Modifier.padding(end = 8.dp).clip(RoundedCornerShape(16.dp)).background(if (on) Ink.tint else Ink.grouped)
        .clickable(role = Role.RadioButton, onClick = click).semantics { selected = on }.padding(horizontal = 14.dp, vertical = 7.dp)) {
        Label(text, 15f, 600, if (on) Color.White else Ink.label)
    }
}

@Composable
private fun Stepper(text: String, minus: () -> Unit, plus: () -> Unit) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label(text, 17f, modifier = Modifier.weight(1f))
        for ((sign, go) in listOf("−" to minus, "+" to plus))
            Box(Modifier.padding(start = 8.dp).size(36.dp).clip(CircleShape).background(Ink.grouped).clickable(role = Role.Button, onClick = go)
                .semantics { contentDescription = sign }, contentAlignment = Alignment.Center) { Label(sign, 20f, 600, Ink.tint) }
    }
}

@Composable
private fun Caption(text: String) = Label(text, 13f, 600, Ink.secondary, modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp))

/** „Aufnahme planen“ for a station, or a plan changed. */
@Composable
fun PlanSheet(state: AppState, station: Station, existing: RadioPlan? = null, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val onServer = existing?.onServer ?: rememberPlanPlace(state)
    val now = remember { java.time.LocalTime.now().plusMinutes(5) }
    var show by remember { mutableStateOf(existing?.show ?: station.name) }
    var hour by remember { mutableStateOf(existing?.start?.substringBefore(':')?.toInt() ?: now.hour) }
    var minute by remember { mutableStateOf(existing?.start?.substringAfter(':')?.toInt() ?: (now.minute / 5 * 5)) }
    var minutes by remember { mutableStateOf(existing?.minutes ?: 60) }
    // 0 einmalig · 1 täglich · 2 werktags · 3 Tage
    var kind by remember { mutableStateOf(when { existing == null || existing.days.isEmpty() -> 0; existing.days.size == 7 -> 1; existing.days == listOf(0, 1, 2, 3, 4) -> 2; else -> 3 }) }
    var days by remember { mutableStateOf(existing?.days?.toSet() ?: setOf(LocalDate.now().dayOfWeek.value - 1)) }
    var date by remember { mutableStateOf(existing?.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now()) }
    var until by remember { mutableStateOf(existing?.until ?: "nie") }
    var untilDate by remember { mutableStateOf(existing?.untilValue?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now().plusMonths(1)) }
    var untilCount by remember { mutableStateOf(existing?.untilValue?.toIntOrNull() ?: 5) }
    var keep by remember { mutableStateOf(existing?.keep ?: 0) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    MenuSheet(if (existing == null) tr("Aufnahme planen") else tr("Geplante Aufnahme"), station.name, onClose) {
        Caption(tr("Sendung"))
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Ink.grouped).padding(10.dp)) {
            BasicTextField(show, { show = it.take(120) }, singleLine = true, textStyle = style(17f, color = Ink.label), cursorBrush = SolidColor(Ink.tint),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = tr("Sendung") })
        }
        Caption(tr("Wann"))
        Stepper(tr("Beginn {zeit} Uhr", "zeit" to "%02d:%02d".format(hour, minute)),
            { val t = hour * 60 + minute - 5; hour = ((t + 1440) % 1440) / 60; minute = ((t + 1440) % 1440) % 60 },
            { val t = hour * 60 + minute + 5; hour = (t % 1440) / 60; minute = (t % 1440) % 60 })
        Stepper(tr("Dauer {min} Min.", "min" to minutes), { minutes = (minutes - 5).coerceAtLeast(5) }, { minutes = (minutes + 5).coerceAtMost(24 * 60) })
        Caption(tr("Wiederholen"))
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).horizontalScroll(rememberScrollState())) {
            listOf(tr("Einmalig"), tr("Täglich"), tr("Werktags"), tr("An Tagen")).forEachIndexed { i, t -> Choice(t, kind == i) { kind = i } }
        }
        if (kind == 0) Stepper(RadioPlans.dayName(date), { date = maxOf(LocalDate.now(), date.minusDays(1)) }, { date = date.plusDays(1) })
        if (kind == 3) Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).horizontalScroll(rememberScrollState())) {
            for (d in 0..6) Choice(RadioPlans.weekday(d), d in days) { days = if (d in days && days.size > 1) days - d else days + d }
        }
        if (kind != 0) {
            Caption(tr("Bis"))
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Choice(tr("Immer"), until == "nie") { until = "nie" }
                Choice(tr("Datum"), until == "datum") { until = "datum" }
                Choice(tr("Anzahl"), until == "anzahl") { until = "anzahl" }
            }
            if (until == "datum") Stepper(RadioPlans.dayName(untilDate), { untilDate = maxOf(LocalDate.now(), untilDate.minusDays(1)) }, { untilDate = untilDate.plusDays(1) })
            if (until == "anzahl") Stepper(tr("{n}-mal", "n" to untilCount), { untilCount = (untilCount - 1).coerceAtLeast(1) }, { untilCount++ })
            Stepper(if (keep == 0) tr("Alle Aufnahmen behalten") else tr("Nur die letzten {n} behalten", "n" to keep), { keep = (keep - 1).coerceAtLeast(0) }, { keep++ })
        }
        Label(when (onServer) {
            true -> tr("Nimmt auf deinem Server auf – auch wenn das Handy aus ist. Ablage unter Podcasts, in LiDio bei Hörbücher und Podcasts.")
            false -> tr("Nimmt auf diesem Gerät auf – es muss dann an und im Netz sein.") +
                (if (!RadioPlans.canWakeExactly(context)) " " + tr("Für pünktliche Aufnahmen „Wecker und Erinnerungen“ für LiDio erlauben.") else "")
            null -> tr("Prüft, ob dein Server aufnehmen kann …")
        }, 13f, color = Ink.secondary, lines = 4, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        problem?.let { Label(it, 15f, color = Red, lines = 3, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        if (onServer == false && !RadioPlans.canWakeExactly(context) && android.os.Build.VERSION.SDK_INT >= 31)
            MenuRow(tr("Wecker und Erinnerungen erlauben"), Symbol.Bolt) {
                runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:" + context.packageName))) }
            }
        if (existing != null) MenuRow(tr("Plan löschen"), Symbol.Trash, color = Red) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { runCatching { deletePlan(state, existing) }.exceptionOrNull() }
                if (ok == null) onClose() else problem = ok.message
            }
        }
        MenuRow(if (busy) tr("Wird gesichert …") else tr("Sichern"), Symbol.Check, last = true, color = Ink.tint) {
            if (busy || onServer == null || show.isBlank()) return@MenuRow
            busy = true; problem = null
            val plan = RadioPlan(existing?.id ?: "", station, show.trim(), "%02d:%02d".format(hour, minute), minutes,
                when (kind) { 0 -> emptyList(); 1 -> (0..6).toList(); 2 -> (0..4).toList(); else -> days.sorted() },
                if (kind == 0) date.toString() else null, if (kind == 0) "nie" else until,
                when { kind == 0 -> null; until == "datum" -> untilDate.toString(); until == "anzahl" -> untilCount.toString(); else -> null },
                if (kind == 0) 0 else keep, existing?.paused ?: false, existing?.done ?: 0, onServer)
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching {
                    val account = state.account
                    if (onServer && account != null) RadioPlans.saveOnServer(account, state.address, plan) else RadioPlans.saveOnPhone(context, plan)
                } }
                busy = false
                r.onSuccess { n ->
                    state.notice = (if (n > 0) tr("Geplant – zur selben Zeit laufen {n} weitere Aufnahmen.", "n" to n) else tr("Aufnahme geplant."))
                    onClose()
                }.onFailure { problem = it.message ?: tr("Ging nicht.") }
            }
        }
    }
}

fun deletePlan(state: AppState, p: RadioPlan) {
    val account = state.account
    if (p.onServer && account != null) RadioPlans.deleteOnServer(account, state.address, p.id) else RadioPlans.deleteOnPhone(state.accounts.context, p.id)
}

fun pausePlan(state: AppState, p: RadioPlan, paused: Boolean) {
    val account = state.account
    val q = p.copy(paused = paused)
    if (p.onServer && account != null) RadioPlans.saveOnServer(account, state.address, q) else RadioPlans.saveOnPhone(state.accounts.context, q)
}

/** The plans (server and phone) for the radio page – loaded off the main thread, again after each change. */
@Composable
fun rememberPlans(state: AppState): List<RadioPlan> {
    val context = LocalContext.current
    val revision = RadioPlans.revision.intValue
    val onServer = rememberPlanPlace(state)
    var plans by remember { mutableStateOf(RadioPlans.phonePlans(context)) }
    LaunchedEffect(revision, onServer) {
        val account = state.account
        val server = if (onServer == true && account != null)
            withContext(Dispatchers.IO) { runCatching { RadioPlans.serverPlans(account, state.address) }.getOrDefault(emptyList()) } else emptyList()
        plans = (server + RadioPlans.phonePlans(context)).sortedBy { it.next ?: Long.MAX_VALUE }
    }
    return plans
}

@Composable
fun PlanRow(state: AppState, p: RadioPlan, edit: () -> Unit) {
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    if (menu) MenuSheet(p.show, p.rhythm(), { menu = false }) {
        MenuRow(tr("Bearbeiten"), Symbol.Pencil) { menu = false; edit() }
        MenuRow(if (p.paused) tr("Fortsetzen") else tr("Pausieren"), Symbol.Play, last = true) {
            menu = false; scope.launch(Dispatchers.IO) { runCatching { pausePlan(state, p, !p.paused) } }
        }
    }
    val next = p.next?.let { t ->
        val d = java.time.Instant.ofEpochSecond(t).atZone(java.time.ZoneId.systemDefault())
        tr("Nächste: {tag} {zeit}", "tag" to RadioPlans.dayName(d.toLocalDate()), "zeit" to "%02d:%02d".format(d.hour, d.minute))
    } ?: if (p.paused) tr("Pausiert") else tr("Nichts mehr geplant")
    SwipeToRemove(true, { scope.launch(Dispatchers.IO) { runCatching { deletePlan(state, p) } } }) {
        ListRow(p.show + if (p.paused) " · " + tr("pausiert") else "", listOf(p.station.name, p.rhythm(), next).joinToString(" · "),
            onClick = edit, onLongClick = { menu = true }, height = 64.dp,
            leading = { StationLogo(p.station, 44.dp) },
            trailing = { SymbolIcon(if (p.onServer) Symbol.Server else Symbol.Phone, Ink.tertiary, 18.dp) })
    }
}
