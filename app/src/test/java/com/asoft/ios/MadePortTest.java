package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.Test;

/**
 * The port the app makes up for a phone that has none (MadePort, MadeUp): built from sample phones, read by the same code as a
 * file, written as a port.conf, beaten by a real port, refused by a failed floor, stopped or warned by the flags file, told in the
 * words the person reads, and asked about once after the session.
 */
public class MadePortTest {
    @After
    public void forget() {
        MadeUp.forget();
        PortRemote.remember(null);
    }

    private static RootedDevice.Phone phone(String m, String d, String s) {
        return new RootedDevice.Phone(m, d, s);
    }

    private static MadePort.Result build(RootedDevice.Phone p, String maker, MadePort.Panel panel, MadePort.Clocks clocks) throws IOException {
        PortSchema schema = PortSchema.parse(PortFiles.schema());
        return MadePort.build(p, maker, panel, clocks, "", PortFiles.schema(), PortFiles.readLayers(schema));
    }

    private static MadePort.Result build(RootedDevice.Phone p, String maker, MadePort.Panel panel) throws IOException {
        return build(p, maker, panel, MadePort.Clocks.NONE);
    }

    private static final MadePort.Panel PANEL = new MadePort.Panel(1440, 3120, 120);

    // ---- the port made from sample phones ----

    @Test
    public void aXiaomiGetsAPortOfItsOwnValues() throws IOException {
        MadePort.Result r = build(phone("23127PN0CG", "shennong", "SM8650"), "QTI", PANEL);
        assertNull(r.refusal);
        PortFile p = r.port;
        assertTrue(p.auto);
        assertEquals("device/auto/shennong/port.toml", p.path);
        assertEquals(Arrays.asList("23127PN0CG"), p.modelPrefixes);
        assertEquals("shennong", p.device);
        assertEquals("SM8650", p.soc);
        assertEquals(Arrays.asList(1440, 3120, 120, 3), Arrays.asList(p.width, p.height, p.hz, p.scale));
        assertEquals("23127PN0CG", p.name);
        assertEquals("experimental", p.tier);
        assertFalse(p.hasTestedSdk());
        assertEquals(Arrays.asList("soc/qcom/_family"), p.uses);
        assertTrue(p.reviewed.isEmpty());
        assertEquals(1, p.revision);
        assertFalse(p.fromGithub());
        for (String row : PortFile.STATUS_ROWS) {
            assertEquals("untested", p.status.get(row));
        }
        assertTrue(p.notes.isEmpty());
        // the Qualcomm layer's zone names came with it; nothing of the Samsung layer
        assertEquals("cpu-,cpuss-", p.conf.get("thermal.zone_cpu"));
        assertEquals("", p.conf.get("back.launcher"));
    }

    @Test
    public void aOnePlusWithAnUpperCaseDeviceNameKeepsItsCase() throws IOException {
        MadePort.Result r = build(phone("PJD110", "OP594DL1", "SM8650"), "Qualcomm", PANEL);
        assertNull(r.refusal);
        assertEquals("OP594DL1", r.port.device);
        assertEquals("device/auto/OP594DL1/port.toml", r.port.path);
        assertEquals("auto/OP594DL1", r.port.conf.get("port.id"));
        assertEquals("OP594DL1", r.port.conf.get("port.device"));
    }

    @Test
    public void aModelWithASpaceGivesItsLongestLeadingPart() throws IOException {
        MadePort.Result r = build(phone("Fairphone 6", "FP6x", "SM7635"), "QTI", PANEL);
        assertNull(r.refusal);
        assertEquals(Arrays.asList("Fairphone"), r.port.modelPrefixes);
        assertEquals("Fairphone 6", r.port.name);
        // the phone's own model starts with the prefix, which is what the port is found by
        assertTrue("Fairphone 6".startsWith(r.port.modelPrefixes.get(0)));
        assertEquals("Fairphone", MadePort.modelPrefix("Fairphone 6"));
        assertEquals("SM-S938B", MadePort.modelPrefix("SM-S938B"));
        assertEquals("ab", MadePort.modelPrefix("ab cd"));
        assertNull(MadePort.modelPrefix("a b"));
        assertNull(MadePort.modelPrefix(" "));
        assertNull(MadePort.modelPrefix("_x"));
        assertEquals(31, MadePort.modelPrefix("abcdefghijklmnopqrstuvwxyz0123456789").length());
    }

