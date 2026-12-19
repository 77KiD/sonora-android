package org.sonora.personal

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.sonora.personal.data.AppContainer
import org.sonora.personal.data.Sources
import org.sonora.personal.data.core.PackedResources
import org.sonora.personal.data.core.languageContext
import org.sonora.personal.data.spotifyTrackId
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.app.NavViewModel
import org.sonora.personal.ui.app.SonoraApp

/** The one window of the app. It hosts the Compose interface and passes on what only an activity hears: its
 *  life, the intents it is opened with and the two answers the engine asks for itself. */
class MainActivity : ComponentActivity() {
    // getResources() is asked for while the activity is still being made, before this field is set, so it may be
    // null then and the plain resources are given.
    private val packed: PackedResources? = PackedResources()

    private val container: AppContainer by lazy { AppContainer.of(this) }

    /** A downloaded language's words over the app's own; see Languages. */
    override fun getResources(): Resources {
        val base = super.getResources()
        return packed?.get(this, base) ?: base
    }

    /** Below Android 13 the language chosen in the app is laid over the window here. */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(languageContext(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The bridge takes its answers through this window from now on: before the window is started, so that
        // a picker's answer kept across a recreation finds the one who asked.
        container.platform.attach(this)
        super.onCreate(savedInstanceState)
        // A change of dark mode makes the window anew; the colours are read again for it.
        container.theme.refresh()
        container.lifecycle.onCreate()
        // A new window starts on every source, as the old window's field did. One made anew (a change of dark mode
        // or language, or the task brought back after the process ended) keeps its page, and the filter with it.
        if (savedInstanceState == null && container.library.filter.value != Sources.ALL) {
            container.library.setFilter(Sources.ALL)
        }
        setContent { SonoraApp(container) }
        // The intent a window made anew finds is the one it was opened with, already done: the voice query is not
        // played again over what was chosen since, nor the page thrown back to the link. New ones come through
        // onNewIntent.
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** What Sonora was opened for: a voice "play ...", a theme link, or a Spotify song's link, which is put in
     *  the search box of the search page with every source shown, and searched once the listener asks. */
    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == "android.media.action.MEDIA_PLAY_FROM_SEARCH") {
            container.playback.playSearch(intent.getStringExtra(SearchManager.QUERY) ?: "")
            return
        }
        val link = intent.data?.toString() ?: return
        val navigator = NavViewModel.of(this, container)
        if (container.theme.isLink(link)) {
            navigator.show(Overlay.ThemeOffer(link))
            return
        }
        if (spotifyTrackId(link) != null) {
            container.library.setFilter(Sources.ALL)
            navigator.open(Destination.Search(query = link))
        }
    }

    override fun onStart() {
        super.onStart()
        container.lifecycle.onStart()
    }

    override fun onResume() {
        super.onResume()
        container.lifecycle.onResume()
    }

    override fun onPause() {
        super.onPause()
        container.lifecycle.onPause()
    }

    override fun onStop() {
        super.onStop()
        container.lifecycle.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        container.lifecycle.onDestroy()
        container.platform.detach(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        container.lifecycle.onTrimMemory(level)
    }

    /** Only the two screens the engine opens itself answer here: the Spotify sign-in (991) and the Spotify
     *  app's consent (0x5370). Every other question goes through the platform bridge. */
    @Deprecated("The engine starts these two screens with startActivityForResult itself.")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        container.accounts.onActivityResult(requestCode, resultCode, data)
    }
}
