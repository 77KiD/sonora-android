package org.sonora.personal.state.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container
import org.sonora.personal.data.DetailRequest
import org.sonora.personal.data.Outcome
import org.sonora.personal.data.Pin
import org.sonora.personal.data.Playlist
import org.sonora.personal.data.PlaylistsRepository
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.Sources
import org.sonora.personal.data.albumKey
import org.sonora.personal.data.firstArtist
import org.sonora.personal.data.text
import org.sonora.personal.state.AppActions
import org.sonora.personal.state.AppNavigator
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay

/** Launches on c.scopes.app; holds no view and no activity (permissions and intents go through c.platform). */
class DefaultAppActions(private val c: Container, private val navigator: AppNavigator) : AppActions {

    private val pulling = MutableStateFlow(false)
    override val refreshing: StateFlow<Boolean> = pulling.asStateFlow()

    /** How many pulls still turn the spinner. Read and written on the main thread only. */
    private var pulls = 0

    /** The question for the notification permission while it is on screen: a second key press asks no second time. */
    private var asking: Job? = null

    override fun play(tracks: List<Track>, index: Int) {
        if (index < 0 || index >= tracks.size) return
        if (!c.accounts.signedIn(tracks[index].source)) {
            c.messages.toast(R.string.login)
            return
        }
        requestNotificationPermission()
        c.playback.play(tracks, index)
    }

    override fun playAll(tracks: List<Track>, shuffled: Boolean) {
        if (tracks.isEmpty()) return
        val queue = tracks.toList()
        // The player lays a new queue out by its shuffle flag, so the flag is written before the queue is handed
        // over, also when the song then turns out not to be playable for want of a sign-in.
        c.playback.setShuffle(shuffled)
        play(queue, if (shuffled) Random.nextInt(queue.size) else 0)
    }

    override fun radio(track: Track, fallback: List<Track>) {
        if (!c.accounts.signedIn(track.source)) {
            c.messages.toast(R.string.login)
            return
        }
        requestNotificationPermission()
        val key = track.key()
        // A list holds thousands of songs of a handful of services: each service is asked once.
        val signed = HashMap<String, Boolean>()
        val rest = fallback.filter { it.key() != key && signed.getOrPut(it.source) { c.accounts.signedIn(it.source) } }
        c.playback.radio(track, rest)
    }

    override fun enqueue(track: Track) {
        requestNotificationPermission()
        c.playback.enqueue(track)
        c.messages.toast(R.string.added_queue)
    }

    override fun toggleFavorite(track: Track) {
        c.library.toggleFavorite(track)
    }

    override fun download(tracks: List<Track>) {
        val wanted = tracks.filter { c.downloads.can(it) && !c.downloads.has(it) && !c.downloads.waiting(it) }
        if (wanted.isEmpty()) {
            c.messages.toast(R.string.download_all_have)
            return
        }
        if (c.settings.get(Prefs.DownloadWifi) && c.downloads.metered()) {
            c.messages.toast(R.string.download_metered)
            return
        }
        c.downloads.want(wanted)
        c.messages.toast(text(R.string.download_started, wanted.size), long = false)
    }

    override fun downloadAll(tracks: List<Track>) {
        navigator.show(Overlay.DownloadAll(tracks))
    }

    override fun openPlaylist(playlist: Playlist) {
        // A playlist of the phone's own needs no account. Of the others, a kind that is neither Spotify nor one
        // of the servers has always been taken for YouTube's.
        val account = when (playlist.source) {
            Sources.LOCAL -> null
            Sources.SPOTIFY, in ServerKinds -> playlist.source
            else -> Sources.YOUTUBE
        }
        if (account != null && !c.accounts.signedIn(account)) {
            navigator.open(Destination.Accounts)
            return
        }
        navigator.open(Destination.Detail(DetailRequest.OfPlaylist(playlist)))
    }

