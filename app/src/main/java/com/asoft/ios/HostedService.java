package com.asoft.ios;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Keeps iOS 27 (OneiOS's xnuhost, the hosted XNU mode) alive in the foreground while it runs: the process is this
 * app's own child (Render.spawn, like QEMU), the screen is an Activity that only looks at it (HostedScreenActivity).
 * One guest at a time: not while a QEMU guest runs or is set up (Guest.start refuses the other way round), and a
 * second start while this one runs is refused (xnuhost also holds a flock on run/data/xnuhost.lock). Stopped by the
 * pid in session/xnuhost.pid, after checking that process's command line (HostedRun.stop): TERM, 20 s, KILL. While it runs the
 * phone's free room is watched (HostedData.Watch): a warning when it gets low, and below the stop line the guest is turned off the
 * way Stop does, because its Data store only grows and a disk that cannot grow breaks the guest's data. A run that drew its first
 * picture and lived ten minutes is kept for the works report (WorksReport.keepHosted), and an end nobody asked for leaves a crash
 * record with xnuhost's log (CrashReport.captureHosted), as the QEMU guests' runs do.
 *
 * The whole xnuhost tree is the guest (HostedLeftover: its main, factory and task processes all hold the Data store's flock). A
 * Stop waits until none of them is left before the state is idle again, and a Start that finds some of an earlier run that this
 * process does not follow ends them first. The engine itself shuts down when the app's process is gone (the life line,
 * Render.spawnLifeLine).
 */
public class HostedService extends Service {
    private static final String CHANNEL = "hosted";
    private static final int NOTIFICATION = 3, NOTIFICATION_END = 4, NOTIFICATION_IPA = 5, NOTIFICATION_IPA_DONE = 6;
    static final String ACTION_STOP = "stop";
    /** A start asked for from the warning on the limit's screen (a phone where the child process limit cannot be lifted). */
    static final String EXTRA_WARNED = "warned";
    /**
     * The pixels of the screen the start was asked on (HostedDisplay.panel of the activity that asked): what "automatic"
     * draws iOS for. A service is on no display, and a foldable has two, so the asking screen says which. 0: not told.
     */
    static final String EXTRA_SCREEN_W = "screen-w", EXTRA_SCREEN_H = "screen-h";

    /** idle: nothing; starting: asked for or spawned, no first frame yet; running; stopping: the stop was asked for. */
    static final String IDLE = "idle", STARTING = "starting", RUNNING = "running", STOPPING = "stopping";
    private static final Object LOCK = new Object();
    private static volatile String state = IDLE;
    /** True from the start command to the end of the run thread: one run thread at a time. Under LOCK. */
    private static boolean runThread;
    /** Why the last start did not happen or the last run ended on its own wrongly; null after a good start. */
    static volatile String startError;
    /** How the last run ended, one line ("" before any). */
    static volatile String lastEnd = "";
    /** When it ended (epoch ms); 0 before any. */
    static volatile long lastEndAt;
    /** The pid of xnuhost as this service spawned it (its child); 0 when none. */
    private static volatile int childPid;
    /** What the start found out about Android's child process limit (HostedPhantom), for how a SIGKILL of this run is told. */
    private static volatile HostedPhantom.State limitState = HostedPhantom.State.ASSUMED_ON;
    /** The start on its way came from the warning on the limit's screen ({@link #EXTRA_WARNED}); set with runThread, under LOCK. */
    private static volatile boolean warned;
    /** The screen of {@link #EXTRA_SCREEN_W}, null when the start did not tell one; set with runThread, under LOCK. */
    private static volatile int[] askedScreen;
    /** MemAvailable is sampled this often while xnuhost runs, in ms: the lowest sample tells a kill for memory from one for the limit. */
    private static final long SAMPLE_MS = 10_000;

    /** Room xnuhost's Data store needs on top of the image set (five runs made it 2.7 GB). */
    static final long MIN_FREE_BYTES = 1_500_000_000L;

    /**
     * iOS 27's number where the QEMU guests have Guest.IOS16 / IOS26 / WATCH: its crash records (CrashReport.captureHosted, the
     * "os" of the record and its notice) and its works report (WorksReport). Not 27: that is the watch's.
     */
    static final int OS = 127;
    /** How often a run that counts for the works report updates what it kept (WorksReport.keepHosted), in ms. */
    private static final long WORKS_EVERY_MS = 60_000;
    /** The system destroyed the service while xnuhost ran and onDestroy sent it TERM: the run's end is told as that. */
    private static volatile boolean endedByDestroy;

    /** The start is ending an xnuhost from before (the panel says so). */
    private static volatile boolean clearing;

    private PowerManager.WakeLock wakeLock;
    /**
     * The phone's side of xnuhost's overlay bridges (battery tree, vibration, nameservers), while a run is on its way or going.
     * Made on the run thread, stopped by the run thread (finishRun) or the main thread (onDestroy): only touched under LOCK, so that
     * an onDestroy between the start and the assignment leaves nothing registered.
     */
    private HostedOverlay overlay;
    /** onDestroy has run (under LOCK): an overlay made after it is stopped at once. */
    private boolean destroyed;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    // -- what the screens ask

    /** The guest is up or on its way (or going down): this app's one iOS 27 is taken. */
    static boolean running() {
        return !IDLE.equals(state);
    }

    static String state() {
        return state;
    }

    /** The start is ending an xnuhost from before (HostedLeftover.CLEARING). */
    static boolean clearing() {
        return clearing;
    }

    /**
     * An xnuhost of this app's is alive (any process of its tree), whether or not this process follows it (after an app restart
     * nothing here does). Reads /proc: not on the UI thread.
     */
    static boolean guestAlive(Context c) {
        return !host(c).list().isEmpty();
    }

    /** An xnuhost from before is alive and this process follows no run: what the panel shows as "still running" (reads /proc). */
    static boolean leftoverAlive(Context c) {
        return HostedLeftover.decide(running(), host(c).list()) == HostedLeftover.Start.LEFTOVER;
    }

    /** How the last run ended: from this process when it saw one, else from what was kept (a fresh process after an app restart). */
    static String lastEnd(Context c) {
        settleUnseenEnd(c);
        return lastEnd.isEmpty() ? HostedPrefs.lastEnd(c) : lastEnd;
    }

    static long lastEndAt(Context c) {
        settleUnseenEnd(c);
        return lastEnd.isEmpty() ? HostedPrefs.lastEndAt(c) : lastEndAt;
    }

    /**
     * A run that ended without this process seeing it (Android ended the app with it, or the phone restarted) left its run marker
     * (HostedPrefs.setRunStarted) and no last-end line. When a marker is there, this process has no run and no xnuhost is alive,
     * the line is written now from the marker. The marker is checked first (one prefs read), so the panel's poll pays nothing
     * when there is none.
     */
    static void settleUnseenEnd(Context c) {
        long at = HostedPrefs.runStartedAt(c);
        if (at == 0) {
            return;
        }
        synchronized (LOCK) {
            if (runThread || !IDLE.equals(state)) {
                return;
            }
        }
        if (guestAlive(c)) {
            return;
        }
        String text = HostedData.unseenEndText(HostedPrefs.runLimit(c));
        lastEnd = text;
        lastEndAt = at;
        HostedPrefs.setLastEnd(c, text, at);
        // a cut run: its log is kept one more generation at the next start (HostedRun.keepExtraGeneration)
        HostedPrefs.setLastRunMs(c, 0);
    }

    private void setLastEnd(String how) {
        lastEnd = how;
        lastEndAt = System.currentTimeMillis();
        HostedPrefs.setLastEnd(this, how, lastEndAt);
    }

    /** Asks for a start. The state is set here, before the service runs, so a screen opened at once finds a guest on its way. */
    static void start(Context c) {
        start(c, false);
    }

    /**
     * As above; @afterWarning: the user asked for it from the warning on the limit's screen, which is what lets a phone start
     * where Android's child process limit cannot be lifted (HostedPhantom.mayStart). It opens nothing else.
     */
    static void start(Context c, boolean afterWarning) {
        boolean fresh = false;
        synchronized (LOCK) {
            if (IDLE.equals(state)) {
                startError = null;
                state = STARTING;
                fresh = true;
            }
        }
        try {
            Intent start = new Intent(c, HostedService.class).putExtra(EXTRA_WARNED, afterWarning);
            int[] screen = HostedDisplay.panel(c);
            if (screen != null) {
                start.putExtra(EXTRA_SCREEN_W, screen[0]).putExtra(EXTRA_SCREEN_H, screen[1]);
            }
            c.startForegroundService(start);
        } catch (RuntimeException e) {
            // the system refused the service (the app is not in the foreground, say): nothing is on its way
            if (fresh) {
                startError = "iOS 27 could not be started: " + e.getMessage();
                state = IDLE;
            }
            throw e;
        }
    }

    /** Asks for the stop (the notification's button does the same). */
    static void stop(Context c) {
        c.startForegroundService(new Intent(c, HostedService.class).setAction(ACTION_STOP));
    }

    // -- the service

    private void foreground(String text) {
        // a dead system_server must not end the guest (issue 43 was the setup's twin of this)
        Quiet.run(this, "hosted notification", () -> foreground0(text));
    }

    private void foreground0(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "iOS 27", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, HostedScreenActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, HostedService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("ASoftware iOS 27")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setOngoing(true);
        // K0: the stop ends xnuhost the way a TERM does (its tasks end, the Data store is synced); iOS's own shutdown
        // first is K1's (plan 1.12)
        n.addAction(new Notification.Action.Builder(null, "Stop iOS 27", stop).build());
        startForeground(NOTIFICATION, n.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
    }

    /** The installer's new lines: the queue keeps each end, the notification and a toast say what happens (Ipa27). */
    private void followIpa(File root, Ipa27.Follower log) {
        boolean changed = false;
        for (String line : log.poll()) {
            Ipa27.Event e = Ipa27.event(line);
            if (e == null) {
                continue;
            }
            changed = true;
            String said = Ipa27.apply(Ipa27.dir(root), e);
            if (said != null) {
                note("ipa: " + said);
                ui.post(() -> Toast.makeText(this, said, Toast.LENGTH_LONG).show());
                if (e.ends()) {
                    ipaDone(said, "installed".equals(e.word) || e.rest.startsWith("installed"));
                }
            }
        }
        if (changed) {
            ipaProgress();
        }
    }

    private String ipaShown = "";

    /** The notification of the install that runs: its app, its step and a bar; gone when none runs. */
    private void ipaProgress() {
        Quiet.run(this, "ipa notification", () -> {
            NotificationManager nm = getSystemService(NotificationManager.class);
            Ipa27.Live l = Ipa27.LIVE;
            if (!l.busy || l.id.isEmpty()) {
                if (!ipaShown.isEmpty()) {
                    nm.cancel(NOTIFICATION_IPA);
                    ipaShown = "";
                }
                return;
            }
            String text = l.text + (l.pct >= 0 ? " (" + l.pct + " %)" : "");
            if (text.equals(ipaShown)) {
                return;
            }
            ipaShown = text;
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "iOS 27", NotificationManager.IMPORTANCE_LOW));
            PendingIntent open = PendingIntent.getActivity(this, 3, new Intent(this, Ipa27Activity.class), PendingIntent.FLAG_IMMUTABLE);
            nm.notify(NOTIFICATION_IPA, new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle("Installing " + l.name + " in iOS 27")
                    .setContentText(text)
                    .setProgress(100, Math.max(0, l.pct), l.pct < 0)
                    .setOnlyAlertOnce(true)
                    .setOngoing(true)
                    .setContentIntent(open)
                    .build());
        });
    }

    /** An install's end, as a notification that stays until it is read. */
    private void ipaDone(String text, boolean ok) {
        Quiet.run(this, "ipa notification", () -> {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "iOS 27", NotificationManager.IMPORTANCE_LOW));
            PendingIntent open = PendingIntent.getActivity(this, 4, new Intent(this, Ipa27Activity.class), PendingIntent.FLAG_IMMUTABLE);
            nm.notify(NOTIFICATION_IPA_DONE, new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(ok ? android.R.drawable.stat_sys_download_done : android.R.drawable.stat_notify_error)
                    .setContentTitle(ok ? "App installed in iOS 27" : "App not installed in iOS 27")
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build());
        });
    }

    /**
     * A run the room watch turned off leaves a notification that stays: the service's own goes with the run, a toast is two
     * lines, and the user may be in another app when it happens.
     */
    private void tellOutOfRoom(String text) {
        Quiet.run(this, "hosted end notification", () -> {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "iOS 27", NotificationManager.IMPORTANCE_LOW));
            PendingIntent open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
            nm.notify(NOTIFICATION_END, new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle("iOS 27 was turned off")
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build());
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            foreground("Stopping iOS 27");
            stopGuest();
            return START_NOT_STICKY;
        }
        synchronized (LOCK) {
            if (runThread) {
                // a second start of the guest that runs or is on its way: refused (the screens say "Open" for it)
                foreground(STOPPING.equals(state) ? "Stopping iOS 27" : "iOS 27 is running");
                note("start refused: iOS 27 " + (STOPPING.equals(state) ? "is being stopped" : "runs already") + " (pid " + childPid + ")");
                return START_NOT_STICKY;
            }
            runThread = true;
            state = STARTING;
            warned = intent != null && intent.getBooleanExtra(EXTRA_WARNED, false);
            askedScreen = intent == null ? null
                    : HostedDisplay.upright(intent.getIntExtra(EXTRA_SCREEN_W, 0), intent.getIntExtra(EXTRA_SCREEN_H, 0));
        }
        foreground("Starting iOS 27");
        // a new run: what the last one's end left in the shade is old news, and so is its crash notice (CrashReport)
        Quiet.run(this, "hosted end notification", () -> getSystemService(NotificationManager.class).cancel(NOTIFICATION_END));
        CrashReport.startedAgain(this, OS);
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "asoft:hosted");
            wakeLock.acquire();
        }
        // the checks read 12 MB and the image's directory, and the fork is from the app's large process: not on the main thread
        new Thread(this::runGuest, "hosted-run").start();
        return START_NOT_STICKY;
    }

    /** Why this start must not happen now (null: it may); the first thing found. */
    private String refusal() {
        String device = HostedDevice.problem(this);
        if (device != null) {
            return device;
        }
        if (Guest.running() || Guest.setupOwns() || SetupService.busy()) {
            return "Only one iOS at a time: " + (SetupService.busy() ? "a setup is running" : Guest.osName(Guest.os(this)) + " is running");
        }
        File root = HostedRun.root(this);
        // (an update a kill cut short is finished before the set is read)
        PhoneSetupHosted.settle(this);
        HostedImage.Check image = HostedImage.check(HostedRun.image(root));
        if (!image.ok) {
            return image.problem;
        }
        // a set made with other pins than this build's waits for its update, which the panel offers (an adb-driven start and a
        // stale panel meet this; the user's "start without it" lets it through)
        String update = PhoneSetupHosted.startRefusal(this);
        if (update != null) {
            return update;
        }
        // this version's GPU plug-in beside the kernel (HostedAddon): after the update check, so that a set which still waits for
        // its kernel keeps what it has
        try {
            HostedAddon.ensure(this);
        } catch (IOException e) {
            return "The GPU plug-in of this version could not be put beside the kernel: " + e.getMessage();
        }
        String engine = HostedRun.engineProblem(HostedRun.engineFile(this), HostedRun.runtimeJson(this));
        if (engine != null) {
            return engine;
        }
        long free = getFilesDir().getUsableSpace();
        if (free < MIN_FREE_BYTES) {
            return String.format(Locale.ROOT, "Not enough room for the Data store: %.1f GB free, %.1f GB needed",
                    free / 1e9, MIN_FREE_BYTES / 1e9);
        }
        // last, because it may ask adb (a Wireless debugging pairing, when there is one); the panel's Start asks the same before
        // it gets here and opens the screen with the steps or the warning, so this is what an adb-driven start and a stale panel meet
        HostedPhantom.Reading reading = HostedPhantomAccess.read(this, true);
        limitState = HostedPhantom.decide(reading);
        boolean afterWarning = warned && HostedPhantom.startsAfterWarning(limitState);
        note("child process limit: " + limitState + " (" + HostedLimitText.readSummary(reading) + ")"
                + (afterWarning ? ", started from the warning" : ""));
        return HostedLimitText.refusal(limitState, warned);
    }

    /** The run's thread: the checks, spawn xnuhost, follow it until it ends, then let the service go. */
    private void runGuest() {
        // where this run's part of the app log starts: before the checks, whose notes (the child process limit, the display, the
        // start command) a record of the run's end should carry
        long appLogAt = new File(Guest.runDir(this), "app.txt").length();
        String why = refusal();
        if (why != null) {
            startError = why;
            note("start refused: " + why);
            ui.post(() -> Toast.makeText(this, "iOS 27 did not start: " + why, Toast.LENGTH_LONG).show());
            finishRun();
            return;
        }
        // an xnuhost of an earlier run that this process does not follow holds the Data store: it is ended first (and only now, with
        // every check passed: a start that is refused ends nothing and moves no log)
        if (!endLeftover()) {
            return;
        }
        File root = HostedRun.root(this);
        int pid;
        int ramMiB = HostedPrefs.ramMiB(this);
        // the display (HostedDisplay): the screen the start was asked on (an adb-driven start tells none: the default
        // display's then), or the size the user fixed, with the UI size and the quality
        int[] toldScreen = askedScreen;
        HostedDisplay.Plan display = HostedDisplay.plan(HostedPrefs.displaySize(this), HostedPrefs.displayZoom(this),
                HostedPrefs.renderFast(this), toldScreen != null ? toldScreen : HostedDisplay.panel(this));
        // what was drawn, not what was set: a UI size under 100 % is two pixels a point whatever the quality says
        String screen = HostedPrefs.renderLabel(display.scale == 2);
        endedByDestroy = false;
        try {
            // the logs move aside only now that the start goes ahead; a run that was cut or lived under 10 s keeps one more generation
            HostedRun.prepare(root, HostedRun.keepExtraGeneration(HostedPrefs.runStartedAt(this) != 0, HostedPrefs.lastRunMs(this)));
            // a first start (or the one after Erase): the empty store of the size the user chose, before the engine makes its own
            if (HostedData.create(HostedRun.data(root), HostedPrefs.dataGib(this))) {
                note("data: a new store of " + HostedPrefs.dataGib(this) + " GB (sparse)");
            }
            // from this start on the store's marker is the set's seed (kept or started over): the record says so (HostedStoreSeed)
            note("data: " + HostedStoreSeed.started(root));
            // the overlay mode's files for the phone's hardware (battery tree before xnuhost starts, vibration while it runs)
            HostedOverlay made = HostedOverlay.start(this, HostedRun.session(root));
            boolean keep;
            synchronized (LOCK) {
                keep = !destroyed && !IDLE.equals(state);
                if (keep) {
                    overlay = made;
                }
            }
            if (!keep) {
                made.stop();                       // the service went (or the run ended) while it started: nothing stays registered
            }
            if (STOPPING.equals(state)) {          // the stop came while the checks ran
                note("stopped before the spawn");
                finishRun();
                return;
            }
            note(display.note());
            List<String> sets = new java.util.ArrayList<>(display.sets());
            // the overlay mode's network: the host's nameservers for xnuhost's wifi=user (HostedNet)
            sets.addAll(HostedNet.sets(this));
            note(HostedNet.startNote(sets));
            // the apps of .ipa files (Ipa27): the kernel's side files with the installer, the inbox while an app waits
            sets.addAll(Ipa27.startSets(root, () -> {
                try (java.io.InputStream in = getAssets().open(Ipa27.ADDON_ASSET)) {
                    return Io.readAll(in);
                }
            }, this::note));
            List<String> cmd = HostedRun.command(HostedRun.engineFile(this).getPath(), HostedRun.image(root),
                    HostedRun.data(root), HostedRun.session(root), ramMiB, sets);
            note(HostedRun.audioNote(HostedRun.engineFile(this), HostedRun.runtimeJson(this)));
            if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                // a measuring run of a dev build: an input script, the frame counter (HostedPrefs.devArgs)
                cmd.addAll(HostedPrefs.devArgs(new File(root, HostedPrefs.DEV_ARGS)));
            }
            String[] env = HostedRun.environment(System.getenv());
            // (the app's clock is the one xnuhost stamps its log with: the two logs line up by it)
            note("start: " + String.join(" ", cmd.subList(1, cmd.size())) + " | MemAvailable " + Helper.available(this) / 1_000_000
                    + " MB, free " + getFilesDir().getUsableSpace() / 1_000_000 + " MB, app clock "
                    + String.format(Locale.ROOT, "%.1f", SystemClock.uptimeMillis() / 1000.0) + " s");
            // the run in flight is marked, so that an app process cut with it is told at the next start (AppExit, HostedExitLine)
            AppExit.begin(this, AppExit.HOSTED, "iOS 27 was running", appLogAt);
            // with the life line: the engine ends iOS 27 when this process is gone (render.c)
            pid = Render.spawnLifeLine(cmd.toArray(new String[0]), env, new File(HostedRun.out(root), HostedRun.LOG).getPath(),
                    getFilesDir().getPath(), false);
        } catch (IOException | RuntimeException e) {
            note("start failed: " + e);
            startError = "iOS 27 did not start: " + e.getMessage();
            ui.post(() -> Toast.makeText(this, startError, Toast.LENGTH_LONG).show());
            finishRun();
            return;
        }
        if (pid <= 0) {
            startError = "iOS 27 did not start: the process could not be made";
            note(startError);
            ui.post(() -> Toast.makeText(this, startError, Toast.LENGTH_LONG).show());
            finishRun();
            return;
        }
        childPid = pid;
        long startedMs = System.currentTimeMillis();
        // the run marker (committed): if Android ends the app with this run, the next process settles the "Last run" line from it
        HostedPrefs.setRunStarted(this, startedMs, limitState.name());
        long t0 = SystemClock.elapsedRealtime();
        File ready = new File(HostedRun.session(root), "ready");
        boolean sawReady = false;
        long lowestAvailKb = -1, nextSample = t0;
        // the works report's figures: the first picture (s after the spawn), the highest thermal status, when it is next kept
        int readyS = -1, thermalMax = -1;
        long nextWorks = t0;
        PowerManager pm = getSystemService(PowerManager.class);
        // the room watch: xnuhost's Data store only grows, and a disk that cannot grow breaks the guest's data
        HostedData.Watch watch = new HostedData.Watch();
        long nextWatch = t0, outOfRoom = -1;
        // the .ipa installer's lines, as the guest's console writes them into xnuhost.log (Ipa27)
        Ipa27.Follower ipaLog = new Ipa27.Follower(new File(HostedRun.out(root), HostedRun.LOG));
        Ipa27.LIVE.reset();
        while (Render.alive(pid)) {
            AppExit.heartbeat(this);           // every 5 s: when the app's process goes, the record says how long before it was last here
            followIpa(root, ipaLog);
            if (!sawReady && ready.exists()) {
                sawReady = true;
                if (STARTING.equals(state)) {
                    state = RUNNING;
                }
                readyS = (int) ((SystemClock.elapsedRealtime() - t0) / 1000);
                note("first frame " + readyS + " s after the start");
                // whether iOS draws on the Adreno or on the CPU: xnuhost wrote it before the boot, in its own log
                String gpu = HostedRun.gpuNote(new File(HostedRun.out(root), HostedRun.LOG));
                if (gpu != null) {
                    note(gpu);
                }
                HostedPrefs.setLastReadyS(this, readyS);       // the home card's "last start N s"
            }
            long now = SystemClock.elapsedRealtime();
            if (now >= nextSample) {
                long kb = Helper.available(this) / 1024;
                if (kb > 0 && (lowestAvailKb < 0 || kb < lowestAvailKb)) {
                    lowestAvailKb = kb;
                }
                if (pm != null) {
                    thermalMax = Math.max(thermalMax, pm.getCurrentThermalStatus());
                }
                nextSample = now + SAMPLE_MS;
            }
            // the works report: a run that drew its first picture and lived WorksRun.GOOD_ALIVE_S counts (WorksRun.hosted), then
            // its figures are kept up to date
            if (sawReady && now >= nextWorks && now - t0 >= WorksRun.GOOD_ALIVE_S * 1000L) {
                nextWorks = now + WORKS_EVERY_MS;
                keepWorks(readyS, (int) ((now - t0) / 1000), ramMiB, screen, thermalMax, lowestAvailKb);
            }
            if (now >= nextWatch && !STOPPING.equals(state)) {
                nextWatch = now + HostedData.WATCH_MS;
                long free = getFilesDir().getUsableSpace();
                // a failed read gives 0 for both numbers: that is not a full phone
                if (free > 0 || getFilesDir().getTotalSpace() > 0) {
                    HostedData.Action act = watch.sample(free);
                    if (act == HostedData.Action.WARN) {
                        String text = HostedData.lowText(free);
                        note("room: " + text);
                        foreground(text);
                        ui.post(() -> Toast.makeText(this, HostedData.lowToast(free), Toast.LENGTH_LONG).show());
                    } else if (act == HostedData.Action.CLEAR) {
                        note("room: enough again, " + HostedData.size(free) + " free");
                        foreground("iOS 27 is running");
                    } else if (act == HostedData.Action.STOP) {
                        outOfRoom = free;
                        note("room: " + HostedData.size(free) + " free, below " + HostedData.size(HostedData.STOP_FREE_BYTES)
                                + ": turning iOS 27 off");
                        foreground("Turning iOS 27 off: the phone is out of room");
                        stopGuest();
                    }
                }
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                break;
            }
        }
        int status = Render.endStatus(pid);
        boolean asked = STOPPING.equals(state);
        followIpa(root, ipaLog);
        if (Ipa27.LIVE.busy) {
            // cut in the middle: what did not end waits for the next start (the guest marks only what ended)
            note("ipa: the run ended during an install; " + Ipa27.LIVE.name + " waits for the next start");
        }
        Ipa27.LIVE.reset();
        Quiet.run(this, "ipa notification", () -> getSystemService(NotificationManager.class).cancel(NOTIFICATION_IPA));
        // a SIGKILL nobody here asked for: Android cut the child processes, or the phone ran short of memory (HostedPhantom.killText)
        boolean killed = HostedRun.signalOf(status) == 9 && !asked;
        HostedPhantom.State atStart = limitState;
        // the limit as it is now: a read through adb at the kill (the number can have been reset since the start; the start's
        // state is only SKIPPED, LIFTED, MONITOR_OFF or NOT_APPLICABLE here, because a limit not seen lifted refuses the start,
        // or CANNOT_LIFT for a start from the warning)
        HostedPhantom.State atKill = killed ? HostedPhantom.stateForKill(atStart, HostedPhantomAccess.stateAtKill(this)) : atStart;
        String exit = HostedRun.exitText(status, killed ? HostedPhantom.killText(Build.VERSION.SDK_INT, atStart, atKill, lowestAvailKb) : null);
        // the watch's own stop is told as that, whatever the exit status says (the TERM ends it cleanly or the KILL does not)
        // the engine met a live xnuhost although the app looked first (exit 2): not a crash, and said as that
        boolean inUse = HostedRun.inUseByAnother(status, HostedRun.lastLine(
                RunLogs.tail(new File(HostedRun.out(root), HostedRun.LOG), 600, StandardCharsets.UTF_8)));
        String how = outOfRoom >= 0 ? HostedData.stopText(outOfRoom) : inUse ? HostedLeftover.IN_USE : exit;
        setLastEnd(how);
        HostedPrefs.setLastRunMs(this, SystemClock.elapsedRealtime() - t0);
        note("xnuhost " + pid + " ended after " + (SystemClock.elapsedRealtime() - t0) / 1000 + " s: " + how
                + (outOfRoom >= 0 ? " (" + exit + ")" : "") + (asked ? " (the stop was asked for)" : ""));
        if (outOfRoom >= 0) {
            long had = outOfRoom;
            ui.post(() -> Toast.makeText(this, HostedData.stopToast(had), Toast.LENGTH_LONG).show());
            tellOutOfRoom(HostedData.stopNotice(outOfRoom));
        }
        if (inUse) {
            note("exit 2: " + HostedLeftover.IN_USE_MARK + ": no crash record");
            startError = HostedLeftover.IN_USE;
            ui.post(() -> Toast.makeText(this, startError, Toast.LENGTH_LONG).show());
        } else if (!HostedRun.cleanExit(status) && !asked) {
            startError = how + lastLogLines(root);
            ui.post(() -> Toast.makeText(this, startError, Toast.LENGTH_LONG).show());
        }
        long ranMs = SystemClock.elapsedRealtime() - t0;
        // the works report's last figures first: a crash record written after them marks the run (WorksReport.crashed)
        if (sawReady && ranMs >= WorksRun.GOOD_ALIVE_S * 1000L) {
            keepWorks(readyS, (int) (ranMs / 1000), ramMiB, screen, thermalMax, lowestAvailKb);
        }
        // the record of an end nobody asked for, as the QEMU guests have it; before the service lets go, because the next start
        // moves xnuhost's log aside (HostedRun.prepare) and none can start before finishRun
        HostedCrash.End end = new HostedCrash.End();
        end.rawStatus = status;
        end.asked = asked;
        end.serviceGone = endedByDestroy;
        end.how = how;
        end.startedMs = startedMs;
        end.endedMs = System.currentTimeMillis();
        end.firstFrameS = readyS;
        end.ramMiB = ramMiB;
        end.screen = screen;
        end.limitAtStart = atStart.name();
        end.limitAtEnd = atKill.name();
        end.lowestAvailKb = lowestAvailKb;
        if (!inUse) {
            Quiet.run(this, "hosted crash record", () -> CrashReport.captureHosted(this, end, new File(HostedRun.out(root), HostedRun.LOG),
                    HostedRun.engineFile(this).getPath(), appLogAt));
        }
        // the main process has ended; its factory and tasks go with it before the state is idle (they hold the Data store's lock)
        endTree();
        finishRun();
    }

    /** WorksReport.keepHosted with the limit's state at the start; a failure there costs the report only, never the run. */
    private void keepWorks(int readyS, int aliveS, int ramMiB, String screen, int thermalMax, long lowestAvailKb) {
        String limit = limitState.name();
        Quiet.run(this, "hosted works report", () -> WorksReport.keepHosted(this, readyS, aliveS, ramMiB, screen, thermalMax,
                lowestAvailKb < 0 ? -1 : lowestAvailKb / 1024, limit));
    }

    /** The run is over, however it went: the state goes back to idle and the service lets go of its notification and wake lock. */
    private void finishRun() {
        childPid = 0;
        AppExit.end(this, AppExit.HOSTED);
        // the .ipa inbox is no disk of a run any more (a start that failed after its sets were made included)
        Ipa27.runEnded(Ipa27.dir(HostedRun.root(this)));
        HostedOverlay stopping;
        synchronized (LOCK) {
            runThread = false;
            state = IDLE;
            stopping = overlay;
            overlay = null;
        }
        if (stopping != null) {
            stopping.stop();
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        wakeLock = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /**
     * A start finds xnuhosts of an earlier run that this process does not follow: they are ended (TERM, 20 s, KILL, 15 s) before
     * anything of this start moves. False: the start ends here (they could not be ended: a message, no crash record).
     */
    private boolean endLeftover() {
        HostedLeftover.Host host = host(this);
        List<HostedLeftover.Entry> found = host.list();
        if (HostedLeftover.decide(false, found) != HostedLeftover.Start.LEFTOVER) {
            return true;
        }
        note("leftover: iOS 27 from before is still running (" + HostedLeftover.pids(found) + "): ending it first");
        clearing = true;
        foreground(HostedLeftover.CLEARING);
        HostedLeftover.Result r;
        try {
            r = HostedLeftover.stopAll(host, HostedLeftover.TERM_WAIT_MS, HostedLeftover.KILL_WAIT_MS);
        } finally {
            clearing = false;
        }
        note("leftover: " + r.text);
        if (r.gone()) {
            return true;
        }
        startError = HostedLeftover.STUCK;
        ui.post(() -> Toast.makeText(this, HostedLeftover.STUCK, Toast.LENGTH_LONG).show());
        finishRun();
        return false;
    }

    /** After the main process ended: whatever is left of its tree is ended before the state goes idle (the Stop's second half). */
    private void endTree() {
        HostedLeftover.Host host = host(this);
        if (host.list().isEmpty()) {
            return;
        }
        synchronized (LOCK) {
            if (!IDLE.equals(state)) {
                state = STOPPING;
            }
        }
        foreground("Stopping iOS 27");
        HostedLeftover.Result r = HostedLeftover.stopAll(host, HostedLeftover.TERM_WAIT_MS, HostedLeftover.KILL_WAIT_MS);
        note("stop: the rest of xnuhost's tree: " + r.text);
    }

    private static String lastLogLines(File root) {
        String t = RunLogs.tail(new File(HostedRun.out(root), HostedRun.LOG), 600, StandardCharsets.UTF_8).trim();
        return t.isEmpty() ? "" : "\n" + t;
    }

    /**
     * The stop, off the main thread. A run this process follows: xnuhost's main process gets TERM (20 s, then KILL) here and
     * runGuest's loop sees it end, then waits for the rest of the tree (endTree) before the state is idle. xnuhosts of an
     * earlier run that nothing here follows: the state is "stopping" meanwhile (a start is refused), the whole tree is ended
     * (TERM to its main, 20 s, KILL, 15 s) and then the service lets go.
     */
    private void stopGuest() {
        boolean followed;
        synchronized (LOCK) {
            followed = runThread;
            if (followed) {
                state = STOPPING;
            }
        }
        new Thread(() -> {
            if (followed) {
                String r = HostedRun.stop(HostedRun.session(HostedRun.root(this)), PROC, HostedRun.STOP_GRACE_MS);
                note("stop: " + r);
                return;
            }
            HostedLeftover.Host host = host(this);
            List<HostedLeftover.Entry> found = host.list();
            if (found.isEmpty()) {
                stopForeground(STOP_FOREGROUND_REMOVE);        // nothing runs: the notification goes
                stopSelf();
                return;
            }
            boolean mine;
            synchronized (LOCK) {
                mine = !runThread;
                if (mine) {
                    runThread = true;
                    state = STOPPING;
                }
            }
            if (!mine) {
                return;                                        // a start came in meanwhile: its run thread follows what is there
            }
            note("stop: ending the xnuhost that no run here follows (" + HostedLeftover.pids(found) + ")");
            HostedLeftover.Result r = HostedLeftover.stopAll(host, HostedLeftover.TERM_WAIT_MS, HostedLeftover.KILL_WAIT_MS);
            note("stop: " + r.text);
            if (!r.gone()) {
                ui.post(() -> Toast.makeText(this, HostedLeftover.STUCK_STOP, Toast.LENGTH_LONG).show());
            }
            finishRun();
        }, "hosted-stop").start();
    }

    @Override
    public void onDestroy() {
        // the service goes while xnuhost runs (the system ended it): the guest is not left without a stop. Only the signal can be sent
        // here (the main thread does not wait); the run thread, which lives as long as the process, waits for the tree (endTree), and
        // a process that goes too leaves the rest to the life line
        int pid = childPid;
        if (pid > 0 && HostedRun.livePid(HostedRun.session(HostedRun.root(this)), PROC) == pid) {
            endedByDestroy = true;
            Render.terminate(pid);
            note("service destroyed while xnuhost " + pid + " ran: TERM sent");
        }
        HostedOverlay stopping;
        synchronized (LOCK) {
            destroyed = true;
            stopping = overlay;
            overlay = null;
        }
        if (stopping != null) {
            stopping.stop();
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        super.onDestroy();
    }

    void note(String s) {
        AppLog.note(this, "hosted: " + s);
    }

    /** The phone's side of HostedLeftover: this app's xnuhost processes in /proc, and the signals. */
    static HostedLeftover.Host host(Context c) {
        final File session = HostedRun.session(HostedRun.root(c));
        return new HostedLeftover.Host() {
            @Override
            public List<HostedLeftover.Entry> list() {
                List<HostedLeftover.Entry> all = HostedLeftover.read(new File("/proc"));
                int self = android.os.Process.myPid();
                for (HostedLeftover.Entry e : all) {
                    if (e.state == 'Z' && e.ppid == self && HostedLeftover.isEngine(e)) {
                        Render.alive(e.pid);    // our own child, ended: reaped here, so the zombie goes
                    }
                }
                return HostedLeftover.ours(all, android.os.Process.myUid(), self);
            }

            @Override
            public int pidFile() {
                return HostedRun.pidFile(session);
            }

            @Override
            public void term(int pid) {
                Render.terminate(pid);
            }

            @Override
            public void kill(int pid) {
                Render.forceKill(pid);
            }

            @Override
            public long now() {
                return SystemClock.elapsedRealtime();
            }

            @Override
            public void sleep(long ms) throws InterruptedException {
                Thread.sleep(ms);
            }
        };
    }

    /** The phone's /proc and signals behind HostedRun's pid logic. */
    private static final HostedRun.Proc PROC = new HostedRun.Proc() {
        @Override
        public String cmdline(int pid) {
            try (InputStream in = new FileInputStream("/proc/" + pid + "/cmdline")) {
                byte[] b = new byte[4096];
                int n = 0, r;
                while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) {
                    n += r;
                }
                return new String(b, 0, n, StandardCharsets.ISO_8859_1);
            } catch (IOException e) {
                return "";
            }
        }

        @Override
        public boolean alive(int pid) {
            try (InputStream in = new FileInputStream("/proc/" + pid + "/stat")) {
                byte[] b = new byte[512];
                int n = in.read(b);
                char s = HostedRun.stateOf(new String(b, 0, Math.max(0, n), StandardCharsets.ISO_8859_1));
                if (s == 'Z' || s == 'X') {
                    Render.alive(pid);      // our own child: reaped here, so the zombie goes
                    return false;
                }
                return true;
            } catch (IOException e) {
                return false;
            }
        }

        @Override
        public void term(int pid) {
            Render.terminate(pid);
        }

        @Override
        public void kill(int pid) {
            Render.forceKill(pid);
        }

        @Override
        public long now() {
            return SystemClock.elapsedRealtime();
        }

        @Override
        public void sleep(long ms) throws InterruptedException {
            Thread.sleep(ms);
        }
    };
}
