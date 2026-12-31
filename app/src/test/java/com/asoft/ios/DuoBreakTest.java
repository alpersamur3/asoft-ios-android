package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** DuoBreak and DuoCrack: five full folds in time break the next opening, nothing less does; the same seed, the same damage. */
public class DuoBreakTest {
    private long now = 1000;

    /** The hinge goes from where it is to @to in steps of 3 degrees; true when the screen broke on the way. */
    private boolean go(DuoBreak b, float[] at, float to) {
        boolean broke = false;
        while (at[0] != to) {
            at[0] = at[0] < to ? Math.min(to, at[0] + 3) : Math.max(to, at[0] - 3);
            broke |= b.angle(at[0], now += 16, 42);
        }
        return broke;
    }

    /** Opens once, then makes @n full folds, each @ms long. */
    private DuoBreak folded(int n, long ms, float[] at) {
        DuoBreak b = new DuoBreak();
        assertFalse(go(b, at, 180));
        for (int i = 0; i < n; i++) {
            now += ms;
            assertFalse(go(b, at, 0));
            assertFalse("fold " + i, go(b, at, 180));
        }
        return b;
    }

    @Test
    public void fourFoldsDoNotBreakItFiveInTimeDo() {
        float[] at = {0};
        DuoBreak b = folded(4, 1000, at);
        go(b, at, 0);
        assertFalse(go(b, at, 180));
        assertNull(b.crack());

        at[0] = 0;
        b = folded(5, 1000, at);
        go(b, at, 0);
        assertFalse("not before it passes 120", go(b, at, 117));
        assertTrue(go(b, at, 123));
        assertNotNull(b.crack());
        assertFalse(go(b, at, 180));
        // it stays through folding, and does not break twice
        for (int i = 0; i < 8; i++) {
            go(b, at, 0);
            assertFalse(go(b, at, 180));
        }
        assertNotNull(b.crack());
    }

    @Test
    public void fiveFoldsOverALongerTimeDoNot() {
        float[] at = {0};
        DuoBreak b = folded(5, 46_000, at);
        go(b, at, 0);
        assertFalse(go(b, at, 180));
        assertNull(b.crack());
    }

    @Test
    public void halfFoldsDoNotCount() {
        float[] at = {0};
        DuoBreak b = new DuoBreak();
        for (int i = 0; i < 12; i++) {
            assertFalse(go(b, at, 150));
            assertFalse(go(b, at, 0));
        }
        go(b, at, 180);
        for (int i = 0; i < 12; i++) {
            assertFalse(go(b, at, 30));
            assertFalse(go(b, at, 180));
        }
        assertNull(b.crack());
    }

    @Test
    public void repairAndANewStartMakeItWholeAndTheCountBeginsAgain() {
        float[] at = {0};
        DuoBreak b = folded(5, 100, at);
        go(b, at, 0);
        assertTrue(go(b, at, 180));
        b.repair();
        assertNull(b.crack());
        go(b, at, 0);
        assertFalse(go(b, at, 180));
        // (it stood open: that was one fold already)
        for (int i = 0; i < 4; i++) {
            go(b, at, 0);
            assertFalse(go(b, at, 180));
        }
        go(b, at, 0);
        assertTrue(go(b, at, 180));
        b.run(7);
        assertNotNull("the first run it hears of", b.crack());
        b.run(0);
        b.run(7);
        assertNotNull(b.crack());
        b.run(8);
        assertNull(b.crack());
    }

