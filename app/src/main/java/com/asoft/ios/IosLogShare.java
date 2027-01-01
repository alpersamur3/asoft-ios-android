package com.asoft.ios;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * "Share iOS's log": the screens' side of HostedIosLog. It asks first (what the file is, that iOS 27 must be off, that the log can
 * hold names), reads iOS 27's last boot from the Data store in a thread while a dialog with Cancel is up, and hands the .zip to
 * Android's share sheet through ShareProvider. Nothing is sent by the app itself, and the store is only read.
 */
final class IosLogShare {
    private IosLogShare() {}

    /** The reader's file in the native library folder. */
    static File reader(Context c) {
        return new File(c.getApplicationInfo().nativeLibraryDir, HostedIosLog.READER);
    }

    /** Whether the entry is worth showing: a store is there and this build carries the reader. */
    static boolean offered(Context c) {
        return reader(c).isFile() && HostedData.store(HostedRun.data(HostedRun.root(c))).isFile();
    }

    /** Why the log cannot be read now (HostedIosLog.refusal); null when it can. Reads /proc: not on the UI thread. */
    static String refusal(Context c) {
        File store = HostedData.store(HostedRun.data(HostedRun.root(c)));
        boolean running = HostedService.running() || HostedService.guestAlive(c) || SetupService.busy();
        return HostedIosLog.refusal(reader(c).isFile(), store.isFile(), running, store.canRead());
    }

    /** The question, then the reading. */
    static void ask(Activity a) {
        new Thread(() -> {
            String no = refusal(a);
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) {
                    return;
                }
                if (no != null) {
                    Toast.makeText(a, no, Toast.LENGTH_LONG).show();
                    return;
                }
                new AlertDialog.Builder(a)
                        .setTitle(R.string.ios_log_share_title)
                        .setMessage(R.string.ios_log_share_confirm_message)
                        .setPositiveButton(R.string.port_request_read_it_link, (d, w) -> read(a))
                        .setNegativeButton(R.string.common_cancel, null)
                        .show();
            });
        }, "ioslog-ask").start();
    }

    private static void read(Activity a) {
        final Context app = a.getApplicationContext();
        final boolean[] cancelled = {false};
        final Process[] running = {null};
        AlertDialog wait = new AlertDialog.Builder(a)
                .setTitle(R.string.ios_log_share_title)
                .setMessage(R.string.ios_log_share_reading_message)
                .setCancelable(false)
                .setNegativeButton(R.string.common_cancel, (d, w) -> {
                    synchronized (cancelled) {
                        cancelled[0] = true;
                        if (running[0] != null) {
                            running[0].destroyForcibly();
                        }
                    }
                })
                .show();
        new Thread(() -> {
            String error = null;
            HostedIosLog.Result r = null;
            // checked again here: a start since the question (an adb-driven one, say) would have iOS writing under the reader
            String no = refusal(app);
            if (no != null) {
                error = no;
            } else {
                File d = ShareProvider.dir(app);
                File[] old = d.listFiles();
                if (old != null) {
                    for (File f : old) {
                        f.delete();
                    }
                }
                File zip = new File(d, HostedIosLog.zipName(new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date())));
                try {
                    if (!d.isDirectory() && !d.mkdirs()) {
                        throw new IOException("cannot make " + d);
                    }
                    r = HostedIosLog.read(reader(app), HostedData.store(HostedRun.data(HostedRun.root(app))),
                            new File(app.getCacheDir(), "ioslog"), zip, Brand.NAME + " " + CrashReport.appVersion(app),
                            new HostedIosLog.Handle() {
                                @Override
                                public void set(Process p) {
                                    synchronized (cancelled) {
                                        running[0] = p;
                                        if (cancelled[0]) {
                                            p.destroyForcibly();
                                        }
                                    }
                                }

                                @Override
                                public boolean cancelled() {
                                    synchronized (cancelled) {
                                        return cancelled[0];
                                    }
                                }
                            });
                    AppLog.note(app, "ioslog: " + r.line());
                } catch (IOException e) {
                    zip.delete();
                    error = "cancelled".equals(e.getMessage()) ? ""
                            : app.getString(R.string.ios_log_share_read_failed_error, e.getMessage());
                    AppLog.note(app, "ioslog: " + e.getMessage());
                }
            }
            final String text = error;
            final HostedIosLog.Result done = r;
            a.runOnUiThread(() -> {
                wait.dismiss();
                if (a.isFinishing() || a.isDestroyed()) {
                    return;
                }
                if (done == null) {
                    if (text != null && !text.isEmpty()) {
                        new AlertDialog.Builder(a).setTitle(R.string.ios_log_share_title).setMessage(text)
                                .setPositiveButton(R.string.common_ok, null).show();
                    }
                    return;
                }
                share(a, done);
            });
        }, "ioslog-read").start();
    }

    private static void share(Activity a, HostedIosLog.Result r) {
        Uri u = ShareProvider.uri(a, r.zip);
        Intent send = new Intent(Intent.ACTION_SEND).setType("application/zip")
                .putExtra(Intent.EXTRA_SUBJECT, a.getString(R.string.ios_log_share_subject, Brand.NAME))
                .putExtra(Intent.EXTRA_TEXT, r.line())
                .putExtra(Intent.EXTRA_STREAM, u)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(r.zip.getName(), u));
        a.startActivity(Intent.createChooser(send, a.getString(R.string.ios_log_share_chooser)));
    }
}
