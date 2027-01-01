package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.Inflater;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The iPhone Duo's setup: its plan, what it refuses, and the files it makes (nothing of Apple's in here: the inputs are made up). */
public class HostedDuoSetupTest {
    private static final File PLAN = new File("../setup/hosted-duo.json");
    private static final HostedSystem DUO = HostedSystem.DUO;

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static String text() throws IOException {
        return new String(Files.readAllBytes(PLAN.toPath()), StandardCharsets.UTF_8);
    }

    private static HostedSetupPlan plan() throws IOException {
        return HostedSetupPlan.load(PLAN);
    }

    private static void refused(String json, String why) {
        IOException e = assertThrows(IOException.class, () -> HostedSetupPlan.parse(json));
        assertTrue(e.getMessage(), e.getMessage().contains(why));
    }

    private static String last(String t, String from, String to) {
        int at = t.lastIndexOf(from);
        assertTrue(from, at >= 0);
        return t.substring(0, at) + to + t.substring(at + from.length());
    }

    // -- the plan

    @Test
    public void thePlanIsTheDuos() throws IOException {
        HostedSetupPlan p = plan();
        assertSame(DUO, p.system);
        assertEquals("24C69", p.build);
        assertEquals("27.3", p.version);
        assertEquals("iPhone19,4", p.device);
        assertEquals("setup/hosted-duo.json", PhoneSetupHosted.planAsset(DUO));
        // the images and the small members, and no whole IPSW (14.4 GB)
        assertTrue(p.url, p.url.contains("iPhone19,4_27.3_24C69"));
        assertTrue("" + p.downloadBytes(), p.downloadBytes() > 12.5e9 && p.downloadBytes() < 12.7e9);
        assertEquals("the kernel is prelinked against v54 of the same build", "24C69", p.kernelBuild());
        assertTrue(HostedKernelJob.profile(p).endsWith("ios-27.3-24C69/profile.toml"));
        assertTrue(HostedBootWords.hasVm16k(p.kernelKit.bootWords.words));
        assertTrue(PhoneSetupHosted.kitFetched(p));
        assertEquals("hosted/hostedduo-kernel-kit-24C69-smooth.tar.gz.asset", PhoneSetupHosted.assetName(p.kernelKit.kit.url));
        // the add-on in the kit is without launchd's job cache, which is Apple's
        for (HostedSetupPlan.KitFile f : p.kernelKit.kit.files) {
            assertFalse(f.path, f.path.contains("launchd") || f.path.contains("identity"));
        }
    }

    @Test
    public void theDeviceStepComesBeforeTheKernelThatDropsTheKit() throws IOException {
        List<String> ids = new ArrayList<>();
        for (String[] s : HostedSetupWords.steps(DUO, plan())) {
            ids.add(s[0]);
        }
        assertEquals(Arrays.asList("fetch", "decrypt", "hashes", "verify", "kit", "seed", "device", "kernel", "manifest"), ids);
        assertSame(DUO, SetupService.hostedStep("hostedduo:device"));
        assertFalse(SetupService.pausable("hostedduo:device"));
        assertTrue(SetupService.pausable("hostedduo:fetch"));
    }

    @Test
    public void tablesOfAnotherImageKernelOrBuildAreRefused() throws IOException {
        String t = text();
        HostedDuoPlan d = plan().needDuo();
        String z = "0".repeat(64);
        // (the block is the last place each value is in)
        refused(last(t, "\"hashes\": \"" + d.madeHashes, "\"hashes\": \"" + z), "another systemos.img");
        refused(last(t, "\"kernel\": \"" + plan().kernelKit.kernel.sha256, "\"kernel\": \"" + z), "another kernel");
        refused(last(t, "\"cacheUuid\": \"", "\"cacheUuid\": \"x"), "cacheUuid");
        refused(last(t, "\"to\": \"cfg/cache.x1islands\"", "\"to\": \"cfg/other\""), "not at its place");
        refused(last(t, "\"file\": \"device/cache-x1.dpcm\"", "\"file\": \"device/none\""), "not a file of the kernel kit");
        refused(last(t, "\"from\": \"devicetree\"", "\"from\": \"os\""), "one of the plan's inputs");
        refused(last(t, "\"duo\": {", "\"due\": {"), "no \"duo\" block");
        String ios = new String(Files.readAllBytes(new File("../setup/hosted27.json").toPath()), StandardCharsets.UTF_8);
        refused(ios.replaceFirst("\\{", "{\"duo\": {}, "), "only the iPhone Duo's");
    }

