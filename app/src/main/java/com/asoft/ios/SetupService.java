package com.asoft.ios;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Installs the image set of a hosted system (iOS 27 or macOS, PhoneSetupHosted) from Apple in the foreground, one at a time,
 * with a notification that says how far it
 * is and Pause / Cancel on it. Its state is static: the setup screen reads it twice a
 * second. Pause keeps everything done so far: the download stops at once (finished chunks stay), a
 * helper VM step finishes first (it cannot be resumed half way). Cancel deletes what was made.
 */
public class SetupService extends Service {
    private static final String CHANNEL = "setup";
    private static final int NOTE = 3;

    /** What the screens show; written by the setup thread. */
    static final class State {
        volatile String step = "";              // PhoneSetupHosted.STEPS (with the system's id), "done" at the end, "" before a run
        volatile int pct = -1;
        volatile String text = "";
        volatile String error;                  // why it stopped, in plain words; null while it runs or when done
        volatile String record;                 // the record of that stop (SetupRecord), for the screens' Share log; null without one
        volatile boolean running, paused, waitingForWifi, waitingForNetwork, finished, held;
        /** "Pause after this step" was asked on a step that cannot pause at once; the pause comes between that step and the next (PauseAfter). */
        volatile boolean pauseAfter;
        volatile String holdNote;               // while held for heat or battery: why, in plain words (HoldRule.Hold.note)
        volatile String slowNote;               // after the screen went off, while the helper VM may run on slow cores only (SlowCores.slowCoresNote)
        volatile String target = HOSTED27;     // "hosted27" or "hostedmac" (PhoneSetupHosted)
        /** With target "hosted27": the run is an update of a finished set (PhoneSetupHosted.update), not the setup that makes one. */
        volatile boolean update;
        volatile List<IpswFetch.Item> items = new ArrayList<>();
        volatile long received;
        volatile int connections;
        /** What is fetched comes from the IPSW file the user picked, not from the network. */
        volatile boolean fromFile;
        volatile String servers = "";
        volatile double mbps;                   // smoothed over the last seconds
        final List<String> log = new ArrayList<>();
    }

    /** The hosted setup's target, as State.target and the start intent's "what" say it; also its steps' group. */
    static final String HOSTED27 = "hosted27";
    /** macOS's setup: the system's id, as iOS 27's is (HostedSystem.MACOS.id). */
    static final String HOSTEDMAC = "hostedmac";

    /**
     * The hosted system a target ("hosted27", "hostedmac") names, null for null and anything else.
     */
    static HostedSystem hostedTarget(String target) {
        // (EVERY: a setup runs for a system the home screen does not list yet too)
        for (HostedSystem s : HostedSystem.ALL) {
            if (s.id.equals(target)) {
                return s;
            }
        }
        return null;
    }

    static final State state = new State();
    private static volatile boolean cancel, pause;
    private static volatile Thread worker;
    private static volatile SetupService instance;
    private PowerManager.WakeLock wakeLock, screenLock;
    private ConnectivityManager.NetworkCallback netCallback;
    private volatile boolean unmetered = true, online = true;

    /**
     * Keep the display on while a setup runs (a screen wake lock), even when the setup's screen is not the one
     * showing: Android moves the app to its slow cores when the screen sleeps. On by default; Settings turns it
     * off. It does not change the brightness. The setup screen's own FLAG_KEEP_SCREEN_ON stays as the fallback.
     */
    static boolean keepScreen(Context c) {
        return c.getSharedPreferences("setup", MODE_PRIVATE).getBoolean("keep-screen-on", true);
    }

    /** The setup page's small window (SmallWindow): leaving the page while a setup runs keeps it in picture-in-picture. On unless switched off. */
    static boolean smallWindow(Context c) {
        return c.getSharedPreferences("setup", MODE_PRIVATE).getBoolean("small-window", true);
    }

    static void setSmallWindow(Context c, boolean on) {
        c.getSharedPreferences("setup", MODE_PRIVATE).edit().putBoolean("small-window", on).apply();
    }

    static void setKeepScreen(Context c, boolean on) {
        c.getSharedPreferences("setup", MODE_PRIVATE).edit().putBoolean("keep-screen-on", on).apply();
        SetupService s = instance;
        if (s != null) {
            s.applyScreenLock();
        }
    }

