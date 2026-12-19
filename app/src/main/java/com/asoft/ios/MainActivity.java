package com.asoft.ios;

import android.app.Activity;
import android.app.AlertDialog;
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
import java.util.List;

/**
 * The home screen: the devices on this phone. Each system (iOS 26, iOS 16, watchOS) is its device, drawn with
 * what its screen last showed (DeviceView), its state in a line, and the one thing to do next as its button;
 * what is rarely needed (a boot without the save, its screen and memory, erasing or removing it) is behind its "more"
 * corner. Under the devices the few settings of the app itself, and the engine test for comparing phones.
 */
public class MainActivity extends Activity {
    /** The crash notification's extra (CrashReport): the record's id, whose report this screen opens. */
    static final String EXTRA_CRASH = "crash";

    private static final int BG = Color.BLACK, LINE = 0xff26262a, TEXT = 0xfff5f5f7, DIM = 0xff8e8e93, FAINT = 0xff636366,
            LINK = 0xff6cb2ff, RED = 0xffff5a50, GREEN = 0xff32d74b, ORANGE = 0xffff9f0a;

    /** One system's panel. */
    private final class Panel {
        final int os;
        LinearLayout root;
        DeviceView device;
        View dot;
        TextView status, detail, primary, secondary, back, menu;
        /** iOS 26 only: "Install an .ipa…" and the one line of the apps added that way (Ipa26.apps). */
        TextView ipa, apps;
        /** "Works on this phone? Add it to the list of tested phones." (WorksReport.offered) */
        TextView works;
        /** "Report this crash", while the system's last end was its own (CrashReport.pendingFor). */
        TextView report;
        /** The picture on the device, and the file's time it was read at. */
        Bitmap shot;
        long shotTime;

        Panel(int os) {
            this.os = os;
        }
    }

