package org.sonora.personal.data.playback

import android.os.SystemClock
import android.view.View
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.sonora.personal.AutoService
import org.sonora.personal.PlaybackService
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.WebAccount
import org.sonora.personal.data.Container
import org.sonora.personal.data.PlaybackProgress
import org.sonora.personal.data.PlaybackRepository
import org.sonora.personal.data.PlaybackState
import org.sonora.personal.data.QueueState
import org.sonora.personal.data.Sources
import org.sonora.personal.data.UiAware

/** What plays, for the whole interface: the phone's own player as the service says it, with the paired
 *  computer's song laid over it while the phone is silent (the old `now*` accessors, `updatePlayer`'s reading,
 *  `control`, `seekNow`, `toggleFavoriteNow` and every direct call to the playback service). The window says
 *  when it comes and goes; nothing here knows a screen. Called on the main thread. */
internal class EnginePlaybackRepository(private val c: Container) : PlaybackRepository, UiAware {
    private val shown = MutableStateFlow(PlaybackState())
    private val time = MutableStateFlow(PlaybackProgress())
    private val begun = AtomicBoolean()

    private val watch = ServiceWatch(c, ::publish)
    private val follow = DesktopFollow(c, watch, ::publish)

    // The phone's time as it was last reported and when: the service says it every half second, and a reading
    // in between must not pull the running time back to what was said before.
    private var lastPosition = -1L
    private var lastPositionAt = 0L
    private var lastRunning = false

    override val state: StateFlow<PlaybackState>
        get() {
            begin()
            return shown
        }

    override val progress: StateFlow<PlaybackProgress>
        get() {
            begin()
            return time
        }

    override fun play(tracks: List<Track>, index: Int) = PlaybackService.play(c.app, tracks, index)

    override fun radio(seed: Track, fallback: List<Track>) = PlaybackService.radio(c.app, seed, fallback)

    override fun enqueue(track: Track) = PlaybackService.enqueue(c.app, track)

    override fun playQueued(track: Track, index: Int): Boolean {
        if (track.source == Sources.SPOTIFY && !c.accounts.signedIn(Sources.SPOTIFY)) {
            c.messages.toast(R.string.login)
            return false
        }
        // A row outlives the queue it was drawn from, which may have grown since: the song is looked up in the
        // queue as it stands.
        val live = PlaybackService.queue()
        val key = track.key()
        var to = if (index >= 0 && index < live.size && live[index].key() == key) index else -1
        if (to < 0) to = live.indexOfFirst { it.key() == key }
        if (to < 0) return false
        PlaybackService.play(c.app, live, to)
        return true
    }

    override fun toggle() = follow.control("toggle")

    override fun next() = follow.control("next")

    override fun previous() = follow.control("previous")

    override fun toggleShuffle() = follow.control("shuffle")

    override fun setShuffle(on: Boolean) {
        PlaybackService.shuffle = on
    }

    override fun cycleRepeat() = follow.control("repeat")

    override fun seekTo(positionMs: Long) {
        if (follow.seek(positionMs)) return
        PlaybackService.seek(positionMs)
        // The service takes the seek in a moment and says so in a moment more. Where it will then stand is shown
        // at once, so the time does not fall back to the old place in between. A seek the service will not take
        // (nothing loaded, or a song still loading) moves nothing here either.
        if (PlaybackService.active == null || PlaybackService.current == null || PlaybackService.loading) return
        val length = PlaybackService.duration
        var to = max(0L, positionMs)
        if (length > 0) to = min(length, to)
        val running = PlaybackService.playing
        lastPosition = to
        lastPositionAt = SystemClock.elapsedRealtime()
        lastRunning = running
        time.value = PlaybackProgress(to, length, lastPositionAt, running)
    }

    override fun toggleFavorite() {
        if (follow.like()) return
        val track = PlaybackService.current ?: return
        c.library.toggleFavorite(track)
        publish()
    }

    override fun stop() = PlaybackService.command(c.app, "stop")

    override fun pausePhone() {
        if (PlaybackService.playing || PlaybackService.loading) PlaybackService.command(c.app, "pause")
    }

    override fun togglePhone() = PlaybackService.command(c.app, "toggle")

    override fun holding(track: Track): Boolean = PlaybackService.holding(track)

    override fun sleep(minutes: Int) {
        PlaybackService.sleep(minutes)
        // The service sets the time on its own turn of the main thread and sends no word of it: it is read again
        // a moment later.
        c.scopes.app.launch {
            delay(SLEEP_READ_AFTER)
            publish()
        }
    }

    override fun playSearch(query: String) = AutoService.playSearch(c.app, query)

    override fun videoView(): View? = PlaybackService.playerView()

