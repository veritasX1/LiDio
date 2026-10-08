package io.github.veritasx1.lidio

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Card 93611f35 (Olaf's choice 08.10.): LiDio ships no Milkdrop presets – they carry no licence. On request it fetches a
 *  fixed ZIP, checks it and each chosen file, keeps only the selection; anything off, and nothing is kept. Invented data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MilkPresetsTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val one = "[preset00]\nzoom=1.01\n".toByteArray()
    private val two = "[preset00]\nzoom=0.99\n".toByteArray()

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> files.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    private fun serve(bytes: ByteArray) = TinyHttp { "base64:" + java.util.Base64.getEncoder().encodeToString(bytes) }

    private fun choice(zip: ByteArray, oneSha: String = sha(one)) = MilkPresets.Choice("unused", sha(zip), zip.size.toLong(), "notice",
        listOf(Triple("pack/A/eins.milk", "A/eins.milk", oneSha), Triple("pack/B/zwei.milk", "B/zwei.milk", sha(two))))

    @Before
    fun clean() { MilkPresets.remove(context); context.getSharedPreferences("konten", 0).edit().clear().commit() }

    @Test
    fun noPresetsInTheApp() {
        assertTrue(context.assets.list("milkdrop").isNullOrEmpty())
        assertFalse(MilkPresets.installed(context))
        assertEquals(emptyList<File>(), Milk.presets(context))
        val real = MilkPresets.choice(context)
        assertEquals(240, real.files.size)
        assertTrue(real.url.startsWith("https://github.com/projectM-visualizer/presets-cream-of-the-crop/archive/"))
    }

    @Test
    fun loadsOnlyTheCheckedSelection() {
        val bytes = zip("pack/A/eins.milk" to one, "pack/B/zwei.milk" to two, "pack/C/fremd.milk" to "x".toByteArray())
        val http = serve(bytes)
        var seen = 0L
        MilkPresets.install(context, "http://127.0.0.1:${http.port}/p.zip", { done, _ -> seen = done }, choice(bytes))
        http.close()
        assertEquals(bytes.size.toLong(), seen)
        val kept = MilkPresets.dir(context).walk().filter { it.isFile && it.extension == "milk" }.map { it.relativeTo(MilkPresets.dir(context)).path }.sorted().toList()
        assertEquals(listOf("A/eins.milk", "B/zwei.milk"), kept)   // the unlisted one stays in the ZIP, and the ZIP is gone
        assertFalse(File(context.cacheDir, "milkdrop.zip").exists())
    }

    @Test
    fun anythingOffKeepsNothing() {
        val bytes = zip("pack/A/eins.milk" to one, "pack/B/zwei.milk" to two)
        for (wrong in listOf(choice(bytes).let { MilkPresets.Choice(it.url, "0".repeat(64), it.zipBytes, it.notice, it.files) },   // other ZIP
                             choice(bytes, oneSha = "1".repeat(64)))) {                                                         // other file
            val http = serve(bytes)
            try { MilkPresets.install(context, "http://127.0.0.1:${http.port}/p.zip", choice = wrong); fail("angenommen") } catch (_: java.io.IOException) { }
            http.close()
            assertFalse(MilkPresets.dir(context).exists())
        }
    }

    @Test
    fun noticeBeforeLoading() {
        val accounts = Accounts(context)
        accounts.save(Account("test", ServerKind.Navidrome, "http://test", "test", "geheim", "Navidrome (Test)"))
        val state = AppState(accounts, Playback(context)) { FakeServer() }.apply { probe = { _, _ -> true } }
        var opened = false
        compose.setContent { LiDioTheme(dark = false) { LiDioApp(state) } }
        compose.runOnIdle { state.withMilkPresets { opened = true } }
        compose.waitForIdle()
        compose.onNodeWithText("Die Milkdrop-Presets kommen von projectM (github.com)", substring = true).assertExists()
        assertFalse(opened)   // nothing is fetched or opened before the tap on „Laden“
    }
}
