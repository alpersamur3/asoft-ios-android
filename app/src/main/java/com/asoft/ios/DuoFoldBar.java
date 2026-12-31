package com.asoft.ios;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * The fold bar: a track with the Duo drawn closed, half open and flat at its places, and a small Duo on it that opens as a finger
 * slides it. It holds at the three places with a tick; a tap on a place lets the Duo go there by itself. Upright it lies right
 * under the Duo and not at the screen's lower edge, where Android takes a pull for a gesture of its own.
 */
final class DuoFoldBar extends View {
    interface Hand {
        /** The finger is at @angle. */
        void follow(float angle);

        /** Go to @angle as a hand would. */
        void sweep(float angle);

        /** The finger is up. */
        void rest();

        /** The finger was held still on the bar. */
        void menu();
    }

    /** What a touch at a place of the bar is (pure; DuoFoldBarTest). */
    static final class Touch {
        private Touch() {}

        /** The track on a bar of @w x @h pixels, @d pixels a dp: {its middle's x, y, its length}. Upright (@w > @h) it runs across. */
        static float[] track(float w, float h, float d) {
            return w >= h ? new float[] {w / 2, Math.min(h / 2, 38 * d), Math.min(w - 130 * d, 250 * d)}
                    : new float[] {w / 2, h / 2 - 12 * d, Math.min(h - 180 * d, 230 * d)};
        }

        /** The angle at (@dx, @dy) from the middle of a track of @length: closed at its left end, or at its lower one (@down: it runs down). */
        static float angle(float dx, float dy, float length, boolean down) {
            return DuoAngle.clamp((0.5f + (down ? -dy : dx) / length) * DuoAngle.OPEN);
        }

        /** What a finger that moved by (@dx, @dy) does: 1 it goes along the track, -1 across it, 0 neither yet (@slop). */
        static int pull(float dx, float dy, boolean down, float slop) {
            return Math.hypot(dx, dy) <= slop ? 0 : Math.abs(down ? dy : dx) >= Math.abs(down ? dx : dy) ? 1 : -1;
        }

        /** The place nearest to (@dx, @dy), as an index into STOPS; -1: more than @near beside the track or past its end. */
        static int stop(float dx, float dy, float length, boolean down, float near) {
            float along = down ? -dy : dx, beside = down ? dx : dy;
            if (Math.abs(beside) > near || Math.abs(along) > length / 2 + near) {
                return -1;
            }
            int best = 0;
            for (int i = 1; i < DuoAngle.STOPS.length; i++) {
                float a = angle(dx, dy, length, down);
                if (Math.abs(a - DuoAngle.STOPS[i]) < Math.abs(a - DuoAngle.STOPS[best])) {
                    best = i;
                }
            }
            return best;
        }

        /** Where a tap on the small Duo itself goes: open if it is nearer closed, else closed. */
        static float other(float at) {
            return at < DuoAngle.OPEN / 2 ? DuoAngle.OPEN : DuoAngle.CLOSED;
        }
    }

    private static final long REST_MS = 2600, FADE_MS = 320;
    /** How much of the bar there is while nobody uses it: always enough to see what it is. */
    private static final float QUIET = 0.7f;
    /** The small Duo, a page of it in dp. */
    private static final float PAGE_W = 22f, PAGE_H = 32f;

    private final Hand hand;
    private final float d;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path leaf = new Path();
    private float length, cx, cy;
    private boolean runsDown;
    private float at;
    private int digitsOf = -1;
    private String digits = "";
    /** Every degree's digits, and cached accessible descriptions, so that a moving frame allocates none. */
    private static final String[] DIGITS = new String[181];
    private final String[] said = new String[181];

    static {
        for (int i = 0; i <= 180; i++) {
            DIGITS[i] = i + "°";
        }
    }

    private boolean inner, down, dragging, held1;
    /** How long the hint is drawn until (uptime ms), 0: no hint. */
    private long hintUntil;
    private final Runnable hold = () -> {
        if (down && !dragging) {
            // the press was for the menu: what follows of it moves nothing
            held1 = true;
            down = false;
            lastUse = SystemClock.uptimeMillis();
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            invalidate();
            menu();
        }
    };
    private float downX, downY;
    /** Where the finger wants the hinge. */
    private float want;
    private int held = DuoAngle.stop(at);
    /** Uptime of the last touch or move, and how awake the bar is (0: at rest). */
    private long lastUse = SystemClock.uptimeMillis();
    private float there = 1f;
    private long lastDraw;
    private boolean forced;

    DuoFoldBar(Context c, Hand hand) {
        super(c);
        this.hand = hand;
        d = c.getResources().getDisplayMetrics().density;
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(13 * c.getResources().getDisplayMetrics().scaledDensity);
        text.setTypeface(Ui.SEMI);
        text.setFontFeatureSettings("tnum");
        setFocusable(false);
        describe();
    }

    private void menu() {
        hintUntil = 0;
        hand.menu();
    }

