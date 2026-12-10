package com.biskyt.mytvplayer.ui.home

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import com.biskyt.mytvplayer.AppContainer
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.container
import com.biskyt.mytvplayer.core.tmdb.TmdbTitle
import com.biskyt.mytvplayer.core.xtream.EpisodeInfo
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.data.ChannelKinds
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.ChannelEntity
import com.biskyt.mytvplayer.data.db.VOD_TYPES
import com.biskyt.mytvplayer.data.db.VodCard
import com.biskyt.mytvplayer.data.db.WatchProgressEntity
import com.biskyt.mytvplayer.ui.LocalNavigator
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.appViewModel
import com.biskyt.mytvplayer.ui.common.AmbientSource
import com.biskyt.mytvplayer.ui.common.ChannelCard
import com.biskyt.mytvplayer.ui.common.FavouriteMover
import com.biskyt.mytvplayer.ui.common.ItemAction
import com.biskyt.mytvplayer.ui.common.ItemActionsPanel
import com.biskyt.mytvplayer.ui.common.KeepInView
import com.biskyt.mytvplayer.ui.common.LocalReturnFocus
import com.biskyt.mytvplayer.ui.common.MovableRow
import com.biskyt.mytvplayer.ui.common.MovableTile
import com.biskyt.mytvplayer.ui.common.MoveBackHandler
import com.biskyt.mytvplayer.ui.common.MoveHint
import com.biskyt.mytvplayer.ui.common.MoveLayout
import com.biskyt.mytvplayer.ui.common.Muted
import com.biskyt.mytvplayer.ui.common.NowNextLoader
import com.biskyt.mytvplayer.ui.common.OneLine
import com.biskyt.mytvplayer.ui.common.OptionPlace
import com.biskyt.mytvplayer.ui.common.POSTER_WIDTH
import com.biskyt.mytvplayer.ui.common.PillButton
import com.biskyt.mytvplayer.ui.common.Poster
import com.biskyt.mytvplayer.ui.common.PosterCard
import com.biskyt.mytvplayer.ui.common.PosterTile
import com.biskyt.mytvplayer.ui.common.ProgressLine
import com.biskyt.mytvplayer.ui.common.SectionTitle
import com.biskyt.mytvplayer.ui.common.Tab
import com.biskyt.mytvplayer.ui.common.TabScaffold
import com.biskyt.mytvplayer.ui.common.favouriteAction
import com.biskyt.mytvplayer.ui.common.glowRoom
import com.biskyt.mytvplayer.ui.common.glowRoomPadding
import com.biskyt.mytvplayer.ui.common.guideNowNext
import com.biskyt.mytvplayer.ui.common.moveAction
import com.biskyt.mytvplayer.ui.common.onAnyTouch
import com.biskyt.mytvplayer.ui.common.raiseOnFocus
import com.biskyt.mytvplayer.ui.common.rememberMinuteClock
import com.biskyt.mytvplayer.ui.common.settleFor
import com.biskyt.mytvplayer.ui.common.sidewaysOnly
import com.biskyt.mytvplayer.ui.common.titledRow
import com.biskyt.mytvplayer.ui.common.vodActions
import com.biskyt.mytvplayer.ui.common.vodDetails
import com.biskyt.mytvplayer.ui.live.ChannelOptionsPanel
import com.biskyt.mytvplayer.ui.phone.PhoneHome
import com.biskyt.mytvplayer.ui.player.episodeName
import com.biskyt.mytvplayer.ui.theme.LocalFormFactor
import com.biskyt.mytvplayer.ui.vod.TitlePanel
import com.biskyt.mytvplayer.ui.vod.TitlePanels
import com.biskyt.mytvplayer.ui.vod.describedEpisode
import com.biskyt.mytvplayer.ui.vod.downloadAction
import com.biskyt.mytvplayer.ui.vod.downloadEpisode
import com.biskyt.mytvplayer.ui.vod.downloadMovie
import com.biskyt.mytvplayer.ui.vod.episodeAndShowActions
import com.biskyt.mytvplayer.ui.vod.episodeOf
import com.biskyt.mytvplayer.ui.vod.episodeOwnActions
import com.biskyt.mytvplayer.ui.vod.rememberEpisodeCredits
import com.biskyt.mytvplayer.ui.vod.rememberTmdb
import com.biskyt.mytvplayer.ui.vod.rememberTmdbEpisode
import com.biskyt.mytvplayer.ui.vod.setEpisodeWatched
import com.biskyt.mytvplayer.ui.vod.titleExtraActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How many favourite movies, and series, Home shows. */
private const val VOD_ROW_LIMIT = 20

