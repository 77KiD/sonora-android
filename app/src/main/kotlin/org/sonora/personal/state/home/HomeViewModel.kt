package org.sonora.personal.state.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.Collections
import java.util.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.FeedSection
import org.sonora.personal.data.HomeFeed
import org.sonora.personal.data.HomeFeedState
import org.sonora.personal.data.LibraryState
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.ServiceState
import org.sonora.personal.data.Sources

/** QUICK_PICKS: how many songs Quick picks offers, five rows to a column, as on the desktop. */
const val QUICK_PICKS = 30
/** QUICK_ROWS: the rows of a deck's column. */
const val QUICK_ROWS = 5
/** MIXED: how many shelves of each service the page of every service shows. */
const val MIXED = 6
/** How many cards the "Your playlists" and History strips hold. */
const val STRIP_CARDS = 12

/** The services that send a home page of their own. A pull asks every one of them again. */
val FEED_PROVIDERS: List<String> = listOf(Sources.YOUTUBE, Sources.SPOTIFY, Sources.APPLEMUSIC, Sources.DEEZER)

/** MediaServer.KINDS: the servers and web services whose sign-in also counts as "somebody is signed in". */
private val SERVER_KINDS: List<String> =
    listOf(Sources.APPLEMUSIC, Sources.TIDAL, Sources.DEEZER, Sources.JELLYFIN, Sources.PLEX, Sources.SUBSONIC)

/** The two services whose own page is shown only while signed in (WebAccount kinds). */
private val WEB_KINDS: Set<String> = setOf(Sources.APPLEMUSIC, Sources.DEEZER)

/** What the Home page draws (homePage and providerHome, main-1 §1.11 and §1.12). */
@Immutable
sealed interface HomeState {
    /** The library is still being read for the first time: nothing is drawn yet. */
    data object Waiting : HomeState

    /** A service picked by itself shows that service's own home page, as the desktop does. */
    data class Service(
        val provider: String,
        /** The first QUICK_PICKS of [pickFrom]; empty = no Quick picks card. */
        val picks: List<Track>,
        /** The service's own picks, or the shown library shuffled for the hour: what a pick's station falls back on. */
        val pickFrom: List<Track>,
        /** null while the page is read for the first time. */
        val feed: HomeFeed?,
    ) : HomeState

    /** The library's own home page. */
    data class LibraryPage(
        /** Nothing at all to show: the page title and the empty note only. */
        val empty: Boolean,
        /** The first QUICK_PICKS of [pickFrom]; empty = no Quick picks card (also when nobody is signed in). */
        val picks: List<Track>,
        val pickFrom: List<Track>,
        /** The first STRIP_CARDS playlists of the shown source. */
        val playlists: List<Playlist>,
        /** The first STRIP_CARDS songs of the history. */
        val recent: List<Track>,
        /** Every song shown: what a song of the History strip falls back on. */
        val songs: List<Track>,
        /** The Songs page's order of [songs]. */
        val sorted: List<Track>,
        /** "All" is chosen: the shelves of YouTube Music and Spotify follow the library. */
        val together: Boolean,
        val anyone: Boolean,
        val tube: HomeFeed?,
        val spot: HomeFeed?,
        /** Some service's home page is being read. */
        val feedsLoading: Boolean,
    ) : HomeState
}

/** The songs of the library in the Songs page's order, and the state they were sorted from. */
private class Sorted(val shown: LibraryState, val songs: List<Track>)

/** What the page is drawn from besides the library. */
private class Inputs(
    val filter: String,
    val services: Map<String, ServiceState>,
    val feeds: Map<String, HomeFeedState>,
)

