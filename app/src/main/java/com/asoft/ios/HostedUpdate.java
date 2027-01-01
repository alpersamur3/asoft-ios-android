package com.asoft.ios;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

/**
 * Brings a finished iOS 27 image set up to this build's pins without a new setup: what HostedCurrency found old is made
 * again (the kernel: the kernel kit and its job, under a minute on the S25; the Data seed and overlay: the helper kit and
 * the seed job, a few minutes), then the manifest is written for the set as it will be. Which of them run is decide();
 * run() is the work; settle() is what a kill leaves to do.
 *
 * The set stays whole whatever happens. Nothing is written into image/ while the new files are made: they go to a stage
 * beside the set (setup/update/image, laid out as the set is, and setup/update/seed for the seed job's reports), and the
 * manifest for the updated set is written there too and checked against the files as they will be. Only then are they put
 * in place, each by one rename, the manifest last, behind a journal file (setup/update/commit) that is written first: a
 * stop, a failure or a kill before the journal leaves the set exactly as it was (the stage is dropped), and a kill after it
 * is finished by settle(), which the app runs before it reads the set again (the panel's check, a start, the next update).
 * There is no state in which a start can see half of an update.
 *
 * The user's Data store is never touched, and the seed is the one thing an update will not always make again. The guest's
 * kernel keeps the SHA-256 of the seed a store was made from inside that store and starts the iPhone over (the store is
 * erased) when the set's seed is another one (OneiOS's kernel patch 0004, oneios_hosted_data_seed). So while a Data store
 * is there the seed stays as it is, however old (Action.seedHeld; the panel says so and what would bring the new one:
 * erasing the iPhone), and a manifest with another seed hash is never written over a seed that stays
 * (HostedSetupCore.updateManifest). A seed is made again only when there is no store to lose.
 *
 * The same for macOS's set (Action.system): its kernel's update replaces the files that go with the kernel (the GPU add-on, xnuhost.conf,
 * the owner trust list: HostedSetupCore.placeFiles) in the same journal, so that a set never has a kernel and another kernel's files; the
 * journal also names the kernel that was made ("made SHA-256"), which is what tells a made kernel from a brought one afterwards
 * (HostedSetupCore.madeKernel). The words say the system's name and what its data belongs to.
 *
 * No Android classes: the two jobs are the shell's (Env.kernelJob, Env.seedJob), and HostedUpdateTest runs the rest on a
 * PC JVM with stand-ins for them.
 */
final class HostedUpdate {
    private HostedUpdate() {}

    /** What an update of a finished set does, decided from what HostedCurrency found. */
    static final class Action {
        /** The kernel is made again. */
        final boolean kernel;
        /** The Data seed and the overlay are made again (the helper kit first, when this build's is another one). */
        final boolean seed;
        /** The seed is not this build's and stays: a Data store was made from it. */
        final boolean seedHeld;
        final HostedCurrency.Result found;
        /** The system the set is of: its words and its journal. */
        final HostedSystem system;

        Action(boolean kernel, boolean seed, boolean seedHeld, HostedCurrency.Result found) {
            this(kernel, seed, seedHeld, found, HostedSystem.IOS27);
        }

        Action(boolean kernel, boolean seed, boolean seedHeld, HostedCurrency.Result found, HostedSystem system) {
            this.kernel = kernel;
            this.seed = seed;
            this.seedHeld = seedHeld;
            this.found = found;
            this.system = system;
        }

        /** There is something to make again. */
        boolean needed() {
            return kernel || seed;
        }

