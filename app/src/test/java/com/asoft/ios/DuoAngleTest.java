package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** DuoAngle and the fold bar's touches: small steps, not too many a second, and they end where they should. */
public class DuoAngleTest {
    /** Runs @a on a display of @hz until it rests; the number of steps. */
    private static int run(DuoAngle a, int hz, long[] took) {
        double ms = 1000;
        int steps = 0, sinceFrame = 0;
        long first = -1, lastStep = -1;
        while (a.moving() && sinceFrame++ < 100_000) {
            float before = a.at();
            long now = (long) ms;
            if (a.tick(now)) {
                assertTrue("step " + (a.at() - before), Math.abs(a.at() - before) <= DuoAngle.MAX_STEP + 1e-3);
                assertTrue(lastStep < 0 || now - lastStep >= 15);
                lastStep = now;
                first = first < 0 ? now : first;
                steps++;
            }
            ms += 1000.0 / hz;
        }
        took[0] = lastStep - first;
        return steps;
    }

    @Test
    public void aSweepFromFlatToClosedIsManySmallSteps() {
        long[] took = new long[1];
        for (int hz : new int[] {60, 90, 120}) {
            DuoAngle a = new DuoAngle(180);
            a.sweep(0);
            int steps = run(a, hz, took);
            assertEquals(0f, a.at(), 0f);
            assertEquals(0, a.centi());
            assertTrue(hz + " Hz: " + steps + " steps in " + took[0], steps >= 60 && took[0] >= 1000 && took[0] <= 2000);
            assertTrue("at most 60 a second", steps - 1 <= took[0] * 61 / 1000 + 1);
        }
    }

    @Test
    public void aStallMakesNoLongStep() {
        DuoAngle a = new DuoAngle(0);
        a.sweep(180);
        long t = 0;
        while (a.moving()) {
            float before = a.at();
            a.tick(t += 700);
            assertTrue(a.at() - before <= DuoAngle.MAX_STEP + 1e-3);
        }
        assertEquals(180f, a.at(), 0f);
    }

    @Test
    public void aFingersJumpIsFollowedInSteps() {
        DuoAngle a = new DuoAngle(180);
        a.follow(0);
        long[] took = new long[1];
        assertTrue(run(a, 60, took) >= 45);
        assertEquals(0f, a.at(), 0f);
        assertFalse(a.moving());
        // a finger takes a running sweep over
        a.sweep(180);
        a.tick(1);
        a.follow(20);
        run(a, 60, took);
        assertEquals(20f, a.at(), 0f);
    }

    @Test
    public void stopsHoldNearThem() {
        assertEquals(110f, DuoAngle.held(113), 0f);
        assertEquals(0f, DuoAngle.held(-3), 0f);
        assertEquals(180f, DuoAngle.held(177), 0f);
        assertEquals(90f, DuoAngle.held(90), 0f);
        assertEquals(1, DuoAngle.stop(108));
        assertEquals(-1, DuoAngle.stop(60));
        assertEquals(0f, DuoAngle.clamp(Float.NaN), 0f);
    }

    @Test
    public void theBarsArcIsTheHingesAngle() {
        assertEquals(0f, DuoFoldBar.Touch.angle(-100, 5, 200, false), 0f);
        assertEquals(90f, DuoFoldBar.Touch.angle(0, -40, 200, false), 0.01f);
        assertEquals(135f, DuoFoldBar.Touch.angle(50, 0, 200, false), 0.01f);
        assertEquals(180f, DuoFoldBar.Touch.angle(160, 30, 200, false), 0f);
        assertEquals(0f, DuoFoldBar.Touch.angle(-160, 30, 200, false), 0f);
        // sideways it runs down: open is up
        assertEquals(180f, DuoFoldBar.Touch.angle(5, -100, 200, true), 0f);
        assertEquals(0f, DuoFoldBar.Touch.angle(5, 100, 200, true), 0f);
        assertEquals(2, DuoFoldBar.Touch.stop(95, 8, 200, false, 26));
        assertEquals(0, DuoFoldBar.Touch.stop(-120, 0, 200, false, 26));
        assertEquals(1, DuoFoldBar.Touch.stop(20, -20, 200, false, 26));
        assertEquals(2, DuoFoldBar.Touch.stop(8, -95, 200, true, 26));
        assertEquals("beside the track", -1, DuoFoldBar.Touch.stop(20, -40, 200, false, 26));
        assertEquals("past its end", -1, DuoFoldBar.Touch.stop(130, 0, 200, false, 26));
        assertEquals("not moved yet", 0, DuoFoldBar.Touch.pull(5, 3, false, 20));
        assertEquals(1, DuoFoldBar.Touch.pull(-40, 25, false, 20));
        assertEquals("down from the track", -1, DuoFoldBar.Touch.pull(10, 60, false, 20));
        assertEquals(1, DuoFoldBar.Touch.pull(10, 60, true, 20));
        assertEquals(180f, DuoFoldBar.Touch.other(20), 0f);
        assertEquals(0f, DuoFoldBar.Touch.other(110), 0f);
        assertEquals(110f, DuoFoldBar.next(0, true), 0f);
        assertEquals(110f, DuoFoldBar.next(180, false), 0f);
        assertEquals(0f, DuoFoldBar.next(50, false), 0f);
    }
}