/** The Home page. It shows a service's own home page when exactly that service is chosen and can show it, and
 *  the library's home page otherwise; it reads nothing of its own but the services' home pages, through
 *  HomeRepository. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(private val c: Container) : ViewModel() {
    private val feeds: Flow<Map<String, HomeFeedState>> =
        combine(FEED_PROVIDERS.map { c.home.feed(it) }) { states -> FEED_PROVIDERS.zip(states).toMap() }

    private val sorted: Flow<Sorted> =
        combine(c.library.shown, c.settings.flow(Prefs.SongSort)) { shown, _ -> shown }
            .mapLatest { shown -> Sorted(shown, c.library.sorted(shown.songs, c.library.sortOf(Prefs.SongSort))) }

    private val inputs: Flow<Inputs> =
        combine(c.library.filter, c.accounts.services, feeds) { filter, services, feeds -> Inputs(filter, services, feeds) }

    val state: StateFlow<HomeState> =
        combine(inputs, sorted, c.playlists.all) { inputs, sorted, playlists -> build(inputs, sorted, playlists) }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.Eagerly, HomeState.Waiting)

    // The shuffle of the hour, kept while neither the songs nor the hour change, so that the deck is handed the
    // same list again.
    private var shuffledFrom: List<Track>? = null
    private var shuffledHour = -1L
    private var shuffled: List<Track> = emptyList()

    // The playlists of the shown source, kept while neither the cards nor the filter change.
    private var listedFrom: List<Playlist>? = null
    private var listedFilter = ""
    private var listed: List<Playlist> = emptyList()

    init {
        // The old page asked for each shown service's home page every time it was drawn: whenever the filter, a
        // sign-in, the library or the playlists changed. The repository decides whether that reads anything.
        combine(c.library.filter, c.accounts.services, c.library.shown, c.playlists.all) { filter, services, _, _ ->
            shownProviders(filter, services)
        }.onEach { providers -> providers.forEach(c.home::touch) }.launchIn(viewModelScope)
    }

    /** The pull's own reading: every service's home page is asked for again the next time it is shown, which is
     *  now; it ends once none of them is being read. */
    suspend fun reread() {
        FEED_PROVIDERS.forEach(c.home::again)
        shownProviders(c.library.filter.value, c.accounts.services.value).forEach(c.home::touch)
        combine(FEED_PROVIDERS.map { c.home.feed(it) }) { states -> states.none { it.loading } }.first { it }
    }

    private fun build(inputs: Inputs, sorted: Sorted, playlists: List<Playlist>): HomeState {
        val filter = inputs.filter
        val services = inputs.services
        val shown = sorted.shown
        if (filter == Sources.YOUTUBE || filter == Sources.SPOTIFY || filter in WEB_KINDS) {
            service(filter, services, inputs.feeds[filter] ?: HomeFeedState(), shown)?.let { return it }
        }
        if (!shown.loaded) return HomeState.Waiting
        val recent = shown.history
        val all = shown.songs
        val picks = shuffledOf(all)
        val together = filter == Sources.ALL
        // With no account signed in there is nobody to recommend anything to: no picks and no guest's page, only
        // what the user put in the library themselves.
        val anyone = anyoneSignedIn(services)
        val tube = if (together && anyone) inputs.feeds[Sources.YOUTUBE]?.feed else null
        val spot = if (together && signed(services, Sources.SPOTIFY)) inputs.feeds[Sources.SPOTIFY]?.feed else null
        val loading = inputs.feeds.values.any { it.loading }
        // The old test counted every stored playlist, not only the shown source's.
        val empty = picks.isEmpty() && recent.isEmpty() && playlists.isEmpty() && tube == null && spot == null &&
            (!loading || !anyone)
        return HomeState.LibraryPage(
            empty = empty,
            picks = if (anyone) picks.take(QUICK_PICKS) else emptyList(),
            pickFrom = picks,
            playlists = listedOf(playlists, filter).take(STRIP_CARDS),
            recent = recent.take(STRIP_CARDS),
            songs = all,
            sorted = sorted.songs,
            together = together,
            anyone = anyone,
            tube = tube,
            spot = spot,
            feedsLoading = loading,
        )
    }

    /** providerHome(provider): null when the service cannot show its page now, so that the library's is shown. */
    private fun service(provider: String, services: Map<String, ServiceState>, feed: HomeFeedState,
                        shown: LibraryState): HomeState.Service? {
        if (provider == Sources.SPOTIFY && !signed(services, provider)) return null
        if (provider in WEB_KINDS && !signed(services, provider)) return null
        val page = feed.feed
        if (page == null && feed.failed && !feed.loading) return null
        // Every home page opens with the same Quick picks card: the service's own picks when it sends them, else
        // the songs of the library that are shown.
        val pickFrom = page?.quickPicks?.takeIf { it.isNotEmpty() } ?: shuffledOf(shown.songs)
        return HomeState.Service(provider, pickFrom.take(QUICK_PICKS), pickFrom, page)
    }

    /** The services whose home page the page shows now: the one chosen, or with "all" chosen YouTube Music (only
     *  when somebody is signed in) and Spotify. */
    private fun shownProviders(filter: String, services: Map<String, ServiceState>): List<String> = when {
        filter == Sources.ALL ->
            if (anyoneSignedIn(services)) listOf(Sources.YOUTUBE, Sources.SPOTIFY) else listOf(Sources.SPOTIFY)
        filter == Sources.SPOTIFY || filter in WEB_KINDS -> if (signed(services, filter)) listOf(filter) else emptyList()
        filter == Sources.YOUTUBE -> listOf(filter)
        else -> emptyList()
    }

    private fun signed(services: Map<String, ServiceState>, source: String): Boolean = services[source]?.signedIn == true

    private fun anyoneSignedIn(services: Map<String, ServiceState>): Boolean =
        signed(services, Sources.SPOTIFY) || signed(services, Sources.YOUTUBE) || SERVER_KINDS.any { signed(services, it) }

    /** The songs shuffled with the clock's hour as the seed: the same order for a clock hour and across redraws. */
    private fun shuffledOf(songs: List<Track>): List<Track> {
        val hour = System.currentTimeMillis() / 3_600_000
        if (songs !== shuffledFrom || hour != shuffledHour) {
            val out = ArrayList(songs)
            Collections.shuffle(out, Random(hour))
            shuffledFrom = songs
            shuffledHour = hour
            shuffled = out
        }
        return shuffled
    }

    /** playlistObjects(): the stored playlists of the shown source, by the filter alone. */
    private fun listedOf(playlists: List<Playlist>, filter: String): List<Playlist> {
        if (playlists !== listedFrom || filter != listedFilter) {
            listedFrom = playlists
            listedFilter = filter
            listed = if (filter == Sources.ALL) playlists else playlists.filter { it.source == filter }
        }
        return listed
    }
}

