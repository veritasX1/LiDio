package io.github.veritasx1.lidio

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import io.github.veritasx1.lidio.i18n.tr
import io.github.veritasx1.liburn.kern.Brenner
import io.github.veritasx1.liburn.kern.UsbBrenner
import java.util.concurrent.Executors

/**
 * Card 3ea010a2 (Olaf 18.11.: „kann man auch irgendwie cd wiedergabe … unter android hinbekommen?“): an audio CD in the USB
 * burner – the phone's kernel has no CD driver, so LiDio takes the drive itself with LiBurn's core (USB Bulk-Only + SCSI-MMC,
 * the shared module „kern“). Table of contents and CD-Text (no CDDB, nothing from the net), playing straight from the disc,
 * ripping to FLAC on the phone and – if wanted – onto the own server.
 */
data class CdTitel(val nummer: Int, val start: Long, val bloecke: Long, var titel: String, var interpret: String) {
    val sekunden get() = (bloecke / 75).toInt()
}

class CdInhalt(var album: String, var interpret: String, val titel: List<CdTitel>, val mitCdText: Boolean) {
    /** As LiDio's titles: they play through the player like any other, from „lidio-cd://<n>“. */
    fun tracks(): List<Track> = titel.map {
        Track("cd:${it.nummer}", it.titel, it.interpret.ifBlank { interpret }, album, "cd", duration = it.sekunden, number = it.nummer,
            path = "${CdLaufwerk.SCHEMA}://${it.nummer}")
    }
}

object CdLaufwerk {
    const val SCHEMA = "lidio-cd"
    private const val FREIGABE = "io.github.veritasx1.lidio.CD_FREIGABE"

    /** A CD/DVD drive is plugged in (LiDio shows „Audio-CD“ in the library then). */
    var angeschlossen by mutableStateOf(false)
        private set
    var inhalt by mutableStateOf<CdInhalt?>(null)
        private set
    var meldung by mutableStateOf<String?>(null)
    var liest by mutableStateOf(false)
        private set

    @Volatile private var brenner: Brenner? = null
    private val faden = Executors.newSingleThreadExecutor { Thread(it, "LiDio-CD") }
    private val haupt = Handler(Looper.getMainLooper())

    private fun um(c: Context) = c.getSystemService(Context.USB_SERVICE) as UsbManager

    /** On start, when coming back, on plugging in or out. */
    fun pruefen(c: Context) {
        val da = runCatching { UsbBrenner.finden(um(c)).isNotEmpty() }.getOrDefault(false)
        angeschlossen = da
        if (!da) { schliessen(); inhalt = null }
    }

