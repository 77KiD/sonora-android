package org.sonora.personal.data.services

import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.sonora.personal.MediaServer
import org.sonora.personal.NativeBridge
import org.sonora.personal.R
import org.sonora.personal.SpotifyLibrary
import org.sonora.personal.SyncDiagnostics
import org.sonora.personal.Track
import org.sonora.personal.WebAccount
import org.sonora.personal.data.Container
import org.sonora.personal.data.Sources
import org.sonora.personal.data.SyncRepository
import org.sonora.personal.data.UiText
import org.sonora.personal.data.core.engine
import org.sonora.personal.data.plain
import org.sonora.personal.data.text

/** Reads each service's liked songs and playlists into the library (the old `syncSpotify`, `syncYouTube`,
 *  `syncProvider`, `syncServer`, `syncedLately`, `syncShown` and the flags `spotifyBusy`, `youtubeBusy`,
 *  `serverBusy`, with `spotifyRevision` / `youtubeRevision` as [cancel]). A sync runs to its end whether or not
 *  the window that started it is still there; what it says goes to the status line and to toasts. */
internal class EngineSyncRepository(private val c: Container) : SyncRepository {
    private val lock = Any()
    /** The sync under way for each source. */
    private val running = HashMap<String, Job>()
    /** How many hold each source busy without reading its library: the account being restored, the channels
     *  being listed. */
    private val held = HashMap<String, Int>()
    private val shown = MutableStateFlow<Set<String>>(emptySet())

    /** What stood in the status line when the passing "Syncing..." line was laid over it: the old
     *  `searchNotice`, which came back whenever the line was drawn again. */
    private var under: UiText? = null

    override val busy: StateFlow<Set<String>> = shown.asStateFlow()

    private val statusWritten = MutableStateFlow(0)
    override val statusRevision: StateFlow<Int> = statusWritten.asStateFlow()

    override fun sync(source: String) {
        when {
            source == Sources.SPOTIFY -> {
                val account = c.engine.spotify
                if (!account.ready || account.busy) return
                start(source) { mine -> provider(source, mine) }
            }
            source == Sources.YOUTUBE -> {
                if (!c.engine.youtube.ready) return
                start(source) { mine -> provider(source, mine) }
            }
            MediaServer.`is`(source) -> {
                if (!MediaServer.ready(c.app, source)) return
                start(source) { server(source) }
            }
        }
    }

    /** Whether a service's library was read in full a short while ago, so that opening the app again does not
     *  read it all once more. */
    override fun syncedLately(source: String): Boolean {
        val at = store(source).getLong("synced_at", 0)
        val now = System.currentTimeMillis()
        val lately = at > 0 && now >= at && now - at < LATELY
        if (lately) Log.d("Sonora", source + " library read " + (now - at) / 60000 + " minutes ago, not read again")
        return lately
    }

    /** Reads again the library of each service whose music is shown. */
    override suspend fun syncShown() {
        val filter = c.library.filter.value
        val all = filter == Sources.ALL
        val wanted = ArrayList<String>()
        if (all || filter == Sources.YOUTUBE) wanted.add(Sources.YOUTUBE)
        if (all || filter == Sources.SPOTIFY) wanted.add(Sources.SPOTIFY)
        for (kind in MediaServer.KINDS) if (all || filter == kind) wanted.add(kind)
        for (source in wanted) sync(source)
        // One that was being read already is waited for as well: the page shows what it brings.
        shown.first { busy -> wanted.none { it in busy } }
    }

    override fun status(source: String): String = store(source).getString("sync_status", "") ?: ""

    override fun cancel(source: String) {
        var nothingLeft = false
        val job = synchronized(lock) {
            val job = running.remove(source)
            if (job != null) publish()
            nothingLeft = running.isEmpty()
            job
        } ?: return
        job.cancel()
        // The sync that would have taken the passing line away is gone, so the line goes with it.
        if (nothingLeft) settle()
    }

    override suspend fun <T> busyWhile(source: String, work: suspend () -> T): T {
        hold(source, 1)
        try {
            return work()
        } finally {
            hold(source, -1)
        }
    }

