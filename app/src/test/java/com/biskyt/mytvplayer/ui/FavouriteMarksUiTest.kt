package com.biskyt.mytvplayer.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.BuildConfig
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Favourites marked with a heart on their logo or poster wherever they're listed; series before movies; the version. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class FavouriteMarksUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    @Before
    fun setUp() = runBlocking {
        val pid = app.container.addHomeTv(provider, vod = true, guide = true)
        // Channel One and Kite Kidz, Paddington 2 and Line of Duty.
        listOf(101L, 103L).forEach { app.container.channels.setFavourite(pid, it, true) }
        app.container.vod.setFavourite(pid, CAT_MOVIE, 502, true)
        app.container.vod.setFavourite(pid, CAT_SERIES, 77, true)
    }

    @After
    fun tearDown() = provider.close()

    private fun show(start: Screen) {
        val navigator = navigators.new(start)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
    }

    private fun waitFor(text: String) = compose.waitForText(text, stepMs = 50)

    private fun hearts() = compose.onAllNodes(hasContentDescription("Favourite")).fetchSemanticsNodes().size

    /** Waits for [count] hearts (favourites are read after the list itself). */
    private fun waitForHearts(count: Int) = compose.waitAdvancingClock(stepMs = 50) { hearts() == count }

    private fun left(text: String) = compose.onNode(hasText(text) and hasClickAction()).fetchSemanticsNode().boundsInRoot.left

    private fun top(text: String) = compose.onNode(hasText(text)).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun `the tv guide marks favourite channels`() {
        show(Screen.Live(ChannelFilter.All, guide = true))
        waitFor("KITE KIDZ")
        waitForHearts(2)
    }

    @Test
    fun `the channel list marks favourite channels`() {
        show(Screen.Live(ChannelFilter.All))
        waitFor("KITE KIDZ")
        waitForHearts(2)
    }

    @Test
    fun `the movie grid marks favourite movies`() {
        show(Screen.Movies())
        waitFor("Paddington 2")
        waitForHearts(1)
    }

    @Test
    fun `search marks favourite series and movies, and lists series before movies`() {
        // "du": Dune (a movie) and Line of Duty (a favourite series).
        show(Screen.Search("du"))
        waitFor("Dune")
        waitFor("Line of Duty")
        waitForHearts(1)
        assertTrue(top("Line of Duty") < top("Dune"))
    }

    @Test
    fun `search marks favourite channels`() {
        show(Screen.Search("kite"))
        waitFor("KITE KIDZ")
        waitForHearts(1)
    }

    @Test
    fun `the top bar lists series before movies`() {
        show(Screen.Home)
        waitFor("Series")
        assertTrue(left("Series") < left("Movies"))
    }

    @Test
    fun `settings shows the app's version on the About row`() {
        show(Screen.Settings)
        waitFor("Playlists")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("About"))
        waitFor("Version ${BuildConfig.VERSION_NAME},")
    }
}
