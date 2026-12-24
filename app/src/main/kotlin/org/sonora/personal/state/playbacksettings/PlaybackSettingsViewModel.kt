package org.sonora.personal.state.playbacksettings

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.playbacksettings.TuningRepository
import org.sonora.personal.data.playbacksettings.tuning

/** QUALITIES: the stored values of view/stream_quality, in the order the chooser lists them. */
val QUALITIES: List<String> = listOf("hires", "lossless", "high", "normal", "low")

/** QUALITY_LABELS: the name of each entry of [QUALITIES]. */
val QUALITY_LABELS: List<Int> = listOf(
    R.string.quality_hires, R.string.quality_lossless, R.string.quality_high, R.string.quality_normal,
    R.string.quality_low,
)

/** FORMATS: the stored values of view/server_format; their names are formatNames() in the chooser. */
val FORMATS: List<String> = listOf("auto", "original", "mp3", "aac", "opus")

/** EQ_PRESETS: the name of each preset of Tuning, index = preset number. */
val EQ_PRESETS: List<Int> = listOf(
    R.string.eq_flat, R.string.eq_bass_boost, R.string.eq_bass_reducer, R.string.eq_treble_boost, R.string.eq_vocal,
    R.string.eq_rock, R.string.eq_pop, R.string.eq_jazz, R.string.eq_classical, R.string.eq_electronic,
    R.string.eq_acoustic, R.string.eq_loudness,
)

/** The minutes the sleep timer offers; 0 is "Off". */
val SLEEP_MINUTES: List<Int> = listOf(0, 15, 30, 45, 60, 90)

/** decibels(gain): a band's level as "+1.5 dB"; zero is always "+0.0 dB", never "-0.0 dB". */
fun decibels(gain: Float): String = String.format(Locale.ROOT, "%+.1f dB", if (gain == 0f) 0f else gain)

/** The name of a band: the hertz below 1000 ("31", "63", ... "500"), else the kilohertz with a k ("1k" ... "16k"). */
fun bandName(hz: Float): String = if (hz >= 1000) "${Math.round(hz / 1000)}k" else Math.round(hz).toString()

/** The minutes the sleep timer has left, rounded up and never 0 while it runs; 0 when no timer runs. */
fun sleepMinutesLeft(sleepAt: Long, now: Long): Long =
    if (sleepAt == 0L) 0L else maxOf(1L, (sleepAt - now + 59_999) / 60_000)

/** The name of the equalizer's setting: Off, Custom for a curve shaped by hand, else its preset. */
@StringRes
fun equalizerLabel(on: Boolean, preset: Int): Int = when {
    !on -> R.string.off
    preset < 0 -> R.string.equalizer_custom
    else -> EQ_PRESETS[preset]
}

/** Everything the rows of the Playback tab show. Sizes are already said as Offline.size says them. */
@Immutable
data class PlaybackSettingsState(
    val sleepAt: Long = 0L,
    val keepAwake: Boolean = false,
    /** Index in [QUALITIES] of what the row shows, floor 0. */
    val quality: Int = 1,
    /** The format row is shown only while Jellyfin or Subsonic is signed in. */
    val formatShown: Boolean = false,
    /** Index in [FORMATS], floor 0. */
    val format: Int = 0,
    /** The equalizer row is shown only on a phone that has the effect. */
    val equalizerShown: Boolean = false,
    @StringRes val equalizer: Int = R.string.off,
    val showVideo: Boolean = true,
    val sponsorBlock: Boolean = false,
    val downloaded: String = "",
    val downloadWifi: Boolean = false,
    /** The chosen cache size, said, and the sizes the chooser offers with the index of the chosen one. */
    val cacheLimit: String = "",
    val cacheLimits: List<String> = emptyList(),
    val cacheLimitIndex: Int = 0,
    /** What the cache takes up, said; empty until it was read. */
    val cached: String = "",
    /** Counts the old showRows() of the tab: each one makes the rows be drawn again, so the sleep row works its
     *  minutes out anew even when nothing else changed. */
    val redraws: Int = 0,
)

/** The equalizer dialog while it is open: its switch, its ten gains and the preset they spell (-1 = Custom).
 *  Every change is stored and heard at once, so there is nothing to keep back for a cancel. */
@Immutable
data class EqualizerState(val on: Boolean, val gains: List<Float>, val preset: Int)

/** The rows of the Playback tab (main-4 §1.13) and its choosers (§1.13.1-§1.13.4, main-2 §1.14). */
class PlaybackSettingsViewModel(private val c: Container) : ViewModel() {
    private val tuning: TuningRepository = c.tuning
    private val _state = MutableStateFlow(PlaybackSettingsState(equalizerShown = tuning.available))
    val state: StateFlow<PlaybackSettingsState> = _state.asStateFlow()

    private val _equalizer = MutableStateFlow<EqualizerState?>(null)
    /** Not null while the equalizer dialog is open. */
    val equalizer: StateFlow<EqualizerState?> = _equalizer.asStateFlow()

    /** Tuning.BANDS and Tuning.RANGE, for the dialog's band rows. */
    val bands: List<Float> get() = tuning.bands
    val range: Float get() = tuning.range