    // -- the step's own checks

    private HostedSetupCore.Env env(File root, List<String> cleared) throws IOException {
        SetupProgress p = new SetupProgress() {
            @Override
            public void step(String step, int pct, String text) {
            }

            @Override
            public void fetch(List<IpswFetch.Item> items, IpswFetch f) {
            }

            @Override
            public void log(String line) {
            }
        };
        return new HostedSetupCore.Env(root, plan(), p, () -> false, new IpswFetch[1], null, null, cleared::add, "none");
    }

    @Test
    public void anImageTheTablesWereNotMadeForStopsTheStepBeforeAnyFile() throws IOException {
        File root = tmp.newFolder(), image = new File(root, "image");
        assertTrue(image.mkdirs());
        List<String> cleared = new ArrayList<>();
        HostedSetupCore.Env e = env(root, cleared);
        // no list: the hashes are made again
        assertThrows(HostedSetupCore.Refetch.class, () -> HostedDuoSetup.run(e, null));
        assertTrue(cleared.contains("hashes"));
        Files.write(new File(image, "systemos.img.hashes").toPath(), new byte[] {1, 2, 3});
        IOException x = assertThrows(IOException.class, () -> HostedDuoSetup.run(e, null));
        assertTrue(x.getMessage(), x.getMessage().contains("made for another systemos.img"));
        for (File f : HostedDuoPlan.made(root)) {
            assertFalse(f.getPath(), f.exists());
        }
        assertFalse(new File(root, "setup").exists());
    }

    private File file(byte[] b) throws IOException {
        File f = tmp.newFile();
        Files.write(f.toPath(), b);
        return f;
    }

    private static byte[] table(HostedDuoPlan d, String uuid) {
        return ("asoft-cachetab 1\nbuild " + d.madeBuild + "\nimage " + d.madeImage + "\nimage-hashes " + d.madeHashes + "\ncache-uuid " + uuid
                + "\nfixup " + d.fixup + "\n").getBytes(StandardCharsets.US_ASCII);
    }

    @Test
    public void aTableSaysWhatItIsFor() throws IOException {
        HostedDuoPlan d = plan().needDuo();
        HostedDuoPlan.Item tab = d.item(HostedDuoPlan.CACHE_TABLE), isl = d.item(HostedDuoPlan.ISLANDS), map = d.item(HostedDuoPlan.CODE_MAP);
        HostedDuoSetup.checkTable(file(table(d, d.cacheUuid)), tab, d);
        IOException x = assertThrows(IOException.class, () -> HostedDuoSetup.checkTable(file(table(d, "00".repeat(16))), tab, d));
        assertTrue(x.getMessage(), x.getMessage().contains("cache-uuid"));
        byte[] h = new byte[64];
        System.arraycopy("XISL\1".getBytes(StandardCharsets.ISO_8859_1), 0, h, 0, 5);
        x = assertThrows(IOException.class, () -> HostedDuoSetup.checkTable(file(h), isl, d));
        assertTrue(x.getMessage(), x.getMessage().contains("another shared cache"));
        System.arraycopy(Unpack.hex(d.cacheUuid), 0, h, 40, 16);
        HostedDuoSetup.checkTable(file(h), isl, d);
        assertThrows(IOException.class, () -> HostedDuoSetup.checkTable(file(h), map, d));
        assertThrows(IOException.class, () -> HostedDuoSetup.checkTable(file(new byte[3]), isl, d));
    }

