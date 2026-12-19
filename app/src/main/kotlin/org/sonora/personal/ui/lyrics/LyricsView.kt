package org.sonora.personal.ui.lyrics

import android.os.SystemClock
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.sonora.personal.data.PlaybackProgress
import org.sonora.personal.data.Prefs
import org.sonora.personal.data.lyrics.LyricLine
import org.sonora.personal.state.lyrics.LyricsState
import org.sonora.personal.state.lyrics.LyricsViewModel
import org.sonora.personal.ui.LocalActions
import org.sonora.personal.ui.LocalContainer
import org.sonora.personal.ui.appViewModel
import org.sonora.personal.ui.collect
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.NightDim
import org.sonora.personal.ui.theme.SonoraTheme
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How long before its start a line is lit. */
private const val LIT_EARLY = 150L

/** Between the player's reports the time runs on here, for at most this long. */
private const val RUN_ON = 3000L

/** lyricSettle: for this long after lines are drawn, or the lyrics view opens, the line being sung is put in place
 *  at once, without a glide, and lyrics without times neither roll nor lose the place they go back to. */
private const val SETTLE = 900L

/** ROLL_HOLD: how long lyrics that roll with the song wait after a hand was on them. */
private const val ROLL_HOLD = 4000L

/** Lyrics that roll with the song move one step this often (the old tick while rolling). */
private const val ROLL_STEP = 33L

/** The time the lyrics wait between two looks at the song while it does not move (the old slow tick). */
private const val IDLE_TICK = 250L

/** The lyrics view of the full screen player (main-5 §1.7): the song's lines, the one being sung lit and kept in
 *  the middle, a line that fills as its words are sung, the dots of an instrumental break, untimed lyrics that roll
 *  with the song, or one note while there are none. */
@Composable
internal fun LyricsView(modifier: Modifier) {
    val vm = appViewModel { LyricsViewModel(it) }
    val locale = LocalConfiguration.current.locales[0]
    LaunchedEffect(vm, locale) { vm.watch(locale) }
    val state by vm.state.collectAsStateWithLifecycle()
    // The old player was built empty and asked for the lyrics of the song it showed at once (loadLyrics from
    // updateWide), so what the lyrics held for another song never showed, not even for a frame, as when the player
    // opens again after the song changed while it was closed. With no song what is there stays.
    val playback = LocalContainer.current.playback.state.collectAsStateWithLifecycle()
    val song by remember(playback) { derivedStateOf { playback.value.track?.key() } }
    val leaving = remember { Leaving() }
    val shown = rememberUpdatedState(state)
    DisposableEffect(vm) {
        // clearPlayer: lyrics without times roll with the song or are scrolled by hand, so where they were read to is
        // kept for the lyrics view shown next.
        onDispose {
            val keep = leaving.keep
            val now = shown.value
            if (now is LyricsState.Shown && (song == null || song == now.key) && keep != null) keep() else vm.leave("", 0f)
        }
    }
    BoxWithConstraints(modifier.clipToBounds()) {
        val density = LocalDensity.current
        val height = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
        // The line being sung sits in the middle, so the lyrics pad half their own height above and below.
        val above = max(0, height / 2 - with(density) { 20.dp.roundToPx() })
        val below = height / 2
        when (val now = state) {
            LyricsState.Idle -> Unit
            is LyricsState.Message -> if (song == null || song == now.key) Note(now, above)
            is LyricsState.Shown -> if (song == null || song == now.key) key(now) { Lines(now, vm, height, above, below, leaving) }
        }
    }
}

/** What the view keeps when it goes: set by the lines on screen. */
private class Leaving {
    var keep: (() -> Unit)? = null
}

/** A point the lyrics were moved to by a tap on a line, until the player reports again (lastPosition). */
private class Tapped(val position: Long, val at: Long, val over: PlaybackProgress)

/** What the lines keep between two looks at the song and that nothing draws. */
private class Follow(count: Int) {
    /** Where each row is in the box and how tall, in pixels. */
    val tops = IntArray(count)
    val heights = IntArray(count)

    /** The box's height, padding included (lyricBox.getHeight()). */
    var box = 0

