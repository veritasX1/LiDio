package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import li.material.liGlasKyant
import androidx.compose.ui.graphics.toArgb

/** The "Modern" look (card d894cc42; Olaf: "genauso wie die Musik-App unter iOS" – iOS 26): the tab bar and the mini player float
 *  as frosted glass over the content, which scrolls on beneath them; buttons in the bars are glass circles. The "Klassisch" look
 *  stays as it was. Everything else (lists, Now Playing's layout) is shared. */

/** Room the floating bars take at the bottom – lists end above it so the last row can be scrolled clear. */
val LocalBottomChrome = compositionLocalOf { 0.dp }
/** The glass blurs what lies behind it: the screens are the source. */
val LocalHaze = compositionLocalOf<HazeState?> { null }
val LocalModern = compositionLocalOf { false }
/** Olaf 11.11.: the floating bars are Liquid Glass like the home screen (LiMaterial's Kyant glass: refraction, sheen, shadow). The
 *  screens are its source; null inside the screens themselves, because a glass surface must not read the picture it is part of. */
val LocalLiGlas = compositionLocalOf<li.material.LiGlasQuelle?> { null }
/** Off under Robolectric: its frame clock keeps recording the glass's layers of finished tests, and later tests never get idle. */
val LiquidGlass = android.os.Build.FINGERPRINT != "robolectric"

/** Card e10b7a49: the grey second line on the bars' glass – 80 % of the writing instead of iOS's 60 % secondaryLabel, like the
 *  vibrant colours iOS uses on glass: 60 % reaches only about 3.5:1 even on pure white, 80 % carries 4.5:1 over a usual tint. */
const val GreyOnGlass = 0.8f

/** The palette for writing on the bars' glass: the grey second line stronger (GreyOnGlass). */
fun Palette.onGlass() = copy(secondary = (if (dark) Color(0xFFEBEBF5) else Color(0xFF3C3C43)).copy(alpha = GreyOnGlass))

/** Olaf 11.11.: light ↔ dark glass glides instead of jumping – 0 light, 1 dark, in between while it changes (-1: as Ink says). */
val LocalGlassMix = compositionLocalOf { -1f }

/** Two palettes mixed – for the glass's light ↔ dark glide. */
fun mixPalettes(a: Palette, b: Palette, f: Float): Palette {
    fun c(x: Color, y: Color) = androidx.compose.ui.graphics.lerp(x, y, f)
    return Palette(f >= 0.5f, c(a.background, b.background), c(a.grouped, b.grouped), c(a.card, b.card), c(a.elevated, b.elevated),
        c(a.label, b.label), c(a.secondary, b.secondary), c(a.tertiary, b.tertiary), c(a.separator, b.separator), c(a.fill, b.fill),
        c(a.tint, b.tint), c(a.bar, b.bar))
}

/** Card e10b7a49: how strongly the floating bars' glass is tinted (0 = the usual). */
val LocalGlassTint = compositionLocalOf { 0f }

/** Card e10b7a49 (Michelle 11.11.: „Mediathek“ 3.1:1 over a dark cover on the start page): like iOS, the bars' glass looks at what
 *  lies behind it – at most every 0.7 s and only when that changed – and picks light glass with dark writing or dark glass with
 *  light writing, whichever keeps 4.5:1 over the worst fifth of the ground; if neither does, the tint gets stronger. */
object GlassTone {
    /** null: as the theme says; true/false: dark/light glass. */
    var dark by androidx.compose.runtime.mutableStateOf<Boolean?>(null)
    var tint by androidx.compose.runtime.mutableFloatStateOf(0f)

