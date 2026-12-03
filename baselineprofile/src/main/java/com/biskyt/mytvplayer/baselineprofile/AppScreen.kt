package com.biskyt.mytvplayer.baselineprofile

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Configurator

/**
 * Finds and works the app's items through accessibility, from the test's own process.
 *
 * A TV has no touch screen: the app's TV items answer the remote's OK, not taps (see the app's Touch.kt). So a click
 * here is the item's accessibility click, which runs the same action as OK. The lists are scrolled with the remote's
 * keys (UiDevice), as on a TV.
 */
class AppScreen {
    // The same flags as UiDevice's: other flags would connect UiAutomation again and break UiDevice.
    private val automation = InstrumentationRegistry.getInstrumentation()
        .getUiAutomation(Configurator.getInstance().uiAutomationFlags)
        .also { a ->
            // A panel is a window of its own (see SidePanel in the app): every window is searched.
            val info = a.serviceInfo
            if (info.flags and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS == 0) {
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                a.serviceInfo = info
            }
        }

    private fun roots(): List<AccessibilityNodeInfo> =
        automation.windows.mapNotNull { it.root }.ifEmpty { listOfNotNull(automation.rootInActiveWindow) }

    /**
     * The items that show [text] (in their words or their description, any case), the closest match first. It walks
     * the whole tree: Compose does not answer findAccessibilityNodeInfosByText, so that search finds nothing.
     */
    private fun matches(text: String): List<AccessibilityNodeInfo> = buildList {
        fun walk(n: AccessibilityNodeInfo) {
            val shown = (n.text ?: n.contentDescription)?.toString()
            if (shown != null && shown.contains(text, ignoreCase = true)) add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let(::walk)
        }
        roots().forEach(::walk)
    }.sortedByDescending { (it.text ?: it.contentDescription)?.toString().equals(text, ignoreCase = true) }

    fun has(text: String) = matches(text).isNotEmpty()

    /** The first of [texts] that shows within [timeoutMs], or null. */
    fun firstShown(vararg texts: String, timeoutMs: Long = WAIT_MS): String? {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            texts.firstOrNull(::has)?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        return null
    }

    fun waitFor(text: String, timeoutMs: Long = WAIT_MS) {
        if (firstShown(text, timeoutMs = timeoutMs) == null) throw AssertionError("Not shown: \"$text\". On screen: ${words()}")
    }

    /** Clicks the item that shows [text]: the item itself, or the nearest item around it that can be clicked. */
    fun click(text: String, timeoutMs: Long = WAIT_MS) = act(text, AccessibilityNodeInfo.ACTION_CLICK, timeoutMs)

    /** Moves the focus to the item that shows [text], for the remote's keys to start from. */
    fun focus(text: String, timeoutMs: Long = WAIT_MS) = act(text, AccessibilityNodeInfo.ACTION_FOCUS, timeoutMs)

    private fun act(text: String, action: Int, timeoutMs: Long) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            val target = matches(text).firstNotNullOfOrNull { it.selfOrAncestor(action) }
            if (target != null && target.performAction(action)) return
            SystemClock.sleep(POLL_MS)
        }
        throw AssertionError("No item for \"$text\" took action $action. On screen: ${words()}")
    }

    private fun AccessibilityNodeInfo.selfOrAncestor(action: Int): AccessibilityNodeInfo? {
        var node: AccessibilityNodeInfo? = this
        repeat(ANCESTORS) {
            val n = node ?: return null
            if (n.actionList.any { it.id == action }) return n
            node = n.parent
        }
        return null
    }

    /** Types [value] into the text box that is open for typing. */
    fun type(value: String, timeoutMs: Long = WAIT_MS) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        while (SystemClock.uptimeMillis() < end) {
            val box = roots().firstNotNullOfOrNull { it.findEditable() }
            if (box != null && box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return
            SystemClock.sleep(POLL_MS)
        }
        throw AssertionError("No text box to type in. On screen: ${words()}")
    }

    private fun AccessibilityNodeInfo.findEditable(): AccessibilityNodeInfo? {
        if (isEditable) return this
        for (i in 0 until childCount) getChild(i)?.findEditable()?.let { return it }
        return null
    }

    /** The words on screen, for a failure's message. */
    /** The words on screen, for an error message. */
    fun onScreen(): String = words()

    private fun words(): String = buildList {
        fun walk(n: AccessibilityNodeInfo) {
            (n.text ?: n.contentDescription)?.let { add(it.toString()) }
            for (i in 0 until n.childCount) n.getChild(i)?.let(::walk)
        }
        roots().forEach(::walk)
    }.joinToString(" | ").take(MESSAGE_CHARS)

    companion object {
        /** Generous: an emulator on a shared CI runner can be slow. */
        const val WAIT_MS = 30_000L
        private const val POLL_MS = 250L
        private const val ANCESTORS = 4
        private const val MESSAGE_CHARS = 2_000
    }
}
