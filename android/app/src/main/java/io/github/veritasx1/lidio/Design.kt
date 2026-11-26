package io.github.veritasx1.lidio

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import io.github.veritasx1.lidio.i18n.tr

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.composed
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.widthIn

/** Apple's system colours (iOS), light and dark – LiDio's tint is systemPink, the colour of music on the iPhone. */
data class Palette(
    val dark: Boolean,
    val background: Color, val grouped: Color, val card: Color, val elevated: Color,
    val label: Color, val secondary: Color, val tertiary: Color, val separator: Color, val fill: Color,
    val tint: Color, val bar: Color,
)

val LightPalette = Palette(false, Color.White, Color(0xFFF2F2F7), Color.White, Color(0xFFF2F2F7),
    Color.Black, Color(0x993C3C43), Color(0x4D3C3C43), Color(0x4A3C3C43), Color(0x33787880),
    Color(0xFFFF2D55), Color(0xF2F9F9F9))
val DarkPalette = Palette(true, Color.Black, Color.Black, Color(0xFF1C1C1E), Color(0xFF2C2C2E),
    Color.White, Color(0x99EBEBF5), Color(0x4DEBEBF5), Color(0x99545458), Color(0x5C787880),
    Color(0xFFFF375F), Color(0xF2161616))

val LocalPalette = staticCompositionLocalOf { LightPalette }
/** The app's own light/dark palette, also on a cover-coloured page – menus and sheets use it (card 6a4d3294, HIG: the same action
 *  the same colour everywhere; in Jetzt läuft „Neues Mixtape …“ was red, on a dark playlist page white). */
val LocalBasePalette = staticCompositionLocalOf { LightPalette }
val Ink: Palette @Composable get() = LocalPalette.current

@Composable
fun LiDioTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    // Card a8fcbf19: the activity keeps running when the phone switches light ↔ dark (configChanges uiMode), so the bar icons
    // follow the theme here on every change – enableEdgeToEdge() only set them once at the start. On a cover page they stay white.
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    val covered = StatusBar.covers
    androidx.compose.runtime.SideEffect {
        activity?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, it.decorView) }?.run {
            isAppearanceLightStatusBars = !dark && covered == 0
            isAppearanceLightNavigationBars = !dark
        }
    }
    val base = if (dark) DarkPalette else LightPalette
    CompositionLocalProvider(LocalPalette provides base, LocalBasePalette provides base, content = content)
}

/** How many cover-coloured pages are open – while one is, the status bar writes white. */
object StatusBar {
    var covers by androidx.compose.runtime.mutableIntStateOf(0)
}

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val Inter = FontFamily(listOf(400, 500, 600, 700, 800).map { weight ->
    Font(R.font.inter, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
})

/** The HIG text styles: Large Title 34, Title 2 22, Headline 17 semibold, Body 17, Subheadline 15, Footnote 13, Caption 12. */
fun style(size: Float, weight: Int = 400, color: Color = Color.Unspecified, tabular: Boolean = false) = TextStyle(
    fontFamily = Inter, fontSize = size.sp, fontWeight = FontWeight(weight), color = color,
    fontFeatureSettings = if (tabular) "tnum" else null, letterSpacing = if (size >= 28) (-0.6).sp else if (size >= 20) (-0.3).sp else (-0.1).sp)

/** Olaf 06.10.2026: white text on a picture gets lost on light covers – a soft dark shadow under it, wherever text lies on art. */
val OnArt = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.75f), androidx.compose.ui.geometry.Offset(0f, 1.5f), 6f)

@Composable
fun Label(text: String, size: Float = 17f, weight: Int = 400, color: Color = Ink.label, modifier: Modifier = Modifier,
          lines: Int = 1, tabular: Boolean = false, align: androidx.compose.ui.text.style.TextAlign? = null,
          shadow: androidx.compose.ui.graphics.Shadow? = null, onOverflow: ((Boolean) -> Unit)? = null) {
    // Michelle 6a4d3294 (200 % Schrift): a word too long for its line was cut anywhere ("Visu|alisierung", "…" alone) – where
    // there is more than one line, words are hyphenated as in the language (Android's hyphenator).
    BasicText(text, modifier, style = style(size, weight, color, tabular).let { if (align != null) it.copy(textAlign = align) else it }
        .let { if (shadow != null) it.copy(shadow = shadow) else it }
        .let { if (lines > 1) it.copy(hyphens = androidx.compose.ui.text.style.Hyphens.Auto, lineBreak = androidx.compose.ui.text.style.LineBreak.Paragraph) else it },
        maxLines = lines, overflow = TextOverflow.Ellipsis, onTextLayout = { r -> onOverflow?.invoke(r.hasVisualOverflow) })
}