    @Test
    public void everyDamageIsAtTheSamePlaceAndOnlyItsLookDiffers() {
        DuoCrack a = new DuoCrack(5), same = new DuoCrack(5);
        assertArrayEquals(a.blot, same.blot, 0f);
        assertArrayEquals(a.lineAt, same.lineAt, 0f);
        assertEquals(a.kind, same.kind);
        int[] seen = new int[DuoCrack.KINDS];
        for (long seed = 0; seed < 300; seed++) {
            DuoCrack k = new DuoCrack(seed);
            seen[k.kind]++;
            assertTrue(k.band >= DuoGeometry.INNER_H * 0.57f && k.band <= DuoGeometry.INNER_H * 0.61f);
            assertEquals(k.band, k.y, DuoGeometry.INNER_H * 0.01f);
            assertEquals(DuoGeometry.INNER_W / 2f, k.x, 5f);
            assertTrue(k.thick <= DuoGeometry.INNER_H * 0.06f && k.tip >= k.y - 20 && k.tip < DuoGeometry.INNER_H * 0.75f);
            assertTrue(k.height == 0 && k.width == 0 || k.height > k.width);
            for (int i = 0; i < k.blot.length; i += 2) {
                assertTrue(Math.abs(k.blot[i] - k.x) <= k.width && Math.abs(k.blot[i + 1] - k.y) <= k.height * 0.6f);
            }
            assertEquals(k.lineAt.length, k.lineColor.length);
            assertEquals(k.columnAt.length, k.columnColor.length);
        }
        for (int n : seen) {
            assertTrue("every kind comes: " + n, n > 20);
        }
        assertTrue(DuoCrack.grown(0) < 0.2f && DuoCrack.reach(200) == 0f);
        assertEquals(1f, DuoCrack.grown(DuoCrack.DONE_MS), 0f);
        assertEquals(1f, DuoCrack.reach(DuoCrack.DONE_MS), 0f);
        assertEquals(1f, DuoCrack.light(DuoCrack.DONE_MS), 0f);
    }

    @Test
    public void theMenuHasTheRepairOnlyWhileItIsBroken() {
        assertEquals(2, DuoMenu.items(false).size());
        assertEquals(DuoMenu.Item.REPAIR, DuoMenu.items(true).get(2));
        assertEquals("Crease: off", DuoMenu.label(DuoMenu.Item.CREASE, false, true));
        assertEquals("Cracked screen: on", DuoMenu.label(DuoMenu.Item.CRACK, false, true));
    }

    @Test
    public void theChipStandsInTheFoldsRoomClearOfTheBar() {
        float dp = 3.5f;
        float[] to = new float[2];
        DuoGeometry.Room r = new DuoGeometry.Room();
        for (int[] view : new int[][] {{1440, 3120}, {3120, 1440}}) {
            DuoGeometry.room(view[0], view[1], new float[] {0, 0, 0, 0}, dp, r);
            boolean upright = view[1] > view[0];
            float w = 115 * dp, h = 30 * dp;
            DuoGeometry.chip(r.fold, upright, w, h, dp, to);
            assertTrue(to[0] >= r.fold[0] && to[0] + w <= r.fold[2] && to[1] >= r.fold[1] && to[1] + h <= r.fold[3]);
            float[] track = DuoFoldBar.Touch.track(r.fold[2] - r.fold[0], r.fold[3] - r.fold[1], dp);
            float cx = r.fold[0] + track[0], cy = r.fold[1] + track[1], half = track[2] / 2 + 20 * dp, thick = 18 * dp;
            float hw = upright ? half : thick, hh = upright ? thick : half;
            boolean onArc = to[0] < cx + hw && to[0] + w > cx - hw && to[1] < cy + hh && to[1] + h > cy - hh;
            // the digits stand under the small Duo wherever it is: one place, open, may touch the chip's room
            boolean onDigits = upright && to[0] < cx + track[2] / 2 + 18 * dp && to[1] < cy + 38 * dp;
            assertFalse(view[0] + ": on the bar", onArc || onDigits);
        }
    }

    @Test
    public void theHingeGoesToTheEndItIsLetGoNear() {
        assertEquals(180f, DuoFoldBar.nearly(174f), 0f);
        assertEquals(0f, DuoFoldBar.nearly(9f), 0f);
        assertEquals(-1f, DuoFoldBar.nearly(110f), 0f);
        assertEquals(-1f, DuoFoldBar.nearly(160f), 0f);
        assertEquals(-1f, DuoFoldBar.nearly(180f), 0f);
        assertEquals(-1f, DuoFoldBar.nearly(0f), 0f);
    }

    @Test
    public void iosBrightnessDarkensTheDuosScreensAndLeavesThemReadable() {
        assertEquals(0f, DuoCase.veil(-1f), 0f);
        assertEquals(0f, DuoCase.veil(1f), 0f);
        assertEquals(0f, DuoCase.veil(0.5f), 0f);
        assertEquals(0.4f, DuoCase.veil(0.3f), 1e-3);
        assertEquals(0.7f, DuoCase.veil(0.02f), 1e-3);
    }
}
