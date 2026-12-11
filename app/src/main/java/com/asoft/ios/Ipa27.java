package com.asoft.ios;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * .ipa files into iOS 27 (the hosted mode without root), from the app: the user picks them, they go into a queue, and iOS
 * installs them itself at its next start. How it works:
 *
 *  - The inbox (files/hosted27/ipa/inbox.img): a disk the engine hands iOS as one more read-only disk. Its first MiB is the
 *    header ("ASOFTIPA", u32 2, u32 JSON length, {"items": [...]}), each queued .ipa lies after it as it was picked, and after
 *    each .ipa the files of that app this phone signed again. The guest's installer (asoft-ipa, a service in the boot add-on,
 *    source in dev/asoft-ipa) unpacks every item into the app's MobileContainerManager container, writes those files over
 *    the unpacked ones and registers the app with LaunchServices, as Apple's installd would.
 *  - Trust: hosted iOS 27's AMFI is stock and runs what the trust list beside the kernel names. Every Mach-O of the app is
 *    signed again on this phone ad hoc (IpaSign, adhoc.py's policy: one SHA-256 directory of ours per slice; a main
 *    executable's get-task-allow off, which AMFI refuses while Developer Mode is off) and its CDHash goes into that list for
 *    every start from then on (an installed app needs it at each launch).
 *  - The kernel's side files: the engine reads <kernel>.gpuaddon and <kernel>.gpuaddon.cdhashes beside the kernel it is
 *    given. The app's own pair (HostedAddon) stays as it is; while any app of an .ipa is queued or installed, a start gets
 *    --set kernel= a link in ipa/k to the set's kernel.kc, with beside it the pinned add-on plus the installer and the pinned
 *    list plus the installer's and the apps' CDHashes. The inbox goes in with the set's disks listed in the engine's own order
 *    (a disk= on the command line replaces the set's whole list): os, systemos, app, the Data store with its seed, the seed.
 *  - Results: the installer's lines ("asoft-ipa: @ ID WORD ...") reach xnuhost.log through the console; the service follows
 *    the log (Follower), shows each step in a notification and on the screen, and keeps the end of each item. An item that
 *    ended is never tried again: installed or failed, it leaves the inbox's header, and the guest keeps a marker by its id as
 *    well. A failed one stays in the list with its reason until the user removes it; picking the file again is a new try.
 *  - Room: the .ipa is copied once (into the inbox), and iOS's Data store grows by the app's unpacked size at the start that
 *    installs it. Both are checked before anything is kept. The inbox goes once nothing in it waits.
 *
 * The rooted mode starts the engine through its own launcher, which this does not reach yet: there the apps are neither
 * installed nor trusted. No Android classes outside the Context-taking entry points: the JVM tests run the rest.
 */
final class Ipa27 {
    private Ipa27() {}

    /**
     * The installer's part of the boot add-on in this build's assets (dev/asoft-ipa: build.sh, then make-addon.py): an
     * NGPUADD2 of three entries (its service file, its enabled marker, the program). Its SHA-256 is pinned here and in the
     * rooted session script (IPA_ADDON_SHA); its program's CDHash goes into the trust list.
     */
    static final String ADDON_ASSET = "hosted/asoft-ipa.addon";
    static final String ADDON_SHA256 = "da3436f1da044aae98c3e33fc2ad2f1106685270243a19c46b78dbd565e54fc3";
    static final String INSTALLER_CDHASH = "9ae55520f1ca49e2365b8ca1f354b19b761a7440";
    static final String INSTALLER_PATH = "oneios/sapd/asoft-ipa";
    /** In the folder: the add-on part and the apps' trust lines, for the rooted mode's session script (it reads both). */
    static final String ROOTED_ADDON = "installer.addon", ROOTED_LIST = "rooted.cdhashes", ROOTED_EVENTS = "rooted.events";

    static final long MiB = 1L << 20;
    static final long HEADER = MiB;
    /** What stays free besides an app's unpacked size: the room watch stops iOS under 1 GB (HostedData). */
    static final long KEEP_FREE = 1_500_000_000L;
    /** What stays free while the files are copied and signed (the files go when it ends). */
    static final long WORK_FREE = 300_000_000L;

    static final String QUEUED = "queued", INSTALLED = "installed", FAILED = "failed";

    /**
     * files/hosted27/run/data/ipa: beside the Data store, in the one folder of the app's that the rooted mode's engine sees
     * too (as /data/data/ipa), and that its return gives back to the app with the store.
     */
    static File dir(File hostedRoot) {
        return new File(HostedRun.data(hostedRoot), "ipa");
    }

    static File inbox(File dir) {
        return new File(dir, "inbox.img");
    }

    // ---- the queue ----

    static final class FileRef {
        final String path;
        final long offset, size;

        FileRef(String path, long offset, long size) {
            this.path = path;
            this.offset = offset;
            this.size = size;
        }
    }

    static final class Item {
        String id = "", name = "", bundle = "", app = "", version = "", file = "";
        long ipaOffset, ipaSize, unpacked, added, ended;
        String state = QUEUED, why = "";
        /** Mach-Os signed again, how many had get-task-allow switched off, and how many system-only entitlements were left
         *  out (IpaSign.systemOnly), for the page's line. */
        int signed, taskAllowOff, systemOff;
        final List<FileRef> files = new ArrayList<>();
        /** "CDHASH app/BUNDLE/PATH" lines for the trust list. */
        final List<String> hashes = new ArrayList<>();

        String json() {
            StringBuilder b = new StringBuilder("{");
            kv(b, "id", id).append(',');
            kv(b, "name", name).append(',');
            kv(b, "bundle", bundle).append(',');
            kv(b, "app", app).append(',');
            kv(b, "version", version).append(',');
            kv(b, "file", file).append(',');
            kv(b, "state", state).append(',');
            kv(b, "why", why).append(',');
            b.append("\"ipaOffset\":").append(ipaOffset).append(",\"ipaSize\":").append(ipaSize)
                    .append(",\"unpacked\":").append(unpacked).append(",\"added\":").append(added)
                    .append(",\"ended\":").append(ended).append(",\"signed\":").append(signed)
                    .append(",\"taskAllowOff\":").append(taskAllowOff).append(",\"systemOff\":").append(systemOff)
                    .append(",\"files\":[");
            for (int i = 0; i < files.size(); i++) {
                FileRef f = files.get(i);
                b.append(i > 0 ? "," : "").append("{");
                kv(b, "path", f.path).append(",\"offset\":").append(f.offset).append(",\"size\":").append(f.size).append('}');
            }
            b.append("],\"hashes\":[");
            for (int i = 0; i < hashes.size(); i++) {
                b.append(i > 0 ? "," : "").append(MiniJson.quote(hashes.get(i)));
            }
            return b.append("]}").toString();
        }

        /** The item as the guest's installer reads it (the inbox header). */
        String inboxJson() {
            StringBuilder b = new StringBuilder("{");
            kv(b, "id", id).append(',');
            kv(b, "name", name).append(',');
            kv(b, "bundle", bundle).append(',');
            kv(b, "app", app).append(',');
            b.append("\"ipa\":{\"offset\":").append(ipaOffset).append(",\"size\":").append(ipaSize).append("},\"files\":[");
            for (int i = 0; i < files.size(); i++) {
                FileRef f = files.get(i);
                b.append(i > 0 ? "," : "").append("{");
                kv(b, "path", f.path).append(",\"offset\":").append(f.offset).append(",\"size\":").append(f.size).append('}');
            }
            return b.append("]}").toString();
        }

        static Item parse(Map<?, ?> m) {
            Item it = new Item();
            it.id = MiniJson.str(m, "id");
            it.name = MiniJson.str(m, "name");
            it.bundle = MiniJson.str(m, "bundle");
            it.app = MiniJson.str(m, "app");
            it.version = MiniJson.str(m, "version");
            it.file = MiniJson.str(m, "file");
            it.state = MiniJson.str(m, "state");
            it.why = MiniJson.str(m, "why");
            it.ipaOffset = (long) MiniJson.num(m, "ipaOffset", 0);
            it.ipaSize = (long) MiniJson.num(m, "ipaSize", 0);
            it.unpacked = (long) MiniJson.num(m, "unpacked", 0);
            it.added = (long) MiniJson.num(m, "added", 0);
            it.ended = (long) MiniJson.num(m, "ended", 0);
            it.signed = (int) MiniJson.num(m, "signed", 0);
            it.taskAllowOff = (int) MiniJson.num(m, "taskAllowOff", 0);
            it.systemOff = (int) MiniJson.num(m, "systemOff", 0);
            Object fl = m.get("files");
            if (fl instanceof List) {
                for (Object o : (List<?>) fl) {
                    if (o instanceof Map) {
                        Map<?, ?> f = (Map<?, ?>) o;
                        it.files.add(new FileRef(MiniJson.str(f, "path"), (long) MiniJson.num(f, "offset", 0), (long) MiniJson.num(f, "size", 0)));
                    }
                }
            }
            Object hl = m.get("hashes");
            if (hl instanceof List) {
                for (Object o : (List<?>) hl) {
                    if (o instanceof String) {
                        it.hashes.add((String) o);
                    }
                }
            }
            return it;
        }
    }

    private static StringBuilder kv(StringBuilder b, String k, String v) {
        return b.append(MiniJson.quote(k)).append(':').append(MiniJson.quote(v == null ? "" : v));
    }

    private static final Object LOCK = new Object();

    static List<Item> load(File dir) {
        synchronized (LOCK) {
            File q = new File(dir, "queue.json");
            List<Item> out = new ArrayList<>();
            if (!q.isFile()) {
                return out;
            }
            try {
                Object root = MiniJson.parse(new String(Files.readAllBytes(q.toPath()), StandardCharsets.UTF_8));
                Object items = root instanceof Map ? ((Map<?, ?>) root).get("items") : null;
                if (items instanceof List) {
                    for (Object o : (List<?>) items) {
                        if (o instanceof Map) {
                            Item it = Item.parse((Map<?, ?>) o);
                            if (!it.id.isEmpty()) {
                                out.add(it);
                            }
                        }
                    }
                }
            } catch (IOException ignored) {
                // an unreadable queue is an empty one
            }
            return out;
        }
    }

    private static void save(File dir, List<Item> items) throws IOException {
        StringBuilder b = new StringBuilder("{\"version\":1,\"items\":[\n");
        for (int i = 0; i < items.size(); i++) {
            b.append(i > 0 ? ",\n" : "").append(items.get(i).json());
        }
        b.append("\n]}\n");
        writeAtomic(new File(dir, "queue.json"), b.toString().getBytes(StandardCharsets.UTF_8));
        writeAtomic(new File(dir, ROOTED_LIST), appLines(items).getBytes(StandardCharsets.UTF_8));
    }

    /** The trust lines of the apps that are queued or installed ("CDHASH app/BUNDLE/PATH"), one a line. */
    static String appLines(List<Item> items) {
        StringBuilder l = new StringBuilder();
        for (Item it : items) {
            if (!FAILED.equals(it.state)) {
                for (String h : it.hashes) {
                    l.append(h).append('\n');
                }
            }
        }
        return l.toString();
    }

    /**
     * Before a rooted start: the add-on part and the apps' trust lines beside the queue, as the session script reads them,
     * and the inbox's header for what waits (an add during the last run left it). Nothing when there are no apps; never an
     * exception (the start goes on without the apps, the reason to @note).
     */
    static void forRooted(File dir, InputStreamSource part, Consumer<String> note) {
        synchronized (ADD) {
            List<Item> items = load(dir);
            if (items.isEmpty()) {
                return;
            }
            try {
                absorbRooted(dir, note);
                items = load(dir);
                keepAddon(dir, part.read());
                writeAtomic(new File(dir, ROOTED_LIST), appLines(items).getBytes(StandardCharsets.UTF_8));
                inboxInUse = false;
                syncInbox(dir, items);
                int waiting = 0;
                for (Item it : items) {
                    waiting += QUEUED.equals(it.state) ? 1 : 0;
                }
                note.accept("ipa: rooted start with " + items.size() + " app(s), " + waiting + " waiting");
            } catch (IOException | RuntimeException e) {
                note.accept("ipa: the rooted start goes without the apps: " + e);
            }
        }
    }

    /** The add-on part of this build (@part: the asset's bytes), checked, and kept in the folder for the rooted mode. */
    static void keepAddon(File dir, byte[] part) throws IOException {
        String got = IpaSign.hex(IpaSign.sha256().digest(part), 32);
        if (!ADDON_SHA256.equals(got)) {
            throw new IOException("this build's installer add-on has SHA-256 " + got + ", not " + ADDON_SHA256);
        }
        File f = new File(dir, ROOTED_ADDON);
        if (!f.isFile() || f.length() != part.length || !java.util.Arrays.equals(Files.readAllBytes(f.toPath()), part)) {
            writeAtomic(f, part);
        }
    }

    private static void writeAtomic(File to, byte[] data) throws IOException {
        File part = new File(to.getPath() + ".part");
        try (FileOutputStream o = new FileOutputStream(part)) {
            o.write(data);
            o.getFD().sync();
        }
        // (a rename over the old file: what Linux's rename does, and on the PC's JVM tests what REPLACE_EXISTING does)
        Files.move(part.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    static boolean anyQueued(List<Item> items) {
        for (Item it : items) {
            if (QUEUED.equals(it.state)) {
                return true;
            }
        }
        return false;
    }

    /** The inbox's header for the queued items (all of the first MiB: the rest zeros). */
    static byte[] header(List<Item> items) throws IOException {
        StringBuilder b = new StringBuilder("{\"items\":[");
        boolean first = true;
        for (Item it : items) {
            if (QUEUED.equals(it.state)) {
                b.append(first ? "" : ",").append(it.inboxJson());
                first = false;
            }
        }
        byte[] json = b.append("]}").toString().getBytes(StandardCharsets.UTF_8);
        if (16 + json.length > HEADER) {
            throw new IOException("too many apps wait at once: install some first (start iOS 27), then add more");
        }
        byte[] h = new byte[(int) HEADER];
        System.arraycopy("ASOFTIPA".getBytes(StandardCharsets.US_ASCII), 0, h, 0, 8);
        putLe32(h, 8, 2);
        putLe32(h, 12, json.length);
        System.arraycopy(json, 0, h, 16, json.length);
        return h;
    }

    private static void putLe32(byte[] b, int o, long v) {
        for (int i = 0; i < 4; i++) {
            b[o + i] = (byte) (v >>> (8 * i));
        }
    }

    /** Writes the header for @items into the inbox, or deletes the inbox when nothing in it waits any more. */
    private static void syncInbox(File dir, List<Item> items) throws IOException {
        File inbox = inbox(dir);
        if (!anyQueued(items)) {
            if (inbox.exists() && !inbox.delete()) {
                throw new IOException("cannot remove " + inbox);
            }
            return;
        }
        if (!inbox.isFile()) {
            return;     // (the caller makes it)
        }
        try (RandomAccessFile f = new RandomAccessFile(inbox, "rw")) {
            f.seek(0);
            f.write(header(items));
            f.getFD().sync();
        }
    }

    // ---- adding an .ipa ----

    interface Progress {
        /** @pct 0-100, or -1 when it has no number. */
        void at(String what, int pct);
    }

    /** What an .ipa holds, read from its Info.plist. */
    static final class AppInfo {
        String app = "", bundle = "", exe = "", name = "", version = "", minOs = "", sdk = "";
        boolean scenes;
    }

    /** The app of the zip @z: Payload/NAME.app and its Info.plist; an IOException in plain words when it is no .ipa. */
    static AppInfo appInfo(IpaZip z) throws IOException {
        AppInfo a = new AppInfo();
        for (IpaZip.Entry e : z.entries) {
            String[] parts = e.name.split("/");
            if (parts.length >= 3 && parts[0].equals("Payload") && parts[1].endsWith(".app")) {
                a.app = parts[1];
                break;
            }
        }
        if (a.app.isEmpty()) {
            throw new IOException("This file has no app inside (Payload/NAME.app): it is not an .ipa.");
        }
        IpaZip.Entry pe = z.find("Payload/" + a.app + "/Info.plist");
        if (pe == null) {
            throw new IOException(a.app + " has no Info.plist: it is not an app iOS can install.");
        }
        Object info;
        try {
            info = Plist.parse(z.read(pe));
        } catch (Plist.Bad e) {
            throw new IOException(a.app + "'s Info.plist cannot be read (" + e.getMessage() + ").");
        }
        a.bundle = Plist.str(info, "CFBundleIdentifier");
        a.exe = Plist.str(info, "CFBundleExecutable");
        a.version = Plist.str(info, "CFBundleShortVersionString");
        a.minOs = Plist.str(info, "MinimumOSVersion");
        a.sdk = Plist.str(info, "DTSDKName");
        a.scenes = info instanceof Map && ((Map<?, ?>) info).get("UIApplicationSceneManifest") instanceof Map;
        a.name = Plist.str(info, "CFBundleDisplayName");
        if (a.name.isEmpty()) {
            a.name = Plist.str(info, "CFBundleName");
        }
        if (a.name.isEmpty()) {
            a.name = a.app.substring(0, a.app.length() - 4);
        }
        if (a.bundle.isEmpty() || a.exe.isEmpty()) {
            throw new IOException(a.app + "'s Info.plist names no bundle identifier or executable.");
        }
        if (!a.bundle.matches("[A-Za-z0-9.-]{1,200}")) {
            throw new IOException(a.app + "'s bundle identifier (" + a.bundle + ") has characters iOS does not allow.");
        }
        return a;
    }

    /** A signature context for the Mach-O at @rel of the bundle (adhoc.py's Context): its bundle's Info.plist and CodeResources. */
    private static IpaSign.Context context(IpaZip z, String prefix, String rel) {
        int slash = rel.lastIndexOf('/');
        String dirRel = slash < 0 ? "" : rel.substring(0, slash + 1);
        String base = rel.substring(slash + 1);
        IpaSign.Context ctx = new IpaSign.Context(base);
        try {
            IpaZip.Entry pe = z.find(prefix + dirRel + "Info.plist");
            if (pe == null) {
                return ctx;
            }
            byte[] data = z.read(pe);
            Object info = Plist.parse(data);
            if (base.equals(Plist.str(info, "CFBundleExecutable"))) {
                ctx.infoHash = IpaSign.sha256().digest(data);
                String id = Plist.str(info, "CFBundleIdentifier");
                if (!id.isEmpty()) {
                    ctx.defaultIdent = id;
                    ctx.bundleIdent = true;
                }
                IpaZip.Entry re = z.find(prefix + dirRel + "_CodeSignature/CodeResources");
                if (re != null) {
                    ctx.resHash = IpaSign.sha256().digest(z.read(re));
                }
            }
        } catch (IOException ignored) {
            // no bundle around it: the file name as the identifier, zero hashes
        }
        return ctx;
    }

    private static long align(long v, long a) {
        return (v + a - 1) / a * a;
    }

    private static void copy(InputStream in, long len, OutputStream out) throws IOException {
        byte[] buf = new byte[1 << 20];
        long left = len;
        int n;
        while (left > 0 && (n = in.read(buf, 0, (int) Math.min(buf.length, left))) > 0) {
            out.write(buf, 0, n);
            left -= n;
        }
        if (left > 0) {
            throw new IOException("cut short");
        }
    }

    /**
     * Adds the .ipa @in (@total bytes, or -1; @fileName as the user's file is called) to the queue: copied into the inbox,
     * read, every Mach-O signed again after it. Not on the UI thread. On any failure nothing of it stays (the inbox is cut
     * back) and the IOException says why in plain words. @free tells the room on the phone's storage now.
     */
    static Item add(File dir, InputStream in, long total, String fileName, Progress p, BooleanSupplier cancelled,
            java.util.function.LongSupplier free) throws IOException {
        synchronized (ADD) {
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new IOException("cannot make " + dir);
            }
            if (total > 0 && free.getAsLong() < total + KEEP_FREE) {
                throw new IOException(String.format(Locale.ROOT, "Not enough room: this .ipa needs %.1f GB free to be copied, "
                        + "the phone has %.1f GB.", (total + KEEP_FREE) / 1e9, free.getAsLong() / 1e9));
            }
            File tmp = new File(dir, "tmp");
            deleteTree(tmp);
            if (!tmp.mkdirs()) {
                throw new IOException("cannot make " + tmp);
            }
            File inbox = inbox(dir);
            List<Item> items = load(dir);
            if (anyQueued(items) && !inbox.isFile()) {
                // the apps that waited lost their copies (the file was removed by hand): they cannot be installed
                for (Item q : items) {
                    if (QUEUED.equals(q.state)) {
                        q.state = FAILED;
                        q.why = "its copy on this phone is gone; add the .ipa again";
                        q.ended = System.currentTimeMillis();
                    }
                }
                save(dir, items);
            }
            if (!anyQueued(items)) {
                inbox.delete();
            }
            long before;
            Item it = new Item();
            try (RandomAccessFile f = new RandomAccessFile(inbox, "rw")) {
                before = f.length();
                if (before < HEADER) {
                    f.setLength(HEADER);
                    before = HEADER;
                }
                try {
                    long start = align(before, MiB);
                    // the copy: straight into the inbox (one copy of a file that can be gigabytes)
                    f.seek(start);
                    byte[] buf = new byte[1 << 20];
                    long done = 0, shown = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelled.getAsBoolean()) {
                            throw new IOException("Stopped.");
                        }
                        f.write(buf, 0, n);
                        done += n;
                        if (done - shown >= (16 << 20)) {
                            shown = done;
                            p.at(String.format(Locale.ROOT, "Copying %.0f of %s MB", done / 1e6, total > 0 ? String.format(Locale.ROOT, "%.0f", total / 1e6) : "?"),
                                    total > 0 ? (int) (done * 70 / total) : -1);
                        }
                    }
                    if (done == 0) {
                        throw new IOException("The file is empty.");
                    }
                    it.ipaOffset = start;
                    it.ipaSize = done;
                    p.at("Reading the app", 70);
                    IpaZip z = new IpaZip(f, start, done);
                    AppInfo a = appInfo(z);
                    String prefix = "Payload/" + a.app + "/";
                    long unpacked = 0;
                    List<IpaZip.Entry> candidates = new ArrayList<>();
                    for (IpaZip.Entry e : z.entries) {
                        if (!e.name.startsWith(prefix) || e.isDir()) {
                            continue;
                        }
                        String rel = e.name.substring(prefix.length());
                        if (rel.isEmpty() || rel.startsWith("/") || ("/" + rel + "/").contains("/../") || ("/" + rel + "/").contains("/./")) {
                            throw new IOException("The .ipa holds a path that leaves its app: " + e.name);
                        }
                        unpacked += e.usize;
                        if (!e.isLink() && e.usize >= 32) {
                            candidates.add(e);
                        }
                    }
                    // the Mach-Os: each is signed again and kept in the inbox after the .ipa
                    List<IpaZip.Entry> machos = new ArrayList<>();
                    long machoBytes = 0, largest = 0;
                    for (IpaZip.Entry e : candidates) {
                        if (cancelled.getAsBoolean()) {
                            throw new IOException("Stopped.");
                        }
                        // (the size and CRC are checked at a whole read's end, which four bytes are not)
                        byte[] magic = new byte[4];
                        try (InputStream s = z.open(e)) {
                            int got = 0;
                            while (got < 4 && (n = s.read(magic, got, 4 - got)) > 0) {
                                got += n;
                            }
                        }
                        if (IpaSign.isMachoMagic(magic)) {
                            machos.add(e);
                            machoBytes += e.usize;
                            largest = Math.max(largest, e.usize);
                        }
                    }
                    // the room: now the signed copies (and the largest one twice while it is signed), at iOS 27's start what
                    // the app unpacks to (the Data store grows by it), with what the room watch keeps free (KEEP_FREE) left
                    long room = free.getAsLong();
                    long waiting = 0;
                    for (Item q : items) {
                        waiting += QUEUED.equals(q.state) ? q.unpacked : 0;
                    }
                    if (room < machoBytes + 2 * largest + WORK_FREE || room - machoBytes < unpacked + waiting + KEEP_FREE) {
                        throw new IOException(String.format(Locale.ROOT, "Not enough room: this app takes %.1f GB in iOS 27%s and its "
                                + "signed programs %.1f GB here, and %.1f GB stay free; the phone has %.1f GB left after the copy.",
                                unpacked / 1e9, waiting > 0 ? String.format(Locale.ROOT, " (the apps that wait %.1f GB more)", waiting / 1e9) : "",
                                machoBytes / 1e9, KEEP_FREE / 1e9, room / 1e9));
                    }
                    it.unpacked = unpacked;
                    // every Mach-O signed again, after the .ipa (4 KiB aligned)
                    long at = align(start + done, 4096);
                    File mIn = new File(tmp, "in"), mOut = new File(tmp, "out");
                    int i = 0;
                    for (IpaZip.Entry e : machos) {
                        i++;
                        if (cancelled.getAsBoolean()) {
                            throw new IOException("Stopped.");
                        }
                        String rel = e.name.substring(prefix.length());
                        p.at("Signing " + rel, 70 + 29 * i / Math.max(1, machos.size()));
                        try (InputStream s = z.open(e); OutputStream o = new FileOutputStream(mIn)) {
                            copy(s, e.usize, o);
                            byte[] rest = new byte[1];
                            if (s.read(rest) >= 0) {
                                throw new IOException("longer than the zip says");
                            }
                        }
                        IpaSign.Result r;
                        try {
                            r = IpaSign.sign(mIn, mOut, context(z, prefix, rel));
                        } catch (IpaSign.Unsupported x) {
                            throw new IOException(rel + " cannot be signed so that iOS runs it: " + x.getMessage() + ".");
                        }
                        if (r == null) {
                            continue;           // no 64-bit code (a 32-bit library, or not a Mach-O after all)
                        }
                        f.seek(at);
                        try (InputStream s = new java.io.FileInputStream(mOut)) {
                            byte[] b2 = new byte[1 << 20];
                            int k;
                            while ((k = s.read(b2)) > 0) {
                                f.write(b2, 0, k);
                            }
                        }
                        mIn.delete();
                        mOut.delete();
                        it.files.add(new FileRef(rel, at, r.size));
                        for (String h : r.cdhashes) {
                            it.hashes.add(h + " app/" + a.bundle + "/" + rel);
                        }
                        it.signed++;
                        it.taskAllowOff += r.taskAllowOff ? 1 : 0;
                        it.systemOff += r.systemOff;
                        at = align(at + r.size, 4096);
                    }
                    boolean exe = false;
                    for (FileRef fr : it.files) {
                        exe |= fr.path.equals(a.exe);
                    }
                    if (!exe) {
                        throw new IOException("The app's own program (" + a.exe + ") has no 64-bit code iOS 27 can run.");
                    }
                    // whole MiBs: the guest reads the disk a MiB at a time
                    f.setLength(align(at, MiB));
                    it.id = newId();
                    it.name = a.name;
                    it.bundle = a.bundle;
                    it.app = a.app;
                    it.version = a.version;
                    it.file = fileName == null ? "" : fileName;
                    it.added = System.currentTimeMillis();
                    it.state = QUEUED;
                    List<Item> next = new ArrayList<>(items);
                    next.add(it);
                    byte[] h = header(next);          // (refuses a list that does not fit, before anything is kept)
                    if (!inboxInUse) {
                        f.seek(0);
                        f.write(h);
                    }
                    f.getFD().sync();
                    save(dir, next);
                    p.at("Waiting for iOS 27's next start", 100);
                    return it;
                } catch (IOException | RuntimeException e) {
                    // nothing of this .ipa stays
                    f.setLength(before);
                    throw e;
                }
            } finally {
                deleteTree(tmp);
                if (!anyQueued(load(dir)) && !inboxInUse) {
                    inbox.delete();
                }
            }
        }
    }

    private static final Object ADD = new Object();

    /**
     * A run has the inbox as a disk (the service sets it from the start to the end): the engine took its size at the start,
     * so an app added meanwhile must not be named in its header yet (the guest would read past that size). The next start
     * writes the header again (startSets).
     */
    static volatile boolean inboxInUse;

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                deleteTree(k);
            }
        }
        f.delete();
    }

    private static String newId() {
        byte[] r = new byte[8];
        new java.security.SecureRandom().nextBytes(r);
        return IpaSign.hex(r, 8);
    }

    /**
     * Takes a queued or failed item off the list (an installed one stays: its app needs its trust). False when it cannot go
     * now: a queued one while a run holds the inbox (the guest may be installing it).
     */
    static boolean remove(File dir, String id) throws IOException {
        synchronized (ADD) {
            List<Item> items = load(dir);
            List<Item> next = new ArrayList<>();
            for (Item it : items) {
                if (it.id.equals(id) && !INSTALLED.equals(it.state)) {
                    if (QUEUED.equals(it.state) && inboxInUse) {
                        return false;
                    }
                    continue;
                }
                next.add(it);
            }
            save(dir, next);
            if (!inboxInUse) {
                syncInbox(dir, next);
            }
            return true;
        }
    }

    /** The run ended: the inbox is the app's again (its header follows the list, or it goes when nothing waits). */
    static void runEnded(File dir) {
        synchronized (ADD) {
            inboxInUse = false;
            try {
                syncInbox(dir, load(dir));
            } catch (IOException ignored) {
                // the next start writes it again
            }
        }
    }

    /** iOS 27's iPhone was erased: its apps went with it (their records and their trust go too). */
    static void erased(File dir) {
        synchronized (ADD) {
            List<Item> next = new ArrayList<>();
            for (Item it : load(dir)) {
                if (!INSTALLED.equals(it.state)) {
                    next.add(it);
                }
            }
            try {
                save(dir, next);
            } catch (IOException ignored) {
                // left as it was: an extra trusted hash does no harm
            }
        }
    }

    // ---- what a start gets ----

    /**
     * The --set values a start of iOS 27 adds for the .ipa apps: none when there are none; else the kernel link with the
     * add-on and list beside it, and, while something waits, the set's disks and the inbox. @note gets a line for the log.
     * Never an exception: a start without the apps is better than none (the reason goes to @note).
     */
    static List<String> startSets(File hostedRoot, InputStreamSource installer, Consumer<String> note) {
        absorbRooted(dir(hostedRoot), note);
        File dir = dir(hostedRoot);
        List<Item> items = load(dir);
        if (items.isEmpty()) {
            return Collections.emptyList();
        }
        try {
            File image = HostedRun.image(hostedRoot);
            File kernel = new File(image, HostedKernelImport.KERNEL);
            File addon = new File(image, HostedAddon.ADDON), list = new File(image, HostedAddon.LIST);
            if (!kernel.isFile() || !addon.isFile() || !list.isFile()) {
                note.accept("ipa: no " + (kernel.isFile() ? "GPU plug-in" : "kernel") + " in the image set: the .ipa apps are left out of this start");
                return Collections.emptyList();
            }
            File k = new File(dir, "k");
            if (!k.isDirectory() && !k.mkdirs()) {
                throw new IOException("cannot make " + k);
            }
            Path link = new File(k, HostedKernelImport.KERNEL).toPath();
            if (!Files.isSymbolicLink(link) || !Files.readSymbolicLink(link).toString().equals(kernel.getPath())) {
                Files.deleteIfExists(link);
                Files.createSymbolicLink(link, kernel.toPath());
            }
            File kAddon = new File(k, HostedAddon.ADDON), kList = new File(k, HostedAddon.LIST), kStamp = new File(k, "addon.stamp");
            byte[] part = installer.read();
            keepAddon(dir, part);
            String stamp = addon.length() + ":" + addon.lastModified() + ":" + ADDON_SHA256;
            String had = kStamp.isFile() ? new String(Files.readAllBytes(kStamp.toPath()), StandardCharsets.UTF_8).trim() : "";
            if (!kAddon.isFile() || !stamp.equals(had)) {
                writeAtomic(kAddon, withInstaller(Files.readAllBytes(addon.toPath()), part));
                writeAtomic(kStamp, stamp.getBytes(StandardCharsets.UTF_8));
            }
            StringBuilder l = new StringBuilder();
            for (String line : new String(Files.readAllBytes(list.toPath()), StandardCharsets.UTF_8).split("\n")) {
                if (!line.trim().isEmpty() && !line.endsWith(" " + INSTALLER_PATH)) {
                    l.append(line.trim()).append('\n');
                }
            }
            l.append(INSTALLER_CDHASH).append(' ').append(INSTALLER_PATH).append('\n');
            int apps = 0, waiting = 0;
            for (Item it : items) {
                if (FAILED.equals(it.state)) {
                    continue;
                }
                apps++;
                waiting += QUEUED.equals(it.state) ? 1 : 0;
                for (String h : it.hashes) {
                    l.append(h).append('\n');
                }
            }
            writeAtomic(kList, l.toString().getBytes(StandardCharsets.UTF_8));
            List<String> sets = new ArrayList<>();
            sets.add("kernel=" + link);
            File inbox = inbox(dir);
            if (waiting > 0 && !inbox.isFile()) {
                synchronized (ADD) {
                    for (Item it : items) {
                        if (QUEUED.equals(it.state)) {
                            it.state = FAILED;
                            it.why = "its copy on this phone is gone; add the .ipa again";
                            it.ended = System.currentTimeMillis();
                        }
                    }
                    save(dir, items);
                }
                note.accept("ipa: the inbox is gone: " + waiting + " waiting app(s) marked as not installed");
                waiting = 0;
            } else if (waiting > 0) {
                synchronized (ADD) {
                    syncInbox(dir, load(dir));      // the header names what waits now (an add during the last run left it)
                }
            }
            if (waiting > 0 && inbox.isFile()) {
                if (new File(image, "xnuhost.conf").isFile() && confHasDisks(new File(image, "xnuhost.conf"))) {
                    note.accept("ipa: the image set lists its own disks: the inbox is left out of this start");
                } else {
                    sets.addAll(diskSets(image, HostedRun.data(hostedRoot), inbox));
                    inboxInUse = true;
                }
            }
            note.accept("ipa: " + apps + " app(s) trusted, " + waiting + " waiting" + (waiting > 0 && inbox.isFile() ? ", inbox "
                    + inbox.length() / 1_000_000 + " MB" : ""));
            return sets;
        } catch (IOException | RuntimeException e) {
            note.accept("ipa: left out of this start: " + e);
            return Collections.emptyList();
        }
    }

    interface InputStreamSource {
        byte[] read() throws IOException;
    }

    private static boolean confHasDisks(File conf) throws IOException {
        for (String line : new String(Files.readAllBytes(conf.toPath()), StandardCharsets.UTF_8).split("\n")) {
            String t = line.trim();
            if (t.startsWith("disk") || t.startsWith("data-store")) {
                return true;
            }
        }
        return false;
    }

    /** The engine's own disks for the set (config.c, when no disk= is given) and the inbox after them. */
    static List<String> diskSets(File image, File data, File inbox) {
        List<String> out = new ArrayList<>();
        for (String n : new String[] {"os.img", "systemos.img", "app.img"}) {
            File d = new File(image, n);
            if (d.isFile()) {
                out.add("disk=" + d.getPath());
            }
        }
        File seed = new File(image, "data.seed");
        out.add("data-store=" + new File(data, "data.img").getPath() + (seed.isFile() ? "," + seed.getPath() : ""));
        if (seed.isFile()) {
            out.add("disk=" + seed.getPath());
        }
        out.add("disk=" + inbox.getPath());
        return out;
    }

    /** The CDHash of a thin Mach-O's first code directory (what ios-sign.py makes: one SHA-256 directory). */
    static String cdhash(byte[] b) throws IOException {
        if (b.length < 32 || (b[0] & 0xff) != 0xcf || (b[1] & 0xff) != 0xfa) {
            throw new IOException("the installer is not a 64-bit Mach-O");
        }
        int ncmds = le(b, 16);
        int o = 32;
        int so = -1;
        for (int i = 0; i < ncmds && o + 16 <= b.length; i++) {
            int cmd = le(b, o), size = le(b, o + 4);
            if (cmd == 0x1d) {
                so = le(b, o + 8);
            }
            if (size <= 0) {
                break;
            }
            o += size;
        }
        if (so < 0 || so + 12 > b.length) {
            throw new IOException("the installer is not signed");
        }
        int count = be(b, so + 8);
        for (int i = 0; i < count; i++) {
            int type = be(b, so + 12 + 8 * i), off = be(b, so + 16 + 8 * i);
            if (type == 0) {
                int len = be(b, so + off + 4);
                MessageDigest md = IpaSign.sha256();
                md.update(b, so + off, len);
                return IpaSign.hex(md.digest(), 20);
            }
        }
        throw new IOException("the installer has no code directory");
    }

    private static int le(byte[] b, int o) {
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8 | (b[o + 2] & 0xff) << 16 | (b[o + 3] & 0xff) << 24;
    }

    private static int be(byte[] b, int o) {
        return (b[o] & 0xff) << 24 | (b[o + 1] & 0xff) << 16 | (b[o + 2] & 0xff) << 8 | (b[o + 3] & 0xff);
    }

    /** One entry of an add-on: where its bytes are, and its name. */
    private static final class Entry {
        final int at, end;
        final String name;

        Entry(int at, int end, String name) {
            this.at = at;
            this.end = end;
            this.name = name;
        }
    }

    /**
     * The entries of a boot add-on (NGPUADD2: magic, u32 count, u32 0, u64 total; entries of u32 name length, u32 mode, u64
     * size, u64 packed length, the NUL-ended name and the zlib stream, each padded to 8), as the engine reads it.
     */
    private static List<Entry> entries(byte[] a, String what) throws IOException {
        if (a.length < 24 || !new String(a, 0, 8, StandardCharsets.ISO_8859_1).equals("NGPUADD2")) {
            throw new IOException(what + " is not a boot add-on");
        }
        long count = le(a, 8) & 0xffffffffL;
        long total = (le(a, 16) & 0xffffffffL) | (long) le(a, 20) << 32;
        if (total != a.length || count < 1 || count > 4096) {
            throw new IOException(what + " does not parse");
        }
        List<Entry> out = new ArrayList<>();
        int o = 24;
        for (long i = 0; i < count; i++) {
            if (o + 24 > a.length) {
                throw new IOException(what + " is cut short");
            }
            int nb = le(a, o);
            long packed = (le(a, o + 16) & 0xffffffffL) | (long) le(a, o + 20) << 32;
            if (nb < 2 || nb > 160 || packed < 1 || packed > Integer.MAX_VALUE) {
                throw new IOException(what + " does not parse");
            }
            long end = o + 24 + pad8(nb) + pad8(packed);
            if (end > a.length) {
                throw new IOException(what + " is cut short");
            }
            out.add(new Entry(o, (int) end, new String(a, o + 24, nb - 1, StandardCharsets.ISO_8859_1)));
            o = (int) end;
        }
        if (o != a.length) {
            throw new IOException(what + " has bytes after its last entry");
        }
        return out;
    }

    /** The boot add-on @addon with the entries of @part after its own; an entry of the same name in @addon is dropped. */
    static byte[] withInstaller(byte[] addon, byte[] part) throws IOException {
        List<Entry> mine = entries(part, "the installer's add-on");
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Entry e : mine) {
            names.add(e.name);
        }
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        int n = 0;
        for (Entry e : entries(addon, "the GPU plug-in beside the kernel")) {
            if (!names.contains(e.name)) {
                body.write(addon, e.at, e.end - e.at);
                n++;
            }
        }
        for (Entry e : mine) {
            body.write(part, e.at, e.end - e.at);
            n++;
        }
        byte[] b = body.toByteArray();
        byte[] out = new byte[24 + b.length];
        System.arraycopy(addon, 0, out, 0, 8);
        putLe32(out, 8, n);
        putLe32(out, 12, 0);
        long t = out.length;
        putLe32(out, 16, t);
        putLe32(out, 20, t >>> 32);
        System.arraycopy(b, 0, out, 24, b.length);
        return out;
    }

    private static long pad8(long n) {
        return (n + 7) & ~7L;
    }

    /** The program inside an add-on part (its entry @name inflated), for the tests' CDHash check. */
    static byte[] inflate(byte[] a, String name) throws IOException {
        for (Entry e : entries(a, "the add-on")) {
            if (e.name.equals(name)) {
                int nb = le(a, e.at);
                long size = (le(a, e.at + 8) & 0xffffffffL);
                long packed = (le(a, e.at + 16) & 0xffffffffL);
                java.util.zip.Inflater inf = new java.util.zip.Inflater();
                inf.setInput(a, (int) (e.at + 24 + pad8(nb)), (int) packed);
                byte[] out = new byte[(int) size];
                try {
                    int got = 0;
                    while (got < out.length && !inf.finished()) {
                        got += inf.inflate(out, got, out.length - got);
                    }
                    if (got != out.length) {
                        throw new IOException(name + " is short");
                    }
                } catch (java.util.zip.DataFormatException x) {
                    throw new IOException(name + ": " + x.getMessage());
                } finally {
                    inf.end();
                }
                return out;
            }
        }
        throw new IOException("no " + name);
    }

    // ---- the installer's lines ----

    /** One "asoft-ipa: @ ID WORD REST" line. */
    static final class Event {
        final String id, word, rest;

        Event(String id, String word, String rest) {
            this.id = id;
            this.word = word;
            this.rest = rest;
        }

        boolean ends() {
            return "installed".equals(word) || "failed".equals(word) || "skip".equals(word);
        }
    }

    static final String MARK = "asoft-ipa: @ ";

    /** The event of a log line, or null. */
    static Event event(String line) {
        int at = line.indexOf(MARK);
        if (at < 0) {
            return null;
        }
        String[] p = line.substring(at + MARK.length()).trim().split(" ", 3);
        if (p.length < 2) {
            return null;
        }
        return new Event(p[0], p[1], p.length > 2 ? p[2] : "");
    }

    /** Follows a log file from its start (xnuhost.log is new at each start): its new whole lines at each poll. */
    static final class Follower {
        private final File log;
        private long at;
        private final StringBuilder part = new StringBuilder();

        Follower(File log) {
            this.log = log;
        }

        List<String> poll() {
            List<String> out = new ArrayList<>();
            long len = log.length();
            if (len < at) {
                at = 0;                     // a new file
                part.setLength(0);
            }
            if (len == at) {
                return out;
            }
            try (RandomAccessFile f = new RandomAccessFile(log, "r")) {
                f.seek(at);
                byte[] buf = new byte[(int) Math.min(len - at, 1 << 20)];
                f.readFully(buf);
                at += buf.length;
                part.append(new String(buf, StandardCharsets.UTF_8));
                int nl;
                while ((nl = part.indexOf("\n")) >= 0) {
                    String line = part.substring(0, nl);
                    part.delete(0, nl + 1);
                    if (line.contains("asoft-ipa: ")) {
                        out.add(line);
                    }
                }
                if (part.length() > 65536) {
                    part.setLength(0);
                }
            } catch (IOException ignored) {
                // read again at the next poll
            }
            return out;
        }
    }

    /** What the run's installer is doing now, for the screens (null fields: nothing). */
    static final class Live {
        volatile String id = "", name = "", text = "";
        volatile int pct = -1;
        volatile boolean busy;
        volatile long at;

        void reset() {
            busy = false;
            id = "";
            name = "";
            text = "";
            pct = -1;
            at = 0;
        }
    }

    static final Live LIVE = new Live();

    /**
     * Takes @e into the queue (an end is kept: the item leaves the inbox) and LIVE; the words for the user when the event says
     * something to them, else null.
     */
    static String apply(File dir, Event e) {
        synchronized (ADD) {
            List<Item> items = load(dir);
            Item it = null;
            for (Item x : items) {
                if (x.id.equals(e.id)) {
                    it = x;
                }
            }
            String name = it != null ? it.name : e.id;
            LIVE.at = System.currentTimeMillis();
            switch (e.word) {
                case "begin":
                    LIVE.busy = true;
                    return null;
                case "end":
                    LIVE.busy = false;
                    LIVE.id = "";
                    LIVE.text = "";
                    LIVE.pct = -1;
                    return null;
                case "start":
                    LIVE.busy = true;
                    LIVE.id = e.id;
                    LIVE.name = name;
                    LIVE.text = "Starting";
                    LIVE.pct = 0;
                    return "Installing " + name + " in iOS 27…";
                case "unpack": {
                    String[] n = e.rest.split(" ");
                    try {
                        int files = Integer.parseInt(n[0]), total = Integer.parseInt(n[1]);
                        long mb = Long.parseLong(n[2]), totalMb = Long.parseLong(n[3]);
                        LIVE.id = e.id;
                        LIVE.name = name;
                        LIVE.pct = totalMb > 0 ? (int) Math.min(95, mb * 95 / totalMb) : files * 95 / Math.max(1, total);
                        LIVE.text = String.format(Locale.ROOT, "Unpacking: %d of %d files, %.1f of %.1f GB", files, total, mb / 1024.0,
                                totalMb / 1024.0);
                    } catch (RuntimeException ignored) {
                        // a line of another form: shown as it is
                        LIVE.text = "Unpacking";
                    }
                    return null;
                }
                case "kept":
                    LIVE.id = e.id;
                    LIVE.name = name;
                    LIVE.pct = 95;
                    LIVE.text = "Already unpacked: writing the signed files";
                    return null;
                case "register":
                    LIVE.id = e.id;
                    LIVE.name = name;
                    LIVE.pct = 98;
                    LIVE.text = "Adding it to the home screen";
                    return null;
                default:
                    break;
            }
            if (!e.ends()) {
                return null;
            }
            boolean ok = "installed".equals(e.word) || "skip".equals(e.word) && e.rest.startsWith("installed");
            String why = "failed".equals(e.word) ? e.rest : e.rest.startsWith("failed") ? e.rest.substring(6).trim() : "";
            if (it == null || !QUEUED.equals(it.state)) {
                return null;                // known already (or not ours)
            }
            it.state = ok ? INSTALLED : FAILED;
            it.why = ok ? "" : why.isEmpty() ? "iOS did not say why" : why;
            it.ended = System.currentTimeMillis();
            List<Item> next = new ArrayList<>();
            for (Item x : items) {
                // a new version replaces the old one's record (and its hashes)
                if (ok && x != it && INSTALLED.equals(x.state) && x.bundle.equals(it.bundle)) {
                    continue;
                }
                next.add(x);
            }
            try {
                save(dir, next);
                if (!inboxInUse) {
                    syncInbox(dir, next);
                }
            } catch (IOException ignored) {
                // kept in memory: the guest's marker keeps it from a second try all the same
            }
            if (e.id.equals(LIVE.id)) {
                LIVE.text = ok ? "Installed" : "Not installed: " + it.why;
                LIVE.pct = ok ? 100 : -1;
            }
            return ok ? name + " is installed: it is on iOS 27's home screen." : name + " was not installed: " + it.why;
        }
    }

    /**
     * What a rooted session's installer said: its return script (asoft_return.sh) copies the session log's "asoft-ipa: @"
     * lines into the folder's rooted.events before it gives the Data store back. Each is taken into the queue as a run's
     * line would be, then the file goes. The words for the user, one a line ("" when none).
     */
    static String absorbRooted(File dir, Consumer<String> note) {
        File[] fs = dir.listFiles((d, name) -> name.startsWith(ROOTED_EVENTS));
        if (fs == null || fs.length == 0) {
            return "";
        }
        java.util.Arrays.sort(fs);     // (rooted.events.<seconds>: in the order of the returns)
        StringBuilder said = new StringBuilder();
        for (File f : fs) {
            absorb(dir, f, said, note);
        }
        return said.toString();
    }

    private static void absorb(File dir, File f, StringBuilder said, Consumer<String> note) {
        try {
            int n = 0;
            for (String line : new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n")) {
                Event e = event(line);
                if (e == null) {
                    continue;
                }
                n++;
                String w = apply(dir, e);
                if (w != null && e.ends()) {
                    said.append(said.length() > 0 ? "\n" : "").append(w);
                }
            }
            LIVE.reset();
            note.accept("ipa: " + n + " line(s) of the last rooted session taken" + (said.length() > 0 ? ": " + said.toString().replace('\n', ' ') : ""));
        } catch (IOException e) {
            note.accept("ipa: the rooted session's lines could not be read: " + e.getMessage());
        }
        f.delete();
    }

    /** Sizes in words for the page. */
    static String gb(long bytes) {
        return bytes >= 1_000_000_000L ? String.format(Locale.ROOT, "%.1f GB", bytes / 1e9) : String.format(Locale.ROOT, "%.0f MB", bytes / 1e6);
    }
}
