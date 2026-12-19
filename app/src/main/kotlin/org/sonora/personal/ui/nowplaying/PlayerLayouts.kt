package org.sonora.personal.ui.nowplaying

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.PlaybackState
import org.sonora.personal.data.PlayerMode
import org.sonora.personal.state.Slot
import org.sonora.personal.ui.app.FeatureSlot
import org.sonora.personal.ui.components.QueueList
import org.sonora.personal.ui.components.TrackArtwork
import org.sonora.personal.ui.theme.AppPalette
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.LocalPalette
import org.sonora.personal.ui.theme.SonoraTheme

/** IDLE_GROW: the cover group's scale while the controls are away. */
private const val IDLE_GROW = 1.12f

/** The big cover's ground: round(0x22FFFFFF, 14). */
private val CoverGround = Color(0x22FFFFFF)

private val HeadTitleStyle = AppType.text(16, semibold = true)
private val ArtistStyle = AppType.text(13)
private val LabelStyle = AppType.text(13)

/** Everything the two assemblies draw, worked out once by the screen. */
@Immutable
internal data class PlayerScene(
    val state: PlaybackState,
    /** The song the covers show: the last one there was, as nothing was cleared when the song went away. */
    val shown: Track?,
    val title: String,
    val artist: String,
    val accent: Color,
    val mode: PlayerMode,
    val hidden: Boolean,
    val cover: Dp,
    /** The theme's own palette, whose muted colour the covers' placeholders keep. */
    val day: AppPalette,
)

/** Where the player itself stands in the window and how tall it is: the cover group moves to its middle. */
@Stable
internal class PlayerFrame {
    var top by mutableFloatStateOf(0f)
    var height by mutableIntStateOf(0)
}

/** buildPlayer(true): the top row, the small heading while the lyrics or the queue are up, the cover group or
 *  the lyrics or queue in the middle, the controls, then the view switch and the device key. Upright the
 *  player draws under the transparent bars and keeps clear of them, and of the camera, by their insets. */
@Composable
internal fun UprightPlayer(scene: PlayerScene, frame: PlayerFrame, onPick: (PlayerMode) -> Unit) {
    val fade = fadeAway(scene.hidden)
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.systemBars))
            .padding(start = 20.dp, top = 10.dp, end = 20.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PlayerKey("close", R.string.close_video, 44.dp, white = false)
            Box(Modifier.weight(1f).height(44.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.now_playing),
                    color = SonoraTheme.palette.muted,
                    style = LabelStyle,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.size(44.dp))
        }
        // With the lyrics or the queue up, the song shows as a small heading instead of the big cover.
        if (scene.mode != PlayerMode.Cover) Heading(scene)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (scene.mode == PlayerMode.Cover) {
                CoverGroup(scene, frame, upright = true, Modifier.fillMaxSize())
            } else {
                ViewArea(scene, landscape = false, Modifier.fillMaxSize())
            }
        }
        PlayerControls(scene.state, scene.accent, landscape = false, scene.cover, Modifier.fillMaxWidth().then(fade))
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewSwitch(scene.mode, onPick, fade)
            DeviceKey(Modifier.padding(start = 10.dp).then(fade))
        }
    }
}

/** buildPlayer(false): the cover group over the controls on the left, the lyrics or the queue on the right,
 *  which leaves the left the whole width in the cover view; the device key, the view switch and the key back
 *  to the library in the bottom right corner, as on the desktop. Sideways the bars are hidden, so only the
 *  camera is kept clear of. */
@Composable
internal fun SidewaysPlayer(scene: PlayerScene, frame: PlayerFrame, onPick: (PlayerMode) -> Unit) {
    val fade = fadeAway(scene.hidden)
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(start = 20.dp, top = 10.dp, end = 20.dp, bottom = 10.dp),
        ) {
            Column(
                Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CoverGroup(scene, frame, upright = false, Modifier.fillMaxWidth())
                PlayerControls(scene.state, scene.accent, landscape = true, scene.cover, Modifier.fillMaxWidth().then(fade))
            }
            if (scene.mode != PlayerMode.Cover) {
                // The margin is the right side's own, so the two halves share what is left after it.
                Spacer(Modifier.width(16.dp))
                ViewArea(scene, landscape = true, Modifier.weight(1f).fillMaxHeight())
            }
        }
        Row(
            Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DeviceKey(Modifier.padding(end = 10.dp).then(fade))
            ViewSwitch(scene.mode, onPick, fade)
            PlayerKey("minimize", R.string.exit_full_screen, 40.dp, white = true, Modifier.padding(start = 10.dp).then(fade))
        }
    }
}

