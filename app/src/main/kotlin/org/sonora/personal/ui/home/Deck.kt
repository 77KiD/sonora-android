package org.sonora.personal.ui.home

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.sonora.personal.R
import org.sonora.personal.Track
import org.sonora.personal.state.Overlay
import org.sonora.personal.state.home.DeckAt
import org.sonora.personal.state.home.QUICK_ROWS
import org.sonora.personal.state.home.settled
import org.sonora.personal.ui.LocalNavigator
import org.sonora.personal.ui.LocalWindowLayout
import org.sonora.personal.ui.components.Glyph
import org.sonora.personal.ui.components.TintedIcon
import org.sonora.personal.ui.components.TrackArtwork
import org.sonora.personal.ui.components.columnsFor
import org.sonora.personal.ui.components.glyphResource
import org.sonora.personal.ui.theme.AppType
import org.sonora.personal.ui.theme.SonoraTheme

private val CardShape = RoundedCornerShape(10.dp)
private val PagerShape = RoundedCornerShape(8.dp)
private val RowTitle = AppType.text(13)
private val RowLine = AppType.text(11)

/** The platform's own easing of a view animation nobody gave one to (AccelerateDecelerateInterpolator). */
private val ViewEasing = Easing { t -> (cos((t + 1) * PI) / 2 + 0.5).toFloat() }
/** DecelerateInterpolator(): the new page comes in fast and slows to a stop. */
private val Decelerate = Easing { t -> 1f - (1f - t) * (1f - t) }

/** deck(heading, picks, at, pick, more), main-1 §1.13: a card of songs, five to a column, paged with the arrows
 *  beside its title or by a swipe to either side. [at] keeps the page and the columns it was laid out for;
 *  [onMore], when given, opens the whole list and takes the arrows' place. A long press on a row opens the song
 *  menu with [menuList] as the list the song stands in. */
