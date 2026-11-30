package com.biskyt.mytvplayer.ui

import android.view.KeyEvent.KEYCODE_DPAD_DOWN
import android.view.KeyEvent.KEYCODE_DPAD_RIGHT
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import com.biskyt.mytvplayer.core.vod.TitleLink
import com.biskyt.mytvplayer.testutil.Navigators
import com.biskyt.mytvplayer.testutil.TestApp
import com.biskyt.mytvplayer.testutil.createUiComposeRule
import com.biskyt.mytvplayer.testutil.focusedText
import com.biskyt.mytvplayer.testutil.idleFrames
import com.biskyt.mytvplayer.testutil.press
import com.biskyt.mytvplayer.testutil.waitForFocus
import com.biskyt.mytvplayer.testutil.waitForText
import com.biskyt.mytvplayer.ui.common.BoardOption
import com.biskyt.mytvplayer.ui.common.ItemAction
import com.biskyt.mytvplayer.ui.common.ItemActionsPanel
import com.biskyt.mytvplayer.ui.common.OptionPlace
import com.biskyt.mytvplayer.ui.common.focusedAt
import com.biskyt.mytvplayer.ui.common.optionPlace
import com.biskyt.mytvplayer.ui.common.rememberOptionFocus
import com.biskyt.mytvplayer.ui.common.reveal
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The focus of an options panel when its rows change: rows of links, and a list of rows not all on screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = TestApp::class, qualifiers = "+w960dp-h540dp-tvdpi")
class OptionFocusUiTest {
    @get:Rule val compose = createUiComposeRule<ComponentActivity>()

    @get:Rule(order = Navigators.ORDER)
    val navigators = Navigators()

    private val links = ItemAction.Links(
        "Links",
        listOf(TitleLink("Site A", "https://a.example"), TitleLink("Site B", "https://b.example"))
    )

    @Test
    fun `a link that is not the first keeps the focus as an option loads above it`() {
        val actions = mutableStateOf(listOf(ItemAction.Run("Alpha") {}, links))
        show(actions, null)
        compose.waitForFocus("Alpha")
        compose.press(KEYCODE_DPAD_DOWN)
        compose.waitForFocus("Site A")
        compose.press(KEYCODE_DPAD_RIGHT)
        compose.waitForFocus("Site B")
        actions.value = listOf(ItemAction.Run("Extra") {}) + actions.value
        compose.idleFrames()
        assertEquals("Site B", compose.focusedText())
    }

    @Test
    fun `the option used takes the focus when it loads late into its stand-in's row as another kind of row`() {
        val actions = mutableStateOf<List<ItemAction>>(listOf(ItemAction.Run("Alpha") {}, ItemAction.Run("Bravo") {}))
        // Back from a link of the row of links, which loads late, in the first row.
        show(actions, optionPlace(listOf("Links", "Alpha", "Bravo"), 0))
        compose.waitForFocus("Alpha")
        actions.value = listOf(links) + actions.value
        compose.waitForFocus("Site A")
    }

    @Test
    fun `in a list, the option used takes the focus when options load above it and move it off screen`() {
        val options = (0 until 30).map { "Option $it" }
        val labels = mutableStateOf(options)
        val used = optionPlace(options, 5)
        compose.setContent {
            MyTvTheme {
                val list = remember { LazyListState(focusedAt(labels.value, used)) }
                val focus = rememberOptionFocus(used)
                focus.Follow(labels.value) { list.reveal(it) }
                LazyColumn(Modifier.fillMaxSize(), list) {
                    itemsIndexed(labels.value) { i, label ->
                        focus.Row(labels.value, i) { requester, _ -> BoardOption(label, modifier = requester) {} }
                    }
                }
            }
        }
        compose.waitForFocus("Option 5")
        labels.value = (0 until 20).map { "Extra $it" } + options
        compose.waitForFocus("Option 5")
    }

    @Test
    fun `an option chosen by a tap takes the focus when the options come back after a question in their place`() {
        val labels = listOf("Alpha", "Bravo", "Charlie")
        val asking = mutableStateOf(false)
        compose.setContent {
            MyTvTheme {
                // Kept while the question takes the options' place; the options follow it again when they come back.
                val focus = rememberOptionFocus(null)
                Column {
                    if (asking.value) {
                        BoardOption("Are you sure?") {}
                    } else {
                        focus.Follow(labels)
                        labels.forEachIndexed { i, label ->
                            focus.Row(labels, i) { requester, _ ->
                                BoardOption(label, modifier = requester) {
                                    focus.choose(labels, i)
                                    asking.value = true
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForFocus("Alpha")
        // A tap: Charlie is chosen without the focus on it.
        compose.onAllNodes(hasText("Charlie") and hasClickAction())[0].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForText("Are you sure?")
        asking.value = false
        compose.waitForFocus("Charlie")
    }

    @Test
    fun `while it is paused, options that load do not take the focus from another part of the panel`() {
        val labels = mutableStateOf(listOf("Alpha", "Bravo"))
        compose.setContent {
            MyTvTheme {
                val focus = rememberOptionFocus(null)
                // The panel's own part beside its options, as MyPlexPlayer's recording options (the owner, 2026-11-29).
                val inOther = remember { mutableStateOf(false) }
                focus.Follow(labels.value, active = !inOther.value)
                Column {
                    labels.value.forEachIndexed { i, label ->
                        focus.Row(labels.value, i) { requester, _ -> BoardOption(label, modifier = requester) {} }
                    }
                    BoardOption("Other", modifier = Modifier.onFocusChanged { inOther.value = it.isFocused }) {}
                }
            }
        }
        compose.waitForFocus("Alpha")
        compose.onAllNodes(hasText("Other") and hasClickAction())[0].performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForFocus("Other")
        labels.value = listOf("Extra", "Alpha", "Bravo")
        compose.idleFrames()
        assertEquals("Other", compose.focusedText())
    }

    @Test
    fun `when the other part of the panel goes with the focus, the option followed takes it again`() {
        val labels = listOf("Alpha", "Bravo")
        val other = mutableStateOf(true)
        compose.setContent {
            MyTvTheme {
                val focus = rememberOptionFocus(null)
                val inOther = remember { mutableStateOf(false) }
                focus.Follow(labels, active = !inOther.value)
                Column {
                    labels.forEachIndexed { i, label ->
                        focus.Row(labels, i) { requester, _ -> BoardOption(label, modifier = requester) {} }
                    }
                    if (other.value) BoardOption("Other", modifier = Modifier.onFocusChanged { inOther.value = it.isFocused }) {}
                }
            }
        }
        compose.waitForFocus("Alpha")
        compose.onAllNodes(hasText("Other") and hasClickAction())[0].performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForFocus("Other")
        other.value = false
        compose.waitForFocus("Alpha")
    }

    private fun show(actions: MutableState<List<ItemAction>>, used: OptionPlace?) {
        val navigator = navigators.new(Screen.Home)
        compose.setContent {
            MyTvTheme {
                CompositionLocalProvider(LocalNavigator provides navigator) {
                    val place = remember { mutableStateOf(used) }
                    ItemActionsPanel("Title", actions.value, {}, used = place)
                }
            }
        }
    }
}
