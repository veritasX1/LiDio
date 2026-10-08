package io.github.veritasx1.lidio

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Card f9a9581e (Olaf 08.10.): „Winamp by default deaktiviert“ – a switch for the whole of Winamp. New users never meet
 *  it; who used it before the update (Olaf, Erika) keeps it; off, its equalizer and balance do not touch the sound. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WinampModeTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val prefs get() = context.getSharedPreferences("winamp", 0)
    private val server = FakeServer()

    @Before
    fun clean() {
        context.getSharedPreferences("konten", 0).edit().clear().commit()
        prefs.edit().clear().commit()
    }

    @Test
    fun offFromTheStartAndDecidedOnce() {
        val w = WinampSettings(context)
        assertFalse(w.mode)
        assertFalse(w.on)
        assertTrue(prefs.contains(WinampSettings.MODE))   // written at once: a later Winamp setting does not switch it on
        prefs.edit().putBoolean("an", true).commit()
        assertFalse(WinampSettings(context).mode)
    }

    @Test
    fun whoUsedWinampKeepsIt() {
        // Before the update: the bolt was tapped once (Winamp view open or not), or a skin or the lock screen chosen.
        for (before in listOf<(android.content.SharedPreferences.Editor) -> Unit>(
            { it.putBoolean("an", true) }, { it.putBoolean("an", false) }, { it.putString("skin", "abc.wsz") }, { it.putBoolean("sperr", true) })) {
            prefs.edit().clear().also(before).commit()
            assertTrue(WinampSettings(context).mode)
        }
        prefs.edit().clear().putBoolean("an", true).commit()
        val w = WinampSettings(context)
        assertTrue(w.on)   // the view itself stays as it was
    }

    @Test
    fun offTheEqualizerIsSilent() {
        prefs.edit().clear().putBoolean(WinampSettings.MODE, false).putBoolean("eqAn", true).putFloat("b0", 9f).putFloat("balance", 0.5f).commit()
        Dsp.load(context)
        assertFalse(Dsp.eqOn)
        assertEquals(0f, Dsp.balance)
        val w = WinampSettings(context)
        w.switchMode(true)
        assertTrue(Dsp.eqOn)
        w.switchMode(false)
        assertFalse(Dsp.eqOn)
        assertFalse(w.on)
    }

    @Test
    fun noBoltWithoutTheMode() {
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Navidrome, "http://test", "test", "geheim", "Navidrome (Test)"))
        val state = AppState(accounts, Playback(context)) { server }.apply { probe = { _, _ -> true } }
        state.playback.preview(server.tracks[2], server.tracks.take(12))
        state.nowPlaying = true
        compose.setContent { LiDioTheme(dark = true) { LiDioApp(state) } }
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithContentDescription("Winamp-Ansicht").fetchSemanticsNodes().size)
        compose.runOnIdle { state.winamp.switchMode(true) }
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithContentDescription("Winamp-Ansicht").fetchSemanticsNodes().size)
    }
}
