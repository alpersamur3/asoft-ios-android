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
import java.util.Arrays;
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
        return root(c, HostedSystem.IOS27);
    }

    /** The folder of @s's set, store, session and log (files/hosted27 for iOS 27, files/hostedmac for macOS). */
    static File root(Context c, HostedSystem s) {
        return new File(c.getFilesDir(), s.id);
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
    static final String ACTUATOR_OFF = "boot-args-add=oneios-actuator=0";

    /**
     * A guest boot word for iOS 27's Metal plug-in (add-on 02618b1d and later): no read-ahead of its caches at boot. With the
     * read-ahead the first frame came at 59-60 s on the S25, without it at 48 s (2026-12-14). It joins ACTUATOR_OFF in the one
     * boot-args-add; a plug-in from before does not read the word.
     */
    static final String WARM_OFF = "asoft-warm=0";

    /**
     * visionOS's guest boot word for a head pose that follows input.sock's XHP1 messages (HostedHeadPose; the engine's side takes
     * them). It is a setting of its own that HostedService joins with the other boot-args-add settings (joinBootArgsAdd), so a
     * boot-args-add of dev-args.txt is added to it and does not replace it, and a `boot-args=` there does not take it away either.
     */
    static final String HEADPOSE_LIVE = "boot-args-add=asoft-headpose-live=1";

    /**
     * visionOS's guest boot word for the phone's camera in place of its living room (VisionCameraMode): its Metal plug-in (from
     * asoft/vision-metal-cam on; one from before does not read the word) leaves the room out and keeps the frame's alpha.
     */
    static final String CAMERA_ROOM = "boot-args-add=asoft-cam=1";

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
        return command(engine, image, data, session, ramMiB, extraSets, null, false);
    }

    /** One guest boot word as localeWords (and zoneLinkWord) makes it, and what each may hold. */
    private static final Pattern GUEST_WORD = Pattern.compile("(asoft_(tz|region|clock)|asoft-timezone)=[A-Za-z0-9_+/-]+");

    /**
     * The phone's time zone, region and clock as the guest's boot words (the names iOS 16 and 26 get, GuestImage.withLocale):
     * "asoft_tz=Europe/Istanbul asoft_region=TR asoft_clock=24". The zone is left out unless it is a plain zoneinfo name (no
     * dot, no leading or trailing slash, no empty segment, at most 63 characters; Android's "GMT+05:30" has a colon and
     * goes), so the guest then sets nothing; "" when no word is valid.
     */
    static String localeWords(String tz, String region, boolean clock24) {
        boolean ok = tz != null && tz.length() <= 63 && tz.matches("[A-Za-z0-9_+][A-Za-z0-9_+/-]*") && !tz.contains("..")
                && !tz.endsWith("/") && !tz.contains("//");
        return GuestImage.withLocale("", ok ? tz : null, region, clock24).trim();
    }

    /**
     * @words (localeWords) with the zone as the kernel's own word too, asoft-timezone=ID (kernel patch 0160 links the Data volume's
     * localtime to it at every boot). For the Duo: nothing in iOS there reads asoft_tz, and its clock showed US Pacific time.
     */
    static String withZoneLink(String words, String zoneId) {
        String set = watchZoneSet(zoneId);
        return set == null ? words : (words + " " + set.substring("boot-args-add=".length())).trim();
    }

    /**
     * command() with @guestWords (localeWords) added to the guest's boot arguments: they join ACTUATOR_OFF in the one
     * boot-args-add the engine takes (a space apart; xnuhost appends it to the kernel's arguments). A word that is not one of
     * those three is refused; "" or null adds nothing. This is iOS 27's command: WARM_OFF is in it too.
     */
    static List<String> command(String engine, File image, File data, File session, int ramMiB, List<String> extraSets,
            String guestWords) {
        return command(engine, image, data, session, ramMiB, extraSets, guestWords, "");
    }

    /** A boot word of the kernel kit (HostedBootWords): name=value, as setup/hosted27.json's plan checks it. */
    private static final Pattern KIT_WORD = Pattern.compile("[a-z][a-z0-9_-]*=[A-Za-z0-9]{1,16}(:[0-9]{1,5})?");

    /**
     * iOS 27's command with @kitWords too (HostedBootWords.forSet: the words of the kernel kit and Metal add-on the set has; "" or
     * null: none). They go after WARM_OFF and before the locale words, in the same boot-args-add. The guest-word whitelist does
     * not take them, they are the plan's and are checked on their own.
     */
    static List<String> command(String engine, File image, File data, File session, int ramMiB, List<String> extraSets,
            String guestWords, String kitWords) {
        return command(engine, image, data, session, ramMiB, extraSets, guestWords, kitWords, "");
    }

    /**
     * iOS 27's command with the Metal plug-in's cache cap too (@capWord: RamCaps.shaderWord, "asoft-shcache-cap=64"; "" or null: none).
     * It goes after the kit's words, before the locale words, in the same boot-args-add.
     */
    static List<String> command(String engine, File image, File data, File session, int ramMiB, List<String> extraSets,
            String guestWords, String kitWords, String capWord) {
        return command(engine, image, data, session, ramMiB, extraSets, guestWords, true, kit(kitWords), cap(capWord));
    }

    /** @kitWords, each checked as a plan's word (name=value); "" for none. */
    private static String kit(String kitWords) {
        String kit = kitWords == null ? "" : kitWords.trim();
        if (!kit.isEmpty()) {
            for (String w : kit.split(" ")) {
                if (!KIT_WORD.matcher(w).matches()) {
                    throw new IllegalArgumentException("bad kit boot word: " + w);
                }
            }
        }
        return kit;
    }

    /**
     * watchOS's and iOS 16's kernel kit words (HostedBootWords.forSet), one "boot-args-add=WORD" setting each: they join the start's
     * other ones (joinBootArgsAdd). None for "" or null.
     */
    static List<String> kitSets(String kitWords) {
        List<String> a = new ArrayList<>();
        String kit = kit(kitWords);
        if (!kit.isEmpty()) {
            for (String w : kit.split(" ")) {
                a.add("boot-args-add=" + w);
            }
        }
        return a;
    }

    /** The two boot words that raise iOS's backboardd idle GPU memory pool (defaults 96 and 48 MiB), and the guest RAM they start at. */
    static final String BB_IDLE_WORD = "oneios-bb-idle-max-mib";
    static final String BB_CACHE_WORD = "oneios-bb-bo-cache-mb";
    static final int BB_POOL_MIN_MIB = 4096;

    /**
     * The boot words "oneios-bb-idle-max-mib=320 oneios-bb-bo-cache-mb=128" for @sys with @guestMiB of RAM, "" when none are given:
     * only iOS 27 and the Duo, only from 4096 MiB (measured as a gain on a 4 GiB guest; below it, or with an unknown size (0 or less), the
     * defaults stay). A word that is among @present (any argument or word list, e.g. dev-args.txt lines) is the user's choice: it
     * is not given twice and the other one is still added alone.
     */
    static String bbPoolWords(HostedSystem sys, int guestMiB, List<String> present) {
        if (sys == null || !sys.full() || guestMiB < BB_POOL_MIN_MIB) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (String w : new String[]{BB_IDLE_WORD + "=320", BB_CACHE_WORD + "=128"}) {
            String name = w.substring(0, w.indexOf('=') + 1);
            boolean given = false;
            if (present != null) {
                for (String a : present) {
                    given |= a != null && a.contains(name);
                }
            }
            if (!given) {
                out.append(out.length() == 0 ? "" : " ").append(w);
            }
        }
        return out.toString();
    }

    /** @capWord checked as a plan's word (name=value), "" for none. */
    private static String cap(String capWord) {
        String c = capWord == null ? "" : capWord.trim();
        if (!c.isEmpty() && !KIT_WORD.matcher(c).matches()) {
            throw new IllegalArgumentException("bad cap boot word: " + c);
        }
        return c;
    }

    /**
     * macOS's command: command() with @guestWords (localeWords) in the one boot-args-add, as iOS 27's, but without WARM_OFF
     * (macOS's Metal plug-in is another one). The macOS kernel (OneiOS 0103, kit cmb15 and later) sets /etc/localtime from
     * asoft_tz before launchd starts; asoft_region and asoft_clock it does not read. Without them a rootless Mac kept the
     * seed's US/Pacific (2026-12-14: 11 hours off in Istanbul).
     */
    static List<String> macCommand(String engine, File image, File data, File session, int ramMiB, List<String> extraSets,
            String guestWords) {
        return macCommand(engine, image, data, session, ramMiB, extraSets, guestWords, "");
    }

    /** macOS's command with the Metal plug-in's cache cap (RamCaps.shaderWord) after ACTUATOR_OFF, before the locale words. */
    static List<String> macCommand(String engine, File image, File data, File session, int ramMiB, List<String> extraSets,
            String guestWords, String capWord) {
        return macCommand(engine, image, data, session, ramMiB, extraSets, guestWords, "", capWord);
    }

    /** The same with @kitWords (HostedBootWords.forSet; "" or null: none) after ACTUATOR_OFF, before the cap. */
    static List<String> macCommand(String engine, File image, File data, File session, int ramMiB, List<String> extraSets,
            String guestWords, String kitWords, String capWord) {
        return command(engine, image, data, session, ramMiB, extraSets, guestWords, false, kit(kitWords), cap(capWord));
    }

    private static List<String> command(String engine, File image, File data, File session, int ramMiB, List<String> extraSets,
            String guestWords, boolean ios27) {
        return command(engine, image, data, session, ramMiB, extraSets, guestWords, ios27, "", "");
    }

    private static List<String> command(String engine, File image, File data, File session, int ramMiB, List<String> extraSets,
            String guestWords, boolean ios27, String kitWords, String capWord) {
        String add = ios27 ? ACTUATOR_OFF + " " + WARM_OFF : ACTUATOR_OFF;
        if (!kitWords.isEmpty()) {
            add = add + " " + kitWords;
        }
        if (!capWord.isEmpty()) {
            add = add + " " + capWord;
        }
        if (guestWords != null && !guestWords.trim().isEmpty()) {
            for (String w : guestWords.trim().split(" ")) {
                if (!GUEST_WORD.matcher(w).matches()) {
                    throw new IllegalArgumentException("bad boot word: " + w);
                }
            }
            add = add + " " + guestWords.trim();
        }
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
        a.add(HostedRam.clampEngine(ramMiB) + "M");
        a.add("--display");
        a.add("shm");
        a.add("--no-input");
        a.add("--set");
        a.add("input-socket=1");
        a.add("--set");
        a.add("wifi=user");
        a.add("--set");
        a.add(add);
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

    /** watchOS's guest: 4 vCPUs in the layout of the PC runs that boot it (clusters EEPPPP, the first four count). */
    static final String WATCH_CPUS = "cpus=4", WATCH_CLUSTERS = "clusters=EEPPPP", WATCH_BASEBAND = "baseband=off";
    /** The Metal add-on next to the kernel: its presence in the set is what turns the guest's 3D path on (watchSets). */
    static final String WATCH_ADDON = "kernel.kc.gpuaddon";

    /** visionOS's guest: 8 vCPUs, the engine's own count (the watch's 4 had two efficiency ones and the frames came late). */
    static final String VISION_CPUS = "cpus=8", VISION_CLUSTERS = "clusters=EEPPPPPP";
    /**
     * visionOS's guest boot words, what its runs on the S25 used (2026-12-22): no Actuator audio device, the synthetic rooms
     * (kernel patch 0175), RealityEnvironment's failed opens printed, occlusion culling on the CPU's choice, the plug-in's idle GPU
     * pool held small (96 MiB and 48 MiB of buffer cache, what the phone ran with), 16 KiB VM pages (patch 0182), and no pointer device (asoft-hid-pointer=0: with one, visionOS made its windows follow
     * the wearer; the newest kernels have it off by themselves). A dev-args.txt word of the same name replaces one (joinBootArgsAdd).
     */
    static final String VISION_WORDS = "oneios-actuator=0 asoft-rooms=1 oneios-sysfail=RealityEnvironment oneios-sysfail-enoent=1 "
            + "asoft-occl=2 oneios-bb-idle-max-mib=96 oneios-bb-bo-cache-mb=48 asoft-vm-16k=1 asoft-hid-pointer=0";

    /** visionOS's "key=value" settings: its CPUs and boot words, and gpu=2d as watchSets says (which the gate keeps from happening). */
    static List<String> visionSets(File image, boolean cpuDraw) {
        List<String> sets = new ArrayList<>();
        sets.add(VISION_CPUS);
        sets.add(VISION_CLUSTERS);
        sets.add(WATCH_BASEBAND);
        if (cpuDraw || !new File(image, WATCH_ADDON).isFile()) {
            sets.add(GPU_2D);
        }
        for (String w : VISION_WORDS.split(" ")) {
            sets.add("boot-args-add=" + w);
        }
        return sets;
    }

    /**
     * The "key=value" settings watchOS's start adds, which the set's xnuhost.conf cannot carry (the engine reads clusters, baseband
     * and cpus from the command line only): the PC runs' cpus, clusters and baseband, and gpu=2d while the set has no Metal add-on,
     * so that the first run is a 2D baseline whatever the phone's GPU offers; with the add-on there (put-watch-set.sh addon-in)
     * gpu stays at auto: xnuhost opens the phone's KGSL (drm2kgsl) and the guest is offered 3D.
     */
    static List<String> watchSets(File image) {
        return watchSets(image, false);
    }

    /**
     * As above; with @cpuDraw (HostedGate.Verdict.cpuDraw: the phone's GPU cannot be used) gpu=2d is set whether or not the set has
     * the add-on, so that a set that carries the Metal add-on is not offered 3D on a phone that cannot use it. gpu=2d is set once.
     */
    static List<String> watchSets(File image, boolean cpuDraw) {
        List<String> sets = new ArrayList<>();
        sets.add(WATCH_CPUS);
        sets.add(WATCH_CLUSTERS);
        sets.add(WATCH_BASEBAND);
        if (cpuDraw || !new File(image, WATCH_ADDON).isFile()) {
            sets.add(GPU_2D);
        }
        // the one engine's pressure bridge (it asks the guest to give RAM back) stays at its default, on, as for iOS 27: the kernels with
        // asoft hosted 0171/0173 (the balloon) answer it; one without them never asks and the bridge does nothing
        return sets;
    }

    /**
     * @cmd with its "--set boot-args-add=..." settings joined into one (watchOS only: its start adds asoft-timezone, a dev-args.txt
     * line may add more, and the engine keeps just the last of a repeated key). The values are joined with a space, in the order
     * they came; the one setting stands where the first was. Nothing else in the list moves; a list with none or one is as it was.
     */
    static List<String> joinBootArgsAdd(List<String> cmd) {
        final String key = "boot-args-add=";
        int first = -1;
        // by the word's name: a later word of a name takes the place of the earlier one (the kernel reads the first it finds, so
        // both on the line would leave dev-args.txt's without effect)
        java.util.Map<String, String> words = new java.util.LinkedHashMap<>();
        int count = 0;
        List<String> out = new ArrayList<>();
        for (int i = 0; i < cmd.size(); i++) {
            if (cmd.get(i).equals("--set") && i + 1 < cmd.size() && cmd.get(i + 1).startsWith(key)) {
                if (first < 0) {
                    first = out.size();
                }
                count++;
                for (String w : cmd.get(i + 1).substring(key.length()).split(" ")) {
                    if (!w.isEmpty()) {
                        int eq = w.indexOf('=');
                        words.put(eq < 0 ? w : w.substring(0, eq), w);
                    }
                }
                i++;
                continue;
            }
            out.add(cmd.get(i));
        }
        if (count < 2) {
            return cmd;
        }
        out.add(first, "--set");
        out.add(first + 1, key + String.join(" ", words.values()));
        return out;
    }

    /** A zone id the kernel's asoft-timezone boot argument takes: parts of letters, digits and _ + -, joined by single slashes. */
    private static final Pattern ZONE_ID = Pattern.compile("[A-Za-z0-9_+-]+(/[A-Za-z0-9_+-]+)*");

    /**
     * The watch's time zone at a start: the phone's (TimeZone.getDefault().getID(), "Europe/Istanbul") as the setting that puts
     * the kernel's boot argument asoft-timezone=ID on its command line (engine key boot-args-add: the watch's set has no other
     * use for it; a dev-args.txt line of the same key replaces this one). The kernel then links the Data volume's localtime to
     * that zone at every boot (kernel patch 0092; a kernel without it ignores the argument). Null when @zoneId is not a plain
     * zone id ("GMT+03:00" is a custom id with a colon, null or empty is none): the watch then keeps the zone its seed has.
     */
    static String watchZoneSet(String zoneId) {
        if (zoneId == null || zoneId.length() > 60 || zoneId.contains("..") || !ZONE_ID.matcher(zoneId).matches()) {
            return null;
        }
        return "boot-args-add=asoft-timezone=" + zoneId;
    }

    /**
     * The boot arguments only a watch start that draws on the phone's GPU adds, one "boot-args-add=WORD" setting each (joined like iOS
     * 16's): asoft-display-ready=1 (kernel patch 0164: the display driver says the guest is ready at the first frame the CPU copied into
     * the boot video, which lifts the app's cover; a Metal run never was ready without it). The rest of the Metal path's words
     * (vgpu-3d=1, droidvm-gpu-metal=1, asoft-memlimit=backboardd:900,*:96) are in the set's conf line, which keeps the engine's default list
     * (setup/phone/watch/xnuhost.conf says why); a CPU drawing start keeps the line as it is.
     */
    static List<String> watchMetalWords() {
        List<String> a = new ArrayList<>();
        a.add("boot-args-add=asoft-display-ready=1");
        return a;
    }

    /**
     * The boot arguments iOS 16's start adds to the set's own (xnuhost.conf boot-args=: the PC runs' list; a conf cannot carry
     * boot-args-add, so they come here), one "boot-args-add=WORD" setting each (a setting's value has no space: joinBootArgsAdd makes
     * the one setting the engine keeps, in this order): the phone's zone (watchZoneSet, when it is a plain zone id), the diagnostic
     * switches of the test set (asoft-exec-log: every exec; asoft-exit-log: how a crashing process died; asoft-brk-text is the
     * engine's own for build 20H392) and the panel's density, in the order of the PC run i10 (q-i10.sh's ADD, then run-pc-b.sh's
     * asoft-display-ppi=458: the engine has no ppi= key).
     */
    static List<String> ios16BootArgsAdd(String zoneId) {
        List<String> a = new ArrayList<>();
        String zone = watchZoneSet(zoneId);
        if (zone != null) {
            a.add(zone);
        }
        a.add("boot-args-add=asoft-exec-log=1");
        a.add("boot-args-add=asoft-exit-log=1");
        a.add("boot-args-add=asoft-display-ppi=458");
        return a;
    }

    /**
     * iOS 7's settings beside its conf: watchSets without the add-on question. Its GL (GLAsoft7 in the set) carries its own GPU driver, so only
     * a phone whose GPU cannot be used (@cpuDraw) gets gpu=2d, and the same GL then draws on the CPU.
     */
    static List<String> ios7Sets(boolean cpuDraw) {
        List<String> sets = new ArrayList<>(Arrays.asList(WATCH_CPUS, WATCH_CLUSTERS, WATCH_BASEBAND));
        if (cpuDraw) {
            sets.add(GPU_2D);
        }
        // the network iOS 27 has without root; wifid speaks to the kernel's driver through the set's own library (shim7/a7_wifi.h)
        sets.add("wifi=user");
        return sets;
    }

    /**
     * The boot arguments iOS 7's start adds to the set's own (its conf's boot-args=), as ios16BootArgsAdd does for iOS 16: the
     * phone's zone (as iOS 7's old data can say it, Zones7), the diagnostic switches of the test set and the density of the iPhone 5s's panel. The engine adds the kernel
     * switches of build 11D257 itself. iosurface_debug=0x14: the kernel's default (0x10) and its bit 2, lookups of a global surface
     * by number: iOS 7's window server finds the app pictures of the app switcher so, and iOS 16's kernel refuses it without the bit. @gpu: the words that publish the GPU's service to the guest (the engine's own for iOS 7 keep it off,
     * and stay out where one is named) and the memory a Vulkan device needs in a small daemon, as iOS 16's Metal start has them.
     */
    static List<String> ios7BootArgsAdd(String zoneId, boolean gpu) {
        List<String> a = new ArrayList<>();
        String zone = watchZoneSet(Zones7.of(zoneId));
        if (zone != null) {
            a.add(zone);
        }
        a.add("boot-args-add=asoft-exec-log=1");
        a.add("boot-args-add=asoft-exit-log=1");
        a.add("boot-args-add=asoft-display-ppi=326");
        a.add("boot-args-add=iosurface_debug=0x14");
        // configd names en0 through IONetworkStack, which wants an entitlement iOS 7's has not (as iOS 16's; the engine adds it there)
        a.add("boot-args-add=oneios-grant=configd:com.apple.networking.ionetworkstack.user-client");
        if (gpu) {
            for (String word : new String[] {"native-source-storage=1", "vgpu-3d=1", "droidvm-gpu-metal=1", "oneios-gpu-metal=1",
                    "asoft-memlimit=backboardd:900,*:96"}) {
                a.add("boot-args-add=" + word);
            }
        }
        return a;
    }

    /**
     * @s's argument list. iOS 27 and macOS: {@link #command(String, File, File, File, int, List)} as it is. watchOS, iOS 16 and iOS 7: the same start
     * (session ABI 1, overlay, image, data, session, RAM, display in a memfd, no evdev reader, the touches over input.sock) with
     * wifi=user, as iOS 27, and without the Actuator boot argument (the PC runs that boot it had none), then watchSets(@image), and
     * @extraSets. The phone's nameservers come in @extraSets (HostedNet). visionOS has its own: visionSets and HEADPOSE_LIVE.
     */
    static List<String> command(HostedSystem s, String engine, File image, File data, File session, int ramMiB, List<String> extraSets) {
        return command(s, engine, image, data, session, ramMiB, extraSets, false);
    }

    /** As above; @cpuDraw is passed to watchSets (watchOS and iOS 16; iOS 27 and macOS get gpu=2d from cpuDrawSets in @extraSets). */
    static List<String> command(HostedSystem s, String engine, File image, File data, File session, int ramMiB, List<String> extraSets,
            boolean cpuDraw) {
        if (!s.own()) {
            return command(engine, image, data, session, ramMiB, extraSets);
        }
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
        a.add(HostedRam.clamp(s, ramMiB) + "M");
        a.add("--display");
        a.add("shm");
        a.add("--no-input");
        a.add("--set");
        a.add("input-socket=1");
        if (!s.ios7()) {             // iOS 7 has it in ios7Sets
            a.add("--set");
            a.add("wifi=user");
        }
        List<String> sets = new ArrayList<>(s.vision() ? visionSets(image, cpuDraw) : s.ios7() ? ios7Sets(cpuDraw) : watchSets(image, cpuDraw));
        if (s.vision()) {
            sets.add(HEADPOSE_LIVE);
        }
        if (extraSets != null) {
            sets.addAll(extraSets);
        }
        for (String x : sets) {
            if (!SET.matcher(x).matches() || x.startsWith("runtime=")) {
                throw new IllegalArgumentException("bad setting: " + x);
            }
            a.add("--set");
            a.add(x);
        }
        return a;
    }

    /**
     * The environment of xnuhost: the app's own (what the test app's ProcessBuilder passed, and what ran), without the
     * ONEIOS_* names xnuhost reads as options (ONEIOS_RUNTIME would pull in a runtime folder's conf), and without
     * ASOFT_LIFE_FD, which only the spawn sets (render.c's life line). K=V strings.
     */
    static String[] environment(Map<String, String> base) {
        return environment(base, -1);
    }

    /**
     * environment() with drm2kgsl's blob cache size (RamCaps.blobCacheMb, MiB; below 1: nothing is added, the engine's 256 stays). A
     * value the app's own environment already carries is left as it is. The variable is read by drm2kgsl inside the engine, not
     * by the engine's settings parser, so the pinned engine's "settings" list (engineKnows) does not apply to it.
     */
    static String[] environment(Map<String, String> base, int blobCacheMb) {
        List<String> e = new ArrayList<>();
        for (Map.Entry<String, String> kv : base.entrySet()) {
            if (!kv.getKey().startsWith("ONEIOS_") && !kv.getKey().startsWith("XNUHOST_") && !kv.getKey().equals(LIFE_FD)) {
                e.add(kv.getKey() + "=" + kv.getValue());
            }
        }
        if (blobCacheMb > 0 && !base.containsKey(RamCaps.BLOB_CACHE_ENV)) {
            e.add(RamCaps.BLOB_CACHE_ENV + "=" + blobCacheMb);
        }
        return e.toArray(new String[0]);
    }

    /**
     * environment(base) with HOME at @home, the app's files folder: the GPU host (libreims) keeps its translated shaders
     * under $HOME/.cache/reims-vgpu-rt, and without a HOME of the app's own every boot translated each shader again
     * (run 17: 1048 translations, none loaded, on two boots).
     */
    static String[] environment(Map<String, String> base, File home) {
        return environment(base, home, -1);
    }

    /** environment(base, @home) with drm2kgsl's blob cache size, as environment(base, @blobCacheMb) gives it. */
    static String[] environment(Map<String, String> base, File home, int blobCacheMb) {
        Map<String, String> m = new java.util.LinkedHashMap<>(base);
        m.put("HOME", home.getPath());
        return environment(m, blobCacheMb);
    }

    /** The environment variable of the life line (render.c, Render.spawnLifeLine: the contract is written there). */
    static final String LIFE_FD = "ASOFT_LIFE_FD";

    // -- the engine

    /**
     * Whether runtime.json's engine says it has @feature: "keyboard" (keyboard=1, a keyboard device for a hardware
     * keyboard's keys) or "mouse" (mouse=1, a pointer device).
     */
    static boolean engineHas(String runtimeJson, String feature) {
        Object root = MiniJson.parse(runtimeJson);
        Object e = root instanceof Map ? ((Map<?, ?>) root).get("engine") : null;
        return e instanceof Map && MiniJson.bool((Map<?, ?>) e, feature);
    }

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

    /**
     * Whether the pinned engine accepts the setting @key (runtime.json, engine.settings: the keys of the settings it reads that an
     * older engine rejects: "depac", "kgsl-import", "asoft-pacing", "asoft-vsync-lock"). An entry without the list is an engine from
     * before them: the app passes none of them, so a start never meets a "bad setting" it could have avoided.
     */
    static boolean engineKnows(String runtimeJson, String key) {
        Object root = MiniJson.parse(runtimeJson);
        Object e = root instanceof Map ? ((Map<?, ?>) root).get("engine") : null;
        Object l = e instanceof Map ? ((Map<?, ?>) e).get("settings") : null;
        if (!(l instanceof List)) {
            return false;
        }
        for (Object o : (List<?>) l) {
            if (key.equals(MiniJson.str(o))) {
                return true;
            }
        }
        return false;
    }

    /** The engine's key and value for CPU drawing (config.c: gpu = auto|3d|2d): no 3D half, no GPU pool. */
    static final String KEY_GPU = "gpu", GPU_2D = "gpu=2d";

    /**
     * The engine's frame rate (config.c: hz, 24..240, taken in place of the panel's rate; the rooted session script passes the same
     * for its ,hz60 word) at 60 Hz.
     */
    static final String HZ_60 = "hz=60";

    /**
     * The --set value of the frame rate: hz=60 for macOS and iOS 27 while 60 Hz is chosen (HostedPrefs.hz60, their default); nothing
     * for the others, whose frame keeps the panel's rate.
     */
    static List<String> frameRateSets(HostedSystem s, boolean hz60) {
        return HostedPrefs.hasFrameRate(s) && hz60 ? java.util.Collections.singletonList(HZ_60) : java.util.Collections.<String>emptyList();
    }

    /**
     * The engine's cpu-pin (main.c, config.c): 2 = vCPU i and the thread of the guest's program it runs both stay on host CPU i. The
     * mode without root has no CPU plan (it needs root), so without this the kernel thread and the program's thread sit on two cores,
     * and every system call and page fault of the guest wakes the other core. While Android gives the app fewer than
     * eight CPUs (its "foreground" cpuset is cpu0-5 on the S25) the engine leaves the vCPUs unpinned on the ones there are.
     */
    static final String CPU_PIN = "cpu-pin=2";

    /** The guest's CPUs (the engine's default, --cpus is not passed). */
    static final int VCPUS = 8;

    /**
     * The --set value that pins macOS's CPUs, in the mode without root. Measured on the S25 Ultra (2026-12-23, one start without, two
     * with, from the same temperature): a hand-over 81 to 89 us without and 14 to 15 us with it, the first frame after 36 s and 22 to
     * 23 s, the Dock after 59 s and 28 s; the hottest CPU sensor is at 102 to 105 C for about 40 s of the start.
     *
     * Only on a phone whose first eight cores are all fast (SlowCores.allFast): a pinned vCPU cannot leave a slow core, and that is
     * not measured. Nothing for the other guests: iOS 27 is measured apart, iOS 16 and watchOS not at all.
     */
    static List<String> cpuPinSets(HostedSystem s, java.util.function.IntUnaryOperator capacityOf) {
        return s == HostedSystem.MACOS && SlowCores.allFast(VCPUS, capacityOf) ? java.util.Collections.singletonList(CPU_PIN)
                : java.util.Collections.<String>emptyList();
    }

    /** The --set values of CPU drawing: gpu=2d only in that mode, and only when the pinned engine lists "gpu" (an older one would refuse the key). */
    static List<String> cpuDrawSets(boolean cpuDraw, String runtimeJson) {
        return cpuDraw && engineKnows(runtimeJson, KEY_GPU) ? java.util.Collections.singletonList(GPU_2D) : java.util.Collections.<String>emptyList();
    }

    // -- drawing through the phone's own Vulkan driver (G1): the engine starts the app's GPU process, which turns the guest's Metal
    // into Vulkan (the reims layer) on whatever driver the phone has (gpuhost.c, main.c)

    /**
     * The GPU process, beside the engine (the native library folder: ELF programs named like libraries, as the audio helper is), and
     * the Metal-to-Vulkan layer it loads, which a release downloads into the app's files folder (HostedVulkanLayer). The engine finds
     * the process there by this name (xh_gpuhost_resolve).
     */
    static final String GPU_HOST = "libasoftgpuhost.so", VULKAN_LAYER = "libreims_vgpu.so";
    /** The engine's key and value for it (config.c: asoft-gpu = kgsl|remote); the engine adds the half-float boot words itself. */
    static final String KEY_ASOFT_GPU = "asoft-gpu", VULKAN_DRAW = "asoft-gpu=remote";
    /** The engine's key that hands the GPU process the layer's path (config.c: asoft-gpu-lib=PATH, the process's --lib). */
    static final String KEY_ASOFT_GPU_LIB = "asoft-gpu-lib";

    /**
     * The build can draw that way: the GPU process beside @engine, the pinned engine lists asoft-gpu and asoft-gpu-lib (an older one
     * would refuse them), runtime.json pins the layer the process loads (HostedVulkanLayer: the start gets it, a release by download),
     * and the pinned GPU add-on carries the guest's half of it and names the kernel that half works with
     * (HostedAddon.carriesVulkanDriver: without either iOS 27 would have no Metal).
     */
    static boolean vulkanCarried(File engine, String runtimeJson) {
        File dir = engine.getAbsoluteFile().getParentFile();
        return dir != null && new File(dir, GPU_HOST).isFile() && engineKnows(runtimeJson, KEY_ASOFT_GPU)
                && engineKnows(runtimeJson, KEY_ASOFT_GPU_LIB) && HostedVulkanLayer.pinned(runtimeJson)
                && runtimeJson != null && HostedAddon.carriesVulkanDriver(HostedAddon.parse(runtimeJson));
    }

    /**
     * The lowest Vulkan the pinned Metal-to-Vulkan layer runs on: runtime.json's "vulkan_layer": {"vulkan_min": "1.1"} (a layer with the
     * Vulkan 1.3 adapter), 1.0 to 1.3; HostedGate.VULKAN_MIN (1.3) when it names none or one that is not that.
     */
    static int vulkanMin(String runtimeJson) {
        Object root = runtimeJson == null ? null : MiniJson.parse(runtimeJson);
        Object layer = root instanceof java.util.Map ? ((java.util.Map<?, ?>) root).get("vulkan_layer") : null;
        String v = layer instanceof java.util.Map ? MiniJson.str((java.util.Map<?, ?>) layer, "vulkan_min") : "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("1\\.([0-3])").matcher(v);
        return m.matches() ? (1 << 22) | (Integer.parseInt(m.group(1)) << 12) : HostedGate.VULKAN_MIN;
    }

    /**
     * The --set values of drawing through the phone's Vulkan driver: asoft-gpu=remote in that mode, and asoft-gpu-lib=@layer (the
     * layer the start got, HostedVulkanLayer) when there is one; each only when the pinned engine knows it.
     */
    static List<String> vulkanDrawSets(boolean vulkanDraw, String runtimeJson, File layer) {
        List<String> out = new ArrayList<>();
        if (vulkanDraw && engineKnows(runtimeJson, KEY_ASOFT_GPU)) {
            out.add(VULKAN_DRAW);
            if (layer != null && engineKnows(runtimeJson, KEY_ASOFT_GPU_LIB)) {
                out.add(KEY_ASOFT_GPU_LIB + "=" + layer.getPath());
            }
        }
        return out;
    }

    private static final String VK_NO_START = "gpu: asoft-gpu=remote: the GPU process could not be started", VK_PID = "gpu-host: pid ",
            VK_REFUSED = " refused the device", VK_DEAD = "gpu-host: the register block is dead (", VK_GONE = "gpu-host: gone (";

    /**
     * What a line of xnuhost's log says when its GPU process failed, in words for the end of the run; null for any other line. The
     * engine's lines: "gpu: asoft-gpu=remote: the GPU process could not be started" (it ends at once), "gpu-host: pid N refused the
     * device (status S): WHY" (the phone's Vulkan driver could not make what the layer needs), "gpu-host: the register block is
     * dead (WHY): ..." and "gpu-host: gone (pid N, exit E | signal S | the wire closed)". After any of them the guest's GPU reads
     * all ones, so the run cannot go on drawing. "gone" is also said when the run ends; the service tells the two apart.
     */
    static String vulkanFailure(String line) {
        if (line == null) {
            return null;
        }
        if (line.contains(VK_NO_START)) {
            return "the GPU process could not be started";
        }
        int i = line.indexOf(VK_PID);
        if (i >= 0 && line.indexOf(VK_REFUSED, i) > 0) {
            int colon = line.indexOf("): ", i);
            String why = colon > 0 ? line.substring(colon + 3).trim() : "";
            return "the phone's Vulkan driver refused the GPU device" + (why.isEmpty() ? "" : ": " + why);
        }
        i = line.indexOf(VK_DEAD);
        if (i >= 0) {
            int end = line.indexOf(')', i + VK_DEAD.length());
            return "the GPU process stopped answering" + (end > 0 ? " (" + line.substring(i + VK_DEAD.length(), end) + ")" : "");
        }
        i = line.indexOf(VK_GONE);
        if (i >= 0) {
            int end = line.lastIndexOf(')');
            String how = end > i ? line.substring(i + VK_GONE.length(), end) : "";
            int comma = how.startsWith("pid ") ? how.indexOf(", ") : -1;
            how = comma > 0 ? how.substring(comma + 2) : how.startsWith("pid ") ? "" : how;
            return "the GPU process ended" + (how.isEmpty() ? "" : " (" + how + ")");
        }
        return null;
    }

    /**
     * Reads a run's log line by line for the first failure of its GPU process. The engine says "stopping: WHY" and then ends the GPU
     * process itself, so a "gone" after that line is the end of the run and no failure: an iOS that panics must not turn the
     * phone's GPU off (issue 1531). A failure said before "stopping" counts, whatever the guest does after it.
     */
    static final class VulkanWatch {
        private boolean stopping;

        /** vulkanFailure's words when @line says the GPU process failed, else null. Every line of the log goes through here, in order. */
        String failure(String line) {
            if (line == null) {
                return null;
            }
            if (line.contains("xnuhost I stopping: ")) {
                stopping = true;
                return null;
            }
            return stopping && line.contains(VK_GONE) ? null : vulkanFailure(line);
        }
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
     * Why the audio helper beside @engine is not the one runtime.json records (null: it is, or this build has none: the guest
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

    /** One line for the log of a start of @s: whether the sound helper is in this build (and which one). */
    static String audioNote(File engine, String runtimeJson, HostedSystem s) {
        File helper = audioHelperFile(engine);
        if (!helper.isFile()) {
            return "no audio helper (" + AUDIO_HELPER + ") in this build: " + s.name + " has no sound";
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

    /** The exit code of a wait status of a process that exited; -1 when it was signalled or the status is not known. */
    static int exitCodeOf(int rawStatus) {
        return rawStatus < 0 || (rawStatus & 0x7f) != 0 ? -1 : (rawStatus >> 8) & 0xff;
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
        return exitText(rawStatus, killDetail, HostedSystem.IOS27.name);
    }

    /** As above, for the system called @name ("iOS 27", "macOS"). */
    static String exitText(int rawStatus, String killDetail, String name) {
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
                return name + " shut down";
            case 2:
                return "xnuhost did not start (exit 2: bad arguments, a failed setup, or the Data store is in use)";
            case 3:
                return name + " asked for a restart and xnuhost could not give it (exit 3)";
            case 4:
                return "the " + name + " kernel panicked (exit 4)";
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

    private static final String GPU_ON = "gpu: drm2kgsl on ", GPU_OFF = "gpu: 2D only: ", GPU_VULKAN = "gpu: asoft-gpu=remote: /arm-io/reims-gpu";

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
            int on = line.indexOf(GPU_ON), off = line.indexOf(GPU_OFF), vk = line.indexOf(GPU_VULKAN);
            if (on >= 0) {
                return "gpu: 3D on the phone's GPU (" + line.substring(on + "gpu: ".length()).trim() + ")";
            }
            if (vk >= 0) {
                return "gpu: 3D on the phone's GPU through its Vulkan driver (" + line.substring(vk + "gpu: ".length()).trim() + ")";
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
