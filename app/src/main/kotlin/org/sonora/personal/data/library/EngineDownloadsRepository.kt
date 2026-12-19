package org.sonora.personal.data.library

import android.net.ConnectivityManager
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.sonora.personal.Offline
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.DownloadsRepository
import org.sonora.personal.data.DownloadsState
import org.sonora.personal.data.UiAware

/** The songs kept on the phone to play with no network (the old `downloadsChanged`, `metered` and the engine
 *  calls of `download`, `clearDownloads` and the downloads page). The engine fetches and keeps them; this says
 *  what is kept and when that changed. */
internal class EngineDownloadsRepository(private val c: Container) : DownloadsRepository, UiAware {
    private val shown = MutableStateFlow(DownloadsState())
    private val revision = AtomicInteger()

    @Volatile
    private var begun = false
    /** Asks for the kept songs to be read again; asking many times in a row is one reading. */
    private val asked = Channel<Unit>(Channel.CONFLATED)
    private val reading = Mutex()

    /** What the engine is given to call, on the main thread, whenever a song arrived, failed or was removed. */
    private val told = Runnable { changed() }

    override val state: StateFlow<DownloadsState>
        get() {
            begin()
            return shown
        }

    /** The window came to the front: from now on the engine says what changes. What changed while nobody was
     *  told is read now. */
    override fun uiResumed() {
        Offline.changed = told
        sayFailures()
        again()
    }

    override fun uiDestroyed() {
        Offline.changed = null
    }

    override fun can(track: Track): Boolean = Offline.can(c.app, track)

    override fun has(track: Track): Boolean = Offline.has(c.app, track)

    override fun waiting(track: Track): Boolean = Offline.waiting(track)

    override fun metered(): Boolean =
        c.app.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true

    override fun want(tracks: List<Track>) {
        // The songs that failed before are not counted with the ones asked for now.
        Offline.failures = 0
        Offline.want(c.app, tracks)
        again()
    }

    override fun remove(track: Track) {
        Offline.remove(c.app, track)
        again()
    }

    /** Takes every kept song off the phone, one at a time. It runs to its end even when the page that asked for
     *  it is gone. */
    override suspend fun clear() {
        removeAll { Offline.list(c.app) }
    }

    /** Takes off exactly the songs the clearing question counted: one that arrived while it was open stays, as
     *  in the old clearDownloads. */
    override suspend fun clear(tracks: List<Track>) {
        val asked = tracks.toList()
        removeAll { asked }
    }

    private suspend fun removeAll(which: () -> List<Track>) {
        c.scopes.app.async {
            withContext(c.scopes.io) {
                for (track in which()) Offline.remove(c.app, track)
            }
            if (begun) read()
        }.await()
    }

    override fun size(bytes: Long): String = Offline.size(bytes)

    /** A song arrived, failed or was removed. Failures are said once the line is empty, and only while the
     *  window is in front: said to nobody, they would be forgotten unheard. */
    private fun changed() {
        if (c.lifecycle.foreground.value) sayFailures()
        again()
    }

    private fun sayFailures() {
        val failures = Offline.failures
        if (Offline.pending() == 0 && failures > 0) {
            c.messages.toast(R.string.download_failed, failures)
            Offline.failures = 0
        }
    }

    /** Before anybody looked at the kept songs there is nothing to read again: the first look reads them. */
    private fun again() {
        if (begun) asked.trySend(Unit)
    }

    /** The first look: the kept songs are read where they are asked for, so a page that shows them does not
     *  start empty. Later readings are made off the main thread. */
    private fun begin() {
        if (begun) return
        synchronized(asked) {
            if (begun) return
            shown.value = now()
            begun = true
            c.scopes.app.launch { for (ask in asked) read() }
        }
    }

    /** One reading at a time, so the one that ends last is the one that started last. */
    private suspend fun read() = reading.withLock {
        shown.value = withContext(c.scopes.io) { now() }
    }

    private fun now(): DownloadsState = DownloadsState(
        revision = revision.incrementAndGet(),
        tracks = Offline.list(c.app),
        bytes = Offline.bytes(c.app),
        pending = Offline.pending(),
    )
}
