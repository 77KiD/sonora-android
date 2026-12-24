package org.sonora.personal.state.collections

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.TreeMap
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.LibraryState
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.ServiceState
import org.sonora.personal.data.Sources
import org.sonora.personal.data.UiText
import org.sonora.personal.data.albumKey
import org.sonora.personal.data.collections.FollowedArtist
import org.sonora.personal.data.collections.FollowedArtistsRepository
import org.sonora.personal.data.collections.FollowedState
import org.sonora.personal.data.collections.ReleasesRepository
import org.sonora.personal.data.collections.ReleasesState
import org.sonora.personal.data.firstArtist
import org.sonora.personal.data.plain
import org.sonora.personal.data.text

/** The repositories of this package, one of each for the life of the process. */
fun Container.followedArtists(): FollowedArtistsRepository = single(FollowedArtistsRepository::class) { FollowedArtistsRepository(it) }
fun Container.releases(): ReleasesRepository = single(ReleasesRepository::class) { ReleasesRepository(it) }

/** Java's String.trim(), which the old page cut the names of the artists followed with. */
private fun String.javaTrim(): String = trim { it <= ' ' }

// ---- Albums ------------------------------------------------------------------------------------------------

/** One album of the library: the songs it groups, in the order the library has them. */
@Immutable
data class AlbumEntry(val key: String, val first: Track, val tracks: List<Track>)

/** loaded = false while the library is read for the first time: the page shows its title only. */
@Immutable
data class AlbumsState(val loaded: Boolean = false, val albums: List<AlbumEntry> = emptyList())

/** albumsPage(), main-1 §1.15: the songs shown that name an album, grouped by album and first artist, in the
 *  order the albums first appear (no sorting). */
class AlbumsViewModel(c: Container) : ViewModel() {
    val state: StateFlow<AlbumsState> = c.library.shown
        .map { library -> AlbumsState(library.loaded, albumsOf(library.songs)) }
        .flowOn(c.scopes.default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, AlbumsState())

    private fun albumsOf(songs: List<Track>): List<AlbumEntry> {
        val groups = LinkedHashMap<String, MutableList<Track>>()
        for (t in songs) {
            if (t.album.javaTrim().isEmpty()) continue
            groups.getOrPut(albumKey(t)) { ArrayList() }.add(t)
        }
        return groups.map { (key, tracks) -> AlbumEntry(key, tracks[0], tracks) }
    }
}

// ---- Artists -----------------------------------------------------------------------------------------------

/** One card of the Artists page: the songs kept of the artist (null for one only followed) and how the account
 *  that follows them describes them (null for one that is not followed). */
@Immutable
data class ArtistEntry(val name: String, val tracks: List<Track>?, val follow: FollowedArtist?)

/** artistsPage(), main-1 §1.16. [loading]: there is nothing to show yet and a follow list is still outstanding.
 *  [releases]: the row of new releases above the grid, or null when it has no place on the page. */
@Immutable
data class ArtistsState(
    val loaded: Boolean = false,
    val entries: List<ArtistEntry> = emptyList(),
    val loading: Boolean = false,
    val releases: ReleasesState? = null,
)

/** What the page is drawn from, before the row of new releases is laid over it. */
@Immutable
private data class ArtistsBase(
    val loaded: Boolean,
    val entries: List<ArtistEntry>,
    val loading: Boolean,
    /** The followed YouTube Music artists' ids when the row of new releases belongs on the page, else null. */
    val releaseIds: List<String>?,
    val follows: Boolean,
    val deezer: Boolean,
    /** FollowedState.deezerRound: it changes when the Deezer account became another profile. */
    val deezerRound: Int,
)

/** Every artist of the music shown: the ones its songs name and, where YouTube Music or Deezer is among the
 *  services shown, the ones that account follows. The follow lists are asked for once per opening of the page
 *  (this ViewModel lives as long as one opening) and again on a pull. */
class ArtistsViewModel(private val c: Container) : ViewModel() {
    private val followed = c.followedArtists()
    private val releases = c.releases()

    /** subscribedAsked and deezerFollowedAsked: asked since the page was opened or pulled down. */
    private var askedYouTube = false
    private var askedDeezer = false
    private var follows = false
    private var deezer = false
    private var deezerRound = 0
    /** The followed YouTube Music artists the row of new releases was last shown for, or null. */
    private var releaseIds: List<String>? = null

    private val base = combine(c.library.shown, c.library.filter, c.accounts.services, followed.state, ::baseOf)
        .onEach { shown ->
            follows = shown.follows
            deezer = shown.deezer
            // A profile switch dropped the list of the old profile and asked again at once (showRows).
            if (shown.deezerRound != deezerRound) {
                deezerRound = shown.deezerRound
                askedDeezer = false
            }
            // The old page asked on every draw; the flags keep it to once per opening.
            if (shown.follows && !askedYouTube) {
                askedYouTube = true
                followed.askYouTube()
            }
            if (shown.deezer && !askedDeezer) {
                askedDeezer = true
                followed.askDeezer()
            }
            releaseIds = shown.releaseIds
            shown.releaseIds?.let(releases::show)
        }

