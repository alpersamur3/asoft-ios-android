package com.asoft.ios;

import android.app.Activity;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.List;

/**
 * The port request, as the screens start it: for a phone that has no port, and for a port that needs an update (its
 * maintainer's flag, or an Android version it was not run on). A phone without a port that fails a floor no port can change
 * (PortRequest.blocking) is told so and gets no request: before root is asked for what the app reads itself, and after the
 * reading for the GPU. The steps: say what is read and ask; ask root (RootedGrant);
 * without root, say that root is needed and stop (no issue); with root, read the phone read-only (PortProbe, through
 * RootedShell) and open the request's page (PortRequestActivity), which shows everything that was read and opens
 * it as an issue: one line about the phone and the packed facts, in a link (PortRequest). After a session on a made-up port
 * the same issue carries the answers of "How did it go?" ({@link #withResult}). Nothing is sent by the app and nothing goes to the clipboard. What can be tested without a phone is
 * in PortRequest, PortProbe, ReportPack and PortFilter.
 */
final class PortRequestFlow {
    private PortRequestFlow() {
    }

    /** A phone with no port. */
    static void forNewPort(Activity a) {
        start(a, PortRequest.Kind.NEW_PORT, null, null);
    }

    /** A port that needs an update; @why is the maintainer's reason or the Android version line. */
    static void forUpdate(Activity a, PortFile port, String why) {
        start(a, PortRequest.Kind.UPDATE, port, why);
    }

    /**
     * How the rooted mode went on a phone without a port, together with the phone's facts, as one issue. @withoutFacts sends the
     * answers alone: for who does not want the facts read, and where they cannot be.
     */
    static void withResult(Activity a, PortRequest.Tried tried, PortFile port, Runnable withoutFacts) {
        new Ask(a)
                .setTitle(PortStatusReport.WITH_FACTS_TITLE)
                .setMessage(PortStatusReport.WITH_FACTS_TEXT + "\n\n" + PortRequest.askText(PortRequest.Kind.NEW_PORT, null))
                .setPositiveButton(PortRequest.ASK_ROOT, (d, w) -> askRoot(a, PortRequest.Kind.NEW_PORT, port, null, tried, withoutFacts))
                .setNegativeButton(PortStatusReport.ONLY_ANSWERS, (d, w) -> withoutFacts.run())
                .show();
    }

    private static void start(Activity a, PortRequest.Kind kind, PortFile port, String why) {
        if (kind != PortRequest.Kind.NEW_PORT) {
            ask(a, kind, port, why);
            return;
        }
        // The engine's own check needs no root: a phone it already rules out is not asked for root.
        Ask.Shown checking = waiting(a, a.getString(R.string.port_request_flow_checking_title),
                a.getString(R.string.port_request_flow_checking_message));
        new Thread(() -> {
            String blocked = null;
            try {
                PortProbe.App app = new PortProbe.App();
                app.selftest = HostedDevice.selftest(a);
                PortFacts f = new PortFacts();
                PortProbe.host(f, app, new ArrayList<String>());
                blocked = PortRequest.blockedText(PortRequest.floors(f));
            } catch (RuntimeException e) {
                // not read: the request goes on, and the reading as root decides
            }
            final String text = blocked;
            a.runOnUiThread(() -> {
                if (checking.isShowing()) {
                    checking.dismiss();
                }
                if (gone(a)) {
                    return;
                }
                if (text != null) {
                    blocked(a, text);
                } else {
                    ask(a, kind, port, why);
                }
            });
        }, "port-request-floors").start();
    }

    private static void blocked(Activity a, String text) {
        new Ask(a).setTitle(PortRequest.BLOCKED_TITLE).setMessage(text).setPositiveButton(a.getString(R.string.common_ok), null).show();
    }

    private static void ask(Activity a, PortRequest.Kind kind, PortFile port, String why) {
        new Ask(a)
                .setTitle(kind == PortRequest.Kind.UPDATE ? PortRequest.ASK_TITLE_UPDATE : PortRequest.ASK_TITLE_NEW)
                .setMessage(PortRequest.askText(kind, why))
                .setPositiveButton(PortRequest.ASK_ROOT, (d, w) -> askRoot(a, kind, port, why, null, null))
                .setNegativeButton(StartChoice.CANCEL, null)
                .show();
    }

    private static Ask.Shown waiting(Activity a, String title, String text) {
        Ask.Shown d = new Ask(a).setTitle(title).setMessage(text).setCancelable(false).create();
        d.setCanceledOnTouchOutside(false);
        d.show();
        return d;
    }

    private static boolean gone(Activity a) {
        return a.isFinishing() || a.isDestroyed();
    }