        /** The setup steps the update runs, by their ids in PhoneSetupHosted.STEPS, in order; empty when nothing is needed. */
        List<String> steps() {
            if (system.ios7()) {
                return Ios7Update.steps(this);
            }
            List<String> s = new ArrayList<>();
            if (seed) {
                if (system == null || system.ios27() || system.duo()) {
                    s.add("kit"); // the others' helper kits are not fetched: no kit step (HostedSetupWords.steps)
                }
                s.add("seed");
            }
            if (kernel) {
                if (system != null && system.duo()) {
                    s.add(HostedDuoSetup.MARK); // the files made for this kernel: the two are never of two versions
                }
                s.add("kernel");
            }
            if (!s.isEmpty()) {
                s.add("manifest");
            }
            return s;
        }

        /** What tells this finding from another: the set's facts and the build's, as compared. A waiver is given for one of these. */
        String key() {
            return found.kernel.facts + " | " + found.seed.facts;
        }
    }

    /**
     * Which parts an update makes again. A part that is OLD or NOT_KNOWN is made again when this build can make it (the plan
     * has its kit and the manifest's constants); the user's own kernel (OWN) is left alone. The seed only when no Data store
     * is there (@storeThere): with one, it is held.
     */
    static Action decide(HostedCurrency.Result found, HostedSetupPlan plan, boolean storeThere) {
        return decide(found, plan, storeThere, plan == null ? HostedSystem.IOS27 : plan.system);
    }

    /** As above with the system the update is for: it decides which roles the updated set must list (HostedImage.requiredRoles), whatever the plan. */
    static Action decide(HostedCurrency.Result found, HostedSetupPlan plan, boolean storeThere, HostedSystem system) {
        boolean can = plan != null && plan.manifest != null;
        boolean kernel = can && plan.kernelKit != null && found.kernel.stale();
        boolean seedStale = can && plan.seed != null && plan.kit != null && found.seed.stale();
        return new Action(kernel, seedStale && !storeThere, seedStale && storeThere, found, system);
    }

    /**
     * The manifest an update made, against the set as the update will leave it (@si laid over @image), with the roles @system's set
     * lists: a watch lists no systemos and no app (HostedImage.requiredRoles), so iOS's list is not asked of it.
     */
    static HostedImage.Check checkStaged(HostedSystem system, File image, File si, String text) {
        return HostedImage.parse(image, si, text, HostedImage.requiredRoles(system));
    }

    /** The kernelcache member the kernel job needs when inputs/ does not have it at its size (a set a PC made has no inputs/), else null. */
    static HostedSetupPlan.Member missingKernelcache(File root, HostedSetupPlan plan) {
        if (plan == null) {
            return null;
        }
        HostedSetupPlan.Member m = plan.memberByRole("kernelcache");
        return m != null && HostedKernelJob.kernelcache(root, plan) == null ? m : null;
    }

    /** The device tree the iPhone Duo's identity is made from, when inputs/ does not have it at its size; else null. */
    static HostedSetupPlan.Member missingDeviceTree(File root, HostedSetupPlan plan) {
        if (plan == null || plan.duo == null) {
            return null;
        }
        HostedSetupPlan.Member m = plan.memberByRole(plan.duo.identityFrom);
        return m != null && new File(HostedSetupCore.inputs(root), m.leaf()).length() != m.bytes ? m : null;
    }

    /** The bytes @a would fetch from Apple: for its kernel job the kernelcache and the device tree that are missing (whatever their size: the card names it), for visionOS's seed the rooms. */
    static long inputFetchBytes(File root, HostedSetupPlan plan, Action a) {
        long n = 0;
        if (a != null && a.kernel) {
            HostedSetupPlan.Member m = missingKernelcache(root, plan), t = missingDeviceTree(root, plan);
            n = (m != null ? m.bytes : 0) + (t != null ? t.bytes : 0);
        }
        return n + (a != null && a.seed && plan != null && plan.rooms != null ? plan.rooms.download : 0);
    }

    /** "downloads about N MB from Apple", N from the plan's member bytes. */
    static String inputDownload(long bytes) {
        return "downloads about " + Math.round(bytes / 1e6) + " MB from Apple";
    }

