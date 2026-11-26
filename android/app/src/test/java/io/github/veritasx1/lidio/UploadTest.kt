package io.github.veritasx1.lidio

import android.net.Uri
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Cards dec75df3 and 76cc06c2 (Michelle 13.10.2026): the upload list – "Entfernen" whole, the row unchanged while swiping,
 *  the playlist switch with its state, and an empty name after a finished upload. Pictures with -Pshots=<folder>. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UploadTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val out = System.getProperty("lidio.shots")
    private val server = FakeServer()

    private fun shot(name: String) {
        compose.waitForIdle()
        if (out != null) compose.onAllNodes(androidx.compose.ui.test.isRoot()).onFirst().captureRoboImage("$out/$name.png")
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.onFirst() = this[0]

    private fun state(): AppState {
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Navidrome, "http://test", "test", "geheim", "Navidrome (Test)"))
        return AppState(accounts, Playback(context)) { server }.apply { probe = { _, _ -> true }; modern = false }
    }

    @Before
    fun clean() { context.getSharedPreferences("konten", 0).edit().clear().commit(); Uploads.items.clear(); Uploads.asPlaylist.clear(); Uploads.message = null }

    @After
    fun tidy() { Uploads.items.clear(); Uploads.asPlaylist.clear(); Uploads.message = null }

    @Test
    fun halfSwipeShowsTheWholeWord() {
        Uploads.items += Uploads.Item(Uri.parse("content://test/1"), "01 Michelle Testton.flac", 7_969_177L)
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { UploadScreen(state, server) } }
        compose.onNodeWithText("01 Michelle Testton.flac").performTouchInput {
            down(centerRight - androidx.compose.ui.geometry.Offset(10f, 0f))
            repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(-30f, 0f)) }
        }
        shot("upload-wischen")
        compose.onNodeWithText("01 Michelle Testton.flac").performTouchInput { up() }
        shot("upload-wischen-ruhe")
        // The word in the red field fits ("Entfernen", not "Entfern…"); the row slides left like iOS Mail.
        val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText("Entfernen").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(layout)
        assertEquals(false, layout.first().hasVisualOverflow)
    }

    @Test
    fun nameIsEmptyAfterAFinishedUpload() {
        Uploads.items += Uploads.Item(Uri.parse("content://test/1"), "01 Michelle Testton 01.flac", 7_969_177L)
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { UploadScreen(state, server) } }
        compose.onNodeWithContentDescription("Name des Albums oder der CD").performTextInput("Michelle Testton 01")
        compose.onNodeWithText("Michelle Testton 01").assertExists()
        // What Uploads.start does when every file went up.
        compose.runOnIdle { Uploads.items.clear(); Uploads.finished++ }
        compose.onNodeWithText("Michelle Testton 01").assertDoesNotExist()
        compose.onNodeWithText("Album, CD oder Künstler").assertExists()
    }

    @Test
    fun playlistSwitchTellsItsState() {
        Uploads.items += Uploads.Item(Uri.parse("content://test/1"), "01 Michelle Testton.flac", 7_969_177L)
        val state = state()
        compose.setContent { LiDioTheme(dark = false) { UploadScreen(state, server) } }
        val switch = compose.onNodeWithContentDescription("Als Playlist anlegen")
        assertEquals(ToggleableState.Off, switch.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
        switch.performClick()
        assertEquals(ToggleableState.On, switch.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
    }

    /** Card 9ce60f07 (Olaf 26.11.): the name taken from the first file loses its number, "CD 1 TRACK 16" and "(320)". */
    @Test fun batchNameFromFile() {
        assertEquals("And Love Said No...", Uploads.batchName("And Love Said No... CD 1 TRACK 16 (320).mp3"))
        assertEquals("Razorblade Romance", Uploads.batchName("Razorblade Romance CD 1 TRACK 12 (320).mp3"))
        assertEquals("HIM - Sigillum Diaboli", Uploads.batchName("01 - HIM - Sigillum Diaboli.mp3"))
        assertEquals("Greatest Hits", Uploads.batchName("Greatest Hits [FLAC].zip"))
        assertEquals("Best Of", Uploads.batchName("Best Of [24bit 96kHz].zip"))
        assertEquals("Album (Deluxe Edition)", Uploads.batchName("Album (Deluxe Edition).zip"))
        assertEquals("Song (Live)", Uploads.batchName("07. Song (Live).flac"))
        assertEquals("2Pac - Changes", Uploads.batchName("2Pac - Changes.mp3"))
        assertEquals("1999", Uploads.batchName("1999.mp3"))
        assertEquals("(320)", Uploads.batchName("(320).mp3"))
        // A Lader from before 26.11. only takes letters, digits, "-", "." and " " as the folder.
        assertEquals("Test _320__ Mix _ Co _ Don_t", Lader.oldBatch("Test (320), Mix & Co – Don't"))
        assertEquals("Größte Hits 2", Lader.oldBatch("Größte Hits 2"))
    }
}
