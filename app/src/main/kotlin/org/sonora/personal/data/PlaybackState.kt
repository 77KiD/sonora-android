package org.sonora.personal.data

import android.os.SystemClock
import androidx.compose.runtime.Immutable
import org.sonora.personal.Track

/** WIDE_MODES: what the full screen player shows, as stored in view/wide_mode. */
enum class PlayerMode(val stored: String) {
    Cover("cover"), Lyrics("lyrics"), Queue("queue");
    companion object {
        /** wideMode(): anything else counts as Queue. */
        fun of(stored: String): PlayerMode = entries.firstOrNull { it.stored == stored } ?: Queue
    }
}

@Immutable
data class QueueState(
    val tracks: List<Track> = emptyList(),    // PlaybackService.queue()
    val index: Int = -1,                      // PlaybackService.index()
    val played: List<Int> = emptyList(),      // PlaybackService.played()
)

/** Everything the interface shows about what plays, except the running time. One instance is shared by the whole UI. */
@Immutable
data class PlaybackState(
    val track: Track? = null,          // nowTrack(): the paired computer's song while following, else PlaybackService.current
    val playing: Boolean = false,      // nowPlays()
    val loading: Boolean = false,      // nowLoading(): never true while following
    val shuffle: Boolean = false,      // nowShuffle()
    val repeat: Int = 0,               // nowRepeat(): 0 off, 1 all, 2 one
    val preview: Boolean = false,      // PlaybackService.preview && WebAccount.is(track.source): the 30 s preview mark of the bars
    val favorite: Boolean = false,     // of track: the library's answer, or the computer's while following
    val following: Boolean = false,    // following(): the song shown is the computer's and the phone is silent
    val computer: String = "",         // the paired computer's name while following (for R.string.desktop_playing_there)
    val phoneTrack: Track? = null,     // PlaybackService.current whatever is shown
    val sounding: Boolean = false,     // sounding(): the phone has a song that plays or loads
    val sleepAt: Long = 0L,            // PlaybackService.sleepAt
    val queue: QueueState = QueueState(),   // the phone's queue; shown as it is while following too
    val video: Boolean = false,        // PlaybackService.playerView() != null: there is a YouTube picture to show
    val phoneShuffle: Boolean = false, // PlaybackService.shuffle whatever is shown: the queue's label (drawQueue)
)

/** The running time, on its own flow so that a tick recomposes only what shows time. */
@Immutable
data class PlaybackProgress(
    val positionMs: Long = 0L,         // nowPosition() when it was read
    val durationMs: Long = 0L,         // nowDuration()
    val at: Long = 0L,                 // SystemClock.elapsedRealtime() of that reading (the old lastPositionAt)
    val running: Boolean = false,      // the time moves: playing and not loading
) {
    /** The position now: runs on between readings, capped at the duration when that is known. */
    fun now(clock: Long = SystemClock.elapsedRealtime()): Long =
        if (!running) positionMs
        else (positionMs + (clock - at)).let { if (durationMs > 0) it.coerceAtMost(durationMs) else it }
}
