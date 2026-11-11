package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** LiDio's red – the app's own tint (systemPink), also on a cover-coloured page where Ink.tint turns white (Michelle 11.11.:
 *  ↓ and "Alle laden" were white there; Olaf wants them "rot wie bei den anderen Symbolen"). */
val LiRed: Color @Composable get() = LocalBasePalette.current.tint

/** Where a title is, as far as LiDio knows without asking anybody (card 5f02495f): yes, no, or not looked at. */
enum class Have { Yes, No, Unknown }

/** One place of the three. [loading]: a download to this place is running (null = no; NaN = waiting, without a number yet). */
class Place(val have: Have, val loading: Float? = null, val onTap: (() -> Unit)? = null, val tapLabel: String? = null)

/** Olaf 11.11.2026 (card 5f02495f): always three symbols in a title's row – phone · server · internet. What is there is red,
 *  what is not grey. A tap on a grey one loads it there; while it loads, its ring stands in the symbol's place. The row says it
 *  in words too, not only by colour. [web] null: no internet symbol at all (LiDio öffentlich has no internet source). */
@Composable
fun PlaceSymbols(phone: Place, server: Place, web: Place?, modifier: Modifier = Modifier,
                 /** Card cb121663: small, in front of the artist line – the title keeps its room. The grey phone stays easy to hit:
                  *  Compose widens a small button's touch area to 48 dp by itself. */
                 compact: Boolean = false) {
    val red = LiRed
    val grey = Ink.tertiary
    // Michelle 11.11. (200 %): the symbols grow with the text, like SF Symbols with Dynamic Type – up to twice the size.
    val grow = if (compact) 12f / 14f else androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 2f)
    // Michelle 11.11.: in the artist line the 48 dp Compose gives a small button (all round) reached up into the title – a tap on
    // the title's lower left loaded instead of playing. Small, the grey phone's area is laid out by hand below (48 × 30 dp, from just
    // above the symbol downwards); Compose must not widen it again.
    val base = androidx.compose.ui.platform.LocalViewConfiguration.current
    val config = if (!compact) base else remember(base) { object : androidx.compose.ui.platform.ViewConfiguration by base {
        override val minimumTouchTargetSize = TapArea } }
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalViewConfiguration provides config) {
    Row(modifier.semantics(mergeDescendants = true) { contentDescription = placesSentence(phone.have, server.have, web?.have, phone.loading != null) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 1.dp)) {
        listOfNotNull(phone to Symbol.Phone, server to Symbol.Server, web?.let { it to Symbol.Cloud }).forEach { (p, symbol) ->
            val tap = p.onTap?.takeIf { p.have != Have.Yes && p.loading == null }
            Box(Modifier.size(if (compact) 14.dp else 24.dp * grow)
                // Small and tappable: the area reaches down and to the sides, never up into the title (see TapArea).
                .then(if (compact && tap != null) Modifier.tapAreaBelow() else Modifier.clip(CircleShape))
                // The tappable one is a button of its own with its words ("Auf dieses Telefon laden"); the others say nothing alone.
                // clickable makes it a node of its own (not merged into the row's sentence), so TalkBack and a tap reach it.
                .then(if (tap != null) Modifier.clickable(role = Role.Button, onClick = tap).semantics { contentDescription = p.tapLabel ?: "" }
                      else Modifier.clearAndSetSemantics { }), contentAlignment = if (compact && tap != null) Alignment.TopCenter else Alignment.Center) {
                Box(Modifier.padding(top = if (compact && tap != null) TapAbove else 0.dp)) { when {
                    p.loading != null && p.loading.isNaN() -> WaitingRing(16.dp * grow)
                    p.loading != null -> ProgressRing(p.loading, red, 16.dp * grow)
                    // Card b226dc81: „not looked at“ must not look like „not there“ – it is fainter still.
                    else -> SymbolIcon(symbol, when (p.have) { Have.Yes -> red; Have.No -> grey; Have.Unknown -> grey.copy(alpha = grey.alpha * 0.45f) },
                        (if (symbol == Symbol.Cloud) 15.dp else 14.dp) * grow,
                        weight = if (p.have == Have.Yes) 2f else 1.6f)
                } }
            }
        }
    }
    }
}

