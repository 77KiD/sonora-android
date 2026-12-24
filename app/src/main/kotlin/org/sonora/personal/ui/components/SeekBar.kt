package org.sonora.personal.ui.components

import android.content.res.ColorStateList
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.sonora.personal.R
import org.sonora.personal.data.PlaybackProgress
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.theme.SonoraTheme
import android.widget.SeekBar as PlatformSeekBar

/** The steps of the bar: a place in the song is kept in thousandths, as the old bars kept it. */
private const val STEPS = 1000

/** How often the bar moves on between two reports of the player. */
private const val FOLLOW_MS = 250L

/** After the finger left, the bar waits this long at most for the player to report the new place. */
private const val ANSWER_MS = 1000L

/** The unplayed part of the bar inside the full screen player. */
private val NightTrack = Color(0x55FFFFFF)

/** The place in the song as a seek bar: the platform's own widget, tinted, so that it looks, moves and is
 *  announced as it always was. While dragged it shows the finger's place and tells it to [onDrag]; on release it
 *  calls [onSeek] and then [onDrag] with null. Otherwise it follows [progress]. As the old bars, it is switched
 *  off while there is no song, no known length, or the song still loads. */
@Composable
fun SeekBar(
    progress: PlaybackProgress,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    color: Color = SonoraTheme.palette.progress,
    onDrag: (Long?) -> Unit = {},
) {
    val palette = SonoraTheme.palette
    val label = stringResource(R.string.seek)
    val playback by LocalContainer.current.playback.state.collectAsStateWithLifecycle()
    val enabled = playback.track != null && progress.durationMs > 0 && !playback.loading

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reading by rememberUpdatedState(progress)
    val seek by rememberUpdatedState(onSeek)
    val drag by rememberUpdatedState(onDrag)
    // The old `seeking`: a finger is on the bar.
    var dragging by remember { mutableStateOf(false) }
    // The reading that was current when the finger left. Until the player reports again the bar stays where it
    // was put, as it stayed between two redraws of the old player, instead of jumping back for a moment.
    var left by remember { mutableStateOf<PlaybackProgress?>(null) }
    var shown by remember { mutableIntStateOf(steps(progress)) }

    LaunchedEffect(progress, dragging) {
        if (dragging) return@LaunchedEffect
        if (left == progress) delay(ANSWER_MS)
        left = null
        while (true) {
            shown = steps(progress)
            if (!progress.running) break
            lifecycle.tick(FOLLOW_MS)
        }
    }

    // A bar that is switched off under the finger never hears of the finger leaving. The old bars then stood
    // still until the next drag; here the drag ends with the song it was meant for.
    LaunchedEffect(enabled) {
        if (!enabled && dragging) {
            left = null
            dragging = false
            drag(null)
        }
    }

    val follows = !dragging && left == null
    val played = color.toArgb()
    // Inside the full screen player the bar is white on the cover's colours, whatever the theme.
    val track = (if (palette.night) NightTrack else palette.muted).toArgb()
    val thumb = (if (palette.night) Color.White else palette.primary).toArgb()
    AndroidView(
        factory = { context ->
            PlatformSeekBar(context).apply {
                max = STEPS
                setOnSeekBarChangeListener(object : PlatformSeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar: PlatformSeekBar) {
                        dragging = true
                        drag(reading.durationMs * bar.progress / STEPS)
                    }

                    override fun onStopTrackingTouch(bar: PlatformSeekBar) {
                        val now = reading
                        seek(now.durationMs * bar.progress / STEPS)
                        left = now
                        dragging = false
                        drag(null)
                    }

                    override fun onProgressChanged(bar: PlatformSeekBar, value: Int, user: Boolean) {
                        // A step made with a key is no drag: as before it moves the bar until the next
                        // report and seeks nothing.
                        if (user && dragging) drag(reading.durationMs * value / STEPS)
                    }
                })
            }
        },
        modifier = modifier,
        update = { bar ->
            if (bar.contentDescription != label) bar.contentDescription = label
            if (bar.progressTintList?.defaultColor != played) bar.progressTintList = ColorStateList.valueOf(played)
            if (bar.progressBackgroundTintList?.defaultColor != track) {
                bar.progressBackgroundTintList = ColorStateList.valueOf(track)
            }
            if (bar.thumbTintList?.defaultColor != thumb) bar.thumbTintList = ColorStateList.valueOf(thumb)
            if (bar.isEnabled != enabled) bar.isEnabled = enabled
            if (follows && bar.progress != shown) bar.progress = shown
        },
    )
}

/** Where the reading stands now, in steps of the bar; 0 while the length is not known. */
private fun steps(progress: PlaybackProgress): Int {
    val duration = progress.durationMs
    return if (duration > 0) (progress.now() * STEPS / duration).toInt().coerceIn(0, STEPS) else 0
}

/** One step of a clock that only redraws (the bar, the elapsed time): [ms], and then, while the window is
 *  stopped, until it is started again. A song playing behind a stopped window wakes nothing, as the old window
 *  took its ticks away in onStop; the player's readings, followed again once the window is started, set the
 *  clock right. */
internal suspend fun Lifecycle.tick(ms: Long) {
    delay(ms)
    currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
}
