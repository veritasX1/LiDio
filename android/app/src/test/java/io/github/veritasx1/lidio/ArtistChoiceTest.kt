package io.github.veritasx1.lidio

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Card a2888dc6 (Olaf 13.10.2026): a tap on "Michael Jackson & Janet Jackson" offers each of them, like Apple Music – here with
 *  made-up artists. Pictures with -Pshots=<folder>. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArtistChoiceTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val out = System.getProperty("lidio.shots")
    private val server = FakeServer(listOf(
        Artist("x1", "Alma Nord") to emptyList(), Artist("x2", "Bert Süd") to emptyList(),
        Artist("x3", "Alma Nord & Bert Süd") to emptyList(), Artist("x5", "Funk & Funke") to emptyList(),
        Artist("x8", "Zora Ost, Bert Süd") to emptyList()), prefixSearch = true)

    private fun state(): AppState {
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Navidrome, "http://test", "test", "geheim", "Navidrome (Test)"))
        return AppState(accounts, Playback(context)) { server }.apply { probe = { _, _ -> true }; modern = false }
    }

    @Before
    fun clean() { context.getSharedPreferences("konten", 0).edit().clear().commit(); LoadCache.clear() }

    @Test
    fun aDuetOffersBothArtists() {
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.runOnIdle { state.openArtist(Track("t1", "Zusammen", "Alma Nord & Bert Süd", "Zusammen")) }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Bert Süd").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Alma Nord").onFirst().assertExists()
        if (out != null) compose.onAllNodes(androidx.compose.ui.test.isDialog()).onFirst().captureRoboImage("$out/interpret-auswahl.png")
        compose.onAllNodesWithText("Bert Süd").onFirst().performClick()
        compose.waitForIdle()
        assertNull(state.artistChoice)
        assertEquals(Route.ArtistPage("x2", "Bert Süd"), state.stack().last())
    }

    @Test
    fun aBandStaysWhole() {
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.runOnIdle { state.openArtist(Track("t2", "Lied", "Funk & Funke", "Album")) }
        compose.waitUntil(3000) { state.artistChoice == null }
        assertEquals(Route.ArtistPage("", "Funk & Funke"), state.stack().last())
    }

    @Test
    fun aSingleArtistOpensDirectly() {
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.runOnIdle { state.openArtist(Track("t3", "Kreis", "Kreis Quartett", "Rundgang")) }
        compose.waitForIdle()
        assertNull(state.artistChoice)
        assertEquals(Route.ArtistPage("", "Kreis Quartett"), state.stack().last())
    }

    @Test
    fun oneKnownPartOffersItAndTheCredit() {
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.runOnIdle { state.openCredit(Route.ArtistPage("x8", "Zora Ost, Bert Süd")) }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Bert Süd").fetchSemanticsNodes().isNotEmpty() }
        // The sheet's title and its last row both read the credit.
        compose.onAllNodesWithText("Zora Ost, Bert Süd").assertCountEquals(2)
        compose.onAllNodesWithText("Zora Ost, Bert Süd")[1].performClick()
        compose.waitForIdle()
        assertNull(state.artistChoice)
        assertEquals(Route.ArtistPage("x8", "Zora Ost, Bert Süd"), state.stack().last())
    }
}
