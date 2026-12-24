package org.sonora.personal.state.language

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.language.UpdateDownload
import org.sonora.personal.data.language.UpdateRelease
import org.sonora.personal.data.language.updates

/** The update check and its offer (main-3 §1.18). It lives as long as the activity's ViewModels, as the old
 *  activity's `updateAsking` did: the check started when a window is made and the one asked for from the
 *  settings share it, so only one runs at a time, and the offer is drawn by the feature's background whoever
 *  asked. The download itself is the repository's and outlives the window. */
class UpdateViewModel(private val c: Container) : ViewModel() {
    private val updates = c.updates
    private val offered = MutableStateFlow<UpdateRelease?>(null)
    /** The release offered while the offer is up. */
    val offer: StateFlow<UpdateRelease?> = offered.asStateFlow()
    /** The download that runs, for its dialog. */
    val download: StateFlow<UpdateDownload?> = updates.download

    /** updateAsking: a check is in flight. */
    private var asking = false
    /** The window the automatic check last ran for. */
    private var window: Int? = null

    /** A window was made (the old onCreate): the automatic check, once for that window. The interface is
     *  composed again after a language pack changes; that is the same window and checks nothing. */
    fun opened(window: Int) {
        if (this.window == window) return
        this.window = window
        check(asked = false)
    }

    /** checkUpdate(asked): automatic at most once a day and only when wanted; asked from the settings always,
     *  with a toast for every outcome, and offering also a release that was put off. */
    fun check(asked: Boolean) {
        if (asking) return
        if (!asked && !updates.autoDue()) return
        asking = true
        viewModelScope.launch {
            val found = updates.newer(c.settings.get(Prefs.UpdatePreview))
            asking = false
            when (found) {
                is Outcome.Failed -> if (asked) c.messages.toast(found.message)
                is Outcome.Done -> {
                    val release = found.value
                    when {
                        release == null -> if (asked) c.messages.toast(R.string.update_none)
                        // The listener put this one off: it is not offered again on opening.
                        !asked && updates.putOff(release) -> Unit
                        else -> offered.value = release
                    }
                }
            }
        }
    }

    /** The offer went away: either key, back or a touch outside. Only "Later" writes anything. */
    fun closeOffer() {
        offered.value = null
    }

    /** "Later". */
    fun later(release: UpdateRelease) = updates.later(release)

    /** "Download and install": installUpdate(release). */
    fun install(release: UpdateRelease) = updates.install(release)

    /** The download dialog's Cancel. */
    fun cancel() = updates.cancel()
}