/** A row in an iOS list: optional leading view, title (and subtitle), trailing view; hairline below from the text on. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ListRow(title: String, subtitle: String? = null, onClick: (() -> Unit)? = null, leading: (@Composable () -> Unit)? = null,
            trailing: (@Composable () -> Unit)? = null, titleColor: Color = Ink.label, separator: Boolean = true, height: Dp = 44.dp,
            inset: Dp = 16.dp, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, subtitleSymbol: Symbol? = null,
            /** Card 0aaed7d3: menu rows break into a second line like iOS instead of being cut off ("Zum Mixtape hinzufüg…"). */
            titleLines: Int = 1,
            /** Card 5f02495f (Michelle, 200 %): what stands at the end in normal sizes goes under the title in very large ones. */
            below: (@Composable () -> Unit)? = null,
            /** Card cb121663 (Olaf: titles cut off too much): small things in front of the subtitle, like Apple Music's "E". */
            subtitlePrefix: (@Composable () -> Unit)? = null) {
    val ink = Ink
    Row(modifier.fillMaxWidth().then(if (onClick != null) Modifier.combinedClickable(role = Role.Button, onClick = onClick,
            onLongClick = onLongClick, onLongClickLabel = if (onLongClick != null) tr("Mehr") else null) else Modifier)
        .padding(start = inset), verticalAlignment = Alignment.CenterVertically) {
        leading?.let { it(); Box(Modifier.width(12.dp)) }
        Box(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth().padding(end = 16.dp).padding(vertical = 6.dp)
                // Michelle 11.11. (card f33cfee4, 200 %): a fixed height cut the subtitle („Mixtape“) in half – the row keeps its height
                // as a minimum and grows with the text, like iOS with Dynamic Type.
                .heightIn(min = height - 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).then(if (titleLines > 1 && trailing != null) Modifier.padding(end = 8.dp) else Modifier)) {
                    // The "…" of a menu entry stays with its last word when the line breaks.
                    Label(if (titleLines > 1) title.replace(" …", "\u00A0…") else title, color = titleColor, lines = titleLines)
                    if (subtitlePrefix != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        subtitlePrefix(); subtitle?.let { Box(Modifier.width(5.dp)); Label(it, 13f, color = ink.secondary) }
                    } else subtitle?.let {
                        if (subtitleSymbol == null) Label(it, 13f, color = ink.secondary)
                        else Row(verticalAlignment = Alignment.CenterVertically) {
                            SymbolIcon(subtitleSymbol, ink.secondary, 14.dp); Box(Modifier.width(4.dp)); Label(it, 13f, color = ink.secondary)
                        }
                    }
                    below?.invoke()
                }
                trailing?.invoke()
            }
            if (separator) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(0.5.dp).background(ink.separator))
        }
    }
}

@Composable
fun Chevron() = SymbolIcon(Symbol.ChevronRight, Ink.tertiary, 14.dp, weight = 2.2f)

/** iOS slider: thin track, filled part in `fill`, round thumb (or no thumb, like the Now Playing scrubber).
 *
 *  Card 437eb092 (the volume boost, Olaf's variant C): with `top` above 1 the value runs 0…top; a mark at 1 (100 %) and red from
 *  there show where overdriving can begin, the red part glows while `clipping`, the value shows in % while it moves, and it
 *  holds at 100 % for a moment with a tick one feels. */
