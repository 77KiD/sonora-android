package org.sonora.personal.state.casting

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.UiText
import org.sonora.personal.data.casting.CastDevice
import org.sonora.personal.data.casting.RemoteNow
import org.sonora.personal.data.casting.RemotePlayer
import org.sonora.personal.data.casting.SpotifyDevice
import org.sonora.personal.data.casting.SpotifyDevices
import org.sonora.personal.data.casting.cast
import org.sonora.personal.data.casting.remotePlayers
import org.sonora.personal.data.casting.spotifyDevices
import org.sonora.personal.data.text

/** How often the Jellyfin remote reads again what the player plays, and how long after a command it looks. */
private const val REMOTE_REFRESH_MS = 5000L
private const val REMOTE_AFTER_KEY_MS = 900L

/** How often the Cast picker looks at the devices found so far. */
private const val CAST_POLL_MS = 1500L

/** How often the Cast controls read the device again, and how long after a key they look. */
private const val CAST_REFRESH_MS = 2000L
private const val CAST_AFTER_KEY_MS = 700L

/** Where pickPlayer stands. Loading and Sending show no dialog: the status line, then a toast, say what happens. */
@Immutable
sealed interface PickPlayerStep {
    data object Loading : PickPlayerStep
    data class Choosing(val players: List<RemotePlayer>) : PickPlayerStep
    data object Sending : PickPlayerStep
    /** remotePanel(player): the remote control of one player, with what it plays as last read. */
    data class Remote(val id: String, val name: String, val now: RemoteNow) : PickPlayerStep
    data object Closed : PickPlayerStep
}

/** pickPlayer(play) and remotePanel(player), main-2 §1.11. [track] == null: "Control another device", picking a
 *  player only opens its remote. Otherwise the song and the Jellyfin songs after it in [list] go to the player. */
class PickPlayerViewModel(private val c: Container, private val track: Track?, private val list: List<Track>) :
    ViewModel() {
    private val repository = c.remotePlayers
    private val loadingLine = text(R.string.loading)
    private val _step = MutableStateFlow<PickPlayerStep>(PickPlayerStep.Loading)
    val step: StateFlow<PickPlayerStep> = _step.asStateFlow()
    private var refreshing: Job? = null

    /** The dialog's title: R.string.remote_players to steer a player, R.string.remote_play_on to send a song. */
    val title: Int = if (track == null) R.string.remote_players else R.string.remote_play_on

    init {
        c.messages.notice(loadingLine)
        viewModelScope.launch {
            val all = try {
                repository.players()
            } catch (e: CancellationException) {
                // A request given up takes its line with it, unless another said something since.
                if (c.messages.notice.value == loadingLine) c.messages.notice(null)
                throw e
            }
            // The answer clears the status line whatever it shows, as the old answer did.
            c.messages.notice(null)
            _step.value = when {
                all == null -> {
                    c.messages.toast(R.string.server_failed)
                    PickPlayerStep.Closed
                }
                all.isEmpty() -> {
                    c.messages.toast(R.string.remote_none)
                    PickPlayerStep.Closed
                }
                else -> PickPlayerStep.Choosing(all)
            }
        }
    }

    /** The list was put away without a pick. A pick calls this first, then [pick]. */
    fun closeList() {
        _step.update { if (it is PickPlayerStep.Choosing) PickPlayerStep.Closed else it }
    }

    fun pick(player: RemotePlayer) {
        val song = track
        if (song == null) {
            openRemote(player)
            return
        }
        _step.value = PickPlayerStep.Sending
        viewModelScope.launch {
            // The repository says how it went; the remote opens only when the player took the songs.
            if (repository.playOn(player, song, list)) openRemote(player)
            else _step.value = PickPlayerStep.Closed
        }
    }

    private fun openRemote(player: RemotePlayer) {
        _step.value = PickPlayerStep.Remote(player.id, player.name, player.now)
        refreshing?.cancel()
        refreshing = viewModelScope.launch {
            while (true) {
                delay(REMOTE_REFRESH_MS)
                // The next look is due five seconds after this one starts, however long the server takes to answer.
                launch { refresh(player.id) }
            }
        }
    }

    /** One of RemoteCommand. A command the server took is followed by a look at the player a moment later. */
    fun command(command: String) {
        val remote = _step.value as? PickPlayerStep.Remote ?: return
        viewModelScope.launch {
            if (repository.command(remote.id, command)) {
                delay(REMOTE_AFTER_KEY_MS)
                refresh(remote.id)
            }
        }
    }

    /** Reads the players again; the one with this id updates the panel. A failure changes nothing. */
    private suspend fun refresh(id: String) {
        val all = repository.players(quiet = true) ?: return
        for (player in all) {
            if (player.id != id) continue
            _step.update { if (it is PickPlayerStep.Remote && it.id == id) it.copy(now = player.now) else it }
        }
    }

    fun closeRemote() {
        refreshing?.cancel()
        _step.value = PickPlayerStep.Closed
    }
}

