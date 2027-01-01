package com.asoft.ios;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.os.Build;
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
import java.util.List;

/**
 * watchOS 27 (HostedSystem.WATCHOS), iOS 16 (HostedSystem.IOS16) iOS 7 (HostedSystem.IOS7), the iPhone Duo or visionOS 27 (HostedSystem.VISIONOS: its GPU plug-in is part of its set) on the hosted XNU engine, as a system on the home page
 * (HomeSystem). Both are made on the phone by the in-app Set up (Setup page; tools/watch/put-watch-set.sh and tools/ios16/put-ios16-set.sh still put a PC-made set there) into their own
 * folder under files/, and run by the one engine without root; there is no setup and no rooted mode. The page lists the system whenever the build carries the engine
 * (shown); before its set is there it says "Not on this phone yet" and Get opens the setup page at it. Start checks the phone and Android's child process limit as iOS
 * 27's does, then opens the screen (HostedScreenActivity). Details has the log of the boot and the erase of the Data store.
 * iOS 7 has no Graphics and no "Fast memory" row; its line when ready says which chip runs it.
 * It follows the service and the files between resume() and pause() (MainActivity's onResume and onPause).
 */
final class HostedGuestPanel implements HomeSystem {
    private static final long POLL_MS = 1500;
    /** iOS 16's device tint; the watch has the device's own. */
    static final int[] TINT_16 = {0xff5ad1c8, 0xff2f8fe0, 0xff3a56c9};
    /** iOS 7: light blue, violet and pink, as bright as the system it stands for. */
    static final int[] TINT_7 = {0xff6fd3f5, 0xff6a6be0, 0xfff2628f};
    /** watchOS: graphite into teal, the colours of its rings' ground. */
    static final int[] TINT_WATCH = {0xff49d6b8, 0xff2a8f9e, 0xff243b7a};
    /** visionOS: its living room's dusk, graphite into blue. */
    static final int[] TINT_VISION = {0xff8aa4d6, 0xff4a5f9e, 0xff23284a};

    /** The Duo: its dunes at dusk. */
    static final int[] TINT_DUO = {0xff8fa9bd, 0xff9b8a76, 0xff4a3b33};

    private final HostedSystem sys;
    private final Activity activity;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable listener;
    private HostedHomeState.State st = new HostedHomeState.State();
    /** The record "Report this crash" opens, null when none stands (CrashReport.pendingFor; goes when the system starts again). */
    private CrashReport.Record crash;
    private HostedHomeState.Action action = HostedHomeState.Action.NONE;
    private SystemLine.Kind kind = SystemLine.Kind.CHECKING;
    private String lineText = "", primaryLabel = "Start", full = "";
    private boolean stopVisible, devicePresent, ready, checking, polling, erasing;
    private Bitmap shot;
    private long shotTime;
    private HostedImage.Check image;
    private HostedGate.Verdict verdict;
    private long dataBytes = -1, freeBytes = -1;
    private boolean dataThere;
    /** The build has no setup plan for the system, and a setup of it was begun here and not finished (HostedSetupHome's facts). */
    private boolean noPlan, setupStarted;
    /** The set against this build's pins (PhoneSetupHosted.updateState); null for a system without an update and before the first check. */
    private PhoneSetupHosted.UpdateState update;
    private static final HostedData.Sizer SIZER = FileTrees::allocated;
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

    HostedGuestPanel(Activity a, HostedSystem system) {
        if (!system.guest()) {
            throw new IllegalArgumentException(system.name + " is not a guest of this panel");
        }
        sys = system;
        activity = a;
        apply(HostedService.state(sys));
    }

    /**
     * The page lists @s: this build carries the engine. A system that is not on the phone yet is listed too, as iOS 27 and macOS are:
     * "Not on this phone yet" with its Get (HostedHomeState, through HostedSetupHome); its folder is no longer the condition.
     */
    static boolean shown(Context c, HostedSystem s) {
        // visionOS: in a build without its plan only where a set was put there by hand (the manifest in files/hostedvision/image)
        return s.guest() && HostedDevice.carried(c) && (!s.vision() || PhoneSetupHosted.hasPlan(c, s)
                || new File(HostedRun.image(HostedRun.root(c, s)), HostedImage.MANIFEST).isFile());
    }

