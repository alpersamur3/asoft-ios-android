package com.asoft.ios;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.TextView;

import java.io.File;

import java.util.HashSet;
import java.util.Set;

/**
 * The iPhone Duo around its picture: the book that opens with the angle (DuoGeometry, DuoPainter) and the fold bar. At rest,
 * closed or flat, the screen's own view is the picture, laid out once a panel, under the drawn corners and rim. In every other
 * moment this view draws the whole Duo over it, both panels live from the fold view's buffers (HostedFoldView), and hands back once
 * the screen's view shows a frame of the lit panel again. The panel and its size are what the engine says (XHD1); until it says
 * so there is the cover and no fold bar. Without the drawn body (the phone's own hinge, the small window) there is the screen's
 * view alone.
 */
final class DuoCase extends ViewGroup implements Choreographer.FrameCallback, SharedPreferences.OnSharedPreferenceChangeListener {
    interface Guest {
        /** The angle's next step, for the engine. */
        void fold(int centidegrees);

        /** Where the side bar may stand now (DuoGeometry.Room.bar), and whether it is a row (upright). */
        void bar(boolean upright, float at);

        /** The hinge came to rest at @angle. */
        void rests(float angle);

        /** The screen's view shows a frame of this panel: its connection is open, a frame has come, and it has the panel's shape. */
        boolean showing(boolean inner);

        /** Where the frame stands in the screen's view: {x, y, width, height}. */
        int[] pictureAt();

        /** A finger on the lit panel in the frame's pixels: MotionEvent.ACTION_DOWN, _MOVE or _UP. */
        void touch(int action, int id, int x, int y);

        /** The moves given since the last one are one frame. */
        void touchFrame();

        /** Every finger is lifted. */
        void touchCancel();
    }

    /** Display frames the screen's view must have shown the lit panel for before this view stops drawing over it. */
    private static final int HANDOVER = 4;
    /** Frames are not wanted this long after the hinge came to rest closed or flat (ms). */
    private static final long REST_MS = 1600;
    /** The live book stays this long after the hinge came to rest: iOS may still draw the lit panel black in between (ms). */
    private static final long SETTLE_MS = 1000;
    /** A hinge that starts to move waits this long at most for the panels' newest pictures (ms). */
    private static final long HOLD_MS = 120;

    private final Guest guest;
    private final View screen, cover;
    /** What folds it: upright the tab on the Duo's own leaf, sideways the bar beside it. */
    private final DuoFoldBar bar;
    private final DuoTab tab;
    /** "Repair screen", in the fold control's room while the screen is broken. */
    private final TextView chip;
    private final DuoBreak breaking = DuoBreak.GUEST;
    private final File ready;
    private boolean cracks = true;
    private final DuoPainter painter = new DuoPainter();
    private final DuoPainter.Picture[] pictures = {new DuoPainter.Picture(), new DuoPainter.Picture()};
    private final DuoGeometry.Room room = new DuoGeometry.Room();
    private final HostedFoldView fold;
    private final int innerTurn;
    private final float density, rim;
    private final float[] cut = new float[4], state = new float[DuoGeometry.SIZE], base = new float[4], at = new float[4], seen = new float[2];
    private final float[] rest = new float[DuoGeometry.SIZE];
    private final Paint black = new Paint();
    private final Set<Integer> fingers = new HashSet<>();
    private DuoAngle angle = new DuoAngle(0);
    private float first = -1;
    private boolean drawn = true, plain, told, ticking, moved, seenNow = true;
    private int panel = DuoGeometry.COVER, frameW = DuoGeometry.COVER_W, frameH = DuoGeometry.COVER_H;
    private int shown;
    private long movedAt = -REST_MS, askedAt;
    private boolean wanting, asleep;
    private float veilTo;
    private android.animation.ValueAnimator veiling;
    private final int[][] size = {{DuoGeometry.COVER_W, DuoGeometry.COVER_H}, {DuoGeometry.INNER_H, DuoGeometry.INNER_W}};

