package com.biskyt.mytvplayer.ui

import androidx.compose.ui.test.hasText
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.data.db.ChannelProgramme
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.common.ScheduleList
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A channel's guide (as over the player) shows every programme's description, not only the first ones' (the owner, 2026-11-15). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class ScheduleListUiTest {
    @get:Rule val compose = createUiComposeRule()

    @Test
    fun `every programme shows its description`() {
        val now = System.currentTimeMillis()
        val hour = 3_600_000L
        val programmes = (0 until 5).map { i ->
            ChannelProgramme(101, now + i * hour, now + (i + 1) * hour, "Show $i", null, "About show $i")
        }
        compose.setContent { MyTvTheme { ScheduleList(programmes) } }
        compose.waitForText("Show 4")
        val descriptions = (0 until 5).map { "About show $it" }
        assertEquals(descriptions, descriptions.filter { compose.onAllNodes(hasText(it)).fetchSemanticsNodes().isNotEmpty() })
    }

    @Test
    fun `when a guide's programmes overlap, only the first one shows On now`() {
        // As South Park from 16:50 to after 17:15, and Friends from 17:00, at 17:15 (the owner, 2026-12-02).
        val now = System.currentTimeMillis()
        val min = 60_000L
        val programmes = listOf(
            ChannelProgramme(101, now - 25 * min, now + 5 * min, "South Park", null, null),
            ChannelProgramme(101, now - 15 * min, now + 15 * min, "Friends", null, null)
        )
        compose.setContent { MyTvTheme { ScheduleList(programmes) } }
        compose.waitForText("Friends")
        assertEquals(1, compose.onAllNodes(hasText(appString(R.string.common_on_now)), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(
            1,
            compose.onAllNodes(hasText("South Park") and hasText(appString(R.string.common_on_now))).fetchSemanticsNodes().size
        )
    }
}
