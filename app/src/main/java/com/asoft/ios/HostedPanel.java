package com.asoft.ios;

import android.app.Activity;
import android.app.AlertDialog;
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
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

/**
 * The home screen's panel for iOS 27, the hosted XNU mode (HostedService): in a build that carries its engine, where the phone gate
 * (HostedDevice) says whether this phone can run it, and why not when it cannot. Start first asks about Android's child
 * process limit (HostedPhantom) and opens its screen (HostedLimitActivity) when that is in the way: the steps to lift it, or the
 * warning with its own start on a phone where it cannot be lifted. It starts
 * the mode when the image set is there (HostedImage) and otherwise says what is missing and
 * opens Set up (SetupHostedScreen), which makes the set from Apple's servers; while that setup runs it shows how far it
 * is; while the mode runs it opens the screen (HostedScreenActivity) and stops it. Follows the service and the files
 * itself while its window shows, so MainActivity only adds it. A line under the state says how much room iOS 27's Data store
 * takes and how much the phone has left (HostedData), and the "⋯" corner of the head row erases the iPhone: the Data store goes, so
 * iOS 27 starts as new, while its image set stays. A set that is whole but was made with other pins than this build's (an app
 * update brought a new kernel kit or seed job: HostedCurrency) is shown as "Update needed" with what is not this build's in plain
 * words, and the button runs its update (HostedUpdate, in the setup's service) instead of a start; once an update did not finish,
 * the "⋯" corner offers the start without it. As under the other systems, "Report this crash" shows while an end of its own
 * stands (CrashReport.captureHosted) and the works report's line while its offer does (WorksReport).
 */
final class HostedPanel extends LinearLayout {
    private static final long POLL_MS = 1500;
    /** The device's tint, which Set up's section for iOS 27 (SetupHostedScreen) draws too. */
    static final int[] TINT = {0xffff9a5a, 0xffe8478b, 0xff7a4bd6};