    override fun goAlbum(track: Track) {
        if (!c.catalog.has(track.source)) {
            libraryAlbum(track)
            return
        }
        c.messages.notice(text(R.string.loading))
        // On the application scope: the album opens when the answer comes, also when the listener has moved on.
        c.scopes.app.launch {
            val album = c.catalog.albumOf(track)
            c.messages.notice(null)
            // The old answer opened the album wherever the listener was by then: no check of the page here.
            if (album == null) openLibraryAlbum(track, null) else openPlaylist(album)
        }
    }

    override fun libraryAlbum(track: Track) {
        val from = here()
        c.scopes.app.launch { openLibraryAlbum(track, from) }
    }

    private suspend fun openLibraryAlbum(track: Track, from: Long?) {
        val tracks = c.library.ownAlbum(track)
        if (tracks.isEmpty()) {
            c.messages.toast(R.string.catalog_none)
            return
        }
        if (from == null || from == here()) openSongs(R.string.album_label, track.album, firstArtist(track), tracks)
    }

    override fun goArtist(track: Track) {
        val name = firstArtist(track)
        val from = here()
        c.scopes.app.launch {
            val own = c.library.ownArtist(name)
            if (c.catalog.has(track.source)) {
                // The detail page asks the service and falls back on the library's songs by itself.
                if (from == here()) navigator.open(Destination.Detail(DetailRequest.ArtistOf(track, own)))
            } else if (own.isEmpty()) {
                c.messages.toast(R.string.catalog_none)
            } else if (from == here()) {
                openSongs(R.string.artist_label, name, "", own)
            }
        }
    }

    override fun openPin(pin: Pin) {
        when (pin.kind) {
            "favorites" -> navigator.open(Destination.Favorites)
            "playlist" -> {
                // The stored playlists come first, so that a renamed or re-synced playlist opens as it is now.
                val found = c.playlists.all.value.firstOrNull { it.key == pin.key } ?: pin.playlist
                if (found != null) openPlaylist(found)
            }
            "album" -> {
                val from = here()
                c.scopes.app.launch {
                    val tracks = librarySongs { albumKey(it) == pin.key }
                    if (tracks.isEmpty()) {
                        c.messages.toast(R.string.pin_missing)
                    } else if (from == here()) {
                        val first = tracks[0]
                        openSongs(R.string.album_label, first.album, firstArtist(first), tracks)
                    }
                }
            }
            "artist" -> {
                val from = here()
                c.scopes.app.launch {
                    val tracks = librarySongs { firstArtist(it).equals(pin.key, ignoreCase = true) }
                    if (tracks.isEmpty()) c.messages.toast(R.string.pin_missing)
                    else if (from == here()) openSongs(R.string.artist_label, pin.key, "", tracks)
                }
            }
        }
    }

    /** The library's songs of signed-in services that [match], once the library has been read. */
    private suspend fun librarySongs(match: (Track) -> Boolean): List<Track> {
        val songs = c.library.all.first { it.loaded }.songs
        val signed = HashMap<String, Boolean>()
        for (song in songs) if (song.source !in signed) signed[song.source] = c.accounts.signedIn(song.source)
        return withContext(c.scopes.default) { songs.filter { signed[it.source] == true && match(it) } }
    }

    /** The page shown now. The old code opened a library album or artist in the same call as the tap; here the
     *  songs are read first, so the page is opened only if the listener has not gone to another one meanwhile. */
    private fun here(): Long = navigator.state.value.current.id

    /** A detail page of songs already in hand; the first of them lends its cover. */
    private fun openSongs(kind: Int, title: String, meta: String, tracks: List<Track>) {
        navigator.open(Destination.Detail(DetailRequest.Songs(text(kind), title, meta, tracks[0], "", tracks)))
    }

    override fun togglePin(pin: Pin) {
        val pinned = c.pins.toggle(pin)
        // A pin of an old build for the favourites has no title of its own.
        val title: Any = if (pin.kind == "favorites") text(R.string.favorites) else pin.title
        c.messages.toast(text(if (pinned) R.string.pinned_toast else R.string.unpinned_toast, title), long = false)
    }

