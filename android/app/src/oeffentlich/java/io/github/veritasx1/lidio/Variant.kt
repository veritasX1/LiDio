package io.github.veritasx1.lidio

import android.content.Context

/** The public LiDio: music only from the own server and the own folders – no loading from YouTube & Co. (card 1843f577). */
object Variant {
    const val PRIVATE = false
    fun engine(context: Context): WebEngine? = null
    fun webServer(context: Context): MusicServer? = null
}
