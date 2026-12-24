package org.sonora.personal.data.playback

import android.os.SystemClock
import java.net.Socket
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.sonora.personal.DesktopLink
import org.sonora.personal.FavoriteLink
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.core.engine

/** Playback sync with the paired computer: one of the two sounds, the other shows it. While the computer plays
 *  and this phone is silent the player shows the computer's song, its time and its lyrics as if it played here,
 *  and the player's keys act on the computer; "Play on phone" moves the sound over. This holds the old `follow`
 *  fields, `control`, `act`, `seekNow`, `followTick`, `askComputer`, `followed`, `awaitDesktop` and
 *  `leaveDesktop`. [changed] runs each time what is shown of the computer may read differently. Everything here
 *  runs on the main thread; only the asking itself is done off it. */
internal class DesktopFollow(
    private val c: Container,
    private val phone: ServiceWatch,
    private val changed: () -> Unit,
) {
    /** The song the paired computer plays while this phone is silent. Null while the computer plays nothing,
     *  while nothing was heard of it yet, or with playback sync turned off. */
    var song: Track? = null
        private set
    var playing = false
        private set
    var shuffle = false
        private set
    var liked = false
        private set
    /** 0 off, 1 all, 2 one. */
    var repeat = 0
        private set
    /** Where the computer's song stood at the moment [at]. The computer says its time in whole seconds, once a
     *  second: between its answers the time runs on here. */
    var positionMs = 0L
        private set
    var at = 0L
        private set
    var durationMs = 0L
        private set

    private var busy = false
    private var again = false
    /** The computer has answered since the window came to the front. */
    private var known = false
    private var computerPlayed = false
    private var phoneSounded = false
    private var lost = 0
    private var ticks = 0
    private var ticking: Job? = null

    /** The connection the computer pushes a song over. It is held only while this app is in front. */
    private var waiting: Array<Socket?>? = null

    /** A computer song is shown and the phone is silent: the phone's own playback always wins the display. */
    fun following(): Boolean = song != null && !phone.sounding()

    /** Follows the pairing and the sync switch from now on. The paired computer's repository is met only through
     *  its link and through the stored switch. */
    fun begin() {
        c.scopes.app.launch {
            var was = paired()
            c.desktop.link.collect { link ->
                if (link.paired != was) {
                    was = link.paired
                    if (!was) leaveDesktop() else if (phone.front) awaitDesktop()
                }
                // The computer's name stands in the player while its song shows.
                if (song != null) changed()
            }
        }
        c.scopes.app.launch {
            var was = on()
            c.settings.flow(Prefs.DesktopFollow).collect { now ->
                if (now == was) return@collect
                was = now
                if (now) {
                    startFollowing()
                } else {
                    stopFollowing()
                    val shown = song != null
                    song = null
                    computerPlayed = false
                    if (shown) changed()
                }
            }
        }
    }

    /** A key of the player ("toggle", "next", "previous", "shuffle", "repeat"): it acts on the computer while the
     *  computer's song shows here, else on this phone. */
    fun control(action: String) {
        // A key pressed before the computer has answered since this window opened: it is asked first, so the key
        // lands on its paused song when that is the one to go on with.
        if (!following() && !known && !phone.sounding() && shownLast() && on() && paired()) {
            c.scopes.app.launch {
                val current = withContext(c.scopes.io) {
                    try {
                        DesktopLink.current(c.app)
                    } catch (ignored: Exception) {
                        null
                    }
                }
                if (!phone.alive) return@launch
                if (current != null) followed(current, false)
                act(action)
            }
            return
        }
        act(action)
    }

    /** Seeks on the computer while its song shows here. False when it does not: the seek is the phone's. */
    fun seek(to: Long): Boolean {
        if (!following()) return false
        // The time here moves first, so the bar does not jump back while the computer is told.
        positionMs = to
        at = SystemClock.elapsedRealtime()
        changed()
        c.scopes.app.launch {
            val failure = withContext(c.scopes.io) {
                try {
                    DesktopLink.seek(c.app, to / 1000)
                    null
                } catch (e: Exception) {
                    e
                }
            }
            if (failure != null) c.messages.toast(trouble(failure))
            askComputer()
        }
        return true
    }

    /** The computer's song is liked there, on the service it plays it from. False when no computer song shows:
     *  the favorite is the phone's. */
    fun like(): Boolean {
        if (!following()) return false
        c.scopes.app.launch {
            val failure = withContext(c.scopes.io) {
                try {
                    DesktopLink.like(c.app)
                    null
                } catch (e: Exception) {
                    e
                }
            }
            if (failure != null) c.messages.toast(trouble(failure))
            askComputer()
        }
        return true
    }

    /** The window came to the front, or a computer was paired while it was there: the computer is asked from the
     *  start again and the connection it pushes a song over is opened. */
    fun awaitDesktop() {
        startFollowing()
        if (waiting != null || !paired()) return
        val open = arrayOf<Socket?>(Socket())
        waiting = open
        // Asked for here, on the main thread, and not on the connection's own.
        val library = c.engine.library
        // Favorites changed on the computer and were taken over here.
        val moved = Runnable {
            c.scopes.app.launch {
                c.library.invalidate()
                changed()
            }
        }
        val pushed = Runnable {
            c.scopes.app.launch { if (phone.alive && phone.front && waiting === open) c.desktop.takeFromDesktop() }
        }
        val favorites = Runnable { FavoriteLink.sync(c.app, library, moved) }
        val played = Runnable { c.scopes.app.launch { if (waiting === open) askComputer() } }
        // The call stays for as long as the connection is wanted. It ends by itself once the slot is emptied.
        c.scopes.app.launch(c.scopes.io) { DesktopLink.await(c.app, open, pushed, favorites, favorites, played) }
    }

    /** The window left the front, or the pairing ended: nothing is asked any more and the connection is closed. */
    fun leaveDesktop() {
        stopFollowing()
        val open = waiting ?: return
        waiting = null
        // The empty slot tells the waiting call to stop.
        val socket = synchronized(open) { open[0].also { open[0] = null } }
        c.scopes.app.launch(c.scopes.io) {
            try {
                socket?.close()
            } catch (ignored: Exception) {
            }
        }
    }

    /** The last window went: what was learned of the computer goes with it, as the window's own fields did. Which
     *  song was shown last stays stored, so a computer left paused shows again in the next window. */
    fun forget() {
        song = null
        playing = false
        shuffle = false
        liked = false
        repeat = 0
        positionMs = 0L
        at = 0L
        durationMs = 0L
        known = false
        computerPlayed = false
        phoneSounded = false
        lost = 0
        ticks = 0
    }

    private fun on(): Boolean = c.settings.get(Prefs.DesktopFollow)

    private fun paired(): Boolean = c.desktop.link.value.paired

    /** Whether the computer's song was the one shown here last, and not a song of the phone's: kept across a
     *  restart, so that a computer left paused still shows here, and the play key goes on with its song and not
     *  the phone's. */
    private fun shownLast(): Boolean = c.settings.get(Prefs.DesktopFollowLast)

    private fun act(action: String) {
        if (!following()) {
            phone.command(action)
            return
        }
        val loop = repeat
        c.scopes.app.launch {
            val failure = withContext(c.scopes.io) {
                try {
                    when (action) {
                        "shuffle" -> DesktopLink.shuffle(c.app)
                        "repeat" -> DesktopLink.repeat(c.app, if (loop == 0) "all" else if (loop == 1) "one" else "off")
                        else -> DesktopLink.playback(c.app, action)
                    }
                    null
                } catch (e: Exception) {
                    e
                }
            }
            if (failure != null) c.messages.toast(trouble(failure))
            askComputer()
        }
    }

    /** Twice a second while the window is in front, sync is on and a computer is paired: the computer is asked
     *  what it plays every second while it or its song matters here, every three otherwise. The time of a song
     *  followed needs no tick: it runs on wherever it is shown. */
    private fun startFollowing() {
        stopFollowing()
        ticks = 0
        known = false
        if (!on() || !paired()) return
        ticking = c.scopes.app.launch {
            while (phone.alive && phone.front && on() && paired()) {
                // A computer that has stopped answering is asked every ten seconds: each try opens a connection
                // and waits up to three seconds for it, which kept the phone's radio awake for a computer that
                // was switched off. A computer that says itself when its song changes is only asked now and
                // then, to be sure: asking opens a connection each time.
                val tells = DesktopLink.tells()
                val every = when {
                    song != null || computerPlayed -> if (tells) 10 else 2
                    lost >= 3 -> 20
                    tells -> 30
                    else -> 6
                }
                if (ticks++ % every == 0) askComputer()
                delay(TICK)
            }
        }
    }

    private fun stopFollowing() {
        ticking?.cancel()
        ticking = null
    }

    private fun askComputer() {
        if (!phone.alive || !phone.front || !on() || !paired()) return
        // Told of a change while an answer is on its way: that answer may be from before it, so it is asked again.
        if (busy) {
            again = true
            return
        }
        busy = true
        again = false
        c.scopes.app.launch {
            var current: JSONObject? = null
            val failed = withContext(c.scopes.io) {
                try {
                    current = DesktopLink.current(c.app)
                    false
                } catch (e: Exception) {
                    true
                }
            }
            busy = false
            if (phone.alive && on()) followed(current, failed)
            if (again && !failed) askComputer()
        }
    }

    /** Takes in what the computer said it plays; null says it plays nothing. One of the two sounds: when one
     *  starts while the other plays, the other is paused. Spotify is left to itself, since one account's players
     *  already stop each other there and a pause sent after would land on the wrong one. */
    private fun followed(current: JSONObject?, failed: Boolean) {
        // A computer that does not answer for a moment keeps its song here; after three tries it is let go.
        if (failed && ++lost < 3) return
        if (!failed) lost = 0
        val before = song
        val was = before != null
        val wasKey = before?.key() ?: ""
        val heard = if (current == null) null else DesktopLink.shown(current)
        val state = current?.optString("state") ?: ""
        val plays = heard != null && (state == "playing" || state == "loading")
        val here = phone.sounding()
        val mine = phone.track()
        val spotify = (current != null && current.optString("provider") == "spotify") ||
            (mine != null && mine.source == "spotify")
        // Only a start seen here counts: what both were doing before this window came to the front is left alone.
        if (plays && here && !spotify && known) {
            if (!computerPlayed && phoneSounded) {
                phone.command("pause")
            } else if (!phoneSounded) {
                c.scopes.app.launch(c.scopes.io) {
                    try {
                        DesktopLink.playback(c.app, "pause")
                    } catch (ignored: Exception) {
                    }
                }
            }
        }
        computerPlayed = plays
        phoneSounded = here
        known = true
        // A paused computer shows here only when its song was the one shown last: after the phone has sounded,
        // the phone's own song stays.
        var last = shownLast()
        if (here && last) {
            c.settings.set(Prefs.DesktopFollowLast, false)
            last = false
        }
        if (!here && current != null && heard != null && (plays || was || last)) {
            if (!last) c.settings.set(Prefs.DesktopFollowLast, true)
            val fresh = wasKey != heard.key()
            if (fresh) song = heard
            val now = SystemClock.elapsedRealtime()
            val said = current.optLong("position") * 1000
            val guess = positionMs + (if (playing) now - at else 0L)
            // Its whole seconds are not let pull the time back and forth: the time here is put right only when
            // it is off.
            if (fresh || !plays || !playing || abs(said - guess) > 1500) {
                positionMs = said
                at = now
            }
            durationMs = heard.duration
            playing = plays
            shuffle = current.optBoolean("shuffle")
            liked = current.optBoolean("liked")
            val loop = current.optString("repeat", "off").lowercase(Locale.ROOT)
            repeat = if (loop == "one") 2 else if (loop == "off") 0 else 1
        } else {
            song = null
        }
        if (was || song != null) changed()
    }

    /** What the listener is told when the computer did not do what a key asked of it. */
    private fun trouble(e: Exception): Int = when ((e as? DesktopLink.Refused)?.why ?: "") {
        "refused" -> R.string.desktop_wrong_code
        "locked" -> R.string.desktop_locked
        "unreachable", "unpaired" -> R.string.desktop_unreachable
        "version" -> R.string.desktop_version
        "signed-out" -> R.string.desktop_signed_out
        else -> R.string.desktop_failed
    }

    private companion object {
        const val TICK = 500L
    }
}