    suspend fun follow(source: li.material.LiGlasQuelle, themeDark: Boolean, chromePx: () -> Float) {
        var last = -1
        while (true) {
            // Olaf 11.11. („das dunkle schaltet spät um … wirkt eher wie ein fehler“): 0.7 s was too slow – every 0.2 s, and the
            // change itself glides (App: 250 ms), like iOS.
            // Olaf 11.11. („die lidio app wirkt momentan wenig flüssig, eher schwerlastig“): reading the whole picture back every 0.2 s
            // cost frames while scrolling. Now the glass only measures once what is behind it has come to rest (unchanged for 0.25 s) –
            // it no longer turns light/dark, so the tint may follow a moment later.
            kotlinx.coroutines.delay(250)
            val n = source.aufnahmen
            if (n == last) continue
            kotlinx.coroutines.delay(250)
            if (source.aufnahmen != n) continue          // still moving: wait for rest
            last = n
            val image = runCatching { source.bild() }.getOrNull() ?: continue
            // Olaf 11.11. („… unten das glaselement dunkel und wird sobald gescrollt wird hell … was wirkt noch immer stören“): no more
            // turning between light and dark – the glass keeps the theme's kind, only its tint rises steplessly until the writing
            // has 4.5:1 (like Ubuntu's capsule).
            val t = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val bmp = image.asAndroidBitmap().let { if (it.config == android.graphics.Bitmap.Config.HARDWARE) it.copy(android.graphics.Bitmap.Config.ARGB_8888, false) else it }
                tintFor(sample(bmp, chromePx()), themeDark)
            }
            dark = null
            tint = t
        }
    }

    /** About 200 colours from the band behind the bars (the bottom [height] px). */
    fun sample(bmp: android.graphics.Bitmap, height: Float): List<FloatArray> {
        val top = (bmp.height - height).toInt().coerceIn(0, bmp.height - 1)
        val out = ArrayList<FloatArray>()
        for (iy in 0 until 8) for (ix in 0 until 25) {
            val x = ((ix + 0.5f) / 25 * bmp.width).toInt().coerceIn(0, bmp.width - 1)
            val y = (top + (iy + 0.5f) / 8 * (bmp.height - top)).toInt().coerceIn(0, bmp.height - 1)
            val p = bmp.getPixel(x, y)
            out += floatArrayOf(((p shr 16) and 255) / 255f, ((p shr 8) and 255) / 255f, (p and 255) / 255f)
        }
        return out
    }

    private fun lin(c: Float) = if (c <= 0.04045f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    fun luminance(c: FloatArray) = 0.2126f * lin(c[0]) + 0.7152f * lin(c[1]) + 0.0722f * lin(c[2])
    fun contrast(a: Float, b: Float) = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)

    /** The weakest tint (from the usual one up to 0.92) that gives the glass's grey second line 4.5:1 over [ground] – Michelle
     *  11.11.: „Joongle“ in the mini player had 3.0:1 / 2.6:1; the grey (on glass 80 % of [text], see GreyOnGlass) is the hardest
     *  writing on the glass, so when it carries, the main line does too. Null if no tint gets there. */
    private fun needed(ground: FloatArray, glass: FloatArray, text: FloatArray, from: Float): Float? {
        var a = from
        while (a <= 0.921f) {
            val mixed = FloatArray(3) { a * glass[it] + (1 - a) * ground[it] }
            val grey = FloatArray(3) { GreyOnGlass * text[it] + (1 - GreyOnGlass) * mixed[it] }
            if (contrast(luminance(mixed), luminance(grey)) >= 4.5f) return a
            a += 0.02f
        }
        return null
    }

    /** Olaf 11.11.: the theme's kind of glass, only the tint as strong as the grey second line needs over the worst fifth. */
    fun tintFor(colours: List<FloatArray>, dark: Boolean): Float {
        if (colours.isEmpty()) return if (dark) 0.30f else 0.35f
        val sorted = colours.sortedBy { luminance(it) }
        val fifth = maxOf(1, sorted.size / 5)
        fun mean(l: List<FloatArray>) = FloatArray(3) { k -> l.sumOf { it[k].toDouble() }.toFloat() / l.size }
        return if (dark) needed(mean(sorted.takeLast(fifth)), floatArrayOf(0x2C / 255f, 0x2C / 255f, 0x2E / 255f), floatArrayOf(0xEB / 255f, 0xEB / 255f, 0xF5 / 255f), 0.30f) ?: 0.92f
        else needed(mean(sorted.take(fifth)), floatArrayOf(1f, 1f, 1f), floatArrayOf(0x3C / 255f, 0x3C / 255f, 0x43 / 255f), 0.35f) ?: 0.92f
    }

    /** Light or dark glass, and the tint – [current] wins a tie, so the bars don't flicker. */
    fun decide(colours: List<FloatArray>, current: Boolean): Pair<Boolean, Float> {
        if (colours.isEmpty()) return current to 0f
        val sorted = colours.sortedBy { luminance(it) }
        val fifth = maxOf(1, sorted.size / 5)
        fun mean(l: List<FloatArray>) = FloatArray(3) { k -> l.sumOf { it[k].toDouble() }.toFloat() / l.size }
        val darkest = mean(sorted.take(fifth)); val brightest = mean(sorted.takeLast(fifth))
        // Light glass carries black writing – its worst ground is the darkest fifth; dark glass white writing – the brightest.
        val light = needed(darkest, floatArrayOf(1f, 1f, 1f), floatArrayOf(0x3C / 255f, 0x3C / 255f, 0x43 / 255f), 0.35f)
        val dark = needed(brightest, floatArrayOf(0x2C / 255f, 0x2C / 255f, 0x2E / 255f), floatArrayOf(0xEB / 255f, 0xEB / 255f, 0xF5 / 255f), 0.30f)
        // Michelle 11.11. (194fe99a): dark → light came ~0.75 s late – dark glass still carried its writing over white and so it stayed.
        // Like iOS the ground decides: over a light ground light glass, over a dark one dark; only in between (a band, against
        // flicker) the current choice stays. The chosen kind takes the tint it needs; if it cannot get there, the other one.
        val ground = luminance(mean(colours))
        val wantDark = when { ground < 0.30f -> true; ground > 0.45f -> false; else -> current }
        val want = if (wantDark) dark else light
        val other = if (wantDark) light else dark
        return when {
            want != null -> wantDark to want
            other != null -> !wantDark to other
            else -> current to 0.92f
        }
    }
}