/** How many favourite channels, and recently watched ones, Home shows. */
private const val CHANNEL_ROW_LIMIT = 12

class HomeViewModel(private val c: AppContainer) : ViewModel() {
    fun syncProgress() = c.progressSync.syncSoon()

    private val activePlaylist = c.settings.activePlaylistId
    val playlistId = activePlaylist.stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    /** The playlist, and the kinds of channels shown: radio stations too, unless they are hidden (see ChannelKinds). */
    private val channelLists =
        combine(activePlaylist, c.settings.settings.map { ChannelKinds.shown(it.radio) }.distinctUntilChanged(), ::Pair)

    @OptIn(ExperimentalCoroutinesApi::class)
    val favourites = channelLists.flatMapLatest { (pid, kinds) ->
        c.channels.observeFavourites(pid, CHANNEL_ROW_LIMIT, kinds)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val recent = channelLists.flatMapLatest { (pid, kinds) ->
        c.channels.observeRecent(pid, CHANNEL_ROW_LIMIT, kinds)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The first favourite series and movies, by type ([VOD_TYPES]). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val favouriteVod: Map<String, StateFlow<List<VodCard>>> = VOD_TYPES.associateWith { type ->
        activePlaylist.flatMapLatest { c.vod.observeFavouriteCards(it, type, VOD_ROW_LIMIT) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }

    /** Moving a favourite within its row. */
    val mover = FavouriteMover(viewModelScope, c.favourites) { playlistId.value }

    // The user's changes run on the app's scope: the launcher's options (see ItemOptionsActivity) close as they start one.
    fun setVodFavourite(pid: Long, type: String, id: Long, favourite: Boolean) = c.appScope.launch {
        c.vod.setFavourite(pid, type, id, favourite)
    }

    /** Null until read: Home's first focus waits for it (the row comes first). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val carryOn: StateFlow<List<WatchProgressEntity>?> = activePlaylist.flatMapLatest { c.vod.observeCarryOn(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Which channels, movies and series are favourites, for their options. */
    val favouriteSets = c.favourites

    fun setFavourite(ch: ChannelEntity, favourite: Boolean) = c.appScope.launch {
        c.channels.setFavourite(ch.playlistId, ch.streamId, favourite)
    }

    fun removeRecent(ch: ChannelEntity) = c.appScope.launch { c.channels.removeRecent(ch.playlistId, ch.streamId) }

    fun hide(ch: ChannelEntity) = c.appScope.launch { c.channels.setHidden(ch.playlistId, ch.streamId, true) }

    /** The Continue watching card that was played last, while it plays (see [PlayedCardEffect]). */
    var played: WatchProgressEntity? = null

    val nowNext = guideNowNext(viewModelScope, c) { playlistId.value }
}

@Composable
fun HomeScreen() {
    val vm = appViewModel { HomeViewModel(it) }
    vm.nowNext.PauseWhenHidden()
    // Each time Home shows: what was watched on the user's other TVs (the sync between TVs).
    LaunchedEffect(Unit) { vm.syncProgress() }
    // A phone or an unfolded foldable (the owner, 2026-11-25): its own layout, from the same rows.
    if (LocalFormFactor.current.isTv) TvHome(vm) else PhoneHome(vm)
}

/** Home on a TV: Continue watching, the favourite channels, recently watched, then favourite series and movies. */
@Composable
private fun TvHome(vm: HomeViewModel) {
    val nav = LocalNavigator.current
    val favourites by vm.favourites.collectAsState()
    val recent by vm.recent.collectAsState()
    val carryOnRead by vm.carryOn.collectAsState()
    val carryOn = carryOnRead.orEmpty()
    // States, read where used: shown() below must see a row change after its card is taken off.
    val favouriteVod = VOD_TYPES.associateWith { vm.favouriteVod.getValue(it).collectAsState() }
    val pid = vm.playlistId.collectAsState().value
    // The first card of the first row, at the top of the page: once the rows are read, and each time the app comes back
    // to the front (the owner, 2026-11-11). See TopFocus.
    var options by remember { mutableStateOf<HomeTile?>(null) }
    val top = rememberTopFocus(
        rows = { if (favourites == null || carryOnRead == null) null else carryOnRead.orEmpty().isNotEmpty() },
        busy = { options != null || vm.mover.moving != null }
    )
    val first = Modifier.focusRequester(top.requester)
    // After a card is taken off its row (focus would otherwise go with it): see Refocus.
    var refocus by remember { mutableStateOf<Refocus?>(null) }
    val again = remember { FocusRequester() }
    LaunchedEffect(refocus) { if (refocus != null) runCatching { again.requestFocus() } }
    val scope = rememberCoroutineScope()
    PlayedCardEffect(vm, { carryOnRead }, top) { options != null || vm.mover.moving != null }

    // (Reads the states, so a change shows in a snapshotFlow.)
    fun shown(tile: HomeTile) = tile.isIn(recent, favourites.orEmpty(), carryOnRead.orEmpty()) { favouriteVod.getValue(it).value }

    MoveBackHandler(vm.mover)
    TabScaffold(
        Tab.HOME,
        Modifier.onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) top.use()
            false
        }.onAnyTouch { top.use() }
    ) {
        LazyColumn(
            state = top.list,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 56.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp)
        ) {
            if (carryOn.isNotEmpty()) {
                item {
                    Column {
                        SectionTitle(stringResource(R.string.home_carry_on))
                        CarryOnRow(carryOn, first, refocus?.carryOn, again, top.carryOnRow, { options = HomeTile.CarryOn(it) }) {
                            vm.played = it
                            nav.push(Screen.VodPlayer(pid, it.itemId, it.seriesId, continueSeries = true))
                        }
                    }
                }
            }
            item {
                // The first row unless Continue watching has cards.
                val onTop = (if (carryOn.isEmpty()) first else Modifier).then(
                    if (refocus?.carryOn ==
                        null
                    ) {
                        Modifier.focusRequester(again)
                    } else {
                        Modifier
                    }
                )
                Column {
                    SectionTitle(stringResource(R.string.home_on_now))
                    MoveHint(vm.mover, CAT_LIVE, MoveLayout.ROW)
                    val favs = favourites
                    when {
                        favs == null -> Unit
                        favs.isEmpty() -> EmptyFavourites(onTop) { nav.reset(Screen.Live()) }
                        else -> ChannelCardRow(favs, vm.nowNext, {
                            options = HomeTile.Channel(it, ChannelFilter.Favourites)
                        }, onTop, vm.mover, top.channelRow) {
                            nav.push(Screen.Player(pid, it.streamId, ChannelFilter.Favourites))
                        }
                    }
                }
            }
            if (recent.isNotEmpty()) {
                item {
                    Column {
                        SectionTitle(stringResource(R.string.common_recent))
                        ChannelCardRow(recent, vm.nowNext, { options = HomeTile.Channel(it, ChannelFilter.Recent) }) {
                            nav.push(Screen.Player(pid, it.streamId, ChannelFilter.Recent))
                        }
                    }
                }
            }
            // Favourite series, then movies.
            favouriteVod.forEach { (type, cards) ->
                titledRow(favouriteRowTitle(type), cards.value, {
                    it.id
                }, move = MovableRow(vm.mover, type), stopAtEnds = true) { card ->
                    MovableTile(vm.mover, type, card.id, MoveLayout.ROW) {
                        PosterCard(card, onLongClick = { options = HomeTile.Vod(type, card) }) { nav.push(vodDetails(pid, type, card.id)) }
                    }
                }
            }
        }
    }
    options?.let { tile ->
        TileOptions(tile, vm, pid) { removed ->
            options = null
            if (removed) {
                val index = (tile as? HomeTile.CarryOn)?.let { t ->
                    carryOn.indexOfFirst { it.sameCard(t.p) }
                }
                scope.launch {
                    snapshotFlow { shown(tile) }.first { !it }
                    val left = carryOnRead.orEmpty().size
                    refocus = Refocus(if (index != null && left > 0) minOf(index, left - 1) else null)
                }
            }
        }
    }
}