    /** The words when the kernel job found Apple's kernelcache gone after the update had looked for it. */
    static String kernelcacheGone(HostedSetupPlan plan) {
        String name = plan == null ? "it" : plan.system.name;
        return "Apple's kernel went missing while the update ran. Nothing was changed. Tap Update again; to start " + name
                + " as it is, use " + WAIVE_ITEM + " in Details.";
    }

    /** The words when the download of Apple's kernel did not finish. */
    static String kernelcacheFailed(HostedSetupPlan plan, String why) {
        String name = plan == null ? "it" : plan.system.name;
        return "Apple's kernel could not be downloaded" + (why == null || why.isEmpty() ? "" : " (" + why + ")")
                + ". Nothing was changed. Try the update again; to start " + name + " as it is, use " + WAIVE_ITEM + " in Details.";
    }

    /** Brings the kernelcache into inputs/ as the setup's fetch step does (partial read from the IPSW, size and digest checked). */
    private static void fetchKernelcache(HostedSetupCore.Env e, HostedSetupPlan.Member m) throws IOException {
        e.progress.step(HostedSetupCore.step(e.plan, "kernel"), 0, "Downloading Apple's kernel");
        try {
            HostedSetupCore.fetch(e, java.util.Collections.singletonList(m));
        } catch (IOException x) {
            if ("stopped".equals(x.getMessage())) {
                throw x;
            }
            throw new IOException(kernelcacheFailed(e.plan, x.getMessage()));
        }
        if (HostedKernelJob.kernelcache(e.root, e.plan) == null) {
            throw new IOException(kernelcacheFailed(e.plan, "it did not arrive whole"));
        }
    }

    // -- where the new files wait --------------------------------------------------------------------------------

    static File stage(File root) {
        return new File(root, "setup/update");
    }

    /** What goes into image/, under the names it has there. */
    static File stageImage(File root) {
        return new File(stage(root), "image");
    }

    /** What goes into setup/seed: seed.json, hook-info.json, the recipe. */
    static File stageKeep(File root) {
        return new File(stage(root), "seed");
    }

    /** Written when everything staged is made and checked: from then on the files go forward (apply), never back. */
    static File journal(File root) {
        return new File(stage(root), "commit");
    }

    /** One update or one settle at a time in this process. */
    private static final ReentrantLock BUSY = new ReentrantLock();

    // -- the update ---------------------------------------------------------------------------------------------

    private static IOException heldError(HostedSystem s) {
        return new IOException(s.name + "'s " + s.device + " has data now, made from the seed the set has: that seed stays (" + s.name
                + " would start the " + s.device + " over with another one). Nothing was changed.");
    }