    @Test
    public void aModelThatGivesNoPrefixIsRefusedWithAReason() throws IOException {
        MadePort.Result r = build(phone("a b", "dev1", "SM8650"), "QTI", PANEL);
        assertNull(r.port);
        assertTrue(r.refusal, r.refusal.contains("model name"));
        assertTrue(build(phone("Pixel 9", "tokay.x", "SM8650"), "QTI", PANEL).refusal.contains("device name"));
        assertTrue(build(phone("Pixel 9", "tokay", "Tensor G4"), "Google", PANEL).refusal.contains("chip"));
        assertTrue(build(phone("Pixel 9", "tokay", ""), "Google", PANEL).refusal.contains("chip"));
        assertTrue(build(phone("Pixel 9", "tokay", "SM8650"), "QTI", new MadePort.Panel(100, 3120, 120)).refusal.contains("display"));
    }

    @Test
    public void aNonQualcommSocGetsNoLayerAndNoNodeNames() throws IOException {
        MadePort.Result r = build(phone("CPH2655", "OP6xx", "MT6991"), "Mediatek", PANEL);
        assertNull(r.refusal);
        assertTrue(r.port.uses.isEmpty());
        assertEquals("", r.port.conf.get("thermal.zone_cpu"));
        assertEquals("", r.port.conf.get("gpu.dev"));
        assertFalse(r.toml.contains("uses"));
    }

    @Test
    public void thePortReadsUnderTheSchemaAndPortConfIsOneTheReaderTakes() throws IOException {
        PortSchema schema = PortSchema.parse(PortFiles.schema());
        MadePort.Result r = build(phone("23127PN0CG", "shennong", "SM8650"), "QTI", PANEL);
        // the text itself passes the schema as a device file
        PortFile.Result again = PortFile.parse(r.port.path, r.toml, schema, PortFiles.readLayers(schema));
        assertNotNull(again.problems.toString(), again.port);
        assertFalse(again.port.auto);
        // and PortConf's own reader takes what it wrote
        Map<String, String> conf = PortConf.parse(r.port.conf.text());
        assertNotNull(conf);
        assertEquals("auto/shennong", conf.get("port.id"));
        assertEquals("SM8650", conf.get("port.soc"));
        assertEquals("1440", conf.get("panel.width"));
        assertEquals("3120", conf.get("panel.height"));
        assertEquals("120", conf.get("panel.hz"));
        assertEquals("3", conf.get("panel.scale"));
        assertEquals("1", conf.get("port.format"));
        assertTrue(PortConf.checkText(r.port.conf.text()).isEmpty());
    }

    @Test
    public void noPlaceholderTheSchemaNeedsIsShownAsAMaintainer() throws IOException {
        PortFile p = build(phone("23127PN0CG", "shennong", "SM8650"), "QTI", PANEL).port;
        PortFlags f = PortFlags.of(p, 36, new PortRemote.Flag("held", null));
        String all = StartChoice.portNote(f) + StartChoice.blockedText(f) + StartChoice.warnText(PortFlags.of(p, 36, new PortRemote.Flag(null, "x")))
                + StartChoice.question(PortFlags.of(p, 36)) + PortStatusReport.portLine(p) + MadePort.portWords(p);
        assertFalse(all, all.toLowerCase().contains("maintainer"));
        assertFalse(all, all.contains(MadePort.RUNTIME));
        assertFalse(all, all.contains("marked experimental"));
    }

    // ---- the panel ----

    @Test
    public void thePanelIsThePhysicalSizeInPortraitAtTheHighestRate() {
        MadePort.Panel p = MadePort.panel(1440, 3120, new float[] {60f, 120.0001f, 90f});
        assertEquals(Arrays.asList(1440, 3120, 120), Arrays.asList(p.width, p.height, p.hz));
        MadePort.Panel l = MadePort.panel(3120, 1440, new float[] {60f});
        assertEquals(Arrays.asList(1440, 3120, 60), Arrays.asList(l.width, l.height, l.hz));
        assertEquals(240, MadePort.panel(1080, 2400, new float[] {400f}).hz);
        assertEquals(60, MadePort.panel(1080, 2400, new float[0]).hz);
        assertEquals(60, MadePort.panel(1080, 2400, null).hz);
        assertEquals(60, MadePort.panel(1080, 2400, new float[] {10f}).hz);
        assertEquals(144, MadePort.panel(1080, 2400, new float[] {144f, 60f}).hz);
    }

