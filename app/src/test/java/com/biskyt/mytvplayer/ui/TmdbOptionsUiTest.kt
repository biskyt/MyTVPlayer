package com.biskyt.mytvplayer.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.FakeTmdb
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.settle
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForEnabled
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TMDB's options in More… are always there, so that the menu does not change when TMDB answers (the owner,
 * 2026-12-08): greyed out until TMDB has their data, and without a TMDB key they open the key panel.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class TmdbOptionsUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val tmdb = FakeTmdb()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private var playlistId = 0L

    @Before
    fun setUp() = runBlocking {
        playlistId = app.container.addHomeTv(provider, vod = true)
    }

    @After
    fun tearDown() {
        provider.close()
        tmdb.close()
    }

    /** Dune's page, with More… open. */
    private fun filmMore() {
        val navigator = navigators.new(Screen.MovieDetails(playlistId, 501))
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("More…")
        compose.onNode(hasText("More…") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText("Add to favourites")
    }

    private fun option(text: String) = compose.onNode(hasText(text) and hasClickAction())

    @Test
    fun `without a TMDB key, TMDB's options are there and ask for a key`() {
        tmdb.use(app.container, key = null)
        filmMore()
        for (text in listOf("Play trailer", "Cast and crew", "More like this", "Links")) compose.waitForText(text)
        assertFalse(app.container.askTmdbKey.value)
        option("Cast and crew").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitAdvancingClock { app.container.askTmdbKey.value }
        // Nothing was asked of TMDB.
        assertTrue(tmdb.requests.isEmpty())
    }

    @Test
    fun `with a TMDB key, an option TMDB has no data for is greyed out and does nothing`() {
        tmdb.searchFindsNothing = true
        tmdb.use(app.container)
        filmMore()
        compose.waitAdvancingClock { "search/movie" in tmdb.requests }
        compose.settle()
        option("Cast and crew").assert(isNotEnabled())
        option("Cast and crew").performSemanticsAction(SemanticsActions.OnClick)
        compose.settle()
        assertFalse(app.container.askTmdbKey.value)
        assertFalse(compose.onAllNodes(hasText("Timothée Chalamet")).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `a key added while the page is open brings TMDB's options to life`() {
        tmdb.use(app.container, key = null)
        filmMore()
        compose.waitForText("Cast and crew")
        runBlocking { app.container.settings.update { it.copy(tmdbKey = FakeTmdb.TEST_KEY) } }
        // Greyed out while TMDB is asked, then it opens the cast.
        compose.waitForEnabled("Cast and crew")
        option("Cast and crew").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText("Timothée Chalamet")
    }
}