    val state: StateFlow<ArtistsState> = combine(base, releases.state) { shown, row ->
        ArtistsState(shown.loaded, shown.entries, shown.loading, if (shown.releaseIds == null) null else row)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ArtistsState())

    /** A pull: the follow lists are asked for again, "so someone followed since shows up". It returns when the
     *  YouTube Music answer is in, which is what kept the old spinner turning; the Deezer one did not. */
    suspend fun reread() {
        askedYouTube = false
        askedDeezer = false
        // The old pull drew the page again at once, and that drawing asked whether the releases kept had gone
        // stale; nothing else here changes when the page stays open past their half day.
        releaseIds?.let(releases::show)
        val youtube = if (follows) {
            askedYouTube = true
            followed.askYouTube()
        } else {
            null
        }
        if (deezer) {
            askedDeezer = true
            followed.askDeezer()
        }
        youtube?.join()
    }

    private fun baseOf(
        library: LibraryState,
        filter: String,
        services: Map<String, ServiceState>,
        lists: FollowedState,
    ): ArtistsBase {
        val groups = TreeMap<String, MutableList<Track>>(String.CASE_INSENSITIVE_ORDER)
        for (t in library.songs) {
            val a = firstArtist(t)
            if (a.isNotEmpty()) groups.getOrPut(a) { ArrayList() }.add(t)
        }
        val all = filter == Sources.ALL
        val follows = services[Sources.YOUTUBE]?.signedIn == true && (all || filter == Sources.YOUTUBE)
        // One followed artist per name, whatever its case; the first one listed is kept.
        val followed = TreeMap<String, FollowedArtist>(String.CASE_INSENSITIVE_ORDER)
        val youtube = lists.youtube
        if (follows && youtube != null) {
            for (o in youtube) {
                val name = o.name.javaTrim()
                if (name.isNotEmpty()) followed.putIfAbsent(name, o)
            }
        }
        // The artists a Deezer account follows are shown the same way, and open on their own Deezer page.
        val deezer = services[Sources.DEEZER]?.signedIn == true && (all || filter == Sources.DEEZER)
        val fromDeezer = lists.deezer
        if (deezer && fromDeezer != null) for (o in fromDeezer) followed.putIfAbsent(o.name, o)
        val entries = ArrayList<ArtistEntry>(groups.size + followed.size)
        for ((name, tracks) in groups) entries.add(ArtistEntry(name, tracks, followed.remove(name)))
        for ((name, follow) in followed) entries.add(ArtistEntry(name, null, follow))
        entries.sortWith { a, b -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name) }
        val loading = entries.isEmpty() &&
            ((follows && youtube == null && !lists.youtubeFailed) || (deezer && fromDeezer == null && !lists.deezerFailed))
        // Only channels count for the releases; with none of them followed the row has no place.
        val releaseIds = if (follows && youtube != null && entries.isNotEmpty()) {
            youtube.map { it.id }.filter { it.startsWith("UC") }.ifEmpty { null }
        } else {
            null
        }
        return ArtistsBase(library.loaded, entries, loading, releaseIds, follows, deezer, lists.deezerRound)
    }
}

// ---- Playlists ---------------------------------------------------------------------------------------------

/** playlistsPage(), main-2 §1.2. [cards]: the playlists of the source filter; with none, [emptyNote] is what
 *  the page says instead. [favorites]: how many favourites are shown, for the Favorites card. */
@Immutable
data class PlaylistsState(
    val cards: List<Playlist> = emptyList(),
    val favorites: Int = 0,
    val emptyNote: UiText = text(R.string.playlists_empty),
)

class PlaylistsViewModel(private val c: Container) : ViewModel() {
    val state: StateFlow<PlaylistsState> = combine(
        c.playlists.all,
        c.library.filter,
        c.library.shown,
        c.accounts.services,
        // The stored status of the last YouTube sync changes after each part of a sync and as it ends, so it
        // is read again then.
        combine(c.sync.busy, c.sync.statusRevision) { busy, _ -> busy },
    ) { all, filter, library, services, _ ->
        // playlistObjects(): by the filter alone, whether or not the service is signed in.
        val cards = all.filter { filter == Sources.ALL || filter == it.source }
        val note = if (services[Sources.YOUTUBE]?.signedIn == true) {
            val status = c.sync.status(Sources.YOUTUBE)
            if (status.isBlank()) text(R.string.youtube_empty_playlists) else plain(status)
        } else {
            text(R.string.playlists_empty)
        }
        PlaylistsState(cards, library.favorites.size, note)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PlaylistsState())
}
