package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.content.ContentValues
import android.content.Context
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Card 5ef5e3c8 – help like LiCida's: a German guide (in the app and as PDF), a tour on first start, hints per help level.
 *  Written for someone who never used such an app ("Tante Erna"). The privacy chapter names exactly the network accesses
 *  this variant makes – the public LiDio and LiDio privat differ. */
data class Chapter(val title: String, val paragraphs: List<String>)

object Guide {
    fun chapters(): List<Chapter> = buildList {
        add(Chapter(tr("Was LiDio macht"), listOf(
            tr("LiDio spielt deine eigene Musik – von deinem Musikserver zu Hause (Emby, Jellyfin oder Navidrome) oder aus Ordnern auf diesem Handy. ") +
                tr("Es sieht aus und funktioniert wie die Musik-App auf dem iPhone, nur ohne Abo und ohne Apple."),
            tr("LiDio kostet nichts, zeigt keine Werbung und verkauft nichts. Es gibt kein LiDio-Konto."))))
        add(Chapter(tr("Server verbinden"), listOf(
            tr("Beim ersten Start trägst du die Adresse deines Servers ein, dazu Benutzername und Passwort – dieselben wie in der Weboberfläche des Servers."),
            tr("„Unterwegs“ ist eine zweite Adresse für außer Haus (zum Beispiel deine lisoftware.de-Adresse). Im WLAN nimmt LiDio die schnelle Adresse, sonst die zweite – von selbst."),
            tr("Weitere Server oder Ordner auf dem Handy fügst du unter Mediathek → Einstellungen (⚙︎ oben rechts) hinzu."))))
        add(Chapter(tr("Start, Mediathek, Suchen"), listOf(
            tr("Unten schwebt die Leiste: Start (Neu erschienen, Zuletzt gespielt, Neu hinzugefügt, Mixe für dich), Mediathek (Playlists, Interpreten, Alben, Titel, Lieblingstitel) ") +
                tr("und rechts die Lupe für die Suche. Beim Herunterscrollen wird die Leiste klein; hochscrollen holt sie zurück."),
            tr("Halte ein Album oder eine Playlist gedrückt: Wiedergabe, Zufall, Als Nächstes, Zur Playlist hinzufügen oder Anheften. Angeheftetes steht oben in der Mediathek."),
            tr("Einen Titel nach rechts wischen spielt ihn als Nächstes, nach links kommt er ans Ende der Warteschlange. Gedrückt halten öffnet sein Menü."))))
        add(Chapter(tr("Jetzt läuft"), listOf(
            tr("Tippe auf den kleinen Player unten. Nach unten wischen schließt „Jetzt läuft“ wieder."),
            tr("Neben dem Titel: ★ macht ihn zum Lieblingstitel (auf deinem Server gespeichert), ••• öffnet Teilen, Zum Album und Ausgabegerät (Bluetooth, Lautsprecher)."),
            tr("Unten links die Sprechblase: der Liedtext, falls es einen gibt. Ist der Winamp-Modus eingeschaltet, steht in der Mitte der Blitz für die Winamp-Ansicht. Rechts: die Warteschlange mit Zufall, ") +
                tr("Wiederholen und Autoplay (∞ – danach geht es mit ähnlicher Musik weiter). Titel ziehst du am Griff ≡ um, nach links wischen entfernt sie."),
            tr("Leise über Bluetooth? Einstellungen → Wiedergabe → Lautstärke-Boost: Der Lautstärkeregler reicht dann bis 300 %. Ab der Marke bei 100 % wird er rot, beim Ziehen steht der Wert in %, und glüht der rote Teil auf, ist es gerade zu laut und LiDio begrenzt die Spitzen. Darunter schaltest du die Pegelanzeige ein und wählst die Bassverstärkung (Aus · 1 · 2 · 3)."))))
        add(Chapter(tr("Playlists"), listOf(
            tr("Playlists legst du über „Zur Playlist hinzufügen“ an, oder du importierst eine Liste (Mediathek → Playlists → +). LiDio gleicht sie mit deinem Server ab."),
            tr("Titel, die dem Server fehlen, stehen grau an ihrer Stelle."),
            tr("Oben rechts auf einer Playlist: Bearbeiten (Reihenfolge, Name), Teilen (mit Personen auf deinem Server zum Hören oder Bearbeiten, oder als Mixtape-Link) und ↓ zum Laden aufs Handy und auf den Server. Unter dem Titel steht, mit wem sie geteilt ist."))))
        add(Chapter(tr("Ohne Netz hören"), listOf(
            tr("↓ an einem Album oder einer Playlist lädt sie aufs Handy und, mit dem LiDio-Lader, auf den Server. Was du hörst, behält LiDio auf Wunsch ebenfalls („Gehörtes behalten“). ") +
                tr("Beides findest du unter Mediathek → Geladen; entfernen per langem Druck."))))
        Variant.helpChapter()?.let { add(it) }
        add(Chapter("Winamp", listOf(
            tr("Den Winamp-Modus schaltest du unter Einstellungen → Darstellung ein. Ab Werk ist er aus."),
            tr("Der Blitz in „Jetzt läuft“ schaltet in die Winamp-2-Ansicht mit Equalizer, Spektrum und Playlist; der Blitz oben links im Winamp-Fenster wieder zurück."),
            tr("Skins wählst du unter Einstellungen → Darstellung → Winamp-Skin, auch aus dem Skin-Museum mit über 90 000 Skins."))))
        add(Chapter(tr("Datenschutz"), privacy()))
    }

