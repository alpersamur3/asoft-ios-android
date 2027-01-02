package com.asoft.ios;

/**
 * What a hosted system's home entry says and what its button does, worked out from the facts one check collected (HostedPanel does
 * the same for iOS 27 inside its own apply; macOS's entry, MacHomeSystem, asks this). Pure: no Android classes, so a JVM test runs
 * it (HostedHomeStateTest). The state is a SystemLine.Kind, one line, the Details paragraph, the button's word, and which of the
 * entry's handlers the button runs.
 *
 * The order of the cases is the old macOS card's: a run that is up; the setup's own line (HostedSetupHome) while the set is not
 * whole or a setup runs; the first check; then the whole set: the phone's gate and the engine first, then the update (it comes before
 * a start, as iOS 27's), a failed start, ready.
 */
final class HostedHomeState {
    private HostedHomeState() {}

    /** What the button does. */
    enum Action {
        /** Opens the system's screen (it runs). */
        OPEN_SCREEN,
        /** Opens the setup page at the system's section. */
        OPEN_SETUP,
        /** Asks the phone's checks again. */
        RECHECK,
        /** Asks root or not, then starts. */
        START,
        /** Runs the set's update (its kernel made again for this build), which comes before a start. */
        UPDATE,
        /** Nothing to do (the first check runs, or there is no button). */
        NONE
    }

    /** What the last check found. */
    static final class Facts {
        HostedSystem system = HostedSystem.MACOS;
        /** What HostedService says for the system: a run that is up, on its way up, or going down. */
        boolean up, starting, stopping;
        /** HostedService.startError: why the last start did not run; null when none stands. */
        String startError;
        /** The last run's own line (HostedData.lastRunLine), "" for none. */
        String lastRun = "";
        /** The first check has come back (the set was read). */
        boolean checked;
        /** The device was drawn with a picture before the check: it stays while the first check runs. */
        boolean hadPicture;
        /** HostedSetupHome.line for the facts of this check; null when the set's own states apply. */
        HostedSetupHome.Line setup;
        /** The phone gate's reasons (HostedGate.Verdict.problem); null when the phone may run it. */
        String gate;
        /** HostedImage.check: whole, its name and size, or what is wrong; and where the set goes. */
        boolean setWhole;
        String imageName = "";
        long imageBytes;
        String imageProblem = "";
        String imageFolder = "";
        /** The engine is in this build. */
        boolean engine = true;
        /**
         * The set is whole and not this build's (a kernel or seed update) and the user did not choose to start without it: its card
         * line and its paragraph; null when none.
         */
        String updateLine, updateText;
        /** The Data store's size (negative: not read yet), and this phone's free room. */
        long dataBytes = -1, freeBytes = -1;
        /** The guest RAM the next start gets (HostedPrefs.ramMiB); 0 shows the system's default. */
        int ramMiB;
        /** A sentence about how the system draws (watchOS, iOS 16), put before the RAM line of a ready set; "" for none. */
        String extra = "";
        /**
         * One sentence the card shows under the state while the set is ready (a guest's first-start note: HostedGuestFacts); null for none.
         * An update line and a failed start come before it, the last run's line after it.
         */
        String cardNote;
        /** Where the system runs, by the chip's name (HostedCard.chipLine), for a ready one's line; null: the last run's line. */
        String chipLine;
        /**
         * The cause of the crash record that stands for the system (CrashReport.pendingFor), null for none. While the set is ready and
         * no update waits, the state is STOPPED with the cause's short form as its line, as iOS 27's card says it (HostedPanel).
         */
        String crashCause;
    }

    /** What the entry shows and does. */
    static final class State {
        SystemLine.Kind kind = SystemLine.Kind.CHECKING;
        /** The state's own words for the page's one line (SystemLine's @text). */
        String line = "";
        /** The Details paragraph; "" while it says no more than the line. */
        String full = "";
        /** The button's label (localized via strings.xml). */
        String button = "";
        Action action = Action.NONE;
        /** A Turn off link is there (a run is up and not going down). */
        boolean turnOff;
        /** The device is drawn whole (its files are on the phone, or a run is up); else faint. */
        boolean present;
        /** The system can be started by the button (the gate, the engine and the set all pass). */
        boolean ready;
    }

    /** The Details row that opens the report of the crash that stands (iOS 27's card and the others'). */
    static final String REPORT_CRASH = "Report this crash";

