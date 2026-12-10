package com.biskyt.mytvplayer.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import com.biskyt.mytvplayer.AppContainer
import com.biskyt.mytvplayer.container
import com.biskyt.mytvplayer.data.ChannelFilter
import com.biskyt.mytvplayer.data.LauncherTarget
import com.biskyt.mytvplayer.data.db.CAT_MOVIE
import com.biskyt.mytvplayer.data.db.CAT_SERIES
import com.biskyt.mytvplayer.data.db.VOD_EPISODE
import com.biskyt.mytvplayer.data.db.VOD_MOVIE
import com.biskyt.mytvplayer.ui.LocalNavigator
import com.biskyt.mytvplayer.ui.Navigator
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.appViewModel
import com.biskyt.mytvplayer.ui.settings.TmdbKeyPanel
import kotlinx.coroutines.flow.first

/** A screen that the launcher's options of a card chose, for the app to open as the card's own (see AppRoot). */
data class LauncherScreen(val playlistId: Long, val screen: Screen)

/**
 * The card on the TV's home screen of launcher target [t] ([ItemOptionsActivity]'s): a Continue watching item, or a
 * favourite channel, film or series. Null if it is gone, or for another kind of card.
 */
internal suspend fun AppContainer.launcherTile(t: LauncherTarget): HomeTile? = when (t.kind) {
    VOD_MOVIE, VOD_EPISODE -> vod.progress(t.playlistId, t.kind, t.itemId)?.let { HomeTile.CarryOn(it) }
    LauncherTarget.CHANNEL -> channels.getOpen(t.playlistId, t.itemId)?.let { HomeTile.Channel(it, ChannelFilter.Favourites) }
    LauncherTarget.MOVIE_PAGE -> vod.favouriteCard(t.playlistId, CAT_MOVIE, t.itemId)?.let { HomeTile.Vod(CAT_MOVIE, it) }
    LauncherTarget.SERIES_PAGE -> vod.favouriteCard(t.playlistId, CAT_SERIES, t.itemId)?.let { HomeTile.Vod(CAT_SERIES, it) }
    // Other kinds of card have no options.
    else -> null
}

/**
 * The options of [tile] in playlist [pid], for its card on the TV's home screen (the owner, 2026-12-10): the same
 * options as its card on Home, without Move. An option that opens a screen (play it, its page, a person) gives that
 * screen to [onClose], for the app to open; closing the options gives null. [tmdbKey]: the saved one, for the TMDB key
 * panel.
 */
@Composable
internal fun LauncherOptions(tile: HomeTile, pid: Long, tmdbKey: String, onClose: (Screen?) -> Unit) {
    val c = LocalContext.current.container
    val vm = appViewModel { HomeViewModel(it) }
    // Not shown: it only takes the screen that an option opens.
    val nav = remember { Navigator(Screen.Home) }
    var closed by remember { mutableStateOf(false) }
    val askTmdbKey by c.askTmdbKey.collectAsState()
    CompositionLocalProvider(LocalNavigator provides nav) {
        if (!closed) TileOptions(tile, vm, pid, movable = false) { closed = true }
        // An option that needs TMDB, chosen without a key: as over the app's screens (see AppRoot).
        if (askTmdbKey) TmdbKeyPanel(tmdbKey, needed = true) { c.askTmdbKey.value = false }
    }
    // Closed in any way (Home pressed, too): no key panel is left to open over the app later, and nothing is kept.
    DisposableEffect(nav) {
        onDispose {
            c.askTmdbKey.value = false
            nav.clear()
        }
    }
    LaunchedEffect(nav) {
        // An option that opens a screen closes the options first: both are seen together.
        snapshotFlow { nav.current.screen != Screen.Home || closed && !askTmdbKey }.first { it }
        onClose(nav.current.screen.takeIf { it != Screen.Home })
    }
}
