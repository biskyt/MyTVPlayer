package com.biskyt.mytvplayer.ui

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.biskyt.mytvplayer.AppContainer
import com.biskyt.mytvplayer.MainActivity
import com.biskyt.mytvplayer.container
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.data.LauncherTarget
import com.biskyt.mytvplayer.data.Settings
import com.biskyt.mytvplayer.data.VodFilter
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import com.biskyt.mytvplayer.data.db.VOD_EPISODE
import com.biskyt.mytvplayer.data.db.VOD_MOVIE
import com.biskyt.mytvplayer.ui.common.Ambience
import com.biskyt.mytvplayer.ui.common.AmbientBackground
import com.biskyt.mytvplayer.ui.common.BarsAndCutout
import com.biskyt.mytvplayer.ui.common.LocalAmbience
import com.biskyt.mytvplayer.ui.common.LocalBarsHidden
import com.biskyt.mytvplayer.ui.common.LocalTopBarInset
import com.biskyt.mytvplayer.ui.common.LocalTouch
import com.biskyt.mytvplayer.ui.common.LocalUpdateStatus
import com.biskyt.mytvplayer.ui.common.Tab
import com.biskyt.mytvplayer.ui.common.TabScaffoldGap
import com.biskyt.mytvplayer.ui.common.TopBar
import com.biskyt.mytvplayer.ui.common.UpdateOverlay
import com.biskyt.mytvplayer.ui.common.barsHiddenOn
import com.biskyt.mytvplayer.ui.common.onGuideKey
import com.biskyt.mytvplayer.ui.guide.GuideMatchingScreen
import com.biskyt.mytvplayer.ui.guide.GuideSourcesScreen
import com.biskyt.mytvplayer.ui.home.HomeScreen
import com.biskyt.mytvplayer.ui.live.CatchupScreen
import com.biskyt.mytvplayer.ui.live.LiveScreen
import com.biskyt.mytvplayer.ui.phone.PhoneRailWidth
import com.biskyt.mytvplayer.ui.phone.PhoneTabBarHeight
import com.biskyt.mytvplayer.ui.player.CatchupPlayerScreen
import com.biskyt.mytvplayer.ui.player.PlayerScreen
import com.biskyt.mytvplayer.ui.player.VodPlayerScreen
import com.biskyt.mytvplayer.ui.search.SearchScreen
import com.biskyt.mytvplayer.ui.settings.AboutScreen
import com.biskyt.mytvplayer.ui.settings.AppearanceScreen
import com.biskyt.mytvplayer.ui.settings.BackupScreen
import com.biskyt.mytvplayer.ui.settings.CategoriesScreen
import com.biskyt.mytvplayer.ui.settings.LastUpdateScreen
import com.biskyt.mytvplayer.ui.settings.LicencesScreen
import com.biskyt.mytvplayer.ui.settings.MiscSettingsScreen
import com.biskyt.mytvplayer.ui.settings.ParentalScreen
import com.biskyt.mytvplayer.ui.settings.PlaybackSettingsScreen
import com.biskyt.mytvplayer.ui.settings.PlaylistEditScreen
import com.biskyt.mytvplayer.ui.settings.PlaylistsScreen
import com.biskyt.mytvplayer.ui.settings.SettingsScreen
import com.biskyt.mytvplayer.ui.settings.SyncScreen
import com.biskyt.mytvplayer.ui.settings.TmdbKeyPanel
import com.biskyt.mytvplayer.ui.settings.WelcomeScreen
import com.biskyt.mytvplayer.ui.theme.FormFactor
import com.biskyt.mytvplayer.ui.theme.LocalFormFactor
import com.biskyt.mytvplayer.ui.theme.MyTvTheme
import com.biskyt.mytvplayer.ui.theme.Palette
import com.biskyt.mytvplayer.ui.theme.TvCanvas
import com.biskyt.mytvplayer.ui.theme.bd
import com.biskyt.mytvplayer.ui.theme.looksLikeTv
import com.biskyt.mytvplayer.ui.vod.MoreLikeScreen
import com.biskyt.mytvplayer.ui.vod.MovieDetailsScreen
import com.biskyt.mytvplayer.ui.vod.PersonScreen
import com.biskyt.mytvplayer.ui.vod.SeriesDetailsScreen
import com.biskyt.mytvplayer.ui.vod.TmdbTitleScreen
import com.biskyt.mytvplayer.ui.vod.VodBrowseScreen
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