/** The Cast device picker as it is drawn: the status line and the devices found. [busy] = connecting. */
@Immutable
data class CastPicker(val status: UiText, val devices: List<CastDevice>, val busy: Boolean)

/** Where cast(track) stands. Waiting shows nothing: a connection under way after the picker was put away, or the
 *  line being sent (the status line says so). Sent: the device took the line, the controls open. */
@Immutable
sealed interface CastToStep {
    data class Picking(val picker: CastPicker) : CastToStep
    data object Waiting : CastToStep
    data object Sent : CastToStep
    data object Closed : CastToStep
}

/** cast(track) and castSend(track), main-2 §1.12. */
class CastToViewModel(c: Container, private val track: Track, private val list: List<Track>) : ViewModel() {
    private val cast = c.cast
    private val _step = MutableStateFlow<CastToStep>(CastToStep.Waiting)
    val step: StateFlow<CastToStep> = _step.asStateFlow()
    private var polling: Job? = null
    /** Whether a connection was asked for and has not answered yet, picker shown or not. */
    private var connecting = false

    init {
        when {
            !cast.begin() -> {
                c.messages.toast(R.string.cast_unavailable)
                _step.value = CastToStep.Closed
            }
            cast.connected() -> {
                cast.end()
                send()
            }
            else -> {
                _step.value = CastToStep.Picking(CastPicker(text(R.string.cast_looking), emptyList(), busy = false))
                // Devices turn up a few at a time, so the list is drawn again whenever it has changed.
                polling = viewModelScope.launch {
                    while (true) {
                        val found = cast.devices()
                        _step.update { now ->
                            val picker = (now as? CastToStep.Picking)?.picker
                            if (picker == null || picker.busy || picker.devices.map { it.id } == found.map { it.id }) now
                            else CastToStep.Picking(picker.copy(devices = found))
                        }
                        delay(CAST_POLL_MS)
                    }
                }
            }
        }
    }

    fun connect(device: CastDevice) {
        val picker = (_step.value as? CastToStep.Picking)?.picker ?: return
        if (picker.busy) return
        connecting = true
        _step.value = CastToStep.Picking(picker.copy(status = text(R.string.cast_connecting, device.name), busy = true))
        viewModelScope.launch {
            val ready = cast.connect(device)
            connecting = false
            if (ready) {
                if (_step.value is CastToStep.Picking) stopLooking()
                send()
                return@launch
            }
            _step.update { now ->
                if (now is CastToStep.Picking) {
                    CastToStep.Picking(now.picker.copy(status = text(R.string.cast_failed), busy = false))
                } else {
                    // The picker was put away while it connected: nothing is left to show.
                    CastToStep.Closed
                }
            }
        }
    }

    /** The picker was put away (Cancel, back, a touch outside). A connection under way still leads to the song. */
    fun closePicker() {
        if (_step.value !is CastToStep.Picking) return
        stopLooking()
        _step.value = if (connecting) CastToStep.Waiting else CastToStep.Closed
    }