    /** The card's line while a crash of its own stands: the cause, short. */
    static String crashLine(String cause) {
        return CrashText.shortCause(cause);
    }

    /** The words before a set that is not whole is told where it goes. */
    static String notWhole(HostedSystem s, String problem, String folder) {
        String where = s.guest() ? " (Set up on the Setup page makes it from Apple's file on this phone)."
                : " (made on a PC from the macOS restore image).";
        return "The " + s.name + " image set is not whole: " + problem + ". It goes in " + folder + where;
    }

    static String engineMissing() {
        return "The engine (" + HostedRun.ENGINE + ") is not in this build.";
    }

    static final String BOOTING_LINE = "The desktop comes when the boot is done.";
    static final String STOPPING_LINE = "Saving macOS's data.";

    /** What the first picture is of: the desktop, the watch's clock face, visionOS's home view, iOS 16's and 7's lock screen. */
    static String firstPicture(HostedSystem s) {
        return s.watch() ? "the clock face" : s.vision() ? "the home view" : s.ios16() || s.ios7() || s.duo() ? "the lock screen" : "the desktop";
    }

    static String bootingLine(HostedSystem s) {
        return s == HostedSystem.MACOS ? BOOTING_LINE : "The first picture comes when " + firstPicture(s) + " is up.";
    }

    static String stoppingLine(HostedSystem s) {
        return s == HostedSystem.MACOS ? STOPPING_LINE : "Saving " + (s.watch() ? "the watch" : s.name) + "'s data.";
    }

    static State decide(Facts f) {
        State s = new State();
        String name = f.system.name;
        if (f.up) {
            String data = f.dataBytes >= 0 ? HostedData.panelLine(f.dataBytes, f.freeBytes) : "";
            // (a toast-sized line that names the system: panelLow is iOS 27's words)
            String low = f.freeBytes >= 0 && HostedData.panelLow(f.freeBytes) != null ? HostedData.lowToast(f.freeBytes, f.system) : null;
            s.ready = true;
            s.kind = f.stopping ? SystemLine.Kind.STOPPING : f.starting ? SystemLine.Kind.STARTING : SystemLine.Kind.RUNNING;
            String line = f.stopping ? stoppingLine(f.system) : f.starting ? bootingLine(f.system) : low != null ? low : f.dataBytes > 0
                    ? HostedData.size(f.dataBytes) + " of data" : "";
            String all = f.stopping ? "xnuhost ends its tasks and syncs the Data store."
                    : f.starting ? name + " is booting; its first picture comes when " + firstPicture(f.system) + " is up. The log in Details shows how far the boot has got."
                    + (data.isEmpty() ? "" : "\n" + data) : low == null ? data : data.isEmpty() ? low : data + "\n" + low;
            // (a run that is up keeps its size in Details: the page's line is the time it has run)
            s.line = f.stopping || f.starting ? line : low != null ? low : "";
            s.full = more(all, s.line);
            s.button = Texts.get(R.string.hosted_panel_open_button);
            s.action = Action.OPEN_SCREEN;
            s.turnOff = !f.stopping;
            s.present = true;
            return s;
        }
        HostedSetupHome.Line l = f.setup;
        if (l != null) {
            return fromSetup(f, l, s);
        }
        if (!f.checked) {
            s.kind = SystemLine.Kind.CHECKING;
            s.button = Texts.get(R.string.memory_before_start_button);
            s.action = Action.NONE;
            s.present = f.hadPicture;
            return s;
        }
        String why = f.gate;
        if (why == null && !f.setWhole) {
            why = notWhole(f.system, f.imageProblem, f.imageFolder);
        } else if (why == null && !f.engine) {
            why = engineMissing();
        }
        s.ready = why == null;
        s.present = f.setWhole;
        String data = f.dataBytes >= 0 ? HostedData.panelLine(f.dataBytes, f.freeBytes) : "";
        String last = f.startError != null ? "Did not run: " + firstLines(f.startError, 2) : f.lastRun;
        String what = f.setWhole ? f.imageName + " · " + HostedImage.gb(f.imageBytes) + "\n" + (data.isEmpty() ? "" : data + "\n") : "";
        int ram = f.ramMiB > 0 ? f.ramMiB : f.system.ramMiB;
        String how = f.system.guest() ? "RAM " + ram / 1024 + " GB. It runs in the app, next to Android."
                : "RAM " + ram / 1024 + " GB. Start asks: with root (" + name
                + " takes the phone over: Android stops while it runs and comes back after it) or without (it runs in the app, next to Android).";
        if (why == null && f.updateLine != null) {
            // a set whose kernel or seed is not this build's: the update comes before a start, as iOS 27's, for every system (the
            // starts refuse it too: HostedUpdate.startRefusal); Details has "Start without the update…" once a try did not finish
            // (iOS 16 and the watch then start on CPU drawing with its warning: PhoneSetupHosted.metalNeedsKernel)
            s.ready = false;
            s.kind = SystemLine.Kind.UPDATE;
            s.line = HostedCard.first(f.updateLine);
            s.full = more(f.updateText + (last.isEmpty() ? "" : "\n" + last), s.line);
            s.button = HostedUpdate.BUTTON;
            s.action = Action.UPDATE;
            return s;
        }
        String all = (why != null ? why : what + (f.extra.isEmpty() ? "" : f.extra + " ") + how)
                + (last.isEmpty() ? "" : "\n" + last);
        String line;
        if (why != null) {
            line = HostedCard.first(why);
        } else if (f.startError != null) {
            line = HostedCard.first(firstLines(f.startError, 1));
        } else if (f.cardNote != null && !f.cardNote.isEmpty()) {
            line = HostedCard.first(f.cardNote);
        } else if (f.chipLine != null) {
            line = f.chipLine;      // (the last run and the data's size are in Details)
        } else {
            line = f.lastRun.isEmpty() ? data : f.lastRun;
        }
        s.kind = !s.ready ? SystemLine.Kind.NOT_READY : f.startError != null ? SystemLine.Kind.FAILED : SystemLine.Kind.READY;
        if (s.ready && f.crashCause != null && f.updateLine == null) {
            // it ended by itself and has not started again (iOS 27's card says the same: HostedPanel)
            s.kind = SystemLine.Kind.STOPPED;
            line = crashLine(f.crashCause);
        }
        s.line = line;
        s.full = more(all, line);
        s.button = s.ready ? Texts.get(R.string.memory_before_start_button) : Texts.get(R.string.hosted_limit_check_again_button);
        s.action = s.ready ? Action.START : Action.RECHECK;
        return s;
    }

