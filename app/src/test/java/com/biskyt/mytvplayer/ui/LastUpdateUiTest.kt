package com.biskyt.mytvplayer.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.common.formatCount
import com.biskyt.mytvplayer.ui.common.formatDaySecondsRange
import com.biskyt.mytvplayer.ui.common.formatSeconds
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Misc settings › Last update: each part of the last update, or that none has run yet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class LastUpdateUiTest {
    @get:Rule val compose = createUiComposeRule()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    @After
    fun tearDown() = provider.close()

    /** Misc settings, then its Last update row. */
    private fun openLastUpdate() {
        val navigator = navigators.new(Screen.MiscSettings)
        compose.setContent { MyTvTheme { NavHost(remember { navigator }) { ScreenContent(it) } } }
        compose.waitForText("Last update")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Last update"))
        compose.onNode(hasText("Last update") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test
    fun `before any update, the page says that none has run`() {
        openLastUpdate()
        compose.waitForText("No update has run since this version was installed.")
    }

    @Test
    fun `after an update, the page shows its channels, movies and series, and guide`() {
        val c = app.container
        runBlocking {
            val id = c.addHomeTv(provider)
            c.playlists.get(id)?.let { c.epg.ensureProviderSource(it, c.playlists.client(it).xmltvUrl()) }
            assertTrue(c.sync.refreshNow(id).isSuccess)
        }
        val s = c.updateStats.stats.value

        openLastUpdate()
        compose.waitForText("Channels")
        compose.waitForText("${formatCount(s.channels!!.channels!!)} channels")
        // When each part started and ended, with the seconds.
        val channels = s.channels!!
        compose.waitForText(formatDaySecondsRange(channels.startedAt, channels.endedAt))
        // Each part's download time, after how long it took.
        compose.waitForText("· download ${formatSeconds(s.channels!!.downloadMs!!)}")
        compose.waitForText("Movies and series")
        compose.waitForText("Movies: ${formatCount(s.vod!!.movies!!)} · Series: ${formatCount(s.vod!!.series!!)}")
        compose.waitForText("TV guide")
    }
}
