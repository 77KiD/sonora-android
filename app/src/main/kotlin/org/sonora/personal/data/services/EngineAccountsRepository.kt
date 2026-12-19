package org.sonora.personal.data.services

import android.app.Activity
import android.content.Intent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.personal.MediaServer
import org.sonora.personal.SpotifyAccount
import org.sonora.personal.SpotifyRemote
import org.sonora.personal.SpotifyWeb
import org.sonora.personal.SyncDiagnostics
import org.sonora.personal.YouTubeAccount
import org.sonora.personal.data.AccountsRepository
import org.sonora.personal.data.Container
import org.sonora.personal.data.ServiceState
import org.sonora.personal.data.Sources
import org.sonora.personal.data.UiAware
import org.sonora.personal.data.core.engine
import org.sonora.personal.data.text

/** Which services are signed in, and the two accounts the window itself kept (the old `account`, `youtube`,
 *  `signedIn`, `restoreYouTube`, `loginSpotify`, `askSpotifyRemote`, the Spotify listener's `changed()` and
 *  `error(int)`, and the two results the engine's own sign-in screens send back to the window).
 *
 *  Of a [ServiceState], `busy` and `status` are Spotify's own: the account is signing in, and what it says of
 *  itself. Whether a library is being read is the sync repository's to say. */
internal class EngineAccountsRepository(private val c: Container) :
    AccountsRepository, UiAware, SpotifyAccount.Listener {
    private val account: SpotifyAccount get() = c.engine.spotify
    private val youtube: YouTubeAccount get() = c.engine.youtube

    // Read when somebody first asks: asking a service whether it is signed in opens its key store.
    private val shown by lazy { MutableStateFlow(read()) }

    /** The windows there are, counted because a new one may be made before the one it replaces is let go. More
     *  than none is the old `alive`. */
    private var windows = 0
    /** Whether the Spotify account was ready when it last said it changed: a sync starts once when it becomes so. */
    private var spotifyWasReady = false
    /** Once a Spotify account is linked, the Spotify app asks the user once to let Sonora control it directly. */
    private var remoteAsked = false

    override val services: StateFlow<Map<String, ServiceState>> get() = shown

    private val switches = MutableSharedFlow<String>(extraBufferCapacity = 4)
    override val switched: SharedFlow<String> get() = switches

    override fun switched(source: String) {
        switches.tryEmit(source)
    }

    /** A service has anything to show only while it is signed in. */
    override fun signedIn(source: String): Boolean = when {
        source == Sources.SPOTIFY -> account.ready
        source == Sources.YOUTUBE -> youtube.ready
        MediaServer.`is`(source) -> MediaServer.ready(c.app, source)
        else -> true
    }

    override fun refresh() {
        shown.value = read()
    }

    /** Signing in needs the Client ID of an app the user registered; without one, that is asked for first. */
    override fun loginSpotify(): Boolean {
        c.app.getSharedPreferences("spotify_library", 0).edit().remove("synced_at").apply()
        if (!account.web()) return false
        c.platform.withActivity { account.login(it) }
        return true
    }

    override fun youtubeSignedIn() {
        // A fresh sign-in is always followed by a sync, however lately the library was read.
        c.app.getSharedPreferences("youtube_library", 0).edit().remove("synced_at").apply()
        restoreYouTube()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode == SpotifyRemote.AUTHORIZE) {
            c.platform.withActivity { SpotifyRemote.authorized(it, resultCode, data) }
            return true
        }
        if (requestCode == SpotifyAccount.AUTH_REQUEST) {
            if (resultCode == Activity.RESULT_OK) {
                // A sync of the account signed in before is dropped; the account saying it changed starts the
                // new one.
                c.sync.cancel(Sources.SPOTIFY)
                spotifyWasReady = false
            }
            return true
        }
        return false
    }

    /** The window is being made: it hears of the Spotify account from now on, and the account is read back. */
    override fun uiCreated() {
        windows++
        account.attach(this)
        account.restore()
    }

    override fun uiResumed() {
        account.attach(this)
        askSpotifyRemote()
    }

    override fun uiDestroyed() {
        if (windows > 0) windows--
        if (windows > 0) return
        account.detach(this)
        // What the window that went knew of the account goes with it, as its field did.
        spotifyWasReady = false
    }

    /** Reads the YouTube Music account back and, when it is there and its library was not read lately, reads
     *  the library. The stored playlists are shown first: they need no network. Called when a window is made
     *  and after a sign-in. */
    internal fun restoreYouTube() {
        if (Sources.YOUTUBE in c.sync.busy.value) return
        c.scopes.app.launch {
            val restored = c.sync.busyWhile(Sources.YOUTUBE) {
                c.playlists.reload()
                withContext(c.scopes.io) {
                    try {
                        youtube.restore()
                        youtube.ready
                    } catch (e: Exception) {
                        SyncDiagnostics.record(c.app, "youtube", "restore", SyncDiagnostics.code(e), -1)
                        false
                    }
                }
            }
            refresh()
            if (windows == 0) return@launch
            settle()
            if (restored && !c.sync.syncedLately(Sources.YOUTUBE)) c.sync.sync(Sources.YOUTUBE)
        }
    }

    /** The Spotify account says it changed: a sync on becoming signed in, unless the library was read a short
     *  while ago. */
    override fun changed() {
        refresh()
        if (windows == 0) return
        settle()
        if (account.ready && !spotifyWasReady) {
            spotifyWasReady = true
            if (!c.sync.syncedLately(Sources.SPOTIFY)) c.sync.sync(Sources.SPOTIFY)
        } else if (!account.ready) {
            spotifyWasReady = false
        }
    }

    override fun error(message: Int) {
        if (windows > 0) c.messages.toast(message)
    }

    private fun askSpotifyRemote() {
        if (remoteAsked || SpotifyRemote.authorized(c.app) || !SpotifyWeb.ready(c.app)) return
        c.scopes.app.launch {
            delay(REMOTE_ASK_AFTER)
            if (windows > 0 && c.lifecycle.foreground.value && !remoteAsked) {
                remoteAsked = true
                c.platform.withActivity { SpotifyRemote.authorize(it) }
            }
        }
    }

    /** Where the old window drew its status line anew: a passing line of a sync goes. */
    private fun settle() {
        (c.sync as? EngineSyncRepository)?.settle()
    }

    private fun read(): Map<String, ServiceState> {
        val out = LinkedHashMap<String, ServiceState>()
        for (source in Sources.FILTERS) {
            if (source == Sources.ALL) continue
            out[source] = if (source == Sources.SPOTIFY) {
                ServiceState(source, account.ready, account.busy, text(account.status))
            } else {
                ServiceState(source, signedIn(source))
            }
        }
        return out
    }

    private companion object {
        const val REMOTE_ASK_AFTER = 1500L
    }
}
