package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** The ports the app has (PortData, made from ports/ by the build), the gate they give, and what the flags say. */
public class PortCatalogTest {
    private static RootedDevice.Phone phone(String m, String d, String s) {
        return new RootedDevice.Phone(m, d, s);
    }

    private static final String S25 = "device/samsung/pa3q/port.toml";
    private static final String S23 = "device/samsung/dm1q/port.toml";
    private static final String S23U = "device/samsung/dm3q/port.toml";
    private static final String S24 = "device/samsung/e3q/port.toml";
    private static final String S26U = "device/samsung/m3q/port.toml";
    private static final String S25BASE = "device/samsung/pa1q/port.toml";

    private static List<String> paths(PortCatalog c) {
        List<String> out = new ArrayList<>();
        for (PortFile p : c.ports) {
            out.add(p.path);
        }
        return out;
    }

    // ---- the build puts the repository's files into the app ----

    @Test
    public void theAppsPortsAreTheFilesOfThePortsFolder() throws IOException {
        Map<String, String> inApp = new LinkedHashMap<>();
        for (String[] f : PortData.FILES) {
            inApp.put(f[0], f[1].replace("\r\n", "\n"));
        }
        assertEquals("the ports in the build and the files in ports/device differ: the build makes PortData from them",
                PortFiles.all(), inApp);
        assertEquals(PortFiles.schema(), PortData.SCHEMA.replace("\r\n", "\n"));
    }

    @Test
    public void theBuiltInCatalogHasNoProblems() {
        PortCatalog c = PortCatalog.builtin();
        assertEquals(c.problems.toString(), 0, c.problems.size());
        assertEquals(Arrays.asList(S23, S23U, S24, S26U, S25BASE, S25), paths(c));
    }

    // ---- the gate ----

    @Test
    public void theProbedS23HasItsOwnPanelAndAndroid14ReturnServices() {
        PortFile s23 = RootedDevice.portOf(phone("SM-S911B", "dm1q", "SM8550"));
        assertNotNull(s23);
        assertEquals("experimental", s23.tier);
        assertEquals(Arrays.asList("1080", "2340", "120", "3"), Arrays.asList(s23.conf.get("panel.width"),
                s23.conf.get("panel.height"), s23.conf.get("panel.hz"), s23.conf.get("panel.scale")));
        assertEquals("", s23.conf.get("back.zygote_extra"));
        assertEquals("perfmond", s23.conf.get("back.restart_services"));
        assertEquals("sec_touchscreen", s23.conf.get("touch.ic_name"));
        assertEquals("/sys/class/kgsl/kgsl-3d0", s23.conf.get("gpu.sysfs"));
        assertEquals("950,1050", s23.conf.get("thermal.soc"));
        assertTrue(s23.conf.bytes().length <= PortConf.MAX_BYTES);
        assertEquals(10, s23.status.size());
        assertEquals("partial", s23.status.get("boot"));
        assertEquals("partial", s23.status.get("gpu3d"));
        assertEquals("no", s23.status.get("return"));
        assertEquals("untested", s23.status.get("touch"));
        PortFlags flags = PortFlags.of(s23, 34);
        assertTrue("the failed return must prevent another start", flags.blocked());
        assertFalse(flags.sdkOutside);
        assertTrue(flags.needsUpdate.contains("black screen"));
        assertNotNull(RootedDevice.whyNot(phone("SM-S911B", "dm1q", "SM8650")));
        assertNotNull(RootedDevice.whyNot(phone("SM-S911B", "dm3q", "SM8550")));
        assertNotNull(RootedDevice.whyNot(phone("SM-S916B", "dm2q", "SM8550")));
    }

    @Test
    public void theS25AndTheS24StartAndOtherPhonesDoNot() {
        assertNull(RootedDevice.whyNot(phone("SM-S938B", "pa3q", "SM8750")));
        assertNull(RootedDevice.whyNot(phone("SM-S938U1", "pa3q", "SM8750")));
        assertNull(RootedDevice.whyNot(phone("SM-S928B", "e3q", "SM8650")));
        assertTrue(RootedDevice.fits(phone("SM-S928N", "e3q", "SM8650")));
        assertNull(RootedDevice.whyNot(phone("SM-S931B", "pa1q", "SM8750")));
        assertNull(RootedDevice.whyNot(phone("SM-S948B", "m3q", "SM8850")));
        assertNotNull(RootedDevice.whyNot(phone("SM-S948B", "m3q", "SM8750")));
        assertNull(RootedDevice.whyNot(phone("SM-S918B", "dm3q", "SM8550")));
        assertNotNull(RootedDevice.whyNot(phone("SM-S918B", "dm3q", "SM8650")));
        assertNull(RootedDevice.whyNot(phone("SM-S911B", "dm1q", "SM8550")));
        assertNotNull(RootedDevice.whyNot(phone("SM-S937B", "pa3q", "SM8750")));
        assertNotNull(RootedDevice.whyNot(phone("SM-S938B", "pa3q", "SM8650")));
        assertNotNull(RootedDevice.whyNot(phone("Pixel 9 Pro", "caiman", "Tensor G4")));
        assertNotNull(RootedDevice.whyNot(phone("", "", "")));
        assertFalse(RootedDevice.fits(null));
    }

