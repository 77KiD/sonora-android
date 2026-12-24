package org.sonora.personal.state.desktop

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.SoloistState
import org.sonora.personal.data.Sources
import org.sonora.personal.data.UiText
import org.sonora.personal.data.desktop.deviceMenu
import org.sonora.personal.data.text

/** offerDesktop: on opening, a Sonora found on this network that the phone is not paired with yet is offered.
 *  It lives in the feature's own store, which outlasts a window made again; [look] is called each time the
 *  window's interface is composed, which is each time the old activity was created. */
class DesktopOfferViewModel(private val c: Container) : ViewModel() {
    private val offered = MutableStateFlow<String?>(null)
    /** The name of the computer offered while the offer is up, else null. */
    val offer: StateFlow<String?> = offered.asStateFlow()
    private var looking: Job? = null

    /** Looks for a computer to offer, unless one is paired already, the listener said never to ask, or a look or
     *  an offer is under way. Finding nothing shows nothing. */
    fun look() {
        if (looking?.isActive == true || offered.value != null) return
        if (c.desktop.link.value.paired || c.settings.get(Prefs.DesktopNever)) return
        looking = viewModelScope.launch {
            val found = c.desktop.find()
            // Paired while it looked (from the accounts page, say): there is nothing left to offer.
            if (found.isEmpty() || c.desktop.link.value.paired) return@launch
            offered.value = found.first().name
        }
    }

    /** "Not now", "Link" (whose pairing dialog the caller opens) and a dismissal: asked again next time. */
    fun close() {
        offered.value = null
    }

    /** "Don't ask again". */
    fun never() {
        c.settings.set(Prefs.DesktopNever, true)
        offered.value = null
    }
}

/** What the pairing dialog shows. [found] is the name of the computer that answered on this network, or "". */
@Immutable
data class PairState(
    val host: String = "",
    val code: String = "",
    val found: String = "",
    val busy: Boolean = false,
    /** The computer took the code: the dialog closes. */
    val done: Boolean = false,
)

/** pairDesktop: the address and the code `sonora link` printed on the computer. The address is filled in when a
 *  Sonora answers on this network and the field is still empty; the code is only ever typed. */
class DesktopPairViewModel(private val c: Container) : ViewModel() {
    private val form = MutableStateFlow(PairState())
    val state: StateFlow<PairState> = form.asStateFlow()
    /** Tells one opening of the dialog from the next where the same store serves both. */
    private var opening = 0
    private var started = false
    private var finding: Job? = null

    /** Called as the dialog comes up; looks for a computer once per opening. */
    fun start() {
        if (started) return
        started = true
        val mine = opening
        finding = viewModelScope.launch {
            val all = c.desktop.find()
            if (all.isEmpty() || mine != opening) return@launch
            val first = all.first()
            form.update { it.copy(host = it.host.ifEmpty { first.host }, found = first.name) }
        }
    }

    /** The dialog went away: the next opening starts from empty fields and looks again. */
    fun closed() {
        opening++
        started = false
        finding?.cancel()
        finding = null
        form.value = PairState()
    }

    fun host(value: String) = form.update { it.copy(host = value) }

    fun code(value: String) = form.update { it.copy(code = value) }

    /** The Pair key, which does not close the dialog by itself. The address and the code are proved by a harmless
     *  question to the computer and then kept. What the listener is told of it is told also when the dialog was
     *  put away meanwhile, as long as the window lives. */
    fun pair() {
        val now = form.value
        if (now.busy) return
        val at = now.host.trim { it <= ' ' }
        val typed = now.code.trim { it <= ' ' }.uppercase(Locale.ROOT)
        if (at.isEmpty() || typed.isEmpty()) {
            c.messages.toast(R.string.desktop_pair_missing)
            return
        }
        form.update { it.copy(busy = true) }
        val mine = opening
        c.scopes.app.launch {
            when (val paired = c.desktop.pair(at, typed, now.found.ifEmpty { null })) {
                is Outcome.Done -> {
                    if (mine == opening) form.update { it.copy(busy = false, done = true) }
                    c.messages.toast(R.string.desktop_paired)
                }
                is Outcome.Failed -> {
                    if (mine == opening) form.update { it.copy(busy = false) }
                    c.messages.toast(paired.message)
                }
            }
        }
    }
}

/** desktopActions with a computer paired: playback sync on or off, favorites and history, unpair. */
class DesktopLinkViewModel(private val c: Container) : ViewModel() {
    /** followOn(): whether the player shows and steers the computer's song. */
    fun followOn(): Boolean = c.settings.get(Prefs.DesktopFollow)

    /** switchFollowing: flips the switch and says so. Starting and stopping the following itself is the
     *  playback repository's, which follows the switch. */
    fun switchFollowing() {
        val on = !followOn()
        c.desktop.setFollow(on)
        c.messages.toast(if (on) R.string.desktop_follow_started else R.string.desktop_follow_stopped)
    }

    /** syncDesktop: one at a time; a second asking while one runs does nothing at all. The result is told also
     *  when the dialog is gone, as long as the window lives. */
    fun sync() {
        if (c.desktop.link.value.syncing) return
        c.messages.toast(R.string.desktop_syncing)
        c.scopes.app.launch {
            when (val synced = c.desktop.syncLibrary()) {
                is Outcome.Done -> c.messages.toast(synced.value, true)
                // The repository's answer to a sync that started a moment before this one: that one tells.
                is Outcome.Failed -> if (synced.message != Running) c.messages.toast(synced.message)
            }
        }
    }

