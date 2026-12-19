package org.sonora.personal.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.Ref
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.data.PlaybackProgress
import org.sonora.personal.data.PlaybackState
import org.sonora.personal.data.clock
import org.sonora.personal.state.Overlay
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.components.Glyph
import org.sonora.personal.ui.components.Rule
import org.sonora.personal.ui.components.SeekBar
import org.sonora.personal.ui.components.TrackArtwork
import org.sonora.personal.ui.components.anchor
import org.sonora.personal.ui.components.rememberAnchor
import org.sonora.personal.ui.components.tick
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme
import org.sonora.personal.ui.theme.sourceLabel

/** How often a running time is written again between two reports of the player. */
private const val TickMs = 250L

/** After the finger left the seek bar its time stays written this long at most, while the player has not
 *  answered: the bar itself waits as long before it goes back. */
private const val AnswerMs = 1000L

private val TitleStyle = AppType.text(14)
private val TimeStyle = AppType.text(11)

/** createPlayer(): the player docked under the upright page. A hairline, then the song with the device key and
 *  the heart, the seek bar between its two times, and the five keys. It is as tall as its rows and as wide as
 *  it is given; the hairline above it is its own. Everything it shows comes from PlaybackRepository. */
@Composable
fun MiniPlayer(modifier: Modifier = Modifier) {
    val palette = SonoraTheme.palette
    val container = LocalContainer.current
    val playback = container.playback
    val navigator = LocalNavigator.current
    val state by playback.state.collectAsStateWithLifecycle()
    val open = remember(navigator) { { navigator.openPlayer() } }
    Column(modifier.fillMaxWidth()) {
        Rule()
        Column(
            Modifier
                .fillMaxWidth()
                .background(palette.background)
                .padding(start = 14.dp, top = 10.dp, end = 14.dp, bottom = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NowCover(state.track, 44.dp, open)
                NowNames(state, PaddingValues(start = 12.dp, end = 6.dp), Modifier.weight(1f), open)
                // The song moves between the phone and the computer from this key. It stays when no computer is
                // paired: its menu is then where one is paired again.
                NowDevice(44.dp)
                // The heart reaches into the bar's own edge, so that its icon stands nearer to it.
                NowHeart(state, 44.dp, Modifier.overhang(11.dp))
            }
            NowSeekRow(
                label = 40.dp,
                bar = 28.dp,
                elapsedAlign = TextAlign.Start,
                lengthAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph("shuffle", R.string.shuffle, active = state.shuffle, onClick = playback::toggleShuffle)
                Glyph("previous", R.string.previous, onClick = playback::previous)
                NowPlayKey(state, 52.dp, Modifier.padding(horizontal = 10.dp))
                Glyph("next", R.string.next, onClick = playback::next)
                Glyph("repeat", R.string.repeat, active = state.repeat > 0, single = state.repeat == 2,
                    onClick = playback::cycleRepeat)
            }
        }
    }
}

/** A view's negative end margin: the row counts it narrower than it is, and it is drawn and pressed over what
 *  lies beyond. */
private fun Modifier.overhang(by: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout((placeable.width - by.roundToPx()).coerceAtLeast(0), placeable.height) { placeable.placeRelative(0, 0) }
}

/** A press that shows nothing, as on the old cover and names, which had no background of their own. */
private fun Modifier.plainClick(onClick: () -> Unit): Modifier =
    clickable(interactionSource = null, indication = null, onClick = onClick)

/** nowCover: the cover of the song that plays; a press opens the full screen player. With no song the cover is
 *  left as it was, so the song that stopped keeps its picture. It always reads "Now playing". */
@Composable
internal fun NowCover(track: Track?, size: Dp, onClick: () -> Unit) {
    val name = stringResource(R.string.now_playing)
    val kept = remember { Ref<Track>() }
    if (track != null) kept.value = track
    TrackArtwork(
        kept.value,
        Modifier.size(size).plainClick(onClick).clearAndSetSemantics { contentDescription = name },
    )
}