/**
 * Back from playing a Continue watching card: if the card played goes from the row soon after (the player's last save,
 * which it starts as it closes, takes it off: an episode or a film watched to its end), focus goes to the first card of
 * the row (the next episode, if there is one). A card still there (playback stopped part way) keeps focus, as any card
 * Home opened does (see ReturnFocus). Not once the remote is used, nor while [busy]. The owner, 2026-11-14.
 */
@Composable
private fun PlayedCardEffect(vm: HomeViewModel, rows: () -> List<WatchProgressEntity>?, top: TopFocus, busy: () -> Boolean) {
    LaunchedEffect(Unit) {
        val played = vm.played ?: return@LaunchedEffect
        vm.played = null
        val inputs = top.inputs
        val gone = withTimeoutOrNull(PLAYED_SAVE_MS) {
            snapshotFlow { rows() }.filterNotNull().first { list -> list.none { it.sameCard(played) } }
        }
        if (gone != null && top.inputs == inputs && !busy()) top.take()
    }
}

/** Whether this is [other]'s card on Continue watching (its progress then or now). */
private fun WatchProgressEntity.sameCard(other: WatchProgressEntity) = kind == other.kind && itemId == other.itemId

/** How long the player's last save can take to show on Home (a slow box's database included). */
private const val PLAYED_SAVE_MS = 5_000L

