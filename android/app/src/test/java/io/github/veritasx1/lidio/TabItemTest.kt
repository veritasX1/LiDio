package io.github.veritasx1.lidio

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Card 3110c2da (Michelle, 200 %: „Media..“, „Podca..“): tab labels keep their size; with a large font, holding a tab shows it big. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TabItemTest {
    @get:Rule val compose = createComposeRule()

    private fun tab(scale: Float, onSelect: () -> Unit = {}) {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                var large by remember { mutableStateOf(false) }
                if (large) LargeContent(Symbol.Book, "Hörbücher")
                Column(Modifier.tabItem("Hörbücher", true, { large = it }, onSelect)) {
                    SymbolIcon(Symbol.Book, Ink.tint, 26f.let { androidx.compose.ui.unit.Dp(it) })
                    UnscaledText {
                        Label("Hörbücher", 10f, 600)
                        assertEquals(1f, LocalDensity.current.fontScale)
                    }
                }
            }
        }
    }

    private fun count() = compose.onAllNodesWithText("Hörbücher", useUnmergedTree = true).fetchSemanticsNodes().size

    private fun hold(): Int {
        compose.onNodeWithContentDescription("Hörbücher").performTouchInput { down(center); advanceEventTime(1200); move() }
        compose.waitForIdle()
        val held = count()
        compose.onNodeWithContentDescription("Hörbücher").performTouchInput { up() }
        compose.waitForIdle()
        return held
    }

    @Test fun largeFontHoldingShowsItBig() {
        tab(2f)
        assertEquals(1, count())
        assertEquals(2, hold())          // the label and the viewer in the middle
        assertEquals(1, count())         // let go: gone
    }

    @Test fun normalFontHoldingShowsNothing() {
        tab(1f)
        assertEquals(1, hold())
    }

    @Test fun aTabIsATabAndATapChooses() {
        var chosen = 0
        tab(1f) { chosen++ }
        val node = compose.onNodeWithContentDescription("Hörbücher").fetchSemanticsNode()
        assertEquals(Role.Tab, node.config[SemanticsProperties.Role])
        assertEquals(true, node.config[SemanticsProperties.Selected])
        compose.onNodeWithContentDescription("Hörbücher").performClick()
        compose.waitForIdle()
        assertEquals(1, chosen)
    }
}