@Composable
fun IosSlider(value: Float, onChange: (Float) -> Unit, description: String, modifier: Modifier = Modifier, fill: Color = Ink.label,
              track: Color = Ink.fill, thumb: Boolean = true, onRelease: () -> Unit = {}, top: Float = 1f, clipping: Boolean = false) {
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val release by rememberUpdatedState(onRelease)
    val end by rememberUpdatedState(top)
    val boost = top > 1f
    val view = androidx.compose.ui.platform.LocalView.current
    var moving by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val hold = androidx.compose.runtime.remember { longArrayOf(0L) }
    // The fraction along the track → the value; over the mark it holds at 1 for a quarter second, with a tick.
    fun to(f: Float) {
        var v = f.coerceIn(0f, 1f) * end
        if (end > 1f) {
            val now = android.os.SystemClock.uptimeMillis()
            if ((current < 1f && v >= 1f) || (current > 1f && v <= 1f)) {
                if (kotlin.math.abs(v - 1f) <= 0.08f) hold[0] = now + 250
                view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            }
            if (now < hold[0] && kotlin.math.abs(v - 1f) <= 0.08f) v = 1f
        }
        change(v)
    }
    val glow by androidx.compose.animation.core.animateFloatAsState(if (clipping && boost) 1f else 0f,
        androidx.compose.animation.core.tween(if (clipping) 80 else 300), label = "glow")
    Box(modifier.fillMaxWidth().height(if (thumb) 44.dp else 28.dp)
        .semantics {
            contentDescription = description
            progressBarRangeInfo = ProgressBarRangeInfo(current, 0f..end)
            setProgress { target -> change(target.coerceIn(0f, end)); release(); true }
        }
        .pointerInput(Unit) { detectTapGestures { to(it.x / size.width); release() } }
        .pointerInput(Unit) {
            detectDragGestures(onDragStart = { moving = true }, onDragEnd = { moving = false; release() }, onDragCancel = { moving = false; release() }) { pointer, _ ->
                pointer.consume(); to(pointer.position.x / size.width)
            }
        }) {
        Canvas(Modifier.fillMaxWidth().height(if (thumb) 44.dp else 28.dp)) {
            val knob = if (thumb) 13.dp.toPx() else 0f
            val y = size.height / 2
            val left = knob; val right = size.width - knob
            val x = left + (right - left) * (current / top).coerceIn(0f, 1f)
            val h = if (thumb) 4.dp.toPx() else 7.dp.toPx()
            drawRoundRect(track, Offset(left, y - h / 2), Size(right - left, h), CornerRadius(h / 2))
            if (boost) {
                val mark = left + (right - left) / top
                val red = androidx.compose.ui.graphics.lerp(BoostRed, ClipRed, glow)
                if (glow > 0f && x > mark) for (i in 1..4) {
                    val g = i * 2.dp.toPx()
                    drawRoundRect(ClipRed.copy(alpha = 0.18f * glow), Offset(mark - g, y - h / 2 - g), Size(x - mark + 2 * g, h + 2 * g), CornerRadius(h / 2 + g))
                }
                // Zone and red part stay inside the track's round ends.
                clipPath(androidx.compose.ui.graphics.Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(left, y - h / 2, right, y + h / 2, CornerRadius(h / 2))) }) {
                    drawRect(BoostRed.copy(alpha = 0.32f), Offset(mark, y - h / 2), Size(right - mark, h))
                    drawRoundRect(fill, Offset(left, y - h / 2), Size((minOf(x, mark) - left).coerceAtLeast(0f), h), CornerRadius(h / 2))
                    if (x > mark) drawRect(red, Offset(mark, y - h / 2), Size(x - mark, h))
                }
                drawRect(fill.copy(alpha = 0.85f), Offset(mark - 1.dp.toPx(), y - 8.5.dp.toPx()), Size(2.dp.toPx(), 17.dp.toPx()))
            } else drawRoundRect(fill, Offset(left, y - h / 2), Size((x - left).coerceAtLeast(0f), h), CornerRadius(h / 2))
            if (thumb) {
                drawCircle(Color(0x26000000), knob + 1.dp.toPx(), Offset(x, y + 1.5.dp.toPx()))
                drawCircle(Color.White, knob, Offset(x, y))
            }
        }
        if (boost) {
            // "100 %" under the mark, and the value over the thumb while it moves.
            BoxWithConstraints(Modifier.matchParentSize()) {
                val knob = if (thumb) 13.dp else 0.dp
                val span = maxWidth - knob * 2
                Label("100 %", 10f, color = fill.copy(alpha = 0.55f), modifier = Modifier.align(Alignment.CenterStart)
                    .offset(x = knob + span / top - 12.dp, y = 14.dp))
                if (moving) {
                    val over = current > 1f
                    Label("${kotlin.math.round(current * 100).toInt()} %", 12f, 600, if (over) Color(0xFF2A0B0B) else Color.White, tabular = true,
                        modifier = Modifier.align(Alignment.CenterStart).offset(x = knob + span * (current / top) - 20.dp, y = (-22).dp)
                            .clip(RoundedCornerShape(6.dp)).background(if (over) BoostRed else Color(0x73000000)).padding(horizontal = 6.dp, vertical = 1.dp))
                }
            }
        }
    }
}

