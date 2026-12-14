package org.sonora.personal.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.data.PlayerMode
import org.sonora.personal.data.Prefs
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.LocalWindowLayout
import org.sonora.personal.ui.collect
import org.sonora.personal.ui.components.Glyph
import org.sonora.personal.ui.components.Rule
import org.sonora.personal.ui.theme.Dimens
import org.sonora.personal.ui.theme.SonoraTheme

/** The four small keys around the play key. */
private val KeySize = Modifier.size(40.dp, 32.dp)

/** createBar(): the desktop's player bar, docked under the sideways window: the song on the left, the keys and
 *  the seek bar in the middle, then the device, the lyrics, the queue panel and the full screen player on the
 *  right. A hairline of its own, then 70dp; as wide as it is given. The queue key folds and unfolds the queue
 *  panel by writing Prefs.QueueOpen itself. */
@Composable
fun PlayerBar(modifier: Modifier = Modifier) {
    val palette = SonoraTheme.palette
    val container = LocalContainer.current
    val playback = container.playback
    val settings = container.settings
    val navigator = LocalNavigator.current
    val landscape = LocalWindowLayout.current.landscape
    val state by playback.state.collectAsStateWithLifecycle()
    val link by container.desktop.link.collectAsStateWithLifecycle()
    val queueOpen by Prefs.QueueOpen.collect()
    val open = remember(navigator) { { navigator.openPlayer() } }
    Column(modifier.fillMaxWidth()) {
        Rule()
        Row(
            Modifier
                .fillMaxWidth()
                .height(Dimens.PlayerBarSideways)
                .background(palette.background)
                .padding(start = 12.dp, top = 6.dp, end = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                NowCover(state.track, 48.dp, open)
                NowNames(state, PaddingValues(start = 10.dp, end = 4.dp), Modifier.weight(1f), open)
                NowHeart(state, 38.dp)
            }
            Column(
                Modifier.width(330.dp).fillMaxHeight(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Glyph("shuffle", R.string.shuffle, KeySize, active = state.shuffle,
                        onClick = playback::toggleShuffle)
                    Glyph("previous", R.string.previous, KeySize, onClick = playback::previous)
                    NowPlayKey(state, 34.dp, Modifier.padding(horizontal = 6.dp))
                    Glyph("next", R.string.next, KeySize, onClick = playback::next)
                    Glyph("repeat", R.string.repeat, KeySize, active = state.repeat > 0,
                        single = state.repeat == 2, onClick = playback::cycleRepeat)
                }
                NowSeekRow(
                    label = 36.dp,
                    bar = 22.dp,
                    elapsedAlign = TextAlign.End,
                    lengthAlign = TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(
                Modifier.weight(1f).fillMaxHeight(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (link.paired) NowDevice(38.dp)
                // The mode is stored before the player opens, so it opens on its lyrics.
                Glyph("lyrics", R.string.lyrics, size = 38.dp) { navigator.openPlayer(PlayerMode.Lyrics) }
                // Sideways the queue is the panel beside the page; upright, where no panel stands, its drawer.
                Glyph("queue", R.string.queue, size = 38.dp, active = landscape && queueOpen) {
                    if (landscape) {
                        settings.set(Prefs.QueueOpen, !settings.get(Prefs.QueueOpen))
                    } else {
                        navigator.show(Overlay.Queue)
                    }
                }
                Glyph("maximize", R.string.full_screen, size = 38.dp, onClick = open)
            }
        }
    }
}