    private LinearLayout box;
    private final Panel p26 = new Panel(Guest.IOS26), p16 = new Panel(Guest.IOS16), pWatch = new Panel(Guest.WATCH);
    private TextView hint, powerWarn, freeRamValue, setupScreenValue, heatWaitValue, wadbValue, setupWindowValue, updateValue, logsValue, footer, engineLog;
    private LinearLayout updateBar, advanced;
    private TextView updateText, updateNote, updateGet, updateDismiss;
    /**
     * The clock check again every 10 s while this screen shows: at onResume the phone has just
     * lifted its CPU cap for the app's launch (A71: 2.21 GHz then, 1.56 a few seconds later).
     */
    private final Runnable powerRecheck = new Runnable() {
        @Override
        public void run() {
            showPowerWarning();
            powerWarn.postDelayed(this, 10_000);
        }
    };
    /** Power saving switched while this screen shows: the warning follows it. */
    private final android.content.BroadcastReceiver powerChanged = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context c, Intent i) {
            showPowerWarning();
        }
    };
    private final Runnable engineRefresh = new Runnable() {
        @Override
        public void run() {
            File f = new File(getExternalFilesDir(null), EngineService.LOG);
            try {
                if (f.exists() && engineLog.getVisibility() == View.VISIBLE && advanced.getVisibility() == View.VISIBLE) {
                    String[] lines = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n");
                    int from = Math.max(0, lines.length - 30);
                    String text = String.join("\n", java.util.Arrays.copyOfRange(lines, from, lines.length));
                    // only a change draws again: setText every second re-laid the page out and pulled the scroll
                    // position (and the selection) back to the log while it was being read
                    if (!text.equals(engineLog.getText().toString())) {
                        engineLog.setText(text);
                    }
                }
            } catch (IOException e) {
                if (!e.toString().equals(engineLog.getText().toString())) {
                    engineLog.setText(e.toString());
                }
            }
            engineLog.postDelayed(this, 1000);
        }
    };
    /**
     * While this screen shows: the panels follow what runs (a start, a turn off, a setup), and the settings rows
     * the pairing (WadbPairService). Only a change draws the panels again: their saves come from qemu-img.
     */
    private String shown = "";
    private final Runnable follow = new Runnable() {
        @Override
        public void run() {
            // (a crash record comes a moment after QEMU's end, from its own thread: its notice counts as a change)
            String now = Guest.running() + " " + Guest.state + " " + Guest.os(MainActivity.this) + " " + Guest.saving() + " "
                    + SetupService.busy() + " " + SetupService.state.step + SetupService.state.pct + SetupService.state.paused + " "
                    + Guest.startError + " " + CrashReport.pendingKey(MainActivity.this);
            if (!now.equals(shown)) {
                shown = now;
                refresh();
            } else {
                showSettings();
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

    private LinearLayout buildPanel(Panel c, String name, int kind, int[] tint) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(dp(18), dp(18), dp(12), dp(18));
        root.setBackground(surface(26));
        c.root = root;

        c.device = new DeviceView(this, kind, tint);
        c.device.setOnClickListener(v -> primaryAction(c.os));
        root.addView(c.device, new LinearLayout.LayoutParams(dp(80), dp(kind == DeviceView.WATCH ? 132 : 164)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
        clp.leftMargin = dp(18);
        root.addView(col, clp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(head, name, 21, TEXT);
        title.setTypeface(MEDIUM);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        c.menu = new TextView(this);
        c.menu.setText("⋯");        // the "more" corner
        c.menu.setTextSize(22);
        c.menu.setTextColor(DIM);
        c.menu.setGravity(Gravity.CENTER);
        c.menu.setContentDescription("More for " + name);
        c.menu.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30ffffff), null, round(Color.WHITE, 20)));
        c.menu.setOnClickListener(v -> showMenu(c));
        head.addView(c.menu, new LinearLayout.LayoutParams(dp(40), dp(40)));
        col.addView(head);

        LinearLayout st = new LinearLayout(this);
        st.setOrientation(LinearLayout.HORIZONTAL);
        st.setGravity(Gravity.CENTER_VERTICAL);
        c.dot = new View(this);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dlp.rightMargin = dp(8);
        st.addView(c.dot, dlp);
        c.status = text(st, "", 14.5f, DIM);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(-1, -2);
        stlp.rightMargin = dp(8);
        col.addView(st, stlp);

        c.detail = text(col, "", 12.5f, DIM);
        c.detail.setLineSpacing(dp(1.5f), 1f);
        LinearLayout.LayoutParams dtl = top(new LinearLayout.LayoutParams(-1, -2), dp(8));
        dtl.rightMargin = dp(8);
        c.detail.setLayoutParams(dtl);

        c.report = link("Report this crash", RED, v -> {
            if (v.getTag() instanceof CrashReport.Record) {
                CrashReport.show(this, (CrashReport.Record) v.getTag());
            }
        });
        c.report.setTextSize(13.5f);
        c.report.setPadding(0, dp(8), dp(8), dp(2));
        c.report.setVisibility(View.GONE);
        col.addView(c.report, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        c.primary = capsule("", v -> primaryAction(c.os));
        actions.addView(c.primary, new LinearLayout.LayoutParams(-2, -2));
        c.secondary = link("Turn off", RED, v -> askTurnOff());
        c.secondary.setVisibility(View.GONE);
        actions.addView(c.secondary, new LinearLayout.LayoutParams(-2, -2));
        col.addView(actions, top(new LinearLayout.LayoutParams(-1, -2), dp(14)));

        c.back = link("", LINK, v -> goBack(c.os, (Guest.Snap) v.getTag()));
        c.back.setTextSize(13.5f);
        c.back.setPadding(0, dp(10), dp(8), dp(2));
        c.back.setVisibility(View.GONE);
        col.addView(c.back, new LinearLayout.LayoutParams(-2, -2));

        c.ipa = link("Install an .ipa…", LINK, v -> installIpa());
        c.ipa.setTextSize(13.5f);
        c.ipa.setPadding(0, dp(10), dp(8), dp(2));
        c.ipa.setVisibility(View.GONE);
        col.addView(c.ipa, new LinearLayout.LayoutParams(-2, -2));
        c.apps = text(col, "", 12.5f, FAINT);
        c.apps.setVisibility(View.GONE);
        // the works report's one quiet line (WorksReport), shown only while the home screen's offer for this system stands
        c.works = link("Works on this phone? Add it to the list of tested phones.", LINK, v -> WorksReport.show(this, c.os, this::showWorks));
        c.works.setTextSize(13.5f);
        c.works.setPadding(0, dp(10), dp(8), dp(2));
        c.works.setVisibility(View.GONE);
        col.addView(c.works, new LinearLayout.LayoutParams(-2, -2));
        return root;
    }

    /** iOS 27, the hosted XNU mode: a panel that follows itself (HostedPanel), in a build that carries its engine. */
    private boolean buildHostedPanel() {
        if (HostedDevice.panelShown(this)) {
            box.addView(new HostedPanel(this), new LinearLayout.LayoutParams(-1, -2));
            return true;
        }
        return false;
    }

    /** A rounded group of rows. */
    private LinearLayout group(LinearLayout to, int topPx) {
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setBackground(surface(22));
        g.setClipToOutline(true);
        to.addView(g, top(new LinearLayout.LayoutParams(-1, -2), topPx));
        return g;
    }

    /** A row in a group: its name on the left, its value (the returned view) on the right; a thin line above all but the first. */
    private TextView row(LinearLayout group, String label, View.OnClickListener l) {
        if (group.getChildCount() > 0) {
            View line = new View(this);
            line.setBackgroundColor(LINE);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.75f)));
            lp.leftMargin = dp(18);
            group.addView(line, lp);
        }
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(18), dp(14), dp(16), dp(14));
        r.setMinimumHeight(dp(54));
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        r.setBackgroundResource(tv.resourceId);
        r.setOnClickListener(l);
        TextView name = text(r, label, 16, TEXT);
        name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        TextView value = text(r, "", 15, DIM);
        value.setGravity(Gravity.END);
        value.setMaxWidth(dp(170));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-2, -2);
        vlp.leftMargin = dp(12);
        value.setLayoutParams(vlp);
        TextView chevron = text(r, "›", 19, FAINT);
        chevron.setPadding(dp(8), 0, 0, dp(2));
        group.addView(r);
        return value;
    }

    private void heading(LinearLayout to, String s) {
        TextView t = text(to, s, 13, DIM);
        t.setTypeface(MEDIUM);
        t.setPadding(dp(18), dp(30), dp(18), dp(10));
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

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        DevNight.apply(this);
        if (HostArch.notArm(android.os.Build.SUPPORTED_ABIS)) {
            notArmDialog();
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFitsSystemWindows(true);
        scroll.setVerticalScrollBarEnabled(false);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(20), dp(16), dp(28));
        scroll.addView(box);
        setContentView(scroll);
        if (Onboarding.shouldShow(this)) {
            startActivity(new Intent(this, OnboardingActivity.class));
        }

        // the logo's iPhone and the name
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher_foreground);
        logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        brand.addView(logo, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(names, "ASoftware", 25, TEXT);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        title.setLetterSpacing(-0.01f);
        text(names, "iPhone and Apple Watch software, on this phone", 13, DIM);
        brand.addView(names);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.leftMargin = -dp(8);
        blp.bottomMargin = dp(18);
        box.addView(brand, blp);

        addUpdateBar();
        // a setup that failed or the app's own end the user has not seen yet (RecordNotice): asks for its log
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
        nlp.bottomMargin = dp(12);
        box.addView(new RecordNotice(this, null).view(), nlp);
        // nothing set up yet: the panels below say what each needs; this says where to begin
        hint = text(box, "Nothing is set up yet. Tap Set up on iOS 26 or iOS 16 below: it downloads from Apple and is built on this phone.",
                14, DIM);
        hint.setLineSpacing(dp(1.5f), 1f);
        hint.setPadding(dp(4), 0, dp(4), dp(14));
        hint.setVisibility(View.GONE);
        // power saving slows iOS several times over: say so above everything else
        powerWarn = banner(0xff241b0b, ORANGE);
        powerWarn.setOnClickListener(v -> PowerCheck.openSettings(this));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, -2);
        wlp.bottomMargin = dp(12);
        box.addView(powerWarn, wlp);
        powerWarn.setVisibility(View.GONE);

        // iOS 27 (the hosted mode, in a build that carries its engine) goes first: it is the one that runs on the phone itself
        boolean hostedFirst = buildHostedPanel();
        box.addView(buildPanel(p26, "iOS 26", DeviceView.ISLAND, new int[] {0xff5a9bff, 0xff4a5df0, 0xff5b36cf}),
                hostedFirst ? top(new LinearLayout.LayoutParams(-1, -2), dp(12)) : new LinearLayout.LayoutParams(-1, -2));
        box.addView(buildPanel(p16, "iOS 16", DeviceView.HOME, new int[] {0xff5ad1c8, 0xff2f8fe0, 0xff3a56c9}),
                top(new LinearLayout.LayoutParams(-1, -2), dp(12)));
        box.addView(buildPanel(pWatch, "watchOS", DeviceView.WATCH, null), top(new LinearLayout.LayoutParams(-1, -2), dp(12)));

        heading(box, getString(R.string.settings_title));
        LinearLayout settings = group(box, 0);
        freeRamValue = row(settings, getString(R.string.settings_free_memory_title), v -> toggleFreeRam());
        setupScreenValue = row(settings, getString(R.string.settings_keep_screen_title), v -> toggleSetupScreen());
        // (HoldRule.SWITCH_LABEL is a shared label, not this screen's: it stays as it is)
        heatWaitValue = row(settings, HoldRule.SWITCH_LABEL, v -> toggleHeatWait());
        wadbValue = row(settings, getString(R.string.settings_wadb_title), v -> wirelessDebugging());
        ((View) wadbValue.getParent()).setVisibility(WirelessAdb.supported() ? View.VISIBLE : View.GONE);
        // (a system's own settings, its small window among them, are in its panel's menu; the setup's are here)
        setupWindowValue = row(settings, getString(R.string.settings_setup_window_title), v -> toggleSetupWindow());
        ((View) setupWindowValue.getParent()).setVisibility(hasSmallWindow() ? View.VISIBLE : View.GONE);
        updateValue = row(settings, getString(R.string.settings_updates_title), v -> {
            UpdateCheck.setEnabled(this, !UpdateCheck.enabled(this));
            showUpdate();
            UpdateCheck.check(this, this::showUpdate);
        });
        row(settings, getString(R.string.settings_setup_system_title), v -> startActivity(new Intent(this, SetupActivity.class)));
        logsValue = row(settings, getString(R.string.settings_logs_title), v -> startActivity(new Intent(this, LogsActivity.class)));
        row(settings, getString(R.string.settings_credits_title), v -> startActivity(new Intent(this, CreditsActivity.class)));
        row(settings, getString(R.string.settings_engine_test_title), v -> advanced.setVisibility(advanced.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));

        advanced = new LinearLayout(this);
        advanced.setOrientation(LinearLayout.VERTICAL);
        advanced.setVisibility(View.GONE);
        advanced.setPadding(dp(4), dp(12), dp(4), 0);
        box.addView(advanced);
        text(advanced, "Runs iOS-style code on this phone's CPU the way iOS 16 does here, and reports its speed: "
                + "useful when trying another phone. Its log opens with a tap; there it can be copied and shared.",
                13, DIM).setPadding(dp(14), 0, dp(14), dp(12));
        TextView run = capsule("Run the engine test", v -> {
            EngineService.start(this, 2, 2, 120);
            engineLog.setVisibility(View.VISIBLE);
        });
        fill(run, true);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2);
        rlp.leftMargin = dp(14);
        advanced.addView(run, rlp);
        engineLog = text(advanced, "", 11, 0xffcfcfcf);
        engineLog.setTypeface(Typeface.MONOSPACE);
        // the preview is not the place to select from: it is rewritten as the test writes, which cleared a
        // selection after a second. A tap opens the same log in Logs, where it can be copied and shared.
        engineLog.setTextIsSelectable(false);
        engineLog.setOnClickListener(v -> startActivity(new Intent(this, LogsActivity.class)
                .putExtra(LogsActivity.EXTRA_ITEM, LogsActivity.RUN + "engine")));
        engineLog.setPadding(dp(12), dp(10), dp(12), dp(10));
        engineLog.setBackground(round(0xff111113, 12));
        engineLog.setLayoutParams(top(new LinearLayout.LayoutParams(-1, -2), dp(12)));
        engineLog.setVisibility(new File(getExternalFilesDir(null), EngineService.LOG).exists() ? View.VISIBLE : View.GONE);
        engineLog.post(engineRefresh);

        footer = text(box, "", 12.5f, FAINT);
        footer.setGravity(Gravity.CENTER);
        footer.setLayoutParams(top(new LinearLayout.LayoutParams(-1, -2), dp(26)));

        if (saved == null) {
            showCrashOf(getIntent());
        }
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
        follow.run();
        showUpdate();
        UpdateCheck.check(this, this::showUpdate);
        powerWarn.postDelayed(powerRecheck, 3_000);
    }

    @Override
    protected void onPause() {
        unregisterReceiver(powerChanged);
        powerWarn.removeCallbacks(powerRecheck);
        footer.removeCallbacks(follow);
        super.onPause();
    }

    /**
     * The notice that a newer release is out, hidden until the check says so: the version line with
     * its two links, and under it the text the release notes may carry for the app.
     */
    private void addUpdateBar() {
        updateBar = new LinearLayout(this);
        updateBar.setOrientation(LinearLayout.VERTICAL);
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(16), dp(6), dp(6), dp(6));
        updateText = text(line, "", 14, 0xff8cc4ff);
        updateText.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        updateGet = link("Get it", 0xff8cc4ff, v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(UpdateCheck.RELEASE_PAGE)));
            } catch (android.content.ActivityNotFoundException e) {
                Toast.makeText(this, UpdateCheck.RELEASE_PAGE, Toast.LENGTH_LONG).show();
            }
        });
        line.addView(updateGet);
        updateDismiss = link("Dismiss", 0xff5f84ad, v -> {
            UpdateCheck.Notice n = UpdateCheck.toShow(this);
            if (n != null) {
                UpdateCheck.dismiss(this, n.tag);
            }
            showUpdate();
        });
        line.addView(updateDismiss);
        updateBar.addView(line);
        // full width under the line, not squeezed beside the links: it can run to a few lines
        updateNote = text(updateBar, "", 13.5f, 0xffd1d1d6);
        updateNote.setPadding(dp(16), 0, dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(12);
        box.addView(updateBar, lp);
        updateBar.setVisibility(View.GONE);
    }

    private void showUpdate() {
        showWorks();        // the update check's thread may just have fetched the list of tested phones
        UpdateCheck.Notice n = UpdateCheck.toShow(this);
        updateBar.setVisibility(n == null ? View.GONE : View.VISIBLE);
        if (n != null) {
            // background, accent, the dimmer Dismiss: the blue it always had, the power warning's
            // amber, or red for a release that fixes something that hurts
            int bg = 0xff0f2136, accent = 0xff8cc4ff, dim = 0xff5f84ad;
            if (n.level == UpdateCheck.CRITICAL) {
                bg = 0xff2a0f0e;
                accent = RED;
                dim = 0xffb0524c;
            } else if (n.level == UpdateCheck.IMPORTANT) {
                bg = 0xff241b0b;
                accent = ORANGE;
                dim = 0xffa87a32;
            }
            updateBar.setBackground(round(bg, 18));
            updateText.setTextColor(accent);
            updateGet.setTextColor(accent);
            updateDismiss.setTextColor(dim);
            updateText.setText(n.tag + " is out (this is " + UpdateCheck.version(this) + ")");
            updateNote.setText(n.text == null ? "" : n.text);
            updateNote.setVisibility(n.text == null ? View.GONE : View.VISIBLE);
        }
        updateValue.setText(UpdateCheck.enabled(this) ? "On" : "Off");
    }

    private void showPowerWarning() {
        String w = PowerCheck.warning(this);
        powerWarn.setText(w == null ? "" : w);
        powerWarn.setVisibility(w == null ? View.GONE : View.VISIBLE);
    }

    /**
     * Runs @go, first asking when power saving is on and iOS is not running yet (a boot or a
     * load then takes several times longer).
     */
    private void whenPowerOk(int os, Runnable start) {
        // (asked once per install, before a start only: not while iOS runs; "Yes" opens the system's dialog and
        // the user taps Start again, since the screen opened next would cover it)
        // (and, when little memory is free, whether to start at all: Android closes the app for low memory, K5)
        Runnable go = Guest.running() ? start : () -> LowMemory.askBeforeStart(this, Guest.osName(os),
                LowMemory.guestNeedBytes(os, Guest.ramMiB(this, os)),
                () -> Battery.askOnce(this, "iOS keeps running while you use other apps", false, start));
        if (Guest.running() || !PowerCheck.saverOn(this)) {
            go.run();
            return;
        }
        String cap = PowerCheck.capped();
        new AlertDialog.Builder(this)
                .setTitle("Power saving is on")
                .setMessage("It slows the CPU" + (cap != null ? " (now " + cap + ")" : "") + ", and iOS runs on "
                        + "the CPU: a boot can take several times longer and apps open slowly. Turn power saving "
                        + "off while you use iOS.")
                .setPositiveButton("Open the setting", (d, w) -> PowerCheck.openSettings(this))
                .setNeutralButton("Start anyway", (d, w) -> go.run())
                .setNegativeButton("Cancel", null)
                .show();
    }

    // -- a panel's button and its "more" corner

    private static String systemName(int os) {
        return os == Guest.WATCH ? "watchOS" : os == Guest.IOS26 ? "iOS 26" : "iOS 16";
    }

    /** An Android emulator on a PC: the engine is arm64 only (HostArch). */
    private void notArmDialog() {
        new AlertDialog.Builder(this).setTitle("Not an ARM phone").setMessage(HostArch.MESSAGE)
                .setPositiveButton("OK", null).show();
    }

    private boolean installed(int os) {
        return os == Guest.WATCH ? WatchProfile.available(this) : os == Guest.IOS26 ? Guest.available26(this) : Guest.available(this);
    }

    private void primaryAction(int os) {
        if (HostArch.notArm(android.os.Build.SUPPORTED_ABIS)) {
            notArmDialog();
            return;
        }
        if (os == Guest.IOS16 && (!Guest.available(this) || SetupState.settingUp(this, Guest.IOS16))) {
            startActivity(new Intent(this, SetupActivity.class));
        } else if (os != Guest.IOS16 && !installed(os)) {
            startActivity(new Intent(this, SetupActivity.class).putExtra(SetupActivity.EXTRA_IOS26, true));  // Setup26Screen
        } else if (installed(os)) {
            open(os);
        }
    }

    /** What is rarely needed for one system: a boot without its save, its screen and memory, erasing or removing it. */
    private void showMenu(Panel c) {
        int os = c.os;
        if (!installed(os)) {
            return;
        }
        PopupMenu m = new PopupMenu(this, c.menu, Gravity.END);
        boolean up = Guest.running() && Guest.os(this) == os;
        if (!up) {
            m.getMenu().add(0, 1, 0, "Boot, not from the save");
        }
        if (os == Guest.IOS26) {
            m.getMenu().add(0, 2, 0, "Screen: " + (Guest.scale26(this) == 2 ? "2x (faster)" : "3x (sharp)"));
        }
        m.getMenu().add(0, 3, 0, "Memory: " + Guest.ramMiB(this, os) / 1024 + " GB");
        m.getMenu().add(0, 9, 0, "Saves…");
        if (hasSmallWindow()) {
            m.getMenu().add(0, 8, 0, SmallWindow.menuItem(Guest.smallWindow(this, os)));
        }
        CrashReport.Record crash = CrashReport.latestFor(this, os);     // (three small files)
        if (crash != null) {
            m.getMenu().add(0, 6, 0, "Report the last crash…");
        }
        if (os == Guest.IOS26) {
            m.getMenu().add(0, 7, 0, "Install an .ipa…");
        }
        // the works report, whenever a good run of this app version is kept: the quiet line under the card has stricter rules
        if (WorksOffer.menuEntry(WorksReport.run(this, WorksReport.guestKey(os)), WorksReport.version(this))) {
            m.getMenu().add(0, 10, 0, WorksOffer.MENU_ITEM);
        }
        m.getMenu().add(0, 4, 0, os == Guest.WATCH ? "Erase the watch…" : "Erase the iPhone…");
        m.getMenu().add(0, 5, 0, "Remove from this phone…");
        m.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 10: WorksReport.show(this, os, this::showWorks); break;
                case 1: bootCold(os); break;
                case 2: chooseScale26(); break;
                case 3: chooseRam(os); break;
                case 4: askErase(os); break;
                case 6: CrashReport.show(this, crash); break;
                case 7: installIpa(); break;
                case 8: toggleSmallWindow(os); break;
                case 9: openSaves(os); break;
                default: askRemove(os);
            }
            return true;
        });
        m.show();
    }

    // -- Saves... (the card menu): a system's saves, with Rename and Delete

    /** Why the saves of @os cannot be listed or deleted now (qemu-img needs the disk free), or null. */
    private String savesBusy(int os) {
        if (Guest.running() && Guest.os(this) == os) {
            return "Close " + (os == Guest.WATCH ? "watchOS" : "iOS") + " first (side bar > Saves > Save and close).";
        }
        if (Ipa26.busy()) {
            return "An .ipa is being installed: wait until it is done.";
        }
        if (SetupService.busy()) {
            return "A setup is running: wait until it is done.";
        }
        return null;
    }

    /** The list comes from qemu-img: read off the UI thread, then shown. */
    private void openSaves(int os) {
        String busy = savesBusy(os);
        if (busy != null) {
            Toast.makeText(this, busy, Toast.LENGTH_LONG).show();
            return;
        }
        new Thread(() -> {
            java.util.List<Guest.Snap> list = Guest.snapshots(this, os);
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    showSaves(os, list);
                }
            });
        }, "saves-list").start();
    }

    private void showSaves(int os, java.util.List<Guest.Snap> list) {
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        android.widget.TextView info = new android.widget.TextView(this);
        info.setText(list.isEmpty() ? "No saves yet." : "Tap a save to rename or delete it.");
        info.setPadding(0, 0, 0, Ui.dp(this, 8));
        box.addView(info);
        AlertDialog[] dialog = new AlertDialog[1];
        for (Guest.Snap snap : list) {
            android.widget.Button row = new android.widget.Button(this);
            row.setAllCaps(false);
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setText(Guest.displayName(this, os, snap) + "\n" + snap.date + " · " + snap.size);
            row.setOnClickListener(v -> {
                dialog[0].dismiss();
                saveActions(os, snap);
            });
            box.addView(row);
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(systemName(os) + " saves")
                .setView(scroll)
                .setPositiveButton("Close", null);
        if (!list.isEmpty()) {
            b.setNeutralButton("Delete all saves", (d, w) -> askDeleteAllSaves(os, list.size()));
        }
        dialog[0] = b.show();
    }

    /** One save: Rename (a display name only: the save keeps its own name in the disk) and Delete. */
    private void saveActions(int os, Guest.Snap snap) {
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(Guest.displayName(this, os, snap))
                .setMessage(snap.date + " · " + snap.size)
                .setNeutralButton("Delete", (d, w) -> askDeleteSave(os, snap))
                .setNegativeButton("Back", (d, w) -> openSaves(os));
        if (SaveNames.renamable(snap.tag)) {
            b.setPositiveButton("Rename", (d, w) -> askRenameSave(os, snap));
        }
        b.show();
    }

    private void askRenameSave(int os, Guest.Snap snap) {
        android.widget.EditText name = new android.widget.EditText(this);
        name.setSingleLine(true);
        name.setText(Guest.displayName(this, os, snap));
        name.setSelection(name.getText().length());
        name.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(SaveNames.MAX)});
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        box.addView(name);
        new AlertDialog.Builder(this)
                .setTitle("Rename the save")
                .setMessage("Only the name shown in the app changes. Empty gives the save its own name back.")
                .setView(box)
                .setPositiveButton("Rename", (d, w) -> {
                    Guest.setSaveName(this, os, snap.tag, name.getText().toString());
                    openSaves(os);
                })
                .setNegativeButton("Cancel", (d, w) -> openSaves(os))
                .show();
    }

    private void askDeleteSave(int os, Guest.Snap snap) {
        new AlertDialog.Builder(this)
                .setTitle("Delete the save \"" + Guest.displayName(this, os, snap) + "\"?")
                .setMessage("It cannot be brought back. The installed system and its own data stay.")
                .setPositiveButton("Delete", (d, w) -> deleteSaves(os, snap.tag))
                .setNegativeButton("Cancel", (d, w) -> openSaves(os))
                .show();
    }

    private void askDeleteAllSaves(int os, int count) {
        new AlertDialog.Builder(this)
                .setTitle("Delete all saves of " + systemName(os) + "?")
                .setMessage((count == 1 ? "The one save goes" : "All " + count + " saves go") + ", the last close among them: the next start boots "
                        + (os == Guest.WATCH ? "the watch" : "iOS") + " instead of loading one. It cannot be brought back. "
                        + "The installed system and its own data stay.")
                .setPositiveButton("Delete all", (d, w) -> deleteSaves(os, null))
                .setNegativeButton("Cancel", (d, w) -> openSaves(os))
                .show();
    }

    /** Deletes the save @tag, or every save of @os when @tag is null: qemu-img, off the UI thread; then the list again. */
    private void deleteSaves(int os, String tag) {
        String busy = savesBusy(os);
        if (busy != null) {
            Toast.makeText(this, busy, Toast.LENGTH_LONG).show();
            return;
        }
        new Thread(() -> {
            String why = tag == null ? Guest.deleteAllSaves(this, os) : Guest.deleteSave(this, os, tag);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                Toast.makeText(this, why == null ? "Deleted" : "Not deleted: " + why, Toast.LENGTH_LONG).show();
                openSaves(os);
            });
        }, "saves-delete").start();
    }

    private void bootCold(int os) {
        if (Ipa26.busy()) {
            Toast.makeText(this, "An .ipa is being installed: wait until it is done.", Toast.LENGTH_LONG).show();
            return;
        }
        if (Guest.running() && Guest.os(this) != os) {
            open(os);       // says to close the other one first
            return;
        }
        whenPowerOk(os, () -> {
            if (!Guest.running()) {
                Guest.select(this, os);
                GuestService.startCold(this);
            }
            startActivity(new Intent(this, ScreenActivity.class));
        });
    }

    private void askErase(int os) {
        boolean watch = os == Guest.WATCH;
        String what = watch ? "watchOS's watch" : os == Guest.IOS26 ? "iOS 26's iPhone" : "iOS 16's iPhone";
        new AlertDialog.Builder(this)
                .setTitle("Erase " + what + "?")
                .setMessage(watch ? "The watch's settings, faces and saves go; it starts as it came. watchOS itself stays."
                        : "Its settings, installed apps and saves go; iOS starts as new. " + systemName(os) + " itself stays.")
                .setPositiveButton("Erase", (d, w) -> {
                    if (Guest.running()) {
                        Toast.makeText(this, "Close " + Guest.osName(Guest.os(this)) + " first (side bar > Saves > Save and close)",
                                Toast.LENGTH_LONG).show();
                    } else {
                        Guest.select(this, os);
                        Guest.erase(this, os);
                        shown = "";
                        refresh();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** "12.3 GB", "450 MB": what a removal gives back. */
    private static String size(long bytes) {
        return bytes >= 1e9 ? String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1e9)
                : String.format(java.util.Locale.ROOT, "%.0f MB", Math.max(1, bytes / 1e6));
    }

    /**
     * Remove from this phone: unlike Erase, @os itself goes, with everything of it (Installer.removal), and its space
     * comes back. The size is measured first (a walk of its files, off the UI thread), then asked.
     */
    private void askRemove(int os) {
        String busy = Installer.cannotRemove(this);
        if (busy != null) {
            Toast.makeText(this, busy, Toast.LENGTH_LONG).show();
            return;
        }
        String name = systemName(os);
        new Thread(() -> {
            Installer.Removal r = Installer.removal(this, os);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                String what = os == Guest.WATCH ? "watchOS itself goes from this phone, with the watch's settings, faces and saves"
                        : name + " itself goes from this phone, with its settings, installed apps and saves";
                new AlertDialog.Builder(this)
                        .setTitle("Remove " + name + " from this phone?")
                        .setMessage(what + (r.shared ? ", and the files it shared with " + (os == Guest.WATCH ? "iOS 26" : "watchOS")
                                + ", which nothing else uses now" : "") + ". That frees about " + size(r.bytes) + ".\n\n"
                                + "To have it again, Set up downloads it from Apple again" + (os == Guest.IOS16 ? " (or your PC sends it)." : "."))
                        .setPositiveButton("Remove", (d, w) -> removeNow(os))
                        .setNegativeButton("Cancel", null)
                        .show();
            });
        }, "remove-size").start();
    }

    private void removeNow(int os) {
        String busy = Installer.cannotRemove(this);
        if (busy != null) {
            Toast.makeText(this, busy, Toast.LENGTH_LONG).show();
            return;
        }
        String name = systemName(os);
        // in front until the files are gone: nothing starts on them meanwhile
        AlertDialog wait = new AlertDialog.Builder(this).setMessage("Removing " + name + "…").setCancelable(false).show();
        new Thread(() -> {
            String said;
            boolean done = false;
            try {
                said = name + " is removed: " + size(Installer.remove(this, os)) + " free again";
                done = true;
            } catch (IOException e) {
                said = e.getMessage();
            }
            String text = said;
            boolean removed = done;
            runOnUiThread(() -> {
                if (isDestroyed()) {
                    return;
                }
                wait.dismiss();
                Toast.makeText(this, text, Toast.LENGTH_LONG).show();
                shown = "";
                refresh();
            });
        }, "remove").start();
    }

    // -- an .ipa into iOS 26 (Ipa26), from its device

    private static final int PICK_IPA = 2;

    /**
     * "Install an .ipa…": says why not when iOS runs or iOS 26 is not ready (Ipa26.refusal), else offers the .ipa files
     * waiting in the import folder (adb push) and a picker.
     */
    private void installIpa() {
        String why = Ipa26.refusal(this);
        if (why != null) {
            new AlertDialog.Builder(this).setTitle("Install an .ipa").setMessage(why).setPositiveButton("OK", null).show();
            return;
        }
        File[] waiting = Ipa26.waiting(this);
        if (waiting.length == 0) {
            pickIpa();
            return;
        }
        String[] names = new String[waiting.length + 1];
        for (int i = 0; i < waiting.length; i++) {
            names[i] = String.format(java.util.Locale.ROOT, "%s (%.0f MB)", waiting[i].getName(), waiting[i].length() / 1e6);
        }
        names[waiting.length] = "Choose a file\u2026";
        new AlertDialog.Builder(this)
                .setTitle("Install an .ipa")
                .setItems(names, (d, i) -> {
                    if (i == waiting.length) {
                        pickIpa();
                        return;
                    }
                    try {
                        askIpa(new FileInputStream(waiting[i]), waiting[i].length(), waiting[i].getName(), waiting[i]);
                    } catch (IOException e) {
                        Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void pickIpa() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_IPA);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK_IPA || res != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri u = data.getData();
        long size = -1;
        String name = "the .ipa";
        try (Cursor c = getContentResolver().query(u, new String[] {OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                if (!c.isNull(0)) {
                    size = c.getLong(0);
                }
                if (!c.isNull(1)) {
                    name = c.getString(1);
                }
            }
        }
        try {
            askIpa(getContentResolver().openInputStream(u), size, name, null);
        } catch (IOException | RuntimeException e) {
            Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    /** Refuses in plain words, else asks once what an .ipa install does, then installs in the background. */
    private void askIpa(InputStream in, long total, String name, File done) {
        String why = Ipa26.refusal(this);
        if (why != null) {
            closeQuietly(in);
            new AlertDialog.Builder(this).setTitle("Install an .ipa").setMessage(why).setPositiveButton("OK", null).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Install " + name + "?")
                .setMessage("The app goes onto iOS 26's disk while iOS is off, so iOS 26 boots at the next start: the first time takes "
                        + "about 7 minutes to the lock screen. Your newest save stays as a way back, but going back to it removes "
                        + "the app again.\n\nApps made for developers work; apps from the App Store only if they are decrypted.")
                .setPositiveButton("Install", (d, w) -> runIpa(in, total, name, done))
                .setNegativeButton("Cancel", (d, w) -> closeQuietly(in))
                .show();
    }

    private static void closeQuietly(InputStream in) {
        try {
            in.close();
        } catch (IOException ignored) {
            // nothing read
        }
    }

    /** The install, in front of a progress box that nothing else can be done behind; its result replaces the box. */
    private void runIpa(InputStream in, long total, String name, File done) {
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(24), dp(8), dp(24), dp(4));
        TextView what = text(body, "Starting\u2026 keep this screen open.", 15, TEXT);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setIndeterminate(true);
        body.addView(bar, top(new LinearLayout.LayoutParams(-1, dp(24)), dp(12)));
        AlertDialog box = new AlertDialog.Builder(this).setTitle("Installing " + name).setView(body).setCancelable(false).show();
        AppExit.begin(this, AppExit.IMPORT, "an .ipa install into iOS 26 was running");
        new Thread(() -> {
            String result;
            boolean ok = false;
            try (InputStream s = in) {
                Ipa26.Result r = Ipa26.install(this, new java.io.BufferedInputStream(s, 1 << 20), total, name, (said, pct) -> runOnUiThread(() -> {
                    bar.setIndeterminate(pct < 0);
                    if (pct >= 0) {
                        bar.setProgress(pct * 10);
                    }
                    what.setText(said + "\u2026");
                }), () -> false);
                if (done != null) {
                    done.delete();
                }
                result = Ipa26.summary(r);
                ok = true;
            } catch (IOException | RuntimeException e) {
                result = "Not installed: " + e.getMessage();
                AppLog.note(this, "ipa install stopped: " + e);
            } finally {
                AppExit.end(this, AppExit.IMPORT);
            }
            String text = result;
            boolean good = ok;
            runOnUiThread(() -> {
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (isDestroyed()) {
                    return;
                }
                box.dismiss();
                shown = "";
                refresh();
                new AlertDialog.Builder(this).setTitle(good ? "Installed" : "Not installed").setMessage(text)
                        .setPositiveButton("OK", null).show();
            });
        }, "ipa-install").start();
    }

    private void askTurnOff() {
        if (Guest.setupOwns()) {
            Toast.makeText(this, SetupOwner.BUSY, Toast.LENGTH_LONG).show();
            return;
        }
        new Thread(() -> {
            // the quick save's time for the text (from QEMU: off the UI thread)
            Guest.Snap quick = Guest.newestQuick(Guest.snapshots(this));
            runOnUiThread(() -> {
                if (isFinishing() || !Guest.running()) {
                    return;
                }
                int os = Guest.os(this);
                new AlertDialog.Builder(this)
                        .setTitle("Turn off " + (os == Guest.WATCH ? "watchOS" : "iOS") + "?")
                        .setMessage(ScreenActivity.turnOffText(this, os, quick))
                        .setPositiveButton("Turn off", (d, w) -> {
                            if (Guest.running() && !Guest.setupOwns()) {
                                GuestService.powerOff(this);
                            }
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
            });
        }, "turn-off-ask").start();
    }

    /** "today 23:00", "yesterday 23:00" or "9 Nov, 23:00" of a save's "2026-11-09 23:00:51". */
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

    /** iOS 26's "Install an .ipa…" (only while it is set up) and the line of the apps added that way. */
    private static void showIpa(Panel c, boolean there, String apps) {
        c.ipa.setVisibility(there ? View.VISIBLE : View.GONE);
        c.apps.setText("Added from .ipa files: " + apps);
        c.apps.setVisibility(there && !apps.isEmpty() ? View.VISIBLE : View.GONE);
    }

    /** Shows @c's way back @snap (null: hides it). */
    private static void showBack(Panel c, Guest.Snap snap) {
        c.back.setTag(snap);
        c.back.setVisibility(snap == null ? View.GONE : View.VISIBLE);
        if (snap != null) {
            c.back.setText("Go back to the save of " + nice(snap.date));
        }
    }

    /** Shows @c's "Report this crash" for @r (null: hides it). */
    private static void showCrash(Panel c, CrashReport.Record r) {
        c.report.setTag(r);
        c.report.setVisibility(r == null ? View.GONE : View.VISIBLE);
    }

    /** The detail's first line for a system whose last end was its own: "Crashed at 23:10: <short cause>". */
    private static String crashLine(CrashReport.Record r) {
        if (r == null) {
            return "";
        }
        String when = nice(r.time);
        when = when.startsWith("today ") ? "at " + when.substring(6) : when;
        return (r.crash ? "Crashed " : "Stopped by itself ") + when + ": " + CrashText.shortCause(r.cause) + "\n";
    }

    /** The way back after a Turn off: the quick save it kept loads, into the running @os or as its start. */
    private void goBack(int os, Guest.Snap snap) {
        if (snap == null) {
            return;
        }
        if (Guest.running() && Guest.os(this) != os) {
            open(os);       // says to close the other one first
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Go back to the save of " + ScreenActivity.when(snap) + "?")
                .setMessage(ScreenActivity.goBackText(this, os, snap))
                .setPositiveButton("Go back", (d, w) -> whenPowerOk(os, () -> {
                    Guest.select(this, os);
                    Guest.goBack(this, os, snap.tag);
                    if (Guest.running()) {
                        GuestService.load(this, snap.tag);
                    }
                    startActivity(new Intent(this, ScreenActivity.class));
                }))
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Opens iOS @os: its screen starts it (quick boot when it was saved). One QEMU at a time. */
    private void open(int os) {
        if (Ipa26.busy()) {
            Toast.makeText(this, "An .ipa is being installed: wait until it is done.", Toast.LENGTH_LONG).show();
            return;
        }
        if (Guest.running() && Guest.os(this) != os) {
            String other = Guest.osName(Guest.os(this));
            new AlertDialog.Builder(this)
                    .setTitle(other + " is running")
                    .setMessage("One at a time: close " + other + " first (side bar > Saves > Save and close, or Turn off).")
                    .setPositiveButton("Open " + other, (d, w) -> startActivity(new Intent(this, ScreenActivity.class)))
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        whenPowerOk(os, () -> {
            Guest.select(this, os);
            startActivity(new Intent(this, ScreenActivity.class));
        });
    }

    /**
     * iOS 26's screen, 3x or 2x (Guest.scale26). 2x: the same layout with 2.25 times fewer pixels, so
     * this phone's CPU, which draws much of iOS, is done sooner after a boot. Each scale is its own
     * iPhone (Guest.diskName), so switching loses nothing.
     */
    private void chooseScale26() {
        if (Guest.running() && Guest.os(this) == Guest.IOS26) {
            Toast.makeText(this, "Close iOS 26 first (side bar > Saves > Save and close)", Toast.LENGTH_SHORT).show();
            return;
        }
        int now = Guest.scale26(this);
        int other = now == 2 ? 3 : 2;
        new AlertDialog.Builder(this)
                .setTitle("iOS 26's screen")
                .setMessage("Now " + (now == 2 ? "2x (faster)" : "3x (sharp, as on an iPhone)") + ".\n\n"
                        + "2x draws 2.25 times fewer pixels: after a boot the home screen and apps come up "
                        + "sooner on this phone; text is a little softer. Its first boot takes longer while "
                        + "iOS makes its caches for 2x.\n\n"
                        + "Each setting is its own iPhone, with its own settings, apps and saves; switching "
                        + "back finds the other one as you left it.")
                .setPositiveButton(other == 2 ? "Use 2x" : "Use 3x", (d, w) -> {
                    Guest.setScale26(this, other);
                    shown = "";
                    refresh();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /**
     * The guest's RAM (Guest.ramMiB): less leaves Android more, so it closes iOS less often on a phone with
     * less RAM; more keeps more apps alive inside iOS. A save loads with the size it was made with, so a new
     * size takes effect at the next full start.
     */
    private void chooseRam(int os) {
        int[] ch = Guest.ramChoices(os);
        int now = Guest.ramMiB(this, os), def = Guest.ramDefault(this, os);
        String[] names = new String[ch.length];
        int pick = 0;
        for (int i = 0; i < ch.length; i++) {
            names[i] = ch[i] / 1024 + " GB" + (ch[i] == def ? " (default for this phone)"
                    : (os == Guest.IOS16 ? ch[i] > def : ch[i] > Guest.RAM_TIGHT) ? " (Android may close iOS)" : "");
            if (ch[i] == now) {
                pick = i;
            }
        }
        int[] chosen = {pick};
        new AlertDialog.Builder(this)
                // (a message would hide the list: the explanation is in the title and the toast)
                .setTitle(String.format(java.util.Locale.ROOT, "%s's memory (this phone: %.1f GB; less leaves Android more)",
                        systemName(os), GpuCheck.ram(this) / 1e9))
                .setSingleChoiceItems(names, pick, (d, w) -> chosen[0] = w)
                .setPositiveButton("Use", (d, w) -> {
                    Runnable use = () -> {
                        Guest.setRamMiB(this, os, ch[chosen[0]]);
                        shown = "";
                        refresh();
                        if (ch[chosen[0]] != now) {
                            noteRamChange(os);
                        }
                    };
                    if (ch[chosen[0]] > Guest.RAM_TIGHT && ch[chosen[0]] != now) {
                        warnTightRam(ch[chosen[0]], use);
                    } else {
                        use.run();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** The guest's RAM is only part of what it costs: QEMU and the GPU's memory come on top. */
    private void warnTightRam(int mib, Runnable use) {
        new AlertDialog.Builder(this)
                .setTitle("Use " + mib / 1024 + " GB?")
                .setMessage(String.format(java.util.Locale.ROOT, "This phone has %.1f GB, and iOS needs more than the %d GB you give it, "
                        + "for its graphics and the emulator itself. That leaves Android very little: it may close iOS while it runs, "
                        + "and whatever was not saved is lost. If that happens, go back to a smaller size.",
                        GpuCheck.ram(this) / 1e9, mib / 1024))
                .setPositiveButton("Use " + mib / 1024 + " GB", (d, w) -> use.run())
                .setNegativeButton("Cancel", null)
                .show();
    }

    /**
     * After the memory of @os changed: it applies from the next start, a boot; a quick save made with the other
     * size stays as a way back (Guest.otherHardware), nothing is deleted. The snapshot list comes from qemu-img or
     * QEMU: off the UI thread.
     */
    private void noteRamChange(int os) {
        new Thread(() -> {
            boolean up = Guest.running() && Guest.os(this) == os;
            Guest.Snap quick = up || Guest.userDisk(this, os).exists() ? Guest.newestQuick(Guest.snapshots(this, os)) : null;
            String name = systemName(os);
            boolean other = quick != null && Guest.otherHardware(this, os, quick.tag);
            String text = quick != null && !other && !up
                    ? "Your save of " + ScreenActivity.when(quick) + " has this size: the next start goes on from it ("
                    + Guest.hardware(this, os, quick.tag) + "). Boots use the new size."
                    : "This applies from the next start, a boot" + (up ? " (after this run's Save and close or Turn off)" : "")
                    + "." + (other ? " Your save of " + ScreenActivity.when(quick) + " stays as a way back; it opens with "
                    + Guest.hardware(this, os, quick.tag) + "." : "");
            runOnUiThread(() -> {
                if (!isFinishing()) {
                    new AlertDialog.Builder(this)
                            .setTitle(name + "'s memory: " + Guest.ramMiB(this, os) / 1024 + " GB")
                            .setMessage(text)
                            .setPositiveButton("OK", null)
                            .show();
                }
            });
        }, "ram-change-note").start();
    }

    // -- the panels' states

    private static final int OFF = 0, READY = 1, STARTING = 2, RUNNING = 3;

    /** The panel's line: @how colours its dot (none for a system that is not there). */
    private void state(Panel c, int how, String s) {
        c.status.setText(s);
        c.status.setTextColor(how == RUNNING ? GREEN : how == STARTING ? ORANGE : DIM);
        c.dot.setVisibility(how == OFF ? View.GONE : View.VISIBLE);
        c.dot.setBackground(round(how == RUNNING ? GREEN : how == STARTING ? ORANGE : 0xff48484a, 4));
    }

    private static void detail(Panel c, String s) {
        c.detail.setText(s);
        c.detail.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** The panel's button: @primary, filled for a system that is there; "Turn off" beside it while it is @up. */
    private void buttons(Panel c, String primary, boolean up) {
        boolean there = installed(c.os);
        c.primary.setText(primary);
        fill(c.primary, !there);
        c.secondary.setVisibility(up && !Guest.setupOwns() ? View.VISIBLE : View.GONE);
        c.menu.setVisibility(there ? View.VISIBLE : View.INVISIBLE);
    }

    /** The device's picture: what its screen last showed, read again when the file changed. Not on the UI thread. */
    private Bitmap shot(Panel c) {
        File f = Guest.thumbFile(this, c.os);
        long t = f.lastModified();
        if (t == 0) {
            c.shotTime = 0;
            return null;
        }
        if (t != c.shotTime || c.shot == null) {
            Bitmap b = BitmapFactory.decodeFile(f.getPath());
            if (b != null) {
                c.shot = b;
                c.shotTime = t;
            }
        }
        return c.shot;
    }

    private static Guest.Snap quickOf(List<Guest.Snap> list) {
        Guest.Snap quick = null;
        for (Guest.Snap s : list) {
            if (Guest.isQuick(s.tag)) {
                quick = s;
            }
        }
        return quick;
    }

    private String error(int os, boolean up) {
        String err = Guest.startError;
        return !up && err != null && Guest.selected(this) == os ? "Did not start: " + err + "\n" : "";
    }

    /** @os is on its way up: the step before its QEMU runs (Guest.prepare), or QEMU loads its save. */
    private boolean starting(int os) {
        return "preparing".equals(Guest.state) && Guest.selected(this) == os
                || Guest.running() && Guest.os(this) == os && "resuming".equals(Guest.state);
    }

    /** iOS 26's panel: shown without its files too (its button leads to Set up, which installs it from Apple). */
    private void refresh26() {
        Panel c = p26;
        boolean debug = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        String missing = Guest.missing26(this);
        boolean twoX = Guest.scale26(this) == 2;
        boolean up = Guest.running() && Guest.os(this) == Guest.IOS26;
        if (missing != null) {
            boolean busy = SetupService.busy() && SetupState.settingUp(this, Guest.IOS26);
            state(c, busy ? STARTING : OFF, busy ? settingUp(Guest.IOS26) : "Not installed");
            detail(c, busy ? SetupService.state.text : "Downloads about 10 GB from Apple and builds it on this phone."
                    + (debug ? " (No " + new File(Guest.dir26(this), missing).getName() + ".)" : ""));
            buttons(c, busy ? "Show" : "Set up", false);
            showIpa(c, false, "");
            showBack(c, null);
            showCrash(c, null);
            c.device.show(null, false, false);
            return;
        }
        if ("preparing".equals(Guest.state) && Guest.selected(this) == Guest.IOS26) {
            String what = Guest.preparing;
            state(c, STARTING, "Starting…");
            detail(c, what == null ? "" : what);
            buttons(c, "Open", false);
            showIpa(c, true, "");
            showBack(c, null);
            showCrash(c, null);
            return;
        }
        boolean starting = starting(Guest.IOS26);
        state(c, starting ? STARTING : up ? RUNNING : READY, starting ? "Starting…" : up ? "Running" : "Ready");
        buttons(c, up ? "Open" : "Start", up);
        new Thread(() -> {
            List<Guest.Snap> list = up || Guest.userDisk(this, Guest.IOS26).exists()
                    ? Guest.snapshots(this, Guest.IOS26) : java.util.Collections.emptyList();
            Guest.Snap quick = quickOf(list);
            Guest.Snap back = !up && Guest.isWayBack(this, Guest.IOS26, quick) ? quick : null;
            String st, info;
            if (up) {
                st = starting ? "Starting…" : "Running";
                info = "";
            } else if (back != null) {
                st = "Turned off";
                info = (Guest.otherHardware(this, Guest.IOS26, back.tag) ? "Boots with " + Guest.ramMiB(this, Guest.IOS26) / 1024
                        + " GB next time" : "Boots next time") + ": about 3 min, then slow for about 15 min while iOS finishes starting.";
            } else if (quick != null) {
                // the last close, or an automatic save (AutoSave: settled after a boot, or before a crash)
                st = "Ready";
                info = "Continues from " + nice(quick.date) + ".";
            } else {
                // measured 2026-11-05 (APK-PLAN §6.20): every vCPU busy for ~13 min after a boot, idle after ~15
                st = "Ready";
                info = "Starts with a boot: about 3 min, then slow for about 15 min while iOS finishes starting.";
            }
            CrashReport.Record crash = up ? null : CrashReport.pendingFor(this, Guest.IOS26);
            String text = (crashLine(crash) + error(Guest.IOS26, up) + info).trim();
            String statusText = st + (twoX && !up ? "  ·  2x screen" : "");
            Bitmap shot = shot(c);
            String apps = Ipa26.apps(this);
            runOnUiThread(() -> {
                state(c, starting ? STARTING : up ? RUNNING : READY, statusText);
                showIpa(c, true, apps);
                detail(c, text);
                showBack(c, back);
                showCrash(c, crash);
                c.device.show(shot, true, up);
            });
        }, "home-refresh26").start();
    }

    /** watchOS's panel: only when its files are on the phone (WatchProfile.dir), in every build. */
    private void refreshWatch() {
        Panel c = pWatch;
        boolean have = WatchProfile.available(this);
        boolean busy = !have && SetupService.busy() && SetupState.settingUp(this, Guest.WATCH);
        c.root.setVisibility(have || busy ? View.VISIBLE : View.GONE);
        if (!have) {
            showCrash(c, null);
            showBack(c, null);
            if (busy) {
                // being set up (from iOS 26's Set up): the device shows it, as iOS 26's and iOS 16's do
                state(c, STARTING, settingUp(Guest.WATCH));
                detail(c, SetupService.state.text);
                buttons(c, "Show", false);
                c.device.show(null, false, false);
            }
            return;
        }
        boolean up = Guest.running() && Guest.os(this) == Guest.WATCH;
        boolean starting = starting(Guest.WATCH);
        state(c, starting ? STARTING : up ? RUNNING : READY, starting ? "Starting…" : up ? "Running" : "Ready");
        buttons(c, up ? "Open" : "Start", up);
        new Thread(() -> {
            List<Guest.Snap> list = up || Guest.userDisk(this, Guest.WATCH).exists()
                    ? Guest.snapshots(this, Guest.WATCH) : java.util.Collections.emptyList();
            Guest.Snap quick = quickOf(list);
            Guest.Snap back = !up && Guest.isWayBack(this, Guest.WATCH, quick) ? quick : null;
            String st, info;
            if (up) {
                st = starting ? "Starting…" : "Running";
                info = "";
            } else if (back != null) {
                st = "Turned off";
                info = (Guest.otherHardware(this, Guest.WATCH, back.tag) ? "Boots with " + Guest.ramMiB(this, Guest.WATCH) / 1024
                        + " GB next time" : "Boots next time") + ": 5 to 7 min to the watch face.";
            } else if (quick != null) {
                st = "Ready";
                info = "Continues from " + nice(quick.date) + ".";
            } else {
                // measured 2026-11-07 (WATCHOS.md §2k): the face 5-7 minutes after a boot on our phone
                st = "Ready";
                info = "Starts with a boot: 5 to 7 min to the watch face.";
            }
            CrashReport.Record crash = up ? null : CrashReport.pendingFor(this, Guest.WATCH);
            String text = (crashLine(crash) + error(Guest.WATCH, up) + info).trim();
            Bitmap shot = shot(c);
            runOnUiThread(() -> {
                state(c, starting ? STARTING : up ? RUNNING : READY, st);
                detail(c, text);
                showBack(c, back);
                showCrash(c, crash);
                c.device.show(shot, true, up);
            });
        }, "home-refresh-watch").start();
    }

    /** "Setting up: step 3 of 12, 42%" for @os's running setup (SetupState). */
    private String settingUp(int os) {
        SetupService.State st = SetupService.state;
        return SetupState.line(false, true, st.paused, SetupState.running(this, os), "", "");
    }

    private void refresh16() {
        Panel c = p16;
        boolean up = Guest.running() && Guest.os(this) == Guest.IOS16;
        // the setup from Apple runs (its last step starts iOS once, in the background): the panel follows it
        if (SetupService.busy() && SetupState.settingUp(this, Guest.IOS16)) {
            state(c, STARTING, settingUp(Guest.IOS16));
            detail(c, SetupService.state.text);
            buttons(c, "Show", false);
            c.menu.setVisibility(View.INVISIBLE);
            showBack(c, null);
            showCrash(c, null);
            c.device.show(null, false, false);
            return;
        }
        if (!Guest.available(this)) {
            state(c, OFF, "Not installed");
            detail(c, "Installs from Apple's servers on this phone (about 1.5 hours), or comes from your PC.");
            buttons(c, "Set up", false);
            showBack(c, null);
            showCrash(c, null);
            c.device.show(null, false, false);
            return;
        }
        boolean starting = starting(Guest.IOS16);
        state(c, starting ? STARTING : up ? RUNNING : READY, starting ? "Starting…" : up ? "Running" : "Ready");
        buttons(c, up ? "Open" : "Start", up);
        new Thread(() -> {
            List<Guest.Snap> list = up || Guest.userDisk(this, Guest.IOS16).exists()
                    ? Guest.snapshots(this, Guest.IOS16) : java.util.Collections.emptyList();
            Guest.Snap quick = quickOf(list);
            Guest.Snap back = !up && Guest.isWayBack(this, Guest.IOS16, quick) ? quick : null;
            String st, info;
            if (up) {
                st = starting ? "Starting…" : "Running";
                info = "";
            } else if (back != null) {
                st = "Turned off";
                info = Guest.otherHardware(this, Guest.IOS16, back.tag)
                        ? "Boots with " + Guest.ramMiB(this, Guest.IOS16) / 1024 + " GB next time: 2 to 4 min."
                        : "Boots next time: 2 to 4 min.";
            } else if (quick != null) {
                st = "Ready";
                info = "Continues from " + nice(quick.date) + ".";
            } else {
                st = "Ready";
                info = "Starts with a boot: 2 to 4 min.";
            }
            int named = list.size() - (quick != null ? 1 : 0);
            if (!up && named > 0) {
                info += " " + named + " named save" + (named == 1 ? "" : "s") + ".";
            }
            if (!Guest.nativeMissing().isEmpty()) {
                info += " This phone's CPU runs iOS in emulation only, much slower (it lacks ARMv8.2's " + Guest.nativeMissing() + ").";
            }
            CrashReport.Record crash = up ? null : CrashReport.pendingFor(this, Guest.IOS16);
            String text = (crashLine(crash) + error(Guest.IOS16, up) + info).trim();
            Bitmap shot = shot(c);
            runOnUiThread(() -> {
                state(c, starting ? STARTING : up ? RUNNING : READY, st);
                detail(c, text);
                showBack(c, back);
                showCrash(c, crash);
                c.device.show(shot, true, up);
            });
        }, "home-refresh").start();
    }

    // -- the app's settings

    private void showSettings() {
        boolean can = MemoryCleaner.supported(this);
        freeRamValue.setText(can ? MemoryCleaner.enabled(this) ? getString(R.string.settings_toggle_on) : getString(R.string.settings_toggle_off)
                : getString(R.string.settings_free_memory_pair_first));
        setupScreenValue.setText(SetupService.keepScreen(this) ? getString(R.string.settings_toggle_on) : getString(R.string.settings_toggle_off));
        heatWaitValue.setText(SetupService.heatWait(this) ? getString(R.string.settings_toggle_on) : getString(R.string.settings_toggle_off));
        // (SmallWindow.label is shared with each system's own panel: it stays as it is)
        setupWindowValue.setText(SmallWindow.label(SetupService.smallWindow(this)));
        int records = CrashReport.files(this).size();
        logsValue.setText(records == 0 ? "" : getResources().getQuantityString(R.plurals.settings_logs_records, records, records));
        String pairing = WadbPairService.state;
        wadbValue.setText(pairing != null ? getString(R.string.settings_wadb_pairing) : !WirelessAdb.paired(this) ? getString(R.string.settings_wadb_not_paired)
                : WirelessAdb.refused(this) ? getString(R.string.settings_wadb_pair_again) : WirelessAdb.connected() ? getString(R.string.settings_wadb_connected)
                : WirelessAdb.switchedOn(this) == 0 ? getString(R.string.settings_wadb_paired_off) : getString(R.string.settings_wadb_paired));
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
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.settings_free_memory_confirm_title))
                .setMessage(getString(R.string.settings_free_memory_confirm_message))
                .setPositiveButton(getString(R.string.common_turn_on), (d, w) -> {
                    MemoryCleaner.setEnabled(this, true);
                    showSettings();
                })
                .setNegativeButton(getString(R.string.common_cancel), null)
                .show();
    }

    /**
     * The setup's screen wake lock: the display stays on while a setup runs, even with another screen showing,
     * so Android does not move the app to its slow cores when the screen sleeps. Default on; off here.
     */
    /** The phone has picture-in-picture (a low-memory phone may not): the small window's settings are shown only then. */
    private boolean hasSmallWindow() {
        return getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    /** The small window of @os's screen (SmallWindow, Guest.smallWindow): on or off; the open screen reads it at once. */
    private void toggleSmallWindow(int os) {
        boolean on = Guest.smallWindow(this, os);
        String name = Guest.osName(os);
        new AlertDialog.Builder(this)
                .setTitle(name + " in a small window: " + SmallWindow.label(on))
                .setMessage(SmallWindow.explain(name))
                .setPositiveButton(on ? "Turn off" : "Turn on", (d, w) -> Guest.setSmallWindow(this, os, !on))
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** The setup page's small window (SmallWindow, SetupService.smallWindow): on or off. */
    private void toggleSetupWindow() {
        boolean on = SetupService.smallWindow(this);
        new AlertDialog.Builder(this)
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
        new AlertDialog.Builder(this)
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
        new AlertDialog.Builder(this)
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
    private void wirelessDebugging() {
        if (!WirelessAdb.supported()) {
            return;
        }
        if (WadbPairService.running()) {
            new AlertDialog.Builder(this)
                    .setTitle(getString(R.string.settings_wadb_pairing_title))
                    .setMessage(WadbPairService.state)
                    .setPositiveButton(getString(R.string.settings_wadb_open_developer_options_button), (d, w) -> openDeveloperOptions())
                    .setNeutralButton(getString(R.string.settings_wadb_type_code_button), (d, w) -> typePairingCode())
                    .setNegativeButton(getString(R.string.common_close), null)
                    .show();
            return;
        }
        if (WirelessAdb.paired(this) && !WirelessAdb.refused(this)) {
            new AlertDialog.Builder(this)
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
        new AlertDialog.Builder(this)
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
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.settings_wadb_code_title))
                .setMessage(getString(askPort ? R.string.settings_wadb_code_port_message : R.string.settings_wadb_code_message))
                .setView(box)
                .setPositiveButton(getString(R.string.settings_wadb_pair_button), null)
                .setNegativeButton(getString(R.string.common_cancel), null)
                .create();
        dlg.show();
        // (the dialog stays open on a wrong entry, so that it can be corrected)
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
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
                    new AlertDialog.Builder(this).setTitle(getString(R.string.settings_wadb_title)).setMessage(text)
                            .setPositiveButton(getString(R.string.common_ok), null).show();
                }
            });
        }, "wadb-test").start();
    }

    /** The works report's line under each system that has an offer (WorksReport.refresh works them out off the UI thread). */
    private void showWorks() {
        WorksReport.refresh(this, () -> {
            for (Panel c : new Panel[] {p26, pWatch, p16}) {
                c.works.setVisibility(WorksReport.offered(c.os) ? View.VISIBLE : View.GONE);
            }
        });
    }

    /** What each system is doing, and the saves (those come from qemu-img or QEMU: off the UI thread). */
    private void refresh() {
        refresh26();
        refreshWatch();
        refresh16();
        showWorks();
        if (Guest.turningOff()) {
            Panel c = Guest.os(this) == Guest.WATCH ? pWatch : Guest.os(this) == Guest.IOS26 ? p26 : p16;
            state(c, STARTING, "Turning off…");
        }
        showSettings();
        showPowerWarning();
        hint.setVisibility(HomeHint.show(Guest.available(this), Guest.available26(this), WatchProfile.available(this),
                HostedDevice.panelShown(this) && PhoneSetupHosted.installed(this), SetupService.busy()) ? View.VISIBLE : View.GONE);
        footer.setText(String.format(java.util.Locale.ROOT, "ASoftware iOS %s  ·  %.1f GB free on this phone",
                UpdateCheck.version(this), getFilesDir().getUsableSpace() / 1e9));
    }
}
