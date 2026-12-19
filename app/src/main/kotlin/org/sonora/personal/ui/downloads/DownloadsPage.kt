package org.sonora.personal.ui.downloads

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.text
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.downloads.DownloadAllViewModel
import org.sonora.personal.state.downloads.DownloadsViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.CollectionHeader
import org.sonora.personal.ui.components.ConfirmDialog
import org.sonora.personal.ui.components.PageScaffold
import org.sonora.personal.ui.components.Pill
import org.sonora.personal.ui.components.playingKey
import org.sonora.personal.ui.components.songTable
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

/** The muted note of an empty page: 13sp, a fifth more room between the lines than the font takes. */
private val EmptyNoteStyle = AppType.text(13).copy(lineHeight = 1.45.em)

/** An empty page's note, padded 2/12/2/12dp. */
@Composable
internal fun EmptyNote(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(start = 2.dp, top = 12.dp, end = 2.dp, bottom = 12.dp),
        color = SonoraTheme.palette.muted,
        style = EmptyNoteStyle,
    )
}

/** downloadsPage(): the header of the kept songs (how many, how much room, how many wait), then the songs, last
 *  fetched first, or the note that there are none. A pull reads nothing of its own here. */
@Composable
fun DownloadsPage() {
    val vm = pageViewModel(key = "downloads:page") { DownloadsViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val kept = state.tracks
    val playing = playingKey()
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val onPlay = remember(actions, kept) { { index: Int -> actions.play(kept, index) } }
    val onMenu = remember(navigator, kept) {
        { track: Track -> navigator.show(Overlay.TrackMenu(track, list = kept)) }
    }
    // clearDownloads(): the songs the question counts, held while it is open.
    var clearing by remember { mutableStateOf<List<Track>?>(null) }
    val clearLabel = stringResource(R.string.downloads_clear)
    // The "Remove all" pill stands at the end of the header's keys while there is a song to remove.
    val clear: (@Composable () -> Unit)? = remember(vm, kept.isEmpty(), clearLabel) {
        if (kept.isEmpty()) null else {
            { Pill(clearLabel, primary = false) { clearing = vm.state.value.tracks } }
        }
    }
    val meta = buildString {
        append(stringResource(R.string.song_count, kept.size))
        append(" • ")
        append(state.size)
        if (state.waiting > 0) {
            append(" • ")
            append(stringResource(R.string.downloads_waiting, state.waiting))
        }
    }

    PageScaffold {
        item(key = "downloads:header") {
            CollectionHeader(
                kind = stringResource(R.string.library),
                title = stringResource(R.string.downloads),
                meta = meta,
                cover = null,
                artwork = "",
                tracks = kept,
                placeholder = "download",
                downloadAll = false,
                extra = clear,
            )
        }
        if (kept.isEmpty()) {
            item(key = "downloads:empty") { EmptyNote(stringResource(R.string.downloads_empty)) }
        } else {
            songTable(kept, playing, keyPrefix = "downloads", countLine = true, onPlay = onPlay, onMenu = onMenu)
        }
    }

    clearing?.let { counted ->
        ConfirmDialog(
            title = text(R.string.downloads_clear),
            message = text(R.string.downloads_clear_ask, counted.size),
            confirm = text(R.string.downloads_clear),
            onDismiss = { clearing = null },
            onConfirm = { vm.clear(counted) },
        )
    }
}

/** downloadAll(tracks): the question "Download N songs to this phone?", whose Download key fetches every song of
 *  the list that can be kept and is not yet (LocalActions.download, with its Wi-Fi rule and toasts). With nothing
 *  to ask, the toast has been given and the overlay goes at once. */
@Composable
internal fun DownloadAllDialog(tracks: List<Track>, dismiss: () -> Unit) {
    val vm = pageViewModel(key = "downloads:all") { DownloadAllViewModel(it, tracks) }
    val missing = vm.missing
    if (missing == null) {
        LaunchedEffect(vm) { dismiss() }
        return
    }
    val actions = LocalActions.current
    ConfirmDialog(
        title = text(R.string.download_all),
        message = text(R.string.download_all_ask, missing),
        confirm = text(R.string.download),
        onDismiss = dismiss,
        onConfirm = { actions.download(tracks) },
    )
}
