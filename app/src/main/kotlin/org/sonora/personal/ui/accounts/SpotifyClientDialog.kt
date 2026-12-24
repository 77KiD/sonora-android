package org.sonora.personal.ui.accounts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import org.sonora.personal.R
import org.sonora.personal.data.text
import org.sonora.personal.state.accounts.ClientSave
import org.sonora.personal.state.accounts.SpotifyClientViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.components.FormField
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The Spotify developer dashboard, where the listener registers the app whose Client ID they give here. */
private const val DASHBOARD = "https://developer.spotify.com/dashboard"

/** 12sp with a quarter more room between the lines than the font takes (setLineSpacing(0, 1.25f)). */
private val NoteStyle = AppType.text(12).copy(lineHeight = 1.51.em)

/** The Spotify Client ID dialog (spotifyClient, main-3 §1.8): the id of the app the listener registered with
 *  Spotify, and what that registration has to hold. Save checks what was typed and does not close by itself;
 *  a change while an account is signed in is asked first, because it signs the account out. */
@Composable
fun SpotifyClientDialog(dismiss: () -> Unit) {
    val vm = pageViewModel { SpotifyClientViewModel(it) }
    val actions = LocalActions.current
    var typed by rememberSaveable { mutableStateOf(vm.info.id) }
    var asking by remember { mutableStateOf<String?>(null) }
    AppDialog(
        onDismiss = dismiss,
        title = stringResource(R.string.spotify_client),
        negative = DialogButton(text(R.string.cancel)),
        // The dashboard opens over the dialog, which stays.
        neutral = DialogButton(text(R.string.spotify_client_page), closes = false) { actions.openUrl(DASHBOARD) },
        positive = DialogButton(text(R.string.save), closes = false) {
            when (val next = vm.save(typed)) {
                ClientSave.Stay -> {}
                ClientSave.Close -> dismiss()
                is ClientSave.Confirm -> asking = next.id
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 22.dp, top = 6.dp, end = 22.dp),
        ) {
            FormField(
                typed,
                { typed = it },
                R.string.spotify_client_hint,
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Text, autoCorrectEnabled = false),
            )
            SelectionContainer {
                Text(
                    stringResource(R.string.spotify_client_note, vm.info.packageName, vm.info.fingerprint, vm.info.redirect),
                    Modifier.padding(start = 4.dp, top = 10.dp, end = 4.dp),
                    color = SonoraTheme.palette.muted,
                    style = NoteStyle,
                )
            }
        }
    }
    asking?.let { id ->
        ConfirmSignOut(R.string.spotify_client_change, onDismiss = { asking = null }) {
            vm.change(id)
            dismiss()
        }
    }
}
