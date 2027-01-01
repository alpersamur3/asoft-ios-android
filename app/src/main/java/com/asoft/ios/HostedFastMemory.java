package com.asoft.ios;

import android.app.Activity;
import android.widget.Toast;

/** The menu row and the question of "Fast memory" (HostedPrefs.fastMemory), the same for every hosted system. */
final class HostedFastMemory {
    private HostedFastMemory() {}

    static HomeSystem.Row row(Activity activity, HostedSystem s, Runnable changed) {
        return HomeSystem.Row.of(HostedPrefs.fastMemoryMenu(HostedPrefs.fastMemory(activity, s)), "", () -> ask(activity, s, changed));
    }

    /** On (the default) or off; kept for the next start. */
    private static void ask(Activity activity, HostedSystem s, Runnable changed) {
        boolean on = HostedPrefs.fastMemory(activity, s);
        new Ask(activity)
                .setTitle(HostedPrefs.FAST_MEMORY_TITLE + ": " + HostedPrefs.fastMemoryLabel(on))
                .setMessage(HostedPrefs.fastMemoryExplain(s))
                .setPositiveButton(activity.getString(on ? R.string.common_turn_off : R.string.common_turn_on), (d, w) -> {
                    HostedPrefs.setFastMemory(activity, s, !on);
                    Toast.makeText(activity, HostedPacing.chosen(HostedPrefs.FAST_MEMORY_TITLE, HostedPrefs.fastMemoryLabel(!on),
                            HostedService.running(s)), Toast.LENGTH_LONG).show();
                    changed.run();
                })
                .setNegativeButton(activity.getString(R.string.common_cancel), null)
                .show();
    }
}