    /**
     * Makes what @a names and puts it in place. @storeThere: whether a Data store is there now (asked again before the seed
     * job and before the files are put in place: a store made meanwhile was made from the old seed). A stop is
     * IOException("stopped"), taken up to the moment the files are put in place and not after. Whatever is thrown before that
     * moment, the set is as it was.
     */
    static void run(HostedSetupCore.Env e, Action a, BooleanSupplier storeThere) throws IOException {
        if (!a.needed()) {
            return;
        }
        BUSY.lock();
        try {
            File root = e.root, si = stageImage(root), sk = stageKeep(root), image = HostedSetupCore.image(root);
            if (FINISHED.equals(settleLocked(root))) {
                // (the set is another one than @a was decided for)
                throw new IOException("An update that was cut short was finished first. Tap Update again if it is still offered.");
            }
            boolean ios7 = a.system.ios7();
            HostedSetupPlan.ManifestPins pins = ios7 ? null : e.plan.needManifest();
            boolean began = false;
            try {
                if (!si.mkdirs() && !si.isDirectory()) {
                    throw new IOException("cannot make " + si.getPath());
                }
                if (a.seed && ios7) {
                    Ios7Update.make(e, si);
                } else if (a.seed) {
                    if (e.seedJob == null) {
                        throw new IOException("This build cannot make " + a.system.name + "'s Data seed here");
                    }
                    if (storeThere.getAsBoolean()) {
                        throw heldError(a.system);
                    }
                    // the helper files of this build first: the seed job reads them, and an older set has an older kit
                    HostedKit.run(e);
                    HostedSetupCore.stopCheck(e);
                    e.seedJob.make(e, si, sk);
                    if (!new File(si, pins.dataSeed).isFile() || !new File(si, "overlay").isDirectory()) {
                        throw new IOException("The seed job left no " + pins.dataSeed + " or no overlay");
                    }
                }
                if (a.kernel) {
                    if (e.kernelJob == null) {
                        throw new IOException("This build cannot make " + a.system.name + "'s kernel here");
                    }
                    HostedSetupCore.stopCheck(e);
                    HostedSetupPlan.Member gone = missingKernelcache(root, e.plan);
                    if (gone != null) {
                        fetchKernelcache(e, gone);
                    }
                    HostedSetupCore.stopCheck(e);
                    if (a.system.duo()) {
                        if (e.deviceJob == null) {
                            throw new IOException("This build cannot make the iPhone Duo's own files here");
                        }
                        HostedSetupPlan.Member tree = missingDeviceTree(root, e.plan);
                        if (tree != null) {
                            HostedSetupCore.fetch(e, java.util.Collections.singletonList(tree));
                        }
                        // (before the kernel, which drops the kit both are made from; into the stage, laid out as files/hostedduo is)
                        e.deviceJob.make(e, stage(root));
                        HostedSetupCore.stopCheck(e);
                    }
                    HostedSetupCore.kernelFromKit(e, si, false);
                }
                if (ios7) {
                    Ios7Update.manifest(e, si);
                } else {
                    HostedSetupCore.updateManifest(e, si, sk);
                }
                String text = new String(Files.readAllBytes(new File(si, HostedImage.MANIFEST).toPath()), StandardCharsets.UTF_8);
                HostedImage.Check c = checkStaged(a.system, image, si, text);
                if (!c.ok) {
                    throw new IOException("The updated set would not be whole (" + c.problem + "): nothing was changed");
                }
                // the last moment a stop is taken, and the last look at the Data store
                HostedSetupCore.stopCheck(e);
                if (a.seed && !ios7 && storeThere.getAsBoolean()) {
                    throw heldError(a.system);
                }
                e.progress.step(HostedSetupCore.step(e.plan, "manifest"), 98, "Putting the new files in place");
                begin(root, a);
                began = true;
                apply(root);
            } catch (HostedSetupCore.Refetch r) {
                if (r.getMessage() != null && r.getMessage().startsWith(HostedKernelJob.NO_KERNELCACHE)) {
                    throw new IOException(kernelcacheGone(e.plan));
                }
                // (a step found a file of the set or of Apple's gone; in a setup it would go back and fetch, here nothing is cleared)
                throw new IOException(a.system.name + "'s files are not all on this phone any more (" + r.getMessage()
                        + "). The update changed nothing; Remove and Set up make the set again.");
            } finally {
                if (!began) {
                    HostedSetupCore.deleteTree(stage(root));
                }
            }
            finish(root);
            if (a.kernel) {
                HostedSetupCore.dropKernelJob(e);
            }
            if (ios7) {
                Ios7Update.done(root);
            }
            HostedImage.Check now = HostedImage.check(image, a.system);
            if (!now.ok) {
                throw new IOException("The image set is not whole after the update: " + now.problem);
            }
            e.progress.log("updated: " + String.join(", ", a.steps()) + "; " + now.files + " files, " + HostedImage.gb(now.bytes));
            e.progress.step(HostedSetupCore.step(e.plan, "manifest"), 100, done(a.system));
        } finally {
            BUSY.unlock();
        }
    }

