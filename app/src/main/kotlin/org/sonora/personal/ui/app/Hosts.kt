package org.sonora.personal.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import org.sonora.personal.state.NavState
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.Slot
import org.sonora.personal.state.app.ShellViewModel
import org.sonora.personal.ui.Feature
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.LocalPageOwner

/** The key of the full screen player's ViewModels and saved state while it is open. A page or overlay key is a
 *  number, so the two never meet. */
private const val PlayerKey = "player"

/** Where the ViewModels and the saved interface state (scroll places, typed text) of every open entry live:
 *  each page of the back stack, each overlay and the full screen player has its own, kept while the entry is
 *  current, below the current page or on screen, and let go when it leaves. */
@Stable
class EntryScopes internal constructor(
    private val shell: ShellViewModel,
    private val holder: SaveableStateHolder,
    /** Every name saved state was asked for under and not yet let go, saved along with the state. */
    private val names: MutableSet<String>,
) {
    init {
        // State restored after the process was ended is kept under the old process's names, which no entry of
        // this one asks for: it is let go here, or it would be saved again with every window and pile up with
        // each such restore.
        val mine = shell.session + "/"
        val old = names.filter { !it.startsWith(mine) }
        for (name in old) {
            holder.removeState(name)
            names.remove(name)
        }
    }

    /** [content] with the ViewModels and the saved state of the entry [key]. */
    @Composable
    fun Scope(key: Any, content: @Composable () -> Unit) {
        val name = saved(key)
        names.add(name)
        holder.SaveableStateProvider(name) {
            CompositionLocalProvider(LocalPageOwner provides shell.owner(key), content = content)
        }
    }

    /** Lets go of everything kept for an entry that is neither in [nav] nor a feature's own [backgrounds]. */
    fun keep(nav: NavState, backgrounds: Set<Any>) {
        val live = HashSet<Any>(backgrounds)
        live.add(nav.current.id)
        for (entry in nav.below) live.add(entry.id)
        for (entry in nav.overlays) live.add(entry.id)
        if (nav.playerOpen) live.add(PlayerKey)
        for (gone in shell.keep(live)) {
            val name = saved(gone)
            holder.removeState(name)
            names.remove(name)
        }
    }

    /** The name the entry [key]'s saved state is kept under: entry numbers start again in a new process. */
    private fun saved(key: Any): String = shell.session + "/" + key
}

@Composable
fun rememberEntryScopes(shell: ShellViewModel): EntryScopes {
    val holder = rememberSaveableStateHolder()
    val names = rememberSaveable(saver = NamesSaver) { HashSet<String>() }
    return remember(shell, holder, names) { EntryScopes(shell, holder, names) }
}

/** The names are saved as a copy taken when the window's state is saved. */
private val NamesSaver = listSaver<HashSet<String>, String>(save = { it.toList() }, restore = { HashSet(it) })

/** The page: the current entry as its package draws it, under the title bar and the status line. Going back to
 *  a page under a detail page shows it as it was left, scroll included. */
@Composable
fun PageHost(nav: NavState, scopes: EntryScopes, modifier: Modifier = Modifier) {
    val entry = nav.current
    Box(modifier) {
        key(entry.id) {
            scopes.Scope(entry.id) { FeaturePage(entry.destination) }
        }
    }
}

/** Every dialog, menu and drawer that is up, the oldest first. The two drawers are the shell's own: the upright
 *  sidebar and the upright queue, which slide in over the whole window, under the system bars too. */
@Composable
fun OverlayHost(nav: NavState, scopes: EntryScopes) {
    val navigator = LocalNavigator.current
    for (entry in nav.overlays) {
        key(entry.id) {
            val dismiss = remember(navigator, entry.id) { { navigator.dismiss(entry.id) } }
            scopes.Scope(entry.id) {
                when (entry.overlay) {
                    Overlay.Sidebar -> PortraitSidebar(onClosed = dismiss)
                    Overlay.Queue -> QueueDrawer(onClosed = dismiss)
                    else -> FeatureOverlay(entry.overlay, dismiss)
                }
            }
        }
    }
}

/** The full screen player, laid over the window while it is open, in both orientations; the dialogs and menus
 *  opened from it stand over it. The window under it stays composed, so the YouTube picture in it plays on. */
@Composable
fun PlayerHost(nav: NavState, scopes: EntryScopes) {
    if (!nav.playerOpen) return
    // Nothing under the player is touched through it.
    Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
        scopes.Scope(PlayerKey) { FeatureSlot(Slot.NowPlaying, Modifier.fillMaxSize()) }
    }
}

/** What every feature starts by itself for as long as the window is there (the update check, the offer to link
 *  a computer, the first-run question about the phone's music), each with ViewModels of its own. */
@Composable
fun BackgroundHost(scopes: EntryScopes) {
    for (feature in FeatureCatalog.all) {
        key(feature) {
            scopes.Scope(backgroundKey(feature)) { feature.Background() }
        }
    }
}

/** The keys of the features' own scopes, which live as long as the window. */
fun backgroundKeys(): Set<Any> = FeatureCatalog.all.mapTo(HashSet()) { backgroundKey(it) }

private fun backgroundKey(feature: Feature): Any = "background:" + feature.javaClass.name