    override fun playlistJob(done: Int, after: (() -> Unit)?, job: suspend PlaylistsRepository.() -> Outcome<Unit>) {
        // On the application scope: a change that was sent is seen through although its dialog has closed.
        c.scopes.app.launch {
            when (val outcome = c.playlists.job()) {
                is Outcome.Done -> {
                    c.messages.toast(done)
                    after?.invoke()
                }
                is Outcome.Failed -> c.messages.toast(outcome.message)
            }
        }
    }

    override fun selectSource(source: String) {
        c.library.setFilter(source)
    }

    override fun afterImport() {
        c.library.setFilter(Sources.ALL)
        navigator.open(Destination.Songs)
    }

    override fun scanPhone() {
        c.scopes.app.launch { scan() }
    }

    private suspend fun scan() {
        c.messages.notice(text(R.string.loading))
        val outcome = c.library.scanPhone()
        c.messages.notice(null)
        when (outcome) {
            is Outcome.Done -> {
                afterImport()
                c.messages.toast(text(R.string.imported, outcome.value), long = false)
            }
            is Outcome.Failed -> c.messages.toast(outcome.message)
        }
    }

    override fun refresh(sync: Boolean, pageWork: suspend () -> Unit) {
        val began = SystemClock.elapsedRealtime()
        Log.i("Sonora", "page " + navigator.state.value.current.destination.id + " pulled down, read again")
        // The phone's own songs are looked for again only when they alone are shown, and never by asking for
        // the permission from here.
        val phone = sync && c.library.filter.value == Sources.LOCAL && c.platform.granted(audioPermission())
        // Set before anything is launched: the page looks at the flag as soon as this returns.
        pulls++
        pulling.value = true
        // The reading and the spinner are two jobs: the spinner gives up after a while, the reading goes on.
        val reading = c.scopes.app.launch {
            if (sync) launch { c.sync.syncShown() }
            if (phone) launch { scan() }
            launch { pageWork() }
        }
        c.scopes.app.launch {
            withTimeoutOrNull(REFRESH_LONGEST_MS) {
                delay(REFRESH_SHORTEST_MS)
                reading.join()
                c.sync.busy.first { it.isEmpty() }
            }
            pulls--
            pulling.value = pulls > 0
            val busy = reading.isActive || c.sync.busy.value.isNotEmpty()
            Log.i("Sonora", "read again in " + (SystemClock.elapsedRealtime() - began) + "ms" +
                (if (busy) ", still reading" else ""))
        }
    }

    override fun openUrl(url: String) {
        if (!c.platform.start(Intent(Intent.ACTION_VIEW, Uri.parse(url)))) c.messages.toast(R.string.open_link_failed)
    }

    override fun loginSpotify() {
        if (!c.accounts.loginSpotify()) navigator.show(Overlay.SpotifyClient)
    }

    override fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33 || c.platform.granted(Manifest.permission.POST_NOTIFICATIONS)) return
        // Asked again on every key while it is not granted; the system itself stops showing the question after
        // two refusals. The answer changes nothing: the song plays either way.
        if (asking?.isActive == true) return
        asking = c.scopes.app.launch { c.platform.permission(Manifest.permission.POST_NOTIFICATIONS) }
    }

    private fun audioPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
}

/** The services signed in to through a server or web account (the engine's MediaServer.KINDS). */
private val ServerKinds = setOf(
    Sources.APPLEMUSIC, Sources.TIDAL, Sources.DEEZER, Sources.JELLYFIN, Sources.PLEX, Sources.SUBSONIC,
)

/** The spinner of a pull turns at least this long, so that it is seen at all. */
private const val REFRESH_SHORTEST_MS = 700L

/** The spinner of a pull gives up after this long, whatever is still being read. */
private const val REFRESH_LONGEST_MS = 20_000L

