package com.asoft.ios;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * iOS 27's start mode: with root (the rooted mode, RootedActivity) or without (the hosted start). The first Start asks on
 * every phone, whatever RootDetect sees (a root can be hidden from apps, so only asking su tells); the answer is kept
 * (RootedPrefs.startMode) and later Starts go that way; the panel's corner menu switches it. The decisions and every text
 * are here, free of Android, so that a JVM test can check them (StartChoiceTest). The dialogs are HostedPanel's.
 */
final class StartChoice {
    private StartChoice() {
    }

    /** The kept mode: not chosen yet, with root, without root. */
    enum Mode {
        UNSET(""), ROOTED("rooted"), ROOTLESS("rootless");

        final String word;

        Mode(String word) {
            this.word = word;
        }

        /** The kept word back as a mode; anything else (nothing kept, an unknown word) is not chosen yet. */
        static Mode of(String word) {
            for (Mode m : values()) {
                if (m != UNSET && m.word.equals(word)) {
                    return m;
                }
            }
            return UNSET;
        }
    }

    /** What a Start tap does. */
    enum Step { ASK, WITH_ROOT, WITHOUT_ROOT }

    /** Where a "with root" came from: the first Start's question, a Start in the kept rooted mode, the menu's switch. */
    enum Origin { QUESTION, KEPT, SWITCH }

    /** Where the root answer leads. */
    enum Next { ROOTED_SCREEN, ASK_ACCESS_OR_ROOTLESS }

    /** Not chosen yet: the question, on every phone. Chosen: that way, without asking. */
    static Step atStart(Mode kept) {
        switch (kept == null ? Mode.UNSET : kept) {
            case ROOTED:
                return Step.WITH_ROOT;
            case ROOTLESS:
                return Step.WITHOUT_ROOT;
            default:
                return Step.ASK;
        }
    }

    /** Root allowed: the rooted screen (which starts on its own); anything else, including no answer yet: ask again or go rootless. */
    static Next afterGrant(RootedGrant.Reading g) {
        return g != null && g.isRoot() ? Next.ROOTED_SCREEN : Next.ASK_ACCESS_OR_ROOTLESS;
    }

    /**
     * The mode kept when the user starts without root from a no-root or no-port dialog. From the question it is the answer:
     * without root. From a kept rooted Start it is this once: a temporary root is gone after every restart, and the next
     * Start should try root again.
     */
    static Mode afterFallback(Origin from) {
        return from == Origin.KEPT ? Mode.ROOTED : Mode.ROOTLESS;
    }

    /**
     * Whether the corner menu offers iOS 27's guest RAM (HostedPrefs): in the mode without root and before the first Start's
     * question was answered, so a 3 GB start can be chosen before the first run; not in the rooted mode, whose session sizes
     * its guest itself (ram=auto, R-6.31).
     */
    static boolean offersRam(Mode kept) {
        return kept != Mode.ROOTED;
    }

    /** The corner menu's entry: to the other mode. */
    static String switchLabel(Mode kept) {
        return kept == Mode.ROOTED ? SWITCH_TO_ROOTLESS : SWITCH_TO_ROOTED;
    }

    static final String SUBTITLE_EITHER = "Runs on the phone's own CPU and GPU, with or without root. Experimental.";
    static final String SUBTITLE_ROOTED = "Rooted mode: Android stops while iOS runs and comes back after it. Experimental.";

    /** The line under iOS 27's title on its panel, for the kept mode (never chosen: both are still open). */
    static String subtitle(Mode kept) {
        if (kept == Mode.ROOTED) {
            return SUBTITLE_ROOTED;
        }
        return kept == Mode.ROOTLESS ? HostedSetupText.PANEL_SUBTITLE : SUBTITLE_EITHER;
    }

    static final String TITLE = "Start iOS 27";

    private static final String KEPT_PARAGRAPH =
            "Your answer is kept for the next starts. To change it later, use the ⋯ menu of this panel.";

    static final String QUESTION =
            "With root (faster)\n"
            + "iOS runs directly on the phone's own kernel instead of inside this app, so it is clearly faster and smoother. "
            + "Android (One UI) stops while iOS runs and starts again when you come back: until then no calls, messages, "
            + "alarms or notifications come in, emergency calls included, and open Android apps are closed. To come back, "
            + "press both volume keys together for 3 seconds. It is experimental: the phone gets warm, and if Android cannot "
            + "come back in place, the phone restarts instead. A temporary root is enough, even one that is gone after the "
            + "next restart, as long as it lets apps use su.\n"
            + "\n"
            + "Without root\n"
            + "iOS runs inside this app, next to Android. It is slower, but calls and notifications keep working.\n"
            + "\n"
            + KEPT_PARAGRAPH;

    static final String WITH_ROOT = "With root";
    static final String WITHOUT_ROOT = "Without root";
    static final String CANCEL = "Cancel";

