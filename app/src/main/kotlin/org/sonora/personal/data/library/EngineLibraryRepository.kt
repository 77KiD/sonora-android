package org.sonora.personal.data.library

import android.content.SharedPreferences
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.sonora.personal.Library
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.LibraryEdit
import org.sonora.personal.data.LibraryRepository
import org.sonora.personal.data.LibraryState
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.Pref
import org.sonora.personal.data.SongSort
import org.sonora.personal.data.Sources
import org.sonora.personal.data.UiAware
import org.sonora.personal.data.albumKey
import org.sonora.personal.data.core.engine
import org.sonora.personal.data.firstArtist
import org.sonora.personal.data.text

/** The songs, the favorites and the songs played lately, and which of them the source filter shows (the old
 *  `library`, `source`, `selectSource`, `filtered`, `warmLibrary`, `clearMissingSoon`, `ownAlbum`, `ownArtist`
 *  and the sorting of `sortSongs`). The engine keeps the stores; this reads them off the main thread and says
 *  when they changed. */
internal class EngineLibraryRepository(private val c: Container) : LibraryRepository, UiAware {
    private val library: Library by lazy { c.engine.library }

    private val chosen = MutableStateFlow(Sources.ALL)
    private val stored = MutableStateFlow(LibraryState())
    private val visible = MutableStateFlow(LibraryState())
    // Nothing is replayed: only a page that is open when a song changes follows the change.
    private val changes = MutableSharedFlow<LibraryEdit>(
        replay = 0, extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private val begun = AtomicBoolean()
    /** Asks for the stores to be read again; asking many times in a row is one reading. */
    private val asked = Channel<Unit>(Channel.CONFLATED)
    private val reading = Mutex()
    /** Counts the favorites changed here ahead of the stores being read again. */
    private val patches = AtomicInteger()
    private val memo = SortMemo()
    private var missingAt = 0L

    // The stores hold their listeners weakly, so this one is kept here. It hears every write, also the player's
    // (a song that starts joins the history; the notification and the widget change a favorite).
    private val watcher = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> invalidate() }

    override val filter: StateFlow<String> get() = chosen

    override val all: StateFlow<LibraryState>
        get() {
            begin()
            return stored
        }

    override val shown: StateFlow<LibraryState>
        get() {
            begin()
            return visible
        }

    override val edits: SharedFlow<LibraryEdit> = changes.asSharedFlow()

    /** The window is being made: the library is read behind it, so the first page finds it read. */
    override fun uiCreated() {
        begin()
    }

    override fun setFilter(source: String) {
        chosen.value = source
        show()
    }

    override fun filtered(tracks: List<Track>): List<Track> = kept(tracks, chosen.value, HashMap())

    override fun isFavorite(track: Track): Boolean {
        val state = stored.value
        // Before the favorites were read the store itself is asked, which is what the key set is made from.
        return if (state.loaded) track.key() in state.favoriteKeys else library.favorite(track)
    }

    override fun toggleFavorite(track: Track) {
        val was = library.favorite(track)
        // Counted before the store is written: a reading that began before the change is then known to be old.
        patches.incrementAndGet()
        library.toggleFavorite(track)
        // The heart turns at once; the lists as the engine keeps them follow when the stores are read again.
        val key = track.key()
        stored.update { state ->
            when {
                !state.loaded -> state
                was -> state.copy(
                    favorites = state.favorites.filterNot { it.key() == key },
                    favoriteKeys = state.favoriteKeys - key,
                )
                else -> state.copy(
                    favorites = (state.favorites.filterNot { it.key() == key } + track)
                        .sortedWith { a, b -> a.title.compareTo(b.title, ignoreCase = true) },
                    favoriteKeys = state.favoriteKeys + key,
                )
            }
        }
        show()
        invalidate()
    }

    override fun sortOf(list: Pref<String>): SongSort = storedSort(list, c.settings.get(list))

    override suspend fun sorted(tracks: List<Track>, order: SongSort): List<Track> {
        // The library's own order, source by source, is the list as it was given.
        if (order == SongSort.Default) return tracks
        memo.find(order, tracks)?.let { return it }
        // Asking when the songs were added also notes the ones seen for the first time.
        val added = if (order.byDate()) withContext(c.scopes.io) { library.addedTimes(tracks) } else emptyMap()
        val sorted = withContext(c.scopes.default) { inOrder(tracks, order, added) }
        memo.keep(order, tracks, sorted)
        return sorted
    }

    override suspend fun ownAlbum(track: Track): List<Track> {
        if (track.album.trim { it <= ' ' }.isEmpty()) return emptyList()
        val key = albumKey(track)
        return own { albumKey(it) == key }
    }

    override suspend fun ownArtist(name: String): List<Track> {
        if (name.isEmpty()) return emptyList()
        return own { firstArtist(it).equals(name, ignoreCase = true) }
    }

    override suspend fun removeLocal(track: Track) = lasting {
        withContext(c.scopes.io) {
            // Read and written in one go, so a song added meanwhile is not written away.
            synchronized(library) {
                val all = library.read()
                all.removeIf { it.id == track.id }
                library.save(all)
            }
        }
        read()
        changes.tryEmit(LibraryEdit.Removed(track))
        Unit
    }

