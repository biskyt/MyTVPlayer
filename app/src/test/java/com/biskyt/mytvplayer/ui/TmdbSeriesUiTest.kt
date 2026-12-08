package com.biskyt.mytvplayer.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.FakeTmdb
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.backOnPanel
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.settle
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForEnabled
import com.biskyt.mytvplayer.testutil.waitForFocus
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.common.formatDate
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The series page with TMDB's data: an episode with no plot from the provider gets TMDB's (the provider's own wins),
 * and an episode's options end with the show's: Cast and crew, About and the links. Without a key, TMDB is not asked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class TmdbSeriesUiTest {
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

    /** Line of Duty's page on series 1, with the options of its episode called [name] open. */
    private fun options(name: String) {
        val navigator = navigators.new(Screen.SeriesDetails(playlistId, 77, season = 1))
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText(name)
        compose.onNode(hasText(name) and hasClickAction()).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForText("Mark as watched")
    }

    /** The options' Cast and crew, from the top down: the episode's, then the show's. */
    private fun castAndCrew(): List<SemanticsNodeInteraction> {
        val all = compose.onAllNodes(hasText("Cast and crew") and hasClickAction())
        return all.fetchSemanticsNodes().indices.sortedBy { all[it].fetchSemanticsNode().boundsInRoot.top }.map { all[it] }
    }

    /** Which of the options' two Cast and crew has the focus (0: the episode's, 1: the show's), or -1. */
    private fun focusedCastAndCrew(): Int {
        val focused = compose.onAllNodes(hasText("Cast and crew") and isFocused()).fetchSemanticsNodes().firstOrNull() ?: return -1
        return castAndCrew().indexOfFirst { it.fetchSemanticsNode().boundsInRoot.top == focused.boundsInRoot.top }
    }

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun click(text: String) = compose.onNode(hasText(text) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun `an episode with no plot from the provider gets TMDB's`() {
        tmdb.use(app.container)
        // Episode 2 has no description from the provider: with TMDB's, its options offer one.
        options("Episode 2")
        compose.waitForText("Episode description")
        click("Episode description")
        compose.waitForText("TMDB's second.")
    }

    @Test
    fun `the provider's own plot wins over TMDB's`() {
        tmdb.use(app.container)
        options("Episode 1")
        // The show's options come once TMDB has answered; its season's episodes are asked for too.
        compose.waitForText("THE SHOW")
        compose.waitAdvancingClock { "tv/31917/season/1" in tmdb.requests }
        click("Episode description")
        compose.waitForText("First.")
        compose.settle()
        assertTrue(!shown("TMDB's first."))
    }

    @Test
    fun `an episode's options end with the show's Cast and crew, About and links`() {
        tmdb.use(app.container)
        options("Episode 1")
        compose.waitForText("THIS EPISODE") // headings are in upper case
        compose.waitForText("THE SHOW")
        compose.waitForText("Cast and crew")
        compose.waitForText("Links")
        compose.waitForEnabled("About this show")
        click("About this show")
        compose.waitForText("BBC Two")
        // Back goes back to the episode's options, on About this show (the owner, 2026-11-26).
        compose.backOnPanel()
        compose.waitForFocus("About this show")
        compose.waitForText("THIS EPISODE")
    }

    @Test
    fun `an episode's own Cast and crew lists who is in it and who made it, and its description who directed and wrote it`() {
        tmdb.use(app.container)
        options("Episode 1")
        compose.waitForText("THE SHOW")
        // Two Cast and crew: the episode's (first, under This episode) and the show's.
        compose.waitAdvancingClock { compose.onAllNodes(hasText("Cast and crew") and isEnabled()).fetchSemanticsNodes().size == 2 }
        compose.onAllNodes(hasText("Cast and crew") and hasClickAction())[0].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText("Neil Morrissey") // a guest star
        assertTrue(shown("Vicky McClure")) // the show's cast who are in it
        assertTrue(shown("David Caffrey"))
        assertTrue(!shown("Martin Compston")) // the show's cast who are not
        // Back goes back to the options, on the Cast and crew used: the episode's, then the show's (by place, not name).
        compose.backOnPanel()
        compose.waitAdvancingClock(stepMs = 50) { focusedCastAndCrew() == 0 }
        castAndCrew()[1].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText("Martin Compston")
        compose.backOnPanel()
        compose.waitAdvancingClock(stepMs = 50) { focusedCastAndCrew() == 1 }
    }

    @Test
    fun `an episode's description says who directed and wrote it`() {
        tmdb.use(app.container)
        options("Episode 1")
        click("Episode description")
        compose.waitForText("Directed by David Caffrey · Written by Jed Mercurio")
    }

    @Test
    fun `the page says whether the series goes on, its seasons and episodes, and when the next episode is shown`() {
        tmdb.use(app.container)
        val navigator = navigators.new(Screen.SeriesDetails(playlistId, 77, season = 1))
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Continuing · 6 seasons · 36 episodes")
        compose.waitForText("Next episode: ${formatDate(LocalDate.parse(FakeTmdb.NEXT_EPISODE))} · S7E1")
    }

    @Test
    fun `a series with a TMDB trailer offers Play trailer, which opens its YouTube page`() {
        tmdb.use(app.container)
        options("Episode 1")
        compose.waitForEnabled("Play trailer")
        click("Play trailer")
        val started = shadowOf(app).nextStartedActivity
        assertEquals("https://www.youtube.com/watch?v=${FakeTmdb.SERIES_TRAILER}", started.dataString)
    }

    @Test
    fun `without a TMDB key, the episode's options have TMDB's under both headings`() {
        tmdb.use(app.container, key = null)
        options("Episode 2")
        compose.waitForText("THIS EPISODE") // headings are in upper case
        compose.waitForText("THE SHOW")
        compose.waitForText("About this show")
        compose.settle()
        assertTrue(!shown("Episode description"))
        assertEquals(emptyList<String>(), tmdb.requests)
    }
}
