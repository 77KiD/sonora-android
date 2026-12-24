package org.sonora.personal.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlin.reflect.KClass
import org.sonora.personal.state.Destination
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.Slot

/** What a screen package gives the shell. One `object XxxFeature : Feature` per package, named in FeatureCatalog. */
interface Feature {
    val pages: Set<KClass<out Destination>> get() = emptySet()
    val overlays: Set<KClass<out Overlay>> get() = emptySet()
    val slots: Set<Slot> get() = emptySet()
    /** The whole area under the title bar and status line. Called only for a class in [pages]. */
    @Composable fun PageContent(destination: Destination) {}
    /** Called only for a class in [overlays]. Draws its own Dialog / DropMenu / drawer; calls dismiss when done. */
    @Composable fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {}
    @Composable fun SlotContent(slot: Slot, modifier: Modifier) {}
    /** Composed once under the root for as long as the interface is composed: work a feature starts by itself
     *  (the update check, the offer to link a computer, the first-run question). Draws its own dialogs. */
    @Composable fun Background() {}
}