    /** Unpair, at once and without asking. */
    fun unpair() {
        c.desktop.unpair()
        c.messages.toast(R.string.desktop_unpaired)
    }

    private companion object {
        val Running: UiText = text(R.string.desktop_syncing)
    }
}

/** The line under a device's name in the playback device menu. */
@Immutable
sealed interface DeviceDetail {
    /** A text of its own: not playing, asking, a failure, in use. */
    data class Said(val text: UiText) : DeviceDetail
    /** A song by its name ("title · artist"), followed by "paused" on the computer when it does not sound. */
    data class Plays(val name: String, val paused: Boolean = false) : DeviceDetail
}

/** The playback device menu as it stands. What the phone does is read once, as the menu opens; the computer's
 *  row and the Soloist row are filled in when they answer, and a row that sounds is never unmarked. */
@Immutable
data class DeviceMenuState(
    val paired: Boolean = false,
    /** The phone's own song, whatever the player shows. */
    val phoneTrack: Track? = null,
    val phoneDetail: DeviceDetail = DeviceDetail.Said(text(R.string.device_idle)),
    val phoneSounds: Boolean = false,
    val castable: Boolean = false,
    /** The Soloist row is there: the phone's song is a Spotify song and the Web API is ready. */
    val soloist: Boolean = false,
    val computerDetail: DeviceDetail = DeviceDetail.Said(text(R.string.desktop_asking)),
    val computerSounds: Boolean = false,
    val soloistDetail: DeviceDetail = DeviceDetail.Said(text(R.string.soloist_asking)),
    val soloistChosen: Boolean = false,
)

/** deviceMenu: this phone, the paired computer and Soloist, each with what it plays; then casting and the link.
 *  With no computer paired only this phone, casting and a row that pairs one. */
class DeviceMenuViewModel(private val c: Container) : ViewModel() {
    private val menu = MutableStateFlow(opened())
    val state: StateFlow<DeviceMenuState> = menu.asStateFlow()

    init {
        val first = menu.value
        if (first.paired) {
            // The computer is asked once what it plays; the row says so as soon as it answers. An answer that
            // comes after the menu closed is dropped with this ViewModel's scope.
            viewModelScope.launch {
                when (val now = c.desktop.computerNow()) {
                    is Outcome.Failed -> menu.update { it.copy(computerDetail = DeviceDetail.Said(now.message)) }
                    is Outcome.Done -> {
                        val song = now.value.track
                        val sounds = now.value.sounds
                        val detail = if (song == null) {
                            DeviceDetail.Said(text(R.string.device_idle))
                        } else {
                            DeviceDetail.Plays(named(song), paused = !sounds)
                        }
                        menu.update { it.copy(computerDetail = detail, computerSounds = it.computerSounds || sounds) }
                    }
                }
            }
            // Spotify is asked whether it lists Soloist, and whether it plays there.
            if (first.soloist) {
                viewModelScope.launch {
                    val answer = c.desktop.soloist()
                    val detail = when (answer) {
                        SoloistState.Unreachable -> R.string.soloist_unreachable
                        SoloistState.Missing -> R.string.soloist_missing
                        SoloistState.InUse -> R.string.in_use
                        SoloistState.Idle -> R.string.device_idle
                    }
                    menu.update {
                        it.copy(
                            soloistDetail = DeviceDetail.Said(text(detail)),
                            soloistChosen = it.soloistChosen || answer == SoloistState.InUse,
                        )
                    }
                }
            }
        }
    }

    /** The phone row: nothing while the phone sounds; else the computer's song is taken over when the computer
     *  sounds (as this menu last heard) or the phone has no song; else the phone's paused song goes on. With no
     *  computer paired the row only closes the menu. */
    fun phoneTapped() {
        val now = menu.value
        if (!now.paired || now.phoneSounds) return
        if (now.computerSounds || now.phoneTrack == null) c.desktop.takeFromDesktop() else c.playback.togglePhone()
    }

    /** The computer row: the phone's song moves there unless the computer sounds already or the phone has none. */
    fun computerTapped() {
        val now = menu.value
        if (!now.computerSounds && now.phoneTrack != null) c.desktop.sendToDesktop()
    }

    fun soloistTapped() {
        c.desktop.playOnSoloist(null)
    }

    /** The songs "Cast to" sends after the phone's song: the phone's queue, which is the page's list whenever the
     *  song was started from that page. */
    fun castList(): List<Track> = c.playback.state.value.queue.tracks

    private fun opened(): DeviceMenuState {
        val playing = c.playback.state.value
        val here = playing.phoneTrack
        val paired = c.desktop.link.value.paired
        return DeviceMenuState(
            paired = paired,
            phoneTrack = here,
            phoneDetail = if (here == null) DeviceDetail.Said(text(R.string.device_idle)) else DeviceDetail.Plays(named(here)),
            phoneSounds = here != null && playing.sounding,
            castable = here != null && c.deviceMenu.canCast(here),
            soloist = paired && here != null && here.source == Sources.SPOTIFY && c.deviceMenu.spotifyWebReady(),
        )
    }

    /** A song as the menu names it: its title, and its artist after a dot when it has one. */
    private fun named(song: Track): String = song.title + if (song.artist.isEmpty()) "" else " · " + song.artist
}
