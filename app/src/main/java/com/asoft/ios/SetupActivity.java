package com.asoft.ios;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Set up: bring iOS 16 in from the PC (pc/Send-ToPhone.cmd makes ASoftware-iOS16.asoft and,
 * with the phone on USB, pushes it to this app's import folder), or from a file picked here.
 */
public class SetupActivity extends Activity {
    /** The hosted setup's kernel file and its hash list (SetupHostedScreen.takePicked). */
    static final int PICK_KERNEL = 2, PICK_KERNEL_HASHES = 3;
    /** The same two for macOS's section (SetupHostedScreen.pickKernel says which it asks). */
    static final int PICK_KERNEL_MAC = 4, PICK_KERNEL_HASHES_MAC = 5;
    /** watchOS's and iOS 16's file pickers (the other import is 1). */
    static final int PICK_KERNEL_WATCH = 6, PICK_KERNEL_HASHES_WATCH = 7, PICK_KERNEL_16 = 8, PICK_KERNEL_HASHES_16 = 9;
    /** iOS 7's file pickers: its kernel and hash list, and Apple's IPSW file. */
    static final int PICK_KERNEL_7 = 10, PICK_KERNEL_HASHES_7 = 11, PICK_IPSW_7 = 12;
    /** The iPhone Duo's. */
    static final int PICK_KERNEL_DUO = 13, PICK_KERNEL_HASHES_DUO = 14;

    /** visionOS's. */
    static final int PICK_KERNEL_VISION = 15, PICK_KERNEL_HASHES_VISION = 16;

    /** The request code of the kernel file picker of @system (the kernel, or its hash list). */
    static int pickCode(HostedSystem system, boolean hashes) {
        if (system.duo()) {
            return hashes ? PICK_KERNEL_HASHES_DUO : PICK_KERNEL_DUO;
        }
        if (system.vision()) {
            return hashes ? PICK_KERNEL_HASHES_VISION : PICK_KERNEL_VISION;
        }
        if (system.watch()) {
            return hashes ? PICK_KERNEL_HASHES_WATCH : PICK_KERNEL_WATCH;
        }
        if (system.ios7()) {
            return hashes ? PICK_KERNEL_HASHES_7 : PICK_KERNEL_7;
        }
        if (system.ios16()) {
            return hashes ? PICK_KERNEL_HASHES_16 : PICK_KERNEL_16;
        }
        if (system.ios7()) {
            return hashes ? PICK_KERNEL_HASHES_7 : PICK_KERNEL_7;
        }
        return system.ios27() ? hashes ? PICK_KERNEL_HASHES : PICK_KERNEL : hashes ? PICK_KERNEL_HASHES_MAC : PICK_KERNEL_MAC;
    }

    private LinearLayout box;
    /** iOS 27's section (a build that carries its engine, HostedDevice.panelShown), null elsewhere. */
    private SetupHostedScreen hosted;
    /** macOS's section, under iOS 27's (same rule). */
    private SetupHostedScreen hostedMac, hostedWatch, hosted16, hostedDuo, hostedVision;
    /** iOS 7's section, under iOS 16's (only in a build that carries its plan). */
    private SetupHostedScreen hosted7;

    /** The hosted setup screen of a setup target: the run page's buttons go to the screen of the setup that runs. */
    private SetupHostedScreen screenOf(String target) {
        if (SetupService.HOSTEDMAC.equals(target)) {
            return hostedMac;
        }
        if (HostedSystem.WATCHOS.id.equals(target)) {
            return hostedWatch;
        }
        if (HostedSystem.IOS16.id.equals(target)) {
            return hosted16;
        }
        if (HostedSystem.IOS7.id.equals(target)) {
            return hosted7;
        }
        if (HostedSystem.DUO.id.equals(target)) {
            return hostedDuo;
        }
        if (HostedSystem.VISIONOS.id.equals(target)) {
            return hostedVision;
        }
        return hosted;
    }
    /** The ring page (SetupRunPage) while a setup is active, and the container of the sections it puts away. */
    private SetupRunPage runPage;
    private LinearLayout sections;
    /** "iOS 26 is set up" with its one action, home: shown when a setup (or an import) has finished. */
    private LinearLayout doneBanner;
    private TextView doneText;
    /** Set when the device is no ARM phone (HostArch): the page shows only its message. */
    private boolean notArm;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable follow = new Runnable() {
        @Override
        public void run() {
            showDone();
            updateRun();
            pollSmallWindow();
            if (small) {
                showSmall();
                closeSmallWhenDone();
            }
            ui.postDelayed(this, 700);
        }
    };
    /**
     * The page's small window (picture-in-picture, SmallWindow): left while a setup or an import runs, the page stays on
     * the display as a small card that says how far it is, so Android keeps the setup on all the cores. The page itself
     * is hidden in it; the card is three lines.
     */
    private ScrollView scroll;
    private LinearLayout smallBox;
    private TextView smallTitle, smallDetail;
    private ProgressBar smallBar;
    private boolean small, pipHasIt, pipSent, pipWant;
    /** The card's shape: a wide one, three short lines. */
    private static final int SMALL_W = 16, SMALL_H = 9;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        DevNight.apply(this);
        if (HostArch.notArm(android.os.Build.SUPPORTED_ABIS)) {
            // an Android emulator on a PC: stop before any helper job (issue #574); nothing else of the page is built
            notArm = true;
            LinearLayout msg = new LinearLayout(this);
            msg.setOrientation(LinearLayout.VERTICAL);
            msg.setBackgroundColor(Color.BLACK);
            msg.setPadding(Ui.dp(this, 16), Ui.dp(this, 40), Ui.dp(this, 16), Ui.dp(this, 16));
            Ui.text(this, msg, getString(R.string.setup_not_arm_title), 20, Color.WHITE);
            Ui.text(this, msg, HostArch.MESSAGE, 15, Color.WHITE).setPadding(0, Ui.dp(this, 12), 0, 0);
            setContentView(msg);
            return;
        }
        scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.BLACK);
        scroll.setFitsSystemWindows(true);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 32));
        scroll.addView(box);
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.addView(scroll, new android.widget.FrameLayout.LayoutParams(-1, -1));
        root.addView(smallCard(), new android.widget.FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        pipHasIt = getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE);
        show();
        if (state == null) {
            askCancelFromNotification();
        }
        // the home screen's "Set up iOS 26 or watchOS" (and iOS 27's panel): open at that part, not at iOS 16's. The parts
        // above it change size after the first layout, so it follows that part's place for 3 s, until the first touch
        boolean toHosted = getIntent().getBooleanExtra(EXTRA_HOSTED, false), toMac = getIntent().getBooleanExtra(EXTRA_HOSTEDMAC, false);
        boolean toWatch = getIntent().getBooleanExtra(EXTRA_HOSTEDWATCH, false), to16 = getIntent().getBooleanExtra(EXTRA_HOSTED16, false);
        boolean to7 = getIntent().getBooleanExtra(EXTRA_HOSTED7, false);
        boolean toDuo = getIntent().getBooleanExtra(EXTRA_HOSTEDDUO, false);
        boolean toVision = getIntent().getBooleanExtra(EXTRA_HOSTEDVISION, false);
        if (state == null && (toHosted || toMac || toWatch || to16 || to7 || toDuo || toVision)) {
            long until = android.os.SystemClock.uptimeMillis() + 3000;
            boolean[] touched = {false};
            scroll.setOnTouchListener((v, e) -> {
                touched[0] = true;
                return false;
            });
            scroll.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                @Override
                public void onGlobalLayout() {
                    if (touched[0] || android.os.SystemClock.uptimeMillis() > until) {
                        scroll.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        return;
                    }
                    // (the section sits inside a column: its place in the page is the sum up to the page)
                    int y = 0;
                    View target = toMac && hostedMac != null ? hostedMac.section() : toWatch && hostedWatch != null ? hostedWatch.section()
                            : to16 && hosted16 != null ? hosted16.section() : to7 && hosted7 != null ? hosted7.section() : toDuo && hostedDuo != null ? hostedDuo.section() : toVision && hostedVision != null ? hostedVision.section() : toHosted && hosted != null ? hosted.section() : null;
                    for (View v = target; v != null && v != box && v.getParent() instanceof View; v = (View) v.getParent()) {
                        y += v.getTop();
                    }
                    scroll.scrollTo(0, Math.max(0, y - 24));
                }
            });
        }
    }

    /** Intent extra: open at iOS 27 (the hosted mode's section, where it is shown). */
    static final String EXTRA_HOSTED = "hosted27";
    /** Intent extra: open at macOS (its section, where it is shown). */
    static final String EXTRA_HOSTEDMAC = "hostedmac";
    /** Intent extras: open at watchOS, or at iOS 16. */
    static final String EXTRA_HOSTEDWATCH = "hostedwatch", EXTRA_HOSTED16 = "hosted16";
    /** Intent extra: open at iOS 7. */
    static final String EXTRA_HOSTED7 = "hosted7";
    /** Intent extra: open at the iPhone Duo. */
    static final String EXTRA_HOSTEDDUO = "hostedduo";
    /** Intent extra: open at visionOS. */
    static final String EXTRA_HOSTEDVISION = "hostedvision";

    /** The intent that opens this page at @system's section (EXTRA_HOSTED for iOS 27, as it was). */
    static Intent openAt(Context c, HostedSystem system) {
        return new Intent(c, SetupActivity.class).putExtra(system.ios27() ? EXTRA_HOSTED : system.watch() ? EXTRA_HOSTEDWATCH
                : system.ios16() ? EXTRA_HOSTED16 : system.ios7() ? EXTRA_HOSTED7 : system.duo() ? EXTRA_HOSTEDDUO : system.vision() ? EXTRA_HOSTEDVISION : EXTRA_HOSTEDMAC, true);
    }
    /** Intent action of the setup notification's Cancel: this page asks the question first, as its own Cancel does. */
    static final String ACTION_ASK_CANCEL = "com.asoft.ios.ASK_CANCEL";
    /** Intent extra with it: which setup the notification belongs to (SetupCancel.HOSTED27 or HOSTEDMAC). */
    static final String EXTRA_CANCEL_TARGET = "cancel-target";

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (notArm) {
            return;
        }
        setIntent(intent);
        askCancelFromNotification();
    }

    /**
     * The notification's Cancel opens this page, which asks "Cancel the install?" through the screen of that setup (the
     * dialog of the screen is the one the in-page Cancel shows). The action is taken off the intent afterwards, so that a
     * rotation or a recreate does not ask again. A Cancel never deletes without the question.
     */
    private void askCancelFromNotification() {
        Intent in = getIntent();
        if (in == null || !ACTION_ASK_CANCEL.equals(in.getAction())) {
            return;
        }
        String target = SetupCancel.askTarget(in.getStringExtra(EXTRA_CANCEL_TARGET), SetupService.state.target);
        in.setAction(null);
        in.removeExtra(EXTRA_CANCEL_TARGET);
        // after the page's first layout, so that the dialog opens over the page that is visible
        ui.post(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            // each setup asks its own question; a target of neither asks nothing
            if (SetupCancel.HOSTED27.equals(target) && hosted != null) {
                hosted.askCancel();
            } else if (SetupCancel.HOSTEDMAC.equals(target) && hostedMac != null) {
                hostedMac.askCancel();
            } else if (HostedSystem.WATCHOS.id.equals(target) && hostedWatch != null) {
                hostedWatch.askCancel();
            } else if (HostedSystem.IOS16.id.equals(target) && hosted16 != null) {
                hosted16.askCancel();
            } else if (HostedSystem.IOS7.id.equals(target) && hosted7 != null) {
                hosted7.askCancel();
            } else if (HostedSystem.DUO.id.equals(target) && hostedDuo != null) {
                hostedDuo.askCancel();
            } else if (HostedSystem.VISIONOS.id.equals(target) && hostedVision != null) {
                hostedVision.askCancel();
            }
            // (show() builds the screens before this runs: no screen means the page is gone, and nothing is cancelled)
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (notArm) {
            return;
        }
        show();
        // (back from the small window the follower still runs: one, not two)
        ui.removeCallbacks(follow);
        ui.post(follow);
    }

    @Override
    protected void onPause() {
        // the small window is a paused page that is still seen: its card is followed until onStop
        if (!isInPictureInPictureMode()) {
            ui.removeCallbacks(follow);
        }
        super.onPause();
    }

    /** The small window shown again (the phone woke): no onResume comes for it, so its card is followed from here. */
    @Override
    protected void onStart() {
        super.onStart();
        if (!notArm && isInPictureInPictureMode()) {
            ui.removeCallbacks(follow);
            ui.post(follow);
        }
    }

    @Override
    protected void onStop() {
        ui.removeCallbacks(follow);
        super.onStop();
    }

    // -- the small window

    private View smallCard() {
        smallBox = new LinearLayout(this);
        smallBox.setOrientation(LinearLayout.VERTICAL);
        smallBox.setGravity(Gravity.CENTER);
        smallBox.setBackgroundColor(Color.BLACK);
        smallBox.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        smallTitle = new TextView(this);
        smallTitle.setTextSize(10);
        smallTitle.setTextColor(Color.WHITE);
        smallTitle.setTypeface(Typeface.DEFAULT_BOLD);
        smallTitle.setGravity(Gravity.CENTER);
        smallBox.addView(smallTitle);
        smallBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        smallBar.setMax(100);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.topMargin = Ui.dp(this, 4);
        blp.bottomMargin = Ui.dp(this, 4);
        smallBox.addView(smallBar, blp);
        smallDetail = new TextView(this);
        smallDetail.setTextSize(9);
        smallDetail.setTextColor(Ui.DIM);
        smallDetail.setGravity(Gravity.CENTER);
        smallDetail.setMaxLines(2);
        smallBox.addView(smallDetail);
        smallBox.setVisibility(View.GONE);
        return smallBox;
    }

    /** A setup runs in its service. */
    private boolean somethingRuns() {
        return SetupService.state.running;
    }

    private boolean smallWindowWanted() {
        return SmallWindow.wanted(SetupService.smallWindow(this), pipHasIt, somethingRuns());
    }

    private android.app.PictureInPictureParams smallWindowParams(boolean want) {
        android.app.PictureInPictureParams.Builder b = new android.app.PictureInPictureParams.Builder()
                .setAspectRatio(new android.util.Rational(SMALL_W, SMALL_H));
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            // Android 12 and later make the window themselves when the page is left
            b.setAutoEnterEnabled(want);
        }
        return b.build();
    }

    /** Tells Android whether to make the small window when the page is left; sent again only when that changed. */
    private void pollSmallWindow() {
        if (!pipHasIt || small) {
            return;
        }
        boolean want = smallWindowWanted();
        if (pipSent && want == pipWant) {
            return;
        }
        try {
            setPictureInPictureParams(smallWindowParams(want));
            pipSent = true;
            pipWant = want;
        } catch (RuntimeException e) {
            // Android takes no picture-in-picture for this page here: it is left as before
            pipHasIt = false;
            AppLog.note(this, "setup page: no small window on this phone: " + e);
        }
    }

    /** "step 3 of 12, 42%" of the setup that runs now, as the page's sections say it; null when there is none. */
    private String progressNow() {
        SetupService.State s = SetupService.state;
        if (SetupService.hostedTarget(s.target) != null) {
            return SetupState.runningHosted(this, SetupService.hostedTarget(s.target));
        }
        return null;
    }

    /** The card's three lines for the setup that runs (or just ended). */
    private void showSmall() {
        SetupService.State s = SetupService.state;
        int pct;
        {
            smallTitle.setText(SetupService.title(s, s.finished && !s.running && s.error == null));
            smallDetail.setText(SmallWindow.setupDetail(s.running, s.finished, s.error, s.paused, s.held, s.waitingForWifi,
                    s.waitingForNetwork, s.running ? progressNow() : null, s.pct));
            pct = s.pct;
        }
        boolean runs = somethingRuns();
        smallBar.setVisibility(runs ? View.VISIBLE : View.GONE);
        smallBar.setIndeterminate(runs && pct < 0);
        if (pct >= 0) {
            smallBar.setProgress(Math.min(100, pct));
        }
    }

    /** When (uptime ms) the card first showed a run that had ended well; 0 while one runs, or after a stop. */
    private long smallEndedAt;
    private static final long SMALL_DONE_MS = 10_000;

    /**
     * The card of a run that ended well goes by itself ten seconds later: nothing is left for the window to keep fast, and
     * the notification and the home screen say it is set up. A stop's card stays: its page says why.
     */
    private void closeSmallWhenDone() {
        if (somethingRuns() || SetupService.state.error != null) {
            smallEndedAt = 0;
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (smallEndedAt == 0) {
            smallEndedAt = now;
        } else if (now - smallEndedAt > SMALL_DONE_MS) {
            AppLog.note(this, "setup page: the small window closed after the run's end");
            finish();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inSmallWindow, android.content.res.Configuration newConfig) {
        super.onPictureInPictureModeChanged(inSmallWindow, newConfig);
        small = inSmallWindow;
        smallEndedAt = 0;
        scroll.setVisibility(inSmallWindow ? View.GONE : View.VISIBLE);
        smallBox.setVisibility(inSmallWindow ? View.VISIBLE : View.GONE);
        if (inSmallWindow) {
            showSmall();
            ui.removeCallbacks(follow);
            ui.post(follow);
        }
        AppLog.note(this, "setup page: " + (inSmallWindow ? "in the small window" : "back from the small window"));
    }

    /**
     * The home screen, from the arrow, the Back gesture and "Go to home". A running setup goes on in its service. When this
     * page is the first of its task (opened from the setup's notification after the app's task was gone), Back would leave
     * the app: the home screen is started first.
     */
    private void goHome() {
        if (isTaskRoot()) {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        }
        finish();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        goHome();
    }

    /**
     * Left by the Home button or the recents (not by a picker or Logs): with nothing running here, the page closes, so the
     * launcher icon lands on the home screen, which shows a running setup on its device. An import from a file runs in this page.
     * While a setup or an import runs the page stays instead, as its small window (unless that setting is off): Android 12
     * and later make the window themselves when they were told to in time, else the page asks for it here.
     */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (smallWindowWanted()) {
            if (isInPictureInPictureMode()) {
                return;
            }
            boolean armed = android.os.Build.VERSION.SDK_INT >= 31 && pipSent && pipWant;
            try {
                if (armed || enterPictureInPictureMode(smallWindowParams(true))) {
                    return;
                }
            } catch (RuntimeException e) {
                AppLog.note(this, "setup page: no small window: " + e);
            }
        }
        finish();
    }

    // -- the ring page

    /** "iOS 27", "iOS 16", "iOS 26", "watchOS" or "iOS 26 and watchOS": what the active setup makes. */
    private String runName(String target) {
        HostedSystem h = SetupService.hostedTarget(target);
        return (h != null ? h : HostedSystem.IOS27).name;
    }

    private SetupState.Plan runPlan(String target) {
        HostedSystem h = SetupService.hostedTarget(target);
        return SetupState.planHosted(this, h != null ? h : HostedSystem.IOS27, true);
    }

    /** The ring page shows while a setup runs, is paused or waits, or stopped with a reason; the sections go away behind it. */
    private void updateRun() {
        if (runPage == null || sections == null || false) {
            return;
        }
        // the ring page's "Use mobile data instead" turns the switch off too
        if (wifi != null && wifi.isChecked() != SetupService.wifiOnly(this)) {
            wifi.setChecked(SetupService.wifiOnly(this));
        }
        SetupService.State s = SetupService.state;
        boolean active = s.running || s.error != null && !s.finished;
        runPage.root.setVisibility(active ? View.VISIBLE : View.GONE);
        sections.setVisibility(active ? View.GONE : View.VISIBLE);
        if (!active) {
            return;
        }
        String target = s.target;
        SetupState.Plan plan = runPlan(target);
        SetupRun.Input in = new SetupRun.Input();
        in.name = runName(target);
        in.running = s.running;
        in.paused = s.paused;
        in.held = s.held;
        in.holdNote = s.holdNote;
        in.waitingForNetwork = s.waitingForNetwork;
        in.waitingForWifi = s.waitingForWifi;
        in.pauseAfter = s.pauseAfter;
        in.error = s.running ? null : s.error;
        in.text = s.text;
        in.pct = s.pct;
        in.buttonWord = PauseAfter.label(s.paused, SetupService.pausable(s.step), s.pauseAfter);
        if (plan != null && !plan.keys.isEmpty()) {
            in.n = SetupState.place(plan.keys, plan.done, plan.current);
            in.m = plan.keys.size();
        }
        boolean fetching = s.running && s.step.endsWith("fetch");
        long got = 0, size = 0;
        for (IpswFetch.Item it : s.running ? s.items : java.util.Collections.<IpswFetch.Item>emptyList()) {
            got += it.done.get();
            size += it.total;
        }
        if (fetching && size > 0) {
            in.got = got;
            in.size = size;
            in.mbps = s.mbps;
        }
        java.util.List<SetupRunPage.Row> rows = new java.util.ArrayList<>();
        String nowDetail = fetching && size > 0 ? SetupRun.gb(got) + " / " + SetupRun.gb(size) : s.pct >= 0 ? s.pct + "%" : "";
        HostedSystem rowsFor = SetupService.hostedTarget(target) != null ? SetupService.hostedTarget(target) : HostedSystem.IOS27;
        // the system's own steps and words (the watch's and iOS 16's are not iOS 27's)
        HostedSetupPlan stepPlan = null;
        try {
            stepPlan = PhoneSetupHosted.plan(this, rowsFor);
        } catch (java.io.IOException e) {
            // no plan in this build: the words come without the plan's sizes
        }
        for (String[] st : HostedSetupWords.steps(rowsFor, stepPlan)) {
            boolean done = PhoneSetupHosted.done(this, rowsFor, st[0]);
            boolean now = !done && s.running && (rowsFor.id + ":" + st[0]).equals(s.step);
            rows.add(new SetupRunPage.Row(st[1], done ? SetupRunPage.Row.DONE : now ? SetupRunPage.Row.NOW : SetupRunPage.Row.TODO,
                    now ? nowDetail : "", false));
        }
        runPage.show(SetupRun.of(in), rows);
    }

    /** What the finished setup says, and its way home. Hidden while one runs or when none finished. */
    private void showDone() {
        SetupService.State s = SetupService.state;
        String text = null;
        String tail = getString(R.string.setup_start_tail_message);
        if (text == null && s.finished && !s.running && s.error == null) {
            HostedSystem done = SetupService.hostedTarget(s.target);
            if (SetupService.hostedUpdate()) {
                // an update of the finished set (the home panel ran it)
                text = HostedUpdate.doneText(done, new RootedPrefs(this).grantedBefore());
            } else if (done != null) {
                // (iOS 27 starts only from a whole set: the four setup steps alone leave out the Data seed and the kernel)
                SetupHostedScreen screen = done.ios27() ? hosted : done.mac() ? hostedMac : done.watch() ? hostedWatch
                        : done.ios7() ? hosted7 : done.duo() ? hostedDuo : done.vision() ? hostedVision : hosted16;
                text = HostedSetupText.banner(done, screen != null && screen.setOk());
                tail = "";
            }
        }
        doneText.setText(text == null ? "" : text + tail);
        doneBanner.setVisibility(text == null || s.running ? View.GONE : View.VISIBLE);
    }

    /** The notice of a record not seen yet (RecordNotice), but the one a failed step or import shows under its line. */
    private RecordNotice notice;

    private android.widget.Switch wifi;
    private TextView wifiNote;

    static String wifiNote(boolean on) {
        return on ? "Off lets the downloads use mobile data too. iOS 27 alone is about 11.4 GB."
                : "The downloads use mobile data too when there is no Wi-Fi.";
    }

    private void show() {
        box.removeAllViews();
        // the way back to the home screen, Logs on the other side (there on a fresh app too, where a failed first setup
        // has nothing else to show), and the title
        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Ui.link(this, getString(R.string.setup_home_link), Ui.LINK, v -> goHome());
        back.setTextSize(16);
        back.setPadding(0, Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 10));
        back.setContentDescription(getString(R.string.setup_home_desc));
        navBar.addView(back, new LinearLayout.LayoutParams(0, -2, 1));
        navBar.addView(Ui.link(this, getString(R.string.setup_logs_link), Ui.LINK, v -> startActivity(new Intent(this, LogsActivity.class))));
        box.addView(navBar);
        TextView title = new TextView(this);
        title.setText(R.string.setup_title);
        title.setTextSize(26);
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        box.addView(title);
        // one switch for every system's download, in plain view (it was at the bottom of each section's Details)
        wifi = new android.widget.Switch(this);
        wifi.setText("Download on Wi-Fi only");
        wifi.setTextColor(Ui.TEXT);
        wifi.setTextSize(15);
        // iOS's colours: green when on (the dark theme's own switch hardly shows)
        int[][] states = {{android.R.attr.state_checked}, {}};
        wifi.setThumbTintList(new android.content.res.ColorStateList(states, new int[] {Color.WHITE, 0xffd0d0d0}));
        wifi.setTrackTintList(new android.content.res.ColorStateList(states, new int[] {0xff30d158, 0xff48484a}));
        wifi.setChecked(SetupService.wifiOnly(this));
        wifi.setOnCheckedChangeListener((v, on) -> {
            SetupService.setWifiOnly(this, on);
            wifiNote.setText(wifiNote(on));
        });
        box.addView(wifi, Ui.top(Ui.dp(this, 4)));
        wifiNote = Ui.text(this, box, wifiNote(wifi.isChecked()), 12.5f, Ui.DIM);
        wifiNote.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 22));
        doneBanner = new LinearLayout(this);
        doneBanner.setOrientation(LinearLayout.VERTICAL);
        doneBanner.setVisibility(View.GONE);
        doneText = new TextView(this);
        doneText.setTextSize(16);
        doneText.setTextColor(Ui.GREEN);
        doneBanner.addView(doneText);
        TextView homeBtn = Ui.capsule(this, getString(R.string.setup_go_home_button), false, v -> goHome());
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
        hlp.topMargin = Ui.dp(this, 12);
        hlp.bottomMargin = 28;
        doneBanner.addView(homeBtn, hlp);
        box.addView(doneBanner);
        showDone();
        if (notice == null) {
            notice = new RecordNotice(this, () -> {
                SetupService.State s = SetupService.state;
                return s.error != null && s.record != null ? s.record : null;
            });
        }
        View n = notice.view();
        if (n.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) n.getParent()).removeView(n);
        }
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
        nlp.bottomMargin = 28;
        box.addView(n, nlp);
        // the ring page, and under it the sections (put away while a setup is active)
        runPage = new SetupRunPage(this, new SetupRunPage.Hooks() {
            @Override
            public void primary() {
                SetupHostedScreen s = screenOf(SetupService.state.target);
                if (s != null) {
                    s.tapPrimary();
                }
            }

            @Override
            public void cancel() {
                SetupHostedScreen s = screenOf(SetupService.state.target);
                if (s != null) {
                    s.askCancel();
                }
            }
        });
        runPage.root.setVisibility(View.GONE);
        box.addView(runPage.root, Ui.top(Ui.dp(this, 8)));
        sections = new LinearLayout(this);
        sections.setOrientation(LinearLayout.VERTICAL);
        box.addView(sections);
        // iOS 27 and macOS, each a section: state, action, Details
        if (HostedDevice.panelShown(this)) {
            if (hosted == null) {
                hosted = new SetupHostedScreen(this, HostedSystem.IOS27);
            }
            sections.addView(hosted.view());
            Ui.line(this, sections, 22, 22);
            // macOS under it, the same section for the second system
            if (hostedMac == null) {
                hostedMac = new SetupHostedScreen(this, HostedSystem.MACOS);
            }
            sections.addView(hostedMac.view());
            Ui.line(this, sections, 22, 22);
            // watchOS and iOS 16 the same way (their sets are made from Apple's files on the phone too)
            if (hostedWatch == null) {
                hostedWatch = new SetupHostedScreen(this, HostedSystem.WATCHOS);
            }
            sections.addView(hostedWatch.view());
            Ui.line(this, sections, 22, 22);
            if (hosted16 == null) {
                hosted16 = new SetupHostedScreen(this, HostedSystem.IOS16);
            }
            sections.addView(hosted16.view());
            Ui.line(this, sections, 22, 22);
            if (PhoneSetupHosted.hasPlan(this, HostedSystem.IOS7)) {
                if (hosted7 == null) {
                    hosted7 = new SetupHostedScreen(this, HostedSystem.IOS7);
                }
                sections.addView(hosted7.view());
                Ui.line(this, sections, 22, 22);
            }
            if (hostedDuo == null) {
                hostedDuo = new SetupHostedScreen(this, HostedSystem.DUO);
            }
            sections.addView(hostedDuo.view());
            Ui.line(this, sections, 22, 22);
            if (hostedVision == null) {
                hostedVision = new SetupHostedScreen(this, HostedSystem.VISIONOS);
            }
            sections.addView(hostedVision.view());
            Ui.line(this, sections, 22, 22);
        }
        updateRun();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == PICK_IPSW_7) {
            if (hosted7 != null && res == RESULT_OK) {
                hosted7.takeIpsw(data == null ? null : data.getData());
            } else {
                AppLog.note(this, "setup-hosted: iOS 7: the IPSW picker closed without a file (result " + res + ")");
            }
            return;
        }
        if (req == PICK_KERNEL_7 || req == PICK_KERNEL_HASHES_7) {
            if (hosted7 != null && res == RESULT_OK && data != null && data.getData() != null) {
                hosted7.takePicked(data.getData(), req == PICK_KERNEL_HASHES_7);
            }
            return;
        }
        if (req == PICK_KERNEL_DUO || req == PICK_KERNEL_HASHES_DUO) {
            if (hostedDuo != null && res == RESULT_OK && data != null && data.getData() != null) {
                hostedDuo.takePicked(data.getData(), req == PICK_KERNEL_HASHES_DUO);
            }
            return;
        }
        if (req == PICK_KERNEL_VISION || req == PICK_KERNEL_HASHES_VISION) {
            if (hostedVision != null && res == RESULT_OK && data != null && data.getData() != null) {
                hostedVision.takePicked(data.getData(), req == PICK_KERNEL_HASHES_VISION);
            }
            return;
        }
        if (req >= PICK_KERNEL && req <= PICK_KERNEL_HASHES_16) {
            boolean list = req == PICK_KERNEL_HASHES || req == PICK_KERNEL_HASHES_MAC || req == PICK_KERNEL_HASHES_WATCH || req == PICK_KERNEL_HASHES_16;
            SetupHostedScreen to = req <= PICK_KERNEL_HASHES ? hosted : req <= PICK_KERNEL_HASHES_MAC ? hostedMac
                    : req <= PICK_KERNEL_HASHES_WATCH ? hostedWatch : hosted16;
            if (to != null && res == RESULT_OK && data != null && data.getData() != null) {
                to.takePicked(data.getData(), list);
            }
            return;
        }
    }

}
