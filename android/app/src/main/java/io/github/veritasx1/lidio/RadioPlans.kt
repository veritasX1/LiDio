package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Card 37c2cccc (R2): a planned recording – once, daily, on weekdays or on chosen days; until never / a date / a count; keeps
 *  all or the last N. The same fields as limby-aufnahme's liveradio.py on the Pi (one format for both places). */
data class RadioPlan(
    val id: String, val station: Station, val show: String, val start: String, val minutes: Int,
    /** 0 = Monday … 6 = Sunday; empty = once on [date]. */
    val days: List<Int>, val date: String? = null,
    /** "nie" | "datum" | "anzahl" and its value. */
    val until: String = "nie", val untilValue: String? = null,
    val keep: Int = 0, val paused: Boolean = false, val done: Int = 0,
    /** Where it runs: on the own server (true) or on this phone. */
    val onServer: Boolean = false,
    /** The next start (epoch s) as the server or the phone counts it; null = nothing more. */
    val next: Long? = null,
    /** Card b11efaae: a genre capture instead of one station – the genres, a country or null, how many stations. */
    val genres: List<String> = emptyList(), val land: String? = null, val stations: Int = 6,
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("sender", station.name).put("url", station.url).put("sendung", show)
        .put("start", start).put("dauer", minutes).put("tage", JSONArray(days)).put("datum", date)
        .put("bis", JSONObject().put("art", until).put("wert", untilValue)).put("behalten", keep).put("pausiert", paused)
        .put("logo", station.favicon).put("codec", station.codec).put("hls", station.hls).put("erledigt", done)
        .put("station", station.json()).put("genres", JSONArray(genres)).put("land", land).put("senderzahl", stations)

    /** „werktags · 19:20, 40 Min.“ */
    fun rhythm(): String {
        val when_ = when {
            days.isEmpty() -> date?.let { runCatching { RadioPlans.dayName(LocalDate.parse(it)) }.getOrNull() } ?: tr("einmalig")
            days.size == 7 -> tr("täglich")
            days == listOf(0, 1, 2, 3, 4) -> tr("werktags")
            else -> days.joinToString(", ") { RadioPlans.weekday(it) }
        }
        return tr("{wann} · {start}, {min} Min.", "wann" to when_, "start" to start, "min" to minutes)
    }

    companion object {
        fun of(o: JSONObject, onServer: Boolean): RadioPlan {
            val st = o.optJSONObject("station")?.let { Station.of(it) }
                ?: Station(o.optString("url").hashCode().toUInt().toString(16), o.optString("sender"), o.optString("url"),
                    favicon = o.optString("logo").ifBlank { null }, codec = o.optString("codec"), hls = o.optBoolean("hls"))
            val bis = o.optJSONObject("bis")
            val days = o.optJSONArray("tage")?.let { a -> (0 until a.length()).map { a.getInt(it) } } ?: emptyList()
            return RadioPlan(o.getString("id"), st, o.optString("sendung").ifBlank { st.name }, o.getString("start"), o.getInt("dauer"), days,
                o.optString("datum").ifBlank { null }?.takeIf { it != "null" }, bis?.optString("art")?.ifBlank { null } ?: "nie",
                bis?.opt("wert")?.toString()?.takeIf { it != "null" && it.isNotBlank() }, o.optInt("behalten"), o.optBoolean("pausiert"),
                o.optInt("erledigt"), onServer, o.optDouble("naechster").takeIf { !it.isNaN() }?.toLong(),
                o.optJSONArray("genres")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
                o.optString("land").ifBlank { null }?.takeIf { it != "null" }, o.optInt("senderzahl", 6))
        }
    }
}

object RadioPlans {
    private const val PREFS = "radioplaene"
    val revision = mutableIntStateOf(0)

    fun weekday(i: Int) = listOf(tr("Mo"), tr("Di"), tr("Mi"), tr("Do"), tr("Fr"), tr("Sa"), tr("So"))[i]
    fun duration(minutes: Int) = when {
        minutes < 60 -> tr("{min} Min.", "min" to minutes)
        minutes % 60 == 0 -> tr("{h} Std.", "h" to minutes / 60)
        else -> tr("{h} Std. {m} Min.", "h" to minutes / 60, "m" to minutes % 60)
    }
    fun weekdayLong(i: Int) = listOf(tr("Montag"), tr("Dienstag"), tr("Mittwoch"), tr("Donnerstag"), tr("Freitag"), tr("Samstag"), tr("Sonntag"))[i]
    fun dayName(d: LocalDate) = "%s %02d.%02d.".format(weekday(d.dayOfWeek.value - 1), d.dayOfMonth, d.monthValue)

    /** The starts (epoch s) of a plan between [from] and [to] (a running one counts from its start – catching up), with its limit. */
    fun starts(p: RadioPlan, from: Long, to: Long, zone: ZoneId = ZoneId.systemDefault()): List<Long> {
        val (hh, mm) = p.start.split(":").map { it.toInt() }
        val length = p.minutes * 60L
        if (p.days.isEmpty()) {
            val d = runCatching { LocalDate.parse(p.date) }.getOrNull() ?: return emptyList()
            val t = d.atTime(hh, mm).atZone(zone).toEpochSecond()
            return if (t > from - length && t < to) listOf(t) else emptyList()
        }
        val out = mutableListOf<Long>()
        var day = Instant.ofEpochSecond(from - length).atZone(zone).toLocalDate().minusDays(1)
        val limitDate = if (p.until == "datum") runCatching { LocalDate.parse(p.untilValue) }.getOrNull() else null
        while (true) {
            val t = LocalDateTime.of(day, java.time.LocalTime.of(hh, mm)).atZone(zone).toEpochSecond()
            if (t >= to) break
            if ((day.dayOfWeek.value - 1) in p.days && t > from - length) {
                if (limitDate != null && day.isAfter(limitDate)) break
                out += t
            }
            day = day.plusDays(1)
        }
        if (p.until == "anzahl") return out.take(((p.untilValue?.toIntOrNull() ?: 0) - p.done).coerceAtLeast(0))
        return out
    }