    /** Exactly the connections LiDio makes – nothing else leaves the phone. */
    fun privacy(): List<String> = buildList {
        add(tr("LiDio sammelt nichts über dich, hat keine Werbung, keine Statistik und keine Tracker. Es gibt keine Käufe und keine Abos."))
        add(tr("Verbindungen gehen nur dorthin, wo du sie auslöst: zu deinem eigenen Server (Musik, Cover, Playlists, Favoriten)."))
        add(tr("Zum Skin-Museum (api.webamp.org, die Seite heißt skins.webamp.org) nur, solange die Skin-Auswahl offen ist. Deine Suchbegriffe gehen an Deezer nur, wenn du die Deezer-Suche einschaltest; einen Deezer-Link öffnet LiDio bei Deezer; ") +
            tr("zu Spotify nur mit deiner eigenen Spotify-App (Client-ID)."))
        add(if (Variant.PRIVATE) tr("Liedtexte: Titel und Interpret gehen an lrclib.net (frei, ohne Konto), wenn dein Server keinen Text hat.")
            else tr("Liedtexte: nur wenn du „Liedtexte aus dem Netz“ einschaltest, gehen Titel und Interpret an lrclib.net (frei, ohne Konto)."))
        // Michelle 12.11. (card ac77686d): every connection LiDio can make is named here, with its real host.
        // Card af556d77: the radio's two kinds of connection.
        add(tr("Radio: Nur wenn du den Bereich Radio öffnest oder dort suchst, fragt LiDio das freie Senderverzeichnis radio-browser.info (ohne Konto, ohne Klickzählung, Kennung nur „LiDio“); die Listen bleiben einen Tag auf dem Gerät. Beim Hören verbindet sich LiDio direkt mit dem Sender, sein Logo kommt von dessen Seite."))
        add(tr("Milkdrop-Presets: nur wenn du beim Laden zustimmst, einmal ein ZIP des projectM-Projekts von github.com (geprüft, danach keine Verbindung mehr)."))
        Variant.text("datenschutz").takeIf { it.isNotEmpty() }?.let { add(it) }
        add(tr("Dein Server-Zugang liegt verschlüsselt auf diesem Gerät. Sicherungen von Android enthalten LiDio nicht."))
    }