    /** @foldSock: session/fold.sock. @innerTurn: the inner panel's quarter turns (DuoMode.innerTurn). */
    DuoCase(Context c, View screen, View cover, String foldSock, int innerTurn, Guest guest) {
        super(c);
        this.guest = guest;
        this.screen = screen;
        this.cover = cover;
        this.innerTurn = innerTurn;
        density = c.getResources().getDisplayMetrics().density;
        rim = HostedTouch.RIM_MM * c.getResources().getDisplayMetrics().ydpi / 25.4f;
        fold = new HostedFoldView(foldSock, this::came);
        ready = new File(new File(foldSock).getParentFile(), "ready");
        setWillNotDraw(false);
        setBackgroundColor(0xff000000);
        setClipChildren(false);
        addView(screen);
        addView(cover);
        DuoFoldBar.Hand hand = new DuoFoldBar.Hand() {
            @Override
            public void follow(float to) {
                angle.follow(to);
                run();
            }

            @Override
            public void sweep(float to) {
                DuoCase.this.sweep(to);
            }

            @Override
            public void rest() {
                run();
            }

            @Override
            public void menu() {
                DuoRows.menu((Activity) getContext(), breaking.crack() != null, DuoCase.this::repair);
            }
        };
        bar = new DuoFoldBar(c, hand);
        bar.setVisibility(GONE);
        addView(bar);
        tab = new DuoTab(c, hand);
        tab.setVisibility(GONE);
        addView(tab);
        chip = chip(c);
        addView(chip);
        settings();
    }

    private TextView chip(Context c) {
        TextView v = new TextView(c);
        v.setText(DuoMenu.REPAIR);
        v.setTextColor(0xccffffff);
        v.setTextSize(13);
        v.setTypeface(Ui.SEMI);
        int x = Math.round(12 * density), y = Math.round(7 * density);
        v.setPadding(x, y, x, y);
        GradientDrawable back = new GradientDrawable();
        back.setCornerRadius(16 * density);
        back.setColor(0x14ffffff);
        back.setStroke(Math.max(1, Math.round(density)), 0x38ffffff);
        v.setBackground(back);
        v.setVisibility(GONE);
        v.setOnClickListener(w -> repair());
        v.setOnLongClickListener(w -> {
            DuoRows.never((Activity) getContext());
            return true;
        });
        return v;
    }

    /** Whole again at once; the count starts again. */
    private void repair() {
        breaking.repair();
        chipLook();
        invalidate();
        run();
    }

    // The two screen settings as they are kept (DuoMode), at once.
    private void settings() {
        painter.crease = DuoMode.crease(getContext());
        cracks = DuoMode.cracks(getContext());
        if (!cracks) {
            breaking.repair();
        }
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        settings();
        chipLook();
        invalidate();
    }

    private void chipLook() {
        int want = body() && told && breaking.crack() != null ? VISIBLE : GONE;
        if (chip.getVisibility() != want) {
            chip.setVisibility(want);
            requestLayout();
        }
    }

    /** What folds it awake or at rest at once (the preview's pictures). */
    void force(boolean awake) {
        bar.force(awake);
        tab.force(awake);
    }

    float angle() {
        return angle.at();
    }

    /**
     * @drawn: the body and the fold bar are there (the fold bar's way); else the picture alone. @from the angle the guest has, @to where
     * it goes, as a sweep, once the engine has named its panel (before that nobody would see the steps, only the last one).
     */
    void begin(boolean drawn, float from, float to) {
        this.drawn = drawn;
        angle = new DuoAngle(from);
        first = to;
        panel = DuoGeometry.COVER;
        guest.fold(angle.centi());
        if (drawn) {
            fold.start();
        }
        layoutAgain();
    }

    /** The screen is on show (the activity started) or not. */
    void shown(boolean on) {
        seenNow = on;
        if (!on) {
            wanting = false;
            fold.want(false);
        }
        run();
    }

    /** The screen is done with: the fold view's buffers are freed. */
    void release() {
        fold.release();
    }