    private final Activity activity;
    private final DeviceView device;
    private final View dot;
    private final TextView status, detail, primary, stop, menu;
    /** "Details": opens what the card no longer spells out (@full), while that says more than the card's own line. */
    private TextView details;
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
    private static final HostedData.Sizer SIZER = PhoneSetup::allocated;
    /** The two lines the other systems' panels have: "Report this crash" (CrashReport.pendingFor) and the works report's offer. */
    private final TextView report, works;
    /** The record "Report this crash" opens, null when none stands. */
    private CrashReport.Record crash;
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!polling) {
                return;
            }
            check();
            postDelayed(this, POLL_MS);
        }
    };

    HostedPanel(Activity a) {
        super(a);
        activity = a;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(dp(18), dp(18), dp(12), dp(18));
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0xff19191c, 0xff111113});
        g.setCornerRadius(dp(26));
        // a faint line in the panel's own colour instead of the grey of the others
        g.setStroke(Math.max(1, dp(0.75f)), 0x66e8478b);
        setBackground(g);

        device = new DeviceView(a, DeviceView.ISLAND, TINT);
        device.setOnClickListener(v -> primaryAction());
        addView(device, new LayoutParams(dp(80), dp(164)));

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(VERTICAL);
        LayoutParams clp = new LayoutParams(0, -2, 1f);
        clp.leftMargin = dp(18);
        addView(col, clp);

        // the name and, beside it, what sets this panel apart from the two below it: it is not emulated
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        col.addView(head);
        TextView title = Ui.text(a, head, "iOS 27", 21, Ui.TEXT);
        title.setTypeface(Ui.MEDIUM);
        // the word in the device's own three colours and with no frame: a framed tag in orange read as a warning beside
        // "Update needed"
        TextView tag = Ui.text(a, head, HostedCard.LABEL, 11f, TINT[1]);
        tag.setTypeface(Ui.MEDIUM);
        tag.setLetterSpacing(0.16f);
        tag.getPaint().setShader(new LinearGradient(0, 0, Math.max(1f, tag.getPaint().measureText(HostedCard.LABEL)), 0, TINT, null,
                Shader.TileMode.CLAMP));
        ((LayoutParams) tag.getLayoutParams()).leftMargin = dp(10);
        head.addView(new View(a), new LayoutParams(0, 1, 1f));
        menu = new TextView(a);
        menu.setText("⋯");        // the "more" corner, as the other panels have it
        menu.setTextSize(22);
        menu.setTextColor(Ui.DIM);
        menu.setGravity(Gravity.CENTER);
        menu.setContentDescription("More for iOS 27");
        menu.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30ffffff), null, Ui.round(a, Color.WHITE, 20)));
        menu.setOnClickListener(v -> showMenu());
        // invisible, not gone: the head row keeps its height when there is nothing to erase
        menu.setVisibility(INVISIBLE);
        head.addView(menu, new LayoutParams(dp(40), dp(40)));
        // where iOS 27 runs, in one line: the phone's own chip by its name (the start mode's sentence is in Details)
        TextView sub = Ui.text(a, col, HostedCard.promise(Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : null), 13f, Ui.DIM);
        sub.setLineSpacing(dp(1.5f), 1f);

        LinearLayout st = new LinearLayout(a);
        st.setOrientation(HORIZONTAL);
        st.setGravity(Gravity.CENTER_VERTICAL);
        dot = new View(a);
        LayoutParams dlp = new LayoutParams(dp(8), dp(8));
        dlp.rightMargin = dp(8);
        st.addView(dot, dlp);
        status = Ui.text(a, st, "", 14.5f, Ui.DIM);
        LayoutParams stlp = Ui.top(dp(8));
        stlp.rightMargin = dp(8);
        col.addView(st, stlp);

        detail = Ui.text(a, col, "", 12.5f, Ui.DIM);
        detail.setLineSpacing(dp(1.5f), 1f);
        // one fact, two lines at the most: the paragraphs are behind "Details"
        detail.setMaxLines(2);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams dtl = Ui.top(dp(8));
        dtl.rightMargin = dp(8);
        detail.setLayoutParams(dtl);

        // as under the other systems: an end of iOS 27's own until it starts again, and the works report's offer
        report = Ui.link(a, "Report this crash", Ui.RED, v -> CrashReport.show(a, crash));
        report.setTextSize(13.5f);
        report.setPadding(0, dp(8), dp(8), dp(2));
        report.setVisibility(GONE);
        col.addView(report, new LayoutParams(-2, -2));

        LinearLayout actions = new LinearLayout(a);
        actions.setOrientation(HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        primary = Ui.capsule(a, "Start", true, v -> primaryAction());
        actions.addView(primary, new LayoutParams(-2, -2));
        stop = Ui.link(a, "Stop", Ui.RED, v -> HostedService.stop(a));
        stop.setVisibility(GONE);
        actions.addView(stop, new LayoutParams(-2, -2));
        details = Ui.link(a, HostedCard.DETAILS, Ui.DIM, v -> showDetails());
        details.setVisibility(GONE);
        actions.addView(details, new LayoutParams(-2, -2));
        col.addView(actions, Ui.top(dp(14)));
        works = Ui.link(a, "Works on this phone? Add it to the list of tested phones.", Ui.LINK,
                v -> WorksReport.show(a, HostedService.OS, this::showWorks));
        works.setTextSize(13.5f);
        works.setPadding(0, dp(10), dp(8), dp(2));
        works.setVisibility(GONE);
        col.addView(works, new LayoutParams(-2, -2));
        apply(HostedService.state(), null);
    }

    /** The works report's line, while its offer for iOS 27 stands (WorksReport.refresh worked it out). */
    private void showWorks() {
        works.setVisibility(WorksReport.offered(HostedService.OS) ? VISIBLE : GONE);
    }

    private int dp(float v) {
        return Ui.dp(activity, v);
    }

    // -- follows the service while the window shows

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) {
            if (!polling) {
                polling = true;
                post(poll);
            }
        } else {
            polling = false;
            removeCallbacks(poll);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        polling = false;
        removeCallbacks(poll);
        super.onDetachedFromWindow();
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
            String pending = CrashReport.pendingId(activity, HostedService.OS);
            CrashReport.Record rec = pending == null ? null : had != null && pending.equals(had.id) ? had
                    : CrashReport.pendingFor(activity, HostedService.OS);
            // the set against this build's pins; first, because it also finishes what a kill left of an update before the set is read
            PhoneSetupHosted.UpdateState us = PhoneSetupHosted.updateState(activity);
            // the store against the set's seed: one manifest, one record, two file times
            HostedStoreSeed.Finding sf = HostedStoreSeed.check(root);
            HostedImage.Check image = HostedImage.check(HostedRun.image(root));
            boolean filesIn = PhoneSetupHosted.installed(activity);
            String state = HostedService.state();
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
            post(() -> {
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
                report.setVisibility(rec == null ? GONE : VISIBLE);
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

    /** @filesIn: every setup step is done (PhoneSetupHosted.installed), which is not yet a set that starts (@image). */
    private void apply(String state, HostedImage.Check image, boolean engine, boolean filesIn) {
        if (limitChecking && HostedService.IDLE.equals(state)) {
            showLimitChecking();
            return;
        }
        boolean up = !HostedService.IDLE.equals(state);
        boolean starting = HostedService.STARTING.equals(state), stopping = HostedService.STOPPING.equals(state);
        String err = HostedService.startError;
        String ended = HostedService.lastEnd(activity);
        String last = err != null ? "Did not run: " + firstLines(err, 2) : ended.isEmpty() ? ""
                : HostedData.lastRunLine(ended, HostedService.lastEndAt(activity), System.currentTimeMillis(), java.time.ZoneId.systemDefault());
        // the menu has iOS 27's settings (screen, small window) and the erase: there once a set that starts is on the phone
        // (@image is null in the first, empty fill before the check has run)
        menu.setVisibility(image != null && image.ok || up || dataThere ? VISIBLE : INVISIBLE);
        if (up) {
            ready = true;
            opensSetup = false;
            opensUpdate = false;
            problem = "";
            setStatus(stopping || starting ? Ui.ORANGE : Ui.GREEN, stopping ? "Stopping…" : starting ? "Starting…" : "Running");
            String low = HostedData.panelLow(freeBytes);
            boolean clearing = starting && HostedService.clearing();
            say(clearing ? HostedLeftover.CLEARING : stopping ? "Saving iOS's data." : starting ? "The first picture comes after about a minute."
                            : low != null ? low : dataBytes > 0 ? HostedData.size(dataBytes) + " of data" : "",
                    clearing ? HostedLeftover.CLEARING : stopping ? "xnuhost ends its tasks and syncs the Data store."
                            : starting ? "The first picture comes after about a minute, the home screen after about three." + dataText(false, "\n", "")
                            : dataText(true, "", ""));
            primary.setText("Open");
            fillPrimary(false);
            stop.setVisibility(stopping ? GONE : VISIBLE);
            device.show(shot, true, !starting && !stopping);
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
            setStatus(Ui.ORANGE, s.paused ? "Paused" : updating ? HostedUpdate.RUNNING : "Setting up");
            String now = s.held && s.holdNote != null ? s.holdNote : s.text;
            // (the setup's own page, behind "Show", has all of it: no Details here)
            String all = (progress == null ? "" : progress) + (now.isEmpty() ? "" : (progress == null ? "" : "\n") + now);
            say(all, all);
            primary.setText("Show");
            fillPrimary(false);
            stop.setVisibility(GONE);
            // an update works on a set that is there, a first setup has no iPhone yet
            device.show(updating ? shot : null, updating, false);
        } else if (image == null) {
            // before the first check (it runs off the UI thread)
            ready = false;
            opensSetup = false;
            opensUpdate = false;
            problem = "";
            setStatus(0xff48484a, "Checking…");
            say("", "");
            primary.setText("Start");
            fillPrimary(true);
            stop.setVisibility(GONE);
            device.show(shot, shot != null, false);
        } else {
            String why = verdict == null ? null : verdict.problem();
            boolean needsSet = false;
            if (why == null && !image.ok) {
                // the set is missing or not whole: Set up makes it (and a set copied in by hand works as well)
                needsSet = true;
                why = HostedSetupText.panelDetail(filesIn, image.problem, HostedRun.image(HostedRun.root(activity)).getPath());
            } else if (why == null && !engine) {
                why = "The engine (" + HostedRun.ENGINE + ") is not in this build.";
            }
            // the set is whole and this phone can run it, but its kernel or seed is not the one this build makes: the update
            // comes before a start (unless the user chose to start without it, after one that did not finish)
            PhoneSetupHosted.UpdateState us = update;
            boolean needsUpdate = why == null && us != null && us.needed() && !us.waived;
            if (needsUpdate) {
                why = HostedUpdate.panelText(us.action, us.plan, us.unfinished == null ? null : firstLines(us.unfinished, 2));
            }
            ready = why == null;
            opensSetup = needsSet;
            opensUpdate = needsUpdate;
            problem = why == null ? "" : why;
            setStatus(needsUpdate ? Ui.ORANGE : 0xff48484a, needsUpdate ? HostedUpdate.STATUS : ready ? "Ready" : "Not ready");
            // what about a set that starts is not this build's and stays so (a seed held for the iPhone's data, a kernel of the user's)
            String setNote = ready && us != null ? HostedUpdate.readyNote(us.action, us.waived) : null;
            // a start that would (or may) erase the iPhone asks first: the line says so before the tap
            HostedStoreSeed.Finding sf = seedFinding;
            if (ready && sf != null && sf.asks()) {
                setNote = (setNote == null ? "" : setNote + "\n") + HostedStoreSeed.panelLine(sf);
            }
            String what = image.ok ? image.name + " · " + HostedImage.gb(image.bytes) + "\n" + dataText(false, "", "\n") : "";
            // a phone that passes the gate but was not tried says so; and Android's child process limit, which Start deals with
            String note = ready && verdict != null && verdict.note != null ? "\n" + verdict.note : "";
            String warn = ready ? HostedLimitText.panelWarning(limit) : null;
            // everything the card used to spell out, now behind "Details", the start mode's sentence first
            String all = StartChoice.subtitle(keptMode()) + "\n\n" + (why != null ? why : what + String.format(Locale.ROOT,
                    "Starts with a boot: the first picture after about a minute, the home screen after about three. RAM %d GB.",
                    HostedPrefs.ramMiB(activity) / 1024) + note + (warn == null ? "" : "\n" + warn) + (setNote == null ? "" : "\n" + setNote))
                    + (last.isEmpty() ? "" : "\n" + last);
            String line;
            if (needsUpdate) {
                line = us.unfinished != null ? "The last try did not finish. Details says why." : HostedUpdate.cardLine(us.action, us.plan);
            } else if (why != null) {
                line = HostedCard.first(why);
            } else if (err != null) {
                line = "The last start did not run. Details says why.";
            } else {
                line = HostedCard.readyLine(keptMode(), dataBytes, HostedPrefs.lastReadyS(activity));
            }
            say(line, all);
            // a phone that is out gets "Check again": the engine's check is kept per app version, engine and OS build
            primary.setText(needsSet ? "Set up" : needsUpdate ? HostedUpdate.BUTTON : ready ? "Start" : "Check again");
            fillPrimary(!ready && !needsSet && !needsUpdate);
            stop.setVisibility(GONE);
            // (the iPhone is there when its set is, whatever the state says about starting it)
            device.show(image.ok ? shot : null, image.ok, false);
            if (leftover) {
                // an xnuhost from before is alive and nothing here follows it: not a plain "Start". Stop ends it; Start ends it first
                setStatus(Ui.ORANGE, HostedLeftover.STATUS);
                say(HostedLeftover.PANEL_LINE, HostedLeftover.PANEL_DETAILS + (all.isEmpty() ? "" : "\n\n" + all));
                stop.setVisibility(VISIBLE);
            }
        }
    }

    /** The data line (and the low-room line while a run is low) between @before and @after; "" before the first check. */
    private String dataText(boolean withLow, String before, String after) {
        if (dataBytes < 0) {
            return "";
        }
        String low = withLow ? HostedData.panelLow(freeBytes) : null;
        return before + HostedData.panelLine(dataBytes, freeBytes) + (low == null ? "" : "\n" + low) + after;
    }

    /** The card's line (@line, two lines at the most) and what "Details" shows (@all): the link is there while that says more. */
    private void say(String line, String all) {
        detail.setText(line);
        detail.setVisibility(line.isEmpty() ? GONE : VISIBLE);
        full = all == null ? "" : all;
        details.setVisibility(HostedCard.more(full, line) ? VISIBLE : GONE);
    }

    private void showDetails() {
        if (full.isEmpty()) {
            return;
        }
        new AlertDialog.Builder(activity).setTitle("iOS 27").setMessage(full).setPositiveButton("OK", null).show();
    }

    private void setStatus(int color, String text) {
        status.setText(text);
        status.setTextColor(color == 0xff48484a ? Ui.DIM : color);
        Ui.dot(activity, dot, color);
    }

    private void fillPrimary(boolean outline) {
        // Ui.capsule draws the capsule once; a state that changes its look gets a new background
        GradientDrawable g = Ui.round(activity, outline ? Color.TRANSPARENT : Ui.TEXT, 19);
        if (outline) {
            g.setStroke(dp(1.2f), 0xff6e6e73);
        }
        primary.setTextColor(outline ? Ui.TEXT : 0xff0b0b0d);
        primary.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(outline ? 0x30ffffff : 0x30000000), g, Ui.round(activity, Color.WHITE, 19)));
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
        if (HostedService.running()) {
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
            Toast.makeText(activity, "Checking this phone again…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                HostedDevice.recheck(activity);
                post(this::check);
            }, "hosted-recheck").start();
            return;
        }
        if (Guest.running() || Guest.setupOwns() || SetupService.busy()) {
            Toast.makeText(activity, "Only one iOS at a time: turn the other off first", Toast.LENGTH_LONG).show();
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
        if (HostedService.running() || Guest.running() || Guest.setupOwns() || SetupService.busy()) {
            Toast.makeText(activity, "Only one iOS at a time: turn the other off first", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            SetupService.startHostedUpdate(activity);
        } catch (RuntimeException e) {
            Toast.makeText(activity, "The update could not be started: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
        check();
    }

    /**
     * "Start without the update", offered in the menu once an update did not finish (it failed or was cancelled): the old set
     * still starts, and a phone that cannot fetch the kernel files must not lose iOS 27 to an app update. The choice holds for
     * what was found (PhoneSetupHosted.waive) and the start goes on at once.
     */
    private void askWaive(PhoneSetupHosted.UpdateState us) {
        new AlertDialog.Builder(activity)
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
                .setNegativeButton("Cancel", null)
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
        if (HostedService.running() || Guest.running() || Guest.setupOwns() || SetupService.busy()) {
            Toast.makeText(activity, "Only one iOS at a time: turn the other off first", Toast.LENGTH_LONG).show();
            return;
        }
        // the rooted mode may have left the Data store's files with root's owner: the app could not open them
        if (RootedStore.foreign(HostedRun.data(HostedRun.root(activity)))) {
            if (afterFix) {
                new AlertDialog.Builder(activity).setTitle(RootedStore.TITLE)
                        .setMessage("Some of iOS 27's data still belongs to root, and root could not give it back.")
                        .setPositiveButton("OK", null).show();
            } else if (new RootedPrefs(activity).grantedBefore()) {
                fixStoreThenStart();
            } else {
                new AlertDialog.Builder(activity).setTitle(RootedStore.TITLE).setMessage(RootedStore.TEXT)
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
            Toast.makeText(activity, "The rooted mode is busy: try again in a moment", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(activity, "Giving iOS 27's data back to the app…", Toast.LENGTH_LONG).show();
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
                new AlertDialog.Builder(activity).setTitle(RootedStore.TITLE)
                        .setMessage(s.message == null ? "Root could not give the data back." : s.message)
                        .setPositiveButton("OK", null).show();
            } else {
                startWithoutRoot(true);
            }
        };
        RootedJob.listen(me[0]);
        if (!RootedJob.fixStore(activity)) {
            RootedJob.unlisten(me[0]);
            Toast.makeText(activity, "The rooted mode is busy: try again in a moment", Toast.LENGTH_LONG).show();
        }
    }

    /** The first Start: with root (RootedActivity) or without (the hosted start); without root is kept at once. */
    private void chooseMode() {
        new AlertDialog.Builder(activity)
                .setTitle(StartChoice.TITLE)
                .setMessage(StartChoice.question(RootedDevice.flagsHere()))
                .setPositiveButton(StartChoice.WITH_ROOT, (d, w) -> startWithRoot(StartChoice.Origin.QUESTION))
                .setNegativeButton(StartChoice.WITHOUT_ROOT, (d, w) -> {
                    keep(StartChoice.Mode.ROOTLESS);
                    startWithoutRoot();
                })
                .setNeutralButton(StartChoice.CANCEL, null)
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
                        text -> fallBackDialog(StartChoice.NO_PORT_TITLE, StartChoice.noPortText(text, from), from, false, true));
                return;
            }
            fallBackDialog(StartChoice.NO_PORT_TITLE, StartChoice.noPortText(noPort, from), from, false, true);
            return;
        }
        // the maintainer's flags file on GitHub (it can only warn or stop), read now; unreadable: the port file's own flags count
        final PortFile port = RootedDevice.portOf(phone);
        final AlertDialog checking = new AlertDialog.Builder(activity).setTitle(StartChoice.PORT_CHECK_TITLE)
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
        AlertDialog.Builder b = new AlertDialog.Builder(activity).setTitle(title).setMessage(text);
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
            new AlertDialog.Builder(activity).setTitle("Not now").setMessage(busy).setPositiveButton("OK", null).show();
            return;
        }
        if (RootedJob.state().busy()) {
            // the rooted mode is doing something: its screen shows what
            activity.startActivity(new Intent(activity, RootedActivity.class));
            return;
        }
        final boolean[] cancelled = {false};
        final AlertDialog asking = new AlertDialog.Builder(activity)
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
                    new AlertDialog.Builder(activity)
                            .setTitle(StartChoice.NOW_ROOTED_TITLE)
                            .setMessage(StartChoice.NOW_ROOTED_TEXT)
                            .setPositiveButton(StartChoice.START_NOW, (d, w) -> primaryAction())
                            .setNegativeButton(StartChoice.LATER, null)
                            .show();
                } else {
                    activity.startActivity(new Intent(activity, RootedActivity.class).putExtra(RootedActivity.EXTRA_START, true));
                }
            } else {
                fallBackDialog(StartChoice.noRootTitle(s.grant), StartChoice.noRootText(s.grant, from), from, true, false);
            }
        };
        asking.setOnShowListener(d -> asking.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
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
        AlertDialog.Builder b = new AlertDialog.Builder(activity).setTitle(title).setMessage(text);
        if (from == StartChoice.Origin.SWITCH) {
            if (retry) {
                b.setPositiveButton(StartChoice.TRY_AGAIN, (d, w) -> startWithRoot(from)).setNegativeButton(StartChoice.CANCEL, null);
            } else {
                b.setPositiveButton("OK", null);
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
        setStatus(Ui.ORANGE, "Checking…");
        say("Checking Android's limit on child processes…", "");
        primary.setText("Checking…");
        fillPrimary(true);
    }

    /** The memory sheet, then the service and the screen. */
    private void askAndStart() {
        LowMemory.askBeforeStart(activity, "iOS 27", HostedPrefs.needBytes(HostedPrefs.ramMiB(activity)), () -> {
            try {
                HostedService.start(activity);
                activity.startActivity(new Intent(activity, HostedScreenActivity.class));
            } catch (RuntimeException e) {
                Toast.makeText(activity, "iOS 27 could not be started: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
            check();
        });
    }

    // -- the corner menu

    /**
     * What is rarely needed for iOS 27, as the other panels' menus have it: its start mode (with or without root), its screen,
     * its small window, erasing it.
     */
    private void showMenu() {
        PopupMenu m = new PopupMenu(activity, menu, Gravity.END);
        final StartChoice.Mode kept = keptMode();
        // a set that is not this build's: the update itself once the user starts without it (the button is Start then), and the
        // way past an update that did not finish
        final PhoneSetupHosted.UpdateState us = update;
        if (us != null && us.needed() && !setupRuns() && !HostedService.running()) {
            if (us.waived) {
                m.getMenu().add(0, 7, 0, HostedUpdate.MENU_UPDATE).setOnMenuItemClickListener(i -> {
                    startUpdate();
                    return true;
                });
            } else if (us.unfinished != null) {
                m.getMenu().add(0, 8, 0, HostedUpdate.WAIVE_ITEM).setOnMenuItemClickListener(i -> {
                    askWaive(us);
                    return true;
                });
            }
        }
        m.getMenu().add(0, 4, 0, StartChoice.switchLabel(kept));
        // the rooted mode's own screen (set up, status, logs, the Data store fix): where root is in play
        if (kept == StartChoice.Mode.ROOTED || new RootedPrefs(activity).grantedBefore()) {
            m.getMenu().add(0, 5, 0, "Rooted mode: start settings, set up and logs…");
        }
        // iOS 27's display has a page of its own (HostedDisplayActivity)
        m.getMenu().add(0, 2, 0, HostedDisplay.menuItem(HostedPrefs.displaySize(activity),
                HostedDisplay.plan(HostedPrefs.displaySize(activity), HostedPrefs.displayZoom(activity), HostedPrefs.renderFast(activity),
                        HostedDisplay.panel(activity)).zoom,
                HostedPrefs.renderFast(activity)));
        if (activity.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            m.getMenu().add(0, 3, 0, SmallWindow.menuItem(HostedPrefs.smallWindow(activity)));
        }
        m.getMenu().add(0, 6, 0, HostedData.sizeMenu(HostedPrefs.dataGib(activity)));
        // the guest RAM of the mode without root, also before the first Start's question (StartChoice.offersRam)
        if (StartChoice.offersRam(kept)) {
            m.getMenu().add(0, 12, 0, HostedPrefs.ramMenu(HostedPrefs.ramMiB(activity)));
        }
        // apps from .ipa files: picked here, installed by iOS 27 at its next start (Ipa27)
        if (setThere && !setupRuns()) {
            m.getMenu().add(0, 13, 0, Ipa27Activity.MENU_ITEM);
        }
        // the works report, whenever a good run of this app version is kept: the quiet line has stricter rules
        if (WorksOffer.menuEntry(WorksReport.run(activity, WorksReport.guestKey(HostedService.OS)), WorksReport.version(activity))) {
            m.getMenu().add(0, 10, 0, WorksOffer.MENU_ITEM);
        }
        // iOS 27's own log, read from the iPhone's data (IosLogShare): for a GitHub issue
        if (dataThere && !setupRuns() && IosLogShare.reader(activity).isFile()) {
            m.getMenu().add(0, 14, 0, IosLogShare.TITLE + "…");
        }
        // (nothing to erase, or a setup making the files: no erase)
        if (dataThere && !setupRuns()) {
            m.getMenu().add(0, 1, 0, "Erase the iPhone…");
        }
        // last: what the setup screen's Remove does (the set's files, not the iPhone's data)
        if (setThere && !setupRuns() && !removingSet) {
            m.getMenu().add(0, 11, 0, "Remove from this phone…");
        }
        m.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 2: activity.startActivity(new Intent(activity, HostedDisplayActivity.class)); break;
                case 3: chooseSmallWindow(); break;
                case 4: switchMode(kept); break;
                case 5: activity.startActivity(new Intent(activity, RootedActivity.class)); break;
                case 6: chooseDataSize(); break;
                case 10: WorksReport.show(activity, HostedService.OS, this::showWorks); break;
                case 11: askRemoveSet(); break;
                case 12: chooseRam(); break;
                case 13: activity.startActivity(new Intent(activity, Ipa27Activity.class)); break;
                case 14: IosLogShare.ask(activity); break;
                default: askErase();
            }
            return true;
        });
        m.show();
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
        new AlertDialog.Builder(activity)
                .setTitle("iOS 27 in a small window: " + SmallWindow.label(on))
                .setMessage(SmallWindow.explain("iOS 27"))
                .setPositiveButton(on ? "Turn off" : "Turn on", (d, w) -> HostedPrefs.setSmallWindow(activity, !on))
                .setNegativeButton("Cancel", null)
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
        new AlertDialog.Builder(activity)
                .setTitle("A new iPhone's storage")
                .setSingleChoiceItems(labels, now, (d, which) -> {
                    HostedPrefs.setDataGib(activity, sizes[which]);
                    d.dismiss();
                    Toast.makeText(activity, HostedData.sizeChosen(sizes[which],
                            HostedData.storeGib(HostedRun.data(HostedRun.root(activity)))), Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /**
     * iOS 27's guest RAM (HostedPrefs.RAM_CHOICES_MIB), as MainActivity.chooseRam offers it for iOS 16 and 26. The start reads it
     * (HostedService, the memory sheet's estimate), so a run that is on keeps its own until the next start.
     */
    private void chooseRam() {
        final int[] ch = HostedPrefs.RAM_CHOICES_MIB;
        int now = HostedPrefs.ramMiB(activity), def = HostedPrefs.ramDefault(activity);
        String[] labels = new String[ch.length];
        int pick = 0;
        for (int i = 0; i < ch.length; i++) {
            labels[i] = HostedPrefs.ramLabel(ch[i], def);
            if (ch[i] == now) {
                pick = i;
            }
        }
        new AlertDialog.Builder(activity)
                .setTitle(String.format(Locale.ROOT, "iOS 27's memory (this phone: %.1f GB; less leaves Android more)",
                        GpuCheck.ram(activity) / 1e9))
                .setSingleChoiceItems(labels, pick, (d, which) -> {
                    HostedPrefs.setRamMiB(activity, ch[which]);
                    d.dismiss();
                    Toast.makeText(activity, "iOS 27 gets " + ch[which] / 1024 + " GB"
                            + (HostedService.running() ? " from its next start." : "."), Toast.LENGTH_LONG).show();
                    check();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /**
     * "Remove iOS 27's files?", as the setup screen asks it (SetupHostedScreen): the same refusals, the same dialog and the same
     * removal. When a rooted copy is recorded the dialog adds a line that it stays.
     */
    private void askRemoveSet() {
        if (removingSet) {
            return;
        }
        String no = SetupHostedScreen.removeRefusal(activity);
        if (no != null) {
            Toast.makeText(activity, no, Toast.LENGTH_LONG).show();
            return;
        }
        final Context c = activity.getApplicationContext();
        // what the set takes is a walk over its folders: off the UI thread
        new Thread(() -> {
            long bytes = Installer.freedBytes(SetupHostedScreen.removable(c));
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                SetupHostedScreen.askRemove(activity, bytes, RootedRemove.panelExtra(new RootedPrefs(c).stageKnown()), this::removeSet);
            });
        }, "hosted-panel-size").start();
    }

    private void removeSet() {
        removingSet = true;
        SetupHostedScreen.removeFiles(activity.getApplicationContext(), () -> activity.runOnUiThread(() -> {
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
            Toast.makeText(activity, "Turn iOS 27 off first (Stop)", Toast.LENGTH_LONG).show();
            return;
        }
        if (setupRuns()) {
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle("Erase iOS 27's iPhone?")
                // (a seed that was held for this iPhone's data is made again once the data is gone: said before, not after)
                .setMessage(HostedData.eraseMessage(dataBytes)
                        + (update != null && update.action != null && update.action.seedHeld ? "\n\n" + HostedUpdate.ERASE_NOTE : ""))
                .setPositiveButton("Erase", (d, w) -> erase())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void erase() {
        erasing = true;
        new Thread(() -> {
            String result;
            // a start since the question (an adb-driven one, say) would have the guest under the file
            if (HostedService.running() || HostedService.guestAlive(activity)) {
                result = "iOS 27 is running: turn it off first";
            } else {
                try {
                    long freed = HostedData.erase(HostedRun.data(HostedRun.root(activity)), SIZER);
                    AppLog.note(activity, "hosted: Data store erased, " + HostedData.size(freed) + " freed");
                    // the device's picture was of that iPhone
                    HostedThumb.file(HostedRun.root(activity)).delete();
                    Ipa27.erased(Ipa27.dir(HostedRun.root(activity)));
                    result = "iOS 27's iPhone is erased: " + HostedData.size(freed) + " free again";
                } catch (IOException e) {
                    AppLog.note(activity, "hosted: Data store erase failed: " + e.getMessage());
                    result = "Could not erase: " + e.getMessage();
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