    /**
     * Writes the journal: everything staged is made and checked, and from here on it is put in place whatever happens (apply now,
     * or settle after a kill). It names what was made again, for what apply does besides moving files.
     */
    static void begin(File root, Action a) throws IOException {
        // (a made kernel of a system that cannot tell it from a brought one otherwise: its SHA-256, from the manifest staged for it)
        String made = "";
        if (a.kernel && !a.system.ios27()) {
            HostedCurrency.SetFacts f = HostedCurrency.read(stageImage(root));
            if (f.kernel != null) {
                made = "made " + f.kernel.sha256 + "\n";
            }
        }
        try (FileOutputStream o = new FileOutputStream(journal(root))) {
            o.write(("asoft " + a.system.id + " update 1\n" + (a.kernel ? "kernel\n" : "") + (a.seed ? "seed\n" : "") + made)
                    .getBytes(StandardCharsets.US_ASCII));
            o.getFD().sync();
        }
    }

    private static void move(File from, File to) throws IOException {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * Puts everything that is staged in its place: the seed job's reports, the overlay (a folder: the set's goes first), every
     * file, the manifest last. Each is one rename on the same file system, and the whole is safe to run again from any point: what
     * has moved is not in the stage any more.
     */
    private static void apply(File root) throws IOException {
        File si = stageImage(root), sk = stageKeep(root), image = HostedSetupCore.image(root), keep = HostedSeedJob.keep(root);
        String what = new String(Files.readAllBytes(journal(root).toPath()), StandardCharsets.US_ASCII);
        File[] reports = sk.listFiles();
        if (reports != null && reports.length > 0) {
            Arrays.sort(reports);
            keep.mkdirs();
            for (File f : reports) {
                move(f, new File(keep, f.getName()));
            }
        }
        for (String n : new String[] {"overlay", "trust"}) { // (trust: iOS 7's, made with its os.img)
            File dir = new File(si, n);
            if (dir.isDirectory()) {
                File to = new File(image, n);
                HostedSetupCore.deleteTree(to);
                Files.move(dir.toPath(), to.toPath());
            }
        }
        // the iPhone Duo's files beside the image (HostedDuoSetup)
        File[] cfg = new File(stage(root), HostedDuo.CFG).listFiles();
        if (cfg != null) {
            Arrays.sort(cfg);
            new File(root, HostedDuo.CFG).mkdirs();
            for (File f : cfg) {
                if (f.isFile() && !f.getName().endsWith(".part")) {
                    move(f, new File(root, HostedDuo.CFG + "/" + f.getName()));
                }
            }
        }
        File[] files = si.listFiles();
        if (files != null) {
            Arrays.sort(files);
            for (File f : files) {
                if (f.isFile() && !f.getName().equals(HostedImage.MANIFEST) && !f.getName().endsWith(".part")) {
                    move(f, new File(image, f.getName()));
                }
            }
        }
        File manifest = new File(si, HostedImage.MANIFEST);
        if (manifest.isFile()) {
            move(manifest, new File(image, HostedImage.MANIFEST));
        }
        if (what.contains("\nkernel\n")) {
            // the set's kernel is the phone's own make now, whatever was brought before
            HostedSetupCore.ownKernelFile(root).delete();
            for (String line : what.split("\n")) {
                if (line.startsWith("made ") && line.length() == 5 + 64) {
                    HostedSetupCore.recordMadeKernel(root, line.substring(5));
                }
            }
        }
    }

    private static void finish(File root) {
        journal(root).delete();
        HostedSetupCore.deleteTree(stage(root));
    }

    /** What settle did. */
    static final String FINISHED = "an update that was cut short while its files were put in place was finished",
            DROPPED = "what an update that did not finish had made was dropped";