@Composable
fun AppRoot() {
    val container = LocalContext.current.container
    // A crash last time: shown first, before anything that might crash again runs (see CrashLog).
    val crash = remember { container.crashLog.read() }
    val root = viewModel<RootViewModel>()
    if (crash != null && !root.crashSeen) {
        MyTvTheme {
            CrashScreen(crash) { updating ->
                container.crashLog.clear()
                root.safeStart = !updating
                root.crashSeen = true
            }
        }
        return
    }
    val settings by container.settings.settings.collectAsState(initial = null)
    val s = settings
    if (s == null) {
        Box(Modifier.fillMaxSize().background(Palette.background))
        return
    }
    // Only the first settings value decides the start screen; later changes (e.g. last channel) mustn't recompose the app.
    val initial = remember { s }
    MyTvTheme(accentArgb = s.accent, largeText = s.largeText, layout = s.layout) {
        LaunchedEffect(Unit) {
            if (root.navigator == null) root.navigator = firstScreen(container, initial, root.safeStart)
        }
        val nav = root.navigator ?: run {
            Box(Modifier.fillMaxSize().background(Palette.background))
            return@MyTvTheme
        }
        // A backup file opened with MyTVPlayer from another app: Backup & restore offers to restore it.
        LaunchedEffect(nav) {
            container.openedFile.filterNotNull().collect { if (nav.current.screen != Screen.Backup) nav.push(Screen.Backup) }
        }
        // A card on the TV's home screen: its film, episode or channel plays over Home, or its page or list opens, if it
        // still may (see LauncherSync).
        LaunchedEffect(nav) {
            launch { container.launcherTarget.filterNotNull().collect { openFromLauncher(container, nav, it) } }
            // A screen that the launcher's options of a card chose (see ItemOptionsActivity): as the card's own.
            container.launcherScreen.filterNotNull().collect {
                container.launcherScreen.value = null
                showPlaylist(container, it.playlistId)
                nav.openCard(it.screen)
            }
        }
        // The TV guide or Search, asked for by another app (see MainActivity): over Home, as the remote's Guide button or
        // the bar's search button there.
        LaunchedEffect(nav) {
            container.openEntry.filterNotNull().collect {
                container.openEntry.value = null
                // As a card on the TV's home screen: Back goes back to the launcher.
                if (container.playlists.get(container.settings.current().activePlaylistId) != null) nav.openCard(it)
            }
        }
        // Restricted content hidden again (the app was left): a player or details page that may show it closes, back to
        // Home. Lists hide it by themselves; other screens (a backup's file picker, say) stay.
        LaunchedEffect(nav) {
            container.parental.relocked.collect { if (nav.current.screen.showsTitle) nav.reset(Screen.Home) }
        }
        val activity = LocalActivity.current
        // Closing what a card on the TV's home screen opened goes back there (see openFromLauncher). The app stays in
        // memory, as when the TV's Home button is pressed.
        DisposableEffect(nav, activity) {
            nav.onLeave = { activity?.moveTaskToBack(true) }
            onDispose { nav.onLeave = null }
        }
        BackHandler {
            // Closes the app, and takes it off the recent apps too: Back from Home means "close".
            if (!nav.back()) activity?.finishAndRemoveTask()
        }
        val hasPlaylist = s.activePlaylistId != 0L
        // The browsing screens' background follows the card with focus (see AmbientBackground).
        val ambience = remember { Ambience() }
        // A real TV, whatever layout is chosen (one look: it asks the system).
        val realTv = remember(activity) { activity?.looksLikeTv() == true }
        val barsHidden = systemBarsHidden(nav.current.screen, s.fullScreen, realTv)
        // The background fills the screen, also behind the system bars where they show.
        Box(Modifier.fillMaxSize().background(Palette.background)) {
            AmbientBackground(ambience, s.backdropLevel, shown = nav.current.screen.hasAmbience)
            Box(
                Modifier.fillMaxSize()
                    // Clear of a phone's camera cutout (TVs have none), and of its system bars where they show: by the
                    // app's own choice, not as they come and go, so that the player is not drawn inset as they hide.
                    .windowInsetsPadding(if (barsHidden) WindowInsets.displayCutout else BarsAndCutout)
                    .guideButton(nav, hasPlaylist)
            ) {
                PhoneOrientation(nav.current.screen, realTv)
                // The background updates: an outline in the top bar, or a line at the bottom on a phone (see UpdateStatus).
                val updates = container.updateStatus
                LaunchedEffect(updates) { updates.follow(container.sync.state) }
                CompositionLocalProvider(
                    LocalAmbience provides ambience,
                    LocalBarsHidden provides barsHidden,
                    LocalUpdateStatus provides updates
                ) {
                    NavHost(nav) { screen -> ScreenContent(screen, hasPlaylist) }
                    // Over any screen, the player too: an option that needs TMDB, chosen without a key (see tmdbOption).
                    val askTmdbKey by container.askTmdbKey.collectAsState()
                    if (askTmdbKey) TmdbKeyPanel(s.tmdbKey, needed = true) { container.askTmdbKey.value = false }
                }
                UpdateOverlay(
                    updates,
                    nav,
                    cardPadding = PaddingValues(top = UPDATE_CARD_TOP, end = UPDATE_CARD_END),
                    linePadding = updateLinePadding(LocalFormFactor.current, nav.current.screen)
                )
            }
        }
    }
}