@Composable
fun chromePadding() = PaddingValues(bottom = LocalBottomChrome.current)

/** Liquid glass: the blurred background, a light tint, a thin bright rim and a soft shadow. */
@Composable
fun Modifier.glass(shape: Shape, elevation: Dp = 12.dp, blur: Boolean = true): Modifier {
    val ink = Ink
    val haze = LocalHaze.current
    val tint = if (ink.dark) Color(0xFF2C2C2E).copy(alpha = 0.55f) else Color.White.copy(alpha = 0.62f)
    val rim = Brush.verticalGradient(if (ink.dark) listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.05f))
        else listOf(Color.White.copy(alpha = 0.9f), Color.Black.copy(alpha = 0.06f)))
    val liquid = LocalLiGlas.current
    if (liquid != null && blur) {
        // Kyant's glass brings its own shadow, sheen and rim; the tint is lighter, the refraction shows through it.
        val strong = LocalGlassTint.current   // card e10b7a49: as strong as the writing on it needs (GlassTone), at least the usual
        val mix = LocalGlassMix.current.let { if (it < 0f) (if (ink.dark) 1f else 0f) else it }
        val light = androidx.compose.ui.graphics.lerp(Color.White.copy(alpha = maxOf(0.35f, strong)), Color(0xFF2C2C2E).copy(alpha = maxOf(0.30f, strong)), mix)
        return this.liGlasKyant(liquid, shape, li.material.LiGlasKyant.IOS27_KLEIN, light.toArgb()).clip(shape)
    }
    return this.shadow(elevation, shape, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.25f))
        .clip(shape)
        .then(if (haze != null && blur) Modifier.hazeEffect(haze, HazeStyle(backgroundColor = ink.background, tint = HazeTint(tint), blurRadius = 22.dp, noiseFactor = 0f))
              else Modifier.background(tint))
        .border(0.75.dp, rim, shape)
}

