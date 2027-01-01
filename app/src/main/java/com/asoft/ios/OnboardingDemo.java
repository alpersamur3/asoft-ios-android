package com.asoft.ios;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/**
 * A scripted check for looking at the first-run screen without the real checks: debug builds only (the activity takes
 * {@code adb shell am start -n com.asoft.ios/.OnboardingActivity --es demo strong|some|weak}). The times are made to show
 * what the real check does: one row slow enough for its part of the tree to wait, a caution in orange, a quick result.
 */
final class OnboardingDemo {
    private OnboardingDemo() {}

    /** Plays the script into {@code to} on the main thread; the returned Runnable stops it. */
    static Runnable play(Context c, String script, OnboardingProbe.Listener to) {
        Handler h = new Handler(Looper.getMainLooper());
        boolean strong = !"weak".equals(script);
        String[] value;
        int[] state;
        long[] begin, end;
        if (strong) {
            value = new String[] {"SM8750", "12 GB", "fits this phone", "iOS 27 is on the list"};
            state = new int[] {OnboardingProbe.OK, OnboardingProbe.OK, OnboardingProbe.OK, OnboardingProbe.OK};
            begin = new long[] {300, 1100, 1900, 3000};
            end = new long[] {900, 1700, 2900, 3600};
        } else {
            value = new String[] {"UMS9230E", "4 GB", "needs an Adreno GPU", "no report for this chip yet"};
            state = new int[] {OnboardingProbe.OK, OnboardingProbe.CAUTION, OnboardingProbe.CAUTION, OnboardingProbe.NEUTRAL};
            begin = new long[] {300, 1100, 1900, 3000};
            end = new long[] {900, 1700, 2900, 3600};
        }
        for (int i = 0; i < OnboardingProbe.ROWS; i++) {
            int row = i;
            String label = OnboardingProbe.label(c, row);
            h.postDelayed(() -> to.row(row, label, "checking", OnboardingProbe.CHECKING), begin[i]);
            h.postDelayed(() -> to.row(row, label, value[row], state[row]), end[i]);
        }
        h.postDelayed(() -> to.done(pick(script)), end[OnboardingProbe.ROWS - 1] + 100);
        return () -> h.removeCallbacksAndMessages(null);
    }

    private static OnboardingPick.Pick pick(String script) {
        boolean weak = "weak".equals(script), some = "some".equals(script);
        OnboardingPick.Pick p = new OnboardingPick.Pick();
        p.device = DeviceView.ISLAND;
        p.title = weak ? "iOS 27 does not fit this phone" : "iOS 27 fits this phone";
        p.guest = weak ? "" : TestedPhones.IOS27;
        String[] info = {"11.4 GB from Apple, about an hour", "17 GB from Apple, about an hour and a half", "5 GB from Apple, about half an hour",
                "2.6 GB from Apple, about half an hour"};
        for (int i = 0; i < OnboardingPick.SYSTEMS.length; i++) {
            String name = OnboardingPick.SYSTEMS[i][0];
            if (weak) {
                p.systems.add(new OnboardingPick.Row(name, false, "needs an Adreno GPU", name + ": needs an Adreno GPU; this phone has another.", ""));
            } else if (some && i == 1) {
                p.systems.add(new OnboardingPick.Row(name, false, "not enough room",
                        name + ": not enough free storage, 31.0 GB free and about 48.0 GB needed.", "", "31.0 GB free, about 48.0 GB needed"));
            } else {
                p.systems.add(new OnboardingPick.Row(name, true, "yes", "Not emulated: it runs on the phone's own chip.", OnboardingPick.SYSTEMS[i][1], info[i]));
            }
        }
        for (String[] s : OnboardingPick.EXPERIMENTS) {
            if ("fold".equals(script) && OnboardingPick.DUO.equals(s[1])) {
                continue;
            }
            boolean no = weak || some && OnboardingPick.VISION.equals(s[1]);
            p.golden.add(no ? new OnboardingPick.Row(s[0], false, "needs an Adreno GPU", s[0] + ": needs an Adreno GPU; this phone has another.", "")
                    : new OnboardingPick.Row(s[0], true, "yes", "Not emulated: it runs on the phone's own chip.", s[1], "12.5 GB from Apple, about an hour"));
        }
        if ("fold".equals(script)) {
            p.duo = new OnboardingPick.Row("iPhone Duo", true, "yes", "", OnboardingPick.DUO);
            p.duoDownload = "12.5 GB from Apple, about an hour";
        }
        return p;
    }
}
