package org.sonora.personal.ui.servers

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.plain
import org.sonora.personal.data.text
import org.sonora.personal.state.servers.PlexLoginState
import org.sonora.personal.state.servers.PlexLoginViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.ChoiceDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** plexLogin(): Plex signs in at plex.tv in the browser, as Tidal does on its own site; the account's servers are
 *  then found. "Open Plex" is off until the code is known and then opens its page without closing the dialog.
 *  Putting the dialog away stops the wait. An account with several servers gets the list to pick one from. */
@Composable
fun PlexLoginDialog(onDismiss: () -> Unit) {
    val model = pageViewModel { PlexLoginViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    when (val now = state) {
        PlexLoginState.Done -> LaunchedEffect(Unit) { onDismiss() }
        is PlexLoginState.Pick -> {
            val names = remember(now.servers) { now.servers.map { plain(it.name) } }
            ChoiceDialog(text(R.string.plex_pick), names, onDismiss) { model.use(now.servers[it]) }
        }
        is PlexLoginState.Waiting -> PlexWaiting(now.link, onDismiss)
    }
}

@Composable
private fun PlexWaiting(link: String?, onDismiss: () -> Unit) {
    val actions = LocalActions.current
    val palette = SonoraTheme.palette
    AppDialog(
        onDismiss,
        stringResource(R.string.plex),
        negative = DialogButton(text(R.string.cancel)),
        positive = DialogButton(text(R.string.plex_open), enabled = link != null, closes = false) {
            if (link != null) actions.openUrl(link)
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 22.dp, top = 10.dp, end = 22.dp)) {
            Text(
                stringResource(if (link == null) R.string.plex_wait else R.string.plex_ready),
                Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, end = 4.dp, bottom = 8.dp),
                color = palette.muted,
                style = AppType.text(14),
            )
            Text(
                stringResource(R.string.plex_note),
                Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, end = 4.dp),
                color = palette.muted,
                style = NoteStyle,
            )
        }
    }
}
