package org.sonora.personal.ui.lyrics

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.Slot
import org.sonora.personal.state.lyrics.LyricsViewModel
import org.sonora.personal.ui.Feature
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.appViewModel

/** The lyrics: the view the full screen player places in its lyrics mode, and the "Lyrics from other services"
 *  dialog the Lyrics settings open. */
@Keep
object LyricsFeature : Feature {
    override val overlays = setOf(Overlay.LyricServices::class)
    override val slots = setOf(Slot.Lyrics)

    @Composable
    override fun SlotContent(slot: Slot, modifier: Modifier) {
        if (slot == Slot.Lyrics) LyricsView(modifier)
    }

    @Composable
    override fun OverlayContent(overlay: Overlay, dismiss: () -> Unit) {
        if (overlay is Overlay.LyricServices) LyricServicesDialog(dismiss)
    }

    /** The old player read a song's lyrics as soon as it showed the song, whichever of its three views was up, so
     *  that they are there at once when the lyrics are turned to. This follows the song for as long as the full
     *  screen player is open. */
    @Composable
    override fun Background() {
        val nav by LocalNavigator.current.state.collectAsStateWithLifecycle()
        if (!nav.playerOpen) return
        val vm = appViewModel { LyricsViewModel(it) }
        val locale = LocalConfiguration.current.locales[0]
        LaunchedEffect(vm, locale) { vm.watch(locale) }
    }
}
