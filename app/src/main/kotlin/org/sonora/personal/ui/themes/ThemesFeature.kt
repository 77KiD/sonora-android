package org.sonora.personal.ui.themes

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
 *  ThemeBrowser overlay (the Appearance tab's "Explore community themes") only opens it. The install dialog (an
 *  overlay, also opened by a link the app was started with) puts the browser away after an install. */
@Keep
object ThemesFeature : Feature {
    override val overlays: Set<KClass<out Overlay>> = setOf(Overlay.ThemeOffer::class, Overlay.ThemeBrowser::class)
    override val slots: Set<Slot> = setOf(Slot.ThemeStrip)

    @Composable
    override fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {
        when (overlay) {
            is Overlay.ThemeOffer -> ThemeOfferDialog(overlay.link, dismiss)
            // exploreThemes(): opens the browser the background draws (the same ViewModel as Background's), or
            // does nothing while it is open already, and goes.
            Overlay.ThemeBrowser -> {
                val vm = appViewModel { ThemesViewModel(it) }
                LaunchedEffect(Unit) {
                    vm.explore()
                    dismiss()
                }
            }
            else -> {}
        }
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
