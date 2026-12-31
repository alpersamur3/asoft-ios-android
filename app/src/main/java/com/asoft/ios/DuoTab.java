package com.asoft.ios;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * The Duo is folded by its own leaf: a tab hangs from the leaf's lower edge, in the leaf's plane, and turns with it. A finger takes
 * the tab and pulls the leaf over like a page: the leaf lifts at the touch, stays under the finger, ticks at closed, half open and flat,
 * and a flick sends it all the way. A tap turns it over. The view lies over the whole Duo and takes only the touches on the tab
 * and on the three marks beside it. Upright only: sideways the Duo reaches the lower edge and the fold bar stands beside it (DuoFoldBar).
 */
final class DuoTab extends View {
    /** The tab's place for each angle and what a touch on it is. Pure (DuoTabTest). */
    static final class Way {
        /** Where on the leaf the tab's middle hangs, from the hinge, as a part of the page. */
        static final float AT = 0.7f;
        /** The tab's size on the open or closed Duo, in dp. */
        static final float WIDE = 64f, HIGH = 26f;
        /** How far a leaf lifts when the tab is touched (degrees). */
        static final float LIFT = 9f;
        private final float[] x = new float[181], state = new float[DuoGeometry.SIZE], point = new float[2];
        private final float[] body = new float[4];
        private float dp = 1;

        void set(float[] area, float dp) {
            System.arraycopy(area, 0, body, 0, 4);
            this.dp = dp;
            float before = Float.MAX_VALUE;
            for (int a = 0; a <= 180; a++) {
                DuoGeometry.at(a, body[0], body[1], body[2], body[3], state);
                DuoGeometry.leaf(state, AT * DuoGeometry.PAGE_W, DuoGeometry.PAGE_H, point);
                // (it only ever goes left on the way open, so that each place is one angle)
                before = x[a] = Math.min(before - 0.001f, point[0]);
            }
        }

        /** The tab's middle across at @angle. */
        float x(float angle) {
            float a = DuoAngle.clamp(angle);
            int i = Math.min(179, (int) a);
            return x[i] + (x[i + 1] - x[i]) * (a - i);
        }

        /** The angle whose tab is at @px; past the ends the end. */
        float angle(float px) {
            if (px >= x[0]) {
                return DuoAngle.CLOSED;
            }
            if (px <= x[180]) {
                return DuoAngle.OPEN;
            }
            int lo = 0, hi = 180;
            while (hi - lo > 1) {
                int mid = (lo + hi) / 2;
                if (x[mid] >= px) {
                    lo = mid;
                } else {
                    hi = mid;
                }
            }
            return lo + (x[lo] - px) / (x[lo] - x[hi]);
        }

        /** A point of the tab at @angle on the screen: @across -1 to 1 (1: towards the leaf's far edge), @down 0 (the leaf's edge) to 1. */
        void point(float angle, float across, float down, float[] to) {
            DuoGeometry.at(angle, body[0], body[1], body[2], body[3], state);
            float s = state[DuoGeometry.S] / dp;
            DuoGeometry.leaf(state, AT * DuoGeometry.PAGE_W + across * WIDE / 2 / s, DuoGeometry.PAGE_H + down * HIGH / s, to);
        }

        /** The marks' height: under the flat page, where the tab's middle is at both ends. */
        float marks(float angle) {
            DuoGeometry.at(angle, body[0], body[1], body[2], body[3], state);
            return state[DuoGeometry.TOP] + DuoGeometry.PAGE_H * state[DuoGeometry.S] + HIGH / 2 * dp;
        }

        /** What (@px, @py) is while the hinge is at @angle: -2 the tab, 0 to 2 that stop's mark, -1 nothing of this view. */
        int touch(float px, float py, float angle) {
            point(angle, 0, 0, point);
            // not above the leaf's edge: there is iOS's own lower edge
            if (Math.abs(px - point[0]) <= 44 * dp && py >= point[1] - 2 * dp && py <= point[1] + (HIGH + 24) * dp) {
                return -2;
            }
            float y = marks(angle);
            if (nearEnd(angle) && py >= y - HIGH / 2 * dp - 2 * dp && py <= y + 30 * dp) {
                for (int i = 0; i < DuoAngle.STOPS.length; i++) {
                    if (i != DuoAngle.stop(angle) && Math.abs(px - x(DuoAngle.STOPS[i])) <= 24 * dp) {
                        return i;
                    }
                }
            }
            return -1;
        }

