package io.github.veritasx1.lidio

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Card a8fcbf19 (Michelle 14.10.2026): the phone switches dark → light while LiDio is open – the status bar icons must turn dark,
 *  also after a cover page closes, and back again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StatusBarTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun lightIcons() = compose.activity.window.let { WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightStatusBars }

    @Test
    fun theIconsFollowTheSwitchAndTheCoverPage() {
        var dark by mutableStateOf(true)
        var cover by mutableStateOf(false)
        compose.setContent { LiDioTheme(dark = dark) { if (cover) ImmersivePage(null) {} } }
        compose.runOnIdle { assertFalse(lightIcons()) }
        // Opened in the dark, the morning comes: dark icons on the light list.
        compose.runOnIdle { cover = true }
        compose.runOnIdle { dark = false }
        compose.runOnIdle { assertFalse("white on the cover", lightIcons()) }
        compose.runOnIdle { cover = false }
        compose.runOnIdle { assertTrue("dark after the cover page, not the value from the evening", lightIcons()) }
        // And in the evening back to white.
        compose.runOnIdle { dark = true }
        compose.runOnIdle { assertFalse(lightIcons()) }
    }
}