    static final String ASKING_TITLE = "Asking for root";
    static final String ASKING_TEXT = "Your root manager may ask whether ASoftware may use root. Allow it to continue.";

    static final String START_WITHOUT_ROOT = "Start without root";
    static final String TRY_AGAIN = "Try again";

    static final String SWITCH_TO_ROOTED = "Switch to the rooted mode…";
    static final String SWITCH_TO_ROOTLESS = "Switch to the mode without root";
    static final String NOW_ROOTLESS = "iOS 27 starts without root from now on";
    static final String NOW_ROOTED_TITLE = "Rooted mode on";
    static final String NOW_ROOTED_TEXT =
            "Root is allowed. From now on Start runs iOS 27 with root; the ⋯ menu switches back to the mode without root.";
    static final String START_NOW = "Start now";
    static final String LATER = "Later";

    static final String NO_PORT_TITLE = "No rooted mode for this phone yet";
    static final String REQUEST_PORT = "Request a port for this phone";
    static final String REQUEST_UPDATE = "Request a port update";
    static final String BLOCKED_TITLE = "The rooted mode is on hold for this phone";
    static final String SDK_TITLE = "Untested Android version";
    static final String TRY_ANYWAY = "Try anyway";

    // -- what this phone's port says (PortFlags)

    private static final String[][] ROW_WORDS = {
        {"boot", "boot"}, {"touch", "touch"}, {"gpu3d", "3D graphics"}, {"audio", "sound"}, {"wifi", "Wi-Fi"},
        {"calls", "calls"}, {"sms", "SMS"}, {"data", "mobile data"}, {"camera", "camera"}, {"return", "the way back"},
    };

    /** How the rows of a port's [status] read on screen: "gpu3d" is "3D graphics". Any other name stays as it is. */
    static String rowWord(String row) {
        for (String[] w : ROW_WORDS) {
            if (w[0].equals(row)) {
                return w[1];
            }
        }
        return row;
    }

    private static String rowsHeading(String status) {
        switch (status) {
            case "no":
                return "Not working";
            case "partial":
                return "Partly working";
            default:
                return "Not tried yet";
        }
    }

    /** "boot, touch, calls (a note), sms (a note)": rows with the same note are one group, the note after it. */
    private static String rowList(PortFlags f, List<String> rows) {
        List<String> plain = new ArrayList<>();
        Map<String, List<String>> noted = new LinkedHashMap<>();
        for (String row : rows) {
            String note = f.port.notes.get(row);
            if (note == null) {
                plain.add(rowWord(row));
            } else {
                noted.computeIfAbsent(note, k -> new ArrayList<>()).add(rowWord(row));
            }
        }
        List<String> parts = new ArrayList<>();
        if (!plain.isEmpty()) {
            parts.add(String.join(", ", plain));
        }
        for (Map.Entry<String, List<String>> g : noted.entrySet()) {
            parts.add(String.join(", ", g.getValue()) + " (" + g.getKey() + ")");
        }
        return String.join(", ", parts);
    }

    /** The Android version line of a port run on other versions: what it was run on and what this phone has. */
    static String sdkText(PortFlags f) {
        return "This phone's port was run on Android " + f.port.testedRange() + "; this phone has SDK " + f.sdk
                + ". It may work, or the phone may restart (a temporary root is gone after a restart).";
    }

    /**
     * What a person starting the rooted mode on this phone is told about its port, one paragraph: the tier when it is not
     * "works", every row of [status] that is not ok (not working, partly working, not tried yet), and an Android version
     * the port was not run on; and, first, that the port did not come with the app. Empty when there is nothing to tell.
     */
    static String portNote(PortFlags f) {
        List<String> parts = new ArrayList<>();
        if (f.port.auto) {
            // a port the app made up: its tier and its untested rows say nothing the note does not say better
            parts.add(MadePort.NOTE);
            if (f.warn != null) {
                parts.add(MadePort.warnText(f.warn));
            }
            return String.join(" ", parts);
        }
        if (f.port.fromGithub()) {
            parts.add(fetchedText(f.port));
        }
        if (!f.port.tier.equals("works")) {
            parts.add("This phone's port (" + f.port.name + ") is marked " + f.port.tier + ".");
        }
        for (Map.Entry<String, List<String>> r : f.rows.entrySet()) {
            parts.add(rowsHeading(r.getKey()) + ": " + rowList(f, r.getValue()) + ".");
        }
        if (f.warn != null) {
            parts.add("Warning from the maintainer: " + f.warn);
        }
        if (f.sdkOutside) {
            parts.add(sdkText(f));
        }
        return String.join(" ", parts);
    }

