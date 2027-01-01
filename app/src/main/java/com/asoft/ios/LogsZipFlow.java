package com.asoft.ios;

import android.app.Activity;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * "Save all as a zip" on the Logs page: what the page can show for its choice, as one file. First a sheet lists every item with
 * its size, each one selectable; then the one description box (ReportAsk, with the line about no error when no error record is
 * among the items); then the system's file picker (SaveAs, ACTION_CREATE_DOCUMENT) with asoftware-logs-yyyyMMdd-HHmm.zip; the zip
 * is written on a thread of its own, entry by entry, each log read through and scrubbed line by line (never held whole: a log can
 * be tens of MB). After it, "Report on GitHub" (the issue says to attach the zip) or Done. The plan and the cap are LogsZip's.
 */
final class LogsZipFlow {
    private LogsZipFlow() {}

    /** An item with where its bytes come from: a text held (already scrubbed), or the end of a file read through. */
    private static final class Src {
        final LogsZip.Item item;
        final byte[] bytes;
        final File file;
        final Charset charset;
        /** Records: the record itself, for the report and the "holds an error" decision. */
        CrashReport.Record record;

        Src(LogsZip.Item item, byte[] bytes, File file, Charset charset) {
            this.item = item;
            this.bytes = bytes;
            this.file = file;
            this.charset = charset;
        }
    }

    private static final class Plan {
        final List<Src> srcs = new ArrayList<>();
        String portFile = "";
        String rooted = "";
        String filterName = "All";
        String filter;
    }