/**
 * Where focus goes after a card is taken off Home: the card now in its place on Continue watching ([carryOn], its
 * index), or else the first channel on now. Not a data class: each removal is a new one, so focus moves each time.
 */
private class Refocus(val carryOn: Int?)

/** Whether this card is still on its row. */
private fun HomeTile.isIn(
    recent: List<ChannelEntity>,
    favourites: List<ChannelEntity>,
    carryOn: List<WatchProgressEntity>,
    favouriteVod: (String) -> List<VodCard>
): Boolean = when (this) {
    is HomeTile.Channel -> (if (list == ChannelFilter.Recent) recent else favourites).any { it.streamId == ch.streamId }
    is HomeTile.CarryOn -> carryOn.any { it.sameCard(p) }
    is HomeTile.Vod -> favouriteVod(type).any { it.id == card.id }
}

/**
 * A Home card whose options are open: a channel (from [list]: favourites or recently watched), a title carried on, or a
 * favourite movie or series.
 */
internal sealed interface HomeTile {
    data class Channel(val ch: ChannelEntity, val list: ChannelFilter) : HomeTile

    data class CarryOn(val p: WatchProgressEntity) : HomeTile

    data class Vod(val type: String, val card: VodCard) : HomeTile
}

/**
 * Holding OK on a Home card: watch it, and favourites, catch-up and the guide source, or take it off its row. The TV's
 * home screen shows the same options for its cards (see ItemOptionsActivity), without Move ([movable]): the launcher
 * cannot show a card moving in its row.
 */
@Composable
internal fun TileOptions(tile: HomeTile, vm: HomeViewModel, pid: Long, movable: Boolean = true, onDismiss: (removed: Boolean) -> Unit) {
    val close = { onDismiss(false) }
    when (tile) {
        is HomeTile.Channel -> {
            // As in Live TV (the owner, 2026-11-15), with the row's own: Move on Favourites, Remove on Recently watched.
            val ch = tile.ch
            val nav = LocalNavigator.current
            // Not read yet (the launcher's options can open before anything else): a card on Favourites is one.
            val favourites by vm.favouriteSets.channels.collectAsState()
            val favourite = favourites?.contains(ch.streamId) ?: (tile.list == ChannelFilter.Favourites)
            val removeRecent = stringResource(R.string.home_remove_recent)
            ChannelOptionsPanel(
                ch,
                favourite = favourite,
                onDismiss = close,
                play = { nav.push(Screen.Player(ch.playlistId, ch.streamId, tile.list)) },
                setFavourite = { favourite ->
                    vm.setFavourite(ch, favourite)
                    if (!favourite && tile.list == ChannelFilter.Favourites) onDismiss(true)
                },
                // Hidden from the channel lists. Favourites and Recently watched keep it, as in Live TV: its card stays.
                hide = {
                    vm.hide(ch)
                    close()
                },
                restartFilter = { tile.list },
                beforeHide = listOfNotNull(
                    moveAction(vm.mover, CAT_LIVE, ch.streamId, close, CHANNEL_ROW_LIMIT)?.takeIf {
                        movable && tile.list == ChannelFilter.Favourites
                    }
                ),
                last = listOfNotNull(
                    ItemAction.Run(removeRecent) {
                        vm.removeRecent(ch)
                        onDismiss(true)
                    }.takeIf { tile.list == ChannelFilter.Recent }
                ),
            )
        }
        is HomeTile.CarryOn -> CarryOnOptions(tile.p, onDismiss)
        is HomeTile.Vod -> FavouriteOptions(tile, vm, pid, movable, onDismiss)
    }
}

