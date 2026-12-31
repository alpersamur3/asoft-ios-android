package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** DuoTab.Way: the tab hangs from the leaf at every angle, a place under the finger is one angle, and iOS keeps its own touches. */
public class DuoTabTest {
    private static final float[][] SCREENS = {{1440, 3120, 3.5f}, {1080, 2400, 2.625f}, {1080, 1920, 3f}, {1600, 2560, 2f}};

    private static DuoTab.Way way(float[] s, DuoGeometry.Room r) {
        DuoGeometry.room(s[0], s[1], new float[] {0, 30 * s[2], 0, 0}, s[2], r);
        DuoTab.Way w = new DuoTab.Way();
        w.set(r.body, s[2]);
        return w;
    }

    @Test
    public void eachPlaceIsOneAngleAndComesBack() {
        for (float[] s : SCREENS) {
            DuoTab.Way w = way(s, new DuoGeometry.Room());
            for (float a = 0; a <= 180; a += 7.5f) {
                assertEquals(a, w.angle(w.x(a)), 1.5f);
            }
            assertEquals(0f, w.angle(s[0]), 0f);
            assertEquals(180f, w.angle(0), 0f);
            // the way is long enough for a thumb, and its ends are clear of Android's back gesture at the sides
            assertTrue(w.x(0) - w.x(180) > 140 * s[2]);
            assertTrue(w.x(180) - DuoTab.Way.WIDE / 2 * s[2] > 24 * s[2] && w.x(0) + DuoTab.Way.WIDE / 2 * s[2] < s[0] - 24 * s[2]);
        }
    }

    @Test
    public void theTabStaysAboveTheButtonsAtEveryAngle() {
        float[] p = new float[2];
        for (float[] s : SCREENS) {
            DuoGeometry.Room r = new DuoGeometry.Room();
            DuoTab.Way w = way(s, r);
            for (int a = 0; a <= 180; a++) {
                for (int across = -1; across <= 1; across++) {
                    w.point(a, across, 1, p);
                    assertTrue(s[0] + " at " + a, p[1] < r.bar && p[0] > 0 && p[0] < s[0]);
                }
            }
        }
    }

    @Test
    public void theTabIsTakenAndThePictureIsNot() {
        float[] s = SCREENS[0], p = new float[2];
        DuoTab.Way w = way(s, new DuoGeometry.Room());
        for (float a : new float[] {0, 110, 180}) {
            w.point(a, 0, 0.5f, p);
            assertEquals(-2, w.touch(p[0], p[1], a));
            w.point(a, 0, 0, p);
            assertEquals("iOS's lower edge", -1, w.touch(p[0], p[1] - 4 * s[2], a));
        }
        assertEquals("the mark of flat", 2, w.touch(w.x(180), w.marks(0), 0));
        assertEquals("the mark of closed", 0, w.touch(w.x(0), w.marks(180), 180));
        assertEquals(-1, w.touch(s[0] / 2, 100, 0));
    }

    @Test
    public void aFlickSendsTheLeafAllTheWay() {
        assertEquals(180f, DuoTab.Way.letGo(40, -900), 0f);
        assertEquals(0f, DuoTab.Way.letGo(150, 900), 0f);
        assertEquals(-1f, DuoTab.Way.letGo(110, 100), 0f);
        assertEquals(180f, DuoTab.Way.letGo(171, 0), 0f);
        assertEquals(DuoTab.Way.LIFT, DuoTab.Way.lifted(0), 0f);
        assertEquals(110f, DuoTab.Way.lifted(110), 0f);
        assertTrue("let go there it lies down again", DuoFoldBar.nearly(DuoTab.Way.lifted(180)) == 180f);
    }
}