    // ---- a real port wins; who gets one ----

    @Test
    public void aRealPortAlwaysWinsOverAMadeUpOne() throws IOException {
        RootedDevice.Phone s25 = phone("SM-S938B", "pa3q", "SM8750");
        MadePort.Result r = build(s25, "QTI", PANEL);
        assertNull(r.refusal);
        MadeUp.accept(s25, r.port);
        PortFile real = RootedDevice.portOf(s25);
        assertNotNull(real);
        assertFalse(real.auto);
        assertEquals("Galaxy S25 Ultra", real.name);
        assertSame(real, RootedDevice.realPortOf(s25));
        assertFalse(RootedDevice.mayMakeUp(s25));
    }

    @Test
    public void aPhoneWithoutAPortGetsTheAcceptedOneOnlyForItself() throws IOException {
        RootedDevice.Phone x = phone("23127PN0CG", "shennong", "SM8650");
        assertNull(RootedDevice.portOf(x));
        assertTrue(RootedDevice.mayMakeUp(x));
        assertNotNull(RootedDevice.whyNot(x));
        PortFile made = build(x, "QTI", PANEL).port;
        MadeUp.accept(x, made);
        assertSame(made, RootedDevice.portOf(x));
        assertNull(RootedDevice.whyNot(x));
        assertTrue(RootedDevice.fits(x));
        assertFalse(RootedDevice.fitsRealPort(x));
        // another phone does not get it
        assertNull(RootedDevice.portOf(phone("23127PN0CG", "shennong", "SM8750")));
        assertNull(RootedDevice.portOf(phone("Other", "shennong", "SM8650")));
        assertNotNull(RootedDevice.whyNot(phone("Other", "shennong", "SM8650")));
    }

    @Test
    public void theFolderAutoIsRefusedToARealPort() throws IOException {
        String made = build(phone("23127PN0CG", "shennong", "SM8650"), "QTI", PANEL).toml;
        Map<String, String> files = new HashMap<>(PortFiles.all());
        files.put("device/auto/shennong/port.toml", made);
        PortCatalog c = PortCatalog.of(PortFiles.schema(), files);
        for (PortFile p : c.ports) {
            assertFalse(p.path, p.path.startsWith("device/auto/"));
        }
        boolean named = false;
        for (String line : c.problems) {
            named |= line.startsWith("device/auto/shennong/port.toml") && line.contains("auto");
        }
        assertTrue(c.problems.toString(), named);
        // none of the build's ports is in it
        for (PortFile p : PortCatalog.builtin().ports) {
            assertFalse(PortRemote.key(p), PortRemote.key(p).startsWith("auto/"));
        }
        // nor one read from GitHub
        Map<String, String> fetched = new HashMap<>();
        fetched.put("device/auto/shennong/port.toml", made);
        PortCatalog m = PortCatalog.merged(PortFiles.schema(), PortFiles.all(), fetched, 1_700_000_000_000L);
        assertEquals(PortCatalog.builtin().ports.size(), m.ports.size());
    }

    @Test
    public void theKeysOfMadeUpPortsCannotBeThoseOfARealOne() throws IOException {
        PortFile made = build(phone("23127PN0CG", "shennong", "SM8650"), "QTI", PANEL).port;
        assertEquals("auto/shennong-SM8650", PortRemote.key(made));
        assertEquals("auto/shennong-SM8650", MadePort.flagKey(phone("23127PN0CG", "shennong", "SM8650")));
        assertEquals("auto/all", MadePort.ALL_KEY);
        assertNull(MadePort.flagKey("a b", "SM8650"));
        assertNull(MadePort.flagKey("shennong", ""));
    }

    // ---- the floors ----

    private static HostedSelftest.Result selftest(String pac, int page, int va, String seccomp) {
        HostedSelftest.Result s = new HostedSelftest.Result();
        s.started = true;
        s.pageSize = page;
        s.userVaBits = va;
        s.pac = pac;
        s.seccomp = seccomp;
        s.memfdExec = "yes";
        return s;
    }

    private static PortProbe.Out gpu(String model) {
        return new PortProbe.Out(new ArrayList<>(Arrays.asList("/dev/kgsl-3d0", "@@values",
                "/sys/class/kgsl/kgsl-3d0/gpu_model:" + model)), null);
    }

