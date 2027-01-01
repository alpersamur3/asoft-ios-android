package com.asoft.ios;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.List;
import java.util.Locale;

/**
 * The first-run screen's checks, one row each, on a thread of their own. The screen draws the rows as they come; what it
 * recommends is OnboardingPick's, decided from the facts this class collects. Every check is one the app already has:
 * <ul>
 * <li>Chip and Memory: WorksReport.soc (the SoC the tested-phones list is keyed by) and HostedDevice.ramBytes.</li>
 * <li>iOS 27 test: HostedDevice.check, the gate with the engine's own self-test, and only where the panel is in this
 * build (HostedDevice.panelShown). The same row looks for root, cheaply and without a prompt: RootDetect.look only
 * checks for an su file and a root manager app, it never runs su, so nothing here asks for root (no RootedGrant, no
 * RootedShell). It also asks whether this phone model has a rooted port (RootedDevice.fits). Both only matter
 * together, since most phones with a port are not rooted. A hidden root is not seen; the first Start asks anyway.</li>
 * <li>Tested phones: the list the app keeps (files/devices.json, WorksReport). A list older than a day, or none, is
 * fetched on its own thread from the start and waited for a few seconds only; offline the screen goes on without it.</li>
 * </ul>
 * Nothing here touches the main thread but the posting of the answers. A row that cannot be read says so in its value
 * and does not stop the others. {@link #cancel} stops the reporting and the checks that follow.
 */
final class OnboardingProbe {
    static final int ROWS = 4;
    static final int CHECKING = 0, OK = 1, CAUTION = 2, NEUTRAL = 3;

    /** Always called on the main thread. */
    interface Listener {
        void row(int index, String label, String value, int state);

        void done(OnboardingPick.Pick pick);
    }

    private static final int[] LABEL_IDS = {
        R.string.onboarding_probe_chip_label,
        R.string.onboarding_probe_memory_label,
        R.string.onboarding_probe_ios27_label,
        R.string.rooted_warn_tested_title,
    };
    /** A row that settles at once stays on "checking" at least this long, so that the screen can show it. */
    private static final long MIN_ROW_MS = 450;
    /** How long the list's fetch is waited for; a slow network goes on without it. */
    private static final long LIST_WAIT_MS = 6000;

    private final Activity activity;
    private final Context app;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled;
    private volatile boolean started;

    OnboardingProbe(Activity a, Listener l) {
        activity = a;
        app = a.getApplicationContext();
        listener = l;
    }

    static String label(Context c, int index) {
        return c.getString(LABEL_IDS[index]);
    }

    void start() {
        if (started) {
            return;
        }
        started = true;
        Thread t = new Thread(this::run, "onboarding-probe");
        t.setDaemon(true);
        t.start();
    }

    void cancel() {
        cancelled = true;
    }

    // -- the run

    private void post(int index, String value, int state) {
        final String rowLabel = label(app, index);
        main.post(() -> {
            if (!cancelled) {
                listener.row(index, rowLabel, value, state);
            }
        });
    }

    private void run() {
        OnboardingPick.Facts f = new OnboardingPick.Facts();
        f.notArm = HostArch.notArm(Build.SUPPORTED_ABIS);
        f.model = Build.MODEL == null ? "" : Build.MODEL;
        // the list's fetch goes beside the other checks; it is only waited for at its row
        Thread fetch = new Thread(() -> WorksReport.fetchList(app, UpdateCheck.version(app)), "onboarding-list");
        fetch.setDaemon(true);
        fetch.start();
        String soc = "";
        try {
            soc = chip(f);
            memory(f);
            hosted(f);
        } catch (RuntimeException e) {
            AppLog.note(app, "onboarding: a check failed: " + e);
        }
        if (cancelled) {
            return;
        }
        tested(f, soc, fetch);
        if (cancelled) {
            return;
        }
        OnboardingPick.Pick pick;
        try {
            pick = OnboardingPick.decide(f);
        } catch (RuntimeException e) {
            AppLog.note(app, "onboarding: no pick: " + e);
            pick = new OnboardingPick.Pick();
        }
        OnboardingPick.Pick answer = pick;
        AppLog.note(app, "onboarding: picks " + (answer.guest.isEmpty() ? "nothing" : answer.guest));
        main.post(() -> {
            if (!cancelled) {
                listener.done(answer);
            }
        });
    }

    /** Reports @index as checking and returns when it was, for {@link #settle}. */
    private long begin(int index) {
        post(index, "", CHECKING);
        return System.nanoTime();
    }

