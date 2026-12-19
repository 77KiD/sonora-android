package org.sonora.personal.ui.themes

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlin.reflect.KClass
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.Slot
import org.sonora.personal.state.themes.ThemesViewModel
import org.sonora.personal.ui.Feature
import org.sonora.personal.ui.appViewModel

/** Themes (main-4 §1.9.3-§1.11): the strip of theme cards the Appearance tab places, the variant menu, deleting
 *  a theme, the community themes browser and the install dialog of a theme link. The browser is drawn by the
 *  feature's background, so that it stays over every page until it is put away, as the old dialog did; the
 *  install dialog (an overlay, also opened by a link the app was started with) puts it away after an install. */
@Keep
object ThemesFeature : Feature {
    override val overlays: Set<KClass<out Overlay>> = setOf(Overlay.ThemeOffer::class)
    override val slots: Set<Slot> = setOf(Slot.ThemeStrip)

    @Composable
    override fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {
        if (overlay is Overlay.ThemeOffer) ThemeOfferDialog(overlay.link, dismiss)
    }

    @Composable
    override fun SlotContent(slot: Slot, modifier: Modifier) {
        if (slot == Slot.ThemeStrip) ThemeStrip(modifier)
    }

    @Composable
    override fun Background() {
        ThemeBrowser(appViewModel { ThemesViewModel(it) })
    }
}
