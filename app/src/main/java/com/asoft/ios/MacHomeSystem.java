package com.asoft.ios;

import android.app.Activity;
import android.content.DialogInterface;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * macOS (HostedSystem.MACOS), the hosted XNU mode's second system, as the home page's second front system (HomeSystem): a macOS 27
 * image set made on the phone by Set up (or copied into files/hostedmac/image from a PC), run by the same engine as iOS 27 (its set
 * carries its own kernel collection, device tree and xnuhost.conf). It is in the front pair in a build that carries the engine once
 * its folder is on the phone or this build carries its setup (onPhone); whether this phone can run it is the gate's (HostedDevice,
 * Adreno), and a phone that is out gets the gate's own words as the state, not a hidden system, as iOS 27's entry has them.
 *
 * It keeps what the old macOS card (HostedMacPanel, now gone) did and hands the page a state: HostedHomeState works out the
 * SystemLine.Kind, the line and the button from the facts one check collects (set found or not, a setup that runs, ready, running,
 * an error), and the Details sheet has the card's old corner menu as rows (the log, the rooted mode's page, the update, erase,
 * remove). Set up opens the setup page at macOS's section (SetupHostedScreen). Start asks with root or without every time: without
 * root it runs in the app (HostedService, the screen HostedScreenActivity); with root it opens the rooted screen for macOS
 * (RootedActivity with EXTRA_SYSTEM). It follows the service and the files itself between resume() and pause().
 */
final class MacHomeSystem implements HomeSystem {
    private static final long POLL_MS = 1500;
    private static final HostedSystem SYS = HostedSystem.MACOS;
    /** The notebook's tint: a desktop from sky blue to violet (the setup page's section and the rooted screen draw it too). */
    static final int[] TINT = {0xff64d2ff, 0xff3f7bf0, 0xff8a4bd8};
    private static final HostedData.Sizer SIZER = FileTrees::allocated;

    private final Activity activity;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable listener;
    private HostedHomeState.State st = new HostedHomeState.State();
    /** The record "Report this crash" opens, null when none stands (CrashReport.pendingFor; goes when macOS starts again). */
    private CrashReport.Record crash;
    private boolean checking, polling, erasing, removingAll, limitChecking;
    /** What the last check found. */
    private HostedImage.Check image;
    private HostedGate.Verdict verdict;
    private long dataBytes = -1, freeBytes = -1;
    private boolean dataThere, logThere, folderThere;
    private boolean noPlan, setupStarted;
    private PhoneSetupHosted.UpdateState update;
    private Bitmap shot;
    private long shotTime;
    /** The system is in the home's front pair: onPhone as of the last check. */
    private volatile boolean shown;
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

    /**
     * macOS is on this phone: an engine is in this build, and macOS's folder is there (a set copied in, or a setup begun) or this
     * build carries macOS's setup (assets/setup/hostedmac.json: the entry's "Set up" is the way in).
     */
    static boolean onPhone(Context c) {
        return HostedDevice.carried(c) && (HostedRun.root(c, SYS).isDirectory() || PhoneSetupHosted.hasPlan(c, SYS));
    }

    MacHomeSystem(Activity a) {
        activity = a;
        shown = onPhone(a);
        apply();
    }

    /** The page lists it (MainActivity.frontSystems). */
    boolean shown() {
        return shown;
    }

    // -- HomeSystem: what the page reads and does

    @Override
    public String name() {
        return SYS.name;
    }

    @Override
    public Device device() {
        return Device.MAC;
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
        return st.present;
    }

    @Override
    public SystemLine line() {
        String p = limitChecking && st.kind != SystemLine.Kind.RUNNING ? "" : st.button;
        return SystemLine.of(st.kind, name(), st.line, p, st.kind == SystemLine.Kind.RUNNING ? HostedService.runAgeMs() : 0, true, st.turnOff);
    }

    @Override
    public void onButton() {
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
        return true;
    }

