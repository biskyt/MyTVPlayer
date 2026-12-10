package com.biskyt.mytvplayer.ui

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mytvplayer.ItemOptionsActivity
import com.biskyt.mytvplayer.MainActivity
import com.biskyt.mytvplayer.data.LauncherSync
import com.biskyt.mytvplayer.data.LauncherTarget
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.VOD_MOVIE
import com.biskyt.mytvplayer.data.db.WatchProgressEntity
import com.biskyt.mytvplayer.testutil.FakeProvider
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.addHomeTv
import com.biskyt.mytvplayer.testutil.createUiEmptyComposeRule
import com.biskyt.mytvplayer.testutil.waitAdvancingClock
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.home.LauncherScreen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A launcher (MyTVLauncher) asks for the options of a card on the TV's home screen (Continue watching, or a favourite): the app shows
 * the same options as on Home, over the launcher, and does what is chosen (the owner, 2026-12-10).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class ItemOptionsUiTest {
    @get:Rule val compose = createUiEmptyComposeRule()

    private val provider = FakeProvider()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private var pid = 0L
    private lateinit var film: WatchProgressEntity

    @Before
    fun setUp() = runBlocking {
        pid = app.container.addHomeTv(provider, vod = true)
        film = WatchProgressEntity(pid, VOD_MOVIE, 501, 600_000, 6_000_000, System.currentTimeMillis(), "Dune", null)
        app.container.vod.saveProgress(film)
        app.container.channels.setFavourite(pid, 102, true)
        app.container.vod.setFavourite(pid, CAT_MOVIE, 701, true)
        // The launcher has the app's cards only with "Show on the TV's home screen" on.
        app.container.settings.update { it.copy(launcherRows = true) }
    }

    @After
    fun tearDown() = provider.close()

    /** As the launcher asks: by the action, for the app's package, with the card's key. */
    private fun request(key: String) =
        Intent("${app.packageName}.action.ITEM_OPTIONS").setPackage(app.packageName).putExtra(ItemOptionsActivity.EXTRA_KEY, key)

    private fun options(key: String = LauncherSync.cardKey(film)) = ActivityScenario.launch<ItemOptionsActivity>(request(key))

    private fun tap(text: String) = compose.onNode(hasText(text) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)

    /** Closed: finishing (Robolectric does not go on to destroy it). */
    private fun ActivityScenario<ItemOptionsActivity>.waitClosed() = compose.waitAdvancingClock(50) {
        var finishing = false
        onActivity { finishing = it.isFinishing }
        finishing
    }

    @Test
    fun `the launcher finds the options in a task of their own, out of the recent apps`() {
        val info: ActivityInfo = app.packageManager.resolveActivity(request("x"), PackageManager.MATCH_DEFAULT_ONLY)!!.activityInfo
        assertEquals(ItemOptionsActivity::class.java.name, info.name)
        assertTrue(info.exported)
        assertEquals("", info.taskAffinity.orEmpty())
        assertTrue(info.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0)
        // Its own task, also when the launcher does not ask for a new one.
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, info.launchMode)
    }

    @Test
    fun `Remove takes the film off Continue watching, and the options close`() {
        options().use {
            compose.waitForText("Remove from Continue watching")
            tap("Remove from Continue watching")
            it.waitClosed()
            compose.waitAdvancingClock(50) { runBlocking { app.container.vod.progress(pid, VOD_MOVIE, 501) } == null }
            assertNull("nothing opens in the app", app.container.launcherScreen.value)
        }
    }

    @Test
    fun `Resume plays it in the app, as the card does, and the options close`() {
        options().use {
            compose.waitForText("Resume")
            tap("Resume")
            it.waitClosed()
        }
        val opened = shadowOf(app).nextStartedActivity
        assertNotNull("the app opens", opened)
        assertEquals(MainActivity::class.java.name, opened.component?.className)
        assertEquals(
            LauncherScreen(pid, Screen.VodPlayer(pid, 501, null, continueSeries = true)),
            app.container.launcherScreen.value
        )
    }

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `a favourite channel's card has Home's options, without Move, and Remove from favourites works`() {
        options("$pid:102").use {
            compose.waitForText("Remove from favourites")
            assertFalse("the launcher cannot show a card moving", shown("Move"))
            tap("Remove from favourites")
            it.waitClosed()
        }
        compose.waitAdvancingClock(50) { runBlocking { 102L !in app.container.favourites.order(pid, CAT_LIVE) } }
    }

    @Test
    fun `a favourite film's card has Home's options, without Move`() {
        options("$pid:${LauncherTarget.MOVIE_PAGE}:701").use {
            compose.waitForText("Remove from favourites")
            assertFalse(shown("Move"))
            tap("Remove from favourites")
            it.waitClosed()
        }
        compose.waitAdvancingClock(50) { runBlocking { app.container.vod.favouriteCard(pid, CAT_MOVIE, 701) } == null }
    }

    @Test
    fun `a card of another playlist than the one shown closes at once`() {
        // A second playlist with the same favourite, while the first is shown: its card may open, but not now.
        val other = runBlocking {
            app.container.addHomeTv(provider).also {
                app.container.channels.setFavourite(it, 102, true)
                app.container.settings.update { s -> s.copy(activePlaylistId = pid) }
            }
        }
        options("$other:102").use { it.waitClosed() }
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `with the home screen rows off, the options close at once`() {
        runBlocking { app.container.settings.update { it.copy(launcherRows = false) } }
        options().use { it.waitClosed() }
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `a card that is gone closes at once, with nothing shown`() {
        options("$pid:$VOD_MOVIE:999").use { it.waitClosed() }
        assertNull(shadowOf(app).nextStartedActivity)
        options("not a key").use { it.waitClosed() }
        assertNull(shadowOf(app).nextStartedActivity)
        assertNull(app.container.launcherScreen.value)
    }
}
