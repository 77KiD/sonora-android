package org.sonora.personal.ui.nowplaying

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import org.sonora.personal.data.nowplaying.playerLook
import org.sonora.personal.ui.LocalContainer

/** wideWave: the desktop's wave along the bottom, behind everything else, in the accent. It moves while
 *  [playing] and sinks away otherwise; with [live] it follows what the phone plays. */
@Composable
internal fun Wave(accent: Color, playing: Boolean, live: Boolean, modifier: Modifier = Modifier) {
    val looks = LocalContainer.current.playerLook
    val applied = remember { Applied() }
    val color = accent.toArgb()
    AndroidView(
        factory = { context ->
            applied.live = live
            looks.wave(context, live)
        },
        modifier = modifier,
        update = { view ->
            looks.steer(view, color, playing)
            // applyWaveLive(): only when the setting or the permission changed. A wave whose sound could not be
            // read has let it go by itself and is not asked again on every redraw.
            if (applied.live != live) {
                applied.live = live
                looks.listen(view, live)
            }
        },
    )
}

/** What the wave was last told about following the sound. */
private class Applied {
    var live: Boolean? = null
}