    @Test
    public void aStartRefusesATableOfOtherImages() throws IOException {
        HostedDuoPlan d = plan().needDuo();
        File image = tmp.newFolder();
        assertNull("a set without one", HostedDuo.tablesRefusal(image));
        Files.write(new File(image, HostedDuo.CACHE_TABLE).toPath(), table(d, d.cacheUuid));
        assertNull("no manifest to compare with", HostedDuo.tablesRefusal(image));
        String m = "{\"files\": [{\"path\": \"systemos.img.hashes\", \"size\": 1, \"sha256\": \"%s\"}]}";
        Files.write(new File(image, HostedImage.MANIFEST).toPath(), String.format(m, d.madeHashes).getBytes(StandardCharsets.UTF_8));
        assertNull(HostedDuo.tablesRefusal(image));
        String[] why = {null};
        assertNull(HostedDuo.cacheFile(image, false, "asoft-vm-16k=1", "", Collections.emptyList(), why));
        assertTrue(why[0], why[0].contains("turned off"));
        assertNull(HostedDuo.cacheFile(image, true, "a=1", "", Collections.emptyList(), why));
        assertTrue(why[0], why[0].contains("kernel"));
        Files.write(new File(image, HostedImage.MANIFEST).toPath(), String.format(m, "1".repeat(64)).getBytes(StandardCharsets.UTF_8));
        assertTrue(HostedDuo.tablesRefusal(image).contains("other system files"));
    }

    // -- the identity

    private static HostedDuoIdentity.Node node(String name, String... props) {
        HostedDuoIdentity.Node n = new HostedDuoIdentity.Node();
        n.add("name", (name + "\0").getBytes(StandardCharsets.US_ASCII));
        for (String p : props) {
            n.add(p, new byte[] {1, 2, 3, 4, 5});
        }
        return n;
    }

    @Test
    public void theIdentityKeepsTheModelAndNoDevicesNumbers() throws IOException {
        HostedDuoIdentity.Node root = node("device-tree", "model", "target-type", "compatible", "target-sub-type", "serial-number", "extra"),
                product = node("product", "udid-version", "unique-chip-id", "graphics"), d0 = node("display0", "w"), d1 = node("display1", "w");
        product.props.add(new HostedDuoIdentity.Prop("filled", new byte[4], true));
        product.kids.addAll(Arrays.asList(d0, node("other"), d1));
        root.kids.add(product);
        root.kids.add(node("baseband", "imei", "kind"));
        byte[] made = HostedDuoIdentity.make(HostedDuoIdentity.flat(root));
        HostedDuoIdentity.Node r = HostedDuoIdentity.parse(made);
        List<String> names = new ArrayList<>();
        r.props.forEach(p -> names.add(p.name));
        assertEquals(Arrays.asList("name", "model", "target-type", "compatible", "target-sub-type", "#address-cells", "#size-cells"), names);
        HostedDuoIdentity.Node p = r.child("product");
        assertEquals(2, p.kids.size());
        assertTrue(p.get("udid-version") != null && p.get("graphics") != null && p.get("unique-chip-id") == null && p.get("filled") == null);
        assertNull(r.child("baseband").get("imei"));
        // the same bytes when it is read and written again
        assertArrayEquals(made, HostedDuoIdentity.flat(r));
        // another device's tree, a cut one, and one with bytes after its end
        product.kids.remove(d1);
        assertThrows(IOException.class, () -> HostedDuoIdentity.make(HostedDuoIdentity.flat(root)));
        assertThrows(IOException.class, () -> HostedDuoIdentity.parse(Arrays.copyOf(made, made.length - 1)));
        assertThrows(IOException.class, () -> HostedDuoIdentity.parse(Arrays.copyOf(made, made.length + 4)));
        assertThrows(IOException.class, () -> HostedDuoIdentity.parse(new byte[] {-1, -1, -1, 127, 0, 0, 0, 0}));
    }

