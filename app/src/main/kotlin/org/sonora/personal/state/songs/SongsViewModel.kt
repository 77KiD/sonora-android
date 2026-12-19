package org.sonora.personal.state.songs

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.LibraryState
import org.sonora.personal.data.Pref
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.SongSort

/** The three lists of the library that are shown as a plain song table. Each that can be put in another order
 *  keeps that order under a key of its own; the history is always shown as it was played. */
enum class SongsList(val order: Pref<String>?) {
    History(null),
    Songs(Prefs.SongSort),
    Favorites(Prefs.FavoriteSort),
}

/** What a page of [SongsList] shows: its songs as the filter leaves them, in the stored order. [stored] is the
 *  stored value the songs were put in order for ("" for the history), so the page knows when a new choice of
 *  order has been applied. */
@Immutable
data class SongsUiState(val tracks: List<Track>, val order: SongSort, val stored: String = "")

/**
 * The History, Songs and Favorites pages (main-1 §1.7). The list follows LibraryRepository.shown, so the filter,
 * a sign-in, a song played or a heart turned anywhere shows at once; it is put in order again, off the main
 * thread, whenever the songs or the stored order change.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SongsViewModel(c: Container, val list: SongsList) : ViewModel() {

    /** Null only until the library was first read, or while its songs are first being put in order. */
    val state: StateFlow<SongsUiState?>

    init {
        val library = c.library
        val pref = list.order
        // The library keeps a list's identity while its songs stay the same, so a song played does not sort
        // the Songs page again, and a heart turned does not sort the history.
        val songs: Flow<List<Track>> = library.shown
            .filter { it.loaded }
            .map { pick(it) }
            .distinctUntilChanged { was, now -> was === now }
        val stored: Flow<String> = if (pref == null) flowOf("") else c.settings.flow(pref)
        state = combine(songs, stored) { tracks, value -> tracks to value }
            .mapLatest { (tracks, value) ->
                // songSort(list): the stored value as the library validates it, read when it is applied.
                val order = if (pref == null) SongSort.Default else library.sortOf(pref)
                SongsUiState(library.sorted(tracks, order), order, value)
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, first(c))
    }

    /** What the page shows before anything was put in order: in the library's own order that is at once. */
    private fun first(c: Container): SongsUiState? {
        val shown = c.library.shown.value
        if (!shown.loaded) return null
        val pref = list.order
        val order = if (pref == null) SongSort.Default else c.library.sortOf(pref)
        if (order != SongSort.Default) return null
        return SongsUiState(pick(shown), order, if (pref == null) "" else c.settings.get(pref))
    }

    private fun pick(shown: LibraryState): List<Track> = when (list) {
        SongsList.History -> shown.history
        SongsList.Songs -> shown.songs
        SongsList.Favorites -> shown.favorites
    }
}
