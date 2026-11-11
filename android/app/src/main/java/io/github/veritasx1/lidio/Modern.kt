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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
        val light = if (ink.dark) Color(0xFF2C2C2E).copy(alpha = 0.30f) else Color.White.copy(alpha = 0.35f)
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
                    Tab.entries.filter { it != Tab.Search }.forEach { tab -> ModernTab(state, tab, Modifier.weight(1f).tourAnchor(when (tab) { Tab.Start -> "start"; Tab.New -> "neu"; else -> "mediathek" })) }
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
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Label(track.title, 15f, 600)
            val why = loadingReason(playback, track)
            Label(why ?: track.artist, 13f, color = if (why != null) Red else ink.secondary)
        }
        PlayOrLoading(playback, ink.label, 44.dp, 20.dp) {
        Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { playback.toggle() }
            .semantics { contentDescription = if (playback.playing) tr("Pause") else tr("Wiedergabe") }, contentAlignment = Alignment.Center) {
            SymbolIcon(if (playback.playing) Symbol.Pause else Symbol.Play, ink.label, 22.dp, filled = true)
        }
        }
        // "Next" makes room as the bar shrinks: it narrows and fades with the same progress.
        if (p < 1f) Box(Modifier.width(lerp(44.dp, 0.dp, p)).height(44.dp).graphicsLayer { alpha = 1f - p }.clip(CircleShape)
            .then(if (state.chromeSmall) Modifier.clearAndSetSemantics {} else Modifier.clickable(role = Role.Button) { playback.next() }
                .semantics { contentDescription = tr("Nächster Titel") }), contentAlignment = Alignment.Center) {
            SymbolIcon(Symbol.Forward, ink.label, 24.dp, filled = true)
        }
    }
}

@Composable
private fun ModernTab(state: AppState, tab: Tab, modifier: Modifier) {
    val ink = Ink
    val on = tab == state.tab
    Column(modifier.height(54.dp).clip(RoundedCornerShape(27.dp))
        .background(if (on) (if (ink.dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.06f)) else Color.Transparent)
        .clickable(role = Role.Tab) { select(state, tab) }.semantics { contentDescription = tab.label },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        SymbolIcon(tab.symbol, if (on) ink.tint else ink.label, 24.dp, filled = on)
        Label(tab.label, 10f, 600, if (on) ink.tint else ink.label, Modifier.padding(top = 2.dp))
    }
}

/** Tapping the tab you're on goes back to its start (iOS). */
fun select(state: AppState, tab: Tab) { if (tab == state.tab) state.stacks.remove(tab) else state.tab = tab }

/** The height the floating bars need (without the system's navigation bar, which ModernChrome adds itself). */
fun chromeHeight(playing: Boolean): Dp = 62.dp + 6.dp + 16.dp + if (playing) 66.dp else 0.dp
