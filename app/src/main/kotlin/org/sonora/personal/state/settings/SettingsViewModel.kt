package org.sonora.personal.state.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.data.Container
import org.sonora.personal.data.Pref
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.Sources
import org.sonora.personal.data.official.officialCore
import org.sonora.personal.data.scrobbleName
import org.sonora.personal.data.settings.about
import org.sonora.personal.data.settings.generalFacts

/** SETTING_TABS: the ids of the settings tabs, in the order of the strip. */
val SETTING_TABS: List<String> = listOf("general", "appearance", "lyrics", "playback")
/** SETTING_TAB_LABELS, same index. */
val SETTING_TAB_LABELS: List<Int> = listOf(
    R.string.settings_general, R.string.settings_appearance, R.string.lyrics, R.string.settings_playback,
)
/** SETTING_TAB_GLYPHS, same index: glyph kinds of glyphResource. */
val SETTING_TAB_GLYPHS: List<String> = listOf("settings", "album", "lyrics", "play")

/** The desktop's romanized lyrics: a song in one of these scripts shows each line's pronunciation in Latin
 *  letters under it, made on the phone. These are also the values stored in view/romanized_scripts. */
val SCRIPTS: List<String> = listOf("japanese", "chinese", "korean", "cyrillic", "greek", "arabic", "other")
/** SCRIPT_NAMES, same index. */
val SCRIPT_NAMES: List<Int> = listOf(
    R.string.script_japanese, R.string.script_chinese, R.string.script_korean, R.string.script_cyrillic,
    R.string.script_greek, R.string.script_arabic, R.string.script_other,
)

/** settingsTab: the tab shown. It lives with the activity, as the old field did, so the page opens again on the
 *  tab it was left on; it is not stored. */
class SettingsTabViewModel : ViewModel() {
    private val _tab = MutableStateFlow(SETTING_TABS[0])
    val tab: StateFlow<String> = _tab.asStateFlow()

    fun choose(tab: String) {
        _tab.value = tab
    }
}

/** What the General tab shows beside its rows that is not a preference of its own. */
@Immutable
data class GeneralFacts(
    /** The songs of the library whose source is "local". */
    val localSongs: Int = 0,
    /** scrobbleName of each linked scrobbling service, in Scrobbler.SERVICES order; null until first read. */
    val scrobblers: List<String>? = null,
    /** languageName(language()). */
    val language: String = "",
    /** The installed versionName, "" when unknown. */
    val version: String = "",
    /** Whether RECORD_AUDIO is granted. */
    val microphone: Boolean = false,
    /** While Android asks for the microphone the switch stands on, as the platform switch did after the tap. */
    val askingMicrophone: Boolean = false,
    /** The official core the app links, and what it answered when it was last asked. */
    val core: CoreFacts = CoreFacts(),
)

/** The official core as the About part shows it. */
@Immutable
data class CoreFacts(
    /** The commit of sonora-core the linked library was built from, "" when unknown. */
    val revision: String = "",
    /** Whether the core is being started and asked right now. */
    val asking: Boolean = false,
    /** The services the core named; null until it has answered. */
    val services: List<String>? = null,
    /** Why the core did not start, null when it did or was not asked. */
    val failure: String? = null,
)

/** The settings page while it is open: the facts the General tab shows, and every write the page makes. The
 *  switches read the preferences themselves (Pref.collect); everything they change goes through here. */
class SettingsViewModel(private val c: Container) : ViewModel() {
    private val facts = c.generalFacts

    private val _general = MutableStateFlow(
        GeneralFacts(
            language = c.strings.languageName(c.strings.language()),
            version = c.about.version(),
            microphone = facts.microphone.value,
            core = CoreFacts(revision = c.officialCore.revision),
        ),
    )
    val general: StateFlow<GeneralFacts> = _general.asStateFlow()

    private var reading: Job? = null

    init {
        viewModelScope.launch {
            c.library.all
                .map { state -> state.songs.count { it.source == Sources.LOCAL } }
                .distinctUntilChanged()
                .collect { count -> _general.update { it.copy(localSongs = count) } }
        }
        viewModelScope.launch {
            facts.microphone.collect { granted -> _general.update { it.copy(microphone = granted) } }
        }
        viewModelScope.launch {
            facts.askingMicrophone.collect { asking -> _general.update { it.copy(askingMicrophone = asking) } }
        }
        viewModelScope.launch {
            // A language pack installed or removed may name the chosen language otherwise.
            c.strings.revision.collect {
                _general.update { it.copy(language = c.strings.languageName(c.strings.language())) }
            }
        }
    }

    /** Reads again what the old page read on every redraw and that nothing announces: the linked scrobbling
     *  services, the language and the microphone permission. Called whenever the page comes on screen. */
    fun refresh() {
        facts.checkMicrophone()
        _general.update { it.copy(language = c.strings.languageName(c.strings.language())) }
        reading?.cancel()
        reading = viewModelScope.launch {
            val names = facts.linkedScrobblers().map { scrobbleName(it) }
            _general.update { it.copy(scrobblers = names) }
        }
    }

    fun <T : Any> set(pref: Pref<T>, value: T) {
        c.settings.set(pref, value)
    }

    /** setWaveLive(on): asks for the microphone first when turning on without it. */
    fun setWaveLive(on: Boolean) {
        facts.setWaveLive(on)
    }

    /** setLyricScale(value): stored clamped to 70..150, so at a limit a press changes nothing. */
    fun setLyricScale(value: Int) {
        c.settings.set(Prefs.LyricScale, value.coerceIn(70, 150))
    }

    /** Starts the official core if it is not running and asks which services it can sign in to. */
    fun askCore() {
        if (_general.value.core.asking) return
        _general.update { it.copy(core = it.core.copy(asking = true, failure = null)) }
        viewModelScope.launch {
            // A phone the library was not built for throws an Error, not an Exception.
            val answer = try {
                Result.success(c.officialCore.services())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Throwable) {
                Result.failure(failed)
            }
            _general.update { facts ->
                facts.copy(
                    core = facts.core.copy(
                        asking = false,
                        services = answer.getOrNull() ?: facts.core.services,
                        failure = answer.exceptionOrNull()?.let { it.message?.takeIf(String::isNotBlank) ?: it.javaClass.simpleName },
                    ),
                )
            }
        }
    }

    fun copyDiagnostics() {
        facts.copyDiagnostics()
    }
}
