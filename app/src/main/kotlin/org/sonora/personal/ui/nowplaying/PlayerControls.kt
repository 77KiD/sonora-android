package org.sonora.personal.ui.nowplaying

import androidx.annotation.StringRes
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.sonora.personal.R
import org.sonora.personal.data.PlaybackProgress
import org.sonora.personal.data.PlaybackState
import org.sonora.personal.data.PlayerMode
import org.sonora.personal.data.clock
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.Glyph
import org.sonora.personal.ui.components.SeekBar
import org.sonora.personal.ui.components.anchor
import org.sonora.personal.ui.components.rememberAnchor
import org.sonora.personal.ui.components.tick
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme
import kotlin.math.PI
import kotlin.math.cos

/** How often the elapsed time is written again between two reports of the player. */
private const val TICK_MS = 250L

/** After the finger left the seek bar its time stays written this long at most while the player has not
 *  answered, as long as the bar itself waits. */
private const val ANSWER_MS = 1000L

/** The fade of the marquee's ends (setFadingEdgeLength). */
private val MarqueeEdge = 14.dp

/** The dark ring of the view switch and the device key: round(0x40000000, 12) with a 1dp 0x30FFFFFF stroke. */
private val RingShape = RoundedCornerShape(12.dp)
private val RingFill = Color(0x40000000)
private val RingStroke = Color(0x30FFFFFF)

/** The chosen view's key: round(0x33FFFFFF, 9). */
private val ChosenShape = RoundedCornerShape(9.dp)
private val ChosenFill = Color(0x33FFFFFF)

private val TimeStyle = AppType.text(11)

/** The platform's default for a view's animation (AccelerateDecelerateInterpolator), which the old fades and
 *  the cover's move used. */
internal val ViewEasing = Easing { t -> (cos((t + 1) * PI) / 2.0 + 0.5).toFloat() }

/** The three views of the switch, in its order, with the glyph and the name of each. */
private val Views = listOf(
    Triple(PlayerMode.Cover, "album", R.string.cover_view),
    Triple(PlayerMode.Lyrics, "lyrics", R.string.lyrics),
    Triple(PlayerMode.Queue, "queue", R.string.queue),
)

/** What the cover view puts away when it hides its controls: they fade out in 400 ms and are then neither
 *  drawn nor touched (INVISIBLE, keeping their room); they come back at once and fade in over 200 ms. */
@Composable
internal fun fadeAway(hidden: Boolean): Modifier {
    val alpha = animateFloatAsState(
        if (hidden) 0f else 1f,
        tween(if (hidden) 400 else 200, easing = ViewEasing),
        label = "controls",
    )
    val away by rememberUpdatedState(hidden)
    val gone by remember { derivedStateOf { away && alpha.value == 0f } }
    return Modifier
        .graphicsLayer { this.alpha = alpha.value }
        .then(if (gone) Invisible else Modifier)
}

/** How far away a control that is put away is placed. */
private const val FAR_AWAY = 1_000_000

/** Keeps its room, but what is in it is neither drawn nor reached by a touch or a screen reader (INVISIBLE). Leaving
 *  the content unplaced is not enough: within one node Compose still draws and hit-tests it where it last stood,
 *  so a tap on a put-away key would press it instead of bringing the controls back. It is placed far off instead. */
private val Invisible = Modifier
    .clearAndSetSemantics {}
    .layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { placeable.place(0, -FAR_AWAY) }
    }

/** marquee(view): a name too long for its place runs past, round and round, faded at its ends, instead of being
 *  cut short. */
@Composable
internal fun MarqueeText(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    var whole by remember { mutableIntStateOf(0) }
    var room by remember { mutableIntStateOf(0) }
    Text(
        text,
        modifier
            .onSizeChanged { room = it.width }
            .fadedEnds(whole > room)
            .basicMarquee(iterations = Int.MAX_VALUE),
        color = if (color.isSpecified) color else SonoraTheme.palette.text,
        style = style,
        maxLines = 1,
        softWrap = false,
        // The marquee lays the text out at its whole width: that is how far it runs past its room.
        onTextLayout = { whole = it.size.width },
    )
}

private fun Modifier.fadedEnds(on: Boolean): Modifier = if (!on) this else this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        val edge = (MarqueeEdge.toPx() / size.width).coerceIn(0f, 0.5f)
        drawRect(
            Brush.horizontalGradient(
                0f to Color.Transparent,
                edge to Color.Black,
                1f - edge to Color.Black,
                1f to Color.Transparent,
            ),
            blendMode = BlendMode.DstIn,
        )
    }

/** The seek row of wideControls: the elapsed time (38dp, at its end), the bar in the accent, the length (38dp).
 *  Upright the bar takes what is left; sideways it is [barWidth] wide. While the bar is dragged the elapsed
 *  time follows the finger. */
