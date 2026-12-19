package org.sonora.personal.ui.nowplaying

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.PlaybackState
import org.sonora.personal.data.PlayerMode
import org.sonora.personal.data.Prefs
import org.sonora.personal.state.nowplaying.NowPlayingViewModel
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.LocalWindowLayout
import org.sonora.personal.ui.collect
import org.sonora.personal.ui.pageViewModel
import org.sonora.personal.ui.theme.AppPalette
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The full screen player: the blurred cover and its shade on black, the wave along the bottom, and the player
 *  laid out for the way the phone is held. Everything on it is white or the player's muted white, whatever the
 *  theme ([day] is the theme's own palette, for the covers' placeholders). */
@Composable
internal fun NowPlayingScreen(day: AppPalette, modifier: Modifier = Modifier) {
    val container = LocalContainer.current
    val playback = container.playback
    val navigator = LocalNavigator.current
    val landscape = LocalWindowLayout.current.landscape
    val model = pageViewModel { NowPlayingViewModel(it) }
    val state by playback.state.collectAsStateWithLifecycle()
    val mode by model.mode.collectAsStateWithLifecycle()
    val hidden by model.hidden.collectAsStateWithLifecycle()
    val look by model.look.collectAsStateWithLifecycle()
    val live by model.waveLive.collectAsStateWithLifecycle()
    val backdrop by Prefs.Backdrop.collect()
    val waveOn by Prefs.Wave.collect()
    val keepAwake by Prefs.KeepAwake.collect()

    // openNowPlaying() shows nothing without a song. The window turned, which built the old player again,
    // opens it again only with a song.
    LaunchedEffect(landscape) {
        if (playback.state.value.track == null) navigator.closePlayer()
    }
    // seenVideo(): nobody sees the YouTube picture behind the player.
    LaunchedEffect(playback) { playback.videoSeen(false) }
    // drawWideMode(): when the player starts, when the view changes and when it is laid out again for the turned
    // window, the controls show and the five seconds start again.
    LaunchedEffect(mode, landscape) { model.setIdle(false) }
    // With the setting on, the screen stays lit while a song plays in the full screen player.
    KeepAwake(keepAwake && state.playing)

    val kept = remember { Kept() }
    state.track?.let { kept.track = it }
    val scene = PlayerScene(
        state = state,
        shown = kept.track,
        title = state.track?.title ?: stringResource(R.string.nothing_playing),
        artist = artistLine(state),
        accent = look.accent,
        mode = mode,
        hidden = hidden,
        cover = coverSize(landscape),
        day = day,
    )
    val frame = remember { PlayerFrame() }
    val pick = remember(model) { { picked: PlayerMode -> model.choose(picked) } }

    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .onGloballyPositioned { at ->
                frame.top = at.positionInWindow().y
                frame.height = at.size.height
            }
            // Using the controls keeps them up: every finger that comes down starts the five seconds again. It
            // only watches, so the touch goes on to what it came down on.
            .pointerInput(model) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press) model.touched()
                    }
                }
            }
            // A tap that nothing on the player took (the picture, the background, the title).
            .pointerInput(model) { detectTapGestures(onTap = { model.tapped() }) },
    ) {
        Backdrop(if (backdrop) look.backdrop else null, landscape)
        // The wave shows with the cover alone, as on the desktop, and only while a song plays. The turned window
        // gets a wave of its own, as buildPlayer made one, which tries the phone's sound again.
        key(landscape) {
            Wave(
                look.accent,
                playing = state.playing && mode == PlayerMode.Cover && waveOn,
                live = live,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(90.dp),
            )
        }
        if (landscape) SidewaysPlayer(scene, frame, pick) else UprightPlayer(scene, frame, pick)
    }
}

/** The song the covers last showed. */
private class Kept {
    var track: Track? = null
}

/** wideArtist: the artist; while the computer's song is shown, also where it plays. Empty with no song. */
@Composable
private fun artistLine(state: PlaybackState): String {
    val track = state.track ?: return ""
    if (!state.following) return track.artist
    val artist = if (track.artist.trim { it <= ' ' }.isEmpty()) "" else track.artist + " · "
    return artist + stringResource(R.string.desktop_playing_there, state.computer)
}

/** The big cover's side: upright the width less 64dp or 42 % of the height, whichever is less; sideways the
 *  shorter side less 165dp, at least 110dp. Worked out in pixels of the display, as before. */
@Composable
private fun coverSize(landscape: Boolean): Dp {
    val configuration = LocalConfiguration.current
    val resources = LocalContext.current.resources
    val density = LocalDensity.current
    return remember(configuration, landscape, density) {
        val metrics = resources.displayMetrics
        val dp = { value: Int -> (value * metrics.density).roundToInt() }
        val pixels = if (landscape) {
            max(dp(110), min(metrics.widthPixels, metrics.heightPixels) - dp(165))
        } else {
            min(metrics.widthPixels - dp(64), (metrics.heightPixels * 0.42f).roundToInt())
        }
        with(density) { pixels.toDp() }
    }
}

/** setKeepScreenOn on the window's view while [on]; let go when the player closes. */
@Composable
private fun KeepAwake(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}