    // -- HomeSystem

    @Override
    public String name() {
        return sys.name;
    }

    @Override
    public Device device() {
        return sys.watch() ? Device.WATCH : sys.vision() ? Device.VISION : sys.duo() ? Device.DUO : sys.ios7() ? Device.IPHONE_HOME : Device.IPHONE_NOTCH;
    }

    @Override
    public int[] tint() {
        return sys.ios16() ? TINT_16 : sys.watch() ? TINT_WATCH : sys.vision() ? TINT_VISION : sys.duo() ? TINT_DUO : TINT_7;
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
        return SystemLine.of(kind, name(), lineText, primaryLabel, kind == SystemLine.Kind.RUNNING ? HostedService.runAgeMs() : 0, true,
                stopVisible);
    }

    @Override
    public void onButton() {
        tapped(false);
    }

    @Override
    public void onPicture() {
        tapped(true);
    }

    /**
     * A tap on the picture asks "Start iOS 16?" first; the button asks only while memory is tight. Only a plain Start of a ready set
     * asks: opening the screen, the setup and the checks do what they did.
     */
    private void tapped(boolean picture) {
        boolean plain = !erasing && ready && action == HostedHomeState.Action.START && !HostedService.running(sys)
                && !HostedService.running() && !SetupService.busy();
        if (plain && (picture || StartConfirm.tight(activity, sys))) {
            StartConfirm.ask(activity, sys, false, this::primaryAction);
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
        return true;
    }

    @Override
    public String detailText() {
        return full;
    }

    @Override
    public List<Row> detailRows() {
        List<Row> rows = new ArrayList<>();
        PhoneSetupHosted.UpdateState us = update;
        if (sys.cardUpdates() && us != null && us.needed() && !HostedService.running(sys) && !SetupService.state.running) {
            rows.add(Row.of(HostedUpdate.menuUpdate(sys), us.inputBytes > 0 ? HostedUpdate.inputDownload(us.inputBytes) : "", this::startUpdate));
            if (!us.waived && us.unfinished != null) {
                // the way past an update that did not finish or was refused (no network, Apple's kernel too big to fetch): the
                // set starts as it is, on CPU drawing with its warning
                rows.add(Row.of(HostedUpdate.WAIVE_ITEM, "", () -> askWaive(us)));
            }
        }
        if (crash != null) {
            rows.add(Row.of(HostedHomeState.REPORT_CRASH, "", () -> CrashReport.show(activity, crash)));
        }
        WorksReport.addRows(activity, rows, this::check, WorksReport.guestKey(sys));
        rows.add(Row.of(activity.getString(R.string.hosted_panel_show_logs_row), "", () -> showLogs(activity, sys)));
        if (hasGraphics() && HostedDevice.adreno()) {
            // the choice is for the next start (HostedPrefs.ios16Metal, watchMetal); a phone without an Adreno GPU has no Metal path to offer
            rows.add(Row.of(activity.getString(R.string.ios16_graphics_label), activity.getString(metalChosen()
                    ? R.string.ios16_graphics_value_metal : R.string.ios16_graphics_value_cpu), this::chooseGraphics));
        }
        if (sys.ios7()) {
            rows.add(Row.of(activity.getString(R.string.hosted_guest_phone_frame_row), HostedPrefs.PHONE_FRAMES[HostedPrefs.phoneFrame(activity)], this::choosePhoneFrame));
        }
        if (sys.duo()) {
            DuoRows.add(activity, rows, this::check);
        }
        if (sys.vision()) {
            rows.add(Row.of(activity.getString(R.string.vision_walk_title), HostedWalkMode.value(activity), () -> HostedWalkMode.tap(activity)));
            rows.add(Row.of(activity.getString(R.string.hosted_guest_room_row), VisionCameraMode.value(activity), () -> VisionCameraMode.tap(activity)));
            String controller = HostedPad.connected(activity);
            if (controller != null) {
                rows.add(Row.of(activity.getString(R.string.hosted_guest_controller_row), controller, () -> HostedPadSettings.show(activity, controller)));
            }
            if (HostedVrRemote.supported(activity)) {
                rows.add(Row.of(activity.getString(R.string.vision_vr_pair_title), "", () -> HostedVrRemote.pair(activity)));
            }
        }
        if (sys.fastMemory()) {
            rows.add(HostedFastMemory.row(activity, sys, this::check));
        }
        rows.add(Row.of(HostedRam.menu(sys, HostedPrefs.ramMiB(activity, sys)), "", () -> HostedRamChoice.ask(activity, sys, this::check)));
        rows.add(Row.of(HostedBar.slimMenu(HostedBar.slim(activity)), "", () -> HostedBar.askSlim(activity, this::check)));
        if (dataThere && !erasing) {
            rows.add(Row.danger(eraseRowLabel(), this::askErase));
        }
        return rows;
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

    // -- follows the service while the page shows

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

    /** The set's check reads its manifest and the sizes of its files: off the UI thread. */
    private void check() {
        if (checking) {
            return;
        }
        checking = true;
        final File root = HostedRun.root(activity, sys);
        final Bitmap hadShot = shot;
        final long hadShotTime = shotTime;
        final CrashReport.Record hadCrash = crash;
        new Thread(() -> {
            PhoneSetupHosted.reopenIfPlugInLost(activity, sys);
            CrashReport.Record rec = CrashReport.pendingCached(activity, HostedCrash.osOf(sys), hadCrash);
            HostedImage.Check img = HostedImage.check(HostedRun.image(root), sys);
            HostedGate.Verdict gate = HostedDevice.check(activity, sys);
            File dataDir = HostedRun.data(root);
            long data = HostedData.bytes(dataDir, SIZER);
            boolean there = HostedData.exists(dataDir);
            long free = activity.getFilesDir().getUsableSpace();
            String state = HostedService.state(sys);
            boolean noPlanNow = !PhoneSetupHosted.hasPlan(activity, sys), startedNow = PhoneSetupHosted.started(activity, sys);
            PhoneSetupHosted.UpdateState us = sys.cardUpdates() && !noPlanNow ? PhoneSetupHosted.updateState(activity, sys) : null;
            File thumb = HostedThumb.file(root);
            long thumbTime = thumb.lastModified();
            Bitmap picture = thumbTime == 0 ? null : thumbTime == hadShotTime && hadShot != null ? hadShot : BitmapFactory.decodeFile(thumb.getPath());
            ui.post(() -> {
                checking = false;
                crash = rec;
                noPlan = noPlanNow;
                setupStarted = startedNow;
                update = us;
                image = img;
                verdict = gate;
                dataBytes = data;
                dataThere = there;
                freeBytes = free;
                shot = picture;
                shotTime = picture == null ? 0 : thumbTime;
                apply(state);
            });
        }, "guest-panel").start();
    }

    /** Works the state out (HostedHomeState, as macOS's entry does) from what the last check found and what the service says now. */
    private void apply(String state) {
        HostedHomeState.Facts f = new HostedHomeState.Facts();
        f.system = sys;
        f.ramMiB = HostedPrefs.ramMiB(activity, sys);
        f.up = !HostedService.IDLE.equals(state);
        f.starting = HostedService.STARTING.equals(state);
        f.stopping = HostedService.STOPPING.equals(state);
        f.startError = HostedService.startError(sys);
        String ended = HostedService.lastEnd(activity, sys);
        f.lastRun = ended.isEmpty() ? "" : HostedData.lastRunLine(ended, HostedService.lastEndAt(activity, sys), System.currentTimeMillis(),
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
        File imageDir = HostedRun.image(HostedRun.root(activity, sys));
        f.imageFolder = imageDir.getPath();
        f.crashCause = crash == null ? null : crash.cause;
        // iOS 7's ready line names the chip, as iOS 27's does
        f.chipLine = sys.ios7() ? HostedCard.chipLine(Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : null, verdict != null && verdict.cpuDraw) : null;
        f.engine = HostedRun.engineFile(activity).isFile();
        f.dataBytes = dataBytes;
        f.freeBytes = freeBytes;
        PhoneSetupHosted.UpdateState us = update;
        boolean kernelWaits = hasGraphics() && us != null && us.needed();
        boolean gateCpu = verdict != null && verdict.cpuDraw;
        String extra = hasGraphics() && metalChosen() && !gateCpu
                ? activity.getString(kernelWaits ? (sys.watch() ? R.string.watch_graphics_line_metal_kernel : R.string.ios16_graphics_line_metal_kernel)
                        : (sys.watch() ? R.string.watch_graphics_line_metal : R.string.ios16_graphics_line_metal), sys.name)
                : sys.duo() ? "" : HostedGate.guestDrawLine(sys, new File(imageDir, HostedRun.WATCH_ADDON).isFile(), gateCpu || sys.ios16() || !sys.ios7() && !metalChosen());
        boolean metalUsed = hasGraphics() && metalChosen() && !gateCpu && !kernelWaits;
        HostedGuestFacts.fill(f, sys, f.setWhole, us, metalChosen(), metalUsed, HostedPrefs.metalCacheMade(activity, sys), extra,
                activity::getString);
        // the setup's own line, while the set is not whole or a setup runs (macOS's entry does the same)
        HostedSetupHome.Facts sf = new HostedSetupHome.Facts();
        sf.system = sys;
        sf.checking = image == null;
        sf.gate = f.gate;
        sf.noPlan = noPlan;
        sf.setWhole = f.setWhole;
        sf.imageProblem = image == null || image.ok ? "" : image.problem;
        sf.started = setupStarted;
        SetupService.State ss = SetupService.state;
        boolean mine = sys.id.equals(ss.target);
        sf.running = ss.running && mine;
        sf.paused = ss.paused;
        sf.updating = SetupService.hostedUpdate();
        sf.progress = sf.running ? SetupState.runningHosted(activity, sys) : null;
        sf.error = !ss.running && mine ? ss.error : null;
        f.setup = f.up ? null : HostedSetupHome.line(sf);
        st = HostedHomeState.decide(f);
        ready = st.ready;
        stopVisible = st.turnOff;
        full = st.full;
        lineText = st.line;
        primaryLabel = st.button;
        kind = st.kind;
        devicePresent = st.present;
        action = st.action;
        changed();
    }

    // -- the button

    private void primaryAction() {
        if (erasing) {
            return;
        }
        if (action == HostedHomeState.Action.OPEN_SCREEN || HostedService.running(sys)) {
            activity.startActivity(new Intent(activity, HostedScreenActivity.class));
            return;
        }
        if (action == HostedHomeState.Action.OPEN_SETUP) {
            activity.startActivity(SetupActivity.openAt(activity, sys));
            return;
        }
        if (action == HostedHomeState.Action.NONE) {
            return;
        }
        if (action == HostedHomeState.Action.UPDATE) {
            // a set whose kernel is not this build's: the update comes before a start (HostedHomeState), as iOS 27's and macOS's
            startUpdate();
            return;
        }
        if (action == HostedHomeState.Action.RECHECK || !ready) {
            Toast.makeText(activity, R.string.hosted_panel_rechecking_toast, Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                HostedDevice.recheck(activity, sys);
                ui.post(this::check);
            }, "guest-recheck").start();
            return;
        }
        if (HostedService.running() || SetupService.busy()) {
            Toast.makeText(activity, activity.getString(R.string.hosted_limit_only_one_toast,
                    HostedRules.onlyOne(sys, HostedService.running() ? HostedService.system() : null)), Toast.LENGTH_LONG).show();
            return;
        }
        start();
    }

    /** Android's child process limit, the memory sheet, then the service and the screen. */
    private void start() {
        kind = SystemLine.Kind.STARTING;
        lineText = activity.getString(R.string.hosted_panel_checking_limit_status);
        full = "";
        stopVisible = false;
        changed();
        new Thread(() -> {
            HostedPhantom.State ls = HostedPhantomAccess.state(activity, true);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing()) {
                    return;
                }
                if (HostedPhantom.opensLimitScreen(ls)) {
                    activity.startActivity(new Intent(activity, HostedLimitActivity.class).putExtra(HostedService.EXTRA_SYSTEM, sys.id));
                    check();
                    return;
                }
                // (a set made anew over kept data: asked here, where the user can answer; the start itself would only refuse)
                final Runnable next = () -> HostedSeedAsk.before(activity, sys, () -> HostedCpuDraw.askThen(activity, sys, () -> LowMemory.askBeforeStart(activity, sys.name, HostedPrefs.needBytes(HostedPrefs.ramMiB(activity, sys)), () -> {
                    try {
                        HostedService.start(activity, sys, false);
                        activity.startActivity(new Intent(activity, HostedScreenActivity.class));
                    } catch (RuntimeException e) {
                        Toast.makeText(activity, activity.getString(R.string.hosted_limit_start_failed_toast, sys.name, e.getMessage()),
                                Toast.LENGTH_LONG).show();
                    }
                    check();
                })));
                // iOS 16 on the phone's GPU with a kernel older than that needs: it would start on the CPU, so the warning of CPU drawing
                // (HostedGate.cpuDrawWarning) comes first, with the way out; asked at every start until the kernel is updated
                String older = kernelWarning();
                if (older == null) {
                    next.run();
                } else {
                    HostedCpuDraw.askWarned(activity, sys, older, next);
                }
            });
        }, "guest-limit").start();
    }

    /** The system has the Graphics choice (iOS 16 and the watch). */
    private boolean hasGraphics() {
        return sys.metalChoice();
    }

    /** The user's graphics choice: true (the default) is the phone's GPU through Metal. */
    private boolean metalChosen() {
        // visionOS has no choice: the phone's GPU through the plug-in of its set, unless the gate says CPU drawing
        return sys.vision() || (sys.watch() ? HostedPrefs.watchMetal(activity) : HostedPrefs.ios16Metal(activity));
    }

    private String eraseRowLabel() {
        return sys.watch() ? activity.getString(R.string.hosted_guest_erase_watch_row)
                : sys.duo() ? activity.getString(R.string.hosted_guest_erase_duo_row)
                : activity.getString(R.string.hosted_guest_erase_system_row, sys.name);
    }

    private String eraseTitle() {
        return sys.watch() ? activity.getString(R.string.hosted_guest_erase_watch_title)
                : sys.duo() ? activity.getString(R.string.hosted_guest_erase_duo_title)
                : activity.getString(R.string.hosted_guest_erase_system_title, sys.name);
    }

    private String eraseMessage() {
        String size = dataBytes > 0 ? HostedData.size(dataBytes) : activity.getString(R.string.hosted_panel_erase_its_files);
        return sys.watch() ? activity.getString(R.string.hosted_guest_erase_watch_message, size)
                : sys.duo() ? activity.getString(R.string.hosted_guest_erase_duo_message, size)
                : activity.getString(R.string.hosted_guest_erase_system_message, sys.name, size);
    }

    /** The warning of a start that falls to CPU drawing for the kernel (the choice is the phone's GPU, the GPU is usable, the kernel waits), or null. */
    private String kernelWarning() {
        PhoneSetupHosted.UpdateState us = update;
        if (!hasGraphics() || !metalChosen() || HostedDevice.cpuDraw(sys) || us == null || !us.needed()) {
            return null;
        }
        return HostedGate.cpuDrawWarning(sys, activity.getString(sys.watch() ? R.string.watch_metal_needs_kernel : R.string.ios16_metal_needs_kernel, sys.name, HostedUpdate.menuUpdate(sys)));
    }

    // -- the log of the boot

    /** "Start without the update…": asks, and on a yes the card goes back to Start (PhoneSetupHosted.waive), as macOS's entry does. */
    private void askWaive(PhoneSetupHosted.UpdateState us) {
        new Ask(activity)
                .setTitle(HostedUpdate.waiveTitle(sys))
                .setMessage(HostedUpdate.waiveText(sys))
                .setPositiveButton(HostedUpdate.WAIVE_YES, (d, w) -> {
                    if (action != HostedHomeState.Action.UPDATE) {
                        return;         // the card moved on while the question stood (an update began, the set changed)
                    }
                    PhoneSetupHosted.waive(activity, us);
                    check();
                })
                .setNegativeButton(activity.getString(R.string.common_cancel), null)
                .show();
    }

    /** The set's kernel update (PhoneSetupHosted.update in the setup's service), the way macOS's Details has it. */
    private void startUpdate() {
        if (HostedService.running() || SetupService.busy()) {
            Toast.makeText(activity, activity.getString(R.string.hosted_limit_only_one_toast,
                    HostedRules.onlyOne(sys, HostedService.running() ? HostedService.system() : null)), Toast.LENGTH_LONG).show();
            return;
        }
        try {
            SetupService.startHostedUpdate(activity, sys);
            activity.startActivity(SetupActivity.openAt(activity, sys));
        } catch (RuntimeException e) {
            Toast.makeText(activity, activity.getString(R.string.hosted_panel_update_failed_toast, e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    /**
     * iOS 16's graphics: CPU drawing (the default) or the phone's GPU through the Metal add-on; read at the next start. Whether the
     * Metal line names a download is asked first (it hashes the add-on in the set: off the UI thread).
     */
    private void chooseGraphics() {
        new Thread(() -> {
            final boolean fetch = sys.watch() ? HostedAddonWatch.downloadNeeded(activity) : HostedAddon16.downloadNeeded(activity);
            final int mb = sys.watch() ? HostedAddonWatch.sizeMB(activity) : HostedAddon16.sizeMB(activity);
            ui.post(() -> {
                if (!activity.isFinishing()) {
                    showGraphicsChoice(fetch ? activity.getString(R.string.ios16_graphics_option_metal_fetch, mb)
                            : activity.getString(R.string.ios16_graphics_option_metal));
                }
            });
        }, "guest-graphics").start();
    }

    private void showGraphicsChoice(String metalItem) {
        final String[] items = {activity.getString(R.string.ios16_graphics_option_cpu), metalItem};
        final boolean metal = metalChosen();
        new AlertDialog.Builder(activity).setTitle(sys.watch() ? R.string.watch_graphics_title : R.string.ios16_graphics_title)
                .setSingleChoiceItems(items, metal ? 1 : 0, (d, which) -> {
                    boolean on = which == 1;
                    if (on != metal) {
                        if (sys.watch()) {
                            HostedPrefs.setWatchMetal(activity, on);
                        } else {
                            HostedPrefs.setIos16Metal(activity, on);
                        }
                        Toast.makeText(activity, HostedService.state(sys).equals(HostedService.IDLE) ? R.string.ios16_graphics_saved_toast
                                : sys.watch() ? R.string.watch_graphics_next_start_toast : R.string.ios16_graphics_next_start_toast, Toast.LENGTH_LONG).show();
                        check();
                        changed();
                    }
                    d.dismiss();
                })
                .setNegativeButton(R.string.ios16_graphics_cancel_button, null).show();
    }

    /** The drawn iPhone 5s around iOS 7's running screen: its finish, or none. */
    private void choosePhoneFrame() {
        new AlertDialog.Builder(activity).setTitle(R.string.hosted_guest_phone_frame_row)
                .setSingleChoiceItems(HostedPrefs.PHONE_FRAMES, HostedPrefs.phoneFrame(activity), (d, which) -> {
                    HostedPrefs.setPhoneFrame(activity, which);
                    d.dismiss();
                    changed();
                })
                .setNegativeButton(R.string.common_cancel, null)
                .show();
    }

    /** Logs, with @system's records and logs only (the Details row "Show logs"). */
    static void showLogs(Activity activity, HostedSystem system) {
        activity.startActivity(new Intent(activity, LogsActivity.class).putExtra(LogsActivity.EXTRA_SYSTEM, LogsFilter.of(system)));
    }

    // -- erase

    /** Deletes the Data store (HostedData.erase): the next start makes it again from the set's seed; the image set stays. Not while it runs. */
    private void askErase() {
        if (erasing || HostedService.running(sys) || HostedService.guestAlive(activity, sys)) {
            Toast.makeText(activity, activity.getString(R.string.hosted_guest_turn_off_toast, sys.name), Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(activity).setTitle(eraseTitle())
                .setMessage(eraseMessage())
                .setPositiveButton(R.string.hosted_panel_erase_button, (d, w) -> {
                    erasing = true;
                    final File dataDir = HostedRun.data(HostedRun.root(activity, sys));
                    new Thread(() -> {
                        String said;
                        try {
                            said = activity.getString(R.string.hosted_panel_erased_toast, HostedData.size(HostedData.erase(dataDir, SIZER)));
                            HostedPrefs.setMetalCacheMade(activity, sys, false);  // the shader cache lived on that store
                        } catch (IOException e) {
                            said = activity.getString(R.string.hosted_panel_not_erased_toast, e.getMessage());
                        }
                        final String text = said;
                        ui.post(() -> {
                            erasing = false;
                            Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
                            check();
                        });
                    }, "guest-erase").start();
                })
                .setNegativeButton(R.string.common_cancel, null)
                .show();
    }
}

