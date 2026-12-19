package org.sonora.personal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.animation.OvershootInterpolator;
import android.widget.TextView;

/** A line of timed lyrics. Before a line that an instrumental break leads up to, it opens room above itself and
 *  shows the break as three dots, as desktop Sonora does: the first springs up and the other two fan out of it, the
 *  sung colour runs across them while a slow breath swells along the row, and just before the line they each take
 *  a last breath and breathe out to nothing, the last first, as the room closes. */
final class LyricRow extends TextView {
    /** How long a gap before a line has to be to count as a break, as on the desktop. */
    static final long BREAK = 5000;
    /** A dot's width and the gap between two, against the text size. */
    private static final float DOT = 0.36f, DOT_GAP = 0.32f;
    /** The room the dots stand in, against the text size. */
    private static final float ROOM = 0.95f;
    private static final long OPENING = 450, CLOSING = 320, APPEAR = 80, SPIT = 130, SPIT_NEXT = 25, GROWING = 420;
    /** The sung colour waits this long, then runs across the dots until the dots start to leave. */
    private static final long HOLD = 500;
    private static final long BREATH_SPAN = 2600, BREATH_LAG = 220;
    private static final float BREATH = 0.12f, LIFT = 0.1f;
    /** The dots leave over LEAVE, ending GONE before the line, the last first and each before it STAGGER later. */
    private static final long LEAVE = 330, GONE = 130, STAGGER = 24, LEAVE_BREATH = 220;
    private static final float LEAVE_SWELL = 1.22f;
    private static final OvershootInterpolator SPRING = new OvershootInterpolator(1.8f);

    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int padding;
    /** How far into the break the song is and how long the break is, in milliseconds; a negative time when the
     *  line has no break playing before it. */
    private long into = -1, span;
    private int dim, lit;
    private final boolean still;

    LyricRow(Context context, int padding, boolean still) {
        super(context);
        this.padding = padding;
        this.still = still;
    }

    /** Draws the break before this line `into` milliseconds in, of `span` in all, or takes it away with a negative
     *  time. The room only changes size while it opens and closes, so the rows below move only then. */
    void breakAt(long into, long span, int dim, int lit) {
        if (into < 0 && this.into < 0) return;
        this.into = into;
        this.span = span;
        this.dim = dim;
        this.lit = lit;
        int room = into < 0 ? 0 : Math.round(open() * ROOM * getTextSize());
        if (getPaddingTop() != padding + room) setPadding(getPaddingLeft(), padding + room, getPaddingRight(), getPaddingBottom());
        invalidate();
    }

    boolean breaking() {
        return into >= 0;
    }

    /** How open the room is, from nothing to all of it: quick to open, and shut as the line starts. */
    private float open() {
        if (still) return 1;
        float opening = ease(into / (float) OPENING);
        float closing = ease((span - into) / (float) CLOSING);
        return Math.min(opening, closing);
    }

    private static float ease(float x) {
        x = Math.max(0, Math.min(1, x));
        float rest = 1 - x;
        return 1 - rest * rest * rest;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (into < 0) return;
        float size = getTextSize(), radius = DOT * size / 2, step = (DOT + DOT_GAP) * size;
        float room = open() * ROOM * size;
        if (room <= 0) return;
        float x0 = getPaddingLeft() + radius + 0.05f * size, y0 = padding + room / 2;
        // The sung colour sets out once the dots are in and has crossed them as they start to leave.
        long leaving = span - GONE - LEAVE;
        float sung = Math.max(0, Math.min(1, (into - HOLD) / (float) Math.max(1, leaving - HOLD)));
        for (int k = 0; k < 3; k++) {
            float scale = 1, along = k, lift = 0, alpha = 1;
            if (!still) {
                // Coming in: the first springs up, then spits the other two out of itself, which fan out as one.
                long from = k == 0 ? APPEAR : APPEAR + SPIT + (k - 1) * SPIT_NEXT;
                float grown = (into - from) / (float) GROWING;
                if (grown <= 0) continue;
                float sprung = grown >= 1 ? 1 : SPRING.getInterpolation(grown);
                scale = k == 0 ? sprung : 0.25f + 0.75f * sprung;
                along = k == 0 ? 0 : k * sprung;
                // A slow breath runs along the row.
                long breathing = into - k * BREATH_LAG;
                scale *= 1 + BREATH * 0.5f * (1 - (float) Math.cos(2 * Math.PI * Math.max(0, breathing) / BREATH_SPAN));
                // Leaving: a last breath in, then out to nothing, the last dot first.
                long out = into - (leaving + (2 - k) * STAGGER);
                if (out > 0) {
                    float u = out / (float) LEAVE_BREATH;
                    float swell = u < 0.45f ? 1 + (LEAVE_SWELL - 1) * ease(u / 0.45f) : LEAVE_SWELL * (1 - ease((u - 0.45f) / 0.55f));
                    scale *= Math.max(0, swell);
                    alpha = Math.max(0, Math.min(1, swell / 0.5f));
                    lift -= 0.06f * size * ease(u);
                }
            }
            if (scale <= 0.01f || alpha <= 0.01f) continue;
            // The dot being sung stands a little above the others.
            float part = Math.max(0, Math.min(1, sung * 3 - k));
            if (!still && part > 0 && part < 1) lift -= LIFT * size * (float) Math.sin(Math.PI * part);
            dot.setColor(blend(dim, lit, part));
            dot.setAlpha(Math.round(Color.alpha(dot.getColor()) * alpha));
            canvas.drawCircle(x0 + along * step, y0 + lift, radius * scale, dot);
        }
    }

    private static int blend(int from, int to, float part) {
        return Color.argb(
            Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * part),
            Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * part),
            Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * part),
            Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * part));
    }
}
