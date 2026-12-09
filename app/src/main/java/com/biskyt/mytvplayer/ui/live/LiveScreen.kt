package com.biskyt.mytvplayer.ui.live

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.data.label
import com.biskyt.mytvplayer.data.labelGroup
import com.biskyt.mytvplayer.data.programmeTitle
import com.biskyt.mytvplayer.ui.LocalNavigator
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.appViewModel
import com.biskyt.mytvplayer.ui.common.AmbientSource
import com.biskyt.mytvplayer.ui.common.CatchupMark
import com.biskyt.mytvplayer.ui.common.CategoryEntry
import com.biskyt.mytvplayer.ui.common.ChannelLogo
import com.biskyt.mytvplayer.ui.common.FilteredCategoryColumn
import com.biskyt.mytvplayer.ui.common.FlashLabel
import com.biskyt.mytvplayer.ui.common.KeepInView
import com.biskyt.mytvplayer.ui.common.ListHeader
import com.biskyt.mytvplayer.ui.common.LocalAmbience
import com.biskyt.mytvplayer.ui.common.LockedCategory
import com.biskyt.mytvplayer.ui.common.MovableTile
import com.biskyt.mytvplayer.ui.common.MoveBackHandler
import com.biskyt.mytvplayer.ui.common.MoveHint
import com.biskyt.mytvplayer.ui.common.MoveLayout
import com.biskyt.mytvplayer.ui.common.Muted
import com.biskyt.mytvplayer.ui.common.NowLine
import com.biskyt.mytvplayer.ui.common.NowNext
import com.biskyt.mytvplayer.ui.common.PageFocus
import com.biskyt.mytvplayer.ui.common.PillButton
import com.biskyt.mytvplayer.ui.common.ProgressLine
import com.biskyt.mytvplayer.ui.common.TabScaffold
import com.biskyt.mytvplayer.ui.common.TvCard
import com.biskyt.mytvplayer.ui.common.afterRemoval
import com.biskyt.mytvplayer.ui.common.ambientSource
import com.biskyt.mytvplayer.ui.common.categoryEntries
import com.biskyt.mytvplayer.ui.common.collectIds
import com.biskyt.mytvplayer.ui.common.digit
import com.biskyt.mytvplayer.ui.common.distinctLabels
import com.biskyt.mytvplayer.ui.common.glowRoom
import com.biskyt.mytvplayer.ui.common.glowRoomPadding
import com.biskyt.mytvplayer.ui.common.isGuide
import com.biskyt.mytvplayer.ui.common.isLockedCategory
import com.biskyt.mytvplayer.ui.common.nowLine
import com.biskyt.mytvplayer.ui.common.numberLabel
import com.biskyt.mytvplayer.ui.common.pageItem
import com.biskyt.mytvplayer.ui.common.pageKeys
import com.biskyt.mytvplayer.ui.common.raiseOnFocus
import com.biskyt.mytvplayer.ui.common.rememberMinuteClock
import com.biskyt.mytvplayer.ui.common.restoreFocusIf
import com.biskyt.mytvplayer.ui.common.reveal
import com.biskyt.mytvplayer.ui.common.rowsInView
import com.biskyt.mytvplayer.ui.phone.PhoneGuide
import com.biskyt.mytvplayer.ui.phone.PhoneLive
import com.biskyt.mytvplayer.ui.theme.LocalFormFactor
import com.biskyt.mytvplayer.ui.theme.Palette

