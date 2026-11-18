package io.github.veritasx1.lidio

import android.content.ClipData
import android.content.Context
import android.content.Intent
import io.github.veritasx1.lidio.i18n.tr
import org.json.JSONArray
import org.json.JSONObject

/**
 * Card 0c2021e9 (B5, LiDio ↔ LiBurn): on Android LiDio does not burn itself – „Auf CD brennen …“ hands the playlist (or
 * the cassette's plan, card dd6a3d1c) to LiBurn, only on a tap, with the files' read permission; LiBurn shows it as its
 * audio CD page before anything is burned. No background access between the apps.
 *
 * Exchange format (EXTRA_TEXT): {"liburn": 1, "album", "interpret", "pausen", "cdText",
 *   "titel": [{"titel", "interpret", "datei": index into the ClipData} | {"titel", "stilleSekunden"}]}
 */
object LiBurnUebergabe {
    const val PAKET = "io.github.veritasx1.liburn"
    const val AKTION = "io.github.veritasx1.liburn.AUDIO_CD"
    private const val CD_MAX_S = 79 * 60 + 57
    private const val STILLE_STUECK_S = 4
    private const val NACHLAUF_S = 10
    private const val MAX_SPUREN = 99

    fun installiert(context: Context) = runCatching { context.packageManager.getPackageInfo(PAKET, 0) }.isSuccess

    /** A title for the CD, or a stretch of silence. */
    sealed interface Posten { val titel: String }
    data class Titel(val track: Track, override val titel: String) : Posten
    data class Stille(val sekunden: Int, override val titel: String) : Posten

    /**
     * What goes onto the CD(s) for a cassette – the same as Ubuntu's kassetteui.brenn_posten: side A, the silence to the
     * side's end (synchronous: in 4-s tracks, so a deck that records a cut title anew on B wastes little), side B; one
     * CD as long as A with its silence and B's music fit, else one CD per side. Titles over a side's end stay off.
     */
    fun kassettenPosten(tracks: List<Track>, k: Kassette, pauseS: Int = Kassette.PAUSE_S): List<List<Posten>> {
        val (a, b) = KassettenPlan.seiten(tracks, k, pauseS)
        val seiteA: MutableList<Posten> = a.titel.filter { it.first !in a.ueber }.mapIndexed { n, (_, t) -> Titel(t, "A${n + 1} ${t.title}") }.toMutableList()
        val seiteB: List<Posten> = b.titel.filter { it.first !in b.ueber }.mapIndexed { n, (_, t) -> Titel(t, "B${n + 1} ${t.title}") }
        fun dauer(p: Posten) = when (p) { is Titel -> p.track.duration; is Stille -> p.sekunden }
        fun laenge(ps: List<Posten>) = ps.sumOf { dauer(it) } + pauseS * maxOf(0, ps.size - 1) + 2
        if (seiteB.isEmpty()) return listOf(seiteA)
        if (laenge(seiteA) + pauseS + laenge(seiteB) - 2 > CD_MAX_S) return listOf(seiteA, seiteB)
        if (k.stille != Kassette.KEINE) {
            val voll = (k.minuten * 30).toInt() - a.belegtS + NACHLAUF_S
            val platz = CD_MAX_S - (laenge(seiteA) + laenge(seiteB))
            val stille = minOf(voll, platz)
            if (k.stille == Kassette.SYNCHRON) {
                val frei = MAX_SPUREN - seiteA.size - seiteB.size
                if (frei > 0 && stille >= 4) {
                    val block = maxOf(STILLE_STUECK_S, -Math.floorDiv(-stille, frei))
                    val audio = maxOf(4, block - pauseS)
                    var n = minOf(frei, maxOf(1, stille / (audio + pauseS)))
                    while (n > 1 && laenge(seiteA) + n * (audio + pauseS) + laenge(seiteB) > CD_MAX_S) n--
                    repeat(n) { seiteA += Stille(audio, tr("Seite umdrehen")) }
                }
            } else if (stille >= 4) seiteA += Stille(stille, tr("Seite umdrehen"))
        }
        return listOf(seiteA + seiteB)
    }

    /** Fetches the titles' files (shown as it goes) and hands everything to LiBurn. */
    suspend fun uebergeben(context: Context, state: AppState, server: MusicServer, album: String, posten: List<Posten>) {
        if (!installiert(context)) { state.notice = tr("LiBurn ist nicht installiert."); return }
        val dir = java.io.File(context.cacheDir, "teilen/liburn").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val titel = posten.filterIsInstance<Titel>()
        val dateien = ArrayList<java.io.File>()
        val liste = JSONArray()
        for (p in posten) when (p) {
            is Stille -> liste.put(JSONObject().put("titel", p.titel).put("stilleSekunden", p.sekunden))
            is Titel -> {
                state.notice = tr("Titel {n} von {gesamt} wird geholt …", "n" to (dateien.size + 1), "gesamt" to titel.size)
                val name = "%02d %s".format(dateien.size + 1, p.track.title).replace(Regex("""[\\/:*?"<>|]+"""), "_").take(100)
                val f = titleFile(context, state, server, p.track, dir, name)
                if (f == null || f.length() == 0L) { state.notice = tr("„{title}“ ließ sich nicht holen.", "title" to p.track.title); return }
                liste.put(JSONObject().put("titel", p.titel).put("interpret", p.track.artist).put("datei", dateien.size))
                dateien += f
            }
        }
        val interpreten = titel.map { it.track.albumArtist ?: it.track.artist }.distinct()
        val json = JSONObject().put("liburn", 1).put("album", album)
            .put("interpret", interpreten.singleOrNull() ?: tr("Verschiedene Interpreten"))
            .put("pausen", true).put("cdText", true).put("titel", liste)
        val uris = dateien.map { androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".teilen", it) }
        val intent = Intent(AKTION).setPackage(PAKET).putExtra(Intent.EXTRA_TEXT, json.toString())
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (uris.isNotEmpty()) {
            val clip = ClipData.newRawUri(album, uris[0])
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            intent.clipData = clip
        }
        state.notice = null
        runCatching { context.startActivity(intent) }.onFailure { state.notice = tr("LiBurn ließ sich nicht öffnen.") }
    }
}
