package com.biskyt.mytvplayer.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.container
import com.biskyt.mytvplayer.data.GuideStep
import com.biskyt.mytvplayer.data.SyncState
import com.biskyt.mytvplayer.data.VodCount
import com.biskyt.mytvplayer.ui.Navigator
import com.biskyt.mytvplayer.ui.isPlayback
import com.biskyt.mytvplayer.ui.theme.LocalAccent
import com.biskyt.mytvplayer.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/** What a background update is doing, in words: what it is, and each step that it is on (several when guides download together). */
data class SyncText(val title: String, val steps: List<SyncStep>, val failed: Boolean = false) {
    constructor(title: String, detail: String?, failed: Boolean = false) : this(title, listOfNotNull(detail?.let { SyncStep(it) }), failed)

    /** The steps in words, one on each line (null: none). */
    val detail: String? get() = steps.joinToString("\n") { it.text }.ifEmpty { null }
}

/** A step in words, and how far along it is (when known). */
data class SyncStep(val text: String, val fraction: Float? = null)

/** [state] in words: one for each update that runs now (several run at the same time), none when idle. */
fun syncTexts(state: SyncState): List<SyncText> = when (state) {
    is SyncState.Together -> state.parts.mapNotNull(::syncText)
    else -> listOfNotNull(syncText(state))
}

/** [state] in words, null when idle. Several at the same time: see [syncTexts]. */
internal fun syncText(state: SyncState): SyncText? = when (state) {
    SyncState.Idle, is SyncState.Together -> null
    is SyncState.Channels ->
        SyncText(appString(R.string.common_sync_channels_start), channelsLoaded(state.playlist, state.loaded))
    is SyncState.Vod -> SyncText(appString(R.string.common_sync_vod_start), vodSteps(state))
    is SyncState.Guide -> SyncText(appString(R.string.common_sync_guide), state.step.steps())
    is SyncState.Failed -> SyncText(appString(R.string.common_last_update_failed), state.message, failed = true)
}

/** The playlist being updated, and how many of its channels ([count]) have loaded. */
private fun channelsLoaded(playlist: String, count: Int) = when {
    count > 0 -> appString(R.string.common_sync_channels_loaded, playlist, formatCount(count))
    else -> playlist.ifBlank { null }
}

/**
 * The movies and the series loaded so far, each on its own line (they load at the same time). A kind with none loaded
 * yet has no line. Before any loads: the playlist.
 */
private fun vodSteps(state: SyncState.Vod): List<SyncStep> = when (state.loaded) {
    VodCount() -> listOfNotNull(state.playlist.ifBlank { null }?.let(::SyncStep))
    else -> listOfNotNull(
        state.loaded.movies.takeIf { it > 0 }?.let { SyncStep(appString(R.string.common_sync_movies_loaded, formatCount(it))) },
        state.loaded.series.takeIf { it > 0 }?.let { SyncStep(appString(R.string.common_sync_series_loaded, formatCount(it))) }
    )
}

private fun GuideStep.steps(): List<SyncStep> = when (this) {
    is GuideStep.Together -> steps.flatMap { it.steps() }
    else -> listOf(SyncStep(text(), fraction))
}

private fun GuideStep.text(): String = when (this) {
    is GuideStep.Together -> steps.joinToString("\n") { it.text() }
    is GuideStep.Downloading -> appString(R.string.data_downloading, guide)
    is GuideStep.Reading -> appString(R.string.data_reading, guide)
    is GuideStep.Matching -> when (total) {
        0 -> appString(R.string.data_matching)
        else -> appString(R.string.data_matching_progress, formatCount(done), formatCount(total))
    }
    is GuideStep.Loading -> when (guide) {
        null -> appString(R.string.data_loading_programmes_guide)
        else -> appString(R.string.data_loading_programmes, guide)
    }
}

/** How long a failed update stays in the corner. */
private const val FAILURE_SHOWN_MS = 10_000L

/**
 * A background update (channels, guide, movies and series), in the bottom-right corner of every screen but playback:
 * in the accent colour while it runs, then gone; a failure shows in red for a while. It never takes focus.
 */
@Composable
fun SyncToast(nav: Navigator, modifier: Modifier = Modifier, updates: StateFlow<SyncState> = LocalContext.current.container.sync.state) {
    val state by updates.collectAsState()
    // Kept over playback too: a failure already shown doesn't come back after watching something.
    var shownFailure by remember { mutableStateOf<SyncState?>(null) }
    if (state is SyncState.Failed) {
        LaunchedEffect(state) {
            delay(FAILURE_SHOWN_MS)
            shownFailure = state
        }
    }
    if (state === shownFailure || nav.current.screen.isPlayback) return
    // Not remembered: the words follow the language shown now.
    val texts = syncTexts(state).ifEmpty { return }
    // A failure is alone: it ends the update.
    val colour = if (texts.first().failed) Palette.danger else LocalAccent.current.color
    val shape = RoundedCornerShape(14.dp)
    Column(
        // Clear of a phone's navigation bar: the screen around it keeps clear of it (see AppRoot).
        modifier.widthIn(max = 380.dp).fillMaxWidth().clip(shape).background(Palette.surfaceHigh).border(2.dp, colour, shape)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        texts.forEachIndexed { t, text ->
            Text(
                text.title,
                Modifier.padding(top = if (t > 0) 12.dp else 0.dp),
                style = MaterialTheme.typography.titleSmall,
                color = colour,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            text.steps.forEachIndexed { i, step ->
                Muted(step.text, Modifier.padding(top = if (i > 0) 8.dp else 0.dp))
                step.fraction?.let { ProgressLine(it, Modifier.padding(top = 8.dp), height = 4.dp) }
            }
        }
    }
}