/**
 * The first screen, decided once: set-up if there is no playlist yet, else Home (or the last channel), updating the
 * playlist if it's due. [safeStart] (after a crash): neither the update nor the last channel, in case that's what crashed.
 */
private suspend fun firstScreen(container: AppContainer, s: Settings, safeStart: Boolean): Navigator {
    val playlist = container.playlists.get(s.activePlaylistId)
        ?: container.playlists.allIds().firstOrNull()?.let { container.playlists.get(it) }
        ?: return Navigator(Screen.Welcome)
    val nav = Navigator(Screen.Home)
    if (playlist.id != s.activePlaylistId) container.settings.update { it.copy(activePlaylistId = playlist.id) }
    if (safeStart) return nav
    when {
        // Its guides only if out of date: a large guide is read only every few days (see EpgRepository.isOutOfDate).
        playlist.isStale() -> container.sync.refreshAll()
        needsVod(container, playlist) -> container.sync.refreshVod(playlist.id)
    }
    // Not when opened with a backup file, from a card on the TV's home screen, or for the TV guide or Search: that's what
    // to show (see MainActivity).
    val opened = container.openedFile.value != null ||
        container.launcherTarget.value != null ||
        container.launcherScreen.value != null ||
        container.openEntry.value != null
    if (s.startOnLastChannel &&
        !opened &&
        s.lastChannelId != 0L &&
        // Not a restricted channel while locked (parental controls).
        container.channels.getOpen(playlist.id, s.lastChannelId) != null
    ) {
        nav.push(Screen.Player(playlist.id, s.lastChannelId, ChannelFilter.All))
    }
    return nav
}

/** Opens [t], a card on the TV's home screen, in its playlist; nothing if it may no longer open (see LauncherSync.allows). */
private suspend fun openFromLauncher(container: AppContainer, nav: Navigator, t: LauncherTarget) {
    container.launcherTarget.value = null
    if (!container.launcherSync.allows(t)) return
    showPlaylist(container, t.playlistId)
    when (t.kind) {
        // A row's list: the app's own screen, as before.
        LauncherTarget.FAVOURITES -> nav.reset(Screen.Live(ChannelFilter.Favourites))
        LauncherTarget.FAVOURITE_MOVIES -> nav.reset(Screen.Movies(VodFilter.Favourites))
        LauncherTarget.FAVOURITE_SERIES -> nav.reset(Screen.Series(VodFilter.Favourites))
        // A card: over Home, and closing it goes back to the launcher (the owner, 2026-11-15).
        LauncherTarget.CHANNEL -> nav.openCard(Screen.Player(t.playlistId, t.itemId, ChannelFilter.Favourites))
        LauncherTarget.MOVIE_PAGE -> nav.openCard(Screen.MovieDetails(t.playlistId, t.itemId))
        LauncherTarget.SERIES_PAGE -> nav.openCard(Screen.SeriesDetails(t.playlistId, t.itemId))
        VOD_MOVIE, VOD_EPISODE -> nav.openCard(Screen.VodPlayer(t.playlistId, t.itemId, t.seriesId, continueSeries = true))
    }
}

