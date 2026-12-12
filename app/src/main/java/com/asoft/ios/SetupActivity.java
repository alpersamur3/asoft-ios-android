package com.asoft.ios;

import android.app.Activity;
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
    private static final int PICK = 1;
    /** The hosted setup's kernel file and its hash list (SetupHostedScreen.takePicked). */
    static final int PICK_KERNEL = 2, PICK_KERNEL_HASHES = 3;
    private LinearLayout box;
    private TextView status;
    private ProgressBar bar;
    private volatile boolean busy;
    private SetupScreen fromApple;
    private Setup26Screen from26;
    /** iOS 27's section (a build that carries its engine, HostedDevice.panelShown), null elsewhere. */
    private SetupHostedScreen hosted;
    private View section26;
    /** "iOS 26 is set up" with its one action, home: shown when a setup (or an import) has finished. */
    private LinearLayout doneBanner;
    private TextView doneText;
    private String importDone;
    /** The last import succeeded, and it was iOS 16's file: what the done view's Start button needs. */
    private boolean importOk, importOs16;
    /** Set when the device is no ARM phone (HostArch): the page shows only its message. */
    private boolean notArm;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable follow = new Runnable() {
        @Override
        public void run() {
            showDone();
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
        boolean toHosted = getIntent().getBooleanExtra(EXTRA_HOSTED, false);
        if (state == null && (getIntent().getBooleanExtra(EXTRA_IOS26, false) || toHosted)) {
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
                    // (the section sits inside Setup26Screen's column: its place in the page is the sum up to the page)
                    int y = 0;
                    View target = toHosted && hosted != null ? hosted.section() : section26;
                    for (View v = target; v != null && v != box && v.getParent() instanceof View; v = (View) v.getParent()) {
                        y += v.getTop();
                    }
                    scroll.scrollTo(0, Math.max(0, y - 24));
                }
            });
        }
    }

    /** Intent extra: open at iOS 26 and watchOS from Apple. */
    static final String EXTRA_IOS26 = "ios26";
    /** Intent extra: open at iOS 27 (the hosted mode's section, where it is shown). */
    static final String EXTRA_HOSTED = "hosted27";
    /** Intent action of the setup notification's Cancel: this page asks the question first, as its own Cancel does. */
    static final String ACTION_ASK_CANCEL = "com.asoft.ios.ASK_CANCEL";
    /** Intent extra with it: which setup the notification belongs to (SetupCancel.IOS16 or A26). */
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
            // each setup asks its own question; a target of none of the three asks nothing (never iOS 16's by default)
            if (SetupCancel.A26.equals(target) && from26 != null) {
                from26.askCancel();
            } else if (SetupCancel.HOSTED27.equals(target) && hosted != null) {
                hosted.askCancel();
            } else if (SetupCancel.IOS16.equals(target) && fromApple != null) {
                fromApple.askCancel();
            }
            // (show() builds both screens before this runs: no screen means the page is gone, and nothing is cancelled)
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (notArm) {
            return;
        }
        if (!busy) {
            show();                     // a file may have arrived over adb meanwhile
        }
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

    /** A setup runs in its service, or an import in this page. */
    private boolean somethingRuns() {
        return busy || SetupService.state.running;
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
        if (SetupService.HOSTED27.equals(s.target)) {
            return SetupState.runningHosted(this);
        }
        if (!"a26".equals(s.target)) {
            return SetupState.running(this, Guest.IOS16);
        }
        // iOS 26 and watchOS in one run: the one whose own steps run now (the other says it waits)
        String i = SetupState.running(this, Guest.IOS26), w = SetupState.running(this, Guest.WATCH);
        return i != null && !i.startsWith("waits") ? i : w != null ? w : i;
    }

    /** The card's three lines for the import or the setup that runs (or just ended). */
    private void showSmall() {
        SetupService.State s = SetupService.state;
        int pct;
        if (busy) {
            smallTitle.setText(getString(R.string.setup_importing_title));
            smallDetail.setText(status.getText());
            pct = bar.isIndeterminate() ? -1 : bar.getProgress() / 10;
        } else if (!s.running && (importDone != null || importRecord != null)) {
            // the import that ran in this page has ended ("iOS 16 is set up (212 s)."), or stopped
            smallTitle.setText(importDone != null ? importDone : getString(R.string.setup_import_stopped_title));
            smallDetail.setText(getString(importDone != null ? R.string.setup_import_done_detail
                    : R.string.setup_import_stopped_detail));
            pct = -1;
        } else {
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
        if (somethingRuns() || SetupService.state.error != null || importRecord != null) {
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
        if (!busy) {
            finish();
        }
    }

    /** What the finished setup says, and its way home. Hidden while one runs or when none finished. */
    private void showDone() {
        SetupService.State s = SetupService.state;
        String text = importDone;
        String tail = getString(R.string.setup_start_tail_message);
        if (text == null && s.finished && !s.running && s.error == null) {
            if (SetupService.hostedUpdate()) {
                // an update of the finished set (the home panel ran it)
                text = HostedUpdate.doneText(new RootedPrefs(this).grantedBefore());
            } else if (SetupService.HOSTED27.equals(s.target)) {
                // (iOS 27 starts only from a whole set: the four setup steps alone leave out the Data seed and the kernel)
                text = HostedSetupText.banner(hosted != null && hosted.setOk());
                tail = "";
            } else {
                text = "a26".equals(s.target) ? setUpNames() : getString(R.string.setup_16_done_message);
            }
        }
        doneText.setText(text == null ? "" : text + tail);
        doneBanner.setVisibility(text == null || busy || s.running ? View.GONE : View.VISIBLE);
    }

    /** "iOS 26 and watchOS are set up." for what the finished run made. */
    private String setUpNames() {
        boolean i = PhoneSetup26.wants(this, PhoneSetup26.IOS26) && PhoneSetup26.installed(this, PhoneSetup26.IOS26);
        boolean w = PhoneSetup26.wants(this, PhoneSetup26.WATCH) && PhoneSetup26.installed(this, PhoneSetup26.WATCH);
        return getString(i && w ? R.string.setup_26_iw_done_message
                : w ? R.string.setup_26_watch_done_message
                : i ? R.string.setup_26_done_message : R.string.setup_done_message);
    }

    private TextView text(String s, float size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setPadding(0, 0, 0, 28);
        box.addView(t);
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        box.addView(b);
        return b;
    }

    /** The notice of a record not seen yet (RecordNotice), but the one a failed step or import shows under its line. */
    private RecordNotice notice;
    /** The record of the last import that failed, shown under its status line. */
    private volatile String importRecord;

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
        navBar.addView(Ui.link(this, getString(R.string.setup_logs_link), Ui.LINK,
                v -> startActivity(new Intent(this, LogsActivity.class))));
        box.addView(navBar);
        TextView title = new TextView(this);
        title.setText(R.string.setup_title);
        title.setTextSize(26);
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, Ui.dp(this, 6), 0, 28);
        box.addView(title);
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
        // an import from a file: its bar and its line (an import runs in this page; setups run in their service)
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setVisibility(View.GONE);
        box.addView(bar);
        status = text("", 15, Color.WHITE);
        status.setGravity(Gravity.START);
        if (notice == null) {
            notice = new RecordNotice(this, () -> {
                SetupService.State s = SetupService.state;
                return s.error != null && s.record != null ? s.record : importRecord;
            });
        }
        View n = notice.view();
        if (n.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) n.getParent()).removeView(n);
        }
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
        nlp.bottomMargin = 28;
        box.addView(n, nlp);
        // iOS 16, then iOS 26 and watchOS (with the one run's details), each a section: state, action, Details
        if (fromApple == null) {
            fromApple = new SetupScreen(this);
        }
        box.addView(fromApple.view());
        Ui.line(this, box, 22, 22);
        if (from26 == null) {
            from26 = new Setup26Screen(this);
        }
        box.addView(from26.view());     // (view() takes it out of its old parent: call it only here)
        section26 = from26.ios26Section();
        Ui.line(this, box, 22, 22);
        if (HostedDevice.panelShown(this)) {
            if (hosted == null) {
                hosted = new SetupHostedScreen(this);
            }
            box.addView(hosted.view());
            Ui.line(this, box, 22, 22);
        }
        pcSection();
    }

    /** "Bring it from your PC": an import of what the PC installer made, instead of the download. Closed unless a file is waiting. */
    private void pcSection() {
        SetupSection pc = new SetupSection(this, getString(R.string.setup_pc_title), -1, null);
        pc.setState(SetupSection.OFF, getString(R.string.setup_pc_state_message));
        SetupSection.say(pc.info, getString(R.string.setup_pc_free_message, getFilesDir().getUsableSpace() / 1e9), Ui.DIM);
        TextView choose = Ui.capsule(this, getString(R.string.setup_pc_choose_button), true, v -> {
            if (!busy) {
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK);
            }
        });
        pc.actions.addView(choose, new LinearLayout.LayoutParams(-2, -2));
        File[] waiting = Installer.waiting(this);
        for (File f : waiting) {
            TextView b = Ui.capsule(this, getString(R.string.setup_pc_import_button, f.getName(), f.length() / 1e9), false, v -> {
                try {
                    run(new FileInputStream(f), f.length(), f);
                } catch (IOException e) {
                    status.setText(e.getMessage());
                }
            });
            pc.main.addView(b, Ui.top(Ui.dp(this, 10)));
            ((LinearLayout.LayoutParams) b.getLayoutParams()).width = -2;
        }
        pc.paragraph(getString(R.string.setup_pc_what_message), Ui.DIM);
        pc.paragraph(getString(R.string.setup_pc_how_message), Ui.DIM);
        if (Installer.installed(this)) {
            pc.paragraph(getString(R.string.setup_16_replaces_message), 0xffbbbbbb);
        }
        if (waiting.length > 0) {
            pc.open();      // a file is waiting: its button is the point of this part
        }
        box.addView(pc.root);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == PICK_KERNEL || req == PICK_KERNEL_HASHES) {
            if (hosted != null && res == RESULT_OK && data != null && data.getData() != null) {
                hosted.takePicked(data.getData(), req == PICK_KERNEL_HASHES);
            }
            return;
        }
        if (req != PICK || res != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri u = data.getData();
        long size = -1;
        try (Cursor c = getContentResolver().query(u, new String[] {OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) {
                size = c.getLong(0);
            }
        }
        try {
            run(getContentResolver().openInputStream(u), size, null);
        } catch (IOException e) {
            status.setText(e.getMessage());
        }
    }

    /** Asks first when it replaces something, then imports in the background; @done is the pushed file to delete after. */
    private void run(InputStream in, long total, File done) {
        if (busy) {
            return;
        }
        if (Guest.running()) {
            status.setText(R.string.setup_close_ios_first_import_message);
            return;
        }
        String n = done == null ? "" : done.getName();
        boolean other = n.contains("iOS26") || n.contains("watchOS");
        if (Installer.hasData(this) || other) {
            new android.app.AlertDialog.Builder(this)
                    .setTitle(n.contains("iOS26") ? R.string.setup_import_26_title
                            : n.contains("watchOS") ? R.string.setup_import_watch_title
                            : R.string.setup_import_replace_title)
                    .setMessage(R.string.setup_import_replace_message)
                    .setPositiveButton(R.string.setup_replace_button, (d, w) -> importNow(in, total, done))
                    .setNegativeButton(R.string.common_cancel, (d, w) -> {
                        try {
                            in.close();
                        } catch (IOException ignored) {
                            // nothing read
                        }
                    })
                    .show();
            return;
        }
        importNow(in, total, done);
    }

    private void importNow(InputStream in, long total, File done) {
        busy = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        bar.setVisibility(View.VISIBLE);
        status.setText(R.string.setup_import_starting_message);
        importRecord = null;
        importDone = null;
        importOk = false;
        importOs16 = false;
        long t0 = System.currentTimeMillis();
        long logAt = new java.io.File(Guest.runDir(this), "app.txt").length();
        AppExit.begin(this, AppExit.IMPORT, "an import from the PC was running");
        new Thread(() -> {
            String result;
            try (InputStream s = in) {
                String os = Installer.installAny(this, new java.io.BufferedInputStream(s, 1 << 20), total, (what, at, all) -> runOnUiThread(() -> {
                    bar.setIndeterminate(all <= 0);
                    if (all > 0) {
                        bar.setProgress((int) (at * 1000 / all));
                    }
                    status.setText(all > 0 ? getString(R.string.setup_import_progress_message, what, at / 1e9, all / 1e9)
                            : getString(R.string.setup_import_working_message, what));
                }));
                if (done != null) {
                    done.delete();
                }
                String notes = "16".equals(os) ? Installer.kernelNotes(this) : "";
                String label = getString("16".equals(os) ? R.string.setup_16_system_title
                        : "26".equals(os) ? R.string.setup_26_system_title : R.string.setup_watch_system_title);
                result = getString(R.string.setup_import_done_message, label,
                        (System.currentTimeMillis() - t0) / 1000, notes.isEmpty() ? "" : "\n" + notes);
                importOk = true;
                importOs16 = "16".equals(os);
            } catch (IOException | RuntimeException e) {
                result = OwnAnswer.importText(e.getMessage());
                AppLog.note(this, "import stopped: " + e);
                // an empty or short file is its own answer: the line alone, no log to share or report
                importRecord = OwnAnswer.is(e.getMessage()) ? null : SetupRecord.writeImport(this, e.getMessage(), e, total, logAt, t0);
            } finally {
                AppExit.end(this, AppExit.IMPORT);
            }
            String r = result;
            runOnUiThread(() -> finishRun(r));
        }, "setup-import").start();
    }

    private void finishRun(String result) {
        busy = false;
        if (isDestroyed() || isFinishing()) {
            return;
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        show();
        status.setText(result);
        importDone = importOk ? result.split("\n")[0] : null;
        showDone();
        String id = importRecord;
        if (id != null) {
            // under the failed import's line: its log, as under a failed setup step
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            Button share = new Button(this), report = new Button(this);
            share.setText(R.string.setup_share_log_button);
            report.setText(R.string.setup_report_button);
            for (Button b : new Button[] {share, report}) {
                b.setAllCaps(false);
                row.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
            }
            share.setOnClickListener(v -> {
                CrashReport.Record rec = CrashReport.find(this, id);
                if (rec != null) {
                    CrashReport.share(this, rec);
                }
            });
            report.setOnClickListener(v -> {
                CrashReport.Record rec = CrashReport.find(this, id);
                if (rec != null) {
                    CrashReport.openIssue(this, rec);
                }
            });
            box.addView(row);
        }
        if (Installer.installed(this) && importOs16) {
            Guest.select(this, Guest.IOS16);
            button(getString(R.string.setup_start_16_button), v -> {
                startActivity(new Intent(this, ScreenActivity.class));
                finish();
            });
        }
    }
}
