package com.asoft.ios;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The page of a port request, after the phone was read (PortRequestFlow): what goes to GitHub, and the ways to send it. A
 * pull request in two steps, each a button that opens GitHub in the browser: the user's own copy of the project (once; the
 * page remembers that its link was opened), then the new-file page with the request filled in, with the taps GitHub wants
 * written beside it. Under them the issue, in one tap, and at the end every line that goes to GitHub.
 * <p>
 * It is a page and not a chain of dialogs so that it is still there when the user comes back from GitHub: the steps stay
 * readable, the second button is one tap away, and the phone is not read again. The request it shows is kept in its saved
 * state as plain strings (PortRequest.Sheet), so it also comes back when Android ended the app meanwhile. Nothing is sent by
 * the app and nothing goes to the clipboard; the words are PortRequest's.
 */
public class PortRequestActivity extends Activity {
    private static final String PREFS = "port_request", FORK_AT = "fork_opened_at";
    private static final String KEY_SHEET = "sheet", KEY_FORK = "fork", KEY_PR = "pr", KEY_ISSUE = "issue", KEY_SAVED = "saved";
    /** A saved state travels through a Binder transaction (about 1 MB for everything in flight): a larger request is not kept. */
    private static final int MAX_KEPT = 300_000;

    /** The request the flow hands to the page it starts: too much for an Intent when a phone's facts are large. */
    private static PortRequest.Sheet handed;

    private PortRequest.Sheet sheet;
    private LinearLayout box;
    private ScrollView scroll;
    private TextView factsHead;
    /** What was opened from this page, for the line under each button. */
    private boolean forkOpened, prOpened, issueOpened;
    /** The name the request's file has in Downloads, once it is saved. */
    private String saved;
    private boolean saving;
    private AlertDialog dialog;

