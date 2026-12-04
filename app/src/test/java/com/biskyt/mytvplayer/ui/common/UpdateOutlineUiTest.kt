package com.biskyt.mytvplayer.ui.common

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.data.SyncState
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.assertColourAcross
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.drawScreen
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import com.biskyt.mytvplayer.ui.theme.Palette
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The update outline goes around the whole playlist switcher, not only its initial (the owner, 2026-12-04). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class UpdateOutlineUiTest {
    @get:Rule val compose = createUiComposeRule<ComponentActivity>()

    @Test
    fun `the outline goes around the whole pill, inside its edge`() {
        val status = UpdateStatus(playing = { true })
        // A run with one part, done: its one arc fills the whole outline.
        status.show(SyncState.Channels("Home TV", 0))
        status.show(SyncState.Idle)
        compose.setContent {
            MyTvTheme {
                Box(Modifier.background(Color.Black).padding(10.dp)) {
                    UpdateOutline(status, Color.White, 4.dp, Modifier.testTag("pill")) { Box(Modifier.size(200.dp, 40.dp)) }
                }
            }
        }
        val screen = compose.drawScreen()
        val node = compose.onNodeWithTag("pill").fetchSemanticsNode()
        val (width, height) = node.size.width to node.size.height
        // Across its middle: its stroke at both ends, nothing in the middle or just outside it.
        assertColourAcross(screen, node, listOf(1, width - 2), Color.White)
        assertColourAcross(screen, node, listOf(width / 2, width + 2), Color.Black)
        // Its stroke along the top and the bottom.
        val (left, top) = node.positionInRoot.x.toInt() to node.positionInRoot.y.toInt()
        assertEquals(Color.White.toArgb(), screen.getPixel(left + width * 3 / 4, top + 1))
        assertEquals(Color.White.toArgb(), screen.getPixel(left + width / 4, top + height - 2))
        // After a failure, the whole outline is red.
        status.show(SyncState.Failed(IOException("offline"), R.string.data_refresh_failed))
        // So that Compose sees the change before the screen is drawn again.
        Snapshot.sendApplyNotifications()
        assertColourAcross(compose.drawScreen(), node, listOf(1, width - 2), Palette.danger)
    }
}
