package org.sonora.personal.ui.servers

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.text
import org.sonora.personal.state.servers.TidalLoginViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The code once Tidal gave it: large, semibold and spaced out so that it reads easily on another screen. */
private val CodeStyle = AppType.text(30, semibold = true).copy(letterSpacing = 0.12.em)

/** tidalLogin(): Tidal signs in with a short code approved on its own site, as the desktop does; no password is
 *  typed here. "Open Tidal" is off until the code is known and then opens its page without closing the dialog.
 *  Putting the dialog away stops the wait. */
@Composable
fun TidalLoginDialog(onDismiss: () -> Unit) {
    val model = pageViewModel { TidalLoginViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    if (state.done) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val actions = LocalActions.current
    val palette = SonoraTheme.palette
    val link = state.link
    val code = state.code
    AppDialog(
        onDismiss,
        stringResource(R.string.tidal),
        negative = DialogButton(text(R.string.cancel)),
        positive = DialogButton(text(R.string.tidal_open), enabled = link != null, closes = false) {
            if (link != null) actions.openUrl(link)
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 22.dp, top = 10.dp, end = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                code ?: stringResource(R.string.tidal_code_wait),
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                color = if (code == null) palette.muted else palette.text,
                style = if (code == null) AppType.text(15) else CodeStyle,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(R.string.tidal_note),
                Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, end = 4.dp),
                color = palette.muted,
                style = NoteStyle,
            )
        }
    }
}
