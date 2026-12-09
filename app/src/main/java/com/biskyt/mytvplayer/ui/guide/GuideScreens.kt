package com.biskyt.mytvplayer.ui.guide

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.cachedIn
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.biskyt.mytvplayer.AppContainer
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appPlural
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.core.epg.EpgCandidate
import com.biskyt.mytvplayer.core.epg.EpgMatch
import com.biskyt.mytvplayer.data.FreeGuide
import com.biskyt.mytvplayer.data.FreeGuides
import com.biskyt.mytvplayer.data.GuideError
import com.biskyt.mytvplayer.data.GuideTimes
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.data.db.EpgSourceEntity
import com.biskyt.mytvplayer.data.db.GuideCoverage
import com.biskyt.mytvplayer.data.db.MappingInfo
import com.biskyt.mytvplayer.data.db.MatchCounts
import com.biskyt.mytvplayer.data.db.MatchRow
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import com.biskyt.mytvplayer.data.db.PlaylistEpgSourceEntity
import com.biskyt.mytvplayer.data.db.ProgrammeEntity
import com.biskyt.mytvplayer.data.programmeTitle
import com.biskyt.mytvplayer.ui.appViewModel
import com.biskyt.mytvplayer.ui.common.AppIcons
import com.biskyt.mytvplayer.ui.common.BoardOption
import com.biskyt.mytvplayer.ui.common.BoardPanel
import com.biskyt.mytvplayer.ui.common.BoardPanelGap
import com.biskyt.mytvplayer.ui.common.BoardPanelSubtitle
import com.biskyt.mytvplayer.ui.common.BoardPanelText
import com.biskyt.mytvplayer.ui.common.BoardPanelTitle
import com.biskyt.mytvplayer.ui.common.BoardSection
import com.biskyt.mytvplayer.ui.common.ChannelLogo
import com.biskyt.mytvplayer.ui.common.FilterField
import com.biskyt.mytvplayer.ui.common.Muted
import com.biskyt.mytvplayer.ui.common.NowNext
import com.biskyt.mytvplayer.ui.common.PillButton
import com.biskyt.mytvplayer.ui.common.StatusPanel
import com.biskyt.mytvplayer.ui.common.Toggle
import com.biskyt.mytvplayer.ui.common.TvCard
import com.biskyt.mytvplayer.ui.common.TvTextField
import com.biskyt.mytvplayer.ui.common.WorkRunner
import com.biskyt.mytvplayer.ui.common.WorkStatus
import com.biskyt.mytvplayer.ui.common.cardColor
import com.biskyt.mytvplayer.ui.common.formatCount
import com.biskyt.mytvplayer.ui.common.formatDateTime
import com.biskyt.mytvplayer.ui.common.formatRange
import com.biskyt.mytvplayer.ui.common.formatSeconds
import com.biskyt.mytvplayer.ui.common.guideNowNext
import com.biskyt.mytvplayer.ui.common.rememberFirstFocus
import com.biskyt.mytvplayer.ui.common.rememberMinuteClock
import com.biskyt.mytvplayer.ui.common.restoreFocusIf
import com.biskyt.mytvplayer.ui.settings.ButtonRow
import com.biskyt.mytvplayer.ui.settings.CardWithButtons
import com.biskyt.mytvplayer.ui.settings.PreviousPage
import com.biskyt.mytvplayer.ui.settings.SettingsColumn
import com.biskyt.mytvplayer.ui.settings.SettingsHeader
import com.biskyt.mytvplayer.ui.settings.SettingsPage
import com.biskyt.mytvplayer.ui.theme.FormFactor
import com.biskyt.mytvplayer.ui.theme.LocalAccent
import com.biskyt.mytvplayer.ui.theme.LocalFormFactor
import com.biskyt.mytvplayer.ui.theme.Palette
import com.biskyt.mytvplayer.ui.theme.bd
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// ---------------------------------------------------------------- sources

/**
 * Every guide as [shown] sees it, given which playlists use which ([links]): its own provider guide first, then as
 * added, so a row doesn't move when it's switched.
 */