    @Override
    public String detailText() {
        return st.full;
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

    private int dp(float v) {
        return Ui.dp(activity, v);
    }

    // -- follows the service and the files while the page shows (MainActivity.onResume / onPause)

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

    /** The set's check reads its manifest and the sizes of its files: off the UI thread, as the iOS 27 entry's. */
    private void check() {
        if (checking) {
            return;
        }
        checking = true;
        final File root = HostedRun.root(activity, SYS);
        final Bitmap hadShot = shot;
        final long hadShotTime = shotTime;
        final CrashReport.Record hadCrash = crash;
        new Thread(() -> {
            CrashReport.Record rec = CrashReport.pendingCached(activity, HostedCrash.osOf(SYS), hadCrash);
            HostedImage.Check img = HostedImage.check(HostedRun.image(root));
            HostedGate.Verdict gate = HostedDevice.check(activity, SYS);
            File dataDir = HostedRun.data(root);
            long data = HostedData.bytes(dataDir, SIZER);
            boolean there = HostedData.exists(dataDir);
            long free = activity.getFilesDir().getUsableSpace();
            boolean log = new File(HostedRun.out(root), HostedRun.LOG).isFile();
            boolean noPlanNow = !PhoneSetupHosted.hasPlan(activity, SYS), startedNow = PhoneSetupHosted.started(activity, SYS);
            boolean folder = root.isDirectory();
            PhoneSetupHosted.UpdateState us = noPlanNow ? null : PhoneSetupHosted.updateState(activity, SYS);
            // what macOS last showed in the app, decoded again only when its file changed
            File thumb = HostedThumb.file(root);
            long thumbTime = thumb.lastModified();
            Bitmap picture = thumbTime == 0 ? null : thumbTime == hadShotTime && hadShot != null ? hadShot : BitmapFactory.decodeFile(thumb.getPath());
            boolean on = HostedDevice.carried(activity) && (folder || !noPlanNow);
            ui.post(() -> {
                checking = false;
                crash = rec;
                shot = picture;
                shotTime = picture == null ? 0 : thumbTime;
                noPlan = noPlanNow;
                setupStarted = startedNow;
                update = us;
                image = img;
                verdict = gate;
                dataBytes = data;
                dataThere = there;
                freeBytes = free;
                logThere = log;
                folderThere = folder;
                shown = on;
                apply();
            });
        }, "mac-home").start();
    }

    /** Works the state out from what the last check found and what the service says now, and tells the page. */
    private void apply() {
        String state = HostedService.state(SYS);
        HostedHomeState.Facts f = new HostedHomeState.Facts();
        f.system = SYS;
        f.ramMiB = HostedPrefs.ramMiB(activity, SYS);
        f.up = !HostedService.IDLE.equals(state);
        f.starting = HostedService.STARTING.equals(state);
        f.stopping = HostedService.STOPPING.equals(state);
        f.startError = HostedService.startError(SYS);
        String ended = HostedService.lastEnd(activity, SYS);
        f.lastRun = ended.isEmpty() ? "" : HostedData.lastRunLine(ended, HostedService.lastEndAt(activity, SYS), System.currentTimeMillis(),
                java.time.ZoneId.systemDefault());
        f.checked = image != null;
        f.hadPicture = shot != null;
        f.gate = verdict == null ? null : verdict.problem();
        f.setWhole = image != null && image.ok;
        if (image != null) {
            f.imageName = image.name;
            f.imageBytes = image.bytes;
            f.imageProblem = image.problem;
        }
        f.imageFolder = HostedRun.image(HostedRun.root(activity, SYS)).getPath();
        f.crashCause = crash == null ? null : crash.cause;
        f.engine = HostedRun.engineFile(activity).isFile();
        f.dataBytes = dataBytes;
        f.freeBytes = freeBytes;
        if (f.setWhole && update != null && update.needed() && !update.waived) {
            // (the update comes before a start; no download is named while this build carries the kernel kit)
            f.updateLine = update.unfinished != null ? HostedUpdate.LAST_TRY_LINE : HostedUpdate.cardLine(update.action, update.plan, update.fetches, update.inputBytes);
            f.updateText = HostedUpdate.panelText(update.action, update.plan,
                    update.unfinished == null ? null : HostedHomeState.firstLines(update.unfinished, 2), update.fetches, update.inputBytes);
        }
        // the setup's own line, while the set is not whole or a setup runs
        HostedSetupHome.Facts sf = new HostedSetupHome.Facts();
        sf.system = SYS;
        sf.checking = image == null;
        sf.gate = f.gate;
        sf.noPlan = noPlan;
        sf.setWhole = f.setWhole;
        sf.imageProblem = image == null || image.ok ? "" : image.problem;
        sf.started = setupStarted;
        SetupService.State ss = SetupService.state;
        boolean mine = SYS.id.equals(ss.target);
        sf.running = ss.running && mine;
        sf.paused = ss.paused;
        sf.updating = SetupService.hostedUpdate();
        sf.progress = sf.running ? SetupState.runningHosted(activity, SYS) : null;
        sf.error = !ss.running && mine ? ss.error : null;
        f.setup = f.up ? null : HostedSetupHome.line(sf);
        st = HostedHomeState.decide(f);
        if (limitChecking && !f.up) {
            // at the Start tap, before the (possibly slow) read: the page says so until it is done
            st.kind = SystemLine.Kind.STARTING;
            st.line = activity.getString(R.string.hosted_panel_checking_limit_status);
            st.full = "";
            st.turnOff = false;
        }
        changed();
    }

    // -- the button

    private void primaryAction() {
        if (erasing || removingAll || limitChecking) {
            return;
        }
        switch (st.action) {
            case OPEN_SCREEN:
                activity.startActivity(new Intent(activity, HostedScreenActivity.class));
                return;
            case OPEN_SETUP:
                activity.startActivity(SetupActivity.openAt(activity, SYS));
                return;
            case RECHECK:
                Toast.makeText(activity, R.string.hosted_panel_rechecking_toast, Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    HostedDevice.recheck(activity, SYS);
                    ui.post(this::check);
                }, "mac-recheck").start();
                return;
            case START:
                if (!busy()) {
                    askMode();
                }
                return;
            case UPDATE:
                startUpdate();
                return;
            default:
                // nothing to do (the first check runs, or there is no button)
        }
    }