/**
 * A Continue watching card's options (the owner, 2026-11-25): play it, take it off the row, its page (a series' All
 * episodes), then what its page's More… offers for it: a film's favourites, Download and TMDB's options; an episode's
 * own (its description, cast and crew, Download, Watched) and the show's. TMDB's come in once TMDB answers.
 */
@Composable
private fun CarryOnOptions(p: WatchProgressEntity, onDismiss: (removed: Boolean) -> Unit) {
    val close = { onDismiss(false) }
    val series = p.seriesId
    // An episode watched, or the next one up after it.
    val next = p.finished || series != null && !p.started
    val c = LocalContext.current.container
    val tmdb = rememberTmdb(c, p.playlistId, if (series == null) CAT_MOVIE else CAT_SERIES, series ?: p.itemId)
    var panel by remember { mutableStateOf<TitlePanel?>(null) }
    val open: (TitlePanel) -> Unit = { panel = it }
    val card = listOf(
        ItemAction.Open(
            stringResource(if (next) R.string.home_play_next_episode else R.string.home_resume),
            Screen.VodPlayer(p.playlistId, p.itemId, series, continueSeries = true)
        ),
        ItemAction.Run(
            stringResource(R.string.home_remove_carry_on),
            stringResource(if (series == null) R.string.home_forget_movie else R.string.home_forget_series)
        ) {
            c.appScope.launch { c.vod.forgetProgress(p) }
            onDismiss(true)
        },
        if (series == null) {
            ItemAction.Open(stringResource(R.string.common_about_movie), Screen.MovieDetails(p.playlistId, p.itemId))
        } else {
            ItemAction.Open(stringResource(R.string.common_all_episodes), Screen.SeriesDetails(p.playlistId, series, p.season, p.episode))
        }
    )
    val more = if (series == null) {
        filmMore(p, tmdb, open)
    } else {
        episodeMore(p, series, tmdb, open, close)
    }
    // One of TMDB's panels in place of the options; Back goes back to them, on the option that opened it.
    val used = remember { mutableStateOf<OptionPlace?>(null) }
    if (panel == null) ItemActionsPanel(p.title, card + more, close, used = used)
    TitlePanels(panel, p.playlistId, p.title, tmdb, film = series == null) { panel = null }
}

/** What the film page's More… offers for film [p]: favourites, Download, then TMDB's options ([open] opens their panels). */
@Composable
private fun filmMore(p: WatchProgressEntity, tmdb: TmdbTitle?, open: (TitlePanel) -> Unit): List<ItemAction> {
    val c = LocalContext.current.container
    val favourite by remember(p.playlistId, p.itemId) { c.vod.observeFavourite(p.playlistId, CAT_MOVIE, p.itemId) }
        .collectAsState(initial = null)
    val own = listOfNotNull(
        // The card's own playlist's.
        favourite?.let { f ->
            favouriteAction(f) { add -> c.appScope.launch { c.vod.setFavourite(p.playlistId, CAT_MOVIE, p.itemId, add) } }
        },
        // With the provider's details, as the film page has them, for TMDB's look-up if the panel's has not answered yet.
        downloadAction(p.playlistId) {
            val m = vod.movie(p.playlistId, p.itemId) ?: return@downloadAction null
            val details = playlists.get(p.playlistId)?.let { pl -> runCatching { vod.movieDetails(pl, p.itemId) }.getOrNull() }
            downloadMovie(p.playlistId, m, tmdb, details)
        }
    )
    return own + titleExtraActions(p.playlistId, tmdb, film = true, p.title, described = null, open)
}

