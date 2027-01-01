package com.asoft.ios;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Logs: what the app kept when something went wrong (CrashReport's records, newest first: when, what, the cause
 * in a line), the app's own log, the logs of the system that runs now (RunLogs: the guest's console, QEMU's
 * stderr, the setup's kept slices) and the last GPU check's report. A tap opens one (this screen again, with
 * EXTRA_ITEM) with its text, scrubbed as it would be sent, and Share, Report on GitHub and, for a record, Delete.
 * Reached from the home screen's Settings and from Set up, which shows its Logs button even on a fresh app.
 * The home screen's style: rounded groups of rows on black.
 */
public class LogsActivity extends Activity {
    /** Which log to show: RECORD + its id, APP_LOG, GPU or RUN + a key of RunLogs; none: the list. */
    static final String EXTRA_ITEM = "item";
    static final String RECORD = "record:", APP_LOG = "applog", GPU = "gpucheck", RUN = "run:";
    /** A LogsFilter id: only that system's records and logs are listed (the Details sheets' "Show logs" sets it). */
    static final String EXTRA_SYSTEM = "system";

    private static final int BG = Color.BLACK, LINE = 0xff26262a, TEXT = 0xfff5f5f7, DIM = 0xff8e8e93, FAINT = 0xff636366,
            LINK = 0xff6cb2ff, RED = 0xffff5a50;
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    /** The part of the app's log Logs shows and shares: its end (the log is never cut). */
    private static final int APP_LOG_BYTES = 150_000;

    private LinearLayout box;
    private String item;
    /** The page's choice of system (a LogsFilter id); null: All. */
    private String filter;

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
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

