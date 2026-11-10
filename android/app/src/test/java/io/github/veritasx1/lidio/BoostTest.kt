package io.github.veritasx1.lidio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Cards 437eb092 (volume boost) and 88a28fb0 (bass): the slider past 100 % and the settings, light and dark. Pictures with -Pshots=<folder>. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BoostTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val out = System.getProperty("lidio.shots")

    private fun shot(name: String) {
        compose.waitForIdle()
        if (out != null) compose.onAllNodes(androidx.compose.ui.test.isRoot()).onFirst().captureRoboImage("$out/$name.png")
    }

    @Before
    fun clean() { context.getSharedPreferences("einstellungen", 0).edit().clear().commit(); Dsp.boost(1f, false); Dsp.bass(0); Dsp.bassTame(false) }

    /** The Now Playing slider: without the boost as before; with it to 300 %, mark at a third, red, glow; a tap at ¾ is 225 %. */
    @Test
    fun sliderPast100() {
        var value by mutableFloatStateOf(0.8f)
        val white = Color.White
        compose.setContent {
            LiDioTheme(dark = true) {
                Column(Modifier.fillMaxSize().background(Color(0xFF2A2230)).padding(24.dp)) {
                    Label("Boost aus", 13f, color = white)
                    IosSlider(0.7f, {}, "aus", fill = white.copy(alpha = 0.9f), track = white.copy(alpha = 0.25f), thumb = false)
                    Label("Boost an", 13f, color = white, modifier = Modifier.padding(top = 24.dp))
                    IosSlider(value, { value = it }, "an", fill = white.copy(alpha = 0.9f), track = white.copy(alpha = 0.25f), thumb = false, top = 3f)
                    Label("Boost an, übersteuert", 13f, color = white, modifier = Modifier.padding(top = 24.dp))
                    IosSlider(2.6f, {}, "glüht", fill = white.copy(alpha = 0.9f), track = white.copy(alpha = 0.25f), thumb = false, top = 3f, clipping = true)
                    LevelMeter(-1f, white.copy(alpha = 0.55f), white, Modifier.padding(start = 26.dp, end = 28.dp, top = 10.dp))
                    Label("Pegel normal", 13f, color = white, modifier = Modifier.padding(top = 24.dp))
                    LevelMeter(0.6f, white.copy(alpha = 0.55f), white, Modifier.padding(start = 26.dp, end = 28.dp, top = 10.dp))
                }
            }
        }
        assertEquals(2, compose.onAllNodesWithText("100 %").fetchSemanticsNodes().size)      // the mark's label, on both boost sliders
        compose.mainClock.advanceTimeBy(500)
        shot("boost-regler-dunkel")
        compose.onNodeWithContentDescription("an").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.75f, height / 2f)) }
        assertEquals(2.25f, value, 0.01f)
        // Dragged over the mark: it holds at 100 % for a moment and shows the value.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("an").performTouchInput {
            down(androidx.compose.ui.geometry.Offset(width * 0.22f, height / 2f)); moveTo(androidx.compose.ui.geometry.Offset(width * 0.30f, height / 2f))
            moveTo(androidx.compose.ui.geometry.Offset(width * 0.35f, height / 2f))
        }
        assertEquals("holds at 100 %", 1f, value, 0.001f)
        compose.mainClock.advanceTimeBy(200)
        assertEquals(3, compose.onAllNodesWithText("100 %").fetchSemanticsNodes().size)      // … and the value over the thumb
        shot("boost-regler-ziehen")
        compose.onNodeWithContentDescription("an").performTouchInput { up() }
        compose.mainClock.autoAdvance = true
    }

    /** Settings › Wiedergabe: boost off from the start, a word of caution before it goes on; level meter; bass Aus · 1 · 2 · 3. */
    @Test fun settingsLight() = settings(false)
    @Test fun settingsDark() = settings(true)

    private fun settings(dark: Boolean) {
        run {
            val playback = Playback(context)
            val accounts = Accounts(context)
            val state = AppState(accounts, playback) { FakeServer() }
            assertFalse(playback.boost); assertEquals(0, playback.bass); assertFalse(playback.meter)
            compose.setContent { LiDioTheme(dark = dark) { Column(Modifier.background(Ink.grouped).verticalScroll(rememberScrollState())) { OfflineSettings(state) } } }
            compose.onNodeWithContentDescription("Lautstärke-Boost").performClick()
            compose.onNodeWithText("Lautstärke-Boost einschalten?").assertExists()
            shot(if (dark) "boost-hinweis-dunkel" else "boost-hinweis-hell")
            compose.onNodeWithText("Einschalten").performClick()
            assertTrue(playback.boost); assertTrue(Dsp.boostOn); assertEquals(3f, playback.maxVolume)
            // Card 109573d2: under the bass now stands the treble cut with the same steps – the first "2" is the bass.
            compose.onAllNodesWithText("2")[0].performClick()
            assertEquals(2, Dsp.bass); assertEquals(2, Settings(context).bass)
            compose.onAllNodesWithText("1")[1].performClick()
            assertEquals(1, Dsp.treble); assertEquals(1, Settings(context).treble)
            compose.onNodeWithText("Höhen absenken").assertExists()
            state.playback.changeTreble(0)
            compose.onNodeWithContentDescription("Pegelanzeige").performClick()
            assertTrue(Settings(context).meter)
            assertFalse(Dsp.bassTame)                                       // the bass taming: off from the start
            compose.onNodeWithContentDescription("Bass bei hohem Boost anpassen").performClick()
            assertTrue(Dsp.bassTame); assertTrue(Settings(context).bassTame)
            shot(if (dark) "boost-einstellungen-dunkel" else "boost-einstellungen-hell")
            // Off again: back to at most 100 %, LiDio adds nothing.
            compose.onNodeWithContentDescription("Lautstärke-Boost").performClick()
            assertFalse(playback.boost); assertFalse(Dsp.boostOn); assertEquals(1f, Dsp.boost)
            compose.onAllNodesWithText("3")[0].performClick(); compose.onAllNodesWithText("Aus")[0].performClick()
            assertEquals(0, Dsp.bass)
        }
    }
}