/** The boost's red (past 100 %) and the red of real overdriving – the glow (card 437eb092, Olaf's preview). */
val BoostRed = Color(0xFFFF6B6B)
val ClipRed = Color(0xFFFF3B30)

/** iOS segmented control. */
@Composable
fun Segmented(labels: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val ink = Ink
    // Michelle 11.11. (card 7efa5c90): TalkBack never heard which one is chosen – selectable in a group says „ausgewählt“, „1 von 3“.
    Row(modifier.clip(RoundedCornerShape(9.dp)).background(ink.fill).padding(2.dp).selectableGroup()) {
        labels.forEachIndexed { index, label ->
            Box(Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                .background(if (index == selected) (if (ink.dark) Color(0xFF636366) else Color.White) else Color.Transparent)
                .selectable(selected = index == selected, role = Role.Tab) { onSelect(index) }.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                Label(label, 13f, if (index == selected) 600 else 500)
            }
        }
    }
}

/** iOS switch: green when on. */
@Composable
fun IosSwitch(on: Boolean, description: String, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    // Card 492deb31 (Michelle: "aus" in the dark sheet a nearly white area without a knob): iOS's off track is an opaque grey
    // (light #E9E9EA, dark #39393D) and the knob carries a small shadow, so it stands out on any ground.
    val off = if (Ink.dark) Color(0xFF39393D) else Color(0xFFE9E9EA)
    Box(Modifier.size(51.dp, 31.dp).clip(RoundedCornerShape(50)).background(if (on) Color(0xFF34C759) else off)
        // Card dec75df3: toggleable, so TalkBack hears "an"/"aus" (checkable/checked) – it looks as before.
        .toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange).semantics { contentDescription = description }
        .padding(2.dp), contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(Modifier.size(27.dp).shadow(2.dp, RoundedCornerShape(50)).background(Color.White, RoundedCornerShape(50)))
    }
}

/** Apple Music's capsule buttons under an album ("Wiedergabe", "Zufall"): grey fill, tint text and symbol. */
@Composable
fun Capsule(symbol: Symbol, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val ink = Ink
    // Michelle 11.11.: with nothing to play (an empty playlist) the capsule is greyed and does nothing, like Music.
    val colour = if (enabled) ink.tint else ink.tertiary
    Row(modifier.clip(RoundedCornerShape(10.dp)).background(ink.fill.copy(alpha = if (ink.dark) 0.36f else 0.12f))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 13.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically) {
        SymbolIcon(symbol, colour, 18.dp, filled = true)
        Box(Modifier.width(6.dp))
        Label(label, 17f, 600, colour)
    }
}

@Composable
fun SectionHeader(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(text, 22f, 700, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) Label(action, 17f, 400, Ink.tint, Modifier.clickable(role = Role.Button, onClick = onAction))
    }
}

/** Card aaafe677: under Robolectric an endless animation keeps Compose from ever being idle (AppNotIdle after 60 s, a few tests
 *  each run on Mike, a different few each time) – there the turning indicators stand still. On a device they turn as before. */
val UnderTest: Boolean = android.os.Build.FINGERPRINT == "robolectric"