    @Test
    public void aPhoneThatPassesEveryHardFloorMayGetAPort() {
        List<PortRequest.Floor> f = MadePort.floorsOf(selftest("yes, keys shared", 4096, 39, "yes"), gpu("Adreno830"));
        assertNull(MadePort.floorRefusal(f));
        assertEquals("", MadePort.floorNames(f));
        assertEquals("", MadePort.failedNames(f));
    }

    @Test
    public void aFailedFloorRefusesAndIsNamed() {
        List<PortRequest.Floor> f = MadePort.floorsOf(selftest("no", 16384, 39, "yes"), gpu("Adreno830"));
        String text = MadePort.floorRefusal(f);
        assertNotNull(text);
        assertTrue(text, text.contains("Pointer authentication (PAC) (this phone: no)"));
        assertFalse(text, text.contains("Memory pages"));
        assertEquals("Pointer authentication (PAC)", MadePort.floorNames(f));
        List<PortRequest.Floor> two = MadePort.floorsOf(selftest("no", 65536, 39, "yes"), gpu("Mali-G720"));
        String names = MadePort.floorNames(two);
        assertTrue(names, names.contains("Pointer authentication (PAC)") && names.contains("Memory pages of 16 KB or smaller")
                && names.contains("An Adreno GPU through KGSL"));
        assertTrue(MadePort.floorRefusal(two).contains("lacks 3 things"));
    }

    @Test
    public void aFloorThatCouldNotBeReadCountsAsNotPassedAndSaysSo() {
        // no engine check at all
        List<PortRequest.Floor> none = MadePort.floorsOf(null, gpu("Adreno830"));
        String text = MadePort.floorRefusal(none);
        assertNotNull(text);
        assertTrue(text, text.contains("could not be read on this phone"));
        // root's GPU reading failed
        List<PortRequest.Floor> noGpu = MadePort.floorsOf(selftest("yes, keys shared", 4096, 39, "yes"),
                new PortProbe.Out(new ArrayList<String>(), "it was stopped"));
        assertTrue(MadePort.floorNames(noGpu).contains("An Adreno GPU through KGSL (not read)"));
        // the quiet check without root names only what failed
        List<PortRequest.Floor> quiet = MadePort.floorsOf(selftest("no", 4096, 39, "yes"), null);
        assertEquals("Pointer authentication (PAC)", MadePort.failedNames(quiet));
    }

    @Test
    public void aRefusedPhoneKeepsItsNotSupportedAnswerNamingTheFloor() {
        RootedDevice.Phone x = phone("Pixel 9", "tokay", "Tensor");
        String before = RootedDevice.whyNot(x);
        assertTrue(before.startsWith("Not supported on this phone yet: it is made for "));
        assertFalse(before.contains("lacks what the rooted mode needs"));
        MadeUp.refuse(x, "Pointer authentication (PAC), An Adreno GPU through KGSL");
        String after = RootedDevice.whyNot(x);
        assertTrue(after, after.startsWith(before));
        assertTrue(after, after.endsWith("It also lacks what the rooted mode needs of every phone: Pointer authentication (PAC), An Adreno GPU through KGSL."));
        assertEquals("Pointer authentication (PAC), An Adreno GPU through KGSL", MadeUp.refusedFloors(x));
        assertNull(MadeUp.refusedFloors(phone("Pixel 8", "shiba", "Tensor")));
        MadeUp.refuse(x, "");
        assertNull(MadeUp.refusedFloors(x));
    }

    // ---- the maker's clock caps, by the node ----

    private static PortProbe.Out nodes(String... lines) {
        return new PortProbe.Out(Arrays.asList(lines), null);
    }

    private static List<String> confLines(PortFile p) {
        return Arrays.asList(p.conf.text().split("\n"));
    }

