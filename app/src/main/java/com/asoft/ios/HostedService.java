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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Keeps iOS 27 or macOS (HostedSystem; OneiOS's xnuhost, the hosted XNU mode) alive in the foreground while it runs, one at a time: the process is this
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
    /** The system a start is for (HostedSystem.id); none: iOS 27. */
    static final String EXTRA_SYSTEM = "system";
    /**
     * The pixels of the screen the start was asked on (HostedDisplay.panel of the activity that asked): what "automatic"
     * draws iOS for. A service is on no display, and a foldable has two, so the asking screen says which. 0: not told.
     */
    static final String EXTRA_SCREEN_W = "screen-w", EXTRA_SCREEN_H = "screen-h";

    /** idle: nothing; starting: asked for or spawned, no first frame yet; running; stopping: the stop was asked for. */
    static final String IDLE = "idle", STARTING = "starting", RUNNING = "running", STOPPING = "stopping";
    private static final Object LOCK = new Object();
    private static volatile String state = IDLE;
    /**
     * The system of the run that is on its way, runs or ran last (one hosted system at a time): set by a start while the state is
     * idle, so it never changes under a run.
     */
    private static volatile HostedSystem system = HostedSystem.IOS27;
    /** The system the last startError is about. */
    private static volatile HostedSystem errorOf = HostedSystem.IOS27;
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
    /** The run was started with the camera's socket. */
    private static volatile boolean camera;
    /** What the start found out about Android's child process limit (HostedPhantom), for how a SIGKILL of this run is told. */
    private static volatile HostedPhantom.State limitState = HostedPhantom.State.ASSUMED_ON;
    /** The start on its way came from the warning on the limit's screen ({@link #EXTRA_WARNED}); set with runThread, under LOCK. */
    private static volatile boolean warned;
    /**
     * This run of visionOS is told to leave its room out for the phone's camera (HostedRun.CAMERA_ROOM). Decided when the start is asked
     * for, with the state: the guest's screen is opened right behind it and builds the camera's layer once, before the run's own thread
     * has read any setting.
     */
    private static volatile boolean visionCamera;
    /** The screen of {@link #EXTRA_SCREEN_W}, null when the start did not tell one; set with runThread, under LOCK. */
    private static volatile int[] askedScreen;
    /** MemAvailable is sampled this often while xnuhost runs, in ms: the lowest sample tells a kill for memory from one for the limit. */
    private static final long SAMPLE_MS = 10_000;

    /** Room xnuhost's Data store needs on top of the image set (five runs made it 2.7 GB). */
    static final long MIN_FREE_BYTES = 1_500_000_000L;

    /**
     * iOS 27's number where the QEMU guests have GuestOs.IOS16 / IOS26 / WATCH: its crash records (CrashReport.captureHosted, the
     * "os" of the record and its notice) and its works report (WorksReport). Not 27: that is the watch's.
     */
    static final int OS = 127;
    /** How often a run that counts for the works report updates what it kept (WorksReport.keepHosted), in ms. */
    private static final long WORKS_EVERY_MS = 60_000;
    /** The system destroyed the service while xnuhost ran and onDestroy sent it TERM: the run's end is told as that. */
    private static volatile boolean endedByDestroy;

    /** The start is ending an xnuhost from before (the panel says so). */
    private static volatile boolean clearing;

    /**
     * When this run began (SystemClock.elapsedRealtime, ms), 0 before any: the boot screen counts its seconds from it, so
     * a screen opened again mid-start shows the true time. Set at the start command, not at the spawn.
     */
    private static volatile long beganAt;
    /**
     * The run's session files were cleared (HostedRun.STALE_SESSION_FILES) and the log of the run before was moved aside
     * (HostedRun.prepare): a "ready" file is this run's from here on. False from the start command until then.
     */
    private static volatile boolean prepared;
    /**
     * xnuhost was spawned, so xnuhost.log is this run's own (the spawn creates it after prepare moved the old one away).
     * Before it the file can be the run before's whole boot. False from the start command until the spawn.
     */
    private static volatile boolean logIsThisRuns;

    private PowerManager.WakeLock wakeLock;
    /**
     * The last start this service was given (onStartCommand's id), under LOCK. A run's end stops the service with it
     * (stopSelfResult), which Android refuses when it has taken a newer start: a plain stopSelf() would end the service under a
     * start that is still on its way, and Android then ends the app with ForegroundServiceDidNotStartInTimeException (Start tapped
     * while the last run lets go; found by reading, after #1588).
     */
    private int lastStart;
    /**
     * The phone's side of xnuhost's overlay bridges (battery tree, vibration, nameservers), while a run is on its way or going.
     * Made on the run thread, stopped by the run thread (finishRun) or the main thread (onDestroy): only touched under LOCK, so that
     * an onDestroy between the start and the assignment leaves nothing registered.
     */
    private HostedOverlay overlay;
    /** onDestroy has run (under LOCK): an overlay made after it is stopped at once. */
    private boolean destroyed;
    /** This run draws on the phone GPU through Metal (watchOS, iOS 16): its first picture means the shader cache is made. */
    private volatile boolean metalRun;
    /** This run draws through the phone's Vulkan driver (iOS 27, HostedGate.Verdict.vulkanDraw): its GPU process is watched. */
    private volatile boolean vulkanRun;
    /** How long a failure line of the GPU process waits before the run is stopped: an engine that ends by itself meanwhile was not cut by it. */
    private static final long VULKAN_GRACE_MS = 2000;
    /**
     * This run's GPU facts (HostedReportFacts): how it draws (METAL, VULKAN or CPU) and the short SHA-256 of the add-on beside the kernel,
     * decided at the start; what xnuhost's log said of the GPU, read as the run goes (the works report) and at its end (the record).
     */
    private volatile String drawKind = "", addonSha8 = "";
    private volatile HostedReportFacts.Scan scan = new HostedReportFacts.Scan();
    private volatile File runLog;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    // -- what the screens ask

    /** visionOS runs with the phone's camera in place of its room: chosen when it was started. */
    static boolean visionCamera() {
        return visionCamera;
    }

    /** Whether a start of @s now would have the phone's camera in place of the room: chosen and allowed, and the GPU plug-in that does it draws. */
    private static boolean cameraRoom(Context c, HostedSystem s) {
        return s.vision() && VisionCameraMode.on(c) && !HostedDevice.cpuDraw(s)
                && new File(HostedRun.image(HostedRun.root(c, s)), HostedRun.WATCH_ADDON).isFile();
    }

    /** What a kernel with asoft-hid-hover prints when a contact can hover. */
    static final String HOVER_ON = "oneios-hid: hover pointer: on";
    private static volatile boolean visionHover;

    /** This visionOS run's kernel takes a hovering contact. */
    static boolean visionHover() {
        return visionHover;
    }

    /** What a kernel with visionOS's Digital Crown device prints (not with asoft-crown=0). */
    static final String CROWN_ON = "oneios-hid: crown: on";
    private static volatile boolean visionCrown;

    /** This visionOS run's kernel takes the crown's turns (EV_KEY 0x2e7). */
    static boolean visionCrown() {
        return visionCrown;
    }

    /** This visionOS run has a keyboard device (keyboard=1). */
    static boolean visionKeyboard() {
        return visionKeyboard;
    }

    private static volatile boolean visionKeyboard;

    /** This run's engine takes the phone's cameras from the screen (HostedCamera). */
    static boolean hasCamera() {
        return camera && childPid != 0;
    }

    /** The guest is up or on its way (or going down): this app's one hosted system is taken. */
    static boolean running() {
        return !IDLE.equals(state);
    }

    static String state() {
        return state;
    }

    /** The system of the run on its way or running (or the last one). */
    static HostedSystem system() {
        return system;
    }

    /** @s is up or on its way (or going down). */
    static boolean running(HostedSystem s) {
        return running() && system == s;
    }

    /** The state as @s's panel sees it: idle while another system has the run. */
    static String state(HostedSystem s) {
        String now = state;
        return system == s ? now : IDLE;
    }

    /** Why @s's last start did not happen or its last run ended wrongly; null when that is not @s's. */
    static String startError(HostedSystem s) {
        String e = startError;
        return errorOf == s ? e : null;
    }

    /** When the run on its way or going began (elapsedRealtime), as a name for it; 0 when none does. */
    static long runBeganAt() {
        return beganAt;
    }

    /** How long this run has been going, in ms; 0 before any. */
    static long runAgeMs() {
        long at = beganAt;
        return at == 0 ? 0 : Math.max(0, SystemClock.elapsedRealtime() - at);
    }

    /**
     * Whether a session file such as "ready" can be trusted as this run's: the run cleared what the run before left. Until
     * then a "ready" file may be the old one, and the screen must still count as starting.
     */
    static boolean sessionIsThisRuns() {
        return prepared;
    }

    /** Whether xnuhost.log is this run's own: only then may anything be read from it for a stage. */
    static boolean logIsThisRuns() {
        return logIsThisRuns;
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

    /** @s's xnuhost is alive, by its session's pid file. */
    static boolean guestAlive(Context c, HostedSystem s) {
        return HostedRun.livePid(HostedRun.session(HostedRun.root(c, s)), PROC) != 0;
    }

    /** An xnuhost from before is alive and this process follows no run: what the panel shows as "still running" (reads /proc). */
    static boolean leftoverAlive(Context c) {
        return HostedLeftover.decide(running(), host(c).list()) == HostedLeftover.Start.LEFTOVER;
    }

    /** How the last run ended: from this process when it saw one, else from what was kept (a fresh process after an app restart). */
    static String lastEnd(Context c) {
        return lastEnd(c, HostedSystem.IOS27);
    }

    static long lastEndAt(Context c) {
        return lastEndAt(c, HostedSystem.IOS27);
    }

    static String lastEnd(Context c, HostedSystem s) {
        settleUnseenEnd(c, s);
        return ownEnd(c, s) ? lastEnd : HostedPrefs.lastEnd(c, s);
    }

    static long lastEndAt(Context c, HostedSystem s) {
        settleUnseenEnd(c, s);
        return ownEnd(c, s) ? lastEndAt : HostedPrefs.lastEndAt(c, s);
    }

    /** This process's own last end is the one to say: it is @s's and no later line was kept (a rooted session's end, RootedReturnReceiver). */
    private static boolean ownEnd(Context c, HostedSystem s) {
        return !lastEnd.isEmpty() && system == s && lastEndAt >= HostedPrefs.lastEndAt(c, s);
    }

    /**
     * A run that ended without this process seeing it (Android ended the app with it, or the phone restarted) left its run marker
     * (HostedPrefs.setRunStarted) and no last-end line. When a marker is there, this process has no run and no xnuhost is alive,
     * the line is written now from the marker. The marker is checked first (one prefs read), so the panel's poll pays nothing
     * when there is none.
     */
    static void settleUnseenEnd(Context c) {
        settleUnseenEnd(c, HostedSystem.IOS27);
    }

    static void settleUnseenEnd(Context c, HostedSystem s) {
        long at = HostedPrefs.runStartedAt(c, s);
        if (at == 0) {
            return;
        }
        synchronized (LOCK) {
            if (runThread || !IDLE.equals(state)) {
                return;
            }
        }
        if (guestAlive(c, s)) {
            return;
        }
        String text = HostedData.unseenEndText(HostedPrefs.runLimit(c, s), s);
        if (system == s) {
            lastEnd = text;
            lastEndAt = at;
        }
        HostedPrefs.setLastEnd(c, s, text, at);
        // a cut run: its log is kept one more generation at the next start (HostedRun.keepExtraGeneration)
        HostedPrefs.setLastRunMs(c, s, 0);
    }

    private void setLastEnd(String how) {
        lastEnd = how;
        lastEndAt = System.currentTimeMillis();
        HostedPrefs.setLastEnd(this, system, how, lastEndAt);
    }

    /** Why the start or run went wrong, for the panel of the system it is about. */
    private static void startError(String why) {
        errorOf = system;
        startError = why;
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
        start(c, HostedSystem.IOS27, afterWarning);
    }

    /** As above, for @s; a start while another system has the run is refused by the service (one at a time). */
    static void start(Context c, HostedSystem s, boolean afterWarning) {
        boolean fresh = false;
        synchronized (LOCK) {
            if (IDLE.equals(state) && !runThread) {
                system = s;
                startError = null;
                beganAt = SystemClock.elapsedRealtime();
                prepared = false;
                logIsThisRuns = false;
                visionCamera = cameraRoom(c, s);
                state = STARTING;
                fresh = true;
            }
        }
        try {
            Intent start = new Intent(c, HostedService.class).putExtra(EXTRA_WARNED, afterWarning).putExtra(EXTRA_SYSTEM, s.id);
            int[] screen = HostedDisplay.panel(c);
            if (screen != null) {
                start.putExtra(EXTRA_SCREEN_W, screen[0]).putExtra(EXTRA_SCREEN_H, screen[1]);
            }
            c.startForegroundService(start);
        } catch (RuntimeException e) {
            // the system refused the service (the app is not in the foreground, say): nothing is on its way
            if (fresh) {
                startError(c.getString(R.string.hosted_limit_start_failed_toast, s.name, e.getMessage()));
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
        String name = system.name;
        // a channel for each system: iOS 27's keeps the one it had ("hosted", named "iOS 27"), macOS has its own
        String channel = system.channelId();
        nm.createNotificationChannel(new NotificationChannel(channel, name, NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, HostedScreenActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, HostedService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder n = new Notification.Builder(this, channel)
                .setSmallIcon(R.drawable.ic_stat_asoft)
                .setContentTitle(Brand.titled(name))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setOngoing(true);
        // K0: the stop ends xnuhost the way a TERM does (its tasks end, the Data store is synced); iOS's own shutdown
        // first is K1's (plan 1.12)
        n.addAction(new Notification.Action.Builder(null, getString(R.string.hosted_service_stop_action, name), stop).build());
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
            String text = l.pct >= 0 ? getString(R.string.hosted_service_ipa_progress_text, l.text, l.pct) : l.text;
            if (text.equals(ipaShown)) {
                return;
            }
            ipaShown = text;
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "iOS 27", NotificationManager.IMPORTANCE_LOW));
            PendingIntent open = PendingIntent.getActivity(this, 3, new Intent(this, Ipa27Activity.class), PendingIntent.FLAG_IMMUTABLE);
            nm.notify(NOTIFICATION_IPA, new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_asoft)
                    .setContentTitle(getString(R.string.hosted_service_ipa_installing_title, l.name))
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
                    .setSmallIcon(R.drawable.ic_stat_asoft)
                    .setContentTitle(getString(ok ? R.string.hosted_service_ipa_installed_title : R.string.hosted_service_ipa_failed_title))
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
            String channel = system.channelId();
            nm.createNotificationChannel(new NotificationChannel(channel, system.name, NotificationManager.IMPORTANCE_LOW));
            PendingIntent open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
            nm.notify(NOTIFICATION_END, new Notification.Builder(this, channel)
                    .setSmallIcon(R.drawable.ic_stat_asoft)
                    .setContentTitle(getString(R.string.hosted_service_turned_off_title, system.name))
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
            synchronized (LOCK) {
                lastStart = startId;
            }
            foreground(getString(R.string.hosted_service_stopping_status, system.name));
            stopGuest(startId);
            return START_NOT_STICKY;
        }
        HostedSystem asked = HostedSystem.of(intent == null ? null : intent.getStringExtra(EXTRA_SYSTEM));
        synchronized (LOCK) {
            lastStart = startId;
            if (runThread) {
                // a second start of the guest that runs or is on its way: refused (the screens say "Open" for it)
                foreground(getString(STOPPING.equals(state) ? R.string.hosted_service_stopping_status
                        : R.string.hosted_service_running_status, system.name));
                note("start refused: " + system.name + " " + (STOPPING.equals(state) ? "is being stopped" : "runs already") + " (pid " + childPid + ")"
                        + (asked != system ? ", the start was for " + (asked == null ? "an unknown system" : asked.name) : ""));
                return START_NOT_STICKY;
            }
            if (asked == null) {
                state = IDLE;
                note("start refused: an unknown system");
                // (a service started for the foreground must call startForeground before it goes)
                foreground(getString(R.string.hosted_service_not_started_status));
                stopSelfResult(startId);
                return START_NOT_STICKY;
            }
            system = asked;
            runThread = true;
            if (!STARTING.equals(state)) {
                // not asked for by start(): the run begins here
                beganAt = SystemClock.elapsedRealtime();
                visionCamera = cameraRoom(this, asked);
            }
            prepared = false;
            logIsThisRuns = false;
            state = STARTING;
            warned = intent != null && intent.getBooleanExtra(EXTRA_WARNED, false);
            askedScreen = intent == null ? null
                    : HostedDisplay.upright(intent.getIntExtra(EXTRA_SCREEN_W, 0), intent.getIntExtra(EXTRA_SCREEN_H, 0));
        }
        foreground(getString(R.string.hosted_service_starting_status, system.name));
        // a new run: what the last one's end left in the shade is old news, and so is its crash notice (CrashReport)
        Quiet.run(this, "hosted end notification", () -> getSystemService(NotificationManager.class).cancel(NOTIFICATION_END));
        CrashReport.startedAgain(this, HostedCrash.osOf(system));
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
        String device = HostedDevice.problem(this, system);
        if (device != null) {
            return device;
        }
        if (SetupService.busy()) {
            return getString(R.string.hosted_service_refusal_setup_running, HostedRules.onlyOne(system, null));
        }
        File root = HostedRun.root(this, system);
        if (system.ios27() || system.mac()) {
            // (an update a kill cut short is finished before the set is read)
            PhoneSetupHosted.settle(this, system);
        }
        // visionOS: a plug-in that went from a finished set opens its setup again; the words say what to do
        PhoneSetupHosted.reopenIfPlugInLost(this, system);
        if (system.vision() && HostedAddonVision.lost(HostedRun.image(root), planOf(system))) {
            return getString(R.string.hosted_service_vision_plugin_missing);
        }
        HostedImage.Check image = HostedImage.check(HostedRun.image(root), system);
        if (!image.ok) {
            return image.problem;
        }
        // a set made with other pins than this build's waits for its update, which the panel offers (an adb-driven start and a
        // stale panel meet this; the user's "start without it" lets it through). iOS 27's and macOS's (one this phone made): the
        // other systems' sets are copied in, and only their store's seed rule applies (a start that would erase the store is the
        // panel's question first)
        String update = PhoneSetupHosted.startRefusal(this, system);
        if (update != null) {
            return update;
        }
        // this version's GPU plug-in beside the kernel (HostedAddon): after the update check, so that a set which still waits for
        // its kernel keeps what it has (watchOS and iOS 16 carry their own add-on in the set: HostedRun.WATCH_ADDON; macOS and
        // iOS 7 have none, and ensure() writes into iOS 27's folder whatever system starts)
        if (system.ios27()) {
            try {
                HostedAddon.ensure(this);
            } catch (IOException e) {
                return getString(R.string.hosted_service_addon_failed, e.getMessage());
            }
        } else if (system.watch() && HostedPrefs.watchMetal(this) && !HostedDevice.cpuDraw(system)) {
            // the watch on the phone's GPU (the default): its add-on beside the kernel (HostedAddonWatch), as iOS 16's below
            if (PhoneSetupHosted.metalNeedsKernel(this, system) == null) {
                HostedAddonWatch.prepare(this);
            }
        } else if (system.ios16() && HostedPrefs.ios16Metal(this) && !HostedDevice.cpuDraw(system)) {
            // iOS 16 on the phone's GPU (the default): its add-on beside the kernel (HostedAddon16). A set that waits for its kernel
            // update gets nothing laid and starts on the CPU with the warning (runGuest says why, in words: this version's Metal path
            // needs the kernel's patch 0164). It never refuses a start for it
            if (PhoneSetupHosted.metalNeedsKernel(this, system) == null) {
                HostedAddon16.prepare(this);
            }
        }
        String engine = HostedRun.engineProblem(HostedRun.engineFile(this), HostedRun.runtimeJson(this));
        if (engine != null) {
            return engine;
        }
        if (system.duo()) {
            // the Duo's set carries its own kernel, plug-in and settings: nothing of iOS 27's is laid beside them or asked about them
            String no = HostedDuo.refusal(root, HostedDevice.selftest(this));
            if (no != null) {
                return no;
            }
            note("duo: the set in " + root.getPath() + " starts as it is");
        }
        // a CPU without pointer authentication: iOS 27 runs only with the code map made for its set and plug-in, else it would
        // panic in its FIPS self-test: say so here, in words, not by a crash. The map on the phone is asked about for iOS 27 only:
        // 0.2.0 asked about it for every system and refused iOS 16 and iOS 7 where iOS 27 was not installed
        HostedSelftest.Result self = HostedDevice.selftest(this);
        if (self != null && self.runsWithoutPac()) {
            String noPac = HostedDepac.problem(system, system.ios27() ? HostedDepac.mismatchForInstalled(this) : null);
            if (noPac != null) {
                return noPac;
            }
        }
        long free = getFilesDir().getUsableSpace();
        if (free < MIN_FREE_BYTES) {
            return getString(R.string.hosted_service_no_room_for_store,
                    String.format(Locale.ROOT, "%.1f", free / 1e9), String.format(Locale.ROOT, "%.1f", MIN_FREE_BYTES / 1e9));
        }
        // last, because it may ask adb (a Wireless debugging pairing, when there is one); the panel's Start asks the same before
        // it gets here and opens the screen with the steps or the warning, so this is what an adb-driven start and a stale panel meet
        HostedPhantom.Reading reading = HostedPhantomAccess.read(this, true);
        limitState = HostedPhantom.decide(reading);
        boolean afterWarning = warned && HostedPhantom.startsAfterWarning(limitState);
        note("child process limit: " + limitState + " (" + HostedLimitText.readSummary(reading) + ")"
                + (afterWarning ? ", started from the warning" : ""));
        return HostedLimitText.refusal(limitState, warned, system);
    }

    /** The plan of @s, or null when it cannot be read. */
    private HostedSetupPlan planOf(HostedSystem s) {
        try {
            return PhoneSetupHosted.plan(this, s);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * @sys's kernel kit words for this start with "Fast memory" (HostedPrefs.fastMemory) in them: off takes the kit's 16 KiB word
     * away, on adds the cache file's two settings to @sets when the set, the kernel and the engine all fit (HostedCacheFile; macOS
     * has none).
     */
    private String fastMemoryWords(HostedSystem sys, File root, List<String> sets, boolean debuggableBuild) {
        final boolean fastMemory = HostedPrefs.fastMemory(this, sys);
        String w = kitWords(sys, root);
        if (!fastMemory) {
            w = HostedBootWords.withoutVm16k(w);
            note("fast memory: turned off in the menu: no " + HostedBootWords.VM_16K + "1");
        }
        sets.addAll(HostedCacheFile.startSets(this, sys, fastMemory, w, debuggableBuild
                ? HostedPrefs.devArgs(new File(root, HostedPrefs.DEV_ARGS)) : java.util.Collections.<String>emptyList(), this::note));
        return w;
    }

    /** @sys's kernel kit words for this set (HostedBootWords.forSet), "" when it gets none; the app's log says which. */
    private String kitWords(HostedSystem sys, File root) {
        String w = "";
        try {
            w = HostedBootWords.forSet(PhoneSetupHosted.plan(this, sys), HostedRun.image(root),
                    sys.ios27() ? HostedAddon.parse(HostedRun.runtimeJson(this)) : null);
        } catch (IOException | RuntimeException e) {
            note("kernel kit boot words: the plan could not be read: " + e.getMessage());
        }
        note("kernel kit boot words: " + (w.isEmpty() ? sys.ios27() ? "none (the set's kernel or add-on is not the pair they are for)"
                : "none (the set's kernel is not the kit's)" : w));
        return w;
    }

    /** The run's thread: the checks, spawn xnuhost, follow it until it ends, then let the service go. */
    private void runGuest() {
        // where this run's part of the app log starts: before the checks, whose notes (the child process limit, the display, the
        // start command) a record of the run's end should carry
        long appLogAt = new File(AppFiles.runDir(this), "app.txt").length();
        final HostedSystem sys = system;
        String why = refusal();
        if (why != null) {
            startError(why);
            note("start refused: " + why);
            ui.post(() -> Toast.makeText(this, getString(R.string.hosted_service_did_not_start, sys.name, why), Toast.LENGTH_LONG).show());
            finishRun();
            return;
        }
        // an xnuhost of an earlier run that this process does not follow holds the Data store: it is ended first (and only now, with
        // every check passed: a start that is refused ends nothing and moves no log)
        if (!endLeftover()) {
            return;
        }
        File root = HostedRun.root(this, sys);
        int pid;
        int ramMiB = HostedPrefs.ramMiB(this, sys);
        // iOS 27's display (HostedDisplay): the screen the start was asked on (an adb-driven start tells none: the default
        // display's then), or the size the user fixed, with the UI size and the quality. Another system has the quality alone.
        int[] toldScreen = askedScreen;
        final HostedDisplay.Plan display = !sys.ios27() ? null : HostedDisplay.plan(HostedPrefs.displaySize(this), HostedPrefs.displayZoom(this),
                HostedPrefs.renderFast(this), toldScreen != null ? toldScreen : HostedDisplay.panel(this));
        // what was drawn, not what was set: a UI size under 100 % is two pixels a point whatever the quality says
        String screen = HostedPrefs.renderLabel(display != null ? display.scale == 2 : HostedPrefs.renderFast(this, sys));
        endedByDestroy = false;
        vulkanRun = false;
        drawKind = "";
        addonSha8 = "";
        scan = new HostedReportFacts.Scan();
        runLog = new File(HostedRun.out(root), HostedRun.LOG);
        try {
            // the logs move aside only now that the start goes ahead; a run that was cut or lived under 10 s keeps one more generation
            // this system's own run marker and last run length: its logs are the ones rotated here
            HostedRun.prepare(root, HostedRun.keepExtraGeneration(HostedPrefs.runStartedAt(this, sys) != 0, HostedPrefs.lastRunMs(this, sys)));
            prepared = true;
            // a first start (or the one after Erase): the empty store of the size the user chose, before the engine makes its own
            if (HostedData.create(HostedRun.data(root), HostedPrefs.dataGib(this, sys))) {
                note("data: a new store of " + HostedPrefs.dataGib(this, sys) + " GB (sparse)");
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
            List<String> cmd;
            // the GPU path's two caches by the phone's RAM (RamCaps): drm2kgsl's blob cache as an environment variable below, the Metal
            // plug-in's shader cache as a boot word; both stay the engine's and the plug-in's defaults on a big phone, and a dev-args.txt
            // line of the same word (or --set gpu-blob-cache-mb=) is the user's choice and wins
            final long phoneRam = PhoneMemory.phoneRam(this);
            final boolean debuggableBuild = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
            final String capWord = RamCaps.shaderWord(phoneRam, debuggableBuild
                    ? HostedPrefs.devArgs(new File(root, HostedPrefs.DEV_ARGS)) : java.util.Collections.<String>emptyList());
            final int blobCacheMb = RamCaps.blobCacheMb(phoneRam);
            note("RAM caps: MemTotal " + phoneRam / 1_000_000 + " MB: " + (blobCacheMb > 0 ? RamCaps.BLOB_CACHE_ENV + "=" + blobCacheMb : "blob cache at the engine's default")
                    + ", " + (capWord.isEmpty() ? "shader cache at the plug-in's default" : capWord));
            if (sys.own()) {
                // CPU drawing (HostedGate): gpu=2d wins over a Metal add-on in the set
                final boolean ownCpuDraw = HostedDevice.cpuDraw(sys);
                metalRun = false;
                List<String> sets;
                boolean ios16Cpu = ownCpuDraw;
                if (sys.watch()) {
                    // watchOS: the set's own settings (xnuhost.conf, HostedRun.watchSets); no keyboard, no pointer, no render=fast
                    sets = new java.util.ArrayList<>();
                    // the phone's time zone, at every start (a seed's own is US Pacific)
                    String zone = HostedRun.watchZoneSet(java.util.TimeZone.getDefault().getID());
                    if (zone != null) {
                        sets.add(zone);
                    }
                    // the network as iOS 27 has it: the phone's nameservers for xnuhost's wifi=user (HostedRun.command)
                    List<String> net = HostedNet.sets(this);
                    sets.addAll(net);
                    note(HostedNet.startNote(net));
                    note("watch: time zone " + java.util.TimeZone.getDefault().getID() + (zone == null ? " (not a plain zone id: the seed's zone stays)" : " (asoft-timezone)"));
                    // The phone's GPU is the default (HostedPrefs.watchMetal), as iOS 16's. CPU drawing for the user's choice, for a phone
                    // whose GPU cannot be used (ownCpuDraw, HostedGate), or, with its own warning and words, for a kernel older than the Metal
                    // path needs or an add-on that could not be had: never a silent fallback (HostedAddonWatch.draw, fallbackWarning).
                    // Only a Metal start gets the Metal boot words (HostedRun.watchMetalWords): the conf's own line is the CPU drawing one
                    boolean wantMetal = HostedPrefs.watchMetal(this);
                    String kernelWaits = wantMetal && !ownCpuDraw ? PhoneSetupHosted.metalNeedsKernel(this, sys) : null;
                    boolean addonThere = HostedAddonWatch.usable(HostedRun.image(root), HostedAddonWatch.pins(HostedRun.runtimeJson(this)));
                    HostedAddonWatch.Draw draw = HostedAddonWatch.draw(ownCpuDraw, wantMetal, kernelWaits != null, addonThere);
                    ios16Cpu = draw != HostedAddonWatch.Draw.METAL;
                    metalRun = !ios16Cpu;
                    if (!ios16Cpu) {
                        sets.addAll(HostedRun.watchMetalWords());
                    }
                    note("watch: " + String.join(" ", HostedRun.watchSets(HostedRun.image(root), ios16Cpu)) + " | graphics: " + draw.line
                            + (ios16Cpu ? "" : " | boot words " + String.join(" ", HostedRun.watchMetalWords())));
                    String warning = HostedAddonWatch.fallbackWarning(draw, kernelWaits);
                    if (warning != null) {
                        note(warning);
                        ui.post(() -> Toast.makeText(this, warning, Toast.LENGTH_LONG).show());
                    }
                } else if (sys.ios7()) {
                    // iOS 7: the set's conf has the panel and the boot arguments; the start adds the words below; it draws on
                    // the phone's GPU, or on the CPU where that cannot be used (gpu=2d, HostedRun.ios7Sets)
                    String zoneId = java.util.TimeZone.getDefault().getID();
                    sets = new java.util.ArrayList<>(HostedRun.ios7BootArgsAdd(zoneId, !ownCpuDraw));
                    // the phone's nameservers for wifi=user (HostedNet), as iOS 27
                    List<String> net = HostedNet.sets(this);
                    sets.addAll(net);
                    note(HostedNet.startNote(net));
                    note("ios7: time zone " + zoneId + (Zones7.of(zoneId).equals(zoneId) ? "" : " as " + Zones7.of(zoneId)) + (HostedRun.watchZoneSet(zoneId) == null ? " (not a plain zone id: the seed's zone stays)" : " (asoft-timezone)")
                            + " | " + String.join(" ", HostedRun.ios7Sets(ownCpuDraw)) + " | graphics: " + (ownCpuDraw ? "CPU" : "GPU"));
                } else if (sys.vision()) {
                    // visionOS: the lean start of the watch (below: cpus, clusters, baseband, 2D without a plug-in) with what is the watch's
                    // alone left out: no phone time zone (asoft-timezone is patch 0092 of the watch's kernel, and the set's dev-args.txt
                    // carries visionOS's own boot arguments), no display-ready word (the set ran without it), no shader cap word, and no
                    // add-on laid at a start: the GPU plug-in is the one in its set (kernel.kc.gpuaddon, listed in its manifest.json), put
                    // there by the setup (HostedAddonVision; HostedAddonWatch is the watch's). The crown's pointer device and the screen's size are the set's
                    // own settings (xnuhost.conf), as the watch's are
                    sets = new java.util.ArrayList<>();
                    // a hardware keyboard types in visionOS (HostedHardware.VISION_KEYBOARD_ALWAYS says at which starts)
                    List<String> typing = HostedHardware.visionSets(HostedRun.engineHas(HostedRun.runtimeJson(this), "keyboard"),
                            HostedPad.keyboardAttached(),
                            HostedHardware.VISION_KEYBOARD_ALWAYS);
                    sets.addAll(typing);
                    visionKeyboard = typing.contains("keyboard=1");
                    note("visionOS: " + (visionKeyboard ? "a keyboard device (keyboard=1)" : "no keyboard attached: no keyboard device"));
                    boolean addonThere = new File(HostedRun.image(root), HostedRun.WATCH_ADDON).isFile();
                    ios16Cpu = ownCpuDraw || !addonThere;
                    metalRun = !ios16Cpu;
                    note("visionOS: " + String.join(" ", HostedRun.visionSets(HostedRun.image(root), ios16Cpu)) + " | graphics: "
                            + (ownCpuDraw ? "CPU drawing: this phone's GPU cannot be used (HostedGate): 2D only"
                            : addonThere ? "the phone's GPU through the plug-in in the set (kernel.kc.gpuaddon, not checked against a pin)"
                            : "CPU drawing: the set has no GPU plug-in (kernel.kc.gpuaddon): 2D only, nothing is fetched"));
                    // the network as iOS 27 has it: the phone's nameservers for xnuhost's wifi=user (HostedRun.command)
                    sets.addAll(HostedNet.sets(this));
                    note(HostedNet.startNote(sets));
                    // as decided with the start (cameraRoom): the screen that is open already was built for it
                    visionCamera &= metalRun;
                    if (visionCamera) {
                        sets.add(HostedRun.CAMERA_ROOM);
                        note("visionOS: the phone's camera in place of the living room");
                    }
                    if (!ownCpuDraw && !addonThere) {
                        String warning = HostedGate.cpuDrawWarning(sys, getString(R.string.hosted_service_vision_plugin_missing_short));
                        note(warning);
                        ui.post(() -> Toast.makeText(this, warning, Toast.LENGTH_LONG).show());
                    }
                } else {
                    // iOS 16: the set's own settings too (xnuhost.conf: panel size, boot arguments of the PC run i10); no keyboard,
                    // no pointer, no render=fast, 2D while the set has no Metal add-on (HostedRun.watchSets: gpu=2d; with the add-on gpu stays auto: 3D, and the engine words the boot arguments for Metal). What the conf cannot
                    // carry goes as boot-args-add: the phone's zone, the test set's diagnostic switches, the panel's density
                    String zoneId = java.util.TimeZone.getDefault().getID();
                    sets = new java.util.ArrayList<>(HostedRun.ios16BootArgsAdd(zoneId));
                    // the network as iOS 27 has it: the phone's nameservers for xnuhost's wifi=user (HostedRun.command)
                    List<String> net = HostedNet.sets(this);
                    sets.addAll(net);
                    note(HostedNet.startNote(net));
                    note("ios16: time zone " + zoneId + (HostedRun.watchZoneSet(zoneId) == null ? " (not a plain zone id: the seed's zone stays)" : " (asoft-timezone)"));
                    // The phone's GPU is the default (HostedPrefs.ios16Metal). CPU drawing for the user's choice, for a phone whose GPU cannot be
                    // used (ownCpuDraw, HostedGate), or, with its own warning and words, for a kernel older than the Metal path needs or an
                    // add-on that could not be had: never a silent fallback (HostedAddon16.draw, fallbackWarning)
                    boolean wantMetal = HostedPrefs.ios16Metal(this);
                    String kernelWaits = wantMetal && !ownCpuDraw ? PhoneSetupHosted.metalNeedsKernel(this, sys) : null;
                    boolean addonThere = HostedAddon16.usable(HostedRun.image(root), HostedAddon16.pins(HostedRun.runtimeJson(this)));
                    HostedAddon16.Draw draw = HostedAddon16.draw(ownCpuDraw, wantMetal, kernelWaits != null, addonThere);
                    ios16Cpu = draw != HostedAddon16.Draw.METAL;
                    metalRun = !ios16Cpu;
                    note("ios16: " + String.join(" ", HostedRun.watchSets(HostedRun.image(root), ios16Cpu)) + " | graphics: " + draw.line);
                    String warning = HostedAddon16.fallbackWarning(draw, kernelWaits);
                    if (warning != null) {
                        note(warning);
                        ui.post(() -> Toast.makeText(this, warning, Toast.LENGTH_LONG).show());
                    }
                }
                if (metalRun && !capWord.isEmpty()) {
                    sets.add("boot-args-add=" + capWord);       // joins the other boot-args-add settings below (joinBootArgsAdd)
                }
                // the kernel kit's 16 KiB pages and the cache file ("Fast memory"); none of it for iOS 7 (HostedSystem.fastMemory)
                if (sys.fastMemory()) {
                    sets.addAll(HostedRun.kitSets(fastMemoryWords(sys, root, sets, debuggableBuild)));
                }
                cmd = HostedRun.command(sys, HostedRun.engineFile(this).getPath(), HostedRun.image(root), HostedRun.data(root),
                        HostedRun.session(root), ramMiB, sets, sys.own() ? ios16Cpu : ownCpuDraw);
                noteDraw(ios16Cpu, root);
            } else {
                if (display != null) {
                    note(display.note());
                }
                List<String> sets = new java.util.ArrayList<>(display != null ? display.sets()
                        : HostedPrefs.renderFast(this, sys) ? java.util.Collections.singletonList("render=fast")
                        : java.util.Collections.<String>emptyList());
                // the overlay mode's network: the host's nameservers for xnuhost's wifi=user (HostedNet)
                sets.addAll(HostedNet.sets(this));
                // a hardware keyboard and mouse (HostedHardware): the guest's keyboard and pointer devices
                String facts = HostedRun.runtimeJson(this);
                sets.addAll(HostedHardware.sets(HostedRun.engineHas(facts, "keyboard"), HostedRun.engineHas(facts, "mouse"),
                        sys == HostedSystem.MACOS, HostedKeyboards.attached()));
                note(HostedNet.startNote(sets));
                // the apps of .ipa files (Ipa27): the kernel's side files with the installer, the inbox while an app waits
                sets.addAll(!sys.ios27() ? java.util.Collections.<String>emptyList() : Ipa27.startSets(root, () -> {
                    try (java.io.InputStream in = getAssets().open(Ipa27.ADDON_ASSET)) {
                        return Io.readAll(in);
                    }
                }, this::note));
                // a CPU without PAC: depac on and the pinned code map (HostedDepac; the start was refused above when none fits); a CPU
                // with PAC gets neither (the engine's default, depac off)
                HostedSelftest.Result self = HostedDevice.selftest(this);
                if (sys.ios27() && self != null && self.runsWithoutPac()) {
                    sets.addAll(HostedDepac.prepare(this));
                    note("depac: this CPU has no pointer authentication: depac=on with the code map " + HostedDepac.mapFile(root).getPath());
                }
                // frame pacing and the lock to the panel's refresh: the user's two switches, both off unless turned on
                String runtime = HostedRun.runtimeJson(this);
                boolean knowsPacing = sys.ios27() && HostedRun.engineKnows(runtime, HostedPacing.KEY_PACING),
                        knowsLock = sys.ios27() && HostedRun.engineKnows(runtime, HostedPacing.KEY_LOCK);
                sets.addAll(HostedPacing.sets(HostedPrefs.pacing(this), HostedPrefs.vsyncLock(this), knowsPacing, knowsLock));
                // the phone's cameras for iOS (HostedCamera), when the set brings iOS's plug-in for them
                List<String> cameraSets = !sys.full() ? java.util.Collections.<String>emptyList() : HostedCameraWire.sets(
                        HostedRun.engineKnows(runtime, HostedCameraWire.KEY),
                        getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY),
                        new File(HostedRun.image(root), HostedAddon.ADDON));
                sets.addAll(cameraSets);
                camera = !cameraSets.isEmpty();
                if (sys.full()) {
                    note("camera: " + (camera ? "the phone's, opened only while an iOS app uses it and this screen is in front"
                            : "none (the set's add-on has no " + HostedCameraWire.PLUGIN + ", the engine does not know it, or the phone has none)"));
                }
                // macOS's and iOS 27's frame rate (HostedPrefs.hz60): 60 Hz unless the user chose the panel's
                List<String> rate = HostedRun.frameRateSets(sys, HostedPrefs.hz60(this, sys));
                sets.addAll(rate);
                if (HostedPrefs.hasFrameRate(sys)) {
                    note("frame rate: " + (rate.isEmpty() ? "the panel's (chosen in the menu)" : HostedRun.HZ_60 + " (" + sys.name
                            + " draws at most 60 frames a second)"));
                }
                // macOS: each guest CPU and the program it runs on one core, where all cores are fast (HostedRun.cpuPinSets)
                List<String> pin = HostedRun.cpuPinSets(sys, SlowCores::readCapacity);
                sets.addAll(pin);
                if (sys == HostedSystem.MACOS) {
                    note("cpu pin: " + (pin.isEmpty() ? "none (not all of the first " + HostedRun.VCPUS + " cores are fast, or their capacity cannot be read)"
                            : HostedRun.CPU_PIN));
                }
                // the phone's own Vulkan driver (HostedGate, G1): the engine starts the GPU process; its failure is watched below. Only
                // with the add-on that carries the guest's Metal driver for it beside the kernel (laid above; a release has it once the
                // download worked): without it this start draws on the CPU, with the warning, never silently
                boolean vulkanWanted = HostedDevice.vulkanDraw(sys);
                HostedAddon.VulkanDriver driver = vulkanWanted ? HostedAddon.vulkanDriver(HostedRun.image(root), HostedAddon.parse(runtime)) : null;
                // the layer the GPU process loads (HostedVulkanLayer): a release downloads it at the first such start, once
                File layer = driver == HostedAddon.VulkanDriver.READY ? HostedVulkanLayer.ensure(this, () -> ui.post(() -> Toast.makeText(this,
                        R.string.vulkan_layer_downloading, Toast.LENGTH_LONG).show())) : null;
                vulkanRun = layer != null;
                // CPU drawing (a phone whose GPU cannot be used, HostedGate): the engine makes no 3D half and no GPU pool
                boolean cpuDraw = HostedDevice.cpuDraw(sys) || vulkanWanted && !vulkanRun;
                sets.addAll(HostedRun.cpuDrawSets(cpuDraw, runtime));
                if (vulkanWanted && !vulkanRun) {
                    String warning = HostedGate.cpuDrawWarning(sys, driver == HostedAddon.VulkanDriver.OTHER_KERNEL ? HostedGate.VULKAN_KERNEL_OLD
                            : driver == HostedAddon.VulkanDriver.READY ? HostedGate.VULKAN_LAYER_MISSING : HostedGate.VULKAN_DRIVER_MISSING);
                    note("Vulkan drawing: " + (driver == HostedAddon.VulkanDriver.READY ? HostedRun.VULKAN_LAYER + " could not be had"
                            : HostedAddon.VULKAN_DRIVER + " is not beside the kernel it works with (" + driver + ")") + ": " + warning);
                    ui.post(() -> Toast.makeText(this, warning, Toast.LENGTH_LONG).show());
                } else if (cpuDraw) {
                    note("CPU drawing: this phone's GPU cannot be used by the app (or dev-gate.txt asks for it): " + sys.name + " is drawn by the CPU only"
                            + (sets.contains(HostedRun.GPU_2D) ? ", gpu=2d" : " (not passed: this engine does not know the gpu setting)"));
                }
                sets.addAll(HostedRun.vulkanDrawSets(vulkanRun, runtime, layer));
                if (vulkanRun) {
                    note("Vulkan drawing: " + sys.name + " is drawn through the phone's Vulkan driver (" + HostedRun.VULKAN_DRAW + ", "
                            + HostedRun.GPU_HOST + " loading " + layer.getPath() + "); a failure of the GPU process turns it off and the next start draws on the CPU");
                }
                note(HostedPacing.note(HostedPrefs.pacing(this), HostedPrefs.vsyncLock(this), knowsPacing, knowsLock));
                // the phone's time zone, region and clock as boot words: the boot add-on's installer sets iOS's zone from the first
                String words = HostedRun.localeWords(java.util.TimeZone.getDefault().getID(), Locale.getDefault().getCountry(),
                        android.text.format.DateFormat.is24HourFormat(this));
                if (sys.duo()) {
                    words = HostedRun.withZoneLink(words, java.util.TimeZone.getDefault().getID());
                }
                note("boot words: " + words);
                // the words of the kernel kit and the Metal add-on that go together (HostedBootWords): only when the set's kernel is the
                // kit's and the add-on beside it is the pinned one
                String kitWords = ((sys.duo() ? HostedDuo.KERNEL_WORDS + " " : "") + fastMemoryWords(sys, root, sets, debuggableBuild)).trim();
                if (sys.full()) {
                    // the idle GPU pool of iOS's backboardd from a 4 GiB guest (HostedRun.bbPoolWords); a dev-args word or a word
                    // above is the user's and wins. They ride with the kit's words (the same boot-args-add, the same name=value check)
                    List<String> have = new java.util.ArrayList<>(debuggableBuild ? HostedPrefs.devArgs(new File(root, HostedPrefs.DEV_ARGS))
                            : java.util.Collections.<String>emptyList());
                    have.addAll(Arrays.asList(kitWords, words, capWord));
                    int guestMiB = HostedRam.clampEngine(ramMiB);
                    String bb = HostedRun.bbPoolWords(sys, guestMiB, have);
                    note("gpu pool: " + (bb.isEmpty() ? "boot words stay at the defaults (guest RAM " + guestMiB + " MiB)"
                            : "the engine adds the boot arguments " + bb + " (guest RAM " + guestMiB + " MiB)"));
                    kitWords = (kitWords + " " + bb).trim();
                }
                // (macOS: its kernel sets the zone from asoft_tz, HostedRun.macCommand)
                cmd = sys.full() ? HostedRun.command(HostedRun.engineFile(this).getPath(), HostedRun.image(root),
                        HostedRun.data(root), HostedRun.session(root), ramMiB, sets, words, kitWords, capWord)
                        : sys == HostedSystem.MACOS ? HostedRun.macCommand(HostedRun.engineFile(this).getPath(),
                        HostedRun.image(root), HostedRun.data(root), HostedRun.session(root), ramMiB, sets, words, kitWords, capWord)
                        : HostedRun.command(HostedRun.engineFile(this).getPath(), HostedRun.image(root),
                        HostedRun.data(root), HostedRun.session(root), ramMiB, sets);
            }
            if (!sys.own()) {
                noteDraw(HostedDevice.cpuDraw(sys) || HostedDevice.vulkanDraw(sys) && !vulkanRun ? HostedReportFacts.CPU
                        : vulkanRun ? HostedReportFacts.VULKAN : HostedReportFacts.METAL, root);
            }
            if (sys.duo()) {
                HostedDuo.configure(cmd, root, debuggableBuild ? HostedPrefs.devArgs(new File(root, HostedPrefs.DEV_ARGS))
                        : java.util.Collections.<String>emptyList());
            }
            note(HostedRun.audioNote(HostedRun.engineFile(this), HostedRun.runtimeJson(this), sys));
            if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                // a measuring run of a dev build: an input script, the frame counter (HostedPrefs.devArgs)
                cmd.addAll(HostedPrefs.devArgs(new File(root, HostedPrefs.DEV_ARGS)));
            }
            if (sys.own()) {
                // the engine keeps the last of a repeated key: the zone, (iOS 16 and 7: the switches and the density) and a dev-args
                // boot-args-add are one
                cmd = HostedRun.joinBootArgsAdd(cmd);
            }
            String[] env = HostedRun.environment(System.getenv(), getFilesDir(), blobCacheMb);
            // (the app's clock is the one xnuhost stamps its log with: the two logs line up by it)
            note("start (" + sys.name + "): " + String.join(" ", cmd.subList(1, cmd.size())) + " | MemAvailable " + PhoneMemory.available(this) / 1_000_000
                    + " MB, free " + getFilesDir().getUsableSpace() / 1_000_000 + " MB, app clock "
                    + String.format(Locale.ROOT, "%.1f", SystemClock.uptimeMillis() / 1000.0) + " s");
            // the run in flight is marked, so that an app process cut with it is told at the next start (AppExit, HostedExitLine)
            AppExit.begin(this, AppExit.HOSTED, sys.name + " was running", appLogAt);
            // with the life line: the engine ends the system when this process is gone (render.c)
            pid = Render.spawnLifeLine(cmd.toArray(new String[0]), env, new File(HostedRun.out(root), HostedRun.LOG).getPath(),
                    getFilesDir().getPath(), false);
        } catch (IOException | RuntimeException e) {
            note("start failed: " + e);
            String text = getString(R.string.hosted_service_did_not_start, sys.name, e.getMessage());
            startError(text);
            ui.post(() -> Toast.makeText(this, text, Toast.LENGTH_LONG).show());
            finishRun();
            return;
        }
        if (pid <= 0) {
            String text = getString(R.string.hosted_service_did_not_start_process, sys.name);
            startError(text);
            note(text);
            ui.post(() -> Toast.makeText(this, text, Toast.LENGTH_LONG).show());
            finishRun();
            return;
        }
        childPid = pid;
        logIsThisRuns = true;
        long startedMs = System.currentTimeMillis();
        // the run marker (committed): if Android ends the app with this run, the next process settles the "Last run" line from it
        HostedPrefs.setRunStarted(this, sys, startedMs, limitState.name());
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
        // whether this kernel takes a hovering contact (OneiOSHidInput.cpp's line): then visionOS's pointer can follow the app's
        visionHover = false;
        visionCrown = false;
        Ipa27.Follower crownLog = sys.vision() ? new Ipa27.Follower(new File(HostedRun.out(root), HostedRun.LOG), CROWN_ON) : null;
        Ipa27.Follower hidLog = sys.vision() ? new Ipa27.Follower(new File(HostedRun.out(root), HostedRun.LOG), HOVER_ON) : null;
        if (hidLog != null) {
            HostedPrefs.setVisionHoverKernel(this, false);
        }
        Ipa27.LIVE.reset();
        // drawing through the phone's Vulkan driver: the engine's lines about its GPU process (HostedRun.vulkanFailure), followed
        // like the installer's; a failure stops the run (the guest's GPU reads all ones after it) and is kept, so the next start
        // draws on the CPU (HostedDevice.setVulkanFailed)
        Ipa27.Follower gpuLog = vulkanRun ? new Ipa27.Follower(new File(HostedRun.out(root), HostedRun.LOG), "") : null;
        HostedRun.VulkanWatch gpuWatch = new HostedRun.VulkanWatch();
        String vulkanLost = null;
        long vulkanLostAt = 0;
        boolean vulkanStopped = false;
        while (Render.alive(pid)) {
            AppExit.heartbeat(this);           // every 5 s: when the app's process goes, the record says how long before it was last here
            if (!sys.duo()) {
                followIpa(root, ipaLog);
            }
            if (hidLog != null && !visionHover) {
                for (String line : hidLog.poll()) {
                    if (line.contains(HOVER_ON)) {
                        visionHover = true;
                        HostedPrefs.setVisionHoverKernel(this, true);
                        note("visionOS: the kernel takes a hovering pointer");
                    }
                }
            }
            if (crownLog != null && !visionCrown) {
                for (String line : crownLog.poll()) {
                    if (line.contains(CROWN_ON)) {
                        visionCrown = true;
                        note("visionOS: the kernel takes the Digital Crown's turns");
                    }
                }
            }
            if (gpuLog != null && vulkanLost == null) {
                for (String line : gpuLog.poll()) {
                    String lost = gpuWatch.failure(line);
                    if (lost != null && vulkanLost == null) {
                        vulkanLost = lost;
                        vulkanLostAt = SystemClock.elapsedRealtime();
                        note("vulkan: " + line.trim());
                    }
                }
            }
            if (vulkanLost != null && !vulkanStopped && !STOPPING.equals(state)
                    && SystemClock.elapsedRealtime() - vulkanLostAt >= VULKAN_GRACE_MS) {
                vulkanStopped = true;
                HostedDevice.setVulkanFailed(this, vulkanLost);
                note("vulkan: drawing through the phone's Vulkan driver failed (" + vulkanLost + "): turning " + sys.name
                        + " off; the next start draws on the CPU");
                foreground("Turning " + sys.name + " off: drawing on the GPU failed");
                stopGuest(lastStart);
            }
            if (!sawReady && ready.exists()) {
                sawReady = true;
                if (STARTING.equals(state)) {
                    state = RUNNING;
                    if (!sys.ios27()) {
                        // iOS 27's notification keeps its "Starting" text, as it always did; another system's says what is so now
                        foreground(getString(R.string.hosted_service_running_status, sys.name));
                    }
                }
                readyS = (int) ((SystemClock.elapsedRealtime() - t0) / 1000);
                note("first frame " + readyS + " s after the start");
                // whether iOS draws on the Adreno or on the CPU: xnuhost wrote it before the boot, in its own log
                String gpu = HostedRun.gpuNote(new File(HostedRun.out(root), HostedRun.LOG));
                if (gpu != null) {
                    note(gpu);
                }
                HostedPrefs.setLastReadyS(this, sys, readyS);  // the home card's "last start N s"
                if (metalRun) {
                    HostedPrefs.setMetalCacheMade(this, sys, true);  // the first-start note (HostedFirstStart) goes
                }
            }
            long now = SystemClock.elapsedRealtime();
            if (HostedRules.countsAsRunning(sys, sawReady, STARTING.equals(state), now - t0)) {
                state = RUNNING;
                note(sys.name + ": no first frame yet, alive " + (now - t0) / 1000 + " s: counted as running");
                foreground(getString(R.string.hosted_service_running_status, sys.name));
            }
            if (now >= nextSample) {
                long kb = PhoneMemory.available(this) / 1024;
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
                        String text = HostedData.lowText(free, sys);
                        note("room: " + text);
                        foreground(text);
                        ui.post(() -> Toast.makeText(this, HostedData.lowToast(free, sys), Toast.LENGTH_LONG).show());
                    } else if (act == HostedData.Action.CLEAR) {
                        note("room: enough again, " + HostedData.size(free) + " free");
                        foreground(getString(R.string.hosted_service_running_status, sys.name));
                    } else if (act == HostedData.Action.STOP) {
                        outOfRoom = free;
                        note("room: " + HostedData.size(free) + " free, below " + HostedData.size(HostedData.STOP_FREE_BYTES)
                                + ": turning " + sys.name + " off");
                        foreground(getString(R.string.hosted_service_turning_off_out_of_room, sys.name));
                        stopGuest(lastStart);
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
        // the guest's own Shut Down or Restart: it halted on a request of its launchd and then its kernel panicked (exit 4); that
        // is a normal end, not a crash (GuestHalt). A panic with no systemHalt before it stays a crash.
        GuestHalt.Kind halt = GuestHalt.Kind.NONE;
        int guestExit = HostedRun.exitCodeOf(status);
        if (!asked && (guestExit == 4 || guestExit == 0)) {
            halt = GuestHalt.scan(Arrays.asList(RunLogs.tail(new File(HostedRun.out(root), HostedRun.LOG), 64 * 1024,
                    StandardCharsets.UTF_8).split("\r?\n")));
            if (halt != GuestHalt.Kind.NONE) {
                // exit 0: the guest halted cleanly (xnuhost's XH_HALT_OFF); exit 4: its kernel panicked after systemHalt
                note("guest halt: " + sys.name + " " + (halt == GuestHalt.Kind.SHUTDOWN ? "shut down" : "restarted")
                        + " on its own request" + (guestExit == 4 ? ", then its kernel panicked (exit 4)" : " (exit 0)")
                        + ": a normal end, no crash record");
                status = 0;
            }
        }
        final boolean guestHalted = halt != GuestHalt.Kind.NONE;
        // the engine ended by itself with its GPU process's failure in its log (it could not be started: the engine ends at once;
        // or it failed just before the end): kept as the loop's stop keeps it. Not after a stop asked for, a guest's own halt or a
        // clean end, whose last lines say "gone" too, nor for a "gone" after the engine's "stopping" (VulkanWatch).
        if (gpuLog != null && vulkanLost == null) {
            for (String line : gpuLog.poll()) {
                String lost = gpuWatch.failure(line);
                if (lost != null && vulkanLost == null) {
                    vulkanLost = lost;
                    note("vulkan: " + line.trim());
                }
            }
        }
        if (vulkanLost != null && !vulkanStopped && !asked && !guestHalted && !HostedRun.cleanExit(status)) {
            vulkanStopped = true;
            HostedDevice.setVulkanFailed(this, vulkanLost);
            note("vulkan: the engine ended after its GPU process failed (" + vulkanLost + "); the next start draws on the CPU");
        }
        final String vulkanEnd = vulkanStopped ? HostedGate.vulkanFailedText(sys, vulkanLost) : null;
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
        String exit = HostedRun.exitText(status, killed ? HostedPhantom.killText(Build.VERSION.SDK_INT, atStart, atKill, lowestAvailKb, sys) : null, sys.name);
        // the watch's own stop is told as that, whatever the exit status says (the TERM ends it cleanly or the KILL does not)
        // the engine met a live xnuhost although the app looked first (exit 2): not a crash, and said as that
        boolean inUse = HostedRun.inUseByAnother(status, HostedRun.lastLine(
                RunLogs.tail(new File(HostedRun.out(root), HostedRun.LOG), 600, StandardCharsets.UTF_8)));
        String how = outOfRoom >= 0 ? HostedData.stopText(outOfRoom, sys) : vulkanEnd != null ? vulkanEnd : inUse ? HostedLeftover.IN_USE
                : guestHalted ? GuestHalt.endText(halt, sys.name) : exit;
        setLastEnd(how);
        HostedPrefs.setLastRunMs(this, sys, SystemClock.elapsedRealtime() - t0);
        note("xnuhost " + pid + " ended after " + (SystemClock.elapsedRealtime() - t0) / 1000 + " s: " + how
                + (outOfRoom >= 0 || vulkanEnd != null ? " (" + exit + ")" : "") + (asked ? " (the stop was asked for)" : ""));
        if (outOfRoom >= 0) {
            long had = outOfRoom;
            ui.post(() -> Toast.makeText(this, HostedData.stopToast(had, sys), Toast.LENGTH_LONG).show());
            tellOutOfRoom(HostedData.stopNotice(outOfRoom, sys));
        }
        if (vulkanEnd != null) {
            startError(vulkanEnd);
            ui.post(() -> Toast.makeText(this, vulkanEnd, Toast.LENGTH_LONG).show());
        } else if (inUse) {
            note("exit 2: " + HostedLeftover.IN_USE_MARK + ": no crash record");
            startError(HostedLeftover.IN_USE);
            ui.post(() -> Toast.makeText(this, HostedLeftover.IN_USE, Toast.LENGTH_LONG).show());
        } else if (!HostedRun.cleanExit(status) && !asked) {
            String text = how + lastLogLines(root);
            startError(text);
            ui.post(() -> Toast.makeText(this, text, Toast.LENGTH_LONG).show());
        }
        long ranMs = SystemClock.elapsedRealtime() - t0;
        // the works report's last figures first: a crash record written after them marks the run (WorksReport.crashed). Both are
        // every hosted system's
        if (sawReady && ranMs >= WorksRun.GOOD_ALIVE_S * 1000L) {
            keepWorks(readyS, (int) (ranMs / 1000), ramMiB, screen, thermalMax, lowestAvailKb);
        }
        // the record of an end nobody asked for, as the QEMU guests have it; before the service lets go, because the next start
        // moves xnuhost's log aside (HostedRun.prepare) and none can start before finishRun
        HostedCrash.End end = new HostedCrash.End();
        end.system = sys.name;
        end.word = sys.shortName;
        end.os = HostedCrash.osOf(sys);
        end.rawStatus = status;
        end.asked = asked && !vulkanStopped;   // the app's own stop after the GPU process failed is recorded like a crash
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
        end.draw = drawKind;
        end.addonSha8 = addonSha8;
        end.scan = scan;
        if (!inUse && !guestHalted) {
            Quiet.run(this, "hosted crash record", () -> CrashReport.captureHosted(this, end, new File(HostedRun.out(root), HostedRun.LOG),
                    HostedRun.engineFile(this).getPath(), appLogAt));
        }
        // the main process has ended; its factory and tasks go with it before the state is idle (they hold the Data store's lock)
        endTree();
        finishRun();
    }

    /** Keeps how the run draws and, for Metal, the short hash of the add-on that is beside the kernel (what the reports say). */
    private void noteDraw(boolean cpu, File root) {
        noteDraw(cpu ? HostedReportFacts.CPU : HostedReportFacts.METAL, root);
    }

    /** The same with the kind (HostedReportFacts.CPU, METAL or VULKAN). */
    private void noteDraw(String kind, File root) {
        drawKind = kind;
        File addon = new File(HostedRun.image(root), HostedAddon.ADDON);
        addonSha8 = HostedReportFacts.CPU.equals(kind) || !addon.isFile() ? "" : HostedReportFacts.short8(HostedRun.sha256(addon));
    }

    /** HostedReportFacts' texts for the run so far: the log is read up to its last whole line first. */
    private HostedReportFacts.Facts reportFacts() {
        HostedReportFacts.Scan s = scan;
        if (runLog != null) {
            s.read(runLog);
        }
        return HostedReportFacts.of(s, HostedDevice.gpuFamily(), HostedDevice.kernelRelease(), drawKind, addonSha8);
    }

    /** WorksReport.keepHosted with the limit's state at the start; a failure there costs the report only, never the run. */
    private void keepWorks(int readyS, int aliveS, int ramMiB, String screen, int thermalMax, long lowestAvailKb) {
        String limit = limitState.name();
        Quiet.run(this, "hosted works report", () -> WorksReport.keepHosted(this, system, readyS, aliveS, ramMiB, screen, thermalMax,
                lowestAvailKb < 0 ? -1 : lowestAvailKb / 1024, limit, reportFacts()));
    }

    /** The run is over, however it went: the state goes back to idle and the service lets go of its notification and wake lock. */
    private void finishRun() {
        childPid = 0;
        camera = false;
        AppExit.end(this, AppExit.HOSTED);
        // the .ipa inbox is no disk of a run any more (a start that failed after its sets were made included)
        if (!system.duo()) {
            Ipa27.runEnded(Ipa27.dir(HostedRun.root(this)));
        }
        HostedOverlay stopping;
        PowerManager.WakeLock held;
        int mine;
        synchronized (LOCK) {
            // (all of it is this run's: a start that comes after this block has its own id, wake lock and overlay)
            runThread = false;
            state = IDLE;
            stopping = overlay;
            overlay = null;
            held = wakeLock;
            wakeLock = null;
            mine = lastStart;
        }
        if (stopping != null) {
            stopping.stop();
        }
        if (held != null && held.isHeld()) {
            held.release();
        }
        // the notification goes with the service; when a newer start is on its way both stay, and are that start's
        stopSelfResult(mine);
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
    private void stopGuest(int startId) {
        boolean followed;
        synchronized (LOCK) {
            followed = runThread;
            if (followed) {
                state = STOPPING;
            }
        }
        new Thread(() -> {
            if (followed) {
                String r = HostedRun.stop(HostedRun.session(HostedRun.root(this, system)), PROC, HostedRun.STOP_GRACE_MS);
                note("stop: " + r);
                return;
            }
            HostedLeftover.Host host = host(this);
            List<HostedLeftover.Entry> found = host.list();
            if (found.isEmpty()) {
                stopSelfResult(startId);                       // nothing runs: the service and its notification go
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
        if (pid > 0 && HostedRun.livePid(HostedRun.session(HostedRun.root(this, system)), PROC) == pid) {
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
        // every system's own session: the run's system first, then the others (a leftover may be any system's xnuhost)
        final List<File> sessions = new java.util.ArrayList<>();
        sessions.add(HostedRun.session(HostedRun.root(c, system())));
        for (HostedSystem s : HostedSystem.ALL) {
            if (s != system()) {
                sessions.add(HostedRun.session(HostedRun.root(c, s)));
            }
        }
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
                // the first session whose pid file names a live xnuhost; else the run's system's file, as before
                for (File session : sessions) {
                    int pid = HostedRun.livePid(session, PROC);
                    if (pid != 0) {
                        return pid;
                    }
                }
                return HostedRun.pidFile(sessions.get(0));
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
