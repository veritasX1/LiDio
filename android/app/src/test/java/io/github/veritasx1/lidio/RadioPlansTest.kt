package io.github.veritasx1.lidio

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** Card 37c2cccc (R2): the plans count their starts like limby-aufnahme's liveradio.py on the Pi. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadioPlansTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val st = Station("s1", "Testwelle", "http://127.0.0.1:9/live")
    private val monday = LocalDate.of(2026, 12, 14).atStartOfDay(zone).toEpochSecond()

    @Test fun startsFollowTheRhythmAndItsLimit() {
        val p = RadioPlan("", st, "Morgen", "06:00", 60, listOf(0, 1, 2, 3, 4))
        val week = RadioPlans.starts(p, monday, monday + 7 * 86400, zone)
        assertEquals(5, week.size)
        assertEquals(6, java.time.Instant.ofEpochSecond(week[0]).atZone(zone).hour)
        assertEquals(2, RadioPlans.starts(p.copy(until = "anzahl", untilValue = "3", done = 1), monday, monday + 7 * 86400, zone).size)
        assertEquals(2, RadioPlans.starts(p.copy(until = "datum", untilValue = "2026-12-15"), monday, monday + 7 * 86400, zone).size)
        assertEquals(1, RadioPlans.starts(RadioPlan("", st, "x", "20:00", 30, emptyList(), "2026-12-16"), monday, monday + 7 * 86400, zone).size)
        // a show that runs since 10 minutes is still found (catching up after the phone was off)
        val tenPast = monday + 6 * 3600 + 600
        assertTrue(RadioPlans.starts(p, tenPast, tenPast + 31, zone).any { it <= tenPast && tenPast < it + 3600 })
    }

    @Test fun plansOnThePhoneAreKeptAndTheirOverlapsCounted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tomorrow = LocalDate.now().plusDays(1).toString()
        assertEquals(0, RadioPlans.saveOnPhone(context, RadioPlan("", st, "Eins", "10:00", 60, emptyList(), tomorrow)))
        assertEquals(1, RadioPlans.saveOnPhone(context, RadioPlan("", st.copy(id = "s2"), "Zwei", "10:30", 60, emptyList(), tomorrow)))
        val plans = RadioPlans.phonePlans(context)
        assertEquals(setOf("Eins", "Zwei"), plans.map { it.show }.toSet())
        assertTrue(plans.all { it.next != null })
        RadioPlans.deleteOnPhone(context, plans.first().id)
        assertEquals(1, RadioPlans.phonePlans(context).size)
        val back = RadioPlan.of(plans.first().json(), false)
        assertEquals(plans.first().copy(next = null, onServer = false), back.copy(next = null))
    }
}
