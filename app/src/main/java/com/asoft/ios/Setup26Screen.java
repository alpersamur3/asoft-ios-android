package com.asoft.ios;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Set up's iOS 26 and watchOS from Apple: a section for each (SetupSection: state in one line, the one action, the GPU check
 * as the line they both need, Details closed), and under them "This setup", the one run's download, space and steps, which
 * exists while a run does. The GPU check comes first (no download without a pass; a failure says the GPU is not supported yet
 * and offers its log to copy or share). The choice of both at once is a box in Details; the shared part is done once.
 */
final class Setup26Screen {
    private static final int GRAY = Ui.DIM, RED = Ui.RED, GREEN = Ui.GREEN, ORANGE = Ui.ORANGE;

    /** What a member is, for people: its name in strings.xml, as setup_member_26_*. */
    private static final Map<String, Integer> NAMES = new LinkedHashMap<>();

    static {
        NAMES.put("kernelcache.research.vphone600", R.string.setup_member_26_kernel);
        NAMES.put("Firmware/sptm.vresearch1.release.im4p", R.string.setup_member_26_sptm);
        NAMES.put("Firmware/txm.iphoneos.research.im4p", R.string.setup_member_26_txm);
        NAMES.put("Firmware/all_flash/DeviceTree.vphone600ap.im4p", R.string.setup_member_26_device_tree);
        NAMES.put("094-39914-031.dmg", R.string.setup_member_26_ramdisk);
        NAMES.put("094-39278-029.dmg.aea", R.string.setup_member_26_system);
        NAMES.put("094-97246-090.dmg.aea", R.string.setup_member_26_ios);
        NAMES.put("094-95368-092.dmg.aea", R.string.setup_member_26_system_libraries);
        NAMES.put("094-96441-094.dmg", R.string.setup_member_26_apps);
        NAMES.put("141-08453-168.dmg.aea", R.string.setup_member_26_watch);
        NAMES.put("Firmware/all_flash/DeviceTree.n207sap.im4p", R.string.setup_member_26_watch_device_tree);
    }

    /** What a member is, for people; its file name when the IPSW has one NAMES does not know. */
    private String memberName(String member) {
        Integer name = NAMES.get(member);
        return name != null ? a.getString(name) : member.substring(member.lastIndexOf('/') + 1);
    }

    /** One system's size on the disk, measured once off the UI thread when it turns up set up. */
    private static final class Sized {
        volatile String text;
        boolean measuring, was;
    }

    private final Activity a;
    private final LinearLayout root;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final SetupSection s26, sw, run;
    private final Sized size26 = new Sized(), sizeWatch = new Sized();
    private TextView gpu, total, memory;
    private LinearLayout gpuButtons, files, steps;
    private View errorButtons;
    private ProgressBar totalBar;
    private CheckBox alsoWatch, alsoIos26, noDm;
    private TextView noDmNote;
    private TextView primary26, primaryWatch, cancel;
    private final Map<String, TextView[]> fileRows = new LinkedHashMap<>();
    private final Map<String, ProgressBar> fileBars = new LinkedHashMap<>();
    private final Map<String, TextView> stepRows = new LinkedHashMap<>();
    /** What a tap on a system's action had to say (iOS runs, another install runs), under that system. */
    private final Map<String, String> said = new LinkedHashMap<>();
    private volatile GpuCheck.Result gpuResult;
    private String builtFor = "";

    /** The question before a Cancel deletes the setup: from the Cancel link and from the notification's Cancel (SetupActivity). */
    void askCancel() {
        new android.app.AlertDialog.Builder(a)
                .setTitle(R.string.setup_cancel_title)
                .setMessage(R.string.setup_cancel_26_message)
                .setPositiveButton(R.string.setup_cancel_button, (d, w) -> SetupService.cancel(a, SetupCancel.A26))
                .setNegativeButton(R.string.setup_keep_going_button, null)
                .show();
    }

    Setup26Screen(Activity a) {
        this.a = a;
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        gpuResult = GpuCheck.dir(a).isDirectory() ? GpuCheck.last(a) : null;
        s26 = new SetupSection(a, a.getString(R.string.setup_26_system_title), DeviceView.ISLAND,
                new int[] {0xff5a9bff, 0xff4a5df0, 0xff5b36cf});
        sw = new SetupSection(a, a.getString(R.string.setup_watch_system_title), DeviceView.WATCH, null);
        run = new SetupSection(a, a.getString(R.string.setup_this_setup_title), -1, null);
        build();
        tick();
    }