    /** The guide as a PDF (A4) – same text as in the app. */
    fun pdf(context: Context): ByteArray {
        val document = PdfDocument()
        val width = 595; val height = 842; val margin = 64f
        val inter = runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, R.font.inter) }.getOrNull() ?: Typeface.DEFAULT
        fun paint(size: Float, bold: Boolean, grey: Boolean = false) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(inter, if (bold) Typeface.BOLD else Typeface.NORMAL); textSize = size
            color = if (grey) 0xFF6E6E73.toInt() else 0xFF1C1C1E.toInt()
        }
        fun layout(text: String, p: TextPaint) = StaticLayout.Builder.obtain(text, 0, text.length, p, (width - 2 * margin).toInt())
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.2f).build()
        var number = 0
        var page: PdfDocument.Page? = null
        var y = 0f
        val name = if (Variant.PRIVATE) tr("LiDio privat") else "LiDio"
        fun finish() { page?.let { p ->
            if (number > 1) p.canvas.drawText(tr("{name} – Anleitung · Seite {number}", "name" to name, "number" to number), margin, height - 32f, paint(8f, false, grey = true))
            document.finishPage(p) } }
        fun newPage() { finish(); number++; page = document.startPage(PdfDocument.PageInfo.Builder(width, height, number).create()); y = margin }
        fun place(text: String, p: TextPaint, before: Float) {
            val block = layout(text, p)
            if (page == null || y + before + block.height > height - margin) newPage() else y += before
            val canvas = page!!.canvas
            canvas.save(); canvas.translate(margin, y); block.draw(canvas); canvas.restore()
            y += block.height
        }
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
        place(name, paint(30f, true), 120f)
        place(tr("Anleitung · Version {version}", "version" to version), paint(11f, false, grey = true), 24f)
        place(tr("Ohne Abo, ohne Werbung, ohne Datensammlung."), paint(11f, false, grey = true), 6f)
        chapters().forEachIndexed { index, chapter ->
            if (index == 0) newPage()
            place("${index + 1}  ${chapter.title}", paint(16f, true), if (y > margin) 26f else 0f)
            chapter.paragraphs.forEach { place(it, paint(11f, false), 8f) }
        }
        finish()
        return java.io.ByteArrayOutputStream().also { document.writeTo(it); document.close() }.toByteArray()
    }

    /** Into Downloads/LiDio (MediaStore – no storage permission). */
    fun savePdf(context: Context, bytes: ByteArray): Uri? = runCatching {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, Variant.text("anleitung-datei").ifEmpty { "LiDio-Anleitung.pdf" })   // the variant names its own file
            put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/LiDio")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return null
        resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        uri
    }.getOrNull()
}

/** How much LiDio explains by itself: hints every time, once, or never (LiCida's help levels). */
enum class HelpLevel(val label: String, val times: Int) { Always(tr("Immer"), Int.MAX_VALUE), Once(tr("Einmal"), 1), Off(tr("Aus"), 0) }

object Help {
    private fun prefs(context: Context) = context.getSharedPreferences("hilfe", Context.MODE_PRIVATE)
    fun level(context: Context) = runCatching { HelpLevel.valueOf(prefs(context).getString("stufe", "")!!) }.getOrDefault(HelpLevel.Once)
    fun setLevel(context: Context, l: HelpLevel) { prefs(context).edit().putString("stufe", l.name).apply() }
    /** Shows this hint now? Counts it as shown. */
    fun hint(context: Context, key: String): Boolean {
        val shown = prefs(context).getInt("hinweis_$key", 0)
        if (shown >= level(context).times) return false
        prefs(context).edit().putInt("hinweis_$key", shown + 1).apply(); return true
    }
    var tourOffered: Boolean = false
    fun tourOffered(context: Context) = prefs(context).getBoolean("rundgangAngeboten", false)
    fun markTourOffered(context: Context) = prefs(context).edit().putBoolean("rundgangAngeboten", true).apply()
}