    @Test
    public void aPhoneWithTheClockNodesGetsThemInItsPortAndNothingElseOfTheVendorLayer() throws IOException {
        RootedDevice.Phone s22 = phone("SM-S9010", "r0q", "SM8450");
        MadePort.Clocks both = MadePort.Clocks.of(nodes("/sys/class/sec/tsp*/enabled=yes", "/sys/devices/system/cpu/cpufreq_limit=yes",
                "/sys/kernel/gpu/gpu_max_clock=yes", "/sys/kernel/gpu/gpu_freq_table=yes"));
        MadePort.Panel panel = new MadePort.Panel(1080, 2340, 120);
        List<String> without = confLines(build(s22, "QTI", panel).port);
        List<String> with = confLines(build(s22, "QTI", panel, both).port);
        // the values are the vendor layer's own
        String rom = PortFiles.text("vendor/samsung-oneui/rom.toml");
        for (String[] kv : new String[][] {{"cpu_limit_dir", MadePort.Clocks.CPU_LIMIT_DIR}, {"gpu_cap", MadePort.Clocks.GPU_CAP},
                {"gpu_cap_table", MadePort.Clocks.GPU_CAP_TABLE}}) {
            assertTrue(kv[0], java.util.regex.Pattern.compile("(?m)^" + kv[0] + "\\s*=\\s*\"" + kv[1] + "\"\\s*$").matcher(rom).find());
            assertTrue(kv[0], with.contains("clocks." + kv[0] + "=" + kv[1]));
            assertTrue(kv[0], without.contains("clocks." + kv[0] + "="));
        }
        // every other line is the one of the port without them: no watchdog, no launcher, no second zygote, no services
        assertEquals(without.size(), with.size());
        for (int i = 0; i < with.size(); i++) {
            if (!with.get(i).startsWith("clocks.")) {
                assertEquals(without.get(i), with.get(i));
            }
        }
        for (String k : new String[] {"watchdog.devices", "back.restart_services", "back.zygote_extra", "back.launcher", "touch.wake_dir"}) {
            assertTrue(k, with.contains(k + "="));
        }
    }

    @Test
    public void eachClockCapIsTakenOnItsOwnAndOnlyWhenTheNodeIsThere() throws IOException {
        String cpu = MadePort.Clocks.CPU_LIMIT_DIR;
        String cap = MadePort.Clocks.GPU_CAP;
        String table = MadePort.Clocks.GPU_CAP_TABLE;
        assertEquals("--", MadePort.Clocks.of(null).word());
        assertEquals("--", MadePort.Clocks.of(new PortProbe.Out(Arrays.asList(cpu + "=yes"), "no root")).word());
        assertEquals("--", MadePort.Clocks.of(nodes(cpu + "=no", cap + "=no", table + "=no")).word());
        assertEquals("--", MadePort.Clocks.of(nodes(cpu + "/x=yes", cap + "=yes", table + "=no")).word());
        assertEquals("--", MadePort.Clocks.of(nodes(table + "=yes")).word());
        assertEquals("c-", MadePort.Clocks.of(nodes(cpu + "=yes", cap + "=no", table + "=yes")).word());
        // a phone of another maker with the GPU's cap: by the node, not by the name
        MadePort.Clocks g = MadePort.Clocks.of(nodes(cpu + "=no", cap + "=yes", table + "=yes"));
        assertEquals("-g", g.word());
        List<String> conf = confLines(build(phone("A065", "Pong", "SM8475"), "QTI", PANEL, g).port);
        assertTrue(conf.contains("clocks.cpu_limit_dir="));
        assertTrue(conf.contains("clocks.gpu_cap=" + cap));
        assertTrue(conf.contains("clocks.gpu_cap_table=" + table));
        // the probe asks for exactly these names
        List<String> asked = Arrays.asList(PortProbe.NODES);
        assertTrue(asked.contains(cpu) && asked.contains(cap) && asked.contains(table));
        for (String w : new String[] {"--", "c-", "-g", "cg"}) {
            assertEquals(w, MadePort.Clocks.ofWord(w).word());
        }
        assertNull(MadePort.Clocks.ofWord("gc"));
        assertNull(MadePort.Clocks.ofWord(null));
    }

    // ---- kept by the app ----