    /** The old `drawActions()`: the passing "Syncing..." line goes and what stood under it shows again. The
     *  accounts repository calls it where the old window drew its status line anew. */
    internal fun settle() {
        synchronized(lock) {
            if (c.messages.notice.value == SYNCING) c.messages.notice(under)
        }
    }

    /** Starts a sync of [source] unless one runs or the source is held busy. The job is in the table before its
     *  first line runs, and leaves it when it ends, unless a newer one took its place meanwhile. */
    private fun start(source: String, work: suspend (Job) -> Unit) {
        val job = synchronized(lock) {
            if (source in running || source in held) return
            val job = c.scopes.app.launch(start = CoroutineStart.LAZY) {
                val mine = coroutineContext.job
                try {
                    work(mine)
                } finally {
                    ended(source, mine)
                }
            }
            running[source] = job
            publish()
            job
        }
        job.start()
    }

    private fun ended(source: String, job: Job) {
        synchronized(lock) {
            if (running[source] === job) {
                running.remove(source)
                publish()
            }
        }
    }

    private fun hold(source: String, by: Int) {
        synchronized(lock) {
            val now = (held[source] ?: 0) + by
            if (now > 0) held[source] = now else held.remove(source)
            publish()
        }
    }

    private fun publish() {
        val now = HashSet<String>(running.keys)
        now.addAll(held.keys)
        shown.value = now
    }

    /** Lays the passing line over the status line, keeping what stood there. */
    private fun syncing() {
        synchronized(lock) {
            val now = c.messages.notice.value
            if (now != SYNCING) under = now
            c.messages.notice(SYNCING)
        }
    }

    /** What stays in the status line from now on: a failure's text, or nothing. */
    private fun stay(text: UiText?) {
        synchronized(lock) {
            under = text
            c.messages.notice(text)
        }
    }

    /** What one half of a sync read, and how saving it went. */
    private class Part(
        val lists: JSONArray?,
        val songs: List<Track>?,
        val failure: String?,
        val stage: String,
        val saved: Boolean,
        val fresh: Boolean,
    )

    /** Spotify's or YouTube Music's liked songs and playlists, read as two parts that end in any order. Each
     *  part says how it went; a part that failed keeps the data read before. */
    private suspend fun provider(provider: String, mine: Job) {
        val spotify = provider == Sources.SPOTIFY
        syncing()
        val outcome = arrayOf(
            c.strings.string(R.string.youtube_loading_playlists),
            c.strings.string(R.string.youtube_loading_liked),
        )
        var remaining = 2
        var partFailed = false
        coroutineScope {
            for (slot in 0 until 2) launch {
                val listsPart = slot == 0
                val part = withContext(c.scopes.io) { read(provider, listsPart, mine) }
                remaining--
                // An account that was signed out meanwhile has nothing to say; a sync that was cancelled does
                // not come back here at all.
                if (!ready(provider)) return@launch
                var code = part.failure
                var count = -1
                var fresh = true
                if (code == null) {
                    fresh = part.fresh
                    if (listsPart) {
                        count = part.lists?.length() ?: 0
                        if (part.saved && fresh) c.playlists.reload()
                    } else {
                        count = part.songs?.size ?: 0
                    }
                    if (!part.saved) code = "storage_failed"
                }
                SyncDiagnostics.record(
                    c.app, provider, if (listsPart) "playlists" else "liked", code ?: "ok", count,
                    if (code == null) "complete" else part.stage,
                )
                outcome[slot] = if (code == null) {
                    c.strings.string(
                        if (listsPart) R.string.youtube_playlists_synced else R.string.youtube_liked_synced, count,
                    )
                } else {
                    c.strings.string(
                        R.string.sync_part_failed,
                        c.strings.string(if (listsPart) R.string.playlists else R.string.liked_songs),
                        c.strings.string(SyncDiagnostics.message(code)),
                    )
                }
                if (code != null) partFailed = true
                val status = outcome.joinToString("\n")
                store(provider).edit().putString("sync_status", status).apply()
                // apply() has the new status in memory at once, so a page told now reads it.
                statusWritten.update { it + 1 }
                // Successful syncs stay quiet, like the desktop; only failures stay on screen.
                val failed = if (!partFailed) null else {
                    plain(c.strings.string(if (spotify) R.string.spotify else R.string.youtube) + "\n" + status)
                }
                if (remaining == 0 && !partFailed) {
                    store(provider).edit().putLong("synced_at", System.currentTimeMillis()).apply()
                }
                if (remaining == 0 || failed != null) stay(failed)
                // A sync that brought nothing new leaves the pages as they are; what did change is read again
                // by those who show it.
                if (!listsPart && code == null && fresh) c.library.invalidate()
                c.accounts.refresh()
            }
        }
    }