    /** Opens the drive (asks Android's permission once) and reads the disc. */
    fun einlesen(c: Context) {
        val g = UsbBrenner.finden(um(c)).firstOrNull() ?: run { meldung = tr("Kein Laufwerk angeschlossen."); return }
        if (!um(c).hasPermission(g)) {
            val i = Intent(FREIGABE).setPackage(c.packageName)
            um(c).requestPermission(g, PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            return
        }
        liest = true; meldung = null
        faden.execute {
            val e = runCatching {
                val b = brenner ?: UsbBrenner.oeffnen(um(c), g).also { brenner = it }
                // the drive needs a moment after the disc went in
                var versuche = 0
                while (b.mmc.bereit() != null && versuche++ < 20) Thread.sleep(500)
                if (b.mmc.bereit()?.keinMedium == true) throw IllegalStateException(tr("Keine CD eingelegt."))
                val toc = b.mmc.inhaltsverzeichnis()
                val audio = toc.spuren.filter { it.audio }
                if (audio.isEmpty()) throw IllegalStateException(tr("Das ist keine Audio-CD."))
                val text = b.mmc.cdTextLesen()
                val t80 = text?.get(0x80).orEmpty(); val t81 = text?.get(0x81).orEmpty()
                val titel = audio.map { s ->
                    // the data track of an enhanced CD ends 11 400 blocks earlier for its own session – not part of the music
                    CdTitel(s.nummer, s.start, toc.laenge(s), t80[s.nummer]?.takeIf { it.isNotBlank() } ?: tr("Titel {n}", "n" to s.nummer),
                        t81[s.nummer].orEmpty())
                }
                CdInhalt(t80[0]?.takeIf { it.isNotBlank() } ?: tr("Audio-CD"), t81[0].orEmpty(), titel, text != null)
            }
            haupt.post {
                liest = false
                e.onSuccess { inhalt = it }.onFailure { meldung = it.message ?: tr("Die CD ließ sich nicht lesen."); android.util.Log.w("LiDio", "CD", it) }
            }
        }
    }

    fun freigabe(c: Context, erlaubt: Boolean) { if (erlaubt) einlesen(c) else meldung = tr("LiDio darf das Laufwerk nicht verwenden.") }

    /** Audio blocks from the disc (the player's and the ripper's threads – the core serialises the commands). */
    fun lesen(lba: Long, n: Int, fehler: (Long) -> Unit = {}): ByteArray =
        (brenner ?: throw java.io.IOException(tr("Das Laufwerk ist nicht mehr da."))).mmc.audioLesen(lba, n, fehler)

    fun auswerfen() { val b = brenner ?: return; faden.execute { runCatching { b.mmc.auswerfen() } }; inhalt = null }

    fun titel(nummer: Int) = inhalt?.titel?.firstOrNull { it.nummer == nummer }

    private fun schliessen() { brenner?.let { b -> faden.execute { b.close() } }; brenner = null }

    /** For MainActivity: what the USB broadcasts mean. */
    fun usb(c: Context, i: Intent) {
        when (i.action) {
            UsbManager.ACTION_USB_DEVICE_ATTACHED, UsbManager.ACTION_USB_DEVICE_DETACHED -> pruefen(c)
            FREIGABE -> freigabe(c, i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
        }
    }
    val aktionen = listOf(UsbManager.ACTION_USB_DEVICE_ATTACHED, UsbManager.ACTION_USB_DEVICE_DETACHED, FREIGABE)
}

/**
 * The player's way to a CD title: a WAV made on the fly – a 44-byte header, then the title's audio blocks as the drive
 * reads them (2352 bytes = 1/75 s). Seeking jumps to the block; read ahead in pieces of 27 blocks.
 */
class CdDataSource : BaseDataSource(false) {
    private var uri: Uri? = null
    private var titel: CdTitel? = null
    private var pos = 0L
    private var ende = 0L
    private var puffer = ByteArray(0)
    private var pufferAb = -1L

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        val n = dataSpec.uri.host?.toIntOrNull() ?: dataSpec.uri.lastPathSegment?.toIntOrNull()
        val t = n?.let { CdLaufwerk.titel(it) } ?: throw java.io.IOException(tr("Dieser CD-Titel ist nicht mehr da."))
        titel = t
        transferInitializing(dataSpec)
        ende = 44 + t.bloecke * 2352
        pos = dataSpec.position
        transferStarted(dataSpec)
        return if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else ende - pos
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (pos >= ende) return C.RESULT_END_OF_INPUT
        val t = titel!!
        var n = 0
        while (n < length && pos < ende) {
            if (pos < 44) {
                val k = minOf(length - n, (44 - pos).toInt())
                wavKopf(t.bloecke * 2352).copyInto(buffer, offset + n, pos.toInt(), pos.toInt() + k)
                n += k; pos += k
                continue
            }
            val daten = pos - 44
            val block = daten / 2352
            val stueck = 27
            val von = block / stueck * stueck
            if (pufferAb != von) {
                val k = minOf(stueck.toLong(), t.bloecke - von).toInt()
                puffer = CdLaufwerk.lesen(t.start + von, k)
                pufferAb = von
            }
            val inPuffer = (daten - von * 2352).toInt()
            val k = minOf(length - n, puffer.size - inPuffer)
            if (k <= 0) break
            puffer.copyInto(buffer, offset + n, inPuffer, inPuffer + k)
            n += k; pos += k
        }
        if (n > 0) bytesTransferred(n)
        return if (n == 0) C.RESULT_END_OF_INPUT else n
    }

    override fun getUri(): Uri? = uri
    override fun close() { if (uri != null) { uri = null; transferEnded() } }

    companion object {
        fun wavKopf(daten: Long): ByteArray {
            val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt((36 + daten).toInt()).put("WAVE".toByteArray())
            b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(44100).putInt(44100 * 4).putShort(4).putShort(16)
            b.put("data".toByteArray()).putInt(daten.toInt())
            return b.array()
        }
    }
}

/**
 * Card 3ea010a2 step 2: ripping – each title as FLAC (the phone's own encoder) with its tags (from the CD-Text or typed in)
 * into Music/LiDio/<artist>/<album>/ on the phone; LiDio's own files show it at once. Read errors are counted and said.
 */
object CdRipper {
    class Stand(val titel: Int, val von: Int, val anteil: Float)

    /** Returns the files made (MediaStore URIs) and the blocks that stayed unreadable. */
    fun rippen(c: Context, inhalt: CdInhalt, welche: List<CdTitel>, abbruch: () -> Boolean, stand: (Stand) -> Unit): Pair<List<Uri>, Int> {
        val aus = mutableListOf<Uri>()
        var fehler = 0
        welche.forEachIndexed { i, t ->
            val name = "%02d %s.flac".format(t.nummer, t.titel).replace(Regex("""[\\/:*?"<>|]+"""), "_").take(120)
            val ordner = "Music/LiDio/" + listOf(t.interpret.ifBlank { inhalt.interpret }.ifBlank { tr("Unbekannt") }, inhalt.album)
                .joinToString("/") { it.replace(Regex("""[\\/:*?"<>|]+"""), "_").take(80) }
            val werte = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/flac")
                put(MediaStore.Audio.Media.RELATIVE_PATH, ordner)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = c.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, werte) ?: throw java.io.IOException(tr("Die Datei ließ sich nicht anlegen."))
            try {
                c.contentResolver.openOutputStream(uri)?.use { o ->
                    flac(o, t, inhalt, { fehler++ }, abbruch) { a -> stand(Stand(i + 1, welche.size, a)) }
                }
                c.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
                aus += uri
            } catch (e: Exception) {
                c.contentResolver.delete(uri, null, null)
                throw e
            }
        }
        return aus to fehler
    }