    private TextView link(LinearLayout to, String s, int color, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(15);
        t.setTextColor(color);
        t.setPadding(dp(14), dp(10), dp(10), dp(10));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x28ffffff), null, round(Color.WHITE, 14)));
        t.setOnClickListener(l);
        to.addView(t);
        return t;
    }

    /** A rounded group of rows, as the home screen's Settings. */
    private LinearLayout group(int topDp) {
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable s = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0xff19191c, 0xff111113});
        s.setCornerRadius(dp(22));
        s.setStroke(Math.max(1, dp(0.75f)), LINE);
        g.setBackground(s);
        g.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(topDp);
        box.addView(g, lp);
        return g;
    }

    /** A row: @title over @sub (none when empty), @value on the right; a hairline above all but the first. */
    private void row(LinearLayout group, String title, String sub, String value, View.OnClickListener l) {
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
        r.setPadding(dp(18), dp(12), dp(16), dp(12));
        r.setMinimumHeight(dp(54));
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        r.setBackgroundResource(tv.resourceId);
        r.setOnClickListener(l);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        text(col, title, 15.5f, TEXT);
        if (!sub.isEmpty()) {
            TextView s = text(col, sub, 13, DIM);
            s.setMaxLines(2);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            s.setPadding(0, dp(3), 0, 0);
        }
        if (!value.isEmpty()) {
            TextView v = text(r, value, 14, DIM);
            v.setPadding(dp(12), 0, 0, 0);
        }
        TextView chevron = text(r, "›", 19, FAINT);
        chevron.setPadding(dp(8), 0, 0, dp(2));
        group.addView(r);
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        DevNight.apply(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFitsSystemWindows(true);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(20), dp(16), dp(28));
        scroll.addView(box);
        setContentView(scroll);
        item = getIntent().getStringExtra(EXTRA_ITEM);
        filter = LogsFilter.valid(saved != null ? saved.getString(EXTRA_SYSTEM) : getIntent().getStringExtra(EXTRA_SYSTEM));
        if (item != null) {
            showItem();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (filter != null) {
            out.putString(EXTRA_SYSTEM, filter);
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (!SaveAs.result(this, request, result, data)) {
            super.onActivityResult(request, result, data);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (item == null) {
            showList();         // a log opened from here may have been deleted meanwhile
        }
    }

    private void title(String s) {
        TextView t = text(box, s, 25, TEXT);
        t.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
    }

    private void open(String what) {
        startActivity(new Intent(this, LogsActivity.class).putExtra(EXTRA_ITEM, what).putExtra(EXTRA_SYSTEM, filter));
    }

    // -- the list

    private void showList() {
        new Thread(() -> {
            List<CrashReport.Record> recs = new ArrayList<>();
            for (File f : CrashReport.files(this)) {
                CrashReport.Record r = CrashReport.parse(f, false);
                if (r != null && LogsFilter.shows(filter, CrashReport.systemOf(r))) {
                    recs.add(r);
                }
            }
            Set<String> unseen = CrashReport.unseen(this);
            long appLog = filter == null ? new File(AppFiles.runDir(this), "app.txt").length()
                    : LogsZipFlow.appLogPart(this, filter, APP_LOG_BYTES * 4).length();
            List<RunLogs.Item> running = RunLogs.all(this, filter);
            runOnUiThread(() -> {
                if (!isDestroyed()) {
                    list(recs, unseen, appLog, running);
                }
            });
        }, "logs-list").start();
    }

    private void list(List<CrashReport.Record> recs, Set<String> unseen, long appLog, List<RunLogs.Item> running) {
        box.removeAllViews();
        TextView head = text(box, getString(R.string.logs_title), 30, Ui.TEXT);
        head.setTypeface(Ui.SEMI);
        head.setLetterSpacing(-0.02f);
        TextView sub = text(box, getString(R.string.logs_intro_body), 13.5f, Ui.DIM);
        sub.setPadding(0, dp(8), 0, dp(6));
        // the choice of system: a plain row, its value on the right, a hairline each side
        Ui.line(this, box, 6, 0);
        final String[] choices = LogsFilter.choiceLabels();
        box.addView(Ui.listRow(this, getString(R.string.logs_system_label), choices[LogsFilter.indexOf(filter)], true,
                Ui.TEXT, v -> new Ask(this)
                        .setTitle(R.string.logs_system_title)
                        .setSingleChoiceItems(choices, LogsFilter.indexOf(filter), (d, which) -> {
                            filter = LogsFilter.idAt(which);
                            d.dismiss();
                            showList();
                        })
                        .setNegativeButton(R.string.common_cancel, null)
                        .show()), new LinearLayout.LayoutParams(-1, -2));
        Ui.line(this, box, 0, 0);
        TextView zip = Ui.link(this, getString(R.string.logs_zip_button), Ui.LINK, v -> LogsZipFlow.start(this, filter));
        zip.setPadding(0, dp(12), dp(12), dp(4));
        box.addView(zip);
        if (recs.isEmpty()) {
            text(box, getString(R.string.logs_empty_body), 15, Ui.DIM).setPadding(0, dp(22), 0, 0);
        } else {
            for (CrashReport.Record r : recs) {
                String cause = CrashText.shortCause(r.cause);
                // a red dot: it ended by itself; the dot is bright while the record is unseen
                String when = MainActivity.nice(r.time);
                activityRow(Ui.RED, unseen.contains(r.id) ? 1f : 0.55f, ActivityText.title(r.summary()),
                        ActivityText.sub(when, ActivityText.rest(r.summary(), cause), ""), v -> askRecord(r, cause));
            }
        }
        TextView h = Ui.sectionLabel(this, getString(R.string.logs_app_logs_title));
        box.addView(h, Ui.top(dp(26)));
        activityRow(Ui.FAINT, 1f, getString(R.string.logs_app_log_title), (filter == null ? getString(R.string.logs_app_log_body)
                : getString(R.string.logs_app_log_system_body, LogsFilter.nameOf(filter)))
                + " \u00b7 " + (appLog > 0 ? size(appLog) : getString(R.string.logs_app_log_empty_message)), v -> open(APP_LOG));
        // iOS 27's own log, read from its Data store: a row only where there is a store and this build has the reader
        if ((filter == null || LogsFilter.IDS[0].equals(filter)) && IosLogShare.offered(this)) {
            activityRow(Ui.FAINT, 1f, getString(R.string.ios_log_share_title), getString(R.string.logs_ios_log_body),
                    v -> IosLogShare.ask(this));
        }
        if (running.isEmpty() && filter != null) {
            text(box, getString(R.string.logs_no_system_logs_body, LogsFilter.nameOf(filter)), 13.5f, Ui.DIM).setPadding(0, dp(10), 0, 0);
        }
        if (!running.isEmpty()) {
            box.addView(Ui.sectionLabel(this, getString(R.string.logs_system_logs_title)), Ui.top(dp(26)));
            for (RunLogs.Item it : running) {
                activityRow(it.live ? Ui.GREEN : Ui.FAINT, 1f, it.title, it.meta + " \u00b7 " + RunLogs.size(it.length()),
                        v -> open(RUN + it.key));
            }
        }
        if (!recs.isEmpty()) {
            TextView del = Ui.quietLink(this, getString(R.string.logs_delete_all_button), v -> new Ask(this)
                    .setTitle(getResources().getQuantityString(R.plurals.logs_delete_all_title, recs.size(), recs.size()))
                    .setMessage(getString(R.string.logs_delete_all_message))
                    .setPositiveButton(getString(R.string.logs_delete_all_confirm_button), (d, w) -> {
                        CrashReport.deleteAll(this);
                        showList();
                    })
                    .setNegativeButton(getString(R.string.common_cancel), null)
                    .show());
            del.setTextColor(Ui.RED);
            box.addView(del, Ui.top(dp(20)));
        }
    }

    /** One line of the page: a dot, what happened, when and why under it; a hairline below. */
    private void activityRow(int dotColor, float dotAlpha, String title, String sub, View.OnClickListener l) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(12), 0, dp(12));
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        r.setBackgroundResource(tv.resourceId);
        r.setOnClickListener(l);
        View dot = new View(this);
        Ui.dot(this, dot, dotColor);
        dot.setAlpha(dotAlpha);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dlp.rightMargin = dp(14);
        r.addView(dot, dlp);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        text(col, title, 16, Ui.TEXT);
        TextView s = text(col, sub, 13, Ui.DIM);
        s.setMaxLines(2);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        s.setPadding(0, dp(2), 0, 0);
        TextView chev = text(r, "\u203a", 19, Ui.FAINT);
        chev.setPadding(dp(8), 0, 0, dp(2));
        box.addView(r, new LinearLayout.LayoutParams(-1, -2));
        Ui.line(this, box, 0, 0);
    }

    /** A tap on a record: one sentence, then the full log, sharing it and the report (each the flow the log's own page has). */
    private void askRecord(CrashReport.Record r, String cause) {
        Sheet.with(this)
                .title(r.summary())
                .text(MainActivity.nice(r.time) + ". " + ActivityText.sentence(r.kind, r.crash, cause))
                .button(getString(R.string.logs_full_log_button), false, () -> open(RECORD + r.id))
                .link(getString(R.string.crash_report_share_log_label), () -> CrashReport.share(this, r))
                .link(getString(R.string.logs_report_button), () -> CrashReport.openIssue(this, r))
                .show();
    }

    private static String size(long b) {
        return b >= 1e6 ? String.format(java.util.Locale.ROOT, "%.1f MB", b / 1e6) : String.format(java.util.Locale.ROOT, "%d KB", Math.max(1, b / 1000));
    }

    // -- one log

    /** What one log shows: its title, a line about it, its text (scrubbed) and the ways to send it on. */
    private static final class Shown {
        String title = "", meta = "", text = "";
        CrashReport.Record record;
        RunLogs.Item run;
        /** The system the log belongs to (a LogsFilter id), null for none. */
        String system;
    }

    private void showItem() {
        box.removeAllViews();
        title(getString(R.string.logs_title));
        text(box, getString(R.string.logs_loading_body), 14, DIM).setPadding(0, dp(12), 0, 0);
        new Thread(() -> {
            Shown s = new Shown();
            Map<String, String> pre = CrashReport.prefixes(this);
            if (item.startsWith(RECORD)) {
                s.record = CrashReport.find(this, item.substring(RECORD.length()));
                if (s.record != null) {
                    CrashReport.seen(this, s.record.id);
                    s.title = s.record.summary();
                    s.meta = MainActivity.nice(s.record.time) + "  ·  " + (CrashReport.GUEST.equals(s.record.kind)
                            ? getString(R.string.logs_record_kind_guest_body)
                            : CrashReport.SETUP.equals(s.record.kind) ? getString(R.string.logs_record_kind_setup_body)
                            : getString(R.string.logs_record_kind_app_body));
                    s.text = CrashReport.shareText(this, s.record);
                    s.system = CrashReport.systemOf(s.record);
                }
            } else if (APP_LOG.equals(item)) {
                s.title = getString(R.string.logs_app_log_title);
                s.system = filter;
                if (filter == null) {
                    s.meta = getString(R.string.logs_app_log_meta_body);
                    s.text = CrashText.scrub(CrashReport.tailText(new File(AppFiles.runDir(this), "app.txt"), APP_LOG_BYTES), pre);
                } else {
                    s.meta = getString(R.string.logs_app_log_system_body, LogsFilter.nameOf(filter));
                    String part = LogsZipFlow.appLogPart(this, filter, APP_LOG_BYTES * 4);
                    s.text = CrashText.scrub(part.length() > APP_LOG_BYTES ? part.substring(part.length() - APP_LOG_BYTES) : part, pre);
                }
            } else if (item.startsWith(RUN)) {
                s.run = RunLogs.find(this, item.substring(RUN.length()));
                if (s.run != null) {
                    s.system = s.run.system;
                    long len = s.run.length();
                    s.title = s.run.title;
                    s.meta = s.run.meta + "  ·  " + (len > RunLogs.VIEW_BYTES
                            ? getString(R.string.logs_run_tail_body, RunLogs.size(RunLogs.VIEW_BYTES), RunLogs.size(len))
                            : RunLogs.size(len));
                    s.text = CrashText.scrub(RunLogs.tail(s.run.file, RunLogs.VIEW_BYTES, s.run.charset), pre);
                }
            }
            runOnUiThread(() -> {
                if (isDestroyed()) {
                    return;
                }
                if (s.title.isEmpty()) {
                    Toast.makeText(this, getString(R.string.logs_gone_toast), Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                showItem(s);
            });
        }, "logs-item").start();
    }

    private void showItem(Shown s) {
        box.removeAllViews();
        TextView t = text(box, s.title, 20, TEXT);
        t.setTypeface(MEDIUM);
        TextView m = text(box, s.meta, 13.5f, DIM);
        m.setPadding(0, dp(6), 0, 0);
        android.widget.HorizontalScrollView actionScroll = new android.widget.HorizontalScrollView(this);
        actionScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(-dp(14), dp(8), 0, dp(4));
        actionScroll.addView(actions);
        box.addView(actionScroll, new LinearLayout.LayoutParams(-1, -2));
        link(actions, getString(R.string.logs_share_button), LINK, v -> {
            if (s.record != null) {
                CrashReport.share(this, s.record);
            } else {
                CrashReport.share(this, s.title, s.text);
            }
        });
        link(actions, getString(R.string.logs_share_file_button), LINK, v -> fileOf(s, (title, all) -> CrashReport.shareFile(this, title, all)));
        link(actions, getString(R.string.logs_save_file_button), LINK, v -> fileOf(s, (title, all) -> CrashReport.saveFile(this, all)));
        if (s.run != null) {
            link(actions, getString(R.string.logs_refresh_button), LINK, v -> showItem());     // the file goes on being written
        }
        link(actions, getString(R.string.logs_report_button), LINK, v -> report(s));
        if (s.record != null) {
            link(actions, getString(R.string.logs_delete_button), RED, v -> new Ask(this)
                    .setTitle(getString(R.string.logs_delete_title))
                    .setMessage(getString(R.string.logs_delete_message))
                    .setPositiveButton(getString(R.string.logs_delete_button), (d, w) -> {
                        CrashReport.delete(this, s.record.id);
                        finish();
                    })
                    .setNegativeButton(getString(R.string.common_cancel), null)
                    .show());
        }
        TextView body = text(box, s.text, 11, 0xffcfcfcf);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextIsSelectable(true);
        body.setPadding(dp(12), dp(10), dp(12), dp(10));
        body.setBackground(round(0xff111113, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        body.setLayoutParams(lp);
    }

    /** What Share as a file and Save as a file send: the same text, read off the UI thread, then given to @then there. */
    private void fileOf(Shown s, java.util.function.BiConsumer<String, String> then) {
        if (s.record != null) {
            new Thread(() -> {
                String all = CrashReport.shareText(this, s.record);
                runOnUiThread(() -> then.accept(s.record.summary(), all));
            }, "share-log").start();
        } else if (s.run != null) {
            // more than the viewer shows, still the end: a live console's whole file can be tens of MB
            new Thread(() -> {
                String all = CrashText.scrub(RunLogs.tail(s.run.file, RunLogs.SHARE_BYTES, s.run.charset), CrashReport.prefixes(this));
                runOnUiThread(() -> then.accept(s.run.title, all));
            }, "share-log").start();
        } else {
            then.accept(s.title, s.text);
        }
    }

    /** The GitHub issue of what @s shows: a record's own report, else the log under the app's and phone's facts. */
    private void report(Shown s) {
        if (s.record != null) {
            CrashReport.openIssue(this, s.record);
            return;
        }
        LinkedHashMap<String, String> facts = new LinkedHashMap<>();
        facts.put("App", CrashReport.appVersion(this));
        facts.put("Phone", CrashReport.phone());
        List<String> lines = new ArrayList<>(Arrays.asList(s.text.split("\n")));
        String line = CrashText.telling(lines);
        if (line == null) {
            new Ask(this)
                    .setTitle(getString(R.string.logs_nothing_title))
                    .setMessage(getString(R.string.logs_nothing_message))
                    .setPositiveButton(getString(R.string.logs_describe_button), (d, w) -> CrashReport.openInWords(this, facts, s.system))
                    .setNegativeButton(getString(R.string.common_close), null)
                    .show();
            return;
        }
        List<CrashText.Block> blocks = new ArrayList<>();
        blocks.add(new CrashText.Block(s.title, lines, 1));
        CrashReport.openIssue(this, CrashText.logTitle(line), s.title + ", from Logs", line, facts, blocks, s.system);
    }

}