    /**
     * What a kill or a crash in the middle of an update leaves to do, before the set is read again: with the journal there,
     * the staged files are put in place (FINISHED); a stage without one never got that far and goes (DROPPED); null when
     * there is nothing, or when an update is running in this process (it settles for itself).
     */
    static String settle(File root) throws IOException {
        if (!BUSY.tryLock()) {
            return null;
        }
        try {
            return settleLocked(root);
        } finally {
            BUSY.unlock();
        }
    }

    private static String settleLocked(File root) throws IOException {
        File stage = stage(root);
        if (!stage.exists()) {
            return null;
        }
        if (journal(root).isFile()) {
            apply(root);
            finish(root);
            return FINISHED;
        }
        HostedSetupCore.deleteTree(stage);
        return DROPPED;
    }

    // -- the words ----------------------------------------------------------------------------------------------

    /** The panel's state for a set that waits for its update, and the button that runs it. */
    static final String STATUS = "Update needed", BUTTON = "Update";
    /** The panel's state while it runs, and the step line's last word. */
    static final String RUNNING = "Updating", DONE = done(HostedSystem.IOS27);

    static String done(HostedSystem s) {
        return s.name + " is up to date";
    }

    private static String kernelWhy(Action a) {
        return a.found.kernel.state == HostedCurrency.State.NOT_KNOWN
                ? "its kernel could not be compared with the one this version of the app makes"
                : "the kernel on this phone is not the one this version of the app makes";
    }

    private static String seedWhy(Action a) {
        return a.found.seed.state == HostedCurrency.State.NOT_KNOWN
                ? "the files a new " + a.system.device + " starts from could not be compared with this version's"
                : "this version of the app makes the files a new " + a.system.device + " starts from differently";
    }

    /**
     * @fetches: the kernel kit would be downloaded (the build does not carry it and import/ has none: PhoneSetupHosted.UpdateState.fetches);
     * @inputBytes: Apple's kernelcache would be (inputFetchBytes, 0 when inputs/ has it).
     */
    /** "a 40", "an 8", "an 11", "an 18", "an 80": the article as the number is said. */
    static String aNumber(long n) {
        String s = Long.toString(n);
        boolean an = s.startsWith("8") || (s.length() % 3 == 2 && (s.startsWith("11") || s.startsWith("18")));
        return (an ? "an " : "a ") + s;
    }

    /** What the kernel's parts take to download: its kit, and visionOS's plug-in package, which is a file of its own. */
    static long kernelDownload(HostedSetupPlan plan) {
        return plan.kernelKit.kit.size + (plan.gpuAddon() == null ? 0 : plan.gpuAddon().pack.size);
    }

    private static String download(HostedSetupPlan plan, boolean fetches, long inputBytes) {
        boolean kit = fetches && plan != null && plan.kernelKit != null;
        if (inputBytes <= 0) {
            return kit ? ", with " + aNumber(Math.round(kernelDownload(plan) / 1e6)) + " MB download" : "";
        }
        if (!kit) {
            return "; it " + inputDownload(inputBytes);
        }
        return "; it downloads about " + Math.round(kernelDownload(plan) / 1e6) + " MB, and about " + Math.round(inputBytes / 1e6)
                + " MB from Apple";
    }

    /** The card's line while the last try of an update did not finish (its words are in Details). */
    static final String LAST_TRY_LINE = "The last try did not finish.";

    /** Why the seed stays, for the panel (with a Data store there and a seed that is not this build's). */
    static final String HELD = held(HostedSystem.IOS27);

    /** Why the seed stays, in @s's words. */
    static String held(HostedSystem s) {
        return "Your " + s.device + " keeps the files it was started from: " + s.name + " would start it over with new ones. "
                + "They are replaced after \"Erase the " + s.device + "…\" in ⋯.";
    }

    /**
     * The home panel's text for a set that needs its update (@a.needed()): what is not this build's, in plain words, how long
     * the update takes and that the iPhone's data stays. @unfinished: why the last try in this run of the app did not finish,
     * or null.
     */
    static String panelText(Action a, HostedSetupPlan plan, String unfinished) {
        return panelText(a, plan, unfinished, true);
    }

