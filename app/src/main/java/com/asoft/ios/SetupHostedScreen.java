package com.asoft.ios;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Set up's iOS 27 (the hosted XNU mode, in a build that carries its engine): a section of the setup page
 * (SetupSection) with its state in one line, its one action, and under Details the description, the download with a row
 * per member of Apple's IPSW, and every step (the Wi-Fi switch is the page's, SetupActivity). Reads SetupService.state twice a second, as SetupScreen
 * does for iOS 16. It makes the image set (PhoneSetupHosted); starting iOS 27 is the home panel's (HostedPanel).
 *
 * The same section is macOS's, under iOS 27's (SetupHostedScreen(a, HostedSystem.MACOS)): its words come from HostedSetupWords, its
 * Set up first asks what the Mac needs (the account form, HostedAccountDialog) through PhoneSetupHosted.prestart.
 *
 * Everything it lists comes from tables: the steps from PhoneSetupHosted.STEPS, the members from the plan
 * (PhoneSetupHosted.plan), so a step or a member added later needs no change here.
 *
 * The kernel is made on the phone (HostedKernelJob) when the plan has the kernel kit; a kernel built on a PC (it links Apple's
 * corecrypto, HostedKernelImport) is the other way, and always wins: while its step is next and no kernel is in the image folder
 * the section offers "Choose kernel file…" (and the hash list from the same build, optional), which copies the pick to import/ for
 * the step to take in at the next Resume.
 *
 * "There" (green) is the set being whole (HostedImage.check ok, also when it was copied in by hand, with no step
 * marks) or every step being done. Then Set up is not offered, because it would write over the set, and Remove is.
 */
final class SetupHostedScreen {
    private static final int GRAY = Ui.DIM, RED = Ui.RED, GREEN = Ui.GREEN, ORANGE = Ui.ORANGE;
    private static final HostedData.Sizer STORE_SIZER = FileTrees::allocated;
    /** The image check reads a manifest and stats its files: off the UI thread, this often at most. */
    private static final long CHECK_EVERY_MS = 3000;

    private final Activity a;
    private final HostedSystem system;
    private final SetupSection sec;
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView total, details, free;
    /** Under the actions while an iPhone's data is on the phone and the set is not: what a set made now would do to it. */
    private TextView storeNote;
    private View errorButtons;
    private ProgressBar totalBar;
    private LinearLayout files;
    private TextView primary, cancel, remove;
    /** "Choose kernel file…" and the optional hash list's link: shown while the kernel step is next and no kernel is in the image folder. */
    private TextView chooseKernel, chooseHashes;
    /** iOS 7 only (null elsewhere): the IPSW the user has already. */
    private TextView chooseIpsw;
    private volatile boolean copying;
    /** macOS's questions before Set up run (off the UI thread): a second tap waits for them. */
    private boolean checkingStart;
    private final Map<String, TextView[]> fileRows = new LinkedHashMap<>();
    private final Map<String, ProgressBar> fileBars = new LinkedHashMap<>();
    private final Map<String, TextView> stepRows = new LinkedHashMap<>();
    /** The plan's members (the download's rows), or null when this build cannot read its plan: the section then has no rows. */
    private HostedSetupPlan plan;
    /** The steps and their words (HostedSetupWords.steps). */
    private String[][] steps;
    /** What the last check of the image set found (off the UI thread), null before the first. */
    private volatile HostedImage.Check image;
    private boolean checking;
    private long checkedAt;
    /** What Remove would give back, measured off the UI thread once the set is there; -1 unknown. */
    private volatile long setBytes = -1;
    private boolean measuring, wasThere;
    private volatile boolean removing;
    /** What a tap on Set up or Remove had to say (iOS runs, another install runs), under the state line, for a few seconds. */
    private String said = "";
    private long saidUntil;

    SetupHostedScreen(Activity a, HostedSystem system) {
        this.a = a;
        this.system = system;
        sec = new SetupSection(a, HostedSetupWords.sectionName(system), system.watch() ? DeviceView.WATCH : system.vision() ? DeviceView.VISION : system.ios16() ? DeviceView.NOTCH
                : system.ios7() ? DeviceView.HOME : system.duo() ? DeviceView.DUO : system.ios27() ? DeviceView.ISLAND : DeviceView.MAC,
                system.mac() ? MacHomeSystem.TINT : system.ios7() ? HostedGuestPanel.TINT_7 : HostedPanel.TINT);
        if (system.ios7()) {
            sec.device.setLabel(ScreenLook.label(system.name));
        }
        build();
        tick();
    }

