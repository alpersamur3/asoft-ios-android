package com.asoft.ios;

/**
 * What a hosted system's home card says about its SETUP: the state line, the one primary button and what the button does, for the
 * situations a phone without a finished set is in (macOS today; a card for another system can ask the same). Pure: no Android views and no
 * Context, so that the card now and the rebrand's HomeSystem later both call it (HostedSetupHomeTest). The card collects the Facts off the
 * UI thread and draws the Line; it asks nothing else about setup.
 *
 * line() answers null when the setup has nothing to say and the card's own states apply: the set is whole (a set made here, or copied from a
 * PC, shows as it always did) or something is there that is not whole and not a setup's (the card's old words say where it goes).
 */
final class HostedSetupHome {
    private HostedSetupHome() {}

    /** What the button does. */
    enum Action {
        /** No button. */
        NONE,
        /** Opens the setup page at the system's section: Set up, Resume and watching a run are all there. */
        OPEN_SETUP,
        /** Asks the phone's checks again. */
        CHECK
    }

    /** What the card knows, collected off the UI thread. */
    static final class Facts {
        HostedSystem system = HostedSystem.MACOS;
        /** The first check has not come back. */
        boolean checking;
        /** Why this phone cannot run the system now (HostedGate's words); null when it can. */
        String gate;
        /** This build has no plan for the system (assets/setup/<id>.json). */
        boolean noPlan;
        /** HostedImage.check: the set is whole (made here or copied from a PC). */
        boolean setWhole;
        /** The check's words when it is not whole. */
        String imageProblem = "";
        /** A setup of this system was begun here and has not finished (PhoneSetupHosted.started). */
        boolean started;
        /** SetupService runs (or holds) a setup or an update of this system. */
        boolean running, paused, updating;
        /** The service's "step 3 of 8, 42%", or null. */
        String progress;
        /** The setup of this system stopped with an error (its plain words). */
        String error;
    }

    /** How the card colours the state's dot. */
    enum Tone { PLAIN, WORKING, BAD }

    /** Which button the card shows, so callers inspect a state rather than comparing translated button words. */
    enum Button { NONE, SET_UP, RESUME, OPEN, CHECK_AGAIN }

    /** The card's setup line: the state in a few words, what is to know after it, the one button. */
    static final class Line {
        final String status, detail, button;
        final Tone tone;
        final Action action;
        final Button buttonKind;
        /** The button takes a tap. */
        final boolean buttonOn;

        Line(String status, String detail, Tone tone, String button, Action action, Button buttonKind, boolean buttonOn) {
            this.status = status;
            this.detail = detail;
            this.tone = tone;
            this.button = button;
            this.action = action;
            this.buttonKind = buttonKind;
            this.buttonOn = buttonOn;
        }

        /** The whole line as one sentence (the rebrand's one state line). */
        String text() {
            return detail.isEmpty() ? status : status + ": " + detail;
        }

        boolean hasButton() {
            return action != Action.NONE;
        }
    }

    static String notSetUp() {
        return Texts.get(R.string.home_setup_not_set_up_status);
    }

    static String setUp() {
        return Texts.get(R.string.setup_title);
    }

    static String resume() {
        return Texts.get(R.string.setup_hosted_resume_button);
    }

    static String open() {
        return Texts.get(R.string.hosted_panel_open_button);
    }

    static String checkAgain() {
        return Texts.get(R.string.hosted_limit_check_again_button);
    }

    /** The setup's line for @f, or null when the card's own states apply (the set is whole, or a set is there that setup did not make). */
    static Line line(Facts f) {
        if (f.running) {
            int id = f.updating
                    ? (f.paused ? R.string.home_setup_updating_paused_status : R.string.home_setup_updating_status)
                    : (f.paused ? R.string.home_setup_setting_up_paused_status : R.string.home_setup_setting_up_status);
            String what = Texts.get(id, f.system.name);
            return new Line(what, f.progress != null && !f.updating ? f.progress : "", Tone.WORKING, open(), Action.OPEN_SETUP, Button.OPEN, true);
        }
        if (f.checking || f.setWhole) {
            return null;
        }
        if (f.error != null && f.started) {
            return new Line(Texts.get(R.string.home_setup_stopped_status), HostedCard.first(f.error), Tone.BAD, open(), Action.OPEN_SETUP, Button.OPEN, true);
        }
        if (f.started) {
            return new Line(Texts.get(R.string.home_setup_unfinished_status), "", Tone.PLAIN, resume(), Action.OPEN_SETUP, Button.RESUME, true);
        }
        if (f.noPlan) {
            return new Line(HostedSetupWords.noSetup(f.system), "", Tone.PLAIN, "", Action.NONE, Button.NONE, false);
        }
        if (f.gate != null) {
            // the phone cannot run it: the gate's words, as the system's own card says them, and a way to ask again
            return new Line(Texts.get(R.string.rooted_state_not_ready_word), HostedCard.first(f.gate), Tone.PLAIN, checkAgain(), Action.CHECK, Button.CHECK_AGAIN, true);
        }
        if (f.imageProblem.startsWith(HostedSetupText.NOTHING)) {
            return new Line(notSetUp(), "", Tone.PLAIN, setUp(), Action.OPEN_SETUP, Button.SET_UP, true);
        }
        // something is in the image folder that is not a whole set and not a setup's: the card's old words say where it goes
        return null;
    }

    /**
     * Whether a set is one this phone made, for macOS (so that an update may be offered): the kernel this phone made (kernel.made,
     * HostedSetupCore.madeKernel) is the one the set's manifest lists. A set copied from a PC, one whose kernel was replaced and one
     * with a brought kernel are not: they are never updated, whatever the step markers say.
     */
    static boolean madeHere(String madeKernelSha256, HostedCurrency.SetFacts set) {
        return madeKernelSha256 != null && set != null && set.problem == null && set.kernel != null
                && madeKernelSha256.equalsIgnoreCase(set.kernel.sha256);
    }
}