/** The guide page: tour, chapters (each its own page), PDF, help level. */
@Composable
fun GuideScreen(state: AppState) {
    val ink = Ink
    val context = LocalContext.current
    var open by remember { mutableStateOf<Int?>(null) }
    var level by remember { mutableStateOf(Help.level(context)) }
    val chapters = remember { Guide.chapters() }
    androidx.activity.compose.BackHandler(enabled = open != null) { open = null }
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            val chapter = open?.let { chapters[it] }
            if (chapter != null) {
                largeTitle(chapter.title, topInset = false)
                chapter.paragraphs.forEach { p -> item { Label(p, 17f, lines = 30, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) } }
                val next = open!! + 1
                if (next < chapters.size) item {
                    Label(tr("Weiter: {value} ›", "value" to (chapters[next].title)), 17f, color = ink.tint, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp)
                        .clickable(role = Role.Button) { open = next }.padding(vertical = 6.dp))
                }
                item { Label(tr("‹ Alle Kapitel"), 17f, color = ink.tint, modifier = Modifier.padding(start = 20.dp, top = 12.dp).clickable(role = Role.Button) { open = null }.padding(vertical = 6.dp)) }
            } else {
                largeTitle(tr("Anleitung"), topInset = false)
                item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                        ListRow(tr("Rundgang starten"), onClick = { state.tour = 0; state.stacks.clear(); state.tab = Tab.Start }, titleColor = ink.tint, separator = false)
                    }
                    Label(tr("Zeigt dir die wichtigsten Knöpfe – eine Minute."), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, end = 32.dp))
                }
                item { Label(tr("KAPITEL"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, top = 24.dp, bottom = 6.dp)) }
                item {
                    Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                        chapters.forEachIndexed { i, c -> ListRow("${i + 1}. ${c.title}", onClick = { open = i }, separator = i < chapters.lastIndex, trailing = { Chevron() }) }
                    }
                }
                item {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                        ListRow(tr("Anleitung als PDF sichern"), onClick = {
                            val uri = Guide.savePdf(context, Guide.pdf(context))
                            state.notice = if (uri != null) "Gesichert in „Downloads/LiDio“." else tr("Das PDF ließ sich nicht sichern.")
                        }, titleColor = ink.tint, separator = false)
                    }
                    Label(tr("Zum Ausdrucken oder Lesen am Computer."), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, end = 32.dp))
                }
                item { Label(tr("HINWEISE"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, top = 24.dp, bottom = 6.dp)) }
                item {
                    Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card).padding(vertical = 6.dp)) {
                        Segmented(HelpLevel.entries.map { it.label }, level.ordinal, Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                            level = HelpLevel.entries[it]; Help.setLevel(context, level)
                        }
                    }
                    Label(tr("Kurze Hinweise beim ersten Benutzen, etwa „nach unten wischen schließt“ – immer, einmal oder nie."), 13f, color = ink.secondary, lines = 3,
                        modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 6.dp, bottom = 24.dp))
                }
            }
        }
    }
}

/** Where the tour's targets are on screen. */
val LocalTourAnchors = staticCompositionLocalOf<SnapshotStateMap<String, Rect>?> { null }

@Composable
fun Modifier.tourAnchor(name: String): Modifier {
    val anchors = LocalTourAnchors.current ?: return this
    return this.onGloballyPositioned { anchors[name] = it.boundsInRoot() }
}

data class TourStep(val anchor: String?, val title: String, val text: String)

