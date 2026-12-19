package org.sonora.personal.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.FeedSection
import org.sonora.personal.data.Sources
import org.sonora.personal.state.Destination
import org.sonora.personal.state.home.DeckViewModel
import org.sonora.personal.state.home.HomeState
import org.sonora.personal.state.home.HomeViewModel
import org.sonora.personal.state.home.MIXED
import org.sonora.personal.state.home.mixable
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.appViewModel
import org.sonora.personal.ui.components.Art
import org.sonora.personal.ui.components.CardStrip
import org.sonora.personal.ui.components.CoverCard
import org.sonora.personal.ui.components.EmptyBox
import org.sonora.personal.ui.components.FeedShelf
import org.sonora.personal.ui.components.PageScaffold
import org.sonora.personal.ui.components.PageTitle
import org.sonora.personal.ui.components.PlaylistCard
import org.sonora.personal.ui.components.SectionTitle
import org.sonora.personal.ui.pageViewModel

/** A shelf of the page of every service, with the service it comes from. */
@Immutable
private data class MixedShelf(val section: FeedSection, val provider: String)

/** homePage(), main-1 §1.12: a service chosen by itself shows that service's own home page; otherwise the
 *  library's: Quick picks, the user's playlists, the history, the services' shelves when every service is shown,
 *  and the Songs deck. A pull reads every service's home page again; it does not sync. */
@Composable
fun HomePage() {
    val vm = pageViewModel { HomeViewModel(it) }
    val decks = appViewModel { DeckViewModel() }
    val state by vm.state.collectAsStateWithLifecycle()
    val pull: suspend () -> Unit = remember(vm) { { vm.reread() } }

    val yourPlaylists = stringResource(R.string.your_playlists)
    val recentlyPlayed = stringResource(R.string.spotify_home_recent)
    val library = state as? HomeState.LibraryPage
    // The shelves of YouTube Music and Spotify in turn, each where it exists.
    val mixed = remember(library?.tube, library?.spot, yourPlaylists, recentlyPlayed) {
        val titles = setOf(yourPlaylists, recentlyPlayed)
        val first = mixable(library?.tube, titles)
        val second = mixable(library?.spot, titles)
        val out = ArrayList<MixedShelf>()
        for (at in 0 until MIXED) {
            if (at < first.size) out.add(MixedShelf(first[at], Sources.YOUTUBE))
            if (at < second.size) out.add(MixedShelf(second[at], Sources.SPOTIFY))
        }
        out
    }

    PageScaffold(onRefresh = pull) {
        when (val shown = state) {
            HomeState.Waiting -> {}
            is HomeState.Service -> providerHome(shown, decks)
            is HomeState.LibraryPage -> libraryHome(shown, mixed, decks)
        }
    }
}

/** The library's own home page. */
private fun LazyListScope.libraryHome(state: HomeState.LibraryPage, mixed: List<MixedShelf>, decks: DeckViewModel) {
    if (state.empty) {
        // The only case in which the home page has a page title.
        item(key = "title") { PageTitle(stringResource(R.string.home)) }
        item(key = "empty") { EmptyBox(R.string.library_empty_detail) }
        return
    }
    if (state.picks.isNotEmpty()) {
        item(key = "quick") { QuickPicks(state.picks, state.pickFrom, decks, menuList = state.sorted) }
    }
    if (state.playlists.isNotEmpty()) {
        item(key = "playlists") {
            val navigator = LocalNavigator.current
            Column(Modifier.fillMaxWidth()) {
                SectionTitle(stringResource(R.string.your_playlists)) { navigator.open(Destination.Playlists) }
                CardStrip {
                    items(state.playlists.size) { at -> PlaylistCard(state.playlists[at]) }
                }
            }
        }
    }
    if (state.recent.isNotEmpty()) {
        // A recent song plays with its station after it, so playing from here does not go round the same few songs.
        item(key = "recent") {
            val navigator = LocalNavigator.current
            val actions = LocalActions.current
            Column(Modifier.fillMaxWidth()) {
                SectionTitle(stringResource(R.string.history)) { navigator.open(Destination.History) }
                CardStrip {
                    items(state.recent.size) { at ->
                        val song = state.recent[at]
                        CoverCard(Art.OfTrack(song), song.title, song.artist) { actions.radio(song, state.songs) }
                    }
                }
            }
        }
    }
    if (state.together) {
        itemsIndexed(mixed, key = { at, shelf -> "mixed:${shelf.provider}:$at" }) { _, shelf ->
            FeedShelf(shelf.section, shelf.provider)
        }
        if (state.anyone && mixed.isEmpty() && state.feedsLoading) {
            item(key = "loading") { LoadingLine(bottom = 10.dp) }
        }
    }
    if (state.songs.isNotEmpty()) {
        // The library's songs, in the songs page's order, five to a page that a swipe turns; a pick plays on
        // through the whole library from there, with no sign-in check and no question about notifications.
        item(key = "songs") {
            val navigator = LocalNavigator.current
            val playback = LocalContainer.current.playback
            val sorted = state.sorted
            Deck(
                heading = stringResource(R.string.songs),
                picks = sorted,
                at = decks.songs,
                onMove = decks::setSongs,
                menuList = sorted,
                onMore = { navigator.open(Destination.Songs) },
            ) { track -> playback.play(sorted, sorted.indexOf(track)) }
        }
    }
}
