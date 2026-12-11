package com.asoft.ios;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.TimeZone;

/**
 * What a record of the app's end says about HOW the process ended, beyond Android's reason (AppExit hands in the facts, no
 * Android in here: ExitEvidenceTest). Three cells: "process end" (the phone restarted, Android's framework restarted, or only the
 * app's process ended: from the kernel's boot id and zygote's pid, which the marker keeps), "exit info" (what the question to
 * Android answered, or that it threw: an empty list and a failed question read the same before) and "last sign of life" (the
 * marker's heartbeat). Only counts, pids, reasons and same/different are put in, nothing of the phone or its owner.
 */
final class ExitEvidence {
    private ExitEvidence() {}

    /** How often the heartbeat renews the marker, and how long the exit-info question waits before it is asked a second time. */
    static final long BEAT_MS = 5_000, RETRY_MS = 2_000;

    static boolean beatDue(long lastMs, long nowMs) {
        return nowMs - lastMs >= BEAT_MS || nowMs < lastMs;
    }

    // -- phone, framework or app

    enum Kind {
        /** a new boot id (or, where there is none to read, a marker older than this boot) */
        PHONE_RESTARTED,
        /** the same boot and a new zygote: Android's framework (system_server, zygote) was restarted, which ends every app */
        FRAMEWORK_RESTARTED,
        /** the same boot and the same zygote: the app's process alone ended */
        APP_ONLY,
        /** nothing to tell it by */
        UNKNOWN
    }

    /**
     * @oldBoot, @newBoot: the boot ids (null: unreadable); @oldZygote, @newZygote: the parent pids (0 or less: unknown);
     * @clockSaysRestarted: the old marker was saved before this boot by the clock, which is only looked at without two boot ids.
     */
    static Kind kind(String oldBoot, String newBoot, int oldZygote, int newZygote, boolean clockSaysRestarted) {
        if (oldBoot != null && newBoot != null) {
            if (!oldBoot.equals(newBoot)) {
                return Kind.PHONE_RESTARTED;
            }
        } else if (clockSaysRestarted) {
            return Kind.PHONE_RESTARTED;
        }
        if (oldZygote > 0 && newZygote > 0) {
            return oldZygote == newZygote ? Kind.APP_ONLY : Kind.FRAMEWORK_RESTARTED;
        }
        return Kind.UNKNOWN;
    }

    /** The "process end" cell. */
    static String processEnd(String oldBoot, String newBoot, int oldZygote, int newZygote, boolean clockSaysRestarted) {
        Kind k = kind(oldBoot, newBoot, oldZygote, newZygote, clockSaysRestarted);
        boolean ids = oldBoot != null && newBoot != null;
        String boot = ids ? (k == Kind.PHONE_RESTARTED ? "boot id: different" : "boot id: same")
                : (k == Kind.PHONE_RESTARTED ? "no boot id to read, the marker is older than this boot" : "no boot id to read, the clock says the phone did not restart");
        String zy = oldZygote > 0 && newZygote > 0 ? "zygote pid: " + (oldZygote == newZygote ? "same (" + newZygote + ")" : oldZygote + " -> " + newZygote)
                : "zygote pid: not known";
        switch (k) {
            case PHONE_RESTARTED:
                return "the phone restarted (" + boot + ")";
            case FRAMEWORK_RESTARTED:
                return "Android's framework restarted, the phone did not (" + boot + "; " + zy + ")";
            case APP_ONLY:
                return "only the app's process ended: the phone and Android's framework kept running (" + boot + "; " + zy + ")";
            default:
                return "not known whether the phone or Android's framework restarted (" + boot + "; " + zy + ")";
        }
    }

    // -- what Android answered

    /** What the question to Android came back with: the entries (newest first), or what it threw; asked twice or once. */
    static final class Lookup {
        List<AppExit.Exit> exits = new ArrayList<>();
        /** the exception's class and message; null when the question was answered */
        String problem;
        boolean asked2;
    }

    interface Source {
        List<AppExit.Exit> read();
    }

    interface Pause {
        void pause(long ms);
    }

    private static boolean has(List<AppExit.Exit> l, int pid) {
        for (AppExit.Exit x : l) {
            if (x.pid == pid) {
                return true;
            }
        }
        return false;
    }

    private static String describe(RuntimeException e) {
        String m = e.getMessage();
        String s = e.getClass().getSimpleName() + (m == null || m.isEmpty() ? "" : ": " + m.replace('\n', ' ').replace('\r', ' '));
        return s.length() > 160 ? s.substring(0, 159) + "…" : s;
    }

