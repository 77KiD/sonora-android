package org.sonora.personal.ui.nowplaying

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.sonora.personal.state.Slot
import org.sonora.personal.ui.Feature
import org.sonora.personal.ui.theme.NightTheme
import org.sonora.personal.ui.theme.SonoraTheme

/** The full screen player, which the shell lays over the whole window while it is open. */
@Keep
object NowPlayingFeature : Feature {
    override val slots = setOf(Slot.NowPlaying)

    @Composable
    override fun SlotContent(slot: Slot, modifier: Modifier) {
        if (slot != Slot.NowPlaying) return
        // The covers' placeholders keep the theme's own muted colour, as artwork() tinted them before the player
        // turned everything else white.
        val day = SonoraTheme.palette
        NightTheme { NowPlayingScreen(day, modifier) }
    }
}