/** Card cb121663 (Michelle 11.11.): the small grey phone's tap area – 48 × 30 dp, starting [TapAbove] above the symbol and
 *  reaching down into the row's lower part, so it is easy to hit but never covers the title above it. */
val TapArea = androidx.compose.ui.unit.DpSize(48.dp, 30.dp)
internal val TapAbove = 2.dp

/** The node reports the symbol's 14 dp to its row but is laid out as [TapArea], moved so the symbol keeps its place. */
fun Modifier.tapAreaBelow(): Modifier = this.layout { measurable, _ ->
    val w = TapArea.width.roundToPx(); val h = TapArea.height.roundToPx(); val small = 14.dp.roundToPx()
    val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(w, h))
    layout(small, small) { placeable.place((small - w) / 2, -TapAbove.roundToPx()) }
}

/** Michelle 11.11.: the number column is as wide as two digits in the current text size – the titles stay flush from 1 to 99
 *  like in Apple Music, also at 200 % (before it grew only in the rows from 10 on, and those titles moved right). */
val NumberColumn: androidx.compose.ui.unit.Dp @Composable get() =
    with(androidx.compose.ui.platform.LocalDensity.current) { (15f * 1.4f * fontScale).dp }.coerceAtLeast(24.dp)

/** Card 7817570f: the own server's place of an internet title – red once the Lader has put it there (or it is known there),
 *  a ring while the Lader loads it, else [otherwise]. */
fun serverPlace(context: android.content.Context, webKey: String, otherwise: Have,
                /** Michelle 11.11. (0.4.48): a playlist's missing line is not on the server by definition – an old "it was there
                 *  once" (deleted since) must not paint the server red; only a load finished now does. */
                remembered: Boolean = true): Place {
    val job = Lader.jobs[webKey]?.first
    return when {
        job == "fertig" || (remembered && Keep.isOnServer(context, webKey)) -> Place(Have.Yes)
        job != null && job != "fehler" -> Place(Have.No, Float.NaN)
        else -> Place(otherwise)
    }
}

/** "Auf dem Handy und im Netz, nicht auf dem Server" – the three places in one sentence for TalkBack and the tests. Michelle 11.11.:
 *  several missing ones read "weder … noch …" ("nicht auf dem Handy und auf dem Server" was misleading), and a title that is
 *  being loaded is not on the phone yet – it "wird aufs Handy geladen". */
private fun shortPlace(long: String): String = when (long) {
    tr("auf dem Handy") -> tr("Handy"); tr("auf dem Server") -> tr("Server"); tr("im Netz") -> tr("Netz"); else -> long
}

fun placesSentence(phone: Have, server: Have, web: Have?, loadingPhone: Boolean = false): String {
    val names = listOfNotNull((if (loadingPhone) Have.Unknown else phone) to tr("auf dem Handy"), server to tr("auf dem Server"), web?.let { it to tr("im Netz") })
        .filterNot { loadingPhone && it.second == tr("auf dem Handy") }
    val yes = names.filter { it.first == Have.Yes }.map { it.second }
    val no = names.filter { it.first == Have.No }.map { it.second }
    val unknown = names.filter { it.first == Have.Unknown }.map { it.second }
    fun join(l: List<String>) = if (l.size <= 1) l.joinToString() else l.dropLast(1).joinToString(", ") + tr(" und ") + l.last()
    val parts = mutableListOf<String>()
    if (loadingPhone) parts += tr("wird aufs Handy geladen")
    if (yes.isNotEmpty()) parts += join(yes)
    if (no.size == 1) parts += tr("nicht {places}", "places" to no[0])
    else if (no.size > 1) parts += tr("weder {first}", "first" to no[0]) + no.drop(1).joinToString("") { tr(" noch {place}", "place" to it) }
    // Michelle 11.11.: „Auf dem Handy, auf dem Server und im Netz nicht geprüft“ read as if on the server – the unknown ones apart.
    if (unknown.isNotEmpty()) parts += tr("nicht geprüft: {places}", "places" to join(unknown.map { shortPlace(it) }))
    return parts.joinToString(", ").replaceFirstChar { it.uppercase() }
}
