package org.sonora.personal.ui.downloads

import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.text
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.downloads.RadioViewModel
import org.sonora.personal.state.downloads.RemoveStationViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.components.FormField
import org.sonora.personal.ui.components.PageScaffold
import org.sonora.personal.ui.components.PageTitle
import org.sonora.personal.ui.components.Pill
import org.sonora.personal.ui.components.playingKey
import org.sonora.personal.ui.components.songTable
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The note under the fields of the "Add a station" dialog: 12sp, a fifth more room between the lines. */
private val FormNoteStyle = AppType.text(12).copy(lineHeight = 1.45.em)

/** radioPage(): the title, the "Add a station" pill, then the listener's stations followed by the Subsonic
 *  server's, or the note that there are none. A station plays as any song of a table does; its row shows the
 *  address's host. The server is asked once per opening of the page, and again on a pull. */
@Composable
fun RadioPage() {
    val vm = pageViewModel(key = "downloads:radio") { RadioViewModel(it) }
    val stations by vm.stations.collectAsStateWithLifecycle()
    val playing = playingKey()
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val onPlay = remember(actions, stations) { { index: Int -> actions.play(stations, index) } }
    val onMenu = remember(navigator, stations) {
        { track: Track -> navigator.show(Overlay.TrackMenu(track, list = stations)) }
    }
    val onRefresh: suspend () -> Unit = remember(vm) { { vm.again() } }
    var adding by rememberSaveable { mutableStateOf(false) }

    PageScaffold(onRefresh = onRefresh) {
        item(key = "radio:title") { PageTitle(stringResource(R.string.radio)) }
        item(key = "radio:add") {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp)) {
                Pill(stringResource(R.string.radio_add), primary = true, Modifier.height(38.dp)) { adding = true }
            }
        }
        if (stations.isEmpty()) {
            item(key = "radio:empty") { EmptyNote(stringResource(R.string.radio_empty)) }
        } else {
            songTable(stations, playing, keyPrefix = "radio", countLine = true, onPlay = onPlay, onMenu = onMenu)
        }
    }

    if (adding) AddStationDialog(onDismiss = { adding = false }, onSave = vm::add)
}

/** addStation(): a name and a stream address. Save hands both over as typed and the dialog closes whatever
 *  comes of it; a bad address is said in a toast. */
@Composable
private fun AddStationDialog(onDismiss: () -> Unit, onSave: (name: String, address: String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    AppDialog(
        onDismiss,
        stringResource(R.string.radio_add),
        negative = DialogButton(text(R.string.cancel)),
        positive = DialogButton(text(R.string.save)) { onSave(name, address) },
    ) {
        // A name and an address look like a sign-in to the phone's password keeper, which then offers to save
        // them. The dialog is a window of its own, so its view and everything in it is left out of autofill.
        val view = LocalView.current
        DisposableEffect(view) {
            val was = view.importantForAutofill
            view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            onDispose { view.importantForAutofill = was }
        }
        Column(Modifier.fillMaxWidth().padding(start = 22.dp, top = 8.dp, end = 22.dp)) {
            FormField(
                name,
                { name = it },
                R.string.radio_name,
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences,
                    keyboardType = KeyboardType.Text),
            )
            FormField(
                address,
                { address = it },
                R.string.radio_address,
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            Text(
                stringResource(R.string.radio_note),
                Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp, end = 4.dp),
                color = SonoraTheme.palette.muted,
                style = FormNoteStyle,
            )
        }
    }
}

/** Overlay.RemoveStation: the station goes from the listener's list, then the overlay goes; the radio page
 *  follows the stations by itself. */
@Composable
internal fun RemoveStationAction(track: Track, dismiss: () -> Unit) {
    val vm = pageViewModel(key = "downloads:remove-station") { RemoveStationViewModel(it) }
    LaunchedEffect(track) {
        vm.remove(track)
        dismiss()
    }
}