    /** The Duo goes to @degrees by itself. */
    void sweep(float degrees) {
        angle.sweep(degrees);
        run();
    }

    /** The phone's own hinge. */
    void hinge(float degrees) {
        if (told) {
            angle.follow(degrees);
            run();
        } else {
            first = DuoAngle.clamp(degrees);
        }
    }

    /** iOS's display went off: no picture of before comes back with it. */
    void asleep(boolean off) {
        if (off == asleep) {
            return;
        }
        asleep = off;
        if (off) {
            fold.forget();
            guest.touchCancel();
            fingers.clear();
        }
        invalidate();
        run();
    }

    /** This view shows iOS's brightness on the Duo's own screens (dim); else the whole window has it. */
    boolean dims() {
        return body();
    }

    /** iOS's brightness, 0 to 1 (below 0: the phone's own): its screens get darker, the Duo's body and the bars do not. */
    void dim(float level) {
        float want = veil(level);
        if (want == veilTo) {
            return;
        }
        veilTo = want;
        if (veiling != null) {
            veiling.cancel();
        }
        veiling = android.animation.ValueAnimator.ofFloat(painter.veil, want);
        veiling.setDuration(250);
        veiling.addUpdateListener(a -> {
            painter.veil = (float) a.getAnimatedValue();
            invalidate();
        });
        veiling.start();
    }

    /** How dark for iOS's @level: from the middle of its slider up the phone's own brightness is all there is, and it stays readable. */
    static float veil(float level) {
        return level < 0f || level >= 0.5f ? 0f : 1f - Math.max(0.3f, level / 0.5f);
    }

    /** The small window: the picture alone. */
    void setPlain(boolean plain) {
        if (this.plain != plain) {
            this.plain = plain;
            shown = 0;
            layoutAgain();
            run();
        }
    }

    private boolean body() {
        return drawn && !plain;
    }

    /** This view draws the Duo itself, over the screen's view. */
    private boolean book() {
        return body() && shown < HANDOVER;
    }

    private boolean endAngle() {
        return angle.at() <= 1f || angle.at() >= 179f;
    }

    /** Closed with the cover lit, or flat with the inner screen lit, and still. */
    private boolean atRest() {
        return !moved && (panel == DuoGeometry.COVER ? angle.at() <= 1f : angle.at() >= 179f);
    }

    /** The engine's word on the lit panel (on the UI thread). */
    void lit(DuoLink.Panel p) {
        boolean start = !told;
        told = true;
        frameW = p.width;
        frameH = p.height;
        size[p.panel][0] = p.width;
        size[p.panel][1] = p.height;
        if (p.panel != panel) {
            panel = p.panel;
            shown = 0;
            guest.touchCancel();
            fingers.clear();
        }
        if (start && first >= 0 && first != angle.at()) {
            angle.sweep(first);
        }
        layoutAgain();
        run();
    }

    /** The screen's connection may have changed (the activity's poll). */
    void look() {
        // (a new start of the guest writes "ready" anew: its screen is whole)
        breaking.run(ready.lastModified());
        chipLook();
        run();
    }

    // The fold view has something new to draw.
    private void came() {
        if (book()) {
            invalidate();
        }
        run();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        DuoMode.listen(getContext(), this, true);
        settings();
        breaking.run(ready.lastModified());
        chipLook();
        run();
    }

    @Override
    protected void onDetachedFromWindow() {
        DuoMode.listen(getContext(), this, false);
        super.onDetachedFromWindow();
    }

    private void layoutAgain() {
        controls();
        if (body() && told && DuoMode.hint(getContext())) {
            bar.hint();
            tab.hint();
        }
        chipLook();
        requestLayout();
        invalidate();
    }

