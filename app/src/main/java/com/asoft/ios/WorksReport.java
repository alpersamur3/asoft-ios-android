package com.asoft.ios;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

/**
 * The "works" report: once a system has run on this phone for a while its menu has "Send a works report" (row), which opens a
 * dialog that shows what a prefilled GitHub issue would say, for the project's list of tested phones (devices.json,
 * TestedPhones). Every system has it, and macOS in the rooted mode keeps a run of its own beside macOS inside the app. The decision is WorksOffer, the text WorksText; this class keeps the files
 * and preferences and holds what needs Android.
 *
 * Kept: files/devices.json (the last fetched list) and files/works/GUEST.json (the guest's good run, WorksRun)
 * with the preferences file "works": listAt (when the list was fetched), dismissed.GUEST / opened.GUEST (the app
 * version the user said "Not now" or opened the report on), setup.ios16 / setup.a26 / setup.hosted27 (SetupTimes of
 * the last finished setup). The list is fetched with the update check (UpdateCheck.check), at most once a day, and only while the
 * update check is on. Nothing is sent by the app: the issue is the user's to read and submit.
 */
final class WorksReport {
    private WorksReport() {}

    private static final String PREFS = "works";
    private static final long FETCH_EVERY_MS = 24 * 3600_000L;
    /** A debug build's stand-in for the fetched list (files/works-test-devices.json), for trying the offer without the repository. */
    private static final String TEST_LIST = "works-test-devices.json";
    private static final int MAX_LIST = 1 << 20;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The key of @os: a hosted system's number (HostedCrash.osOf) or a QEMU guest's of 0.1.x (GuestOs). */
    static String guestKey(int os) {
        for (HostedSystem s : HostedSystem.ALL) {
            if (HostedCrash.osOf(s) == os) {
                return guestKey(s);
            }
        }
        return os == GuestOs.WATCH ? TestedPhones.WATCH : os == GuestOs.IOS26 ? TestedPhones.IOS26 : TestedPhones.IOS16;
    }

    /** The key of @s's run inside the app. */
    static String guestKey(HostedSystem s) {
        return s.mac() ? TestedPhones.MACOS : s.watch() ? TestedPhones.WATCH : s.ios16() ? TestedPhones.IOS16
                : s.ios7() ? TestedPhones.IOS7 : s.duo() ? TestedPhones.DUO : s.vision() ? TestedPhones.VISIONOS : TestedPhones.IOS27;
    }

    /** The key of @s's rooted run: macOS has its own; iOS 27's two modes share one, and its report says which it was. */
    static String rootedKey(HostedSystem s) {
        return s.mac() ? TestedPhones.MACOS_ROOTED : guestKey(s);
    }

    /** Adds the works report's row to a system's menu for each of @guests with a good run of this app version (WorksOffer.menuEntry). */
    static void addRows(Activity a, List<HomeSystem.Row> rows, Runnable then, String... guests) {
        for (String guest : guests) {
            if (WorksOffer.menuEntry(run(a, guest), version(a))) {
                rows.add(HomeSystem.Row.of(WorksOffer.MENU_ITEM,
                        TestedPhones.MACOS_ROOTED.equals(guest) ? a.getString(R.string.works_report_rooted_mode_label) : "",
                        () -> show(a, guest, then)));
            }
        }
    }

    /** @os' bit in the offers (offered): 1 iOS 26, 2 iOS 16, 4 watchOS, 8 iOS 27. */
    static int bit(int os) {
        return os == GuestOs.IOS26 ? 1 : os == GuestOs.IOS16 ? 2 : os == HostedService.OS ? 8 : 4;
    }

