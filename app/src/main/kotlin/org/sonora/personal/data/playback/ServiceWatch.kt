package org.sonora.personal.data.playback

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.sonora.personal.PlaybackService
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.Container

/** The window's side of the playback service: it hears the service's broadcasts (the old `updates` receiver and
 *  `registerUpdates`), tells the service whether the window is in sight and in front, and opens the Spotify app
 *  when the service asks for it (`openSpotify` and its retry). [changed] runs on the main thread each time what
 *  the service says may read differently. Everything here runs on the main thread. */
internal class ServiceWatch(private val c: Container, private val changed: () -> Unit) {
    // A window is counted from uiCreated to uiDestroyed and from uiStarted to uiStopped. Counted, because a new
    // window may be made before the one it replaces is let go, and the receiver must not go with the old one.
    private var windows = 0
    private var inSight = 0
    private var registered = false
    /** Counts the times the last window went: what was put off for a window is not done for the one after it. */
    private var lives = 0

    /** Between uiResumed and uiPaused: the old `foreground`. */
    var front = false
        private set

    /** A window exists: the old `alive`. */
    val alive: Boolean get() = windows > 0

    /** The queue to start again once the Spotify app runs, and when Sonora last opened it. */
    private var retry: List<Track>? = null
    private var retryIndex = 0
    private var opened = 0L

    private val updates = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // The player may have been made after Sonora came back on screen, so it hears again where the window is.
            PlaybackService.playerAway(!front)
            changed()
            val error = intent.getIntExtra("error", 0)
            if (error == R.string.spotify_open_app) openSpotify() else if (error != 0) c.messages.toast(error)
        }
    }

    /** The song the phone's own player holds, whatever is shown. */
    fun track(): Track? = PlaybackService.current

    /** The phone has a song that plays or loads: the old `sounding()`. */
    fun sounding(): Boolean = PlaybackService.current != null && (PlaybackService.playing || PlaybackService.loading)

    /** A key or an order for the phone's own player. */
    fun command(action: String) = PlaybackService.command(c.app, action)

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun created() {
        windows++
        if (registered) return
        registered = true
        val filter = IntentFilter(PlaybackService.UPDATE)
        if (Build.VERSION.SDK_INT >= 33) {
            c.app.registerReceiver(updates, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            // Old Android has no NOT_EXPORTED flag; a signature permission limits senders to this app. Without a
            // handler the broadcast comes on the main thread.
            c.app.registerReceiver(updates, filter, c.app.packageName + ".INTERNAL", null)
        }
    }

    /** In sight, the service tells of every half second. */
    fun started() {
        inSight++
        PlaybackService.watched = true
    }

    /** The window came to the front. [inFront] runs once it counts as in front and before anything else is
     *  done, where the old onResume called awaitDesktop: right after `foreground = true`. */
    fun resumed(inFront: () -> Unit = {}) {
        front = true
        inFront()
        // The queue that could not start because the Spotify app was not running is started again a moment after
        // the listener is back, if the window is still there then.
        val again = retry
        if (!again.isNullOrEmpty()) {
            val at = retryIndex
            val life = lives
            retry = null
            c.scopes.app.launch {
                delay(RETRY_AFTER)
                if (alive && life == lives) PlaybackService.play(c.app, again, at)
            }
        }
        PlaybackService.playerAway(false)
    }

    /** The window left the front. [leaving] runs once it no longer counts as in front and before the player is
     *  told, where the old onPause called leaveDesktop: right after `foreground = false`. */
    fun paused(leaving: () -> Unit = {}) {
        front = false
        leaving()
        PlaybackService.playerAway(true)
    }

    /** Out of sight, nothing is drawn: the service stops telling the window of every half second. */
    fun stopped() {
        if (inSight > 0) inSight--
        if (inSight == 0) PlaybackService.watched = false
    }

    /** True when the window that went was the last one: what was kept for it is let go, as its fields were. */
    fun destroyed(): Boolean {
        if (windows > 0) windows--
        if (windows > 0) return false
        PlaybackService.playerAway(true)
        if (registered) {
            registered = false
            c.app.unregisterReceiver(updates)
        }
        lives++
        retry = null
        opened = 0L
        return true
    }

    /** Opens the Spotify app, whose Connect device plays Spotify songs, then retries on return. */
    private fun openSpotify() {
        val launch = c.app.packageManager.getLaunchIntentForPackage(SPOTIFY_APP)
        if (launch == null) {
            c.messages.toast(R.string.spotify_app_missing)
            return
        }
        // Opened less than a minute ago and asked for again: the Spotify app is not what is missing, and the
        // listener is not sent back and forth between the two apps.
        if (!front || System.currentTimeMillis() - opened < OPEN_EVERY) {
            c.messages.toast(R.string.spotify_app_offline)
            return
        }
        val queue = PlaybackService.queue()
        val now = PlaybackService.current
        var at = 0
        // The last place the song stands at in the queue, as it always was; the start with no song.
        if (now != null) for (i in queue.indices) if (queue[i].key() == now.key()) at = i
        retry = queue
        retryIndex = at
        opened = System.currentTimeMillis()
        c.messages.toast(R.string.spotify_open_app)
        // Nothing was opened: there is no coming back to wait for.
        if (!c.platform.start(launch)) retry = null
    }

    private companion object {
        const val SPOTIFY_APP = "com.spotify.music"
        const val OPEN_EVERY = 60_000L
        const val RETRY_AFTER = 2500L
    }
}