private fun guideRows(
    sources: List<EpgSourceEntity>,
    links: List<PlaylistEpgSourceEntity>,
    playlists: List<PlaylistEntity>,
    shown: PlaylistEntity?,
    order: List<Long>
): List<GuideRow> {
    val byId = playlists.associateBy { it.id }
    val usedBy = links.groupBy({ it.sourceId }, { it.playlistId })
    val place = order.withIndex().associate { it.value to it.index }
    return sources.map { s ->
        val users = usedBy[s.id].orEmpty()
        val others = users.filter { it != shown?.id }.mapNotNull { byId[it]?.name }
        GuideRow(s, on = shown?.id in users, others = others, provider = s.playlistId?.let(byId::get))
    }.sortedWith(
        // The guides on, in the playlist's order ([order]), then the others, the provider's own first.
        compareBy<GuideRow> { place[it.source.id] ?: Int.MAX_VALUE }.thenByDescending { shown != null && it.provider?.id == shown.id }
    )
}

/**
 * A guide as the playlist shown sees it: [on] for it, the [others] using it too, and the playlist it's the
 * provider's own guide of ([provider]), if it is one.
 */
data class GuideRow(val source: EpgSourceEntity, val on: Boolean, val others: List<String>, val provider: PlaylistEntity?)

@OptIn(ExperimentalCoroutinesApi::class) // flatMapLatest
class GuideSourcesViewModel(private val c: AppContainer) : ViewModel() {
    /** How long each guide's last update took (see [UpdateTimes]). */
    val times = c.epg.times