    private fun stopLooking() {
        polling?.cancel()
        cast.end()
    }

    private fun send() {
        _step.value = CastToStep.Waiting
        viewModelScope.launch {
            _step.value = if (cast.send(track, list)) CastToStep.Sent else CastToStep.Closed
        }
    }

    override fun onCleared() {
        // Putting the picker away in any way stops the looking.
        if (_step.value is CastToStep.Picking) cast.end()
    }
}

/** castPanel(): the connected device's name and what it plays. */
@Immutable
sealed interface CastControlsStep {
    data class Showing(val device: String, val now: RemoteNow) : CastControlsStep
    data object Closed : CastControlsStep
}

/** castPanel(), main-2 §1.12: the keys that steer the Cast device, with what it plays above them. */
class CastControlsViewModel(c: Container) : ViewModel() {
    private val cast = c.cast
    private val _step = MutableStateFlow<CastControlsStep>(CastControlsStep.Closed)
    val step: StateFlow<CastControlsStep> = _step.asStateFlow()

    init {
        if (!cast.connected()) {
            c.messages.toast(R.string.cast_failed)
        } else {
            _step.value = CastControlsStep.Showing(cast.device(), cast.now())
            viewModelScope.launch {
                while (true) {
                    delay(CAST_REFRESH_MS)
                    // A device that went away takes its controls with it.
                    if (!cast.connected()) {
                        _step.value = CastControlsStep.Closed
                        break
                    }
                    show()
                }
            }
        }
    }

    private fun show() {
        _step.update { if (it is CastControlsStep.Showing) it.copy(now = cast.now()) else it }
    }

    private fun press(action: () -> Unit) {
        action()
        viewModelScope.launch {
            delay(CAST_AFTER_KEY_MS)
            show()
        }
    }

    fun previous() = press(cast::previous)
    fun toggle() = press(cast::toggle)
    fun next() = press(cast::next)
    fun quieter() = press { cast.volume(-5) }
    fun louder() = press { cast.volume(5) }

    fun stop() {
        cast.stop()
        _step.value = CastControlsStep.Closed
    }

    fun close() {
        _step.value = CastControlsStep.Closed
    }
}

/** spotifyDevices(): the waiting dialog's message, then the devices. */
@Immutable
sealed interface SpotifyDevicesStep {
    data class Waiting(val message: UiText) : SpotifyDevicesStep
    data class Listed(val found: SpotifyDevices) : SpotifyDevicesStep
}

/** spotifyDevices(), main-2 §1.17: the places Spotify can play on just now. */
class SpotifyDevicesViewModel(private val c: Container) : ViewModel() {
    private val repository = c.spotifyDevices
    private val _step = MutableStateFlow<SpotifyDevicesStep>(SpotifyDevicesStep.Waiting(text(R.string.loading)))
    val step: StateFlow<SpotifyDevicesStep> = _step.asStateFlow()

    init {
        viewModelScope.launch {
            val found = repository.devices()
            // Nothing found, or no answer: the waiting dialog says so and stays open.
            _step.value = when {
                found == null -> SpotifyDevicesStep.Waiting(text(R.string.spotify_devices_failed))
                found.none -> SpotifyDevicesStep.Waiting(text(R.string.spotify_devices_none))
                else -> SpotifyDevicesStep.Listed(found)
            }
        }
    }

    /** A device was tapped (the dialog is already put away). Soloist takes the phone's Spotify queue; the device in
     *  use is left as it is; any other takes the music over. */
    fun pick(device: SpotifyDevice) {
        when {
            device.soloist -> c.desktop.playOnSoloist(device.id)
            device.active -> {}
            else -> repository.transfer(device.id)
        }
    }

    fun volume(device: SpotifyDevice, percent: Int) = repository.volume(device.id, percent)
}