    @Test
    public void whatTheAppKeepsMakesTheSamePortAgain() throws IOException {
        RootedDevice.Phone x = phone("Fairphone 6", "FP6x", "SM7635");
        String saved = MadeUp.encode(7, x, "QTI", PANEL, new MadePort.Clocks(true, true), "aidl");
        assertFalse(MadeUp.restore(saved, 8, x));
        assertFalse(MadeUp.restore(saved, 7, phone("Fairphone 6", "FP6y", "SM7635")));
        assertFalse(MadeUp.restore("", 7, x));
        assertFalse(MadeUp.restore("garbage", 7, x));
        assertFalse(MadeUp.restore(null, 7, x));
        assertFalse(MadeUp.restore(saved.replace("1440", "x"), 7, x));
        assertFalse(MadeUp.restore(saved.substring(0, saved.length() - 2) + "xx", 7, x));
        // what 0.1.9.2 and older kept (nine parts, no clock caps) is not taken: the phone is read again
        assertFalse(MadeUp.restore("1" + saved.substring(1, saved.length() - 3), 7, x));
        assertNull(MadeUp.acceptedFor(x));
        assertTrue(MadeUp.restore(saved, 7, x));
        PortFile p = MadeUp.acceptedFor(x);
        assertNotNull(p);
        assertEquals("aidl", p.conf.values.get("bluetooth.hal"));
        assertEquals(build(x, "QTI", PANEL, new MadePort.Clocks(true, true)).port.conf.text(),
                p.conf.text().replace("bluetooth.hal=aidl", "bluetooth.hal=hidl"));
    }

    @Test
    public void theBluetoothServiceIsThePhonesOwn() {
        String aidl = "48\tandroid.hardware.bluetooth.IBluetoothHci/default: [android.hardware.bluetooth.IBluetoothHci]";
        String hidl = "N android.hardware.bluetooth@1.1::IBluetoothHci/default             hwbinder  64   0/1        802";
        assertEquals("aidl", MadePort.bluetooth(new PortProbe.Out(Arrays.asList(aidl, "@@hidl", "@@vintf"), null)));
        assertEquals("", MadePort.bluetooth(new PortProbe.Out(Arrays.asList("@@hidl", hidl, "@@vintf"), null)));
        assertEquals("AIDL first where both are there", "aidl", MadePort.bluetooth(new PortProbe.Out(Arrays.asList(aidl, "@@hidl", hidl), null)));
        assertEquals("", MadePort.bluetooth(new PortProbe.Out(Arrays.asList(aidl), "no root")));
        assertEquals("", MadePort.bluetooth(null));
    }

    // ---- the flags file ----

    private static String file(String ports) {
        return "{\"format\": 1, \"ports\": " + ports + "}";
    }

    @Test
    public void oneKeyForAllMadeUpPortsAndOneForAPhone() throws IOException {
        PortRemote.Flags f = PortRemote.parse(file("{\"auto/all\": {\"warn\": \"all are shaky\"}, "
                + "\"auto/shennong-SM8650\": {\"block\": \"this model restarts\"}}"));
        assertNotNull(f);
        assertEquals(2, f.size());
        PortFile shennong = build(phone("23127PN0CG", "shennong", "SM8650"), "QTI", PANEL).port;
        PortFile other = build(phone("PJD110", "OP594DL1", "SM8650"), "QTI", PANEL).port;
        PortRemote.Flag a = PortRemote.flagOf(f, shennong);
        assertEquals("this model restarts", a.block);
        assertEquals("all are shaky", a.warn);
        PortRemote.Flag b = PortRemote.flagOf(f, other);
        assertNull(b.block);
        assertEquals("all are shaky", b.warn);
        PortFlags blocked = PortFlags.of(shennong, 36, a);
        assertTrue(blocked.blocked());
        assertFalse(PortFlags.of(other, 36, b).blocked());
        assertTrue(PortFlags.of(other, 36, b).warns());
        // all of them stopped
        PortRemote.Flags stop = PortRemote.parse(file("{\"auto/all\": {\"block\": \"paused\"}}"));
        assertTrue(PortFlags.of(other, 36, PortRemote.flagOf(stop, other)).blocked());
        // the phone's own text wins over the general one
        PortRemote.Flags both = PortRemote.parse(file("{\"auto/all\": {\"block\": \"general\"}, \"auto/OP594DL1-SM8650\": {\"block\": \"own\"}}"));
        assertEquals("own", PortRemote.flagOf(both, other).block);
        assertEquals("general", PortRemote.flagOf(both, shennong).block);
        // the same through the phone's facts, before a port exists
        assertEquals("own", MadePort.flagFor(both, "OP594DL1", "SM8650").block);
        assertNull(MadePort.flagFor(null, "OP594DL1", "SM8650"));
        assertNull(MadePort.flagFor(PortRemote.parse(file("{}")), "OP594DL1", "SM8650"));
    }