    // -- launchd's jobs and the add-on

    private static Map<Object, Object> job(String label) {
        Map<Object, Object> j = new LinkedHashMap<>();
        j.put("Label", label);
        j.put("RunAtLoad", Boolean.TRUE);
        j.put("KeepAlive", Boolean.TRUE);
        j.put("LaunchEvents", new LinkedHashMap<>(Collections.singletonMap("\u00e9v", 70000L)));
        j.put("Nice", -5L);
        return j;
    }

    private static byte[] cache(String... labels) throws IOException {
        Map<Object, Object> daemons = new LinkedHashMap<>(), top = new LinkedHashMap<>();
        for (String l : labels) {
            daemons.put("/System/Library/LaunchDaemons/" + l + ".plist", job(l));
        }
        top.put("LaunchDaemons", daemons);
        top.put("Data", new byte[] {1, 2, 3});
        return LaunchdJobs.write(top);
    }

    @Test
    public void theListedJobsWaitUntilTheyAreAsked() throws IOException {
        byte[] in = cache("a", "b", "c", "d");
        LaunchdJobs.Result r = LaunchdJobs.edit(in, "# list\na\nkeep-events b   # its events stay\nenv c K=V=1\nmissing\n");
        assertEquals(3, r.changes);
        Map<?, ?> top = (Map<?, ?>) LaunchdJobs.read(r.plist), daemons = (Map<?, ?>) top.get("LaunchDaemons");
        List<Map<?, ?>> j = new ArrayList<>();
        daemons.values().forEach(v -> j.add((Map<?, ?>) v));
        assertEquals(new LinkedHashMap<>(Map.of("Label", "a", "Nice", -5L)), j.get(0));
        assertTrue(j.get(1).containsKey("LaunchEvents") && !j.get(1).containsKey("RunAtLoad") && !j.get(1).containsKey("KeepAlive"));
        assertEquals(Collections.singletonMap("K", "V=1"), j.get(2).get("EnvironmentVariables"));
        assertEquals(job("d"), j.get(3));
        assertArrayEquals(new byte[] {1, 2, 3}, (byte[]) top.get("Data"));
        assertArrayEquals("no change: the same bytes", in, LaunchdJobs.edit(in, "").plist);
        assertThrows(IOException.class, () -> LaunchdJobs.edit(in, "com.apple.SpringBoard\n"));
        assertThrows(IOException.class, () -> LaunchdJobs.edit(in, "two words here too\n"));
        assertThrows(IOException.class, () -> LaunchdJobs.edit(Arrays.copyOf(in, in.length - 5), "a"));
        assertThrows(IOException.class, () -> LaunchdJobs.edit("<plist/>".getBytes(StandardCharsets.US_ASCII), "a"));
    }