        /** The marks are there: closed or flat, or nearly. */
        static boolean nearEnd(float angle) {
            return angle <= 10 || angle >= 160;
        }

        /** Where the leaf goes when it is let go with the finger's @speed (dp a second, left negative) while it was wanted at @want; -1: it stays. */
        static float letGo(float want, float speed) {
            if (Math.abs(speed) > 450) {
                return speed < 0 ? DuoAngle.OPEN : DuoAngle.CLOSED;
            }
            return DuoFoldBar.nearly(want);
        }

        /** The leaf a little up from the end it lies at; @angle itself in between. */
        static float lifted(float angle) {
            return angle < LIFT ? LIFT : angle > DuoAngle.OPEN - LIFT ? DuoAngle.OPEN - LIFT : angle;
        }
    }

    private static final long AWAKE_MS = 1600, FADE_MS = 260, WAVE_MS = 900, WAVE_EVERY_MS = 3200;
    private static final int WAVES = 3;

    private final DuoFoldBar.Hand hand;
    private final float d;
    private final Way way = new Way();
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path();
    private final float[] a = new float[2], b = new float[2], q = new float[2];
    private float at;
    private int held = DuoAngle.stop(0), said = -1;
    private String digits = "";
    private boolean down, dragging, dead;
    private int pressed = -1;
    private float downX, downY, grab, want;
    private VelocityTracker speed;
    /** Uptime of the last touch or move; how awake it is (0: at rest); from when on the arrows wave until the tab was used once. */
    private long lastUse = -AWAKE_MS, lastDraw, waveFrom = SystemClock.uptimeMillis() + 900, hintUntil;
    private float there;
    private boolean forced;
    private final Runnable hold = () -> {
        if (down && !dragging && !dead) {
            dead = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            back();
            hintUntil = 0;
            hand().menu();
        }
    };

    DuoTab(Context c, DuoFoldBar.Hand hand) {
        super(c);
        this.hand = hand;
        d = c.getResources().getDisplayMetrics().density;
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(13 * c.getResources().getDisplayMetrics().scaledDensity);
        text.setTypeface(Ui.SEMI);
        text.setFontFeatureSettings("tnum");
        describe();
    }

    private DuoFoldBar.Hand hand() {
        return hand;
    }

    private float dp(float v) {
        return v * d;
    }

    /** The Duo's area (DuoGeometry.Room.body). */
    void area(float[] body) {
        way.set(body, d);
        invalidate();
    }

    /** True where a finger at (@x, @y) is for the tab. */
    boolean takes(float x, float y) {
        return getVisibility() == VISIBLE && way.touch(x, y, at) != -1;
    }