    @Test
    public void theFlagsOfRealPortsAreNotTouched() throws IOException {
        PortRemote.Flags f = PortRemote.parse(file("{\"auto/all\": {\"block\": \"paused\"}, \"samsung/pa3q\": {\"warn\": \"sound may stop\"}}"));
        PortFile s25 = RootedDevice.portOf(phone("SM-S938B", "pa3q", "SM8750"));
        PortRemote.Flag flag = PortRemote.flagOf(f, s25);
        assertNull(flag.block);
        assertEquals("sound may stop", flag.warn);
        PortFile s24 = RootedDevice.portOf(phone("SM-S928B", "e3q", "SM8650"));
        assertNull(PortRemote.flagOf(f, s24));
    }

    @Test
    public void unknownKeysAreIgnoredAndTheOldShapeStillWorks() {
        PortRemote.Flags f = PortRemote.parse(file("{\"auto\": {\"block\": \"x\"}, \"auto/\": {\"block\": \"x\"}, \"Auto/all\": {\"block\": \"x\"}, "
                + "\"auto/a b\": {\"block\": \"x\"}, \"auto/a/b\": {\"block\": \"x\"}, \"samsung/pa3q\": {\"warn\": \"w\"}, "
                + "\"auto/all\": {\"warn\": \"ok\", \"extra\": 1}}"));
        assertNotNull(f);
        assertEquals(2, f.size());
        assertEquals("w", f.of("samsung/pa3q").warn);
        assertEquals("ok", f.of("auto/all").warn);
        // a phone's key is up to 63 characters after auto/; one longer is skipped
        String k63 = "auto/" + rep('a', 31) + "-" + rep('B', 31);
        String k64 = k63 + "c";
        PortRemote.Flags l = PortRemote.parse(file("{\"" + k63 + "\": {\"warn\": \"w\"}, \"" + k64 + "\": {\"warn\": \"w\"}}"));
        assertEquals(1, l.size());
        assertNotNull(l.of(k63));
        // an app that reads only "maker/device" keys of up to 40 characters takes "auto/all" and short phone keys as entries nothing
        // looks up (no port has the folder auto), and skips the long ones
        assertTrue("auto/all".matches("[a-z0-9_-]{1,40}/[A-Za-z0-9_-]{1,40}"));
        assertTrue("auto/shennong-SM8650".matches("[a-z0-9_-]{1,40}/[A-Za-z0-9_-]{1,40}"));
        assertFalse(k63.matches("[a-z0-9_-]{1,40}/[A-Za-z0-9_-]{1,40}"));
    }

    @Test
    public void theShippedFlagsFileStillReads() throws IOException {
        PortRemote.Flags f = PortRemote.parse(PortFiles.text("flags.json"));
        assertNotNull(f);
    }

    // ---- the words ----

    @Test
    public void theNoteSaysWhatIsKnown() {
        String n = MadePort.NOTE;
        for (String part : new String[] {"There is no port for this phone", "worked out the settings from the phone itself",
                "nobody has run this mode on this model", "the case temperature is not read", "only the chip's and the battery's limits protect the phone",
                "touch may stay asleep after the screen slept", "the power key still works", "calls, SMS and mobile data are not expected to work",
                "restart of the phone", "asks how it went"}) {
            assertTrue(part, n.contains(part));
        }
        assertTrue(MadePort.OFFER_TEXT.startsWith(n));
        assertTrue(MadePort.OFFER_TEXT.contains("Experimental"));
        // the same words for iOS 27 and macOS, and no system that was dropped
        assertFalse(MadePort.OFFER_TEXT.contains("iOS 27"));
        String refusal = MadePort.floorRefusal(MadePort.floorsOf(null, null));
        assertTrue(refusal, refusal.contains("the rooted mode needs of every phone") && !refusal.contains("iOS 26"));
    }

