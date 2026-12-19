package org.sonora.personal.ui.songmenu

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.text
import org.sonora.personal.state.songmenu.SongMenuViewModel
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.components.DialogMessage

/** songInfo(track), main-2 §1.16: "Loading…" until the sheet is made, then the sheet in its place. */
@Composable
internal fun SongInfoDialog(vm: SongMenuViewModel, onDismiss: () -> Unit) {
    LaunchedEffect(vm) { vm.startInfo() }
    val sheet by vm.info.collectAsStateWithLifecycle()
    AppDialog(
        onDismiss,
        title = vm.track.title,
        positive = DialogButton(text(R.string.close)),
    ) {
        DialogMessage(sheet ?: stringResource(R.string.loading))
    }
}