/** A round glass button (iOS 26's back button and toolbar buttons). */
@Composable
fun GlassCircle(symbol: Symbol, description: String, size: Dp = 44.dp, onClick: () -> Unit) {
    // Card a41ad630: Android draws the elevation shadow of a small circle as a polygon, and it showed through the
    // translucent glass as a pale octagon behind the symbol. So no elevation and no blur here – a soft round shadow
    // is painted by hand instead.
    Box(Modifier.size(size).drawBehind {
            drawCircle(Color.Black.copy(alpha = 0.05f), radius = this.size.minDimension / 2 + 1.5f.dp.toPx(), center = center.copy(y = center.y + 1.5f.dp.toPx()))
            drawCircle(Color.Black.copy(alpha = 0.025f), radius = this.size.minDimension / 2 + 3.dp.toPx(), center = center.copy(y = center.y + 2.5f.dp.toPx()))
        }.glass(CircleShape, 0.dp, blur = LocalLiGlas.current != null).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center) {
        SymbolIcon(symbol, Ink.label, size * 0.45f, weight = 2.4f)
    }
}

/** Card 230b252e (Michelle, HIG: „Zurück“ was a glass circle, „+“, „Bearbeiten“ and the gear stood bare beside the large
 *  title): every button at the top is glass in the Modern look – symbols as circles, words as a capsule; Classic as before. */
@Composable
fun TopSymbolButton(symbol: Symbol, description: String, onClick: () -> Unit) {
    if (LocalModern.current) GlassCircle(symbol, description, 40.dp, onClick)
    else Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) { SymbolIcon(symbol, Ink.tint, 24.dp, weight = 2.2f) }
}

@Composable
fun TopTextButton(text: String, bold: Boolean = false,
                  /** Card d2c41dcd (Olaf 12.11.: „Bearbeiten“ as glass of its own on the glass bar looked movable – „das müssen wir
                   *  anders lösen“): inside a [TopGroup] it is plain words, the group is the one glass capsule. */
                  inGroup: Boolean = false, onClick: () -> Unit) {
    if (inGroup) Box(Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center) { Label(text, 17f, if (bold) 600 else 500, if (LocalModern.current) Ink.label else Ink.tint) }
    else if (LocalModern.current) Box(Modifier.height(40.dp).drawBehind {
            drawRoundRect(Color.Black.copy(alpha = 0.05f), topLeft = androidx.compose.ui.geometry.Offset(0f, 1.5f.dp.toPx()), size = size,
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
        }.glass(RoundedCornerShape(20.dp), 0.dp, blur = LocalLiGlas.current != null).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 16.dp), contentAlignment = Alignment.Center) { Label(text, 17f, if (bold) 600 else 500, Ink.label) }
    else Label(text, 17f, if (bold) 600 else 400, Ink.tint, Modifier.padding(horizontal = 8.dp).clickable(role = Role.Button, onClick = onClick))
}

/** Michelle 12.11. (Apple-Music abgleich, gap 2): like Music, a swipe across the mini player's title goes to the next title
 *  (to the left) or the one before (to the right); the words follow the finger. TalkBack gets the same as two actions. */
@Composable
fun Modifier.swipeTitles(playback: Playback): Modifier {
    val shift = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val far = with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.toPx() }
    return this.graphicsLayer { translationX = shift.value; alpha = 1f - (kotlin.math.abs(shift.value) / (far * 3)).coerceIn(0f, 0.6f) }
        .pointerInput(playback) {
            detectHorizontalDragGestures(
                onDragEnd = {
                    val dx = shift.value
                    if (dx < -far) playback.next() else if (dx > far) playback.previousTitle()
                    scope.launch { shift.animateTo(0f) }
                },
                onDragCancel = { scope.launch { shift.animateTo(0f) } }) { change, amount ->
                change.consume(); scope.launch { shift.snapTo(shift.value + amount) }
            }
        }
        .semantics { customActions = listOf(
            androidx.compose.ui.semantics.CustomAccessibilityAction(tr("Nächster Titel")) { playback.next(); true },
            androidx.compose.ui.semantics.CustomAccessibilityAction(tr("Vorheriger Titel")) { playback.previousTitle(); true }) }
}

