package com.biskyt.mytvplayer.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The frames of the TV guide grid while the remote scrolls it, without and with the baseline profile. */
@RunWith(AndroidJUnit4::class)
@LargeTest
class GuideScrollBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun guideScrollWithoutCompilation() = scroll(CompilationMode.None())

    @Test
    fun guideScrollWithBaselineProfile() = scroll(CompilationMode.Partial(BaselineProfileMode.Require))

    private fun scroll(mode: CompilationMode) {
        var ready = false
        rule.measureRepeated(
            packageName = PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = mode,
            iterations = ITERATIONS,
            setupBlock = {
                if (!ready) {
                    setUpPlaylist()
                    ready = true
                }
                // Each scroll starts from a new process, with the grid's first rows.
                killProcess()
                openGuide()
            }
        ) {
            scrollGuide()
        }
    }

    private companion object {
        const val ITERATIONS = 5
    }
}
