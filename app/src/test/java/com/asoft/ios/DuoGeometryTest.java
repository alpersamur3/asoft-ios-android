package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** DuoGeometry: the book stays in its area, closed and flat are exact, the way between has no jump and shows both screens. */
public class DuoGeometryTest {
    /** Body areas as phones have them: upright, sideways, a nearly square one. */
    private static final float[][] AREAS = {{0, 110, 1440, 2300}, {100, 16, 2500, 1424}, {0, 0, 1080, 1100}};
    private static final float W = DuoGeometry.PAGE_W, H = DuoGeometry.PAGE_H;

    private static float[] at(float angle, float[] a) {
        float[] s = new float[DuoGeometry.SIZE];
        DuoGeometry.at(angle, a[0], a[1], a[2], a[3], s);
        return s;
    }

    @Test
    public void closedIsTheCoverAsBeforeAndFlatIsTheInnerScreenAsBefore() {
        for (float[] a : AREAS) {
            float w = a[2] - a[0], h = a[3] - a[1];
            float k = Math.min(w / (DuoGeometry.SPINE + W), h / H), hx = a[0] + (w - (DuoGeometry.SPINE + W) * k) / 2 + DuoGeometry.SPINE * k;
            float top = a[1] + (h - H * k) / 2;
            assertArrayEquals(new float[] {hx, top, k, hx + W * k, top, top + H * k}, at(0, a), 0.01f);
            k = Math.min(w / (2 * W), h / H);
            hx = a[0] + w / 2;
            top = a[1] + (h - H * k) / 2;
            assertArrayEquals(new float[] {hx, top, k, hx - W * k, top, top + H * k}, at(180, a), 0.01f);
            float[] p = new float[4];
            DuoGeometry.picture(DuoGeometry.INNER, at(180, a), p);
            assertEquals(hx - DuoGeometry.INNER_W / 2f * k, p[0], 0.01f);
            assertEquals(2853f / 2007, (p[2] - p[0]) / (p[3] - p[1]), 1e-3);
            DuoGeometry.picture(DuoGeometry.COVER, at(0, a), p);
            assertEquals(1398f / 2034, (p[2] - p[0]) / (p[3] - p[1]), 1e-3);
        }
    }

    @Test
    public void everyNumberGoesWithoutAJumpOrAKinkAndTheHingeOnlyMovesOver() {
        for (float[] a : AREAS) {
            float w = a[2] - a[0];
            float[] before = at(0, a), step = null;
            for (int i = 1; i <= 360; i++) {
                float[] s = at(i / 2f, a), now = new float[DuoGeometry.SIZE];
                for (int n = 0; n < DuoGeometry.SIZE; n++) {
                    float scale = n == DuoGeometry.S ? s[DuoGeometry.S] : w;
                    now[n] = s[n] - before[n];
                    assertTrue(i / 2f + " number " + n + " moved " + now[n], Math.abs(now[n]) < scale * 0.015f);
                    if (step != null) {
                        assertTrue(i / 2f + " number " + n + " kinks " + (now[n] - step[n]), Math.abs(now[n] - step[n]) < scale * 0.001f);
                    }
                }
                assertTrue("hinge at " + i / 2f, s[DuoGeometry.HX] >= before[DuoGeometry.HX] - 1e-3);
                before = s;
                step = now;
            }
        }
    }

    @Test
    public void theLeafStandsEdgeOnAtNinety() {
        for (float[] a : AREAS) {
            float[] s = at(90, a);
            assertEquals(s[DuoGeometry.HX], s[DuoGeometry.FX], 0.5f);
            assertTrue("its far edge is nearer", s[DuoGeometry.FB] - s[DuoGeometry.FT] > H * s[DuoGeometry.S] * 1.15f);
            assertTrue(at(89, a)[DuoGeometry.FX] > at(89, a)[DuoGeometry.HX] && at(91, a)[DuoGeometry.FX] < at(91, a)[DuoGeometry.HX]);
        }
    }

    @Test
    public void bothScreensAreSeenTogetherOnTheWayToNinety() {
        float[] p = new float[2], q = new float[2];
        for (float[] a : AREAS) {
            for (int angle : new int[] {30, 45, 60}) {
                float[] s = at(angle, a);
                float page = W * s[DuoGeometry.S];
                DuoGeometry.leaf(s, DuoGeometry.COVER_U, H / 2, p);
                DuoGeometry.leaf(s, DuoGeometry.COVER_U + DuoGeometry.COVER_W, H / 2, q);
                assertTrue("cover at " + angle, q[0] - p[0] > page * 0.3f);
                float inner = s[DuoGeometry.HX] + DuoGeometry.HALF_W * s[DuoGeometry.S] - Math.max(s[DuoGeometry.HX], s[DuoGeometry.FX]);
                assertTrue("inner at " + angle + ": " + inner / page, inner > page * (angle == 30 ? 0.08f : angle == 45 ? 0.2f : 0.4f));
            }
        }
    }

    @Test
    public void nothingLeavesTheArea() {
        for (float[] a : AREAS) {
            for (int i = 0; i <= 360; i++) {
                float[] s = at(i / 2f, a);
                float k = s[DuoGeometry.S];
                String where = "at " + i / 2f;
                assertTrue(where, Math.min(s[DuoGeometry.FX], s[DuoGeometry.HX]) >= a[0] - 0.1f);
                assertTrue(where, Math.max(s[DuoGeometry.HX] + W * k, s[DuoGeometry.FX]) <= a[2] + 0.1f);
                assertTrue(where, Math.min(s[DuoGeometry.FT], s[DuoGeometry.TOP]) >= a[1] - 0.1f);
                assertTrue(where, Math.max(s[DuoGeometry.FB], s[DuoGeometry.TOP] + H * k) <= a[3] + 0.1f);
            }
        }
    }

