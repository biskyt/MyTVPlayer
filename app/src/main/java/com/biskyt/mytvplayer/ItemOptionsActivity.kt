package com.biskyt.mytvplayer

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.biskyt.mytvplayer.data.db.WatchProgressEntity
import com.biskyt.mytvplayer.ui.home.LauncherOptions
import com.biskyt.mytvplayer.ui.home.LauncherScreen
import com.biskyt.mytvplayer.ui.theme.MyTvTheme

/**
 * The options of a Continue watching card on the TV's home screen, for a launcher that asks for them (MyTVLauncher, the
 * owner, 2026-12-10): the same options as on Home, over the launcher. It is a task of its own and see-through (see the
 * manifest), so the launcher stays in view behind the panel, and closing the panel goes back to it.
 *
 * The launcher sends "<applicationId>.action.ITEM_OPTIONS" with [EXTRA_KEY], the card's key (its Watch Next row's internal provider id, see
 * LauncherSync.cardKey). A card that is gone or may not open now shows nothing: the activity closes at once, and the
 * launcher's next update takes the card away. An option that opens a screen (play it, its page) opens it in the app as
 * the card would, so Back from it goes back to the launcher.
 */
class ItemOptionsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = intent.getStringExtra(EXTRA_KEY)
        setContent { InAppLanguage { Options(key) } }
    }

    @Composable
    private fun Options(key: String?) {
        val item by produceState<WatchProgressEntity?>(null, key) {
            value = container.launcherSync.carryOn(key) ?: return@produceState finish()
        }
        val settings by container.settings.settings.collectAsState(initial = null)
        val p = item ?: return
        val s = settings ?: return
        MyTvTheme(accentArgb = s.accent, largeText = s.largeText, layout = s.layout) {
            LauncherOptions(p, s.tmdbKey) { screen ->
                if (screen != null) {
                    container.launcherScreen.value = LauncherScreen(p.playlistId, screen)
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                finish()
            }
        }
    }

    companion object {
        /** The card's key, a String. (The launcher also sends "intent_uri", the card's own link, which is not needed.) */
        const val EXTRA_KEY = "key"
    }
}
