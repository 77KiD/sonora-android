package org.sonora.personal.ui.detail

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.DetailRequest
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.Prefs
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.detail.DetailViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.Art
import org.sonora.personal.ui.components.CardStrip
import org.sonora.personal.ui.components.CollectionHeader
import org.sonora.personal.ui.components.CoverCard
import org.sonora.personal.ui.components.PageScaffold
import org.sonora.personal.ui.components.SectionTitle
import org.sonora.personal.ui.components.SortButton
import org.sonora.personal.ui.components.metaLine
import org.sonora.personal.ui.components.playingKey
import org.sonora.personal.ui.components.songTable
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.resolve
import org.sonora.personal.ui.theme.sourceLabel

/**
 * The `detail` case of drawRows: the collection header with the sort control when there are at least two songs,
 * the artist's albums in a strip, and the song table. An empty page is just its header; loading and failures
 * are said in the status line.
 */
@Composable
fun DetailPage(request: DetailRequest) {
    val vm = pageViewModel { DetailViewModel(it, request) }
    val state by vm.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val actions = LocalActions.current
    val settings = LocalContainer.current.settings
    val listState = rememberLazyListState()

    // The status line belongs to the page on screen; a page under another detail page reads on in silence.
    DisposableEffect(vm) {
        vm.shown(true)
        onDispose { vm.shown(false) }
    }
    // The playlist's service was signed out when it was to be read again.
    LaunchedEffect(vm) { vm.toAccounts.collect { navigator.open(Destination.Accounts) } }
    // Another order, or the playlist read again in place, starts the page from the top. What stood when the
    // page came (back) on screen does not count: a page gone back to keeps its place.
    LaunchedEffect(vm, listState) {
        settings.flow(Prefs.DetailSort).drop(1).collect { listState.scrollToItem(0) }
    }
    LaunchedEffect(vm, listState) {
        vm.state.map { it?.reloads }.distinctUntilChanged().drop(1).collect { listState.scrollToItem(0) }
    }
    // The order already standing, picked again, changes nothing the page collects; the old choice scrolled to
    // the top all the same. The sort control is made once per list state, so the header is handed the same one
    // on every draw.
    val scope = rememberCoroutineScope()
    val sortKey: @Composable () -> Unit = remember(listState) {
        { SortButton(Prefs.DetailSort, onSame = { scope.launch { listState.scrollToItem(0) } }) }
    }

    // Until the songs are first in the stored order there is nothing to draw: that takes a moment at most.
    val page = state ?: return
    val playing = playingKey()
    val own = page.meta?.resolve()
    val service = page.metaSource?.let { stringResource(sourceLabel(it)) }
    val prefix = listOfNotNull(own, service).joinToString(" · ")
    // Nothing loaded yet: the meta line is the prefix alone, without "0 songs".
    val meta = if (page.songs.isEmpty() && prefix.isNotEmpty()) prefix else metaLine(page.table, prefix)
    val kind = page.kind.resolve()
    val table = page.table
    val shownList = page.playlist
    val onPlay = remember(actions, table) { { index: Int -> actions.play(table, index) } }
    val onMenu = remember(navigator, table, shownList) {
        { track: Track -> navigator.show(Overlay.TrackMenu(track, shownList, table)) }
    }
    val sort: (@Composable () -> Unit)? = if (table.size < 2) null else sortKey

    PageScaffold(onRefresh = vm::pull, listState = listState) {
        item(key = "detail:header") {
            CollectionHeader(kind, page.title, meta, page.cover, page.artwork, table, extra = sort)
        }
        if (page.albums.isNotEmpty()) {
            val albums = page.albums
            item(key = "detail:albums:title") { SectionTitle(stringResource(R.string.albums)) }
            item(key = "detail:albums") { AlbumStrip(albums) }
        }
        if (table.isNotEmpty()) {
            songTable(table, playing, keyPrefix = "detail", countLine = true, onPlay = onPlay, onMenu = onMenu)
        }
    }
}

/** albumStrip(): the artist's albums, 140dp cards with the album's picture over the queue mark; a tap opens the
 *  album as a detail page of its own, and back returns to the artist. */
@Composable
private fun AlbumStrip(albums: List<Playlist>) {
    val actions = LocalActions.current
    CardStrip {
        items(albums.size, key = { at -> at.toString() + ":" + albums[at].key }) { at ->
            val album = albums[at]
            CoverCard(Art.OfUrl(album.artwork, "queue"), album.title, album.owner) { actions.openPlaylist(album) }
        }
    }
}
