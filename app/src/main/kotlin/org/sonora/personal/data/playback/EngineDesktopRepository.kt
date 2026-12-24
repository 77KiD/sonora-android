package org.sonora.personal.data.playback

import android.content.Intent
import android.util.Log
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.sonora.personal.DesktopLink
import org.sonora.personal.FavoriteLink
import org.sonora.personal.PlaybackService
import org.sonora.personal.R
import org.sonora.personal.SpotifyWeb
import org.sonora.personal.Track
import org.sonora.personal.data.ComputerNow
import org.sonora.personal.data.Container
import org.sonora.personal.data.DesktopLinkState
import org.sonora.personal.data.DesktopRepository
import org.sonora.personal.data.FoundComputer
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.SoloistState
import org.sonora.personal.data.Sources
import org.sonora.personal.data.UiText
import org.sonora.personal.data.core.engine
import org.sonora.personal.data.core.why
import org.sonora.personal.data.plain
import org.sonora.personal.data.text
import org.sonora.personal.ui.theme.sourceLabel

/** The Sonora on the listener's computer, reached over the local network: finding and pairing it, bringing
 *  favorites and history in step with it, what the playback device menu asks of it and of Spotify, and moving the
 *  song between this phone, the computer and Soloist (the old `pairDesktop`'s and `syncDesktop`'s work,
 *  `desktopTrouble`, `desktopWhy`, `takeFromDesktop`, `sendToDesktop` and `playOnSoloist`). Showing and steering
 *  the computer's song while it plays is the playback repository's; the two meet only through [link] and the
 *  stored sync switch. The functions that are not `suspend` are called on the main thread. */
internal class EngineDesktopRepository(private val c: Container) : DesktopRepository {
    // Read on first use and not while the container puts the repositories together: the pairing code is kept
    // in the phone's key store, and the sync switch is another repository's.
    private val state: MutableStateFlow<DesktopLinkState> by lazy { MutableStateFlow(stored()) }
    private val begun = AtomicBoolean()
    /** A favorites and history sync is running: the old `desktopSyncing`. */
    private val syncing = AtomicBoolean()

    override val link: StateFlow<DesktopLinkState>
        get() {
            val flow = state
            begin()
            return flow
        }

    override suspend fun find(): List<FoundComputer> = withContext(c.scopes.io) {
        // In the order they answered: the first one is the one offered.
        DesktopLink.find().map { (host, name) -> FoundComputer(name, host) }
    }

    override suspend fun pair(host: String, code: String, foundName: String?): Outcome<Unit> {
        // The address and the code as they are sent and stored, whatever the dialog made of them already.
        val at = host.trim { it <= ' ' }
        val typed = code.trim { it <= ' ' }.uppercase(Locale.ROOT)
        if (at.isEmpty() || typed.isEmpty()) return Outcome.Failed(text(R.string.desktop_pair_missing))
        // The computer goes by the name it answered with on this network, or by the address typed.
        val name = if (foundName.isNullOrEmpty()) at else foundName
        return lasting {
            val kept = asked {
                // A harmless question that proves the code before it is kept.
                DesktopLink.ask(at, typed, JSONObject().put("playback", "current-track"))
                DesktopLink.keep(c.app, at, name, typed)
            }
            // Whoever follows the link starts following the computer by this alone.
            if (kept is Outcome.Done) state.update { it.copy(paired = true, name = name) }
            kept
        }
    }

    override fun unpair() {
        // The link is told before the stores are emptied, as the computer was left before it was forgotten:
        // whoever follows it stops asking and closes the connection the computer pushes a song over.
        state.update { it.copy(paired = false, name = "") }
        DesktopLink.forget(c.app)
        FavoriteLink.forget(c.app)
    }

    override fun setFollow(on: Boolean) {
        c.settings.set(Prefs.DesktopFollow, on)
        state.update { it.copy(follow = on) }
    }

    /** Brings favorites and history in step with the computer, for the service the computer is on: its liked
     *  songs become favorites here, favorites of that service here are liked there, and what played there joins
     *  the history after this phone's own plays. Nothing is ever taken away on either side. */
    override suspend fun syncLibrary(): Outcome<UiText> {
        // One at a time. A second asking while one runs changes nothing and is told that one runs.
        if (!syncing.compareAndSet(false, true)) return Outcome.Failed(text(R.string.desktop_syncing))
        state.update { it.copy(syncing = true) }
        return lasting {
            try {
                when (val counted = asked { exchange() }) {
                    is Outcome.Failed -> counted
                    is Outcome.Done -> {
                        val counts = counted.value
                        if (counts == null) Outcome.Failed(text(R.string.desktop_sync_service))
                        else Outcome.Done(told(counts))
                    }
                }
            } finally {
                syncing.set(false)
                state.update { it.copy(syncing = false) }
                // Favorites and plays may have been added, also by a sync that was cut short.
                c.library.invalidate()
            }
        }
    }

