package com.biskyt.mytvplayer.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Makes the baseline profile: the app's code that the main journeys run, for Android to compile ahead of time. Run it
 * with `./gradlew :app:generateBaselineProfile` and a device or emulator on Android 13 or later (or a rooted one on 9
 * or later). It writes app/src/release/generated/baselineProfiles/.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        var ready = false
        rule.collect(PACKAGE, includeInStartupProfile = true) {
            // The rule kills the app before each run, but keeps its data: the playlist is added once.
            if (!ready) {
                setUpPlaylist()
                pressHome()
                killProcess()
                ready = true
            }
            mainJourneys()
        }
    }
}