/** wideGroup: the cover with its title, the part that moves to the middle of the player and grows a little
 *  when the controls step aside, and goes back when they return. */
@Composable
private fun CoverGroup(scene: PlayerScene, frame: PlayerFrame, upright: Boolean, modifier: Modifier) {
    // Where the group stands before it is moved: its place in the window and its height.
    var top by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableIntStateOf(0) }
    val shift = if (scene.hidden) frame.height / 2f - (top - frame.top + height / 2f) else 0f
    val move by animateFloatAsState(
        shift,
        tween(if (scene.hidden) 500 else 250, easing = ViewEasing),
        label = "move",
    )
    val grow by animateFloatAsState(
        if (scene.hidden) IDLE_GROW else 1f,
        tween(if (scene.hidden) 500 else 250, easing = ViewEasing),
        label = "grow",
    )
    val has = scene.state.track != null
    Column(
        modifier
            .onGloballyPositioned { at ->
                top = at.positionInWindow().y
                height = at.size.height
            }
            .graphicsLayer {
                translationY = move
                scaleX = grow
                scaleY = grow
            },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Cover(scene.shown, scene.cover, 14.dp, scene.day, CoverGround)
        // The 36dp before the title balances the heart after it, so the title stands centred under the cover.
        Row(
            Modifier.padding(start = if (has) 36.dp else 0.dp, top = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MarqueeText(
                scene.title,
                AppType.text(if (upright) 21 else 19, semibold = true),
                Modifier.widthIn(max = if (upright) scene.cover - 48.dp else scene.cover),
            )
            if (has) HeartKey(scene.state.favorite, scene.accent, Modifier.size(36.dp))
        }
        Text(
            scene.artist,
            Modifier.widthIn(max = scene.cover + 40.dp),
            color = SonoraTheme.palette.muted,
            style = ArtistStyle,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** head: the small cover, the title running past and the artist line, while the lyrics or the queue are up. */
@Composable
private fun Heading(scene: PlayerScene) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(scene.shown, 52.dp, 6.dp, scene.day, null)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            MarqueeText(scene.title, HeadTitleStyle)
            Text(
                scene.artist,
                Modifier.padding(top = 4.dp),
                color = SonoraTheme.palette.muted,
                style = ArtistStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** artwork(null) as the player used it: always named "Now playing", the note in the theme's muted colour while
 *  there is no picture, on [ground] (the theme's muted ground when null). */
@Composable
private fun Cover(track: Track?, size: Dp, corner: Dp, day: AppPalette, ground: Color?) {
    val name = stringResource(R.string.now_playing)
    val night = SonoraTheme.palette
    val palette = remember(night, day, ground) {
        night.copy(muted = day.muted, mutedBackground = ground ?: night.mutedBackground)
    }
    CompositionLocalProvider(LocalPalette provides palette) {
        TrackArtwork(track, Modifier.size(size).clearAndSetSemantics { contentDescription = name }, corner = corner)
    }
}

/** wideRight: the lyrics or the queue, filling the room they are given. */
@Composable
private fun ViewArea(scene: PlayerScene, landscape: Boolean, modifier: Modifier) {
    Box(modifier) {
        when (scene.mode) {
            PlayerMode.Queue -> QueueList(
                // Sideways the list ends clear of the keys in the corner.
                PaddingValues(top = 6.dp, bottom = if (landscape) 56.dp else 12.dp),
                Modifier.fillMaxSize(),
                highlight = scene.accent,
            )
            PlayerMode.Lyrics -> FeatureSlot(Slot.Lyrics, Modifier.fillMaxSize())
            PlayerMode.Cover -> Unit
        }
    }
}
