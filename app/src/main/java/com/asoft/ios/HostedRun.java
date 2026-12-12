package com.asoft.ios;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The hosted XNU mode's run (iOS 27 without root): where its files are, xnuhost's command line and environment, how a
 * running xnuhost is told from other processes (its pid file plus its own command line) and how it is stopped.
 * No Android in the logic, so the JVM tests run it (HostedRunTest); the phone's side (/proc, signals) sits behind
 * Proc.
 *
 * Files, under files/hosted27: image/ (the set, HostedImage), run/data (the Data store, one xnuhost at a time: it holds
 * a flock on run/data/xnuhost.lock), run/session (the sockets, xnuhost.pid, ready, display-power), out/ (xnuhost's log).
 */
final class HostedRun {
    private HostedRun() {}

    static final String ENGINE = "libxnuhost.so";
    /**
     * The AAudio helper xnuhost starts from beside its own executable in the overlay mode (the app's native library folder:
     * an ELF program named like a library, the only kind of file an app may execute).
     */
    static final String AUDIO_HELPER = "liboneiosaudio.so";
    /** xnuhost's mode here: the bridges an app's sandbox can have (xnuhost --help, runtime/bridges/README.md). */
    static final String MODE = "overlay";
    static final String LOG = "xnuhost.log", LOG_PREV = "xnuhost.prev.log";
    /** TERM, then this long, then KILL (the finish rule of the test app's scripts). */
    static final long STOP_GRACE_MS = 20_000;

    // -- where things are

    static File root(Context c) {
        return new File(c.getFilesDir(), "hosted27");
    }

    static File image(File root) {
        return new File(root, "image");
    }

    static File data(File root) {
        return new File(root, "run/data");
    }

    static File session(File root) {
        return new File(root, "run/session");
    }

    static File out(File root) {
        return new File(root, "out");
    }

    /** xnuhost sits in the native library folder: the one place an app may execute from. */
    static File engineFile(Context c) {
        return new File(c.getApplicationInfo().nativeLibraryDir, ENGINE);
    }

    /**
     * assets/hosted/runtime.json as text (at most 1 MiB); "" when it cannot be read. The start's checks (the engine, the sound
     * helper) and HostedAddon read the same file through this.
     */
    static String runtimeJson(Context c) {
        try (InputStream in = c.getAssets().open("hosted/runtime.json")) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0 && b.size() < (1 << 20)) {
                b.write(buf, 0, n);
            }
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    // -- the command line

    /**
     * A guest boot argument, added with xnuhost's boot-args-add: the kernel then publishes no Actuator audio device and no
     * `/product/haptics closed-loop` node, and iOS vibrates through its old "vibrator" service (the host's haptic file
     * gets those requests). Without it a ringtone preview in Settings never starts the speaker on the S25 (2026-11-23: the
     * Actuator's IO is never started, nor the Speaker's after it; with this argument the same previews play), so the sound
     * is worth more than what this costs: no Core Haptics and no UI or keyboard taps (iOS says its haptics are not
     * supported; Settings shows "Sounds", not "Sounds & Haptics"). A dev build turns the device back on with two lines
     * of dev-args.txt, `--set` and `boot-args-add=` (a later --set of the same key replaces this one; to keep other
     * boot arguments write them all after the `=` and leave this one out).
     */
    // TEST BUILD for #976 (Adreno 810 glyphs): Turnip without GMEM (TU_DEBUG=sysmem,nocb through the Metal plug-in's sheng-tu-debug=)
    static final String ACTUATOR_OFF = "boot-args-add=oneios-actuator=0 sheng-tu-debug=sysmem,nocb";

    /** A --set key: lower case, digits, dashes; its value has no space and no NUL. */
    private static final Pattern SET = Pattern.compile("[a-z][a-z0-9-]*=[^\\s\\u0000]+");

    /**
     * xnuhost's argument list (argv[0] first): session ABI 1, the overlay mode (the host bridges an app's sandbox can
     * have, nothing that needs root: sound through liboneiosaudio.so beside the engine, the battery level, and the
     * brightness and vibration iOS asks for as files in the session folder), the image set, the Data store, the
     * session folder, the guest's RAM, the display in a shared memfd, no evdev reader (the touches come through
     * input.sock), and Wi-Fi as a made-up access point with user-mode NAT behind it (wifi=user: no root, no tap; the
     * host's nameservers come in @extraSets as wifi-dns=, HostedNet), and the guest without its Actuator audio device
     * (ACTUATOR_OFF). Never --runtime: that names a folder whose xnuhost.conf may carry the identity of the phone the
     * PC staged; this mode makes none. @extraSets: more "key=value" settings.
     */
    static List<String> command(String engine, File image, File data, File session, int ramMiB, List<String> extraSets) {
        if (engine == null || engine.isEmpty()) {
            throw new IllegalArgumentException("no engine");
        }
        List<String> a = new ArrayList<>();
        a.add(engine);
        a.add("--session-abi");
        a.add("1");
        a.add("--mode");
        a.add(MODE);
        a.add("--image");
        a.add(image.getPath());
        a.add("--data");
        a.add(data.getPath());
        a.add("--session");
        a.add(session.getPath());
        a.add("--ram");
        a.add(HostedPrefs.clampRam(ramMiB) + "M");
        a.add("--display");
        a.add("shm");
        a.add("--no-input");
        a.add("--set");
        a.add("input-socket=1");
        a.add("--set");
        a.add("wifi=user");
        a.add("--set");
        a.add(ACTUATOR_OFF);
        if (extraSets != null) {
            for (String s : extraSets) {
                if (!SET.matcher(s).matches() || s.startsWith("runtime=")) {
                    throw new IllegalArgumentException("bad setting: " + s);
                }
                a.add("--set");
                a.add(s);
            }
        }
        return a;
    }

    /**
     * The environment of xnuhost: the app's own (what the test app's ProcessBuilder passed, and what ran), without the
     * ONEIOS_* names xnuhost reads as options (ONEIOS_RUNTIME would pull in a runtime folder's conf), and without
     * ASOFT_LIFE_FD, which only the spawn sets (render.c's life line). K=V strings.
     */
    static String[] environment(Map<String, String> base) {
        List<String> e = new ArrayList<>();
        for (Map.Entry<String, String> kv : base.entrySet()) {
            if (!kv.getKey().startsWith("ONEIOS_") && !kv.getKey().startsWith("XNUHOST_") && !kv.getKey().equals(LIFE_FD)) {
                e.add(kv.getKey() + "=" + kv.getValue());
            }
        }
        return e.toArray(new String[0]);
    }

    /** The environment variable of the life line (render.c, Render.spawnLifeLine: the contract is written there). */
    static final String LIFE_FD = "ASOFT_LIFE_FD";

    // -- the engine

    /**
     * Why @engine is not the engine runtime.json records (null: it is): missing, another size, another SHA-256. The size
     * is told first (cheap); the hash reads 12 MB.
     */
    static String engineProblem(File engine, String runtimeJson) {
        Object root = MiniJson.parse(runtimeJson);
        Object e = root instanceof Map ? ((Map<?, ?>) root).get("engine") : null;
        if (!(e instanceof Map)) {
            return "assets/hosted/runtime.json does not describe the engine";
        }
        Map<?, ?> m = (Map<?, ?>) e;
        double size = MiniJson.num(m, "size", -1);
        String sha = MiniJson.str(m, "sha256");
        if (!engine.isFile()) {
            return "The engine (" + engine.getName() + ") is not in this build";
        }
        if (size >= 0 && engine.length() != (long) size) {
            return "The engine is " + engine.length() + " bytes, runtime.json records " + (long) size;
        }
        if (!sha.isEmpty()) {
            String got = sha256(engine);
            if (got == null) {
                return "The engine could not be read";
            }
            if (!got.equalsIgnoreCase(sha)) {
                return "The engine's SHA-256 is " + got.substring(0, 8) + ", runtime.json records " + sha.substring(0, 8);
            }
        }
        return helperProblem(engine, runtimeJson);
    }

    /** The helper's file beside the engine (the native library folder). */
    static File audioHelperFile(File engine) {
        return new File(engine.getAbsoluteFile().getParentFile(), AUDIO_HELPER);
    }

    private static Map<?, ?> helperEntry(String runtimeJson) {
        Object root = MiniJson.parse(runtimeJson);
        Object h = root instanceof Map ? ((Map<?, ?>) root).get("audio_helper") : null;
        return h instanceof Map ? (Map<?, ?>) h : null;
    }

    /**
     * Why the audio helper beside @engine is not the one runtime.json records (null: it is, or this build has none: iOS 27
     * then runs without sound, audioNote says so). Another file under that name would be started by xnuhost with the app's
     * rights, so a helper that is there must be the recorded one: runtime.json without an entry for it, or with no hash, is a
     * refusal too (a check that passes when there is nothing to check against checks nothing).
     */
    static String helperProblem(File engine, String runtimeJson) {
        File helper = audioHelperFile(engine);
        if (!helper.isFile()) {
            return null;
        }
        Map<?, ?> m = helperEntry(runtimeJson);
        if (m == null) {
            return "The audio helper (" + AUDIO_HELPER + ") is in this build but runtime.json records none";
        }
        double size = MiniJson.num(m, "size", -1);
        String sha = MiniJson.str(m, "sha256");
        if (sha.isEmpty()) {
            return "runtime.json records no SHA-256 for the audio helper (" + AUDIO_HELPER + ")";
        }
        if (size >= 0 && helper.length() != (long) size) {
            return "The audio helper is " + helper.length() + " bytes, runtime.json records " + (long) size;
        }
        String got = sha256(helper);
        if (got == null) {
            return "The audio helper could not be read";
        }
        if (!got.equalsIgnoreCase(sha)) {
            return "The audio helper's SHA-256 is " + got.substring(0, 8) + ", runtime.json records " + sha.substring(0, 8);
        }
        return null;
    }

    /** One line for the log of a start: whether the sound helper is in this build (and which one). */
    static String audioNote(File engine, String runtimeJson) {
        File helper = audioHelperFile(engine);
        if (!helper.isFile()) {
            return "no audio helper (" + AUDIO_HELPER + ") in this build: iOS 27 has no sound";
        }
        String got = sha256(helper);
        return "audio helper " + AUDIO_HELPER + " " + helper.length() + " bytes"
                + (got == null ? "" : ", SHA-256 " + got.substring(0, 8))
                + (helperEntry(runtimeJson) == null ? " (runtime.json records none)" : "");
    }

    static String sha256(File f) {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) > 0) {
                d.update(b, 0, n);
            }
            StringBuilder s = new StringBuilder();
            for (byte x : d.digest()) {
                s.append(String.format(Locale.ROOT, "%02x", x));
            }
            return s.toString();
        } catch (IOException | java.security.NoSuchAlgorithmException e) {
            return null;
        }
    }

    // -- which process is xnuhost

    /** The phone's side of finding and ending a process (the JVM tests pass a fake). */
    interface Proc {
        /** /proc/pid/cmdline with the NULs as they are; "" when the process is not there or not readable. */
        String cmdline(int pid);

        /** The process exists and is not a zombie. */
        boolean alive(int pid);

        void term(int pid);

        void kill(int pid);

        long now();

        void sleep(long ms) throws InterruptedException;
    }

    /**
     * The command line (NUL separated) of an xnuhost of this mode: its own file, ABI 1, overlay (bench too: the K0 and K1
     * builds started it that way, and a run of one of them may still be there after an update).
     */
    static boolean ownCmdline(String cmdline) {
        if (cmdline == null) {
            return false;
        }
        String[] a = cmdline.split("\0", -1);
        if (a.length < 5 || !(a[0].equals(ENGINE) || a[0].endsWith("/" + ENGINE))) {
            return false;
        }
        return a[1].equals("--session-abi") && a[2].equals("1") && a[3].equals("--mode") && (a[4].equals(MODE) || a[4].equals("bench"));
    }

    /** The pid in session/xnuhost.pid ("123\n"); 0 when there is none or it is not a pid. */
    static int pidFile(File session) {
        try {
            byte[] b = Files.readAllBytes(new File(session, "xnuhost.pid").toPath());
            if (b.length > 16) {
                return 0;
            }
            int pid = Integer.parseInt(new String(b, StandardCharsets.US_ASCII).trim());
            return pid > 1 ? pid : 0;
        } catch (IOException | NumberFormatException e) {
            return 0;
        }
    }

    /** The pid of the xnuhost that runs: the pid file's, when that process is alive and has xnuhost's own command line; else 0. */
    static int livePid(File session, Proc p) {
        int pid = pidFile(session);
        if (pid == 0 || !p.alive(pid) || !ownCmdline(p.cmdline(pid))) {
            return 0;
        }
        return pid;
    }

    /**
     * Stops the xnuhost in @session: TERM, up to @graceMs for it to go (it ends its tasks, syncs the Data store and exits
     * 0), then KILL. Only the pid the pid file names and only while that process has xnuhost's own command line: a stale
     * pid file, or a pid that another program has now, is never signalled. The line says what happened.
     */
    static String stop(File session, Proc p, long graceMs) {
        int pid = livePid(session, p);
        if (pid == 0) {
            return "no xnuhost runs (pid file " + pidFile(session) + ")";
        }
        long t0 = p.now();
        p.term(pid);
        try {
            while (p.alive(pid) && p.now() - t0 < graceMs) {
                p.sleep(200);
            }
            if (!p.alive(pid)) {
                return "xnuhost " + pid + " ended " + (p.now() - t0) + " ms after TERM";
            }
            if (!ownCmdline(p.cmdline(pid))) {
                return "xnuhost " + pid + " is gone (the pid is another process now), no KILL";
            }
            p.kill(pid);
            long k0 = p.now();
            while (p.alive(pid) && p.now() - k0 < 5_000) {
                p.sleep(100);
            }
            return p.alive(pid) ? "xnuhost " + pid + " did not end after KILL"
                    : "xnuhost " + pid + " did not end in " + graceMs / 1000 + " s: KILL";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "interrupted while xnuhost " + pid + " ended";
        }
    }

    /** The state letter of /proc/pid/stat ("123 (name) S ..."): '?' when it cannot be told. */
    static char stateOf(String stat) {
        if (stat == null) {
            return '?';
        }
        int close = stat.lastIndexOf(')');
        return close >= 0 && close + 2 < stat.length() ? stat.charAt(close + 2) : '?';
    }

    // -- how a run ended

    /** @rawStatus: the wait status (Render.endStatus), -1 when unknown. */
    static String exitText(int rawStatus) {
        return exitText(rawStatus, null);
    }

    /** The signal of a wait status (0: it exited). */
    static int signalOf(int rawStatus) {
        return rawStatus < 0 ? 0 : rawStatus & 0x7f;
    }

    /**
     * As {@link #exitText(int)}; @killDetail (HostedPhantom.killText, starting with "; ") replaces the bare "(KILL: Android or
     * the app)" after a SIGKILL that nobody here asked for.
     */
    static String exitText(int rawStatus, String killDetail) {
        if (rawStatus < 0) {
            return "xnuhost ended (how is not known)";
        }
        int sig = rawStatus & 0x7f;
        if (sig == 9 && killDetail != null) {
            return "xnuhost was ended by signal 9 (KILL)" + killDetail;
        }
        if (sig != 0) {
            return "xnuhost was ended by signal " + sig + (sig == 9 ? " (KILL: Android or the app)" : "");
        }
        int code = (rawStatus >> 8) & 0xff;
        switch (code) {
            case 0:
                return "iOS 27 shut down";
            case 2:
                return "xnuhost did not start (exit 2: bad arguments, a failed setup, or the Data store is in use)";
            case 3:
                return "iOS 27 asked for a restart and xnuhost could not give it (exit 3)";
            case 4:
                return "the iOS 27 kernel panicked (exit 4)";
            case 5:
                return "xnuhost itself faulted (exit 5)";
            default:
                return "xnuhost exited with code " + code;
        }
    }

    /**
     * The run's exit 2 was the engine's refusal to start beside a live xnuhost ("data: ... is in use by another xnuhost (pid N):
     * not started"): @lastLine is the last line xnuhost wrote. Any other exit 2 (bad arguments, a failed setup) is not this.
     */
    static boolean inUseByAnother(int rawStatus, String lastLine) {
        return rawStatus >= 0 && (rawStatus & 0x7f) == 0 && ((rawStatus >> 8) & 0xff) == 2 && lastLine != null
                && lastLine.contains(HostedLeftover.IN_USE_MARK);
    }

    /** The last line of @text that is not empty (xnuhost's log tail); "" when there is none. */
    static String lastLine(String text) {
        if (text == null) {
            return "";
        }
        String[] l = text.split("\r?\n");
        for (int i = l.length - 1; i >= 0; i--) {
            if (!l[i].trim().isEmpty()) {
                return l[i].trim();
            }
        }
        return "";
    }

    // -- what the GPU does: xnuhost says it once, before iOS boots (main.c, gpu3d_kgsl.c)

    private static final String GPU_ON = "gpu: drm2kgsl on ", GPU_OFF = "gpu: 2D only: ";

    /** The most of xnuhost.log that is read for its GPU line: the line comes before the guest's first instruction. */
    static final int GPU_HEAD_BYTES = 256 * 1024;

    /**
     * The app log's line about the GPU from the start of xnuhost's log @head: "gpu: 3D on the phone's GPU (drm2kgsl on
     * /dev/kgsl-3d0: chip 0x44010000, …)" when iOS draws on the Adreno, "gpu: 2D only, iOS draws on the CPU: WHY" when the
     * engine could not open the 3D half; null when the log has neither line (no pool, or not yet written). Without root this
     * line is the one way to see it: KGSL's sysfs nodes are closed to the shell and to apps.
     */
    static String gpuNote(String head) {
        if (head == null) {
            return null;
        }
        for (String line : head.split("\n")) {
            int on = line.indexOf(GPU_ON), off = line.indexOf(GPU_OFF);
            if (on >= 0) {
                return "gpu: 3D on the phone's GPU (" + line.substring(on + "gpu: ".length()).trim() + ")";
            }
            if (off >= 0) {
                return "gpu: 2D only, iOS draws on the CPU: " + line.substring(off + GPU_OFF.length()).trim();
            }
        }
        return null;
    }

    /** {@link #gpuNote} of the first {@link #GPU_HEAD_BYTES} of @log; null when it cannot be read or says nothing. */
    static String gpuNote(File log) {
        try (InputStream in = new FileInputStream(log)) {
            byte[] b = new byte[GPU_HEAD_BYTES];
            int n = 0, r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) {
                n += r;
            }
            return gpuNote(new String(b, 0, n, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
    }

    /** A run's exit is a normal end: iOS shut down or the app asked for the stop. */
    static boolean cleanExit(int rawStatus) {
        return rawStatus >= 0 && (rawStatus & 0x7f) == 0 && ((rawStatus >> 8) & 0xff) == 0;
    }

    // -- before a start

    /**
     * What a run before left in the session folder that would mislead this one: the "ready" marker (a first frame is not on
     * screen yet), a return request, the guest's display power, and the overlay's files for the phone's hardware (the last
     * brightness would be put on the screen until xnuhost publishes a new one, and a last vibration acted on again).
     */
    static final String[] STALE_SESSION_FILES = {"ready", "return.request", "display-power", "display-power.tmp", "brightness",
            "brightness.tmp", "haptic", "haptic.tmp"};

    /** A run that ended within this long of its start is a failed start: its log is not worth the one before it. */
    static final long SHORT_RUN_MS = 10_000;
    static final String LOG_PREV2 = "xnuhost.prev2.log";

    /**
     * Whether the log before the last one is kept as well (xnuhost.prev2.log) when this start rotates the logs: the run whose log is
     * xnuhost.log ended within SHORT_RUN_MS of its start (@lastRunMs; 0 stands for a run whose end was not seen, -1 for none known),
     * or was cut (@runMarker: its run marker is still there, HostedPrefs.runStartedAt). A start that fails at once would
     * otherwise push the log of the run that mattered out after one more try.
     */
    static boolean keepExtraGeneration(boolean runMarker, long lastRunMs) {
        return runMarker || (lastRunMs >= 0 && lastRunMs <= SHORT_RUN_MS);
    }

    /** As {@link #prepare(File, boolean)} with no extra generation. */
    static void prepare(File root) throws IOException {
        prepare(root, false);
    }

    /**
     * The folders, and what a run before left that would mislead this one (STALE_SESSION_FILES), and the last log kept as
     * xnuhost.prev.log (and, with @keepExtra, the prev log before it as xnuhost.prev2.log: keepExtraGeneration). Called only
     * when the start really goes ahead: a refused start, or one that waits for a leftover to end, leaves every log where it is.
     */
    static void prepare(File root, boolean keepExtra) throws IOException {
        File[] dirs = {image(root), data(root), session(root), out(root)};
        for (File d : dirs) {
            if (!d.isDirectory() && !d.mkdirs()) {
                throw new IOException("cannot make " + d.getPath());
            }
        }
        for (String stale : STALE_SESSION_FILES) {
            Files.deleteIfExists(new File(session(root), stale).toPath());
        }
        File log = new File(out(root), LOG);
        if (log.isFile()) {
            File prev = new File(out(root), LOG_PREV);
            if (keepExtra && prev.isFile()) {
                File prev2 = new File(out(root), LOG_PREV2);
                Files.deleteIfExists(prev2.toPath());
                if (!prev.renameTo(prev2)) {
                    prev.delete();
                }
            }
            Files.deleteIfExists(prev.toPath());
            if (!log.renameTo(prev)) {
                // keep going: the log is truncated by the new run
                log.delete();
            }
        }
    }
}
