package com.asoft.ios;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.SeekBar;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The rooted mode: iOS 27 or macOS (EXTRA_SYSTEM) on this phone's own kernel (OneiOS's xnuhost), reached from its entry on home. One page at
 * a time, in the home screen's look: the warnings first (nothing has touched root yet), then the root grant (the
 * one moment the root manager asks), then what the root script says is on the phone and a Start that asks once
 * more, and, once a session has ended, how it ended and its logs. Phones the mode is not offered on get one page that says so.
 */
public class RootedActivity extends Activity {
    /** The device drawing's colours on home and here: iOS 27's own. */
    static final int[] TINT = {0xffff9a5c, 0xffe84a8a, 0xff7a4ad8};

    /** Set by HostedPanel's "With root": run a fresh check and, when the state page offers Start, ask it once. */
    static final String EXTRA_START = "com.asoft.ios.extra.ROOTED_START";
    /** The system this screen checks, sets up and starts (HostedSystem.id; none: iOS 27). The macOS panel sets it. */
    static final String EXTRA_SYSTEM = "com.asoft.ios.extra.ROOTED_SYSTEM";
    /**
     * Debug builds only, from adb (the activity is exported there): open "Request a port for this phone" on a phone that has
     * a port, so that the request can be tried on it. A release build ignores it.
     */
    static final String EXTRA_PORT_REQUEST = "com.asoft.ios.extra.PORT_REQUEST_TRY";