    /** lyricTouched. */
    var touched = 0L

    /** When untimed lyrics last moved a step. */
    var rolled = 0L
    var tapped: Tapped? = null
    var glide: Job? = null
}

/** lyricMessage(int): one centred note, 16sp, muted. */
@Composable
private fun Note(message: LyricsState.Message, above: Int) {
    val density = LocalDensity.current
    Column(Modifier.fillMaxSize().padding(start = 4.dp, end = 12.dp)) {
        Spacer(Modifier.height(with(density) { above.toDp() }))
        Text(
            stringResource(message.text),
            Modifier.fillMaxWidth(),
            color = SonoraTheme.palette.muted,
            style = AppType.text(16),
            textAlign = TextAlign.Center,
        )
    }
}

/** showLyricLines(result) and everything that follows the song on them. */
@Composable
private fun Lines(shown: LyricsState.Shown, vm: LyricsViewModel, viewport: Int, above: Int, below: Int, leaving: Leaving) {
    val result = shown.result
    val lines = result.lines
    val synced = result.synced
    val container = LocalContainer.current
    val actions = LocalActions.current
    val palette = SonoraTheme.palette
    val density = LocalDensity.current
    // The full screen player lies over a darkened cover whatever the theme, so what is on it is drawn light; lines
    // not being sung fade further back there.
    val night = palette.night
    val lit = if (night) Color.White else palette.text
    val dim = if (night) NightDim else palette.muted
    val rest = if (night) KaraokeRest else palette.muted
    val follow = Prefs.LyricFollow.collect()
    val tap by Prefs.LyricTap.collect()
    val karaokeOn by Prefs.KaraokeLyrics.collect()
    val scale by Prefs.LyricScale.collect()
    val progress = container.playback.progress.collectAsStateWithLifecycle()
    val karaoke = synced && karaokeOn
    val size = ((if (night) 22 else 20) * scale.coerceIn(70, 150) / 100f).roundToInt()
    val measurer = rememberTextMeasurer()
    val plain = remember(size) { AppType.text(size, semibold = true) }
    // The lines are spaced at 1.15 times the font's own height, as the old setLineSpacing(0, 1.15f) did.
    val natural = remember(plain, density, measurer) { measurer.measure(AnnotatedString("A"), plain).size.height.toFloat() }
    val style = remember(plain, natural, density) {
        plain.copy(
            lineHeight = with(density) { (natural * 1.15f).toSp() },
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Top, LineHeightStyle.Trim.LastLineBottom),
        )
    }
    val romanLine: TextUnit = remember(natural, density) { with(density) { (natural * 0.7f * 1.15f).toSp() } }
    val textSize = with(density) { size.sp.toPx() }

    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val follower = remember { Follow(lines.size) }
    val laidOut = remember { Channel<Unit>(Channel.CONFLATED) }
    val settle = remember { SystemClock.elapsedRealtime() + SETTLE }
    // Lyrics without times go back to where they were read to, once the lines have their places.
    val restore = remember { vm.takeLeft(shown.key) }
    val step = with(density) { 6.dp.roundToPx() }

    var at by remember { mutableIntStateOf(-1) }
    var filled by remember { mutableIntStateOf(-1) }
    var breakRow by remember { mutableIntStateOf(-1) }
    var breakInto by remember { mutableLongStateOf(-1L) }
    var breakSpan by remember { mutableLongStateOf(0L) }
    val sweep = remember { Sweep() }
    val inPlayer = rememberUpdatedState(night)
    val window = rememberUpdatedState(viewport)
    val filling = rememberUpdatedState(karaoke)

    SideEffect {
        leaving.keep = {
            if (!synced && follower.box > 0) vm.leave(shown.key, scroll.value / follower.box.toFloat()) else vm.leave("", 0f)
        }
    }

    fun centre(index: Int, now: Long) {
        // Lines just drawn, as after the phone is turned, have no place until they are laid out: for that moment the
        // scroll goes to the line at once and follows it (below), where otherwise it glides.
        val y = max(0, follower.tops[index] + follower.heights[index] / 2 - window.value / 2)
        follower.glide?.cancel()
        if (now < settle) {
            scroll.dispatchRawDelta((y - scroll.value).toFloat())
        } else {
            follower.glide = scope.launch { scroll.glideTo(y) }
        }
    }

    // The instrumental break before line `next` while the song is in it, as springy dots above that line; that line
    // is put in the middle as the break starts, the way the desktop moves on to its break.
    fun breaks(next: Int, time: Long, now: Long) {
        // The line is lit LIT_EARLY before it starts, so the break ends there and its room has closed by then.
        val line = lines.getOrNull(next)
        val playing = if (line != null && line.breakFrom >= 0 && time >= line.breakFrom && time + LIT_EARLY < line.start) next else -1
        if (line == null || playing < 0) {
            breakRow = -1
            breakInto = -1L
            return
        }
        breakInto = time - line.breakFrom
        breakSpan = line.start - LIT_EARLY - line.breakFrom
        if (breakRow != playing && inPlayer.value && follow.value) centre(playing, now)
        breakRow = playing
    }

    // followLyrics(): lights the line being sung and keeps it in the middle; between status updates the time runs on.
    fun followLines(p: PlaybackProgress, now: Long) {
        val time = clock(p, now, follower.tapped)
        var line = -1
        for (i in lines.indices) if (lines[i].start <= time + LIT_EARLY) line = i else break
        if (line != at) {
            at = line
            filled = -1
            sweep.reset()
            if (line < 0) {
                follower.glide?.cancel()
                follower.glide = scope.launch { scroll.glideTo(0) }
                return
            }
            if (inPlayer.value && follow.value) centre(line, now)
        }
        if (line >= 0 && filling.value) {
            val words = lines[line].words
            if (words != null) {
                val count = sweep.lit(words, shownText(lines[line]), time)
                if (count >= 0 && count != filled) filled = count
            }
        }
        breaks(line + 1, time, now)
    }

    // rollLyrics(): lyrics without times cannot follow the singing line by line, so with the song playing they roll
    // with it: the first line is in the middle when the singing is taken to begin, a little into the song, and the
    // last when it is taken to end, a little before the song does.
    fun rollLines(p: PlaybackProgress, now: Long) {
        if (!inPlayer.value || !p.running || !follow.value) return
        val length = p.durationMs
        val room = scroll.maxValue
        if (length <= 0 || room <= 0 || now < settle) return
        if (now - follower.touched < ROLL_HOLD) return
        if (now - follower.rolled < ROLL_STEP) return
        follower.rolled = now
        val time = p.positionMs + min(now - p.at, RUN_ON)
        val part = ((time - length * 0.06f) / (length * 0.86f)).coerceIn(0f, 1f)
        val from = scroll.value
        var gap = (room * part).roundToInt() - from
        // Far from its place, as after the song is moved or a hand lets go, it glides there; near, it keeps step.
        if (abs(gap) > step) gap = if (gap > 0) max(1, (gap * 0.12f).roundToInt()) else min(-1, (gap * 0.12f).roundToInt())
        if (gap != 0) scroll.dispatchRawDelta(gap.toFloat())
    }

    LaunchedEffect(Unit) {
        launch {
            for (ignored in laidOut) {
                val now = SystemClock.elapsedRealtime()
                if (now >= settle) continue
                if (synced) {
                    if (at >= 0 && inPlayer.value && follow.value) centre(at, now)
                } else if (restore > 0 && follower.box > 0) {
                    scroll.dispatchRawDelta(((restore * follower.box).roundToInt() - scroll.value).toFloat())
                }
            }
        }
        // The lyric tick: every frame while the song moves, so that a filling line, the dots of a break and rolling
        // lyrics run smoothly; a look four times a second while it stands still.
        while (isActive) {
            val p = progress.value
            val now = SystemClock.elapsedRealtime()
            if (synced) followLines(p, now) else rollLines(p, now)
            if (p.running) withFrameNanos { } else delay(IDLE_TICK)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                // When a hand was last on the lyrics: those that roll with the song wait a moment before they go on.
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        follower.touched = SystemClock.elapsedRealtime()
                    }
                }
            }
            .verticalScroll(scroll)
            .onSizeChanged {
                if (follower.box != it.height) {
                    follower.box = it.height
                    laidOut.trySend(Unit)
                }
            }
            .padding(start = 4.dp, end = 12.dp),
    ) {
        Spacer(Modifier.height(with(density) { above.toDp() }))
        lines.forEachIndexed { index, line ->
            val current = index == at
            val words = karaoke && line.words != null
            val color = when {
                !synced -> lit
                !current -> dim
                words && filled >= 0 -> rest
                else -> lit
            }
            val breaking = index == breakRow
            LineRow(
                line = line,
                style = style,
                romanLine = romanLine,
                color = color,
                lit = lit,
                filled = if (current && words) filled else -1,
                textSize = textSize,
                into = if (breaking) breakInto else -1L,
                span = if (breaking) breakSpan else 0L,
                still = shown.still,
                dim = dim,
                // A timed line plays from its start when tapped, as on the desktop.
                onTap = if (synced && tap) {
                    {
                        vm.seek(line.start)
                        follower.tapped = Tapped(line.start, SystemClock.elapsedRealtime(), progress.value)
                    }
                } else {
                    null
                },
                onPlaced = { coordinates ->
                    val top = coordinates.positionInParent().y.roundToInt()
                    val tall = coordinates.size.height
                    if (follower.tops[index] != top || follower.heights[index] != tall) {
                        follower.tops[index] = top
                        follower.heights[index] = tall
                        laidOut.trySend(Unit)
                    }
                },
            )
        }
        // A sheet from lrc.red names it under the last line, with a link back, as its terms ask and the desktop does.
        val credit = result.credit
        if (credit != null) {
            val link = credit.url.startsWith("https://")
            Text(
                credit.name,
                Modifier
                    .then(if (link) Modifier.clickable(interactionSource = null, indication = null) { actions.openUrl(credit.url) } else Modifier)
                    .padding(top = 18.dp, bottom = 9.dp),
                color = palette.muted,
                style = AppType.text(13).copy(textDecoration = TextDecoration.Underline),
            )
        }
        Spacer(Modifier.height(with(density) { below.toDp() }))
    }
}