    private val playlists = c.playlists.observePlaylists().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The playlist whose guides are shown: the one in use. */
    val playlist = combine(c.settings.activePlaylistId, playlists) { id, all -> all.firstOrNull { it.id == id } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Every guide as the playlist shown sees it (see [guideRows]). */
    val sources = combine(
        c.epg.observeSources(),
        c.epg.observeLinks(),
        playlists,
        playlist,
        playlist.flatMapLatest { p -> p?.let { c.epg.observeGuideOrder(it.id) } ?: flowOf(emptyList()) }
    ) { s, l, p, shown, order -> guideRows(s, l, p, shown, order) }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    var name by mutableStateOf("")
    var url by mutableStateOf("")
    private val work = WorkRunner(c.appScope, viewModelScope, c.sync.state)

    /** Progress and the outcome of the last add, update or match, all shown in the one place. */
    val status: WorkStatus? get() = work.status

    /** Adds the typed address; false if it can't start yet (nothing typed, or something else is running). */
    fun add(): Boolean {
        if (url.isBlank() || !addAndLoad(name, url)) return false
        name = ""
        url = ""
        return true
    }

    fun addFree(g: FreeGuide) = addAndLoad(g.sourceName, g.url)

    private fun addAndLoad(name: String, url: String): Boolean {
        val pid = playlist.value?.id ?: return false
        val shown = name.trim().ifEmpty { url.trim() }
        return work.run(appString(R.string.live_guide_adding, shown)) {
            loadOne(c.epg.addSource(name, url, pid), shown, appString(R.string.live_guide_added, shown))
        }
    }

    /** Updates just guide [id] (named [shown]): [done], or its own error if it couldn't be loaded. */
    private suspend fun loadOne(id: Long, shown: String, done: String) =
        // A guide that couldn't be loaded doesn't fail the update (the others still load), so look for its own error.
        update(done, only = id) { errors ->
            errors[id]?.let { WorkStatus(appString(R.string.live_guide_load_failed, shown), it, failed = true) }
        }

    fun refresh() = work.run(appString(R.string.live_guide_updating)) {
        update(appString(R.string.live_guide_updated)) { errors ->
            if (errors.isEmpty()) return@update null
            val names = sources.value.map { it.source }.filter { it.id in errors }.joinToString { it.name }
            WorkStatus(appString(R.string.live_guide_some_failed), "$names: ${errors.values.first()}", failed = true)
        }
    }

    /**
     * Updates the guide (downloading just [only], if given): [done], with how many channels have a guide now, unless
     * [check] finds a problem.
     */
    private suspend fun update(done: String, only: Long? = null, check: (Map<Long, String>) -> WorkStatus?): WorkStatus {
        val before = coverage()
        val errors = c.sync.updateGuide(only).getOrElse { return WorkRunner.failed(appString(R.string.common_guide_update_failed), it) }
        return check(errors) ?: WorkStatus(done, coverageText(before, coverage()))
    }

    /** How many of the shown playlist's channels have a guide. */
    private suspend fun coverage() = c.epg.coverage(playlist.value?.id ?: 0)

    /** Switches [row]'s guide on or off for the playlist shown. Switched on, it's loaded then if it needs to be. */
    fun toggle(row: GuideRow) = viewModelScope.launch {
        val pid = playlist.value?.id ?: return@launch
        val s = row.source
        if (c.epg.setSourceOn(pid, s, !row.on)) {
            work.run(appString(R.string.live_guide_updating)) {
                loadOne(s.id, s.name, appString(R.string.live_guide_updated))
            }
        }
    }

    fun remove(s: EpgSourceEntity) = viewModelScope.launch { c.epg.removeSource(s.id) }

    /** The moves made here (see [move]). */
    private class Moves {
        /** One at a time: each reads the order the last one left. */
        val lock = Mutex()

        /** Each playlist's guides in their order before the first move here. */
        val starts = HashMap<Long, List<Long>>()
    }

    private val moves = Moves()

    /**
     * Moves [row]'s guide one place [up] or down in the playlist's order (the owner, 2026-11-13). The channels are matched
     * to the guides in the new order only on leaving the screen, so that a guide can be moved several places at once.
     */
    fun move(row: GuideRow, up: Boolean) {
        val pid = playlist.value?.id ?: return
        // Copied, so that the job holds these and not the whole screen.
        val moves = moves
        val epg = c.epg
        val dao = c.db.epg()
        val work = work
        val end = WorkStatus(appString(R.string.live_guide_order_end))
        // In the app's scope, so that Back just after a move does not stop it half done. Started at once on the main
        // thread, so that the moves take the lock in the order they were pressed.
        c.appScope.launch(Dispatchers.Main.immediate) {
            moves.lock.withLock {
                if (pid !in moves.starts) moves.starts[pid] = dao.guideOrder(pid)
                when {
                    !epg.moveSource(pid, row.source.id, up) -> work.show(end)
                    work.status == end -> work.show(null)
                }
            }
        }
    }

    // In the sync's own scope, as this one ends: the matching's progress shows with the other updates (see UpdateStatus).
    override fun onCleared() {
        val moves = moves
        val dao = c.db.epg()
        val sync = c.sync
        // After the moves pressed before it (see move).
        c.appScope.launch(Dispatchers.Main.immediate) {
            moves.lock.withLock {
                moves.starts.forEach { (pid, order) -> if (dao.guideOrder(pid) != order) sync.refreshFor(pid, emptySet(), rematch = true) }
            }
        }
    }

    private fun coverageText(before: GuideCoverage, now: GuideCoverage): String {
        val gained = now.withGuide - before.withGuide
        val n = now.withGuide
        val coverage = if (gained > 0) {
            appPlural(R.plurals.live_guide_coverage_more, n, formatCount(n), formatCount(gained))
        } else {
            appPlural(R.plurals.live_guide_coverage, n, formatCount(n))
        }
        if (now.noGuide == 0) return coverage
        val none = appPlural(R.plurals.live_guide_coverage_none, now.noGuide, formatCount(now.noGuide))
        return "$coverage $none"
    }
}

@Composable
fun GuideSourcesScreen() {
    val vm = appViewModel { GuideSourcesViewModel(it) }
    val sources by vm.sources.collectAsState()
    val playlist by vm.playlist.collectAsState()
    val times by vm.times.collectAsState()
    val name = playlist?.name.orEmpty()
    var adding by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.common_guide_sources)
    SettingsPage(if (playlist == null) title else "$title · $name") {
        item {
            Muted(stringResource(R.string.live_guide_sources_intro), maxLines = 2)
        }
        item {
            ButtonRow {
                PillButton(stringResource(R.string.live_guide_add), { adding = true }, rememberFirstFocus(once = true), primary = true)
                PillButton(stringResource(R.string.live_guide_update_now), vm::refresh)
            }
        }
        // Directly under the buttons, so whatever was pressed, its progress and outcome show in the same place.
        item(key = "status") { StatusPanel(vm.status) }
        val ordered = sources.count { it.on } > 1
        if (ordered) item { Muted(stringResource(R.string.live_guide_order_help), maxLines = 2) }
        if (sources.isEmpty()) item { Muted(stringResource(R.string.live_guide_none_yet)) }
        items(sources, key = { it.source.id }) { row ->
            val s = row.source
            val moves = ordered && row.on
            CardWithButtons(hasButtons = moves || s.playlistId == null, card = { size ->
                TvCard(onClick = { vm.toggle(row) }, color = Palette.surfaceLow, modifier = size, fill = true) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = MaterialTheme.typography.titleMedium)
                            Muted(sourceDetails(row, playlist))
                            if (s.programmesUntil > 0) ProgrammesUntil(s.programmesUntil)
                            times[s.id]?.let { UpdateTimes(it) }
                            s.lastError?.let {
                                Text(
                                    stringResource(R.string.live_guide_last_failed, GuideError.text(it)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cardColor(Palette.warning),
                                    maxLines = 1
                                )
                            }
                        }
                        Toggle(row.on)
                    }
                }
            }) {
                // A guide on, of two or more: its place in the order, which decides between guides that both match.
                if (moves) {
                    PillButton(stringResource(R.string.live_guide_move_up), { vm.move(row, up = true) }, compact = true)
                    PillButton(stringResource(R.string.live_guide_move_down), { vm.move(row, up = false) }, compact = true)
                }
                if (s.playlistId == null) PillButton(stringResource(R.string.common_remove), { vm.remove(s) })
            }
        }
    }
    if (adding) AddGuidePanel(vm, sources.map { it.source }) { adding = false }
}

