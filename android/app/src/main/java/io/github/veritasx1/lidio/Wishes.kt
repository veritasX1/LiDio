package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONArray
import org.json.JSONObject

/** Card 0ffe48fb (R4, Olaf 10.12.: „Ja, bau die Wunschliste für Radio-Mitschnitte“): a wish is an artist (any of their songs)
 *  or „Interpret – Titel“ (that one song). */
data class Wish(val artist: String, val title: String = "") {
    fun label() = if (title.isEmpty()) artist else "$artist – $title"
}

/** The wish list and „Abhören“: several stations run silently for a while, only wished songs are kept (the rules of R3 – whole
 *  songs, „Interpret – Titel“, no doubles). Without an own server there is no list of what every station plays, so listening is
 *  done on purpose, for a set time and by default only on Wi-Fi (a station costs about 1 MB a minute). All stays on the phone. */
object Wishes {
    private const val PREFS = "radio"
    private const val KEY = "wunschliste"
    const val PREFIX = "wunsch:"
    const val MAX_STATIONS = 6
    val revision = mutableIntStateOf(0)

    fun all(context: Context): List<Wish> = runCatching {
        val a = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]"))
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Wish(it.optString("interpret"), it.optString("titel")) } }
    }.getOrDefault(emptyList())

    private fun save(context: Context, list: List<Wish>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, JSONArray(list.map { JSONObject().put("interpret", it.artist).put("titel", it.title) }).toString()).apply()
        revision.intValue++
    }

    /** „Interpret – Titel“ or only „Interpret“; null when there is nothing. */
    fun parse(text: String): Wish? {
        val (a, t) = RadioRecorder.splitSong(text.trim())
        return when {
            a.isNotEmpty() && t.isNotEmpty() -> Wish(a, t)
            t.isNotEmpty() -> Wish(t)
            else -> null
        }
    }

    fun add(context: Context, w: Wish) {
        val list = all(context)
        if (list.none { norm(it.artist) == norm(w.artist) && norm(it.title) == norm(w.title) }) save(context, list + w)
    }

    fun remove(context: Context, w: Wish) = save(context, all(context).filterNot { it == w })

    internal fun norm(x: String) = x.lowercase().replace(Regex("\\W+"), " ").trim()

    /** „Adele“ wants „Adele“ and „Adele feat. X“; „Hello“ wants „Hello“ and „Hello (Radio Edit)“. */
    fun matches(w: Wish, artist: String, title: String): Boolean {
        val wa = norm(w.artist)
        if (wa.isEmpty() || !" ${norm(artist)} ".contains(" $wa ")) return false
        if (w.title.isEmpty()) return true
        val t = norm(title); val wt = norm(w.title)
        return t == wt || t.startsWith("$wt ")
    }

    fun wanted(list: List<Wish>, artist: String, title: String): Wish? = list.firstOrNull { matches(it, artist, title) }

    // ---- Abhören ----

    /** Olaf 11.12. („ich habe unlimited data … in den einstellungen kann man das ja einstellen“): listening and genre captures
     *  also over mobile data – one setting for both, off from the start. Single and planned recordings use any network anyway. */
    fun mobileAllowed(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("mobil", false)
    fun allowMobile(context: Context, on: Boolean) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("mobil", on).apply(); revision.intValue++ }

    fun listening(): List<Recording> = RadioRecorder.running.filterKeys { it.startsWith(PREFIX) }.values.toList()

    fun onWifi(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** Starts listening; a text for the listener when it cannot. */
    fun listen(context: Context, stations: List<Station>, minutes: Int, wifiOnly: Boolean): String? {
        val app = context.applicationContext
        if (all(app).isEmpty()) return tr("Die Wunschliste ist leer.")
        if (stations.isEmpty()) return tr("Bitte mindestens einen Sender wählen.")
        if (wifiOnly && !onWifi(app)) return tr("Kein WLAN. Mobilfunk erlaubt der Schalter „Mitschnitte auch über Mobilfunk“.")
        val ends = System.currentTimeMillis() + minutes * 60_000L
        stations.take(MAX_STATIONS).forEach { s ->
            RadioRecorder.start(app, s, show = s.name, endsAt = ends, split = true, key = PREFIX + s.id,
                want = { a, t -> wanted(all(app), a, t) != null },
                onSong = { a, t -> fulfilled(app, a, t) })
        }
        if (wifiOnly) Thread({
            while (listening().isNotEmpty()) {
                Thread.sleep(20_000)
                if (listening().isNotEmpty() && !onWifi(app)) {
                    stop()
                    tell(app, tr("Abhören beendet"), tr("Das Handy ist nicht mehr im WLAN."))
                }
            }
        }, "Wunschliste-WLAN").apply { isDaemon = true }.start()
        return null
    }

    fun stop() = listening().forEach { RadioRecorder.stop(it.key) }

    /** A wished song is in „Radio-Mitschnitte“: told; a wish for exactly this song is fulfilled and goes. */
    private fun fulfilled(context: Context, artist: String, title: String) {
        val list = all(context)
        val w = wanted(list, artist, title)
        if (w != null && w.title.isNotEmpty()) save(context, list - w)
        tell(context, tr("Wunsch erfüllt"), "$artist – $title")
    }

    private fun tell(context: Context, title: String, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Wunschliste"), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 2, context.packageManager.getLaunchIntentForPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE)
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else Notification.Builder(context))
            .setSmallIcon(R.drawable.media3_notification_small_icon).setAutoCancel(true).setContentIntent(open)
            .setContentTitle(title).setContentText(text).build()
        runCatching { manager.notify(("wunsch" + text).hashCode(), n) }
    }
    private const val CHANNEL = "wunschliste"
}