/** Card d2c41dcd: the buttons top right of a page as ONE glass capsule (like the grouped bar buttons of iOS 26) – words and
 *  symbols side by side, nothing that looks like a loose piece of glass. Classic look: just the row. */
/** Inside the glass capsule at the top (TopGroup, „Modern“): symbols take the writing's colour – also the ↓ that is red elsewhere. */
val LocalOnGlassCapsule = androidx.compose.runtime.staticCompositionLocalOf { false }
/** Set by the NavBar around its trailing part, which is a glass capsule already. */
val LocalInBarGlass = androidx.compose.runtime.staticCompositionLocalOf { false }

@Composable
fun TopGroup(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    // Michelle 12.11. (picture on cfbba4ad): inside the NavBar's own glass capsule a second one lay behind it – wider, grey, outside
    // the outline. There the group is only a row; the symbols still take the writing's colour.
    if (LocalModern.current && LocalInBarGlass.current) androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
        val ink = Ink
        androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides ink.copy(tint = ink.label), LocalOnGlassCapsule provides true) { content() }
    }
    else if (LocalModern.current) androidx.compose.foundation.layout.Row(Modifier.height(44.dp).drawBehind {
            drawRoundRect(Color.Black.copy(alpha = 0.05f), topLeft = androidx.compose.ui.geometry.Offset(0f, 1.5f.dp.toPx()), size = size,
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
        }.glass(RoundedCornerShape(22.dp), 0.dp, blur = LocalLiGlas.current != null).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        // Michelle 12.11.: the red ↓ in the glass capsule vanished on a red cover – like iOS 27 the symbols on the glass take the
        // writing's colour, not the accent.
        val ink = Ink
        androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides ink.copy(tint = ink.label), LocalOnGlassCapsule provides true) { content() }
    }
    else androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically, content = content)
}

/** Card cfbba4ad (Apple Music, point 7): ★ of an album, playlist or artist at the top of its page – on the server, at once on screen.
 *  Only where the server keeps it (Emby/Jellyfin all three, Subsonic/Navidrome albums and artists). */
@Composable
fun FavoriteStar(state: AppState, server: MusicServer, kind: ItemKind, id: String) {
    val can = server.kind == ServerKind.Emby || server.kind == ServerKind.Jellyfin || (server.kind == ServerKind.Navidrome && kind != ItemKind.Playlist)
    if (!can || id.isEmpty()) return
    androidx.compose.runtime.LaunchedEffect(server) { state.playback.loadFavoriteItems(server) }
    val on = state.playback.isFavoriteItem(id)
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button) { state.playback.toggleFavoriteItem(server, kind, id) }
        .semantics { contentDescription = if (on) tr("Aus Favoriten entfernen") else tr("Favorit") }, contentAlignment = Alignment.Center) {
        SymbolIcon(Symbol.Star, Ink.tint, 22.dp, filled = on)
    }
}

/** „Nur Favoriten“ at the top of a list (Interpreten, Playlists): ★ filled while it filters. */
@Composable
fun FavoritesFilter(on: Boolean, onToggle: () -> Unit) {
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Switch, onClick = onToggle)
        .semantics { contentDescription = tr("Nur Favoriten"); stateDescription = if (on) tr("An") else tr("Aus") }, contentAlignment = Alignment.Center) {
        SymbolIcon(Symbol.Star, Ink.tint, 22.dp, filled = on)
    }
}

