package com.asoft.ios;

/**
 * Where the drawn iPhone Duo stands for a hinge angle, in one area of the screen. Numbers only (DuoGeometryTest); DuoPainter
 * draws them.
 *
 * <p>A book. The right page lies flat at every angle: at 180 it is the right half of the open Duo. The front leaf turns about the
 * hinge like a cover: closed (0) it lies on the right page with the cover screen facing the viewer, its hinge at the left; on the
 * way to 90 its outer face swings towards the viewer and reveals the right half of the inner screen behind it; edge-on at 90; from
 * there its inner face, with the left half of the inner screen, comes down on the left until both lie flat. The leaf is a true
 * perspective of its page: its far edge looks larger while it stands towards the viewer. Sizes and the hinge's place move from
 * the closed layout (one page as large as fits) to the open one (two pages) without a jump.
 */
final class DuoGeometry {
    private DuoGeometry() {}

    static final int COVER = 0, INNER = 1;
    /** The panels as they are seen (the inner one is mounted turned, DuoTurn). */
    static final int COVER_W = 1398, COVER_H = 2034, INNER_W = 2853, INNER_H = 2007;
    /** One page of the body, its metal and black rim included, and the hinge's edge beside the closed cover. */
    static final float PAGE_W = 1466f, PAGE_H = 2092f, SPINE = 40f;
    /** Where a page's glass stands in it: the cover screen on the leaf's outer face, a half of the inner screen on a page. */
    static final float COVER_U = (PAGE_W - COVER_W) / 2, COVER_V = (PAGE_H - COVER_H) / 2, HALF_W = INNER_W / 2f, INNER_V = (PAGE_H - INNER_H) / 2;
    /** How much larger the leaf's far edge looks standing at the viewer: 1 / (1 - DEPTH sin^2), a camera about six pages away. */
    private static final float DEPTH = 0.17f;
    /**
     * The leaf is drawn a little further round than the hinge is bent below 90 (and as much less above), so that the screen behind
     * it shows from the start; 0, 90 and 180 are exact.
     */
    private static final float LEAD = 8f;
    /** The hinge begins to move over for the left page here, and has moved this many degrees later. */
    private static final float SHIFT_FROM = 20f, SHIFT_OVER = 140f;

    /**
     * The numbers of a state, in screen pixels: the hinge's x, the flat page's top, the scale, and the leaf's far edge (x, top,
     * bottom). The flat page is (HX, TOP) to (HX + PAGE_W S, TOP + PAGE_H S); the leaf is the quadrilateral from the hinge to FX.
     */
    static final int HX = 0, TOP = 1, S = 2, FX = 3, FT = 4, FB = 5, SIZE = 6;

    static float smooth(float x) {
        float q = Math.max(0f, Math.min(1f, x));
        return q * q * (3f - 2f * q);
    }

    /** How far the inner pages are from flat, 1 (bent at the angle iOS changes panels, or more) to 0. */
    static float bent(float angle) {
        return (float) Math.cos(Math.PI / 2 * Math.max(0f, Math.min(1f, (angle - 85f) / 95f)));
    }

    /** The angle the leaf is drawn at. */
    static float turned(float angle) {
        float a = Math.max(0f, Math.min(180f, angle));
        return a + LEAD * (float) Math.sin(Math.toRadians(2 * a));
    }

    /** The state at @angle, as large as fits (@l, @t, @r, @b) and centred, into @to (SIZE numbers). */
    static void at(float angle, float l, float t, float r, float b, float[] to) {
        float w = Math.max(1f, r - l), h = Math.max(1f, b - t);
        float closed = Math.min(w / (SPINE + PAGE_W), h / PAGE_H), open = Math.min(w / (2 * PAGE_W), h / PAGE_H);
        // what stands left of the hinge, in the pages' pixels: the hinge's edge, then the left page
        float q = smooth((angle - SHIFT_FROM) / SHIFT_OVER), left = SPINE + (PAGE_W - SPINE) * q;
        // (one over the scale goes straight from one end to the other with what stands left, so whatever fits at both ends fits between)
        float base = 1f / (1f / closed + (1f / open - 1f / closed) * q);
        double p = Math.toRadians(turned(angle));
        float sin = (float) Math.sin(p), magnified = 1f / (1f - DEPTH * sin * sin);
        // where the height has no room for the far edge (a wide screen) the whole book stands back a little while the leaf is up
        float room = Math.max(1f, h / (PAGE_H * base)), tight = 1f / (room * room * room * room);
        float s = base / (1f + (magnified - 1f) * tight);
        float hx = l + w / 2 + (left - PAGE_W) * base / 2, middle = t + h / 2;
        to[HX] = hx;
        to[TOP] = middle - PAGE_H * s / 2;
        to[S] = s;
        to[FX] = hx + PAGE_W * s * (float) Math.cos(p) * magnified;
        to[FT] = middle - PAGE_H * s * magnified / 2;
        to[FB] = middle + PAGE_H * s * magnified / 2;
    }

    /** How much larger the leaf's far edge is than the hinge's. */
    private static float magnified(float[] s) {
        return Math.max(1f, (s[FB] - s[FT]) / (PAGE_H * s[S]));
    }

