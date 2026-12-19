package org.sonora.personal.ui.collections

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntRect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.Pin
import org.sonora.personal.data.Sources
import org.sonora.personal.data.text
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.ConfirmDialog
import org.sonora.personal.ui.components.NameDialog
import org.sonora.personal.ui.components.PopupItem
import org.sonora.personal.ui.components.PopupList

/** Which part of the pin menu shows: the list itself, the name of a playlist being renamed, the question before
 *  a playlist is deleted, or nothing any more. */
private enum class PinStep { Menu, Rename, Delete, Closed }

/** pinMenu(anchor, pin), main-4 §1.17.1: pin or unpin; for a playlist its service lets be changed, rename and
 *  delete; for a playlist on the phone, export as M3U. Renaming or deleting does not touch the stored pin. */
@Composable
fun PinMenu(pin: Pin, anchor: IntRect, dismiss: () -> Unit) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    var step by rememberSaveable { mutableStateOf(PinStep.Menu) }
    // The list calls its dismissal before the row's own action, so a row that opens a dialog moves on from
    // Closed in the same moment and the overlay stays.
    LaunchedEffect(step) { if (step == PinStep.Closed) dismiss() }
    val list = if (pin.kind == "playlist") pin.playlist else null
    when (step) {
        PinStep.Menu -> {
            val pins by container.pins.pins.collectAsStateWithLifecycle()
            val pinned = remember(pins, pin) { container.pins.pinned(pin.kind, pin.key) }
            // A playlist its service lets be changed can be renamed or deleted from here.
            val editable = remember(list) { list != null && container.playlists.editable(list.source) }
            val items = ArrayList<PopupItem>(4)
            items.add(PopupItem(text(if (pinned) R.string.unpin else R.string.pin)) { actions.togglePin(pin) })
            if (editable) {
                items.add(PopupItem(text(R.string.playlist_rename)) { step = PinStep.Rename })
                items.add(PopupItem(text(R.string.playlist_delete)) { step = PinStep.Delete })
            }
            if (list != null && list.source == Sources.LOCAL) {
                items.add(PopupItem(text(R.string.m3u_export)) { navigator.show(Overlay.ExportM3u(list)) })
            }
            PopupList(anchor, items) { step = PinStep.Closed }
        }
        PinStep.Rename -> if (list != null) {
            NameDialog(text(R.string.playlist_rename), list.title, onDismiss = { step = PinStep.Closed }) { name ->
                actions.playlistJob(R.string.playlist_renamed) { rename(list, name) }
            }
        }
        PinStep.Delete -> if (list != null) {
            ConfirmDialog(
                text(R.string.playlist_delete),
                text(R.string.playlist_delete_detail, list.title),
                text(R.string.playlist_delete),
                onDismiss = { step = PinStep.Closed },
            ) {
                actions.playlistJob(R.string.playlist_deleted) { delete(list) }
            }
        }
        PinStep.Closed -> {}
    }
}