@Composable
internal fun Deck(
    heading: String,
    picks: List<Track>,
    at: StateFlow<DeckAt>,
    onMove: (DeckAt) -> Unit,
    menuList: List<Track>,
    onMore: (() -> Unit)?,
    onPick: (Track) -> Unit,
) {
    val palette = SonoraTheme.palette
    val navigator = LocalNavigator.current
    val columns = min(3, columnsFor(LocalWindowLayout.current, 1, 300.dp))
    val stored by at.collectAsStateWithLifecycle()
    // A change of columns starts the deck again at its first page; a page past the end is the last one.
    val now = stored.settled(columns, picks.size)
    SideEffect { if (now != stored) onMove(now) }
    val slots = columns * QUICK_ROWS
    val pages = max(1, (picks.size + slots - 1) / slots)
    val page = now.page

    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val width = remember { intArrayOf(0) }
    val current by rememberUpdatedState(now)
    val pageCount by rememberUpdatedState(pages)
    val move by rememberUpdatedState(onMove)

    // The page slides out to the side it is turned to and the new one slides in after it; the card stays put.
    val turn: (Int) -> Unit = remember {
        { direction ->
            val from = current.page
            val by = if (direction > 0 && from < pageCount - 1) 1 else if (direction < 0 && from > 0) -1 else 0
            val across = width[0].toFloat()
            scope.launch {
                if (by == 0 || across == 0f) {
                    offset.animateTo(0f, tween(150, easing = ViewEasing))
                    return@launch
                }
                offset.animateTo(-by * across, tween(130, easing = ViewEasing))
                val last = pageCount - 1
                move(current.copy(page = (current.page + by).coerceIn(0, max(0, last))))
                offset.snapTo(by * across)
                offset.animateTo(0f, tween(190, easing = Decelerate))
            }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 2.dp, top = 22.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(heading, Modifier.weight(1f), color = palette.text, style = AppType.sectionTitle)
            if (onMore != null) {
                // The Songs deck shows only the arrow to the whole list; Quick picks shows only the pager.
                Glyph("forward", R.string.browse_sources, size = 36.dp, onClick = onMore)
            } else {
                PageButton("back", R.string.previous_page, page > 0) { turn(-1) }
                PageButton("forward", R.string.next_page, page < pages - 1, Modifier.padding(start = 6.dp)) { turn(1) }
            }
        }
        val fast = with(LocalDensity.current) { 500.dp.toPx() }
        Box(
            Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(palette.background)
                .border(1.dp, palette.border, CardShape)
                .onSizeChanged { width[0] = it.width }
                .pointerInput(Unit) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        // The card looks at every touch before its rows do, as a view group asked whether it
                        // wants to intercept: a drag to the side turns the page; one up or down is left to the
                        // list the card is in.
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val velocity = VelocityTracker()
                        velocity.addPointerInputChange(down)
                        var startX = down.position.x
                        val startY = down.position.y
                        var dragging = false
                        var finished = false
                        var taken = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                velocity.addPointerInputChange(change)
                                if (!change.pressed) {
                                    if (dragging) {
                                        change.consume()
                                        finished = true
                                        val moved = offset.value
                                        val speed = velocity.calculateVelocity().x
                                        val quarter = width[0] / 4f
                                        turn(
                                            when {
                                                moved < 0 && (moved < -quarter || speed < -fast) -> 1
                                                moved > 0 && (moved > quarter || speed > fast) -> -1
                                                else -> 0
                                            },
                                        )
                                    }
                                    break
                                }
                                if (!dragging && !taken) {
                                    val dx = change.position.x - startX
                                    val dy = change.position.y - startY
                                    if (abs(dx) > slop && abs(dx) > abs(dy) * 1.5f) {
                                        dragging = true
                                        startX = change.position.x
                                        scope.launch { offset.stop() }
                                    }
                                }
                                if (dragging) {
                                    val dx = change.position.x - startX
                                    // A side with no page gives way only a little.
                                    val open = if (dx < 0) current.page < pageCount - 1 else current.page > 0
                                    val shift = if (open) dx else dx * 0.25f
                                    scope.launch { offset.snapTo(shift) }
                                    change.consume()
                                } else if (!taken) {
                                    // The list that has begun to scroll up or down keeps the finger.
                                    val after = awaitPointerEvent(PointerEventPass.Final)
                                    val moved = after.changes.firstOrNull { it.id == down.id }
                                    if (moved != null && moved.pressed && moved.previousPressed && moved.isConsumed) {
                                        taken = true
                                    }
                                }
                            }
                        } finally {
                            // A gesture taken away in the middle of a drag springs back.
                            if (dragging && !finished) turn(0)
                        }
                    }
                },
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .graphicsLayer { translationX = offset.value }
                    .padding(6.dp),
            ) {
                val from = page * slots
                for (column in 0 until columns) {
                    if (column > 0) {
                        val line = with(LocalDensity.current) { max(1, 0.7.dp.toPx().roundToInt()).toDp() }
                        Box(
                            Modifier
                                .padding(start = 4.dp, top = 6.dp, end = 4.dp, bottom = 6.dp)
                                .width(line)
                                .fillMaxHeight()
                                .background(palette.border),
                        )
                    }
                    // A column stops at the end of the list: the last page may have short or empty columns.
                    val first = from + column * QUICK_ROWS
                    val rows = (picks.size - first).coerceIn(0, QUICK_ROWS)
                    Column(Modifier.weight(1f)) {
                        for (row in 0 until rows) {
                            val track = picks[first + row]
                            QuickRow(
                                track,
                                onClick = { onPick(track) },
                                onLongClick = { navigator.show(Overlay.TrackMenu(track, list = menuList)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** pageButton(kind, label): a bordered arrow beside a deck's title, as the desktop draws its pager. */
@Composable
private fun PageButton(
    kind: String,
    @StringRes label: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = SonoraTheme.palette
    val name = stringResource(label)
    Box(
        modifier
            .size(width = 36.dp, height = 32.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(PagerShape)
            .background(palette.background)
            .border(1.dp, palette.border, PagerShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        TintedIcon(glyphResource(kind), palette.text, 15.dp)
    }
}

/** quickRow(track, pick): the cover, the title, and "Songs · artist" under it. */
@Composable
private fun QuickRow(track: Track, onClick: () -> Unit, onLongClick: () -> Unit) {
    val palette = SonoraTheme.palette
    val songs = stringResource(R.string.songs)
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackArtwork(track, Modifier.size(38.dp))
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(track.title, color = palette.text, style = RowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "$songs · ${track.artist}",
                color = palette.muted,
                style = RowLine,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
