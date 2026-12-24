package org.sonora.personal.state.detail

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.ArtistPage
import org.sonora.personal.data.Container
import org.sonora.personal.data.DetailRequest
import org.sonora.personal.data.LibraryEdit
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.SongSort
import org.sonora.personal.data.Sources
import org.sonora.personal.data.UiText
import org.sonora.personal.data.firstArtist
import org.sonora.personal.data.plain
import org.sonora.personal.data.text

/**
 * What a detail page shows (the old detailKind, detailTitle, detailMeta, detailCover, detailArtwork, results,
 * shownList and detailAlbums).
 *
 * The meta line's own text is [meta], then the label of [metaSource] after " · " (or alone without [meta]):
 * the label is a resource of the interface's theme, so the page looks it up. [songs] are the songs as they were
 * given or loaded; [table] is what the page shows and plays: [songs] through the source filter and the sign-ins,
 * in the detail order. [reloads] counts the times the page was read again in place, which puts it back at the top.
 */
@Immutable
data class DetailUiState(
    val kind: UiText,
    val title: String,
    val meta: UiText?,
    val metaSource: String?,
    val cover: Track?,
    val artwork: String,
    val songs: List<Track>,
    val table: List<Track>,
    val albums: List<Playlist>,
    val playlist: Playlist?,
    val loading: Boolean,
    val order: SongSort,
    val reloads: Int,
)

/** The page's own fields, before the filter and the order are applied to its songs. */
private data class Fields(
    val kind: UiText,
    val title: String,
    val meta: UiText? = null,
    val metaSource: String? = null,
    val cover: Track? = null,
    val artwork: String = "",
    val songs: List<Track> = emptyList(),
    val albums: List<Playlist> = emptyList(),
    val playlist: Playlist? = null,
    val loading: Boolean = false,
    val reloads: Int = 0,
)

