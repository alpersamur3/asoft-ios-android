package com.asoft.ios;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A code signature hosted iOS 27's trust list can carry, for every Mach-O of an app: setup/phone/adhoc.py (the iOS 26 .ipa
 * install's) in Java, streamed, since an app's main binary can be hundreds of megabytes and the phone signs it.
 *
 * Policy, as adhoc.py's: EVERY 64-bit slice gets our own ad-hoc signature (like `codesign -f -s -`), whatever it had, so the
 * list carries exactly one CDHash per slice and a foreign signature that merely looks fine is never relied on. One SHA-256
 * code directory (version 0x20400, flags adhoc, 4 KiB pages, page hashes over the file as it is, execSeg from __TEXT), an
 * empty requirement set, the old entitlements (XML slot 5, DER slot 7; a DER one made from the XML when only that was
 * there), special slots 1 and 3 (Info.plist, CodeResources) from the files beside a bundle's executable, an empty CMS blob,
 * and as the identifier the bundle's CFBundleIdentifier for a bundle's own executable (codesign's choice; a decrypted .ipa's
 * may say what its dumper wrote, GTA SA 2.2.21's gtasa said "DumpedPart64"), the old one for any other file. A library (not MH_EXECUTE) is signed without entitlements: a process takes its entitlements from its
 * main executable only, and AMFI refuses a library whose signature claims restricted ones. One change of our own: a main
 * executable's get-task-allow is set to false (noget.py's step), because AMFI refuses get-task-allow while Developer Mode is
 * off and every developer-signed .ipa has it. And a main executable's system-only entitlements are left out (SYSTEM_ONLY:
 * platform-application, run-unsigned-code, com.apple.private.*): Apple gives them to no App Store app, only .ipas made for
 * TrollStore carry them, and a process that claims platform-application is held to the launch constraints of Apple's own
 * programs (GTA SA 2.2.21's gtasa: "AMFI: Launch Constraint Violation ... launch type 3" at every tap). Our list trusts the
 * program by its CDHash already; none of them is needed for that. Only in an XML slot: a DER-only signature keeps its own.
 *
 * Layouts handled (as adhoc.py): a signature that is the last thing of __LINKEDIT and of the file (replaced; the file shrinks
 * or grows), or none, when the header has room for one more load command and __LINKEDIT ends the file. Fat files per slice
 * (32-bit slices copied untouched). Everything else is Unsupported, with words naming what is wrong: a slice still encrypted
 * (cryptid != 0), a signature elsewhere, no room for the load command, application- or rep-specific hashes in the old
 * signature, entitlements that do not parse. No Android classes: the JVM tests run it.
 */
final class IpaSign {
    private IpaSign() {}

    static final int PAGE = 4096;
    private static final int LC_SEGMENT_64 = 0x19, LC_CODE_SIGNATURE = 0x1d, LC_ENCRYPTION_INFO_64 = 0x2c;
    static final int MH_EXECUTE = 2;
    private static final int CS_SUPERBLOB = 0xfade0cc0, CS_DIRECTORY = 0xfade0c02, CS_REQUIREMENTS = 0xfade0c01,
            CS_ENTITLEMENTS = 0xfade7171, CS_DER_ENTITLEMENTS = 0xfade7172, CS_WRAPPER = 0xfade0b01;

    static final class Unsupported extends IOException {
        Unsupported(String why) {
            super(why);
        }
    }

    /** What a slice's signature takes from the bundle around it (adhoc.py's Context). */
    static final class Context {
        String defaultIdent;
        /** defaultIdent is the bundle's CFBundleIdentifier and @file is that bundle's executable: it wins over the old one. */
        boolean bundleIdent;
        byte[] infoHash = new byte[32];
        byte[] resHash = new byte[32];

        Context(String defaultIdent) {
            this.defaultIdent = defaultIdent;
        }
    }

    static final class Result {
        /** One CDHash per signed slice, 40 hex digits. */
        final List<String> cdhashes = new ArrayList<>();
        /** Why it needed a signature of ours ("unsigned", "SHA-1 only", "a signature from elsewhere"), for the log. */
        String why = "";
        /** Entitlements left out of a library's new signature. */
        int entsDropped;
        /** A main executable's get-task-allow was set to false. */
        boolean taskAllowOff;
        /** System-only entitlements left out of a main executable's new signature. */
        int systemOff;
        /** The signed file's size. */
        long size;
    }

    /** Is @magic (the first four bytes, little-endian) a Mach-O's or a fat file's? */
    static boolean isMachoMagic(byte[] b) {
        if (b.length < 4) {
            return false;
        }
        int le = (b[0] & 0xff) | (b[1] & 0xff) << 8 | (b[2] & 0xff) << 16 | (b[3] & 0xff) << 24;
        return le == 0xfeedfacf || le == 0xbebafeca || le == 0xbfbafeca;
    }

    // ---- reading ----

    private static int le32(byte[] b, int o) {
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8 | (b[o + 2] & 0xff) << 16 | (b[o + 3] & 0xff) << 24;
    }

    private static long le64(byte[] b, int o) {
        return (le32(b, o) & 0xffffffffL) | (long) le32(b, o + 4) << 32;
    }

    private static int be32(byte[] b, int o) {
        return (b[o] & 0xff) << 24 | (b[o + 1] & 0xff) << 16 | (b[o + 2] & 0xff) << 8 | (b[o + 3] & 0xff);
    }

    private static long be64(byte[] b, int o) {
        return (be32(b, o) & 0xffffffffL) << 32 | (be32(b, o + 4) & 0xffffffffL);
    }

    private static void putLe32(byte[] b, int o, long v) {
        for (int i = 0; i < 4; i++) {
            b[o + i] = (byte) (v >>> (8 * i));
        }
    }

    private static void putLe64(byte[] b, int o, long v) {
        for (int i = 0; i < 8; i++) {
            b[o + i] = (byte) (v >>> (8 * i));
        }
    }

    private static void putBe32(ByteArrayOutputStream o, long v) {
        o.write((int) (v >>> 24));
        o.write((int) (v >>> 16));
        o.write((int) (v >>> 8));
        o.write((int) v);
    }

    private static void putBe64(ByteArrayOutputStream o, long v) {
        putBe32(o, v >>> 32);
        putBe32(o, v);
    }

    private static byte[] read(RandomAccessFile f, long at, int n) throws IOException {
        byte[] b = new byte[n];
        f.seek(at);
        f.readFully(b);
        return b;
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(byte[] b, int n) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) {
            s.append(String.format(java.util.Locale.ROOT, "%02x", b[i] & 0xff));
        }
        return s.toString();
    }

    /** A 64-bit slice of the input and everything its new signature needs, worked out before a byte is written. */
    private static final class Slice {
        final long off, len;
        byte[] head;                 // the slice's header and load commands (+16 bytes), changed for the output
        int filetype, ncmds, sizeofcmds, cmdsEnd;
        int sigCmd = -1, linkedit = -1, text = -1;
        long sigOff, sigSize, firstSection = -1;
        int cryptid;
        long codeLimit, newSize;     // where the new signature starts, and its size
        byte[] cdHead;               // the code directory up to the page hashes
        List<byte[]> parts = new ArrayList<>();
        List<Integer> slots = new ArrayList<>();
        String why;
        int entsDropped, systemOff;
        boolean taskAllowOff;

        Slice(long off, long len) {
            this.off = off;
            this.len = len;
        }

        long outLen() {
            return codeLimit + newSize;
        }
    }

    private static boolean is64(RandomAccessFile f, long off, long len) throws IOException {
        return len >= 32 && le32(read(f, off, 4), 0) == 0xfeedfacf;
    }

    /** Reads the slice's header and load commands (adhoc.py's Info). */
    private static void parse(RandomAccessFile f, Slice s) throws IOException {
        byte[] h = read(f, s.off, 32);
        s.filetype = le32(h, 12);
        s.ncmds = le32(h, 16);
        s.sizeofcmds = le32(h, 20);
        s.cmdsEnd = 32 + s.sizeofcmds;
        if (s.sizeofcmds < 0 || s.cmdsEnd + 16L > s.len || s.sizeofcmds > (16 << 20)) {
            throw new Unsupported("the load commands run past the end of the file");
        }
        s.head = read(f, s.off, s.cmdsEnd + 16);
        byte[] m = s.head;
        int o = 32;
        for (int i = 0; i < s.ncmds; i++) {
            if (o + 8 > s.cmdsEnd) {
                throw new Unsupported("the load commands run past the end of the file");
            }
            int cmd = le32(m, o), size = le32(m, o + 4);
            if (size < 8 || o + (long) size > s.cmdsEnd) {
                throw new Unsupported("a load command does not fit the file");
            }
            if (cmd == LC_CODE_SIGNATURE) {
                s.sigCmd = o;
                s.sigOff = le32(m, o + 8) & 0xffffffffL;
                s.sigSize = le32(m, o + 12) & 0xffffffffL;
            } else if (cmd == LC_ENCRYPTION_INFO_64) {
                s.cryptid = le32(m, o + 16);
            } else if (cmd == LC_SEGMENT_64) {
                String name = new String(m, o + 8, 16, StandardCharsets.ISO_8859_1);
                int z = name.indexOf('\0');
                name = z >= 0 ? name.substring(0, z) : name;
                if (name.equals("__LINKEDIT")) {
                    s.linkedit = o;
                } else if (name.equals("__TEXT")) {
                    s.text = o;
                }
                int nsects = le32(m, o + 64);
                for (int k = 0; k < nsects && o + 72 + 80 * k + 52 <= o + size; k++) {
                    long off = le32(m, o + 72 + 80 * k + 48) & 0xffffffffL;
                    if (off != 0 && (s.firstSection < 0 || off < s.firstSection)) {
                        s.firstSection = off;
                    }
                }
            }
            o += size;
        }
    }

    /** The old signature's blobs: {slot: [offset in the slice, length, magic]}; empty when there is none. */
    private static Map<Integer, long[]> blobs(byte[] sig, long sigOff) throws Unsupported {
        Map<Integer, long[]> out = new TreeMap<>();
        if (sig.length < 12) {
            throw new Unsupported("the code signature does not fit the file");
        }
        int magic = be32(sig, 0);
        long length = be32(sig, 4) & 0xffffffffL;
        long count = be32(sig, 8) & 0xffffffffL;
        if (magic != CS_SUPERBLOB || length > sig.length || 12 + 8 * count > length) {
            throw new Unsupported("the code signature is not a superblob");
        }
        for (int i = 0; i < count; i++) {
            int slot = be32(sig, 12 + 8 * i);
            long off = be32(sig, 16 + 8 * i) & 0xffffffffL;
            if (off + 8 > length) {
                throw new Unsupported("a blob of the code signature lies outside it");
            }
            int bm = be32(sig, (int) off);
            long bl = be32(sig, (int) off + 4) & 0xffffffffL;
            if (off + bl > length || bl < 8) {
                throw new Unsupported("a blob of the code signature is cut short");
            }
            out.put(slot, new long[] {off, bl, bm & 0xffffffffL});
        }
        return out;
    }

    private static byte[] blob(int magic, byte[] body) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        putBe32(o, magic & 0xffffffffL);
        putBe32(o, 8 + body.length);
        o.write(body, 0, body.length);
        return o.toByteArray();
    }

    private static byte[] slice(byte[] b, long off, long len) {
        byte[] out = new byte[(int) len];
        System.arraycopy(b, (int) off, out, 0, (int) len);
        return out;
    }

    private static final byte[] DER_TASK_ALLOW = derKeyTrue("get-task-allow");

    /** Is @key one of the entitlements a main executable's new signature leaves out (see the class comment)? */
    static boolean systemOnly(String key) {
        return key.equals("platform-application") || key.equals("run-unsigned-code") || key.startsWith("com.apple.private.");
    }

    private static byte[] derKeyTrue(String key) {
        byte[] k = key.getBytes(StandardCharsets.US_ASCII);
        byte[] out = new byte[2 + k.length + 3];
        out[0] = 0x0c;
        out[1] = (byte) k.length;
        System.arraycopy(k, 0, out, 2, k.length);
        out[2 + k.length] = 1;
        out[3 + k.length] = 1;
        out[4 + k.length] = (byte) 0xff;
        return out;
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    /** Works out @s's new signature (adhoc.py's sign_slice up to the page hashes) and changes its head to match. */
    @SuppressWarnings("unchecked")
    private static void plan(RandomAccessFile f, Slice s, Context ctx) throws IOException {
        parse(f, s);
        if (s.cryptid != 0) {
            throw new Unsupported("it is still encrypted (cryptid " + s.cryptid + "): an App Store app must be decrypted first");
        }
        if (s.linkedit < 0 || s.text < 0) {
            throw new Unsupported("it has no __TEXT or no __LINKEDIT segment");
        }
        byte[] m = s.head;
        long leVmaddr = le64(m, s.linkedit + 24), leFileoff = le64(m, s.linkedit + 40), leFilesize = le64(m, s.linkedit + 48);
        long textFileoff = le64(m, s.text + 40), textFilesize = le64(m, s.text + 48);
        String ident = null;
        byte[] entsXml = null, entsDer = null;
        int sigCmd;
        if (s.sigCmd >= 0) {
            long end = s.sigOff + s.sigSize;
            if (end != leFileoff + leFilesize || end < s.len - 16 || end > s.len) {
                throw new Unsupported("its signature is not the last thing in __LINKEDIT and in the file");
            }
            if (end < s.len) {
                for (byte x : read(f, s.off + end, (int) (s.len - end))) {
                    if (x != 0) {
                        throw new Unsupported("its signature is not the last thing in the file");
                    }
                }
            }
            if (s.sigSize > (64 << 20)) {
                throw new Unsupported("its code signature is larger than 64 MiB");
            }
            byte[] sig = read(f, s.off + s.sigOff, (int) s.sigSize);
            Map<Integer, long[]> bl = blobs(sig, s.sigOff);
            boolean sha256 = false, any = false;
            for (long[] b : bl.values()) {
                if ((int) b[2] != CS_DIRECTORY || b[1] < 44) {
                    continue;
                }
                any = true;
                int at = (int) b[0];
                int hoff = be32(sig, at + 16), ioff = be32(sig, at + 20), nsp = be32(sig, at + 24);
                int hsize = sig[at + 36] & 0xff, htype = sig[at + 37] & 0xff;
                sha256 |= htype == 2;
                if (ident == null && ioff > 0 && ioff < b[1]) {
                    int z = at + ioff;
                    while (z < at + b[1] && sig[z] != 0) {
                        z++;
                    }
                    if (z > at + ioff) {
                        ident = new String(sig, at + ioff, z - at - ioff, StandardCharsets.UTF_8);
                    }
                }
                for (int sp : new int[] {4, 6}) {
                    if (sp <= nsp && hoff - hsize * sp >= 0 && hoff - hsize * (sp - 1) <= b[1]) {
                        for (int k = at + hoff - hsize * sp; k < at + hoff - hsize * (sp - 1); k++) {
                            if (sig[k] != 0) {
                                throw new Unsupported("its signature has application-specific or rep-specific hashes, which are not kept");
                            }
                        }
                    }
                }
            }
            s.why = !any ? "no code directory" : sha256 ? "a signature from elsewhere" : "SHA-1 only";
            long[] x = bl.get(5);
            if (x != null && (int) x[2] == CS_ENTITLEMENTS) {
                entsXml = slice(sig, x[0], x[1]);
            }
            long[] d = bl.get(7);
            if (d != null && (int) d[2] == CS_DER_ENTITLEMENTS) {
                entsDer = slice(sig, d[0], d[1]);
            }
            sigCmd = s.sigCmd;
            s.codeLimit = s.sigOff;
        } else {
            s.why = "unsigned";
            if (s.firstSection < 0 || s.cmdsEnd + 16 > s.firstSection) {
                throw new Unsupported("there is no room in its header for a code signature load command");
            }
            if (leFileoff + leFilesize != s.len) {
                throw new Unsupported("__LINKEDIT is not at the end of the file");
            }
            for (int i = s.cmdsEnd; i < s.cmdsEnd + 16; i++) {
                if (m[i] != 0) {
                    throw new Unsupported("the padding after its load commands is not empty");
                }
            }
            sigCmd = s.cmdsEnd;
            s.codeLimit = s.len + (-s.len & 15);
            putLe32(m, sigCmd, LC_CODE_SIGNATURE);
            putLe32(m, sigCmd + 4, 16);
            putLe32(m, 16, s.ncmds + 1);
            putLe32(m, 20, s.sizeofcmds + 16);
        }
        if (s.codeLimit > 0xffffffffL) {
            throw new Unsupported("it is larger than 4 GiB");
        }
        // entitlements: none for a library; a main executable keeps its own, get-task-allow off
        if (s.filetype != MH_EXECUTE) {
            if (entsXml != null || entsDer != null) {
                int n = 1;
                try {
                    Object e = entsXml != null ? Plist.parse(slice(entsXml, 8, entsXml.length - 8)) : null;
                    n = e instanceof Map ? Math.max(1, ((Map<?, ?>) e).size()) : 1;
                } catch (Plist.Bad ignored) {
                    // counted as one
                }
                s.entsDropped = n;
            }
            entsXml = entsDer = null;
        } else if (entsXml != null) {
            Map<String, Object> ents = null;
            try {
                Object e = Plist.parse(slice(entsXml, 8, entsXml.length - 8));
                if (e instanceof Map) {
                    ents = (Map<String, Object>) e;
                }
            } catch (Plist.Bad e) {
                if (entsDer == null || new String(entsXml, StandardCharsets.UTF_8).contains("get-task-allow")) {
                    throw new Unsupported("its entitlements do not parse (" + e.getMessage() + ")");
                }
            }
            Map<String, Object> changed = ents == null ? null : new LinkedHashMap<>(ents);
            if (changed != null) {
                changed.keySet().removeIf(IpaSign::systemOnly);
                s.systemOff = ents.size() - changed.size();
                if (Boolean.TRUE.equals(changed.get("get-task-allow"))) {
                    changed.put("get-task-allow", Boolean.FALSE);
                    s.taskAllowOff = true;
                }
            }
            if (s.taskAllowOff || s.systemOff > 0) {
                entsXml = blob(CS_ENTITLEMENTS, Plist.xml(changed));
                entsDer = blob(CS_DER_ENTITLEMENTS, Plist.der(changed));
            } else if (entsDer == null && ents != null) {
                entsDer = blob(CS_DER_ENTITLEMENTS, Plist.der(ents));
            }
        } else if (entsDer != null) {
            int at = indexOf(entsDer, DER_TASK_ALLOW);
            if (at >= 0) {
                entsDer = entsDer.clone();
                entsDer[at + DER_TASK_ALLOW.length - 1] = 0;
                s.taskAllowOff = true;
            }
        }
        byte[] identBytes = (ident != null && !ctx.bundleIdent ? ident : ctx.defaultIdent).getBytes(StandardCharsets.UTF_8);

        byte[] requirements = blob(CS_REQUIREMENTS, new byte[4]);
        byte[] cms = blob(CS_WRAPPER, new byte[0]);
        Map<Integer, byte[]> special = new TreeMap<>();
        special.put(1, ctx.infoHash);
        special.put(2, sha256().digest(requirements));
        special.put(3, ctx.resHash);
        int nSpecial = 3;
        s.slots.add(2);
        s.parts.add(requirements);
        if (entsXml != null) {
            special.put(5, sha256().digest(entsXml));
            nSpecial = 5;
            s.slots.add(5);
            s.parts.add(entsXml);
        }
        if (entsDer != null) {
            special.put(7, sha256().digest(entsDer));
            nSpecial = 7;
            s.slots.add(7);
            s.parts.add(entsDer);
        }
        s.slots.add(0x10000);
        s.parts.add(cms);

        long nCode = (s.codeLimit + PAGE - 1) / PAGE;
        int identOff = 88;
        long hashOff = identOff + identBytes.length + 1 + 32L * nSpecial;
        long cdLen = hashOff + 32 * nCode;
        ByteArrayOutputStream cd = new ByteArrayOutputStream();
        putBe32(cd, CS_DIRECTORY & 0xffffffffL);
        putBe32(cd, cdLen);
        putBe32(cd, 0x20400);
        putBe32(cd, 0x2);
        putBe32(cd, hashOff);
        putBe32(cd, identOff);
        putBe32(cd, nSpecial);
        putBe32(cd, nCode);
        putBe32(cd, s.codeLimit);
        cd.write(32);
        cd.write(2);
        cd.write(0);
        cd.write(12);
        putBe32(cd, 0);
        putBe32(cd, 0);
        putBe32(cd, 0);
        putBe32(cd, 0);
        putBe64(cd, 0);
        putBe64(cd, textFileoff);
        putBe64(cd, textFilesize);
        putBe64(cd, s.filetype == MH_EXECUTE ? 1 : 0);
        if (cd.size() != 88) {
            throw new IllegalStateException("code directory header " + cd.size());
        }
        cd.write(identBytes, 0, identBytes.length);
        cd.write(0);
        for (int k = nSpecial; k >= 1; k--) {
            byte[] h = special.get(k);
            cd.write(h != null ? h : new byte[32], 0, 32);
        }
        s.cdHead = cd.toByteArray();
        long partsLen = 0;
        for (byte[] p : s.parts) {
            partsLen += p.length;
        }
        s.newSize = (12 + 8L * (s.parts.size() + 1) + cdLen + partsLen + 15) & ~15L;
        if (s.newSize > (256 << 20)) {
            throw new Unsupported("its new signature would be larger than 256 MiB");
        }
        // the header says the new sizes before the pages are hashed
        putLe32(m, sigCmd + 8, s.codeLimit);
        putLe32(m, sigCmd + 12, s.newSize);
        long newFilesize = s.codeLimit + s.newSize - leFileoff;
        putLe64(m, s.linkedit + 24, leVmaddr);
        putLe64(m, s.linkedit + 32, (newFilesize + 0x3fff) & ~0x3fffL);
        putLe64(m, s.linkedit + 40, leFileoff);
        putLe64(m, s.linkedit + 48, newFilesize);
    }

    /** Hashes 4 KiB pages of what passes through it, up to @limit bytes. */
    private static final class Pages {
        private final MessageDigest md = sha256();
        private final ByteArrayOutputStream hashes = new ByteArrayOutputStream();
        private int inPage;

        void update(byte[] b, int off, int n) {
            while (n > 0) {
                int k = Math.min(n, PAGE - inPage);
                md.update(b, off, k);
                inPage += k;
                off += k;
                n -= k;
                if (inPage == PAGE) {
                    byte[] d = md.digest();
                    hashes.write(d, 0, d.length);
                    inPage = 0;
                }
            }
        }

        byte[] finish() {
            if (inPage > 0) {
                byte[] d = md.digest();
                hashes.write(d, 0, d.length);
                inPage = 0;
            }
            return hashes.toByteArray();
        }
    }

    /** Writes the signed slice @s to @out; its CDHash. */
    private static String write(RandomAccessFile f, Slice s, OutputStream out) throws IOException {
        Pages pages = new Pages();
        out.write(s.head);
        pages.update(s.head, 0, s.head.length);
        byte[] buf = new byte[1 << 20];
        long copyEnd = Math.min(s.codeLimit, s.len);
        for (long at = s.head.length; at < copyEnd; ) {
            int n = (int) Math.min(buf.length, copyEnd - at);
            f.seek(s.off + at);
            f.readFully(buf, 0, n);
            out.write(buf, 0, n);
            pages.update(buf, 0, n);
            at += n;
        }
        if (s.codeLimit > copyEnd) {
            byte[] zeros = new byte[(int) (s.codeLimit - copyEnd)];
            out.write(zeros);
            pages.update(zeros, 0, zeros.length);
        }
        byte[] hashes = pages.finish();
        ByteArrayOutputStream cdb = new ByteArrayOutputStream();
        cdb.write(s.cdHead, 0, s.cdHead.length);
        cdb.write(hashes, 0, hashes.length);
        byte[] cd = cdb.toByteArray();
        if (cd.length != (int) (be32(cd, 4) & 0xffffffffL)) {
            throw new IllegalStateException("code directory length " + cd.length + " != " + be32(cd, 4));
        }
        List<byte[]> all = new ArrayList<>();
        List<Integer> slots = new ArrayList<>();
        all.add(cd);
        slots.add(0);
        all.addAll(s.parts);
        slots.addAll(s.slots);
        ByteArrayOutputStream sb = new ByteArrayOutputStream();
        putBe32(sb, CS_SUPERBLOB & 0xffffffffL);
        putBe32(sb, 0);
        putBe32(sb, all.size());
        long at = 12 + 8L * all.size();
        for (int i = 0; i < all.size(); i++) {
            putBe32(sb, slots.get(i));
            putBe32(sb, at);
            at += all.get(i).length;
        }
        for (byte[] p : all) {
            sb.write(p, 0, p.length);
        }
        byte[] blob = sb.toByteArray();
        long used = blob.length;
        blob[4] = (byte) (used >>> 24);
        blob[5] = (byte) (used >>> 16);
        blob[6] = (byte) (used >>> 8);
        blob[7] = (byte) used;
        out.write(blob);
        out.write(new byte[(int) (s.newSize - used)]);
        return hex(sha256().digest(cd), 20);
    }

    /**
     * Signs the Mach-O @in into @out (a new file). Null, and nothing written, when @in is no Mach-O with a 64-bit slice (a
     * Java class file has a fat file's magic; a 32-bit-only file cannot run). Unsupported names what is wrong.
     */
    static Result sign(File in, File out, Context ctx) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(in, "r")) {
            long len = f.length();
            if (len < 8) {
                return null;
            }
            byte[] magic = read(f, 0, 8);
            int bm = be32(magic, 0);
            Result r = new Result();
            if (bm != 0xcafebabe && bm != 0xcafebabf) {
                if (!is64(f, 0, len)) {
                    return null;
                }
                Slice s = new Slice(0, len);
                plan(f, s, ctx);
                try (OutputStream o = new BufferedOutputStream(new FileOutputStream(out), 1 << 20)) {
                    r.cdhashes.add(write(f, s, o));
                }
                r.why = s.why;
                r.entsDropped = s.entsDropped;
                r.taskAllowOff = s.taskAllowOff;
                r.systemOff = s.systemOff;
                r.size = out.length();
                return r;
            }
            // fat: each slice in its place, the header written again (slices keep their alignment and order)
            boolean wide = bm == 0xcafebabf;
            int n = be32(magic, 4);
            if (n <= 0 || n > 16) {
                return null;                            // a Java class file, not a Mach-O
            }
            byte[] hdr = read(f, 0, 8 + (wide ? 32 : 20) * n);
            List<long[]> arches = new ArrayList<>();       // cpu, sub, off, size, align
            List<Slice> plans = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int o = 8 + (wide ? 32 : 20) * i;
                long cpu = be32(hdr, o), sub = be32(hdr, o + 4);
                long off = wide ? be64(hdr, o + 8) : be32(hdr, o + 8) & 0xffffffffL;
                long size = wide ? be64(hdr, o + 16) : be32(hdr, o + 12) & 0xffffffffL;
                long al = wide ? be32(hdr, o + 24) : be32(hdr, o + 16);
                if (off + size > len || al > 20 || al < 0) {
                    return null;                        // not a Mach-O after all
                }
                arches.add(new long[] {cpu, sub, off, size, al});
                Slice s = null;
                if (is64(f, off, size)) {
                    s = new Slice(off, size);
                    plan(f, s, ctx);
                    r.why = r.why.isEmpty() ? s.why : r.why.contains(s.why) ? r.why : r.why + ", " + s.why;
                    r.entsDropped += s.entsDropped;
                    r.taskAllowOff |= s.taskAllowOff;
                    r.systemOff = Math.max(r.systemOff, s.systemOff);
                }
                plans.add(s);
            }
            boolean any = false;
            for (Slice s : plans) {
                any |= s != null;
            }
            if (!any) {
                return null;
            }
            boolean big = wide;
            for (int i = 0; i < n; i++) {
                Slice s = plans.get(i);
                big |= (s != null ? s.outLen() : arches.get(i)[3]) >= (1L << 32);
            }
            int hsize = 8 + (big ? 32 : 20) * n;
            long[] pos = new long[n];
            long p = hsize;
            for (int i = 0; i < n; i++) {
                long a = 1L << arches.get(i)[4];
                p = (p + a - 1) & ~(a - 1);
                pos[i] = p;
                Slice s = plans.get(i);
                p += s != null ? s.outLen() : arches.get(i)[3];
            }
            ByteArrayOutputStream h = new ByteArrayOutputStream();
            putBe32(h, big ? 0xcafebabfL : 0xcafebabeL);
            putBe32(h, n);
            for (int i = 0; i < n; i++) {
                long[] a = arches.get(i);
                Slice s = plans.get(i);
                long size = s != null ? s.outLen() : a[3];
                putBe32(h, a[0]);
                putBe32(h, a[1]);
                if (big) {
                    putBe64(h, pos[i]);
                    putBe64(h, size);
                    putBe32(h, a[4]);
                    putBe32(h, 0);
                } else {
                    putBe32(h, pos[i]);
                    putBe32(h, size);
                    putBe32(h, a[4]);
                }
            }
            try (OutputStream o = new BufferedOutputStream(new FileOutputStream(out), 1 << 20)) {
                long w = h.size();
                o.write(h.toByteArray());
                byte[] buf = new byte[1 << 20];
                for (int i = 0; i < n; i++) {
                    o.write(new byte[(int) (pos[i] - w)]);
                    w = pos[i];
                    Slice s = plans.get(i);
                    if (s != null) {
                        r.cdhashes.add(write(f, s, o));
                        w += s.outLen();
                    } else {
                        long[] a = arches.get(i);
                        for (long at = 0; at < a[3]; ) {
                            int k = (int) Math.min(buf.length, a[3] - at);
                            f.seek(a[2] + at);
                            f.readFully(buf, 0, k);
                            o.write(buf, 0, k);
                            at += k;
                        }
                        w += a[3];
                    }
                }
            }
            r.size = out.length();
            return r;
        }
    }
}