/** One line: its text (with the romanization under it), the room of a break above it with the break's dots, 9dp
 *  above and below. */
@Composable
private fun LineRow(
    line: LyricLine,
    style: TextStyle,
    romanLine: TextUnit,
    color: Color,
    lit: Color,
    filled: Int,
    textSize: Float,
    into: Long,
    span: Long,
    still: Boolean,
    dim: Color,
    onTap: (() -> Unit)?,
    onPlaced: (LayoutCoordinates) -> Unit,
) {
    val density = LocalDensity.current
    val padding = with(density) { 9.dp.roundToPx() }
    val room = breakRoom(into, span, still, textSize)
    val text = remember(line, color, lit, filled, romanLine) { lineText(line, color, lit, filled, romanLine) }
    Box(
        Modifier
            .fillMaxWidth()
            .onPlaced(onPlaced)
            .then(if (onTap != null) Modifier.clickable(interactionSource = null, indication = null, onClick = onTap) else Modifier)
            .drawWithContent {
                drawContent()
                breakDots(into, span, still, textSize, padding.toFloat(), dim, lit)
            }
            .padding(
                top = with(density) { (padding + room).toDp() },
                bottom = with(density) { padding.toDp() },
            ),
    ) {
        Text(text, color = color, style = style)
    }
}

/** The song's place now: the last report, or the line last tapped until the player reports again, running on while
 *  the song plays for at most RUN_ON. */
private fun clock(p: PlaybackProgress, now: Long, tapped: Tapped?): Long {
    val moved = tapped?.takeIf { it.over === p }
    val base = moved?.position ?: p.positionMs
    if (!p.running) return base
    val ran = base + min(now - (moved?.at ?: p.at), RUN_ON)
    return if (p.durationMs > 0) min(ran, p.durationMs) else ran
}

/** smoothScrollTo: a short glide to [y]. A hand on the lyrics takes over from it. */
private suspend fun ScrollState.glideTo(y: Int) {
    animateScrollTo(y, tween(250, easing = FastOutSlowInEasing))
}