    override suspend fun computerNow(): Outcome<ComputerNow> = asked {
        val current = DesktopLink.current(c.app)
        val song = if (current == null) null else DesktopLink.shown(current)
        val said = current?.optString("state") ?: ""
        ComputerNow(song, song != null && (said == "playing" || said == "loading"))
    }

    override suspend fun soloist(): SoloistState = withContext(c.scopes.io) {
        try {
            // Spotify leaves out a player whose session dropped.
            val found = SpotifyWeb.soloist(SpotifyWeb.devices(c.app))
            when {
                found == null -> SoloistState.Missing
                found.optBoolean("is_active") -> SoloistState.InUse
                else -> SoloistState.Idle
            }
        } catch (e: Exception) {
            Log.w("Sonora", "spotify devices " + why(e))
            SoloistState.Unreachable
        }
    }

    /** Goes on here with the song the computer plays, from where it is there, in the queue it stands in there,
     *  and pauses the computer. */
    override fun takeFromDesktop() {
        c.scopes.app.launch {
            val taking = when (val heard = asked { taking() }) {
                is Outcome.Failed -> {
                    c.messages.toast(heard.message)
                    return@launch
                }
                is Outcome.Done -> heard.value
            }
            if (taking == null) {
                c.messages.toast(R.string.desktop_idle)
                return@launch
            }
            if (!alive()) return@launch
            val song = taking.song
            if (song == null || !c.accounts.signedIn(song.source)) {
                c.messages.toast(R.string.desktop_cannot_take)
                return@launch
            }
            // The computer is paused first and the song started here only once it has answered: on Spotify both
            // are one account's players, and a pause that lands late would stop this phone instead.
            withContext(c.scopes.io) {
                try {
                    DesktopLink.playback(c.app, "pause")
                } catch (ignored: Exception) {
                }
            }
            if (song.source == Sources.SPOTIFY) delay(HANDOVER)
            if (!alive()) return@launch
            c.app.startForegroundService(
                Intent(c.app, PlaybackService::class.java).setAction("widget_recent")
                    .putExtra("tracks", taking.lined.toString()).putExtra("index", taking.stands)
                    .putExtra("at", taking.at),
            )
            c.messages.toast(R.string.desktop_taken)
        }
    }

    /** Has the computer go on with the song this phone plays, from where it is here, with what the phone had
     *  lined up after it, and pauses the phone. */
    override fun sendToDesktop() {
        val song = PlaybackService.current
        if (song == null) {
            c.messages.toast(R.string.desktop_nothing)
            return
        }
        val link = DesktopLink.link(song)
        if (link == null) {
            c.messages.toast(R.string.desktop_cannot_send)
            return
        }
        val at = PlaybackService.position / 1000
        val sounding = PlaybackService.playing || PlaybackService.loading
        val queue: List<Track> = PlaybackService.queue()
        val stands = PlaybackService.index()
        // The phone stops first: on Spotify both are one account's players, and the computer is to be the one
        // left playing. It starts again here if the computer does not take the song.
        c.scopes.app.launch {
            var stopped = false
            val failure: Exception? = withContext(c.scopes.io) {
                try {
                    // Puts the computer on the song's service, which may take some seconds.
                    DesktopLink.onService(c.app, song.source)
                    if (sounding) {
                        pausePhone()
                        stopped = true
                    }
                    if (song.source == Sources.SPOTIFY) {
                        if (sounding) delay(HANDOVER)
                        PlaybackService.yielded = true
                    }
                    // Taken over as a song playing elsewhere on the account, it brings that player's queue with it.
                    val taken = DesktopLink.play(c.app, link, at)
                    if (!taken && stands >= 0) sendQueue(song, queue, stands)
                    null
                } catch (e: Exception) {
                    e
                }
            }
            if (failure == null) {
                c.messages.toast(R.string.desktop_sent)
                return@launch
            }
            PlaybackService.yielded = false
            if (!alive()) return@launch
            if (stopped) PlaybackService.command(c.app, "toggle")
            c.messages.toast(trouble(failure))
        }
    }