    /** Builds the items for @filter (a LogsFilter id, null: all) off the UI thread, then shows the sheet. */
    static void start(Activity a, String filter) {
        Toast.makeText(a, a.getString(R.string.logs_zip_collecting_toast), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            Plan p;
            try {
                p = build(a, filter);
            } catch (RuntimeException e) {
                a.runOnUiThread(() -> Toast.makeText(a, a.getString(R.string.logs_zip_failed_toast, String.valueOf(e.getMessage())),
                        Toast.LENGTH_LONG).show());
                return;
            }
            final Plan plan = p;
            a.runOnUiThread(() -> sheet(a, plan));
        }, "logs-zip-plan").start();
    }

    /**
     * The app's log as the page shows it for @filter: its last @bytes, and for a system only the lines around its runs and setups
     * (LogsFilter: its records' windows and the runs the log itself shows), not scrubbed. "" when there are none.
     */
    static String appLogPart(Context c, String filter, int bytes) {
        File app = new File(AppFiles.runDir(c), "app.txt");
        if (!app.isFile() || app.length() == 0) {
            return "";
        }
        String text = RunLogs.tail(app, bytes, StandardCharsets.UTF_8);
        if (filter == null) {
            return text;
        }
        long now = System.currentTimeMillis();
        TimeZone tz = TimeZone.getDefault();
        List<LogsFilter.Span> windows = new ArrayList<>();
        for (File f : CrashReport.files(c)) {
            CrashReport.Record r = CrashReport.parse(f, false);
            if (r == null || !LogsFilter.shows(filter, CrashReport.systemOf(r))) {
                continue;
            }
            long end = LogsFilter.parseRecordTime(r.time);
            if (end >= 0) {
                String ran = r.fact("setup ran").isEmpty() ? r.uptime : r.fact("setup ran");
                windows.add(LogsFilter.recordWindow(end, LogsFilter.parseDuration(ran)));
            }
        }
        List<String> lines = java.util.Arrays.asList(text.split("\n", -1));
        for (LogsFilter.Span s : LogsFilter.logRuns(lines, LogsFilter.nameOf(filter), now, tz)) {
            windows.add(new LogsFilter.Span(s.from - LogsFilter.PAD_BEFORE_MS, s.to + LogsFilter.PAD_AFTER_MS));
        }
        return String.join("\n", LogsFilter.cutAppLog(lines, LogsFilter.merge(windows), now, tz));
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static Plan build(Context c, String filter) {
        Plan p = new Plan();
        p.filter = filter;
        p.filterName = filter == null ? "All" : LogsFilter.nameOf(filter);
        Map<String, String> pre = CrashReport.prefixes(c);
        // 1. the records, newest first
        for (File f : CrashReport.files(c)) {
            CrashReport.Record head = CrashReport.parse(f, false);
            if (head == null) {
                continue;
            }
            String sys = CrashReport.systemOf(head);
            if (!LogsFilter.shows(filter, sys)) {
                continue;
            }
            CrashReport.Record r = CrashReport.parse(f, true);
            if (r == null) {
                continue;
            }
            byte[] b = utf8(CrashReport.shareText(c, r));
            String when = MainActivity.nice(r.time);
            Src s = new Src(new LogsZip.Item("records/" + LogsZip.safe(r.id) + ".txt", r.summary() + ", " + when, b.length,
                    LogsZip.TOTAL_CAP, sys), b, null, null);
            s.record = r;
            p.srcs.add(s);
        }
        // 2. the app's own log (for a system: the part around its runs and setups)
        String text = appLogPart(c, filter, (int) LogsZip.APP_LOG_MAX);
        if (!text.isEmpty()) {
            byte[] b = utf8(CrashText.scrub(text, pre) + "\n");
            String name = filter == null ? c.getString(R.string.logs_zip_app_log_label)
                    : c.getString(R.string.logs_zip_app_log_system_label, p.filterName);
            p.srcs.add(new Src(new LogsZip.Item(filter == null ? "app-log.txt" : "app-log-" + filter + ".txt", name, b.length,
                    LogsZip.APP_LOG_MAX, null), b, null, null));
        }
        // 3. the engine's and the run logs that exist
        for (RunLogs.Item it : RunLogs.all(c, filter)) {
            p.srcs.add(new Src(new LogsZip.Item("logs/" + LogsZip.safe(it.key) + ".txt", it.title, it.length(), LogsZip.LOG_MAX,
                    it.system), null, it.file, it.charset));
        }
        // 4. the rooted mode: what the app has read of its session logs (it asks root for none here), and the port file
        RootedPrefs rp = new RootedPrefs(c);
        String lastSys = LogsFilter.of(rp.lastSessionSystem());
        boolean rootedKnown = rp.stageKnown();
        p.rooted = rootedKnown ? "set up on this phone" : "not set up on this phone";
        List<RootedLogs.Log> logs = RootedJob.state().logs;
        if (logs != null && LogsFilter.shows(filter, lastSys)) {
            for (RootedLogs.Log l : logs) {
                if (l.lastLines.isEmpty()) {
                    continue;
                }
                byte[] b = utf8(CrashText.scrub(String.join("\n", l.lastLines), pre) + "\n");
                p.srcs.add(new Src(new LogsZip.Item("rooted/" + LogsZip.safe(l.id) + ".txt",
                        c.getString(R.string.logs_zip_rooted_log_label, l.heading(rp.lastSessionSystem())), b.length, LogsZip.LOG_MAX, lastSys),
                        b, null, null));
            }
        }
        if (!rootedKnown) {
            p.portFile = "not included (the rooted mode is not set up on this phone)";
        } else if (filter != null && !LogsFilter.IDS[0].equals(filter) && !LogsFilter.IDS[1].equals(filter)) {
            p.portFile = "not included (the rooted mode is for iOS 27 and macOS)";
        } else {
            PortFile port = RootedDevice.portOf(RootedDevice.here());
            if (port == null) {
                p.portFile = "not included (this phone has no port file)";
            } else {
                byte[] b = utf8(CrashText.scrub(port.conf.text(), pre));
                p.srcs.add(new Src(new LogsZip.Item("rooted/port.conf", c.getString(R.string.logs_zip_rooted_port_label), b.length,
                        LogsZip.LOG_MAX, null), b, null, null));
                p.portFile = "included (rooted/port.conf)";
            }
        }
        return p;
    }

    // -- the sheet

    private static void sheet(Activity a, Plan p) {
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.addView(fixedRow(a, "report.txt", a.getString(R.string.logs_zip_report_desc)));
        for (Src s : p.srcs) {
            list.addView(itemRow(a, s));
        }
        Sheet.with(a)
                .title(a.getString(R.string.logs_zip_title))
                .text(a.getString(R.string.logs_zip_message, p.filterName))
                .view(list)
                .button(a.getString(R.string.logs_continue_button), false, () -> describe(a, p))
                .link(a.getString(R.string.common_cancel), null)
                .show();
    }

    private static View fixedRow(Activity a, String name, String what) {
        LinearLayout r = row(a);
        TextView t = new TextView(a);
        t.setText(name + "  ·  " + what);
        t.setTextSize(15);
        t.setTextColor(Ui.DIM);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        return r;
    }

    private static LinearLayout row(Activity a) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(Ui.dp(a, 46));
        r.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 4));
        return r;
    }

    private static View itemRow(Activity a, Src s) {
        LinearLayout r = row(a);
        CheckBox box = new CheckBox(a);
        box.setChecked(true);
        box.setOnCheckedChangeListener((b, on) -> s.item.selected = on);
        r.addView(box);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(a);
        name.setText(s.item.label);
        name.setTextSize(15);
        name.setTextColor(Ui.TEXT);
        col.addView(name);
        TextView sub = new TextView(a);
        sub.setText(s.item.size > s.item.max
                ? a.getString(R.string.logs_zip_item_cut_sub, s.item.entry, LogsZip.size(s.item.size), LogsZip.size(s.item.max))
                : s.item.entry + "  ·  " + LogsZip.size(s.item.size));
        sub.setTextSize(12.5f);
        sub.setTextColor(Ui.DIM);
        col.addView(sub);
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        r.setOnClickListener(v -> box.toggle());
        return r;
    }

    // -- the description, the picker, the writing

    private static void describe(Activity a, Plan p) {
        boolean error = false;
        for (Src s : p.srcs) {
            error |= s.item.selected && s.record != null && ReportDescription.errorRecord(s.record.kind, s.record.crash);
        }
        ReportAsk.ask(a, error, text -> pick(a, p, text));
    }

    private static void pick(Activity a, Plan p, String description) {
        Context app = a.getApplicationContext();
        long now = System.currentTimeMillis();
        final String defaultName = LogsZip.zipName(now, TimeZone.getDefault());
        List<LogsZip.Item> items = new ArrayList<>();
        for (Src s : p.srcs) {
            items.add(s.item);
        }
        final List<LogsZip.Slot> slots = LogsZip.allocate(items, LogsZip.TOTAL_CAP);
        LogsZip.Report rep = new LogsZip.Report();
        rep.saved = new SimpleDateFormat("yyyy-MM-dd HH:mm Z", Locale.ROOT).format(new Date(now));
        rep.app = CrashReport.appVersion(app);
        rep.phone = CrashReport.phone();
        rep.memory = CrashReport.memory(app);
        rep.filter = p.filterName;
        rep.rooted = p.rooted;
        rep.description = description;
        rep.slots = slots;
        for (Src s : p.srcs) {
            if (!s.item.selected) {
                rep.left.add(s.item.entry);
                if (s.item.entry.equals("rooted/port.conf")) {
                    p.portFile = "not included (turned off)";
                }
            }
        }
        rep.portFile = p.portFile;
        final String reportText = LogsZip.reportText(rep);
        final Map<LogsZip.Item, Src> by = new LinkedHashMap<>();
        for (Src s : p.srcs) {
            by.put(s.item, s);
        }
        CrashReport.Record newest = null;
        for (Src s : p.srcs) {
            if (s.item.selected && s.record != null && ReportDescription.errorRecord(s.record.kind, s.record.crash)) {
                newest = s.record;
                break;
            }
        }
        final CrashReport.Record error = newest;
        SaveAs.ask(a, defaultName, "application/zip", out -> write(app, out, reportText, slots, by), (name, err) -> {
            if (name == null) {
                Toast.makeText(a, a.getString(R.string.logs_zip_failed_toast, err), Toast.LENGTH_LONG).show();
                return;
            }
            AppLog.note(app, "logs zip saved: " + slots.size() + " items");
            Sheet.with(a)
                    .title(a.getString(R.string.logs_zip_saved_title))
                    .text(a.getString(R.string.logs_zip_saved_message, name))
                    .button(a.getString(R.string.logs_report_button), false, () -> report(a, p, error, description, name))
                    .link(a.getString(R.string.logs_done_button), null)
                    .show();
        });
    }

    /** The issue after the zip: the newest error record's own report, else one in words; the body says to attach @zipName. */
    private static void report(Activity a, Plan p, CrashReport.Record error, String description, String zipName) {
        if (error != null) {
            CrashReport.openIssueWith(a, error, description, zipName);
            return;
        }
        LinkedHashMap<String, String> facts = new LinkedHashMap<>();
        facts.put("App", CrashReport.appVersion(a));
        facts.put("Phone", CrashReport.phone());
        CrashReport.openInWordsWith(a, facts, p.filter, description, zipName);
    }

    private static void write(Context c, OutputStream out, String reportText, List<LogsZip.Slot> slots, Map<LogsZip.Item, Src> by)
            throws IOException {
        Map<String, String> pre = CrashReport.prefixes(c);
        try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(out, 1 << 16))) {
            z.setLevel(6);
            put(z, "report.txt", utf8(reportText));
            for (LogsZip.Slot s : slots) {
                if (s.omitted) {
                    continue;
                }
                Src src = by.get(s.item);
                z.putNextEntry(new ZipEntry(s.item.entry));
                if (src.bytes != null) {
                    tailBytes(z, src.bytes, s.take);
                } else {
                    tailFile(z, src.file, src.charset, s.take, pre);
                }
                z.closeEntry();
            }
            z.finish();
        }
    }

    private static void put(ZipOutputStream z, String name, byte[] b) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(b);
        z.closeEntry();
    }

    /** The last @take bytes of @b, from the start of a line. */
    private static void tailBytes(ZipOutputStream z, byte[] b, long take) throws IOException {
        int from = (int) Math.max(0, b.length - take);
        if (from > 0) {
            while (from < b.length && b[from - 1] != '\n') {
                from++;
            }
        }
        z.write(b, from, b.length - from);
    }

    /** The last @take bytes of @f (as it was when planned; a log that grew since is read from the same distance), line by line, scrubbed. */
    private static void tailFile(ZipOutputStream z, File f, Charset cs, long take, Map<String, String> pre) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            long len = raf.length(), from = Math.max(0, len - take);
            raf.seek(from);
            InputStream in = new BufferedInputStream(new java.io.FilterInputStream(java.nio.channels.Channels.newInputStream(raf.getChannel())) {
                private long left = len - from;

                @Override
                public int read() throws IOException {
                    if (left <= 0) {
                        return -1;
                    }
                    int r = super.read();
                    if (r >= 0) {
                        left--;
                    }
                    return r;
                }

                @Override
                public int read(byte[] b, int off, int n) throws IOException {
                    if (left <= 0) {
                        return -1;
                    }
                    int r = super.read(b, off, (int) Math.min(n, left));
                    if (r > 0) {
                        left -= r;
                    }
                    return r;
                }
            }, 1 << 16);
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, cs), 1 << 16)) {
                String line;
                boolean first = true;
                while ((line = r.readLine()) != null) {
                    if (first && from > 0) {
                        first = false;
                        continue;       // the first line is cut in the middle
                    }
                    first = false;
                    if (line.length() > CrashText.MAX_LINE) {
                        line = line.substring(0, CrashText.MAX_LINE) + "…";
                    }
                    z.write(utf8(CrashText.scrub(line, pre) + "\n"));
                }
            }
        }
    }
}
