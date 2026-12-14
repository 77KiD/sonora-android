package org.sonora.personal.data.services

import android.content.ComponentCallbacks2
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.sonora.personal.Scrobbler
import org.sonora.personal.WriteBack
import org.sonora.personal.data.Container
import org.sonora.personal.data.UiAware
import org.sonora.personal.data.UiLifecycle

/** What the window tells the data layer of its life (the old `onCreate`, `onStart`, `onResume`, `onPause`,
 *  `onStop`, `onDestroy` and `onTrimMemory`, as far as they reached below the screen, and the flag
 *  `foreground`). Each repository that listens is told in the order the old window did its part; the ones the
 *  old window never told come after those, the shared ones first. Called on the main thread. */
internal class EngineUiLifecycle(private val c: Container) : UiLifecycle {
    private val front = MutableStateFlow(false)

    // Counted, because a new window may be made before the one it replaces is let go.
    private var created = 0
    private var started = 0
    /** The screens' own repositories that listen, in the order they were made. */
    private val own = ArrayList<UiAware>()

    override val foreground: StateFlow<Boolean> = front.asStateFlow()

    override fun onCreate() {
        val all = everyone()
        created++
        // The pages and the library kept on the phone are read behind while the window is built; the Spotify
        // account is read back; the player is listened to; then the YouTube Music account is read back, which
        // ends in a sync unless its library was read a short while ago.
        val first = listeners(c.home, c.library, c.playlists, c.accounts, c.playback)
        for (one in first) one.uiCreated()
        (c.accounts as? EngineAccountsRepository)?.restoreYouTube()
        for (one in all) if (first.none { it === one }) one.uiCreated()
    }

    override fun onStart() {
        val all = everyone()
        started++
        tell(all, c.playback) { it.uiStarted() }
    }

    override fun onResume() {
        val all = everyone()
        front.value = true
        val first = listeners(c.downloads)
        for (one in first) one.uiResumed()
        WriteBack.retry(c.app)
        Scrobbler.retry(c.app)
        val player = listeners(c.playback)
        for (one in player) one.uiResumed()
        c.library.clearMissingSoon()
        val accounts = listeners(c.accounts)
        for (one in accounts) one.uiResumed()
        val told = first + player + accounts
        for (one in all) if (told.none { it === one }) one.uiResumed()
    }

    override fun onPause() {
        val all = everyone()
        front.value = false
        tell(all, c.playback) { it.uiPaused() }
    }

    /** Out of sight, nothing is drawn: the service stops telling the window of every half second. */
    override fun onStop() {
        val all = everyone()
        if (started > 0) started--
        tell(all, c.playback) { it.uiStopped() }
    }

    override fun onDestroy() {
        val all = everyone()
        if (created > 0) created--
        tell(all, c.downloads, c.playback, c.accounts) { it.uiDestroyed() }
    }

    /** The covers kept for a quick redraw are let go once the window is out of sight. */
    override fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) c.artwork.trim()
    }

    /** A repository of a screen's own, made by the container's `single`, is told of the window's life from now
     *  on. One made while a window is there hears what it missed first, so that it stands where the ones made
     *  before it stand. The container calls this for each one it makes. */
    internal fun adopt(one: UiAware) {
        c.scopes.app.launch {
            if (own.any { it === one }) return@launch
            own.add(one)
            if (created > 0) one.uiCreated()
            if (started > 0) one.uiStarted()
            if (front.value) one.uiResumed()
        }
    }

    /** Tells [first] in the order given, then every other repository that listens. */
    private inline fun tell(all: List<UiAware>, vararg first: Any, event: (UiAware) -> Unit) {
        val told = listeners(*first)
        for (one in told) event(one)
        for (one in all) if (told.none { it === one }) event(one)
    }

    private fun listeners(vararg ones: Any): List<UiAware> = ones.filterIsInstance<UiAware>()

    /** Every repository that listens, as they stand when an event begins: the shared ones, then the screens'
     *  own. One made while the event is told hears of it through [adopt]. */
    private fun everyone(): List<UiAware> {
        val shared = listeners(
            c.home, c.library, c.playlists, c.accounts, c.playback, c.downloads, c.desktop, c.sync, c.catalog,
            c.settings, c.strings, c.theme, c.artwork, c.avatar, c.pins, c.messages, c.platform,
        )
        return shared + own.filter { one -> shared.none { it === one } }
    }
}
