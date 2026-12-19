package org.sonora.personal.ui.collections

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.Feature

/** The Albums, Artists and Playlists pages of the library, and the pin menu of their cards and of the pinned
 *  rows of the sidebar. */
@Keep
object CollectionsFeature : Feature {
    override val pages = setOf(Destination.Albums::class, Destination.Artists::class, Destination.Playlists::class)
    override val overlays = setOf(Overlay.PinMenu::class)

    @Composable
    override fun PageContent(destination: Destination) {
        when (destination) {
            Destination.Albums -> AlbumsPage()
            Destination.Artists -> ArtistsPage()
            Destination.Playlists -> PlaylistsPage()
            else -> {}
        }
    }

    @Composable
    override fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {
        if (overlay is Overlay.PinMenu) PinMenu(overlay.pin, overlay.anchor, dismiss)
    }
}
