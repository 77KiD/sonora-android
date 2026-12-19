package org.sonora.personal.state.lyrics

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.LYRIC_SERVICES
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.lyrics.LyricsResult
import org.sonora.personal.data.lyrics.lyrics
import java.util.Locale

/** What the lyrics view shows. */
@Immutable
sealed interface LyricsState {
    /** Nothing was asked for yet. */
    data object Idle : LyricsState

    /** lyricMessage(int): one centred note (loading, none found, cannot load) for the song [key]. */
    data class Message(val key: String, @param:StringRes val text: Int) : LyricsState

    /** showLyricLines(result) for the song [key]. [shown] counts the times lines were drawn, so that lines drawn
     *  again (after a setting changed) start afresh even when they are the same; [still] = the phone's
     *  animations are off, read as the lines were drawn. */
    data class Shown(val key: String, val result: LyricsResult, val shown: Int, val still: Boolean) : LyricsState
}

/** The lyrics of the song shown in the full screen player. It lives as long as the window, as the old fields did:
 *  lyrics read before show at once, and the place untimed lyrics were read to is offered to the next player. */
class LyricsViewModel(private val c: Container) : ViewModel() {
    private val repository = c.lyrics

    private val _state = MutableStateFlow<LyricsState>(LyricsState.Idle)
    val state: StateFlow<LyricsState> = _state.asStateFlow()

    /** How many places want the lyrics followed now (the player while it is open, the lyrics view). */
    private val watchers = MutableStateFlow(0)

    /** The window's locale, which decides Traditional characters while nothing is stored for them. */
    private val locale = MutableStateFlow(Locale.getDefault())

    /** lyricLeftKey, lyricLeft: the song whose untimed lyrics were scrolled, and how far, as a part of their
     *  height. */
    private var leftKey = ""
    private var left = 0f

    private var drawn = 0

    init {
        viewModelScope.launch {
            watchers.map { it > 0 }.distinctUntilChanged().collectLatest { on ->
                // With no player the lyrics stay as they are; a lookup under way runs on in the repository and is
                // held for the next time.
                if (!on) return@collectLatest
                // A new song, a setting that shapes the lyrics, another language: read them again. With no song
                // nothing is cleared.
                combine(
                    c.playback.state.map { it.track }.filterNotNull().distinctUntilChangedBy { it.key() },
                    repository.revision,
                    locale,
                ) { track, _, where -> track to where }
                    .collectLatest { (track, where) -> load(track, where) }
            }
        }
    }

    /** Follows the song shown until the caller is cancelled. [where] is the window's locale. */
    suspend fun watch(where: Locale) {
        locale.value = where
        watchers.update { it + 1 }
        try {
            awaitCancellation()
        } finally {
            watchers.update { it - 1 }
        }
    }

    /** loadLyrics(track): held lyrics at once; else "Loading lyrics…" and the lookup; a station has none. An
     *  answer for a song no longer shown is dropped: this coroutine was cancelled by the next song. */
    private suspend fun load(track: Track, where: Locale) {
        val key = track.key()
        val held = repository.held(track, where)
        if (held != null) {
            Log.i("Sonora", "lyrics shown again, not read again")
            show(key, held)
            return
        }
        _state.value = LyricsState.Message(key, R.string.lyrics_loading)
        if (track.source == "radio") {
            _state.value = LyricsState.Message(key, R.string.lyrics_not_found)
            return
        }
        show(key, repository.load(track, where))
    }

    private fun show(key: String, result: LyricsResult?) {
        // The same lyrics already on screen stay as they are, with the place they keep, as when the player opens
        // again on the song it showed.
        val now = _state.value
        if (result != null && now is LyricsState.Shown && now.key == key && now.result === result) return
        _state.value = when {
            result == null -> LyricsState.Message(key, R.string.lyrics_failed)
            result.lines.isEmpty() -> LyricsState.Message(key, R.string.lyrics_not_found)
            else -> {
                val karaoke = result.synced && c.settings.get(Prefs.KaraokeLyrics)
                val worded = if (karaoke) result.lines.count { it.words != null } else 0
                Log.i(
                    "Sonora",
                    "lyrics shown: " + result.lines.size + " lines, " +
                        if (result.synced) "timed, $worded word by word" else "not timed, rolled with the song",
                )
                LyricsState.Shown(key, result, ++drawn, repository.animationsOff())
            }
        }
    }

    /** seekNow(start): a timed line plays from its start when tapped. */
    fun seek(positionMs: Long) = c.playback.seekTo(positionMs)

    /** clearPlayer's half for the lyrics: where untimed lyrics of [key] were read to ([key] "" = nothing kept). */
    fun leave(key: String, part: Float) {
        leftKey = key
        left = part
    }

    /** The place kept for [key]'s untimed lyrics, or 0. Offered once: whatever the answer, it is forgotten. */
    fun takeLeft(key: String): Float {
        val part = if (key.isNotEmpty() && key == leftKey && left > 0) left else 0f
        leftKey = ""
        return part
    }

    /** The lyric services left on, as indexes of LYRIC_SERVICES. */
    fun servicesOn(): Set<Int> {
        val on = repository.services()
        return LYRIC_SERVICES.indices.filter { LYRIC_SERVICES[it] in on }.toSet()
    }

    /** chooseLyricServices' Save: the picked indexes of LYRIC_SERVICES. */
    fun saveServices(picked: Set<Int>) = repository.setServices(picked.map { LYRIC_SERVICES[it] }.toSet())
}