    /** The setup's line (the set is not whole, or a setup or an update runs): the page's state for it. */
    private static State fromSetup(Facts f, HostedSetupHome.Line l, State s) {
        s.ready = false;
        s.present = f.setWhole;
        if (l.action == HostedSetupHome.Action.CHECK) {
            // the phone cannot run it: the gate's words, as iOS 27's entry says them, and a way to ask again
            s.kind = SystemLine.Kind.NOT_READY;
            s.line = l.detail;
            s.full = more(f.gate != null ? f.gate : l.detail, s.line);
            s.button = HostedSetupHome.checkAgain();
            s.action = Action.RECHECK;
        } else if (l.action == HostedSetupHome.Action.NONE) {
            // this build has no setup for it (a build question; the entry only holds its place)
            s.kind = SystemLine.Kind.UNAVAILABLE;
            s.line = l.status;
            s.full = l.status;
            s.button = "";
            s.action = Action.NONE;
        } else if (l.buttonKind == HostedSetupHome.Button.SET_UP) {
            s.kind = SystemLine.Kind.NOT_THERE;
            // (how long iOS 7's setup takes is not said: it was not timed on a phone)
            s.line = f.system.ios7() ? HostedCard.GET_HINT_FROM : HostedCard.GET_HINT;
            s.full = f.system.ios7() ? HostedGuestFacts.IOS7 : "";
            s.button = HostedSetupHome.setUp();
            s.action = Action.OPEN_SETUP;
        } else {
            // a setup runs, is paused, stopped with an error, or was begun and not finished: its page has all of it
            s.kind = SystemLine.Kind.SETTING_UP;
            s.line = l.text();
            s.full = "";
            s.button = l.buttonKind == HostedSetupHome.Button.RESUME ? l.button : Texts.get(R.string.hosted_panel_show_button);
            s.action = Action.OPEN_SETUP;
        }
        return s;
    }

    /** @all as the Details paragraph: "" while it says no more than @line (as HostedPanel.say). */
    private static String more(String all, String line) {
        return all == null || !HostedCard.more(all, line) ? "" : all;
    }

    static String firstLines(String s, int n) {
        String[] l = s.split("\n");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.length && i < n; i++) {
            b.append(i > 0 ? "\n" : "").append(l[i]);
        }
        return b.toString();
    }
}