    /**
     * The leaf's point (@u from the hinge, @v down, in the page's pixels) on the screen, into @to: the same perspective the four
     * corners give Android's matrix.
     */
    static void leaf(float[] s, float u, float v, float[] to) {
        float m = magnified(s), d = 1f - 1f / m, a = u / PAGE_W, w = 1f - d * a;
        to[0] = s[HX] + (s[FX] - s[HX]) / m * a / w;
        to[1] = s[TOP] + PAGE_H * s[S] / 2 + s[S] * (v - PAGE_H / 2) / w;
    }

    /** The screen's (@x, @y) on the leaf's plane as (u, v), into @to; false while the leaf is edge-on. */
    static boolean onLeaf(float[] s, float x, float y, float[] to) {
        float m = magnified(s), d = 1f - 1f / m, q = (s[FX] - s[HX]) / m, along = x - s[HX], over = q + d * along;
        if (Math.abs(q) < 1f || Math.abs(over) < 1e-3f) {
            return false;
        }
        float a = along / over;
        to[0] = a * PAGE_W;
        to[1] = (y - s[TOP] - PAGE_H * s[S] / 2) * (1f - d * a) / s[S] + PAGE_H / 2;
        return true;
    }

    /** The screen's (@x, @y) on the flat page as (u from the hinge, v), into @to. */
    static void onPage(float[] s, float x, float y, float[] to) {
        to[0] = (x - s[HX]) / s[S];
        to[1] = (y - s[TOP]) / s[S];
    }

    /** The picture of @panel where it lies at rest, in state @s (the cover: closed; the inner: open): left, top, right, bottom. */
    static void picture(int panel, float[] s, float[] to) {
        float k = s[S], w = panel == COVER ? COVER_W : INNER_W, h = panel == COVER ? COVER_H : INNER_H;
        float x = panel == COVER ? s[HX] + COVER_U * k : s[HX] - HALF_W * k, y = s[TOP] + (PAGE_H - h) / 2 * k;
        to[0] = x;
        to[1] = y;
        to[2] = x + w * k;
        to[3] = y + h * k;
    }

    /** A picture alone (no body drawn): as large as fits and centred. */
    static void alone(int w, int h, float l, float t, float r, float b, float[] to) {
        float s = Math.min(Math.max(1f, r - l) / w, Math.max(1f, b - t) / h);
        to[0] = (l + r - w * s) / 2;
        to[1] = (t + b - h * s) / 2;
        to[2] = to[0] + w * s;
        to[3] = to[1] + h * s;
    }

    /** What the screen is divided into: the body's area and the fold control's; the side bar has the rest. */
    static final class Room {
        final float[] body = new float[4], fold = new float[4];
        /** Upright: the side bar's row begins here (y). Sideways: its column begins here (x). */
        float bar;

        /** All of a @w x @h screen for the picture: no body is drawn, so there is no fold control and the bar lies over the picture. */
        void whole(float w, float h) {
            set(body, 0, 0, w, h);
        }
    }

    /**
     * The side bar's strip, and the fold control's, in dp: below the body upright, right of it sideways. LOW_DP: upright nothing stands
     * this near the lower edge, where Android takes a pull for its own (home, one-handed mode).
     */
    static final float BAR_DP = 52f, FOLD_DP = 108f, FOLD_SIDE_DP = 128f, GAP_DP = 6f, LOW_DP = 36f;

    /**
     * The room on a view of @w x @h with @cut (left, top, right, bottom) taken by the cutout; @fold: the control is there. Upright
     * the control is right under the body and the bar's row (taps only) under it, clear of the lower edge; sideways the control is right of the body and the bar at the
     * far right. The guest is under neither.
     */
    static void room(float w, float h, float[] cut, float dp, Room to) {
        boolean upright = h >= w;
        float gap = GAP_DP * dp, l = cut[0] + gap, t = cut[1] + gap, r = w - cut[2] - (upright ? gap : 0), b = h - cut[3] - (upright ? 0 : gap);
        if (upright) {
            float f = Math.min(FOLD_DP * dp, h * 0.18f);
            to.fold[0] = l;
            to.fold[2] = r;
            to.bar = Math.min(b, h - LOW_DP * dp) - BAR_DP * dp;
            to.fold[3] = to.bar;
            to.fold[1] = to.bar - f;
            set(to.body, l, t, r, to.fold[1]);
        } else {
            float f = Math.min(FOLD_SIDE_DP * dp, w * 0.24f);
            to.bar = r - BAR_DP * dp;
            to.fold[0] = to.bar - f;
            to.fold[1] = t;
            to.fold[2] = to.bar;
            to.fold[3] = b;
            set(to.body, l, t, to.fold[0], b);
        }
    }

    /**
     * Where the repair chip (@w x @h pixels) stands in the fold control's room, {left, top} into @to: the lower right corner
     * upright, the bottom's middle sideways, clear of the track and its digits.
     */
    static void chip(float[] fold, boolean upright, float w, float h, float dp, float[] to) {
        to[0] = upright ? fold[2] - w - 4 * dp : (fold[0] + fold[2] - w) / 2;
        to[1] = fold[3] - h - 2 * dp;
    }

    private static void set(float[] a, float l, float t, float r, float b) {
        a[0] = l;
        a[1] = t;
        a[2] = r;
        a[3] = b;
    }
}
