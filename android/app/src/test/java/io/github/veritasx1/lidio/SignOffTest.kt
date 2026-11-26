package io.github.veritasx1.lidio

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Michelle 26.11.: one tap on „Diesen Server abmelden“ took Erika's only Emby away unnoticed – now it asks first. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignOffTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val server = FakeServer()

    @Before @After
    fun clean() { context.getSharedPreferences("konten", 0).edit().clear().commit() }

    @Test fun signingOffTheOnlyOwnServerAsksAndWarns() {
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Navidrome, "http://test", "test", "geheim", "Navidrome (Test)"))
        val state = AppState(accounts, Playback(context)) { server }.apply { probe = { _, _ -> true } }
        state.open(Route.Servers)
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.waitForIdle()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Diesen Server abmelden"))
        compose.onNodeWithText("Diesen Server abmelden").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Das ist dein einziger eigener Server", substring = true).assertExists()
        assertEquals(1, accounts.all().size)            // nothing gone yet
        compose.onNodeWithText("Abbrechen").performClick()
        compose.waitForIdle()
        assertEquals(1, accounts.all().size)
        compose.onNodeWithText("Diesen Server abmelden").performClick()
        compose.onNodeWithText("Abmelden").performClick()
        compose.waitForIdle()
        assertEquals(0, accounts.all().size)
    }
}
