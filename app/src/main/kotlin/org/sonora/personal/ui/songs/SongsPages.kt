package org.sonora.personal.ui.songs

import androidx.annotation.StringRes
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Pref
import org.sonora.personal.data.Prefs
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.songs.SongsList
import org.sonora.personal.state.songs.SongsViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.CollectionHeader
import org.sonora.personal.ui.components.EmptyBox
import org.sonora.personal.ui.components.PageScaffold
import org.sonora.personal.ui.components.PageTitle
import org.sonora.personal.ui.components.SortButton
import org.sonora.personal.ui.components.metaLine
import org.sonora.personal.ui.components.playingKey
import org.sonora.personal.ui.components.songTable
import org.sonora.personal.ui.pageViewModel

/** The `history` case of drawRows: the title, then the songs played, latest first, or the note that there are
 *  none. A pull reads the shown services again. */
@Composable
fun HistoryPage() {
    val vm = pageViewModel(key = "songs:history") { SongsViewModel(it, SongsList.History) }
    val state by vm.state.collectAsStateWithLifecycle()
    val tracks = state?.tracks
    val playing = playingKey()
    val onPlay = rememberPlay(tracks)
    val onMenu = rememberMenu(tracks)

    PageScaffold(sync = true) {
        item(key = "history:title") { PageTitle(stringResource(R.string.history)) }
        // Until the library was first read there is nothing to say about it.
        if (tracks == null) return@PageScaffold
        if (tracks.isEmpty()) {
            item(key = "history:empty") { EmptyBox(R.string.no_results) }
        } else {
            songTable(tracks, playing, keyPrefix = "history", countLine = true, onPlay = onPlay, onMenu = onMenu)
        }
    }
}

/** The `songs` case of drawRows: every song of the library the filter leaves, in the order of "song_sort". */
@Composable
fun SongsPage() {
    LibraryList(
        list = SongsList.Songs,
        title = R.string.songs,
        placeholder = "music",
        empty = R.string.library_empty,
        sort = Prefs.SongSort,
    )
}

/** The `favorites` case of drawRows: the hearted songs the filter leaves, in the order of "favorite_sort". A
 *  song un-hearted here leaves the list at once, because the list follows the library. */
@Composable
fun FavoritesPage() {
    LibraryList(
        list = SongsList.Favorites,
        title = R.string.favorites,
        placeholder = "heart",
        empty = R.string.favorites_empty,
        sort = Prefs.FavoriteSort,
    )
}

/** The collection header (the kind "Library", the list's name, how many songs and how long, Play, Shuffle,
 *  Download all, and the sort control while there are songs), then the song table or the page's empty note. */
@Composable
private fun LibraryList(
    list: SongsList,
    @StringRes title: Int,
    placeholder: String,
    @StringRes empty: Int,
    sort: Pref<String>,
) {
    val vm = pageViewModel(key = "songs:" + list.name) { SongsViewModel(it, list) }
    val state by vm.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    // Another order starts the page from the top once the songs stand in it, as the old choice drew the page
    // again and then scrolled. The order that stood when the page came (back) on screen does not count: a page
    // gone back to keeps its place.
    if (list.order != null) {
        LaunchedEffect(vm, listState) {
            vm.state.filterNotNull().map { it.stored }.distinctUntilChanged().drop(1).collect {
                listState.scrollToItem(0)
            }
        }
    }
    // The order already standing, picked again, changes nothing the page collects; the old choice scrolled to
    // the top all the same. The control is made once per list state, so the header is handed the same one on
    // every draw.
    val scope = rememberCoroutineScope()
    val sortKey: @Composable () -> Unit = remember(sort, listState) {
        { SortButton(sort, onSame = { scope.launch { listState.scrollToItem(0) } }) }
    }
    val tracks = state?.tracks
    val playing = playingKey()
    val onPlay = rememberPlay(tracks)
    val onMenu = rememberMenu(tracks)

    PageScaffold(sync = true, listState = listState) {
        // Until the library was first read and put in order there is nothing to draw: a moment at most.
        if (tracks == null) return@PageScaffold
        item(key = "songs:header") {
            CollectionHeader(
                kind = stringResource(R.string.library),
                title = stringResource(title),
                meta = metaLine(tracks, ""),
                cover = null,
                artwork = "",
                tracks = tracks,
                placeholder = placeholder,
                extra = if (tracks.isEmpty()) null else sortKey,
            )
        }
        if (tracks.isEmpty()) {
            item(key = "songs:empty") { EmptyBox(empty) }
        } else {
            songTable(tracks, playing, keyPrefix = "songs", countLine = true, onPlay = onPlay, onMenu = onMenu)
        }
    }
}

/** A tap on a row plays the table's songs from that one, with the checks every page's play has. */
@Composable
private fun rememberPlay(tracks: List<Track>?): (Int) -> Unit {
    val actions = LocalActions.current
    return remember(actions, tracks) { { index: Int -> if (tracks != null) actions.play(tracks, index) } }
}

/** A long press opens the song menu, which is handed the table's songs for "Play on" and "Cast to". */
@Composable
private fun rememberMenu(tracks: List<Track>?): (Track) -> Unit {
    val navigator = LocalNavigator.current
    return remember(navigator, tracks) {
        { track: Track -> navigator.show(Overlay.TrackMenu(track, list = tracks.orEmpty())) }
    }
}
