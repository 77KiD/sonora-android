package org.sonora.personal.state.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.downloads.radio

/** The Internet radio page (radioPage and addStation, main-2 §1.15). One per opening of the page: that is the old
 *  radioAsked, which open("radio") cleared. */
class RadioViewModel(private val c: Container) : ViewModel() {
    private val radio = c.radio

    /** The listener's stations, then the server's. */
    val stations: StateFlow<List<Track>> = radio.stations

    /** radioAsked: the server's stations were asked for since the page was opened (or pulled down). */
    private var asked = false

    init {
        // The old page asked whenever it was drawn and had not asked yet, so a page that opened before the
        // server was signed in asks at its next drawing, and every change of the stations drew it.
        viewModelScope.launch { radio.stations.collect { if (!asked) ask() } }
    }

    /** A pull on the page: the server's stations are asked for again. Nothing waits for the answer, as nothing
     *  did in the old refreshPage, so the spinner turns for its least time. */
    fun again() {
        asked = false
        ask()
    }

    /** Save in the "Add a station" dialog. The dialog has closed whatever comes of it. */
    fun add(name: String, address: String) {
        val url = radio.address(address)
        if (url == null || !radio.add(name, url)) c.messages.toast(R.string.radio_bad_address)
    }

    private fun ask() {
        if (!radio.serverReady()) return
        asked = true
        radio.askServer()
    }
}

/** Overlay.RemoveStation: the song menu's "Remove the station"; the radio page follows the stations. */
class RemoveStationViewModel(c: Container) : ViewModel() {
    private val radio = c.radio

    fun remove(track: Track) = radio.remove(track)
}