    @Test
    public void aPortAddedToTheFolderGivesAPhoneTheMode() throws IOException {
        String xiaomi = PortFiles.text(S25).replace("Galaxy S25 Ultra", "Xiaomi 15 Ultra").replace("pa3q", "xuanyuan")
                .replace("SM-S938", "25010PN30");
        PortCatalog c = PortCatalog.of(PortFiles.schema(), files(S24, PortFiles.text(S24), "device/xiaomi/xuanyuan/port.toml", xiaomi));
        assertEquals(c.problems.toString(), 0, c.problems.size());
        assertNotNull(c.find(phone("25010PN30G", "xuanyuan", "SM8750")));
        assertNull(c.find(phone("SM-S938B", "pa3q", "SM8750")));
        assertEquals(Arrays.asList("SM-S928 e3q SM8650", "25010PN30 xuanyuan SM8750"), c.devicesBlock());
    }

    @Test
    public void aBrokenFileTakesAwayOnlyItsPhone() throws IOException {
        String broken = PortFiles.text(S25).replace("tier       = \"works\"", "tier       = \"great\"");
        PortCatalog c = PortCatalog.of(PortFiles.schema(), files(S24, PortFiles.text(S24), S25, broken));
        assertEquals(1, c.ports.size());
        assertEquals(1, c.problems.size());
        assertTrue(c.problems.get(0), c.problems.get(0).startsWith(S25 + ": [port] tier"));
        assertNotNull(c.find(phone("SM-S928B", "e3q", "SM8650")));
        assertNull(c.find(phone("SM-S938B", "pa3q", "SM8750")));
    }

    private static final String VENDOR = "vendor/samsung-oneui/rom.toml";
    private static final String SOC = "soc/qcom/_family.toml";

    @Test
    public void aBrokenLayerTakesAwayThePhonesThatUseItAndNoOthers() throws IOException {
        Map<String, String> all = new LinkedHashMap<>(PortFiles.all());
        all.put(VENDOR, PortFiles.text(VENDOR).replace("als_name = \"als_rear\"", "als_name = \"a b\""));
        // a phone of another maker that uses no layer
        String plain = PortFiles.text(S25).replace("Galaxy S25 Ultra", "Plain One").replace("pa3q", "plainx").replace("SM-S938", "ZZ-1")
                .replace("uses       = [\"vendor/samsung-oneui/rom\", \"soc/qcom/_family\"]", "uses       = []");
        all.put("device/zz/plainx/port.toml", plain);
        PortCatalog c = PortCatalog.of(PortFiles.schema(), all);
        assertEquals(1, c.ports.size());
        assertEquals("device/zz/plainx/port.toml", c.ports.get(0).path);
        assertNull(c.find(phone("SM-S938B", "pa3q", "SM8750")));
        assertNull(c.find(phone("SM-S928B", "e3q", "SM8650")));
        assertNotNull(c.find(phone("ZZ-1X", "plainx", "SM8750")));
        boolean layerNamed = false;
        int uses = 0;
        for (String p : c.problems) {
            layerNamed |= p.startsWith(VENDOR + ": [sensors] als_name");
            uses += p.contains("uses vendor/samsung-oneui/rom, which is not there") ? 1 : 0;
        }
        assertTrue(c.problems.toString(), layerNamed);
        assertEquals("each phone that uses the layer says so", PortFiles.devices().size(), uses);
    }

    @Test
    public void aBrokenDataKeyInAPortTakesAwayOnlyThatPort() throws IOException {
        Map<String, String> all = new LinkedHashMap<>(PortFiles.all());
        all.put(S25, PortFiles.text(S25).replace("bind_nas   = 69", "bind_nas   = 700"));
        PortCatalog c = PortCatalog.of(PortFiles.schema(), all);
        assertEquals(Arrays.asList(S23, S23U, S24, S26U, S25BASE), paths(c));
        assertEquals(c.problems.toString(), 1, c.problems.size());
        assertTrue(c.problems.get(0), c.problems.get(0).startsWith(S25 + ": [modem] bind_nas is 700"));
    }

