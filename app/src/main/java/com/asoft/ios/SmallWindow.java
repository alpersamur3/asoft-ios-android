package com.asoft.ios;

/**
 * The small window: Android's picture-in-picture for the screens of the running systems (HostedScreenActivity for
 * iOS 27 and macOS, ScreenActivity for iOS 26, iOS 16 and watchOS) and for the setup page while a setup runs (SetupActivity).
 * Leaving such a screen (Home, another app from Recents) keeps it on the display as a small window instead of
 * hiding it.
 *
 * Why: Android gives an app with a window on the display all the cores at full clock, and an app with none, even one
 * with a foreground service and its notification, four of the eight at a capped clock. Measured on the S25 Ultra
 * (One UI 9, 2026-11-23) with iOS 27: its start reached the first picture in 41.0 s in the small window and 41.8 s on
 * top, against 310.9 s behind. The rule is Android's and is about the app's processes, whatever they run. With the
 * phone's display off the window changes nothing.
 *
 * The window only shows: Android sends no touches into a picture-in-picture window. The pure parts are here, so
 * they are unit-tested (SmallWindowTest).
 */
final class SmallWindow {
    private SmallWindow() {}

    /** What a hosted system's cover says: it is starting, or its display is off. */
    static final int COVER_STARTING = 1, COVER_OFF = 2;

    /**
     * Android refuses a window narrower than 1:2.39 or wider than 2.39:1 (an IllegalArgumentException); kept a step
     * inside both ends, so a float's rounding never lands outside.
     */
    private static final int MIN_NUM = 21, MIN_DEN = 50, MAX_NUM = 119, MAX_DEN = 50;

    /**
     * The window's shape for a picture of @width x @height pixels, as {numerator, denominator} of width : height: the
     * picture's own where Android takes it (960 x 2080 and 1440 x 3120 are 6:13), else the nearest shape it takes. A
     * picture without a size gives the S25 Ultra's 6:13.
     */
    static int[] aspect(int width, int height) {
        if (width <= 0 || height <= 0) {
            return new int[] {6, 13};
        }
        if ((long) width * MIN_DEN < (long) height * MIN_NUM) {
            return new int[] {MIN_NUM, MIN_DEN};
        }
        if ((long) width * MAX_DEN > (long) height * MAX_NUM) {
            return new int[] {MAX_NUM, MAX_DEN};
        }
        int g = gcd(width, height);
        return new int[] {width / g, height / g};
    }

    private static int gcd(int a, int b) {
        while (b != 0) {
            int t = a % b;
            a = b;
            b = t;
        }
        return a;
    }

    /**
     * Whether leaving the screen makes the small window: the setting is on, the phone has picture-in-picture and
     * something runs behind the screen (a system, a setup). (A pinned app is not left at all, so the pin needs no word here.)
     */
    static boolean wanted(boolean setting, boolean phoneHasIt, boolean runs) {
        return setting && phoneHasIt && runs;
    }

    /**
     * iOS 27's cover for its display being off. The full screen's cover says how to wake iOS; the small window takes no
     * touches and is about a third as wide, so it says the state alone, in one short line each. (The start has no cover
     * text: the boot screen, BootView, is there until iOS's first picture.)
     */
    static String coverText(int cover, boolean small) {
        return coverText(cover, small, HostedSystem.IOS27);
    }

    /**
     * The cover of the system that runs, in the same two shapes. iOS 27's start has no cover text (its boot screen is there);
     * macOS says that it is starting, with no time promised: the time a start takes has not been measured for it.
     */
    static String coverText(int cover, boolean small, HostedSystem s) {
        HostedSystem sys = s == null ? HostedSystem.IOS27 : s;
        if (cover == COVER_OFF) {
            return Texts.get(small ? R.string.small_window_cover_off_small : R.string.small_window_cover_off_full, sys.shortName);
        }
        if (!sys.ios27()) {
            return Texts.get(small ? R.string.small_window_cover_starting_small : R.string.small_window_cover_starting_full, sys.name);
        }
        return "";
    }

    /** What the cover says right after a tap or the side button woke the system's display. */
    static String wakingText(HostedSystem s) {
        return Texts.get(R.string.small_window_waking_status, (s == null ? HostedSystem.IOS27 : s).shortName);
    }

    /** A cover's text size (sp) in the small window (about 135 dp wide on the S25 Ultra) for one of @full sp on the full screen. */
    static float textSize(boolean small, float full) {
        return small ? 9f : full;
    }

    /**
     * A cover's hint line under its title ("tap to wake", "12 s"): the small window takes no touches, so a hint that
     * asks for one is left out there ("" then).
     */
    static String hint(boolean small, String hint) {
        return small && hint != null && hint.startsWith("tap") ? "" : hint == null ? "" : hint;
    }

    /**
     * Whether the window holds the phone's display on. The full screen always does (as before). The small window does
     * while the system's own display is on or it is starting, so a start or a download in it keeps its speed; once the
     * system has turned its display off, the phone may sleep by its own timer.
     */
    static boolean keepsDisplayOn(boolean small, boolean guestDisplayOff) {
        return !small || !guestDisplayOff;
    }

    /**
     * The window's brightness override. iOS 27's brightness slider sets the phone's brightness while iOS fills the
     * screen; a small window over another app must not dim that app, so it asks for none (a negative value).
     */
    static float brightness(boolean small, float wanted) {
        return small ? -1f : wanted;
    }

    /** "On" / "Off". */
    static String label(boolean on) {
        return Texts.get(on ? R.string.settings_toggle_on : R.string.settings_toggle_off);
    }

    /** The line in a system's menu. */
    static String menuItem(boolean on) {
        return Texts.get(R.string.small_window_menu_item, label(on));
    }

    /** The sheet of a system's setting; @name is "iOS 27", "iOS 26", "iOS 16" or "watchOS". */
    static String explain(String name) {
        return Texts.get(R.string.small_window_explain_body, name);
    }

    /** Said once per system, the first time its small window appears. */
    static String firstTimeToast(String name) {
        return Texts.get(R.string.small_window_first_time_toast, name);
    }

    // -- the setup page

    /** The sheet of the setup's setting. */
    static String setupExplain() {
        return Texts.get(R.string.small_window_setup_explain_body, Texts.get(R.string.settings_keep_screen_title));
    }

    /**
     * The small window's second line under the setup's title: what the run is doing, in a few words. @progress is the
     * page's own "step 3 of 12, 42%" (null or empty when there is none); @pct the step's percent (below 0: none).
     */
    static String setupDetail(boolean running, boolean finished, String error, boolean paused, boolean held,
            boolean waitingForWifi, boolean waitingForNetwork, String progress, int pct) {
        if (error != null) {
            return Texts.get(R.string.small_window_setup_stopped_status);
        }
        if (!running) {
            return Texts.get(finished ? R.string.small_window_setup_done_status : R.string.small_window_setup_not_running_status);
        }
        if (waitingForWifi) {
            return Texts.get(R.string.small_window_setup_waiting_wifi_status);
        }
        if (waitingForNetwork) {
            return Texts.get(R.string.small_window_setup_waiting_network_status);
        }
        if (paused) {
            return Texts.get(R.string.small_window_setup_paused_status);
        }
        if (held) {
            return Texts.get(R.string.small_window_setup_held_status);
        }
        if (progress != null && !progress.isEmpty()) {
            return progress;
        }
        return pct >= 0 ? Texts.get(R.string.controller_percent_value, pct) : Texts.get(R.string.small_window_setup_working_status);
    }
}