object Tour {
    fun steps(): List<TourStep> = listOfNotNull(
        TourStep(null, tr("Willkommen bei {if}", "if" to (if (Variant.PRIVATE) "LiDio privat" else "LiDio")), tr("Deine Musik wie auf dem iPhone – ohne Abo. Ein kurzer Rundgang zeigt dir die wichtigsten Stellen.")),
        TourStep("start", tr("Start"), tr("Zuletzt gespielt, Neues und Mixe für dich.")),
        TourStep("mediathek", tr("Mediathek"), tr("Playlists, Interpreten, Alben, Titel und Lieblingstitel. Oben rechts ⚙︎ Einstellungen: Server und Einstellungen.")),
        TourStep("suchen", tr("Suchen"), Variant.text("rundgang-suchen").ifEmpty { tr("Interpreten, Alben, Titel und Playlists – vor dem Tippen Genres zum Stöbern.") }),
        TourStep("miniplayer", tr("Was gerade läuft"), tr("Antippen öffnet „Jetzt läuft“ mit Liedtext und Warteschlange.")),
        TourStep(null, tr("Gesten"), tr("Album oder Playlist gedrückt halten öffnet ein Menü. Titel nach rechts wischen: als Nächstes, nach links: ans Ende. ") +
            tr("„Jetzt läuft“ nach unten wischen schließt es.")),
        TourStep(null, tr("Hilfe"), tr("Die ganze Anleitung findest du unter Mediathek → Einstellungen (⚙︎ oben rechts) → Anleitung – auch als PDF.")),
    )
}

/** The tour: everything dimmed except what it is about, a card beside it (iOS-style coach mark). */
@Composable
fun TourOverlay(index: Int, anchors: Map<String, Rect>, onNext: () -> Unit, onSkip: () -> Unit) {
    val ink = Ink
    val steps = remember { Tour.steps() }
    val step = steps[index]
    val hole = step.anchor?.let { anchors[it] }
    val density = LocalDensity.current
    var screenHeight by remember { mutableStateOf(0) }
    var cardHeight by remember { mutableStateOf(0) }
    Box(Modifier.fillMaxSize().clickable(enabled = true, onClick = {}).onSizeChanged { screenHeight = it.height }) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            drawRect(Color.Black.copy(alpha = 0.72f))
            hole?.let { r ->
                val pad = 8.dp.toPx()
                val radius = CornerRadius(minOf(r.width, r.height) / 2 + pad)
                drawRoundRect(Color.Black, Offset(r.left - pad, r.top - pad), androidx.compose.ui.geometry.Size(r.width + 2 * pad, r.height + 2 * pad), radius, blendMode = BlendMode.Clear)
                drawRoundRect(ink.tint, Offset(r.left - pad, r.top - pad), androidx.compose.ui.geometry.Size(r.width + 2 * pad, r.height + 2 * pad), radius, style = Stroke(2.dp.toPx()))
            }
        }
        val gap = with(density) { 20.dp.toPx() }
        val top = when {
            hole == null -> (screenHeight - cardHeight) / 2f
            hole.center.y < screenHeight / 2 -> hole.bottom + gap
            else -> hole.top - gap - cardHeight
        }
        Column(Modifier.align(Alignment.TopCenter).offset { IntOffset(0, top.roundToInt().coerceAtLeast(0)) }.padding(horizontal = 24.dp)
            .widthIn(max = 420.dp).clip(RoundedCornerShape(16.dp)).background(ink.elevated).onSizeChanged { cardHeight = it.height }.padding(18.dp)) {
            Label(step.title, 20f, 700, modifier = Modifier.semantics { heading() })
            Label(step.text, 15f, lines = 8, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(tr("{value} von {size}", "value" to (index + 1), "size" to steps.size), 13f, color = ink.secondary, tabular = true, modifier = Modifier.weight(1f))
                if (index < steps.lastIndex) Label(tr("Überspringen"), 17f, color = ink.secondary, modifier = Modifier.padding(end = 16.dp).clickable(role = Role.Button, onClick = onSkip).padding(4.dp))
                Label(if (index == steps.lastIndex) tr("Fertig") else tr("Weiter"), 17f, 600, ink.tint, Modifier.clickable(role = Role.Button, onClick = onNext).padding(4.dp))
            }
        }
    }
}

/** A short hint at the top that goes away by itself (LiCida's hint pill). */
@Composable
fun HintPill(text: String, modifier: Modifier = Modifier) {
    Box(modifier.padding(horizontal = 24.dp).clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Label(text, 15f, 500, Color.White, lines = 3)
    }
}