/**
 * How long the guide's last update took, step by step: "Last update: download 12.0 s · channel list 3.1 s · matching
 * 20.4 s · programmes 41.2 s, saving 18.0 s". Steps that did not run are left out.
 */
@Composable
private fun UpdateTimes(t: GuideTimes) {
    val steps = guideSteps(t) ?: return
    Text(
        stringResource(R.string.live_guide_times, steps),
        style = MaterialTheme.typography.bodySmall,
        color = cardColor(Palette.textMuted),
        maxLines = 2
    )
}

/** The steps of [t] that ran, with how long each took (see [UpdateTimes]); null when none ran. */
@Composable
internal fun guideSteps(t: GuideTimes): String? = listOfNotNull(
    t.download?.let { stringResource(R.string.live_guide_time_download, formatSeconds(it)) },
    t.channels?.let { stringResource(R.string.live_guide_time_channels, formatSeconds(it)) },
    t.matching?.let { stringResource(R.string.live_guide_time_matching, formatSeconds(it)) },
    t.programmes?.let { stringResource(R.string.live_guide_time_programmes, formatSeconds(it), formatSeconds(t.saving ?: 0)) },
).takeIf { it.isNotEmpty() }?.joinToString(" · ")

/** When a guide's programmes end, in the warning colour once that is past: the guide is out of date. */
@Composable
private fun ProgrammesUntil(untilMs: Long) {
    val now by rememberMinuteClock()
    Text(
        stringResource(R.string.live_guide_programmes_until, formatDateTime(untilMs)),
        style = MaterialTheme.typography.bodyMedium,
        color = cardColor(if (untilMs < now) Palette.warning else Palette.textMuted),
        maxLines = 1
    )
}

/** Adding a guide: a free one for a country (the TV's own first), or any XMLTV address. Closes once one is added. */
@Composable
private fun AddGuidePanel(vm: GuideSourcesViewModel, sources: List<EpgSourceEntity>, onDismiss: () -> Unit) {
    val free = remember(sources) { FreeGuides.notAdded(sources) }
    // Wider than a menu: it has text boxes for an address. A list of its own, so the panel's column does not scroll.
    BoardPanel(onDismiss, width = 560.dp, scroll = false) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(BoardPanelGap)) {
            item { BoardPanelTitle(stringResource(R.string.live_guide_add), Modifier.padding(bottom = 6.bd)) }
            vm.status?.takeIf { it.working }?.let { status ->
                item { BoardPanelText(stringResource(R.string.live_guide_wait, status.title), color = Palette.warning) }
            }
            item {
                Column(Modifier.padding(top = 4.bd), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BoardSection(stringResource(R.string.live_guide_own_address))
                    val urlEdit = rememberSaveable { mutableStateOf(false) }
                    val nameHint = stringResource(R.string.live_guide_name_hint)
                    TvTextField(vm.name, { vm.name = it }, nameHint, Modifier.fillMaxWidth(), onNext = { urlEdit.value = true })
                    TvTextField(vm.url, {
                        vm.url = it
                    }, "https://…/guide.xml.gz", Modifier.fillMaxWidth(), keyboardType = KeyboardType.Uri, editing = urlEdit)
                    PillButton(stringResource(R.string.live_guide_add_this), {
                        if (vm.add()) onDismiss()
                    }, if (free.isEmpty()) rememberFirstFocus() else Modifier, primary = true)
                }
            }
            item {
                Column(Modifier.padding(top = 8.bd), verticalArrangement = Arrangement.spacedBy(4.bd)) {
                    BoardSection(stringResource(R.string.live_guide_free_title))
                    BoardPanelSubtitle(stringResource(R.string.live_guide_free_note), Modifier.padding(horizontal = 14.bd))
                }
            }
            itemsIndexed(free, key = { _, g -> g.code }) { i, g ->
                BoardOption(g.country, modifier = if (i == 0) rememberFirstFocus() else Modifier) { if (vm.addFree(g)) onDismiss() }
            }
        }
    }
}

