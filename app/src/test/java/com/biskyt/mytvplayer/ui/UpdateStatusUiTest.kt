package com.biskyt.mytvplayer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.tv.material3.MaterialTheme
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.data.GuideStep
import com.biskyt.mytvplayer.data.ListCount
import com.biskyt.mytvplayer.data.ListStep
import com.biskyt.mytvplayer.data.SyncState
import com.biskyt.mytvplayer.data.VodCount
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.common.SyncStep
import com.biskyt.mytvplayer.ui.common.SyncText
import com.biskyt.mytvplayer.ui.common.UpdateName
import com.biskyt.mytvplayer.ui.common.UpdateOverlay
import com.biskyt.mytvplayer.ui.common.UpdatePart
import com.biskyt.mytvplayer.ui.common.UpdatePhase
import com.biskyt.mytvplayer.ui.common.UpdateStatus
import com.biskyt.mytvplayer.ui.common.syncText
import com.biskyt.mytvplayer.ui.common.syncTexts
import com.biskyt.mytvplayer.ui.theme.FormFactor
import com.biskyt.mytvplayer.ui.theme.LocalFormFactor
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The background updates (the owner, 2026-12-04): an outline around the playlist switcher, a card with each task
 * while it has focus, and a line at the bottom on a phone. Never over playback, and never where focus can go.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class UpdateStatusUiTest {
    @get:Rule val compose = createUiComposeRule()

    private val guides = SyncState.Guide(GuideStep.Together(listOf(GuideStep.Downloading("UK", 0.5f), GuideStep.Downloading("US"))))
    private val failed = SyncState.Failed(IOException("offline"), R.string.data_refresh_failed)

    private fun show(status: UpdateStatus, nav: Navigator = Navigator(Screen.Home), form: FormFactor = FormFactor.TV) = compose.setContent {
        MyTvTheme {
            CompositionLocalProvider(LocalFormFactor provides form) {
                Box(Modifier.fillMaxSize()) { UpdateOverlay(status, nav, PaddingValues(), PaddingValues()) }
            }
        }
    }

    /** Text shown in any window (a phone's sheet is a window of its own). */
    private fun shown(text: String) =
        compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `each part is done when it no longer runs, and a failure seen does not show again`() {
        val status = UpdateStatus(playing = { false })
        status.show(SyncState.Channels("Home TV", 0))
        assertEquals(UpdatePhase.RUNNING, status.phase)
        status.show(SyncState.Together(listOf(SyncState.Channels("Home TV", 10), SyncState.Vod("Home TV"))))
        status.show(guides)
        assertEquals(
            listOf(UpdatePart.CHANNELS to false, UpdatePart.VOD to false, UpdatePart.GUIDE to true),
            status.parts.map {
                it.part to
                    it.running
            }
        )
        status.show(failed)
        assertEquals(UpdatePhase.FAILED, status.phase)
        status.seen()
        assertEquals(UpdatePhase.NONE, status.phase)
        // The same failure, read again (as when the screen is made again): it was seen.
        status.show(failed)
        assertEquals(UpdatePhase.NONE, status.phase)
        // A new run starts with no parts from the last one.
        status.show(SyncState.Vod("Home TV"))
        assertEquals(listOf(UpdatePart.VOD), status.parts.map { it.part })
    }

    @Test
    fun `a run says Updating for its first seconds, goes on through a short stop, and its tick goes after a moment`() = runTest {
        val updates = MutableStateFlow<SyncState>(SyncState.Idle)
        val status = UpdateStatus(playing = { false })
        val following = launch { status.follow(updates) }
        runCurrent()
        assertEquals(UpdatePhase.NONE, status.phase)
        updates.value = SyncState.Channels("Home TV", 0)
        runCurrent()
        assertTrue(status.flash)
        advanceTimeBy(UpdateStatus.FLASH_MS + 1)
        assertFalse(status.flash)
        // The channels end, and the guides start just after: the same run, with no new flash.
        updates.value = SyncState.Idle
        runCurrent()
        advanceTimeBy(UpdateStatus.SETTLE_MS / 2)
        updates.value = guides
        runCurrent()
        assertEquals(UpdatePhase.RUNNING, status.phase)
        assertFalse(status.flash)
        assertEquals(listOf(UpdatePart.CHANNELS to false, UpdatePart.GUIDE to true), status.parts.map { it.part to it.running })
        updates.value = SyncState.Idle
        runCurrent()
        assertEquals(UpdatePhase.RUNNING, status.phase)
        assertTrue(status.parts.none { it.running })
        advanceTimeBy(UpdateStatus.SETTLE_MS + 1)
        assertEquals(UpdatePhase.DONE, status.phase)
        advanceTimeBy(UpdateStatus.DONE_SHOWN_MS + 1)
        assertEquals(UpdatePhase.NONE, status.phase)
        following.cancel()
    }

    @Test
    fun `no flash during playback`() = runTest {
        val updates = MutableStateFlow<SyncState>(SyncState.Channels("Home TV", 0))
        val status = UpdateStatus(playing = { true })
        val following = launch { status.follow(updates) }
        runCurrent()
        assertEquals(UpdatePhase.RUNNING, status.phase)
        assertFalse(status.flash)
        following.cancel()
    }

    @Test
    fun `the switcher's width is the same with its name and with Updating`() {
        val status = UpdateStatus(playing = { false })
        val updates = MutableStateFlow<SyncState>(SyncState.Idle)
        compose.setContent {
            MyTvTheme {
                LaunchedEffect(status) { status.follow(updates) }
                UpdateName(status, "My TV", MaterialTheme.typography.bodyMedium, Color.White)
            }
        }
        compose.waitForText("My TV")
        val width = { compose.onRoot().fetchSemanticsNode().size.width }
        val before = width()
        updates.value = SyncState.Channels("Home TV", 0)
        compose.waitForText("Updating")
        assertTrue(status.flash)
        assertFalse(shown("My TV"))
        assertEquals(before, width())
    }

    @Test
    fun `with focus on the switcher, the card shows every task, and never takes focus`() {
        val status = UpdateStatus(playing = { false })
        status.show(SyncState.Together(listOf(SyncState.Channels("Home TV", 1_234), SyncState.Vod("Home TV", reading(500, 20)))))
        show(status)
        assertFalse(shown("Movies and series"))
        compose.runOnUiThread {
            status.show(SyncState.Together(listOf(SyncState.Vod("Home TV", reading(500, 20)), guides)))
            status.focused = true
        }
        compose.waitForText("Movies and series")
        compose.waitForText("Series: 20 loaded")
        // Each guide that downloads has its own line.
        compose.waitForText("Downloading UK…")
        compose.waitForText("Downloading US…")
        assertTrue(shown("Updated")) // the channels
        assertTrue(compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `a failure shows on the card until it is seen`() {
        val status = UpdateStatus(playing = { false })
        status.show(failed)
        show(status)
        compose.runOnUiThread { status.focused = true }
        compose.waitForText("The last update failed")
        compose.runOnUiThread { status.focused = false }
        compose.waitForIdle()
        assertEquals(UpdatePhase.NONE, status.phase)
    }

    @Test
    fun `nothing shows over playback`() {
        val status = UpdateStatus(playing = { false })
        status.show(SyncState.Channels("Home TV", 0))
        status.focused = true
        show(status, Navigator(Screen.Player(1, 101, ChannelFilter.All)))
        compose.waitForIdle()
        assertFalse(shown("Channels"))
        assertFalse(shown("Updating"))
    }

    @Test
    fun `on a phone, a sheet left open closes for playback and does not open again after it`() {
        val status = UpdateStatus(playing = { false })
        status.show(guides)
        status.sheetOpen = true
        show(status, Navigator(Screen.Player(1, 101, ChannelFilter.All)), form = FormFactor.PHONE)
        compose.waitForIdle()
        assertFalse(status.sheetOpen)
    }

    @Test
    fun `on a phone, a line at the bottom opens the details`() {
        val status = UpdateStatus(playing = { false })
        status.show(guides)
        show(status, form = FormFactor.PHONE)
        compose.waitForText("Updating")
        assertFalse(shown("Downloading UK"))
        compose.onNode(hasText("Updating"), useUnmergedTree = true).performClick()
        compose.waitForText("Downloading UK…")
        assertTrue(compose.onAllNodes(isRoot()).fetchSemanticsNodes().size > 1) // on a sheet
    }

    @Test
    fun `each update in words`() {
        assertEquals(SyncText("Updating channels…", "Home TV"), syncText(SyncState.Channels("Home TV", 0)))
        assertEquals(SyncText("Updating movies and series…", "Home TV"), syncText(SyncState.Vod("Home TV")))
        assertEquals(
            SyncText("Updating movies and series…", listOf(SyncStep("Movies: 1,234 loaded"), SyncStep("Series: 56 loaded"))),
            syncText(SyncState.Vod("Home TV", reading(1_234, 56)))
        )
        // While a list downloads, its line says so: never only the playlist's name (the owner, 2026-12-05).
        assertEquals(
            SyncText("Updating channels…", "Home TV: downloading…"),
            syncText(SyncState.Channels("Home TV", 0, downloading = true))
        )
        assertEquals(
            SyncText("Updating movies and series…", listOf(SyncStep("Movies: 1,234 loaded"), SyncStep("Series: downloading…"))),
            syncText(SyncState.Vod("Home TV", VodCount(ListCount(ListStep.READING, 1_234), ListCount(ListStep.DOWNLOADING))))
        )
        // No line for a list that waits for its server, is read with none counted yet, or ended with none.
        assertEquals(
            SyncText("Updating movies and series…", listOf(SyncStep("Movies: 1,234 loaded"))),
            syncText(SyncState.Vod("Home TV", VodCount(ListCount(ListStep.READING, 1_234), ListCount(ListStep.READING))))
        )
        // With no line while a list is read: that the playlist is read.
        assertEquals(
            SyncText("Updating movies and series…", "Reading Home TV…"),
            syncText(SyncState.Vod("Home TV", VodCount(ListCount(ListStep.READING), ListCount(ListStep.WAITING))))
        )
        assertEquals(
            SyncText("Updating movies and series…", listOf(SyncStep("Series: 56 loaded"))),
            syncText(SyncState.Vod("Home TV", VodCount(ListCount(ListStep.DONE, 0), ListCount(ListStep.DONE, 56))))
        )
        // Updates at the same time: each in its own words.
        assertEquals(
            listOf("Updating channels…", "Updating movies and series…"),
            syncTexts(SyncState.Together(listOf(SyncState.Channels("Home TV", 0), SyncState.Vod("Home TV")))).map { it.title }
        )
        assertEquals(
            SyncText("Updating the guide…", listOf(SyncStep("Matching channels… 5 of 20", 0.25f))),
            syncText(SyncState.Guide(GuideStep.Matching(5, 20)))
        )
        assertEquals("Loading programmes from the guide…", syncText(SyncState.Guide(GuideStep.Loading(null)))!!.detail)
        assertEquals(
            SyncText("Updating the guide…", listOf(SyncStep("Downloading UK…", 0.5f), SyncStep("Downloading US…"))),
            syncText(SyncState.Guide(GuideStep.Together(listOf(GuideStep.Downloading("UK", 0.5f), GuideStep.Downloading("US")))))
        )
        assertEquals(null, syncText(SyncState.Idle))
        // A playlist gone meanwhile: no empty line.
        assertEquals(null, syncText(SyncState.Channels("", 0))!!.detail)
    }

    /** Both lists read, with these counts. */
    private fun reading(movies: Int, series: Int) = VodCount(ListCount(ListStep.READING, movies), ListCount(ListStep.READING, series))
}