    private void controls() {
        boolean there = body() && told, upright = getHeight() >= getWidth();
        bar.setVisibility(there && !upright ? VISIBLE : GONE);
        tab.setVisibility(there && upright ? VISIBLE : GONE);
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets in) {
        android.view.DisplayCutout k = in.getDisplayCutout();
        float l = k == null ? 0 : k.getSafeInsetLeft(), t = k == null ? 0 : k.getSafeInsetTop(), rr = k == null ? 0 : k.getSafeInsetRight(),
                bb = k == null ? 0 : k.getSafeInsetBottom();
        if (l != cut[0] || t != cut[1] || rr != cut[2] || bb != cut[3]) {
            cut[0] = l;
            cut[1] = t;
            cut[2] = rr;
            cut[3] = bb;
            layoutAgain();
        }
        return in;
    }

    @Override
    protected void onMeasure(int ws, int hs) {
        setMeasuredDimension(MeasureSpec.getSize(ws), MeasureSpec.getSize(hs));
    }

    private static void sized(View v, float w, float h) {
        int iw = Math.max(1, Math.round(w)), ih = Math.max(1, Math.round(h));
        v.measure(MeasureSpec.makeMeasureSpec(iw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ih, MeasureSpec.EXACTLY));
        v.layout(0, 0, iw, ih);
    }

    /** What the lit panel shows across and down. */
    private int seenW() {
        return panel == DuoGeometry.INNER ? Math.max(frameW, frameH) : Math.min(frameW, frameH);
    }