    fun nextStart(p: RadioPlan, now: Long = System.currentTimeMillis() / 1000): Long? =
        if (p.paused) null else starts(p, now, now + 400 * 86400L).firstOrNull()

    // ------------------------------------------------------------ on the server (through the Lader)
    fun serverPlans(account: Account, address: String): List<RadioPlan> {
        val a = Lader.live(account, address, "GET", "plaene").optJSONArray("plaene") ?: return emptyList()
        return (0 until a.length()).map { RadioPlan.of(a.getJSONObject(it), true) }
    }

    /** Saves a plan on the server; returns how many other recordings would run at the same time. */
    fun saveOnServer(account: Account, address: String, p: RadioPlan): Int {
        val body = p.json().apply { remove("id"); remove("erledigt"); remove("station") }
        val r = if (p.id.isEmpty()) Lader.live(account, address, "POST", "plaene", body) else Lader.live(account, address, "PUT", "plaene/${p.id}", body)
        revision.intValue++
        return r.optInt("ueberschneidungen")
    }

    fun deleteOnServer(account: Account, address: String, id: String) { Lader.live(account, address, "DELETE", "plaene/$id"); revision.intValue++ }

    // ------------------------------------------------------------ on the phone
    fun phonePlans(context: Context): List<RadioPlan> {
        val a = runCatching { JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("plaene", "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { runCatching { RadioPlan.of(a.getJSONObject(it), false) }.getOrNull() }.map { it.copy(next = nextStart(it)) }
    }

    private fun store(context: Context, plans: List<RadioPlan>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("plaene", JSONArray(plans.map { it.json() }).toString()).apply()
        revision.intValue++
        arm(context)
    }

    /** Saves a plan on the phone; returns how many other plans would record at the same time (shown, not refused). */
    fun saveOnPhone(context: Context, p: RadioPlan): Int {
        val plan = if (p.id.isEmpty()) p.copy(id = java.util.UUID.randomUUID().toString().take(10)) else p
        val others = phonePlans(context).filter { it.id != plan.id }
        store(context, others + plan)
        val n = nextStart(plan) ?: return 0
        return others.count { o -> starts(o, n, n + plan.minutes * 60L).any { it < n + plan.minutes * 60L } }
    }

    fun deleteOnPhone(context: Context, id: String) = store(context, phonePlans(context).filter { it.id != id })

    fun canWakeExactly(context: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** Sets the one alarm for the next start of all plans on the phone (and starts a show that is running now – catching up). */
    fun arm(context: Context) {
        val app = context.applicationContext
        val now = System.currentTimeMillis() / 1000
        val plans = phonePlans(app).filter { !it.paused }
        plans.forEach { p ->
            starts(p, now, now + 31).firstOrNull { it <= now + 30 && now < it + p.minutes * 60 - 30 }?.let { t -> begin(app, p, t) }
        }
        val next = plans.mapNotNull { p -> starts(p, now + 31, now + 400 * 86400L).firstOrNull() }.minOrNull()
        val am = app.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(app, 7, Intent(app, RadioPlanAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        am.cancel(pi)
        if (next == null) return
        val at = (next - 20) * 1000
        if (canWakeExactly(app)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    private fun begin(context: Context, p: RadioPlan, start: Long) {
        val key = "lauf:${p.id}:$start"
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(key, false) || RadioRecorder.running.containsKey("plan:" + p.id)) return
        prefs.edit().putBoolean(key, true).apply()
        // Michelle 10.12.: a one-time plan is done once it begins – it leaves „Geplante Aufnahmen“ (the recording shows above).
        val all = phonePlans(context).mapNotNull { if (it.id != p.id) it else if (it.days.isEmpty()) null else it.copy(done = it.done + 1) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("plaene", JSONArray(all.map { it.json() }).toString()).apply()
        // Card b11efaae: a genre capture looks its stations up when it begins (on Wi-Fi only, 2 GB at most).
        if (p.genres.isNotEmpty()) {
            GenreCapture.start(context, p.genres, p.land, (start + p.minutes * 60L) * 1000, p.stations, wifiOnly = !Wishes.mobileAllowed(context), limitGb = 2)
            revision.intValue++
            return
        }
        // Always silent: the recorder has its own stream, nothing is played (Olaf 10.12.).
        RadioRecorder.start(context, p.station, show = p.show, endsAt = (start + p.minutes * 60L) * 1000, keep = p.keep, key = "plan:" + p.id)
        revision.intValue++
    }
}

/** The alarm of the next planned recording: it begins it and sets the following one. */
class RadioPlanAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED || intent?.action == "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
            || intent?.action == null) RadioPlans.arm(context)
    }
}
