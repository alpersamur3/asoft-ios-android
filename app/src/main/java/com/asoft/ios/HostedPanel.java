package com.asoft.ios;

import android.content.DialogInterface;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * iOS 27, the hosted XNU mode (HostedService), as the home page's front system (HomeSystem): in a build that carries its engine,
 * where the phone gate (HostedDevice) says whether this phone can run it, and why not when it cannot. It used to be a card of its
 * own; it keeps all of that card's logic and handlers, and now hands the page a state (SystemLine.Kind and one line), a button word
 * and a Details sheet whose rows are the card's old corner menu and extra lines. Start first asks about Android's child process
 * limit (HostedPhantom) and opens its screen (HostedLimitActivity) when that is in the way. It starts the mode when the image set
 * is there (HostedImage) and otherwise says what is missing and opens Set up (SetupHostedScreen), which makes the set from Apple's
 * servers; while that setup runs it shows how far it is; while the mode runs it opens the screen (HostedScreenActivity) and stops
 * it. A set that is whole but was made with other pins than this build's (an app update brought a new kernel kit or seed job:
 * HostedCurrency) is "Update needed", and the button runs its update (HostedUpdate, in the setup's service) instead of a start;
 * once an update did not finish, Details offers the start without it. "Report this crash" shows while an end of its own stands
 * (CrashReport.captureHosted) and the works report's entry while its offer does (WorksReport). It follows the service and the
 * files itself between resume() and pause() (MainActivity's onResume and onPause).
 */
final class HostedPanel implements HomeSystem {
    private static final long POLL_MS = 1500;
    /** The device's tint, which Set up's section for iOS 27 (SetupHostedScreen) draws too. */
    static final int[] TINT = {0xffff9a5a, 0xffe8478b, 0xff7a4bd6};

    private final Activity activity;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable listener;
    // -- what the page reads (SystemLine's kind and words, the device's picture, the Details sheet's text), set by apply()
    private SystemLine.Kind kind = SystemLine.Kind.CHECKING;
    /** The state's own words for the page's one line, and the primary button's old word ("Start", "Set up", "Open" ...). */
    private String lineText = "", primaryLabel = "Start";
    /** The link "Turn off" / "Stop" is there (a run is up and not stopping, or an earlier one is alive). */
    private boolean stopVisible;
    /** Its menu's entries are there once a set that starts is on the phone, a run is up, or a Data store stands. */
    private boolean menuShown;
    private boolean devicePresent;
    /** What the old card's "Details" showed (@full): the sheet's sentence, while that says more than the line. */
    private String full = "";
    /** What iOS 27 last showed in the app (HostedThumb), for the device: decoded again when its file changed. */
    private Bitmap shot;
    private long shotTime;
    private boolean checking, polling;
    /** What the last poll found: what the primary button does. */
    private String problem = "";
    private boolean ready;
    /** The primary button opens Set up (there is nothing to start: the set is missing or being made). */
    private boolean opensSetup;
    /** The primary button runs the set's update: the set is whole but not this build's (HostedCurrency), and nothing starts before it. */
    private boolean opensUpdate;
    /** What the last check found about the set and this build's pins (PhoneSetupHosted.updateState); null before the first. */
    private PhoneSetupHosted.UpdateState update;
    /** What the last check found about the Data store and the seed it was started from (HostedStoreSeed); null before the first. */
    private HostedStoreSeed.Finding seedFinding;
    /** What the last check found about this phone (HostedDevice.check) and about Android's child process limit (HostedPhantom). */
    private HostedGate.Verdict verdict;
    private HostedPhantom.State limit;
    /** A Start is asking about the child process limit (it may ask adb: a moment). */
    private boolean limitChecking;
    /** What the last check found about the Data store: what it takes on the phone (-1: not read yet), whether a file is there, and the phone's free room. */
    private long dataBytes = -1, freeBytes = -1;
    private boolean dataThere;
    /** What the last check found: iOS 27's set is on the phone (it starts, or its setup steps are all done), so it can be removed. */
    private boolean setThere;
    /** The set is being removed (off the UI thread). */
    private boolean removingSet;
    /** What the last check found: an xnuhost from an earlier run is still alive and this app follows no run (HostedService.leftoverAlive). */
    private boolean leftover;
    /** The Data store is being erased (off the UI thread): the button and the menu leave it alone. */
    private boolean erasing;
    private static final HostedData.Sizer SIZER = FileTrees::allocated;
    /** The record "Report this crash" opens, null when none stands (CrashReport.pendingFor). */
    private CrashReport.Record crash;
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!polling) {
                return;
            }
            check();
            ui.postDelayed(this, POLL_MS);
        }
    };

    HostedPanel(Activity a) {
        activity = a;
        apply(HostedService.state(HostedSystem.IOS27), null);
    }

    // -- HomeSystem: what the page reads and does

    @Override
    public String name() {
        return "iOS 27";
    }

    @Override
    public Device device() {
        return Device.IPHONE;
    }

    @Override
    public int[] tint() {
        return TINT;
    }

    @Override
    public Bitmap thumbnail() {
        return shot;
    }

    @Override
    public boolean present() {
        return devicePresent;
    }

    @Override
    public SystemLine line() {
        boolean turnOff = stopVisible;
        return SystemLine.of(kind, name(), lineText, primaryLabel, kind == SystemLine.Kind.RUNNING ? HostedService.runAgeMs() : 0, true, turnOff);
    }

    @Override
    public void onButton() {
        tapped(false);
    }

    @Override
    public void onPicture() {
        tapped(true);
    }

    /** The button or the picture would start iOS 27 as a plain Start of a ready set (nothing else is asked or opened first). */
    private boolean startsPlain() {
        return !erasing && !limitChecking && ready && !opensSetup && !opensUpdate && !HostedService.running() && !SetupService.busy();
    }

    /**
     * A tap on the picture asks "Start iOS 27?" first; the button asks only while memory is tight. The first Start already asks (with
     * root or without): that question carries the memory line, so nothing is asked on top of it.
     */
    private void tapped(boolean picture) {
        StartChoice.Step step = StartChoice.atStart(keptMode());
        if (!startsPlain() || step == StartChoice.Step.ASK) {
            primaryAction();
            return;
        }
        boolean rooted = step == StartChoice.Step.WITH_ROOT;
        if (picture || !rooted && StartConfirm.tight(activity, HostedSystem.IOS27)) {
            StartConfirm.ask(activity, HostedSystem.IOS27, rooted, this::primaryAction);
            return;
        }
        primaryAction();
    }

    @Override
    public void onLink(SystemLine.Link link) {
        if (link == SystemLine.Link.TURN_OFF || link == SystemLine.Link.STOP) {
            HostedService.stop(activity);
        } else if (link == SystemLine.Link.WHAT_HAPPENED) {
            if (crash != null) {
                CrashReport.show(activity, crash);
            } else {
                SystemPage.showDetails(activity, this);
            }
        }
    }

    @Override
    public boolean hasDetails() {
        return menuShown || !full.isEmpty() || crash != null || WorksReport.offered(HostedService.OS);
    }

    @Override
    public String detailText() {
        return full;
    }

    @Override
    public void setListener(Runnable l) {
        listener = l;
    }

    private void changed() {
        Runnable l = listener;
        if (l != null) {
            ui.post(l);
        }
    }

    /** The works report's line, while its offer for iOS 27 stands (WorksReport.refresh worked it out). */
    private void showWorks() {
        changed();
    }

    private int dp(float v) {
        return Ui.dp(activity, v);
    }

    // -- follows the service while the page shows (MainActivity.onResume / onPause)

    /** Starts following the service and the files. */
    void resume() {
        if (!polling) {
            polling = true;
            ui.post(poll);
        }
    }

    void pause() {
        polling = false;
        ui.removeCallbacks(poll);
    }

    /** The image set's check reads the manifest and the sizes of 22 files: off the UI thread. */
    private void check() {
        if (checking) {
            return;
        }
        checking = true;
        final File root = HostedRun.root(activity);
        final boolean engine = HostedRun.engineFile(activity).isFile();
        final File dataDir = HostedRun.data(root);
        final CrashReport.Record had = crash;
        final Bitmap hadShot = shot;
        final long hadShotTime = shotTime;
        new Thread(() -> {
            // the record is read again only when the notice changed (it is up to 200 KB)
            CrashReport.Record rec = CrashReport.pendingCached(activity, HostedService.OS, had);
            // the set against this build's pins; first, because it also finishes what a kill left of an update before the set is read
            PhoneSetupHosted.UpdateState us = PhoneSetupHosted.updateState(activity);
            // the store against the set's seed: one manifest, one record, two file times
            HostedStoreSeed.Finding sf = HostedStoreSeed.check(root);
            HostedImage.Check image = HostedImage.check(HostedRun.image(root));
            boolean filesIn = PhoneSetupHosted.installed(activity);
            // (macOS's run is not this panel's: idle here, and the start's one-at-a-time check says why)
            String state = HostedService.state(HostedSystem.IOS27);
            // the phone's checks (the engine's self-check runs once and is kept) and the limit's switch: not on the UI thread
            HostedGate.Verdict gate = HostedDevice.check(activity);
            HostedPhantom.State ls = HostedPhantomAccess.state(activity, false);
            // what the last rooted session's .ipa installer said (Ipa27): taken into the list once, and told once
            String ipaSaid = HostedService.running() ? "" : Ipa27.absorbRooted(Ipa27.dir(root), s -> AppLog.note(activity, s));
            if (!ipaSaid.isEmpty()) {
                activity.runOnUiThread(() -> Toast.makeText(activity, ipaSaid, Toast.LENGTH_LONG).show());
            }
            // the store's blocks are a stat of one file, the free room one statfs
            long data = HostedData.bytes(dataDir, SIZER);
            boolean there = HostedData.exists(dataDir);
            long free = activity.getFilesDir().getUsableSpace();
            // an xnuhost an earlier run left (a look at /proc, only while this app follows none)
            boolean left = HostedService.IDLE.equals(state) && HostedService.leftoverAlive(activity);
            // the device's picture (what iOS 27 last showed in the app), decoded again only when its file changed
            File thumb = HostedThumb.file(root);
            long thumbTime = thumb.lastModified();
            Bitmap picture = thumbTime == 0 ? null : thumbTime == hadShotTime && hadShot != null ? hadShot : BitmapFactory.decodeFile(thumb.getPath());
            ui.post(() -> {
                checking = false;
                shot = picture;
                shotTime = picture == null ? 0 : thumbTime;
                verdict = gate;
                limit = ls;
                dataBytes = data;
                dataThere = there;
                setThere = image.ok || filesIn;
                freeBytes = free;
                leftover = left;
                update = us;
                seedFinding = sf;
                crash = rec;
                apply(state, image, engine, filesIn);
                // worked out off the UI thread at most once a minute (at once after a change), else the kept answer at once
                WorksReport.refresh(activity, this::showWorks);
            });
        }, "hosted-panel").start();
    }

    private void apply(String state, HostedImage.Check image) {
        apply(state, image, HostedRun.engineFile(activity).isFile(), false);
    }

    /** The setup of iOS 27's files runs (or is paused): SetupService's state, as the home screen reads the others'. */
    private static boolean setupRuns() {
        return SetupService.state.running && SetupService.HOSTED27.equals(SetupService.state.target);
    }

    /**
     * @filesIn: every setup step is done (PhoneSetupHosted.installed), which is not yet a set that starts (@image).
     * Works out the card's old state as it always did; what it used to write into the card's widgets it keeps for the page: the
     * state's kind and its one line (lineText), the primary button's word, whether a Turn off / Stop link is there, the device's
     * picture, and the old "Details" paragraph (@full).
     */
    private void apply(String state, HostedImage.Check image, boolean engine, boolean filesIn) {
        if (limitChecking && HostedService.IDLE.equals(state)) {
            showLimitChecking();
            return;
        }
        boolean up = !HostedService.IDLE.equals(state);
        boolean starting = HostedService.STARTING.equals(state), stopping = HostedService.STOPPING.equals(state);
        String err = HostedService.startError(HostedSystem.IOS27);
        String ended = HostedService.lastEnd(activity);
        String last = err != null ? activity.getString(R.string.hosted_panel_did_not_run_status, firstLines(err, 2)) : ended.isEmpty() ? ""
                : HostedData.lastRunLine(ended, HostedService.lastEndAt(activity), System.currentTimeMillis(), java.time.ZoneId.systemDefault());
        // the menu has iOS 27's settings (screen, small window) and the erase: there once a set that starts is on the phone
        // (@image is null in the first, empty fill before the check has run)
        menuShown = image != null && image.ok || up || dataThere;
        if (up) {
            ready = true;
            opensSetup = false;
            opensUpdate = false;
            problem = "";
            String low = HostedData.panelLow(freeBytes);
            boolean clearing = starting && HostedService.clearing();
            kind = stopping ? SystemLine.Kind.STOPPING : starting ? SystemLine.Kind.STARTING : SystemLine.Kind.RUNNING;
            say(clearing ? HostedLeftover.CLEARING : stopping ? activity.getString(R.string.hosted_panel_saving_data_status)
                            : starting ? activity.getString(R.string.hosted_panel_first_picture_status)
                            : low != null ? low : dataBytes > 0 ? activity.getString(R.string.hosted_panel_data_size_status, HostedData.size(dataBytes)) : "",
                    clearing ? HostedLeftover.CLEARING : stopping ? activity.getString(R.string.hosted_panel_stopping_detail_body)
                            : starting ? activity.getString(R.string.hosted_panel_starting_detail_body) + dataText(false, "\n", "")
                            : dataText(true, "", ""));
            // (a running iOS keeps its size in Details: the page's line is the time it has run; a low room is said in the line)
            if (kind == SystemLine.Kind.RUNNING) {
                lineText = low != null ? low : "";
            }
            primaryLabel = activity.getString(R.string.hosted_panel_open_button);
            stopVisible = !stopping;
            show(shot, true);
        } else if (setupRuns()) {
            // the setup that makes the set runs: how far it is, and the button opens its page
            SetupService.State s = SetupService.state;
            // (an update of a finished set has no step count: every step of the set is done, it makes two or three of them again)
            boolean updating = SetupService.hostedUpdate();
            String progress = updating ? null : SetupState.runningHosted(activity);
            ready = false;
            opensSetup = true;
            opensUpdate = false;
            problem = "";
            String now = s.held && s.holdNote != null ? s.holdNote : s.text;
            // (the setup's own page, behind "Show", has all of it: no Details here)
            String all = (progress == null ? "" : progress) + (now.isEmpty() ? "" : (progress == null ? "" : "\n") + now);
            kind = SystemLine.Kind.SETTING_UP;
            String label = s.paused ? activity.getString(R.string.setup_hosted_paused_status)
                    : updating ? HostedUpdate.RUNNING : activity.getString(R.string.hosted_panel_setting_up_status);
            say(progress == null || progress.isEmpty() ? label
                    : activity.getString(R.string.hosted_panel_setting_up_progress_status, label, progress), all);
            primaryLabel = activity.getString(R.string.hosted_panel_show_button);
            stopVisible = false;
            // an update works on a set that is there, a first setup has no iPhone yet
            show(updating ? shot : null, updating);
        } else if (image == null) {
            // before the first check (it runs off the UI thread)
            ready = false;
            opensSetup = false;
            opensUpdate = false;
            problem = "";
            kind = SystemLine.Kind.CHECKING;
            say("", "");
            primaryLabel = "Start";
            stopVisible = false;
            show(shot, shot != null);
        } else {
            String why = verdict == null ? null : verdict.problem();
            boolean needsSet = false;
            if (why == null && !image.ok) {
                // the set is missing or not whole: Set up makes it (and a set copied in by hand works as well)
                needsSet = true;
                why = HostedSetupText.panelDetail(filesIn, image.problem, HostedRun.image(HostedRun.root(activity)).getPath());
            } else if (why == null && !engine) {
                why = activity.getString(R.string.hosted_panel_no_engine_error, HostedRun.ENGINE);
            }
            // the set is whole and this phone can run it, but its kernel or seed is not the one this build makes: the update
            // comes before a start (unless the user chose to start without it, after one that did not finish)
            PhoneSetupHosted.UpdateState us = update;
            boolean needsUpdate = why == null && us != null && us.needed() && !us.waived;
            if (needsUpdate) {
                why = HostedUpdate.panelText(us.action, us.plan, us.unfinished == null ? null : firstLines(us.unfinished, 2), us.fetches, us.inputBytes);
            }
            ready = why == null;
            opensSetup = needsSet;
            opensUpdate = needsUpdate;
            problem = why == null ? "" : why;
            // what about a set that starts is not this build's and stays so (a seed held for the iPhone's data, a kernel of the user's)
            String setNote = ready && us != null ? HostedUpdate.readyNote(us.action, us.waived) : null;
            // a start that would (or may) erase the iPhone asks first: the line says so before the tap
            HostedStoreSeed.Finding sf = seedFinding;
            if (ready && sf != null && sf.asks()) {
                setNote = (setNote == null ? "" : setNote + "\n") + HostedStoreSeed.panelLine(sf);
            }
            String what = image.ok ? image.name + " \u00b7 " + HostedImage.gb(image.bytes) + "\n" + dataText(false, "", "\n") : "";
            // a phone that passes the gate but was not tried says so; and Android's child process limit, which Start deals with
            String note = ready && verdict != null && verdict.note != null ? "\n" + verdict.note : "";
            String warn = ready ? HostedLimitText.panelWarning(limit, HostedSystem.IOS27) : null;
            // everything the card used to spell out, now behind "Details", the start mode's sentence first
            String all = StartChoice.subtitle(keptMode()) + "\n\n" + (why != null ? why : what
                    + activity.getString(R.string.hosted_panel_ready_boot_body, HostedPrefs.ramMiB(activity) / 1024)
                    + note + (warn == null ? "" : "\n" + warn) + (setNote == null ? "" : "\n" + setNote))
                    + (last.isEmpty() ? "" : "\n" + last);
            String line;
            if (needsUpdate) {
                line = us.unfinished != null ? HostedUpdate.LAST_TRY_LINE : HostedUpdate.cardLine(us.action, us.plan, us.fetches, us.inputBytes);
            } else if (why != null) {
                line = HostedCard.first(why);
            } else if (err != null) {
                line = HostedCard.first(firstLines(err, 1));
            } else {
                line = HostedCard.chipLine(Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : null, verdict != null && verdict.cpuDraw);
            }
            // the page's state: the first that applies
            if (needsSet) {
                kind = SystemLine.Kind.NOT_THERE;
                line = HostedCard.GET_HINT;
            } else if (needsUpdate) {
                kind = SystemLine.Kind.UPDATE;
            } else if (!ready) {
                kind = SystemLine.Kind.NOT_READY;
            } else if (crash != null) {
                // it ended by itself and has not started again (the old "Report this crash" line)
                kind = SystemLine.Kind.STOPPED;
                line = HostedHomeState.crashLine(crash.cause);
            } else if (err != null) {
                kind = SystemLine.Kind.FAILED;
            } else {
                kind = SystemLine.Kind.READY;
            }
            say(line, all);
            // a phone that is out gets "Check again": the engine's check is kept per app version, engine and OS build
            primaryLabel = needsSet ? "Set up" : needsUpdate ? HostedUpdate.BUTTON : ready ? "Start"
                    : activity.getString(R.string.hosted_limit_check_again_button);
            stopVisible = false;
            // (the iPhone is there when its set is, whatever the state says about starting it)
            show(image.ok ? shot : null, image.ok);
            if (leftover) {
                // an xnuhost from before is alive and nothing here follows it: not a plain "Start". Stop ends it; Start ends it first
                kind = SystemLine.Kind.LEFTOVER;
                say(HostedLeftover.PANEL_LINE, HostedLeftover.PANEL_DETAILS + (all.isEmpty() ? "" : "\n\n" + all));
                stopVisible = true;
            }
        }
        changed();
    }

    /** The device's picture and whether it is drawn whole (its files are on the phone). */
    private void show(Bitmap picture, boolean present) {
        devicePresent = present;
        shot = picture;
    }

    /** The data line (and the low-room line while a run is low) between @before and @after; "" before the first check. */
    private String dataText(boolean withLow, String before, String after) {
        if (dataBytes < 0) {
            return "";
        }
        String low = withLow ? HostedData.panelLow(freeBytes) : null;
        return before + HostedData.panelLine(dataBytes, freeBytes) + (low == null ? "" : "\n" + low) + after;
    }

    /** The page's one line (@line) and the old "Details" paragraph (@all, the sheet's sentence while it says more than the line). */
    private void say(String line, String all) {
        lineText = line == null ? "" : line;
        full = all == null || !HostedCard.more(all, line) ? "" : all;
    }

    private static String firstLines(String s, int n) {
        String[] l = s.split("\n");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.length && i < n; i++) {
            b.append(i > 0 ? "\n" : "").append(l[i]);
        }
        return b.toString();
    }

    // -- the button

    private void primaryAction() {
        if (erasing) {
            return;
        }
        if (HostedService.running(HostedSystem.IOS27)) {
            activity.startActivity(new Intent(activity, HostedScreenActivity.class));
            return;
        }
        if (opensSetup) {
            activity.startActivity(new Intent(activity, SetupActivity.class).putExtra(SetupActivity.EXTRA_HOSTED, true));
            return;
        }
        if (opensUpdate) {
            startUpdate();
            return;
        }
        if (!ready) {
            // not ready: the checks run again, the engine's kept answer forgotten (HostedDevice.recheck), and the panel says what is
            // still wrong; the reasons are in its detail line
            Toast.makeText(activity, R.string.hosted_panel_rechecking_toast, Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                HostedDevice.recheck(activity);
                ui.post(this::check);
            }, "hosted-recheck").start();
            return;
        }
        if (SetupService.busy()) {
            Toast.makeText(activity, activity.getString(R.string.hosted_limit_only_one_toast, HostedRules.onlyOne(HostedSystem.IOS27, null)), Toast.LENGTH_LONG).show();
            return;
        }
        if (limitChecking) {
            return;
        }
        // a start that would erase the iPhone (the guest's kernel does when the set's seed is not the one the store was started from)
        // is asked first, in either mode; the starts ask the same rule again, so a stale answer here still ends in words
        HostedStoreSeed.Finding sf = seedFinding;
        if (sf != null && sf.asks()) {
            HostedSeedAsk.ask(activity, sf, dataBytes, () -> {
                seedFinding = null;
                startChosen();
            });
            return;
        }
        startChosen();
    }

    /** The first Start asks on every phone (a root can be hidden from what RootDetect sees); later ones go the kept way. */
    private void startChosen() {
        switch (StartChoice.atStart(keptMode())) {
            case WITH_ROOT:
                startWithRoot(StartChoice.Origin.KEPT);
                break;
            case WITHOUT_ROOT:
                startWithoutRoot();
                break;
            default:
                chooseMode();
        }
    }

    /**
     * The set's update (PhoneSetupHosted.update, in the setup's service): its kernel, or its seed, made again for this build
     * beside the set and put in place in one go. The panel follows it as it follows a setup; a Cancel or a failure leaves iOS 27
     * as it was.
     */
    private void startUpdate() {
        if (HostedService.running() || SetupService.busy()) {
            Toast.makeText(activity, activity.getString(R.string.hosted_limit_only_one_toast,
                    HostedRules.onlyOne(HostedSystem.IOS27, HostedService.running() ? HostedService.system() : null)), Toast.LENGTH_LONG).show();
            return;
        }
        try {
            SetupService.startHostedUpdate(activity);
        } catch (RuntimeException e) {
            Toast.makeText(activity, activity.getString(R.string.hosted_panel_update_failed_toast, e.getMessage()), Toast.LENGTH_LONG).show();
        }
        check();
    }

    /**
     * "Start without the update", offered in the menu once an update did not finish (it failed or was cancelled): the old set
     * still starts, and a phone that cannot fetch the kernel files must not lose iOS 27 to an app update. The choice holds for
     * what was found (PhoneSetupHosted.waive) and the start goes on at once.
     */
    private void askWaive(PhoneSetupHosted.UpdateState us) {
        new Ask(activity)
                .setTitle(HostedUpdate.WAIVE_TITLE)
                .setMessage(HostedUpdate.WAIVE_TEXT)
                .setPositiveButton(HostedUpdate.WAIVE_YES, (d, w) -> {
                    if (!opensUpdate) {
                        return;         // the panel moved on while the question stood (an update began, the set changed)
                    }
                    PhoneSetupHosted.waive(activity, us);
                    // the update was all that stood before a start (opensUpdate says so)
                    opensUpdate = false;
                    ready = true;
                    primaryAction();
                    check();
                })
                .setNegativeButton(activity.getString(R.string.common_cancel), null)
                .show();
    }

    private StartChoice.Mode keptMode() {
        return StartChoice.Mode.of(new RootedPrefs(activity).startMode());
    }

    private void keep(StartChoice.Mode m) {
        new RootedPrefs(activity).setStartMode(m.word);
        // (the card's line names the mode: the next check, a poll away, writes it)
    }

    /** The rootless start: the child process limit first, then the memory sheet and the service. */
    private void startWithoutRoot() {
        startWithoutRoot(false);
    }

    /** @param afterFix root just gave the Data store back: a store that is still foreign is then told, not fixed again. */
    private void startWithoutRoot(boolean afterFix) {
        if (limitChecking) {
            return;
        }
        // reached from the dialogs as well, so the one-at-a-time rule is looked at again
        if (HostedService.running() || SetupService.busy()) {
            Toast.makeText(activity, activity.getString(R.string.hosted_limit_only_one_toast,
                    HostedRules.onlyOne(HostedSystem.IOS27, HostedService.running() ? HostedService.system() : null)), Toast.LENGTH_LONG).show();
            return;
        }
        // the rooted mode may have left the Data store's files with root's owner: the app could not open them
        if (RootedStore.foreign(HostedRun.data(HostedRun.root(activity)))) {
            if (afterFix) {
                new Ask(activity).setTitle(RootedStore.title(HostedSystem.IOS27))
                        .setMessage(activity.getString(R.string.hosted_panel_store_still_root_message))
                        .setPositiveButton(activity.getString(R.string.common_ok), null).show();
            } else if (new RootedPrefs(activity).grantedBefore()) {
                fixStoreThenStart();
            } else {
                new Ask(activity).setTitle(RootedStore.title(HostedSystem.IOS27)).setMessage(RootedStore.text(HostedSystem.IOS27))
                        .setPositiveButton(RootedStore.OPEN, (d, w) -> activity.startActivity(new Intent(activity, RootedActivity.class)))
                        .setNegativeButton(RootedStore.CANCEL, null)
                        .show();
            }
            return;
        }
        // Android's child process limit first (HostedPhantom): with it on, iOS 27 is cut off within moments, so the start
        // is a screen with the steps instead. It may ask adb through the Wireless debugging pairing: off the UI thread.
        limitChecking = true;
        showLimitChecking();
        new Thread(() -> {
            HostedPhantom.State ls = HostedPhantomAccess.state(activity, true);
            activity.runOnUiThread(() -> {
                limitChecking = false;
                limit = ls;
                if (activity.isFinishing()) {
                    return;
                }
                if (HostedPhantom.opensLimitScreen(ls)) {
                    // the steps to lift it, or (where it cannot be lifted) the warning, which has the start of its own
                    activity.startActivity(new Intent(activity, HostedLimitActivity.class));
                    check();
                    return;
                }
                askAndStart();
            });
        }, "hosted-limit").start();
    }

    /** Root was allowed before: it gives the Data store back to the app (RootedJob.fixStore), and the start goes on after it. */
    private void fixStoreThenStart() {
        if (RootedJob.state().busy()) {
            Toast.makeText(activity, R.string.hosted_panel_rooted_busy_toast, Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(activity, R.string.hosted_panel_fixing_store_toast, Toast.LENGTH_LONG).show();
        final RootedJob.Listener[] me = new RootedJob.Listener[1];
        final boolean[] sawBusy = {false};
        me[0] = s -> {
            if (s.busy()) {
                sawBusy[0] = true;
                return;
            }
            if (!sawBusy[0]) {
                return;
            }
            RootedJob.unlisten(me[0]);
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            if (s.failed) {
                new Ask(activity).setTitle(RootedStore.title(HostedSystem.IOS27))
                        .setMessage(s.message == null ? activity.getString(R.string.hosted_panel_fix_store_failed_message) : s.message)
                        .setPositiveButton(activity.getString(R.string.common_ok), null).show();
            } else {
                startWithoutRoot(true);
            }
        };
        RootedJob.listen(me[0]);
        if (!RootedJob.fixStore(activity)) {
            RootedJob.unlisten(me[0]);
            Toast.makeText(activity, R.string.hosted_panel_rooted_busy_toast, Toast.LENGTH_LONG).show();
        }
    }

    /** The first Start: with root (RootedActivity) or without (the hosted start); without root is kept at once. */
    private void chooseMode() {
        Ask q = new Ask(activity);
        // while memory is tight the question carries the memory line (no second question for it)
        View mem = StartConfirm.memoryView(activity, HostedSystem.IOS27);
        if (mem != null) {
            q.setView(mem);
        }
        q.setOnCancelListener(d -> LowMemory.clearAsked())
                .setTitle(StartChoice.TITLE)
                .setMessage(StartChoice.question(RootedDevice.flagsHere()))
                .setPositiveButton(StartChoice.WITH_ROOT, (d, w) -> {
                    LowMemory.clearAsked();     // the rooted mode sizes its own session
                    startWithRoot(StartChoice.Origin.QUESTION);
                })
                .setNegativeButton(StartChoice.WITHOUT_ROOT, (d, w) -> {
                    keep(StartChoice.Mode.ROOTLESS);
                    startWithoutRoot();
                })
                .setNeutralButton(StartChoice.CANCEL, (d, w) -> LowMemory.clearAsked())
                .show();
    }

    /**
     * With root, from the question, a kept rooted Start or the menu's switch (@from): on a phone the rooted mode has a port
     * for, asks su once whatever RootDetect saw (the root manager's question comes now). Allowed: the rooted mode is kept,
     * and a Start opens the rooted screen, which starts on its own (the switch offers that). Not allowed: why, Try again,
     * and (not from the switch) the start without root. The child process limit is a rootless matter and is not checked here.
     */
    private void startWithRoot(StartChoice.Origin from) {
        RootedDevice.Phone phone = RootedDevice.here();
        MadeUpFlow.restore(activity);
        String noPort = RootedDevice.whyNot(phone);
        if (noPort != null) {
            if (RootedDevice.mayMakeUp(phone) && MadeUp.refusedFloors(phone) == null) {
                // no port, and nothing known against the phone: the experimental way with a port made up from the phone itself
                MadeUpFlow.offer(activity, () -> startWithRoot(from),
                        from == StartChoice.Origin.SWITCH ? null : () -> {
                            keep(StartChoice.afterFallback(from));
                            startWithoutRoot();
                        },
                        text -> fallBackDialog(StartChoice.NO_PORT_TITLE, StartChoice.noPortText(text, from, HostedSystem.IOS27), from, false, true));
                return;
            }
            fallBackDialog(StartChoice.NO_PORT_TITLE, StartChoice.noPortText(noPort, from, HostedSystem.IOS27), from, false, true);
            return;
        }
        // the maintainer's flags file on GitHub (it can only warn or stop), read now; unreadable: the port file's own flags count
        final PortFile port = RootedDevice.portOf(phone);
        final Ask.Shown checking = new Ask(activity).setTitle(StartChoice.PORT_CHECK_TITLE)
                .setMessage(StartChoice.PORT_CHECK_TEXT).setCancelable(false).create();
        checking.setCanceledOnTouchOutside(false);
        checking.show();
        new Thread(() -> {
            PortRemote.Flags remote = PortRemote.fetch();
            activity.runOnUiThread(() -> {
                if (checking.isShowing()) {
                    checking.dismiss();
                }
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                withFlags(PortFlags.of(port, Build.VERSION.SDK_INT, PortRemote.flagOf(remote, port)), from);
            });
        }, "port-flags").start();
    }

    /** What the port says: held by its maintainer (no start), or a warning (an Android version it was not run on, or the maintainer's). */
    private void withFlags(PortFlags flags, StartChoice.Origin from) {
        if (flags.blocked()) {
            portDialog(StartChoice.BLOCKED_TITLE, StartChoice.blockedText(flags), flags, from, false);
            return;
        }
        if (flags.warns()) {
            portDialog(StartChoice.warnTitle(flags), StartChoice.warnText(flags), flags, from, true);
            return;
        }
        askRoot(from);
    }

    /**
     * A port's flag in a dialog: Request a port update, and what is left (the start without root, or from the menu's switch
     * nothing). With @tryAnyway (a warning, not a block) the rooted start goes on from the first button.
     */
    private void portDialog(String title, String text, PortFlags flags, StartChoice.Origin from, boolean tryAnyway) {
        Ask b = new Ask(activity).setTitle(title).setMessage(text);
        String why = flags.blocked() ? flags.needsUpdate : StartChoice.warnText(flags);
        // a made-up port has no file to update: what is asked for is a port for the phone
        final String ask = flags.port.auto ? StartChoice.REQUEST_PORT : StartChoice.REQUEST_UPDATE;
        final Runnable request = () -> {
            if (flags.port.auto) {
                PortRequestFlow.forNewPort(activity);
            } else {
                PortRequestFlow.forUpdate(activity, flags.port, why);
            }
        };
        if (tryAnyway) {
            b.setPositiveButton(StartChoice.TRY_ANYWAY, (d, w) -> askRoot(from));
            b.setNegativeButton(ask, (d, w) -> request.run());
            b.setNeutralButton(StartChoice.CANCEL, null);
        } else if (from == StartChoice.Origin.SWITCH) {
            b.setPositiveButton(ask, (d, w) -> request.run());
            b.setNegativeButton(StartChoice.CANCEL, null);
        } else {
            b.setPositiveButton(ask, (d, w) -> request.run());
            b.setNegativeButton(StartChoice.START_WITHOUT_ROOT, (d, w) -> {
                keep(StartChoice.afterFallback(from));
                startWithoutRoot();
            });
            b.setNeutralButton(StartChoice.CANCEL, null);
        }
        b.show();
    }

    /** The phone has a port that may start: busy checks, then root's question. */
    private void askRoot(StartChoice.Origin from) {
        String busy = RootedBusy.now(activity);
        if (busy != null) {
            new Ask(activity).setTitle(activity.getString(R.string.home_not_now_button)).setMessage(busy)
                    .setPositiveButton(activity.getString(R.string.common_ok), null).show();
            return;
        }
        if (RootedJob.state().busy()) {
            // the rooted mode is doing something: its screen shows what
            activity.startActivity(new Intent(activity, RootedActivity.class));
            return;
        }
        final boolean[] cancelled = {false};
        final Ask.Shown asking = new Ask(activity)
                .setTitle(StartChoice.ASKING_TITLE)
                .setMessage(StartChoice.ASKING_TEXT)
                .setCancelable(false)
                .setNegativeButton(StartChoice.CANCEL, null)
                .create();
        asking.setCanceledOnTouchOutside(false);
        // the grant goes on by itself when cancelled; only its answer is forgotten
        final RootedJob.Listener[] me = new RootedJob.Listener[1];
        final boolean[] sawGranting = {false};
        me[0] = s -> {
            if (s.phase == RootedJob.Phase.GRANTING) {
                sawGranting[0] = true;
                return;
            }
            if (!sawGranting[0]) {
                return;
            }
            RootedJob.unlisten(me[0]);
            if (asking.isShowing()) {
                asking.dismiss();
            }
            if (cancelled[0] || activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            if (StartChoice.afterGrant(s.grant) == StartChoice.Next.ROOTED_SCREEN) {
                keep(StartChoice.Mode.ROOTED);
                if (from == StartChoice.Origin.SWITCH) {
                    new Ask(activity)
                            .setTitle(StartChoice.NOW_ROOTED_TITLE)
                            .setMessage(StartChoice.NOW_ROOTED_TEXT)
                            .setPositiveButton(StartChoice.START_NOW, (d, w) -> primaryAction())
                            .setNegativeButton(StartChoice.LATER, null)
                            .show();
                } else {
                    activity.startActivity(new Intent(activity, RootedActivity.class).putExtra(RootedActivity.EXTRA_START, true));
                }
            } else {
                fallBackDialog(StartChoice.noRootTitle(s.grant), StartChoice.noRootText(s.grant, from, HostedSystem.IOS27), from, true, false);
            }
        };
        asking.setOnShowListener(d -> asking.getButton(DialogInterface.BUTTON_NEGATIVE).setOnClickListener(v -> {
            cancelled[0] = true;
            RootedJob.unlisten(me[0]);
            asking.dismiss();
        }));
        asking.show();
        RootedJob.listen(me[0]);
        RootedJob.grant(activity);
    }

    /**
     * Root could not be used (@retry: Try again asks su once more) or the phone has no port: the start without root
     * (keeping the mode StartChoice.afterFallback gives), unless this came from the menu's switch, where nothing starts.
     */
    private void fallBackDialog(String title, String text, StartChoice.Origin from, boolean retry, boolean requestPort) {
        Ask b = new Ask(activity).setTitle(title).setMessage(text);
        if (from == StartChoice.Origin.SWITCH) {
            if (retry) {
                b.setPositiveButton(StartChoice.TRY_AGAIN, (d, w) -> startWithRoot(from)).setNegativeButton(StartChoice.CANCEL, null);
            } else {
                b.setPositiveButton(activity.getString(R.string.common_ok), null);
                if (requestPort) {
                    b.setNegativeButton(StartChoice.REQUEST_PORT, (d, w) -> PortRequestFlow.forNewPort(activity));
                }
            }
        } else {
            b.setPositiveButton(StartChoice.START_WITHOUT_ROOT, (d, w) -> {
                keep(StartChoice.afterFallback(from));
                startWithoutRoot();
            });
            if (retry) {
                b.setNegativeButton(StartChoice.TRY_AGAIN, (d, w) -> startWithRoot(from));
            } else if (requestPort) {
                b.setNegativeButton(StartChoice.REQUEST_PORT, (d, w) -> PortRequestFlow.forNewPort(activity));
            }
            b.setNeutralButton(StartChoice.CANCEL, null);
        }
        b.show();
    }

    /** At the Start tap, before the (possibly slow) read: the panel says so, and the poll's redraws keep saying it until the read is done. */
    private void showLimitChecking() {
        kind = SystemLine.Kind.STARTING;
        say(activity.getString(R.string.hosted_panel_checking_limit_status), "");
        primaryLabel = "";
        stopVisible = false;
        changed();
    }

    /** The memory sheet, then the service and the screen. */
    private void askAndStart() {
        HostedCpuDraw.askThen(activity, this::askMemoryAndStart);
    }

    private void askMemoryAndStart() {
        LowMemory.askBeforeStart(activity, "iOS 27", HostedPrefs.needBytes(HostedPrefs.ramMiB(activity)), () -> {
            try {
                HostedService.start(activity);
                activity.startActivity(new Intent(activity, HostedScreenActivity.class));
            } catch (RuntimeException e) {
                Toast.makeText(activity, activity.getString(R.string.hosted_limit_start_failed_toast, HostedSystem.IOS27.name, e.getMessage()),
                        Toast.LENGTH_LONG).show();
            }
            check();
        });
    }

    // -- the Details sheet's rows (what the card's corner menu and its extra lines held)

    /**
     * What is rarely needed for iOS 27, as the other panels' menus have it: its start mode (with or without root), its screen,
     * its small window, erasing it; and the lines the card carried under its state: the crash report, the works report's offer.
     */
    /** The display page's row: its label says the size, the UI size and the quality (2x or full) chosen now. */
    private Row displayRow() {
        return Row.of(HostedDisplay.menuItem(HostedPrefs.displaySize(activity),
                HostedDisplay.plan(HostedPrefs.displaySize(activity), HostedPrefs.displayZoom(activity), HostedPrefs.renderFast(activity),
                        HostedDisplay.panel(activity)).zoom,
                HostedPrefs.renderFast(activity)), "", () -> activity.startActivity(new Intent(activity, HostedDisplayActivity.class)));
    }

    private Row ipaRow() {
        return Row.of(activity.getString(R.string.ipa27_menu_label), "", () -> activity.startActivity(new Intent(activity, Ipa27Activity.class)));
    }

    /**
     * Under the button, while iOS 27's files are there and no setup runs: installing apps and its display, the two Details rows
     * people looked for and did not find behind "Details". Short words here; the rows in Details keep their long ones.
     */
    @Override
    public List<Row> quickRows() {
        List<Row> rows = new ArrayList<>();
        if (menuShown && setThere && !setupRuns()) {
            rows.add(new Row(activity.getString(R.string.hosted_panel_quick_ipa_label), "", ipaRow().action, false));
            rows.add(new Row(activity.getString(R.string.hosted_panel_quick_display_label), "", displayRow().action, false));
            // the frame rate, by its value: 60 Hz is the default and the page says so
            rows.add(new Row(HostedPrefs.frameRateQuick(HostedPrefs.hz60(activity, HostedSystem.IOS27)), "", this::chooseFrameRate, false));
        }
        return rows;
    }

    @Override
    public List<Row> detailRows() {
        List<Row> rows = new ArrayList<>();
        final StartChoice.Mode kept = keptMode();
        // a set that is not this build's: the update itself once the user starts without it (the button is Start then), and the
        // way past an update that did not finish
        final PhoneSetupHosted.UpdateState us = update;
        if (us != null && us.needed() && !setupRuns() && !HostedService.running()) {
            if (us.waived) {
                rows.add(Row.of(HostedUpdate.MENU_UPDATE, "", this::startUpdate));
            } else if (us.unfinished != null) {
                rows.add(Row.of(HostedUpdate.WAIVE_ITEM, "", () -> askWaive(us)));
            }
        }
        // the crash of its own (the old "Report this crash" line), while it stands
        if (crash != null) {
            rows.add(Row.of(HostedHomeState.REPORT_CRASH, "", () -> CrashReport.show(activity, crash)));
        }
        if (menuShown) {
            rows.add(Row.of(StartChoice.switchLabel(kept), HostedCard.modeWord(kept), () -> switchMode(kept)));
            // the rooted mode's own screen (set up, status, logs, the Data store fix): where root is in play
            if (kept == StartChoice.Mode.ROOTED || new RootedPrefs(activity).grantedBefore()) {
                rows.add(Row.of(activity.getString(R.string.hosted_panel_rooted_settings_row), "",
                        () -> activity.startActivity(new Intent(activity, RootedActivity.class))));
            }
            // iOS 27's display has a page of its own (HostedDisplayActivity)
            rows.add(displayRow());
            rows.add(Row.of(HostedPrefs.frameRateMenu(HostedPrefs.hz60(activity, HostedSystem.IOS27)), "", this::chooseFrameRate));
            rows.add(HostedFastMemory.row(activity, HostedSystem.IOS27, this::changed));
            rows.add(Row.of(HostedBar.slimMenu(HostedBar.slim(activity)), "", () -> HostedBar.askSlim(activity, this::changed)));
            if (activity.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
                rows.add(Row.of(SmallWindow.menuItem(HostedPrefs.smallWindow(activity)), "", this::chooseSmallWindow));
            }
            // the two smoothness switches of the start (HostedPacing), off unless turned on
            rows.add(Row.of(HostedPacing.pacingMenu(HostedPrefs.pacing(activity)), "", this::choosePacing));
            rows.add(Row.of(HostedPacing.lockMenu(HostedPrefs.vsyncLock(activity)), "", this::chooseLock));
            rows.add(Row.of(HostedData.sizeMenu(HostedPrefs.dataGib(activity)), "", this::chooseDataSize));
            // the guest RAM of the mode without root, also before the first Start's question (StartChoice.offersRam)
            if (StartChoice.offersRam(kept)) {
                rows.add(Row.of(HostedRam.menu(HostedSystem.IOS27, HostedPrefs.ramMiB(activity)), "", this::chooseRam));
            }
            // apps from .ipa files: picked here, installed by iOS 27 at its next start (Ipa27)
            if (setThere && !setupRuns()) {
                rows.add(ipaRow());
            }
        }
        // the works report, whenever a good run of this app version is kept (the menu's rule), or its offer stands (the quiet line's)
        if (WorksOffer.menuEntry(WorksReport.run(activity, WorksReport.guestKey(HostedService.OS)), WorksReport.version(activity))
                || WorksReport.offered(HostedService.OS)) {
            rows.add(Row.of(WorksOffer.MENU_ITEM, "", () -> WorksReport.show(activity, TestedPhones.IOS27, this::showWorks)));
        }
        if (menuShown) {
            rows.add(Row.of(activity.getString(R.string.hosted_panel_show_logs_row), "", () -> HostedGuestPanel.showLogs(activity, HostedSystem.IOS27)));
            // iOS 27's own log, read from the iPhone's data (IosLogShare): for a GitHub issue
            if (dataThere && !setupRuns() && IosLogShare.reader(activity).isFile()) {
                rows.add(Row.of(activity.getString(R.string.ios_log_share_menu_row), "", () -> IosLogShare.ask(activity)));
            }
            // (nothing to erase, or a setup making the files: no erase)
            if (dataThere && !setupRuns()) {
                rows.add(Row.danger(activity.getString(R.string.hosted_panel_erase_iphone_row), this::askErase));
            }
            // last: what the setup screen's Remove does (the set's files, not the iPhone's data)
            if (setThere && !setupRuns() && !removingSet) {
                rows.add(Row.danger(activity.getString(R.string.hosted_panel_remove_from_phone_row), this::askRemoveSet));
            }
        }
        return rows;
    }

    /** The menu's switch: to the mode without root at once; to the rooted mode only once su is allowed (startWithRoot). */
    private void switchMode(StartChoice.Mode kept) {
        if (kept == StartChoice.Mode.ROOTED) {
            keep(StartChoice.Mode.ROOTLESS);
            Toast.makeText(activity, StartChoice.NOW_ROOTLESS, Toast.LENGTH_LONG).show();
            return;
        }
        startWithRoot(StartChoice.Origin.SWITCH);
    }

    /** iOS 27's small window (SmallWindow): on or off; the open screen reads it within a third of a second. */
    private void chooseSmallWindow() {
        boolean on = HostedPrefs.smallWindow(activity);
        new Ask(activity)
                .setTitle(activity.getString(R.string.hosted_panel_small_window_title, SmallWindow.label(on)))
                .setMessage(SmallWindow.explain("iOS 27"))
                .setPositiveButton(activity.getString(on ? R.string.common_turn_off : R.string.common_turn_on),
                        (d, w) -> HostedPrefs.setSmallWindow(activity, !on))
                .setNegativeButton(activity.getString(R.string.common_cancel), null)
                .show();
    }

    /** The frame rate (HostedPrefs.hz60): 60 Hz (the default) or the panel's, with what the panel's costs; kept for the next start. */
    private void chooseFrameRate() {
        final HostedSystem sys = HostedSystem.IOS27;
        boolean on = HostedPrefs.hz60(activity, sys);
        new Ask(activity)
                .setTitle(HostedPrefs.FRAME_RATE_TITLE + ": " + HostedPrefs.frameRateLabel(on))
                .setMessage(HostedPrefs.frameRateExplain(sys))
                .setPositiveButton(activity.getString(on ? R.string.hosted_panel_use_panel_rate_button : R.string.duo_frame_rate_use_60_button), (d, w) -> {
                    HostedPrefs.setHz60(activity, sys, !on);
                    Toast.makeText(activity, HostedPacing.chosen(HostedPrefs.FRAME_RATE_TITLE, HostedPrefs.frameRateLabel(!on),
                            HostedService.running()), Toast.LENGTH_LONG).show();
                    changed();
                })
                .setNegativeButton(activity.getString(R.string.common_cancel), null)
                .show();
    }

    /** Frame pacing (HostedPacing): Off, 1 or 2, kept for the next start. */
    private void choosePacing() {
        String[] labels = HostedPacing.pacingChoices();
        new Ask(activity)
                .setTitle(HostedPacing.PACING_TITLE)
                .setSingleChoiceItems(labels, HostedPrefs.pacing(activity), (d, which) -> {
                    HostedPrefs.setPacing(activity, HostedPacing.MODES[which]);
                    d.dismiss();
                    Toast.makeText(activity, HostedPacing.chosen(HostedPacing.PACING_TITLE, HostedPacing.pacingLabel(HostedPacing.MODES[which]),
                            HostedService.running()), Toast.LENGTH_LONG).show();
                })
                .setNegativeButton(activity.getString(R.string.common_cancel), null)
                .show();
    }

    /** Lock to the panel's refresh (HostedPacing): on or off, kept for the next start. */
    private void chooseLock() {
        boolean on = HostedPrefs.vsyncLock(activity);
        new Ask(activity)
                .setTitle(HostedPacing.LOCK_TITLE + ": " + HostedPacing.lockLabel(on))
                .setMessage(HostedPacing.LOCK_EXPLAIN)
                .setPositiveButton(activity.getString(on ? R.string.common_turn_off : R.string.common_turn_on), (d, w) -> {
                    HostedPrefs.setVsyncLock(activity, !on);
                    Toast.makeText(activity, HostedPacing.chosen(HostedPacing.LOCK_TITLE, HostedPacing.lockLabel(!on),
                            HostedService.running()), Toast.LENGTH_LONG).show();
                })
                .setNegativeButton(activity.getString(R.string.common_cancel), null)
                .show();
    }

    /** The disk size of a new Data store (HostedPrefs.dataGib): a list of HostedData.SIZES_GIB; a store that is there keeps its own. */
    private void chooseDataSize() {
        final int[] sizes = HostedData.SIZES_GIB;
        String[] labels = new String[sizes.length];
        int now = 0;
        for (int i = 0; i < sizes.length; i++) {
            labels[i] = HostedData.sizeLabel(sizes[i]);
            if (sizes[i] == HostedPrefs.dataGib(activity)) {
                now = i;
            }
        }
        new Ask(activity)
                .setTitle(activity.getString(R.string.hosted_panel_data_size_title))
                .setSingleChoiceItems(labels, now, (d, which) -> {
                    HostedPrefs.setDataGib(activity, sizes[which]);
                    d.dismiss();
                    Toast.makeText(activity, HostedData.sizeChosen(sizes[which],
                            HostedData.storeGib(HostedRun.data(HostedRun.root(activity)))), Toast.LENGTH_LONG).show();
                })
                .setNegativeButton(activity.getString(R.string.common_cancel), null)
                .show();
    }

    /**
     * iOS 27's guest RAM (HostedRam.IOS27), the dialog every hosted system has (HostedRamChoice). The start reads it
     * (HostedService, the memory sheet's estimate), so a run that is on keeps its own until the next start.
     */
    private void chooseRam() {
        HostedRamChoice.ask(activity, HostedSystem.IOS27, this::check);
    }

    /**
     * "Remove iOS 27's files?", as the setup screen asks it (SetupHostedScreen): the same refusals, the same dialog and the same
     * removal. When a rooted copy is recorded the dialog adds a line that it stays.
     */
    private void askRemoveSet() {
        if (removingSet) {
            return;
        }
        String no = SetupHostedScreen.removeRefusal(activity, HostedSystem.IOS27);
        if (no != null) {
            Toast.makeText(activity, no, Toast.LENGTH_LONG).show();
            return;
        }
        final Context c = activity.getApplicationContext();
        // what the set takes is a walk over its folders: off the UI thread
        new Thread(() -> {
            long bytes = FileTrees.freedBytes(SetupHostedScreen.removable(c, HostedSystem.IOS27));
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                SetupHostedScreen.askRemove(activity, HostedSystem.IOS27, bytes, RootedRemove.panelExtra(new RootedPrefs(c).stageKnown()), this::removeSet);
            });
        }, "hosted-panel-size").start();
    }

    private void removeSet() {
        removingSet = true;
        SetupHostedScreen.removeFiles(activity.getApplicationContext(), HostedSystem.IOS27, () -> activity.runOnUiThread(() -> {
            removingSet = false;
            check();
        }));
    }

    /** Deletes the Data store (HostedData.erase): iOS 27 starts as new, its image set stays. Not while it runs. */
    private void askErase() {
        if (erasing) {
            return;
        }
        if (HostedService.running()) {
            Toast.makeText(activity, activity.getString(R.string.hosted_panel_turn_off_stop_toast, HostedService.system().name),
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (setupRuns()) {
            return;
        }
        new Ask(activity)
                .setTitle(activity.getString(R.string.hosted_panel_erase_iphone_title))
                // (a seed that was held for this iPhone's data is made again once the data is gone: said before, not after)
                .setMessage(HostedData.eraseMessage(dataBytes)
                        + (update != null && update.action != null && update.action.seedHeld ? "\n\n" + HostedUpdate.ERASE_NOTE : ""))
                .setPositiveButton(activity.getString(R.string.hosted_panel_erase_button), (d, w) -> erase())
                .setNegativeButton(activity.getString(R.string.common_cancel), null)
                .show();
    }

    private void erase() {
        erasing = true;
        new Thread(() -> {
            String result;
            // a start since the question (an adb-driven one, say) would have the guest under the file
            if (HostedService.running() || HostedService.guestAlive(activity)) {
                result = activity.getString(R.string.hosted_seed_running_toast, HostedSystem.IOS27.name);
            } else {
                try {
                    long freed = HostedData.erase(HostedRun.data(HostedRun.root(activity)), SIZER);
                    AppLog.note(activity, "hosted: Data store erased, " + HostedData.size(freed) + " freed");
                    // the device's picture was of that iPhone
                    HostedThumb.file(HostedRun.root(activity)).delete();
                    Ipa27.erased(Ipa27.dir(HostedRun.root(activity)));
                    result = activity.getString(R.string.hosted_panel_iphone_erased_toast, HostedData.size(freed));
                } catch (IOException e) {
                    AppLog.note(activity, "hosted: Data store erase failed: " + e.getMessage());
                    result = activity.getString(R.string.hosted_seed_erase_failed_toast, e.getMessage());
                }
            }
            String text = result;
            activity.runOnUiThread(() -> {
                erasing = false;
                Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
                check();
            });
        }, "hosted-erase").start();
    }
}