@Composable
internal fun SeekRow(accent: Color, barWidth: Dp?, modifier: Modifier = Modifier) {
    val palette = SonoraTheme.palette
    val playback = LocalContainer.current.playback
    val progress by playback.progress.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reading by rememberUpdatedState(progress)
    // The old `seeking`: where the finger is while it is on the bar.
    var dragged by remember { mutableStateOf<Long?>(null) }
    // The reading that stood when the finger left: until the player answers, the time stays where it was put.
    var left by remember { mutableStateOf<PlaybackProgress?>(null) }
    var elapsed by remember { mutableStateOf(clock(progress.now())) }

    LaunchedEffect(progress, dragged) {
        val finger = dragged
        if (finger != null) {
            elapsed = clock(finger)
            return@LaunchedEffect
        }
        if (left == progress) delay(ANSWER_MS)
        left = null
        while (true) {
            elapsed = clock(progress.now())
            if (!progress.running) break
            lifecycle.tick(TICK_MS)
        }
    }

    Row(modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text(elapsed, Modifier.width(38.dp), color = palette.muted, style = TimeStyle, textAlign = TextAlign.End)
        val drag: (Long?) -> Unit = { place ->
            if (place == null && dragged != null) left = reading
            dragged = place
        }
        val bar = if (barWidth != null) Modifier.width(barWidth) else Modifier.weight(1f)
        SeekBar(progress, playback::seekTo, bar.height(28.dp), color = accent, onDrag = drag)
        Text(clock(progress.durationMs), Modifier.width(38.dp), color = palette.muted, style = TimeStyle)
    }
}

/** The five keys under the seek bar: shuffle, previous, play or pause, next, repeat; 48dp wide (the play key
 *  56dp) and [height] high. What is switched on is drawn in the accent. */
@Composable
internal fun TransportKeys(state: PlaybackState, accent: Color, height: Dp, modifier: Modifier = Modifier) {
    val playback = LocalContainer.current.playback
    val actions = LocalActions.current
    val sounds = state.playing || state.loading
    val repeats = state.repeat > 0
    Row(modifier, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Glyph(
            "shuffle", R.string.shuffle, Modifier.size(48.dp, height),
            active = state.shuffle,
            tint = if (state.shuffle) accent else Color.Unspecified,
            onClick = playback::toggleShuffle,
        )
        Glyph("previous", R.string.previous, Modifier.size(48.dp, height), onClick = playback::previous)
        // The same key as the mini player's: pause while a song plays or loads, play otherwise.
        Glyph(if (sounds) "pause" else "play", if (sounds) R.string.pause else R.string.play, Modifier.size(56.dp, height)) {
            actions.requestNotificationPermission()
            playback.toggle()
        }
        Glyph("next", R.string.next, Modifier.size(48.dp, height), onClick = playback::next)
        Glyph(
            "repeat", R.string.repeat, Modifier.size(48.dp, height),
            active = repeats,
            single = state.repeat == 2,
            tint = if (repeats) accent else Color.Unspecified,
            onClick = playback::cycleRepeat,
        )
    }
}

/** wideControls: the seek row, then the keys. */
@Composable
internal fun PlayerControls(
    state: PlaybackState,
    accent: Color,
    landscape: Boolean,
    cover: Dp,
    modifier: Modifier = Modifier,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        SeekRow(accent, if (landscape) cover + 40.dp else null, Modifier.fillMaxWidth())
        TransportKeys(state, accent, if (landscape) 40.dp else 48.dp)
    }
}

/** wideHeart: 36dp, filled in the accent while the song is a favourite. It keeps the name "Add to favorites". */
@Composable
internal fun HeartKey(liked: Boolean, accent: Color, modifier: Modifier = Modifier) {
    val playback = LocalContainer.current.playback
    Glyph(
        if (liked) "heart_filled" else "heart",
        R.string.favorite,
        modifier,
        36.dp,
        tint = if (liked) accent else Color.Unspecified,
        onClick = playback::toggleFavorite,
    )
}

/** wideSwitch: the cover alone, the lyrics or the queue, in a dark ring; the view shown is lit. */
@Composable
internal fun ViewSwitch(mode: PlayerMode, onPick: (PlayerMode) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .background(RingFill, RingShape)
            .border(1.dp, RingStroke, RingShape)
            .padding(3.dp),
    ) {
        for ((view, glyph, label) in Views) {
            val on = view == mode
            Glyph(
                glyph,
                label,
                Modifier
                    .size(42.dp, 34.dp)
                    .then(if (on) Modifier.background(ChosenFill, ChosenShape) else Modifier)
                    .clip(ChosenShape),
                active = on,
            ) { onPick(view) }
        }
    }
}

/** wideDevice: always there; its menu moves the song between the phone and the computer, or pairs one. */
@Composable
internal fun DeviceKey(modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    val anchor = rememberAnchor()
    Glyph(
        "monitor",
        R.string.playback_device,
        modifier
            .anchor(anchor)
            .clip(RingShape)
            .background(RingFill, RingShape)
            .border(1.dp, RingStroke, RingShape),
        40.dp,
        tint = Color.White,
    ) { navigator.show(Overlay.DeviceMenu(anchor.bounds)) }
}

/** A white 40dp key of the sideways corner, or the 44dp close key of the upright top row. */
@Composable
internal fun PlayerKey(kind: String, @StringRes label: Int, size: Dp, white: Boolean, modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    Glyph(kind, label, modifier, size, tint = if (white) Color.White else Color.Unspecified) { navigator.closePlayer() }
}
