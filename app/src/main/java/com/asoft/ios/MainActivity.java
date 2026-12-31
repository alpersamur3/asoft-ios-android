package com.asoft.ios;

import android.content.DialogInterface;
import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * The home screen (DESIGN.md, home B): a top bar (the small logo, the name, the gear with the app's own entries), the
 * stage with ONE device, the selected system (iOS 27, macOS, watchOS, iOS 16: the ones the build lists), drawn with its real last
 * screen; a swipe on the stage changes the system. Under it the system's name, one state line, one primary button and one link
 * (SystemPage). What the old cards held beyond that is in each system's Details sheet. At the bottom a strip with one small
 * device per system selects the same way (SystemStrip); the engine test and the app's few settings are behind the gear.
 */
public class MainActivity extends Activity {
    /** The crash notification's extra (CrashReport): the record's id, whose report this screen opens. */
    static final String EXTRA_CRASH = "crash";

    private static final int BG = Color.BLACK, LINE = 0xff26262a, TEXT = 0xfff5f5f7, DIM = 0xff8e8e93, FAINT = 0xff636366,
            LINK = 0xff6cb2ff, RED = 0xffff5a50, GREEN = 0xff32d74b, ORANGE = 0xffff9f0a;

    private LinearLayout box, home;
    private FrameLayout root;
    private SystemPage homePage;
    private HostedPanel hosted;
    private MacHomeSystem mac;
    /** watchOS 27 and iOS 16 on the hosted engine: a page each, from the moment their folder is on the phone (HostedGuestPanel.shown). */
    private HostedGuestPanel hostedWatch, hosted16, hosted7, hostedDuo, hostedVision;
    private RecordNotice recordNotice;
    private TextView footer;
    /** The home's one quiet line (QuietLine) and what it chooses from: the update, a record the user has not seen, the CPU's state. */
    private TextView quiet;
    private UpdateCheck.Notice updateNotice;
    private CrashReport.Record unseenRecord;
    private String powerText;
    private List<QuietLine.Item> quietItems = new ArrayList<>();
    /** What an older version's QEMU systems left on the phone (OldQemuInstall), read off the UI thread in onResume. */
    private volatile List<OldQemuInstall.Found> oldInstalls = new ArrayList<>();
    /** "Not now" hides the notice until the app's next start (a new process). */
    private static boolean oldInstallsHidden;
    /** The names of the systems the home page shows now: it is rebuilt only when these change. */
    private String frontKey = "";
    /**
     * The clock check again every 10 s while this screen shows: at onResume the phone has just
     * lifted its CPU cap for the app's launch (A71: 2.21 GHz then, 1.56 a few seconds later).
     */
    private final Runnable powerRecheck = new Runnable() {
        @Override
        public void run() {
            showPowerWarning();
            quiet.postDelayed(this, 10_000);
        }
    };
    /** Power saving switched while this screen shows: the warning follows it. */
    private final android.content.BroadcastReceiver powerChanged = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context c, Intent i) {
            showPowerWarning();
        }
    };
    /**
     * While this screen shows: the panels follow what runs (a start, a turn off, a setup), and the settings rows
     * the pairing (WadbPairService). Only a change draws the panels again.
     */
    private String shown = "";
    private final Runnable follow = new Runnable() {
        @Override
        public void run() {
            // (a crash record comes a moment after an end, from its own thread: its notice counts as a change)
            String now = SetupService.busy() + " " + SetupService.state.step + SetupService.state.pct + SetupService.state.paused + " "
                    + CrashReport.pendingKey(MainActivity.this) + " " + HostedService.state();
            if (!now.equals(shown)) {
                shown = now;
                refresh();
            } else {
                // (the minutes of a run move without a change of state: the pages read them again)
                updateFront();
            }
            footer.postDelayed(this, 1500);
        }
    };

    // -- the pieces the screen is built from

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** The surface of a panel or a group: a little lighter at its top, a hairline around it. */
    private GradientDrawable surface(float radiusDp) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0xff19191c, 0xff111113});
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(Math.max(1, dp(0.75f)), LINE);
        return g;
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView text(LinearLayout to, String s, float sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        to.addView(t);
        return t;
    }

    private static LinearLayout.LayoutParams top(LinearLayout.LayoutParams lp, int px) {
        lp.topMargin = px;
        return lp;
    }

    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    /** A panel's one main action: a light capsule, or (@outline) only its edge, for what is not there yet. */
    private TextView capsule(String s, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(15);
        t.setTypeface(MEDIUM);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(38));
        t.setMinWidth(dp(92));
        t.setPadding(dp(20), dp(8), dp(20), dp(8));
        t.setOnClickListener(l);
        return t;
    }

    private void fill(TextView capsule, boolean outline) {
        GradientDrawable g = round(outline ? Color.TRANSPARENT : TEXT, 19);
        if (outline) {
            g.setStroke(dp(1.2f), 0xff6e6e73);
        }
        capsule.setTextColor(outline ? TEXT : 0xff0b0b0d);
        capsule.setBackground(new RippleDrawable(ColorStateList.valueOf(outline ? 0x30ffffff : 0x30000000), g, round(Color.WHITE, 19)));
    }

    private TextView link(String s, int color, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(14.5f);
        t.setTextColor(color);
        t.setPadding(dp(14), dp(9), dp(8), dp(9));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x28ffffff), null, round(Color.WHITE, 14)));
        t.setOnClickListener(l);
        return t;
    }

    private TextView banner(int bg, int color) {
        TextView t = new TextView(this);
        t.setTextSize(14);
        t.setTextColor(color);
        t.setLineSpacing(dp(1.5f), 1f);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        t.setBackground(round(bg, 18));
        return t;
    }

    /** The stage's height range (SystemPage gives it the page's free height inside it): a device up to about 330 dp tall when there is room. */
    private static final int MIN_STAGE_DP = 220, MAX_STAGE_DP = 400;

    /** The top bar: the small logo and the name, and at the right the gear (the app's own entries). */
    private LinearLayout topBar(String title) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(20), dp(10), dp(8), dp(4));
        bar.addView(Ui.logo(this, 30));
        TextView name = text(bar, title, 17, TEXT);
        name.setTypeface(Ui.SEMI);
        name.setPadding(dp(10), 0, 0, 0);
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        ImageView more = new ImageView(this);
        more.setImageResource(R.drawable.ic_home_settings);     // the gear: the app's own entries
        more.setColorFilter(DIM);
        more.setScaleType(ImageView.ScaleType.CENTER);
        more.setContentDescription(getString(R.string.home_menu_desc));
        more.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30ffffff), null, round(Color.WHITE, 22)));
        more.setOnClickListener(v -> openMenu());
        bar.addView(more, new LinearLayout.LayoutParams(dp(44), dp(44)));
        return bar;
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        DevNight.apply(this);
        if (HostArch.notArm(android.os.Build.SUPPORTED_ABIS)) {
            notArmDialog();
        }
        // edge to edge: the status and navigation bars' insets pad the whole page, so nothing sits under them
        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            v.setPadding(0, ins.getSystemWindowInsetTop(), 0, ins.getSystemWindowInsetBottom());
            return ins;
        });
        setContentView(root);
        if (Onboarding.shouldShow(this)) {
            startActivity(new Intent(this, OnboardingActivity.class));
        } else if (saved == null && WhatsNew.shouldShow(this)) {
            // someone who had an older version: what changed, once (a fresh install is only marked)
            startActivity(new Intent(this, WhatsNewActivity.class));
        }

        home = new LinearLayout(this);
        home.setOrientation(LinearLayout.VERTICAL);
        home.addView(topBar(Brand.NAME));
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(4), 0, dp(8));
        scroll.addView(box, new FrameLayout.LayoutParams(-1, -2));
        home.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(home, new FrameLayout.LayoutParams(-1, -1));

        // a setup that failed or the app's own end the user has not seen yet (RecordNotice) shows in the quiet line below
        recordNotice = new RecordNotice(this, null, r -> {
            unseenRecord = r;
            refreshQuiet();
        });

        // iOS 27 (the hosted mode, in a build that carries its engine) is the front system: it runs on the phone's own chip
        if (HostedDevice.panelShown(this)) {
            hosted = new HostedPanel(this);
            mac = new MacHomeSystem(this);
        }
        if (HostedDevice.carried(this)) {
            hostedWatch = new HostedGuestPanel(this, HostedSystem.WATCHOS);
            hosted16 = new HostedGuestPanel(this, HostedSystem.IOS16);
            hosted7 = new HostedGuestPanel(this, HostedSystem.IOS7);
            hostedDuo = new HostedGuestPanel(this, HostedSystem.DUO);
            hostedVision = new HostedGuestPanel(this, HostedSystem.VISIONOS);
        }
        homePage = new SystemPage(this, MIN_STAGE_DP, MAX_STAGE_DP);
        homePage.setOnSelected(name -> HomeChoice.keep(this, name, homePage.selectedHasVersions()));
        homePage.setRemembered(HomeChoice.version(this));
        box.addView(homePage, new LinearLayout.LayoutParams(-1, 0, 1f));

        // the app's own quiet line, kept attached (the follow loop runs on it); it is read in the menu
        footer = text(box, "", 12.5f, FAINT);
        footer.setVisibility(View.GONE);

        // the home's one quiet line, above the strip
        quiet = new TextView(this);
        quiet.setTextSize(12.5f);
        quiet.setTextColor(DIM);
        quiet.setGravity(Gravity.CENTER);
        quiet.setPadding(dp(24), dp(10), dp(24), dp(10));
        quiet.setLineSpacing(dp(1.5f), 1f);
        quiet.setVisibility(View.GONE);
        quiet.setOnClickListener(v -> quietTapped());
        home.addView(quiet, new LinearLayout.LayoutParams(-1, -2));
        // the strip of small devices (one per system) is the selector; its own hairline is above it
        home.addView(homePage.strip(), new LinearLayout.LayoutParams(-1, -2));

        updateFront();
        root.requestApplyInsets();

        if (saved == null) {
            showCrashOf(getIntent());
        }
    }

    /** The gear: the app's own entries (today's settings rows, Logs, Credits, Set up a system), same handlers. */
    private void openMenu() {
        boolean can = MemoryCleaner.supported(this);
        String on = getString(R.string.settings_toggle_on), off = getString(R.string.settings_toggle_off);
        Sheet s = Sheet.with(this).title(getString(R.string.settings_title)).text(footer.getText().toString());
        // what the quiet line did not have room for (an update, a stopped run, the CPU's state) is here, most important first
        for (int i = 1; i < quietItems.size(); i++) {
            final QuietLine.Item it = quietItems.get(i);
            String shown = it.text.contains(". Tap") ? it.text.substring(0, it.text.indexOf(". Tap")) : it.text;
            s.row(shown, "", () -> {
                if ("update".equals(it.key)) {
                    showUpdateSheet();
                } else {
                    doQuiet(it.key);
                }
            }, it.color);
        }
        if (updateNotice != null && !quietItems.isEmpty() && "update".equals(quietItems.get(0).key)) {
            s.row(getString(R.string.home_about_update_row), "", this::showUpdateSheet);
        }
        if (unseenRecord != null) {
            s.row(getString(R.string.home_mark_notices_seen_row), "", () -> {
                CrashReport.seenAll(this);
                recordNotice.look();
            });
        }
        s.row(getString(R.string.settings_free_memory_title), can ? MemoryCleaner.enabled(this) ? on : off
                : getString(R.string.settings_free_memory_pair_first), this::toggleFreeRam);
        s.row(getString(R.string.settings_keep_screen_title), SetupService.keepScreen(this) ? on : off, this::toggleSetupScreen);
        // (HoldRule.SWITCH_LABEL is a shared label, not this screen's: it stays as it is)
        s.row(HoldRule.SWITCH_LABEL, SetupService.heatWait(this) ? on : off, this::toggleHeatWait);
        if (WirelessAdb.supported()) {
            String pairing = WadbPairService.state;
            s.row(getString(R.string.settings_wadb_title), pairing != null ? getString(R.string.settings_wadb_pairing)
                    : !WirelessAdb.paired(this) ? getString(R.string.settings_wadb_not_paired)
                    : WirelessAdb.refused(this) ? getString(R.string.settings_wadb_pair_again) : WirelessAdb.connected() ? getString(R.string.settings_wadb_connected)
                    : WirelessAdb.switchedOn(this) == 0 ? getString(R.string.settings_wadb_paired_off) : getString(R.string.settings_wadb_paired),
                    this::wirelessDebugging);
        }
        // (a system's own settings are in its Details; the setup's are here)
        if (android.os.Build.VERSION.SDK_INT >= 26 && getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            // (SmallWindow.label is shared with each system's own panel: it stays as it is)
            s.row(getString(R.string.settings_setup_window_title), SmallWindow.label(SetupService.smallWindow(this)), this::toggleSetupWindow);
        }
        s.row(getString(R.string.settings_updates_title), UpdateCheck.enabled(this) ? on : off, () -> {
            UpdateCheck.setEnabled(this, !UpdateCheck.enabled(this));
            showUpdate();
            UpdateCheck.check(this, this::showUpdate);
        });
        s.row(getString(R.string.settings_setup_system_title), "", () -> startActivity(new Intent(this, SetupActivity.class)));
        int records = CrashReport.files(this).size();
        s.row(getString(R.string.settings_logs_title), records == 0 ? ""
                : getResources().getQuantityString(R.plurals.settings_logs_records, records, records),
                () -> startActivity(new Intent(this, LogsActivity.class)));
        s.row(getString(R.string.settings_whats_new_title), WhatsNewText.VERSION,
                () -> startActivity(new Intent(this, WhatsNewActivity.class).putExtra(WhatsNewActivity.EXTRA_AGAIN, true)));
        s.row(getString(R.string.settings_credits_title), "", () -> startActivity(new Intent(this, CreditsActivity.class)));
        s.show();
    }

    // -- the home page's systems

    /**
     * Every system the page lists, in order: iOS 27 (a build that carries its engine), macOS beside it while the build shows it
     * (Brand.MACOS_ON_HOME), then watchOS and iOS 16 (HostedGuestPanel.shown: whenever the build carries the engine, set up or not) and iOS 7 (only with its set on the phone). The stage shows one at a time; the strip at the
     * bottom has one small device per kind, and the iPhone's versions are above each other (HomeGroups).
     */
    private List<HomeSystem> systems() {
        List<HomeSystem> l = new ArrayList<>();
        if (hosted != null) {
            l.add(hosted);
        }
        if (Brand.MACOS_ON_HOME && mac != null && mac.shown()) {
            l.add(mac);
        }
        if (hostedWatch != null && HostedGuestPanel.shown(this, HostedSystem.WATCHOS)) {
            l.add(hostedWatch);
        }
        if (hosted16 != null && HostedGuestPanel.shown(this, HostedSystem.IOS16)) {
            l.add(hosted16);
        }
        if (hosted7 != null && HostedGuestPanel.shown(this, HostedSystem.IOS7)) {
            l.add(hosted7);
        }
        if (hostedDuo != null && HostedGuestPanel.shown(this, HostedSystem.DUO)) {
            l.add(hostedDuo);
        }
        if (hostedVision != null && HostedGuestPanel.shown(this, HostedSystem.VISIONOS)) {
            l.add(hostedVision);
        }
        return l;
    }

    private void updateFront() {
        List<HomeSystem> front = systems();
        StringBuilder k = new StringBuilder();
        for (HomeSystem s : front) {
            k.append(s.name()).append('|');
        }
        if (!k.toString().equals(frontKey)) {
            frontKey = k.toString();
            // the first time: the system that ran last (HomeChoice); later the one selected stays
            homePage.setSystems(front, homePage.selectedName() == null ? HomeChoice.forHome(this, front) : null);
        } else {
            homePage.refresh();
        }
    }
    @Override
    public void onBackPressed() {
        super.onBackPressed();
    }

    /** Opened again from the crash notification (CLEAR_TOP | SINGLE_TOP): its report. */
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        showCrashOf(i);
    }

    /** The report of the crash notification @i came from (its record, else the newest). */
    private void showCrashOf(Intent i) {
        if (i == null || !i.hasExtra(EXTRA_CRASH)) {
            return;
        }
        String id = i.getStringExtra(EXTRA_CRASH);
        i.removeExtra(EXTRA_CRASH);
        CrashReport.show(this, CrashReport.byId(this, id));
    }

    @Override
    protected void onResume() {
        super.onResume();
        android.content.IntentFilter f = new android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(powerChanged, f, RECEIVER_NOT_EXPORTED);   // a system broadcast still comes
        } else {
            registerReceiver(powerChanged, f);
        }
        shown = "";
        scanOldInstalls();
        follow.run();
        showUpdate();
        UpdateCheck.check(this, this::showUpdate);
        quiet.postDelayed(powerRecheck, 3_000);
        if (hosted != null) {
            hosted.resume();
            mac.resume();
        }
        if (hostedWatch != null) {
            hostedWatch.resume();
            hosted16.resume();
            hosted7.resume();
            hostedDuo.resume();
            hostedVision.resume();
        }
    }

    @Override
    protected void onPause() {
        unregisterReceiver(powerChanged);
        if (hosted != null) {
            hosted.pause();
            mac.pause();
        }
        if (hostedWatch != null) {
            hostedWatch.pause();
            hosted16.pause();
            hosted7.pause();
            hostedDuo.pause();
            hostedVision.pause();
        }
        quiet.removeCallbacks(powerRecheck);
        footer.removeCallbacks(follow);
        super.onPause();
    }

    /** Opens the release page: what the update line's tap, and its sheet's "Get it", do. */
    /** Looks for an older version's QEMU systems (their files, by name), off the UI thread, and says so in the quiet line. */
    private void scanOldInstalls() {
        new Thread(() -> {
            List<OldQemuInstall.Found> found = OldQemuInstall.findAll(getFilesDir());
            runOnUiThread(() -> {
                oldInstalls = found;
                refreshQuiet();
            });
        }, "old-installs").start();
    }

    /** The question before anything is deleted; "Not now" only hides the notice for this start. */
    private void askDeleteOld(String systemName) {
        OldQemuInstall.Found found = null;
        for (OldQemuInstall.Found o : oldInstalls) {
            if (o.system.name().equals(systemName)) {
                found = o;
            }
        }
        if (found == null) {
            return;
        }
        final OldQemuInstall.Found f = found;
        new Ask(this)
                .setTitle(OldQemuText.confirmTitle(f))
                .setMessage(OldQemuText.confirmMessage(f, Brand.NAME))
                .setPositiveButton(R.string.home_old_install_delete_button, (d, w) -> new Thread(() -> {
                    OldQemuInstall.Result r = OldQemuInstall.delete(getFilesDir(), f.system);
                    AppLog.note(this, "old install " + f.system + ": deleted " + r.freedBytes + " bytes, " + r.failures.size() + " failures");
                    runOnUiThread(() -> {
                        Toast.makeText(this, r.ok() ? OldQemuText.done(f, r.freedBytes) : OldQemuText.failed(f, r), Toast.LENGTH_LONG).show();
                        scanOldInstalls();
                    });
                }, "old-install-delete").start())
                .setNegativeButton(R.string.home_not_now_button, (d, w) -> {
                    oldInstallsHidden = true;
                    refreshQuiet();
                })
                .show();
    }

    private void getUpdate() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(UpdateCheck.RELEASE_PAGE)));
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, UpdateCheck.RELEASE_PAGE, Toast.LENGTH_LONG).show();
        }
    }

    /** The update's sheet (from the overflow): its note, "Get it", and "Dismiss" (what the old banner's two links did). */
    private void showUpdateSheet() {
        UpdateCheck.Notice n = updateNotice;
        if (n == null) {
            return;
        }
        Sheet.with(this).title(getString(R.string.home_update_title, n.tag))
                .text(getString(R.string.home_update_current_body, UpdateCheck.version(this)))
                .text(n.text == null ? "" : n.text)
                .button(getString(R.string.home_update_get_button), false, this::getUpdate)
                .link(getString(R.string.home_update_dismiss_link), () -> {
                    UpdateCheck.dismiss(this, n.tag);
                    showUpdate();
                })
                .link(getString(R.string.home_not_now_button), null).show();
    }

    private void showUpdate() {
        showWorks();        // the update check's thread may just have fetched the list of tested phones
        updateNotice = UpdateCheck.toShow(this);
        refreshQuiet();
    }

    private void showPowerWarning() {
        String cap = PowerCheck.capped();
        powerText = PowerCheck.saverOn(this)
                ? (cap != null ? getString(R.string.home_power_saver_cap_body, cap) : getString(R.string.home_power_saver_body))
                : cap != null ? getString(R.string.home_power_cpu_cap_body, cap)
                : null;
        refreshQuiet();
    }

    /** Works out what wants a word (QuietLine), shows the first as the one line, and keeps the rest for the overflow. */
    private void refreshQuiet() {
        if (quiet == null) {
            return;
        }
        List<QuietLine.Item> items = new ArrayList<>();
        UpdateCheck.Notice n = updateNotice;
        if (n != null) {
            items.add(new QuietLine.Item(QuietLine.updateRank(n.level), "update", getString(R.string.home_update_quiet_body, n.tag),
                    n.level == UpdateCheck.CRITICAL ? RED : n.level == UpdateCheck.IMPORTANT ? ORANGE : Ui.LINK));
        }
        if (unseenRecord != null) {
            items.add(new QuietLine.Item(QuietLine.RANK_RECORD, "record", unseenRecord.summary(), RED));
        }
        if (!oldInstallsHidden) {
            for (OldQemuInstall.Found o : oldInstalls) {
                items.add(new QuietLine.Item(QuietLine.RANK_OLD_INSTALL, "old:" + o.system.name(), OldQemuText.notice(o), ORANGE));
            }
        }
        if (powerText != null) {
            items.add(new QuietLine.Item(PowerCheck.saverOn(this) ? QuietLine.RANK_POWER : QuietLine.RANK_CPU, "power", powerText, ORANGE));
        }
        quietItems = QuietLine.order(items);
        if (quietItems.isEmpty()) {
            quiet.setVisibility(View.GONE);
            return;
        }
        QuietLine.Item first = quietItems.get(0);
        android.text.SpannableString s = new android.text.SpannableString(first.text);
        s.setSpan(new android.text.style.ForegroundColorSpan(first.color), 0, Math.min(first.text.length(), QuietLine.firstWordEnd(first.text)),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        quiet.setText(s);
        quiet.setMaxLines(3);
        quiet.setEllipsize(android.text.TextUtils.TruncateAt.END);
        quiet.setVisibility(View.VISIBLE);
    }

    /** What a tap on the quiet line does: what its box did (the update's "Get it", the record's log, the power setting). */
    private void quietTapped() {
        if (!quietItems.isEmpty()) {
            doQuiet(quietItems.get(0).key);
        }
    }

    private void doQuiet(String key) {
        if ("update".equals(key)) {
            getUpdate();
        } else if ("record".equals(key) && unseenRecord != null) {
            startActivity(new Intent(this, LogsActivity.class).putExtra(LogsActivity.EXTRA_ITEM, LogsActivity.RECORD + unseenRecord.id));
        } else if (key.startsWith("old:")) {
            askDeleteOld(key.substring(4));
        } else if ("power".equals(key)) {
            PowerCheck.openSettings(this);
        }
    }

    // -- a panel's button and its "more" corner

    /** An Android emulator on a PC: the engine is arm64 only (HostArch). */
    private void notArmDialog() {
        new Ask(this).setTitle(R.string.setup_not_arm_title).setMessage(HostArch.MESSAGE)
                .setPositiveButton(R.string.common_ok, null).show();
    }

    // -- Saves... (the card menu): a system's saves, with Rename and Delete

    // -- the pages' states

    // -- the app's settings (the menu reads their values when it opens; their handlers below call this to stay in step)

    private void showSettings() {
        // nothing is kept on screen: openMenu builds its rows from the current values
    }

    private void toggleFreeRam() {
        if (!MemoryCleaner.supported(this)) {
            wirelessDebugging();    // Android 14 and later: only through a pairing
            return;
        }
        if (MemoryCleaner.enabled(this)) {
            MemoryCleaner.setEnabled(this, false);
            showSettings();
            return;
        }
        new Ask(this)
                .setTitle(getString(R.string.settings_free_memory_confirm_title))
                .setMessage(getString(R.string.settings_free_memory_confirm_message))
                .setPositiveButton(getString(R.string.common_turn_on), (d, w) -> {
                    MemoryCleaner.setEnabled(this, true);
                    showSettings();
                })
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show();
    }

    /** The setup page's small window (SmallWindow, SetupService.smallWindow): on or off. */
    private void toggleSetupWindow() {
        boolean on = SetupService.smallWindow(this);
        new Ask(this)
                .setTitle(getString(R.string.settings_setup_window_confirm_title, SmallWindow.label(on)))
                .setMessage(SmallWindow.setupExplain())
                .setPositiveButton(getString(on ? R.string.common_turn_off : R.string.common_turn_on), (d, w) -> {
                    SetupService.setSmallWindow(this, !on);
                    showSettings();
                })
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show();
    }

    /**
     * The setups' wait for heat (HoldRule, SetupService.heatWait): a setup pauses while Android says "severe" or
     * worse. Default on; off here, after a dialog that says what it costs, for a phone that reports severe while
     * it is barely warm: then no heat pauses a setup. A running setup follows the change at its next look.
     */
    private void toggleHeatWait() {
        if (!SetupService.heatWait(this)) {
            SetupService.setHeatWait(this, true);
            showSettings();
            return;
        }
        new Ask(this)
                .setTitle(getString(R.string.settings_heat_wait_confirm_title))
                .setMessage(getString(R.string.settings_heat_wait_confirm_message))
                .setPositiveButton(getString(R.string.common_turn_off), (d, w) -> {
                    SetupService.setHeatWait(this, false);
                    showSettings();
                })
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show();
    }

    private void toggleSetupScreen() {
        if (SetupService.keepScreen(this)) {
            SetupService.setKeepScreen(this, false);
            showSettings();
            return;
        }
        new Ask(this)
                .setTitle(getString(R.string.settings_keep_screen_confirm_title))
                .setMessage(getString(R.string.settings_keep_screen_confirm_message))
                .setPositiveButton(getString(R.string.common_turn_on), (d, w) -> {
                    SetupService.setKeepScreen(this, true);
                    showSettings();
                })
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show();
    }

    /**
     * The pairing with this phone's Wireless debugging (WirelessAdb): what it is for and how it goes, or, once
     * paired, how it stands, a test and the way out.
     */
    void wirelessDebugging() {
        if (!WirelessAdb.supported()) {
            return;
        }
        if (WadbPairService.running()) {
            new Ask(this)
                    .setTitle(getString(R.string.settings_wadb_pairing_title))
                    .setMessage(WadbPairService.state)
                    .setPositiveButton(getString(R.string.settings_wadb_open_developer_options_button), (d, w) -> openDeveloperOptions())
                    .setNeutralButton(getString(R.string.settings_wadb_type_code_button), (d, w) -> typePairingCode())
                    .setNegativeButton(getString(R.string.common_close), null)
                    .show();
            return;
        }
        if (WirelessAdb.paired(this) && !WirelessAdb.refused(this)) {
            new Ask(this)
                    .setTitle(getString(R.string.settings_wadb_title))
                    .setMessage(getString(R.string.settings_wadb_status_message, WirelessAdb.status(this)))
                    .setPositiveButton(getString(R.string.settings_wadb_test_button), (d, w) -> testWirelessAdb())
                    .setNeutralButton(getString(R.string.settings_wadb_unpair_button), (d, w) -> new Thread(() -> {
                        // closing the adb connection writes to its TLS socket: never on the main thread (A#110,
                        // NetworkOnMainThreadException from AdbConnection.close)
                        WirelessAdb.unpair(this);
                        runOnUiThread(() -> {
                            if (isFinishing()) {
                                return;
                            }
                            showSettings();
                            Toast.makeText(this, getString(R.string.settings_wadb_unpaired_toast), Toast.LENGTH_LONG).show();
                        });
                    }, "wadb-unpair").start())
                    .setNegativeButton(getString(R.string.common_close), null)
                    .show();
            return;
        }
        new Ask(this)
                .setTitle(getString(R.string.settings_wadb_pair_title))
                .setMessage(getString(R.string.settings_wadb_pair_message))
                .setPositiveButton(getString(R.string.settings_wadb_pair_button), (d, w) -> startPairing())
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show();
    }

    /**
     * "Type the code here" while a pairing runs: the six digits of Settings' pairing dialog (and its port, when the
     * service has not found it) typed in the app, for phones whose notification has no reply field and for split screen.
     * The service pairs with them as it does for the notification's reply; its port and its search stay as they are.
     */
    private void typePairingCode() {
        if (!WadbPairService.running()) {
            Toast.makeText(this, getString(R.string.settings_wadb_not_running_toast), Toast.LENGTH_LONG).show();
            return;
        }
        boolean askPort = !WadbPairService.portFound;
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, Ui.dp(this, 8), pad, 0);
        android.widget.EditText code = new android.widget.EditText(this);
        code.setHint(getString(R.string.settings_wadb_code_hint));
        code.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        code.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(12)});
        box.addView(code);
        android.widget.EditText port = new android.widget.EditText(this);
        port.setHint(getString(R.string.settings_wadb_port_hint));
        port.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        port.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(6)});
        if (askPort) {
            box.addView(port);
        }
        Ask.Shown dlg = new Ask(this)
                .setTitle(getString(R.string.settings_wadb_code_title))
                .setMessage(getString(askPort ? R.string.settings_wadb_code_port_message : R.string.settings_wadb_code_message))
                .setView(box)
                .setPositiveButton(getString(R.string.settings_wadb_pair_button), null)
                .setNegativeButton(getString(R.string.common_cancel), null)
                .create();
        dlg.show();
        // (the dialog stays open on a wrong entry, so that it can be corrected)
        dlg.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            PairingInput in = PairingInput.parse(code.getText().toString(), askPort ? port.getText().toString() : "", askPort);
            if (!in.ok()) {
                (in.portError ? port : code).setError(in.error);
                return;
            }
            if (!WadbPairService.running()) {
                dlg.dismiss();
                return;
            }
            WadbPairService.type(this, in.code, in.port);
            dlg.dismiss();
            Toast.makeText(this, getString(R.string.settings_wadb_pairing), Toast.LENGTH_SHORT).show();
        });
    }

    private void startPairing() {
        // the code goes into a notification: Android 13 and later ask the user for those first
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, 7);
            return;
        }
        WadbPairService.start(this);
        showSettings();
        openDeveloperOptions();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == HostedWalkMode.REQ_CAMERA) {
            HostedWalkMode.answered(this, results);
            return;
        }
        if (code == VisionCameraMode.REQ_CAMERA) {
            VisionCameraMode.answered(this, results);
            return;
        }
        if (code == HostedVrRemote.REQ_BLUETOOTH) {
            HostedVrRemote.answered(this);
            return;
        }
        if (code != 7) {
            return;
        }
        if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            startPairing();
        } else {
            Toast.makeText(this, getString(R.string.settings_wadb_notifications_toast),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void openDeveloperOptions() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (RuntimeException e) {
            Toast.makeText(this, getString(R.string.settings_wadb_developer_options_toast), Toast.LENGTH_LONG).show();
        }
    }

    /** One "am kill-all" through the pairing, with the memory before and after. */
    private void testWirelessAdb() {
        Toast.makeText(this, getString(R.string.settings_wadb_testing_toast), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            android.app.ActivityManager am = getSystemService(android.app.ActivityManager.class);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            long before = mi.availMem >> 20;
            String said;
            try {
                WirelessAdb.shell(this, "am kill-all", 30_000);
                Thread.sleep(1500);
                am.getMemoryInfo(mi);
                said = getString(R.string.settings_wadb_test_ok_message, before, (mi.availMem >> 20));
            } catch (IOException e) {
                said = getString(R.string.settings_wadb_test_failed_message,
                        WirelessAdb.lastError != null ? WirelessAdb.lastError : e.getMessage());
            } catch (InterruptedException e) {
                return;
            }
            AppLog.note(this, "wireless adb test: " + said);
            String text = said;
            runOnUiThread(() -> {
                showSettings();
                if (!isFinishing()) {
                    new Ask(this).setTitle(getString(R.string.settings_wadb_title)).setMessage(text)
                            .setPositiveButton(getString(R.string.common_ok), null).show();
                }
            });
        }, "wadb-test").start();
    }

    /** The works report's offer: worked out off the UI thread, then each page is told (its Details has the entry while it stands). */
    /** "today 23:00", "yesterday 23:00" or "9 Nov, 23:00" of a record's "2026-11-09 23:00:51" (Logs and the crash notices use it). */
    static String nice(String date) {
        try {
            java.time.LocalDateTime t = java.time.LocalDateTime.parse(date.substring(0, 16).replace(' ', 'T'));
            java.time.LocalDate today = java.time.LocalDate.now();
            String time = String.format(java.util.Locale.ROOT, "%02d:%02d", t.getHour(), t.getMinute());
            if (t.toLocalDate().equals(today)) {
                return "today " + time;
            }
            if (t.toLocalDate().equals(today.minusDays(1))) {
                return "yesterday " + time;
            }
            return t.getDayOfMonth() + " " + t.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH) + ", " + time;
        } catch (RuntimeException e) {
            return date.length() >= 16 ? date.substring(5, 16) : date;
        }
    }

    private void showWorks() {
        WorksReport.refresh(this, () -> {
            homePage.refresh();
        });
    }

    /** What each system is doing. */
    private void refresh() {
        showWorks();
        showPowerWarning();
        footer.setText(getString(R.string.home_footer_status, Brand.NAME, UpdateCheck.version(this),
                String.format(java.util.Locale.ROOT, "%.1f", getFilesDir().getUsableSpace() / 1e9)));
        updateFront();
    }
}