    void show(float angle) {
        if (angle == at) {
            return;
        }
        if (Math.abs(angle - at) > 0.02f) {
            lastUse = SystemClock.uptimeMillis();
        }
        at = angle;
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

    /** Tells once that a long press opens something. */
    void hint() {
        hintUntil = SystemClock.uptimeMillis() + 5000;
        postInvalidateDelayed(5000);
        invalidate();
    }

    /** Awake or at rest at once (the preview's pictures). */
    void force(boolean awake) {
        forced = awake;
        there = awake ? 1f : 0f;
        lastUse = -AWAKE_MS;
        invalidate();
    }

    private void describe() {
        int now = Math.round(at);
        if (now != said) {
            said = now;
            digits = now + "°";
            setContentDescription(getContext().getString(R.string.hosted_screen_duo_hinge_desc, now));
        }
    }

    // ---- drawing -----------------------------------------------------------------------------------------------------

    private void to(float across, float under, float[] point) {
        way.point(at, across, under, point);
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        float goal = forced || down || now - lastUse < AWAKE_MS ? 1f : 0f;
        if (there != goal) {
            float step = lastDraw == 0 || now - lastDraw > 100 ? 0.06f : (now - lastDraw) / (float) FADE_MS;
            there = goal > there ? Math.min(goal, there + step * 2) : Math.max(goal, there - step);
        }
        lastDraw = now;
        float w = DuoGeometry.smooth(there), y = way.marks(at);
        // where the leaf can go: a mark for each stop it is not at; not on the way, where the leaf itself is in front of them
        float clear = Math.max(1 - at / 15, Math.max(0, Math.min(1, (at - 150) / 15)));
        to(0, 0.5f, q);
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < DuoAngle.STOPS.length; i++) {
            float x = way.x(DuoAngle.STOPS[i]);
            float near = Math.max(0, Math.min(1, (Math.abs(x - q[0]) - dp(Way.WIDE / 2)) / dp(20)));
            p.setColor(0xffffffff);
            p.setAlpha(Math.round((70 + 90 * w) * near * Math.max(0, clear)));
            c.drawCircle(x, y, dp(2.6f), p);
        }
        tab(c, w, now);
        text.setColor(0xffffffff);
        text.setAlpha(Math.round(204 * w));
        to(0, 1, q);
        c.drawText(digits, q[0], q[1] + dp(20), text);
        if (now < hintUntil) {
            float size = text.getTextSize();
            text.setTextSize(size * 0.85f);
            text.setAlpha(Math.round(150 * (1 - w)));
            c.drawText(DuoMenu.HINT, q[0], q[1] + dp(18), text);
            text.setTextSize(size);
        }
        boolean waving = waveFrom != 0 && now < waveFrom + WAVES * WAVE_EVERY_MS;
        if (there != goal || waving && now >= waveFrom && (now - waveFrom) % WAVE_EVERY_MS < WAVE_MS) {
            postInvalidateOnAnimation();
        } else {
            if (goal == 1f && !down && !forced) {
                postInvalidateDelayed(Math.max(16, AWAKE_MS - (now - lastUse)));
            }
            if (waving) {
                postInvalidateDelayed(now < waveFrom ? waveFrom - now : WAVE_EVERY_MS - (now - waveFrom) % WAVE_EVERY_MS);
            }
        }
    }