    /** Acquires or releases the screen wake lock to match the switch and whether a setup runs. */
    private synchronized void applyScreenLock() {
        boolean on = state.running && keepScreen(this);
        if (on && screenLock == null) {
            try {
                screenLock = getSystemService(PowerManager.class)
                        .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "asoft:setup-screen");
                screenLock.setReferenceCounted(false);
                screenLock.acquire();
            } catch (RuntimeException e) {
                AppLog.note(this, "keep screen on during the setup: " + e);
                screenLock = null;
            }
        } else if (!on && screenLock != null) {
            try {
                if (screenLock.isHeld()) {
                    screenLock.release();
                }
            } catch (RuntimeException ignored) {
                // already gone
            }
            screenLock = null;
        }
    }

    /**
     * The setups' wait for heat (HoldRule): a running setup pauses while Android reports the phone's heat as severe
     * or worse. On by default; Settings turns it off, for a phone that reports severe while it is barely warm, and
     * then nothing pauses a setup for heat, critical included (HoldRule.seen). Read at every look of a rule, so a
     * change takes effect in a running setup.
     */
    static boolean heatWait(Context c) {
        return c.getSharedPreferences("setup", MODE_PRIVATE).getBoolean("wait-when-hot", true);
    }

    static void setHeatWait(Context c, boolean on) {
        c.getSharedPreferences("setup", MODE_PRIVATE).edit().putBoolean("wait-when-hot", on).apply();
        AppLog.note(c, "settings: pause setup when hot: " + (on ? "on" : "off"));
    }

    static boolean wifiOnly(Context c) {
        return c.getSharedPreferences("setup", MODE_PRIVATE).getBoolean("wifi-only", true);
    }

    static void setWifiOnly(Context c, boolean on) {
        c.getSharedPreferences("setup", MODE_PRIVATE).edit().putBoolean("wifi-only", on).apply();
    }

    /** iOS 27's image set (PhoneSetupHosted), from Apple on this phone, for the hosted XNU mode (a build that carries its engine). */
    static void startHosted(Context c) {
        startHosted(c, HostedSystem.IOS27);
    }

    /** @system's image set (macOS's too): the same service, one setup at a time. */
    static void startHosted(Context c, HostedSystem system) {
        c.startForegroundService(new Intent(c, SetupService.class).setAction("start").putExtra("what", system.id));
    }

    /**
     * An update of iOS 27's finished image set to this build's kernel and seed (PhoneSetupHosted.update): the same service, lock
     * and notification as its setup, and nothing of the set is written until the new files are all made.
     */
    static void startHostedUpdate(Context c) {
        startHostedUpdate(c, HostedSystem.IOS27);
    }

    static void startHostedUpdate(Context c, HostedSystem system) {
        c.startForegroundService(new Intent(c, SetupService.class).setAction("start").putExtra("what", system.id).putExtra("update", true));
    }

    /** The hosted setup's service runs (or last ran) an update of a finished set. */
    static boolean hostedUpdate() {
        return state.update && hostedTarget(state.target) != null;
    }

    /** The title for the run the state names: an update of a hosted system has its own. */
    static String title(State s, boolean done) {
        HostedSystem h = hostedTarget(s.target);
        return s.update && h != null ? HostedUpdate.title(h, done) : title(s.target, done);
    }

    /** The notification's title for a run of @target ("hosted27" or "hostedmac"; iOS 27's for anything else), running or @done. */
    static String title(String target, boolean done) {
        HostedSystem h = hostedTarget(target);
        return HostedSetupWords.title(h != null ? h : HostedSystem.IOS27, done);
    }

    /**
     * The step stops at once for a Pause: a download (Apple's files, our kit), which goes on from its finished chunks. No other
     * step is interrupted halfway: the decrypt (a UDIF conversion starts over), the hash lists, the check, the kit's jobs of the
     * native setup tool (seed, kernel) and the manifest run to their end. A Pause on one of them is a request that takes effect
     * when the step has ended (PauseAfter).
     */
    static boolean pausable(String step) {
        if (hostedStep(step) != null) {
            return step.endsWith(":fetch") || isHostedKit(step);
        }
        return step.isEmpty();
    }

    /** The system whose setup has a step with this id ("hosted27:fetch", "hostedmac:seed"), null for another setup's step. */
    static HostedSystem hostedStep(String step) {
        int i = step.indexOf(':');
        return i < 0 ? null : hostedTarget(step.substring(0, i));
    }

    /** The hosted setup's kit step ("hosted27:kit"): a small download of ours, not Apple's. */
    private static boolean isHostedKit(String step) {
        return hostedStep(step) != null && step.endsWith(":kit");
    }

    static void pause(Context c) {
        c.startService(new Intent(c, SetupService.class).setAction("pause"));
    }

    /**
     * "Pause after this step", for a step that cannot pause at once: the step runs on untouched, and the setup pauses
     * when it has ended, before the next one starts (PauseAfter). Resume then goes on with the next step.
     */
    static void pauseAfter(Context c) {
        c.startService(new Intent(c, SetupService.class).setAction("pause-after"));
    }

    /** Takes that request back: the setup goes on through the step's end. */
    static void dropPauseAfter(Context c) {
        c.startService(new Intent(c, SetupService.class).setAction("pause-after-drop"));
    }

    /** Cancel of whatever the service ran last (State.target): for the running service, which knows its own target. */
    static void cancel(Context c) {
        c.startService(new Intent(c, SetupService.class).setAction("cancel"));
    }

    /**
     * Cancel of @target's setup ("hosted27" or "hostedmac"). The service's state says which target ran last, and a
     * fresh process says "hosted27": a Cancel of a stopped run (nothing in the service) names its target, so that it
     * deletes that setup's work and not another's (SetupCancel).
     */
    static void cancel(Context c, String target) {
        c.startService(new Intent(c, SetupService.class).setAction("cancel").putExtra("what", target));
    }

    static boolean busy() {
        return worker != null;
    }

    /**
     * A system that a finished run of @target ("hosted27" or "hostedmac") set up was removed (the
     * hosted screen's Remove): the setup screens stop saying it is set up, and so does the notification the run left.
     */
    static void forget(Context c, String target) {
        if (worker != null || !target.equals(state.target) || !(state.finished || state.error != null || state.record != null)) {
            return;
        }
        state.finished = false;
        state.error = null;
        state.record = null;
        state.step = "";
        state.pct = -1;
        state.text = "";
        state.items = new ArrayList<>();
        c.getSystemService(NotificationManager.class).cancel(NOTE);
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    private Notification note(String text, int pct) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.setup_service_channel_name),
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, SetupActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        // the slow-cores note goes after the text, unless a hold note is the text (heat or battery keeps priority); the big
        // text style shows all of it when the notification is expanded
        String slow = state.slowNote;
        String shown = worker != null && slow != null && !(state.held && state.holdNote != null) ? text + "\n" + slow : text;
        shown = PauseAfter.noteText(shown, worker != null && state.pauseAfter, state.paused || pause);
        Notification.Builder n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_asoft)
                .setContentTitle(title(state, state.finished))
                .setContentText(shown)
                .setStyle(new Notification.BigTextStyle().bigText(shown))
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(worker != null);
        if (worker != null) {
            if (pct >= 0) {
                n.setProgress(100, pct, false);
            } else {
                n.setProgress(0, 0, true);
            }
            if (state.paused || pause || pausable(state.step)) {
                n.addAction(new Notification.Action.Builder(null,
                        getString(state.paused || pause ? R.string.setup_hosted_resume_button : R.string.setup_run_pause_button),
                        PendingIntent.getService(this, 1, new Intent(this, SetupService.class)
                                .setAction(state.paused || pause ? "start" : "pause"), PendingIntent.FLAG_IMMUTABLE)).build());
            } else {
                // a step that cannot stop halfway: the pause comes when it has ended (or the request is taken back)
                boolean asked = state.pauseAfter;
                n.addAction(new Notification.Action.Builder(null, PauseAfter.label(false, false, asked),
                        PendingIntent.getService(this, 3, new Intent(this, SetupService.class)
                                .setAction(asked ? "pause-after-drop" : "pause-after"), PendingIntent.FLAG_IMMUTABLE)).build());
            }
            n.addAction(new Notification.Action.Builder(null, getString(R.string.common_cancel),
                    // the page asks "Cancel the install?" first: a mis-tap here must not delete a whole setup. (Request code 2,
                    // not the content intent's 0, so that the two PendingIntents never merge.)
                    PendingIntent.getActivity(this, 2, new Intent(this, SetupActivity.class)
                            .setAction(SetupActivity.ACTION_ASK_CANCEL)
                            .putExtra(SetupActivity.EXTRA_CANCEL_TARGET, state.target)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
        }
        return n.build();
    }

    private static volatile long coresCheckedAt;

    /**
     * Looks at the phone while a setup runs: when the screen is off and the QEMU @pid of the current step may run on slow
     * cores only (Android gives an app the slow cores once the screen sleeps), the notification and the setup screens say
     * so, and the note stays until QEMU has a fast core again (also after the screen is on: it is read then). @pid 0 or less
     * (no QEMU) clears it. Changes state only
     * while a setup runs; never throws. Called from the loops that watch the setup's QEMU (Helper).
     */
    static void checkCores(Context c, int pid) {
        try {
            if (!state.running) {
                return;
            }
            long nowMs = android.os.SystemClock.elapsedRealtime();
            if (pid > 0 && nowMs - coresCheckedAt < 15_000) {
                return;         // the loops pass every 0.5 to 30 s: about every 15 s is often enough
            }
            coresCheckedAt = nowMs;
            boolean screenOn = true, slow = false;
            PowerManager pm = c.getSystemService(PowerManager.class);
            if (pm != null && pid > 0) {
                screenOn = pm.isInteractive();
                slow = SlowCores.onlySlowCores(NativeCpu.cpusOf(pid), SlowCores::readCapacity,
                        SlowCores.bestCapacity(SlowCores::readCapacity));
            }
            String note = SlowCores.slowCoresNote(state.slowNote, screenOn, slow);
            if (java.util.Objects.equals(note, state.slowNote)) {
                return;
            }
            state.slowNote = note;
            AppLog.note(c, "setup: screen off and QEMU on slow cores only: " + (note != null ? "told the user" : "cleared"));
            SetupService s = instance;
            if (s != null && worker != null) {
                String t = state.held && state.holdNote != null ? state.holdNote : state.text + (state.pct >= 0 ? " (" + state.pct + "%)" : "");
                s.post(t, state.pct);
            }
        } catch (RuntimeException e) {
            // a note about the cores must never stop a setup
        }
    }

    private void post(String text, int pct) {
        // a dead system_server must not stop the setup, which resumes anyway (issue 43)
        Quiet.run(this, "setup notification", () -> getSystemService(NotificationManager.class).notify(NOTE, note(text, pct)));
    }

    /**
     * The last start this service was given. Every stop names one (stopSelfResult): Android refuses it when a newer start is on
     * its way, where stopSelf() would end the service under that start and Android the app (HostedService.lastStart).
     */
    private int lastStart;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        instance = this;
        lastStart = startId;
        String a = intent == null || intent.getAction() == null ? "start" : intent.getAction();
        startForeground(NOTE, note(state.text.isEmpty() ? getString(R.string.ipa27_starting_status) : state.text, state.pct),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        if (worker == null && a.startsWith("pause")) {
            // the setup ended while this was on its way: nothing is left to pause, and the service does not stay for it
            stopForeground(state.finished || state.error != null ? STOP_FOREGROUND_DETACH : STOP_FOREGROUND_REMOVE);
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        switch (a) {
            case "pause":
                if (pausable(state.step)) {
                    pause = true;
                    state.pauseAfter = false;       // the Pause itself is the stronger of the two
                    AppLog.note(this, "setup: pause asked at " + state.step);
                    post(getString(R.string.setup_service_pausing_status, state.text), state.pct);
                } else if (PauseAfter.canRequest(worker != null, state.paused, pause, false)) {
                    // a step that is not interrupted (the notification or a late tap said Pause): it pauses when the step has ended
                    state.pauseAfter = true;
                    AppLog.note(this, "setup: pause asked at " + state.step + ", it takes effect when the step has ended");
                    post(state.text + (state.pct >= 0 ? " (" + state.pct + "%)" : ""), state.pct);
                }
                break;
            case "pause-after":
                if (PauseAfter.canRequest(worker != null, state.paused, pause, pausable(state.step))) {
                    state.pauseAfter = true;
                    AppLog.note(this, "setup: pause after " + state.step + " asked");
                    post(state.text + (state.pct >= 0 ? " (" + state.pct + "%)" : ""), state.pct);
                }
                break;
            case "pause-after-drop":
                if (state.pauseAfter) {
                    state.pauseAfter = false;
                    AppLog.note(this, "setup: pause after " + state.step + " taken back");
                    post(state.text + (state.pct >= 0 ? " (" + state.pct + "%)" : ""), state.pct);
                }
                break;
            case "cancel":
                cancel = true;
                pause = false;
                state.pauseAfter = false;
                if (worker == null) {
                    // (a Cancel that names its target, cancel(c, target), is for that setup, whatever the service ran last)
                    String target = SetupCancel.target(intent == null ? null : intent.getStringExtra("what"), state.target);
                    new Thread(() -> {
                        if (hostedTarget(target) != null && hostedUpdate()) {
                            PhoneSetupHosted.updateCancelled(this, hostedTarget(target));
                        }
                        cancelWork(this, target);
                        state.step = "";
                        state.items = new ArrayList<>();
                        stopSelfResult(startId);       // (the notification goes with the service)
                    }, "setup-cancel").start();
                }
                break;
            default:
                pause = false;
                if (worker == null) {
                    String what = intent == null ? null : intent.getStringExtra("what");
                    if (what != null) {
                        state.target = what;
                        // (a Resume from the notification names nothing and goes on with what ran: the setup, or the update)
                        state.update = hostedTarget(what) != null && intent.getBooleanExtra("update", false);
                    }
                    begin();
                }
                break;
        }
        return START_NOT_STICKY;
    }

    private void watchNetwork() {
        if (netCallback != null) {
            return;
        }
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        netCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network n) {
                online = true;
            }

            @Override
            public void onCapabilitiesChanged(Network n, NetworkCapabilities caps) {
                online = true;
                unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
            }

            @Override
            public void onLost(Network n) {
                online = false;
                unmetered = false;
            }
        };
        cm.registerDefaultNetworkCallback(netCallback);
        Network active = cm.getActiveNetwork();
        NetworkCapabilities caps = active == null ? null : cm.getNetworkCapabilities(active);
        online = caps != null;
        unmetered = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    }

    /**
     * Reads the real state, the way watchNetwork() does at its start: a callback that never came (the wait
     * would not end) is made up for. It only ever turns "offline" or "metered" into what the system reports now.
     */
    private void recheckNetwork() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Network active = cm.getActiveNetwork();
        NetworkCapabilities caps = active == null ? null : cm.getNetworkCapabilities(active);
        if (caps != null) {
            online = true;
            unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        }
    }

    /** Still downloading: nothing after the download needs the network. */
    private boolean downloadLeft() {
        HostedSystem hosted = hostedTarget(state.target);
        if (hosted == null) {
            return false;
        }
        return state.update ? PhoneSetupHosted.updateDownloadLeft(this, hosted) : PhoneSetupHosted.downloadLeft(this, hosted);
    }

    /** The download waits for Wi-Fi (or any unmetered network) when the user asked for it. */
    private boolean noWifi() {
        return wifiOnly(this) && online && !unmetered && downloadLeft();
    }

    /** No network at all: the download waits for one and goes on by itself (a lost signal, flight mode). */
    private boolean noNetwork() {
        return !online && downloadLeft();
    }

    /** When the step that runs now started: its failed helper runs since then go into its record (SetupRecord). */
    private volatile long stepSince;
    /** The running run's time per step, for the works report's setup line (WorksReport.setupDone at its end). */
    private volatile SetupTimes times = new SetupTimes(System.currentTimeMillis());

    /** "the iOS 27 setup": what runs, for the app's own end (AppExit). */
    private String setupName(String target) {
        HostedSystem h = hostedTarget(target);
        return HostedSetupWords.setupName(h != null ? h : HostedSystem.IOS27, state.update);
    }

    private void begin() {
        if (HostedService.running()) {
            state.error = getString(R.string.setup_hosted_refusal_running_error, HostedService.system().name);
            state.record = null;
            post(state.error, -1);
            stopSelfResult(lastStart);
            return;
        }
        cancel = false;
        state.pauseAfter = false;
        state.error = null;
        state.record = null;
        state.slowNote = null;
        state.finished = false;
        state.running = true;
        state.paused = false;
        watchNetwork();
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "asoft:setup");
            wakeLock.acquire();
        }
        applyScreenLock();
        IpswFetch[] current = new IpswFetch[1];
        final String target = state.target;
        final boolean update = hostedUpdate();
        final HostedSystem hosted = hostedTarget(target) != null ? hostedTarget(target) : HostedSystem.IOS27;
        worker = new Thread(() -> {
            long t0 = System.currentTimeMillis();
            // where this run's lines start in the app's log, for a record of its end
            long logAt = new File(AppFiles.runDir(this), "app.txt").length();
            stepSince = t0;
            times = new SetupTimes(t0);
            AppExit.begin(this, AppExit.SETUP, setupName(target) + " was running");
            AppLog.note(this, "setup: start (" + getFilesDir().getUsableSpace() / 1_000_000_000L + " GB free)");
            if (!heatWait(this)) {
                // (a report of this run must show why a hot phone was not held)
                AppLog.note(this, "setup: the wait for heat is switched off (Settings): this run does not pause for heat");
            }
            try {
                // what the wait below last told the log and the notification: "", "net" or "wifi"
                String waitShown = "";
                long netSince = 0, lastRecheck = System.currentTimeMillis();
                while (!cancel) {
                    // paused, or waiting for Wi-Fi: what is done stays done, the run goes on from it
                    while (!cancel && (pause || noWifi() || noNetwork())) {
                        long now = System.currentTimeMillis();
                        if (now - lastRecheck >= 60_000) {
                            // a missed callback must not keep the wait going for good
                            lastRecheck = now;
                            recheckNetwork();
                        }
                        if (pause && !state.paused) {
                            AppLog.note(this, "setup: paused at " + state.step);
                        }
                        state.paused = true;
                        state.waitingForWifi = !pause && noWifi();
                        state.waitingForNetwork = !pause && noNetwork();
                        String kind = state.waitingForNetwork ? "net" : state.waitingForWifi ? "wifi" : "";
                        if (!kind.equals(waitShown)) {
                            if ("net".equals(kind)) {
                                netSince = now;
                                AppLog.note(this, "setup: waiting for a network");
                            } else if ("net".equals(waitShown)) {
                                AppLog.note(this, "setup: the network is back after " + (now - netSince) / 60_000 + " min");
                            }
                            if (!kind.isEmpty()) {
                                // (the fetcher posts nothing while this loop waits; the same wording as the screens)
                                post(getString("net".equals(kind) ? R.string.setup_service_waiting_network_status
                                        : R.string.setup_hosted_waiting_wifi_status), state.pct);
                            }
                            waitShown = kind;
                        }
                        Thread.sleep(1000);
                    }
                    if ("net".equals(waitShown) && !cancel) {
                        AppLog.note(this, "setup: the network is back after " + (System.currentTimeMillis() - netSince) / 60_000 + " min");
                    }
                    if (!waitShown.isEmpty() && !cancel) {
                        post(state.text.isEmpty() ? getString(R.string.ipa27_starting_status) : state.text, state.pct);
                    }
                    waitShown = "";
                    state.paused = false;
                    state.waitingForWifi = false;
                    state.waitingForNetwork = false;
                    if (cancel) {
                        break;
                    }
                    stopWhy = null;
                    try {
                        long free = getFilesDir().getUsableSpace();
                        long need = update ? PhoneSetupHosted.updateNeedBytes(this, hosted) : PhoneSetupHosted.needBytes(this, hosted);
                        if (free < need) {
                            throw new IOException(OwnAnswer.noRoom(free, need));
                        }
                        // the helper VM gets every core, as Build-iOSDisk.ps1 gives it up to 8 (measured with 8)
                        if (update) {
                            PhoneSetupHosted.update(this, hosted, Math.min(8, Runtime.getRuntime().availableProcessors()), progress(), this::stopNow, current);
                        } else {
                            PhoneSetupHosted.run(this, hosted, Math.min(8, Runtime.getRuntime().availableProcessors()), progress(), this::stopNow, current);
                        }
                        state.finished = true;
                        state.step = "done";
                        state.text = title(state, true);
                        AppLog.note(this, "setup: done in " + (System.currentTimeMillis() - t0) / 1000 + " s");
                        // the home's "stopped at ..." line of an earlier try of this system is stale now: a finished update as well as a
                        // finished setup (a failed update writes the same kind of record, and its banner stayed after a later one worked)
                        int cleared = CrashReport.setupDone(this, hosted.name);
                        if (cleared > 0) {
                            AppLog.note(this, "setup: " + cleared + " earlier stopped-setup line(s) of " + hosted.name + " cleared");
                        }
                        times.finish(System.currentTimeMillis());
                        if (!update) {
                            // (an update is not a setup: its minute is not what the works report's setup line is for)
                            WorksReport.setupDone(this, target, times);
                        }
                        break;
                    } catch (IOException e) {
                        if (cancel) {
                            break;
                        }
                        String waitFor = stopWhy;
                        if (SetupStop.isOwnStop(e, waitFor)) {
                            // a Pause, or no Wi-Fi or network, that is over by now (A#155): not an error
                            AppLog.note(this, "setup: " + state.step + " stopped for " + waitFor + " (no error), going on");
                            continue;
                        }
                        if (pause || noWifi() || noNetwork()) {
                            continue;       // the loop above waits; the next run goes on where this one stopped
                        }
                        state.error = plain(this, e);
                        AppLog.note(this, "setup stopped: " + e);
                        // too little room is its own answer: the message alone, no log to share or report
                        state.record = OwnAnswer.is(state.error) ? null
                                : SetupRecord.write(this, target, state.step, state.pct, state.text, e, state.error, logAt, stepSince, t0);
                        break;
                    } catch (RuntimeException e) {
                        // a bug of the app's: the setup stops with it, the app stays (a Resume tries again)
                        state.error = getString(R.string.setup_service_app_error, e);
                        AppLog.note(this, "setup stopped: " + e);
                        state.record = SetupRecord.write(this, target, state.step, state.pct, state.text, e, state.error, logAt, stepSince, t0);
                        break;
                    }
                }
                if (cancel) {
                    if (update) {
                        PhoneSetupHosted.updateCancelled(this, hosted);
                    }
                    cancelWork(this, target);
                    state.step = "";
                    state.items = new ArrayList<>();
                    state.text = getString(R.string.setup_service_cancelled_status);
                    AppLog.note(this, "setup: cancelled");
                }
            } catch (InterruptedException e) {
                state.error = getString(R.string.setup_service_stopped_status);
            } finally {
                state.running = false;
                state.pauseAfter = false;
                state.paused = false;
                state.held = false;
                state.holdNote = null;
                state.slowNote = null;
                        AppExit.end(this, AppExit.SETUP);
                final String doneNote = !state.finished ? null
                        : update ? HostedUpdate.doneText(hosted, new RootedPrefs(this).grantedBefore()) : hostedDoneNote(this, hosted);
                // on the main thread, where the starts come in: none of them falls between the worker's end and the service's stop
                new Handler(Looper.getMainLooper()).post(() -> {
                    worker = null;
                    if (doneNote != null) {
                        post(doneNote, 100);
                        Quiet.run(this, "stopForeground", () -> stopForeground(STOP_FOREGROUND_DETACH));
                    } else if (state.error != null) {
                        post(getString(R.string.setup_service_stopped_error, state.error), -1);
                        Quiet.run(this, "stopForeground", () -> stopForeground(STOP_FOREGROUND_DETACH));
                    } else {
                        Quiet.run(this, "stopForeground", () -> stopForeground(STOP_FOREGROUND_REMOVE));
                    }
                    Quiet.run(this, "stopSelf", () -> stopSelfResult(lastStart));
                });
            }
        }, "setup");
        worker.start();
    }

    /**
     * The fetcher and the helper ask this between pieces of work. A download stops for Pause or for
     * want of Wi-Fi; a helper VM step only for Cancel (it would have to start over).
     */
    private boolean stopNow() {
        String step = state.step;
        boolean downloading = step.endsWith(":fetch") || isHostedKit(step);
        // a decrypt stops at its next cluster for Pause (it goes on from there); a helper job is held instead
        String why = SetupStop.reason(cancel, downloading, step.endsWith(":decrypt"), pause,
                downloading && noWifi(), downloading && noNetwork());
        if (why != null && !SetupStop.CANCEL.equals(why)) {
            stopWhy = why;      // the worker's catch tells this wait from an error (SetupStop.isOwnStop)
        }
        return why != null;
    }

    /** What the last stopNow() that said stop gave as a wait reason (not a Cancel): reset before each run of the steps. */
    private volatile String stopWhy;

    /**
     * A step that waits for the phone's heat or battery by itself (a decrypt, SetupProgress.hold) shows it as the
     * held helper VM does (Helper.hold): @note into the state the screens read, null clears it. Returns what the
     * notification says: the note, or the step's own text again.
     */
    static String holdText(State s, String note) {
        s.holdNote = note;
        s.held = note != null;
        return note != null ? note : s.text + (s.pct >= 0 ? " (" + s.pct + "%)" : "");
    }

    private SetupProgress progress() {
        return new SetupProgress() {
            long lastPost, lastBytes, lastMs;

            String loggedStep = "";
            int loggedPct = -100;
            /** The step of the last call, null before the first. */
            String stepWas;

            @Override
            public void step(String step, int pct, String text) {
                // the app's log keeps where the run is: each step's start, then every 10 % (adb reads it)
                if (!step.equals(stepWas)) {
                    // (the run's first step counts from the run's start: begin() set that)
                    if (stepWas != null) {
                        stepSince = System.currentTimeMillis();
                    }
                    stepWas = step;
                    String label = SetupRecord.label(state.target, step);
                    AppExit.detail(SetupService.this, AppExit.SETUP, label);
                    times.step(label, System.currentTimeMillis());
                }
                if (!step.equals(loggedStep) || (pct >= 0 && pct >= loggedPct + 10)) {
                    loggedStep = step;
                    loggedPct = pct;
                    AppLog.note(SetupService.this, "setup: " + step + (pct >= 0 ? " " + pct + "%" : "") + ": " + text
                            + ("ipsw".equals(step) || step.endsWith(":fetch") ? String.format(Locale.ROOT, " (%.1f MB/s, %d connections)", state.mbps, state.connections) : ""));
                }
                state.step = step;
                state.pct = pct;
                state.text = text;
                long now = System.currentTimeMillis();
                if (now - lastPost > 2000) {
                    lastPost = now;
                    post(text + (pct >= 0 ? " (" + pct + "%)" : ""), pct);
                }
            }

            @Override
            public void fetch(List<IpswFetch.Item> items, IpswFetch f) {
                state.items = items;
                state.received = f.received.get();
                state.connections = f.active.get();
                state.fromFile = f.fromFile();
                CdnEdges cdn = f.cdn();
                state.servers = cdn == null ? "" : cdn.summary();
                long now = System.currentTimeMillis();
                if (now - lastMs >= 2000) {
                    double s = (now - lastMs) / 1e3;
                    double rate = lastMs == 0 ? 0 : (state.received - lastBytes) / 1e6 / s;
                    state.mbps = state.mbps <= 0 ? rate : 0.7 * state.mbps + 0.3 * rate;
                    lastMs = now;
                    lastBytes = state.received;
                }
                long done = 0, total = 0;
                for (IpswFetch.Item it : items) {
                    done += it.done.get();
                    total += it.total;
                }
                step(state.step, total > 0 ? (int) (done * 100 / total) : -1,
                        getString(state.fromFile ? R.string.setup_service_reading_file_status : R.string.setup_service_downloading_status,
                                String.format(Locale.ROOT, "%.1f", done / 1e9), String.format(Locale.ROOT, "%.1f", total / 1e9)));
            }

            @Override
            public void hold(String note) {
                post(holdText(state, note), state.pct);
            }

            @Override
            public void between() throws IOException {
                // the step before has ended and the next has not begun: a pending "Pause after this step" pauses here, the
                // same pause a Pause gives (the worker waits in its pause loop, Resume goes on with the next step)
                // (a Pause that was asked while a step ran that does not stop halfway is the same request)
                if (!PauseAfter.takesEffect(state.pauseAfter || pause, cancel)) {
                    return;
                }
                state.pauseAfter = false;
                pause = true;
                stopWhy = SetupStop.PAUSE;
                AppLog.note(SetupService.this, "setup: paused after " + state.step);
                throw new IOException("stopped");
            }

            int logged;

            @Override
            public void log(String line) {
                // the lines that say how a run went into the app's log too: where a download resumed, which
                // servers answered; retries only a few (a slow evening makes hundreds)
                boolean keep = line.contains("chunks to fetch") || line.startsWith("CDN servers") || line.startsWith("IPSW dropped")
                        || (line.contains("retry") && logged++ < 20);
                if (keep) {
                    AppLog.note(SetupService.this, "setup: " + line);
                }
                synchronized (state.log) {
                    state.log.add(line);
                    if (state.log.size() > 200) {
                        state.log.remove(0);
                    }
                }
            }
        };
    }

    /** What a Cancel deletes for @target's setup: its own work (PhoneSetupHosted.cancel). A target that is no hosted one deletes nothing. */
    private static void cancelWork(Context c, String target) {
        if (hostedTarget(target) != null) {
            PhoneSetupHosted.cancel(c, hostedTarget(target));
        }
    }

    /**
     * The notification at the end of the hosted setup: it says the set can be started only when it is complete (its
     * manifest is there); with the four steps alone the Data seed and the kernel are still missing (HostedSetupText).
     */
    private static String hostedDoneNote(Context c, HostedSystem system) {
        boolean ok;
        try {
            ok = HostedImage.check(HostedRun.image(PhoneSetupHosted.root(c, system)), system).ok;
        } catch (RuntimeException e) {
            ok = false;
        }
        return HostedSetupText.notification(system, ok);
    }

    /** An exception as the user should read it. */
    static String plain(Context c, IOException e) {
        String m = String.valueOf(e.getMessage());
        if (e instanceof java.net.UnknownHostException) {
            // not always "offline": A#262/A#263 were online while updates.cdn-apple.com did not resolve for 5 min
            // (a Private DNS, VPN or ad blocker that drops Apple's CDN names reads the same)
            java.util.regex.Matcher h = java.util.regex.Pattern.compile("\"([^\"]+)\"").matcher(m);
            String host = h.find() ? h.group(1) : c.getString(R.string.setup_service_apple_server_fallback);
            return c.getString(R.string.setup_service_dns_error, host);
        }
        if (e instanceof java.net.SocketTimeoutException || m.contains("timed out") || m.contains("connection ended")
                || m.contains("closed the connection")) {
            return c.getString(R.string.setup_service_timeout_error);
        }
        if (e instanceof IpswFetch.HttpError) {
            int code = ((IpswFetch.HttpError) e).code;
            return code == 404 || code == 410 ? c.getString(R.string.setup_service_http_gone_error)
                    : c.getString(R.string.setup_service_http_refused_error, code);
        }
        if (m.contains("ENOSPC") || m.contains("No space left")) {
            return c.getString(R.string.setup_service_disk_full_error);
        }
        if (m.contains("damaged in transfer")) {
            return c.getString(R.string.setup_service_damaged_error);
        }
        return m;
    }

    @Override
    public void onDestroy() {
        if (netCallback != null) {
            getSystemService(ConnectivityManager.class).unregisterNetworkCallback(netCallback);
            netCallback = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        if (screenLock != null && screenLock.isHeld()) {
            screenLock.release();
        }
        screenLock = null;
        instance = null;
        super.onDestroy();
    }
}
