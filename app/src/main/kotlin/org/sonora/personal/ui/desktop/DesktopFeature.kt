package org.sonora.personal.ui.desktop

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import kotlin.reflect.KClass
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.Feature

/** The computer link: the playback device menu, the link's actions and the pairing dialog, and the offer of a
 *  computer found on this network when the window is made (main-3 §1.13, §1.14). The work itself is the
 *  shared DesktopRepository's. */
@Keep
object DesktopFeature : Feature {
    override val overlays: Set<KClass<out Overlay>> = setOf(Overlay.DeviceMenu::class, Overlay.DesktopActions::class)

    @Composable
    override fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {
        when (overlay) {
            is Overlay.DeviceMenu -> DeviceMenu(overlay.anchor, dismiss)
            Overlay.DesktopActions -> DesktopActionsDialog(dismiss)
            else -> Unit
        }
    }

    @Composable
    override fun Background() {
        DesktopOffer()
    }
}
