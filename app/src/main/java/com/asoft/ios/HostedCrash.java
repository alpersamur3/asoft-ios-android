package com.asoft.ios;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The record of an iOS 27 run that ended without a stop the user or the app asked for (HostedService): the hosted XNU mode's
 * twin of CrashReport.capture, which reads a QEMU's stderr. Whether there is one, which of xnuhost's log lines go in, the cause
 * and the header, from what the service saw of the end and the phone's facts; CrashReport.captureHosted reads the files and
 * writes it as a guest record, so the Logs screen, the crash notice and the panel's "Report this crash" treat it as they treat
 * the other systems'. Pure (HostedCrashTest).
 *
 * xnuhost's log (out/xnuhost.log) ends with the engine's own words, "stopping: WHY (reason R, code C)" and "exit N" (main.c);
 * a guest kernel panic is the guest's console line "panic(cpu N caller 0x…): …" before them, and the engine's errors are its
 * level E lines ("[ 1234.567] xnuhost E drm2kgsl: …"). A SIGKILL leaves none of that: then the service's own words (Android's
 * child process limit or memory, HostedPhantom.killText) are the cause.
 */
final class HostedCrash {
    private HostedCrash() {}

    /** What the record calls iOS 27 and its start (every run is a boot: there are no quick saves). */
    static final String GUEST = "iOS 27", START = "a boot in the hosted mode (xnuhost)";
    /** What of xnuhost's log goes in: its last lines, and before them at most this many distinct notable ones. */
    static final int TAIL = 200, MAX_KEPT = 80;
    /** The heading over the notable lines from before the tail (CrashText.evidence). */
    static final String KIND = "xnuhost error/panic";

    /** What HostedService saw of a run's end. */
    static final class End {
        /** Render.endStatus; -1 = not known */
        int rawStatus = -1;
        /** the stop was asked for: Stop, the notification's button, or the room watch (which says so in its own notice) */
        boolean asked;
        /** the system destroyed the service while xnuhost ran, and the service sent it TERM (HostedService.onDestroy) */
        boolean serviceGone;
        /** how the run ended, as the panel's "Last run" line says it (HostedRun.exitText with the kill detail); "" = not said */
        String how = "";
        /** wall clock */
        long startedMs, endedMs;
        /** seconds from the spawn to xnuhost's "ready" (iOS drew its first picture); -1 = never */
        int firstFrameS = -1;
        int ramMiB;
        /** HostedPrefs.renderLabel */
        String screen = "";
        /** HostedPhantom.State's name at the start, and at the end (read only after a SIGKILL nobody asked for; else the start's) */
        String limitAtStart = "", limitAtEnd = "";
        /** the lowest MemAvailable sampled during the run, kB; -1 = none */
        long lowestAvailKb = -1;
    }

    /** The phone's and the app's facts, as the QEMU guests' records have them (CrashReport: appVersion, engine, phone ...). */
    static final class Phone {
        String app = "", engine = "", phone = "", phantom = "", memory = "", thermal = "";
        /** HostedExitLine's line about the app's process that ended during an iOS 27 run (AppExit.hostedExitLine); "" when none */
        String appExit = "";
    }

    /** A record is written for a run that ended without a stop asked for. */
    static boolean recorded(End e) {
        return !e.asked;
    }

    /** That end was a crash: anything but a clean exit (iOS shut itself down, exit 0), as CrashText.isCrash has it for QEMU. */
    static boolean crash(End e) {
        return !HostedRun.cleanExit(e.rawStatus);
    }

    /**
     * drm2kgsl's notes that it writes at level E although they say how it runs, not that something failed (the S25's logs:
     * a "trace:" pair for every GPU context made and gone, and the power and clock notes of each context). In a run of hours
     * they would fill the kept lines before the first real error came.
     */
    private static final String[] NOT_ERRORS = {"drm2kgsl: trace:", "power constraint", "constrained while", "PWR_CONSTRAINT",
            "clock hold:", "uclamp"};

    /** The lines of xnuhost's log kept from before the tail: its errors, a guest panic, a fault of the kernel it runs. */
    static boolean notable(String line) {
        if (line.contains("panic(cpu") || line.contains("kernel fault")) {
            return true;
        }
        if (!line.contains("xnuhost E ")) {
            return false;
        }
        for (String n : NOT_ERRORS) {
            if (line.contains(n)) {
                return false;
            }
        }
        return true;
    }

    /** The engine's own words about a run's start and end: where it began, its life line, where the kernel was placed, the stop, the exit. */
    private static final String[] MARKERS = {"xnuhost: session ABI", "life line:", "xnuhost I placed: ", "xnuhost I stopping: ",
            "xnuhost I exit "};

    /** Whether @line is one of the engine's words about the run's start or end (MARKERS). */
    static boolean marker(String line) {
        for (String m : MARKERS) {
            if (line.contains(m)) {
                return true;
            }
        }
        return false;
    }

    /** The lines kept from before the tail of a record's xnuhost log: the engine's markers, and the notable ones above. */
    static boolean keyLine(String line) {
        return marker(line) || notable(line);
    }

    /** What a packed block keeps of the lines it cuts from the old end of the log (CrashText.packKept): markers and E lines only. */
    static boolean packKey(String line) {
        return marker(line) || (line.contains("xnuhost E ") && notable(line));
    }

