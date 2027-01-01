package com.asoft.ios;

import android.app.Activity;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The question before a system starts without root (DESIGN.md "Questions": a title that asks, one sentence, Start and Cancel), and the
 * one memory line that stands in it, or in the question a system already asks (iOS 27's and macOS's "With root / Without root"),
 * while memory is tight. The words and the rule are StartMemory's (pure, tested); this class reads the phone and draws.
 * <p>
 * A tap on a system's picture always asks; the Start button under it asks only when memory is tight (the picture's tap must not
 * start a system by a brush of the finger, the button is meant). A question that showed the memory line tells LowMemory so, and the
 * memory sheet of the same start (MemoryBeforeStart) is then not shown a second time.
 */
final class StartConfirm {
    private StartConfirm() {}

    /** Memory is tight for a start of @s now: what is available against what the start takes, as LowMemory.askBeforeStart reads them. */
    static boolean tight(Activity a, HostedSystem s) {
        return StartMemory.tight(PhoneMemory.available(a), HostedPrefs.needBytes(HostedPrefs.ramMiB(a, s)));
    }

    /**
     * The memory line of @s's start with its button, or null when memory is not tight or there is nothing to say (the clean-up loop is
     * on). Showing it marks the start's memory as asked (LowMemory.markAsked): the caller puts it in a question that leads to the start.
     */
    static View memoryView(Activity a, HostedSystem s) {
        StartMemory.Hint h = StartMemory.hint(tight(a, s), MemoryCleaner.enabled(a), MemoryCleaner.supported(a), WirelessAdb.supported());
        if (h == StartMemory.Hint.NONE) {
            return null;
        }
        LowMemory.markAsked(SystemClock.elapsedRealtime());
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView line = Ui.text(a, box, StartMemory.line(h), 14, Ui.ORANGE);
        line.setLineSpacing(0, 1.1f);
        line.setPadding(0, Ui.dp(a, 10), 0, 0);
        String word = h == StartMemory.Hint.TURN_ON
                ? a.getString(R.string.start_confirm_turn_on_link, a.getString(R.string.settings_free_memory_title))
                : a.getString(R.string.start_confirm_pair_with_link, a.getString(R.string.settings_wadb_title));
        TextView action = Ui.quietLink(a, word, null);
        action.setTextColor(Ui.TEXT);
        action.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        action.setPadding(0, Ui.dp(a, 8), Ui.dp(a, 12), Ui.dp(a, 8));
        action.setOnClickListener(v -> {
            if (h == StartMemory.Hint.TURN_ON) {
                MemoryCleaner.setEnabled(a, true);
                line.setText(StartMemory.TURNED_ON);
                line.setTextColor(Ui.DIM);
                action.setVisibility(View.GONE);
            } else if (a instanceof MainActivity) {
                // the existing pairing screen (the settings' Wireless debugging row)
                ((MainActivity) a).wirelessDebugging();
            }
        });
        box.addView(action, new LinearLayout.LayoutParams(-2, -2));
        return box;
    }

    /**
     * "Start iOS 16?", one sentence, the memory line while memory is tight, Start and Cancel. @rooted the start is the rooted mode's
     * (its sentence says so, and its memory is the rooted session's own: no memory line). @go runs on Start.
     */
    static void ask(Activity a, HostedSystem s, boolean rooted, Runnable go) {
        Ask q = new Ask(a).setTitle(StartMemory.title(s)).setMessage(StartMemory.sentence(s, rooted));
        View mem = rooted ? null : memoryView(a, s);
        if (mem != null) {
            q.setView(mem);
        }
        q.setPositiveButton(a.getString(R.string.memory_before_start_button), (d, w) -> go.run())
                .setNegativeButton(a.getString(R.string.common_cancel), (d, w) -> LowMemory.clearAsked())
                .setOnCancelListener(d -> LowMemory.clearAsked())
                .show();
    }
}