@Composable
fun LiveScreen(initialFilter: ChannelFilter?, initialGuide: Boolean, radio: Boolean = false) {
    val nav = LocalNavigator.current
    val vm = appViewModel { LiveViewModel(it, initialFilter, initialGuide, nav.picked, radio) }
    vm.nowNext.PauseWhenHidden()
    val filter by vm.filter.collectAsState()
    val pid by vm.playlistId.collectAsState()
    val play: (ChannelEntity) -> Unit = { ch ->
        vm.focusStreamId = ch.streamId
        nav.push(Screen.Player(pid, ch.streamId, filter, vm.kinds.value))
    }
    // In the Catch-up lists, OK opens the channel's past programmes (Watch, in its options, plays it live).
    val open: (ChannelEntity) -> Unit = { ch ->
        if (vm.catchupMode) {
            vm.focusStreamId = ch.streamId
            nav.push(Screen.Catchup(ch.playlistId, ch.streamId))
        } else {
            play(ch)
        }
    }
    // A phone or an unfolded foldable (the owner, 2026-11-25): the list drawn for touch, and the guide too (2026-11-26).
    if (!LocalFormFactor.current.isTv) return if (initialGuide) PhoneGuide(vm, play) else PhoneLive(vm, play, open)

    LaunchedEffect(Unit) { vm.restoreFocusPending = true }
    // Right from the categories enters the guide's programmes (see GuideGrid).
    val guideEntry = remember { FocusRequester() }
    // Whether focus is in the list or guide: the Guide button then takes it on into the other view.
    val inContent = remember { mutableStateOf(false) }

    TabScaffold(
        vm.tab,
        // Anywhere on the screen, the tabs included (else the TV would take the Guide button for its own guide): 0–9
        // on the remote jumps straight to that channel number; the Guide button switches list/guide.
        Modifier.onPreviewKeyEvent { e ->
            val digit = e.key.digit()
            when {
                e.type != KeyEventType.KeyDown -> e.key.isGuide()
                digit != null -> {
                    vm.playNumber = play
                    vm.numberEntry.type(digit)
                    true
                }
                e.key.isGuide() -> {
                    vm.showGuide(!vm.guideMode, moveFocus = inContent.value)
                    true
                }
                else -> false
            }
        }
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 56.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            // Only while the guide is there to take it (a requester with nothing attached fails the key).
            val guideShown = vm.guideMode && vm.filters.settled
            Box(
                // A key in the categories: the user is there, and the list's first focus (once per visit) must not take
                // the focus from them when the list loads late (a slow box, or the category shown in place of one
                // hidden). Not a focus the app moves there itself: the channel played last still takes it back.
                Modifier.onPreviewKeyEvent {
                    // Also Right: the focus goes where the user moves it, and the guide still shows the channel used last.
                    if (it.type == KeyEventType.KeyDown) vm.restoreFocusPending = false
                    false
                }
            ) {
                LiveCategories(vm, filter, if (guideShown) guideEntry else FocusRequester.Default)
            }
            Column(Modifier.weight(1f)) {
                val filterBox = remember { FocusRequester() }
                ListHeader(vm, filter, Modifier.focusRequester(filterBox))
                MoveHint(vm.mover, CAT_LIVE, MoveLayout.COLUMN, Modifier.padding(bottom = 8.dp))
                // One paged list for both views, so the one switched to has its rows (and somewhere for focus) at once.
                val items = vm.channels.collectAsLazyPagingItems()
                val categories by vm.categories.collectAsState()
                val lockedCategory = isLockedCategory(categories, (filter as? ChannelFilter.Category)?.id)
                BackToFilter(filterBox, inContent) {
                    when {
                        !vm.filters.settled -> Unit
                        lockedCategory -> LockedCategory()
                        vm.guideMode -> GuideGrid(vm, items, play, guideEntry, up = filterBox)
                        else -> ChannelList(vm, items, open)
                    }
                }
            }
        }
    }
    vm.optionsFor?.let { ch -> ChannelOptionsSheet(ch, vm, play) }
    if (vm.numberEntry.typed.isNotEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) { FlashLabel(vm.numberEntry.typed) }
    }
}

/**
 * Back with focus in [content] (the list or guide; [inside] says whether it is) goes up to the filter box (as does Up
 * from the guide's first row, see GuideGrid); anywhere else Back leaves Live TV.
 */
@Composable
private fun BackToFilter(filterBox: FocusRequester, inside: MutableState<Boolean>, content: @Composable () -> Unit) {
    BackHandler(enabled = inside.value) { runCatching { filterBox.requestFocus() } }
    Box(Modifier.onFocusChanged { inside.value = it.hasFocus }) { content() }
}

@Composable
private fun LiveCategories(vm: LiveViewModel, selected: ChannelFilter, right: FocusRequester) {
    val entries = liveEntries(vm)
    // The Catch-up tab's column: all catch-up channels, then each category that has some (none to hide).
    if (vm.catchupMode) return FilteredCategoryColumn(entries, fixed = 1, selected, vm.filters::focus, vm.filters::select, right = right)
    FilteredCategoryColumn(entries, fixed = 3, selected, vm.filters::focus, vm.filters::select, vm::hideCategory, right)
}

