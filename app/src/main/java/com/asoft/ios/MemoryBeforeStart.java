package com.asoft.ios;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * The memory sheet before a setup or a start on a phone short of memory (LowMemory.askBeforeStart decides): what
 * is free of the phone's RAM, what the start takes, the apps that hold the memory now, a one-tap am kill-all, and
 * Start. The phone's own adb shell does the kill (the Wireless debugging pairing); Android 13 and older also have
 * the app's killBackgroundProcesses.
 */
final class MemoryBeforeStart {
    private MemoryBeforeStart() {}

    static String gb(long b) {
        return String.format(Locale.ROOT, "%.1f GB", b / 1e9);
    }

    static String statsText(String what, long total, long avail, long need) {
        String s = "Free " + gb(avail) + " of " + gb(total) + "  ·  " + what + " takes about " + gb(need) + ".";
        return s + (avail < need
                ? "\nMemory is short: Android may close the app, and work that was not saved is lost."
                : "\nEnough for the start.");
    }

    /**
     * Swap in use from which the sheet says so: on a Nothing Phone (3a) Pro (12 GB, Android 17, 2026-12-11) 2.5 to 3.6 GB
     * sat in zram before iOS 27 starts, and the zram swap-in went on at about 9 MB/s while it ran.
     */
    static final long SWAP_NOTE_BYTES = 1_500_000_000L;

    /** SwapTotal minus SwapFree of /proc/meminfo's text @meminfo, in bytes; 0 when either is missing. */
    static long swapUsed(String meminfo) {
        long total = -1, free = -1;
        for (String line : meminfo == null ? new String[0] : meminfo.split("\n")) {
            String[] w = line.trim().split("\\s+");
            if (w.length >= 2 && (w[0].equals("SwapTotal:") || w[0].equals("SwapFree:"))) {
                try {
                    long kb = Long.parseLong(w[1]);
                    if (w[0].equals("SwapTotal:")) {
                        total = kb;
                    } else {
                        free = kb;
                    }
                } catch (NumberFormatException ignored) {
                    // a field that is not a number counts as missing
                }
            }
        }
        return total < 0 || free < 0 || free > total ? 0 : (total - free) * 1024;
    }