    /** The question of every Start: with root or without. */
    private void askMode() {
        Ask q = new Ask(activity);
        // while memory is tight the question carries the memory line (no second question for it)
        View mem = StartConfirm.memoryView(activity, SYS);
        if (mem != null) {
            q.setView(mem);
        }
        q.setOnCancelListener(d -> LowMemory.clearAsked())
                .setTitle(activity.getString(R.string.mac_home_start_title, SYS.name))
                .setMessage(activity.getString(R.string.mac_home_start_mode_message, SYS.name))
                .setPositiveButton(StartChoice.WITH_ROOT, (d, w) -> {
                    LowMemory.clearAsked();     // the rooted mode sizes its own session
                    startWithRoot();
                })
                .setNegativeButton(StartChoice.WITHOUT_ROOT, (d, w) -> startWithoutRoot())
                .setNeutralButton(StartChoice.CANCEL, (d, w) -> LowMemory.clearAsked())
                .show();
    }

    /** One system at a time: another guest, a setup, or a hosted run (iOS 27's, say) says no. */
    private boolean busy() {
        if (HostedService.running() || SetupService.busy()) {
            Toast.makeText(activity, activity.getString(R.string.hosted_limit_only_one_toast,
                    HostedRules.onlyOne(SYS, HostedService.running() ? HostedService.system() : null)), Toast.LENGTH_LONG).show();
            return true;
        }
        return false;
    }

    /** Without root: the store's owner, Android's child process limit, the memory sheet, then the service and the screen. */
    private void startWithoutRoot() {
        if (busy() || limitChecking) {
            return;
        }
        if (RootedStore.foreign(HostedRun.data(HostedRun.root(activity, SYS)))) {
            new Ask(activity).setTitle(RootedStore.title(SYS))
                    .setMessage(activity.getString(R.string.mac_home_store_root_message))
                    .setPositiveButton(RootedStore.OPEN, (d, w) -> openRooted(false))
                    .setNegativeButton(RootedStore.CANCEL, null).show();
            return;
        }
        limitChecking = true;
        apply();
        new Thread(() -> {
            HostedPhantom.State ls = HostedPhantomAccess.state(activity, true);
            activity.runOnUiThread(() -> {
                limitChecking = false;
                if (activity.isFinishing()) {
                    return;
                }
                if (HostedPhantom.opensLimitScreen(ls)) {
                    // the steps to lift it: the same limit cuts macOS's processes as iOS 27's
                    activity.startActivity(new Intent(activity, HostedLimitActivity.class).putExtra(HostedService.EXTRA_SYSTEM, SYS.id));
                    check();
                    return;
                }
                apply();
                HostedCpuDraw.askThen(activity, SYS, () -> LowMemory.askBeforeStart(activity, SYS.name, HostedPrefs.needBytes(HostedPrefs.ramMiB(activity, SYS)), () -> {
                    try {
                        HostedService.start(activity, SYS, false);
                        activity.startActivity(new Intent(activity, HostedScreenActivity.class));
                    } catch (RuntimeException e) {
                        Toast.makeText(activity, activity.getString(R.string.hosted_limit_start_failed_toast, SYS.name, e.getMessage()),
                                Toast.LENGTH_LONG).show();
                    }
                    check();
                }));
            });
        }, "mac-limit").start();
    }

