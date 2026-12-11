package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import java.util.concurrent.ConcurrentHashMap

/** Card b11efaae (R5, Olaf 11.12.: „über einen bestimmten zeitraum lieder verschiedener genres aufnehmen, die dann benannt und
 *  abgelegt werden“ – Audials' mass recording after its public guides): for a while the most listened stations of the chosen
 *  genres run silently side by side; every whole song becomes „Interpret – Titel“ in Radio-Mitschnitte/<Genre>/<Interpret>/,
 *  tagged with that genre (the rules of R3: whole songs only, no shows or adverts, no doubles across all stations).
 *  On Wi-Fi only by default, a cap on stations (≤ 10) and on the data, and at the end one notification with a count per genre. */
object GenreCapture {
    const val PREFIX = "genre:"
    const val MAX_STATIONS = 10
    /** Below this the phone needs its room – nothing starts, a running capture stops. */
    private const val SPACE_MB = 300L

    private class Session(val counts: ConcurrentHashMap<String, Int>, val limitBytes: Long, val wifiOnly: Boolean)
    @Volatile private var session: Session? = null

    fun running(): List<Recording> = RadioRecorder.running.filterKeys { it.startsWith(PREFIX) }.values.toList()

    /** „rock“ → „Rock“: the name a genre's folder and tag get. */
    fun shown(tag: String) = tag.trim().replaceFirstChar { it.titlecase() }

    /** The stations to listen to: in turn one per genre, the most listened first, none twice, only streams that can name their
     *  songs (Icecast/Shoutcast MP3 or AAC – HLS carries no titles). */
    fun pick(byGenre: Map<String, List<Station>>, max: Int): List<Pair<String, Station>> {
        // Michelle 11.12.: SWR3 and 1LIVE carry „rock“ too – full-service stations (news, talk, public radio …) go to the end.
        val usable = byGenre.mapValues { (_, list) -> list.filter { !it.hls && it.url.isNotBlank() && it.codec.uppercase().let { c -> "MP3" in c || "AAC" in c } }
            .sortedBy { st -> if (st.tags.any { t -> t.lowercase().trim() in FULL_SERVICE }) 1 else 0 } }
        val taken = LinkedHashMap<String, Pair<String, Station>>()
        val cursor = usable.keys.associateWith { 0 }.toMutableMap()
        while (taken.size < max) {
            var added = false
            for ((g, list) in usable) {
                if (taken.size >= max) break
                var i = cursor.getValue(g)
                while (i < list.size && list[i].id in taken) i++
                if (i < list.size) { taken[list[i].id] = g to list[i]; added = true; i++ }
                cursor[g] = i
            }
            if (!added) break
        }
        return taken.values.toList()
    }

    private val FULL_SERVICE = setOf("news", "talk", "information", "public radio", "news talk", "variety", "ard", "wdr", "ndr", "swr", "br",
        "hr", "mdr", "rbb", "bbc", "adult contemporary", "community radio", "local news", "sports", "politics")

    /** Tags of the catalogue that are no music genre – countries, regions, languages, programme kinds (Michelle 11.12.). */
    private val NOT_GENRES = setOf("news", "talk", "information", "public radio", "community radio", "local", "local news", "music", "radio",
        "fm", "am", "webradio", "internet radio", "online radio", "entretenimiento", "entertainment", "noticias", "variety", "sports", "sport",
        "politics", "culture", "kultur", "regional", "commercial", "college radio", "university radio", "student radio", "religious", "talk & speech",
        "news talk", "hits", "top 40", "misc", "various", "musica", "música", "musik", "station", "government", "comedy", "educational")
    private val PLACES: Set<String> by lazy {
        val names = HashSet<String>()
        for (c in java.util.Locale.getISOCountries()) {
            val l = java.util.Locale.Builder().setRegion(c).build()
            names += l.getDisplayCountry(java.util.Locale.ENGLISH).lowercase(); names += l.getDisplayCountry(java.util.Locale.GERMAN).lowercase()
        }
        names + setOf("usa", "us", "uk", "united states", "america", "north america", "south america", "latin america", "europe", "western europe",
            "eastern europe", "asia", "africa", "oceania", "middle east", "caribbean", "scandinavia", "balkan", "deutsch", "german", "english",
            "spanish", "french", "italian", "russian", "arabic", "español", "português", "portuguese", "dutch", "polish", "turkish", "greek")
    }

    /** Whether a catalogue tag is a music genre worth offering. */
    fun isGenre(tag: String): Boolean {
        val t = tag.lowercase().replace('-', ' ').replace('_', ' ').trim()
        return t.length >= 2 && t !in NOT_GENRES && t !in PLACES && !t.endsWith(" news") && !t.startsWith("news ")
    }

