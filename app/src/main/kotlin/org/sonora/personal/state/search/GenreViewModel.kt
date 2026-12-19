package org.sonora.personal.state.search

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.sonora.personal.data.Container
import org.sonora.personal.data.Genre
import org.sonora.personal.data.search.GenreShelves
import org.sonora.personal.data.search.explore

/** The genre page (genreShelves, genreFailed): shelves == null while it loads or when it failed. */
@Immutable
data class GenreState(val shelves: GenreShelves? = null, val failed: Boolean = false)

/** openGenre(item): the shelves under one mood or genre, read once when the page is opened. One per entry
 *  (pageViewModel): a genre opened after it has its own, and an answer for a page that was left is dropped. */
class GenreViewModel(c: Container, genre: Genre) : ViewModel() {
    private val current = MutableStateFlow(GenreState())
    val state: StateFlow<GenreState> = current.asStateFlow()

    init {
        viewModelScope.launch {
            val got = c.explore.genre(genre)
            current.value = GenreState(got, got == null)
        }
    }
}