    override suspend fun retag(track: Track, title: String, artist: String, album: String, filed: Boolean): Track =
        lasting {
            val next = withContext(c.scopes.io) { library.retag(track, title, artist, album, filed) }
            read()
            changes.tryEmit(LibraryEdit.Retagged(next))
            next
        }

    override suspend fun scanPhone(): Outcome<Int> = lasting {
        val found: Int? = withContext(c.scopes.io) {
            try {
                val added = library.scan()
                library.add(added)
                added.size
            } catch (refused: Exception) {
                null
            }
        }
        if (found == null) {
            Outcome.Failed(text(R.string.permission_denied))
        } else {
            read()
            Outcome.Done(found)
        }
    }

    override fun invalidate() {
        // The first reading is the one asked for when it starts with this call.
        if (!begin()) asked.trySend(Unit)
    }

    /** Looks for songs whose files are gone, which opens every one of the phone's own songs in the queue, the
     *  history and the favorites: once in ten minutes is enough, not each time the window comes to the front. */
    override fun clearMissingSoon() {
        val now = SystemClock.elapsedRealtime()
        synchronized(this) {
            if (missingAt != 0L && now - missingAt < MISSING_EVERY) return
            missingAt = now
        }
        c.scopes.app.launch {
            if (withContext(c.scopes.io) { library.clearMissing() }) invalidate()
        }
    }

    /** Starts the first reading and everything that follows the library from then on. False when that was
     *  started before. Nothing of another repository is touched before the first reading is back, so this may
     *  be called while the container is still putting the repositories together. */
    private fun begin(): Boolean {
        if (!begun.compareAndSet(false, true)) return false
        c.scopes.app.launch {
            read(watch = true)
            // Signing a service in or out changes which songs are shown.
            launch { c.accounts.services.collect { show() } }
            for (ask in asked) read()
        }
        return true
    }

    /** Reads the stores off the main thread and shows what they hold. One reading at a time, so the one that
     *  ends last is the one that started last. */
    private suspend fun read(watch: Boolean = false) = reading.withLock {
        while (true) {
            val patched = patches.get()
            val now = withContext(c.scopes.io) {
                if (watch) {
                    for (name in STORES) c.app.getSharedPreferences(name, 0).registerOnSharedPreferenceChangeListener(watcher)
                }
                val favorites: List<Track> = library.favorites(Sources.ALL)
                LibraryState(
                    loaded = true,
                    songs = library.all(),
                    favorites = favorites,
                    history = library.history(Sources.ALL),
                    favoriteKeys = favorites.mapTo(HashSet()) { it.key() },
                )
            }
            // A favorite changed while the stores were being read: what was read may be from before it and
            // would turn the heart back for a moment. The stores are read once more.
            if (patched != patches.get()) continue
            val was = stored.value
            stored.value = LibraryState(
                loaded = true,
                songs = same(now.songs, was.songs),
                favorites = same(now.favorites, was.favorites),
                history = same(now.history, was.history),
                favoriteKeys = if (now.favoriteKeys == was.favoriteKeys) was.favoriteKeys else now.favoriteKeys,
            )
            show()
            break
        }
    }

    /** Works out what the filter shows of the library as it stands. */
    private fun show() = synchronized(visible) {
        val whole = stored.value
        val source = chosen.value
        val signed = HashMap<String, Boolean>()
        val was = visible.value
        visible.value = LibraryState(
            loaded = whole.loaded,
            songs = same(kept(whole.songs, source, signed), was.songs),
            favorites = same(kept(whole.favorites, source, signed), was.favorites),
            history = same(kept(whole.history, source, signed), was.history),
            // Every favorite, shown or not: a heart is drawn by it wherever a song appears.
            favoriteKeys = whole.favoriteKeys,
        )
    }

    /** The songs of [source] ("all" = of every source) whose service is signed in, in order: a service has
     *  anything to show only while it is signed in. The list itself when nothing is left out. */
    private fun kept(tracks: List<Track>, source: String, signed: HashMap<String, Boolean>): List<Track> {
        val every = source == Sources.ALL
        val out = ArrayList<Track>(tracks.size)
        for (track in tracks) if ((every || source == track.source) && signedIn(track.source, signed)) out.add(track)
        return if (out.size == tracks.size) tracks else out
    }

    /** Each service is asked once for a whole list. */
    private fun signedIn(source: String, signed: HashMap<String, Boolean>): Boolean =
        signed.getOrPut(source) { c.accounts.signedIn(source) }

    /** The library's songs of signed-in services that [wanted] picks, as the library holds them now. */
    private suspend fun own(wanted: (Track) -> Boolean): List<Track> {
        val songs: List<Track> = withContext(c.scopes.io) { library.all() }
        val signed = HashMap<String, Boolean>()
        return songs.filter { signedIn(it.source, signed) && wanted(it) }
    }

    /** Runs a change to the library to its end, whether or not the screen that asked for it is still there. */
    private suspend fun <T> lasting(work: suspend () -> T): T = c.scopes.app.async { work() }.await()

    /** The list already shown when the new one holds the same songs in the same order, so that a page is not
     *  drawn again for a reading that brought nothing new. */
    private fun same(now: List<Track>, was: List<Track>): List<Track> = if (now == was) was else now

    private companion object {
        const val MISSING_EVERY = 10 * 60 * 1000L
        /** The stores the library is made of. */
        val STORES = arrayOf("library", "synced_library", "favorites", "history")
    }
}