/** nowTitle and nowArtist: the two lines beside the cover; a press opens the full screen player. */
@Composable
internal fun NowNames(state: PlaybackState, padding: PaddingValues, modifier: Modifier, onClick: () -> Unit) {
    val palette = SonoraTheme.palette
    Column(modifier.plainClick(onClick).padding(padding)) {
        Text(
            state.track?.title ?: stringResource(R.string.nothing_playing),
            color = palette.text,
            style = TitleStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            nowLine(state),
            Modifier.padding(top = 3.dp),
            color = palette.muted,
            style = AppType.small,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The second line: the preview mark, the artist, then where the song comes from, which is the paired computer
 *  while its song is the one shown. Empty with no song. */
@Composable
private fun nowLine(state: PlaybackState): String {
    val track = state.track ?: return ""
    val preview = if (state.preview) stringResource(R.string.preview_playing) + " · " else ""
    val artist = if (track.artist.trim { it <= ' ' }.isEmpty()) "" else track.artist + " · "
    val from = if (state.following) {
        stringResource(R.string.desktop_playing_there, state.computer)
    } else {
        stringResource(sourceLabel(track.source))
    }
    return preview + artist + from
}

/** nowHeart: filled, and named "Remove from favorites", while the song is a favourite. */
@Composable
internal fun NowHeart(state: PlaybackState, size: Dp, modifier: Modifier = Modifier) {
    val playback = LocalContainer.current.playback
    val liked = state.track != null && state.favorite
    Glyph(
        if (liked) "heart_filled" else "heart",
        if (liked) R.string.unfavorite else R.string.favorite,
        modifier,
        size,
        active = liked,
        onClick = playback::toggleFavorite,
    )
}

/** barDevice: opens the playback device menu under itself. It shows whether a computer is paired or not. */
@Composable
internal fun NowDevice(size: Dp) {
    val navigator = LocalNavigator.current
    val anchor = rememberAnchor()
    Glyph("monitor", R.string.playback_device, Modifier.anchor(anchor), size) {
        navigator.show(Overlay.DeviceMenu(anchor.bounds))
    }
}

/** toggle: the round play key. Play with nothing chosen starts the songs played last, as the widget does, so the
 *  key stays live. It asks for the notification permission first, as every way to start a song does. */
@Composable
internal fun NowPlayKey(state: PlaybackState, size: Dp, modifier: Modifier = Modifier) {
    val playback = LocalContainer.current.playback
    val actions = LocalActions.current
    val sounds = state.playing || state.loading
    Glyph(
        if (sounds) "pause" else "play",
        if (sounds) R.string.pause else R.string.play,
        modifier,
        size,
        filled = true,
    ) {
        actions.requestNotificationPermission()
        playback.toggle()
    }
}

/** timeLeft, progress and timeRight: the place in the song, the seek bar, the song's length. The place runs on
 *  by itself between two reports of the player; while the bar is dragged it is the finger's place. Only this
 *  row is drawn again when the time moves. */
@Composable
internal fun NowSeekRow(
    label: Dp,
    bar: Dp,
    elapsedAlign: TextAlign,
    lengthAlign: TextAlign,
    modifier: Modifier = Modifier,
) {
    val palette = SonoraTheme.palette
    val playback = LocalContainer.current.playback
    val progress by playback.progress.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reading by rememberUpdatedState(progress)
    // The old `seeking`: where the finger is while it is on the bar.
    var dragged by remember { mutableStateOf<Long?>(null) }
    // The reading that stood when the finger left. Until the player reports again the time stays where it was
    // put, as it stayed between two redraws of the old player.
    var left by remember { mutableStateOf<PlaybackProgress?>(null) }
    var elapsed by remember { mutableStateOf(clock(progress.now())) }

    LaunchedEffect(progress, dragged) {
        val finger = dragged
        if (finger != null) {
            elapsed = clock(finger)
            return@LaunchedEffect
        }
        if (left == progress) delay(AnswerMs)
        left = null
        while (true) {
            elapsed = clock(progress.now())
            if (!progress.running) break
            lifecycle.tick(TickMs)
        }
    }

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(elapsed, Modifier.width(label), color = palette.muted, style = TimeStyle, textAlign = elapsedAlign)
        SeekBar(
            progress,
            playback::seekTo,
            Modifier.weight(1f).height(bar),
            onDrag = { place ->
                if (place == null && dragged != null) left = reading
                dragged = place
            },
        )
        Text(
            clock(progress.durationMs),
            Modifier.width(label),
            color = palette.muted,
            style = TimeStyle,
            textAlign = lengthAlign,
        )
    }
}