    /**
     * Asks @source; when there is a process (@wantPid, 0 or less: none) whose end is looked for and the answer has no entry for it
     * (the list empty, or the question failed), once more after RETRY_MS (@pause), because the entry is written by Android a moment
     * after the process goes and the question of a process that starts at once can come too early. The last answer counts.
     */
    static Lookup lookup(Source source, int wantPid, Pause pause) {
        Lookup l = new Lookup();
        for (int round = 0; round < 2; round++) {
            try {
                l.exits = source.read();
                l.problem = null;
            } catch (RuntimeException e) {
                l.exits = new ArrayList<>();
                l.problem = describe(e);
            }
            if (wantPid <= 0 || has(l.exits, wantPid)) {
                break;
            }
            if (round == 0) {
                pause.pause(RETRY_MS);
                l.asked2 = true;
            }
        }
        return l;
    }

    /** What AppExit.check knows besides Android's answer: for ExitEvidence.cells and the record's app log. */
    static final class Extra {
        final Lookup look;
        /** HostedExitLine's line of an iOS 27 run's end (null: not an iOS 27 run) */
        final String hostedLine;
        final boolean clockSaysRestarted;
        final String newBoot;
        final int newZygote;

        Extra(Lookup look, String hostedLine, boolean clockSaysRestarted, String newBoot, int newZygote) {
            this.look = look;
            this.hostedLine = hostedLine;
            this.clockSaysRestarted = clockSaysRestarted;
            this.newBoot = newBoot;
            this.newZygote = newZygote;
        }
    }

    private static final int NEWEST = 3;

    /** The "exit info" cell: "12 entries, none for pid 4821 (asked twice); newest: pid 4400 OTHER (13) at 03:10:12, ...". */
    static String exitInfo(Lookup l, int sdk, int oldPid, TimeZone tz) {
        if (sdk < 30) {
            return "Android " + sdk + " keeps none";
        }
        String twice = l.asked2 ? ", asked twice, " + RETRY_MS / 1000 + " s apart" : "";
        if (l.problem != null) {
            return "the question threw " + l.problem + twice;
        }
        StringBuilder b = new StringBuilder();
        int n = l.exits.size();
        b.append(n).append(n == 1 ? " entry" : " entries");
        if (oldPid > 0) {
            b.append(has(l.exits, oldPid) ? ", pid " + oldPid + " is one of them" : ", none for pid " + oldPid);
        }
        b.append(twice);
        SimpleDateFormat f = new SimpleDateFormat("HH:mm:ss", Locale.ROOT);
        f.setTimeZone(tz);
        String sep = "; newest: ";
        for (int i = 0; i < Math.min(NEWEST, n); i++) {
            AppExit.Exit x = l.exits.get(i);
            b.append(sep).append("pid ").append(x.pid).append(' ').append(CrashText.exitName(x.reason)).append(" at ").append(f.format(new Date(x.time)));
            sep = ", ";
        }
        return b.toString();
    }

    // -- the heartbeat

    private static long number(String s) {
        try {
            return s == null ? -1 : Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * The "last sign of life" cell from the old marker @old (its "alive", "alive.up" and the run's "since", @sinceKey is the
     * run's key + ".since") and @nowMs, when the new process began: "4 s after the run began (app clock 7098.4 s), 52 s before this
     * process started". Null when the old process left no beat.
     */
    static String lastAlive(Properties old, String sinceKey, long nowMs) {
        long alive = number(old.getProperty("alive")), up = number(old.getProperty("alive.up")), since = number(old.getProperty(sinceKey));
        if (alive <= 0) {
            return null;
        }
        StringBuilder b = new StringBuilder();
        if (since > 0 && alive >= since) {
            b.append((alive - since) / 1000).append(" s after the run began");
        } else {
            b.append("time of the run's start not known");
        }
        if (up > 0) {
            b.append(" (app clock ").append(String.format(Locale.ROOT, "%.1f", up / 1000.0)).append(" s, the clock of xnuhost's log)");
        }
        if (nowMs >= alive) {
            b.append(", ").append((nowMs - alive) / 1000).append(" s before this process started");
        }
        return b.toString();
    }

    /** The cells above in the order a record shows them (AppExit.record puts them after "ended"). */
    static LinkedHashMap<String, String> cells(Properties old, Extra e, int sdk, int oldPid, long nowMs, TimeZone tz) {
        LinkedHashMap<String, String> h = new LinkedHashMap<>();
        if (old != null) {
            int oldZ = (int) number(old.getProperty("ppid"));
            h.put("process end", processEnd(old.getProperty("boot"), e.newBoot, oldZ, e.newZygote, e.clockSaysRestarted));
        }
        h.put("exit info", exitInfo(e.look, sdk, oldPid, tz));
        if (old != null) {
            String sinceKey = AppExit.HOSTED + ".since";
            for (String w : new String[] {AppExit.HOSTED, AppExit.GUEST, AppExit.SETUP, AppExit.IMPORT}) {
                if (old.getProperty(w) != null) {
                    sinceKey = w + ".since";
                    break;
                }
            }
            String a = lastAlive(old, sinceKey, nowMs);
            if (a != null) {
                h.put("last sign of life", a);
            }
        }
        return h;
    }
}
