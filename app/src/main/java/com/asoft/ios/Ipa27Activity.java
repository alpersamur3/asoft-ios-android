package com.asoft.ios;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Apps from .ipa files for iOS 27, from its card's menu: the files the user picks (several at once), each copied and signed
 * on this phone one after the other (Ipa27.add), then the list of them with where each one is: waiting for iOS 27's next
 * start, being installed now (the installer's own step, as the service reads it from the run's log), installed, or not
 * installed and why. One that was not installed is not tried again: Remove takes it off the list, and picking the file
 * again is a new try. The copying goes on when the page is left (a static job), and the page shows it again when it comes back.
 */
public class Ipa27Activity extends Activity {
    static final String MENU_ITEM = "Install apps from .ipa files…";
    private static final int PICK = 1;
    private static final long POLL_MS = 700;

    /** The files being added: one at a time, in the order picked, on one thread that outlives the page. */
    private static final class Job {
        final ArrayDeque<Uri> left = new ArrayDeque<>();
        volatile String name = "", text = "";
        volatile int pct = -1;
        volatile boolean cancel;
        /** What the last file's end said, for the page that comes back. */
        volatile String said = "";
    }

    private static final Object JOB_LOCK = new Object();
    private static Job job;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            render();
            ui.postDelayed(this, POLL_MS);
        }
    };

    private LinearLayout list, addingBox;
    private TextView notice, addingName, addingText, said;
    private View addingBar, addingFill;
    private String shown = "";

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private File dir() {
        return Ipa27.dir(HostedRun.root(this));
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        DevNight.apply(this);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Ui.BG);
        frame.setFitsSystemWindows(true);
        ScrollView scroll = new ScrollView(this);
        frame.addView(scroll);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(22), dp(18), dp(22), dp(28));
        scroll.addView(col);

        TextView back = Ui.link(this, "‹ iOS 27", Ui.LINK, v -> finish());
        back.setPadding(0, dp(6), dp(12), dp(6));
        col.addView(back, new LinearLayout.LayoutParams(-2, -2));
        TextView title = Ui.text(this, col, "Apps from .ipa files", 30, Ui.TEXT);
        title.setTypeface(Ui.MEDIUM);
        title.setLayoutParams(Ui.top(dp(8)));
        TextView sub = Ui.text(this, col, "Pick one or more .ipa files. Each one is copied and signed on this phone, and iOS 27 "
                + "installs it the next time it starts, then puts it on its home screen. An app that cannot be installed says why "
                + "and is not tried again.", 15, Ui.DIM);
        sub.setLayoutParams(Ui.top(dp(8)));
        sub.setLineSpacing(0, 1.15f);

        notice = Ui.text(this, col, "", 14, Ui.DIM);
        notice.setLayoutParams(Ui.top(dp(14)));
        notice.setLineSpacing(0, 1.15f);
        notice.setVisibility(View.GONE);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.addView(Ui.capsule(this, "Choose .ipa files", false, v -> pick()));
        col.addView(actions, Ui.top(dp(20)));

        // the file being added now
        addingBox = new LinearLayout(this);
        addingBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(addingBox, Ui.top(dp(22)));
        addingName = Ui.text(this, addingBox, "", 17, Ui.TEXT);
        addingName.setTypeface(Ui.MEDIUM);
        addingText = Ui.text(this, addingBox, "", 14, Ui.DIM);
        addingText.setLayoutParams(Ui.top(dp(3)));
        FrameLayout bar = new FrameLayout(this);
        bar.setBackground(Ui.round(this, Ui.LINE, 2));
        addingBar = bar;
        addingFill = new View(this);
        addingFill.setBackground(Ui.round(this, Ui.TEXT, 2));
        bar.addView(addingFill, new FrameLayout.LayoutParams(0, -1));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(4));
        blp.topMargin = dp(10);
        addingBox.addView(bar, blp);
        TextView stop = Ui.link(this, "Stop", Ui.RED, v -> {
            synchronized (JOB_LOCK) {
                if (job != null) {
                    job.cancel = true;
                    job.left.clear();
                }
            }
        });
        stop.setPadding(0, dp(8), dp(12), dp(4));
        addingBox.addView(stop, new LinearLayout.LayoutParams(-2, -2));
        addingBox.setVisibility(View.GONE);

        said = Ui.text(this, col, "", 14, Ui.DIM);
        said.setLayoutParams(Ui.top(dp(14)));
        said.setVisibility(View.GONE);

        Ui.line(this, col, 22, 4);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list);
        setContentView(frame);
    }

    @Override
    protected void onResume() {
        super.onResume();
        shown = "";
        ui.post(poll);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(poll);
    }

    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        // an .ipa has no MIME type of its own on Android (often octet-stream, sometimes zip or none): every file, read after
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, PICK);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, "This phone has no file picker", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null) {
            return;
        }
        List<Uri> picked = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int k = 0; k < clip.getItemCount(); k++) {
                if (clip.getItemAt(k).getUri() != null) {
                    picked.add(clip.getItemAt(k).getUri());
                }
            }
        } else if (data.getData() != null) {
            picked.add(data.getData());
        }
        if (picked.isEmpty()) {
            return;
        }
        boolean startThread;
        synchronized (JOB_LOCK) {
            startThread = job == null;
            if (startThread) {
                job = new Job();
            }
            job.left.addAll(picked);
        }
        if (startThread) {
            Context app = getApplicationContext();
            Thread t = new Thread(() -> work(app), "ipa-add");
            t.start();
        }
        shown = "";
        render();
    }

    /** The job's thread: each picked file in turn, until none is left. */
    private static void work(Context app) {
        File dir = Ipa27.dir(HostedRun.root(app));
        ContentResolver cr = app.getContentResolver();
        while (true) {
            Uri u;
            Job j;
            synchronized (JOB_LOCK) {
                j = job;
                u = j.left.poll();
                if (u == null) {
                    job = null;
                    lastSaid = j.said;
                    return;
                }
            }
            String name = "an .ipa";
            long size = -1;
            try (Cursor c = cr.query(u, new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    if (!c.isNull(0)) {
                        name = c.getString(0);
                    }
                    if (!c.isNull(1)) {
                        size = c.getLong(1);
                    }
                }
            } catch (RuntimeException ignored) {
                // a provider without the columns: the name and size stay unknown
            }
            j.cancel = false;
            j.name = name;
            j.text = "Starting";
            j.pct = 0;
            final String fileName = name;
            String result;
            try (InputStream in = cr.openInputStream(u)) {
                if (in == null) {
                    throw new IOException("the file could not be opened");
                }
                // the installer's add-on part beside the list: the rooted mode's session script reads it from there
                try (InputStream a = app.getAssets().open(Ipa27.ADDON_ASSET)) {
                    Ipa27.keepAddon(dir, Io.readAll(a));
                }
                Ipa27.Item it = Ipa27.add(dir, in, size, fileName, (what, pct) -> {
                    j.text = what;
                    j.pct = pct;
                }, () -> j.cancel, () -> app.getFilesDir().getUsableSpace());
                result = it.name + (it.version.isEmpty() ? "" : " " + it.version) + " waits for iOS 27's next start.";
                AppLog.note(app, "ipa: added " + it.bundle + " " + it.version + " from " + fileName + ": " + Ipa27.gb(it.ipaSize)
                        + ", unpacks to " + Ipa27.gb(it.unpacked) + ", " + it.signed + " Mach-O signed, " + it.hashes.size()
                        + " CDHash(es)" + (it.taskAllowOff > 0 ? ", get-task-allow off" : "")
                        + (it.systemOff > 0 ? ", " + it.systemOff + " system-only entitlement(s) left out" : ""));
            } catch (IOException | RuntimeException e) {
                result = fileName + " was not added: " + (e.getMessage() == null ? e.toString() : e.getMessage());
                AppLog.note(app, "ipa: " + result);
            }
            j.said = j.said.isEmpty() ? result : j.said + "\n" + result;
        }
    }

    /** What the last job said, for the page after its thread ended. */
    private static volatile String lastSaid = "";

    // ---- the page ----

    private void render() {
        Job j;
        synchronized (JOB_LOCK) {
            j = job;
        }
        // the file being added
        if (j != null) {
            addingBox.setVisibility(View.VISIBLE);
            int waiting = j.left.size();
            addingName.setText("Adding " + j.name + (waiting > 0 ? "  ·  " + waiting + " more after it" : ""));
            addingText.setText(j.text);
            setFill(addingFill, addingBar, j.pct);
        } else {
            addingBox.setVisibility(View.GONE);
        }
        String s = j != null ? j.said : lastSaid;
        said.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
        said.setText(s);

        // what the last rooted session's installer said (that mode's return leaves it in the folder)
        boolean running = HostedService.running();
        if (!running) {
            String r = Ipa27.absorbRooted(dir(), x -> AppLog.note(this, x));
            if (!r.isEmpty()) {
                lastSaid = r;
                s = r;
                said.setVisibility(View.VISIBLE);
                said.setText(s);
            }
        }
        List<String> notes = new ArrayList<>();
        if (StartChoice.Mode.of(new RootedPrefs(this).startMode()) == StartChoice.Mode.ROOTED) {
            notes.add("iOS 27 starts with root on this phone. Its apps are installed at that start as well; what happened shows "
                    + "here once the phone is back in Android.");
        }
        Ipa27.Live live = Ipa27.LIVE;
        if (running && Ipa27.inboxInUse) {
            notes.add("iOS 27 is running. Apps added now are installed at its next start.");
        } else if (running) {
            notes.add("iOS 27 is running. Turn it off and start it again to install the apps that wait.");
        }
        notice.setVisibility(notes.isEmpty() ? View.GONE : View.VISIBLE);
        notice.setText(String.join("\n\n", notes));

        List<Ipa27.Item> items = Ipa27.load(dir());
        StringBuilder key = new StringBuilder();
        for (Ipa27.Item it : items) {
            key.append(it.id).append(it.state).append(it.why).append('|');
        }
        if (live.busy) {
            key.append(live.id).append(live.text).append(live.pct);
        }
        key.append(running).append(Ipa27.inboxInUse);
        if (key.toString().equals(shown)) {
            return;
        }
        shown = key.toString();
        list.removeAllViews();
        if (items.isEmpty()) {
            TextView none = Ui.text(this, list, "No apps yet.", 15, Ui.FAINT);
            none.setLayoutParams(Ui.top(dp(16)));
            return;
        }
        // newest first
        for (int k = items.size() - 1; k >= 0; k--) {
            row(items.get(k), live, running);
        }
    }

    private void row(Ipa27.Item it, Ipa27.Live live, boolean running) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(14), 0, dp(14));
        list.addView(r);
        TextView name = Ui.text(this, r, it.name + (it.version.isEmpty() ? "" : "  " + it.version), 17, Ui.TEXT);
        name.setTypeface(Ui.MEDIUM);
        TextView detail = Ui.text(this, r, it.bundle + "  ·  " + Ipa27.gb(it.unpacked) + " on iOS 27", 13, Ui.FAINT);
        detail.setLayoutParams(Ui.top(dp(2)));

        LinearLayout state = new LinearLayout(this);
        state.setOrientation(LinearLayout.HORIZONTAL);
        state.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(state, Ui.top(dp(8)));
        View dot = new View(this);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dlp.rightMargin = dp(8);
        state.addView(dot, dlp);
        TextView line = new TextView(this);
        line.setTextSize(14);
        state.addView(line, new LinearLayout.LayoutParams(0, -2, 1));

        boolean now = live.busy && it.id.equals(live.id) && Ipa27.QUEUED.equals(it.state);
        int color;
        String text;
        if (now) {
            color = Ui.ORANGE;
            text = live.text + (live.pct >= 0 ? "  ·  " + live.pct + " %" : "");
        } else if (Ipa27.INSTALLED.equals(it.state)) {
            color = Ui.GREEN;
            text = "Installed: on iOS 27's home screen";
        } else if (Ipa27.FAILED.equals(it.state)) {
            color = Ui.RED;
            text = "Not installed: " + it.why;
        } else {
            color = Ui.DIM;
            text = running && Ipa27.inboxInUse ? "Waiting its turn in this start" : "Waits for iOS 27's next start";
        }
        Ui.dot(this, dot, color);
        line.setText(text);
        line.setTextColor(Ipa27.FAILED.equals(it.state) ? Ui.RED : Ui.TEXT);
        if (now && live.pct >= 0) {
            FrameLayout bar = new FrameLayout(this);
            bar.setBackground(Ui.round(this, Ui.LINE, 2));
            View fill = new View(this);
            fill.setBackground(Ui.round(this, Ui.ORANGE, 2));
            bar.addView(fill, new FrameLayout.LayoutParams(0, -1));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(4));
            blp.topMargin = dp(10);
            r.addView(bar, blp);
            setFill(fill, bar, live.pct);
        }
        if (it.signed > 0 && !Ipa27.INSTALLED.equals(it.state)) {
            TextView signed = Ui.text(this, r, it.signed + (it.signed == 1 ? " program" : " programs") + " signed on this phone"
                    + (it.taskAllowOff > 0 ? " (debugging entitlement off, as iOS needs without Developer Mode)" : "")
                    + (it.systemOff > 0 ? "; " + it.systemOff + " entitlement" + (it.systemOff == 1 ? "" : "s")
                            + " only Apple's own programs may have left out" : ""), 12.5f, Ui.FAINT);
            signed.setLayoutParams(Ui.top(dp(6)));
        }
        boolean removable = Ipa27.FAILED.equals(it.state) || Ipa27.QUEUED.equals(it.state) && !Ipa27.inboxInUse;
        if (removable) {
            TextView rm = Ui.link(this, "Remove", Ui.RED, v -> {
                try {
                    if (!Ipa27.remove(dir(), it.id)) {
                        Toast.makeText(this, "iOS 27 may be installing it now: remove it once iOS 27 is off", Toast.LENGTH_LONG).show();
                    }
                } catch (IOException e) {
                    Toast.makeText(this, "Not removed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
                shown = "";
                render();
            });
            rm.setPadding(0, dp(8), dp(12), 0);
            r.addView(rm, new LinearLayout.LayoutParams(-2, -2));
        }
        Ui.line(this, list, 0, 0);
    }

    private static void setFill(View fill, View bar, int pct) {
        bar.post(() -> {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) fill.getLayoutParams();
            int w = pct < 0 ? 0 : bar.getWidth() * Math.min(100, pct) / 100;
            if (lp.width != w) {
                lp.width = w;
                fill.setLayoutParams(lp);
            }
        });
    }
}