    /** One title as FLAC: Android's FLAC encoder makes the frames; LiDio writes the stream header with the tags around them. */
    private fun flac(o: java.io.OutputStream, t: CdTitel, inhalt: CdInhalt, fehler: (Long) -> Unit, abbruch: () -> Boolean, anteil: (Float) -> Unit) {
        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_FLAC, 44100, 2).apply {
            setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 27 * 2352)
            setInteger(MediaFormat.KEY_PCM_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_FLAC)
        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val info = MediaCodec.BufferInfo()
        val rahmen = java.io.ByteArrayOutputStream()
        var kopf: ByteArray? = null
        var block = 0L
        var eingabeEnde = false
        var zeit = 0L
        try {
            while (true) {
                if (abbruch()) throw java.io.InterruptedIOException(tr("Abgebrochen."))
                if (!eingabeEnde) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        if (block >= t.bloecke) { codec.queueInputBuffer(i, 0, 0, zeit, MediaCodec.BUFFER_FLAG_END_OF_STREAM); eingabeEnde = true }
                        else {
                            val k = minOf(27L, t.bloecke - block).toInt()
                            val d = CdLaufwerk.lesen(t.start + block, k, fehler)
                            codec.getInputBuffer(i)!!.apply { clear(); put(d) }
                            codec.queueInputBuffer(i, 0, d.size, zeit, 0)
                            zeit += k * 1_000_000L / 75
                            block += k
                            anteil(block.toFloat() / t.bloecke)
                        }
                    }
                }
                val o2 = codec.dequeueOutputBuffer(info, 10_000)
                if (o2 >= 0) {
                    val b = codec.getOutputBuffer(o2)!!
                    val d = ByteArray(info.size); b.position(info.offset); b.get(d)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) kopf = d else rahmen.write(d)
                    codec.releaseOutputBuffer(o2, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else if (o2 == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    codec.outputFormat.getByteBuffer("csd-0")?.let { bb -> kopf = ByteArray(bb.remaining()).also { bb.get(it) } }
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release()
        }
        o.write(flacKopf(kopf, t.bloecke * 588, tags(t, inhalt)))
        rahmen.writeTo(o)
    }

    private fun tags(t: CdTitel, inhalt: CdInhalt) = listOfNotNull(
        "TITLE=${t.titel}", "ARTIST=${t.interpret.ifBlank { inhalt.interpret }}", "ALBUM=${inhalt.album}",
        inhalt.interpret.takeIf { it.isNotBlank() }?.let { "ALBUMARTIST=$it" }, "TRACKNUMBER=${t.nummer}", "TRACKTOTAL=${inhalt.titel.size}")

    /** „fLaC“, STREAMINFO (from the encoder, with the number of samples), VORBIS_COMMENT with the tags as the last block. */
    fun flacKopf(csd: ByteArray?, proben: Long, tags: List<String>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write("fLaC".toByteArray())
        // the encoder's header: „fLaC“ + STREAMINFO (34 bytes), maybe more blocks – only STREAMINFO is kept
        val si = csd?.let { c ->
            var i = if (c.size >= 4 && String(c, 0, 4) == "fLaC") 4 else 0
            var gefunden: ByteArray? = null
            while (i + 4 <= c.size) {
                val typ = c[i].toInt() and 0x7F
                val n = ((c[i + 1].toInt() and 0xFF) shl 16) or ((c[i + 2].toInt() and 0xFF) shl 8) or (c[i + 3].toInt() and 0xFF)
                if (typ == 0 && i + 4 + n <= c.size) { gefunden = c.copyOfRange(i + 4, i + 4 + n); break }
                if (c[i].toInt() and 0x80 != 0) break
                i += 4 + n
            }
            gefunden
        } ?: throw java.io.IOException("FLAC: kein STREAMINFO")
        // total samples: 36 bits at byte 13 (low 4 bits) … 17
        si[13] = ((si[13].toInt() and 0xF0) or ((proben shr 32).toInt() and 0x0F)).toByte()
        si[14] = (proben shr 24).toByte(); si[15] = (proben shr 16).toByte(); si[16] = (proben shr 8).toByte(); si[17] = proben.toByte()
        out.write(byteArrayOf(0, 0, 0, 34)); out.write(si, 0, 34)
        val vc = java.io.ByteArrayOutputStream()
        fun le32(v: Int) = vc.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
        val hersteller = "LiDio".toByteArray()
        le32(hersteller.size); vc.write(hersteller)
        le32(tags.size)
        for (t in tags) { val b = t.toByteArray(Charsets.UTF_8); le32(b.size); vc.write(b) }
        val v = vc.toByteArray()
        out.write(byteArrayOf(0x84.toByte(), (v.size shr 16).toByte(), (v.size shr 8).toByte(), v.size.toByte()))
        out.write(v)
        return out.toByteArray()
    }
}