/**
 * The lists to pick from, for a TV's column and a phone's chips: Favourites, Recently watched and All channels, then the
 * categories A to Z; in the Catch-up tab, all catch-up channels, then each category that has some.
 */
@Composable
internal fun liveEntries(vm: LiveViewModel): List<CategoryEntry<ChannelFilter>> {
    if (vm.catchupMode) {
        val categories by vm.catchupCategories.collectAsState()
        val all = stringResource(R.string.live_all_catchup)
        return remember(categories, all) {
            listOf<CategoryEntry<ChannelFilter>>(CategoryEntry(ChannelFilter.Catchup, all, categories.sumOf { it.count })) +
                distinctLabels(categories, { it.label }, { it.labelGroup }) { c, label ->
                    CategoryEntry<ChannelFilter>(ChannelFilter.CatchupCategory(c.categoryId), label, c.count)
                }
        }
    }
    val categories by vm.categories.collectAsState()
    val favourites = stringResource(R.string.common_favourites)
    val recent = stringResource(R.string.common_recent)
    val all = stringResource(R.string.live_all_channels)
    // The count the list's heading shows for All channels too.
    val total by vm.totalCount.collectAsState()
    return remember(categories, favourites, recent, all, total) {
        listOf<CategoryEntry<ChannelFilter>>(
            CategoryEntry(ChannelFilter.Favourites, favourites),
            CategoryEntry(ChannelFilter.Recent, recent),
            CategoryEntry(ChannelFilter.All, all, total)
        ) + categoryEntries<ChannelFilter>(categories) { ChannelFilter.Category(it.categoryId) }
    }
}

@Composable
private fun ListHeader(vm: LiveViewModel, filter: ChannelFilter, filterModifier: Modifier) {
    val query by vm.query.collectAsState()
    // Each tab reads only its own category list.
    val (title, count) = if (vm.catchupMode) {
        val categories by vm.catchupCategories.collectAsState()
        val shown = (filter as? ChannelFilter.CatchupCategory)?.let { f -> categories.firstOrNull { it.categoryId == f.id } }
        (shown?.label ?: stringResource(R.string.common_catchup)) to (shown?.count ?: categories.sumOf { it.count })
    } else {
        val categories by vm.categories.collectAsState()
        val total by vm.totalCount.collectAsState()
        val favs = vm.favouriteIds.collectIds()
        when (filter) {
            ChannelFilter.All -> stringResource(R.string.live_all_channels) to total
            ChannelFilter.Favourites -> stringResource(R.string.common_favourites) to favs.size
            is ChannelFilter.Category -> categories.firstOrNull { it.categoryId == filter.id }.let {
                (it?.label ?: stringResource(R.string.common_channels)) to
                    it?.channelCount
            }
            else -> stringResource(R.string.common_recent) to null
        }
    }
    ListHeader(title, count, query, { vm.query.value = it }, stringResource(R.string.live_filter_hint), filterModifier) {
        Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Palette.surface).padding(4.dp)) {
            PillButton(stringResource(R.string.live_view_list), { vm.showGuide(false, moveFocus = false) }, primary = !vm.guideMode)
            PillButton(stringResource(R.string.live_view_guide), { vm.showGuide(true, moveFocus = false) }, primary = vm.guideMode)
        }
    }
}