    private void tab(Canvas c, float w, long now) {
        // the tab in the leaf's plane: straight at the leaf's edge, round below
        float r = 0.34f, rx = r * Way.HIGH / (Way.WIDE / 2);
        shape.rewind();
        corner(-1, 0, false);
        corner(-1, 1 - r, true);
        round(-1, 1, -1 + rx, 1);
        corner(1 - rx, 1, true);
        round(1, 1, 1, 1 - r);
        corner(1, 0, true);
        shape.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(BootPainter.mix(0xff5a606d, 0xffe6e9ef, w));
        c.drawPath(shape, p);
        // edge-on it is still a tab's thickness
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(1.6f));
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(BootPainter.mix(0xff8f96a5, 0xffffffff, w));
        c.drawPath(shape, p);
        // which way it goes: arrows in the same plane
        float wave = 0;
        if (waveFrom != 0 && now >= waveFrom && now < waveFrom + WAVES * WAVE_EVERY_MS) {
            float t = ((now - waveFrom) % WAVE_EVERY_MS) / (float) WAVE_MS;
            wave = t < 1 ? (float) Math.sin(Math.PI * 2 * t) * (1 - t) * 0.22f : 0;
        }
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(dp(2.2f));
        p.setColor(BootPainter.mix(0xffffffff, 0xff22252c, w));
        // the leaf's far edge is at the right while it is closed: "across" runs to it, so the way open is towards the hinge
        if (at < DuoAngle.OPEN - Way.LIFT - 1) {
            arrow(c, at < 90 ? -0.34f - wave : 0.34f + wave, at < 90 ? -1 : 1);
        }
        if (at > Way.LIFT + 1) {
            arrow(c, at < 90 ? 0.34f + wave : -0.34f - wave, at < 90 ? 1 : -1);
        }
    }

    private void arrow(Canvas c, float x, int side) {
        float half = 0.09f, high = 0.17f;
        to(x + side * half, 0.5f, q);
        to(x - side * half, 0.5f - high, a);
        to(x - side * half, 0.5f + high, b);
        shape.rewind();
        shape.moveTo(a[0], a[1]);
        shape.lineTo(q[0], q[1]);
        shape.lineTo(b[0], b[1]);
        c.drawPath(shape, p);
    }

    private void corner(float across, float under, boolean line) {
        to(across, under, a);
        if (line) {
            shape.lineTo(a[0], a[1]);
        } else {
            shape.moveTo(a[0], a[1]);
        }
    }

    private void round(float cx, float cy, float x, float y) {
        to(cx, cy, a);
        to(x, y, b);
        shape.quadTo(a[0], a[1], b[0], b[1]);
    }

    // ---- touch -------------------------------------------------------------------------------------------------------

    /** The leaf lies down again where it was lifted. */
    private void back() {
        float end = DuoFoldBar.nearly(at);
        if (end >= 0) {
            hand.follow(end);
        }
    }

    private void done() {
        removeCallbacks(hold);
        down = dragging = false;
        lastUse = SystemClock.uptimeMillis();
        if (speed != null) {
            speed.recycle();
            speed = null;
        }
        hand.rest();
        invalidate();
    }

    // (the view moves with nothing, so the event's own numbers are the screen's)
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        if (speed != null) {
            speed.addMovement(e);
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = way.touch(x, y, at);
                if (pressed == -1) {
                    return false;
                }
                // the finger is the tab's until it is up, wherever the leaf has gone (DuoCase takes touches on the leaf in between)
                getParent().requestDisallowInterceptTouchEvent(true);
                down = true;
                dragging = dead = false;
                downX = x;
                downY = y;
                waveFrom = 0;
                speed = VelocityTracker.obtain();
                speed.addMovement(e);
                if (pressed == -2) {
                    grab = way.x(at) - x;
                    postDelayed(hold, ViewConfiguration.getLongPressTimeout());
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    hand.follow(Way.lifted(at));
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dead || pressed != -2) {
                    return true;
                }
                if (!dragging) {
                    int pull = DuoFoldBar.Touch.pull(x - downX, y - downY, false, ViewConfiguration.get(getContext()).getScaledTouchSlop());
                    if (pull != 0) {
                        removeCallbacks(hold);
                    }
                    if (pull < 0) {
                        dead = true;      // a pull down or up is not for the leaf
                        back();
                    }
                    dragging = pull > 0;
                }
                if (dragging) {
                    want = DuoAngle.held(way.angle(x + grab));
                    hand.follow(want);
                }
                return true;
            case MotionEvent.ACTION_UP: {
                boolean dragged = dragging, over = dead;
                speed.computeCurrentVelocity(1000);
                float v = speed.getXVelocity() / d;
                done();
                if (over) {
                    return true;
                }
                if (dragged) {
                    float end = Way.letGo(want, v);
                    if (end >= 0) {
                        hand.sweep(end);
                    }
                } else {
                    performClick();
                    hand.sweep(pressed >= 0 ? DuoAngle.STOPS[pressed] : DuoFoldBar.Touch.other(at));
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                done();
                back();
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
        // the tab's place, not the whole view's
        int[] on = new int[2];
        getLocationOnScreen(on);
        to(0, 0.5f, q);
        int hw = Math.round(dp(40)), hh = Math.round(dp(24)), mx = on[0] + Math.round(q[0]), my = on[1] + Math.round(q[1]);
        info.setBoundsInScreen(new Rect(mx - hw, my - hh, mx + hw, my + hh));
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle args) {
        if (action == AccessibilityNodeInfo.ACTION_LONG_CLICK) {
            hand.menu();
            return true;
        }
        boolean on = action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, off = action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
        if (on || off) {
            hand.sweep(DuoFoldBar.next(at, on));
            return true;
        }
        return super.performAccessibilityAction(action, args);
    }
}
