package org.sonora.personal.ui.local

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.UiText
import org.sonora.personal.data.text
import org.sonora.personal.state.local.LocalDialog
import org.sonora.personal.state.local.LocalMusicViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.appViewModel
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.ChoiceDialog
import org.sonora.personal.ui.components.ConfirmDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.components.DialogMessage

/** The one ViewModel of the package, kept by the activity so that its work outlives the dialog that started it. */
@Composable
internal fun localMusicViewModel(): LocalMusicViewModel = appViewModel { LocalMusicViewModel(it) }

/** What the "Local music" chooser offers, in its order; the last three only with songs of the phone's own. */
private enum class LocalAction(val label: Int) {
    Scan(R.string.scan_music),
    ImportFiles(R.string.import_music),
    ImportFolder(R.string.import_folder),
    ImportM3u(R.string.m3u_import),
    Duplicates(R.string.duplicates_find),
    RemoveAll(R.string.local_remove_all),
}

/** Where a dialog of two steps stands. */
private enum class Step { First, Second, Closed }

/** localActions(), main-3 §1.12: the chooser titled "Local music"; "Clear the local music list" asks first. */
@Composable
internal fun LocalActionsDialog(dismiss: () -> Unit) {
    val vm = localMusicViewModel()
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    // The chooser waits for the library's answer, which is kept in memory and comes at once.
    val hasSongs by produceState<Boolean?>(null) { value = vm.hasLocalSongs() }
    val withSongs = hasSongs ?: return
    val offered = remember(withSongs) {
        if (withSongs) LocalAction.entries.toList() else listOf(LocalAction.Scan, LocalAction.ImportFiles, LocalAction.ImportFolder)
    }
    val labels: List<UiText> = remember(offered) { offered.map { text(it.label) } }
    // Read while the chooser is drawn: the detail page of duplicates takes finished words.
    val localName = stringResource(R.string.local)
    val duplicatesTitle = stringResource(R.string.duplicates)
    var step by rememberSaveable { mutableStateOf(Step.First) }
    when (step) {
        Step.First -> ChoiceDialog(
            title = text(R.string.local),
            labels = labels,
            // Called before a pick: a pick that asks a second question sets the step again right after.
            onDismiss = { step = Step.Closed },
            onPick = { index ->
                when (offered[index]) {
                    LocalAction.Scan -> vm.scan(actions)
                    LocalAction.ImportFiles -> vm.importFiles(actions)
                    LocalAction.ImportFolder -> vm.importFolder(actions)
                    LocalAction.ImportM3u -> vm.importM3u(navigator)
                    LocalAction.Duplicates -> vm.duplicates(navigator, localName, duplicatesTitle)
                    LocalAction.RemoveAll -> step = Step.Second
                }
            },
        )
        Step.Second -> ConfirmDialog(
            title = text(R.string.local_remove_all),
            message = text(R.string.local_remove_all_detail),
            confirm = text(R.string.local_clear),
            onDismiss = { step = Step.Closed },
            onConfirm = vm::clearLocal,
        )
        Step.Closed -> LaunchedEffect(Unit) { dismiss() }
    }
}

/** The Remove dialog of the song menu (main-2 §1.7, item 5): Cancel, "Delete file", "Remove". */
@Composable
internal fun RemoveLocalSongDialog(track: Track, dismiss: () -> Unit) {
    val vm = localMusicViewModel()
    var step by rememberSaveable { mutableStateOf(Step.First) }
    when (step) {
        Step.First -> AppDialog(
            onDismiss = { step = Step.Closed },
            title = stringResource(R.string.remove),
            negative = DialogButton(text(R.string.cancel)),
            neutral = DialogButton(text(R.string.delete_file), closes = false) {
                // Android asks before it deletes a scanned file; for a picked file the question is asked here.
                if (vm.systemAsks(track)) {
                    step = Step.Closed
                    vm.deleteFile(track)
                } else {
                    step = Step.Second
                }
            },
            positive = DialogButton(text(R.string.remove_only)) { vm.removeOnly(track) },
        ) {
            DialogMessage(stringResource(R.string.remove_detail))
        }
        Step.Second -> ConfirmDialog(
            title = text(R.string.delete_file),
            message = text(R.string.delete_file_detail, track.title),
            confirm = text(R.string.delete_file_confirm),
            onDismiss = { step = Step.Closed },
            onConfirm = { vm.deleteFile(track) },
        )
        Step.Closed -> LaunchedEffect(Unit) { dismiss() }
    }
}

/** exportM3u(list): a pure action. The chooser for the file and the writing go on after the overlay is gone. */
@Composable
internal fun ExportM3uAction(playlist: Playlist, dismiss: () -> Unit) {
    val vm = localMusicViewModel()
    LaunchedEffect(playlist) {
        vm.exportM3u(playlist)
        dismiss()
    }
}

/** The feature's background: the first-run question, and the dialogs that come after the work of a dialog
 *  that has closed (the permission refused for good, a tag write that left the file damaged). */
@Composable
internal fun LocalMusicBackground() {
    val vm = localMusicViewModel()
    LaunchedEffect(vm) { vm.askOnce() }
    val actions = LocalActions.current
    val dialogs by vm.dialogs.collectAsStateWithLifecycle()
    for (shown in dialogs) {
        key(shown.id) {
            val close = remember(shown) { { vm.close(shown) } }
            when (val dialog = shown.dialog) {
                LocalDialog.Ask -> AppDialog(
                    onDismiss = close,
                    title = stringResource(R.string.local_ask),
                    negative = DialogButton(text(R.string.local_ask_later)),
                    positive = DialogButton(text(R.string.scan_music)) { vm.scan(actions) },
                ) {
                    DialogMessage(stringResource(R.string.local_ask_detail))
                }
                LocalDialog.PermissionNeeded -> ConfirmDialog(
                    title = text(R.string.permission_needed),
                    message = text(R.string.permission_needed_detail),
                    confirm = text(R.string.permission_open_settings),
                    onDismiss = close,
                    onConfirm = vm::openAppSettings,
                )
                is LocalDialog.TagsBroken -> AppDialog(
                    onDismiss = close,
                    title = stringResource(R.string.tags_edit),
                    positive = DialogButton(text(R.string.close)),
                ) {
                    DialogMessage(stringResource(R.string.tags_broken, dialog.folder))
                }
            }
        }
    }
}
