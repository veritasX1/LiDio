package io.github.veritasx1.lidio

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Card 93f6a101 (Michelle): LiDio ships FFmpeg and projectM (LGPL) and Jellyfin's FFmpeg decoder (GPL) – Einstellungen ›
 *  Lizenzen names each with its full text, like LiMail and LiCal; nothing of the private app is in the list. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LicensesTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val server = FakeServer()

    @Before
    fun clean() { context.getSharedPreferences("konten", 0).edit().clear().commit() }

    @Test
    fun licencesWithFullTexts() {
        val json = context.assets.open("lizenzen.json").use { it.readBytes().decodeToString() }
        // Nothing of the private variant may be named (Olaf 08.10.: decision A): checked against the publishing mirror's own
        // word list, so the public source names none of those words itself. Without that script on this computer: skipped.
        for (pattern in forbiddenWords()) assertTrue(pattern, Regex(pattern).find(json) == null)
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Navidrome, "http://test", "test", "geheim", "Navidrome (Test)"))
        val state = AppState(accounts, Playback(context)) { server }.apply { probe = { _, _ -> true } }
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.runOnIdle { state.open(Route.Licenses) }
        compose.waitForIdle()
        compose.onNodeWithText("FFmpeg (eigener Build, nur Audio)").assertExists()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("projectM"))
        compose.onNodeWithText("projectM").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("GNU LESSER GENERAL PUBLIC LICENSE", substring = true).assertExists()
    }

    /** The patterns ~/Projekte/veroeffentlichen/publish.py refuses for LiDio (empty without that script). */
    private fun forbiddenWords(): List<String> {
        val script = java.io.File(System.getProperty("user.home"), "Projekte/veroeffentlichen/publish.py")
        if (!script.exists()) return emptyList()
        val block = Regex(""""LiDio":\s*\{.*?"forbidden":\s*\[(.*?)\]""", RegexOption.DOT_MATCHES_ALL).find(script.readText())?.groupValues?.get(1)
            ?: error("publish.py: Wortliste für LiDio nicht gefunden")
        return Regex("""r"((?:[^"\\]|\\.)*)"""").findAll(block).map { it.groupValues[1] }.toList().also { check(it.isNotEmpty()) }
    }
}