/**
 * One detail page (main-2 §1.4, §1.5; main-4 §1.15). It lives as long as the page's back-stack entry, so an answer
 * meant for another page cannot reach this one, and a page gone back to shows what it had.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailViewModel(private val c: Container, private val request: DetailRequest) : ViewModel() {
    private val fields = MutableStateFlow(opened())

    /** Null only until the songs are first put in a stored order other than the library's own. */
    val state: StateFlow<DetailUiState?>

    private val accountsWanted = Channel<Unit>(Channel.CONFLATED)

    /** The playlist's service was signed out when the page was to be read again: the accounts page opens, as
     *  the old loadPlaylist sent the listener there. */
    val toAccounts: Flow<Unit> = accountsWanted.receiveAsFlow()

    private var job: Job? = null

    /** Whether the page is on screen. The status line is the page on screen's: a page under another detail page
     *  goes on reading but says nothing there. */
    private var onScreen = true

    init {
        val library = c.library
        state = combine(fields, library.filter, c.accounts.services, c.settings.flow(Prefs.DetailSort)) { page, _, _, _ ->
            page
        }.mapLatest { page ->
            // The filter, a sign-in or the order changed: the same songs are shown again as they stand now.
            val order = library.sortOf(Prefs.DetailSort)
            stateOf(page, library.sorted(library.filtered(page.songs), order), order)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, first())
        // "Remove only" of the song menu and the tag editor change a song this page may show. As the old page
        // patched only the songs on screen, a page under another one is left as it was.
        viewModelScope.launch { library.edits.collect { if (onScreen) follow(it) } }
        // The songs of the playlist on screen were changed: it is read again in place.
        viewModelScope.launch {
            c.playlists.edited.collect { changed ->
                if (onScreen && changed.key == fields.value.playlist?.key) reload()
            }
        }
        load(again = false)
    }

    /** What the page shows before the songs were put in order: in the library's own order that is at once. */
    private fun first(): DetailUiState? {
        val order = c.library.sortOf(Prefs.DetailSort)
        if (order != SongSort.Default) return null
        val page = fields.value
        return stateOf(page, c.library.filtered(page.songs), order)
    }

    private fun stateOf(page: Fields, table: List<Track>, order: SongSort) = DetailUiState(
        kind = page.kind,
        title = page.title,
        meta = page.meta,
        metaSource = page.metaSource,
        cover = page.cover,
        artwork = page.artwork,
        songs = page.songs,
        table = table,
        albums = page.albums,
        playlist = page.playlist,
        loading = page.loading,
        order = order,
        reloads = page.reloads,
    )

    /** openDetail's fields as each way of opening the page sets them, before anything is loaded. */
    private fun opened(): Fields = when (val r = request) {
        is DetailRequest.Songs -> Fields(
            kind = r.kind,
            title = r.title,
            meta = if (r.meta.isEmpty()) null else plain(r.meta),
            cover = r.cover,
            artwork = r.artwork,
            songs = r.tracks,
        )
        is DetailRequest.OfPlaylist -> {
            val p = r.playlist
            if (p.source == Sources.LOCAL) {
                // The phone's own playlists have no picture of their own and are always playlists.
                Fields(kind = text(R.string.playlist_label), title = p.title, meta = text(R.string.local), playlist = p)
            } else {
                Fields(
                    kind = text(if (p.album) R.string.album_label else R.string.playlist_label),
                    title = p.title,
                    meta = if (p.owner.isEmpty()) null else plain(p.owner),
                    metaSource = p.source,
                    artwork = p.artwork,
                    // An album offers none of the things that change a playlist.
                    playlist = if (p.album) null else p,
                )
            }
        }
        is DetailRequest.YouTubeArtist -> Fields(
            kind = text(R.string.artist_label),
            title = r.name,
            meta = text(R.string.youtube),
            artwork = r.artwork,
        )
        is DetailRequest.CatalogArtist -> Fields(
            kind = text(R.string.artist_label),
            title = r.name,
            metaSource = r.source,
        )
        is DetailRequest.ArtistOf -> Fields(
            kind = text(R.string.artist_label),
            title = firstArtist(r.track),
            metaSource = r.track.source,
            cover = r.track,
        )
    }

    /** The page came on screen or went off it. */
    fun shown(on: Boolean) {
        onScreen = on
    }

    /** The status line, while the page is on screen. */
    private fun say(message: UiText?) {
        if (onScreen) c.messages.notice(message)
    }

    /** Pull to refresh: a playlist's songs are read again in place; returns when the reading has ended. Any
     *  other detail page reads nothing again. */
    suspend fun pull() {
        reload()?.join()
    }

    /** detailReplace + loadPlaylist(shownList): the playlist shown is opened again where it stands, without a
     *  page to go back to. An album, or a page that is no playlist, is not read again. */
    private fun reload(): Job? {
        val playlist = fields.value.playlist ?: return null
        if (!signedIn(playlist.source)) {
            accountsWanted.trySend(Unit)
            return null
        }
        val count = fields.value.reloads + 1
        fields.value = opened().copy(reloads = count)
        return load(again = true)
    }

    /** loadPlaylist's test: a server's or Spotify's playlist needs its account; anything else that is not the
     *  phone's own has always been taken for YouTube's. */
    private fun signedIn(source: String): Boolean = when (source) {
        Sources.LOCAL -> true
        Sources.SPOTIFY, in ServerKinds -> c.accounts.signedIn(source)
        else -> c.accounts.signedIn(Sources.YOUTUBE)
    }

    /** Starts what the page reads, after the one that was running is called off. Null when nothing is read. */
    private fun load(again: Boolean): Job? {
        job?.cancel()
        val work: (suspend () -> Unit) = when (val r = request) {
            is DetailRequest.Songs -> return null
            is DetailRequest.OfPlaylist -> {
                val playlist = r.playlist
                // The phone's own list is there at once and never said to load; read again, it clears the line.
                if (playlist.source != Sources.LOCAL) say(text(R.string.loading)) else if (again) say(null)
                ({ playlistSongs(playlist) })
            }
            is DetailRequest.YouTubeArtist -> {
                say(text(R.string.loading))
                ({ youtubeArtist(r.id) })
            }
            is DetailRequest.CatalogArtist -> {
                say(text(R.string.loading))
                ({ catalogArtist(r.source, r.id, r.name) })
            }
            is DetailRequest.ArtistOf -> {
                say(text(R.string.loading))
                ({ artistOf(r.track, r.own) })
            }
        }
        fields.update { it.copy(loading = true) }
        return viewModelScope.launch {
            try {
                work()
            } finally {
                // A reading called off for the next one says nothing: the next one is loading now.
                if (isActive) fields.update { it.copy(loading = false) }
            }
        }.also { job = it }
    }

    private suspend fun playlistSongs(playlist: Playlist) {
        when (val got = c.playlists.tracks(playlist)) {
            is Outcome.Done -> {
                fields.update { it.copy(songs = got.value) }
                say(null)
            }
            // The page keeps its empty list; the line says the connection failed.
            is Outcome.Failed -> say(got.message)
        }
    }

    /** openArtist: YouTube Music's page of the artist; the picture it was opened with stays when none comes. */
    private suspend fun youtubeArtist(id: String) {
        val got = c.catalog.youtubeArtist(id)
        if (got == null) {
            say(text(R.string.network_error))
            return
        }
        fields.update {
            it.copy(artwork = got.artwork.ifEmpty { it.artwork }, albums = got.albums, songs = got.songs)
        }
        say(null)
    }

    /** openCatalogArtist: the service's page of the artist by its id there. */
    private suspend fun catalogArtist(source: String, id: String, name: String) {
        val got = c.catalog.artist(source, id, name)
        if (got == null || empty(got)) say(text(R.string.catalog_none)) else found(got)
    }

    /** goArtist on a service with a catalogue: the service's page of the song's artist, else the library's
     *  songs by the artist. */
    private suspend fun artistOf(track: Track, own: List<Track>) {
        val got = c.catalog.artistOf(track)
        when {
            got != null && !empty(got) -> found(got)
            own.isEmpty() -> say(text(R.string.catalog_none))
            else -> {
                fields.update { it.copy(songs = own) }
                say(null)
            }
        }
    }

    private fun empty(page: ArtistPage): Boolean = page.songs.isEmpty() && page.albums.isEmpty()

    /** A service's artist page: its name when it gives one, its picture, its albums and its songs. */
    private fun found(page: ArtistPage) {
        fields.update {
            it.copy(
                title = page.name.ifEmpty { it.title },
                artwork = page.artwork,
                albums = page.albums,
                songs = page.songs,
            )
        }
        say(null)
    }

    /** The old page patched `results`: a song removed from the library leaves it, a retagged one is replaced. */
    private fun follow(edit: LibraryEdit) {
        fields.update { page ->
            when (edit) {
                is LibraryEdit.Removed -> {
                    val key = edit.track.key()
                    if (page.songs.none { it.key() == key }) page
                    else page.copy(songs = page.songs.filter { it.key() != key })
                }
                is LibraryEdit.Retagged -> {
                    val key = edit.track.key()
                    if (page.songs.none { it.key() == key }) page
                    else page.copy(songs = page.songs.map { if (it.key() == key) edit.track else it })
                }
            }
        }
    }
}

/** The services signed in to through a server or web account (the engine's MediaServer.KINDS). */
private val ServerKinds = setOf(
    Sources.APPLEMUSIC, Sources.TIDAL, Sources.DEEZER, Sources.JELLYFIN, Sources.PLEX, Sources.SUBSONIC,
)