    private LinearLayout box;
    private RootedPrefs prefs;
    /** From EXTRA_SYSTEM: whose set the checks list and the start takes (R-14.13). */
    private HostedSystem sys = HostedSystem.IOS27;
    /** From EXTRA_START; survives the warnings page and a turn of the screen, cleared when the one fresh check has been answered. */
    private boolean startWanted;
    /** The fresh check for startWanted is posted or running. */
    private boolean startChecking;
    /** The fresh check (or the Set up a start runs first) was seen running: the IDLE before that is the state from earlier. */
    private boolean startSawChecking;
    /** A start asked for here already ran Set up once by itself (an update left the stage behind); never twice. */
    private boolean startSetUpDone;
    private int versionCode;
    private boolean warningsAgain;
    private String shownKey = "";
    private ProgressBar bar;
    private TextView barText;
    /** What "Check for a port" is doing or found, shown on the page of a phone with no port; null before it was asked. */
    private String portCheckNote;
    private boolean portChecking;
    private boolean madeUpQuick;
    private boolean madeUpAsked;
    private final RootedJob.Listener listener = this::changed;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        DevNight.apply(this);
        prefs = new RootedPrefs(this);
        // a made-up port the person accepted earlier is made again from the phone's facts (no real port wins over it)
        MadeUpFlow.restore(this);
        HostedSystem asked = HostedSystem.of(getIntent().getStringExtra(EXTRA_SYSTEM));
        sys = asked == null ? HostedSystem.IOS27 : asked;
        if (saved == null) {
            startWanted = getIntent().getBooleanExtra(EXTRA_START, false);
        } else {
            startWanted = saved.getBoolean(EXTRA_START, false);
        }
        try {
            versionCode = (int) getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode();
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            versionCode = 1;
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFitsSystemWindows(true);
        scroll.setVerticalScrollBarEnabled(false);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 24), Ui.dp(this, 10), Ui.dp(this, 24), Ui.dp(this, 32));
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        scroll.addView(box);
        setContentView(scroll);
        if (saved == null && getIntent().getBooleanExtra(EXTRA_PORT_REQUEST, false)
                && (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            scroll.post(() -> PortRequestFlow.forNewPort(this));
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean(EXTRA_START, startWanted);
    }

    @Override
    protected void onResume() {
        super.onResume();
        RootedJob.listen(listener);
        render(RootedJob.state());
        RootedJob.State s = RootedJob.state();
        // root was allowed here before: its manager remembers, so what is staged is read without a page of asking
        if (mayRead() && prefs.grantedBefore() && s.status == null && !s.busy() && (s.message == null || s.readNext())) {
            RootedJob.check(this, sys);
        }
    }

    /** The rooted mode's state changed. Root allowed on this page: what is staged is read at once, as onResume does. */
    private void changed(RootedJob.State s) {
        render(s);
        // the state of now, not @s: the page (startStep) or another change may have begun a job since
        if (RootedJob.state().readNext() && mayRead()) {
            RootedJob.check(this, sys);
        }
    }

    /** Root may be asked what is on this phone: it has a port that may run, and this version's warnings were read. */
    private boolean mayRead() {
        return RootedDevice.fits(RootedDevice.here()) && RootedDevice.whyHeld(RootedDevice.here()) == null
                && prefs.warningsRead() >= versionCode;
    }

    @Override
    protected void onPause() {
        RootedJob.unlisten(listener);
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (RootedJob.state().openLog != null) {
            RootedJob.closeLog();
            return;
        }
        super.onBackPressed();
    }

    // -- the pieces

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    /**
     * Texts that a page shows cut to their first sentence and tells in full under its "Details" (the page's long paragraphs
     * are not on the page: DESIGN.md "no paragraphs on a page"). Emptied whenever a page is drawn.
     */
    private final List<String> more = new ArrayList<>();
    /** The sheet that is open and what runs when it has closed (a row that opens a dialog waits for the sheet to go). */
    private Sheet openSheet;
    private Runnable sheetThen;

    private LinearLayout.LayoutParams centered(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(topDp);
        return lp;
    }

    /** A page's title: big and tight, as the home's name. */
    private TextView title(String s, int topDp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(28);
        t.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        t.setLetterSpacing(-0.02f);
        t.setTextColor(Ui.TEXT);
        t.setGravity(Gravity.CENTER);
        box.addView(t, Ui.top(dp(topDp)));
        return t;
    }

    /** One short grey sentence under a title. */
    private TextView body(String s, int color, int topDp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(14.5f);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setLineSpacing(dp(1.5f), 1f);
        box.addView(t, Ui.top(dp(topDp)));
        return t;
    }

    /** The page's one filled button. */
    private TextView primary(String label, Runnable go) {
        TextView b = Ui.primaryButton(this, label, v -> go.run());
        box.addView(b, centered(24));
        return b;
    }

    private TextView quiet(String label, int color, Runnable go) {
        TextView l = Ui.quietLink(this, label, v -> go.run());
        l.setTextColor(color);
        return l;
    }

    /** Quiet links in one centred line, a dot between them; null entries are left out. */
    @Override
    protected void onActivityResult(int request, int result, android.content.Intent data) {
        if (!SaveAs.result(this, request, result, data)) {
            super.onActivityResult(request, result, data);
        }
    }

    private void linkRow(View... links) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        boolean any = false;
        for (View v : links) {
            if (v == null) {
                continue;
            }
            if (any) {
                TextView dot = Ui.quietLink(this, "·", null);
                dot.setClickable(false);
                dot.setBackground(null);
                dot.setPadding(0, 0, 0, 0);
                row.addView(dot);
            }
            row.addView(v);
            any = true;
        }
        if (any) {
            box.addView(row, centered(4));
        }
    }

    /** @s cut to its first sentence when it is longer than @max; the whole text then waits under "Details". */
    private String shorten(String s, int max) {
        String t = s == null ? "" : s.trim();
        if (t.length() <= max) {
            return t;
        }
        String first = DetailText.firstSentence(t);
        if (first.isEmpty() || first.length() >= t.length()) {
            return t;
        }
        more.add(t);
        return first;
    }

    /** The page's "Details" link when something was cut short or held back (more); it opens them in a sheet. */
    private View detailsLink(String sheetTitle) {
        if (more.isEmpty()) {
            return null;
        }
        final List<String> texts = new ArrayList<>(more);
        return quiet(getString(R.string.setup_details_link), Ui.FAINT, () -> {
            Sheet sh = Sheet.with(this).title(sheetTitle);
            for (String t : texts) {
                sh.text(t);
            }
            sh.show();
        });
    }

    /** A title with a grey sentence under it, left aligned, for the page's list of short facts. */
    private LinearLayout factRow(LinearLayout list, String title, String sub, float subSp) {
        if (list.getChildCount() > 0) {
            Ui.line(this, list, 0, 0);
        }
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(12), 0, dp(12));
        TextView t = Ui.text(this, r, title, 15.5f, Ui.TEXT);
        t.setTypeface(Ui.MEDIUM);
        if (!sub.isEmpty()) {
            TextView s = Ui.text(this, r, sub, subSp, Ui.DIM);
            s.setLineSpacing(dp(1.5f), 1f);
            s.setPadding(0, dp(3), 0, 0);
        }
        list.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    private LinearLayout column(int topDp) {
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        box.addView(g, Ui.top(dp(topDp)));
        return g;
    }

    /** The top line: a quiet way home, and (pages other than the state page) the corner menu of the report and the removal. */
    private void header(boolean menu) {
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView home = Ui.quietLink(this, getString(R.string.common_home_back), v -> finish());
        home.setPadding(0, dp(8), dp(12), dp(8));
        top.addView(home);
        final boolean reportEntry = PortStatusReport.menuEntry(prefs.lastStartAt());
        final boolean removeEntry = RootedRemove.menuEntry(prefs.grantedBefore(), prefs.lastStartAt(), prefs.stageKnown());
        if (menu && (reportEntry || removeEntry)) {
            // the corner menu: how a session went can be reported once one was started here, and the rooted copy can be removed
            // once root was allowed (the app cannot see the stage without asking root). The state page has both in its Details.
            top.addView(new View(this), new LinearLayout.LayoutParams(0, 0, 1f));
            TextView corner = new TextView(this);
            corner.setText("⋯");
            corner.setTextSize(22);
            corner.setTextColor(Ui.DIM);
            corner.setGravity(Gravity.CENTER);
            corner.setContentDescription(getString(R.string.rooted_more_label));
            corner.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30ffffff), null, Ui.round(this, Color.WHITE, 20)));
            corner.setOnClickListener(v -> {
                PopupMenu m = new PopupMenu(this, corner, Gravity.END);
                if (reportEntry) {
                    m.getMenu().add(0, 1, 0, PortStatusReport.MENU_ITEM);
                }
                if (removeEntry) {
                    m.getMenu().add(0, 2, 1, RootedRemove.MENU_ITEM);
                }
                m.setOnMenuItemClickListener(i -> {
                    if (i.getItemId() == 2) {
                        askRemove();
                    } else {
                        report();
                    }
                    return true;
                });
                m.show();
            });
            top.addView(corner, new LinearLayout.LayoutParams(dp(40), dp(40)));
        }
        box.addView(top, new LinearLayout.LayoutParams(-1, -2));
    }

    /** "Remove the rooted copy?": root is asked only when the user confirms, and the job runs off the UI thread. */
    private void askRemove() {
        if (RootedJob.state().busy()) {
            return;
        }
        new Ask(this)
                .setTitle(RootedRemove.TITLE)
                .setMessage(RootedRemove.text(MacHomeSystem.onPhone(this)))
                .setPositiveButton(RootedRemove.YES, (d, w) -> RootedJob.removeStage(this))
                .setNegativeButton(RootedRemove.KEEP, null)
                .show();
    }


    // -- the pages

    private void render(RootedJob.State s) {
        // with the time of the last report: one opened from the request's page takes the quiet line away when the user is back
        String key = pageKey(s) + "|" + prefs.reportedAt();
        if (key.equals(shownKey)) {
            progress(s);
            startStep(s);
            return;
        }
        shownKey = key;
        bar = null;
        barText = null;
        box.removeAllViews();
        more.clear();
        String unsupported = RootedDevice.whyNot(RootedDevice.here(), sys);
        PortFlags flags = RootedDevice.flagsHere();
        // the state page has the report and the removal in its Details; every other page keeps them in the corner menu
        boolean statePage = unsupported == null && !flags.blocked() && s.openLog == null
                && !(warningsAgain || prefs.warningsRead() < versionCode) && s.status != null;
        header(!statePage);
        if (unsupported != null) {
            unsupportedPage(unsupported);
        } else if (flags.blocked()) {
            heldPage(flags);
        } else if (s.openLog != null) {
            logPage(s);
        } else if (warningsAgain || prefs.warningsRead() < versionCode) {
            warningsPage();
        } else if (s.status == null) {
            rootPage(s);
        } else {
            statePage(s);
        }
        progress(s);
        startStep(s);
    }

    /**
     * The start the user asked for on home (startWanted): once the state page can show (warnings read, nothing busy), one
     * fresh check (a status cached from earlier in the run may be old); when it has answered, the same Start question the
     * button asks, if the page offers that button. When only Set up is missing (after an update of the app), Set up runs
     * once by itself and the question follows it. Otherwise the page stays and says what is missing.
     */
    private void startStep(RootedJob.State s) {
        if (!startWanted || RootedDevice.whyNot(RootedDevice.here(), sys) != null || RootedDevice.whyHeld(RootedDevice.here()) != null
                || s.openLog != null || warningsAgain
                || prefs.warningsRead() < versionCode) {
            return;
        }
        if (!startChecking) {
            if (s.busy()) {
                return;
            }
            startChecking = true;
            // not from inside the drawing code: the job's own update comes back through the listener
            box.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                RootedJob.State now = RootedJob.state();
                if (now.busy()) {
                    // a check already running (onResume's own) is as fresh as one started now; anything else: try again at its end
                    startChecking = now.phase == RootedJob.Phase.CHECKING;
                    return;
                }
                RootedJob.check(this, sys);
            });
            return;
        }
        if (s.phase == RootedJob.Phase.CHECKING || s.phase == RootedJob.Phase.SETTING_UP) {
            startSawChecking = true;
            return;
        }
        if (!startSawChecking || s.busy()) {
            return;
        }
        startChecking = false;
        startSawChecking = false;
        final RootedStatus st = s.status;
        final RootedCheck ck = s.check;
        if (s.failed || st == null || ck == null) {
            startWanted = false;
            return;
        }
        if (!st.sessionOpen && (ck.ready() || !ck.preflightAsked && ck.mayStart() && ck.setUp())) {
            startWanted = false;
            box.post(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    askStart();
                }
            });
            return;
        }
        // An update of the app leaves the stage behind (this build's scripts, the apk's new path, the runtime it carries):
        // Set up first, as the page's button would, once; its preflight answers, and then the same question is asked.
        if (!startSetUpDone && !st.sessionOpen && !ck.setUp() && ck.mayStart()) {
            startSetUpDone = true;
            startChecking = true;
            box.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (RootedJob.state().busy()) {
                    startChecking = false;
                    startWanted = false;
                    return;
                }
                RootedJob.setUp(this, sys);
            });
            return;
        }
        startWanted = false;
    }

    /** What decides the page; the byte counts do not (they only move the bar). */
    private String pageKey(RootedJob.State s) {
        return s.phase + "|" + (s.status != null ? System.identityHashCode(s.status) : 0) + "|"
                + (s.grant != null ? s.grant.answer.name() : "-") + "|" + s.message + "|" + s.failed + "|" + s.openLog + "|"
                + (s.logs == null ? -1 : System.identityHashCode(s.logs)) + "|" + warningsAgain + "|" + prefs.warningsRead()
                + "|" + (s.openLines == null ? -1 : s.openLines.size());
    }

    private void progress(RootedJob.State s) {
        if (bar != null && s.total > 0) {
            bar.setMax(1000);
            bar.setProgress((int) (s.done * 1000 / s.total));
            barText.setText(getString(R.string.setup_hosted_member_progress_status, bytes(s.done), bytes(s.total)));
        }
    }

    /** The wait: what is going on in one line and a thin bar under it (it fills when the byte counts are known). */
    private void busyLine(RootedJob.State s, int topDp) {
        TextView t = body(s.message == null ? getString(R.string.rooted_working_status) : s.message, Ui.TEXT, topDp);
        t.setTextSize(15);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        ColorStateList ring = ColorStateList.valueOf(Ui.RING_B);
        bar.setProgressTintList(ring);
        bar.setIndeterminateTintList(ring);
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.LINE));
        bar.setIndeterminate(s.total <= 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(200), dp(3));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(14);
        box.addView(bar, lp);
        barText = new TextView(this);
        barText.setTextSize(12.5f);
        barText.setTextColor(Ui.FAINT);
        barText.setGravity(Gravity.CENTER);
        box.addView(barText, Ui.top(dp(8)));
    }

    private void unsupportedPage(String why) {
        RootedDevice.Phone phone = RootedDevice.here();
        boolean offer = RootedDevice.mayMakeUp(phone) && MadeUp.refusedFloors(phone) == null;
        if (RootedDevice.mayMakeUp(phone) && !madeUpQuick) {
            // what the engine's own check says, without root and without a question: a floor it fails is named on this page
            madeUpQuick = true;
            MadeUpFlow.quietCheck(this, () -> {
                shownKey = "";
                render(RootedJob.state());
            });
        }
        title(offer ? getString(R.string.rooted_offer_title, MadePort.OFFER_TITLE)
                : getString(R.string.rooted_unsupported_title), 26);
        body(shorten(why, 130), Ui.DIM, 10);
        if (offer) {
            body(shorten(MadePort.NOTE, 130), Ui.DIM, 6);
            more.add(getString(R.string.rooted_offer_details_body, MadePort.TRY_BUTTON));
        } else {
            more.add(getString(R.string.rooted_unsupported_details_body));
        }
        if (portCheckNote != null) {
            body(shorten(portCheckNote, 130), Ui.TEXT, 14);
        }
        // a port may have come to GitHub since this app was built: one plain read of ports/bundle.json, no data about the phone
        View request = quiet(StartChoice.REQUEST_PORT, Ui.DIM, () -> PortRequestFlow.forNewPort(this));
        View check = quiet(portChecking ? getString(R.string.rooted_reading_github_status) : PortBundle.CHECK_BUTTON, Ui.DIM, this::checkForPort);
        if (offer) {
            primary(MadePort.TRY_BUTTON, () -> MadeUpFlow.offer(this, () -> {
                shownKey = "";
                render(RootedJob.state());
            }, null, text -> new Ask(this).setTitle(MadePort.OFFER_TITLE).setMessage(text)
                    .setPositiveButton(getString(R.string.common_ok), (d, w) -> {
                        shownKey = "";
                        render(RootedJob.state());
                    }).show()));
            linkRow(request, check);
        } else {
            primary(StartChoice.REQUEST_PORT, () -> PortRequestFlow.forNewPort(this));
            linkRow(check);
        }
        linkRow(detailsLink(sys.name));
    }

    /** "Check for a port": reads ports/bundle.json from GitHub (off the UI thread), then draws the page again with what it found. */
    private void checkForPort() {
        if (portChecking) {
            return;
        }
        portChecking = true;
        portCheckNote = null;
        shownKey = "";
        render(RootedJob.state());
        final android.content.Context app = getApplicationContext();
        final String version = UpdateCheck.version(this);
        new Thread(() -> {
            PortBundleStore.Answer r = PortBundleStore.fetch(app, version);
            String words = PortBundle.checkWords(r.reached, r.parsed, PortCatalog.current(), RootedDevice.here());
            runOnUiThread(() -> {
                portChecking = false;
                portCheckNote = words;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                shownKey = "";
                render(RootedJob.state());
            });
        }, "port-bundle").start();
    }

    /**
     * "How did it go?" for a session on a made-up port, asked once per session when the rooted screen shows after it ended. "Not
     * now" (or backing out) counts as asked: it is not asked again for that session, and the corner menu still has the report.
     */
    private void askHowItWent() {
        if (isFinishing() || isDestroyed()) {
            madeUpAsked = false;
            return;
        }
        final long start = prefs.lastStartAt();
        new Ask(this)
                .setTitle(PortStatusReport.ASK_TITLE)
                .setMessage(PortStatusReport.ASK_TEXT)
                .setPositiveButton(PortStatusReport.ASK_YES, (d, w) -> {
                    prefs.setAskedFor(start);
                    report();
                })
                .setNegativeButton(PortStatusReport.ASK_LATER, (d, w) -> prefs.setAskedFor(start))
                .setOnCancelListener(d -> prefs.setAskedFor(start))
                .show();
    }

    /** The questions of the "how did it go" report; the page is drawn again after it was opened on GitHub (its quiet line goes). */
    private void report() {
        RootedReportDialog.show(this, () -> {
            shownKey = "";
            render(RootedJob.state());
        });
    }

    /** A port its maintainer marked as needing an update: the reason, and the request for the update; nothing starts. */
    private void heldPage(PortFlags flags) {
        title(StartChoice.BLOCKED_TITLE, 26);
        String text = StartChoice.blockedText(flags);
        int para = text.indexOf("\n\n");
        // the reason is the page's sentence; the rest of the text (what happens, what a request shows) waits under Details
        body(para < 0 ? text : text.substring(0, para), Ui.DIM, 10);
        if (para >= 0) {
            more.add(text.substring(para + 2));
        }
        if (flags.port.auto) {
            primary(StartChoice.REQUEST_PORT, () -> PortRequestFlow.forNewPort(this));
        } else {
            primary(StartChoice.REQUEST_UPDATE, () -> PortRequestFlow.forUpdate(this, flags.port, flags.needsUpdate));
        }
        linkRow(detailsLink(sys.name));
    }

    /** {title, the line the page shows, the full text (Details)}, in @s's words ("iOS" or "macOS" where the guest is meant). */
    private String[][] warnings(HostedSystem s) {
        String g = s.shortName;
        return new String[][] {
            {getString(R.string.rooted_warn_experimental_title), getString(R.string.rooted_warn_experimental_body),
                getString(R.string.rooted_warn_experimental_body)},
            {getString(R.string.rooted_warn_root_title), getString(R.string.rooted_warn_root_short),
                getString(R.string.rooted_warn_root_full)},
            {getString(R.string.rooted_warn_android_stops_title, g), getString(R.string.rooted_warn_android_stops_short),
                getString(R.string.rooted_warn_android_stops_full)},
            {getString(R.string.rooted_warn_way_back_title), getString(R.string.rooted_warn_way_back_short),
                getString(R.string.rooted_warn_way_back_full, g)},
            {getString(R.string.rooted_warn_boot_wait_title, g), getString(R.string.rooted_warn_boot_wait_short, g),
                getString(R.string.rooted_warn_boot_wait_full, g)},
            {getString(R.string.rooted_warn_heat_title), getString(R.string.rooted_warn_heat_short, g),
                getString(s.ios27() ? R.string.rooted_warn_heat_ios_full : R.string.rooted_warn_heat_other_full, g)},
            {getString(R.string.rooted_warn_tested_title), getString(R.string.rooted_warn_tested_short),
                getString(R.string.rooted_warn_tested_full)},
        };
    }

    private void warningsPage() {
        title(getString(R.string.rooted_warnings_title), 26);
        body(getString(R.string.rooted_warnings_intro_body, sys.name), Ui.DIM, 10);
        LinearLayout g = column(14);
        for (String[] w : warnings(sys)) {
            factRow(g, w[0], w[1], 13.5f);
        }
        primary(getString(R.string.rooted_warnings_continue_button), () -> {
            prefs.setWarningsRead(versionCode);
            warningsAgain = false;
            shownKey = "";
            render(RootedJob.state());
            RootedJob.State s = RootedJob.state();
            if (prefs.grantedBefore() && s.status == null && !s.busy()) {
                RootedJob.check(this, sys);
            }
        });
        // each warning in full, one tap down (the page keeps to its first sentence)
        View full = quiet(getString(R.string.setup_details_link), Ui.FAINT, () -> {
            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            for (String[] w : warnings(sys)) {
                factRow(list, w[0], w[2], 13.5f);
            }
            Sheet.with(this).title(getString(R.string.rooted_warnings_title)).view(list).show();
        });
        linkRow(quiet(getString(R.string.home_not_now_button), Ui.DIM, this::finish), full);
    }

    private void rootPage(RootedJob.State s) {
        title(getString(R.string.rooted_root_title), 26);
        body(getString(R.string.rooted_root_intro_body), Ui.DIM, 10);
        more.add(getString(R.string.rooted_root_details_body));
        if (s.busy()) {
            busyLine(s, 22);
            return;
        }
        if (s.message != null) {
            body(shorten(s.message, 140), s.failed ? Ui.RED : Ui.DIM, 14);
        }
        primary(getString(s.failed ? R.string.rooted_root_ask_again_button : R.string.rooted_root_allow_button),
                () -> RootedJob.grant(this));
        linkRow(quiet(getString(R.string.rooted_read_warnings_again_link), Ui.DIM, () -> {
            warningsAgain = true;
            render(RootedJob.state());
        }), detailsLink(getString(R.string.rooted_root_title)));
    }

    private void statePage(RootedJob.State s) {
        final RootedStatus st = s.status;
        final RootedCheck ck = s.check;
        final boolean ready = ck.ready();
        // what the one button does, as it always decided
        String primaryText = null;
        Runnable primaryGo = null;
        if (st.sessionOpen) {
            primaryText = getString(R.string.rooted_back_to_android_button);
            primaryGo = this::askBack;
        } else if (ready || !ck.preflightAsked && ck.mayStart() && ck.setUp()) {
            primaryText = getString(R.string.mac_home_start_title, sys.name);
            primaryGo = this::askStart;
        } else if (!ck.setUp()) {
            primaryText = getString(R.string.setup_title);
            primaryGo = () -> RootedJob.setUp(this, sys);
        }
        final Runnable check = () -> RootedJob.check(this, sys);
        if (primaryGo == null) {
            // nothing else to do: Checking again is the one button
            primaryText = getString(R.string.hosted_limit_check_again_button);
            primaryGo = check;
        }
        final boolean checkIsPrimary = primaryGo == check;
        final Runnable tapGo = primaryGo;

        // the stage, as the home draws it: the device (a tap on it is the button), then the name
        StageView stage = new StageView(this);
        List<HomeSystem> one = new ArrayList<>();
        one.add(new StageFace(ck.image != null, sys));
        stage.build(one, 0, new int[] {0});
        // what iOS 27 last showed (the home's picture), read once: a small JPEG
        if (lastShot == null && !lastShotRead) {
            lastShotRead = true;
            java.io.File thumb = HostedThumb.file(HostedRun.root(this, sys));
            lastShot = thumb.isFile() ? android.graphics.BitmapFactory.decodeFile(thumb.getPath()) : null;
        }
        stage.setShot(0, lastShot, ck.image != null, ck.image != null);
        stage.setDescription(0, sys.name);
        if (!s.busy()) {
            stage.setTap(i -> tapGo.run());
        }
        // (a height, not a margin: Ui.top would leave the stage empty)
        box.addView(stage, new LinearLayout.LayoutParams(-1, dp(290)));
        TextView name = title(sys.name, 6);
        name.setTextSize(26);

        // ONE state line, from what the page said in its paragraph and beside its dot
        final String sentence;
        TextView line = Ui.stateLine(this);
        if (s.busy()) {
            sentence = "";
            busyLine(s, 8);
        } else {
            String word, rest;
            int color = 0;
            if (st.sessionOpen) {
                word = getString(R.string.rooted_state_session_open_word);
                rest = getString(R.string.rooted_state_session_open_rest, sys.shortName);
                sentence = getString(R.string.rooted_state_session_open_body);
            } else if (ready) {
                word = getString(R.string.rooted_state_ready_word);
                color = Ui.ROBOT;
                rest = getString(R.string.rooted_state_ready_rest);
                sentence = getString(R.string.rooted_state_ready_body);
            } else {
                word = getString(R.string.rooted_state_not_ready_word);
                String why = ck.notReady() == null ? getString(R.string.rooted_state_not_set_up_body) : ck.notReady();
                String shown = shorten(why, 80);
                rest = " \u00b7 " + lower(shown);
                sentence = why;
            }
            Ui.setStateLine(line, word, color, rest);
            box.addView(line, Ui.top(dp(8)));
            if (s.message != null) {
                body(shorten(s.message, 140), s.failed ? Ui.RED : Ui.DIM, 6).setTextSize(13.5f);
            }
            primary(primaryText, tapGo);
            TextView checkAgain = checkIsPrimary ? null : quiet(getString(R.string.hosted_limit_check_again_button), Ui.DIM, check);
            // the sheet is the system's settings and is called that, as on the home page (SystemPage.settingsLabel); "Details" in
            // faint 14 sp was taken for a footnote
            TextView settings = quiet(getString(R.string.system_page_settings_label, sys.name), Ui.DIM, this::details);
            settings.setTextSize(16);
            if (checkAgain != null) {
                checkAgain.setTextSize(16);
            }
            linkRow(checkAgain, settings);
        }
        // the state's own sentence, and what was cut short on the page, are the first things Details says
        stateSentence = sentence;
        stateMore = new ArrayList<>(more);
        more.clear();

        // a session on a made-up port has ended (or its start failed): the app asks by itself, once for that session
        if (!madeUpAsked && PortStatusReport.askByItself(prefs.lastStartMadeUp(), prefs.lastStartAt(), prefs.reportedAt(),
                prefs.askedFor(), st.sessionOpen)) {
            madeUpAsked = true;
            box.post(this::askHowItWent);
        }
        noteSessionSaid(s, st);
    }

    /** The state's sentence for the Details sheet (what the page's old paragraph said). */
    private String stateSentence = "";
    private List<String> stateMore = new ArrayList<>();

    private static String lower(String s) {
        String t = s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
        // "This build's ..." reads as a continuation; "SHA ..." or "A55 ..." keep their capitals
        if (t.length() > 1 && Character.isUpperCase(t.charAt(0)) && Character.isLowerCase(t.charAt(1))) {
            return Character.toLowerCase(t.charAt(0)) + t.substring(1);
        }
        return t;
    }

    /** The one device of the state page for StageView; it draws only, and the page tells it the rest. */
    private android.graphics.Bitmap lastShot;
    private boolean lastShotRead;

    private static final class StageFace implements HomeSystem {
        private final boolean present;
        private final HostedSystem sys;

        StageFace(boolean present, HostedSystem sys) {
            this.present = present;
            this.sys = sys;
        }

        @Override public String name() {
            return sys.name;
        }

        @Override public int[] tint() {
            return sys.ios27() ? TINT : MacHomeSystem.TINT;
        }

        @Override public Device device() {
            return sys.ios27() ? Device.IPHONE : Device.MAC;
        }

        @Override public android.graphics.Bitmap thumbnail() {
            return null;
        }

        @Override public boolean present() {
            return present;
        }

        @Override public SystemLine line() {
            return null;
        }

        @Override public void onButton() {
        }

        @Override public void onLink(SystemLine.Link link) {
        }

        @Override public boolean hasDetails() {
            return false;
        }

        @Override public String detailText() {
            return "";
        }

        @Override public List<Row> detailRows() {
            return new ArrayList<>();
        }

        @Override public void setListener(Runnable l) {
        }
    }

    // -- the Details sheet of the state page

    /**
     * Every setting and fact the page used to carry, one tap down: what the next start takes (a tap flips one, in place; not
     * while a session is open), the last session, this phone, the development tools, the report, the warnings and the removal.
     */
    private void details() {
        final RootedJob.State s = RootedJob.state();
        if (s.status == null || s.check == null) {
            return;
        }
        final RootedStatus st = s.status;
        final RootedCheck ck = s.check;
        String sentence = stateSentence.isEmpty() ? getString(R.string.rooted_details_fallback_body, sys.shortName)
                : stateSentence;
        final Sheet sh = Sheet.with(this).title(getString(R.string.system_page_settings_label, sys.name)).text(sentence);
        for (String t : stateMore) {
            if (!t.equals(sentence)) {
                sh.text(t);
            }
        }
        openSheet = sh;
        sheetThen = null;
        sh.onClosed(() -> {
            Runnable go = sheetThen;
            sheetThen = null;
            openSheet = null;
            if (go != null && !isFinishing() && !isDestroyed()) {
                go.run();
            }
        });
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        startSettings(list, st.sessionOpen);
        lastSession(list, s, st);
        thisPhone(list, ck, st);
        if (RootedDev.on(this)) {
            devTools(list, st);
        }
        section(list, getString(R.string.rooted_more_label));
        if (PortStatusReport.menuEntry(prefs.lastStartAt())
                || PortStatusReport.quietLine(prefs.lastStartAt(), prefs.reportedAt(), st.sessionOpen)) {
            sheetRow(list, getString(R.string.rooted_send_report_row), "", "", true, Ui.TEXT, this::report);
        }
        sheetRow(list, getString(R.string.rooted_read_warnings_again_link), "", "", true, Ui.TEXT, () -> {
            warningsAgain = true;
            render(RootedJob.state());
        });
        if (RootedRemove.menuEntry(prefs.grantedBefore(), prefs.lastStartAt(), prefs.stageKnown())) {
            sheetRow(list, DetailText.noEllipsis(RootedRemove.MENU_ITEM), "", "", true, Ui.RED, this::askRemove);
        }
        sh.view(list);
        sh.show();
    }

    /** "iOS" or "macOS": the first word of the system's name, as its image set is called. */
    private String os() {
        return sys.name.replaceAll(" .*", "");
    }

    private void section(LinearLayout list, String label) {
        TextView t = Ui.sectionLabel(this, label);
        t.setTag("label");
        t.setPadding(0, dp(list.getChildCount() == 0 ? 10 : 24), 0, dp(2));
        list.addView(t, new LinearLayout.LayoutParams(-1, -2));
    }

    /**
     * A hairline row of the sheet: @title, an optional dim @sub line, @value at the right, a chevron. @go closes the sheet and
     * then runs (so a dialog it opens is not behind it); null makes it a plain fact. The row's layout is returned (its value
     * is child 1 when there is one).
     */
    private LinearLayout sheetRow(LinearLayout list, String title, String sub, String value, boolean chevron, int color, Runnable go) {
        View.OnClickListener click = go == null ? null : v -> {
            sheetThen = go;
            if (openSheet != null) {
                openSheet.close();
            }
        };
        return sheetRow(list, title, sub, value, chevron && go != null, color, click);
    }

    private LinearLayout sheetRow(LinearLayout list, String title, String sub, String value, boolean chevron, int color,
            View.OnClickListener click) {
        View last = list.getChildCount() == 0 ? null : list.getChildAt(list.getChildCount() - 1);
        if (last != null && !"label".equals(last.getTag())) {
            Ui.line(this, list, 0, 0);
        }
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout r = Ui.listRow(this, title, value, chevron, color, null);
        wrap.addView(r);
        if (!sub.isEmpty()) {
            r.setPadding(0, dp(10), 0, dp(2));
            TextView t = new TextView(this);
            t.setText(sub);
            t.setTextSize(12.5f);
            t.setTextColor(Ui.DIM);
            t.setLineSpacing(dp(1.5f), 1f);
            t.setPadding(0, 0, 0, dp(10));
            wrap.addView(t);
        }
        if (click != null) {
            android.util.TypedValue tv = new android.util.TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
            wrap.setBackgroundResource(tv.resourceId);
            wrap.setOnClickListener(click);
        }
        list.addView(wrap, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    /** A setting that a tap flips in place: the value changes under the finger and the page behind is drawn again. */
    private void toggleRow(LinearLayout list, String title, String sub, boolean sessionOpen, java.util.function.Supplier<String> value,
            Runnable change) {
        final LinearLayout[] row = new LinearLayout[1];
        row[0] = sheetRow(list, title, sub, value.get(), false, Ui.TEXT, sessionOpen ? null : (View.OnClickListener) v -> {
            change.run();
            ((TextView) row[0].getChildAt(1)).setText(value.get());
            shownKey = "";
            render(RootedJob.state());
        });
    }

    /**
     * What the next start takes (RootedPrefs, sent to root as the start's word, RootedLauncher.screen): the render size,
     * the frame rate, the frame counter and the mobile network. A tap flips one; not while a session is open. Each says in
     * one line what it does (the longer explanation of each was on the page; the lines are cut from it).
     */
    private void startSettings(LinearLayout list, boolean sessionOpen) {
        final String os = sys.shortName;
        section(list, getString(R.string.rooted_when_starts_section, sys.name));
        toggleRow(list, getString(R.string.duo_screen_label), getString(R.string.rooted_screen_sub), sessionOpen,
                () -> getString(prefs.fast(sys) ? R.string.rooted_screen_fast_value : R.string.rooted_screen_full_value),
                () -> prefs.setFast(sys, !prefs.fast(sys)));
        toggleRow(list, getString(R.string.rooted_frame_rate_row), RootedPrefs.frameRateLine(sys), sessionOpen,
                () -> getString(prefs.hz60(sys) ? R.string.duo_frame_rate_60_label : R.string.duo_frame_rate_panel_label),
                () -> prefs.setHz60(sys, !prefs.hz60(sys)));
        toggleRow(list, getString(R.string.rooted_frame_counter_row), getString(R.string.rooted_frame_counter_sub), sessionOpen,
                () -> getString(prefs.fps(sys) ? R.string.settings_toggle_on : R.string.settings_toggle_off),
                () -> prefs.setFps(sys, !prefs.fps(sys)));
        toggleRow(list, getString(R.string.rooted_mobile_network_row), getString(R.string.rooted_mobile_network_sub, os), sessionOpen,
                () -> getString(prefs.cell(sys) ? R.string.settings_toggle_on : R.string.settings_toggle_off),
                () -> prefs.setCell(sys, !prefs.cell(sys)));
        toggleRow(list, getString(R.string.rooted_ram_lock_row), getString(R.string.rooted_ram_lock_sub, os), sessionOpen,
                () -> getString(prefs.ramLock(sys) ? R.string.settings_toggle_on : R.string.settings_toggle_off),
                () -> prefs.setRamLock(sys, !prefs.ramLock(sys)));
        toggleRow(list, HostedPrefs.FAST_MEMORY_TITLE, HostedPrefs.fastMemoryLine(sys), sessionOpen,
                () -> HostedPrefs.fastMemoryLabel(prefs.fastMemory(sys)), () -> prefs.setFastMemory(sys, !prefs.fastMemory(sys)));
        // only a phone with a hinge has a second panel to choose
        if (getPackageManager().hasSystemFeature("android.hardware.sensor.hinge_angle")) {
            toggleRow(list, getString(R.string.hosted_panel_quick_display_label), getString(R.string.rooted_display_sub), sessionOpen,
                    () -> getString(prefs.coverScreen() ? R.string.rooted_display_cover_value : R.string.rooted_display_inner_value),
                    () -> prefs.setCoverScreen(!prefs.coverScreen()));
        }
        if (sys == HostedSystem.MACOS) {
            macInputRows(list, sessionOpen);
        }
        TextView n = new TextView(this);
        n.setText(sessionOpen ? getString(R.string.rooted_next_start_running_note, os) : getString(R.string.rooted_next_start_note));
        n.setTextSize(12.5f);
        n.setTextColor(Ui.FAINT);
        n.setPadding(0, dp(8), 0, 0);
        list.addView(n, new LinearLayout.LayoutParams(-1, -2));
    }

    /**
     * macOS's rows of the same section, in the order of the screen's use: the keyboard on the screen and its look, then the
     * trackpad and its pointer speed. The sheet is not built again at a tap, so every row is always there.
     */
    private void macInputRows(LinearLayout list, boolean sessionOpen) {
        toggleRow(list, getString(R.string.rooted_mac_keyboard_row), getString(R.string.rooted_mac_keyboard_sub), sessionOpen,
                () -> getString(prefs.macKeyboard() ? R.string.settings_toggle_on : R.string.settings_toggle_off),
                () -> prefs.setMacKeyboard(!prefs.macKeyboard()));
        lookRow(list, sessionOpen);
        toggleRow(list, getString(R.string.rooted_mac_trackpad_row), getString(R.string.rooted_mac_trackpad_sub), sessionOpen,
                () -> getString(prefs.macTrackpad() ? R.string.settings_toggle_on : R.string.settings_toggle_off),
                () -> prefs.setMacTrackpad(!prefs.macTrackpad()));
        speedRow(list, sessionOpen);
    }

    /** The keyboard's look: its name on the right, and under the title the three looks drawn small; a tap on one chooses it. */
    private void lookRow(LinearLayout list, boolean sessionOpen) {
        final LinearLayout r = sheetRow(list, getString(R.string.rooted_mac_keyboard_look_row), "",
                MacKeyboardLook.name(prefs.macKeyboardLook()), false, Ui.TEXT, (Runnable) null);
        r.setPadding(0, dp(10), 0, dp(2));
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        final char[] looks = {MacKeyboardLook.SILVER, MacKeyboardLook.BLACK, MacKeyboardLook.GLASS};
        final MacKeyboardPreview[] pics = new MacKeyboardPreview[looks.length];
        final TextView[] names = new TextView[looks.length];
        for (int i = 0; i < looks.length; i++) {
            final char l = looks[i];
            boolean chosen = l == prefs.macKeyboardLook();
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            pics[i] = new MacKeyboardPreview(this, l);
            pics[i].choose(chosen);
            item.addView(pics[i], new LinearLayout.LayoutParams(-1, dp(64)));
            names[i] = Ui.text(this, item, MacKeyboardLook.name(l), 12.5f, chosen ? Ui.TEXT : Ui.DIM);
            names[i].setPadding(0, dp(6), 0, 0);
            item.setContentDescription(getString(R.string.rooted_mac_keyboard_look_desc, MacKeyboardLook.name(l)));
            if (!sessionOpen) {
                item.setOnClickListener(v -> {
                    prefs.setMacKeyboardLook(l);
                    for (int k = 0; k < looks.length; k++) {
                        pics[k].choose(looks[k] == l);
                        names[k].setTextColor(looks[k] == l ? Ui.TEXT : Ui.DIM);
                    }
                    ((TextView) r.getChildAt(1)).setText(MacKeyboardLook.name(l));
                });
            } else {
                item.setAlpha(0.6f);
            }
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, -2, 1f);
            ilp.leftMargin = i == 0 ? 0 : dp(10);
            strip.addView(item, ilp);
        }
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.bottomMargin = dp(12);
        list.addView(strip, slp);
    }

    /** A row with a slider under it: the trackpad's pointer speed, kept as the finger moves it. */
    private void speedRow(LinearLayout list, boolean sessionOpen) {
        final LinearLayout r = sheetRow(list, getString(R.string.controller_pointer_speed_label), "",
                getString(R.string.controller_percent_value, prefs.macSpeed()), false, Ui.TEXT, (Runnable) null);
        r.setPadding(0, dp(10), 0, dp(2));
        SeekBar bar = new SeekBar(this);
        bar.setMax((RootedPrefs.MAC_SPEED_MAX - RootedPrefs.MAC_SPEED_MIN) / RootedPrefs.MAC_SPEED_STEP);
        bar.setProgress((prefs.macSpeed() - RootedPrefs.MAC_SPEED_MIN) / RootedPrefs.MAC_SPEED_STEP);
        bar.setProgressTintList(ColorStateList.valueOf(Ui.TEXT));
        bar.setThumbTintList(ColorStateList.valueOf(Ui.TEXT));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.FAINT));
        bar.setEnabled(!sessionOpen);
        bar.setContentDescription(getString(R.string.rooted_mac_pointer_speed_desc));
        bar.setPadding(dp(8), dp(8), dp(8), dp(12));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (fromUser) {
                    prefs.setMacSpeed(RootedPrefs.MAC_SPEED_MIN + progress * RootedPrefs.MAC_SPEED_STEP);
                    ((TextView) r.getChildAt(1)).setText(getString(R.string.controller_percent_value, prefs.macSpeed()));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        });
        list.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    }

    /** What the phone, the port and the staged image set and runtime are: facts, no taps. */
    private void thisPhone(LinearLayout list, RootedCheck ck, RootedStatus st) {
        section(list, getString(R.string.rooted_on_this_phone_section));
        RootedDevice.Phone ph = RootedDevice.here();
        sheetRow(list, getString(R.string.rooted_phone_row), "", ph.model + " (" + ph.soc + ")", false, Ui.TEXT, (Runnable) null);
        sheetRow(list, getString(R.string.rooted_root_row), "", getString(R.string.rooted_root_allowed_value), false, Ui.TEXT, (Runnable) null);
        PortFlags portFlags = RootedDevice.flagsHere();
        if (portFlags != null) {
            if (portFlags.port.auto) {
                sheetRow(list, getString(R.string.rooted_port_row), StartChoice.portNote(portFlags), MadePort.portWords(portFlags.port),
                        false, Ui.TEXT, (Runnable) null);
                sheetRow(list, getString(R.string.rooted_port_from_row), "", getString(R.string.rooted_port_from_phone_value),
                        false, Ui.TEXT, (Runnable) null);
            } else {
                sheetRow(list, getString(R.string.rooted_port_row), StartChoice.portNote(portFlags),
                        portFlags.port.name + ", " + portFlags.port.tier, false, Ui.TEXT, (Runnable) null);
                sheetRow(list, getString(R.string.rooted_port_from_row), "",
                        portFlags.port.fromGithub()
                                ? getString(R.string.rooted_port_from_github_value, StartChoice.fetchedDate(portFlags.port.fetchedAt),
                                        portFlags.port.revision)
                                : getString(R.string.rooted_port_from_app_value),
                        false, Ui.TEXT, (Runnable) null);
            }
        }
        sheetRow(list, getString(R.string.rooted_image_set_row, os()),
                ck.image == null ? getString(R.string.rooted_image_set_missing_sub, sys.name) : "",
                ck.image == null ? getString(R.string.rooted_state_not_ready_word)
                : os() + " " + ck.image.version + " (" + ck.image.build + ")" + (ck.image.bytes > 0 ? ", " + bytes(ck.image.bytes) : ""),
                false, Ui.TEXT, (Runnable) null);
        sheetRow(list, getString(R.string.rooted_runtime_row),
                ck.runtime == null ? getString(R.string.rooted_runtime_missing_sub) : "",
                ck.runtime == null ? getString(R.string.rooted_runtime_missing_value) : ck.runtime.version, false, Ui.TEXT, (Runnable) null);
        sheetRow(list, getString(R.string.rooted_session_row), "",
                st.sessionOpen ? (st.sessionState == null ? getString(R.string.hosted_panel_open_button)
                        : getString(R.string.rooted_session_open_state_value, st.sessionState))
                        : getString(R.string.rooted_session_none_value),
                false, Ui.TEXT, (Runnable) null);
    }

    /** Development builds only: the tools of RootedDev and this build's own preflight. None of them starts a session. */
    private void devTools(LinearLayout list, RootedStatus st) {
        section(list, getString(R.string.rooted_dev_section));
        // what each does is said by the question it opens
        Runnable setUp = st.sessionOpen ? null : this::askSetUp;
        Runnable bootScreen = st.sessionOpen ? null : this::askBootScreen;
        sheetRow(list, getString(R.string.rooted_dev_preflight_row), "", getString(R.string.rooted_dev_run_value), true, Ui.TEXT, setUp);
        sheetRow(list, getString(R.string.rooted_dev_boot_screen_row), "", getString(R.string.hosted_panel_show_button), true, Ui.TEXT, bootScreen);
    }

    /** The page says how the session that was started ended: no notice is owed for it any more. */
    private void noteSessionSaid(RootedJob.State s, RootedStatus st) {
        RootedPrefs kept = new RootedPrefs(this);
        // the system that session was (kept with the record of the start): its name in the words below
        final HostedSystem ran = kept.lastSessionSystem();
        if (kept.sessionPending() && st.answered && !st.sessionOpen && st.lastReturn != null && st.lastReturnAt >= kept.sessionAt()) {
            RootedReturnNote.said(this);
        }
        // the home page's "Last run" line, when the return's broadcast did not reach the app (the phone restarted, or the app was ended)
        if (st.answered && !st.sessionOpen && st.lastReturn != null) {
            RootedReturnReceiver.keepLastRun(this, new RootedReturn.Outcome(st.lastReturn, st.lastReturnAt, st.lastReturnDetail),
                    st.lastCause, ran);
        }
        // the return's numbers for the works report (a return that restarted the phone could not send them): no session open, one that ended
        if (st.answered && !st.sessionOpen && st.lastReturn != null && st.lastRun != null) {
            final RootedReturn.Run run = st.lastRun;
            Quiet.run(this, "rooted works report", () -> WorksReport.keepRooted(this, ran, run));
        }
    }

    /** How the last session ended and its logs: a section of the sheet, once there has been one. */
    private void lastSession(LinearLayout list, RootedJob.State s, RootedStatus st) {
        if (st.lastReturn == null && (s.logs == null || s.logs.isEmpty())) {
            return;
        }
        // the system that session was (kept with the record of the start): its name in the words below
        final HostedSystem ran = prefs.lastSessionSystem();
        section(list, getString(R.string.rooted_last_session_section));
        if (st.lastReturn != null) {
            sheetRow(list, RootedLogs.returnLine(st.lastReturn),
                    st.lastReturn.equals("failsafe") && st.lastReturnDetail != null ? st.lastReturnDetail : "",
                    st.lastReturnAt > 0 ? when(st.lastReturnAt) : "", false, Ui.TEXT, (Runnable) null);
            // why it came back and whether the guest had started, in the words of the system that session was
            if (st.lastCause != null && !st.sessionOpen) {
                sheetRow(list, RootedReturn.why(st.lastCause, ran), RootedReturn.booted(st.lastCause, ran), "", false, Ui.TEXT, (Runnable) null);
            }
        }
        String ending = "";
        if (s.logs != null) {
            for (RootedLogs.Log e : s.logs) {
                if (e.id.equals("session") || ending.isEmpty() && e.id.startsWith("xnuhost-")) {
                    ending = RootedLogs.howEnded(e.lastLines, ran);
                    if (e.id.equals("session")) {
                        break;
                    }
                }
            }
        }
        if (!ending.isEmpty()) {
            sheetRow(list, ending, "", "", false, Ui.TEXT, (Runnable) null);
        }
        if (s.logs != null) {
            for (final RootedLogs.Log e : s.logs) {
                sheetRow(list, e.heading(ran), "", bytes(e.length) + (e.changedSec > 0 ? "  \u00b7  " + when(e.changedSec) : ""), true,
                        Ui.TEXT, () -> RootedJob.openLog(this, e.id));
            }
        } else {
            sheetRow(list, getString(R.string.rooted_session_logs_row), "", getString(R.string.rooted_session_logs_read_value),
                    true, Ui.TEXT, () -> RootedJob.readLogs(this));
        }
    }

    private void logPage(RootedJob.State s) {
        final String heading = RootedLogs.heading(s.openLog, prefs.lastSessionSystem());
        title(heading, 22).setTextSize(25);
        final List<String> lines = s.openLines == null ? new ArrayList<String>() : s.openLines;
        final String all = String.join("\n", lines);
        // a file to share, and the way back to the page: quiet, the text is what this page is for
        linkRow(quiet(getString(R.string.logs_share_file_button), Ui.DIM, () -> CrashReport.shareFile(this, heading, all)),
                quiet(getString(R.string.logs_save_file_button), Ui.DIM, () -> CrashReport.saveFile(this, all)),
                quiet(getString(R.string.common_close), Ui.DIM, RootedJob::closeLog));
        if (s.busy()) {
            busyLine(s, 14);
            return;
        }
        TextView body = new TextView(this);
        body.setText(all.isEmpty() ? getString(R.string.rooted_log_empty_body) : all);
        body.setTextSize(11);
        body.setTextColor(0xffcfcfcf);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextIsSelectable(true);
        body.setPadding(dp(12), dp(10), dp(12), dp(10));
        body.setBackground(Ui.round(this, 0xff111113, 12));
        box.addView(body, Ui.top(dp(10)));
    }

    // -- what asks first


    private void askSetUp() {
        new Ask(this)
                .setTitle(getString(R.string.rooted_dev_setup_title))
                .setMessage(getString(R.string.rooted_dev_setup_message, RootedLauncher.STAGE, sys.name))
                .setPositiveButton(getString(R.string.rooted_dev_setup_button), (d, w) -> RootedJob.setUp(this, sys))
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show();
    }

    private void askBootScreen() {
        new Ask(this)
                .setTitle(getString(R.string.rooted_dev_boot_title))
                .setMessage(getString(R.string.rooted_dev_boot_message, RootedDev.BOOT_SECONDS))
                .setPositiveButton(getString(R.string.hosted_panel_show_button), (d, w) -> RootedJob.bootScreenAlone(this, RootedDev.BOOT_SECONDS))
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show();
    }

    private void askStart() {
        String busy = RootedBusy.now(this);
        if (busy != null) {
            new Ask(this)
                    .setTitle(getString(R.string.home_not_now_button))
                    .setMessage(busy)
                    .setPositiveButton(getString(R.string.common_ok), null)
                    .show();
            return;
        }
        // a start that would erase the store is asked first (HostedStoreSeed); the start asks the same rule again. Another
        // system's store: the start's own rule (RootedJob.startIos) refuses one that would be erased
        if (sys.ios27()) {
            HostedSeedAsk.before(this, this::askStartNow);
        } else {
            askStartNow();
        }
    }

    private void askStartNow() {
        // the guest's RAM by this phone's memory (RootedMemory): too little to start is said here, before Android is touched
        long memTotal = RootedMemory.memTotalBytes();
        String memNote = RootedMemory.note(memTotal, sys);
        if (!RootedMemory.startable(memTotal, sys)) {
            new Ask(this).setTitle(getString(R.string.rooted_low_memory_title, sys.name)).setMessage(memNote)
                    .setPositiveButton(getString(R.string.common_ok), null).show();
            return;
        }
        PortFlags flags = RootedDevice.flagsHere();
        String portNote = flags == null ? "" : StartChoice.portNote(flags);
        Ask start = new Ask(this)
                .setTitle(getString(R.string.rooted_start_title, sys.name))
                .setMessage(getString(R.string.rooted_start_message)
                        + (memNote == null ? "" : "\n\n" + memNote)
                        + (portNote.isEmpty() ? "" : "\n\n" + portNote))
                .setNegativeButton(getString(R.string.common_cancel), null);
        if (flags != null && flags.warns()) {
            if (flags.port.auto) {
                start.setNeutralButton(StartChoice.REQUEST_PORT, (d, w) -> PortRequestFlow.forNewPort(this));
            } else {
                start.setNeutralButton(StartChoice.REQUEST_UPDATE,
                        (d, w) -> PortRequestFlow.forUpdate(this, flags.port, StartChoice.warnText(flags)));
            }
        }
        String startLabel = getString(R.string.mac_home_start_title, sys.name);
        if (RootedDev.on(this)) {
            // a first switch test: unchecked every time, so that it never sticks to a later start
            final CheckBox back = new CheckBox(this);
            back.setText(getString(R.string.rooted_dev_auto_return_checkbox, RootedDev.RETURN_FIRST, sys.name));
            back.setTextColor(Ui.TEXT);
            LinearLayout pad = new LinearLayout(this);
            pad.setPadding(dp(20), dp(6), dp(20), 0);
            pad.addView(back);
            start.setView(pad);
            start.setPositiveButton(startLabel,
                    (d, w) -> RootedJob.startIos(this, sys, versionCode, back.isChecked() ? RootedDev.RETURN_FIRST : 0));
        } else {
            start.setPositiveButton(startLabel, (d, w) -> RootedJob.startIos(this, sys, versionCode, 0));
        }
        start.show();
    }

    private void askBack() {
        new Ask(this)
                .setTitle(getString(R.string.rooted_back_title))
                .setMessage(getString(R.string.rooted_back_message))
                .setPositiveButton(getString(R.string.rooted_back_button), (d, w) -> RootedJob.back(this))
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show();
    }

    // -- words

    private static String bytes(long b) {
        if (b < 1024) {
            return b + " B";
        }
        double v = b / 1024.0;
        String[] u = {"KB", "MB", "GB", "TB"};
        int i = 0;
        while (v >= 1000 && i < u.length - 1) {
            v /= 1024;
            i++;
        }
        return String.format(Locale.ROOT, v >= 100 ? "%.0f %s" : "%.1f %s", v, u[i]);
    }

    private static String when(long epochSec) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(epochSec * 1000));
    }
}
