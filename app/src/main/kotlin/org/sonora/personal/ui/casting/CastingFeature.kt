package org.sonora.personal.ui.casting

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.Feature

/** Other players: the Jellyfin server's players (play on one, steer one), Google Cast (pick a device, send the
 *  songs, steer it) and the Spotify Connect devices. */
@Keep
object CastingFeature : Feature {
    override val overlays = setOf(
        Overlay.PickPlayer::class,
        Overlay.CastTo::class,
        Overlay.CastControls::class,
        Overlay.SpotifyDevices::class,
    )

    @Composable
    override fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {
        when (overlay) {
            is Overlay.PickPlayer -> PickPlayerOverlay(overlay, dismiss)
            is Overlay.CastTo -> CastToOverlay(overlay, dismiss)
            Overlay.CastControls -> CastControlsOverlay(dismiss)
            Overlay.SpotifyDevices -> SpotifyDevicesOverlay(dismiss)
            else -> {}
        }
    }
}
