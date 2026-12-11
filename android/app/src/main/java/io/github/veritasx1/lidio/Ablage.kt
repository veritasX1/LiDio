package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.compose.runtime.mutableStateOf
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** A file of the radio's: where it lies ([uri]), its name and the folders under the base (e.g. „Mitschnitte“, „Rock“, „Band“).
 *  Named like [File]'s members, so the pages read it as before. */
data class Stored(val uri: Uri, val name: String, val folders: List<String>, val size: Long, val modified: Long,
                  /** The folders' own addresses from the base down (a chosen folder's documents) – to tidy empty ones. */
                  val dirs: List<Uri> = emptyList(), val file: File? = null) {
    val nameWithoutExtension get() = name.substringBeforeLast('.')
    val extension get() = name.substringAfterLast('.', "")
    val path get() = uri.toString()
    fun length() = size
    fun lastModified() = modified
}

/** Card de5c53aa (Olaf 11.12.): where recordings and captures lie – from the start Music/LiDio on the phone, or a folder chosen
 *  with Android's picker. Under it always the same three: Aufnahmen/<Sender>/, Mitschnitte/[<Genre>/]<Interpret>/,
 *  Wunschliste/<Interpret>/. Files are written whole at the end (a running recording lies in the app's own buffer). */
interface Ablage {
    /** What the settings show: „Music/LiDio“, „Interner Speicher/Radio“ … */
    val label: String
    /** Tells two places apart (the cache of songs already there). */
    val id: String
    fun usable(): Boolean
    /** Writes a new file (a free name: „x (2).mp3“), or – when [same] – returns one of that name and size that is already there. */
    fun put(folders: List<String>, name: String, size: Long = -1, same: Boolean = false, write: (OutputStream) -> Unit): Stored
    /** Every file under [top] (folders at most three deep), unordered. */
    fun list(top: String): List<Stored>
    fun open(s: Stored): InputStream
    /** Deletes the file, then folders it left empty (never [top] itself). */
    fun delete(s: Stored): Boolean