    private void settle(long since) {
        long left = MIN_ROW_MS - (System.nanoTime() - since) / 1_000_000L;
        if (left > 0) {
            try {
                Thread.sleep(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private String chip(OnboardingPick.Facts f) {
        long t = begin(0);
        String soc = WorksReport.soc();
        int cores = Runtime.getRuntime().availableProcessors();
        settle(t);
        String text = soc.isEmpty() ? app.getResources().getQuantityString(R.plurals.onboarding_probe_cores_value, cores, cores)
                : app.getResources().getQuantityString(R.plurals.onboarding_probe_soc_cores_value, cores, soc, cores);
        post(0, text, soc.isEmpty() ? NEUTRAL : OK);
        return soc;
    }

    private void memory(OnboardingPick.Facts f) {
        long t = begin(1);
        f.ramBytes = HostedDevice.ramBytes(app);
        settle(t);
        post(1, app.getString(R.string.onboarding_probe_ram_gb_value, String.format(Locale.ROOT, "%.1f", f.ramBytes / 1e9)),
                f.ramBytes <= 0 || !HostedRam.fitsAny(HostedSystem.IOS27, f.ramBytes) ? CAUTION : OK);
    }

    private void hosted(OnboardingPick.Facts f) {
        long t = begin(2);
        f.hostedPanel = HostedDevice.panelShown(app);
        if (!f.hostedPanel) {
            settle(t);
            post(2, app.getString(R.string.onboarding_probe_not_in_build_status), NEUTRAL);
            return;
        }
        // the rooted mode is started from this panel, so it is in every build that has the panel
        f.rootedInBuild = true;
        f.rootSeen = RootDetect.look(app).any();
        f.rootedPort = RootedDevice.fitsRealPort(RootedDevice.here());
        HostedGate.Verdict v = HostedDevice.check(app);
        f.hostedRan = true;
        f.hostedOk = v.ok();
        f.hostedReasons.addAll(v.reasons);
        f.hostedNote = v.note == null ? "" : v.note;
        f.freeBytes = app.getFilesDir().getUsableSpace();
        f.hostedNeed = setupNeed(HostedSystem.IOS27);
        f.hostedDownload = downloadWords(HostedSystem.IOS27);
        others(f);
        settle(t);
        if (!v.ok()) {
            if (f.rootSeen && f.rootedPort) {
                post(2, app.getString(R.string.onboarding_probe_fits_root_status), OK);
            } else {
                post(2, app.getString(R.string.onboarding_probe_does_not_fit_status), NEUTRAL);
            }
        } else {
            post(2, app.getString(f.hostedNote.isEmpty() ? R.string.onboarding_probe_fits_status
                    : R.string.onboarding_probe_fits_untried_status), f.hostedNote.isEmpty() ? OK : CAUTION);
        }
    }

    /** The same gate for macOS, iOS 16 and watchOS, and for the experiments (its facts are the phone's: the engine's self-test is kept, so this is quick). */
    private void others(OnboardingPick.Facts f) {
        HostedSystem[] systems = {HostedSystem.MACOS, HostedSystem.IOS16, HostedSystem.WATCHOS};
        for (int i = 0; i < systems.length; i++) {
            f.others.add(other(systems[i], OnboardingPick.SYSTEMS[i + 1][0], OnboardingPick.SYSTEMS[i + 1][1]));
        }
        for (String[] s : OnboardingPick.EXPERIMENTS) {
            f.others.add(other(Onboarding.systemOf(s[1]), s[0], s[1]));
        }
        f.folds = PhoneFold.book(app);
    }

    private OnboardingPick.Other other(HostedSystem s, String name, String guest) {
        OnboardingPick.Other o = new OnboardingPick.Other(name, guest);
        try {
            o.inBuild = HostedDevice.carried(app) && PhoneSetupHosted.hasPlan(app, s);
            if (o.inBuild) {
                HostedGate.Verdict v = HostedDevice.check(app, s);
                o.ran = true;
                o.ok = v.ok();
                o.reasons.addAll(v.reasons);
                o.note = v.note == null ? "" : v.note;
                o.need = setupNeed(s);
                o.download = downloadWords(s);
            }
        } catch (RuntimeException e) {
            AppLog.note(app, "onboarding: the check of " + s.name + " failed: " + e);
        }
        return o;
    }

    /** What the setup of @s needs free, as its own screen computes it (-1: not known). */
    private long setupNeed(HostedSystem s) {
        try {
            return PhoneSetupHosted.needBytes(app, s);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** The setup's download and time in the words its own section uses ("" when its plan cannot be read). */
    private String downloadWords(HostedSystem s) {
        try {
            return HostedSetupWords.downloadLine(s, s.ios27() ? null : PhoneSetupHosted.plan(app, s));
        } catch (java.io.IOException | RuntimeException e) {
            return "";
        }
    }

    private void tested(OnboardingPick.Facts f, String soc, Thread fetch) {
        long t = begin(3);
        try {
            fetch.join(LIST_WAIT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        List<TestedPhones.Entry> list = WorksReport.keptList(app);
        f.listKnown = list != null;
        settle(t);
        if (list == null) {
            post(3, app.getString(R.string.onboarding_probe_offline_status), NEUTRAL);
            return;
        }
        // the SoC alone keys iOS 27
        f.row27 = TestedPhones.find(list, soc, "", TestedPhones.IOS27);
        boolean any = f.row27 != null;
        post(3, app.getString(any ? R.string.onboarding_probe_listed_status : R.string.onboarding_probe_unlisted_status), any ? OK : NEUTRAL);
    }
}