    override fun videoSeen(seen: Boolean) {
        // The player may have been made after Sonora came back on screen, so it hears both facts again.
        PlaybackService.playerAway(!watch.front)
        PlaybackService.playerSeen(seen)
    }

    override fun videoMode() {
        PlaybackService.videoMode()
        // The picture may have come or gone with the change: whether there is one is read again at once.
        publish()
    }

    override fun uiCreated() {
        begin()
        watch.created()
    }

    override fun uiStarted() {
        begin()
        watch.started()
        publish()
    }

    override fun uiResumed() {
        begin()
        // As the old onResume: the computer is asked for before the Spotify retry and the player hear of it.
        watch.resumed { follow.awaitDesktop() }
        publish()
    }

    override fun uiPaused() {
        // As the old onPause: the computer is let go before the player hears that the window left.
        watch.paused { follow.leaveDesktop() }
    }

    override fun uiStopped() = watch.stopped()

    override fun uiDestroyed() {
        if (watch.destroyed()) {
            follow.forget()
            publish()
        }
    }

    /** Reads what plays for the first time and follows from then on what changes it besides the service's own
     *  word: the library (a favorite), the pairing and the sync switch. Other repositories are first touched
     *  here, never while this one is being made. */
    private fun begin() {
        if (!begun.compareAndSet(false, true)) return
        publish()
        follow.begin()
        c.scopes.app.launch { c.library.all.collect { publish() } }
    }

    /** Lays the computer's song over the phone's and says what shows now. The state is told again only when
     *  something other than the time reads differently; the time is told with every new reading. */
    private fun publish() {
        val mine = PlaybackService.current
        val sounding = mine != null && (PlaybackService.playing || PlaybackService.loading)
        val theirs = follow.song
        // The computer's song is shown only while the phone is silent.
        val following = theirs != null && !sounding
        val track = if (following) theirs else mine
        shown.value = PlaybackState(
            track = track,
            playing = if (following) follow.playing else PlaybackService.playing,
            loading = !following && PlaybackService.loading,
            shuffle = if (following) follow.shuffle else PlaybackService.shuffle,
            repeat = if (following) follow.repeat else PlaybackService.repeat,
            preview = track != null && PlaybackService.preview && WebAccount.`is`(track.source),
            favorite = track != null && (if (following) follow.liked else c.library.isFavorite(track)),
            following = following,
            computer = if (following) c.desktop.link.value.name else "",
            phoneTrack = mine,
            sounding = sounding,
            sleepAt = PlaybackService.sleepAt,
            queue = queue(shown.value.queue),
            video = PlaybackService.playerView() != null,
            phoneShuffle = PlaybackService.shuffle,
        )
        time.value = if (following) {
            // Nothing of the phone's time is kept across a song of the computer's.
            lastRunning = false
            PlaybackProgress(follow.positionMs, follow.durationMs, follow.at, follow.playing)
        } else {
            val clock = SystemClock.elapsedRealtime()
            val reported = PlaybackService.position
            val running = PlaybackService.playing && !PlaybackService.loading
            val length = PlaybackService.duration
            // A reading that says the same place as the one before, while the song runs, is the same word read
            // twice: the time goes on from when it was first said.
            if (reported != lastPosition || (running && !lastRunning)) {
                lastPosition = reported
                lastPositionAt = clock
            }
            lastRunning = running
            if (running && clock - lastPositionAt > STALE_AFTER) {
                // It is not let run on from one word for longer than three seconds: the time stands there until
                // the service says another place, and does not fall back to the word to run on from it again.
                var held = lastPosition + STALE_AFTER
                if (length > 0) held = min(length, held)
                PlaybackProgress(held, length, clock, false)
            } else {
                PlaybackProgress(lastPosition, length, lastPositionAt, running)
            }
        }
    }

    /** The phone's queue as it stands. A queue that holds the same songs in the same order is the list already
     *  shown, so nothing that draws it is told of a change that is none. */
    private fun queue(was: QueueState): QueueState {
        val tracks: List<Track> = PlaybackService.queue()
        val index = PlaybackService.index()
        val played: List<Int> = PlaybackService.played()
        val sameTracks = sameSongs(was.tracks, tracks)
        val samePlayed = was.played == played
        if (sameTracks && samePlayed && index == was.index) return was
        return QueueState(if (sameTracks) was.tracks else tracks, index, if (samePlayed) was.played else played)
    }

    private fun sameSongs(a: List<Track>, b: List<Track>): Boolean {
        if (a.size != b.size) return false
        for (at in a.indices) if (a[at] !== b[at] && a[at].key() != b[at].key()) return false
        return true
    }

    private companion object {
        const val SLEEP_READ_AFTER = 200L
        const val STALE_AFTER = 3000L
    }
}
