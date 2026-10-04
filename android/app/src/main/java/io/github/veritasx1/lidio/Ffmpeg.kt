@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.veritasx1.lidio

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** LiDio's own small FFmpeg (native/lidio_ffmpeg.c, built by native/build-ffmpeg.sh): formats Android can't open. */
object Ffmpeg {
    val available: Boolean = runCatching { System.loadLibrary("lidioffmpeg") }.isSuccess

    @JvmStatic external fun open(fd: Int): Long
    @JvmStatic external fun sampleRate(handle: Long): Int
    @JvmStatic external fun channels(handle: Long): Int
    @JvmStatic external fun durationUs(handle: Long): Long
    @JvmStatic external fun tags(handle: Long): Array<String?>
    @JvmStatic external fun cover(handle: Long): ByteArray?
    @JvmStatic external fun read(handle: Long, buffer: ByteArray, offset: Int, length: Int): Int
    @JvmStatic external fun seek(handle: Long, sample: Long): Boolean
    @JvmStatic external fun close(handle: Long)

    const val SCHEME = "lidio-ffmpeg"
    fun wrap(uri: String) = "$SCHEME:" + Uri.encode(uri)
    fun unwrap(uri: Uri): Uri = Uri.parse(Uri.decode(uri.encodedSchemeSpecificPart))   // decoded once – the inner address keeps its own %-codes

    /** Tags through FFmpeg, for files Android's reader doesn't understand (or leaves gaps in, like the year). */
    fun tags(context: Context, uri: Uri): Tags? {
        if (!available) return null
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val h = open(pfd.fd)
                if (h == 0L) return@use null
                try {
                    val t = tags(h)
                    fun n(i: Int) = t[i]?.substringBefore('/')?.trim()?.toIntOrNull()
                    Tags(t[0], t[1], t[2], t[3], n(4), n(5), t[6]?.take(4)?.toIntOrNull(), t[7], (durationUs(h) / 1_000_000).toInt(), cover(h))
                } finally { close(h) }
            }
        }.getOrNull()
    }
}

/** A 44-byte WAV header for 16-bit PCM. */
object Wav {
    const val HEADER = 44
    fun header(rate: Int, channels: Int, samples: Long): ByteArray {
        val block = channels * 2
        val data = (samples * block).coerceAtMost(0xFFFFFFFFL - 36)
        return ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt((36 + data).toInt()); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort()); putInt(rate); putInt(rate * block)
            putShort(block.toShort()); putShort(16)
            put("data".toByteArray()); putInt(data.toInt())
        }.array()
    }

    /** The output sample a byte position of the WAV stream stands for. */
    fun sampleAt(position: Long, channels: Int) = ((position - HEADER).coerceAtLeast(0)) / (channels * 2)
}

/** Plays a file through LiDio's FFmpeg: the player sees a WAV stream; a jump to a byte position becomes a jump to the
 *  exact sample. */
class FfmpegDataSource(private val context: Context) : BaseDataSource(false) {
    private var handle = 0L
    private var pfd: android.os.ParcelFileDescriptor? = null
    private var header = ByteArray(0)
    private var position = 0L
    private var remaining = 0L
    private var uri: Uri? = null
    private var channels = 2

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        val file = Ffmpeg.unwrap(dataSpec.uri)
        pfd = context.contentResolver.openFileDescriptor(file, "r") ?: throw IOException("Datei nicht lesbar")
        handle = Ffmpeg.open(pfd!!.fd)
        if (handle == 0L) throw IOException("FFmpeg kann die Datei nicht öffnen")
        val rate = Ffmpeg.sampleRate(handle); channels = Ffmpeg.channels(handle)
        val samples = Ffmpeg.durationUs(handle) * rate / 1_000_000
        header = Wav.header(rate, channels, samples)
        val total = Wav.HEADER + samples * channels * 2
        position = dataSpec.position
        if (position > Wav.HEADER) Ffmpeg.seek(handle, Wav.sampleAt(position, channels))
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else (total - position).coerceAtLeast(0)
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining <= 0) return C.RESULT_END_OF_INPUT
        var n: Int
        if (position < Wav.HEADER) {
            n = minOf(length, (Wav.HEADER - position).toInt())
            System.arraycopy(header, position.toInt(), buffer, offset, n)
        } else {
            n = Ffmpeg.read(handle, buffer, offset, minOf(length.toLong(), remaining).toInt())
            if (n <= 0) return C.RESULT_END_OF_INPUT
        }
        position += n; remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (handle != 0L) { Ffmpeg.close(handle); handle = 0L }
        pfd?.close(); pfd = null
        if (uri != null) { uri = null; transferEnded() }
    }
}

/** Files on the phone go straight to their source – FFmpeg for lidio-ffmpeg:, Android for content:/file: – and never through
 *  the caches (copying what is already on the phone would only fill "Zuletzt gehört"); http(s) goes through the caches. */
class RoutingDataSource(private val context: Context, private val cached: DataSource, private val direct: DataSource) : DataSource {
    private var current: DataSource = cached
    override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
        cached.addTransferListener(transferListener); direct.addTransferListener(transferListener)
    }
    override fun open(dataSpec: DataSpec): Long {
        current = when (dataSpec.uri.scheme) {
            Ffmpeg.SCHEME -> FfmpegDataSource(context)
            "content", "file" -> direct
            else -> cached
        }
        return current.open(dataSpec)
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int) = current.read(buffer, offset, length)
    override fun getUri(): Uri? = current.uri
    override fun close() = current.close()
    override fun getResponseHeaders(): Map<String, List<String>> = current.responseHeaders
}