/** Where [row]'s guide is from, its size, and which playlists use it, as [shown] sees it. */
private fun sourceDetails(row: GuideRow, shown: PlaylistEntity?): String {
    val s = row.source
    val parts = mutableListOf(
        when (row.provider?.id) {
            null -> s.url
            shown?.id -> appString(R.string.live_guide_from_provider)
            else -> appString(R.string.live_guide_from_other_provider, row.provider.name)
        }
    )
    if (s.channelCount > 0) parts += appPlural(R.plurals.live_guide_source_channels, s.channelCount, formatCount(s.channelCount))
    when {
        !row.on && row.others.isEmpty() -> parts += appString(R.string.live_guide_not_used)
        !row.on -> parts += appString(R.string.live_guide_off_here)
        else -> {
            if (s.lastImportAt > 0) parts += appString(R.string.common_updated_at, formatDateTime(s.lastImportAt))
            if (row.others.isNotEmpty()) parts += appString(R.string.live_guide_also_used_by, row.others.joinToString())
        }
    }
    return parts.joinToString(" · ")
}

// ---------------------------------------------------------------- matching

/** [status] is what the matching query filters on; [count] the tab's number. */
enum class MatchTab(@param:StringRes val label: Int, val status: Int, val count: (MatchCounts) -> Int) {
    ALL(R.string.live_guide_tab_all, 0, { it.total }),
    UNMATCHED(R.string.live_guide_no_guide, 1, { it.unmatched }),
    AUTO(R.string.live_guide_tab_auto, 2, { it.auto }),
    MANUAL(R.string.live_guide_tab_manual, 3, { it.manual })
}

/** One candidate in the right-hand panel: from the matcher (with a score) or from a name search. */
data class GuideChoice(val candidate: EpgCandidate, val score: Double?, val sourceName: String)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class GuideMatchingViewModel(private val c: AppContainer, private val playlistId: Long, val initial: Long?) : ViewModel() {
    val tab = MutableStateFlow(MatchTab.ALL)
    val filter = MutableStateFlow("")
    val counts = c.epg.observeMatchCounts(playlistId).stateIn(viewModelScope, SharingStarted.Eagerly, MatchCounts(0, 0, 0, 0))
    val channels = combine(tab, filter.debounce(250)) { t, f -> t to f }
        .flatMapLatest { (t, f) -> c.epg.pageForMatching(playlistId, f, t.status) }
        .cachedIn(viewModelScope)

    var selected by mutableStateOf<ChannelEntity?>(null)
        private set

    /** Until the first channel (opened for one: that one) has taken focus, once for the screen (see GuideMatchingScreen). */
    var firstFocusPending by mutableStateOf(true)
    var mapping by mutableStateOf<MappingInfo?>(null)
        private set

    /** What is on the selected channel now, from the guide chosen for it (reloaded when the guide changes). */
    val nowNext = guideNowNext(viewModelScope, c) { playlistId }
    var search by mutableStateOf("")
    var choices by mutableStateOf<List<GuideChoice>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set

    /**
     * What is on now on each choice's guide channel, by guide and xml id: once looked for (null for nothing on now;
     * not there until looked for).
     */
    var onNow by mutableStateOf<Map<Pair<Long, String>, ProgrammeEntity?>>(emptyMap())
        private set

    private var sources: Map<Long, String> = emptyMap()
    private var searchJob: Job? = null
    private var selectJob: Job? = null
    private var onNowJob: Job? = null

    init {
        viewModelScope.launch {
            c.epg.observeSources().collect { list -> sources = list.associate { it.id to it.name } }
        }
        // A guide updated (or a channel's guide changed): what is on now is looked for again.
        viewModelScope.launch {
            c.epg.changes.drop(1).collect {
                onNow = emptyMap()
                showChoices(choices)
            }
        }
        // Opened for one channel (from its menu): show just that channel, already selected.
        if (initial != null) {
            viewModelScope.launch {
                c.channels.get(playlistId, initial)?.let {
                    filter.value = it.name
                    select(it)
                }
            }
        }
    }

    /** No channel chosen: on a phone, the list shows again in place of a channel's choices. */
    fun deselect() {
        selectJob?.cancel()
        searchJob?.cancel()
        onNowJob?.cancel()
        selected = null
        search = ""
        // The next channel's page must not show this one's guide or choices while its own load.
        mapping = null
        choices = emptyList()
    }