    /** As above; @fetches: the kernel kit would be downloaded, else no download is named (the build carries the kit). */
    static String panelText(Action a, HostedSetupPlan plan, String unfinished, boolean fetches) {
        return panelText(a, plan, unfinished, fetches, 0);
    }

    /** As above; @inputBytes: Apple's kernelcache would be downloaded too. */
    static String panelText(Action a, HostedSetupPlan plan, String unfinished, boolean fetches, long inputBytes) {
        if (a.system.ios7()) {
            return Ios7Update.panelText(a, plan, unfinished, fetches, inputBytes);
        }
        StringBuilder b = new StringBuilder();
        String name = a.system.name, device = a.system.device;
        if (a.kernel && a.seed) {
            b.append(name).append(" needs an update before it starts: ").append(kernelWhy(a)).append(", and ").append(seedWhy(a))
                    .append(". A few minutes").append(download(plan, fetches, inputBytes)).append(". There is no ").append(device)
                    .append(" data on this phone yet, so nothing is lost.");
        } else if (a.seed) {
            b.append(name).append(" needs an update before it starts: ").append(seedWhy(a))
                    .append(". A few minutes").append(inputBytes > 0 ? download(plan, false, inputBytes) : "").append(". There is no ").append(device).append(" data on this phone yet, so nothing is lost.");
        } else {
            b.append(name).append(" needs a short update before it starts: ").append(kernelWhy(a)).append(". About a minute")
                    .append(download(plan, fetches, inputBytes)).append(". Your ").append(device).append("'s apps and data stay as they are.");
            if (a.seedHeld) {
                b.append("\nThis version also makes the files a new ").append(device).append(" starts from differently. ").append(held(a.system));
            }
        }
        if (unfinished != null && !unfinished.isEmpty()) {
            b.append("\nThe last try did not finish: ").append(unfinished);
        }
        return b.toString();
    }

    /**
     * The card's one line for a set that needs its update (panelText is behind "Details"): how long, whether it downloads,
     * and what becomes of the iPhone's data.
     */
    static String cardLine(Action a, HostedSetupPlan plan) {
        return cardLine(a, plan, true);
    }

    /** As above; @fetches as panelText's. */
    static String cardLine(Action a, HostedSetupPlan plan, boolean fetches) {
        return cardLine(a, plan, fetches, 0);
    }

    /** As above; @inputBytes as panelText's. */
    static String cardLine(Action a, HostedSetupPlan plan, boolean fetches, long inputBytes) {
        if (a.system.ios7()) {
            return Ios7Update.cardLine(a, plan, fetches, inputBytes);
        }
        if (a.seed) {
            return "A few minutes" + (a.kernel || inputBytes > 0 ? download(plan, fetches, inputBytes) : "") + ". There is no " + a.system.device + " data yet.";
        }
        return "About a minute" + download(plan, fetches, inputBytes) + ". Your " + a.system.device + "'s data stays.";
    }

    /** The panel's line for a set that is ready and whose seed is held (nothing to update). */
    static final String HELD_LINE = heldLine(HostedSystem.IOS27);

    static String heldLine(HostedSystem s) {
        return "This version of the app makes the files a new " + s.device + " starts from differently. " + held(s);
    }

    /** What "Erase the iPhone…" adds to its question while the seed is held: the erase is what lets the new one in. */
    static final String ERASE_NOTE = eraseNote(HostedSystem.IOS27);

    static String eraseNote(HostedSystem s) {
        return "After it, " + s.name + " needs an update before it starts (a few minutes): this version of the app makes the "
                + "files a new " + s.device + " starts from differently.";
    }

    /** The panel's line for a set that runs on a kernel the user brought. */
    static final String OWN_KERNEL_LINE = "Runs on the kernel you brought: it is not compared with this version's.";

