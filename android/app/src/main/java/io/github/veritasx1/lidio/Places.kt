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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
fun PlaceSymbols(phone: Place, server: Place, web: Place?, modifier: Modifier = Modifier) {
    val red = LiRed
    val grey = Ink.tertiary
    Row(modifier.semantics(mergeDescendants = true) { contentDescription = placesSentence(phone.have, server.have, web?.have) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(1.dp)) {
        listOfNotNull(phone to Symbol.Phone, server to Symbol.Server, web?.let { it to Symbol.Cloud }).forEach { (p, symbol) ->
            val tap = p.onTap?.takeIf { p.have != Have.Yes && p.loading == null }
            Box(Modifier.size(24.dp).clip(CircleShape)
                // The tappable one is a button of its own with its words ("Auf dieses Telefon laden"); the others say nothing alone.
                // clickable makes it a node of its own (not merged into the row's sentence), so TalkBack and a tap reach it.
                .then(if (tap != null) Modifier.clickable(role = Role.Button, onClick = tap).semantics { contentDescription = p.tapLabel ?: "" }
                      else Modifier.clearAndSetSemantics { }), contentAlignment = Alignment.Center) {
                when {
                    p.loading != null && p.loading.isNaN() -> WaitingRing(16.dp)
                    p.loading != null -> ProgressRing(p.loading, red, 16.dp)
                    else -> SymbolIcon(symbol, if (p.have == Have.Yes) red else grey, if (symbol == Symbol.Cloud) 15.dp else 14.dp,
                        weight = if (p.have == Have.Yes) 2f else 1.6f)
                }
            }
        }
    }
}

/** "Auf dem Handy und im Netz, nicht auf dem Server" – the three places in one sentence for TalkBack and the tests. */
fun placesSentence(phone: Have, server: Have, web: Have?): String {
    val names = listOfNotNull(phone to tr("auf dem Handy"), server to tr("auf dem Server"), web?.let { it to tr("im Netz") })
    val yes = names.filter { it.first == Have.Yes }.map { it.second }
    val no = names.filter { it.first == Have.No }.map { it.second }
    val unknown = names.filter { it.first == Have.Unknown }.map { it.second }
    fun join(l: List<String>) = if (l.size <= 1) l.joinToString() else l.dropLast(1).joinToString(", ") + tr(" und ") + l.last()
    val parts = mutableListOf<String>()
    if (yes.isNotEmpty()) parts += join(yes)
    if (no.isNotEmpty()) parts += tr("nicht {places}", "places" to join(no))
    if (unknown.isNotEmpty()) parts += tr("{places} nicht geprüft", "places" to join(unknown))
    return parts.joinToString(", ").replaceFirstChar { it.uppercase() }
}
