package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Ipa27 and what it stands on (Plist, IpaZip, IpaSign): property lists, DER entitlements as adhoc.py writes them, the boot
 * add-on with the installer, the inbox and its queue, the installer's lines. With ASOFT_IPA27_SIGN=IPA and ASOFT_IPA27_OUT=DIR
 * set, it also signs every Mach-O of a real .ipa into DIR (and DIR/hashes.txt) for a check against adhoc.py on the PC.
 */
public class Ipa27Test {
    private File tmp;

    @Before
    public void setUp() throws IOException {
        tmp = Files.createTempDirectory("ipa27").toFile();
    }

    @After
    public void tearDown() {
        delete(tmp);
    }

    private static void delete(File f) {
        File[] k = f.listFiles();
        if (k != null) {
            for (File x : k) {
                delete(x);
            }
        }
        f.delete();
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) {
            s.append(String.format("%02x", x & 0xff));
        }
        return s.toString();
    }

    @Test
    public void derIsAdhocPys() throws IOException {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("z", new LinkedHashMap<>(Map.of("a", Boolean.TRUE)));
        d.put("n", 300L);
        d.put("keychain-access-groups", List.of("T.*"));
        d.put("get-task-allow", Boolean.FALSE);
        d.put("application-identifier", "T.com.x");
        // adhoc.der(0x70, adhoc.der(0x02, b'\x01') + adhoc.der_dict(d)) for the same dictionary
        assertEquals("7076020101b07130210c166170706c69636174696f6e2d6964656e7469666965720c07542e636f6d2e7830130c0e6765742d7461736b"
                + "2d616c6c6f77010100301f0c166b6579636861696e2d6163636573732d67726f75707330050c03542e2a30070c016e0202012c300d0c017ab0"
                + "0830060c01610101ff", hex(Plist.der(d)));
    }

    @Test
    public void xmlRoundTrip() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" "
                + "\"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n<plist version=\"1.0\">\n<dict>\n\t<key>get-task-allow</key>\n"
                + "\t<true/>\n\t<key>application-identifier</key>\n\t<string>A&amp;B.com.x</string>\n\t<key>keychain-access-groups</key>\n"
                + "\t<array>\n\t\t<string>A.*</string>\n\t</array>\n\t<key>n</key><integer>-5</integer>\n\t<key>e</key><dict/>\n"
                + "<!-- a comment --></dict>\n</plist>\n";
        @SuppressWarnings("unchecked")
        Map<String, Object> m = (Map<String, Object>) Plist.parse(xml.getBytes(StandardCharsets.UTF_8));
        assertEquals(Boolean.TRUE, m.get("get-task-allow"));
        assertEquals("A&B.com.x", m.get("application-identifier"));
        assertEquals(List.of("A.*"), m.get("keychain-access-groups"));
        assertEquals(-5L, m.get("n"));
        assertTrue(((Map<?, ?>) m.get("e")).isEmpty());
        Object again = Plist.parse(Plist.xml(m));
        assertEquals(m, again);
    }

    @Test
    public void binaryPlist() throws IOException {
        // {"CFBundleIdentifier": "com.x.y", "CFBundleExecutable": "X", "n": 7, "t": true, "a": ["s"]} from plistlib (FMT_BINARY)
        byte[] b = hexBytes("62706c6973743030d501020304050607080a0b5f1012434642756e646c6545786563757461626c655f1012434642756e646c654964656e7469666965725161516e5174515857636f6d2e782e79a10951731007090813283d3f4143454d4f51530000000000000101000000000000000c00000000000000000000000000000054");
        Object o = Plist.parse(b);
        assertEquals("com.x.y", Plist.str(o, "CFBundleIdentifier"));
        assertEquals("X", Plist.str(o, "CFBundleExecutable"));
        assertEquals(7L, ((Map<?, ?>) o).get("n"));
        assertEquals(Boolean.TRUE, ((Map<?, ?>) o).get("t"));
        assertEquals(List.of("s"), ((Map<?, ?>) o).get("a"));
    }

    private static byte[] hexBytes(String s) {
        s = s.replaceAll("\\s", "");
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    // ---- the add-on ----

    private static byte[] addon(String... names) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (String n : names) {
            byte[] e = entryOf(n);
            body.write(e);
        }
        byte[] b = body.toByteArray();
        byte[] out = new byte[24 + b.length];
        System.arraycopy("NGPUADD2".getBytes(StandardCharsets.US_ASCII), 0, out, 0, 8);
        le(out, 8, names.length);
        le(out, 16, out.length);
        System.arraycopy(b, 0, out, 24, b.length);
        return out;
    }

    private static byte[] entryOf(String name) {
        byte[] nm = (name + "\0").getBytes(StandardCharsets.ISO_8859_1);
        byte[] stream = {0x78, (byte) 0x9c, 3, 0, 0, 0, 0, 1};     // zlib of nothing
        int nl = (nm.length + 7) & ~7, sl = (stream.length + 7) & ~7;
        byte[] out = new byte[24 + nl + sl];
        le(out, 0, nm.length);
        le(out, 4, 0644);
        le(out, 16, stream.length);
        System.arraycopy(nm, 0, out, 24, nm.length);
        System.arraycopy(stream, 0, out, 24 + nl, stream.length);
        return out;
    }

    private static void le(byte[] b, int o, long v) {
        for (int i = 0; i < 4; i++) {
            b[o + i] = (byte) (v >>> (8 * i));
        }
    }

    private static List<String> names(byte[] a) {
        List<String> out = new ArrayList<>();
        int count = (a[8] & 0xff) | (a[9] & 0xff) << 8;
        int o = 24;
        for (int i = 0; i < count; i++) {
            int nb = (a[o] & 0xff) | (a[o + 1] & 0xff) << 8;
            long packed = (a[o + 16] & 0xff) | (a[o + 17] & 0xff) << 8 | (a[o + 18] & 0xff) << 16;
            out.add(new String(a, o + 24, nb - 1, StandardCharsets.ISO_8859_1));
            o += 24 + ((nb + 7) & ~7) + (int) ((packed + 7) & ~7);
        }
        assertEquals(a.length, o);
        long total = (a[16] & 0xffL) | (a[17] & 0xffL) << 8 | (a[18] & 0xffL) << 16 | (a[19] & 0xffL) << 24;
        assertEquals(a.length, total);
        return out;
    }

    private static byte[] asset() throws IOException {
        for (String p : new String[] {"src/main/assets/" + Ipa27.ADDON_ASSET, "app/src/main/assets/" + Ipa27.ADDON_ASSET}) {
            File f = new File(p);
            if (f.isFile()) {
                return Files.readAllBytes(f.toPath());
            }
        }
        throw new IOException("no " + Ipa27.ADDON_ASSET);
    }

    @Test
    public void theAddonPartIsThePinnedOne() throws IOException {
        byte[] part = asset();
        assertEquals(Ipa27.ADDON_SHA256, hex(IpaSign.sha256().digest(part)));
        // its program is the installer whose CDHash the trust list names
        assertEquals(Ipa27.INSTALLER_CDHASH, Ipa27.cdhash(Ipa27.inflate(part, Ipa27.INSTALLER_PATH)));
        assertEquals(List.of("oneios/services.d/asoft-ipa.conf", "oneios/enabled/asoft-ipa", "oneios/sapd/asoft-ipa"), names(part));
        // the rooted scripts' suite uses the same bytes, and the session script pins the same hash
        for (String d : new String[] {"src/test/sh/rooted/tests/", "app/src/test/sh/rooted/tests/"}) {
            File f = new File(d + "ipa-part.addon");
            if (f.isFile()) {
                assertTrue(java.util.Arrays.equals(part, Files.readAllBytes(f.toPath())));
                String sh = new String(Files.readAllBytes(new File(d.replace("test/sh/rooted/tests/", "main/assets/rooted/")
                        + "asoft_session.sh").toPath()), StandardCharsets.UTF_8);
                assertTrue(sh.contains("\nIPA_ADDON_SHA=" + Ipa27.ADDON_SHA256 + "\n"));
                assertTrue(sh.contains("\nIPA_CDHASH=" + Ipa27.INSTALLER_CDHASH + "\n"));
                return;
            }
        }
        fail("no ipa-part.addon in the sh suite");
    }

    @Test
    public void addonGetsTheInstallerOnce() throws IOException {
        byte[] part = asset();
        byte[] base = addon("addons/G.bundle/G", "oneios/sapd/asoft-ipa", "oneios/services.d/asoft-ipa.conf");
        byte[] got = Ipa27.withInstaller(base, part);
        assertEquals(List.of("addons/G.bundle/G", "oneios/services.d/asoft-ipa.conf", "oneios/enabled/asoft-ipa",
                "oneios/sapd/asoft-ipa"), names(got));
        assertEquals(Ipa27.INSTALLER_CDHASH, Ipa27.cdhash(Ipa27.inflate(got, Ipa27.INSTALLER_PATH)));
        try {
            Ipa27.withInstaller("NOTADDON".getBytes(StandardCharsets.US_ASCII), part);
            fail();
        } catch (IOException expected) {
            // refused
        }
        try {
            Ipa27.keepAddon(tmp, base);
            fail();
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("SHA-256"));
        }
        Ipa27.keepAddon(tmp, part);
        assertTrue(java.util.Arrays.equals(part, Files.readAllBytes(new File(tmp, Ipa27.ROOTED_ADDON).toPath())));
    }

    // ---- the installer's lines ----

    @Test
    public void events() {
        Ipa27.Event e = Ipa27.event("[ 12.3] asoft-ipa: @ 0123abcd unpack 10 614 300 2531");
        assertNotNull(e);
        assertEquals("0123abcd", e.id);
        assertEquals("unpack", e.word);
        assertEquals("10 614 300 2531", e.rest);
        assertFalse(e.ends());
        assertTrue(Ipa27.event("asoft-ipa: @ x failed iOS has 1.0 GB free").ends());
        assertNull(Ipa27.event("asoft-ipa: unpacked 3 files"));
    }

    // ---- the queue, with a made-up app ----

    /** A thin arm64 MH_EXECUTE with __TEXT and __LINKEDIT and room for a signature, unsigned. */
    private static byte[] macho() {
        byte[] b = new byte[16384 + 64];
        le(b, 0, 0xfeedfacf);
        le(b, 4, 0x0100000c);
        le(b, 12, 2);
        int o = 32;
        // __TEXT with one section at 4096
        le(b, o, 0x19);
        le(b, o + 4, 72 + 80);
        System.arraycopy("__TEXT".getBytes(StandardCharsets.US_ASCII), 0, b, o + 8, 6);
        le(b, o + 48, 8192);           // filesize
        le(b, o + 64, 1);              // nsects
        le(b, o + 72 + 48, 4096);      // section offset
        o += 72 + 80;
        le(b, o, 0x19);
        le(b, o + 4, 72);
        System.arraycopy("__LINKEDIT".getBytes(StandardCharsets.US_ASCII), 0, b, o + 8, 10);
        le(b, o + 40, 8192);           // fileoff
        le(b, o + 48, b.length - 8192); // filesize
        o += 72;
        le(b, 16, 2);
        le(b, 20, o - 32);
        for (int i = 4096; i < b.length; i++) {
            b[i] = (byte) i;
        }
        return b;
    }

    /** macho() with an old signature at the end of __LINKEDIT that holds only an XML entitlements blob (slot 5). */
    private static byte[] machoWithEntitlements(String plistXml) {
        return machoWithSignature(plistXml, null);
    }

    /** macho() with an old signature at the end of __LINKEDIT: a code directory naming @ident (slot 0, when not null, no
     *  hashes) and an XML entitlements blob (slot 5). */
    private static byte[] machoWithSignature(String plistXml, String ident) {
        byte[] base = macho(), x = plistXml.getBytes(StandardCharsets.UTF_8);
        byte[] id = ident == null ? new byte[0] : (ident + "\0").getBytes(StandardCharsets.UTF_8);
        int n = ident == null ? 1 : 2, cdLen = ident == null ? 0 : 44 + id.length;
        int entLen = 8 + x.length, sigLen = 12 + 8 * n + cdLen + entLen;
        byte[] b = Arrays.copyOf(base, base.length + sigLen);
        int sig = base.length, at = 12 + 8 * n;
        be(b, sig, 0xfade0cc0);
        be(b, sig + 4, sigLen);
        be(b, sig + 8, n);
        if (ident != null) {
            be(b, sig + 12, 0);
            be(b, sig + 16, at);
            int cd = sig + at;
            be(b, cd, 0xfade0c02);
            be(b, cd + 4, cdLen);
            be(b, cd + 8, 0x20001);
            be(b, cd + 16, cdLen);       // hashOffset: no hashes
            be(b, cd + 20, 44);          // identOffset
            b[cd + 36] = 32;
            b[cd + 37] = 2;
            b[cd + 39] = 12;
            System.arraycopy(id, 0, b, cd + 44, id.length);
            at += cdLen;
        }
        be(b, sig + 12 + 8 * (n - 1), 5);
        be(b, sig + 16 + 8 * (n - 1), at);
        be(b, sig + at, 0xfade7171);
        be(b, sig + at + 4, entLen);
        System.arraycopy(x, 0, b, sig + at + 8, x.length);
        int le = 32 + 72 + 80;                 // __LINKEDIT's load command
        le(b, le + 48, b.length - 8192);
        int o = 32 + 72 + 80 + 72;             // a third load command: LC_CODE_SIGNATURE
        le(b, o, 0x1d);
        le(b, o + 4, 16);
        le(b, o + 8, sig);
        le(b, o + 12, sigLen);
        le(b, 16, 3);
        le(b, 20, o + 16 - 32);
        return b;
    }

    private static void be(byte[] b, int o, long v) {
        for (int i = 0; i < 4; i++) {
            b[o + i] = (byte) (v >>> (24 - 8 * i));
        }
    }

    /** The XML entitlements of a signed thin Mach-O, parsed. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> entitlementsOf(byte[] m) throws IOException {
        int n = (int) leU(m, 16), o = 32;
        for (int i = 0; i < n; i++) {
            if (leU(m, o) == 0x1d) {
                int sig = (int) leU(m, o + 8);
                int count = (int) beU(m, sig + 8);
                for (int k = 0; k < count; k++) {
                    if (beU(m, sig + 12 + 8 * k) == 5) {
                        int at = sig + (int) beU(m, sig + 16 + 8 * k), len = (int) beU(m, at + 4);
                        return (Map<String, Object>) Plist.parse(Arrays.copyOfRange(m, at + 8, at + len));
                    }
                }
                return null;
            }
            o += (int) leU(m, o + 4);
        }
        return null;
    }

    private static long leU(byte[] b, int o) {
        return (b[o] & 0xffL) | (b[o + 1] & 0xffL) << 8 | (b[o + 2] & 0xffL) << 16 | (b[o + 3] & 0xffL) << 24;
    }

    private static long beU(byte[] b, int o) {
        return (b[o] & 0xffL) << 24 | (b[o + 1] & 0xffL) << 16 | (b[o + 2] & 0xffL) << 8 | (b[o + 3] & 0xffL);
    }

    /** The identifier in a signed thin Mach-O's code directory (slot 0). */
    private static String identOf(byte[] m) {
        int n = (int) leU(m, 16), o = 32;
        for (int i = 0; i < n; i++) {
            if (leU(m, o) == 0x1d) {
                int sig = (int) leU(m, o + 8), count = (int) beU(m, sig + 8);
                for (int k = 0; k < count; k++) {
                    if (beU(m, sig + 12 + 8 * k) == 0) {
                        int cd = sig + (int) beU(m, sig + 16 + 8 * k), z = cd + (int) beU(m, cd + 20), e = z;
                        while (m[e] != 0) {
                            e++;
                        }
                        return new String(m, z, e - z, StandardCharsets.UTF_8);
                    }
                }
            }
            o += (int) leU(m, o + 4);
        }
        return null;
    }

    // GTA SA 2.2.21's decrypted gtasa names its dumper ("DumpedPart64") as its identifier. A bundle's own executable is signed
    // with the bundle's identifier, as codesign does; any other file keeps the old one.
    @Test
    public void aBundlesExecutableTakesTheBundlesIdentifier() throws IOException {
        String xml = "<plist version=\"1.0\"><dict><key>application-identifier</key><string>X.com.rockstargames.gta3sa</string>"
                + "</dict></plist>";
        File in = new File(tmp, "gtasa.in"), out = new File(tmp, "gtasa");
        Files.write(in.toPath(), machoWithSignature(xml, "DumpedPart64"));
        IpaSign.Context own = new IpaSign.Context("com.rockstargames.gta3sa");
        own.bundleIdent = true;
        IpaSign.sign(in, out, own);
        assertEquals("com.rockstargames.gta3sa", identOf(Files.readAllBytes(out.toPath())));
        IpaSign.sign(in, out, new IpaSign.Context("libfoo.dylib"));
        assertEquals("DumpedPart64", identOf(Files.readAllBytes(out.toPath())));

        // through Ipa27: the app's executable gets CFBundleIdentifier, whatever its old signature said
        File dir = new File(tmp, "ipa");
        Ipa27.Item it = add(dir, ipa("com.example.t", machoWithSignature(xml, "DumpedPart64")));
        assertEquals(1, it.signed);
        byte[] exe = new byte[(int) it.files.get(0).size];
        try (RandomAccessFile f = new RandomAccessFile(Ipa27.inbox(dir), "r")) {
            f.seek(it.files.get(0).offset);
            f.readFully(exe);
        }
        assertEquals("com.example.t", identOf(exe));
    }

    // GTA SA 2.2.21's gtasa (an .ipa made for TrollStore) claims platform-application and private entitlements; AMFI then held it
    // to the launch constraints of Apple's own programs and refused every launch. Its new signature keeps the app's own
    // entitlements only, get-task-allow off.
    @Test
    public void systemOnlyEntitlementsAreLeftOut() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<plist version=\"1.0\">\n<dict>\n"
                + "<key>application-identifier</key><string>EXH3AZXVKG.com.rockstargames.gta3sa</string>\n"
                + "<key>aps-environment</key><string>production</string>\n"
                + "<key>com.apple.developer.team-identifier</key><string>EXH3AZXVKG</string>\n"
                + "<key>com.apple.private.skip-library-validation</key><true/>\n"
                + "<key>get-task-allow</key><true/>\n"
                + "<key>keychain-access-groups</key><array><string>EXH3AZXVKG.rockstar</string></array>\n"
                + "<key>platform-application</key><true/>\n"
                + "<key>run-unsigned-code</key><true/>\n"
                + "</dict>\n</plist>\n";
        File in = new File(tmp, "gtasa.in"), out = new File(tmp, "gtasa");
        Files.write(in.toPath(), machoWithEntitlements(xml));
        IpaSign.Result r = IpaSign.sign(in, out, new IpaSign.Context("com.rockstargames.gta3sa"));
        assertEquals(3, r.systemOff);
        assertTrue(r.taskAllowOff);
        Map<String, Object> e = entitlementsOf(Files.readAllBytes(out.toPath()));
        assertEquals(Arrays.asList("application-identifier", "aps-environment", "com.apple.developer.team-identifier",
                "get-task-allow", "keychain-access-groups"), new ArrayList<>(e.keySet()));
        assertEquals(Boolean.FALSE, e.get("get-task-allow"));
        assertEquals("EXH3AZXVKG.com.rockstargames.gta3sa", e.get("application-identifier"));

        // an App Store app's (GTA V 0.5's) entitlements: nothing left out
        Files.write(in.toPath(), machoWithEntitlements("<plist version=\"1.0\"><dict>"
                + "<key>application-identifier</key><string>4J34SDC2A3.com.NGC.GTAV</string>"
                + "<key>com.apple.developer.team-identifier</key><string>4J34SDC2A3</string>"
                + "<key>get-task-allow</key><true/></dict></plist>"));
        r = IpaSign.sign(in, out, new IpaSign.Context("com.NGC.GTAV"));
        assertEquals(0, r.systemOff);
        assertTrue(r.taskAllowOff);
        assertEquals(3, entitlementsOf(Files.readAllBytes(out.toPath())).size());
        assertFalse(IpaSign.systemOnly("com.apple.developer.kernel.increased-memory-limit"));
        assertTrue(IpaSign.systemOnly("com.apple.private.security.no-sandbox"));
    }

    private File ipa(String bundle, byte[] exe) throws IOException {
        File f = new File(tmp, "t.ipa");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            z.putNextEntry(new ZipEntry("Payload/T.app/"));
            z.closeEntry();
            z.putNextEntry(new ZipEntry("Payload/T.app/Info.plist"));
            z.write(("<plist version=\"1.0\"><dict><key>CFBundleIdentifier</key><string>" + bundle + "</string>"
                    + "<key>CFBundleExecutable</key><string>T</string><key>CFBundleShortVersionString</key><string>1.2</string>"
                    + "</dict></plist>").getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            z.putNextEntry(new ZipEntry("Payload/T.app/T"));
            z.write(exe);
            z.closeEntry();
            z.putNextEntry(new ZipEntry("Payload/T.app/data.bin"));
            z.write(new byte[5000]);
            z.closeEntry();
        }
        return f;
    }

    private Ipa27.Item add(File dir, File ipa) throws IOException {
        try (InputStream in = Files.newInputStream(ipa.toPath())) {
            return Ipa27.add(dir, in, ipa.length(), ipa.getName(), (w, p) -> { }, () -> false, () -> 100_000_000_000L);
        }
    }

    @Test
    public void queueInboxAndEnds() throws IOException {
        File dir = new File(tmp, "ipa");
        Ipa27.Item a = add(dir, ipa("com.test.a", macho()));
        assertEquals("com.test.a", a.bundle);
        assertEquals("1.2", a.version);
        assertEquals(1, a.signed);
        assertEquals(1, a.files.size());
        assertEquals("T", a.files.get(0).path);
        assertEquals(1, a.hashes.size());
        assertTrue(a.hashes.get(0).matches("[0-9a-f]{40} app/com.test.a/T"));
        File inbox = Ipa27.inbox(dir);
        assertTrue(inbox.isFile());
        assertEquals(0, inbox.length() % Ipa27.MiB);
        Ipa27.Item b = add(dir, ipa("com.test.b", macho()));
        // the header lists both, the .ipa bytes are where it says
        byte[] h = new byte[(int) Ipa27.HEADER];
        try (RandomAccessFile f = new RandomAccessFile(inbox, "r")) {
            f.readFully(h);
            int len = (h[12] & 0xff) | (h[13] & 0xff) << 8 | (h[14] & 0xff) << 16;
            String json = new String(h, 16, len, StandardCharsets.UTF_8);
            assertTrue(json.contains(a.id) && json.contains(b.id));
            assertEquals("ASOFTIPA", new String(h, 0, 8, StandardCharsets.US_ASCII));
            assertEquals(2, h[8]);
            IpaZip z = new IpaZip(f, b.ipaOffset, b.ipaSize);
            assertNotNull(z.find("Payload/T.app/T"));
            // the signed file: a Mach-O whose CDHash is the listed one
            File out = new File(tmp, "signed");
            byte[] s = new byte[(int) b.files.get(0).size];
            f.seek(b.files.get(0).offset);
            f.readFully(s);
            Files.write(out.toPath(), s);
            assertEquals(b.hashes.get(0).substring(0, 40), Ipa27.cdhash(s));
        }
        // the installer's lines: a ends installed, b failed; nothing waits, so the inbox goes
        assertNotNull(Ipa27.apply(dir, Ipa27.event("asoft-ipa: @ " + a.id + " installed com.test.a")));
        assertTrue(inbox.isFile());
        String said = Ipa27.apply(dir, Ipa27.event("asoft-ipa: @ " + b.id + " failed iOS has 0.1 GB free"));
        assertTrue(said, said.contains("iOS has 0.1 GB free"));
        assertFalse(inbox.exists());
        List<Ipa27.Item> q = Ipa27.load(dir);
        assertEquals(Ipa27.INSTALLED, q.get(0).state);
        assertEquals(Ipa27.FAILED, q.get(1).state);
        // a repeated end changes nothing; a failed one can be removed, an installed one not
        assertNull(Ipa27.apply(dir, Ipa27.event("asoft-ipa: @ " + a.id + " skip installed")));
        Ipa27.remove(dir, b.id);
        Ipa27.remove(dir, a.id);
        assertEquals(1, Ipa27.load(dir).size());
    }

    @Test
    public void notAnIpaLeavesNothing() throws IOException {
        File dir = new File(tmp, "ipa");
        File junk = new File(tmp, "junk.ipa");
        Files.write(junk.toPath(), new byte[3_000_000]);
        try {
            add(dir, junk);
            fail();
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("not a zip"));
        }
        assertFalse(Ipa27.inbox(dir).exists());
        assertTrue(Ipa27.load(dir).isEmpty());
    }

    @Test
    public void startSetsListTheDisksAndTheInbox() throws IOException {
        File root = new File(tmp, "hosted27");
        File image = HostedRun.image(root);
        image.mkdirs();
        for (String n : new String[] {"kernel.kc", "os.img", "systemos.img", "app.img", "data.seed"}) {
            Files.write(new File(image, n).toPath(), new byte[] {1});
        }
        Files.write(new File(image, HostedAddon.ADDON).toPath(), addon("addons/G.bundle/G"));
        Files.write(new File(image, HostedAddon.LIST).toPath(), "1111111111111111111111111111111111111111 addons/G.bundle/G\n"
                .getBytes(StandardCharsets.UTF_8));
        List<String> log = new ArrayList<>();
        assertTrue(Ipa27.startSets(root, () -> new byte[0], log::add).isEmpty());   // no apps: nothing
        File dir = Ipa27.dir(root);
        Ipa27.Item a = add(dir, ipa("com.test.a", macho()));
        // a part that is not the pinned one is refused, and the start goes on without the apps
        List<String> sets = Ipa27.startSets(root, () -> macho(), log::add);
        assertTrue(sets.isEmpty());
        assertTrue(log.toString(), log.get(log.size() - 1).contains("left out"));
        // the pinned part: the kernel link, then the set's disks in the engine's order and the inbox
        sets = Ipa27.startSets(root, Ipa27Test::asset, log::add);
        File k = new File(dir, "k");
        assertEquals(List.of("kernel=" + new File(k, "kernel.kc"), "disk=" + new File(image, "os.img"), "disk=" + new File(image, "systemos.img"),
                "disk=" + new File(image, "app.img"), "data-store=" + new File(HostedRun.data(root), "data.img") + "," + new File(image, "data.seed"),
                "disk=" + new File(image, "data.seed"), "disk=" + Ipa27.inbox(dir)), sets);
        assertTrue(Ipa27.inboxInUse);
        String list = new String(Files.readAllBytes(new File(k, HostedAddon.LIST).toPath()), StandardCharsets.UTF_8);
        assertTrue(list, list.startsWith("1111111111111111111111111111111111111111 addons/G.bundle/G\n" + Ipa27.INSTALLER_CDHASH + " "));
        assertTrue(list, list.contains(a.hashes.get(0)));
        // the rooted mode's files beside the queue
        assertEquals(a.hashes.get(0) + "\n", new String(Files.readAllBytes(new File(dir, Ipa27.ROOTED_LIST).toPath()), StandardCharsets.UTF_8));
        assertTrue(new File(dir, Ipa27.ROOTED_ADDON).isFile());
        Ipa27.runEnded(dir);
        assertFalse(Ipa27.inboxInUse);
        // a rooted session's lines, as its return leaves them: taken once, then gone
        Files.write(new File(dir, Ipa27.ROOTED_EVENTS + ".1796990000").toPath(), ("[ 1.0] asoft-ipa: @ - begin 1\n[ 2.0] asoft-ipa: @ " + a.id
                + " start T\n[ 9.0] asoft-ipa: @ " + a.id + " installed com.test.a\n").getBytes(StandardCharsets.UTF_8));
        String said = Ipa27.absorbRooted(dir, log::add);
        assertTrue(said, said.contains("is installed"));
        assertEquals(Ipa27.INSTALLED, Ipa27.load(dir).get(0).state);
        assertFalse(Ipa27.inbox(dir).exists());
        assertEquals("", Ipa27.absorbRooted(dir, log::add));
        // installed: the link stays (its trust), no disks
        sets = Ipa27.startSets(root, Ipa27Test::asset, log::add);
        assertEquals(List.of("kernel=" + new File(k, "kernel.kc")), sets);
        Ipa27.runEnded(dir);
    }

    // ---- a real .ipa, when asked for ----

    @Test
    public void signsARealIpa() throws IOException {
        String path = System.getenv("ASOFT_IPA27_SIGN"), outDir = System.getenv("ASOFT_IPA27_OUT");
        if (path == null || outDir == null) {
            return;
        }
        File out = new File(outDir);
        out.mkdirs();
        StringBuilder list = new StringBuilder();
        try (RandomAccessFile f = new RandomAccessFile(path, "r")) {
            IpaZip z = new IpaZip(f, 0, f.length());
            Ipa27.AppInfo a = Ipa27.appInfo(z);
            list.append("app ").append(a.app).append(' ').append(a.bundle).append(' ').append(a.exe).append(' ').append(a.name)
                    .append(" sdk ").append(a.sdk).append(" scenes ").append(a.scenes).append('\n');
            String prefix = "Payload/" + a.app + "/";
            for (IpaZip.Entry e : z.entries) {
                if (!e.name.startsWith(prefix) || e.isDir() || e.isLink() || e.usize < 32) {
                    continue;
                }
                byte[] magic = new byte[4];
                try (InputStream s = z.open(e)) {
                    s.read(magic);
                }
                if (!IpaSign.isMachoMagic(magic)) {
                    continue;
                }
                String rel = e.name.substring(prefix.length());
                File in = new File(out, rel.replace('/', '_') + ".in"), signed = new File(out, rel.replace('/', '_'));
                try (InputStream s = z.open(e); FileOutputStream o = new FileOutputStream(in)) {
                    s.transferTo(o);
                }
                long t0 = System.currentTimeMillis();
                IpaSign.Result r = IpaSign.sign(in, signed, contextFor(z, prefix, rel));
                in.delete();
                list.append(rel).append(' ').append(r == null ? "-" : String.join(",", r.cdhashes)).append(' ')
                        .append(r == null ? "" : r.why.replace(' ', '_') + " drop=" + r.entsDropped + " noget=" + r.taskAllowOff)
                        .append(" ms=").append(System.currentTimeMillis() - t0).append('\n');
            }
        }
        Files.write(new File(out, "hashes.txt").toPath(), list.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static IpaSign.Context contextFor(IpaZip z, String prefix, String rel) throws IOException {
        java.lang.reflect.Method m;
        try {
            m = Ipa27.class.getDeclaredMethod("context", IpaZip.class, String.class, String.class);
            m.setAccessible(true);
            return (IpaSign.Context) m.invoke(null, z, prefix, rel);
        } catch (ReflectiveOperationException e) {
            throw new IOException(e);
        }
    }
}