/** Playlist [pid], for a card on the TV's home screen: as the playlist screen switches (see PlaylistsViewModel.activate). */
private suspend fun showPlaylist(container: AppContainer, pid: Long) {
    // With its update, if it is due.
    if (container.settings.current().activePlaylistId != pid) {
        container.settings.update { it.copy(activePlaylistId = pid) }
        container.sync.switchTo(pid)
    }
}

/** [screen], opened by a card on the TV's home screen: over Home, and closing it goes back to the launcher. */
private fun Navigator.openCard(screen: Screen) {
    reset(Screen.Home)
    push(screen)
    launcherEntry = current.id
}

/**
 * The remote's Guide button opens the TV guide from anywhere a screen hasn't used it already (the channel player shows
 * the channel's schedule). Opened on top, so Back returns to whatever was there, unchanged.
 */
private fun Modifier.guideButton(nav: Navigator, hasPlaylist: Boolean) =
    onGuideKey({ hasPlaylist && guideButtonOpensGuide(nav.current.screen) }) { nav.push(GUIDE) }

/** The TV guide, opened on top (Back returns to what was there), also by another app (see MainActivity). */
internal val GUIDE = Screen.Live(guide = true)

/**
 * Movies and series not loaded yet (e.g. just updated from a version without them). M3U ones only if never loaded:
 * with every category unticked there are rightly none.
 */
private suspend fun needsVod(c: AppContainer, p: PlaylistEntity) = p.hasVod && (!p.isM3u || p.vodFeedHash == null) && !c.vod.hasTitles(p.id)

/**
 * Not while watching something (leaving would stop it), during set-up, or on the live screen (which switches between
 * list and guide itself, wherever focus is on it).
 */
internal fun guideButtonOpensGuide(screen: Screen) = !screen.isPlayback && !screen.isSetup && screen !is Screen.Live

/**
 * [screen], with the top bar: on every screen but playback and set-up (first launch, or anything before there is a
 * playlist, such as restoring a backup from the welcome screen).
 */
@Composable
internal fun ScreenContent(screen: Screen, hasPlaylist: Boolean = true) {
    // A phone or an unfolded foldable (the owner, 2026-11-25): a screen with a phone layout draws its own frame; any other is
    // drawn as on a TV, on the TV's canvas.
    if (!LocalFormFactor.current.isTv) {
        return if (screen.hasPhoneLayout) ScreenBody(screen) else TvCanvas { ScreenContent(screen, hasPlaylist) }
    }
    if (screen.drawsOwnTopBar) return ScreenBody(screen)
    // The screen stays in one place with or without the bar, so it keeps its state as the bar comes (a backup restored
    // during set-up adds the first playlist) or goes.
    val bar = !screen.isPlayback && !screen.isSetup && hasPlaylist
    if (bar && screen.drawsBehindTopBar) return BehindTopBar(screen.tab) { ScreenBody(screen) }
    Column(Modifier.fillMaxSize()) {
        if (bar) TopBar(screen.tab)
        Box(Modifier.weight(1f).padding(top = if (bar) TabScaffoldGap else 0.dp)) { ScreenBody(screen) }
    }
}

/**
 * The top bar over [content], which fills the screen behind it (a title's art showing through) and starts its own
 * content [LocalTopBarInset] down: the bar is measured first, for that.
 */
@Composable
private fun BehindTopBar(tab: Tab?, content: @Composable () -> Unit) = SubcomposeLayout(Modifier.fillMaxSize()) { constraints ->
    val loose = constraints.copy(minWidth = 0, minHeight = 0)
    val bar = subcompose(Slot.BAR) { TopBar(tab) }.map { it.measure(loose) }
    val inset = (bar.maxOfOrNull { it.height } ?: 0) + TabScaffoldGap.roundToPx()
    val body = subcompose(Slot.BODY) { CompositionLocalProvider(LocalTopBarInset provides inset.toDp(), content = content) }
        .map { it.measure(constraints) }
    layout(constraints.maxWidth, constraints.maxHeight) {
        body.forEach { it.place(0, 0) }
        bar.forEach { it.place(0, 0) }
    }
}

private enum class Slot { BAR, BODY }

