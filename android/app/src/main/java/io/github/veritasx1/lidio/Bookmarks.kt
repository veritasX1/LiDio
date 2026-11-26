package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr
import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject

/** Card fa7c0a73 (Olaf 26.11.: „man soll sich auch lesezeichen in hörbüchern setzen können“): a place in a title, with a note.
 *  `made` (when it was set) names it – the same bookmark on the phone and on Ubuntu. */
data class Bookmark(val track: String, val at: Long, val note: String = "", val made: Long = System.currentTimeMillis())

/** The bookmarks of the user, kept on the own server (Emby/Jellyfin keep a small record per user and app – „DisplayPreferences“
 *  „lidio-lesezeichen“, one entry per title), so the phone and Ubuntu show the same. Away from the server they are kept on the
 *  phone and sent when it answers again; what was changed here wins, what was removed here stays removed. */
object Bookmarks {
    private fun prefs(context: Context) = context.getSharedPreferences("lidio-lesezeichen", Context.MODE_PRIVATE)

    /** By title id, for the account in use – what the screens show. */
    val byTrack = mutableStateMapOf<String, List<Bookmark>>()
    private var account: String? = null

    fun load(context: Context, account: String) {
        if (this.account == account) return
        this.account = account
        byTrack.clear()
        byTrack.putAll(decode(prefs(context).getString("l:$account", null)))
    }

    fun of(tracks: Collection<String>): List<Bookmark> = tracks.flatMap { byTrack[it].orEmpty() }

    fun add(context: Context, account: String, server: MusicServer, b: Bookmark) = change(context, account, server) {
        // `made` names it – two set in the same millisecond must not become one (found on Ubuntu).
        val made = maxOf(b.made, (byTrack.values.flatten().maxOfOrNull { it.made } ?: 0L) + 1)
        byTrack[b.track] = (byTrack[b.track].orEmpty() + b.copy(made = made)).sortedBy { it.at }
    }

    fun remove(context: Context, account: String, server: MusicServer, b: Bookmark) = change(context, account, server) {
        byTrack[b.track] = byTrack[b.track].orEmpty().filter { it.made != b.made }
        if (byTrack[b.track].isNullOrEmpty()) byTrack.remove(b.track)
        val gone = prefs(context).getStringSet("g:$account", emptySet()).orEmpty() + b.made.toString()
        prefs(context).edit().putStringSet("g:$account", gone).commit()
    }

    fun setNote(context: Context, account: String, server: MusicServer, b: Bookmark, note: String) = change(context, account, server) {
        byTrack[b.track] = byTrack[b.track].orEmpty().map { if (it.made == b.made) it.copy(note = note.trim()) else it }
    }

    private fun change(context: Context, account: String, server: MusicServer, block: () -> Unit) {
        load(context, account)
        val p = prefs(context)
        // Counted up before the change too: a sync that read before it never marks it as sent (nor drops its „removed“ mark).
        p.edit().putLong("v:$account", p.getLong("v:$account", 0) + 1).commit()
        block()
        // Every change counts up: a sync that read before it must not mark it as sent.
        p.edit().putString("l:$account", encode(byTrack)).putBoolean("d:$account", true).putLong("v:$account", p.getLong("v:$account", 0) + 1).commit()
        Thread { sync(context, account, server) }.start()
    }

    /** With the server: unchanged here → the server's are taken; changed here → both together (this phone's version of a bookmark
     *  wins, the removed stay out), sent back. Off the main thread; nothing happens when the server does not answer. */
    @Synchronized fun sync(context: Context, account: String, server: MusicServer) {
        val there = runCatching { server.bookmarks() }.getOrNull() ?: return
        val p = prefs(context)
        val version = p.getLong("v:$account", 0)
        val serverList = there.mapValues { (_, v) -> decodeList(v) }
        val result: Map<String, List<Bookmark>> = if (!p.getBoolean("d:$account", false)) serverList else {
            val gone = p.getStringSet("g:$account", emptySet()).orEmpty()
            val here = decode(p.getString("l:$account", null))
            (serverList.keys + here.keys).associateWith { id ->
                val mine = here[id].orEmpty().associateBy { it.made }
                (serverList[id].orEmpty().filter { it.made !in mine } + mine.values).filter { it.made.toString() !in gone }.sortedBy { it.at }
            }.filterValues { it.isNotEmpty() }
            .also { merged ->
                if (!runCatching { server.saveBookmarks(merged.mapValues { (_, v) -> encodeList(v) }) }.getOrDefault(false)) return
                // Changed meanwhile (another tap while this was on its way): stays „to send“, the next sync takes it along.
                if (p.getLong("v:$account", 0) == version) p.edit().putBoolean("d:$account", false).remove("g:$account").commit()
            }
        }
        if (p.getLong("v:$account", 0) != version) return
        p.edit().putString("l:$account", encode(result)).commit()
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (this.account == account) { byTrack.clear(); byTrack.putAll(result) }
        }
    }

    fun decodeList(text: String?): List<Bookmark> = runCatching { JSONArray(text ?: "[]") }.getOrDefault(JSONArray()).let { a ->
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i) }.map { o ->
            Bookmark(o.optString("track"), o.optLong("at"), o.optString("note"), o.optLong("made"))
        }.filter { it.track.isNotEmpty() }
    }
    fun encodeList(list: List<Bookmark>): String = JSONArray(list.map { b ->
        JSONObject().put("track", b.track).put("at", b.at).put("note", b.note).put("made", b.made) }).toString()
    private fun decode(text: String?): Map<String, List<Bookmark>> = runCatching { JSONObject(text ?: "{}") }.getOrDefault(JSONObject()).let { o ->
        o.keys().asSequence().associateWith { decodeList(o.optString(it)) }.filterValues { it.isNotEmpty() }
    }
    private fun encode(map: Map<String, List<Bookmark>>): String = JSONObject().apply { map.forEach { (k, v) -> put(k, encodeList(v)) } }.toString()

    /** „1:23:45“ – where the bookmark is. */
    fun place(ms: Long): String = duration((ms / 1000).toInt())
    fun day(ms: Long): String = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(ms))
    fun said(b: Bookmark) = tr("Lesezeichen bei {at}", "at" to place(b.at))
}
