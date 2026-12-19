package org.sonora.personal.state.downloads

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.DownloadsState

/** What the Downloads page shows: the kept songs, last fetched first, how much room they take (already in
 *  words, "12.3 MB") and how many songs wait to be fetched. */
@Immutable
data class DownloadsPage(val tracks: List<Track>, val size: String, val waiting: Int)

/** The Downloads page (downloadsPage, main-2 §1.13). It follows DownloadsRepository.state, which is read again
 *  whenever a song arrives, fails or is removed, so the page is always the one the old downloadsChanged drew. */
class DownloadsViewModel(private val c: Container) : ViewModel() {
    val state: StateFlow<DownloadsPage> = c.downloads.state
        .map(::page)
        .stateIn(viewModelScope, SharingStarted.Eagerly, page(c.downloads.state.value))

    /** clearDownloads' positive button: the songs counted when the question was asked go; a song kept after
     *  that stays. The repository does the work off the main thread and runs it to its end even when the page
     *  is gone. */
    fun clear(tracks: List<Track>) {
        viewModelScope.launch { c.downloads.clear(tracks) }
    }

    private fun page(kept: DownloadsState) = DownloadsPage(kept.tracks, c.downloads.size(kept.bytes), kept.pending)
}

/** downloadAll(tracks), main-2 §1.13: counts the songs that can be kept and, of those, the ones neither kept nor
 *  waiting. With none that can be kept, or none missing, it says so in a toast and there is no question. */
class DownloadAllViewModel(c: Container, tracks: List<Track>) : ViewModel() {
    /** How many songs the question offers to fetch; null = no question, a toast said why. */
    val missing: Int?

    init {
        val downloads = c.downloads
        var can = 0
        var missing = 0
        for (track in tracks) {
            if (downloads.can(track)) {
                can++
                if (!downloads.has(track) && !downloads.waiting(track)) missing++
            }
        }
        this.missing = when {
            can == 0 -> {
                c.messages.toast(R.string.download_none)
                null
            }
            missing == 0 -> {
                c.messages.toast(R.string.download_all_have)
                null
            }
            else -> missing
        }
    }
}