/** A player or details page: what it shows may be restricted (parental controls). */
private val Screen.showsTitle: Boolean
    get() = this is Screen.Player ||
        this is Screen.VodPlayer ||
        this is Screen.CatchupPlayer ||
        this is Screen.Catchup ||
        this is Screen.MovieDetails ||
        this is Screen.SeriesDetails

/** The pages with a title's art behind them, which shows behind the top bar too. */
private val Screen.drawsBehindTopBar: Boolean
    get() = this is Screen.MovieDetails || this is Screen.SeriesDetails

/** The tab screens draw the top bar themselves (Live TV's number keys cover its tabs too). Every screen is listed. */
private val Screen.drawsOwnTopBar: Boolean
    get() = when (this) {
        Screen.Home, is Screen.Live, is Screen.Movies, is Screen.Series, is Screen.Search, is Screen.Catchup -> true
        Screen.Welcome, is Screen.Player, is Screen.VodPlayer, is Screen.CatchupPlayer, is Screen.MovieDetails,
        is Screen.SeriesDetails, is Screen.Person, is Screen.MoreLike, is Screen.TmdbTitle, Screen.Settings, Screen.Playlists,
        is Screen.PlaylistEdit,
        is Screen.Categories, Screen.PlaybackSettings, Screen.Appearance, Screen.MiscSettings, Screen.LastUpdate, Screen.Parental,
        Screen.Sync,
        Screen.GuideSources,
        is Screen.GuideMatching, Screen.Backup, Screen.About, Screen.Licences -> false
    }

/**
 * The screens with a phone layout: every one (the owner, 2026-11-26). [TvCanvas] stays for a screen added without one.
 * The TV guide's has no tab bar, as it is opened on top of a list.
 */
internal val Screen.hasPhoneLayout: Boolean
    get() = hasPhoneTabs || isPlayback || isSettings || this is Screen.Live

/** The screens whose phone layout has the tab bar, or the rail when unfolded (see PhoneScaffold). */
private val Screen.hasPhoneTabs: Boolean
    get() = this == Screen.Home ||
        (this is Screen.Live && !guide) ||
        this is Screen.Movies ||
        this is Screen.Series ||
        this is Screen.Search ||
        this is Screen.MovieDetails ||
        this is Screen.SeriesDetails ||
        this is Screen.Person ||
        this is Screen.MoreLike ||
        this is Screen.TmdbTitle ||
        this is Screen.Catchup

/**
 * The room around the phone's update line (see UpdateOverlay): 24 dp, and clear of a phone's tab bar at the bottom or an unfolded
 * screen's rail at the side, on the screens that have them.
 */
internal fun updateLinePadding(form: FormFactor, screen: Screen): PaddingValues {
    val bars = screen.hasPhoneTabs
    return PaddingValues(
        start = LINE_GAP + if (bars && form == FormFactor.UNFOLDED) PhoneRailWidth else 0.dp,
        end = LINE_GAP,
        top = LINE_GAP,
        bottom = LINE_GAP + if (bars && form == FormFactor.PHONE) PhoneTabBarHeight else 0.dp
    )
}

private val LINE_GAP = 24.dp

/** The update card on a TV: under the top bar, at its end, under the playlist switcher (see TopBar). */
private val UPDATE_CARD_TOP = 52.bd
private val UPDATE_CARD_END = 30.bd

/**
 * Hides a touch screen's system bars while watching, and shows them on the other screens unless the user chose full
 * screen or the TV's layout (see barsHiddenOn); returns whether they are hidden. A TV has none: true, as before.
 */
@Composable
private fun systemBarsHidden(screen: Screen, fullScreen: Boolean, tv: Boolean): Boolean {
    val activity = LocalActivity.current as? MainActivity
    // A TV box ([tv]) that says it has a touch screen keeps its bars hidden, as before.
    val hidden = !LocalTouch.current || tv || barsHiddenOn(screen.isPlayback, fullScreen, LocalFormFactor.current.isTv)
    // At once (not a frame later), as the screen changes.
    SideEffect { activity?.barsHidden = hidden }
    return hidden
}

/**
 * Which way up the screen is on a touch screen (the owner, 2026-11-25): on a phone, the phone layouts upright, and the
 * player and the screens drawn as on a TV sideways; unfolded, the phone layouts turn freely and the others stay
 * sideways; the TV's layout chosen on a touch screen sideways. A real TV is left as it is.
 */