/** Bottom of the "Modern" look: the mini player as a glass capsule, below it the tab bar as a glass pill and Search as its own
 *  glass circle beside it – like Music in iOS 26. Scrolling down shrinks it (card 100fe1a1, Olaf: „weich schrumpfen“): one
 *  progress value runs from 0 (full) to 1 (small) on a spring without overshoot, and everything follows it – the pill narrows
 *  into the circle of the current tab while its labels fade out and the tab's symbol fades in, the mini player glides down
 *  into the row between that circle and Search, Search gets a little smaller. Nothing is swapped from one frame to the next. */
@Composable
fun ModernChrome(state: AppState, server: MusicServer, modifier: Modifier = Modifier) {
    val ink = Ink
    val playback = state.playback
    val small = state.chromeSmall
    val p by animateFloatAsState(if (small) 1f else 0f, spring(dampingRatio = 1f, stiffness = 380f), label = "chrome")
    val track = playback.current
    val search = state.tab == Tab.Search
    BoxWithConstraints(modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(start = 16.dp, end = 16.dp, bottom = 6.dp)) {
        val w = maxWidth
        val mini = if (track != null) 56.dp + 10.dp else 0.dp
        val rowH = lerp(62.dp, 56.dp, p)
        val rowY = lerp(mini, 0.dp, p)
        val searchSize = rowH
        // The pill keeps its left edge and narrows into the tab circle (in Search there is no circle: it narrows away and fades).
        val pillW = lerp(w - 62.dp - 12.dp, if (search) 0.dp else 56.dp, p)
        val pillAlpha = if (search) 1f - p else 1f
        // Small: the mini player sits between the circle and Search.
        val miniX = lerp(0.dp, if (search) 0.dp else 66.dp, p)
        val miniW = lerp(w, w - searchSize - 10.dp - miniX, p)
        Box(Modifier.fillMaxWidth().height(rowY + rowH)) {
            if (track != null) MiniCapsule(state, server, track, p,
                Modifier.offset(x = miniX).width(miniW).tourAnchor("miniplayer"))
            if (pillW > 0.5.dp) Box(Modifier.offset(y = rowY).width(pillW).height(rowH).graphicsLayer { alpha = pillAlpha }
                .glass(RoundedCornerShape(rowH / 2))) {
                // Full: the three tabs. They fade out over the first half of the way, so they never squeeze visibly.
                val tabsAlpha = (1f - 2f * p).coerceIn(0f, 1f)
                if (tabsAlpha > 0f) Row(Modifier.requiredWidth(w - 62.dp - 12.dp).fillMaxHeight().padding(4.dp)
                    .graphicsLayer { alpha = tabsAlpha }.then(if (small) Modifier.clearAndSetSemantics {} else Modifier),
                    horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    state.tabs().filter { it != Tab.Search }.forEach { tab -> ModernTab(state, tab, Modifier.weight(1f).tourAnchor(tab.anchor)) }
                }
                // Small: only the current tab as a circle; a tap brings the whole bar back.
                val iconAlpha = (2f * p - 1f).coerceIn(0f, 1f)
                if (small && !search) Box(Modifier.fillMaxSize().graphicsLayer { alpha = iconAlpha }.clickable(role = Role.Button) { state.chromeSmall = false }
                    .semantics { contentDescription = tr("{label} – Leiste zeigen", "label" to state.tab.label) }, contentAlignment = Alignment.Center) {
                    SymbolIcon(state.tab.symbol, ink.tint, 24.dp, filled = true)
                }
            }
            // Search sits apart, a circle of its own (iOS 26).
            Box(Modifier.offset(x = w - searchSize, y = rowY).size(searchSize).tourAnchor("suchen").glass(CircleShape)
                .clickable(role = Role.Tab) { select(state, Tab.Search) }
                .semantics { contentDescription = Tab.Search.label }, contentAlignment = Alignment.Center) {
                SymbolIcon(Symbol.Search, if (search) ink.tint else ink.label, 26.dp, weight = 2.2f)
            }
        }
    }
}

