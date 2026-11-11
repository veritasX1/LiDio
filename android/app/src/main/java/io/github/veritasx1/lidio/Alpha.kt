package io.github.veritasx1.lidio

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.text.Normalizer
import io.github.veritasx1.lidio.i18n.tr

/** Card 121e96f0 (Michelle: „-M-“, „“Weird Al”“, „[.que]“, „@“, „*NSYNC“ stood first, no sections, no index – much swiping
 *  through Olaf's library): sorting and sections like Apple Music. Punctuation in front is passed over, accents count as their
 *  letter, what starts with a digit or another sign goes under „#“ at the end. */
object Alpha {
    const val OTHER = "#"
    val LETTERS = ('A'..'Z').map { it.toString() } + OTHER

    /** The name as it sorts: without the punctuation in front, without accents, lower case. */
    fun key(name: String): String {
        val plain = Normalizer.normalize(name, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return plain.trimStart { !it.isLetterOrDigit() }.lowercase()
    }

    /** „A“ … „Z“, or „#“. */
    fun section(name: String): String {
        val c = key(name).firstOrNull()?.uppercaseChar() ?: return OTHER
        return if (c in 'A'..'Z') c.toString() else OTHER
    }

    /** Card 121e96f0 (Michelle: „_ : Leoncavallo“ under L before A): for a list in the server's order (Emby's SortName puts signs
     *  and digits first) the heading is the first character as it stands – a letter, else „#“ – and „#“ comes first. */
    val SERVER_ORDER = listOf(OTHER) + ('A'..'Z').map { it.toString() }
    fun serverSection(name: String): String {
        val c = Normalizer.normalize(name, Normalizer.Form.NFD).firstOrNull()?.uppercaseChar() ?: return OTHER
        return if (c in 'A'..'Z') c.toString() else OTHER
    }

    /** Sorted and cut into sections – each key worked out once (thousands of artists). */
    fun <T> sections(items: List<T>, name: (T) -> String): List<Pair<String, List<T>>> =
        items.map { Triple(section(name(it)), key(name(it)), it) }
            .sortedWith(compareBy({ if (it.first == OTHER) 1 else 0 }, { it.second }))
            .groupBy { it.first }.map { (letter, rows) -> letter to rows.map { it.third } }
}

/** As Emby orders (Michelle's sample 11.11.): does [sortName] stand before the first entry of [letter]? A sign in front stands
 *  before every letter, otherwise compared without case (Emby's SortName already has no accents or articles). */
fun beforeLetter(sortName: String, letter: String): Boolean {
    val name = sortName.lowercase()
    return name.isEmpty() || !name[0].isLetterOrDigit() || name < letter.lowercase()
}

/** iOS's index along the right edge: tap or slide over a letter, the list jumps to its section. [firstRow] gives the list
 *  index of a section's first row (null: no such section – the next one that exists is taken). */
@Composable
fun AlphaIndex(list: LazyListState, firstRow: (String) -> Int?, modifier: Modifier = Modifier,
               /** A list that loads in pages: a letter not loaded yet is fetched from the server instead. */
               notLoaded: ((String) -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    val letters = Alpha.LETTERS
    // The gestures are set up once – they must call what the screen gives now, not what it gave the first time.
    val currentFirstRow by androidx.compose.runtime.rememberUpdatedState(firstRow)
    val currentNotLoaded by androidx.compose.runtime.rememberUpdatedState(notLoaded)
    var last: String? = null
    fun jump(fraction: Float) {
        val i = (fraction * letters.size).toInt().coerceIn(0, letters.lastIndex)
        val nl = currentNotLoaded
        if (nl != null) {
            val letter = letters[i]
            if (letter == last) return
            last = letter
            currentFirstRow(letter)?.let { scope.launch { list.scrollToItem(it) } } ?: nl(letter)
            return
        }
        val target = letters.drop(i).firstNotNullOfOrNull { currentFirstRow(it) } ?: letters.take(i).reversed().firstNotNullOfOrNull { currentFirstRow(it) } ?: return
        scope.launch { list.scrollToItem(target) }
    }
    Column(modifier.width(22.dp).padding(vertical = 4.dp)
        .pointerInput(Unit) { detectTapGestures { last = null; jump(it.y / size.height) } }
        .pointerInput(Unit) { detectVerticalDragGestures { change, _ -> change.consume(); jump(change.position.y / size.height) } }
        .semantics { contentDescription = tr("Alphabetischer Index") },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
        letters.forEach { Label(it, 11f, 600, LiRed) }
    }
}

/** The grey band with the letter above a section (Apple Music's section header). */
@Composable
fun SectionLetter(letter: String) {
    Label(letter, 15f, 600, Ink.secondary, Modifier.fillMaxWidth().background(Ink.background).padding(start = 16.dp, top = 8.dp, bottom = 4.dp))
}

/** Card 121e96f0 (Michelle: a jump took > 10 s – 15 looks over 37 322 titles on the Pi): where a letter starts is kept on the
 *  phone per server and list for a week – after that one look anew. New titles shift a place by a few rows at most. */
object AzStore {
    private const val WEEK = 7L * 24 * 3600 * 1000
    private fun prefs(context: android.content.Context) = context.getSharedPreferences("a-bis-z", android.content.Context.MODE_PRIVATE)
    fun get(context: android.content.Context, account: String?, list: String, letter: String): Int? {
        // v2: 0.4.41 kept places „corrected“ one row too early (Michelle 11.11.) – those are not used any more.
        val p = prefs(context); val k = "v2:$account:$list:$letter"
        val at = p.getLong("$k:zeit", 0)
        return if (System.currentTimeMillis() - at < WEEK && p.contains(k)) p.getInt(k, 0) else null
    }
    fun put(context: android.content.Context, account: String?, list: String, letter: String, offset: Int) {
        val k = "v2:$account:$list:$letter"
        prefs(context).edit().putInt(k, offset).putLong("$k:zeit", System.currentTimeMillis()).apply()
    }
}