    @Test
    public void theFileTheStageGetsIsTheS25sPortConf() throws IOException {
        PortFile s25 = RootedDevice.portOf(phone("SM-S938B", "pa3q", "SM8750"));
        assertNotNull(s25);
        assertEquals(PortFiles.goldenS25(), s25.conf.text());
        assertEquals(PortFiles.goldenS25(), new String(s25.conf.bytes(), java.nio.charset.StandardCharsets.UTF_8));
        PortFile s24 = RootedDevice.portOf(phone("SM-S928B", "e3q", "SM8650"));
        assertEquals("e3q", s24.conf.get("port.device"));
        assertTrue("a file the put verb takes", s24.conf.bytes().length <= PortConf.MAX_BYTES);
    }

    @Test
    public void aBrokenSchemaLeavesNoPortAndSaysWhy() throws IOException {
        PortCatalog c = PortCatalog.of("[tables]\nport = 1\n", files(S25, PortFiles.text(S25)));
        assertTrue(c.ports.isEmpty());
        assertTrue(c.problems.get(0), c.problems.get(0).startsWith("the schema: "));
    }

    @Test
    public void twoFilesForTheSamePhoneKeepTheFirst() throws IOException {
        String twin = PortFiles.text(S25).replace("SM-S938", "SM-S9");
        PortCatalog c = PortCatalog.of(PortFiles.schema(), files(S25, PortFiles.text(S25), "device/zz/pa3q/port.toml", twin));
        assertEquals(1, c.ports.size());
        assertEquals(S25, c.ports.get(0).path);
        assertTrue(c.problems.get(0), c.problems.get(0).contains("matches the same phone as " + S25));
    }

    @Test
    public void theReasonNamesThePortsPhones() throws IOException {
        assertTrue(RootedDevice.whyNot(phone("SM-S916B", "dm2q", "SM8550")).contains("the Galaxy S23, the Galaxy S23 Ultra, the Galaxy S24 Ultra, the Galaxy S25, the Galaxy S25 Ultra and the Galaxy S26 Ultra"));
        assertEquals("iOS 27 runs on the Galaxy S25 Ultra (pa3q, SM8750); this SM-S938 is pa3qxx, SM8750.",
                RootedDevice.whyNot(phone("SM-S938B", "pa3qxx", "SM8750")));
    }

    @Test
    public void theS26UltraTakesTheFamilysNamesAndTheS25TakesTheS25UltrasSocSteps() {
        PortFile s26 = RootedDevice.portOf(phone("SM-S948B", "m3q", "SM8850"));
        assertNotNull(s26);
        // its cpu-hw-trip-0 and cpu-hw-trip-1 (105 C always) are left out by the engine, not by the port
        assertEquals("cpu-,cpuss-", s26.conf.get("thermal.zone_cpu"));
        assertEquals("950,1050", s26.conf.get("thermal.soc"));
        assertEquals("/sys/class/kgsl/kgsl-3d0", s26.conf.get("gpu.sysfs"));
        assertTrue(s26.conf.bytes().length <= PortConf.MAX_BYTES);
        PortFile s25 = RootedDevice.portOf(phone("SM-S931B", "pa1q", "SM8750"));
        assertNotNull(s25);
        assertEquals("1100,1150", s25.conf.get("thermal.soc"));
        assertEquals("390,420,440,460,500", s25.conf.get("thermal.skin"));
        assertEquals(Arrays.asList("1080", "2340", "120", "3"), Arrays.asList(s25.conf.get("panel.width"),
                s25.conf.get("panel.height"), s25.conf.get("panel.hz"), s25.conf.get("panel.scale")));
        assertTrue(s25.conf.bytes().length <= PortConf.MAX_BYTES);
    }

    /** The layer files of ports/ and the given port files (path, text, path, text ...). */
    private static Map<String, String> files(String... pairs) throws IOException {
        Map<String, String> m = new LinkedHashMap<>(PortFiles.layers());
        for (int i = 0; i < pairs.length; i += 2) {
            m.put(pairs[i], pairs[i + 1]);
        }
        return m;
    }

    // ---- the flags ----

    private static PortFile port(String text) throws IOException {
        PortFile.Result r = PortFiles.parse(S25, text);
        assertEquals(r.problems.toString(), 0, r.problems.size());
        return r.port;
    }

    @Test
    public void aPortThatWorksOnTheSdkItWasRunOnHasNothingToSayButItsRows() throws IOException {
        PortFlags f = PortFlags.of(RootedDevice.portOf(phone("SM-S938B", "pa3q", "SM8750")), 37);
        assertFalse(f.blocked());
        assertFalse(f.sdkOutside);
        assertEquals(Arrays.asList("camera"), f.rows.get("no"));
        assertEquals(Arrays.asList("audio"), f.rows.get("partial"));
        assertEquals(Arrays.asList("wifi"), f.rows.get("untested"));
        assertFalse(f.rows.containsKey("ok"));
        assertTrue(f.any());
    }