    /** The app's version name; a good run belongs to it. */
    static String version(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    /** When this version of the app was installed (wall clock ms), 0 = not known. */
    private static long updatedAt(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    /** The phone's SoC: Build.SOC_MODEL (Android 12+), else Build.HARDWARE; "" when neither says. */
    static String soc() {
        String s = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : "";
        if (s == null || s.trim().isEmpty() || s.equalsIgnoreCase("unknown")) {
            s = Build.HARDWARE;
        }
        return s == null || s.equalsIgnoreCase("unknown") ? "" : s.trim();
    }

    /** The system a key's run was of. */
    private static HostedSystem system(String guest) {
        for (HostedSystem s : HostedSystem.ALL) {
            if (guestKey(s).equals(guest) || rootedKey(s).equals(guest)) {
                return s;
            }
        }
        return HostedSystem.IOS27;
    }

    // -- the list

    private static File listFile(Context c) {
        return new File(c.getFilesDir(), "devices.json");
    }

    /**
     * Fetches the list when the cached one is a day old, on the update check's thread (@version: its User-Agent).
     * A fetched file that is no list removes the cache: no list, no offer.
     */
    static void fetchList(Context c, String version) {
        long now = System.currentTimeMillis(), at = prefs(c).getLong("listAt", 0);
        String test = UpdateCheck.testFile(c, TEST_LIST);
        if (test == null && at > 0 && now >= at && now - at < FETCH_EVERY_MS) {
            return;
        }
        try {
            String json = test != null ? test : UpdateCheck.get(TestedPhones.URL, "text/plain", version, MAX_LIST);
            if (TestedPhones.parse(json) == null) {
                listFile(c).delete();
                prefs(c).edit().remove("listAt").apply();
                changed();
                AppLog.note(c, "tested phones: the list is not a list, none kept");
                return;
            }
            Files.write(listFile(c).toPath(), json.getBytes(StandardCharsets.UTF_8));
            prefs(c).edit().putLong("listAt", now).apply();
            changed();
            AppLog.note(c, "tested phones: list fetched (" + TestedPhones.parse(json).size() + " rows)");
        } catch (IOException | RuntimeException e) {
            AppLog.note(c, "tested phones: list not fetched: " + e);
        }
    }

    /** The kept list, null when there is none (the first-run screen reads it: OnboardingProbe). */
    static List<TestedPhones.Entry> keptList(Context c) {
        return list(c);
    }

    /** When the kept list was fetched (wall clock ms), 0 = never. */
    static long listFetchedAt(Context c) {
        return prefs(c).getLong("listAt", 0);
    }

    private static List<TestedPhones.Entry> list(Context c) {
        try {
            return TestedPhones.parse(new String(Files.readAllBytes(listFile(c).toPath()), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
    }

    // -- the run

    private static File runFile(Context c, String guest) {
        File d = new File(c.getFilesDir(), "works");
        d.mkdirs();
        return new File(d, guest + ".json");
    }

    static synchronized WorksRun run(Context c, String guest) {
        try {
            return WorksRun.fromJson(new String(Files.readAllBytes(runFile(c, guest).toPath()), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * HostedService's line of a run of @sys (WorksRun.hosted): kept once the system has drawn its first picture (@firstFrameS after
     * xnuhost's start) and the run has lived GOOD_ALIVE_S, and updated after that.
     */
    static synchronized void keepHosted(Context c, HostedSystem sys, int firstFrameS, int aliveS, int ramMiB, String screen, int thermalMax,
            long lowestAvailMb, String limit, HostedReportFacts.Facts facts) {
        String app = version(c);
        WorksRun r = WorksRun.hosted(app, firstFrameS, aliveS, ramMiB, screen, thermalMax, lowestAvailMb, limit);
        if (r == null) {
            return;
        }
        String guest = guestKey(sys);
        r.of(guest).withReportFacts(facts);
        WorksRun old = run(c, guest);
        write(c, guest, r);
        if (old == null || !old.good(app)) {
            changed();
        }
    }

    /**
     * The numbers a rooted session left (RootedReturn.Run, from the return's broadcast or the status): kept as @sys's rooted
     * run (rootedKey, WorksRun.rooted) when they count, and not over a newer good run (WorksRun.rootedReplaces). A run that does not count
     * changes nothing.
     */
    static synchronized void keepRooted(Context c, HostedSystem sys, RootedReturn.Run run) {
        String app = version(c);
        WorksRun r = WorksRun.rooted(app, run);
        if (r == null) {
            return;
        }
        // the stage keeps the last session's numbers over an update of the app: a session from before it is not this version's
        if (run.end * 1000L < updatedAt(c)) {
            return;
        }
        String guest = rootedKey(sys);
        WorksRun old = run(c, guest);
        if (!WorksRun.rootedReplaces(old, runFile(c, guest).lastModified() / 1000, app, run.end)) {
            return;
        }
        write(c, guest, r.of(guest));
        if (old == null || !old.good(app)) {
            changed();
        }
    }

    private static void write(Context c, String guest, WorksRun r) {
        File f = runFile(c, guest), tmp = new File(f.getPath() + ".tmp");
        try {
            Files.write(tmp.toPath(), r.toJson().getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(f)) {
                tmp.delete();
            }
        } catch (IOException e) {
            tmp.delete();
        }
    }

    /** A record of a crash was written for @os' run (CrashReport.capture): its kept run no longer counts. */
    static synchronized void crashed(Context c, int os) {
        String guest = guestKey(os);
        WorksRun r = run(c, guest);
        if (r != null && !r.crashed) {
            r.crashed = true;
            write(c, guest, r);
            changed();
        }
    }

    // -- the setup

    /** A setup run of @target ("ios16", "a26": iOS 26 / watchOS, or "hosted27": iOS 27's image set) finished: what it took. */
    static void setupDone(Context c, String target, SetupTimes t) {
        prefs(c).edit().putString(setupKey(target), t.toJson()).apply();
    }

    /** The preference that keeps the last finished setup's times of @target: "setup.ios16", "setup.a26" or "setup.hosted27". */
    static String setupKey(String target) {
        HostedSystem h = SetupService.hostedTarget(target);
        return h != null ? "setup." + h.id : "a26".equals(target) ? "setup.a26" : "setup.ios16";
    }

    // -- the offer

    /** Which guests the home screen offers the report for now (bit(os)); set by refresh. */
    private static volatile int offered;

    static boolean offered(int os) {
        return (offered & bit(os)) != 0;
    }

    /** The offers are worked out at most this often, and at once after changed(). */
    private static final long WORK_OUT_EVERY_MS = 60_000L;
    private static final Object WORK = new Object();
    /** Something that decides the offers changed (the list, a run file, "Not now", "Open on GitHub"). */
    private static volatile boolean dirty = true;
    private static long workedAt;           // SystemClock.elapsedRealtime() of the last working out, 0 = never; under WORK

    /** Something that decides the offers changed: the next refresh works them out again. */
    private static void changed() {
        dirty = true;
    }

    /**
     * The four offers: the list is parsed once, the run files read once, and the GPU check's log (GpuCheck.last
     * rebuilds its whole report) read once, and only when iOS 26 or the watch could be offered at all: a list is
     * there and one of their runs is good (iOS 16's and iOS 27's keys are the SoC alone, TestedPhones.gpuKey).
     */
    private static int workOut(Context c) {
        String app = version(c);
        SharedPreferences p = prefs(c);
        long listAt = p.getLong("listAt", 0), now = System.currentTimeMillis();
        List<TestedPhones.Entry> list = list(c);
        if (list == null) {
            return 0;
        }
        String soc = soc();
        int[] oses = {HostedService.OS};
        WorksRun[] runs = new WorksRun[oses.length];
        for (int i = 0; i < oses.length; i++) {
            runs[i] = run(c, guestKey(oses[i]));
        }
        String gpu = "";
        int m = 0;
        for (int i = 0; i < oses.length; i++) {
            String guest = guestKey(oses[i]);
            if (WorksOffer.offer(now, listAt, list, soc, TestedPhones.gpuKey(guest) ? gpu : "", guest, Build.MODEL, runs[i], app,
                    p.getString("dismissed." + guest, ""), p.getString("opened." + guest, ""))) {
                m |= bit(oses[i]);
            }
        }
        return m;
    }

    /**
     * Runs @then on the screen's thread with the offers up to date: worked out (file reads, off the UI thread) at
     * most once a minute and at once after changed(); in between @then runs at once with the kept result.
     */
    static void refresh(Activity a, Runnable then) {
        Context c = a.getApplicationContext();
        synchronized (WORK) {
            if (!dirty && workedAt != 0 && android.os.SystemClock.elapsedRealtime() - workedAt < WORK_OUT_EVERY_MS) {
                then.run();
                return;
            }
        }
        Thread t = new Thread(() -> {
            synchronized (WORK) {
                // cleared before reading, so a change while this works makes the next refresh work again
                dirty = false;
                try {
                    offered = workOut(c);
                } catch (RuntimeException e) {
                    offered = 0;
                    AppLog.note(c, "tested phones: offer not worked out: " + e);
                }
                workedAt = android.os.SystemClock.elapsedRealtime();
            }
            a.runOnUiThread(() -> {
                if (!a.isDestroyed()) {
                    then.run();
                }
            });
        }, "works-offer");
        t.setDaemon(true);
        t.start();
    }

    private static void mark(Context c, String key, String guest) {
        prefs(c).edit().putString(key + guest, version(c)).apply();
        if (TestedPhones.IOS27.equals(guest)) {
            offered &= ~bit(HostedService.OS);
        }
        changed();
    }

    /** The dialog of the menu row for @guest (TestedPhones key): what the issue would say, "Open on GitHub" or "Not now"; @then redraws the home screen. */
    static void show(Activity a, String guest, Runnable then) {
        Context c = a.getApplicationContext();
        new Thread(() -> {
            WorksRun r = run(c, guest);
            if (r == null) {
                return;
            }
            WorksText.In in = new WorksText.In();
            in.guest = guest;
            in.run = r;
            in.app = CrashReport.appVersion(c);
            in.android = Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")";
            ActivityManager am = c.getSystemService(ActivityManager.class);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            if (am != null) {
                am.getMemoryInfo(mi);
            }
            in.phoneRam = String.format(Locale.ROOT, "%.1f GB", mi.totalMem / 1e9);
            in.soc = soc();
            in.gpu = "";
            in.driver = "";
            in.counter = CounterFreq.text().replace("counter: ", "");
            in.setup = SetupTimes.fromJson(prefs(c).getString("setup." + system(guest).id, ""));
            // the facts the gate decides on: the kernel (its GPU driver) and the engine's own check (kept per app version and
            // engine: no new run of it here unless that changed)
            in.gpuFamily = HostedDevice.gpuFamily();
            in.kernel = HostedDevice.kernelRelease();
            HostedSelftest.Result st = HostedDevice.selftest(c);
            in.engineCheck = st == null ? "" : st.summary();
            String title = WorksText.title(WorksText.phoneName(Build.MANUFACTURER, Build.MODEL), in.soc, in.gpu, guest);
            final String marker = WorksText.marker(guest, r.mode, in.app);
            final java.util.List<String> facts = WorksText.facts(in);
            String body = WorksText.fit(CrashReport.REPO, title, facts, CrashReport.MAX_URL, ReportFrame.NONE.withMarker(marker));
            a.runOnUiThread(() -> {
                if (a.isDestroyed()) {
                    return;
                }
                new Ask(a)
                        .setTitle(a.getString(R.string.works_report_title))
                        .setMessage(a.getString(R.string.works_report_message, title, body))
                        .setPositiveButton(a.getString(R.string.works_report_open_github_button), (d, w) -> {
                            // a works report holds no error, and never says so: the box without that line
                            ReportAsk.ask(a, true, text -> {
                                mark(c, "opened.", guest);
                                AppLog.note(c, "tested phones: works report opened for " + guest);
                                ReportFrame frame = ReportFrame.of(text, null, marker);
                                String full = WorksText.fit(CrashReport.REPO, title, facts, CrashReport.MAX_URL, frame);
                                CrashReport.open(a, CrashText.issueUrl(CrashReport.REPO, title, full));
                                then.run();
                            });
                        })
                        .setNegativeButton(a.getString(R.string.home_not_now_button), (d, w) -> {
                            mark(c, "dismissed.", guest);
                            then.run();
                        })
                        .show();
            });
        }, "works-report").start();
    }
}