    /** Its views, for the setup screen to place (again, after it rebuilds its list). */
    View view() {
        if (sec.root.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) sec.root.getParent()).removeView(sec.root);
        }
        return sec.root;
    }

    /** The section's view, for the page to scroll to (view() would take it out of the page). */
    View section() {
        return sec.root;
    }

    /** The set is whole (the last check): iOS 27 can start from it. The finished banner and the notification word themselves by it. */
    boolean setOk() {
        HostedImage.Check c = image;
        return c != null && c.ok;
    }

    private TextView text(LinearLayout to, String s, float size, int color) {
        return Ui.text(a, to, s, size, color);
    }

    /** "Cancel the install?" for iOS 27's setup: its own Cancel and the setup notification's (SetupActivity). */
    void askCancel() {
        if (SetupService.hostedUpdate() && system.id.equals(SetupService.state.target)) {
            // an update of a finished set: a Cancel drops what it made so far and leaves the system as it was
            new Ask(a)
                    .setTitle(HostedUpdate.CANCEL_TITLE)
                    .setMessage(HostedUpdate.cancelText(system))
                    .setPositiveButton(HostedUpdate.CANCEL_YES, (d, w) -> SetupService.cancel(a, system.id))
                    .setNegativeButton(R.string.setup_hosted_keep_going_button, null)
                    .show();
            return;
        }
        new Ask(a)
                .setTitle(R.string.setup_hosted_cancel_title)
                .setMessage(R.string.setup_hosted_cancel_message)
                .setPositiveButton(R.string.setup_hosted_cancel_confirm_button, (d, w) -> SetupService.cancel(a, system.id))
                .setNegativeButton(R.string.setup_hosted_keep_going_button, null)
                .show();
    }

    private void build() {
        sec.error.setVisibility(View.GONE);
        errorButtons = SetupFormat.logButtons(a, sec.main, () -> SetupService.state.record);

        primary = Ui.capsule(a, a.getString(R.string.setup_title), false, v -> onPrimary());
        sec.actions.addView(primary, new LinearLayout.LayoutParams(-2, -2));
        cancel = Ui.link(a, a.getString(R.string.common_cancel), RED, v -> askCancel());
        sec.actions.addView(cancel, new LinearLayout.LayoutParams(-2, -2));
        remove = Ui.link(a, a.getString(R.string.ipa27_remove_button), RED, v -> onRemove());
        sec.actions.addView(remove, new LinearLayout.LayoutParams(-2, -2));
        // under the actions, not among them: Resume, this and Cancel side by side do not fit a phone's width
        chooseKernel = Ui.capsule(a, a.getString(R.string.setup_hosted_choose_kernel_button), false, v -> pickKernel(false));
        sec.main.addView(chooseKernel, Ui.top(Ui.dp(a, 10)));
        ((LinearLayout.LayoutParams) chooseKernel.getLayoutParams()).width = -2;
        chooseHashes = Ui.link(a, a.getString(R.string.setup_hosted_choose_hashes_link), Ui.DIM, v -> pickKernel(true));
        sec.main.addView(chooseHashes, Ui.top(Ui.dp(a, 2)));
        ((LinearLayout.LayoutParams) chooseHashes.getLayoutParams()).width = -2;
        if (system.ios7()) {
            chooseIpsw = Ui.link(a, a.getString(R.string.setup_hosted_choose_ipsw_link), Ui.DIM, v -> pickIpsw());
            sec.main.addView(chooseIpsw, Ui.top(Ui.dp(a, 6)));
            ((LinearLayout.LayoutParams) chooseIpsw.getLayoutParams()).width = -2;
        }
        storeNote = Ui.text(a, sec.main, "", 12.5f, Ui.DIM);
        storeNote.setLineSpacing(Ui.dp(a, 1.5f), 1f);
        storeNote.setVisibility(View.GONE);
        ((LinearLayout.LayoutParams) storeNote.getLayoutParams()).topMargin = Ui.dp(a, 10);

        // -- Details
        try {
            plan = PhoneSetupHosted.hasPlan(a, system) ? PhoneSetupHosted.plan(a, system) : null;
            if (plan == null) {
                AppLog.note(a, "setup-hosted: " + HostedSetupWords.noSetup(system));
            }
        } catch (java.io.IOException | RuntimeException e) {
            plan = null;        // the rows stay out; the steps, the state and the actions still show
            AppLog.note(a, "setup-hosted: no plan for the screen: " + e.getMessage());
        }
        text(sec.body, plan == null && !system.ios27() ? HostedSetupWords.noSetup(system) : HostedSetupWords.details(system, plan), 13.5f, GRAY)
                .setLineSpacing(Ui.dp(a, 1.5f), 1f);
        free = text(sec.body, "", 12.5f, Ui.FAINT);
        free.setPadding(0, Ui.dp(a, 8), 0, 0);

        sec.heading(a.getString(R.string.setup_hosted_download_title));
        total = text(sec.body, "", 15, Ui.TEXT);
        totalBar = sec.bar(sec.body, 4);
        details = text(sec.body, "", 13, GRAY);
        details.setPadding(0, Ui.dp(a, 8), 0, 0);
        files = new LinearLayout(a);
        files.setOrientation(LinearLayout.VERTICAL);
        sec.body.addView(files, Ui.top(Ui.dp(a, 6)));

        sec.heading(a.getString(R.string.setup_hosted_steps_title));
        steps = HostedSetupWords.steps(system, plan);
        for (String[] s : steps) {
            TextView t = text(sec.body, "○  " + s[1], 14.5f, GRAY);
            t.setPadding(0, Ui.dp(a, 5), 0, Ui.dp(a, 5));
            stepRows.put(system.id + ":" + s[0], t);
        }
    }

    // -- the actions

    private void tell(String s) {
        said = s;
        saidUntil = android.os.SystemClock.elapsedRealtime() + 8000;
    }

    /** The IPSW the user picked is still on its way into the app (another page may have started it). */
    private boolean copyingIpsw() {
        return system.ios7() && IpswCopy.IOS7.running();
    }

    /** Why Set up is refused now (the same words as the other screens use), or null. */
    private String refusal() {
        if (copyingIpsw()) {
            return IpswCopy.IOS7.line();
        }
        if (HostedService.running()) {
            return a.getString(R.string.setup_hosted_refusal_running_error, HostedService.system().name);
        }
        if (SetupService.state.running) {
            return a.getString(R.string.setup_hosted_refusal_other_error);
        }
        return null;
    }

    /** The ring page's Pause / Resume / Try again (SetupRunPage): the same handler as this section's button. */
    void tapPrimary() {
        onPrimary();
    }

    /** The last check of the image folder found a whole set. */
    private boolean whole() {
        HostedImage.Check c = image;
        return c != null && c.ok;
    }

    private void onPrimary() {
        SetupService.State s = SetupService.state;
        said = "";
        if (system.ios7()) {
            IpswCopy.IOS7.forget();
        }
        boolean mine = system.id.equals(s.target);
        if (s.running && mine) {
            switch (PauseAfter.tap(s.paused, SetupService.pausable(s.step), s.pauseAfter)) {
                case RESUME:
                    // (the service goes on with what it was running: the setup, or an update of the finished set)
                    if (SetupService.hostedUpdate()) {
                        SetupService.startHostedUpdate(a, system);
                    } else {
                        SetupService.startHosted(a, system);
                    }
                    break;
                case PAUSE: SetupService.pause(a); break;
                case PAUSE_AFTER: SetupService.pauseAfter(a); break;
                default: SetupService.dropPauseAfter(a); break;
            }
            return;
        }
        String no = refusal();
        if (no != null) {
            tell(no);
            return;
        }
        // an update that stopped (no room, no network) is what Try again goes on with: a setup of the finished set would find every step
        // done and say the set is made, with the old kernel still in it
        if (mine && s.error != null && SetupService.hostedUpdate()) {
            SetupService.startHostedUpdate(a, system);
            return;
        }
        if (system.ios27()) {
            Battery.askOnce(a, a.getString(R.string.setup_hosted_battery_why), true, () -> SetupService.startHosted(a, system));
            return;
        }
        // the iPhone Duo: files that are there and were not made by a setup of this phone were put there from a PC
        // (a whole set never comes here: PhoneSetupHosted.prestart refuses to start over one)
        if (system.duo() && PhoneSetupHosted.filesThere(a, system) && !PhoneSetupHosted.started(a, system) && !whole()) {
            new Ask(a).setTitle(R.string.setup_hosted_replace_duo_title)
                    .setMessage(R.string.setup_hosted_replace_duo_message)
                    .setPositiveButton(R.string.setup_hosted_replace_button, (d, w) -> startAfterChecks())
                    .setNegativeButton(R.string.vision_vr_keep_button, null)
                    .show();
            return;
        }
        // visionOS: files that are there and were not made by a setup of this phone were put there from a PC
        if (system.vision() && new File(HostedRun.image(PhoneSetupHosted.root(a, system)), HostedImage.MANIFEST).isFile()
                && !PhoneSetupHosted.started(a, system)) {
            new Ask(a).setTitle(R.string.setup_hosted_replace_vision_title)
                    .setMessage(R.string.setup_hosted_replace_vision_message)
                    .setPositiveButton(R.string.setup_hosted_replace_button, (d, w) -> startAfterChecks())
                    .setNegativeButton(R.string.vision_vr_keep_button, null)
                    .show();
            return;
        }
        startAfterChecks();
    }

    /**
     * macOS's Set up: the phone's gate, the account decision, the kits and the room are asked first, off the UI thread, and none of them
     * changes anything (PhoneSetupHosted.prestart). A stop is said in a dialog with its words; an account to ask opens the form; a kept
     * or the reference account goes straight on to the service. The battery question comes between: a setup that cannot begin does not
     * ask it, and the form that writes the account comes last.
     */
    private void startAfterChecks() {
        if (checkingStart) {
            return;
        }
        checkingStart = true;
        tell(a.getString(R.string.setup_hosted_checking_prestart_status));
        Context c = a.getApplicationContext();
        new Thread(() -> {
            HostedSetupStart.Outcome o = PhoneSetupHosted.prestart(c, system);
            a.runOnUiThread(() -> {
                checkingStart = false;
                said = "";
                if (a.isFinishing() || a.isDestroyed()) {
                    return;
                }
                if (o.kind == HostedSetupStart.Kind.STOP) {
                    new android.app.AlertDialog.Builder(a).setTitle(R.string.setup_hosted_cannot_begin_title).setMessage(o.words)
                            .setPositiveButton(R.string.common_ok, null).show();
                    return;
                }
                Battery.askOnce(a, a.getString(R.string.setup_hosted_battery_why), true, () -> {
                    if (o.kind == HostedSetupStart.Kind.ASK) {
                        HostedAccountDialog.ask(a, PhoneSetupHosted.root(c, system), () -> SetupService.startHosted(a, system));
                    } else if (needsKey(c)) {
                        Ios7KeyDialog.ask(a, PhoneSetupHosted.root(c, system), () -> SetupService.startHosted(a, system));
                    } else {
                        SetupService.startHosted(a, system);
                    }
                });
            });
        }, "setup-hosted-prestart").start();
    }



    /** iOS 7's disk image is still to be opened and there is no key for it yet. */
    private boolean needsKey(Context c) {
        File root = PhoneSetupHosted.root(c, system);
        return system.ios7() && !PhoneSetupHosted.done(c, system, "root") && !HostedIos7.rootFs(root).isFile() && !Ios7Key.there(root);
    }

    private void pickIpsw() {
        if (!copyingIpsw()) {
            a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                    SetupActivity.PICK_IPSW_7);
        }
    }

    /**
     * The IPSW the user picked, copied into import/ off the UI thread through a .part file. Only Apple's file by its length is kept;
     * the fetch step then checks what it takes from it.
     */
    void takeIpsw(Uri uri) {
        Context c = a.getApplicationContext();
        String no = uri == null ? "the file picker gave no file" : plan == null ? "this build has no iOS 7 setup"
                : SetupService.state.running ? "a setup is running, let it finish first"
                : !IpswCopy.IOS7.begin(plan.ipswBytes) ? "another copy is still running" : null;
        if (no != null) {
            // never dropped without a word (#1530)
            AppLog.note(c, "setup-hosted: iOS 7: the picked IPSW was not taken: " + no);
            tell(c.getString(R.string.setup_hosted_ipsw_rejected_error, no) + ".");
            return;
        }
        said = "";
        long want = plan.ipswBytes;
        AppLog.note(c, "setup-hosted: iOS 7: copying the picked IPSW, " + want + " bytes expected, " + a.getFilesDir().getUsableSpace() + " free");
        new Thread(() -> {
            String say = null;
            File dir = HostedKernelImport.importDir(PhoneSetupHosted.root(c, system));
            File to = new File(dir, HostedIos7.PICKED), part = new File(to.getPath() + ".part");
            try {
                dir.mkdirs();
                if (dir.getUsableSpace() < want + (long) (HostedSetupWords.MARGIN_GB * 1e9)) {
                    throw new IOException(c.getString(R.string.setup_hosted_ipsw_space_error, String.format(Locale.ROOT, "%.1f", want / 1e9)));
                }
                try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                    if (in == null) {
                        throw new IOException(c.getString(R.string.setup_hosted_file_open_error));
                    }
                    IpswCopy.IOS7.run(in, part);
                }
                if (part.length() != want) {
                    throw new IOException(c.getString(R.string.setup_hosted_ipsw_size_error, plan.title(), part.length(), want));
                }
                if (!part.renameTo(to)) {
                    throw new IOException(c.getString(R.string.setup_hosted_cannot_keep_error, to.getName()));
                }
                AppLog.note(c, "setup-hosted: iOS 7: the picked IPSW is in");
            } catch (IOException | RuntimeException e) {
                part.delete();
                say = c.getString(R.string.setup_hosted_ipsw_rejected_error, e.getMessage());
                AppLog.note(c, "setup-hosted: iOS 7: the picked IPSW was not taken: " + e);
            } finally {
                IpswCopy.IOS7.end(say);
            }
        }, "setup-hosted-ipsw").start();
    }

    private void onRemove() {
        said = "";
        String no = removeRefusal(a, system);
        if (no != null) {
            tell(no);
            return;
        }
        askRemove(a, system, setBytes, "", this::removeNow);
    }

    /**
     * Why Remove of @system's set cannot run now (a system or another install uses the files); null when it can. Also asked by the
     * home cards.
     */
    static String removeRefusal(HostedSystem system) {
        return HostedService.running() ? "Turn " + HostedService.system().name + " off first: "
                + (HostedService.system() == system ? "its files are in use." : "the phone runs one system at a time.")
                : SetupService.state.running ? "Another system or install is running: let it finish first." : null;
    }

    static String removeRefusal(Context c, HostedSystem system) {
        if (HostedService.running()) {
            return c.getString(HostedService.system() == system ? R.string.setup_hosted_remove_in_use_error
                    : R.string.setup_hosted_remove_one_at_a_time_error, HostedService.system().name);
        }
        return SetupService.state.running ? c.getString(R.string.setup_hosted_remove_other_running_error) : null;
    }

    /**
     * "Remove <system>'s files?": @bytes is what the set takes (0 or less: not known), @extra a paragraph after the text (or ""),
     * @go what Remove does when confirmed. The setup screen's link and the home cards ask the same.
     */
    static void askRemove(Activity a, HostedSystem system, long bytes, String extra, Runnable go) {
        String size = bytes > 0 ? SetupState.size(bytes)
                : a.getString(system.ios27() ? R.string.setup_hosted_size_about_17_gb
                        : system.ios7() ? R.string.setup_hosted_size_about_2_gb : R.string.setup_hosted_size_about_20_gb);
        // what the user is told about the iPhone's data: it stays, but the files it was started from go with the set, and a set made
        // with other files makes iOS 27 start the iPhone over (HostedStoreSeed)
        File data = HostedRun.data(HostedRun.root(a, system));
        boolean store = HostedData.store(data).isFile();
        new Ask(a)
                .setTitle(a.getString(R.string.setup_hosted_remove_title, system.name))
                .setMessage(HostedSetupWords.removeText(system, size, store, store ? HostedData.bytes(data, STORE_SIZER) : 0)
                        + (extra.isEmpty() ? "" : "\n\n" + extra))
                .setPositiveButton(R.string.ipa27_remove_button, (d, w) -> go.run())
                .setNegativeButton(R.string.vision_vr_keep_button, null)
                .show();
    }

    /** What PhoneSetupHosted.remove deletes, for the size the dialog names and the state line (as the folders it takes). */
    static List<File> removable(Context c, HostedSystem system) {
        File root = PhoneSetupHosted.root(c, system);
        return Arrays.asList(PhoneSetupHosted.work(c, system), HostedSetupCore.inputs(root), HostedRun.image(root), HostedKernelImport.importDir(root));
    }

    // -- the kernel file

    private void pickKernel(boolean hashes) {
        if (copying) {
            return;
        }
        a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                SetupActivity.pickCode(system, hashes));
    }

    /**
     * The file the user picked (SetupActivity.onActivityResult) copied into import/ as kernel.kc, or as kernel.kc.hashes: off
     * the UI thread, through a .part file, and the kernel checked at once (HostedKernelImport.problem) so that a wrong file
     * is refused here and not after the seed. The step itself takes it in at the next Resume.
     */
    void takePicked(Uri uri, boolean hashes) {
        if (copying) {
            return;
        }
        copying = true;
        Context c = a.getApplicationContext();
        new Thread(() -> {
            String say = null;
            File dir = HostedKernelImport.importDir(PhoneSetupHosted.root(c, system));
            File to = new File(dir, hashes ? HostedKernelImport.HASHES : HostedKernelImport.KERNEL), part = new File(to.getPath() + ".part");
            try {
                dir.mkdirs();
                try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                    if (in == null) {
                        throw new IOException(c.getString(R.string.setup_hosted_file_open_error));
                    }
                    TarIo.copy(in, part);
                }
                if (hashes) {
                    // a chunk list of a 96 MB kernel is 3 KB; anything big is not one
                    if (part.length() > (1 << 20)) {
                        throw new IOException(c.getString(R.string.setup_hosted_hashes_size_error, to.getName(), part.length()));
                    }
                } else {
                    String why = HostedKernelImport.problem(part, PhoneSetupHosted.plan(c, system).kernelBuild(), () -> false);
                    if (why != null) {
                        throw new IOException(why.replace(part.getName(), c.getString(R.string.setup_hosted_chosen_file_label)));
                    }
                }
                if (!part.renameTo(to)) {
                    throw new IOException(c.getString(R.string.setup_hosted_cannot_keep_error, to.getName()));
                }
                // (no word of success here: the info line says that a file is chosen, for as long as it is)
            } catch (IOException | RuntimeException e) {
                part.delete();
                say = c.getString(hashes ? R.string.setup_hosted_hashes_rejected_error : R.string.setup_hosted_kernel_rejected_error,
                        e.getMessage());
                AppLog.note(c, "setup-hosted: choosing " + to.getName() + ": " + e);
            } finally {
                copying = false;
            }
            String shown = say;
            if (shown != null) {
                a.runOnUiThread(() -> tell(shown));
            }
        }, "setup-hosted-kernel").start();
    }

    private void removeNow() {
        removing = true;
        removeFiles(a.getApplicationContext(), system, () -> {
            image = null;
            setBytes = -1;
            checkedAt = 0;
            removing = false;
        });
    }

    /** Deletes @system's set off the UI thread (PhoneSetupHosted.remove) and forgets its setup; @finished runs on that thread at the end, whatever happened. */
    static void removeFiles(Context c, HostedSystem system, Runnable finished) {
        new Thread(() -> {
            try {
                PhoneSetupHosted.remove(c, system);
                SetupService.forget(c, system.id);
                AppLog.note(c, "setup-hosted: the image set was removed");
            } catch (RuntimeException e) {
                AppLog.note(c, "setup-hosted: remove stopped: " + e);
            } finally {
                finished.run();
            }
        }, "setup-hosted-remove").start();
    }

    // -- following the service

    private void tick() {
        if (a.isFinishing() || a.isDestroyed()) {
            return;
        }
        update();
        h.postDelayed(this::tick, 500);
    }

    /** Starts the image check (it reads the manifest and stats the files) when it is due; the result lands in image. */
    private void checkLater() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (checking || removing || now - checkedAt < CHECK_EVERY_MS && image != null) {
            return;
        }
        checking = true;
        checkedAt = now;
        Context c = a.getApplicationContext();
        new Thread(() -> {
            HostedImage.Check r = HostedImage.check(HostedRun.image(HostedRun.root(c, system)), system);
            a.runOnUiThread(() -> {
                checking = false;
                if (!removing) {
                    image = r;
                }
            });
        }, "setup-hosted-check").start();
    }

    private void update() {
        SetupService.State s = SetupService.state;
        boolean mine = system.id.equals(s.target);
        boolean running = s.running && mine;
        boolean other = s.running && !mine;        // another system is being set up: one install at a time
        boolean noPlan = plan == null && !system.ios27();
        boolean serviceRuns = HostedService.running();
        checkLater();
        HostedImage.Check img = image;
        boolean setOk = img != null && img.ok;
        boolean filesIn = PhoneSetupHosted.installed(a, system);
        boolean started = PhoneSetupHosted.started(a, system);
        // there: the set is whole (made here or copied in by hand), or the steps are all done
        boolean there = !running && !removing && (setOk || filesIn);
        if (there && !wasThere) {
            setBytes = -1;
        }
        wasThere = there;
        if (there && setBytes < 0 && !measuring) {
            measuring = true;
            Context c = a.getApplicationContext();
            new Thread(() -> {
                setBytes = FileTrees.freedBytes(removable(c, system));
                measuring = false;
            }, "setup-hosted-size").start();
        }

        // the state line
        String progress = running ? SetupState.runningHosted(a, system)
                : started && !there ? SetupState.progress(SetupState.planHosted(a, system, true), -1) : null;
        String stateLine;
        if (removing) {
            stateLine = a.getString(R.string.setup_hosted_removing_status);
        } else if (noPlan && !there && !running && !started) {
            // a build that does not carry the system's plan: it says so, plainly (a set copied in by hand still shows as there)
            stateLine = HostedSetupWords.noSetup(system);
        } else if (running && SetupService.hostedUpdate()) {
            // an update of the finished set (the home panel starts it): no step count, the set's steps are all done
            stateLine = s.paused ? a.getString(R.string.setup_hosted_paused_status) : HostedUpdate.RUNNING;
        } else if (there && !setOk) {
            // every step is done: the set is whole unless a file has gone since, and the check says which (not yet: "Checking…")
            stateLine = img == null ? a.getString(R.string.hosted_limit_checking_status) : HostedSetupText.notWhole(img.problem);
        } else if (!running && !there && img == null && !started) {
            stateLine = a.getString(R.string.hosted_limit_checking_status);
        } else {
            long when = setOk ? new File(HostedRun.image(HostedRun.root(a, system)), HostedImage.MANIFEST).lastModified() : 0;
            stateLine = SetupState.line(there, running, s.paused, progress, setBytes > 0 && setOk ? SetupState.size(setBytes) : "",
                    SetupState.day(when));
        }
        sec.setState(SetupSection.how(there, setOk, img != null, running, removing), stateLine);
        sec.device.show(null, there, false);

        // a line under it: what to know now
        long freeBytes = a.getFilesDir().getUsableSpace();
        long need = PhoneSetupHosted.needBytes(a, system);
        String freeLine = need > 0 ? a.getString(system.ios27() ? R.string.setup_hosted_free_next_step_body : R.string.setup_hosted_free_setup_body,
                SetupFormat.gb(freeBytes), SetupFormat.gb(need))
                : a.getString(R.string.setup_hosted_free_only_body, SetupFormat.gb(freeBytes));
        free.setText(freeLine);
        free.setTextColor(freeBytes < need ? ORANGE : Ui.FAINT);
        free.setVisibility(there ? View.GONE : View.VISIBLE);
        // the kernel: asked for while its step is next and none is in the image folder (the setup stops there until it is chosen)
        boolean askKernel = !there && !running && !other && !removing && "kernel".equals(PhoneSetupHosted.next(a, system))
                && !new File(HostedRun.image(HostedRun.root(a, system)), HostedKernelImport.KERNEL).exists();
        File brought = new File(HostedKernelImport.importDir(PhoneSetupHosted.root(a, system)), HostedKernelImport.KERNEL);
        String info;
        if (there) {
            info = setOk ? a.getString(R.string.setup_hosted_start_from_home_body) : "";
        } else if (askKernel && copying) {
            info = a.getString(R.string.setup_hosted_copying_file_status);
        } else if (askKernel && brought.isFile()) {
            info = a.getString(R.string.setup_hosted_kernel_chosen_body, SetupState.size(brought.length()));
        } else if (askKernel && !running && mine && HostedSetupText.kernelAsk(s.error)) {
            // the setup stopped for want of the kernel: that is its own answer, the words say how to bring one
            info = s.error;
        } else if (askKernel) {
            info = HostedSetupText.kernelNext(HostedKernelImport.importDir(PhoneSetupHosted.root(a, system)), plan);
        } else if (other) {
            info = a.getString(R.string.setup_hosted_other_installing_body, HostedSetupWords.installName(s.target));
        } else if (running && s.held && s.holdNote != null) {
            info = s.holdNote;      // a hot or flat phone holds the decrypt: say so (HoldRule)
        } else if (running) {
            info = s.text;
        } else if (serviceRuns) {
            info = HostedSetupWords.isOn(HostedService.system());
        } else if (noPlan) {
            info = HostedSetupWords.noSetup(system);
        } else {
            info = HostedSetupWords.idleInfo(system, plan);
        }
        // iOS 7: the IPSW the user picked, while it is copied and once it is in
        boolean copyingIpsw = copyingIpsw();
        boolean canTake = system.ios7() && !there && !running && !other && !removing && !noPlan && !PhoneSetupHosted.done(a, system, "fetch");
        boolean ipswIn = canTake && HostedIos7.localIpsw(PhoneSetupHosted.root(a, system), plan) != null;
        if (copyingIpsw) {
            info = IpswCopy.IOS7.line();
        } else if (ipswIn && !serviceRuns) {
            info = IpswCopy.taken(plan.downloadBytes() - plan.memberByRole(HostedIos7.ROOT_ROLE).downloadBytes());
        }
        SetupSection.say(sec.info, info, Ui.DIM);
        // short on room is said outside the details: it stops the install
        SetupSection.say(sec.extra, !there && !running && !noPlan && need > 0 && freeBytes < need ? freeLine : "", ORANGE);
        // the iPhone's data is still here while the set is not: what a set made now may do to it (the store is one stat)
        File dataDir = HostedRun.data(HostedRun.root(a, system));
        boolean storeThere = !there && !removing && HostedData.store(dataDir).isFile();
        SetupSection.say(storeNote, storeThere ? HostedSetupWords.storeNote(system, HostedData.bytes(dataDir, STORE_SIZER)) : "", Ui.DIM);
        String notTaken = canTake ? IpswCopy.IOS7.failed() : "";
        String err = !notTaken.isEmpty() ? notTaken : mine && s.error != null ? s.error
                : android.os.SystemClock.elapsedRealtime() < saidUntil ? said : "";
        // (the kernel's words are the info line's above, not a red error)
        SetupSection.say(sec.error, askKernel && HostedSetupText.kernelAsk(err) ? "" : err, RED);
        chooseKernel.setVisibility(askKernel ? View.VISIBLE : View.GONE);
        chooseKernel.setEnabled(!copying);
        chooseHashes.setVisibility(askKernel ? View.VISIBLE : View.GONE);
        if (chooseIpsw != null) {
            chooseIpsw.setVisibility(canTake && !ipswIn && !copyingIpsw ? View.VISIBLE : View.GONE);
            chooseIpsw.setEnabled(!checkingStart);
        }
        errorButtons.setVisibility(mine && s.error != null && s.record != null && !s.running ? View.VISIBLE : View.GONE);

        // the buttons: only the download and the decrypt pause at once (the hash lists and the check would have to start over:
        // there the button asks for a pause after the step)
        primary.setText(running ? PauseAfter.label(s.paused, SetupService.pausable(s.step), s.pauseAfter)
                : a.getString(started ? R.string.setup_hosted_resume_button : R.string.setup_title));
        primary.setVisibility(there || removing ? View.GONE : View.VISIBLE);
        primary.setEnabled(!other && !noPlan && !copyingIpsw);
        primary.setAlpha(other || noPlan || copyingIpsw ? 0.4f : 1f);
        cancel.setVisibility(!there && !other && !copyingIpsw && (running || started) ? View.VISIBLE : View.GONE);
        remove.setVisibility(there && !running && !removing ? View.VISIBLE : View.GONE);
        sec.follow(running);

        // the download and its steps (Details)
        List<IpswFetch.Item> items = mine ? s.items : Collections.emptyList();
        Map<String, IpswFetch.Item> byName = new LinkedHashMap<>();
        long got = 0, size = 0;
        for (IpswFetch.Item it : items) {
            byName.put(it.member, it);
            got += it.done.get();
            size += it.total;
        }
        boolean fetchDone = PhoneSetupHosted.done(a, system, "fetch");
        boolean fetching = running && (system.id + ":fetch").equals(s.step);
        long planned = 0;
        if (plan != null) {
            for (HostedSetupPlan.Member m : plan.members) {
                planned += m.downloadBytes();
                IpswFetch.Item it = byName.get(m.name);
                long own = m.downloadBytes();
                if (it != null) {
                    row(m, it.done.get(), it.total > 0 ? it.total : own, it.state, it.error);
                } else if (fetchDone || there || fetching && !byName.isEmpty()) {
                    // not among the members this run fetches: an earlier run placed and checked it
                    row(m, own, own, "ok", null);
                } else {
                    row(m, 0, own, "waiting", null);
                }
            }
        }
        if (size > 0 && fetching) {
            total.setText(a.getString(s.fromFile ? R.string.setup_hosted_file_progress_status : R.string.setup_hosted_download_progress_status,
                    SetupFormat.gb(got), SetupFormat.gb(size)));
            totalBar.setProgress((int) (got * 1000 / size));
        } else {
            boolean downloaded = fetchDone || there;
            total.setText(downloaded ? a.getString(R.string.setup_hosted_downloaded_status)
                    : planned > 0 ? a.getString(R.string.setup_hosted_planned_download_status, SetupFormat.gb(planned))
                    : a.getString(R.string.setup_hosted_from_apple_status));
            totalBar.setProgress(downloaded ? 1000 : 0);
        }
        if (fetching && !s.fromFile && s.mbps > 0) {
            String rate = String.format(Locale.ROOT, "%.1f", s.mbps);
            String left = SetupFormat.minutes((size - got) / 1e6 / s.mbps);
            details.setText(s.servers.isEmpty()
                    ? a.getString(R.string.setup_hosted_download_rate_status, rate, left, s.connections)
                    : a.getString(R.string.setup_hosted_download_rate_servers_status, rate, left, s.connections, s.servers));
        } else if (running && s.waitingForNetwork) {
            details.setText(R.string.setup_hosted_no_internet_status);
        } else if (running && s.waitingForWifi) {
            details.setText(R.string.setup_hosted_waiting_wifi_status);
        } else if (running && s.held) {
            details.setText(s.holdNote != null ? s.holdNote : a.getString(R.string.setup_hosted_paused_status));
        } else if (running && s.paused) {
            details.setText(R.string.setup_hosted_paused_detail_status);
        } else if (running && s.pauseAfter) {
            details.setText(PauseAfter.PENDING_TEXT);
        } else {
            details.setText(fetching && !s.fromFile ? a.getString(R.string.setup_hosted_finding_servers_status) : "");
        }
        for (String[] st : steps) {
            String key = system.id + ":" + st[0];
            TextView t = stepRows.get(key);
            boolean fetchStep = "fetch".equals(st[0]);
            // (an update runs steps that are done: the one it is at shows as running)
            boolean again = running && key.equals(s.step) && SetupService.hostedUpdate();
            if (PhoneSetupHosted.done(a, system, st[0]) && !again) {
                t.setText("✓  " + st[1]);
                t.setTextColor(GREEN);
            } else if (running && key.equals(s.step)) {
                t.setText("●  " + st[1] + (s.pct >= 0 && !fetchStep ? " (" + s.pct + "%)" : "")
                        + (s.text.isEmpty() || fetchStep ? "" : "\n    " + s.text));
                t.setTextColor(Ui.TEXT);
            } else {
                t.setText("○  " + st[1]);
                t.setTextColor(GRAY);
            }
        }
    }

    /** One member's row in the download: its friendly name (by role), its state on the right, its bar under. */
    private void row(HostedSetupPlan.Member m, long d, long size, String st0, String err) {
        TextView[] r = fileRows.get(m.name);
        ProgressBar b = fileBars.get(m.name);
        if (r == null) {
            r = sec.fileRow(files, HostedSetupText.memberName(system, m.role, m.leaf()), fileRows.isEmpty());
            b = sec.bar(files, 3);
            fileRows.put(m.name, r);
            fileBars.put(m.name, b);
        }
        long t = Math.max(1, size);
        String state;
        int color = GRAY;
        switch (st0) {
            case "ok":
                state = a.getString(R.string.setup_hosted_member_checked_status, SetupFormat.gb(size));
                color = GREEN;
                break;
            case "verifying":
                state = a.getString(R.string.hosted_limit_checking_status);
                color = Ui.TEXT;
                break;
            case "failed":
                state = err == null ? a.getString(R.string.setup_hosted_member_failed_status)
                        : a.getString(R.string.setup_hosted_member_error_status, err);
                color = RED;
                break;
            case "fetching":
                state = a.getString(R.string.setup_hosted_member_progress_status, SetupFormat.gb(d), SetupFormat.gb(size));
                color = Ui.TEXT;
                break;
            default:
                state = d > 0 ? a.getString(R.string.setup_hosted_member_progress_status, SetupFormat.gb(d), SetupFormat.gb(size))
                        : SetupFormat.gb(size);
                break;
        }
        r[1].setText(state);
        r[1].setTextColor(color);
        b.setProgress((int) (Math.min(d, t) * 1000 / t));
    }
}
