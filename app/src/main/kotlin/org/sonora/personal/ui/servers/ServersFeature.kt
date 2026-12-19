package org.sonora.personal.ui.servers

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlin.reflect.KClass
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.Feature

/** Signing in to the listener's own servers and to Tidal, and choosing a server's music libraries
 *  (main-4 §1.2 to §1.5). */
@Keep
object ServersFeature : Feature {
    override val overlays: Set<KClass<out Overlay>> =
        setOf(Overlay.ServerSignIn::class, Overlay.ChooseLibraries::class)

    @Composable
    override fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {
        when (overlay) {
            is Overlay.ServerSignIn -> ServerSignIn(overlay.kind, dismiss)
            is Overlay.ChooseLibraries -> ChooseLibrariesDialog(overlay.kind, dismiss)
            else -> Unit
        }
    }
}

/** The sign-in a server asks for, as serverActions chose it: Tidal's device code, or the address / account /
 *  password form, from which Plex can go on to its sign-in at plex.tv in the browser instead. */
@Composable
private fun ServerSignIn(kind: String, dismiss: () -> Unit) {
    if (kind == "tidal") {
        TidalLoginDialog(dismiss)
        return
    }
    // "Plex account" puts the form away and opens the browser sign-in in its place.
    var browser by rememberSaveable { mutableStateOf(false) }
    if (browser) {
        PlexLoginDialog(dismiss)
    } else {
        ServerLoginDialog(kind, dismiss, onPlexAccount = { browser = true })
    }
}
