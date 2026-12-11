package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Card de5c53aa (Olaf 11.12.): Einstellungen → Radio → „Speicherort“ – where recordings and captures lie, another folder
 *  through Android's picker (the right kept, no rights to the whole phone), back to Music/LiDio; on a change it asks whether the
 *  files there go along and moves them with a count. */
@Composable
fun StoragePlaceRow() {
    val context = LocalContext.current
    val rev = Ablage.revision.value
    var place by remember { mutableStateOf<Ablage?>(null) }
    LaunchedEffect(rev) { place = withContext(Dispatchers.IO) { Ablage.current(context) } }
    val custom = remember(rev) { Ablage.chosen(context) }
    var menu by remember { mutableStateOf(false) }
    /** The place picked – null: none; [Uri.EMPTY]: back to the standard. */
    var target by remember { mutableStateOf<Uri?>(null) }
    var count by remember { mutableStateOf<Int?>(null) }
    var moving by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var told by remember { mutableStateOf<Pair<String, String>?>(null) }
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val kept = runCatching { context.contentResolver.takePersistableUriPermission(uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }.isSuccess
        if (!kept || !TreeAblage(context, uri).usable()) { told = tr("Ordner nicht nutzbar") to tr("In diesen Ordner darf LiDio nicht schreiben. Bitte einen anderen wählen."); return@rememberLauncherForActivityResult }
        target = uri
    }

    ListRow(tr("Speicherort"), place?.label ?: "…", height = 56.dp, separator = true, onClick = {
        if (RadioRecorder.running.isNotEmpty()) told = tr("Gerade läuft eine Aufnahme") to tr("Der Speicherort lässt sich ändern, wenn keine Aufnahme läuft.")
        else menu = true
    }, trailing = { SymbolIcon(Symbol.ChevronRight, Ink.secondary, 16.dp) })

    if (menu) MenuSheet(tr("Speicherort"), place?.label, { menu = false }) {
        MenuRow(tr("Anderen Ordner wählen …"), Symbol.Albums, last = custom == null) { menu = false; pick.launch(null) }
        if (custom != null) MenuRow(tr("Zurück zum Standard"), Symbol.Repeat, last = true) { menu = false; target = Uri.EMPTY }
    }

    val to = target
    if (to != null) {
        val from = place
        val dest = remember(to) { if (to == Uri.EMPTY) Ablage.standard(context) else TreeAblage(context.applicationContext, to) }
        LaunchedEffect(to) { count = withContext(Dispatchers.IO) { from?.let { f -> Ablage.TOPS.sumOf { f.list(it).size } } ?: 0 } }
        fun switch() { Ablage.choose(context, to.takeIf { it != Uri.EMPTY }); target = null; count = null }
        val n = count
        if (from == null || from.id == dest.id || n == 0) LaunchedEffect(to, n) { switch() }
        else if (n != null) Ask(tr("Vorhandene Aufnahmen mitnehmen?"),
            tr("{n} Dateien liegen in „{von}“. Mitnehmen verschiebt sie nach „{nach}“.", "n" to n, "von" to from.label, "nach" to dest.label),
            tr("Mitnehmen"), destructive = false, no = tr("Nicht mitnehmen"),
            onYes = {
                target = null; count = null; moving = 0 to n
                scope.launch {
                    val (moved, stayed) = withContext(Dispatchers.IO) { Ablage.move(context, from, dest) { i, all -> moving = i to all } }
                    Ablage.choose(context, to.takeIf { it != Uri.EMPTY })
                    moving = null
                    told = (if (moved == 1) tr("1 Datei verschoben") else tr("{n} Dateien verschoben", "n" to moved)) to
                        (if (stayed > 0) tr("{n} Dateien ließen sich nicht verschieben und liegen weiter in „{von}“.", "n" to stayed, "von" to from.label)
                         else tr("Alles liegt jetzt in „{nach}“.", "nach" to dest.label))
                }
            },
            onNo = { switch() })
    }

    moving?.let { (i, all) ->
        androidx.compose.ui.window.Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
            Column(Modifier.widthIn(min = 240.dp).clip(RoundedCornerShape(14.dp)).background(Ink.elevated).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Label(tr("Verschiebt Aufnahmen …"), 17f, 600)
                Label(tr("{i} von {n}", "i" to i, "n" to all), 15f, color = Ink.secondary, tabular = true, modifier = Modifier.padding(top = 8.dp))
                androidx.compose.foundation.layout.Box(Modifier.padding(top = 12.dp).width(200.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Ink.separator)) {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxHeight().width((200 * (if (all == 0) 1f else i / all.toFloat())).dp).background(Ink.tint))
                }
            }
        }
    }
    told?.let { (t, b) -> Ask(t, b, tr("OK"), onYes = { told = null }, onNo = { told = null }, no = null, destructive = false) }
}