    /** Tells once, under the bar, that a long press opens something. */
    void hint() {
        hintUntil = SystemClock.uptimeMillis() + 5000;
        lastUse = SystemClock.uptimeMillis();
        postInvalidateDelayed(5000);
        invalidate();
    }

    private float dp(float v) {
        return v * d;
    }

    /** The hinge is at @angle (every step of it), and which screen is lit. */
    void show(float angle, boolean innerLit) {
        if (angle != at || innerLit != inner) {
            if (Math.abs(angle - at) > 0.02f) {
                lastUse = SystemClock.uptimeMillis();
            }
            at = angle;
            inner = innerLit;
            int stop = DuoAngle.stop(at);
            if (stop != held) {
                if (stop >= 0 && isAttachedToWindow()) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                }
                held = stop;
            }
            describe();
            invalidate();
        }
    }

    /** The bar awake or at rest at once (the preview's pictures). */
    void force(boolean awake) {
        there = awake ? 1f : 0f;
        forced = awake;
        lastUse = 0;
        invalidate();
    }

    private void describe() {
        int now = Math.round(at);
        if (now != digitsOf) {
            digitsOf = now;
            digits = DIGITS[now];
            if (said[now] == null) {
                said[now] = getContext().getString(R.string.hosted_screen_duo_hinge_desc, now);
            }
            setContentDescription(said[now]);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float[] a = Touch.track(w, h, d);
        cx = a[0];
        cy = a[1];
        length = a[2];
        runsDown = h > w;
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        float goal = forced || down || now - lastUse < REST_MS ? 1f : 0f;
        if (there != goal) {
            float step = lastDraw == 0 || now - lastDraw > 100 ? 0.05f : (now - lastDraw) / (float) FADE_MS;
            there = goal > there ? Math.min(goal, there + step * 2) : Math.max(goal, there - step);
        }
        lastDraw = now;
        float w = DuoGeometry.smooth(there);
        float seen = QUIET + (1 - QUIET) * w;
        // the track, open where a Duo stands on it
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(dp(2f));
        p.setColor(0xffffffff);
        for (int i = 1; i < DuoAngle.STOPS.length; i++) {
            float from = along(DuoAngle.STOPS[i - 1]) + room(DuoAngle.STOPS[i - 1]), to = along(DuoAngle.STOPS[i]) - room(DuoAngle.STOPS[i]);
            p.setAlpha(Math.round(60 * seen));
            line(c, from, to);
            // the way gone, brighter
            p.setAlpha(Math.round(190 * seen));
            line(c, from, Math.min(to, along(at)));
        }
        // the three places, as outlines
        p.setStrokeWidth(dp(1.5f));
        for (float stop : DuoAngle.STOPS) {
            p.setColor(0xffffffff);
            p.setAlpha(Math.round(120 * seen));
            duo(c, along(stop), stop, 0, false);
        }
        // the small Duo where the hinge is, on a ground of its own so that no line runs through it
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xff000000);
        duo(c, along(at), at, dp(4), true);
        p.setColor(0xffffffff);
        p.setAlpha(Math.round(255 * seen));
        duo(c, along(at), at, 0, true);
        text.setColor(0xffffffff);
        text.setAlpha(Math.round(204 * w));
        if (runsDown) {
            c.drawText(digits, cx + dp(44), cy - along(at) + dp(4.5f), text);
        } else {
            c.drawText(digits, cx + along(at), cy + dp(38), text);
        }
        if (now < hintUntil) {
            float size = text.getTextSize();
            text.setTextSize(size * 0.85f);
            text.setAlpha(150);
            // where the repair chip is not: the lower left upright, above the bottom sideways
            boolean upright = getWidth() > getHeight();
            c.drawText(DuoMenu.HINT, upright ? text.measureText(DuoMenu.HINT) / 2 + dp(8) : cx, getHeight() - dp(upright ? 8 : 46), text);
            text.setTextSize(size);
        }
        if (there != goal) {
            postInvalidateOnAnimation();
        } else if (goal == 1f && !down && !forced) {
            postInvalidateDelayed(Math.max(16, REST_MS - (now - lastUse)));
        }
    }

    /** How far from the track's middle, towards open, @angle's place is. */
    private float along(float angle) {
        return (angle / DuoAngle.OPEN - 0.5f) * length;
    }

    /** How much of the track the Duo at @angle takes to each side. */
    private float room(float angle) {
        return dp(runsDown ? PAGE_H / 2 : angle > 90 ? PAGE_W : PAGE_W / 2) + dp(7);
    }

    private void line(Canvas c, float from, float to) {
        if (to <= from) {
            return;
        }
        if (runsDown) {
            c.drawLine(cx, cy - from, cx, cy - to, p);
        } else {
            c.drawLine(cx + from, cy, cx + to, cy, p);
        }
    }

    /** The Duo from the front, opened to @angle, with its middle @along the track; @more pixels larger all around. @solid: filled, its leaf a shade darker. */
    private void duo(Canvas c, float along, float angle, float more, boolean solid) {
        float pw = dp(PAGE_W), ph = dp(PAGE_H) / 2, round = dp(3.5f);
        double a = Math.toRadians(angle);
        // the leaf turns about the page's left side: over the page while closed, beside it when flat, nearer (taller) in between
        float reach = -(float) Math.cos(a) * pw, taller = (float) Math.sin(a) * dp(3f);
        boolean two = solid && more == 0;
        float middleX = runsDown ? cx : cx + along, middleY = runsDown ? cy - along : cy;
        float hinge = middleX - pw / 2 + Math.max(0, reach) / 2;
        int alpha = p.getAlpha();
        r.set(hinge - more, middleY - ph - more, hinge + pw + more, middleY + ph + more);
        if (two) {
            // the page is in the leaf's shade until that has turned past it
            p.setAlpha(Math.round(alpha * (0.45f + 0.55f * DuoGeometry.smooth(Math.max(0, Math.min(1, (angle - 70) / 40))))));
        }
        c.drawRoundRect(r, round + more, round + more, p);
        p.setAlpha(alpha);
        if (two && reach < 0) {
            r.set(hinge, middleY - ph - taller, hinge - reach, middleY + ph + taller);
            float k = Math.min(round, -reach / 2);
            c.drawRoundRect(r, k, k, p);
        }
        if (reach > 0) {
            float out = hinge - reach - more, in = hinge + (more > 0 ? more : 0), hi = ph + more, ho = ph + taller + more, k = Math.min(round + more, reach / 2);
            leaf.rewind();
            leaf.moveTo(in, middleY - hi);
            leaf.lineTo(out + k, middleY - ho);
            leaf.quadTo(out, middleY - ho, out, middleY - ho + k);
            leaf.lineTo(out, middleY + ho - k);
            leaf.quadTo(out, middleY + ho, out + k, middleY + ho);
            leaf.lineTo(in, middleY + hi);
            leaf.close();
            if (two) {
                p.setAlpha(alpha * 7 / 10);
            }
            c.drawPath(leaf, p);
            p.setAlpha(alpha);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float dx = e.getX() - cx, dy = e.getY() - cy;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                down = true;
                dragging = held1 = false;
                removeCallbacks(hold);
                postDelayed(hold, ViewConfiguration.getLongPressTimeout());
                downX = e.getX();
                downY = e.getY();
                lastUse = SystemClock.uptimeMillis();
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (held1) {
                    return true;
                }
                if (!dragging) {
                    int pull = Touch.pull(e.getX() - downX, e.getY() - downY, runsDown, ViewConfiguration.get(getContext()).getScaledTouchSlop());
                    if (pull != 0) {
                        removeCallbacks(hold);
                    }
                    dragging = pull > 0;
                    // a pull across the track is not for the bar, and no tap either
                    held1 = pull < 0;
                }
                if (dragging) {
                    // the small Duo is under the finger: at the track's end the hinge is at its own (DuoAngle makes the way there a hand's)
                    want = DuoAngle.held(Touch.angle(dx, dy, length, runsDown));
                    hand.follow(want);
                }
                lastUse = SystemClock.uptimeMillis();
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(hold);
                if (held1) {
                    down = false;
                    lastUse = SystemClock.uptimeMillis();
                    invalidate();
                    return true;
                }
                if (!dragging) {
                    int stop = Touch.stop(dx, dy, length, runsDown, dp(30));
                    performClick();
                    if (stop >= 0) {
                        // a tap on the small Duo where it stands turns it over
                        hand.sweep(stop == DuoAngle.stop(at) ? Touch.other(at) : DuoAngle.STOPS[stop]);
                    }
                }
                // (falls through)
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(hold);
                boolean dragged = dragging;
                down = dragging = false;
                lastUse = SystemClock.uptimeMillis();
                hand.rest();
                if (dragged && nearly(want) >= 0) {
                    hand.follow(nearly(want));
                }
                invalidate();
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.SeekBar");
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle args) {
        if (action == AccessibilityNodeInfo.ACTION_LONG_CLICK) {
            menu();
            return true;
        }
        boolean on = action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, off = action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
        if (on || off) {
            hand.sweep(next(at, on));
            return true;
        }
        return super.performAccessibilityAction(action, args);
    }

    /** Let go this near closed or flat (degrees) the hinge goes all the way, as a real one does. */
    static final float NEAR_END = 15f;

    /** The end the hinge goes to by itself from @at, -1: it stays. */
    static float nearly(float at) {
        return at > 0 && at <= NEAR_END ? DuoAngle.CLOSED : at < DuoAngle.OPEN && at >= DuoAngle.OPEN - NEAR_END ? DuoAngle.OPEN : -1;
    }

    /** The stop after (or before) @at. */
    static float next(float at, boolean forward) {
        if (forward) {
            for (float s : DuoAngle.STOPS) {
                if (s > at + 0.5f) {
                    return s;
                }
            }
            return DuoAngle.OPEN;
        }
        for (int i = DuoAngle.STOPS.length - 1; i >= 0; i--) {
            if (DuoAngle.STOPS[i] < at - 0.5f) {
                return DuoAngle.STOPS[i];
            }
        }
        return DuoAngle.CLOSED;
    }
}
