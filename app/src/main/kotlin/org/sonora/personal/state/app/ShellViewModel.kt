package org.sonora.personal.state.app

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import kotlinx.coroutines.flow.StateFlow
import org.sonora.personal.data.Container
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.ThemeState
import org.sonora.personal.data.UiText
import java.util.UUID

/** What the window's frame shows around the page (the title bar's account picture, the status line, which
 *  sideways panels are unfolded, the theme), and the ViewModels of each page, overlay and full screen player
 *  that is open. It lives in the activity's ViewModelStore, so all of it outlives a window made anew. */
class ShellViewModel(private val c: Container) : ViewModel() {
    val theme: StateFlow<ThemeState> get() = c.theme.theme
    /** The status line under the title bar: sync progress and search notices, hidden when idle. */
    val notice: StateFlow<UiText?> get() = c.messages.notice
    /** userIcon's picture: the listener's own, or none for the plain glyph. */
    val avatar: StateFlow<Bitmap?> get() = c.avatar.picture
    val sideOpen: StateFlow<Boolean> get() = c.settings.flow(Prefs.SideOpen)
    val queueOpen: StateFlow<Boolean> get() = c.settings.flow(Prefs.QueueOpen)

    /** toggleSide(): the sideways sidebar folds or unfolds; the pages follow the new width by themselves. */
    fun toggleSide() {
        c.settings.set(Prefs.SideOpen, !c.settings.get(Prefs.SideOpen))
    }

    /** toggleQueue(): the sideways queue column folds or unfolds, and the video moves with it. */
    fun toggleQueue() {
        c.settings.set(Prefs.QueueOpen, !c.settings.get(Prefs.QueueOpen))
    }

    /** Names the saved interface state of this process's entries. A window made anew in the same process finds
     *  its entries' scroll places again; one made after the process was ended starts afresh, as the old window
     *  did, and an entry of the new process never gets what an old entry with the same number had saved. */
    val session: String = UUID.randomUUID().toString()

    /** The ViewModels of every entry on screen or under it, by the entry's key. */
    private val stores = HashMap<Any, EntryOwner>()

    /** The owner of the ViewModels of the entry [key]: made on first use, the same one until [keep] lets the
     *  entry go. */
    fun owner(key: Any): ViewModelStoreOwner = stores.getOrPut(key) { EntryOwner() }

    /** Clears the ViewModels of every entry whose key is not in [live], and says which keys went. */
    fun keep(live: Set<Any>): List<Any> {
        val gone = stores.keys.filter { it !in live }
        for (key in gone) stores.remove(key)?.viewModelStore?.clear()
        return gone
    }

    override fun onCleared() {
        for (owner in stores.values) owner.viewModelStore.clear()
        stores.clear()
    }

    private class EntryOwner : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }
}