    companion object {
        const val RECORDINGS = "Aufnahmen"
        const val CAPTURES = "Mitschnitte"
        const val WISHES = "Wunschliste"
        val TOPS = listOf(RECORDINGS, CAPTURES, WISHES)
        /** Counts changes of the place (the settings and pages follow). */
        val revision = mutableStateOf(0)
        /** Tests put their own here. */
        @Volatile internal var forced: Ablage? = null
        @Volatile private var told = false

        private fun prefs(context: Context) = context.getSharedPreferences("radio", Context.MODE_PRIVATE)
        fun chosen(context: Context): Uri? = prefs(context).getString("ordner", null)?.let(Uri::parse)

        /** Music/LiDio on the phone (Android 11 and later: the app may lay its own songs there without asking for rights);
         *  Android 10 keeps the app's own folder. */
        fun standard(context: Context): FileAblage {
            val pub = if (Build.VERSION.SDK_INT >= 30) File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "LiDio") else null
            if (pub != null && writable(pub)) return FileAblage(pub, "Music/LiDio", context.applicationContext)
            return FileAblage(File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "LiDio"), tr("App-Speicher"), context.applicationContext)
        }

        private var probed: Pair<File, Boolean>? = null
        private fun writable(dir: File): Boolean {
            probed?.let { if (it.first == dir) return it.second }
            val ok = runCatching {
                File(dir, RECORDINGS).mkdirs()
                val f = File(dir, ".probe.mp3"); FileOutputStream(f).use { it.write(0) }; f.delete(); true
            }.getOrDefault(false)
            probed = dir to ok
            return ok
        }

        /** Where new files go: the chosen folder – when it is gone (a card taken out, the right taken back), Music/LiDio with a
         *  word once; the choice stays, so it is used again when it is back. */
        fun current(context: Context): Ablage {
            forced?.let { return it }
            val uri = chosen(context) ?: return standard(context)
            val tree = TreeAblage(context.applicationContext, uri)
            if (tree.usable()) { told = false; return tree }
            if (!told) { told = true; tell(context, tr("Ordner für Aufnahmen nicht erreichbar"),
                tr("„{ordner}“ ist nicht da. Neue Aufnahmen gehen nach {standard}.", "ordner" to tree.label, "standard" to standard(context).label)) }
            return standard(context)
        }

        fun choose(context: Context, uri: Uri?) {
            prefs(context).edit().apply { if (uri == null) remove("ordner") else putString("ordner", uri.toString()) }.apply()
            told = false; revision.value++
            RadioRecorder.forget()
        }

        /** The old place inside the app (before 0.4.165): Android/data/…/files/Music/Radio-Aufnahmen and …/Radio-Mitschnitte. */
        fun oldFolder(context: Context): File = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir

        /** Olaf 11.12.: at the first start everything recorded so far moves to the new place without asking, then a word. Runs
         *  again at each start while something is left (a file that would not move stays where it was). */
        @Synchronized fun moveOld(context: Context, to: Ablage = current(context)): Int {
            if (RadioRecorder.running.isNotEmpty()) return 0
            val old = oldFolder(context)
            var n = 0
            fun walk(dir: File, top: String, folders: List<String>) {
                (dir.listFiles() ?: return).forEach { f ->
                    if (f.isDirectory) { if (folders.size < 3) walk(f, top, folders + f.name); runCatching { f.delete() } }   // delete() keeps a full one
                    else if (f.extension == "json" || f.extension == "part") return@forEach
                    else {
                        val moved = runCatching {
                            val s = to.put(listOf(top) + folders, f.name, f.length(), same = true) { o -> FileInputStream(f).use { it.copyTo(o) } }
                            if (s.size != f.length()) throw IOException("size")
                            if (top == RECORDINGS) File(dir, f.nameWithoutExtension + ".titel.json").takeIf { it.isFile }?.let { j ->
                                RadioRecorder.titlesFile(context, folders.firstOrNull() ?: "", s.nameWithoutExtension).let { t -> t.parentFile?.mkdirs(); j.copyTo(t, true); j.delete() } }
                            f.delete()
                        }.isSuccess
                        if (moved) n++
                    }
                }
            }
            // Michelle 11.12.: a recording whose app was ended under it (an update, the system) left its .part – it is made a file
            // „… (unvollständig)“ and moves like the others; a piece of a cut-up one is no song and goes.
            listOf(File(old, "Radio-Aufnahmen"), RadioRecorder.folder(context)).forEach { base ->
                (base.listFiles() ?: emptyArray()).filter { it.isDirectory }.forEach { d -> (d.listFiles() ?: emptyArray()).forEach { f -> unfinished(f) } }
            }
            walk(File(old, "Radio-Aufnahmen"), RECORDINGS, emptyList())
            walk(File(old, "Radio-Mitschnitte"), CAPTURES, emptyList())
            // finished files that could not leave the buffer (the place was gone) – a song „Interpret - Titel“ to Mitschnitte
            (RadioRecorder.folder(context).listFiles() ?: emptyArray()).filter { it.isDirectory }.forEach { d ->
                (d.listFiles() ?: emptyArray()).filter { it.isFile && it.extension != "part" && it.extension != "json" }.forEach { f ->
                    val dated = Regex("^\\d{4}-\\d{2}-\\d{2}").containsMatchIn(f.name)
                    val folders = if (dated) listOf(RECORDINGS, d.name)
                        else listOf(CAPTURES, RadioRecorder.clean(RadioRecorder.splitSong(f.nameWithoutExtension).first.ifEmpty { "Unbekannt" }))
                    if (runCatching {
                        val s = to.put(folders, f.name, f.length(), same = true) { o -> FileInputStream(f).use { it.copyTo(o) } }
                        if (s.size != f.length()) throw IOException("size")
                        if (dated) File(d, f.nameWithoutExtension + ".titel.json").takeIf { it.isFile }?.let { j ->
                            RadioRecorder.titlesFile(context, d.name, s.nameWithoutExtension).let { t -> t.parentFile?.mkdirs(); j.copyTo(t, true); j.delete() } }
                        f.delete()
                    }.isSuccess) n++
                }
            }
            // a lone .titel.json of a cut-up recording (Michelle 11.12.) has nothing to go with
            File(old, "Radio-Aufnahmen").listFiles()?.forEach { d -> if (d.isDirectory && d.listFiles()?.all { it.extension == "json" } == true) d.deleteRecursively() }
            File(old, "Radio-Aufnahmen").delete(); File(old, "Radio-Mitschnitte").delete()
            if (n > 0) { RadioRecorder.forget(); RadioRecorder.revision.intValue++ }
            return n
        }

        /** A .part no recording writes to any more (untouched two minutes): a piece goes, a recording gets its kind from its
         *  first bytes and the name „… (unvollständig)“, its titles along. */
        internal fun unfinished(f: File, now: Long = System.currentTimeMillis()): File? {
            if (f.extension != "part" || now - f.lastModified() < 120_000) return null
            if (f.name.contains(".stueck") || f.length() == 0L) { f.delete(); return null }
            val head = ByteArray(4).also { b -> runCatching { FileInputStream(f).use { it.read(b) } } }
            val kind = when {
                String(head, Charsets.ISO_8859_1) == "OggS" -> "ogg"
                String(head, Charsets.ISO_8859_1) == "fLaC" -> "flac"
                head[0] == 0xFF.toByte() && (head[1].toInt() and 0xF6) == 0xF0 -> "aac"     // ADTS: layer 00
                else -> "mp3"
            }
            val base = f.nameWithoutExtension
            var to = File(f.parentFile, "$base (unvollständig).$kind"); var n = 2
            while (to.exists()) { to = File(f.parentFile, "$base (unvollständig $n).$kind"); n++ }
            if (!f.renameTo(to)) return null
            File(f.parentFile, "$base.titel.json").takeIf { it.isFile }?.renameTo(File(f.parentFile, to.nameWithoutExtension + ".titel.json"))
            return to
        }

        /** Moves every file of [from] to [to] (a changed folder, Olaf: „mitnehmen“): nothing twice, nothing lost – a file is
         *  deleted only when its copy is whole. Returns how many moved and how many stayed. */
        fun move(context: Context, from: Ablage, to: Ablage, progress: (Int, Int) -> Unit = { _, _ -> }): Pair<Int, Int> {
            val all = TOPS.flatMap { from.list(it) }
            var moved = 0; var stayed = 0
            all.forEachIndexed { i, s ->
                progress(i, all.size)
                val ok = runCatching {
                    val c = to.put(s.folders, s.name, s.size, same = true) { o -> from.open(s).use { it.copyTo(o) } }
                    if (s.size >= 0 && c.size != s.size) throw IOException("size")
                    // the titles go with the file under its new name
                    if (s.folders.firstOrNull() == RECORDINGS && c.nameWithoutExtension != s.nameWithoutExtension) {
                        val st = s.folders.getOrNull(1) ?: ""
                        RadioRecorder.titlesFile(context, st, s.nameWithoutExtension).takeIf { it.isFile }?.renameTo(RadioRecorder.titlesFile(context, st, c.nameWithoutExtension))
                    }
                    from.delete(s)
                }.getOrDefault(false)
                if (ok) moved++ else stayed++
            }
            progress(all.size, all.size)
            RadioRecorder.forget(); RadioRecorder.revision.intValue++
            return moved to stayed
        }

        fun tell(context: Context, title: String, text: String) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null)
                manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Ablage der Aufnahmen"), NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(context, 2, context.packageManager.getLaunchIntentForPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE)
            val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else Notification.Builder(context))
                .setSmallIcon(R.drawable.media3_notification_small_icon).setAutoCancel(true).setContentIntent(open)
                .setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).build()
            runCatching { manager.notify(("ablage" + title).hashCode(), n) }
        }
        private const val CHANNEL = "ablage"

        fun mime(name: String): String =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                ?: mapOf("mp3" to "audio/mpeg", "aac" to "audio/aac", "m4a" to "audio/mp4", "ogg" to "audio/ogg", "opus" to "audio/ogg",
                    "flac" to "audio/flac")[name.substringAfterLast('.', "").lowercase()] ?: "application/octet-stream"
    }
}

