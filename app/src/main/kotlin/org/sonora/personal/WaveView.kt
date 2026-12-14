package org.sonora.personal

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.media.audiofx.Visualizer
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.View
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The desktop's wave along the bottom of the full screen player: two soft lines over a faint fill, with a glow, that
 * move while a song plays and sink away when it stops. Sonora never holds the sound itself (Spotify's app and
 * YouTube's page play it), so by default the levels follow the music's pace rather than measure it; with the live
 * setting on they come from what the phone plays, read through Android's visualizer.
 */
class WaveView(context: Context) : View(context) {
    private val levels = Array(2) { FloatArray(BANDS) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val area = Path()
    private val xs = FloatArray(BANDS + 2)
    private val ys = FloatArray(BANDS + 2)
    private val density: Float = context.resources.displayMetrics.density
    private var color = Color.WHITE
    private var shaded = 0
    private var shadedHeight = 0
    private var playing = false

    /** How far the wave has risen into view, from 0 to 1. */
    private var presence = 0f
    private var last = 0L

    // Live levels: the phone's output, split into bands. `heard` holds the latest, `heardAt` when sound last came.
    private var live = false
    private var visualizer: Visualizer? = null
    private val heard = FloatArray(BANDS)
    private var heardAt = 0L
    private var onFailure: Runnable? = null

    // On a phone that draws triangles on its graphics chip the wave is handed over as strips of them. Curved lines
    // this wide are otherwise drawn in software and uploaded again for every frame, which costs a quarter of a
    // processor for as long as the cover shows.
    private val meshed = Build.VERSION.SDK_INT >= 29
    private val px = FloatArray(POINTS)
    private val py = FloatArray(POINTS)
    private val nx = FloatArray(POINTS)
    private val ny = FloatArray(POINTS)
    private val corners = FloatArray(POINTS * 4)
    private val tints = IntArray(POINTS * 4)
    private val plain = Paint()

    init {
        line.style = Paint.Style.STROKE
        line.strokeWidth = 2 * density
        line.strokeCap = Paint.Cap.ROUND
        line.strokeJoin = Paint.Join.ROUND
        glow.style = Paint.Style.STROKE
        glow.strokeCap = Paint.Cap.ROUND
        glow.strokeJoin = Paint.Join.ROUND
        fill.style = Paint.Style.FILL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setColor(value: Int) {
        if (value != color) {
            color = value
            shaded = 0
            invalidate()
        }
    }

    /** The wave rises while this is on and sinks when it goes off; it draws nothing once it has sunk. */
    fun setPlaying(value: Boolean) {
        if (value == playing) return
        playing = value
        last = 0
        listen()
        postInvalidateOnAnimation()
    }

    /** Whether the wave follows the sound the phone plays; it needs the record audio permission. */
    fun setLive(value: Boolean) {
        if (value == live) return
        live = value
        listen()
    }

    /** Runs when the phone will not share its sound, after which the wave keeps its own motion. */
    fun setOnFailure(action: Runnable?) {
        onFailure = action
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        listen()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopListening()
    }

    /** Listens only while it is wanted, a song plays and the wave is on screen, so it costs nothing otherwise. */
    private fun listen() {
        val want = live && playing && isAttachedToWindow
        if (!want) {
            stopListening()
            return
        }
        if (visualizer != null) return
        try {
            // Session 0 is everything the phone plays: Spotify's app and the YouTube page alike.
            val created = Visualizer(0)
            visualizer = created
            created.setEnabled(false)
            val range = Visualizer.getCaptureSizeRange()
            created.setCaptureSize(max(range[0], min(range[1], 1024)))
            created.setScalingMode(Visualizer.SCALING_MODE_NORMALIZED)
            val rate = created.samplingRate
            created.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, wave: ByteArray?, samplingRate: Int) {}

                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray, samplingRate: Int) {
                        heardBands(fft, rate)
                    }
                },
                min(Visualizer.getMaxCaptureRate(), 30000),
                false,
                true,
            )
            if (created.setEnabled(true) != Visualizer.SUCCESS) throw IllegalStateException("visualizer")
        } catch (e: Throwable) {
            Log.w("Sonora", "visualizer failed: $e")
            stopListening()
            live = false
            onFailure?.run()
        }
    }

    private fun stopListening() {
        val running = visualizer ?: return
        try {
            running.setEnabled(false)
            running.release()
        } catch (ignored: Throwable) {
        }
        visualizer = null
    }

    /** Splits one capture into the wave's bands, spaced evenly in pitch from 40 Hz to 14 kHz, in decibels. */
    private fun heardBands(fft: ByteArray, rateMilliHz: Int) {
        val bins = fft.size / 2
        val rate = rateMilliHz / 1000f
        val binWidth = rate / fft.size
        var any = false
        for (b in 0 until BANDS) {
            val low = 40 * (14000 / 40.0).pow(b / BANDS.toDouble())
            val high = 40 * (14000 / 40.0).pow((b + 1) / BANDS.toDouble())
            val from = max(1, floor(low / binWidth).toInt())
            val to = min(bins - 1, max(from, ceil(high / binWidth).toInt()))
            var peak = 0f
            for (k in from..to) {
                val re = fft[2 * k].toFloat()
                val im = fft[2 * k + 1].toFloat()
                peak = max(peak, hypot(re, im))
            }
            if (peak > 0) any = true
            // Higher bands carry less energy; a gentle tilt keeps them in sight, as the desktop's does.
            val db = 20 * log10(1 + peak) + 6f * b / (BANDS - 1)
            heard[b] = max(0f, min(1f, (db - 6) / 34f))
        }
        if (any) heardAt = SystemClock.uptimeMillis()
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0.016f else min(0.25f, (now - last) / 1000f)
        last = now
        val target = if (playing) 1f else 0f
        presence += (target - presence) * (1 - exp(-dt / (if (playing) 0.5f else 0.3f)))
        if (abs(target - presence) < 1e-3f) presence = target
        val t = now / 1000f
        val ease = 1 - exp(-dt / 0.12f)
        // Live levels rise fast and fall slowly; with no sound for a while (or none shared) the own motion returns.
        val hearing = visualizer != null && now - heardAt < 1500
        val rise = 1 - exp(-dt / 0.05f)
        val fall = 1 - exp(-dt / 0.2f)
        for (c in 0 until 2) {
            for (i in 0 until BANDS) {
                val goal: Float
                if (hearing) {
                    val a = heard[max(0, i - 1)]
                    val b = heard[i]
                    val d = heard[min(BANDS - 1, i + 1)]
                    goal = if (c == 0) (a + b + d) / 3f * 0.9f else b
                } else {
                    goal = shape(i, c, t)
                }
                val k = if (hearing) (if (goal > levels[c][i]) rise else fall) else ease
                levels[c][i] += (goal - levels[c][i]) * k
            }
        }
        if (presence > 0) {
            val width = width
            val height = height
            val inset = line.strokeWidth
            val span = height - inset * 2
            if (shaded != color || shadedHeight != height) {
                shaded = color
                shadedHeight = height
                fill.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), withAlpha(color, FILL), withAlpha(color, FILL_BASE), Shader.TileMode.CLAMP)
            }
            val step = width / BANDS.toFloat()
            for (c in 0 until 2) {
                val bands = levels[c]
                xs[0] = 0f
                ys[0] = crest(bands[0], height, inset, span)
                for (i in 0 until BANDS) {
                    xs[i + 1] = step * (i + 0.5f)
                    ys[i + 1] = crest(bands[i], height, inset, span)
                }
                xs[BANDS + 1] = width.toFloat()
                ys[BANDS + 1] = crest(bands[BANDS - 1], height, inset, span)
                if (meshed) {
                    mesh(canvas, WEIGHTS[c], width, height)
                    continue
                }
                trace()
                area.set(path)
                area.lineTo(width.toFloat(), height.toFloat())
                area.lineTo(0f, height.toFloat())
                area.close()
                fill.alpha = Math.round(255 * WEIGHTS[c] * presence)
                canvas.drawPath(area, fill)
                // The glow is a few wide faint strokes rather than a blur, which would redraw the wave in software each frame.
                val strength = OPACITY * 2 * WEIGHTS[c] * GLOW_OPACITY * presence
                for (g in GLOW_WIDTHS.indices) {
                    glow.strokeWidth = GLOW_WIDTHS[g] * density
                    glow.color = withAlpha(color, strength * GLOW_ALPHAS[g])
                    canvas.drawPath(path, glow)
                }
                line.color = withAlpha(color, OPACITY * 2 * WEIGHTS[c] * presence)
                canvas.drawPath(path, line)
            }
        }
        // Thirty frames a second keep the wave smooth for a fraction of the power a full rate would take.
        if (playing || presence > 0) postInvalidateDelayed(FRAME)
    }

    /** One channel: the fill under the line, the glow as a band that fades to both sides, and the line itself. */
    private fun mesh(canvas: Canvas, weight: Float, width: Int, height: Int) {
        val n = xs.size
        var k = 0
        for (i in 0 until n - 1) {
            val b = max(0, i - 1)
            val a = min(n - 1, i + 2)
            val x0 = xs[i]
            val y0 = ys[i]
            val x1 = x0 + (xs[i + 1] - xs[b]) / 6
            val y1 = y0 + (ys[i + 1] - ys[b]) / 6
            val x3 = xs[i + 1]
            val y3 = ys[i + 1]
            val x2 = x3 - (xs[a] - xs[i]) / 6
            val y2 = y3 - (ys[a] - ys[i]) / 6
            for (j in 0 until SUB) {
                val u = j / SUB.toFloat()
                val v = 1 - u
                val c0 = v * v * v
                val c1 = 3 * v * v * u
                val c2 = 3 * v * u * u
                val c3 = u * u * u
                px[k] = c0 * x0 + c1 * x1 + c2 * x2 + c3 * x3
                py[k] = c0 * y0 + c1 * y1 + c2 * y2 + c3 * y3
                k++
            }
        }
        px[k] = xs[n - 1]
        py[k] = ys[n - 1]
        for (j in 0 until POINTS) {
            val b = max(0, j - 1)
            val a = min(POINTS - 1, j + 1)
            val dx = px[a] - px[b]
            val dy = py[a] - py[b]
            val length = hypot(dx, dy)
            if (length < 1e-4f) {
                nx[j] = 0f
                ny[j] = -1f
            } else {
                nx[j] = dy / length
                ny[j] = -dx / length
            }
        }
        val shown = weight * presence
        for (j in 0 until POINTS) {
            corners[4 * j] = px[j]
            corners[4 * j + 1] = py[j]
            corners[4 * j + 2] = px[j]
            corners[4 * j + 3] = height.toFloat()
            tints[2 * j] = withAlpha(color, (FILL + (FILL_BASE - FILL) * py[j] / height) * shown)
            tints[2 * j + 1] = withAlpha(color, FILL_BASE * shown)
        }
        canvas.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, POINTS * 4, corners, 0, null, 0, tints, 0, null, 0, 0, plain)
        // The three wide faint strokes of the glow add up to this much at the line and to nothing six points away.
        val reach = GLOW_WIDTHS[0] * density / 2
        val glowing = OPACITY * 2 * weight * GLOW_OPACITY * presence * 0.38f
        val half = line.strokeWidth / 2
        val edge = max(1f, density / 2)
        val solid = OPACITY * 2 * shown
        band(canvas, -reach, 0f, 0f, glowing)
        band(canvas, 0f, glowing, reach, 0f)
        band(canvas, -half - edge, 0f, -half, solid)
        band(canvas, -half, solid, half, solid)
        band(canvas, half, solid, half + edge, 0f)
    }

    /** A band along the line between two distances from it, shaded from one strength to the other. */
    private fun band(canvas: Canvas, from: Float, fromAlpha: Float, to: Float, toAlpha: Float) {
        val first = withAlpha(color, fromAlpha)
        val second = withAlpha(color, toAlpha)
        for (j in 0 until POINTS) {
            corners[4 * j] = px[j] + nx[j] * from
            corners[4 * j + 1] = py[j] + ny[j] * from
            corners[4 * j + 2] = px[j] + nx[j] * to
            corners[4 * j + 3] = py[j] + ny[j] * to
            tints[2 * j] = first
            tints[2 * j + 1] = second
        }
        canvas.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, POINTS * 4, corners, 0, null, 0, tints, 0, null, 0, 0, plain)
    }

    private fun crest(level: Float, height: Int, inset: Float, span: Float): Float =
        height - inset - span * max(0f, min(1f, level)) * presence

    /** A Catmull-Rom spline through the points, so each crest lands on its band, as on the desktop. */
    private fun trace() {
        path.reset()
        path.moveTo(xs[0], ys[0])
        val n = xs.size
        for (i in 0 until n - 1) {
            val b = max(0, i - 1)
            val a = min(n - 1, i + 2)
            path.cubicTo(
                xs[i] + (xs[i + 1] - xs[b]) / 6,
                ys[i] + (ys[i + 1] - ys[b]) / 6,
                xs[i + 1] - (xs[a] - xs[i]) / 6,
                ys[i + 1] - (ys[a] - ys[i]) / 6,
                xs[i + 1],
                ys[i + 1],
            )
        }
    }

    private companion object {
        private const val BANDS = 32

        /** The quieter channel behind, the louder in front, as on the desktop. */
        private val WEIGHTS = floatArrayOf(0.62f, 1f)
        private const val OPACITY = 0.32f
        private const val GLOW_OPACITY = 0.9f
        private const val FILL = 0.22f
        private const val FILL_BASE = 0.05f
        private val GLOW_WIDTHS = floatArrayOf(12f, 7f, 4f)
        private val GLOW_ALPHAS = floatArrayOf(0.08f, 0.14f, 0.22f)
        private const val FRAME = 33L
        private const val SUB = 4
        private const val POINTS = (BANDS + 1) * SUB + 1

        /** Where band i of a channel heads at time t: a few slow travelling waves, louder in the low bands, with a pulse. */
        private fun shape(i: Int, channel: Int, t: Float): Float {
            val x = i / (BANDS - 1).toFloat()
            val body = 0.5f + 0.22f * sin(x * 11 - t * 1.6f + channel) + 0.16f * sin(x * 23 + t * 2.3f + channel * 2) + 0.12f * sin(x * 41 - t * 3.7f)
            val pulse = (0.5 + 0.5 * sin(t * 2 * Math.PI * 1.9)).pow(4).toFloat()
            return (0.25f + 0.5f * (1 - x)) * body + 0.22f * pulse * (1 - x) * (1 - x)
        }

        private fun withAlpha(color: Int, alpha: Float): Int =
            (Math.round(255 * max(0f, min(1f, alpha))) shl 24) or (color and 0xFFFFFF)
    }
}