    private int seenH() {
        return panel == DuoGeometry.INNER ? Math.min(frameW, frameH) : Math.max(frameW, frameH);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int rr, int bb) {
        float w = rr - l, h = bb - t;
        if (w <= 0 || h <= 0) {
            return;
        }
        if (body()) {
            DuoGeometry.room(w, h, cut, density, room);
        } else {
            // the picture alone has the whole screen, as iOS 27's does (issue 1513: a strip was kept free for the side bar)
            room.whole(w, h);
        }
        if (body()) {
            DuoGeometry.at(panel == DuoGeometry.COVER ? 0 : 180, room.body[0], room.body[1], room.body[2], room.body[3], rest);
            DuoGeometry.picture(panel, rest, base);
        } else {
            DuoGeometry.alone(seenW(), seenH(), room.body[0], room.body[1], room.body[2], room.body[3], base);
        }
        sized(screen, base[2] - base[0], base[3] - base[1]);
        sized(cover, base[2] - base[0], base[3] - base[1]);
        controls();
        if (tab.getVisibility() == VISIBLE) {
            sized(tab, w, h);
            tab.area(room.body);
        }
        if (bar.getVisibility() == VISIBLE) {
            int fl = Math.round(room.fold[0]), ft = Math.round(room.fold[1]), fr = Math.round(room.fold[2]), fb = Math.round(room.fold[3]);
            bar.measure(MeasureSpec.makeMeasureSpec(fr - fl, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(fb - ft, MeasureSpec.EXACTLY));
            bar.layout(fl, ft, fr, fb);
        }
        if (chip.getVisibility() == VISIBLE) {
            chip.measure(MeasureSpec.makeMeasureSpec(Math.round(w), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(Math.round(h), MeasureSpec.AT_MOST));
            int cw = chip.getMeasuredWidth(), ch = chip.getMeasuredHeight();
            DuoGeometry.chip(room.fold, h >= w, cw, ch, density, seen);
            chip.layout(Math.round(seen[0]), Math.round(seen[1]), Math.round(seen[0]) + cw, Math.round(seen[1]) + ch);
        }
        // (whole pixels: the view's frame and the drawn one are the same rectangle)
        float x = Math.round(base[0]), y = Math.round(base[1]);
        screen.setTranslationX(x);
        screen.setTranslationY(y);
        cover.setTranslationX(x);
        cover.setTranslationY(y);
        place();
        if (!plain) {
            // (beside a drawn body the bar has a strip of its own; over the picture alone it is the column at the edge)
            guest.bar(body() && h >= w, body() ? room.bar : 0);
        }
    }

    /** The state for this moment. */
    private void place() {
        if (body()) {
            DuoGeometry.at(angle.at(), room.body[0], room.body[1], room.body[2], room.body[3], state);
        }
        bar.show(angle.at(), panel == DuoGeometry.INNER);
        tab.show(angle.at());
    }

    private void run() {
        if (!ticking && isAttachedToWindow()) {      // (not attached yet: onAttachedToWindow)
            ticking = true;
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    @Override
    public void doFrame(long ns) {
        ticking = false;
        long now = SystemClock.uptimeMillis();
        boolean was = book(), stepped = false;
        boolean want = seenNow && body() && (angle.moving() || moved || !endAngle() || book() || now - movedAt < REST_MS);
        if (want != wanting) {
            wanting = want;
            askedAt = now;
            fold.want(want);
        }
        if (angle.moving()) {
            boolean held = !book() && fold.connected() && !fold.fresh() && now - askedAt < HOLD_MS;
            if (!held && angle.tick(ns / 1_000_000)) {
                if (!moved) {
                    guest.touchCancel();
                    fingers.clear();
                }
                moved = stepped = true;
                movedAt = now;
                shown = 0;
                guest.fold(angle.centi());
                // (only in the drawn way: on a real screen a drawn crack would look like damage)
                if (body() && cracks && breaking.angle(angle.at(), now, System.nanoTime())) {
                    performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    chipLook();
                }
            }
        } else if (moved) {
            moved = false;
            movedAt = now;
            guest.rests(angle.at());
        }
        boolean ready = body() && atRest() && guest.showing(panel == DuoGeometry.INNER)
                && !(fold.connected() && (fold.holding(panel) || movedAt != 0 && now - movedAt < SETTLE_MS));
        shown = ready ? Math.min(HANDOVER, shown + 1) : 0;
        if (fold.pending()) {
            fold.tick();
        }
        place();
        boolean fading = fold.fading();
        // the crack is coming: drawn anew each frame until it stands, then never again by itself
        boolean cracking = body() && breaking.crack() != null && now - breaking.brokeAt() <= DuoCrack.DONE_MS + 100;
        if (stepped || was != book() || book() && fading || cracking) {
            invalidate();
        }
        // (at rest closed or flat it goes on until the screen's view has taken over and no more frames are asked for)
        if (fold.pending() || seenNow && (angle.moving() || moved || fading || cracking || body() && atRest() && book() || wanting && endAngle())) {
            run();
        }
    }

    /** The screen view's frame on this view: where it shows the picture now, or the whole view until it shows the lit panel's. */
    private float[] litAt() {
        float x = screen.getTranslationX(), y = screen.getTranslationY();
        if (guest.showing(panel == DuoGeometry.INNER)) {
            int[] p = guest.pictureAt();
            at[0] = x + p[0];
            at[1] = y + p[1];
            at[2] = at[0] + p[2];
            at[3] = at[1] + p[3];
        } else {
            at[0] = x;
            at[1] = y;
            at[2] = x + screen.getWidth();
            at[3] = y + screen.getHeight();
        }
        return at;
    }

    private void drawBook(Canvas c) {
        damaged();
        black.setColor(0xff000000);
        c.drawRect(room.body[0], room.body[1], room.body[2], room.body[3], black);
        for (int i = 0; i < 2; i++) {
            DuoPainter.Picture one = pictures[i];
            one.bitmap = fold.picture(i);
            one.alpha = fold.alpha(i);
            one.turn = one.bitmap == null ? 0 : DuoMode.turn(one.bitmap.getWidth(), one.bitmap.getHeight(), innerTurn);
        }
        boolean still = atRest();
        painter.book(c, state, angle.at(), pictures[DuoGeometry.COVER], pictures[DuoGeometry.INNER], still ? panel : -1, still ? litAt() : null);
        if (asleep && !moved && !still && cover instanceof TextView) {
            // in between the cover's view does not fit the picture: its words on the flat page
            TextView v = (TextView) cover;
            black.setColor(v.getCurrentTextColor());
            black.setTextSize(v.getTextSize());
            black.setTextAlign(Paint.Align.CENTER);
            black.setAntiAlias(true);
            String[] lines = v.getText().toString().split("\n+");
            float x = state[DuoGeometry.HX] + DuoGeometry.PAGE_W * state[DuoGeometry.S] / 2, high = v.getTextSize() * 1.8f;
            float y = state[DuoGeometry.TOP] + DuoGeometry.PAGE_H * state[DuoGeometry.S] / 2 - (lines.length - 1) * high / 2;
            for (int i = 0; i < lines.length; i++) {
                c.drawText(lines[i], x, y + i * high, black);
            }
        }
    }

    // The damage as it is now, for whatever is drawn next.
    private void damaged() {
        painter.crack = asleep ? null : breaking.crack();      // a panel without power shows no lines
        painter.crackMs = painter.crack == null ? 0 : SystemClock.uptimeMillis() - breaking.brokeAt();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!body()) {
            return;
        }
        damaged();
        if (!book()) {
            painter.book(c, state, angle.at(), null, null, -1, null);      // what shows around the screen's view
        } else if (screen.getVisibility() != VISIBLE) {
            drawBook(c);
        }
    }

    // The cover (iOS's display off) lies over the picture only where the picture is where the view has it.
    private boolean coverHidden() {
        return body() && (moved || !endAngle());
    }

    @Override
    protected boolean drawChild(Canvas c, View child, long time) {
        if (child == cover && coverHidden()) {
            return false;
        }
        boolean more = super.drawChild(c, child, time);
        if (child == screen && book()) {
            drawBook(c);
        }
        return more;
    }

    @Override
    protected void dispatchDraw(Canvas c) {
        super.dispatchDraw(c);
        if (body() && (!book() || cover.getVisibility() == VISIBLE && !coverHidden())) {
            damaged();
            painter.over(c, panel, state, litAt(), angle.at());
        }
    }

    // ---- touch: at rest in between, and while the hinge moves --------------------------------------------------------

    // Closed or flat and still, the screen's view takes its own touches.
    private boolean takes(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        return body() && (moved || !endAngle()) && !tab.takes(x, y) && x >= room.body[0] && x < room.body[2] && y >= room.body[1] && y < room.body[3];
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        return takes(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN && !takes(e)) {
            return false;
        }
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int i = e.getActionIndex();
                finger(MotionEvent.ACTION_DOWN, e.getPointerId(i), e.getX(i), e.getY(i));
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                int n = e.getHistorySize();
                for (int h = 0; h <= n; h++) {
                    for (int i = 0; i < e.getPointerCount(); i++) {
                        finger(MotionEvent.ACTION_MOVE, e.getPointerId(i), h < n ? e.getHistoricalX(i, h) : e.getX(i),
                                h < n ? e.getHistoricalY(i, h) : e.getY(i));
                    }
                    if (!fingers.isEmpty()) {
                        guest.touchFrame();
                    }
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int id = e.getPointerId(e.getActionIndex());
                if (fingers.remove(id)) {
                    guest.touch(MotionEvent.ACTION_UP, id, 0, 0);
                }
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                if (!fingers.isEmpty()) {
                    fingers.clear();
                    guest.touchCancel();
                }
                break;
            default:
                break;
        }
        return true;
    }

    // While the hinge moves nothing goes to the guest from the picture.
    private void finger(int action, int id, float x, float y) {
        boolean down = action == MotionEvent.ACTION_DOWN;
        if (asleep && down && !moved) {
            cover.performClick();                 // iOS's display is off: a tap wakes it, as on the cover itself
            return;
        }
        if (moved || !down && !fingers.contains(id)) {
            return;
        }
        if (DuoTouch.target(angle.at(), panel) != panel || !DuoTouch.seen(state, panel, x, y, !down, seen)) {
            return;
        }
        int[] p = DuoTouch.frame(panel, seen[0], seen[1], DuoMode.turn(frameW, frameH, innerTurn), frameW, frameH,
                down ? rim / state[DuoGeometry.S] : 0f);
        if (down) {
            fingers.add(id);
        }
        guest.touch(action, id, p[0], p[1]);
    }
}