    @Test
    public void everyRowThatIsNotOkIsListedInShortWords() throws IOException {
        PortFlags s25 = PortFlags.of(RootedDevice.portOf(phone("SM-S938B", "pa3q", "SM8750")), 37);
        assertEquals("Not working: camera (does not work yet). Partly working: sound (crackles). Not tried yet: Wi-Fi.",
                StartChoice.portNote(s25));
        PortFlags s24 = PortFlags.of(RootedDevice.portOf(phone("SM-S928B", "e3q", "SM8650")), 36);
        assertEquals("This phone's port (Galaxy S24 Ultra) is marked partial. Not tried yet: boot, touch, 3D graphics, sound, Wi-Fi, "
                + "camera, the way back, calls, SMS, mobile data (the modem bridge was found on the SM8750 only).",
                StartChoice.portNote(s24));
    }

    @Test
    public void aPortWithNothingToFlagSaysNothing() throws IOException {
        String clean = PortFiles.text(S25).replaceAll("(?m)^(audio|wifi|camera)( *)= \"[a-z]+\"$", "$1$2= \"ok\"")
                .replaceAll("(?s)\\[notes\\].*$", "");
        PortFlags f = PortFlags.of(port(clean), 37);
        assertTrue(f.rows.isEmpty());
        assertFalse(f.any());
        assertEquals("", StartChoice.portNote(f));
        assertEquals(StartChoice.QUESTION, StartChoice.question(f));
    }

    @Test
    public void theQuestionCarriesThePortNoteBeforeTheKeptParagraph() {
        PortFlags s25 = PortFlags.of(RootedDevice.portOf(phone("SM-S938B", "pa3q", "SM8750")), 37);
        String q = StartChoice.question(s25);
        assertTrue(q, q.contains("Not working: camera"));
        assertTrue(q, q.indexOf("Not working: camera") < q.indexOf("Your answer is kept"));
        assertTrue(q.startsWith(StartChoice.QUESTION.substring(0, 200)));
        assertEquals(StartChoice.QUESTION, StartChoice.question(null));
    }

    @Test
    public void anAndroidVersionTheyDidNotRunItOnIsAWarning() throws IOException {
        PortFile s25 = RootedDevice.portOf(phone("SM-S938B", "pa3q", "SM8750"));
        assertFalse(PortFlags.of(s25, 37).sdkOutside);
        PortFlags older = PortFlags.of(s25, 36);
        assertTrue(older.sdkOutside);
        assertFalse(older.blocked());
        assertEquals("This phone's port was run on Android SDK 37; this phone has SDK 36. It may work, or the phone may restart "
                + "(a temporary root is gone after a restart).", StartChoice.sdkText(older));
        assertTrue(StartChoice.portNote(older).endsWith(StartChoice.sdkText(older)));
        assertTrue(PortFlags.of(s25, 38).sdkOutside);
        // a port that nobody ran has no Android version to be outside of
        assertFalse(PortFlags.of(RootedDevice.portOf(phone("SM-S928B", "e3q", "SM8650")), 36).sdkOutside);
    }

    @Test
    public void aMaintainersNeedsUpdateStopsTheStartAndSaysWhy() throws IOException {
        PortFile held = port(PortFiles.s25With("tested_sdk = [37, 37]\n",
                "tested_sdk = [37, 37]\nneeds_update = \"the return step fails after the June update\"\n"));
        PortFlags f = PortFlags.of(held, 37);
        assertTrue(f.blocked());
        assertEquals("the return step fails after the June update", f.needsUpdate);
        String text = StartChoice.blockedText(held);
        assertTrue(text, text.contains("alpersamur3"));
        assertTrue(text, text.contains("the return step fails after the June update"));
        assertTrue(text, text.contains("does not start here until the port is updated"));
        // no question about with or without root is written around a held port
        assertEquals(StartChoice.QUESTION, StartChoice.question(f));
        assertEquals("Request a port update", StartChoice.REQUEST_UPDATE);
        assertEquals("Request a port for this phone", StartChoice.REQUEST_PORT);
    }

    @Test
    public void aCatalogWithAHeldPortHoldsThatPhoneOnly() throws IOException {
        String held = PortFiles.s25With("tested_sdk = [37, 37]\n", "tested_sdk = [37, 37]\nneeds_update = \"broken on this build\"\n");
        PortCatalog c = PortCatalog.of(PortFiles.schema(), files(S24, PortFiles.text(S24), S25, held));
        assertNotNull(c.find(phone("SM-S938B", "pa3q", "SM8750")));
        assertNotNull(c.find(phone("SM-S938B", "pa3q", "SM8750")).needsUpdate);
        assertNull(c.find(phone("SM-S928B", "e3q", "SM8650")).needsUpdate);
    }
}
