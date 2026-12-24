package org.sonora.personal.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** The dimmed page behind an open drawer: black at half strength, fading with the panel's way in. */
private const val SCRIM = 0x80 / 255f

/** DecelerateInterpolator(1.6f): fast at first, slowing into place. */
private val Decelerate = Easing { fraction -> 1f - (1f - fraction).pow(3.2f) }

/** A panel that slides in from an edge over the dimmed page (the upright sidebar from the start edge, the
 *  upright queue from the end edge with `right`). A tap on the page, a swipe towards its edge, the back key and
 *  the `close` handed to the content put it away: it slides out and only then [onClosed] is called, once. The
 *  caller takes the drawer out of the composition there. It fills the space it is given; the content keeps
 *  clear of the system bars itself. */
@Composable
fun SlideDrawer(
    onClosed: () -> Unit,
    width: Dp,
    right: Boolean = false,
    content: @Composable (close: () -> Unit) -> Unit,
) {
    val density = LocalDensity.current
    val panelWidth = with(density) { width.roundToPx() }.coerceAtLeast(1).toFloat()
    // The panel rests at the start or the end edge; its way out is towards the edge it actually stands at.
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    val side = if (right != mirrored) 1f else -1f
    val fling = with(density) { 600.dp.toPx() }
    val elevation = with(density) { 12.dp.toPx() }
    val scope = rememberCoroutineScope()
    val gone by rememberUpdatedState(onClosed)
    val motion = remember(side) { DrawerMotion(panelWidth, side, scope) { gone() } }
    // Turning the phone gives the drawer another width. The old drawer was a dialog that stayed where it was;
    // here the panel keeps its place too, instead of being made again off the screen and sliding in anew.
    SideEffect { motion.resize(panelWidth) }
    val close = remember(motion) { { motion.close() } }

    // open(): the panel starts off the screen and slides in once it is there.
    LaunchedEffect(motion) { motion.settle() }
    // The back key slides the drawer out before it goes, as a tap on the page does.
    BackHandler { motion.close() }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(motion) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    // The drawer looks at every touch before what is in the panel does, as a view group asked
                    // whether it wants to intercept.
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val velocity = VelocityTracker()
                    velocity.addPointerInputChange(down)
                    val edge = motion.left(size.width.toFloat())
                    // A touch on the panel belongs to the panel's content unless it turns into a closing swipe.
                    val onPanel = down.position.x >= edge && down.position.x < edge + motion.width
                    var reference = down.position.x
                    val downY = down.position.y
                    var startShift = motion.shift
                    var dragging = false
                    var finished = false
                    try {
                        // A list in the panel that has begun to scroll keeps the finger, as a view that asked
                        // its parents not to intercept.
                        var taken = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            velocity.addPointerInputChange(change)
                            if (!change.pressed) {
                                if (dragging) {
                                    change.consume()
                                    finished = true
                                    motion.release(velocity.calculateVelocity().x, fling)
                                } else if (!onPanel) {
                                    // A tap on the dimmed page: where the finger left counts, as before.
                                    val now = motion.left(size.width.toFloat())
                                    val x = change.position.x
                                    if (x < now || x > now + motion.width) motion.close()
                                }
                                break
                            }
                            if (!dragging && !taken) {
                                val dx = change.position.x - reference
                                val dy = change.position.y - downY
                                // From the page any sideways move past the slop drags; from inside the panel it
                                // must also be clearly more sideways than upright.
                                val closing = dx * motion.side > slop && (!onPanel || abs(dx) > abs(dy) * 1.2f)
                                if (closing && motion.grab()) {
                                    dragging = true
                                    reference = change.position.x
                                    startShift = motion.shift
                                }
                            }
                            if (dragging) {
                                val dx = change.position.x - reference
                                // The panel never moves past fully open.
                                motion.shiftTo(startShift + if (dx * motion.side > 0) dx else 0f)
                                change.consume()
                            } else if (onPanel && !taken) {
                                val after = awaitPointerEvent(PointerEventPass.Final)
                                val moved = after.changes.firstOrNull { it.id == down.id }
                                if (moved != null && moved.pressed && moved.previousPressed && moved.isConsumed) {
                                    taken = true
                                }
                            }
                        }
                    } finally {
                        // A gesture taken away in the middle of a drag ends as a finger lifted there.
                        if (dragging && !finished) motion.release(velocity.calculateVelocity().x, fling)
                    }
                }
            },
    ) {
        Box(
            Modifier
                .matchParentSize()
                .drawBehind { drawRect(Color.Black, alpha = SCRIM * motion.shown) }
                // The old drawer was itself the thing to click to close it.
                .semantics {
                    onClick {
                        motion.close()
                        true
                    }
                },
        )
        Box(
            Modifier
                .align(if (right) Alignment.TopEnd else Alignment.TopStart)
                .width(width)
                .fillMaxHeight()
                .graphicsLayer {
                    translationX = motion.shift
                    shadowElevation = elevation
                },
        ) {
            content(close)
        }
    }
}

/** Where the panel is and how it moves. side = -1: it rests at the left edge and leaves leftwards; +1: the right. */
@Stable
private class DrawerMotion(
    width: Float,
    val side: Float,
    private val scope: CoroutineScope,
    private val gone: () -> Unit,
) {
    /** The panel's width in pixels. */
    var width by mutableFloatStateOf(width)
        private set

    /** The panel's translation: 0 = open, side * width = off the screen. */
    var shift by mutableFloatStateOf(side * width)
        private set

    /** How far the panel is in, 0 to 1: the strength of the scrim. */
    val shown: Float get() = 1f - abs(shift) / width

    private var closing = false
    private var settling: Job? = null

    /** The panel's left edge in a drawer of this width. */
    fun left(drawer: Float): Float = if (side < 0) shift else drawer - width + shift

    /** A new width keeps the panel as far in as it was; a slide on its way in goes on to the new place. */
    fun resize(to: Float) {
        if (to == width) return
        shift = shift / width * to
        width = to
        if (!closing && settling?.isActive == true) settle()
    }

    /** shift(x): never past open, never further out than its own width. */
    fun shiftTo(x: Float) {
        if (closing) return
        shift = x.coerceIn(min(0f, side * width), max(0f, side * width))
    }

    /** A finger takes the panel: whatever was sliding it into place stops. False once it is on its way out. */
    fun grab(): Boolean {
        if (closing) return false
        settling?.cancel()
        return true
    }

    /** settle(0, null): slide in, or back in after a drag that did not go far enough. */
    fun settle() {
        if (closing) return
        settling?.cancel()
        settling = scope.launch { slide(0f) }
    }

    /** close(): slide out, then tell the owner; a second call does nothing. */
    fun close() {
        if (closing) return
        settling?.cancel()
        closing = true
        scope.launch {
            slide(side * width)
            gone()
        }
    }

    /** The finger left a dragged panel: away when it is more than a third out or was flung outwards, else back. */
    fun release(speed: Float, fling: Float) {
        if (abs(shift) > width / 3f || speed * side > fling) close() else settle()
    }

    private suspend fun slide(to: Float) {
        val from = shift
        val duration = max(90, (240 * abs(to - from) / width).roundToInt())
        animate(from, to, animationSpec = tween(duration, easing = Decelerate)) { value, _ -> shift = value }
    }
}
