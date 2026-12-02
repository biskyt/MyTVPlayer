package com.biskyt.mytvplayer.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.ui.LocalNavigator
import com.biskyt.mytvplayer.ui.Screen
import com.biskyt.mytvplayer.ui.common.Muted
import com.biskyt.mytvplayer.ui.common.PillButton
import com.biskyt.mytvplayer.ui.common.rememberFirstFocus
import com.biskyt.mytvplayer.ui.theme.Palette

/** First launch: the user adds their own playlist, or restores a backup. */
@Composable
fun WelcomeScreen() {
    val nav = LocalNavigator.current
    SettingsColumn(
        Modifier.background(Palette.background),
        spacing = 18.dp,
        tvPadding = PaddingValues(horizontal = 96.dp, vertical = 72.dp)
    ) {
        // The first screen: nothing to go back to.
        SettingsTitle(stringResource(R.string.settings_welcome_title), style = MaterialTheme.typography.displaySmall, onBack = null)
        Muted(
            stringResource(R.string.settings_welcome_intro),
            Modifier.widthIn(max = 820.dp),
            maxLines = touchLines(3, 5),
        )
        ButtonRow {
            PillButton(
                stringResource(R.string.settings_welcome_add_provider),
                { nav.replace(Screen.PlaylistEdit(null, firstRun = true)) },
                rememberFirstFocus(),
                primary = true,
            )
            // After reinstalling: everything back from a backup file.
            PillButton(stringResource(R.string.settings_welcome_restore), { nav.push(Screen.Backup) })
        }
    }
}