/** The mini player as a glass capsule: art, title and artist, play/pause, next; a tap opens Now Playing. */
@Composable
private fun MiniCapsule(state: AppState, server: MusicServer, track: Track, p: Float, modifier: Modifier) {
    val ink = Ink
    val playback = state.playback
    Row(modifier.height(56.dp).glass(RoundedCornerShape(28.dp))
        .clickable(onClickLabel = tr("Wiedergabe öffnen")) { state.nowPlaying = true }.padding(start = 8.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Cover(server.cover(track, 120), Modifier.size(40.dp), 20.dp)
        Column(Modifier.weight(1f).swipeTitles(playback).padding(horizontal = 10.dp)) {
            Label(track.title, 15f, 600)
            val why = loadingReason(playback, track)
            Label(why ?: secondLine(playback, track), 13f, color = if (why != null) Red else ink.secondary)
        }
        PlayOrLoading(playback, ink.label, 44.dp, 20.dp) {
        Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { playback.toggle() }
            .semantics { contentDescription = if (playback.playing) tr("Pause") else tr("Wiedergabe") }, contentAlignment = Alignment.Center) {
            SymbolIcon(if (playback.playing) Symbol.Pause else Symbol.Play, ink.label, 22.dp, filled = true)
        }
        }
        // "Next" makes room as the bar shrinks: it narrows and fades with the same progress.
        if (p < 1f && !playback.live) Box(Modifier.width(lerp(44.dp, 0.dp, p)).height(44.dp).graphicsLayer { alpha = 1f - p }.clip(CircleShape)
            // Card c16e4957: 15 s ahead for a podcast episode or audio book.
            .then(if (state.chromeSmall) Modifier.clearAndSetSemantics {} else Modifier.clickable(role = Role.Button) { if (playback.spoken) playback.jump(true) else playback.next() }
                .semantics { contentDescription = if (playback.spoken) tr("{n} Sekunden vor", "n" to playback.skipForward) else tr("Nächster Titel") }), contentAlignment = Alignment.Center) {
            if (playback.spoken) JumpIcon(false, playback.skipForward, ink.label, 24.dp) else SymbolIcon(Symbol.Forward, ink.label, 24.dp, filled = true)
        }
    }
}

@Composable
private fun ModernTab(state: AppState, tab: Tab, modifier: Modifier) {
    val ink = Ink
    val on = tab == state.tab
    // Card 3110c2da: labels at their own size; with a large font, holding a tab shows it big (Large Content Viewer).
    var large by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (large) LargeContent(tab.symbol, tab.label)
    Column(modifier.height(54.dp).clip(RoundedCornerShape(27.dp))
        .background(if (on) (if (ink.dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.06f)) else Color.Transparent)
        .tabItem(tab.label, on, { large = it }) { select(state, tab) },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        // Michelle 11.11. (e10b7a49): the chosen tab's red on the light glass's selection had 2.2:1 – on light glass a deeper red
        // (#B8003A, about 5:1 on light grey), on dark glass LiDio's own (13.6:1 measured).
        // … and on dark glass (Michelle: „Start“ #FF375F on the selection ~(88,74,68) had 2.4:1) a lighter pink, #FFA3B5 (~4.7:1).
        val chosen = LocalGlassMix.current.let { m -> if (m < 0f) (if (ink.dark) Color(0xFFFFA3B5) else Color(0xFFB8003A))
            else androidx.compose.ui.graphics.lerp(Color(0xFFB8003A), Color(0xFFFFA3B5), m) }
        SymbolIcon(tab.symbol, if (on) chosen else ink.label, 24.dp, filled = on)
        UnscaledText { Label(tab.label, 10f, 600, if (on) chosen else ink.label, Modifier.padding(top = 2.dp)) }
    }
}

/** Tapping the tab you're on goes back to its start (iOS). */
fun select(state: AppState, tab: Tab) { if (tab == state.tab) state.stacks.remove(tab) else state.tab = tab }

/** The height the floating bars need (without the system's navigation bar, which ModernChrome adds itself). */
fun chromeHeight(playing: Boolean): Dp = 62.dp + 6.dp + 16.dp + if (playing) 66.dp else 0.dp