/**
 * What the series page's More… offers for episode [p] of [series]: the episode's own options, then the show's ([open]
 * opens their panels). Marking it watched or not closes the panel ([done]).
 */
@Composable
private fun episodeMore(
    p: WatchProgressEntity,
    series: Long,
    tmdb: TmdbTitle?,
    open: (TitlePanel) -> Unit,
    done: () -> Unit
): List<ItemAction> {
    val context = LocalContext.current
    val c = context.container
    val tmdbEpisode = rememberTmdbEpisode(c, tmdb, p.season, p.episode)
    val credits = rememberEpisodeCredits(c, tmdb, p.season, p.episode)
    // The provider's own details of the episode (its plot and date), as the series page has them; its progress's until
    // they come, or when the provider cannot be reached.
    val provided by produceState<EpisodeInfo?>(null, p.playlistId, series, p.itemId) {
        value = runCatching { c.episodeOf(p.playlistId, series, p.itemId)?.second }.getOrNull()
    }
    val e = provided ?: remember(p) { EpisodeInfo(p.itemId, p.season ?: 0, p.episode ?: 0, p.episodeTitle.orEmpty(), "", null, null, null) }
    val described = remember(e, tmdbEpisode) { describedEpisode(p.title, e, tmdbEpisode) }
    val own = episodeOwnActions(
        p.playlistId,
        described,
        credits,
        finished = p.finished,
        started = p.started,
        describe = { open(TitlePanel.Describe(described)) },
        showCast = { credits?.let { open(TitlePanel.EpisodeCast(episodeName(e, p.title), it)) } },
        download = { downloadEpisode(p.playlistId, series, p.itemId, tmdb) },
        // The panel closes, as the series page's does; the card changes once it is saved, else a message says so.
        setWatched = { watched ->
            done()
            c.appScope.launch {
                if (!c.setEpisodeWatched(p.playlistId, series, p.itemId, watched)) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context.applicationContext, appString(R.string.vod_episodes_failed), Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    )
    val show = titleExtraActions(p.playlistId, tmdb, film = false, p.title, described = null, open)
    return episodeAndShowActions(own, show)
}

/** A favourite film's or series' options: open it, favourites and Move, then what its page's More… offers from TMDB. */
@Composable
private fun FavouriteOptions(tile: HomeTile.Vod, vm: HomeViewModel, pid: Long, movable: Boolean, onDismiss: (removed: Boolean) -> Unit) {
    val close = { onDismiss(false) }
    val c = LocalContext.current.container
    val film = tile.type == CAT_MOVIE
    val tmdb = rememberTmdb(c, pid, tile.type, tile.card.id)
    var panel by remember { mutableStateOf<TitlePanel?>(null) }
    // A card on these rows is a favourite.
    val actions = vodActions(pid, tile.type, tile.card.id, favourite = true) { favourite ->
        vm.setVodFavourite(pid, tile.type, tile.card.id, favourite)
        if (!favourite) onDismiss(true)
    } + listOfNotNull(moveAction(vm.mover, tile.type, tile.card.id, close, VOD_ROW_LIMIT)?.takeIf { movable }) +
        titleExtraActions(pid, tmdb, film, tile.card.title, described = null) { panel = it }
    // Back from one of TMDB's panels goes back to the options, on the option that opened it.
    val used = remember { mutableStateOf<OptionPlace?>(null) }
    if (panel == null) ItemActionsPanel(tile.card.title, actions, close, used = used)
    TitlePanels(panel, pid, tile.card.title, tmdb, film) { panel = null }
}

@Composable
private fun EmptyFavourites(modifier: Modifier, onBrowse: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Muted(stringResource(R.string.home_no_favourites), maxLines = 2)
        PillButton(stringResource(R.string.home_browse_channels), onBrowse, modifier, primary = true)
    }
}

@Composable
private fun ChannelCardRow(
    channels: List<ChannelEntity>,
    loader: NowNextLoader,
    onOptions: (ChannelEntity) -> Unit,
    modifier: Modifier = Modifier,
    mover: FavouriteMover? = null,
    state: LazyListState = rememberLazyListState(),
    onPlay: (ChannelEntity) -> Unit
) {
    val now by rememberMinuteClock()
    KeepInView(state) { mover?.movingId(CAT_LIVE)?.let { p -> channels.indexOfFirst { it.streamId == p } } }
    LazyRow(
        Modifier.glowRoom().sidewaysOnly(),
        state = state,
        contentPadding = glowRoomPadding(),
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        items(channels, key = { it.streamId }) { c ->
            // Drawn over the cards beside it while it has focus, as it grows and glows (see focusGlow).
            Box(Modifier.raiseOnFocus()) {
                MovableTile(mover, CAT_LIVE, c.streamId, MoveLayout.ROW) {
                    ChannelCard(c, loader, now, { onOptions(c) }, if (c == channels.first()) modifier else Modifier) { onPlay(c) }
                }
            }
        }
    }
}

/** Movies and episodes part-watched (or the next episode up): a poster card each, with how much is left. */
@Composable
private fun CarryOnRow(
    items: List<WatchProgressEntity>,
    /** The first card's (Home opens on it). */
    first: Modifier,
    /** The card focus goes to after one is taken off, by its place, and how it is focused. */
    againAt: Int?,
    again: FocusRequester,
    state: LazyListState,
    onOptions: (WatchProgressEntity) -> Unit,
    onPlay: (WatchProgressEntity) -> Unit
) {
    LazyRow(
        Modifier.glowRoom().sidewaysOnly(),
        state = state,
        contentPadding = glowRoomPadding(),
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        itemsIndexed(items, key = { _, p -> "${p.kind}${p.itemId}" }) { i, p ->
            val focus = (if (i == 0) first else Modifier).then(if (i == againAt) Modifier.focusRequester(again) else Modifier)
            // Drawn over the cards beside it while it has focus, as it grows and glows (see focusGlow).
            Box(Modifier.raiseOnFocus()) { CarryOnCard(p, focus, { onOptions(p) }) { onPlay(p) } }
        }
    }
}

/** A movie or episode carried on: its poster with how far it got, and under it its title and what's left or up next. */
@Composable
private fun CarryOnCard(p: WatchProgressEntity, modifier: Modifier, onLongClick: () -> Unit, onClick: () -> Unit) {
    val left = carryOnLeft(p)
    PosterTile(
        onClick,
        onLongClick,
        modifier,
        listOf(p.title, left),
        ambient = AmbientSource.picture(p.imageUrl),
        poster = {
            Box {
                // (Its initials, shown until the picture loads, are not read: the card's texts are.)
                Poster(p.imageUrl, p.title, POSTER_WIDTH, Modifier.clearAndSetSemantics {})
                // (Not before it has been started: an episode up next.)
                p.carryOnProgress?.let { ProgressLine(it, Modifier.align(Alignment.BottomCenter).padding(6.dp)) }
            }
        }
    ) { focused ->
        OneLine(p.title, MaterialTheme.typography.labelLarge, focused = focused)
        Muted(left)
    }
}

/**
 * How far a Continue watching card got, for the line along its poster: none before it starts (an episode up next) or
 * once it is finished.
 */
internal val WatchProgressEntity.carryOnProgress: Float? get() = fraction.takeIf { !finished && started }

/** What is left of a Continue watching card, short: "S1E3 42m", "1h 5m", or the episode up next. */
@Composable
internal fun carryOnLeft(p: WatchProgressEntity): String = when {
    // A finished episode with another after it that has no card of its own (saved before 1.8.2, or
    // watched already): the card leads on to that one.
    p.finished -> stringResource(R.string.home_up_next_after, episodeCode(p))
    // (The next one up, its running time not known: no time.)
    p.season != null && p.episode != null ->
        if (p.durationMs > 0) "${episodeCode(p)} ${shortLeft(p.remainingMs)}" else episodeCode(p)
    p.durationMs > 0 -> shortLeft(p.remainingMs)
    else -> ""
}

/** An episode, short, as a card has room for: "S1E2". */
@Composable
private fun episodeCode(p: WatchProgressEntity) = stringResource(R.string.home_episode_code, p.season ?: 0, p.episode ?: 0)

/** Time left, short, as a card has room for: "22m", "1h", "1h 5m" (whole minutes, rounded up). */
@Composable
private fun shortLeft(ms: Long): String {
    val minutes = ((ms + MS_PER_MINUTE - 1) / MS_PER_MINUTE).toInt()
    return when {
        minutes < MINUTES_PER_HOUR -> stringResource(R.string.home_left_m, minutes)
        minutes % MINUTES_PER_HOUR == 0 -> stringResource(R.string.home_left_h, minutes / MINUTES_PER_HOUR)
        else -> stringResource(R.string.home_left_h_m, minutes / MINUTES_PER_HOUR, minutes % MINUTES_PER_HOUR)
    }
}

private const val MS_PER_MINUTE = 60_000L
private const val MINUTES_PER_HOUR = 60

/** The title of Home's row of favourite movies or series ([type]). */
@StringRes
internal fun favouriteRowTitle(type: String) = if (type == CAT_MOVIE) R.string.home_favourite_movies else R.string.home_favourite_series

/**
 * Home's first focus: the first card of its first row, with the page at the top. It takes focus once the rows are read
 * (not before: whether Continue watching, the first row, has cards). Until the remote or a touch is used, it takes it
 * again when that changes (a sync brings in Continue watching above the card that has focus). And each time the app
 * comes back to the front, Home is at its top again, on that card (the owner, 2026-11-11), unless a card is being moved
 * or its options are open. Coming back from a screen that Home opened, the card used last has focus instead (see
 * ReturnFocus).
 */
private class TopFocus(
    val list: LazyListState,
    /** The places of the rows that can be first, Continue watching's and the favourite channels'. */
    val carryOnRow: LazyListState,
    val channelRow: LazyListState,
    val requester: FocusRequester
) {
    /** Home has taken its first focus; the remote or a touch was used since: focus stays where the user put it. */
    var taken = false
    var used by mutableStateOf(false)

    /** Each press of the remote or touch, counted (see PlayedCardEffect). */
    var inputs = 0
        private set

    /** The remote or a touch: counts once Home has taken its first focus (not a key pressed while the rows load). */
    fun use() {
        inputs++
        if (taken && !used) used = true
    }

    /** The page at its top, and its first card focused (once the first row is laid out there). */
    suspend fun take() {
        list.scrollToItem(0)
        // The first row back at its start too, so that its first card is there to take focus. (Only a row on show: one
        // not laid out would wait for ever.)
        listOf(carryOnRow, channelRow).forEach { if (it.layoutInfo.totalItemsCount > 0) it.scrollToItem(0) }
        val focused = settleFor { runCatching { requester.requestFocus(FocusDirection.Enter) }.getOrDefault(false) }
        if (focused) taken = true
    }
}

/** See [TopFocus]. [rows]: null until Home's rows are read, then whether Continue watching has cards. */
@Composable
private fun rememberTopFocus(rows: () -> Boolean?, busy: () -> Boolean): TopFocus {
    val back = LocalReturnFocus.current
    // The page's and its first row's places are saved with Home: coming back, the card used last is there for focus.
    val list = rememberLazyListState()
    val carryOnRow = rememberLazyListState()
    val channelRow = rememberLazyListState()
    val top = remember { TopFocus(list, carryOnRow, channelRow, FocusRequester()) }
    val scope = rememberCoroutineScope()
    LifecycleStartEffect(top) {
        // Back to the front (not the first start: Home has not taken its first focus yet, and the rows below see to it).
        if (top.taken && !busy()) {
            top.used = false
            scope.launch { top.take() }
        }
        onStopOrDispose {}
    }
    LaunchedEffect(top) {
        // Coming back from a screen Home opened, its card has focus (if it is still there).
        // (Taken too: back to the front later, Home is at its top again.)
        if (back?.rowTakesFocus() == true) {
            top.taken = true
            top.used = true
        }
        snapshotFlow { if (top.used) null else rows() }.filterNotNull().distinctUntilChanged().collectLatest { top.take() }
    }
    return top
}
