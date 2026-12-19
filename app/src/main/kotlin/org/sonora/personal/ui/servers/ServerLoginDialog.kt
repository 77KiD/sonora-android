package org.sonora.personal.ui.servers

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.text
import org.sonora.personal.state.servers.ServerFormViewModel
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.components.FormField
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** A dialog's note: 12sp with a fifth more room between the lines. */
internal val NoteStyle = AppType.text(12).copy(lineHeight = 1.45.em)

/** An address: the keyboard for addresses. */
private val AddressKeyboard = KeyboardOptions(keyboardType = KeyboardType.Uri)

/** A user name: plain text without suggestions. */
private val UserKeyboard = KeyboardOptions(keyboardType = KeyboardType.Text, autoCorrectEnabled = false)

/** serverLogin(kind): the server's address and the account on it. The password goes to the server once, for its
 *  token, and is not kept. Connect does not close the form; while the server is asked the key is off and reads
 *  "Connecting…", and the form goes away once the server took the account. For Plex, "Plex account" opens the
 *  sign-in at plex.tv in the form's place ([onPlexAccount]). */
@Composable
fun ServerLoginDialog(kind: String, onDismiss: () -> Unit, onPlexAccount: () -> Unit) {
    val model = pageViewModel { ServerFormViewModel(it, kind) }
    val state by model.state.collectAsStateWithLifecycle()
    if (state.done) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    var address by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    // The password is not put in the saved state: it is held only while the form is on screen.
    var password by remember { mutableStateOf("") }
    val plex = model.plex
    AppDialog(
        onDismiss,
        stringResource(model.title),
        negative = DialogButton(text(R.string.cancel)),
        // Plex can also be signed in to on its own site, which finds the account's servers without an address.
        neutral = if (plex) DialogButton(text(R.string.plex_account), closes = false, onClick = onPlexAccount) else null,
        positive = DialogButton(
            text(if (state.busy) R.string.server_connecting else R.string.server_connect),
            enabled = !state.busy,
            closes = false,
        ) { model.connect(address, user, password) },
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 22.dp, top = 6.dp, end = 22.dp)) {
            FormField(address, { address = it }, R.string.server_address_hint, keyboard = AddressKeyboard)
            FormField(
                user,
                { user = it },
                if (plex) R.string.server_plex_user else R.string.server_user,
                keyboard = UserKeyboard,
            )
            FormField(
                password,
                { password = it },
                if (plex) R.string.server_plex_password else R.string.server_password,
                password = true,
            )
            Text(
                stringResource(if (plex) R.string.server_plex_note else R.string.server_note),
                Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp, end = 4.dp),
                color = SonoraTheme.palette.muted,
                style = NoteStyle,
            )
        }
    }
}
