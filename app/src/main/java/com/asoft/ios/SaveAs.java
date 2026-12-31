package com.asoft.ios;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.widget.Toast;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * "Save as a file": the system's file picker (ACTION_CREATE_DOCUMENT, no storage permission) with a default name, then the same
 * bytes Share would send written where the user chose. An activity that offers it forwards onActivityResult to result().
 * One save at a time: a second ask replaces the first.
 */
final class SaveAs {
    private SaveAs() {}

    static final int REQUEST = 0x5a53;

    /** What is written: called on a thread of its own with the stream of the chosen file. */
    interface Source {
        void write(OutputStream out) throws IOException;
    }

    /** What happens after a save: the file's name as the picker gave it (it may differ from the default), or null on failure. */
    interface Done {
        void saved(String name, String error);
    }

    private static Source source;
    private static Done done;
    private static String mime = "text/plain";

    /** The picker for @name; @src writes when a place is chosen. */
    static void ask(Activity a, String name, String type, Source src, Done then) {
        source = src;
        done = then;
        mime = type;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type)
                .putExtra(Intent.EXTRA_TITLE, name);
        try {
            a.startActivityForResult(i, REQUEST);
        } catch (RuntimeException e) {
            source = null;
            done = null;
            Toast.makeText(a, R.string.save_as_no_picker_toast, Toast.LENGTH_LONG).show();
        }
    }

    /** A text saved as UTF-8, as shareFile sends it. */
    static void text(Activity a, String name, String text) {
        ask(a, name, "text/plain", out -> out.write(text.getBytes(StandardCharsets.UTF_8)), null);
    }

    /** From onActivityResult; true when the result was this class's. */
    static boolean result(Activity a, int request, int resultCode, Intent data) {
        if (request != REQUEST) {
            return false;
        }
        Source src = source;
        Done then = done;
        source = null;
        done = null;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null || src == null) {
            return true;
        }
        Uri u = data.getData();
        ContentResolver cr = a.getContentResolver();
        new Thread(() -> {
            String error = null;
            try (OutputStream out = cr.openOutputStream(u, "wt")) {
                if (out == null) {
                    throw new IOException(a.getString(R.string.ipa27_file_open_error));
                }
                src.write(out);
            } catch (IOException | RuntimeException e) {
                error = String.valueOf(e.getMessage());
            }
            final String err = error;
            String name = nameOf(a, cr, u);
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) {
                    return;
                }
                if (then != null) {
                    then.saved(err == null ? name : null, err);
                } else {
                    Toast.makeText(a, err == null ? a.getString(R.string.save_as_saved_toast, name)
                            : a.getString(R.string.save_as_failed_toast, err), Toast.LENGTH_LONG).show();
                }
            });
        }, "save-as").start();
        return true;
    }

    private static String nameOf(Activity a, ContentResolver cr, Uri u) {
        try (Cursor c = cr.query(u, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) {
                return c.getString(0);
            }
        } catch (RuntimeException e) {
            // the picker's provider gave no name
        }
        String last = u.getLastPathSegment();
        return last == null ? a.getString(R.string.save_as_fallback_name) : last;
    }
}