    fun select(ch: ChannelEntity) {
        selected = ch
        search = ""
        searchJob?.cancel()
        selectJob?.cancel() // quick changes of channel must not show an earlier channel's suggestions
        selectJob = viewModelScope.launch {
            mapping = c.epg.mappingInfo(playlistId, listOf(ch.streamId)).firstOrNull()
            nowNext.request(ch.streamId)
            showChoices(suggestionsFor(ch))
        }
    }

    /**
     * Shows [list], and what is on now on the first [ON_NOW_CHOICES] of them: at once from what is stored, then the rest
     * read from their guides' files (one pass for each guide, stopped if other choices are shown meanwhile).
     */
    private fun showChoices(list: List<GuideChoice>, readAfterMs: Long = 0) {
        choices = list
        onNowJob?.cancel()
        val missing = list.take(ON_NOW_CHOICES).map { it.candidate.sourceId to it.candidate.xmlId }.filter { it !in onNow }
        if (missing.isEmpty()) return
        val wanted = missing.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
        onNowJob = viewModelScope.launch {
            // Those stored at once; the rest once read from their guides' files.
            val stored = c.epg.onNow(wanted)
            onNow = onNow + stored
            delay(readAfterMs)
            c.epg.readOnNow(wanted) // only those with no programmes stored
            val found = c.epg.onNow(wanted)
            onNow = onNow + missing.associateWith { found[it] }
        }
    }

    fun onSearch(q: String) {
        search = q
        searchJob?.cancel()
        val ch = selected ?: return
        searchJob = viewModelScope.launch {
            delay(250)
            val found = if (q.isBlank()) {
                suggestionsFor(ch)
            } else {
                c.epg.searchGuideChannels(playlistId, q).map {
                    GuideChoice(
                        EpgCandidate(it.sourceId, it.xmlId, it.displayName, it.nameNorm),
                        null,
                        sources[it.sourceId] ?: ""
                    )
                }
            }
            // Typing still: a guide's file is read once it rests, not at each pause.
            showChoices(found, readAfterMs = SEARCH_READ_AFTER_MS)
        }
    }

    private suspend fun suggestionsFor(ch: ChannelEntity) = c.epg.suggestions(playlistId, ch.name, ch.providerEpgId).map { it.toChoice() }

    private fun EpgMatch.toChoice() = GuideChoice(candidate, score, sources[candidate.sourceId] ?: "")

    private fun change(block: suspend (ChannelEntity) -> Unit) {
        val ch = selected ?: return
        busy = true
        viewModelScope.launch {
            block(ch)
            mapping = c.epg.mappingInfo(playlistId, listOf(ch.streamId)).firstOrNull()
            // From the new choice: at once if its programmes were read for the choices (see showChoices), else when its
            // guide has been read (then the guide changes, and it reloads). Until then, nothing.
            nowNext.entries.remove(ch.streamId)
            nowNext.refresh(ch.streamId)
            busy = false
        }
    }

    fun use(choice: GuideChoice) = change {
        c.epg.setManual(
            playlistId,
            it.streamId,
            choice.candidate.sourceId,
            choice.candidate.xmlId,
            mapping?.offsetMinutes ?: 0
        )
    }
    fun noGuide() = change { c.epg.setNoGuide(playlistId, it.streamId) }
    fun reset() = change { c.epg.resetToAutomatic(playlistId, it.streamId, it.name, it.providerEpgId) }
    override fun onCleared() = c.epg.releaseMatcher()

    fun shiftTime() = change {
        val next = ((mapping?.offsetMinutes ?: 0) / 60 + 1).let { h -> if (h > 3) -3 else h } * 60
        c.epg.setOffset(playlistId, it.streamId, next)
    }
}

