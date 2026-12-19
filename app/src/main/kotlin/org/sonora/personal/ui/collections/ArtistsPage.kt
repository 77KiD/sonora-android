package org.sonora.personal.ui.collections

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.DetailRequest
import org.sonora.personal.data.Pin
import org.sonora.personal.data.Sources
import org.sonora.personal.data.collections.ReleasesState
import org.sonora.personal.data.text
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.collections.ArtistEntry
import org.sonora.personal.state.collections.ArtistsViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.LocalWindowLayout
import org.sonora.personal.ui.components.Art
import org.sonora.personal.ui.components.CardStrip
import org.sonora.personal.ui.components.CoverCard
import org.sonora.personal.ui.components.EmptyBox
import org.sonora.personal.ui.components.PageNote
import org.sonora.personal.ui.components.PageScaffold
import org.sonora.personal.ui.components.PageTitle
import org.sonora.personal.ui.components.PopupItem
import org.sonora.personal.ui.components.PopupList
import org.sonora.personal.ui.components.SectionTitle
import org.sonora.personal.ui.components.columnsFor
import org.sonora.personal.ui.components.gridItems
import org.sonora.personal.ui.pageViewModel

/** The long press of an artist who is both followed and in the library: where, which pin, and their songs. */
@Immutable
private data class ArtistMenuAt(val anchor: IntRect, val pin: Pin, val name: String, val tracks: List<Track>)

/** artistsPage(), main-1 §1.16: round cards, three to a row upright and as many 115dp cards as fit sideways, of
 *  every artist the music shown names and every artist the YouTube Music or Deezer account follows; above them
 *  the row of new releases of the artists followed on YouTube Music. A pull also asks again whom the accounts
 *  follow. */
@Composable
fun ArtistsPage() {
    val vm = pageViewModel { ArtistsViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val pull: suspend () -> Unit = remember(vm) { { vm.reread() } }
    val columns = columnsFor(LocalWindowLayout.current, 3, 115.dp)
    var menu by remember { mutableStateOf<ArtistMenuAt?>(null) }
    val openMenu: (ArtistMenuAt) -> Unit = remember { { menu = it } }

    PageScaffold(sync = true, onRefresh = pull) {
        item(key = "title") { PageTitle(stringResource(R.string.artists)) }
        // Until the library has been read once there is nothing to say about it.
        if (!state.loaded) return@PageScaffold
        val entries = state.entries
        if (entries.isEmpty()) {
            if (state.loading) {
                item(key = "loading") { PageNote(stringResource(R.string.loading)) }
            } else {
                item(key = "empty") { EmptyBox(R.string.artists_empty) }
            }
            return@PageScaffold
        }
        state.releases?.let { row -> if (row.count > 0 || row.reading) item(key = "releases") { NewReleases(row) } }
        gridItems(entries.size, columns, key = { "artist:" + entries[it].name }) { at -> ArtistCard(entries[at], openMenu) }
    }

    menu?.let { shown -> ArtistMenu(shown) { menu = null } }
}

/** fillReleases(): the section title, then "Loading…" while the first reading runs, else a strip of at most
 *  twenty releases; a release opens as a playlist does. */
@Composable
private fun NewReleases(row: ReleasesState) {
    val actions = LocalActions.current
    Column(Modifier.fillMaxWidth()) {
        SectionTitle(stringResource(R.string.new_releases))
        if (row.count == 0) {
            PageNote(stringResource(R.string.loading))
            return@Column
        }
        CardStrip {
            items(row.releases.size) { at ->
                val release = row.releases[at]
                val sub = release.artist + if (release.day.isEmpty()) "" else " · " + release.day
                CoverCard(Art.OfUrl(release.artwork, "queue"), release.title, sub) { actions.openPlaylist(release.playlist) }
            }
        }
    }
}

@Composable
private fun ArtistCard(entry: ArtistEntry, openMenu: (ArtistMenuAt) -> Unit) {
    val navigator = LocalNavigator.current
    val name = entry.name
    val tracks = entry.tracks
    val follow = entry.follow
    val count = if (tracks == null) "" else stringResource(R.string.song_count, tracks.size)
    val followedWord = stringResource(R.string.artist_followed)
    val detail = when {
        follow == null -> count
        tracks != null -> "$count · $followedWord"
        follow.detail.isEmpty() -> followedWord
        else -> follow.detail
    }
    val art = if (follow == null) Art.OfTrack(tracks!![0]) else Art.OfUrl(follow.artwork, "artist")
    val songs: (() -> Unit)? = tracks?.let {
        { navigator.open(Destination.Detail(DetailRequest.Songs(text(R.string.artist_label), name, "", it[0], "", it))) }
    }
    val open: () -> Unit = when {
        follow == null -> songs!!
        // A followed artist opens on their own page of the service that follows them.
        follow.source == Sources.DEEZER -> {
            { navigator.open(Destination.Detail(DetailRequest.CatalogArtist(Sources.DEEZER, follow.id, follow.name))) }
        }
        else -> {
            { navigator.open(Destination.Detail(DetailRequest.YouTubeArtist(follow.id, follow.name, follow.artwork))) }
        }
    }
    // Only an artist with songs kept can be pinned, since a pin opens on those songs.
    val longPress: ((IntRect) -> Unit)? = if (tracks == null) {
        null
    } else {
        { bounds ->
            val pin = Pin.artist(name)
            if (follow != null) openMenu(ArtistMenuAt(bounds, pin, name, tracks))
            else navigator.show(Overlay.PinMenu(pin, bounds))
        }
    }
    CoverCard(art, name, detail, round = true, onLongClick = longPress, onClick = open)
}

/** artistMenu(), main-2 §1.1: for an artist who is both followed and in the library, the pin and the way to the
 *  songs kept of them, since a tap opens their own page. */
@Composable
private fun ArtistMenu(at: ArtistMenuAt, close: () -> Unit) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val navigator = LocalNavigator.current
    val pins by container.pins.pins.collectAsStateWithLifecycle()
    val pinned = remember(pins, at.pin) { container.pins.pinned(at.pin.kind, at.pin.key) }
    val items = listOf(
        PopupItem(text(if (pinned) R.string.unpin else R.string.pin)) { actions.togglePin(at.pin) },
        PopupItem(text(R.string.artist_library_songs)) {
            navigator.open(
                Destination.Detail(DetailRequest.Songs(text(R.string.artist_label), at.name, "", at.tracks[0], "", at.tracks)),
            )
        },
    )
    PopupList(at.anchor, items, close)
}