    /** Has Soloist, the Spotify player desktop Sonora runs on the computer, play the Spotify song this phone
     *  plays, from where it is here, with the Spotify songs lined up after it, and pauses the phone, which then
     *  only steers it. [deviceId] is Soloist's id when it is known, or null to look it up. The phone plays on if
     *  Soloist does not. */
    override fun playOnSoloist(deviceId: String?) {
        val first = SpotifyWeb.uri(PlaybackService.current)
        if (first == null) {
            c.messages.toast(R.string.desktop_nothing)
            return
        }
        val at = PlaybackService.position
        val sounding = PlaybackService.playing || PlaybackService.loading
        val queue: List<Track> = PlaybackService.queue()
        val stands = PlaybackService.index()
        val uris = ArrayList<String>()
        uris.add(first)
        if (stands >= 0) {
            var i = stands + 1
            while (i < queue.size && uris.size < SpotifyWeb.PLAY_LIMIT) {
                SpotifyWeb.uri(queue[i])?.let(uris::add)
                i++
            }
        }
        // The phone stops first: both are one account's players, and Soloist is to be the one left playing.
        c.scopes.app.launch {
            var stopped = false
            var found = true
            val failure: Exception? = withContext(c.scopes.io) {
                try {
                    var id = deviceId
                    if (id == null) {
                        val device = SpotifyWeb.soloist(SpotifyWeb.devices(c.app))
                        if (device == null) {
                            // Nothing was paused yet: the phone plays on as it did.
                            found = false
                            return@withContext null
                        }
                        id = device.optString("id")
                    }
                    if (sounding) {
                        pausePhone()
                        stopped = true
                        delay(HANDOVER)
                    }
                    PlaybackService.yielded = true
                    SpotifyWeb.play(c.app, id, uris, 0, at)
                    Log.i("Sonora", "soloist plays " + uris.size + " songs from the phone's queue")
                    null
                } catch (e: Exception) {
                    e
                }
            }
            if (failure == null) {
                c.messages.toast(if (found) R.string.soloist_started else R.string.soloist_missing)
                return@launch
            }
            val code = SpotifyWeb.status(failure)
            Log.w("Sonora", "soloist play failed: " + if (code > 0) "HTTP $code" else why(failure))
            PlaybackService.yielded = false
            // The phone goes on with the song, Sonora's window open or not.
            if (stopped) PlaybackService.command(c.app, "toggle")
            c.messages.toast(
                when (code) {
                    401, 403 -> R.string.soloist_refused
                    404 -> R.string.soloist_missing
                    else -> R.string.soloist_failed
                },
            )
        }
    }

    /** Follows the sync switch from now on, whoever writes it. */
    private fun begin() {
        if (!begun.compareAndSet(false, true)) return
        c.scopes.app.launch {
            c.settings.flow(Prefs.DesktopFollow).collect { on -> state.update { it.copy(follow = on) } }
        }
    }

    /** The pairing as it is stored. A computer has a name here only while it is paired. */
    private fun stored(): DesktopLinkState {
        val paired = DesktopLink.paired(c.app)
        return DesktopLinkState(
            paired = paired,
            name = if (paired) DesktopLink.name(c.app) else "",
            follow = c.settings.get(Prefs.DesktopFollow),
            syncing = false,
        )
    }

    /** The computer's song as the phone is to go on with it (null when the phone does not share its service),
     *  the queue it stands in there as the phone's queue, its place in that queue, and where it is in ms. */
    private class Taking(val song: Track?, val lined: JSONArray, val stands: Int, val at: Long)

    /** What the computer plays and the queue it plays it in, read off the main thread. Null when it plays
     *  nothing. A computer that cannot be reached ends it by throwing; a queue that cannot be read does not. */
    private fun taking(): Taking? {
        val now = DesktopLink.current(c.app) ?: return null
        // Null when the song is from a service the phone does not share with the computer.
        val song = DesktopLink.track(now)
        val at = now.optLong("position") * 1000
        // Its queue comes with the song: what played before it and what is to come. Without it the song is still
        // taken.
        val before = ArrayList<Track>()
        var after: List<Track> = emptyList()
        if (song != null && c.accounts.signedIn(song.source)) {
            try {
                after = DesktopLink.queued(c.app, song.source, before)
            } catch (e: Exception) {
                Log.w("Sonora", "desktop queue not read: " + desktopWhy(e))
            }
        }
        val lined = JSONArray()
        for (t in before) lined.put(t.json())
        if (song != null) lined.put(song.json())
        for (t in after) lined.put(t.json())
        Log.i("Sonora", "takes the computer's song with " + before.size + " before it and " + after.size + " to come")
        return Taking(song, lined, before.size, at)
    }

    /** What one sync moved: the service it was for and how many songs went each way. */
    private class Counts(val service: String, val here: Int, val sent: Int, val plays: Int, val refused: Int)