@Composable
private fun PhoneOrientation(screen: Screen, tv: Boolean) {
    val form = LocalFormFactor.current
    val activity = LocalActivity.current ?: return
    // A real TV ([tv]) is never turned, whichever layout is chosen.
    LaunchedEffect(screen, form, tv) {
        if (tv) return@LaunchedEffect
        activity.requestedOrientation = when (form) {
            // The TV's layout chosen on a touch screen: it is drawn for a landscape screen.
            FormFactor.TV -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            // Unfolded, the phone layouts turn freely; a screen drawn as on a TV stays sideways, where it fits.
            FormFactor.UNFOLDED ->
                if (screen.hasPhoneLayout) ActivityInfo.SCREEN_ORIENTATION_FULL_USER else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            FormFactor.PHONE ->
                if (screen.hasPhoneLayout && !screen.isPlayback) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
        }
    }
}

/** The browsing screens, which have the background that follows the card with focus (see AmbientBackground). */
private val Screen.hasAmbience: Boolean
    get() = this == Screen.Home ||
        this is Screen.Live ||
        this is Screen.Movies ||
        this is Screen.Series ||
        this is Screen.Search ||
        this is Screen.Catchup

/** The tab a screen comes under in the top bar, if any. */
private val Screen.tab: Tab?
    get() = when (this) {
        is Screen.MovieDetails -> Tab.MOVIES
        is Screen.SeriesDetails -> Tab.SERIES
        is Screen.Person -> tab
        is Screen.MoreLike -> tab
        is Screen.TmdbTitle -> tab
        else -> null
    }

@Composable
private fun ScreenBody(screen: Screen) {
    when (screen) {
        Screen.Welcome -> WelcomeScreen()
        Screen.Home -> HomeScreen()
        is Screen.Live -> LiveScreen(screen.filter, screen.guide, screen.radio)
        is Screen.Movies -> VodBrowseScreen(CAT_MOVIE, screen.filter)
        is Screen.Series -> VodBrowseScreen(CAT_SERIES, screen.filter)
        is Screen.MovieDetails -> MovieDetailsScreen(screen)
        is Screen.SeriesDetails -> SeriesDetailsScreen(screen)
        is Screen.Person -> PersonScreen(screen)
        is Screen.MoreLike -> MoreLikeScreen(screen)
        is Screen.TmdbTitle -> TmdbTitleScreen(screen)
        is Screen.VodPlayer -> VodPlayerScreen(screen)
        is Screen.Search -> SearchScreen(screen.query)
        is Screen.Player -> PlayerScreen(screen)
        is Screen.Catchup -> CatchupScreen(screen)
        is Screen.CatchupPlayer -> CatchupPlayerScreen(screen)
        Screen.Settings -> SettingsScreen()
        Screen.Playlists -> PlaylistsScreen()
        is Screen.PlaylistEdit -> PlaylistEditScreen(screen.playlistId, screen.firstRun)
        is Screen.Categories -> CategoriesScreen(screen.playlistId, screen.firstRun)
        Screen.PlaybackSettings -> PlaybackSettingsScreen()
        Screen.Appearance -> AppearanceScreen()
        Screen.MiscSettings -> MiscSettingsScreen()
        Screen.LastUpdate -> LastUpdateScreen()
        Screen.Parental -> ParentalScreen()
        Screen.Sync -> SyncScreen()
        Screen.GuideSources -> GuideSourcesScreen()
        is Screen.GuideMatching -> GuideMatchingScreen(screen.playlistId, screen.streamId)
        Screen.Backup -> BackupScreen()
        Screen.About -> AboutScreen()
        Screen.Licences -> LicencesScreen()
    }
}

/** Owns the back stack for the activity's lifetime and releases every screen (and the player) with it. */
class RootViewModel : ViewModel() {
    var navigator by mutableStateOf<Navigator?>(null)

    /** The last crash's report has been seen (and dealt with) this time. */
    var crashSeen by mutableStateOf(false)

    /** Chosen after a crash: start without updating the playlist or opening the last channel, in case that crashed. */
    var safeStart = false

    override fun onCleared() {
        navigator?.clear()
    }
}