    /** Reads one part and, when it was read whole, writes it out. What was read is written out, compared with
     *  what is kept and saved here, behind: a library is megabytes of text. Nothing is saved for a sync that was
     *  cancelled or an account that is gone. */
    private fun read(provider: String, listsPart: Boolean, sync: Job): Part {
        val spotify = provider == Sources.SPOTIFY
        var lists: JSONArray? = null
        var songs: List<Track>? = null
        var failure: String? = null
        var stage = "android"
        try {
            if (listsPart) {
                lists = if (spotify) SpotifyLibrary.playlists(c.app) else c.engine.youtube.playlists()
            } else {
                songs = if (spotify) SpotifyLibrary.liked(c.app) else c.engine.youtube.liked()
            }
        } catch (e: Exception) {
            failure = SyncDiagnostics.code(e)
            if (e is NativeBridge.RequestException) stage = e.stage
        }
        var saved = true
        var fresh = true
        if (failure == null && sync.isActive && ready(provider)) {
            if (lists != null) {
                val now = lists.toString()
                val stored = store(provider)
                fresh = now != stored.getString("playlists", "")
                saved = !fresh || stored.edit().putString("playlists", now).commit()
            } else if (songs != null) {
                val library = c.engine.library
                synchronized(library) {
                    saved = library.synced(provider, songs)
                    fresh = library.syncChanged
                }
            }
        }
        return Part(lists, songs, failure, stage, saved, fresh)
    }

    /** Reads every song and playlist on the server into the library, as the other services' sync does. */
    private suspend fun server(kind: String) {
        syncing()
        var refused = false
        var songs: List<Track>? = null
        var lists: JSONArray? = null
        withContext(c.scopes.io) {
            try {
                val gotSongs = MediaServer.songs(c.app, kind)
                val gotLists = MediaServer.playlists(c.app, kind)
                // Saved here, behind, and only for a sync nobody cancelled meanwhile.
                if (isActive) {
                    c.engine.library.synced(kind, gotSongs)
                    store(kind).edit().putString("playlists", gotLists.toString()).apply()
                    songs = gotSongs
                    lists = gotLists
                }
            } catch (e: Exception) {
                refused = "rejected" == e.message
                val said = e.message
                Log.w(
                    "Sonora",
                    "server sync failed: " + e.javaClass.simpleName + " " +
                        (if (said != null && said.startsWith("HTTP ")) said else ""),
                )
            }
        }
        c.messages.notice(null)
        val gotSongs = songs
        val gotLists = lists
        if (gotSongs == null || gotLists == null) {
            // A sign-in the service no longer takes is said as such where the service signs in on its website.
            val expired = refused && WebAccount.`is`(kind)
            c.messages.toast(if (expired) R.string.web_login_expired else R.string.server_failed)
            return
        }
        c.playlists.reload()
        c.library.invalidate()
        c.messages.toast(
            text(R.string.server_synced, text(MediaServer.label(kind)), gotSongs.size, gotLists.length()),
            long = true,
        )
        c.accounts.refresh()
    }

    private fun ready(provider: String): Boolean =
        if (provider == Sources.SPOTIFY) c.engine.spotify.ready else c.engine.youtube.ready

    private fun store(source: String): SharedPreferences = c.app.getSharedPreferences(source + "_library", 0)

    private companion object {
        const val LATELY = 15 * 60 * 1000L
        /** The passing line of a sync that runs. Lines are told apart by what they say. */
        val SYNCING: UiText = text(R.string.syncing_library)
    }
}