    /** The sync itself, off the main thread. Null when the computer is on a service the phone does not share
     *  with it. A computer that cannot be reached or does not take the code ends it by throwing. */
    private fun exchange(): Counts? {
        val source = arrayOfNulls<String>(1)
        val liked = DesktopLink.listed(c.app, "favorites", source)
        val service = source[0] ?: return null
        val there = HashSet<String>()
        for (t in liked) there.add(t.key())
        // The favorites as the store holds them now, not as the library's lists last showed them.
        val library = c.engine.library
        val missing = library.favorites(service).filter { !there.contains(it.key()) }
        val here = library.addFavorites(liked)
        var sent = 0
        var refused = 0
        for (t in missing) {
            val link = DesktopLink.link(t) ?: continue
            try {
                DesktopLink.likeThere(c.app, link)
                sent++
            } catch (e: DesktopLink.Refused) {
                // A computer that is gone or does not take the code ends the sync; a song it will not like is
                // only counted.
                if (e.why == "unreachable" || e.why == "refused" || e.why == "locked") throw e
                refused++
            }
        }
        val plays = library.addHistory(DesktopLink.listed(c.app, "history", source))
        return Counts(service, here, sent, plays, refused)
    }

    /** What the listener is told once a sync is through. */
    private fun told(counts: Counts): UiText {
        val label = sourceLabel(counts.service)
        if (counts.refused == 0) {
            return text(R.string.desktop_synced, text(label), counts.here, counts.sent, counts.plays)
        }
        // Two texts in one toast, the second right after the first.
        return plain(
            c.strings.string(R.string.desktop_synced, c.strings.string(label), counts.here, counts.sent, counts.plays) +
                c.strings.string(R.string.desktop_sync_refused, counts.refused),
        )
    }

    /** Lines up on the computer what the phone had after the song. The song is already there: a queue that does
     *  not follow it is no reason to bring the song back, so nothing that goes wrong here is more than noted. */
    private fun sendQueue(song: Track, queue: List<Track>, stands: Int) {
        try {
            // The computer keeps the songs it only suggested when its queue is cleared, and plays them after
            // whatever it is sent. The queue here ends with those same songs when it was taken from the
            // computer: that end is left to the computer and not sent as well, or it would play there twice,
            // and what the phone has played of it is taken out there.
            val theirs = DesktopLink.suggestions(c.app, song.source)
            val suggested = HashSet<String>()
            for (row in theirs) suggested.add(row[0])
            var end = queue.size
            while (end > 0 && queue.size - end < theirs.size && suggested.contains(queue[end - 1].key())) end--
            var i = end
            while (i <= stands && i < queue.size) {
                val key = queue[i].key()
                val rows = theirs.iterator()
                while (rows.hasNext()) {
                    val row = rows.next()
                    if (row[0] == key) {
                        DesktopLink.unline(c.app, row[1])
                        rows.remove()
                        break
                    }
                }
                i++
            }
            val next = ArrayList<String>()
            var more = 0
            for (at in stands + 1 until queue.size) {
                val t = queue[at]
                val link = (if (t.source == song.source) DesktopLink.link(t) else null) ?: continue
                more++
                if (at < end && next.size < DesktopLink.QUEUE_LIMIT) next.add(link)
            }
            if (more > 0) {
                val went = DesktopLink.line(c.app, next)
                Log.i(
                    "Sonora",
                    "the computer lined up " + went + " of " + next.size + " songs after it, " +
                        max(0, queue.size - max(end, stands + 1)) + " left to its own suggestions",
                )
            }
        } catch (e: Exception) {
            Log.w("Sonora", "desktop queue not sent: " + desktopWhy(e))
        }
    }

    /** Pauses the phone's own player before the song goes elsewhere. A pause never starts anything. */
    private fun pausePhone() {
        c.app.startService(Intent(c.app, PlaybackService::class.java).setAction("widget_pause"))
    }

    /** Asks the computer off the main thread. What goes wrong comes back as what the listener is told of it. */
    private suspend fun <T> asked(ask: () -> T): Outcome<T> = withContext(c.scopes.io) {
        try {
            Outcome.Done(ask())
        } catch (e: Exception) {
            Outcome.Failed(text(trouble(e)))
        }
    }

    /** Runs work to its end, whether or not the screen that asked for it is still there to hear the answer. */
    private suspend fun <T> lasting(work: suspend () -> T): T = c.scopes.app.async { work() }.await()

    /** A window exists: the old `alive`. What a transfer was about to do on the phone is left undone without one. */
    private fun alive(): Boolean = c.platform.withActivity { true } == true

    /** What the listener is told when the computer did not do as asked. */
    private fun trouble(e: Exception): Int = when ((e as? DesktopLink.Refused)?.why ?: "") {
        "refused" -> R.string.desktop_wrong_code
        "locked" -> R.string.desktop_locked
        "unreachable", "unpaired" -> R.string.desktop_unreachable
        "version" -> R.string.desktop_version
        "signed-out" -> R.string.desktop_signed_out
        else -> R.string.desktop_failed
    }

    /** The same for the log: the computer's own word for it, or the kind of failure. Never shown. */
    private fun desktopWhy(e: Exception): String = (e as? DesktopLink.Refused)?.why ?: e.javaClass.simpleName

    private companion object {
        /** How long a Spotify song is given to stop on one player before it starts on the other. */
        const val HANDOVER = 700L
    }
}
