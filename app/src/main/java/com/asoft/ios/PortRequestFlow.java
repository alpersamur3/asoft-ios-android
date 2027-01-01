package com.asoft.ios;

import android.app.Activity;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.List;

/**
 * The phone's facts next to the answers of "How did it go?", as one issue: after a session on a port the app made up
 * ({@link #withResult}). Up to 0.2.3 the same facts could also be sent without trying, as a request for a port; only the
 * sending of those is gone, the project's tools still read them. The steps: say what is read and ask; ask root (RootedGrant);
 * without root, say so and go on with the answers alone; with root, read the phone read-only (PortProbe, through RootedShell)
 * and open the page (PortRequestActivity), which shows everything that was read and opens it as an issue: one line about the
 * phone, the answers and the packed facts, in a link (PortRequest). Nothing is sent by the app and nothing goes to the
 * clipboard. What can be tested without a phone is in PortRequest, PortProbe, ReportPack and PortFilter.
 */
final class PortRequestFlow {
    private PortRequestFlow() {
    }

    /**
     * How the rooted mode went on a phone without a port, together with the phone's facts, as one issue. @withoutFacts sends the
     * answers alone: for who does not want the facts read, and where they cannot be.
     */
    static void withResult(Activity a, PortRequest.Tried tried, PortFile port, Runnable withoutFacts) {
        new Ask(a)
                .setTitle(PortStatusReport.WITH_FACTS_TITLE)
                .setMessage(PortStatusReport.WITH_FACTS_TEXT + "\n\n" + PortRequest.askText())
                .setPositiveButton(PortRequest.ASK_ROOT, (d, w) -> askRoot(a, port, tried, withoutFacts))
                .setNegativeButton(PortStatusReport.ONLY_ANSWERS, (d, w) -> withoutFacts.run())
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

    private static void askRoot(Activity a, PortFile port, PortRequest.Tried tried, Runnable orElse) {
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
                    read(a, port, tried, orElse);
                } else {
                    new Ask(a).setTitle(PortRequest.noRootTitle()).setMessage(PortRequest.noRootText(g))
                            .setPositiveButton(a.getString(R.string.common_ok), (d, w) -> then(orElse)).show();
                }
            });
        }, "port-request-grant").start();
    }

    private static void then(Runnable orElse) {
        orElse.run();
    }

    private static void read(Activity a, PortFile port, PortRequest.Tried tried, Runnable orElse) {
        Ask.Shown reading = waiting(a, a.getString(R.string.port_request_flow_collecting_title),
                a.getString(R.string.port_request_flow_collecting_message));
        new Thread(() -> {
            PortRequest.Draft draft;
            try {
                PortFacts facts = PortProbe.collect(rootReader(), appFacts(a), triedLines(tried, port));
                draft = PortRequest.build(facts, PortRequest.Kind.NEW_PORT, null, CrashReport.appVersion(a), tried);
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
            a.runOnUiThread(() -> {
                if (reading.isShowing()) {
                    reading.dismiss();
                }
                if (gone(a)) {
                    return;
                }
                PortRequestActivity.show(a, done);
            });
        }, "port-request-read").start();
    }

    /** The facts' "request" section: what was tried and what the app made up ("kind=new" is what the project's tools read). */
    static List<String> triedLines(PortRequest.Tried tried, PortFile port) {
        List<String> l = new ArrayList<>();
        l.add("kind=new");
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