    private static void askRoot(Activity a, PortRequest.Kind kind, PortFile port, String why, PortRequest.Tried tried, Runnable orElse) {
        Ask.Shown asking = waiting(a, StartChoice.ASKING_TITLE, StartChoice.ASKING_TEXT);
        new Thread(() -> {
            RootedGrant.Reading g = RootedGrant.ask();
            a.runOnUiThread(() -> {
                if (asking.isShowing()) {
                    asking.dismiss();
                }
                if (gone(a)) {
                    return;
                }
                if (g.isRoot()) {
                    read(a, kind, port, why, tried, orElse);
                } else {
                    new Ask(a).setTitle(PortRequest.noRootTitle()).setMessage(PortRequest.noRootText(g))
                            .setPositiveButton(a.getString(R.string.common_ok), (d, w) -> then(orElse)).show();
                }
            });
        }, "port-request-grant").start();
    }

    private static void then(Runnable orElse) {
        if (orElse != null) {
            orElse.run();
        }
    }

    private static void read(Activity a, PortRequest.Kind kind, PortFile port, String why, PortRequest.Tried tried, Runnable orElse) {
        Ask.Shown reading = waiting(a, a.getString(R.string.port_request_flow_collecting_title),
                a.getString(R.string.port_request_flow_collecting_message));
        new Thread(() -> {
            PortRequest.Draft draft;
            String blocked;
            try {
                PortFacts facts = PortProbe.collect(rootReader(), appFacts(a), tried == null ? requestLines(kind, port, why) : triedLines(tried, port));
                blocked = kind == PortRequest.Kind.NEW_PORT && tried == null ? PortRequest.blockedText(PortRequest.floors(facts)) : null;
                draft = PortRequest.build(facts, kind, why, CrashReport.appVersion(a), tried);
            } catch (RuntimeException e) {
                a.runOnUiThread(() -> {
                    if (reading.isShowing()) {
                        reading.dismiss();
                    }
                    if (!gone(a)) {
                        new Ask(a).setTitle(a.getString(R.string.port_request_flow_read_failed_title))
                                .setMessage(a.getString(R.string.port_request_flow_read_failed_message,
                                        RootedShell.oneLine(String.valueOf(e.getMessage()))))
                                .setPositiveButton(a.getString(R.string.common_ok), (d, w) -> then(orElse)).show();
                    }
                });
                return;
            }
            final PortRequest.Draft done = draft;
            final String stop = blocked;
            a.runOnUiThread(() -> {
                if (reading.isShowing()) {
                    reading.dismiss();
                }
                if (gone(a)) {
                    return;
                }
                if (stop != null) {
                    blocked(a, stop);
                } else {
                    PortRequestActivity.show(a, done, tried != null);
                }
            });
        }, "port-request-read").start();
    }

    /** The lines of the "request" section that say what this is for. */
    static List<String> requestLines(PortRequest.Kind kind, PortFile port, String why) {
        List<String> l = new ArrayList<>();
        l.add("kind=" + (kind == PortRequest.Kind.UPDATE ? "update" : "new"));
        if (port != null) {
            l.add("port=" + port.path);
            l.add("port_tier=" + port.tier);
            l.add("port_tested_sdk=" + (port.hasTestedSdk() ? port.sdkLow + "-" + port.sdkHigh : "none"));
            l.add("port_runtime=" + port.runtime);
        }
        if (why != null) {
            l.add("reason=" + RootedShell.oneLine(why));
        }
        return l;
    }

    /** The same section for a phone the rooted mode was tried on: a new port is asked for, and what was tried and made up. */
    static List<String> triedLines(PortRequest.Tried tried, PortFile port) {
        List<String> l = requestLines(PortRequest.Kind.NEW_PORT, null, null);
        l.addAll(tried.facts(port));
        return l;
    }

    /** What the app knows without root: its version, the root manager apps with their versions, the su files, the engine's check. */
    private static PortProbe.App appFacts(Activity a) {
        PortProbe.App app = new PortProbe.App();
        PackageManager pm = a.getPackageManager();
        try {
            android.content.pm.PackageInfo me = pm.getPackageInfo(a.getPackageName(), 0);
            app.appVersion = me.versionName + " (" + me.getLongVersionCode() + ")";
        } catch (PackageManager.NameNotFoundException e) {
            app.appVersion = "?";
        }
        RootDetect.Found found = RootDetect.look(a);
        for (String pkg : found.managerApps) {
            String version = "?";
            try {
                version = String.valueOf(pm.getPackageInfo(pkg, 0).versionName);
            } catch (PackageManager.NameNotFoundException | RuntimeException e) {
                // listed without a version
            }
            app.managers.add(pkg + " " + version);
        }
        app.suFiles.addAll(found.suFiles);
        try {
            app.selftest = HostedDevice.selftest(a);
        } catch (RuntimeException e) {
            app.selftest = null;
        }
        return app;
    }

    /** Runs each command as root, one su call each, read only, with a limit on silence and on the whole. */
    static PortProbe.Root rootReader() {
        return command -> {
            List<String> lines = new ArrayList<>();
            RootedShell.Outcome o = new RootedShell(command).run(null, lines::add, () -> 10_000L, 40_000L);
            String problem = o.fault != null ? o.fault : o.cutOff ? "it did not finish in time" : o.stopped ? "it was stopped" : null;
            return new PortProbe.Out(lines, problem);
        };
    }
}
