package org.sonora.personal.ui.songmenu

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import kotlin.reflect.KClass
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.Feature

/** The song menu and the dialogs it opens itself: add to a playlist, the YouTube comments and the song info
 *  sheet (main-2 §1.7 to §1.10, §1.16). */
@Keep
object SongMenuFeature : Feature {
    override val overlays: Set<KClass<out Overlay>> = setOf(Overlay.TrackMenu::class)

    @Composable
    override fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {
        if (overlay is Overlay.TrackMenu) TrackMenu(overlay, dismiss)
    }
}