    /**
     * With root: on a phone the rooted mode has a port for (a file, or one the app makes up from the phone, MadeUpFlow), su is asked once (when it was not allowed before), then the rooted
     * screen for macOS opens and starts it after its own check (Set up first when the stage's guest.set or lists are another set's).
     */
    private void startWithRoot() {
        RootedDevice.Phone phone = RootedDevice.here();
        MadeUpFlow.restore(activity);
        String noPort = RootedDevice.whyNot(phone, SYS);
        if (noPort != null) {
            if (RootedDevice.mayMakeUp(phone) && MadeUp.refusedFloors(phone) == null) {
                // no port, and nothing known against the phone: the experimental way, as for iOS 27 (HostedPanel)
                MadeUpFlow.offer(activity, this::startWithRoot, null, this::noPort);
                return;
            }
            noPort(noPort);
            return;
        }
        String held = RootedDevice.whyHeld(RootedDevice.here());
        if (held != null) {
            new Ask(activity).setTitle(activity.getString(R.string.home_not_now_button)).setMessage(held)
                    .setPositiveButton(activity.getString(R.string.common_ok), null).show();
            return;
        }
        String busy = RootedBusy.now(activity);
        if (busy != null) {
            new Ask(activity).setTitle(activity.getString(R.string.home_not_now_button)).setMessage(busy)
                    .setPositiveButton(activity.getString(R.string.common_ok), null).show();
            return;
        }
        if (RootedJob.state().busy()) {
            openRooted(false);
            return;
        }
        if (new RootedPrefs(activity).grantedBefore()) {
            openRooted(true);
            return;
        }
        final Ask.Shown asking = new Ask(activity).setTitle(StartChoice.ASKING_TITLE).setMessage(StartChoice.ASKING_TEXT)
                .setCancelable(false).setNegativeButton(StartChoice.CANCEL, null).create();
        asking.setCanceledOnTouchOutside(false);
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
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            if (s.grant != null && s.grant.isRoot()) {
                openRooted(true);
            } else {
                new Ask(activity).setTitle(StartChoice.noRootTitle(s.grant))
                        .setMessage(StartChoice.noRootText(s.grant, StartChoice.Origin.QUESTION, SYS))
                        .setPositiveButton(activity.getString(R.string.common_ok), null).show();
            }
        };
        asking.setOnShowListener(d -> asking.getButton(DialogInterface.BUTTON_NEGATIVE).setOnClickListener(v -> {
            RootedJob.unlisten(me[0]);
            asking.dismiss();
        }));
        asking.show();
        RootedJob.listen(me[0]);
        RootedJob.grant(activity);
    }

    /** No rooted mode on this phone: why, and the port request. */
    private void noPort(String why) {
        new Ask(activity).setTitle(StartChoice.NO_PORT_TITLE).setMessage(why)
                .setPositiveButton(activity.getString(R.string.common_ok), null)
                .setNegativeButton(StartChoice.REQUEST_PORT, (d, w) -> PortRequestFlow.forNewPort(activity)).show();
    }

    private void openRooted(boolean start) {
        activity.startActivity(new Intent(activity, RootedActivity.class).putExtra(RootedActivity.EXTRA_SYSTEM, SYS.id)
                .putExtra(RootedActivity.EXTRA_START, start));
    }

    // -- the Details sheet's rows (what the old card's corner menu held)

    @Override
    public List<Row> detailRows() {
        List<Row> rows = new ArrayList<>();
        // a set this phone made that is not this build's: the button is Update; here the update once the user starts without it (the
        // button is Start then), and the way past an update that did not finish (as iOS 27's panel)
        final PhoneSetupHosted.UpdateState us = update;
        if (us != null && us.needed() && !HostedService.running(SYS) && !SetupService.state.running) {
            if (us.waived) {
                rows.add(Row.of(HostedUpdate.menuUpdate(SYS), "", this::startUpdate));
            } else if (us.unfinished != null) {
                rows.add(Row.of(HostedUpdate.WAIVE_ITEM, "", () -> askWaive(us)));
            }
        }
        if (crash != null) {
            rows.add(Row.of(HostedHomeState.REPORT_CRASH, "", () -> CrashReport.show(activity, crash)));
        }
        WorksReport.addRows(activity, rows, this::changed, TestedPhones.MACOS, TestedPhones.MACOS_ROOTED);
        if (st.action == HostedHomeState.Action.OPEN_SCREEN || logThere) {
            rows.add(Row.of(activity.getString(R.string.hosted_panel_show_logs_row), "", () -> HostedGuestPanel.showLogs(activity, SYS)));
        }
        rows.add(Row.of(HostedPrefs.frameRateMenu(HostedPrefs.hz60(activity, SYS)), "", this::chooseFrameRate));
        rows.add(HostedFastMemory.row(activity, SYS, this::changed));
        rows.add(Row.of(HostedRam.menu(SYS, HostedPrefs.ramMiB(activity, SYS)), "", () -> HostedRamChoice.ask(activity, SYS, this::check)));
        rows.add(Row.of(activity.getString(R.string.mac_home_rooted_mode_row), "", () -> openRooted(false)));
        if (dataThere && !removingAll) {
            rows.add(Row.danger(activity.getString(R.string.mac_home_erase_row), this::askErase));
        }
        if (folderThere && !removingAll) {
            rows.add(Row.danger(HostedMacRemove.MENU_ITEM, this::askRemoveAll));
        }
        return rows;
    }

    /** The frame rate (HostedPrefs.hz60): 60 Hz (the default) or the panel's, with what the panel's costs; kept for the next start. */
    private void chooseFrameRate() {
        boolean on = HostedPrefs.hz60(activity, SYS);
        new Ask(activity)
                .setTitle(HostedPrefs.FRAME_RATE_TITLE + ": " + HostedPrefs.frameRateLabel(on))
                .setMessage(HostedPrefs.frameRateExplain(SYS))
                .setPositiveButton(activity.getString(on ? R.string.hosted_panel_use_panel_rate_button : R.string.duo_frame_rate_use_60_button), (d, w) -> {
                    HostedPrefs.setHz60(activity, SYS, !on);
                    Toast.makeText(activity, HostedPacing.chosen(HostedPrefs.FRAME_RATE_TITLE, HostedPrefs.frameRateLabel(!on),
                            HostedService.running(SYS)), Toast.LENGTH_LONG).show();
                    changed();
                })
                .setNegativeButton(activity.getString(R.string.common_cancel), null)
                .show();
    }

    /** The set's update (PhoneSetupHosted.update in the setup's service): the kernel or the seed of a set this phone made, made again. */
    private void startUpdate() {
        if (busy()) {
            return;
        }
        try {
            SetupService.startHostedUpdate(activity, SYS);
            activity.startActivity(SetupActivity.openAt(activity, SYS));
        } catch (RuntimeException e) {
            Toast.makeText(activity, activity.getString(R.string.hosted_panel_update_failed_toast, e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    /**
     * "Start without the update", once an update did not finish (it failed or was cancelled): the set as it is still starts, and a phone
     * that cannot make the kernel must not lose macOS to an app update. The choice holds for what was found (PhoneSetupHosted.waive);
     * the start's question follows at once.
     */
    private void askWaive(PhoneSetupHosted.UpdateState us) {
        new Ask(activity)
                .setTitle(HostedUpdate.waiveTitle(SYS))
                .setMessage(HostedUpdate.waiveText(SYS))
                .setPositiveButton(HostedUpdate.WAIVE_YES, (d, w) -> {
                    if (st.action != HostedHomeState.Action.UPDATE) {
                        return;         // the entry moved on while the question stood (an update began, the set changed)
                    }
                    PhoneSetupHosted.waive(activity, us);
                    check();
                    if (!busy()) {
                        askMode();
                    }
                })
                .setNegativeButton(activity.getString(R.string.common_cancel), null)
                .show();
    }

    // -- erase and remove

    /** Deletes macOS's Data store (HostedData.erase): it starts as new from its seed; the image set stays. Not while it runs. */
    private void askErase() {
        if (removingAll) {
            return;
        }
        if (erasing || HostedService.running(SYS) || HostedService.guestAlive(activity, SYS)) {
            Toast.makeText(activity, activity.getString(R.string.hosted_panel_turn_off_stop_toast, SYS.name), Toast.LENGTH_LONG).show();
            return;
        }
        String size = dataBytes > 0 ? HostedData.size(dataBytes) : activity.getString(R.string.hosted_panel_erase_its_files);
        new Ask(activity).setTitle(activity.getString(R.string.mac_home_erase_title))
                .setMessage(activity.getString(R.string.hosted_guest_erase_system_message, SYS.name, size))
                .setPositiveButton(activity.getString(R.string.hosted_panel_erase_button), (d, w) -> {
                    erasing = true;
                    final File root = HostedRun.root(activity, SYS);
                    final File dataDir = HostedRun.data(root);
                    new Thread(() -> {
                        String said;
                        try {
                            said = activity.getString(R.string.hosted_panel_erased_toast, HostedData.size(HostedData.erase(dataDir, SIZER)));
                            // the account the set was made with stays while the set is there, else it goes (nothing asks for it again)
                            HostedMacAccount.erase(root);
                            // the device's picture was of that Mac
                            HostedThumb.file(root).delete();
                        } catch (IOException e) {
                            said = activity.getString(R.string.hosted_panel_not_erased_toast, e.getMessage());
                        }
                        final String text = said;
                        ui.post(() -> {
                            erasing = false;
                            Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
                            check();
                        });
                    }, "mac-erase").start();
                })
                .setNegativeButton(activity.getString(R.string.common_cancel), null)
                .show();
    }

    /** What deleting macOS's folder and its work folder gives back (HostedMacRemove words it). */
    private static long freedNow(Context c) {
        return FileTrees.freedBytes(Arrays.asList(HostedRun.root(c, SYS), PhoneSetupHosted.work(c, SYS)));
    }

    /** "Remove macOS from this phone?": the image set and the Mac's data together; not while macOS runs or another install does. */
    private void askRemoveAll() {
        if (removingAll) {
            return;
        }
        String no = SetupHostedScreen.removeRefusal(activity, SYS);
        if (no == null && HostedService.guestAlive(activity, SYS)) {
            no = activity.getString(R.string.hosted_panel_turn_off_stop_toast, SYS.name);
        }
        if (no != null) {
            Toast.makeText(activity, no, Toast.LENGTH_LONG).show();
            return;
        }
        final File root = HostedRun.root(activity, SYS);
        new Thread(() -> {
            long bytes = freedNow(activity);
            long data = HostedData.bytes(HostedRun.data(root), SIZER);
            String extra = RootedRemove.panelExtra(new RootedPrefs(activity).stageKnown());
            ui.post(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                new Ask(activity).setTitle(HostedMacRemove.TITLE)
                        .setMessage(HostedMacRemove.text(bytes > 0 ? HostedData.size(bytes) : null, data, extra))
                        .setPositiveButton(HostedMacRemove.YES, (d, w) -> removeAll())
                        .setNegativeButton(HostedMacRemove.KEEP, null)
                        .show();
            });
        }, "mac-remove-ask").start();
    }

    /** Deletes macOS's image set, work folder and Data store, off the UI thread (the same as Remove, then what is left of the folder). */
    private void removeAll() {
        if (removingAll) {
            return;
        }
        removingAll = true;
        final File root = HostedRun.root(activity, SYS);
        new Thread(() -> {
            long freed = -1;
            int left = 0;
            String error = null;
            try {
                freed = freedNow(activity);
                // the folders first, with no link followed; then Remove's own bookkeeping (the unfinished setup, the account),
                // whose deletes find nothing left
                left = HostedMacRemove.deleteAll(root) + HostedMacRemove.deleteAll(PhoneSetupHosted.work(activity, SYS));
                PhoneSetupHosted.remove(activity, SYS);
                SetupService.forget(activity, SYS.id);
                AppLog.note(activity, "mac-home: macOS removed from this phone, " + left + " entries left");
            } catch (RuntimeException e) {
                AppLog.note(activity, "mac-home: removing macOS from this phone failed: " + e.getMessage());
                error = activity.getString(R.string.ipa27_remove_failed_toast, e.getMessage());
            }
            final String text = error != null ? error : HostedMacRemove.done(freed, left);
            ui.post(() -> {
                removingAll = false;
                Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
                check();
            });
        }, "mac-remove").start();
    }
}
