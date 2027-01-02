package com.asoft.ios;

/**
 * When a running setup is held (the helper VM stopped with SIGSTOP, an iOS boot not started) for the phone's
 * heat or battery, and when it goes on. A pure state machine (HoldRuleTest): the caller reads Android's thermal
 * status and the battery and asks decide() every few hundred ms.
 *
 * Heat. Android's status runs 0 none, 1 light, 2 moderate, 3 severe, 4 critical, 5 emergency, 6 shutdown. The
 * S25 Ultra sits at 1 and 2 through a whole setup on the charger (skin 40-42 C: phone-setup-inapp-metrics-2026-11-08.log,
 * IOS26-PHONE-PERF.md), so moderate is the phone's normal working state and never holds. Severe held (2026-11-09:
 * thermal severe, 44 C, slowed a guest until DataMigration's hang limit panicked it). Before 0.1.6 a hold that
 * began at severe lasted until the status was light or cooler: a phone that settles at moderate (several
 * Motorola and Samsung ones do, with the charger in) never released it (A#63).
 *   - severe: hold, and release again at moderate or cooler;
 *   - @bounded (the helper VM since 0.1.6; the iOS 26 decrypt and the gate before a setup boot since 0.1.7, A#261):
 *     a hold at severe lasts at most SEVERE_HOLD_MS, then the VM (the decrypt) runs for SEVERE_RUN_MS before
 *     holding again, so a phone that stays at severe still moves (a boot starts in that window and is not held);
 *   - critical and worse: always hold, no limit (the phone is about to cut the apps itself).
 * A release is not undone for MIN_RUN_MS (a status flickering around a threshold does not stop and start the VM
 * twice a second). Battery: below 15 % and not charging holds until the charger is in (unchanged).
 *
 * The wait for heat can be switched off (Settings > "Pause setup when hot", SetupService.heatWait; on by default):
 * four reports, from three phones, of a setup held ten minutes at a time by a "severe" its user did not feel (A#419,
 * A#446 and A#449, A#479). The callers pass the status through seen(), which takes severe and everything hotter out
 * when the switch is off: nothing holds for heat then, critical included (off means off; the switch's dialog says
 * what that can cost).
 */
final class HoldRule {
    static final int SEVERE = 3, CRITICAL = 4;
    static final long SEVERE_HOLD_MS = 10 * 60_000L, SEVERE_RUN_MS = 2 * 60_000L, MIN_RUN_MS = 30_000L;

    enum Why { NONE, HOT, BATTERY }

    /** The answer: whether to hold, why, and the status it was decided on. */
    static final class Hold {
        final boolean holding;
        final Why why;
        final int thermal;

        Hold(boolean holding, Why why, int thermal) {
            this.holding = holding;
            this.why = why;
            this.thermal = thermal;
        }

        /** What the setup screen and the notification say: plain words, the reason and the status Android reports. */
        String note() {
            if (!holding) {
                return null;
            }
            if (why == Why.BATTERY) {
                return Texts.get(R.string.hold_rule_battery_note);
            }
            return Texts.get(R.string.hold_rule_hot_note, thermalName(thermal), switchHint());
        }

        /** The same for the app's log. */
        String log() {
            return why == Why.BATTERY ? "the battery is low" : "the phone is hot, thermal " + thermal + " (" + thermalName(thermal) + ")";
        }
    }

    /** The settings row that switches the wait for heat off (MainActivity), and what a hold for heat says about it. */
    static String switchLabel() {
        return Texts.get(R.string.settings_heat_wait_title);
    }

    static String switchHint() {
        return Texts.get(R.string.hold_rule_switch_hint, switchLabel());
    }

    /**
     * The status a rule decides on. With the wait for heat switched off (@heatWait false), severe and everything
     * hotter count as moderate: nothing holds for heat, and a hold that is on ends at the next look. What is cooler
     * stays as it is.
     */
    static int seen(int thermal, boolean heatWait) {
        return heatWait || thermal < SEVERE ? thermal : SEVERE - 1;
    }

    private final boolean bounded;
    private boolean heat;           // holding for heat now (a run window of a bounded hold is not holding)
    private boolean window;         // inside a bounded hold's run window
    private long since;             // when the current heat hold, or run window, began
    private long releasedAt = -MIN_RUN_MS;

    /** @bounded true: severe holds at most SEVERE_HOLD_MS at a time (every setup rule since 0.1.7); false: until moderate. */
    HoldRule(boolean bounded) {
        this.bounded = bounded;
    }

    /** @thermal Android's status, @lowBattery below 15 % off the charger, @nowMs any monotonic clock. */
    synchronized Hold decide(int thermal, boolean lowBattery, long nowMs) {
        if (thermal >= CRITICAL) {
            if (!heat) {
                heat = true;
                since = nowMs;
            }
            window = false;
        } else if (thermal >= SEVERE) {
            if (heat) {
                if (bounded && nowMs - since >= SEVERE_HOLD_MS) {
                    release(nowMs);
                    window = true;
                }
            } else if (window) {
                if (nowMs - since >= SEVERE_RUN_MS) {
                    window = false;
                    heat = true;
                    since = nowMs;
                }
            } else if (nowMs - releasedAt >= MIN_RUN_MS) {
                heat = true;
                since = nowMs;
            }
        } else {
            // moderate or cooler: nothing to wait for
            if (heat) {
                release(nowMs);
            }
            window = false;
        }
        if (heat) {
            return new Hold(true, Why.HOT, thermal);
        }
        if (lowBattery) {
            return new Hold(true, Why.BATTERY, thermal);
        }
        return new Hold(false, Why.NONE, thermal);
    }

    private void release(long nowMs) {
        heat = false;
        releasedAt = nowMs;
        since = nowMs;
    }

    /** What a wait on a hold tells (the decrypt's: the screens and the log, as the held helper VM does). */
    interface Listener {
        /** The wait began, or its reason changed (heat to battery): the hold to say. */
        void held(Hold h);

        /** The wait is over (the phone cooled, the charger came, or the setup was stopped), after @heldMs. */
        void over(long heldMs);
    }

    static final long WAIT_STEP_MS = 5000;

    /**
     * Waits while @now says hold and @stop is false, @sleep(WAIT_STEP_MS) between looks (a decrypt between its
     * clusters, which has no VM to stop). The listener hears why (Hold.note) as soon as the wait begins, so the
     * screen does not stay on "Decrypting ...: 0.3 GB" for a phone that sits at severe heat (A#258), and hears that
     * it is over. A phone that is not held costs nothing and tells nothing.
     */
    static void waitOut(java.util.function.Supplier<Hold> now, java.util.function.BooleanSupplier stop,
            java.util.function.LongConsumer sleep, java.util.function.LongSupplier clock, Listener l) {
        Hold h = now.get();
        if (!h.holding) {
            return;
        }
        long t0 = clock.getAsLong();
        Why said = null;
        try {
            while (h.holding && !stop.getAsBoolean()) {
                if (h.why != said) {
                    said = h.why;
                    l.held(h);
                }
                sleep.accept(WAIT_STEP_MS);
                h = now.get();
            }
        } finally {
            l.over(clock.getAsLong() - t0);
        }
    }

    /** Android's name for a thermal status. */
    static String thermalName(int t) {
        switch (t) {
            case 0: return "none";
            case 1: return "light";
            case 2: return "moderate";
            case 3: return "severe";
            case 4: return "critical";
            case 5: return "emergency";
            case 6: return "shutdown";
            default: return "unknown";
        }
    }
}
