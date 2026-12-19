package org.sonora.personal.ui.playbacksettings

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.sonora.personal.state.Slot
import org.sonora.personal.ui.Feature

/** The Playback tab of the settings: its rows, the sleep timer, quality, format and cache choosers and the
 *  equalizer (main-4 §1.13, main-2 §1.14). The settings page places the rows through Slot.PlaybackSettings. */
@Keep
object PlaybackSettingsFeature : Feature {
    override val slots: Set<Slot> = setOf(Slot.PlaybackSettings)

    @Composable
    override fun SlotContent(slot: Slot, modifier: Modifier) {
        if (slot == Slot.PlaybackSettings) PlaybackSettings(modifier)
    }
}