    /** One genre's stations: asked again (the catalogue answers a quick series of questions now and then with an error), then
     *  the list the genre's page asked for (kept), else nothing – told at the end (Michelle 11.12.: „80s“ came back empty). */
    private fun stationsOf(context: Context, g: String, country: String?): List<Station> {
        repeat(3) { attempt ->
            runCatching { Radio.stations(context, StationQuery.Genre(g, 40, country)) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
            Thread.sleep(1500L * (attempt + 1))
        }
        return runCatching { Radio.stations(context, StationQuery.Genre(g, 100, country)) }.getOrNull() ?: emptyList()
    }

    private fun freeMb(context: Context) = (RadioRecorder.snippetsFolder(context).apply { mkdirs() }.usableSpace) / 1_000_000

    /** What stands in the way of a start now, or null. */
    fun obstacle(context: Context, genres: List<String>, wifiOnly: Boolean): String? = when {
        genres.isEmpty() -> tr("Bitte mindestens ein Genre wählen.")
        running().isNotEmpty() -> tr("Ein Genre-Mitschnitt läuft schon.")
        wifiOnly && !Wishes.onWifi(context) -> tr("Kein WLAN. Mobilfunk erlaubt der Schalter „Mitschnitte auch über Mobilfunk“.")
        freeMb(context) < SPACE_MB -> tr("Zu wenig freier Speicher auf dem Handy.")
        else -> null
    }

    /** Starts (the stations are looked up on a thread – also from a plan's alarm); a text when it cannot start at all. */
    fun start(context: Context, genres: List<String>, country: String?, endsAt: Long, stations: Int, wifiOnly: Boolean, limitGb: Int): String? {
        val app = context.applicationContext
        obstacle(app, genres, wifiOnly)?.let { return it }
        val s = Session(ConcurrentHashMap(), limitGb * 1_000_000_000L, wifiOnly)
        session = s
        Thread({
            val byGenre = genres.associateWith { g -> stationsOf(app, g, country) }
            val chosen = pick(byGenre, stations.coerceIn(1, MAX_STATIONS))
            val missing = genres.filter { g -> chosen.none { it.first == g } }
            if (missing.isNotEmpty() && chosen.isNotEmpty())
                tell(app, tr("Genre-Mitschnitt ohne {genres}", "genres" to missing.joinToString(", ") { shown(it) }),
                    tr("Für diese Genres fand das Senderverzeichnis gerade keine passenden Sender – die übrigen laufen."))
            if (chosen.isEmpty()) {
                session = null
                tell(app, tr("Genre-Mitschnitt nicht gestartet"), tr("Für diese Genres fand das Senderverzeichnis keine passenden Sender."))
                return@Thread
            }
            chosen.forEach { (g, st) ->
                RadioRecorder.start(app, st, show = st.name, endsAt = endsAt, split = true, key = PREFIX + st.id, genre = shown(g),
                    onSong = { _, _ -> s.counts.merge(shown(g), 1, Int::plus) })
            }
            watch(app, s)
        }, "Genre-Mitschnitt").apply { isDaemon = true }.start()
        return null
    }

    /** Watches the running capture: Wi-Fi, the data cap, the free room – and tells the counts at the end. */
    private fun watch(context: Context, s: Session) {
        var why: String? = null
        while (running().isNotEmpty()) {
            Thread.sleep(15_000)
            if (running().isEmpty()) break
            why = when {
                s.wifiOnly && !Wishes.onWifi(context) -> tr("Das Handy ist nicht mehr im WLAN.")
                running().sumOf { it.size } >= s.limitBytes -> tr("Die eingestellte Datenmenge ist erreicht.")
                freeMb(context) < SPACE_MB -> tr("Der Speicher des Handys wird knapp.")
                else -> null
            }
            if (why != null) { stop(); break }
        }
        while (running().isNotEmpty()) Thread.sleep(1000)        // the last songs are being finished
        if (session === s) session = null
        tell(context, tr("Genre-Mitschnitt fertig: {n} Lieder", "n" to s.counts.values.sum()), summary(s.counts) + (why?.let { " – $it" } ?: ""))
    }

    /** „Rock 21, 80er 16“. */
    fun summary(counts: Map<String, Int>): String =
        counts.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key} ${it.value}" }.ifEmpty { tr("Kein vollständiges Lied") }

    fun stop() = running().forEach { RadioRecorder.stop(it.key) }

    /** The stand-in station of a planned genre capture (it looks its stations up when it begins). */
    fun planStation(genres: List<String>) = Station(PREFIX + genres.joinToString(","), tr("Genre-Mitschnitt"), "")

    private fun tell(context: Context, title: String, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Genre-Mitschnitt"), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 3, context.packageManager.getLaunchIntentForPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE)
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else Notification.Builder(context))
            .setSmallIcon(R.drawable.media3_notification_small_icon).setAutoCancel(true).setContentIntent(open)
            .setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).build()
        runCatching { manager.notify(("genre" + title).hashCode(), n) }
    }
    private const val CHANNEL = "genre-mitschnitt"
}