/** mixable(feed): a service's shelves for the page of every service, at most MIXED. The ones about the library
 *  are left out, as the library's own playlists and history already stand above them. [library] holds the two
 *  titles of this language that name them (R.string.your_playlists, R.string.spotify_home_recent). */
fun mixable(feed: HomeFeed?, library: Set<String>): List<FeedSection> {
    if (feed == null) return emptyList()
    val out = ArrayList<FeedSection>()
    for (section in feed.sections) {
        if (out.size >= MIXED) break
        val title = section.title
        if (title.isEmpty() || title in LIBRARY_SHELVES || title in library) continue
        out.add(section)
    }
    return out
}

/** The English titles the services give the shelves about the library. */
private val LIBRARY_SHELVES = setOf("From your library", "Your playlists", "Recently played")

/** Where a deck stands: its page, and the number of columns that page was laid out for. */
@Immutable
data class DeckAt(val page: Int = 0, val columns: Int = 0)

/** The two decks' positions (the old quickAt and songsAt), kept for as long as the activity's ViewModels live, so
 *  that a deck stays on its page when the page is left and opened again. */
class DeckViewModel : ViewModel() {
    private val _quick = MutableStateFlow(DeckAt())
    private val _songs = MutableStateFlow(DeckAt())
    /** quickAt: Quick picks, on a service's home page and on the library's. */
    val quick: StateFlow<DeckAt> = _quick.asStateFlow()
    /** songsAt: the Songs deck. */
    val songs: StateFlow<DeckAt> = _songs.asStateFlow()

    fun setQuick(at: DeckAt) = _quick.update { at }
    fun setSongs(at: DeckAt) = _songs.update { at }
}

/** The page a deck shows for [columns] and [count] songs: page 0 when the columns changed, else its page held
 *  inside the pages there are. */
fun DeckAt.settled(columns: Int, count: Int): DeckAt {
    val slots = columns * QUICK_ROWS
    val pages = maxOf(1, (count + slots - 1) / slots)
    val page = if (columns != this.columns) 0 else this.page
    return DeckAt(minOf(page, pages - 1), columns)
}