    @Test
    public void theLeafsPointsAreItsCornersAndComeBack() {
        float[] p = new float[2], back = new float[2];
        for (float angle : new float[] {10, 60, 100, 150}) {
            float[] s = at(angle, AREAS[0]);
            DuoGeometry.leaf(s, W, 0, p);
            assertArrayEquals(new float[] {s[DuoGeometry.FX], s[DuoGeometry.FT]}, p, 0.05f);
            DuoGeometry.leaf(s, W, H, p);
            assertArrayEquals(new float[] {s[DuoGeometry.FX], s[DuoGeometry.FB]}, p, 0.05f);
            DuoGeometry.leaf(s, 0, H, p);
            assertArrayEquals(new float[] {s[DuoGeometry.HX], s[DuoGeometry.TOP] + H * s[DuoGeometry.S]}, p, 0.05f);
            DuoGeometry.leaf(s, 400, 300, p);
            assertTrue(DuoGeometry.onLeaf(s, p[0], p[1], back));
            assertArrayEquals(new float[] {400, 300}, back, 0.1f);
        }
        assertFalse(DuoGeometry.onLeaf(at(90, AREAS[0]), 100, 100, back));
    }

    @Test
    public void bodyFoldBarAndSideBarHaveRoomsOfTheirOwn() {
        DuoGeometry.Room r = new DuoGeometry.Room();
        DuoGeometry.room(1440, 3120, new float[] {0, 110, 0, 0}, 3.5f, r);
        assertTrue(r.body[1] >= 110 && r.body[3] <= r.fold[1] && r.fold[3] <= r.bar && r.bar < 3120);
        assertTrue("clear of Android's gestures at the lower edge", 3120 - r.fold[3] >= 80 * 3.5f && 3120 - r.bar >= 80 * 3.5f);
        DuoGeometry.room(3120, 1440, new float[] {110, 0, 0, 0}, 3.5f, r);
        assertTrue(r.body[0] >= 110 && r.body[2] <= r.fold[0] && r.fold[2] <= r.bar && r.bar < 3120 - 50 * 3.5f);
    }

    /** On a phone that folds the picture alone is shown: it reaches the screen's edge on two sides, whatever the screen's shape (issue 1513). */
    @Test
    public void thePictureAloneReachesTheScreensEdges() {
        DuoGeometry.Room r = new DuoGeometry.Room();
        float[] to = new float[4];
        int[][] screens = {{1080, 2520}, {1200, 1800}, {2184, 1968}, {2520, 1700}, {1968, 2184}};
        int[][] frames = {{DuoGeometry.COVER_W, DuoGeometry.COVER_H}, {DuoGeometry.INNER_W, DuoGeometry.INNER_H}};
        for (int[] s : screens) {
            r.whole(s[0], s[1]);
            for (int[] f : frames) {
                DuoGeometry.alone(f[0], f[1], r.body[0], r.body[1], r.body[2], r.body[3], to);
                boolean across = to[0] < 0.5f && to[2] > s[0] - 0.5f, down = to[1] < 0.5f && to[3] > s[1] - 0.5f;
                assertTrue(s[0] + " x " + s[1], across || down);
                assertEquals("in the middle", s[0], to[0] + to[2], 0.5f);
                assertEquals("in the middle", s[1], to[1] + to[3], 0.5f);
            }
        }
    }

    @Test
    public void aTurnedFramesPixelsGoWhereTheyAreSeen() {
        int w = 2007, h = 2853;
        for (int turn = 0; turn < 4; turn++) {
            int sw = DuoTurn.shownW(turn, w, h), sh = DuoTurn.shownH(turn, w, h);
            boolean[] corner = new boolean[4];
            for (int[] at : new int[][] {{0, 0}, {sw - 1, 0}, {sw - 1, sh - 1}, {0, sh - 1}}) {
                int x = DuoTurn.frameX(turn, at[0], at[1], w, h), y = DuoTurn.frameY(turn, at[0], at[1], w, h);
                assertTrue((x == 0 || x == w - 1) && (y == 0 || y == h - 1));
                corner[(x == 0 ? 0 : 1) + (y == 0 ? 0 : 2)] = true;
            }
            assertTrue(corner[0] && corner[1] && corner[2] && corner[3]);
        }
        // three quarters clockwise: the seen top left is the frame's top right
        assertEquals(w - 1, DuoTurn.frameX(3, 0, 0, w, h));
        assertEquals(0, DuoTurn.frameY(3, 0, 0, w, h));
        // one quarter: it is the frame's bottom left
        assertEquals(0, DuoTurn.frameX(1, 0, 0, w, h));
        assertEquals(h - 1, DuoTurn.frameY(1, 0, 0, w, h));
        // 2 x 3 turned a quarter clockwise
        org.junit.Assert.assertArrayEquals(new int[] {5, 3, 1, 6, 4, 2}, DuoTurn.pixels(1, new int[] {1, 2, 3, 4, 5, 6}, 2, 3));
        org.junit.Assert.assertArrayEquals(new int[] {2, 4, 6, 1, 3, 5}, DuoTurn.pixels(3, new int[] {1, 2, 3, 4, 5, 6}, 2, 3));
    }
}
