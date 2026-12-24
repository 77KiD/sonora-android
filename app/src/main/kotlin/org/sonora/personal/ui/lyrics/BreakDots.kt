package org.sonora.personal.ui.lyrics

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// The instrumental break before a timed line (LyricRow of main 0.15.0). Before a line that a break leads up to,
// the row opens room above itself and shows the break as three dots, as desktop Sonora does: the first springs
// up and the other two fan out of it, the sung colour runs across them while a slow breath swells along the row,
// and just before the line they each take a last breath and breathe out to nothing, the last first, as the room
// closes. Every number is LyricRow's.

/** A dot's width and the gap between two, against the text size. */
private const val DOT = 0.36f
private const val DOT_GAP = 0.32f

/** The room the dots stand in, against the text size. */
private const val ROOM = 0.95f
private const val OPENING = 450L
private const val CLOSING = 320L
private const val APPEAR = 80L
private const val SPIT = 130L
private const val SPIT_NEXT = 25L
private const val GROWING = 420L

/** The sung colour waits this long, then runs across the dots until the dots start to leave. */
private const val HOLD = 500L
private const val BREATH_SPAN = 2600L
private const val BREATH_LAG = 220L
private const val BREATH = 0.12f
private const val LIFT = 0.1f

/** The dots leave over LEAVE, ending GONE before the line, the last first and each before it STAGGER later. */
private const val LEAVE = 330L
private const val GONE = 130L
private const val STAGGER = 24L
private const val LEAVE_BREATH = 220L
private const val LEAVE_SWELL = 1.22f

/** OvershootInterpolator(1.8f). */
private fun spring(t: Float): Float {
    val u = t - 1f
    return u * u * ((1.8f + 1f) * u + 1.8f) + 1f
}

private fun ease(value: Float): Float {
    val x = value.coerceIn(0f, 1f)
    val rest = 1 - x
    return 1 - rest * rest * rest
}

/** How open the room is, from nothing to all of it: quick to open, and shut as the line starts. */
private fun open(into: Long, span: Long, still: Boolean): Float {
    if (still) return 1f
    val opening = ease(into / OPENING.toFloat())
    val closing = ease((span - into) / CLOSING.toFloat())
    return minOf(opening, closing)
}

/** The room above a line whose break is [into] ms in, of [span] in all, in pixels for text of [size] pixels; 0 with
 *  no break playing (a negative [into]). The room only changes size while it opens and closes, so the rows below
 *  move only then. */
internal fun breakRoom(into: Long, span: Long, still: Boolean, size: Float): Int =
    if (into < 0) 0 else (open(into, span, still) * ROOM * size).roundToInt()

/** Draws the three dots in the room of a row whose padding above the room is [padding] pixels and whose text is
 *  [size] pixels, from [dim] to [lit] as they are sung. Nothing with a negative [into]. */
internal fun DrawScope.breakDots(
    into: Long,
    span: Long,
    still: Boolean,
    size: Float,
    padding: Float,
    dim: Color,
    lit: Color,
) {
    if (into < 0) return
    val radius = DOT * size / 2
    val step = (DOT + DOT_GAP) * size
    val room = open(into, span, still) * ROOM * size
    if (room <= 0) return
    val x0 = radius + 0.05f * size
    val y0 = padding + room / 2
    // The sung colour sets out once the dots are in and has crossed them as they start to leave.
    val leaving = span - GONE - LEAVE
    val sung = ((into - HOLD) / maxOf(1L, leaving - HOLD).toFloat()).coerceIn(0f, 1f)
    for (k in 0 until 3) {
        var scale = 1f
        var along = k.toFloat()
        var lift = 0f
        var alpha = 1f
        if (!still) {
            // Coming in: the first springs up, then spits the other two out of itself, which fan out as one.
            val from = if (k == 0) APPEAR else APPEAR + SPIT + (k - 1) * SPIT_NEXT
            val grown = (into - from) / GROWING.toFloat()
            if (grown <= 0) continue
            val sprung = if (grown >= 1) 1f else spring(grown)
            scale = if (k == 0) sprung else 0.25f + 0.75f * sprung
            along = if (k == 0) 0f else k * sprung
            // A slow breath runs along the row.
            val breathing = into - k * BREATH_LAG
            scale *= 1 + BREATH * 0.5f * (1 - cos(2 * PI * maxOf(0L, breathing) / BREATH_SPAN).toFloat())
            // Leaving: a last breath in, then out to nothing, the last dot first.
            val out = into - (leaving + (2 - k) * STAGGER)
            if (out > 0) {
                val u = out / LEAVE_BREATH.toFloat()
                val swell = if (u < 0.45f) 1 + (LEAVE_SWELL - 1) * ease(u / 0.45f) else LEAVE_SWELL * (1 - ease((u - 0.45f) / 0.55f))
                scale *= maxOf(0f, swell)
                alpha = (swell / 0.5f).coerceIn(0f, 1f)
                lift -= 0.06f * size * ease(u)
            }
        }
        if (scale <= 0.01f || alpha <= 0.01f) continue
        // The dot being sung stands a little above the others.
        val part = (sung * 3 - k).coerceIn(0f, 1f)
        if (!still && part > 0 && part < 1) lift -= LIFT * size * sin(PI * part).toFloat()
        val color = blend(dim, lit, part)
        drawCircle(
            color.copy(alpha = (color.alpha * 255f * alpha).roundToInt() / 255f),
            radius * scale,
            Offset(x0 + along * step, y0 + lift),
        )
    }
}

/** LyricRow.blend: each of the four channels from one colour to the other, rounded as 8 bit values. */
private fun blend(from: Color, to: Color, part: Float): Color {
    fun channel(a: Float, b: Float): Int = (a * 255f + (b * 255f - a * 255f) * part).roundToInt()
    return Color(
        red = channel(from.red, to.red),
        green = channel(from.green, to.green),
        blue = channel(from.blue, to.blue),
        alpha = channel(from.alpha, to.alpha),
    )
}
