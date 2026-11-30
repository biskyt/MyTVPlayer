package com.biskyt.mytvplayer.ui.phone

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.TextUnit
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.ui.common.BoardOptionText
import com.biskyt.mytvplayer.ui.theme.LocalPhonePanel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A panel's text on a phone is a step larger than on a TV (the owner, 2026-11-30). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class)
class PhonePanelTextTest {
    @get:Rule val compose = createUiComposeRule<ComponentActivity>()

    @Test
    fun `in a phone's panel, the boards' text is a fifth larger`() {
        var tv = TextUnit.Unspecified
        var phone = TextUnit.Unspecified
        compose.setContent {
            tv = BoardOptionText.current.fontSize
            CompositionLocalProvider(LocalPhonePanel provides true) { phone = BoardOptionText.current.fontSize }
        }
        compose.waitForIdle()
        assertEquals(tv.value * 1.2f, phone.value, 0.01f)
    }
}
