package com.biskyt.mytvplayer.baselineprofile

import android.content.Intent
import android.os.SystemClock
import androidx.benchmark.macro.MacrobenchmarkScope

const val PACKAGE = "com.biskyt.mytvplayer"

/** Opens the TV guide grid at once (the app's .TvGuide entry, as a launcher opens it). */
val guideIntent: Intent get() = Intent("$PACKAGE.action.TV_GUIDE").setPackage(PACKAGE)

private const val HOME_TAB = "Home"
private const val LIVE_TAB = "Live TV"
private const val ADD_PROVIDER = "Add my TV provider"

/** The start of each test programme's title ("Programme 3 on 12"). The space keeps "Loading programmes" out. */
private const val PROGRAMME = "Programme "

/** How long the playlist, then its TV guide, can take to load on a slow emulator. */
private const val LOAD_MS = 90_000L

/** How long a channel is left to play (or to fail) before Back. */
private const val PLAY_MS = 5_000L

/** How long the list can take to show again after Back. */
private const val BACK_MS = 5_000L

/**
 * Starts the app and, on a fresh install, adds the test playlist ([TestPlaylist]) as a user does. Then waits until its
 * channels are listed. A benchmark's set-up calls it once: Gradle installs the app again for each run, with no data.
 */
fun MacrobenchmarkScope.setUpPlaylist() {
    // Read first, so that the server runs also when the app has the playlist already.
    val playlist = TestPlaylist.url
    startActivityAndWait()
    val screen = AppScreen()
    val shown = screen.firstShown(ADD_PROVIDER, LIVE_TAB)
        ?: throw AssertionError("Neither Welcome nor Home showed. On screen: ${screen.onScreen()}")
    if (shown == ADD_PROVIDER) {
        screen.click(ADD_PROVIDER)
        // As on a TV: the remote's OK on the choice (its accessibility click did not switch it on the emulator).
        screen.focus("M3U playlist URL")
        device.pressDPadCenter()
        screen.waitFor("https://example.com/playlist.m3u")
        // The address box opens for typing when clicked (its hint is its text until then).
        screen.click("https://example.com/playlist.m3u")
        screen.type(playlist)
        screen.click("Continue")
        // Downloaded and its groups read: its categories are offered.
        screen.waitFor(TestPlaylist.FIRST_GROUP, LOAD_MS)
        screen.click("Continue")
    }
    screen.click(LIVE_TAB)
    screen.waitFor(TestPlaylist.channelName(1), LOAD_MS)
}

/** Waits for the TV guide's programmes, if the guide has loaded (the journey goes on without them). */
private fun AppScreen.waitForProgrammes() {
    firstShown(PROGRAMME, timeoutMs = LOAD_MS)
}

/** Scrolls the TV guide grid down, along the times, and back. */
fun MacrobenchmarkScope.scrollGuide() {
    repeat(GUIDE_ROWS) { device.pressDPadDown() }
    repeat(GUIDE_TIMES) { device.pressDPadRight() }
    repeat(GUIDE_TIMES) { device.pressDPadLeft() }
    repeat(GUIDE_ROWS) { device.pressDPadUp() }
    device.waitForIdle()
}

private const val GUIDE_ROWS = 20
private const val GUIDE_TIMES = 8
private const val LIST_ROWS = 30

/** Starts the app on the TV guide grid, and waits for it. */
fun MacrobenchmarkScope.openGuide() {
    startActivityAndWait(guideIntent)
    val screen = AppScreen()
    screen.waitFor(TestPlaylist.channelName(1))
    screen.waitForProgrammes()
}

/**
 * The main journeys on a TV, for the baseline profile: Home, Live TV, a channel playing, the list, then the TV
 * guide grid. The app has the test playlist ([setUpPlaylist]).
 */
fun MacrobenchmarkScope.mainJourneys() {
    val screen = AppScreen()
    startActivityAndWait()
    screen.waitFor(LIVE_TAB)

    // Live TV, then OK on the first channel of All channels, before the remote scrolls anything. Back stops playback.
    screen.click(LIVE_TAB)
    screen.click("All channels")
    // After a cold start the list can take a while to fill.
    screen.waitFor(TestPlaylist.channelName(1), LOAD_MS)
    screen.click(TestPlaylist.channelName(1))
    SystemClock.sleep(PLAY_MS)
    // The first Back can close the player's controls or its message; a second one leaves the player.
    device.pressBack()
    if (screen.firstShown(TestPlaylist.channelName(1), timeoutMs = BACK_MS) == null) device.pressBack()
    screen.waitFor(TestPlaylist.channelName(1))

    // The list: the remote scrolls it (the keys can move the focus to the categories too).
    repeat(LIST_ROWS) { device.pressDPadDown() }
    repeat(LIST_ROWS) { device.pressDPadUp() }
    device.waitForIdle()

    // The TV guide grid: its button, then the remote moves into the grid and scrolls it.
    screen.click("TV guide")
    screen.waitForProgrammes()
    scrollGuide()

    screen.click(HOME_TAB)
    device.waitForIdle()
}
