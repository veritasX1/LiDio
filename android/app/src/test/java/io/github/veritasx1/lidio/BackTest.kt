package io.github.veritasx1.lidio

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Card 2cb73d7c: the system's back goes one level back in every tab – Start, Neu and Suchen have no root route, so a single
 *  pushed page there is already a level. Only on a tab's top level does back leave the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private fun state() = AppState(Accounts(context), Playback(context)) { FakeServer(emptyList()) }

    @Test fun oneLevelBackInEveryTab() {
        val state = state()
        for (tab in Tab.entries) {
            state.tab = tab
            assertFalse("$tab: top level leaves the app", state.canGoBack())
            state.open(Route.AlbumPage("a1"))
            state.open(Route.AlbumPage("a2"))
            assertTrue(state.canGoBack()); assertTrue(state.back())
            assertEquals(Route.AlbumPage("a1"), state.stack().last())
            assertTrue("$tab: one pushed page goes back", state.canGoBack()); assertTrue(state.back())
            assertFalse(state.canGoBack()); assertFalse(state.back())
        }
    }

    @Test fun searchKeepsItsWords() {
        val state = state()
        state.searchQuery = "Coldplay"; state.searchScope = SearchScope.Alben
        state.tab = Tab.Search; state.open(Route.AlbumPage("a1")); state.back()
        assertEquals("Coldplay", state.searchQuery); assertEquals(SearchScope.Alben, state.searchScope)
    }
}