    View view() {
        if (root.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) root.getParent()).removeView(root);
        }
        return root;
    }

    /** The view of the iOS 26 section, for the page to scroll to. */
    View ios26Section() {
        return s26.root;
    }

    private TextView text(LinearLayout to, String s, float size, int color) {
        return Ui.text(a, to, s, size, color);
    }

    private void build() {
        root.addView(s26.root);
        Ui.line(a, root, 22, 22);
        root.addView(sw.root);
        Ui.line(a, root, 22, 22);
        root.addView(run.root);

        // iOS 26: the GPU check is its first line, and the watch's too (they draw through the same GPU)
        gpu = text(s26.main, "", 13.5f, Ui.TEXT);
        gpu.setLineSpacing(Ui.dp(a, 1.5f), 1f);
        gpu.setPadding(0, Ui.dp(a, 8), 0, 0);
        gpuButtons = new LinearLayout(a);
        gpuButtons.setOrientation(LinearLayout.HORIZONTAL);
        s26.main.addView(gpuButtons);

        primary26 = Ui.capsule(a, a.getString(R.string.setup_set_up_button), false, v -> onGo(PhoneSetup26.IOS26));
        s26.actions.addView(primary26, new LinearLayout.LayoutParams(-2, -2));
        primaryWatch = Ui.capsule(a, a.getString(R.string.setup_set_up_button), false, v -> onGo(PhoneSetup26.WATCH));
        sw.actions.addView(primaryWatch, new LinearLayout.LayoutParams(-2, -2));

        s26.paragraph(a.getString(R.string.setup_26_body), GRAY);
        alsoWatch = check(s26.body, a.getString(R.string.setup_26_also_watch_title));
        // NoDataMigration: read by the apps step, and by the second boot for a disk whose apps step wrote no seed; once
        // the seed is in the disk or that boot has run the box only shows it (noDmOpen)
        noDm = check(s26.body, a.getString(R.string.setup_26_no_dm_title));
        noDm.setChecked(NoDataMigration.effective(a));
        noDm.setOnCheckedChangeListener((b, on) -> {
            if (noDmOpen()) {
                NoDataMigration.setWanted(a, on);
            }
        });
        noDmNote = text(s26.body, "", 13, GRAY);
        noDmNote.setPadding(Ui.dp(a, 32), 0, 0, 0);
        sw.paragraph(a.getString(R.string.setup_26_watch_body), GRAY);
        alsoIos26 = check(sw.body, a.getString(R.string.setup_26_also_ios26_title));

        // This setup: the run's download, its steps, the room
        cancel = Ui.link(a, a.getString(R.string.common_cancel), RED, v -> askCancel());
        run.actions.addView(cancel, new LinearLayout.LayoutParams(-2, -2));
        errorButtons = SetupScreen.logButtons(a, run.main, () -> SetupService.state.record);
        run.heading(a.getString(R.string.setup_download_title));
        total = text(run.body, "", 15, Ui.TEXT);
        totalBar = run.bar(run.body, 4);
        files = new LinearLayout(a);
        files.setOrientation(LinearLayout.VERTICAL);
        run.body.addView(files, Ui.top(Ui.dp(a, 6)));
        run.heading(a.getString(R.string.setup_steps_title));
        steps = new LinearLayout(a);
        steps.setOrientation(LinearLayout.VERTICAL);
        run.body.addView(steps);
        memory = text(run.body, "", 13, GRAY);
        memory.setPadding(0, Ui.dp(a, 10), 0, 0);
    }

    private CheckBox check(LinearLayout to, String s) {
        CheckBox b = new CheckBox(a);
        b.setText(s);
        b.setTextColor(Ui.TEXT);
        b.setTextSize(14.5f);
        to.addView(b, Ui.top(Ui.dp(a, 8)));
        return b;
    }

    private boolean mine() {
        return "a26".equals(SetupService.state.target);
    }

    /**
     * The DataMigration box can still change this setup (NoDataMigration.open): until its second boot, unless the apps step
     * has already written the seed into the disk; not while either of the two runs.
     */
    private boolean noDmOpen() {
        SetupService.State s = SetupService.state;
        boolean here = s.running && mine();
        return NoDataMigration.open(here && "ios26:apps".equals(s.step), PhoneSetup26.done(a, PhoneSetup26.IOS26, "apps"),
                NoDataMigration.readRecord(NoDataMigration.record(a)), here && "ios26:wallpaper".equals(s.step),
                PhoneSetup26.done(a, PhoneSetup26.IOS26, "wallpaper"));
    }

    /** The DataMigration box and its line: what this setup does, and whether the box can still change it. */
    private void noDmRow(boolean installed) {
        noDm.setVisibility(installed ? View.GONE : View.VISIBLE);
        noDmNote.setVisibility(installed ? View.GONE : View.VISIBLE);
        if (installed) {
            return;
        }
        boolean open = noDmOpen(), on = NoDataMigration.effective(a);
        if (noDm.isChecked() != on) {
            noDm.setChecked(on);
        }
        noDm.setEnabled(open);
        noDm.setAlpha(open ? 1f : 0.6f);
        // a disk whose apps step is done without the seed (a setup begun before 0.1.8, or with the box off): written late
        boolean late = NoDataMigration.late(PhoneSetup26.done(a, PhoneSetup26.IOS26, "apps"),
                NoDataMigration.readRecord(NoDataMigration.record(a)), PhoneSetup26.done(a, PhoneSetup26.IOS26, "wallpaper"));
        String t = on ? a.getString(R.string.setup_no_dm_on_message) + " "
                + a.getString(late ? R.string.setup_no_dm_late_message : R.string.setup_no_dm_new_message)
                : a.getString(R.string.setup_no_dm_off_message);
        if (!open) {
            t += a.getString(R.string.setup_no_dm_locked_message);
        }
        noDmNote.setText(t);
    }

    private static String name(String group) {
        return PhoneSetup26.WATCH.equals(group) ? "watchOS" : "iOS 26";
    }

    private void tell(String group, String s) {
        said.put(group, s);
    }

    /** The action of @group's section: Set up, Resume, Pause, or the GPU check first. */
    private void onGo(String group) {
        SetupService.State s = SetupService.state;
        said.remove(group);
        boolean inRun = SetupState.plan26(a, group, false) != null;
        if (s.running && mine() && inRun) {
            switch (PauseAfter.tap(s.paused, SetupService.pausable(s.step), s.pauseAfter)) {
                case RESUME: SetupService.startA26(a); break;
                case PAUSE: SetupService.pause(a); break;
                case PAUSE_AFTER: SetupService.pauseAfter(a); break;
                default: SetupService.dropPauseAfter(a); break;
            }
            return;
        }
        if (s.running) {
            tell(group, a.getString(R.string.setup_another_running_message));
            return;
        }
        if (Guest.running()) {
            tell(group, a.getString(R.string.setup_close_ios_first_26_message));
            return;
        }
        if (!GpuCheck.passed(a)) {
            runCheck();
            return;
        }
        // (a begun run goes on with what it was asked for; a new one is this system, and the other too when its box is ticked)
        if (!PhoneSetup26.pending(a, group)) {
            boolean ios = PhoneSetup26.IOS26.equals(group);
            String other = ios ? PhoneSetup26.WATCH : PhoneSetup26.IOS26;
            boolean withOther = (ios ? alsoWatch : alsoIos26).isChecked() && !PhoneSetup26.installed(a, other)
                    || PhoneSetup26.pending(a, other);
            PhoneSetup26.setWants(a, ios || withOther && !ios, !ios || withOther && ios);
        }
        // (the helper VM takes memory too: say so when little is free, K5)
        LowMemory.askBeforeStart(a, a.getString(R.string.setup_low_memory_26_message), Helper.needBytes(Helper.ramMiB(a, Helper.FLOOR_WORK_IN_RAM)),
                () -> Battery.askOnce(a, a.getString(R.string.setup_battery_message), true, () -> SetupService.startA26(a)));
    }

    private void runCheck() {
        if (GpuCheck.running) {
            return;
        }
        gpu.setText(a.getString(R.string.setup_gpu_checking_message));
        gpu.setTextColor(Ui.TEXT);
        new Thread(() -> {
            GpuCheck.Result r = GpuCheck.run(a);
            gpuResult = r;
            a.runOnUiThread(() -> builtFor = "");
        }, "gpucheck-run").start();
    }

    private TextView gpuLink(String s, View.OnClickListener l) {
        TextView t = Ui.link(a, s, Ui.LINK, l);
        t.setPadding(0, Ui.dp(a, 9), Ui.dp(a, 18), Ui.dp(a, 9));
        gpuButtons.addView(t);
        return t;
    }

    /** The GPU line: the check not made yet, running, passed (with its warnings) or failed (with why, and its log). */
    private void gpuCard() {
        GpuCheck.Result r = gpuResult;
        String key = GpuCheck.running ? "running" : r == null ? "none" : r.pass + (GpuCheck.passed(a) ? "p" : "");
        if (key.equals(builtFor)) {
            return;
        }
        builtFor = key;
        gpuButtons.removeAllViews();
        if (GpuCheck.running) {
            gpu.setText(a.getString(R.string.setup_gpu_checking_message));
            gpu.setTextColor(Ui.TEXT);
            return;
        }
        if (r == null || !r.ran || r.pass && !GpuCheck.passed(a)) {
            // (a pass of another build of the app, or of its Turnip, does not count: checked again)
            gpu.setText(a.getString(R.string.setup_gpu_first_message));
            gpu.setTextColor(Ui.TEXT);
            return;                     // the section's own button says "Check the GPU" (onGo)
        }
        if (r.pass && GpuCheck.passed(a)) {
            String warn = GpuCheck.ramWarning(a);
            String head = "✓ " + r.summary;
            // a pass in the compatibility mode (GpuCheck.noSparse): said in amber right under the green line
            // (on the phone's own driver, GpuCheck.systemDriver, the line says what is true there: the Turnip sentence
            // below is about the app's own driver, which does not run)
            String compat = GpuCheck.systemDriver(a) ? a.getString(R.string.setup_gpu_compat_message)
                    : r.nosparse ? a.getString(R.string.setup_gpu_nosparse_message) : "";
            android.text.SpannableString t = new android.text.SpannableString(head + compat
                    + (warn.isEmpty() ? "" : "\n\n" + warn) + (r.slow.isEmpty() ? "" : "\n\n" + r.slow));
            if (!compat.isEmpty()) {
                t.setSpan(new android.text.style.ForegroundColorSpan(ORANGE), head.length(), head.length() + compat.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            gpu.setText(t);
            gpu.setTextColor(warn.isEmpty() ? GREEN : ORANGE);
            return;
        }
        StringBuilder t = new StringBuilder(r.summary);
        if (!r.why.isEmpty()) {
            t.append(a.getString(R.string.setup_gpu_needs_message));
            for (String w : r.why) {
                t.append("\n• ").append(w);
            }
        }
        if (!r.slow.isEmpty()) {
            t.append("\n\n").append(r.slow);
        }
        t.append(r.never ? a.getString(R.string.setup_gpu_never_message)
                : a.getString(R.string.setup_gpu_known_message, CrashText.GPU_KNOWN));
        gpu.setText(t.toString());
        gpu.setTextColor(ORANGE);
        if (!r.never) {
            String family = CrashText.gpuFamily(CrashText.gpuName(r.report));
            gpuLink(family.isEmpty() ? a.getString(R.string.setup_gpu_issues_link)
                            : a.getString(R.string.setup_gpu_family_link, family),
                    v -> CrashReport.openGpuIssues(a, family));
        }
        gpuLink(a.getString(R.string.setup_gpu_copy_button), v -> {
            ClipboardManager cm = a.getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText(a.getString(R.string.setup_gpu_clip_label), r.report));
            android.widget.Toast.makeText(a, a.getString(R.string.setup_gpu_copied_toast), android.widget.Toast.LENGTH_SHORT).show();
        });
        gpuLink(a.getString(R.string.setup_share_log_button), v -> a.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, a.getString(R.string.setup_gpu_share_subject, android.os.Build.MODEL))
                .putExtra(Intent.EXTRA_TEXT, r.report), a.getString(R.string.setup_gpu_share_title))));
        gpuLink(a.getString(R.string.setup_gpu_check_again_button), v -> runCheck());
    }

    /** @b bytes as people read them, in this phone's numbers. */
    private String gb(long b) {
        return SetupScreen.gb(a, b);
    }

    private void tick() {
        if (a.isFinishing() || a.isDestroyed()) {
            return;
        }
        update();
        h.postDelayed(this::tick, 500);
    }

    /** @group's size on the disk, for its state line: measured once it is set up (Installer.removal walks files). */
    private String sizeOf(String group, boolean installed) {
        Sized z = PhoneSetup26.WATCH.equals(group) ? sizeWatch : size26;
        if (installed && !z.was) {
            z.text = null;
        }
        z.was = installed;
        if (installed && z.text == null && !z.measuring) {
            z.measuring = true;
            int os = PhoneSetup26.WATCH.equals(group) ? Guest.WATCH : Guest.IOS26;
            new Thread(() -> {
                String t = SetupState.size(Installer.removal(a, os).bytes);
                z.text = t;
                z.measuring = false;
            }, "setup26-size").start();
        }
        return z.text == null ? "" : z.text;
    }

    /** One system's section. */
    private void section(SetupSection sec, TextView primary, String group, boolean pass, boolean failed) {
        SetupService.State s = SetupService.state;
        boolean watch = PhoneSetup26.WATCH.equals(group);
        boolean installed = PhoneSetup26.installed(a, group);
        SetupState.Plan live = SetupState.plan26(a, group, false);
        boolean inRun = live != null && !installed;
        boolean pending = !inRun && !installed && PhoneSetup26.pending(a, group);
        String progress = inRun ? SetupState.progress(live, s.pct) : pending ? SetupState.progress(SetupState.plan26(a, group, true), -1) : null;
        sec.setState(installed ? SetupSection.THERE : inRun ? SetupSection.WORKING : SetupSection.OFF,
                SetupState.line(installed, inRun, s.paused, progress, sizeOf(group, installed),
                        SetupState.day(SetupState.installedAt(a, watch ? Guest.WATCH : Guest.IOS26))));
        sec.device.show(null, installed, false);

        long fr = a.getFilesDir().getUsableSpace();
        // iOS 26: a setup from nothing that began with 45.6 GB free stopped at the partition step, 1.7 GB short of
        // that step's check (S25, 2026-11-29): 46 was the run's peak without the check's margin
        long needFree = watch ? 20_000_000_000L : 48_000_000_000L;
        String info;
        if (installed) {
            info = a.getString(R.string.setup_26_installed_message);
        } else if (inRun) {
            info = s.text;
        } else if (watch && failed) {
            info = a.getString(R.string.setup_26_watch_failed_message);
        } else if (watch && !pass) {
            info = a.getString(R.string.setup_26_watch_needs_check_message);
        } else if (watch) {
            info = a.getString(R.string.setup_26_watch_info_message);
        } else {
            info = a.getString(R.string.setup_26_info_message);
        }
        SetupSection.say(sec.info, info, Ui.DIM);
        // the room is said outside the details: short of it, the install stops
        SetupSection.say(sec.extra, installed || inRun || watch && !pass || !watch && failed ? ""
                : a.getString(R.string.setup_free_on_phone_message, gb(fr)), fr < needFree ? ORANGE : Ui.DIM);
        SetupSection.say(sec.error, said.getOrDefault(group, ""), RED);

        boolean other = s.running && !inRun;
        primary.setText(installed ? "" : inRun ? PauseAfter.label(s.paused, SetupService.pausable(s.step), s.pauseAfter)
                : a.getString(!pass ? R.string.setup_check_gpu_button : pending ? R.string.setup_resume_button : R.string.setup_set_up_button));
        // (a step that cannot pause at once offers "Pause after this step" instead: no button is hidden for it)
        boolean noButton = installed || !inRun && failed;
        primary.setVisibility(noButton ? View.GONE : View.VISIBLE);
        primary.setEnabled(!GpuCheck.running && !other);
        primary.setAlpha(GpuCheck.running || other ? 0.4f : 1f);
        sec.follow(inRun);
        // both at once: only for a new run, and only while the other one is not there
        CheckBox also = watch ? alsoIos26 : alsoWatch;
        also.setVisibility(!PhoneSetup26.installed(a, watch ? PhoneSetup26.IOS26 : PhoneSetup26.WATCH) && !installed && !s.running
                && !pending ? View.VISIBLE : View.GONE);
        if (!watch) {
            noDmRow(installed);
        }
    }

    private void update() {
        gpuCard();
        boolean pass = GpuCheck.passed(a);
        boolean failed = !pass && gpuResult != null && gpuResult.ran && !gpuResult.pass;
        SetupService.State s = SetupService.state;
        boolean running = s.running && mine();
        boolean i26done = PhoneSetup26.installed(a, PhoneSetup26.IOS26), wdone = PhoneSetup26.installed(a, PhoneSetup26.WATCH);

        // the GPU line stays quiet once both are there and it had nothing to warn about
        GpuCheck.Result r = gpuResult;
        boolean quiet = pass && r != null && !r.nosparse && r.slow.isEmpty() && GpuCheck.ramWarning(a).isEmpty();
        s26.main.setVisibility(quiet && i26done && wdone ? View.GONE : View.VISIBLE);
        section(s26, primary26, PhoneSetup26.IOS26, pass, failed);
        section(sw, primaryWatch, PhoneSetup26.WATCH, pass, failed);

        // -- This setup
        boolean started = PhoneSetup26.work(a).isDirectory();
        boolean show = pass && (running || started) || mine() && s.error != null;
        run.root.setVisibility(show ? View.VISIBLE : View.GONE);
        // (the hairline above it goes with it)
        root.getChildAt(3).setVisibility(show ? View.VISIBLE : View.GONE);
        run.follow(running);
        long fr = a.getFilesDir().getUsableSpace(), need = PhoneSetup26.needBytes(a);
        String peak = PhoneSetup26.startFree > 0
                ? a.getString(R.string.setup_run_peak_message, gb(Math.max(0, PhoneSetup26.startFree - PhoneSetup26.lowestFree))) : "";
        SetupSection.say(run.info, a.getString(R.string.setup_run_free_message, gb(fr),
                need > 0 && running ? a.getString(R.string.setup_run_need_message, gb(need)) : "", peak), fr < need ? ORANGE : Ui.DIM);
        run.setState(running ? SetupSection.WORKING : SetupSection.OFF,
                running ? (s.text.isEmpty() ? a.getString(R.string.setup_working_message) : s.text)
                        : a.getString(s.paused ? R.string.setup_paused_state_message : R.string.setup_stopped_state_message));

        List<IpswFetch.Item> items = running ? s.items : java.util.Collections.emptyList();
        long got = 0, size = 0;
        for (IpswFetch.Item it : items) {
            got += it.done.get();
            size += it.total;
            row(it.member, it.done.get(), it.total, it.state, it.error);
        }
        boolean fetching = running && s.step.endsWith(":fetch");
        if (size > 0 && fetching) {
            total.setText(a.getString(R.string.setup_download_progress_message, gb(got), gb(size)));
            totalBar.setProgress((int) (got * 1000 / size));
        } else {
            total.setText(running ? s.text : a.getString(R.string.setup_downloads_title));
            totalBar.setProgress(running && s.pct >= 0 ? s.pct * 10 : 0);
        }
        String more;
        if (fetching && s.mbps > 0 && size > 0) {
            more = String.format(Locale.ROOT, a.getString(R.string.setup_speed_message), s.mbps,
                    SetupScreen.minutes(a, (size - got) / 1e6 / s.mbps), s.connections, s.servers.isEmpty() ? "" : " · " + s.servers);
        } else if (running && s.waitingForNetwork) {
            more = a.getString(R.string.setup_no_network_message);
        } else if (running && s.waitingForWifi) {
            more = a.getString(R.string.setup_waiting_wifi_message);
        } else if (running && s.held) {
            more = s.holdNote != null ? s.holdNote
                    : a.getString(s.paused ? R.string.setup_paused_state_message : R.string.setup_hold_hot_message);
        } else if (running && s.paused) {
            more = a.getString(R.string.setup_paused_26_message);
        } else if (running && s.pauseAfter) {
            more = PauseAfter.PENDING_TEXT;
        } else if (running && s.slowNote != null) {
            more = s.slowNote;      // the screen is off and QEMU has slow cores only
        } else if (running && !PhoneSetup26.charging(a)) {
            more = a.getString(R.string.setup_charger_message);
        } else {
            more = "";
        }
        SetupSection.say(run.extra, more, Ui.DIM);

        String sig = (pass ? "p" : "") + PhoneSetup26.groups(a) + started;
        if (!sig.equals(steps.getTag())) {
            steps.setTag(sig);
            steps.removeAllViews();
            stepRows.clear();
            for (String g : PhoneSetup26.groups(a)) {
                TextView head = text(steps, PhoneSetup26.SHARED.equals(g) ? a.getString(R.string.setup_shared_part_title)
                                : a.getString(PhoneSetup26.IOS26.equals(g) ? R.string.setup_26_system_title : R.string.setup_watch_system_title),
                        13, Ui.FAINT);
                head.setPadding(0, steps.getChildCount() > 1 ? Ui.dp(a, 12) : 0, 0, Ui.dp(a, 4));
                for (String[] st : PhoneSetup26.steps(a, g)) {
                    TextView t = text(steps, a.getString(R.string.setup_step_waiting_message, st[1]), 14.5f, GRAY);
                    t.setPadding(0, Ui.dp(a, 5), 0, Ui.dp(a, 5));
                    stepRows.put(g + ":" + st[0], t);
                }
            }
        }
        for (Map.Entry<String, TextView> e : stepRows.entrySet()) {
            String[] k = e.getKey().split(":");
            String label = "";
            for (String[] st : PhoneSetup26.steps(a, k[0])) {
                if (st[0].equals(k[1])) {
                    label = st[1];
                }
            }
            TextView t = e.getValue();
            if (PhoneSetup26.done(a, k[0], k[1])) {
                t.setText(a.getString(R.string.setup_step_done_message, label));
                t.setTextColor(GREEN);
            } else if (running && e.getKey().equals(s.step)) {
                boolean withPct = s.pct >= 0 && !s.step.endsWith(":fetch");
                t.setText(a.getString(withPct ? R.string.setup_step_now_pct_message : R.string.setup_step_now_message,
                        label, s.pct)
                        + (s.text.isEmpty() || s.step.endsWith(":fetch") ? "" : "\n    " + s.text));
                t.setTextColor(Ui.TEXT);
            } else {
                t.setText(a.getString(R.string.setup_step_waiting_message, label));
                t.setTextColor(GRAY);
            }
        }

        errorButtons.setVisibility(mine() && !running && s.error != null && s.record != null ? View.VISIBLE : View.GONE);
        String note = Helper.memoryNote;
        memory.setText(note == null ? "" : note);
        memory.setVisibility(running && note != null ? View.VISIBLE : View.GONE);
        SetupSection.say(run.error, mine() && s.error != null ? s.error : "", RED);
        cancel.setVisibility(pass && (running || started) ? View.VISIBLE : View.GONE);
    }

    private void row(String member, long d, long size, String st0, String err) {
        TextView[] r = fileRows.get(member);
        ProgressBar b = fileBars.get(member);
        if (r == null) {
            r = run.fileRow(files, memberName(member), fileRows.isEmpty());
            b = run.bar(files, 3);
            fileRows.put(member, r);
            fileBars.put(member, b);
        }
        long t = Math.max(1, size);
        String state;
        int color = GRAY;
        switch (st0) {
            case "ok":
                state = a.getString(R.string.setup_file_checked_message, gb(size));
                color = GREEN;
                break;
            case "verifying":
                state = a.getString(R.string.setup_checking_message);
                color = Ui.TEXT;
                break;
            case "failed":
                state = err == null ? a.getString(R.string.setup_file_failed_message)
                        : a.getString(R.string.setup_file_failed_reason_message, err);
                color = RED;
                break;
            case "fetching":
                state = a.getString(R.string.setup_file_of_message, gb(d), gb(size));
                color = Ui.TEXT;
                break;
            default:
                state = d > 0 ? a.getString(R.string.setup_file_of_message, gb(d), gb(size)) : gb(size);
                break;
        }
        r[1].setText(state);
        r[1].setTextColor(color);
        b.setProgress((int) (Math.min(d, t) * 1000 / t));
    }
}