/** Lizenzen (card 93f6a101, like LiMail and LiCal): LiDio's own licence and everything the public app ships – FFmpeg, projectM,
 *  Sonivox … – each with its full text, from shared/lizenzen (tools/lizenzen.py), the same file the Ubuntu about dialog reads. */
@Composable
fun LicensesScreen(state: AppState) {
    val ink = Ink
    val context = LocalContext.current
    val data = remember { runCatching { org.json.JSONObject(context.assets.open("lizenzen.json").use { it.readBytes().decodeToString() }) }.getOrNull() }
    var showing by remember { mutableStateOf<Pair<String, String>?>(null) }
    androidx.activity.compose.BackHandler(enabled = showing != null) { showing = null }
    Column(Modifier.fillMaxSize()) {
        NavBar(state)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
            val open = showing
            if (open != null) {
                largeTitle(open.first, topInset = false)
                item { Label(open.second, 13f, lines = Int.MAX_VALUE, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
                item { Label(tr("‹ Lizenzen"), 17f, color = ink.tint, modifier = Modifier.padding(start = 20.dp, top = 12.dp).clickable(role = Role.Button) { showing = null }.padding(vertical = 6.dp)) }
                return@LazyColumn
            }
            largeTitle(tr("Lizenzen"), topInset = false)
            if (data == null) {
                item { Label(tr("Die Lizenzliste fehlt."), 15f, color = ink.secondary, modifier = Modifier.padding(16.dp)) }
                return@LazyColumn
            }
            val texts = data.getJSONObject("texts")
            val app = data.getJSONObject("app")
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                    ListRow("LiDio – GPL-3.0", app.optString("copyright"), height = 60.dp, separator = false,
                        onClick = { showing = "LiDio – GPL-3.0" to texts.optString(app.getString("text")) }, trailing = { Chevron() })
                }
                Label(tr("LiDio ist freie Software: Du darfst es unter den Bedingungen der GNU General Public License, Version 3 oder später, weitergeben und verändern."),
                    13f, color = ink.secondary, lines = 4, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 2.dp, bottom = 20.dp))
            }
            val libs = data.getJSONArray("android")
            item { Label(tr("MITGELIEFERT"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, bottom = 6.dp)) }
            item {
                Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                    for (i in 0 until libs.length()) {
                        val lib = libs.getJSONObject(i)
                        // No „– ·“ without a version (as LiCal 40bc456e); the use in the app's language.
                        // Card 0020b3ff: names and licences from lizenzen.json say German things too („ohne ausdrückliche Lizenz“).
                        val facts = listOf(lib.getString("version"), tr(lib.getString("license"))).filter { it.isNotEmpty() }.joinToString(" · ")
                        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                            showing = tr(lib.getString("name")) to texts.optString(lib.getString("text")) }.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Label(tr(lib.getString("name")), 17f, lines = 2)
                                Label(facts, 13f, color = ink.secondary)
                                Label(tr(lib.getString("use")), 13f, color = ink.secondary, lines = 2)
                            }
                            Chevron()
                        }
                        if (i < libs.length() - 1) Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(ink.separator))
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
            // Card 567ef35c: what only LiDio privat ships (the loader, NewPipeExtractor …) – the public app has none of it.
            val own = Variant.licenses()
            if (own.isNotEmpty()) {
                item { Label(tr("NUR IN LIDIO PRIVAT"), 13f, color = ink.secondary, modifier = Modifier.padding(start = 32.dp, bottom = 6.dp)) }
                item {
                    Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(ink.card)) {
                        own.forEachIndexed { i, lib ->
                            androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                showing = lib.name to (if (lib.license.startsWith("GPL-3.0")) texts.optString(app.getString("text")) else lib.notice) }
                                .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Label(lib.name, 17f, lines = 2)
                                    Label(listOf(lib.version, lib.license).filter { it.isNotEmpty() }.joinToString(" · "), 13f, color = ink.secondary)
                                    Label(tr(lib.use), 13f, color = ink.secondary, lines = 2)
                                }
                                Chevron()
                            }
                            if (i < own.size - 1) Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(ink.separator))
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }
}