/** A folder reached with files: Music/LiDio (its songs are told to the media store so other apps see them), or a test's. */
class FileAblage(val root: File, override val label: String, private val context: Context? = null) : Ablage {
    override val id: String get() = root.absolutePath
    override fun usable() = root.isDirectory || root.mkdirs()

    override fun put(folders: List<String>, name: String, size: Long, same: Boolean, write: (OutputStream) -> Unit): Stored {
        val dir = folders.fold(root) { d, f -> File(d, f) }.apply { mkdirs() }
        var f = File(dir, name)
        if (same && f.isFile && (size < 0 || f.length() == size)) return stored(f)
        var n = 2
        while (f.exists()) { f = File(dir, "${name.substringBeforeLast('.')} ($n).${name.substringAfterLast('.')}"); n++ }
        try { FileOutputStream(f).use(write) } catch (e: Exception) { f.delete(); throw if (e is IOException) e else IOException(e) }
        context?.let { runCatching { MediaScannerConnection.scanFile(it, arrayOf(f.absolutePath), null, null) } }
        return stored(f)
    }

    private fun stored(f: File) = Stored(Uri.fromFile(f), f.name, f.parentFile!!.relativeTo(root).invariantSeparatorsPath.split('/').filter { it.isNotEmpty() },
        f.length(), f.lastModified(), file = f)

    override fun list(top: String): List<Stored> = File(root, top).walkTopDown().maxDepth(3)
        .filter { it.isFile && !it.name.startsWith(".") && it.extension != "part" && it.extension != "json" }.map(::stored).toList()

    override fun open(s: Stored): InputStream = FileInputStream(s.file ?: File(s.uri.path!!))

    override fun delete(s: Stored): Boolean {
        val f = s.file ?: File(s.uri.path!!)
        val ok = f.delete() || !f.exists()
        var d = f.parentFile
        val top = File(root, s.folders.firstOrNull() ?: "")
        while (d != null && d != top && d != root && d.list()?.isEmpty() == true) { d.delete(); d = d.parentFile }
        context?.let { runCatching { MediaScannerConnection.scanFile(it, arrayOf(f.absolutePath), null, null) } }
        return ok
    }
}