    /** The day a port was read from GitHub, as the screens write it (UTC, so that it reads the same everywhere). */
    static String fetchedDate(long epochMs) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new java.util.Date(epochMs));
    }

    /** Said with the Start question and on the rooted page when the phone's port is one the app read from GitHub. */
    static String fetchedText(PortFile port) {
        return "This phone's port did not come with the app: it was read from GitHub on " + fetchedDate(port.fetchedAt)
                + " (revision " + port.revision + ").";
    }

    static final String WARN_TITLE = "A warning for this phone's port";
    static final String PORT_CHECK_TITLE = "Checking this phone's port";
    static final String PORT_CHECK_TEXT = "Reading the maintainer's flags from GitHub: a few seconds at most. When they cannot "
            + "be read, the flags in this app count.";

    /** The title of the dialog for a warning: the Android version alone, or the maintainer's warning (with or without it). */
    static String warnTitle(PortFlags f) {
        return f.warn == null ? SDK_TITLE : WARN_TITLE;
    }

    /** What a warning says: the maintainer's, then the Android version's. */
    static String warnText(PortFlags f) {
        List<String> parts = new ArrayList<>();
        if (f.port.auto && f.warn != null) {
            return MadePort.warnText(f.warn);
        }
        if (f.warn != null) {
            parts.add("The maintainer of this phone's port (" + f.port.maintainer + ") warns: " + f.warn);
        }
        if (f.sdkOutside) {
            parts.add(sdkText(f));
        }
        return String.join("\n\n", parts);
    }

    /** The first Start's question with this phone's port note before the paragraph about keeping the answer. */
    static String question(PortFlags f) {
        String note = f == null || f.blocked() ? "" : portNote(f);
        if (note.isEmpty()) {
            return QUESTION;
        }
        return QUESTION.replace(KEPT_PARAGRAPH, note + "\n\n" + KEPT_PARAGRAPH);
    }

    /** The screen text for a port its maintainer marked as needing an update: nothing starts until it is updated. */
    static String blockedText(PortFile port) {
        return "The maintainer of this phone's port (" + port.maintainer + ") marked it as not working with the current version: "
                + port.needsUpdate + "\n\nThe rooted mode does not start here until the port is updated. A port update "
                + "request shows you what it would send before anything leaves the phone.";
    }

    /** The same for the flags of a phone: the reason may be the one in the flags file on GitHub, and then it says so. */
    static String blockedText(PortFlags f) {
        if (f.port.auto) {
            return MadePort.blockedText(f.needsUpdate);
        }
        String text = "The maintainer of this phone's port (" + f.port.maintainer + ") marked it as not working with the current "
                + "version: " + f.needsUpdate + "\n\nThe rooted mode does not start here until the port is updated. A port "
                + "update request shows you what it would send before anything leaves the phone.";
        return f.needsUpdateFromGithub ? text + "\n\n(This flag is from ports/flags.json on GitHub, read just now.)" : text;
    }

    private static final String BUSY = "the rooted mode is busy";

    static String noRootTitle(RootedGrant.Reading g) {
        if (g == null) {
            return "Root could not be checked";
        }
        switch (g.answer) {
            case NO_SU:
                return "No root access found";
            case REFUSED:
                return "Root access was not allowed";
            case NO_ANSWER:
                return "No answer from the root manager";
            default:
                return "Root could not be checked";
        }
    }

    /** Why root could not be used, then what is left: the start without root, or (from the menu) the mode as it is. */
    static String noRootText(RootedGrant.Reading g, Origin from) {
        String why;
        if (g == null) {
            why = fault(BUSY);
        } else {
            switch (g.answer) {
                case NO_SU:
                    why = "This app could not run su, so it found no root it can use. If the phone is rooted, the root may be "
                            + "hidden from apps: let ASoftware use it in your root manager (Magisk, KernelSU or APatch) and "
                            + "try again. A temporary root works too.";
                    break;
                case REFUSED:
                    why = "Your root manager did not allow ASoftware. Open the root manager, allow ASoftware, and tap Try again.";
                    break;
                case NO_ANSWER:
                    why = "The root manager did not answer within " + (RootedGrant.WAIT_MS / 1000) + " seconds. Tap Try again "
                            + "and accept its question.";
                    break;
                default:
                    why = fault(g.said.isEmpty() ? "no reason given" : g.said);
            }
        }
        return why + " " + rest(from);
    }

    /** A phone the rooted mode has no port for: @why is RootedDevice.whyNot's sentence. */
    static String noPortText(String why, Origin from) {
        return why + " " + rest(from);
    }

    private static String fault(String detail) {
        return "Asking for root failed (" + detail + "). Tap Try again.";
    }

    private static String rest(Origin from) {
        if (from == Origin.SWITCH) {
            return "iOS 27 stays in the mode without root.";
        }
        if (from == Origin.KEPT) {
            return "You can start iOS 27 without root this time.";
        }
        return "You can start iOS 27 without root now.";
    }
}
