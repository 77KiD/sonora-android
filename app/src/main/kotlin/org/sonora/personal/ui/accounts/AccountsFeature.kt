package org.sonora.personal.ui.accounts

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.Feature

/** The Streaming services page, the account menu under the account key and the Spotify Client ID dialog. */
@Keep
object AccountsFeature : Feature {
    override val pages = setOf(Destination.Accounts::class)
    override val overlays = setOf(Overlay.AccountMenu::class, Overlay.SpotifyClient::class)

    @Composable
    override fun PageContent(destination: Destination) {
        AccountsPage()
    }

    @Composable
    override fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {
        when (overlay) {
            is Overlay.AccountMenu -> AccountMenu(overlay.anchor, dismiss)
            Overlay.SpotifyClient -> SpotifyClientDialog(dismiss)
            else -> {}
        }
    }
}