/** A folder chosen with Android's picker (card de5c53aa): reached through its documents, with the right kept. */
class TreeAblage(private val context: Context, val tree: Uri) : Ablage {
    private val resolver = context.contentResolver
    private val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()
    override val id: String get() = tree.toString()

    /** „primary:Radio“ → „Interner Speicher/Radio“, „1A2B-3C4D:Music“ → „SD-Karte/Music“. */
    override val label: String = rootId?.let { id ->
        val (vol, path) = id.substringBefore(':') to id.substringAfter(':', "")
        (if (vol == "primary") tr("Interner Speicher") else if (tree.authority == "com.android.externalstorage.documents") tr("SD-Karte") else vol) +
            (if (path.isNotEmpty()) "/$path" else "")
    } ?: tree.toString()

    private fun doc(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    override fun usable(): Boolean {
        val id = rootId ?: return false
        if (resolver.persistedUriPermissions.none { it.uri == tree && it.isWritePermission }) return false
        return runCatching { resolver.query(doc(id), arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { it.moveToFirst() } == true }
            .getOrDefault(false)
    }

    private class Child(val id: String, val name: String, val dir: Boolean, val size: Long, val modified: Long)

    private fun children(id: String): List<Child> {
        val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        val out = mutableListOf<Child>()
        resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), cols, null, null, null)?.use { c: Cursor ->
            while (c.moveToNext()) out += Child(c.getString(0), c.getString(1) ?: "", c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                if (c.isNull(3)) -1 else c.getLong(3), if (c.isNull(4)) 0 else c.getLong(4))
        }
        return out
    }

    private fun dir(folders: List<String>, create: Boolean): List<String>? {
        var id = rootId ?: return null
        val ids = mutableListOf<String>()
        for (f in folders) {
            id = children(id).firstOrNull { it.dir && it.name == f }?.id
                ?: if (create) DocumentsContract.createDocument(resolver, doc(id), DocumentsContract.Document.MIME_TYPE_DIR, f)
                    ?.let(DocumentsContract::getDocumentId) ?: throw IOException("Ordner $f")
                else return null
            ids += id
        }
        return ids
    }

    override fun put(folders: List<String>, name: String, size: Long, same: Boolean, write: (OutputStream) -> Unit): Stored {
        val ids = dir(folders, true)!!
        val parent = ids.lastOrNull() ?: rootId!!
        val there = children(parent)
        there.firstOrNull { !it.dir && it.name == name }?.let { c ->
            if (same && (size < 0 || c.size == size)) return Stored(doc(c.id), c.name, folders, c.size, c.modified, ids.map(::doc))
        }
        val base = name.substringBeforeLast('.'); val ext = name.substringAfterLast('.', "")
        var free = name; var n = 2
        while (there.any { it.name == free }) { free = "$base ($n).$ext"; n++ }
        val uri = DocumentsContract.createDocument(resolver, doc(parent), Ablage.mime(free), free) ?: throw IOException("Datei $free")
        try { (resolver.openOutputStream(uri, "w") ?: throw IOException("Datei $free")).use(write) }
        catch (e: Exception) { runCatching { DocumentsContract.deleteDocument(resolver, uri) }; throw if (e is IOException) e else IOException(e) }
        val made = children(parent).firstOrNull { doc(it.id) == uri || it.id == DocumentsContract.getDocumentId(uri) }
        return Stored(uri, made?.name ?: free, folders, made?.size ?: -1, made?.modified ?: System.currentTimeMillis(), ids.map(::doc))
    }

    override fun list(top: String): List<Stored> {
        val start = runCatching { dir(listOf(top), false) }.getOrNull()?.single() ?: return emptyList()
        val out = mutableListOf<Stored>()
        fun walk(id: String, folders: List<String>, dirs: List<Uri>) {
            children(id).forEach { c ->
                if (c.dir) { if (folders.size < 3) walk(c.id, folders + c.name, dirs + doc(c.id)) }
                else if (!c.name.startsWith(".") && !c.name.endsWith(".part") && !c.name.endsWith(".json"))
                    out += Stored(doc(c.id), c.name, folders, c.size, c.modified, dirs)
            }
        }
        runCatching { walk(start, listOf(top), listOf(doc(start))) }
        return out
    }

    override fun open(s: Stored): InputStream = resolver.openInputStream(s.uri) ?: throw IOException("Datei ${s.name}")

    override fun delete(s: Stored): Boolean {
        val ok = runCatching { DocumentsContract.deleteDocument(resolver, s.uri) }.getOrDefault(false)
        // empty folders below the top go too
        for (d in s.dirs.drop(1).reversed()) {
            val id = DocumentsContract.getDocumentId(d)
            if (children(id).isEmpty()) runCatching { DocumentsContract.deleteDocument(resolver, d) } else break
        }
        return ok
    }
}