@Composable
fun GuideMatchingScreen(playlistId: Long, streamId: Long?) {
    val vm = appViewModel(key = "match-$playlistId-$streamId") { GuideMatchingViewModel(it, playlistId, streamId) }
    val counts by vm.counts.collectAsState()
    val filter by vm.filter.collectAsState()
    val items = vm.channels.collectAsLazyPagingItems()
    vm.nowNext.PauseWhenHidden()

    val form = LocalFormFactor.current
    // On a phone, the list or, once a channel is chosen, its choices: Back goes from the choices to the list.
    val choosing = form == FormFactor.PHONE && vm.selected != null
    val onBack = if (choosing) vm::deselect else PreviousPage
    BackHandler(enabled = choosing, onBack = vm::deselect)
    SettingsColumn(
        // Something given focus first (the search box, before the channels are in): the first channel no longer
        // takes it from there. (Its own first focus ends it too.)
        Modifier.onFocusChanged { if (it.hasFocus) vm.firstFocusPending = false },
        spacing = 14.dp,
        tvPadding = PaddingValues(horizontal = 56.dp, vertical = 32.dp)
    ) {
        MatchingHeader(vm, counts, onBack)
        // Kept here: on a phone, the list is left for a channel's choices, and is where it was on coming back.
        val listState = rememberLazyListState()
        when {
            form != FormFactor.PHONE -> {
                val tv = form.isTv
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(if (tv) 24.dp else 16.dp)) {
                    // Unfolded, the list is a little narrower than the choices.
                    MatchList(vm, items, filter, listState, if (tv) Modifier.width(480.dp) else Modifier.weight(UNFOLDED_LIST))
                    ChoicePanel(vm, Modifier.weight(1f))
                }
            }
            choosing -> ChoicePanel(vm, Modifier)
            else -> MatchList(vm, items, filter, listState, Modifier.fillMaxWidth())
        }
    }
}

/** The list's share of an unfolded screen's width, against 1 for the choices. */
private const val UNFOLDED_LIST = 0.8f

/** The title, what the page is for, and the tabs (all channels, matched, not matched) with their counts. */
@Composable
private fun MatchingHeader(vm: GuideMatchingViewModel, counts: MatchCounts, onBack: () -> Unit) {
    val tab by vm.tab.collectAsState()
    // On a TV, the tabs are beside the title, 8 apart from it and from each other.
    val gap = if (LocalFormFactor.current.isTv) Modifier.padding(start = 8.dp) else Modifier
    SettingsHeader(stringResource(R.string.common_guide_matching), stringResource(R.string.live_guide_matching_intro), onBack) {
        MatchTab.entries.forEach { t ->
            PillButton("${stringResource(t.label)} ${formatCount(t.count(counts))}", { vm.tab.value = t }, gap, primary = t == tab)
        }
    }
}

/** The channels to match, with a box to filter them ([filter]); a channel picked shows its choices. */
@Composable
private fun MatchList(
    vm: GuideMatchingViewModel,
    items: LazyPagingItems<MatchRow>,
    filter: String,
    state: LazyListState,
    modifier: Modifier
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val hint = stringResource(R.string.live_guide_filter_hint)
        FilterField(filter, { vm.filter.value = it }, hint, Modifier.fillMaxWidth())
        LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(count = items.itemCount, key = items.itemKey { it.channel.streamId }) { i ->
                val row = items[i] ?: return@items
                // The first channel takes focus, not the filter: once, and opened from a channel's menu, that
                // channel (once the list is filtered to it: unfiltered first, another can be first).
                val shown = vm.initial != null && items.itemSnapshotList.any { it?.channel?.streamId == vm.initial }
                val first = if (shown) row.channel.streamId == vm.initial else i == 0
                // Asked again as it takes focus: the search box can have taken it meanwhile.
                val focus = Modifier.restoreFocusIf(vm.firstFocusPending && first, { vm.firstFocusPending }) {
                    vm.firstFocusPending = false
                }
                MatchRowCard(row, row.channel.streamId == vm.selected?.streamId, focus) { vm.select(row.channel) }
            }
        }
    }
}

@Composable
private fun MatchRowCard(row: MatchRow, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ch = row.channel
    TvCard(onClick = onClick, selected = selected, color = Palette.surfaceLow, modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ChannelLogo(ch.logoUrl, ch.shownName, 52.dp, 30.dp)
            Column(Modifier.weight(1f)) {
                Text(ch.shownName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Muted(row.guideName?.let { "$it (${row.sourceName})" } ?: stringResource(R.string.live_guide_no_data))
            }
            StatusChip(row)
        }
    }
}

