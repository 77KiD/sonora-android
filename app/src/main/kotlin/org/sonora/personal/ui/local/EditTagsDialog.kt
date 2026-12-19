package org.sonora.personal.ui.local

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.text
import org.sonora.personal.ui.components.AppDialog
import org.sonora.personal.ui.components.DialogButton
import org.sonora.personal.ui.components.FormField

/** editTags(track), main-5 §1.10: the song's title, artist and album in a form. A song that plays or is lined up
 *  next is refused with a toast and no form. */
@Composable
internal fun EditTagsDialog(track: Track, dismiss: () -> Unit) {
    val vm = localMusicViewModel()
    // Asked once, when the editor is opened; Save asks again before the file is written.
    val refused = remember(track) { vm.holding(track) }
    if (refused) {
        LaunchedEffect(track) {
            vm.tagsRefused()
            dismiss()
        }
        return
    }
    var title by rememberSaveable { mutableStateOf(track.title) }
    var artist by rememberSaveable { mutableStateOf(track.artist) }
    var album by rememberSaveable { mutableStateOf(track.album) }
    AppDialog(
        onDismiss = dismiss,
        title = stringResource(R.string.tags_edit),
        negative = DialogButton(text(R.string.cancel)),
        positive = DialogButton(text(R.string.save)) { vm.saveTags(track, title, artist, album) },
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 22.dp, top = 8.dp, end = 22.dp)) {
            FormField(title, { title = it }, R.string.tags_title, Modifier.padding(bottom = 8.dp))
            FormField(artist, { artist = it }, R.string.tags_artist, Modifier.padding(bottom = 8.dp))
            FormField(album, { album = it }, R.string.tags_album, Modifier.padding(bottom = 8.dp))
        }
    }
}