    /** {@link #swapUsed(String)} of this phone; 0 when /proc/meminfo cannot be read. */
    static long swapUsed() {
        try {
            return swapUsed(new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("/proc/meminfo")),
                    java.nio.charset.StandardCharsets.US_ASCII));
        } catch (java.io.IOException | RuntimeException e) {
            return 0;
        }
    }

    /**
     * The sheet's advice under the numbers ("" for none): the swap a restart of the phone empties (from
     * {@link #SWAP_NOTE_BYTES}), and for iOS 27 above its smallest memory the card's choice of less (HostedPrefs).
     */
    static String advice(String what, long swapUsed, int ios27RamMiB) {
        StringBuilder b = new StringBuilder();
        if (swapUsed >= SWAP_NOTE_BYTES) {
            b.append("\nAndroid holds ").append(gb(swapUsed)).append(" of other apps in swap; restarting the phone empties it.");
        }
        if ("iOS 27".equals(what) && ios27RamMiB > HostedPrefs.RAM_CHOICES_MIB[0]) {
            b.append("\nOr give iOS 27 less: ").append(HostedPrefs.RAM_CHOICES_MIB[0] / 1024)
                    .append(" GB in its card's menu (iOS 27's memory).");
        }
        return b.toString();
    }

    /** Shows the sheet; @go runs when Start is pressed (Battery.askOnce and the service's start follow it). */
    static void show(Activity a, String what, long need, Runnable go) {
        long total = Helper.phoneRam(a), avail = Helper.available(a), swap = swapUsed();
        AppLog.note(a, String.format(Locale.ROOT, "memory before %s: %.1f GB free of %.1f GB, takes about %.1f GB; %.1f GB in swap",
                what, avail / 1e9, total / 1e9, need / 1e9, swap / 1e9));
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(a, 20);
        box.setPadding(p, Ui.dp(a, 6), p, 0);
        TextView stats = Ui.text(a, box, statsText(what, total, avail, need), 15, Ui.TEXT);
        String advice = advice(what, swap, "iOS 27".equals(what) ? HostedPrefs.ramMiB(a) : 0);
        if (!advice.isEmpty()) {
            TextView tip = Ui.text(a, box, advice.substring(1), 13, Ui.DIM);
            tip.setPadding(0, Ui.dp(a, 8), 0, 0);
        }
        TextView summary = Ui.text(a, box, "", 12.5f, Ui.FAINT);
        summary.setPadding(0, Ui.dp(a, 8), 0, 0);
        TextView top = Ui.text(a, box, "Reading what holds the memory…", 12.5f, Ui.DIM);
        top.setPadding(0, Ui.dp(a, 12), 0, 0);
        TextView result = Ui.text(a, box, "", 13, Ui.DIM);
        result.setPadding(0, Ui.dp(a, 10), 0, 0);
        LinearLayout actions = new LinearLayout(a);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, Ui.dp(a, 14), 0, 0);
        TextView kill = Ui.capsule(a, "Kill background", true, null);
        actions.addView(kill);
        box.addView(actions);
        TextView note = Ui.text(a, box, "Kill background ends the other apps' cached processes; their notifications stay. "
                + "Android 14 and later do it through the Wireless debugging pairing; without one, Android 13 and "
                + "older still let this app end its own background processes.", 11.5f, Ui.FAINT);
        note.setPadding(0, Ui.dp(a, 10), 0, 0);
        AlertDialog dlg = new AlertDialog.Builder(a)
                .setTitle("Memory before " + what)
                .setView(box)
                .setPositiveButton("Start", (d, w) -> go.run())
                .setNegativeButton("Cancel", null)
                .create();
        kill.setOnClickListener(v -> free(a, what, need, total, stats, summary, top, result, kill));
        dlg.show();
        readInfo(a, top, summary);
    }

    private static void readInfo(Activity a, TextView top, TextView summary) {
        new Thread(() -> {
            MemoryCleaner.Info i = MemoryCleaner.info(a, 6, 30_000);
            a.runOnUiThread(() -> {
                if (!a.isDestroyed()) {
                    top.setText(i.top.isEmpty() ? "No process list came back." : i.top);
                    summary.setText(i.summary);
                }
            });
        }, "memory-top").start();
    }

    private static void free(Activity a, String what, long need, long total, TextView stats, TextView summary,
                             TextView top, TextView result, TextView kill) {
        kill.setEnabled(false);
        result.setTextColor(Ui.DIM);
        result.setText("Killing the other apps' background processes…");
        new Thread(() -> {
            try {
                long[] r = MemoryCleaner.freeNow(a, 30_000);
                long now = Helper.available(a);
                MemoryCleaner.Info i = MemoryCleaner.info(a, 6, 30_000);
                a.runOnUiThread(() -> {
                    if (a.isDestroyed()) {
                        return;
                    }
                    stats.setText(statsText(what, total, now, need));
                    result.setTextColor(r[1] > r[0] ? Ui.GREEN : Ui.ORANGE);
                    result.setText(String.format(Locale.ROOT, "Kill background: %d MB -> %d MB (freed %d MB)",
                            r[0], r[1], r[1] - r[0]));
                    top.setText(i.top.isEmpty() ? "No process list came back." : i.top);
                    summary.setText(i.summary);
                    kill.setEnabled(true);
                });
            } catch (java.io.IOException e) {
                a.runOnUiThread(() -> {
                    if (a.isDestroyed()) {
                        return;
                    }
                    result.setTextColor(Ui.RED);
                    result.setText("Could not free memory: " + e.getMessage());
                    kill.setEnabled(true);
                });
            }
        }, "memory-free").start();
    }
}