    @Test
    public void theStartQuestionAndTheNoteCarryItForAMadeUpPortOnly() throws IOException {
        PortFile made = build(phone("23127PN0CG", "shennong", "SM8650"), "QTI", PANEL).port;
        PortFlags f = PortFlags.of(made, 36);
        assertEquals(MadePort.NOTE, StartChoice.portNote(f));
        assertTrue(StartChoice.question(f).contains(MadePort.NOTE));
        assertTrue(StartChoice.question(f).contains("Your answer is kept"));
        PortFlags warned = PortFlags.of(made, 36, new PortRemote.Flag(null, "heat"));
        assertTrue(StartChoice.portNote(warned).contains(MadePort.NOTE));
        assertTrue(StartChoice.portNote(warned).contains("The project warns about phones that have no port: heat"));
        assertEquals("The project warns about phones that have no port: heat", StartChoice.warnText(warned));
        PortFlags held = PortFlags.of(made, 36, new PortRemote.Flag("paused", null));
        String blocked = StartChoice.blockedText(held);
        assertTrue(blocked, blocked.contains("paused") && blocked.contains("does not start here") && blocked.contains("ports/flags.json"));
        assertFalse(blocked, blocked.contains("Request"));
        // a real port's texts are the ones they were
        PortFlags real = PortFlags.of(RootedDevice.portOf(phone("SM-S938B", "pa3q", "SM8750")), 36);
        assertFalse(StartChoice.portNote(real).contains("There is no port"));
        // and the list of phones the mode is made for names no made-up one
        MadeUp.accept(phone("23127PN0CG", "shennong", "SM8650"), made);
        assertFalse(RootedDevice.whyNot(phone("Pixel 9", "tokay", "Tensor")).contains("23127PN0CG"));
        assertFalse(PortCatalog.current().devicesBlock().toString().contains("shennong"));
    }

    @Test
    public void theReportSaysThePortWasMadeUpAndCarriesItsValues() throws IOException {
        PortFile made = build(phone("23127PN0CG", "shennong", "SM8650"), "QTI", PANEL).port;
        PortStatusReport.In in = new PortStatusReport.In();
        in.model = "23127PN0CG";
        in.device = "shennong";
        in.soc = "SM8650";
        in.android = "16 (SDK 36)";
        in.app = "0.1.9 (10)";
        in.port = made;
        in.answers.put("boot", "ok");
        String body = PortStatusReport.fit(CrashReport.REPO, in, CrashReport.MAX_URL);
        assertTrue(body, body.contains("made up by the app"));
        assertTrue(body, body.contains("model_prefix = [\"23127PN0CG\"], device = \"shennong\", soc = \"SM8650\""));
        assertTrue(body, body.contains("width = 1440, height = 3120, hz = 120, scale = 3"));
        assertTrue(body, body.contains("uses = [\"soc/qcom/_family\"]"));
        assertFalse(body, body.contains("Request a port"));
        assertTrue(body, body.contains("- Port: auto/shennong-SM8650, made up by the app"));
        assertNotNull(PortStatusReport.parseMachineLine(machine(body)));
        assertFalse(body.toLowerCase().contains("maintainer"));
        // a real port's issue is as before
        in.port = RootedDevice.portOf(phone("SM-S938B", "pa3q", "SM8750"));
        assertFalse(PortStatusReport.fit(CrashReport.REPO, in, CrashReport.MAX_URL).contains("made up"));
    }

    private static String rep(char c, int n) {
        char[] a = new char[n];
        java.util.Arrays.fill(a, c);
        return new String(a);
    }

    private static String machine(String body) {
        for (String l : body.split("\n")) {
            if (l.startsWith(PortStatusReport.LINE_NAME)) {
                return l;
            }
        }
        return null;
    }

    // ---- asking by itself

    @Test
    public void theReportIsAskedOnceAfterASessionOnAMadeUpPortAndNotAgainAfterNotNow() {
        // no start yet, a real port's start, a session still open: not asked
        assertFalse(PortStatusReport.askByItself(true, 0, 0, 0, false));
        assertFalse(PortStatusReport.askByItself(false, 100, 0, 0, false));
        assertFalse(PortStatusReport.askByItself(true, 100, 0, 0, true));
        // a start that ended (or failed): asked
        assertTrue(PortStatusReport.askByItself(true, 100, 0, 0, false));
        // answered or put off ("Not now" records the start): not again for that session
        assertFalse(PortStatusReport.askByItself(true, 100, 0, 100, false));
        // a report was opened after the start: not asked
        assertFalse(PortStatusReport.askByItself(true, 100, 150, 0, false));
        // the next session is asked about again
        assertTrue(PortStatusReport.askByItself(true, 200, 150, 100, false));
        assertFalse(PortStatusReport.askByItself(true, 200, 150, 200, false));
    }
}
