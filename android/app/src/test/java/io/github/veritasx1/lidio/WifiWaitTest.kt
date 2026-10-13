package io.github.veritasx1.lidio

import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowNetworkCapabilities

/** Card 492deb31 (Michelle 13.10.2026): off WLAN with "Nur über WLAN laden" on, the internet's titles wait as well, and go on
 *  at once with "Auch über Mobilfunk laden". (The sheet at the ↓ of a server playlist is checked on the phone: a Compose test of
 *  it here made ScreensTest's player tests hang in the full run.) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class WifiWaitTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** Mobile data: a network with internet, but metered. */
    @Before
    fun mobile() {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, caps)
        Settings(context).wifiOnly = true
        context.getSharedPreferences("konten", 0).edit().clear().commit()
    }

    @After
    fun tidy() {
        WebDownloads.jobs.forEach { WebDownloads.remove(context, it.id) }
        Settings(context).wifiOnly = true
    }

    @Test
    fun internetTitlesWaitForWifi() {
        assertFalse(Settings(context).unmetered())
        assertFalse(WebDownloads.mayLoad(context))
        WebDownloads.add(context, listOf(WebHit("https://example.org/watch?v=michelle1", "Michelle Testton 01", "Die Testtöne")))
        ShadowLooper.idleMainLooper()
        assertNull("no download service off WLAN", shadowOf(context).nextStartedService)
        assertTrue(WebDownloads.waitsForWifi)
        assertEquals(WebJob.State.Waiting, WebDownloads.jobs.single().state)
        // "Auch über Mobilfunk laden": the same switch as in the settings – the queue goes on at once.
        Offline.allowMobile(context)
        ShadowLooper.idleMainLooper()
        assertEquals(WebLoadService::class.java.name, shadowOf(context).nextStartedService?.component?.className)
        assertFalse(Settings(context).wifiOnly)
    }
}