    init {
        val settings = c.settings
        viewModelScope.launch {
            c.playback.state.collect { now -> _state.update { it.copy(sleepAt = now.sleepAt) } }
        }
        viewModelScope.launch {
            settings.flow(Prefs.KeepAwake).collect { on -> _state.update { it.copy(keepAwake = on) } }
        }
        viewModelScope.launch {
            // The stored value is only the signal: the row shows what the engine makes of it.
            settings.flow(Prefs.StreamQuality).collect {
                val shown = QUALITIES.indexOf(tuning.quality()).coerceAtLeast(0)
                _state.update { it.copy(quality = shown) }
            }
        }
        viewModelScope.launch {
            settings.flow(Prefs.ServerFormat).collect {
                val shown = FORMATS.indexOf(tuning.serverFormat()).coerceAtLeast(0)
                _state.update { it.copy(format = shown) }
            }
        }
        viewModelScope.launch {
            // A server signing in or out is told through the services; whether it is signed in is asked again.
            c.accounts.services.collect {
                val shown = tuning.serverSignedIn()
                _state.update { it.copy(formatShown = shown) }
            }
        }
        if (tuning.available) {
            viewModelScope.launch {
                // Tuning.set writes both keys; the row follows them, whoever wrote them.
                combine(settings.flow(Prefs.EqOn), settings.flow(Prefs.EqGains)) { _, _ -> Unit }.collect {
                    val label = equalizerLabel(tuning.on(), tuning.presetOf(tuning.gains()))
                    _state.update { it.copy(equalizer = label) }
                }
            }
        }
        viewModelScope.launch {
            settings.flow(Prefs.ShowVideo).collect { on -> _state.update { it.copy(showVideo = on) } }
        }
        viewModelScope.launch {
            settings.flow(Prefs.Sponsorblock).collect { on -> _state.update { it.copy(sponsorBlock = on) } }
        }
        viewModelScope.launch {
            c.downloads.state.collect { kept ->
                val said = c.downloads.size(kept.bytes)
                _state.update { it.copy(downloaded = said) }
            }
        }
        viewModelScope.launch {
            settings.flow(Prefs.DownloadWifi).collect { on -> _state.update { it.copy(downloadWifi = on) } }
        }
        viewModelScope.launch {
            settings.flow(Prefs.CacheLimit).collect {
                val limits = tuning.cacheLimits
                val chosen = tuning.cacheLimit()
                val labels = limits.map { c.downloads.size(it * 1048576L) }
                // The old chooser started at the first size and moved to the one equal to the limit.
                val at = limits.indexOf(chosen).coerceAtLeast(0)
                _state.update {
                    it.copy(cacheLimit = c.downloads.size(chosen * 1048576L), cacheLimits = labels, cacheLimitIndex = at)
                }
            }
        }
        viewModelScope.launch {
            tuning.cached.collect { bytes ->
                val said = if (bytes == null) "" else c.downloads.size(bytes)
                _state.update { it.copy(cached = said) }
            }
        }
    }

    /** The tab was drawn: the old page read the cache's size, and which servers are signed in, each time it drew
     *  its rows (showRows), which it did on opening and after each chooser of the tab. */
    fun shown() {
        tuning.readCached()
        val signedIn = tuning.serverSignedIn()
        _state.update { it.copy(formatShown = signedIn, redraws = it.redraws + 1) }
    }

    /** chooseSleep's pick: a timer needs a song on the phone; Off always works. */
    fun sleep(minutes: Int) {
        if (minutes > 0 && c.playback.state.value.phoneTrack == null) {
            c.messages.toast(R.string.sleep_nothing)
            return
        }
        c.playback.sleep(minutes)
        shown()
    }

    fun setKeepAwake(on: Boolean) = c.settings.set(Prefs.KeepAwake, on)

    fun setQuality(which: Int) {
        c.settings.set(Prefs.StreamQuality, QUALITIES[which])
        shown()
    }

    fun setFormat(which: Int) {
        c.settings.set(Prefs.ServerFormat, FORMATS[which])
        shown()
    }

    /** The video switch: stored, then the player told to load the picture or drop it. The video panel follows
     *  the stored value by itself (the old showVideo()). */
    fun setShowVideo(on: Boolean) {
        c.settings.set(Prefs.ShowVideo, on)
        c.playback.videoMode()
    }

    fun setSponsorBlock(on: Boolean) = c.settings.set(Prefs.Sponsorblock, on)

    fun setDownloadWifi(on: Boolean) = c.settings.set(Prefs.DownloadWifi, on)

    fun setCacheLimit(which: Int) {
        c.settings.set(Prefs.CacheLimit, tuning.cacheLimits[which])
        shown()
    }

    fun clearCache() = tuning.clearCache()

    /** chooseEqualizer: the dialog starts from what is stored. */
    fun openEqualizer() {
        val gains = tuning.gains()
        _equalizer.value = EqualizerState(tuning.on(), gains, tuning.presetOf(gains))
    }

    /** The dialog's dismiss drew the tab again, as the old one's did. */
    fun closeEqualizer() {
        _equalizer.value = null
        shown()
    }

    fun setEqualizerOn(on: Boolean) {
        val now = _equalizer.value ?: return
        _equalizer.value = now.copy(on = on)
        tuning.set(on, now.gains)
    }

    /** A band moved by the listener to a step of the slider (0..48, half a decibel each): stored and heard. */
    fun setBand(band: Int, step: Int) {
        val now = _equalizer.value ?: return
        val gain = step / 2f - tuning.range
        if (now.gains[band] == gain) return
        val gains = now.gains.toMutableList().also { it[band] = gain }.toList()
        _equalizer.value = now.copy(gains = gains, preset = tuning.presetOf(gains))
        tuning.set(now.on, gains)
    }

    /** A preset picked: every band takes its gain, then one Tuning.set. */
    fun pickPreset(which: Int) {
        val now = _equalizer.value ?: return
        val gains = tuning.preset(which)
        _equalizer.value = now.copy(gains = gains, preset = tuning.presetOf(gains))
        tuning.set(now.on, gains)
    }
}