    /** The " (×N)" CrashText.evidence puts after a line it kept N times. */
    private static final Pattern REPEATS = Pattern.compile(" \\(×\\d+\\)$");

    /** The guest's last panic line, from "panic(" on (its log prefix dropped); null when there is none. */
    static String fatalLine(List<String> lines) {
        for (int i = lines.size() - 1; i >= 0; i--) {
            String l = lines.get(i);
            int at = l.indexOf("panic(cpu");
            if (at >= 0) {
                return REPEATS.matcher(l.substring(at)).replaceFirst("").trim();
            }
        }
        return null;
    }

    private static final String STOPPING = "xnuhost I stopping: ";

    /** What xnuhost said when it stopped ("the guest halted on cpu1 (reason 2, code 0)"); null when it did not get to say it. */
    static String stopLine(List<String> lines) {
        for (int i = lines.size() - 1; i >= 0; i--) {
            String l = lines.get(i);
            int at = l.indexOf(STOPPING);
            if (at >= 0) {
                return REPEATS.matcher(l.substring(at + STOPPING.length())).replaceFirst("").trim();
            }
        }
        return null;
    }

    private static final Pattern STAMP = Pattern.compile("^\\[[ 0-9.]+\\] ");

    /**
     * The log's last line (evidence()'s headings left out, its time stamp dropped); null when there is none. What xnuhost
     * printed last when it stopped without a stop line: a setup it could not do ("xnuhost: bad setting X", exit 2).
     */
    static String lastLine(List<String> lines) {
        for (int i = lines.size() - 1; i >= 0; i--) {
            String l = lines.get(i).trim();
            if (!l.isEmpty() && !l.startsWith("--- ")) {
                return REPEATS.matcher(STAMP.matcher(l).replaceFirst("")).replaceFirst("").trim();
            }
        }
        return null;
    }

    /**
     * The cause in one line, for the screens, the notice and the report: how the run ended (the service's words), then why when
     * the log says it: the guest's panic line, else xnuhost's own stop line (but not a signal's, which says nothing new), else,
     * for an exit with a code other than 0, the log's @last line (a SIGKILL's last line is whatever was being logged then).
     */
    static String cause(End e, String fatal, String stop, String last) {
        String how = e.how == null || e.how.trim().isEmpty() ? HostedRun.exitText(e.rawStatus) : e.how.trim();
        if (e.serviceGone) {
            how = "Android ended the app's iOS 27 service while it ran, and the app ended xnuhost with it (" + how + ")";
        }
        boolean exitedWithCode = e.rawStatus > 0 && (e.rawStatus & 0x7f) == 0;
        String why = fatal != null ? fatal : stop != null && !stop.startsWith("signal ") ? "xnuhost said: " + stop
                : exitedWithCode && last != null ? "its last line: " + last : null;
        String s = why == null ? how : how + ": " + why;
        return s.length() > 600 ? s.substring(0, 600).trim() : s;
    }

    /** The child process limit line: its state at the start, and at the end when that differs. */
    static String limitText(End e) {
        String start = WorksText.limitWords(e.limitAtStart) + " when iOS 27 started";
        return e.limitAtEnd.isEmpty() || e.limitAtEnd.equals(e.limitAtStart) ? start
                : start + "; " + WorksText.limitWords(e.limitAtEnd) + " when it ended";
    }

    /**
     * The record's header, in the QEMU guests' order (CrashReport.capture) with iOS 27's own facts after them: the child process
     * limit, the first picture and the lowest MemAvailable. @os: HostedService.OS.
     */
    static LinkedHashMap<String, String> header(int os, End e, String cause, String fatal, Phone p) {
        LinkedHashMap<String, String> h = new LinkedHashMap<>();
        h.put("os", String.valueOf(os));
        h.put("guest", GUEST);
        h.put("start", START);
        h.put("uptime", CrashReport.duration(e.endedMs - e.startedMs));
        h.put("status", CrashText.describeStatus(e.rawStatus));
        h.put("crash", crash(e) ? "yes" : "no");
        h.put("cause", cause);
        h.put("fatal", fatal == null ? "" : fatal);
        h.put("app", p.app);
        h.put("engine", p.engine);
        h.put("phone", p.phone);
        h.put("settings_enable_monitor_phantom_procs", p.phantom);
        h.put("memory", p.memory);
        h.put("thermal", p.thermal);
        h.put("hardware", (e.ramMiB > 0 ? e.ramMiB + " MiB guest RAM" : "guest RAM unknown")
                + (e.screen == null || e.screen.isEmpty() ? "" : ", screen " + e.screen));
        h.put("limit", limitText(e));
        h.put("first_picture", e.firstFrameS >= 0 ? CrashReport.duration(e.firstFrameS * 1000L) + " after xnuhost started"
                : "none (iOS drew no picture)");
        h.put("lowest_memavailable", e.lowestAvailKb >= 0 ? e.lowestAvailKb / 1024 + " MB" : "no sample");
        if (p.appExit != null && !p.appExit.isEmpty()) {
            h.put("last_app_exit", p.appExit);
        }
        return h;
    }
}