    /** The panel's line for a set the setup did not finish here (copied in by hand): not compared, not updated. */
    static final String NOT_COMPARED_LINE = "This set was not made by Set up on this phone: it is not compared with this version of the app.";

    /** The panel's line after "Start without the update". */
    static final String WAIVED_LINE = "Starts on the kernel it has, not this version's: ⋯ has the update.";

    /**
     * The panel's extra line for a set that starts: what about it is not this build's and stays so. A set the setup did not
     * finish here is not compared (@a null); one whose update the user passed over (@waived) says what it runs on; a held seed
     * and a kernel of the user's own say so; a part that could be neither confirmed nor made again says that it was not
     * compared, with the facts. Null when the set is this build's all through, or when its update stands before a start
     * (panelText is the text then).
     */
    static String readyNote(Action a, boolean waived) {
        if (a == null) {
            return NOT_COMPARED_LINE;
        }
        if (a.needed()) {
            return waived ? WAIVED_LINE : null;
        }
        if (a.seedHeld) {
            return heldLine(a.system);
        }
        HostedCurrency.Part k = a.found.kernel, s = a.found.seed;
        if (k.stale() || s.stale()) {
            return "Not compared with this version of the app: " + (k.stale() ? k.facts : s.facts) + ".";
        }
        return k.state == HostedCurrency.State.OWN ? OWN_KERNEL_LINE : null;
    }

    /**
     * Why iOS 27 or macOS must not start from the set as it is (both modes: the hosted service and the rooted start ask), null when
     * it may: nothing needs an update, or the user chose to start without it (@waived).
     */
    static String startRefusal(Action a, boolean waived) {
        if (a == null || !a.needed() || waived) {
            return null;
        }
        return a.system.name + " needs " + (a.seed ? "an" : "a short") + " update first: its panel on the home screen has Update.";
    }

    /** The menu's way past a failed update, and its question. */
    static final String WAIVE_ITEM = "Start without the update…", WAIVE_TITLE = waiveTitle(HostedSystem.IOS27),
            WAIVE_TEXT = waiveText(HostedSystem.IOS27), WAIVE_YES = "Start without it";

    static String waiveTitle(HostedSystem s) {
        return "Start " + s.name + " without the update?";
    }

    static String waiveText(HostedSystem s) {
        return s.name + " then starts from the files it has. This version of the app was not made for that kernel and was not "
                + "tried with it: " + s.name + " may not start, or may misbehave. The update stays on offer in ⋯.";
    }

    /** The menu's item for the update once the user has chosen to start without it. */
    static final String MENU_UPDATE = menuUpdate(HostedSystem.IOS27);

    static String menuUpdate(HostedSystem s) {
        return "Update " + s.name + "…";
    }

    /** "Cancel the update?": the setup page's and the notification's question while one runs. */
    static final String CANCEL_TITLE = "Cancel the update?", CANCEL_TEXT = cancelText(HostedSystem.IOS27), CANCEL_YES = "Cancel update";

    static String cancelText(HostedSystem s) {
        return s.name + " stays as it was; what the update made so far is dropped.";
    }

    /** Why the last try did not finish, when it was cancelled. */
    static final String CANCELLED = "it was cancelled";

    /** The notification's titles for an update run. */
    static String title(boolean done) {
        return title(HostedSystem.IOS27, done);
    }

    static String title(HostedSystem s, boolean done) {
        return done ? done(s) : "Updating " + s.name;
    }

    /** The finished update's line (the notification, the setup page's banner); @rooted: the rooted mode is in use on this phone. */
    static String doneText(boolean rooted) {
        return doneText(HostedSystem.IOS27, rooted);
    }

    static String doneText(HostedSystem s, boolean rooted) {
        return done(s) + "." + (rooted && (s.ios27() || s.mac()) ? " The rooted mode's Set up lists the set for root again before its next start (a few minutes)." : "");
    }
}
