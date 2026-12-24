package org.sonora.personal.state.search

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.plain
import org.sonora.personal.data.search.ExploreSection
import org.sonora.personal.data.search.explore
import org.sonora.personal.data.search.search

/** The moods and genres of the search page (genres, genresFailed). sections == null: not read yet, or failed. */
@Immutable
data class ExploreState(val sections: List<ExploreSection>? = null, val failed: Boolean = false)

/** The search page. results = every song found, as the services answered (the old `results`); shown = those the
 *  source filter and the signed-in services let through (filtered(results)), which the table draws and plays. */
@Immutable
data class SearchState(
    val results: List<Track> = emptyList(),
    val shown: List<Track> = emptyList(),
    val explore: ExploreState = ExploreState(),
)

/** The search box, its results and the moods and genres: kept for the activity's life, as the old fields were, so
 *  that the page opened again finds the box as it was left. One per activity (appViewModel). */
class SearchViewModel(private val c: Container) : ViewModel() {
    /** The text of the box. Typed into on every key, so it is held as Compose state rather than as a flow. */
    var text by mutableStateOf("")
        private set

    // Written at once rather than derived through a flow, so that a page opened with an empty box draws no
    // left-over songs even for a frame.
    private val current = MutableStateFlow(SearchState())
    val state: StateFlow<SearchState> = current.asStateFlow()

    init {
        // What is shown follows the source filter and every sign-in and sign-out.
        viewModelScope.launch {
            combine(c.library.filter, c.accounts.services) { _, _ -> }.collect {
                current.update { it.copy(shown = c.library.filtered(it.results)) }
            }
        }
    }

    /** The search under way; a new one, an emptied box and leaving the page end it. */
    private var running: Job? = null
    /** The reading of the moods and genres under way (genresAsked). */
    private var asking: Job? = null

    /** open("search"): [query] (a Spotify link from outside) is put in the box and nothing is searched. The page
     *  opened with nothing in its box shows no songs left over from before. */
    fun opened(query: String?) {
        if (query != null) text = query
        if (text.trim { it <= ' ' }.isEmpty()) {
            running?.cancel()
            running = null
            show(emptyList())
        }
    }

    /** The box changed. An emptied box goes back to what the page shows before a search: the sources, and YouTube
     *  Music's moods and genres; the status line is cleared and answers still on their way are dropped. */
    fun edit(value: String) {
        text = value
        if (value.isNotEmpty() || current.value.results.isEmpty()) return
        running?.cancel()
        running = null
        show(emptyList())
        c.messages.notice(null)
    }

    /** search(): false (and nothing done) when the box holds nothing but spaces. Otherwise the results are
     *  emptied and the box's text is searched over again; the status line follows the search. [onPage] says
     *  whether the page that searched is still the one shown. */
    fun search(onPage: () -> Boolean = { true }): Boolean {
        val query = text.trim { it <= ' ' }
        if (query.isEmpty()) return false
        running?.cancel()
        show(emptyList())
        // The first value carries the starting notice, so the line never shows the last search's. An answer that
        // comes once another page is shown, before the left page's entry is let go, is dropped there and then,
        // as open()'s request++ dropped it: it would otherwise write the new page's status line.
        running = viewModelScope.launch {
            c.search.search(query).takeWhile { onPage() }.collect { progress ->
                show(progress.results)
                c.messages.notice(if (progress.notice.isEmpty()) null else plain(progress.notice))
            }
        }
        return true
    }

    /** The page pulled down: the query again when there are results ([started] runs as it starts, to put the
     *  keyboard away as a search does), else the moods and genres when they are missing. Returns when that
     *  reading has ended. */
    suspend fun refresh(started: () -> Unit, onPage: () -> Boolean = { true }) {
        if (current.value.results.isNotEmpty()) {
            if (search(onPage)) {
                started()
                running?.join()
            }
            return
        }
        askGenres()?.join()
    }

    /** Reads the moods and genres unless they are there or being read. They outlive the page, as `genres` did. */
    fun askGenres(): Job? {
        if (current.value.explore.sections != null) return null
        asking?.let { if (it.isActive) return it }
        val job = viewModelScope.launch {
            val got = c.explore.genres()
            current.update { it.copy(explore = ExploreState(sections = got, failed = got == null)) }
        }
        asking = job
        return job
    }

    private fun show(found: List<Track>) {
        current.update { it.copy(results = found, shown = c.library.filtered(found)) }
    }

    /** The page left: answers of the search still on their way are dropped, as open() did with `request`. */
    fun left() {
        running?.cancel()
        running = null
    }
}

/** One opening of the search page (a NavEntry): it puts the link in the box, asks for the moods and genres once,
 *  and ends the search under way when the page leaves the back stack. One per entry (pageViewModel). */
class SearchVisit(private val search: SearchViewModel, query: String?) : ViewModel() {
    private var asked = false

    init {
        search.opened(query)
    }

    /** The tiles are on the page: the moods and genres are asked for if missing, once per opening. A failure is
     *  not asked again until the page is opened again or pulled down. */
    fun tilesShown() {
        if (asked) return
        asked = true
        search.askGenres()
    }

    override fun onCleared() {
        search.left()
    }
}