    /** Opens the page for @d. */
    static void show(Activity from, PortRequest.Draft d) {
        handed = PortRequest.Sheet.of(d);
        from.startActivity(new Intent(from, PortRequestActivity.class));
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        DevNight.apply(this);
        if (state != null) {
            sheet = PortRequest.Sheet.unpack(state.getStringArrayList(KEY_SHEET));
            forkOpened = state.getBoolean(KEY_FORK);
            prOpened = state.getBoolean(KEY_PR);
            issueOpened = state.getBoolean(KEY_ISSUE);
            saved = state.getString(KEY_SAVED);
        } else {
            sheet = handed;
        }
        handed = null;
        if (sheet == null) {
            // nothing to show (a request too large to keep, and the app was ended meanwhile): the panel is where one is made
            Toast.makeText(this, R.string.port_request_gone_toast, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFitsSystemWindows(true);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(32));
        scroll.addView(box);
        setContentView(scroll);
        draw();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (sheet != null && sheet.size() <= MAX_KEPT) {
            out.putStringArrayList(KEY_SHEET, sheet.pack());
        }
        out.putBoolean(KEY_FORK, forkOpened);
        out.putBoolean(KEY_PR, prOpened);
        out.putBoolean(KEY_ISSUE, issueOpened);
        out.putString(KEY_SAVED, saved);
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private TextView text(String s, float sp, int color, int topDp) {
        TextView t = Ui.text(this, box, s, sp, color);
        t.setLineSpacing(dp(2), 1f);
        ((LinearLayout.LayoutParams) t.getLayoutParams()).topMargin = dp(topDp);
        return t;
    }

    private TextView add(TextView t, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = dp(topDp);
        box.addView(t, lp);
        return t;
    }

    private void draw() {
        box.removeAllViews();
        box.addView(Ui.link(this, getString(R.string.port_request_back_link), Ui.LINK, v -> finish()), new LinearLayout.LayoutParams(-2, -2));
        text(PortRequest.pageTitle(sheet), 24, Ui.TEXT, 6).setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        text(sheet.brief, 15, Ui.TEXT, 10);
        if (!sheet.tooLong.isEmpty()) {
            text(sheet.tooLong, 14, Ui.ORANGE, 8);
        }
        text(PortRequest.PAGE_NOTE, 14, Ui.DIM, 8);
        add(Ui.link(this, getString(R.string.port_request_read_it_link), Ui.LINK, v -> scroll.smoothScrollTo(0, factsHead.getTop() - dp(12))), 0).setPadding(0, dp(9), dp(8), dp(9));

        // the pull request: the copy, then the file
        boolean before = prefs().getLong(FORK_AT, 0) > 0;
        boolean forkKnown = forkOpened || before;
        Ui.line(this, box, 14, 0);
        text(getString(R.string.port_request_pr_title), 19, Ui.TEXT, 18).setTypeface(Ui.MEDIUM);
        text(getString(R.string.port_request_pr_body), 14, Ui.DIM, 6);

        text(getString(forkKnown ? R.string.port_request_fork_head : R.string.port_request_fork_head_once), 16, Ui.TEXT, 22).setTypeface(Ui.MEDIUM);
        text(PortRequest.FORK_TEXT, 14, Ui.DIM, 6);
        add(Ui.capsule(this, getString(forkKnown ? R.string.port_request_fork_again_button : R.string.port_request_fork_button), forkKnown, v -> openFork()), 12);
        String forkSays = PortRequest.forkState(forkOpened, before);
        if (forkSays != null) {
            text(forkSays, 13.5f, Ui.GREEN, 8);
        }

        text(PortRequest.prHead(sheet), 16, Ui.TEXT, 26).setTypeface(Ui.MEDIUM);
        text(PortRequest.prText(sheet), 14, Ui.DIM, 6);
        add(Ui.capsule(this, getString(R.string.port_request_pr_button), !forkKnown, v -> withFile(() -> prOpened |= open(sheet.prUrl))), 12);
        if (prOpened) {
            text(getString(R.string.port_request_pr_opened_message), 13.5f, Ui.GREEN, 8);
        }

        // the issue
        Ui.line(this, box, 24, 0);
        text(getString(R.string.port_request_issue_title), 19, Ui.TEXT, 18).setTypeface(Ui.MEDIUM);
        text(PortRequest.issueText(sheet), 14, Ui.DIM, 6);
        add(Ui.capsule(this, getString(R.string.port_request_issue_button), true, v -> withFile(() -> issueOpened |= open(sheet.issueUrl))), 12);
        if (issueOpened) {
            text(getString(R.string.port_request_issue_opened_message), 13.5f, Ui.GREEN, 8);
        }
        if (saved != null) {
            text(PortRequest.savedText(saved), 13.5f, Ui.DIM, 12);
        }

        // every line that goes to GitHub
        Ui.line(this, box, 24, 0);
        factsHead = text(getString(R.string.port_request_facts_title), 19, Ui.TEXT, 18);
        factsHead.setTypeface(Ui.MEDIUM);
        TextView facts = text(sheet.readable, 11, Ui.DIM, 8);
        facts.setTypeface(Typeface.MONOSPACE);
        facts.setTextIsSelectable(true);
        Ui.line(this, box, 22, 0);
        add(Ui.link(this, getString(R.string.common_close), Ui.LINK, v -> finish()), 8).setPadding(0, dp(9), dp(8), dp(9));
    }

    /** Step 1: GitHub's page for the user's own copy. That it was opened is remembered; whether the copy was made, GitHub knows. */
    private void openFork() {
        if (open(PortRequest.forkUrl(CrashReport.REPO))) {
            forkOpened = true;
            prefs().edit().putLong(FORK_AT, System.currentTimeMillis()).apply();
            draw();
        }
    }

    /**
     * Runs @then (a button that opens GitHub with the request): at once for a request that fits its link; for one that does
     * not, after the whole request is in Downloads (once per page; Downloads.save leaves no second copy of the same file).
     * When it cannot be saved, the user is told what GitHub will show without it, and may go on.
     */
    private void withFile(Runnable then) {
        if (!sheet.fileNeeded || saved != null) {
            then.run();
            draw();
            return;
        }
        if (saving) {
            return;
        }
        saving = true;
        Toast.makeText(this, R.string.port_request_saving_toast, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String name = null;
            String why = null;
            try {
                name = Downloads.save(getApplicationContext(), sheet.fileName, "text/markdown", sheet.fileText);
            } catch (java.io.IOException | RuntimeException e) {
                why = RootedShell.oneLine(String.valueOf(e.getMessage()));
            }
            final String got = name;
            final String problem = why;
            runOnUiThread(() -> {
                saving = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (got != null) {
                    saved = got;
                    then.run();
                    draw();
                    return;
                }
                dismissDialog();
                dialog = new AlertDialog.Builder(this)
                        .setTitle(R.string.port_request_not_saved_title)
                        .setMessage(PortRequest.notSavedText(problem))
                        .setPositiveButton(R.string.port_request_open_github_button, (d, w) -> {
                            then.run();
                            draw();
                        })
                        .setNegativeButton(R.string.common_cancel, null)
                        .show();
            });
        }, "port-request-save").start();
    }

    /** Opens @url in the browser; false when the phone has none. */
    private boolean open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            return true;
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.port_request_no_browser_toast, Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private void dismissDialog() {
        if (dialog != null) {
            dialog.dismiss();
            dialog = null;
        }
    }

    @Override
    protected void onDestroy() {
        dismissDialog();
        super.onDestroy();
    }
}
