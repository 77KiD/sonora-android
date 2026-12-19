package org.sonora.personal.state.nowplaying

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.sonora.personal.data.Container
import org.sonora.personal.data.PlayerMode
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.nowplaying.CoverLook
import org.sonora.personal.data.nowplaying.playerLook

/** The cover view puts its controls away five seconds after they were last used. */
private const val IDLE_MS = 5000L

/** The full screen player while it is open: which of the three views it shows, whether the cover view has put
 *  its controls away, the colours taken from the cover and whether the wave follows the sound. It lives as long
 *  as the player is open, so a new player starts white, with its controls up, as buildPlayer did. */
class NowPlayingViewModel(private val c: Container) : ViewModel() {
    private val looks = c.playerLook

    /** wideMode(): the view shown, from view/wide_mode. */
    val mode: StateFlow<PlayerMode> = c.settings.flow(Prefs.WideMode)
        .map { PlayerMode.of(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PlayerMode.of(c.settings.get(Prefs.WideMode)))

    private val _look = MutableStateFlow(CoverLook.Plain)

    /** accent and the blurred cover: white and none until the cover of the song shown has answered. */
    val look: StateFlow<CoverLook> = _look.asStateFlow()

    private val _hidden = MutableStateFlow(false)

    /** wideHidden: whether the cover view has put its controls away. */
    val hidden: StateFlow<Boolean> = _hidden.asStateFlow()

    /** waveLive(), read again whenever the live setting changes. */
    val waveLive: StateFlow<Boolean> = c.settings.flow(Prefs.WaveLive)
        .map { looks.waveLive() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, looks.waveLive())

    /** The pending wideIdle. */
    private var idle: Job? = null

    init {
        // A new song: its cover gives the colours. With no song nothing is cleared, and an answer for a song
        // that is no longer shown is dropped, its work cancelled.
        viewModelScope.launch {
            c.playback.state
                .map { it.track }
                .filterNotNull()
                .distinctUntilChangedBy { it.key() }
                .collectLatest { track ->
                    val painted = looks.look(track) ?: return@collectLatest
                    _look.value = painted
                }
        }
    }

    /** The view switch: the choice is stored, and the player follows the stored value. */
    fun choose(mode: PlayerMode) {
        c.settings.set(Prefs.WideMode, mode.stored)
    }

    /** awaitIdle(): (re)starts the five seconds, in the cover view only and only with the setting on. */
    fun awaitIdle() {
        idle?.cancel()
        idle = null
        if (PlayerMode.of(c.settings.get(Prefs.WideMode)) != PlayerMode.Cover || !c.settings.get(Prefs.IdleHide)) return
        idle = viewModelScope.launch {
            delay(IDLE_MS)
            idle = null
            setIdle(true)
        }
    }

    /** setWideIdle(idle, asked). The timer puts the controls away only while a song plays; a tap ([asked]) puts
     *  them away even with the song paused. Controls that are up start the five seconds again. */
    fun setIdle(idle: Boolean, asked: Boolean = false) {
        this.idle?.cancel()
        this.idle = null
        val cover = PlayerMode.of(c.settings.get(Prefs.WideMode)) == PlayerMode.Cover
        val hide = idle && cover && (asked || c.playback.state.value.playing)
        _hidden.value = hide
        if (!hide) awaitIdle()
    }

    /** A finger came down anywhere on the player: using the controls keeps them up. */
    fun touched() {
        if (!_hidden.value) awaitIdle()
    }

    /** A tap on what nothing else took (the picture, the background, the title): in the cover view it puts the
     *  controls away or brings them back; in the other two views it does nothing. */
    fun tapped() {
        if (PlayerMode.of(c.settings.get(Prefs.WideMode)) == PlayerMode.Cover) setIdle(!_hidden.value, asked = true)
    }
}