/** Card 567ef35c: Apple's activity indicator (UIActivityIndicatorView) – eight spokes, the bright one going round in steps.
 *  Shown from the tap on an internet title until its first sound; read out as "Wird geladen". */
@Composable
fun ActivityIndicator(color: Color, size: androidx.compose.ui.unit.Dp = 20.dp, modifier: Modifier = Modifier) {
    val step = if (UnderTest) androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
        else androidx.compose.animation.core.rememberInfiniteTransition(label = "Aktivität").animateFloat(0f, 8f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(800, easing = androidx.compose.animation.core.LinearEasing)),
        label = "Schritt")
    val label = tr("Wird geladen")
    Canvas(modifier.size(size).semantics { contentDescription = label; progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
        val r = this.size.minDimension / 2
        val w = r * 0.2f
        val head = step.value.toInt() % 8
        for (i in 0 until 8) {
            val age = (head - i + 8) % 8
            rotate(i * 45f, center) {
                drawLine(color.copy(alpha = (1f - age * 0.11f).coerceAtLeast(0.25f)), Offset(center.x, center.y - r * 0.48f),
                    Offset(center.x, center.y - r + w / 2), w, androidx.compose.ui.graphics.StrokeCap.Round)
            }
        }
    }
}

/** An empty page like iOS's ContentUnavailableView (Michelle 11.11., card 77d30692 on Ubuntu): a big symbol, a heading and how
 *  something gets here – not a grey line alone. TalkBack reads it as one heading with its text. */
@Composable
fun EmptyState(symbol: Symbol, title: String, text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 48.dp, bottom = 24.dp)
        .semantics(mergeDescendants = true) { heading() }, horizontalAlignment = Alignment.CenterHorizontally) {
        SymbolIcon(symbol, Ink.tertiary, 56.dp, weight = 1.5f)
        Label(title, 22f, 700, Ink.label, Modifier.padding(top = 14.dp), lines = 2, align = androidx.compose.ui.text.style.TextAlign.Center)
        Label(text, 15f, color = Ink.secondary, modifier = Modifier.padding(top = 6.dp), lines = 4,
            align = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Card 3110c2da (Michelle, 200 %: „Media..“, „Podca..“): a tab bar's labels keep their size whatever the system's font size
 *  (as on iOS); the large content viewer below shows them big instead. */
@Composable
fun UnscaledText(content: @Composable () -> Unit) {
    val d = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 1f), content = content)
}

/** Card 3110c2da: a tab – a tap chooses it; with a large system font (from 130 %) holding it shows its symbol and name big in
 *  the middle of the screen until let go (iOS' Large Content Viewer). TalkBack hears a tab with its name, chosen or not. */
fun Modifier.tabItem(label: String, chosen: Boolean, onLarge: (Boolean) -> Unit, onSelect: () -> Unit): Modifier = composed {
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f
    val select by androidx.compose.runtime.rememberUpdatedState(onSelect)
    this.pointerInput(large) {
        var shown = false
        detectTapGestures(
            // Michelle 26.11. (iOS): letting go on the tab after the large view chooses it.
            onPress = { shown = false; val up = tryAwaitRelease(); if (shown) { onLarge(false); if (up) select() } },
            onLongPress = { if (large) { shown = true; onLarge(true) } },
            onTap = { select() })
    }.semantics(mergeDescendants = true) {
        role = Role.Tab; selected = chosen; contentDescription = label
        onClick(label = label) { select(); true }
    }
}

/** Card 3110c2da: the large content viewer – symbol and name, big, in a rounded panel in the middle of the screen. */
@Composable
fun LargeContent(symbol: Symbol, label: String) {
    val ink = Ink
    androidx.compose.ui.window.Popup(alignment = Alignment.Center) {
        Column(Modifier.clip(RoundedCornerShape(20.dp)).background(if (ink.dark) Color(0xFF2C2C2E) else Color(0xFFF2F2F7)).padding(28.dp)
            .widthIn(min = 180.dp).clearAndSetSemantics { }, horizontalAlignment = Alignment.CenterHorizontally) {
            SymbolIcon(symbol, ink.label, 64.dp)
            Label(label, 20f, 600, ink.label, Modifier.padding(top = 10.dp), lines = 2, align = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}
