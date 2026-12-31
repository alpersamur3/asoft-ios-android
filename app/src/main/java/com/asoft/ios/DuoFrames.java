package com.asoft.ios;

import java.util.ArrayList;
import java.util.List;

/**
 * What the fold view's buffers hold (HostedFoldView, fold.sock), for each panel: the newest frame's buffer, the buffers a newer
 * frame replaced and that go back to the engine once the GPU is done with them, whether the panel is on, and how strongly its
 * picture shows on its glass. Pure; the caller gives the clock (DuoFramesTest).
 */
final class DuoFrames {
    static final int PANELS = 2;
    /** A replaced buffer goes back after this many looks at the clock, one a display frame: two further frames have been drawn then. */
    static final int RELEASE_AFTER = 3;
    /** A picture comes onto dark glass, or leaves it, in this long (ms). */
    static final float FADE_MS = 200f;
    /**
     * iOS draws a panel it has just switched on black first, for 0.2 to 1.4 s on the S25 (38 folds, 2026-12-31). For this long the
     * panel's last real picture stays instead (ms); after that it is only an old screen.
     */
    static final long HOLD_MS = 1500;
    private static final long WAITS = -1;

    /** A buffer to give back: XHVR's words. */
    static final class Back {
        final int panel, index, sequence;
        private int age;

        Back(int panel, int index, int sequence) {
            this.panel = panel;
            this.index = index;
            this.sequence = sequence;
        }
    }

    private static final class Panel {
        Back newest;
        /** The engine's word (XHVP); a frame says on too. */
        boolean lit = true;
        /** The picture shows, or is on its way out: only both panels off (iOS's display is off) take it away at once. */
        boolean on = true;
        /** The picture is an older one: the panel is off, or on and still black. It goes HOLD_MS after @staleAt (WAITS: not yet counted). */
        boolean stale;
        long staleAt;
        /** In this period of wanting: the engine said something about the panel; a frame of it came. */
        boolean known, got;
        /** The picture's strength was @from at @since and goes towards on ? 1 : 0. */
        float from;
        long since;

        float alpha(long now) {
            if (newest == null) {
                return 0f;
            }
            float step = Math.max(0, now - since) / FADE_MS;
            float a = on ? Math.min(1f, from + step) : Math.max(0f, from - step);
            return expired(now) ? a * Math.max(0f, 1f - (now - staleAt - HOLD_MS) / FADE_MS) : a;
        }

        boolean expired(long now) {
            return stale && staleAt != WAITS && now - staleAt > HOLD_MS;
        }

        void turn(boolean to, long now) {
            from = alpha(now);
            since = now;
            on = to;
        }
    }

    private final Panel[] panels = {new Panel(), new Panel()};
    private final List<Back> retired = new ArrayList<>();

    /** Frames are wanted again (XHVW 1): what the panels say from here on counts; an older picture stays until then. */
    void period(long now) {
        for (Panel p : panels) {
            p.known = p.got = false;
            if (p.stale) {
                p.staleAt = now;
            }
        }
    }

    /** Frames are no longer wanted (XHVW 0): an older picture that has not gone yet waits for the next fold. */
    void pause(long now) {
        for (Panel p : panels) {
            if (p.stale && !p.expired(now)) {
                p.staleAt = WAITS;
            }
        }
    }

    /** XHVS of a frame that is black all over: true when the panel's last real picture stays in its place, and the buffer goes back. */
    boolean dark(int panel, int index, int sequence, long now) {
        Panel p = panels[panel];
        if (p.newest == null || !p.on || p.newest.index == index || p.expired(now)) {
            return false;
        }
        if (!p.stale || p.staleAt == WAITS) {
            p.stale = true;
            p.staleAt = now;
        }
        p.lit = p.known = p.got = true;
        again(panel, index);
        Back b = new Back(panel, index, sequence);
        b.age = RELEASE_AFTER;                  // never drawn: back at once
        retired.add(b);
        return true;
    }

    /** @panel shows an older picture, for a while yet. */
    boolean holding(int panel, long now) {
        Panel p = panels[panel];
        return p.newest != null && p.on && p.stale && !p.expired(now);
    }

    /** iOS's display went off: nothing of before is shown when it comes on again. */
    void forget() {
        for (Panel p : panels) {
            if (p.newest != null) {
                retired.add(p.newest);
            }
            p.newest = null;
            p.stale = false;
        }
    }

    // An index the engine took again before it was given back is no longer ours to give.
    private void again(int panel, int index) {
        for (int i = retired.size() - 1; i >= 0; i--) {
            if (retired.get(i).panel == panel && retired.get(i).index == index) {
                retired.remove(i);
            }
        }
    }

    /** XHVS. */
    void frame(int panel, int index, int sequence, long now) {
        Panel p = panels[panel];
        if (p.newest == null || !p.on) {
            float a = p.alpha(now);
            p.on = true;
            p.from = a;
            p.since = now;
        }
        again(panel, index);
        if (p.newest != null && p.newest.index != index) {
            retired.add(p.newest);
        }
        p.newest = new Back(panel, index, sequence);
        p.lit = p.known = p.got = true;
        p.stale = false;
    }

    /** XHVP. With the other panel on, one that goes off keeps its picture for the moment it turns into sight again. */
    void power(int panel, boolean on, long now) {
        Panel p = panels[panel];
        p.known = true;
        p.lit = on;
        if (!on && !panels[1 - panel].lit) {
            for (Panel each : panels) {
                if (each.on) {
                    each.turn(false, now);
                }
                each.stale = false;
            }
        } else if (p.newest != null && p.on && (!on || p.stale)) {
            p.stale = true;
            p.staleAt = on ? now : WAITS;
        }
    }

    /** The buffer that holds @panel's picture, -1 without one. */
    int index(int panel) {
        Back b = panels[panel].newest;
        return b == null ? -1 : b.index;
    }

    /** How strongly @panel's picture shows now, 0 (dark glass) to 1. */
    float alpha(int panel, long now) {
        return panels[panel].alpha(now);
    }

    /** Some picture is on its way in or out. */
    boolean fading(long now) {
        for (Panel p : panels) {
            float a = p.alpha(now);
            if (p.newest != null && (p.on && !p.expired(now) ? a < 1f : a > 0f)) {
                return true;
            }
        }
        return false;
    }

    /** Each panel has said in this period what there is to show: its newest picture, or that it is off. */
    boolean fresh() {
        for (Panel p : panels) {
            if (!p.known || p.lit && !p.got) {
                return false;
            }
        }
        return true;
    }

    /** Buffers are waiting to go back, or a dark panel's last picture is still to be dropped. */
    boolean pending() {
        for (Panel p : panels) {
            if (p.newest != null && (!p.on || p.stale && p.staleAt != WAITS)) {
                return true;
            }
        }
        return !retired.isEmpty();
    }

    /** One display frame went by: the buffers to give back now. */
    List<Back> tick(long now) {
        List<Back> out = new ArrayList<>();
        for (int i = 0; i < retired.size(); i++) {
            Back b = retired.get(i);
            if (++b.age >= RELEASE_AFTER) {
                out.add(b);
                retired.remove(i--);
            }
        }
        for (Panel p : panels) {
            // a picture that has gone from its glass is dropped
            if ((!p.on || p.expired(now)) && p.newest != null && p.alpha(now) == 0f) {
                retired.add(p.newest);
                p.newest = null;
                p.stale = false;
            }
        }
        return out;
    }

    /** The connection is over: nothing is held, nothing is given back. */
    void reset() {
        retired.clear();
        for (int i = 0; i < panels.length; i++) {
            panels[i] = new Panel();
        }
    }
}