@Composable
private fun ChannelList(vm: LiveViewModel, items: LazyPagingItems<ChannelEntity>, play: (ChannelEntity) -> Unit) {
    val favs = vm.favouriteIds.collectIds()
    val listState = vm.listState
    val filter by vm.filter.collectAsState()
    val query by vm.query.collectAsState()
    MoveBackHandler(vm.mover, filter, query)
    KeepInView(listState) { vm.mover.movingId(CAT_LIVE)?.let { p -> items.itemSnapshotList.indexOfFirst { it?.streamId == p } } }
    LaunchedEffect(Unit) { if (vm.restoreFocusPending) vm.revealFocused() }
    vm.removedStreamId?.let { removed ->
        LaunchedEffect(removed) {
            afterRemoval(items, removed, vm.removedAt, { it.streamId }) { next ->
                vm.focusStreamId = next
                vm.restoreFocusPending = true
            }
            vm.removedStreamId = null
        }
    }
    val now by rememberMinuteClock()
    val page = remember(filter, query) { PageFocus() } // a page not reached in another list is not taken in this one

    LazyColumn(
        // Room at the sides for the row with focus to glow (see focusGlow), and above the first row.
        Modifier.glowRoom(vertical = false).pageKeys(
            page,
            { items.itemCount },
            enabled = { vm.mover.movingId(CAT_LIVE) == null },
            rows = { listState.rowsInView() }
        ) { listState.reveal(it) },
        state = listState,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = glowRoomPadding(PaddingValues(top = ROW_GLOW, bottom = 40.dp), vertical = false)
    ) {
        items(count = items.itemCount, key = items.itemKey { it.streamId }) { index ->
            val ch = items[index]
            if (ch == null) {
                PlaceholderRow()
            } else {
                // Once per visit, focus goes back to the channel last played (or the first row the first time).
                val wantsFocus = vm.restoreFocusPending && (vm.focusStreamId?.let { it == ch.streamId } ?: (index == 0))
                LaunchedEffect(ch.streamId) { vm.nowNext.request(ch.streamId) }
                // Drawn over the rows beside it while it has focus, so that its glow shows.
                Box(Modifier.raiseOnFocus()) {
                    MovableTile(vm.mover, CAT_LIVE, ch.streamId, MoveLayout.COLUMN) {
                        ChannelRow(
                            ch = ch,
                            nn = vm.nowNext.entries[ch.streamId],
                            favourite = ch.streamId in favs,
                            nowMs = now,
                            onClick = { play(ch) },
                            onLongClick = { vm.openOptions(ch) },
                            modifier = Modifier.restoreFocusIf(wantsFocus) { vm.restoreFocusPending = false }
                                .onFocusChanged { if (it.isFocused) vm.focusMoved(ch.streamId, index) }
                                .pageItem(page, index)
                        )
                    }
                }
            }
        }
    }
    if (items.itemCount == 0) {
        Muted(stringResource(R.string.live_no_channels), Modifier.padding(top = 24.dp))
    }
}

@Composable
fun ChannelRow(
    ch: ChannelEntity,
    nn: NowNext?,
    favourite: Boolean,
    nowMs: Long,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TvCard(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.ambientSource(LocalAmbience.current, AmbientSource.logo(ch.logoUrl)).fillMaxWidth().height(64.dp),
        color = Palette.surfaceLow
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                ch.numberLabel,
                style = MaterialTheme.typography.titleSmall,
                color = Palette.textDim,
                textAlign = TextAlign.End,
                modifier = Modifier.width(48.dp)
            )
            ChannelLogo(ch.logoUrl, ch.shownName, favourite = favourite)
            // Provider names are long ("US: NBC 4 (WDIV) DETROIT HD"), so the name gets the larger share of the row.
            Row(Modifier.weight(1.2f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    ch.shownName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                CatchupMark(ch, Modifier.padding(start = 6.dp))
            }
            Column(Modifier.weight(1f)) {
                when {
                    nn == null -> SkeletonLines()
                    nn.now == null -> Muted(stringResource(R.string.common_no_guide))
                    else -> {
                        Text(
                            programmeTitle(nn.now.title),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            nowLine(nn, NowLine.NEXT),
                            style = MaterialTheme.typography.bodySmall,
                            color = Palette.textDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            if (nn?.now != null) ProgressLine(nn.progress(nowMs), Modifier.width(80.dp))
        }
    }
}

@Composable
private fun SkeletonLines() {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.fillMaxWidth(0.46f).height(12.dp).clip(RoundedCornerShape(6.dp)).background(Palette.surfaceHigh))
        Box(Modifier.fillMaxWidth(0.28f).height(9.dp).clip(RoundedCornerShape(5.dp)).background(Palette.surface))
    }
}

@Composable
private fun PlaceholderRow() {
    Box(Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(14.dp)).background(Palette.surfaceLow))
}

/** Room above the first row for its glow (see focusGlow), which reaches this far out. */
private val ROW_GLOW = 12.dp
