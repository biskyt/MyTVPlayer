package com.biskyt.mytvplayer.ui.settings

import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biskyt.mytvplayer.AppContainer
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.data.GuideError
import com.biskyt.mytvplayer.data.PartStats
import com.biskyt.mytvplayer.data.UpdateStats
import com.biskyt.mytvplayer.ui.appViewModel
import com.biskyt.mytvplayer.ui.common.Muted
import com.biskyt.mytvplayer.ui.common.SettingRow
import com.biskyt.mytvplayer.ui.common.formatCount
import com.biskyt.mytvplayer.ui.common.formatDaySecondsRange
import com.biskyt.mytvplayer.ui.common.formatSeconds
import com.biskyt.mytvplayer.ui.common.rememberFirstFocus
import com.biskyt.mytvplayer.ui.guide.guideSteps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class LastUpdateViewModel(c: AppContainer) : ViewModel() {
    /** On the IO threads: the stats file is read when first used. */
    val stats = flow { emitAll(c.updateStats.stats) }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Eagerly, UpdateStats())

    /** The guides by id, for their names and the errors of their last updates. */
    val sources = c.epg.observeSources().map { all -> all.associateBy { it.id } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
}

/**
 * Misc settings › Last update (the owner, 2026-12-04): when each part of the updates last ran, how long it took and
 * what it loaded, and each guide's steps. The rows do nothing when pressed: they are rows so that the remote scrolls
 * the page.
 */
@Composable
fun LastUpdateScreen() {
    val vm = appViewModel { LastUpdateViewModel(it) }
    val stats by vm.stats.collectAsState()
    val sources by vm.sources.collectAsState()
    // The first part shown takes the focus.
    val first = listOfNotNull(stats.channels, stats.vod, stats.guide).firstOrNull()
    SettingsPage(stringResource(R.string.settings_last_update)) {
        if (first == null) item { Muted(stringResource(R.string.settings_last_update_none), maxLines = 2) }
        stats.channels?.let { part ->
            item {
                val count = part.channels?.let { pluralStringResource(R.plurals.settings_last_update_channels, it, formatCount(it)) }
                PartRow(stringResource(R.string.common_channels), part, count, part === first)
            }
        }
        stats.vod?.let { part ->
            item {
                val read = if (part.movies == null && part.series == null) {
                    stringResource(R.string.settings_last_update_unchanged)
                } else {
                    stringResource(R.string.settings_last_update_vod, formatCount(part.movies ?: 0), formatCount(part.series ?: 0))
                }
                PartRow(stringResource(R.string.settings_last_update_vod_title), part, read, part === first)
            }
        }
        stats.guide?.let { part -> item { PartRow(stringResource(R.string.settings_last_update_guide), part, null, part === first) } }
        // A guide removed since is left out.
        val guides = stats.guides.mapNotNull { g -> sources[g.sourceId]?.let { g to it } }
        items(guides, key = { it.first.sourceId }) { (g, source) ->
            val error = source.lastError?.let { stringResource(R.string.live_guide_last_failed, GuideError.text(it)) }
            SettingRow(source.name, listOfNotNull(guideSteps(g.times), error).joinToString("\n").ifEmpty { null }, {})
        }
    }
}

/**
 * A part: when it started and ended, with the seconds (the owner, 2026-12-06: to see the gaps between the parts), how
 * long it took and how long its download took (as a guide's steps show it), then [loaded] (what it read) or that it
 * failed.
 */
@Composable
private fun PartRow(label: String, part: PartStats, loaded: String?, first: Boolean) {
    val outcome = if (part.failed) stringResource(R.string.settings_last_update_failed) else loaded
    val took = listOfNotNull(
        stringResource(
            R.string.settings_last_update_part,
            formatDaySecondsRange(part.startedAt, part.endedAt),
            formatSeconds(part.ms)
        ),
        part.downloadMs?.let { stringResource(R.string.live_guide_time_download, formatSeconds(it)) }
    ).joinToString(" · ")
    val help = listOfNotNull(took, outcome).joinToString("\n")
    SettingRow(label, help, {}, if (first) rememberFirstFocus(once = true) else Modifier)
}