    private static byte[] emptyAddon() {
        return ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).put("NGPUADD2".getBytes(StandardCharsets.US_ASCII)).putInt(0).putInt(0).putLong(24).array();
    }

    @Test
    public void theAddOnGetsTheCacheAndItsNote() throws Exception {
        byte[] plist = cache("a", "b"), addon = LaunchdJobs.addon(emptyAddon(), plist, "note\n");
        ByteBuffer b = ByteBuffer.wrap(addon).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(2, b.getInt(8));
        assertEquals(addon.length, b.getLong(16));
        int nameLen = b.getInt(24), packed = (int) b.getLong(40), at = 48 + (nameLen + 7 & ~7);
        assertEquals("xpc/launchd.plist\0", new String(addon, 48, nameLen, StandardCharsets.UTF_8));
        assertEquals(plist.length, b.getLong(32));
        Inflater inf = new Inflater();
        inf.setInput(addon, at, packed);
        byte[] out = new byte[plist.length];
        assertEquals(plist.length, inf.inflate(out));
        inf.end();
        assertArrayEquals(plist, out);
        // a second cache, and what is no add-on
        assertThrows(IOException.class, () -> LaunchdJobs.addon(addon, plist, ""));
        assertThrows(IOException.class, () -> LaunchdJobs.addon(new byte[40], plist, ""));
        ByteArrayOutputStream longer = new ByteArrayOutputStream();
        longer.write(emptyAddon());
        longer.write(0);
        assertThrows(IOException.class, () -> LaunchdJobs.addon(longer.toByteArray(), plist, ""));
    }

    // -- room, words, and a set that is there

    @Test
    public void theNeedCountsTheEncryptedImagesThatAreStillThere() throws IOException {
        HostedSetupPlan p = plan();
        double fetch = HostedSetupWords.addGB(DUO, p, "fetch"), decrypt = HostedSetupWords.addGB(DUO, p, "decrypt");
        assertEquals(12.6, fetch, 0.05);
        // both images decrypted less the two encrypted files they replace
        assertEquals((11486101504L + 6360662016L - 10066329600L - 2483027968L) / 1e9, decrypt, 0.011);
        long all = HostedSetupWords.needBytes(DUO, p, s -> false), afterFetch = HostedSetupWords.needBytes(DUO, p, s -> s.equals("fetch"));
        assertEquals(fetch * 1e9, all - afterFetch, 2);
        // at the start, room for the encrypted and the decrypted bytes together and the seed's work
        assertTrue("" + all, all > (fetch + decrypt + 1.4 + HostedSetupWords.MARGIN_GB) * 1e9 && all < 28e9);
        assertEquals("what a paused download has is not asked for twice", all - 5_000_000_000L,
                HostedSetupWords.lessOnDisk(DUO, p, all, 5_000_000_000L));
        assertEquals(0, HostedSetupWords.needBytes(DUO, p, s -> true));
    }

    @Test
    public void whatIsOnTheDiskIsNotAskedForTwice() throws IOException {
        HostedSetupPlan p = plan();
        long need = HostedSetupWords.needBytes(DUO, p, s -> false), afterFetch = HostedSetupWords.needBytes(DUO, p, s -> s.equals("fetch"));
        long aea = 10066329600L + 2483027968L, images = 11486101504L + 6360662016L;
        assertEquals(need, HostedSetupWords.lessMade(p, need, "fetch", 0, 0));
        assertEquals(need - 5_000_000_000L, HostedSetupWords.lessMade(p, need, "fetch", 5_000_000_000L, 0));
        // both images pushed from a PC: only what the steps after the decrypt take, and the small members
        long rest = HostedSetupWords.lessMade(p, need, "fetch", 0, images);
        assertTrue("" + rest, rest > 5e9 && rest < 5.5e9);
        // the download is done and nothing decrypted: all of the decrypt's room; half way: what is left of it; at its end: none
        assertEquals(afterFetch, HostedSetupWords.lessMade(p, afterFetch, "decrypt", aea, 0));
        assertEquals(afterFetch - 1_000_000_000L, HostedSetupWords.lessMade(p, afterFetch, "decrypt", aea - 4_000_000_000L, 5_000_000_000L));
        assertEquals(afterFetch - 5.3e9, HostedSetupWords.lessMade(p, afterFetch, "decrypt", 0, images), 2e7);
        assertEquals(7L, HostedSetupWords.lessMade(p, 7L, "seed", 0, images));
    }

    @Test
    public void theWordsAreTheDuos() throws IOException {
        HostedSetupPlan p = plan();
        for (String w : new String[] {HostedSetupWords.details(DUO, p), HostedSetupWords.details(DUO, null), HostedSetupWords.storeNote(DUO, 5L << 30),
                HostedSetupWords.removeText(DUO, "19 GB", true, 5L << 30), HostedSetupWords.removeText(DUO, "19 GB", false, 0),
                HostedSetupWords.idleInfo(DUO, p), HostedSetupWords.sectionName(DUO), HostedSetupText.banner(DUO, true)}) {
            assertFalse(w, w.contains("Mac") || w.contains("account") || w.contains("iOS 27.0.1") || w.contains("Not ready yet"));
        }
        assertTrue(HostedSetupWords.details(DUO, p), HostedSetupWords.details(DUO, p).contains("about 19 GB"));
        assertEquals("12.6 GB from Apple, about an hour", HostedSetupWords.downloadLine(DUO, p));
        assertTrue(HostedSetupText.panelDetail(DUO, false, HostedSetupText.NOTHING, "x").contains("about 13 GB"));
        assertEquals("OS image (iOS itself)", HostedSetupText.memberName(DUO, "os", "x"));
        assertEquals("Setting up iPhone Duo", SetupService.title("hostedduo", false));
        assertEquals(SetupActivity.PICK_KERNEL_DUO, SetupActivity.pickCode(DUO, false));
        assertEquals(SetupActivity.PICK_KERNEL_HASHES_DUO, SetupActivity.pickCode(DUO, true));
        assertTrue(HostedKit.isNotPublished(HostedKit.kernelNotPublished(DUO) + " (404)"));
    }

    @Test
    public void theCardOffersSetUp() {
        HostedSetupHome.Facts f = new HostedSetupHome.Facts();
        f.system = DUO;
        f.imageProblem = HostedSetupText.NOTHING + " in x";
        HostedSetupHome.Line l = HostedSetupHome.line(f);
        assertEquals("Not set up on this phone", l.status);
        assertEquals("Set up", l.button);
        assertEquals(HostedSetupHome.Action.OPEN_SETUP, l.action);
        // a whole set, made here or put there from a PC, has the card's own states: nothing to set up
        f.setWhole = true;
        assertNull(HostedSetupHome.line(f));
        assertTrue(HostedSetupStart.runRefusal(DUO, true, false, null).contains("already set up"));
        SystemLine line = SystemLine.of(SystemLine.Kind.NOT_THERE, DUO.name, "", "Set up", 0, true, false);
        assertTrue(line.text(), line.text().contains("Not on this phone yet"));
    }

    @Test
    public void aStoreOfAnotherSeedStopsTheSetupBeforeTheDownload() throws IOException {
        HostedSetupPlan p = plan();
        File root = tmp.newFolder(), data = HostedRun.data(root);
        assertNull("no data here", PhoneSetupHosted.seedRefusal(root, p));
        assertTrue(data.mkdirs());
        Files.write(HostedData.store(data).toPath(), new byte[4096]);
        assertTrue(PhoneSetupHosted.seedRefusal(root, p).contains("iPhone Duo has data"));
        HostedStoreSeed.write(data, "1".repeat(64));
        String no = PhoneSetupHosted.seedRefusal(root, p);
        assertTrue(no, no.contains("nothing was changed"));
        HostedStoreSeed.write(data, p.seed.expectFor(p.seed.roottweakArgs).seedSha256);
        assertNull("the hand-made set's store has this seed", PhoneSetupHosted.seedRefusal(root, p));
    }

    @Test
    public void whatTheStepMakesIsKnownToACancel() {
        List<String> names = HostedDuoPlan.made();
        assertEquals(8, names.size());
        assertTrue(names.containsAll(Arrays.asList("cfg/duo.conf", "cfg/cache-x1.dpcm", "cfg/cache.x1islands", "cfg/identity.adt", "cfg/device.made",
                "image/kernel.kc.cachetab", "image/kernel.kc.gpuaddon", "image/kernel.kc.gpuaddon.cdhashes")));
    }

    /** The Duo has no rooted mode: its finished update says nothing of it, also on a phone where root was given before. */
    @Test
    public void theDuosUpdateSaysNothingOfTheRootedMode() {
        assertEquals(HostedUpdate.done(HostedSystem.DUO) + ".", HostedUpdate.doneText(HostedSystem.DUO, true));
        assertTrue(HostedUpdate.doneText(HostedSystem.IOS27, true).contains("rooted mode"));
    }
}
