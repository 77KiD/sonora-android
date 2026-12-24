package org.sonora.personal.ui.collections

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.DetailRequest
import org.sonora.personal.data.Pin
import org.sonora.personal.data.firstArtist
import org.sonora.personal.data.text
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.collections.AlbumEntry
import org.sonora.personal.state.collections.AlbumsViewModel
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.LocalWindowLayout
import org.sonora.personal.ui.components.Art
import org.sonora.personal.ui.components.CoverCard
import org.sonora.personal.ui.components.EmptyBox
import org.sonora.personal.ui.components.PageScaffold
import org.sonora.personal.ui.components.PageTitle
import org.sonora.personal.ui.components.columnsFor
import org.sonora.personal.ui.components.gridItems
import org.sonora.personal.ui.pageViewModel

/** albumsPage(), main-1 §1.15: the albums of the music shown, two to a row upright and as many 150dp cards as fit
 *  sideways. A card opens the album's songs; a long press offers to pin it. */
@Composable
fun AlbumsPage() {
    val vm = pageViewModel { AlbumsViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val columns = columnsFor(LocalWindowLayout.current, 2, 150.dp)
    PageScaffold(sync = true) {
        item(key = "title") { PageTitle(stringResource(R.string.albums)) }
        // Until the library has been read once there is nothing to say about it.
        if (!state.loaded) return@PageScaffold
        val albums = state.albums
        if (albums.isEmpty()) {
            item(key = "empty") { EmptyBox(R.string.albums_empty) }
            return@PageScaffold
        }
        gridItems(albums.size, columns, key = { "album:" + albums[it].key }) { at -> AlbumCard(albums[at]) }
    }
}

@Composable
private fun AlbumCard(album: AlbumEntry) {
    val navigator = LocalNavigator.current
    val first = album.first
    val artist = firstArtist(first)
    CoverCard(
        Art.OfTrack(first),
        first.album,
        artist,
        onLongClick = { bounds -> navigator.show(Overlay.PinMenu(Pin("album", album.key, first.album), bounds)) },
    ) {
        navigator.open(
            Destination.Detail(DetailRequest.Songs(text(R.string.album_label), first.album, artist, first, "", album.tracks)),
        )
    }
}
