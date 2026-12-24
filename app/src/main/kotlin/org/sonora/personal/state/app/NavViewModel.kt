package org.sonora.personal.state.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.sonora.personal.data.Container
import org.sonora.personal.data.PlayerMode
import org.sonora.personal.data.Prefs
import org.sonora.personal.state.AppNavigator
import org.sonora.personal.state.Destination
import org.sonora.personal.state.NavEntry
import org.sonora.personal.state.NavState
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.OverlayEntry

/** The page switch of the old window (`open`, `openDetail`, `goBack`, `onBackPressed`, `openNowPlaying` and the
 *  fields `page`, `returnPage`, `accountsReturn`, `detailStack`, `nowPlaying`), kept in the activity's
 *  ViewModelStore so that a window made anew opens where the last one was. */
class NavViewModel(private val c: Container) : ViewModel(), AppNavigator {
    /** One counter for pages and overlays, so that no two entries ever share an id, and a page opened again is a
     *  new entry with ViewModels and saved state of its own. */
    private var made = 0L

    private val nav = MutableStateFlow(NavState(current = NavEntry(next(), startPage())))

    override val state: StateFlow<NavState> = nav.asStateFlow()

    private fun next(): Long = ++made

    /** The page to open on: home, or where Sonora was left, as the start setting chooses. A stored name the
     *  window cannot draw opens home, as drawRows did with an unknown page. */
    private fun startPage(): Destination {
        if (c.settings.get(Prefs.StartPage) != "last") return Destination.Home
        return Destination.of(c.settings.get(Prefs.LastPage)) ?: Destination.Home
    }

    override fun open(destination: Destination) {
        if (destination.id in Destination.REMEMBERED) c.settings.set(Prefs.LastPage, destination.id)
        nav.update { now ->
            val from = now.current.destination
            if (destination is Destination.Detail) {
                if (from is Destination.Detail) {
                    // A detail page opened from another is gone back to, so an artist's album returns to the
                    // artist; the oldest of more than twelve is let go.
                    val below = (now.below + now.current).takeLast(MaxDetails)
                    now.copy(current = NavEntry(next(), destination), below = below)
                } else {
                    now.copy(current = NavEntry(next(), destination), below = emptyList(), returnTo = returnable(from))
                }
            } else {
                // Opening the accounts page from a detail page returns to the page under the detail page. Coming
                // back to it from a detail page opened on it keeps where it returns to, so Back cannot go round
                // from the accounts page to itself.
                val under = if (from is Destination.Detail) now.returnTo else from
                val accountsReturn = if (destination is Destination.Accounts && from !is Destination.Accounts &&
                    under !is Destination.Accounts
                ) {
                    returnable(under)
                } else {
                    now.accountsReturn
                }
                now.copy(current = NavEntry(next(), destination), below = emptyList(), accountsReturn = accountsReturn)
            }
        }
        // A new page starts with an empty status line.
        c.messages.notice(null)
    }

    override fun goBack() {
        val now = nav.value
        when (now.current.destination) {
            is Destination.Detail -> {
                val under = now.below.lastOrNull()
                if (under == null) {
                    open(now.returnTo)
                    return
                }
                // The page under it comes back as it was left: same entry, same ViewModels, same scroll.
                nav.update { it.copy(current = under, below = it.below.dropLast(1)) }
                c.messages.notice(null)
            }
            is Destination.Accounts -> open(now.accountsReturn)
            is Destination.Scrobbling -> open(Destination.Settings)
            // Any other page has nowhere to go back to.
            else -> Unit
        }
    }

    override fun back(): Boolean {
        val now = nav.value
        // An overlay that draws nothing while it waits is passed by: Back is for what the listener sees.
        val top = now.overlays.lastOrNull { !it.quiet }
        if (top != null) {
            dismiss(top.id)
            return true
        }
        if (now.playerOpen) {
            closePlayer()
            return true
        }
        return when (now.current.destination) {
            is Destination.Detail, is Destination.Accounts, is Destination.Scrobbling -> {
                goBack()
                true
            }
            is Destination.GenrePage -> {
                open(Destination.Search())
                true
            }
            is Destination.Home -> false
            else -> {
                open(Destination.Home)
                true
            }
        }
    }

    override fun show(overlay: Overlay) {
        nav.update { now ->
            // The same dialog or drawer asked for twice while it is up stays one.
            if (now.overlays.any { it.overlay == overlay }) now
            else now.copy(overlays = now.overlays + OverlayEntry(next(), overlay))
        }
    }

    override fun dismiss(id: Long) {
        nav.update { now ->
            if (now.overlays.none { it.id == id }) now else now.copy(overlays = now.overlays.filter { it.id != id })
        }
    }

    override fun quiet(id: Long, quiet: Boolean) {
        nav.update { now ->
            if (now.overlays.none { it.id == id && it.quiet != quiet }) now
            else now.copy(overlays = now.overlays.map { if (it.id == id) it.copy(quiet = quiet) else it })
        }
    }

    override fun openPlayer(mode: PlayerMode?) {
        // The bar's lyrics key chooses the view before the player is asked to open, whether it opens or not.
        if (mode != null) c.settings.set(Prefs.WideMode, mode.stored)
        // Nothing plays here and nothing is followed on the computer: there is nothing to show.
        if (c.playback.state.value.track == null) return
        nav.update { if (it.playerOpen) it else it.copy(playerOpen = true) }
    }

    override fun closePlayer() {
        nav.update { if (it.playerOpen) it.copy(playerOpen = false) else it }
    }

    /** A page as it is opened again by Back: the search page comes back unfocused and leaves its box as it is,
     *  as open("search") did; every other page as it was. */
    private fun returnable(destination: Destination): Destination =
        if (destination is Destination.Search) Destination.Search() else destination

    companion object {
        /** detailStack held at most twelve pages. */
        const val MaxDetails = 12

        /** The one navigator of the activity [owner], made on first use with [c]. Kept under the name
         *  appViewModel gives it, so the activity and the composables find the same one. */
        fun of(owner: ViewModelStoreOwner, c: Container): NavViewModel {
            val factory = object : ViewModelProvider.Factory {
                // The store asks for this very class, so the cast cannot fail.
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = NavViewModel(c) as T
            }
            val provider = ViewModelProvider(owner.viewModelStore, factory)
            return provider[NavViewModel::class.java.name, NavViewModel::class.java]
        }
    }
}