@Composable
private fun StatusChip(row: MatchRow) {
    val (label, fg, bg) = when {
        row.mapSourceId == null -> Triple(stringResource(R.string.live_guide_chip_none), Palette.danger, Palette.danger.copy(alpha = 0.15f))
        row.mapManual == true -> Triple(stringResource(R.string.live_guide_chip_set), LocalAccent.current.soft, LocalAccent.current.tint)
        else -> Triple(
            stringResource(R.string.live_guide_chip_auto, ((row.mapScore ?: 0.0) * 100).toInt()),
            Palette.warning,
            Palette.warning.copy(alpha = 0.15f)
        )
    }
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        color = fg,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

/** "Currently: " the guide channel [m] and the guide it comes from, with its time shift (also in a channel's Channel info). */
@Composable
fun currentGuideText(m: MappingInfo): String {
    val name = (m.displayName ?: m.xmlId).toString()
    val src = m.sourceName ?: ""
    return if (m.offsetMinutes == 0) {
        stringResource(R.string.live_guide_current, name, src)
    } else {
        stringResource(R.string.live_guide_current_shifted, name, src, m.offsetMinutes / 60)
    }
}

/** The guide chosen for the channel, and what is on now in it ([nowNext]: null until loaded). */
@Composable
private fun CurrentGuide(m: MappingInfo, nowNext: NowNext?) {
    Muted(currentGuideText(m))
    val now = nowNext?.now
    when {
        nowNext == null -> Unit
        now == null -> Muted(stringResource(R.string.live_guide_on_now_none))
        else -> Muted(stringResource(R.string.live_guide_on_now, now.title, formatRange(now.startMs, now.stopMs)))
    }
}

/** What is on now on [choice]'s guide channel, once looked for (see GuideMatchingViewModel.showChoices). */
@Composable
private fun ChoiceOnNow(vm: GuideMatchingViewModel, choice: GuideChoice, now: Long) {
    val key = choice.candidate.sourceId to choice.candidate.xmlId
    if (key !in vm.onNow) return
    // One that has ended since: nothing, until it is looked for again.
    val p = vm.onNow[key]?.takeIf { it.stopMs > now }
    if (p == null && vm.onNow[key] != null) return
    if (p == null) {
        Muted(stringResource(R.string.live_guide_on_now_none))
    } else {
        Muted(stringResource(R.string.live_guide_on_now, programmeTitle(p.title), formatRange(p.startMs, p.stopMs)))
    }
}

@Composable
private fun ChoicePanel(vm: GuideMatchingViewModel, modifier: Modifier) {
    val ch = vm.selected
    val now by rememberMinuteClock()
    Column(
        modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).background(Palette.surfaceLow).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (ch == null) {
            Muted(stringResource(R.string.live_guide_select_channel), maxLines = 2)
            return@Column
        }
        Muted(stringResource(R.string.live_guide_choose_for))
        Text(ch.shownName, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        // The channel's own guide id, from the provider's channel list: to compare with the choices' ids (the owner,
        // 2026-12-01).
        ch.providerEpgId?.takeIf { it.isNotBlank() }?.let { Muted(stringResource(R.string.live_guide_channel_id, it)) }
        val m = vm.mapping
        if (m?.sourceId == null) {
            Muted(stringResource(R.string.live_guide_current_none))
        } else {
            CurrentGuide(m, vm.nowNext.entries[ch.streamId])
        }
        TvTextField(
            vm.search,
            vm::onSearch,
            stringResource(R.string.live_guide_search_hint),
            Modifier.fillMaxWidth(),
            leading = { Icon(AppIcons.Search, null, tint = Palette.textDim, modifier = Modifier.size(18.dp)) }
        )
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(vm.choices, key = { "${it.candidate.sourceId}/${it.candidate.xmlId}" }) { choice ->
                val current = m?.sourceId == choice.candidate.sourceId && m.xmlId == choice.candidate.xmlId
                TvCard(onClick = {
                    vm.use(choice)
                }, selected = current, color = Palette.surface, modifier = Modifier.fillMaxWidth(), fill = true) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                choice.candidate.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Muted("${choice.sourceName} · ${choice.candidate.xmlId}")
                            ChoiceOnNow(vm, choice, now)
                        }
                        choice.score?.let {
                            Text(
                                stringResource(R.string.live_guide_match_score, (it * 100).toInt()),
                                style = MaterialTheme.typography.labelMedium,
                                color = cardColor(LocalAccent.current.soft)
                            )
                        }
                    }
                }
            }
            if (vm.choices.isEmpty()) {
                item {
                    Muted(stringResource(R.string.live_guide_no_results), maxLines = 2)
                }
            }
        }
        Box(Modifier.height(4.dp))
        ButtonRow(spacing = 10.dp) {
            PillButton(stringResource(R.string.live_guide_time_shift, (m?.offsetMinutes ?: 0) / 60), vm::shiftTime)
            PillButton(stringResource(R.string.live_guide_no_guide), vm::noGuide)
            PillButton(stringResource(R.string.live_guide_reset), vm::reset)
        }
    }
}

/** How many of a channel's guide choices show what is on now (the ones on screen, about). */
private const val ON_NOW_CHOICES = 10

/** How long search results rest before their guides' files are read for what is on now. */
private const val SEARCH_READ_AFTER_MS = 750L
