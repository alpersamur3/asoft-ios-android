package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** HostedRun: xnuhost's command line, its environment, which process is xnuhost, and how it is stopped. */
public class HostedRunTest {
    private File dir;

    @Before
    public void dir() throws IOException {
        dir = Files.createTempDirectory("hostedrun").toFile();
    }

    @After
    public void clean() {
        delete(dir);
    }

    private static void delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                delete(k);
            }
        }
        f.delete();
    }

    private File write(String name, byte[] b) throws IOException {
        File f = new File(dir, name);
        Files.write(f.toPath(), b);
        return f;
    }

    // -- the command line

    @Test
    public void theDuosZoneIsTheKernelsWordToo() {
        String words = HostedRun.localeWords("Europe/Istanbul", "TR", true);
        assertEquals(words + " asoft-timezone=Europe/Istanbul", HostedRun.withZoneLink(words, "Europe/Istanbul"));
        assertEquals(words, HostedRun.withZoneLink(words, "GMT+03:00"));
        java.io.File f = new java.io.File("x");
        assertTrue(String.join(" ", HostedRun.command("/e", f, f, f, 4096, null, HostedRun.withZoneLink(words, "Europe/Istanbul")))
                .contains(" asoft-timezone=Europe/Istanbul"));
    }

    @Test
    public void localeWordsCarryThePhonesZone() {
        assertEquals("asoft_tz=Europe/Istanbul asoft_region=TR asoft_clock=24", HostedRun.localeWords("Europe/Istanbul", "TR", true));
        assertEquals("asoft_tz=America/Argentina/Buenos_Aires asoft_region=419 asoft_clock=12",
                HostedRun.localeWords("America/Argentina/Buenos_Aires", "419", false));
        assertEquals("asoft_tz=Etc/GMT+5 asoft_clock=24", HostedRun.localeWords("Etc/GMT+5", "", true));
        // no zone, or one that is no plain zoneinfo name: no asoft_tz, so the guest sets nothing
        for (String odd : new String[] {null, "", "GMT+05:30", "../etc/localtime", "/etc/localtime", "Europe/", "a//b", "a b", "a;b",
                "Europe/Istanbul\n", new String(new char[64]).replace((char) 0, (char) 120)}) {
            assertEquals(odd, "asoft_region=TR asoft_clock=12", HostedRun.localeWords(odd, "TR", false));
        }
    }

    @Test
    public void guestWordsJoinTheOneBootArgsAdd() {
        File f = new File("f");
        List<String> plain = HostedRun.command("/e", f, f, f, 4096, null);
        // iOS 27's command (the one with guest words) always turns the plug-in's read-ahead off; the plain one does not
        List<String> ios = HostedRun.command("/e", f, f, f, 4096, null, "");
        assertEquals(ios, HostedRun.command("/e", f, f, f, 4096, null, null));
        assertEquals(1, Collections.frequency(ios, "boot-args-add=oneios-actuator=0 asoft-warm=0"));
        assertEquals(plain.size(), ios.size());
        assertEquals(1, Collections.frequency(plain, HostedRun.ACTUATOR_OFF));
        List<String> c = HostedRun.command("/e", f, f, f, 4096, null, HostedRun.localeWords("Europe/Istanbul", "TR", true));
        assertEquals(1, Collections.frequency(c, "boot-args-add=oneios-actuator=0 asoft-warm=0 asoft_tz=Europe/Istanbul asoft_region=TR asoft_clock=24"));
        assertFalse(c.contains(HostedRun.ACTUATOR_OFF));
        // macOS gets the same words (its kernel sets the zone from asoft_tz) without iOS 27's read-ahead word
        List<String> mac = HostedRun.macCommand("/e", f, f, f, 4096, null, HostedRun.localeWords("Europe/Istanbul", "TR", true));
        assertEquals(1, Collections.frequency(mac, "boot-args-add=oneios-actuator=0 asoft_tz=Europe/Istanbul asoft_region=TR asoft_clock=24"));
        assertEquals(plain, HostedRun.macCommand("/e", f, f, f, 4096, null, ""));
        try {
            HostedRun.macCommand("/e", f, f, f, 4096, null, "debug=0x14e");
            fail("macOS took a word outside the contract");
        } catch (IllegalArgumentException e) {
            // refused
        }
        // the words are the three of the guest's contract and nothing else
        for (String bad : new String[] {"asoft_tz=a;b", "debug=0x14e", "asoft_tz=", "asoft_tz=a asoft_tz=b c", "asoft_tz=../x"}) {
            try {
                HostedRun.command("/e", f, f, f, 4096, null, bad);
                fail(bad);
            } catch (IllegalArgumentException e) {
                // refused
            }
        }
    }

    @Test
    public void theCommandLineIsTheOverlayModesWithTheNatedWifi() {
        List<String> c = HostedRun.command("/lib/libxnuhost.so", new File("/f/image"), new File("/f/run/data"),
                new File("/f/run/session"), 4096, null);
        // File.getPath() is the platform's: the expected paths are made the same way
        assertEquals(Arrays.asList("/lib/libxnuhost.so", "--session-abi", "1", "--mode", "overlay", "--image",
                new File("/f/image").getPath(), "--data", new File("/f/run/data").getPath(), "--session",
                new File("/f/run/session").getPath(), "--ram", "4096M", "--display", "shm", "--no-input",
                "--set", "input-socket=1", "--set", "wifi=user", "--set", "boot-args-add=oneios-actuator=0"), c);
    }

    @Test
    public void theGuestGetsNoActuatorDeviceAndADevBuildCanTurnItBackOn() throws Exception {
        List<String> c = HostedRun.command("/lib/libxnuhost.so", new File("i"), new File("d"), new File("s"), 4096,
                Arrays.asList("render=fast", "wifi-dns=1.1.1.1"));
        int at = c.indexOf(HostedRun.ACTUATOR_OFF);
        assertTrue(c.toString(), at > 0 && "--set".equals(c.get(at - 1)));
        assertEquals(1, Collections.frequency(c, HostedRun.ACTUATOR_OFF));
        // the extra settings come after it, and the dev-args file after those: a later --set of boot-args-add replaces it
        assertTrue(c.indexOf("render=fast") > at && c.indexOf("wifi-dns=1.1.1.1") > at);
        File dir = Files.createTempDirectory("devargs").toFile();
        File dev = new File(dir, HostedPrefs.DEV_ARGS);
        Files.write(dev.toPath(), "# the Actuator back on\n--set\nboot-args-add=\n".getBytes(StandardCharsets.UTF_8));
        List<String> all = new java.util.ArrayList<>(c);
        all.addAll(HostedPrefs.devArgs(dev));
        assertEquals(Arrays.asList("--set", "boot-args-add="), all.subList(all.size() - 2, all.size()));
        assertTrue(all.lastIndexOf("boot-args-add=") > all.indexOf(HostedRun.ACTUATOR_OFF));
        dev.delete();
        dir.delete();
    }

    @Test
    public void theCommandLineNeverNamesARuntime() {
        List<String> c = HostedRun.command("/lib/libxnuhost.so", new File("i"), new File("d"), new File("s"), 3072,
                Arrays.asList("display-fps=1"));
        assertFalse(c.contains("--runtime"));
        assertTrue(c.indexOf("--no-input") > 0);
        assertEquals("display-fps=1", c.get(c.size() - 1));
        assertEquals("--set", c.get(c.size() - 2));
        for (String bad : new String[] {"runtime=/data/local/tmp/oneios/runtime", "x y=1", "--runtime=/x", "ram=", "A=1", "k=a b"}) {
            try {
                HostedRun.command("/e", new File("i"), new File("d"), new File("s"), 4096, Collections.singletonList(bad));
                fail("accepted " + bad);
            } catch (IllegalArgumentException expected) {
                // refused
            }
        }
    }

    @Test
    public void theRamIsOneOfTheChoices() {
        assertEquals("3072M", ram(3072));
        assertEquals("6144M", ram(6144));
        assertEquals("4096M", ram(1));              // not a choice: the default
        assertEquals("4096M", ram(Integer.MAX_VALUE));
    }

    private static String ram(int mib) {
        List<String> c = HostedRun.command("/e", new File("i"), new File("d"), new File("s"), mib, null);
        return c.get(c.indexOf("--ram") + 1);
    }

    @Test
    public void macOSAt60HzPassesHz60AndNothingElseDoes() {
        assertEquals(Collections.singletonList("hz=60"), HostedRun.frameRateSets(HostedSystem.MACOS, true));
        assertTrue(HostedRun.frameRateSets(HostedSystem.MACOS, false).isEmpty());
        for (HostedSystem s : HostedSystem.ALL) {
            if (!HostedPrefs.hasFrameRate(s)) {
                assertTrue(s.id, HostedRun.frameRateSets(s, true).isEmpty());
            }
            assertEquals(s.id, s == HostedSystem.MACOS || s == HostedSystem.IOS27 || s == HostedSystem.DUO, HostedPrefs.hasFrameRate(s));
            assertEquals(s.id, HostedPrefs.hasFrameRate(s), HostedPrefs.hz60Default(s));
        }
        // iOS 27 without root: 60 Hz by default, the panel's rate when chosen
        assertEquals(Collections.singletonList("hz=60"), HostedRun.frameRateSets(HostedSystem.IOS27, true));
        assertTrue(HostedRun.frameRateSets(HostedSystem.IOS27, false).isEmpty());
        assertEquals("60 Hz", HostedPrefs.frameRateQuick(true));
        assertEquals("Panel's rate", HostedPrefs.frameRateQuick(false));
        assertTrue(HostedPrefs.frameRateExplain(HostedSystem.IOS27).startsWith("iOS 27 draws at most 60 frames a second by default"));
        List<String> mac = HostedRun.macCommand("/e", new File("i"), new File("d"), new File("s"), 4096,
                HostedRun.frameRateSets(HostedSystem.MACOS, true), null);
        assertEquals("--set", mac.get(mac.indexOf("hz=60") - 1));
        // macOS's default is the rooted mode's too; iOS 27's 60 Hz is the mode without root's only
        assertTrue(RootedPrefs.hz60Default(HostedSystem.MACOS));
        assertEquals("Frame rate: 60 Hz\u2026", HostedPrefs.frameRateMenu(true));
        assertEquals("Frame rate: the panel's\u2026", HostedPrefs.frameRateMenu(false));
        assertTrue(HostedPrefs.frameRateExplain(HostedSystem.MACOS).startsWith("macOS draws at most 60 frames a second by default"));
        assertTrue(HostedPrefs.frameRateExplain(HostedSystem.MACOS).contains("much hotter"));
    }

    @Test
    public void gpu2dReachesTheCommandOnlyInCpuDrawingAndOnlyWhenRuntimeJsonListsIt() {
        String lists = "{\"engine\":{\"settings\":[\"depac\",\"gpu\"]}}", not = "{\"engine\":{\"settings\":[\"depac\"]}}", none = "{\"engine\":{}}";
        assertEquals(Collections.singletonList("gpu=2d"), HostedRun.cpuDrawSets(true, lists));
        assertTrue(HostedRun.cpuDrawSets(false, lists).isEmpty());
        assertTrue(HostedRun.cpuDrawSets(true, not).isEmpty());
        assertTrue(HostedRun.cpuDrawSets(true, none).isEmpty());
        assertTrue(HostedRun.cpuDrawSets(true, "not json").isEmpty());
        List<String> on = HostedRun.command("/e", new File("i"), new File("d"), new File("s"), 4096, HostedRun.cpuDrawSets(true, lists));
        assertEquals("--set", on.get(on.indexOf("gpu=2d") - 1));
        List<String> off = HostedRun.command("/e", new File("i"), new File("d"), new File("s"), 4096, HostedRun.cpuDrawSets(false, lists));
        assertFalse(off.contains("gpu=2d"));
        assertFalse(HostedRun.command("/e", new File("i"), new File("d"), new File("s"), 4096, HostedRun.cpuDrawSets(true, not)).contains("gpu=2d"));
    }

    @Test
    public void asoftGpuRemoteReachesTheCommandOnlyInVulkanDrawingAndOnlyWhenRuntimeJsonListsIt() {
        String lists = "{\"engine\":{\"settings\":[\"gpu\",\"asoft-gpu\"]}}", not = "{\"engine\":{\"settings\":[\"gpu\"]}}";
        assertEquals(Collections.singletonList("asoft-gpu=remote"), HostedRun.vulkanDrawSets(true, lists, null));
        assertTrue(HostedRun.vulkanDrawSets(false, lists, null).isEmpty());
        assertTrue(HostedRun.vulkanDrawSets(true, not, null).isEmpty());
        assertTrue(HostedRun.vulkanDrawSets(true, "not json", null).isEmpty());
        List<String> on = HostedRun.command("/e", new File("i"), new File("d"), new File("s"), 4096, HostedRun.vulkanDrawSets(true, lists, null));
        assertEquals("--set", on.get(on.indexOf("asoft-gpu=remote") - 1));
    }

    @Test
    public void theDownloadedLayersPathReachesTheEngineOnlyWhenItKnowsAsoftGpuLib() {
        String both = "{\"engine\":{\"settings\":[\"asoft-gpu\",\"asoft-gpu-lib\"]}}", gpuOnly = "{\"engine\":{\"settings\":[\"asoft-gpu\"]}}";
        File layer = new File("/data/user/0/com.asoft.ios/files/gpu-layer/libreims_vgpu.so");
        assertEquals(java.util.Arrays.asList("asoft-gpu=remote", "asoft-gpu-lib=" + layer.getPath()), HostedRun.vulkanDrawSets(true, both, layer));
        assertEquals(Collections.singletonList("asoft-gpu=remote"), HostedRun.vulkanDrawSets(true, both, null));
        assertEquals(Collections.singletonList("asoft-gpu=remote"), HostedRun.vulkanDrawSets(true, gpuOnly, layer));
        assertTrue(HostedRun.vulkanDrawSets(false, both, layer).isEmpty());
        List<String> on = HostedRun.command("/e", new File("i"), new File("d"), new File("s"), 4096, HostedRun.vulkanDrawSets(true, both, layer));
        assertEquals("--set", on.get(on.indexOf("asoft-gpu-lib=" + layer.getPath()) - 1));
    }

    @Test
    public void theLayersVulkanFloorIsWhatItsPinNamesElse13() {
        int v11 = (1 << 22) | (1 << 12);
        assertEquals(v11, HostedRun.vulkanMin("{\"vulkan_layer\":{\"file\":\"libreims_vgpu.so\",\"vulkan_min\":\"1.1\"}}"));
        assertEquals(1 << 22, HostedRun.vulkanMin("{\"vulkan_layer\":{\"vulkan_min\":\"1.0\"}}"));
        assertEquals(HostedGate.VULKAN_MIN, HostedRun.vulkanMin("{\"vulkan_layer\":{\"vulkan_min\":\"1.3\"}}"));
        // none, a layer without the field, or one that is not 1.0 to 1.3: the layer as it is, 1.3
        for (String j : new String[] {null, "", "not json", "{}", "{\"vulkan_layer\":{}}", "{\"vulkan_layer\":{\"vulkan_min\":\"1.4\"}}",
                "{\"vulkan_layer\":{\"vulkan_min\":\"2.0\"}}", "{\"vulkan_layer\":{\"vulkan_min\":1.1}}", "{\"vulkan_layer\":{\"vulkan_min\":\"1.1.0\"}}",
                "{\"vulkan_layer\":\"1.1\"}"}) {
            assertEquals(String.valueOf(j), HostedGate.VULKAN_MIN, HostedRun.vulkanMin(j));
        }
    }

    @Test
    public void theVulkanWayIsCarriedWithTheProcessBesideTheEngineAnEngineThatKnowsItThePinnedLayerAndTheGuestsDriverAndItsKernelPinned()
            throws IOException {
        File dir = Files.createTempDirectory("libdir").toFile();
        try {
            File engine = new File(dir, HostedRun.ENGINE);
            String addon = "\"gpu_addon\":{\"file\":\"kernel.kc.gpuaddon\",\"size\":12779360,\"sha256\":\"" + "08cefd43".repeat(8) + "\",\"cdhashes\":["
                    + "{\"cdhash\":\"" + "788d93b8".repeat(5) + "\",\"name\":\"addons/NativeAdrenoMetal.bundle/NativeAdrenoMetal\"}";
            String reims = ",{\"cdhash\":\"" + "28d3ef4f".repeat(5) + "\",\"name\":\"" + HostedAddon.VULKAN_DRIVER + "\"}";
            String kernel = "],\"vulkan_kernel\":\"" + "a90660d8".repeat(8) + "\"}}";
            String layer = "\"vulkan_layer\":{\"file\":\"libreims_vgpu.so\",\"size\":21206808,\"sha256\":\"" + "c84d5de5".repeat(8) + "\"},";
            String eng = "{\"engine\":{\"settings\":[\"asoft-gpu\",\"asoft-gpu-lib\"]}," + layer;
            String lists = eng + addon + reims + kernel, not = "{\"engine\":{\"settings\":[\"gpu\"]}," + layer + addon + reims + kernel;
            String noLib = "{\"engine\":{\"settings\":[\"asoft-gpu\"]}," + layer + addon + reims + kernel;
            String noLayer = "{\"engine\":{\"settings\":[\"asoft-gpu\",\"asoft-gpu-lib\"]}," + addon + reims + kernel;
            String badLayer = lists.replace("c84d5de5".repeat(8), "c84d5de5");
            String noDriver = eng + addon + kernel, noAddon = "{\"engine\":{\"settings\":[\"asoft-gpu\",\"asoft-gpu-lib\"]}," + layer.substring(0, layer.length() - 1) + "}";
            String noKernel = eng + addon + reims + "]}}";
            assertTrue(engine.createNewFile());
            assertFalse(HostedRun.vulkanCarried(engine, lists));          // the process is missing
            assertTrue(new File(dir, HostedRun.GPU_HOST).createNewFile());
            assertTrue(HostedRun.vulkanCarried(engine, lists));           // the layer is not beside the engine: the start gets it
            assertFalse(HostedRun.vulkanCarried(engine, not));            // an engine that would refuse asoft-gpu
            assertFalse(HostedRun.vulkanCarried(engine, noLib));          // one that cannot hand the process the layer's path
            assertFalse(HostedRun.vulkanCarried(engine, noLayer));        // no layer pinned
            assertFalse(HostedRun.vulkanCarried(engine, badLayer));       // a pin that is no good
            assertFalse(HostedRun.vulkanCarried(engine, noDriver));       // an add-on without the guest's Metal driver for it
            assertFalse(HostedRun.vulkanCarried(engine, noAddon));
            assertFalse(HostedRun.vulkanCarried(engine, noKernel));       // no kernel pinned for the driver (one without its kext has no Metal)
            assertFalse(HostedRun.vulkanCarried(engine, null));
        } finally {
            for (File f : dir.listFiles()) {
                f.delete();
            }
            dir.delete();
        }
    }

    /** Issue 1531: iOS panicked, the engine stopped and ended its GPU process; the app blamed the GPU and drew on the CPU after it. */
    @Test
    public void aGpuProcessThatEndsAfterTheEngineSaidStoppingDidNotFail() {
        String stop = "[ 32100.249] xnuhost I stopping: the guest halted on cpu3 (reason 2, code 0)",
                gone = "[ 32100.525] xnuhost I gpu-host: gone (pid 1191, exit 0)",
                dead = "[ 32100.100] xnuhost E gpu-host: the register block is dead (a read timed out): reads give all ones, writes are dropped";
        HostedRun.VulkanWatch w = new HostedRun.VulkanWatch();
        assertNull(w.failure(null));
        assertNull(w.failure(stop));
        assertNull(w.failure("asoft-gpu-host: serve: bye: ending"));
        assertNull(w.failure(gone));
        // the GPU process went first, then the guest: that is its failure
        w = new HostedRun.VulkanWatch();
        assertEquals("the GPU process ended (exit 0)", w.failure(gone));
        assertNull(w.failure(stop));
        w = new HostedRun.VulkanWatch();
        assertEquals("the GPU process stopped answering (a read timed out)", w.failure(dead));
        // one that never started is told whichever side of "stopping" the engine says it on
        w = new HostedRun.VulkanWatch();
        assertNull(w.failure(stop));
        assertEquals("the GPU process could not be started",
                w.failure("[     0.210] xnuhost E gpu: asoft-gpu=remote: the GPU process could not be started"));
    }

    @Test
    public void theGpuProcessFailureLinesOfTheEngineAreToldInWords() {
        assertEquals("the GPU process could not be started",
                HostedRun.vulkanFailure("[     0.210] xnuhost E gpu: asoft-gpu=remote: the GPU process could not be started"));
        assertEquals("the phone's Vulkan driver refused the GPU device: vkCreateDevice: VK_ERROR_FEATURE_NOT_PRESENT",
                HostedRun.vulkanFailure("[     0.900] xnuhost I gpu-host: pid 4242 refused the device (status 3): vkCreateDevice: VK_ERROR_FEATURE_NOT_PRESENT"));
        assertEquals("the phone's Vulkan driver refused the GPU device",
                HostedRun.vulkanFailure("[     0.900] xnuhost I gpu-host: pid 4242 refused the device (status 3): "));
        assertEquals("the GPU process stopped answering (a read timed out)",
                HostedRun.vulkanFailure("[    12.000] xnuhost E gpu-host: the register block is dead (a read timed out): reads give all ones, writes are dropped"));
        assertEquals("the GPU process ended (signal 11)", HostedRun.vulkanFailure("[    30.100] xnuhost I gpu-host: gone (pid 4242, signal 11)"));
        assertEquals("the GPU process ended (exit 1)", HostedRun.vulkanFailure("gpu-host: gone (pid 4242, exit 1)"));
        assertEquals("the GPU process ended (the wire closed)", HostedRun.vulkanFailure("gpu-host: gone (pid 4242, the wire closed)"));
        assertEquals("the GPU process ended", HostedRun.vulkanFailure("gpu-host: gone (pid 4242)"));
        // what is not a failure
        assertNull(HostedRun.vulkanFailure("[     0.950] xnuhost I gpu-host: there (pid 4242, the device is made)"));
        assertNull(HostedRun.vulkanFailure("[     0.200] xnuhost I gpu-host: started /data/app/x/lib/arm64/libasoftgpuhost.so (pid 4242), wire fd 9"));
        assertNull(HostedRun.vulkanFailure("[     0.200] xnuhost I gpu: asoft-gpu=remote: /arm-io/reims-gpu: registers 0x2000 + 0x1000"));
        assertNull(HostedRun.vulkanFailure("gpu: 2D only: /dev/kgsl-3d0: No such file or directory"));
        assertNull(HostedRun.vulkanFailure(null));
    }

    @Test
    public void theRepositoryRuntimeJsonListsGpuForTheEngine() throws IOException {
        File f = new File("src/main/assets/hosted/runtime.json");
        if (!f.isFile()) {
            f = new File("app/src/main/assets/hosted/runtime.json");
        }
        String json = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        assertTrue(HostedRun.engineKnows(json, HostedRun.KEY_GPU));
        assertEquals(Collections.singletonList("gpu=2d"), HostedRun.cpuDrawSets(true, json));
    }
    @Test(expected = IllegalArgumentException.class)
    public void noEngineNoCommand() {
        HostedRun.command("", new File("i"), new File("d"), new File("s"), 4096, null);
    }

    @Test
    public void theEnvironmentKeepsTheAppsButNotTheNamesXnuhostReadsAsOptions() {
        Map<String, String> base = new HashMap<>();
        base.put("PATH", "/system/bin");
        base.put("ANDROID_DATA", "/data");
        base.put("ONEIOS_RUNTIME", "/data/local/tmp/oneios/runtime");
        base.put("ONEIOS_MODE", "takeover");
        base.put("XNUHOST_RUNNER", "x");
        List<String> e = Arrays.asList(HostedRun.environment(base));
        assertTrue(e.contains("PATH=/system/bin"));
        assertTrue(e.contains("ANDROID_DATA=/data"));
        assertEquals(2, e.size());
    }

    // -- the engine

    private static final String RUNTIME = "{\"engine\":{\"file\":\"libxnuhost.so\",\"size\":5,\"sha256\":"
            + "\"2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824\"}}";      // "hello"

    @Test
    public void theEngineIsTheOneRuntimeJsonRecords() throws IOException {
        File good = write("a", "hello".getBytes(StandardCharsets.US_ASCII));
        assertNull(HostedRun.engineProblem(good, RUNTIME));
        assertTrue(HostedRun.engineProblem(new File(dir, "none"), RUNTIME).contains("not in this build"));
        assertTrue(HostedRun.engineProblem(write("b", "hell".getBytes(StandardCharsets.US_ASCII)), RUNTIME).contains("4 bytes"));
        String other = HostedRun.engineProblem(write("c", "world".getBytes(StandardCharsets.US_ASCII)), RUNTIME);
        assertTrue(other, other.contains("SHA-256"));
        assertNotNull(HostedRun.engineProblem(good, ""));
        assertNotNull(HostedRun.engineProblem(good, "{\"mode\":1}"));
    }

    private static final String RUNTIME_WITH_HELPER = "{\"engine\":{\"file\":\"libxnuhost.so\",\"size\":5,\"sha256\":"
            + "\"2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824\"},\"audio_helper\":{\"file\":\"liboneiosaudio.so\","
            + "\"size\":5,\"sha256\":\"486ea46224d1bb4fb680f34f7c9ad96a8f24ec88be73ea8e5a6c65260e9cb8a7\"}}";      // "hello", "world"

    @Test
    public void theAudioHelperBesideTheEngineIsTheOneRuntimeJsonRecordsOrNoneAtAll() throws IOException {
        File engine = write(HostedRun.ENGINE, "hello".getBytes(StandardCharsets.US_ASCII));
        // no helper in this build: iOS 27 runs without sound, the start is not refused
        assertNull(HostedRun.engineProblem(engine, RUNTIME_WITH_HELPER));
        assertTrue(HostedRun.audioNote(engine, RUNTIME_WITH_HELPER, HostedSystem.IOS27).contains("no audio helper"));
        // the recorded one: started by xnuhost from beside the engine
        File helper = write(HostedRun.AUDIO_HELPER, "world".getBytes(StandardCharsets.US_ASCII));
        assertNull(HostedRun.engineProblem(engine, RUNTIME_WITH_HELPER));
        assertTrue(HostedRun.audioNote(engine, RUNTIME_WITH_HELPER, HostedSystem.IOS27).contains("486ea462"));
        assertEquals(helper.getAbsoluteFile(), HostedRun.audioHelperFile(engine));
        // another file under that name would be run with the app's rights: refused, like another engine
        write(HostedRun.AUDIO_HELPER, "wurld".getBytes(StandardCharsets.US_ASCII));
        String other = HostedRun.engineProblem(engine, RUNTIME_WITH_HELPER);
        assertTrue(other, other != null && other.contains("audio helper") && other.contains("SHA-256"));
        write(HostedRun.AUDIO_HELPER, "worlds".getBytes(StandardCharsets.US_ASCII));
        String longer = HostedRun.engineProblem(engine, RUNTIME_WITH_HELPER);
        assertTrue(longer, longer != null && longer.contains("6 bytes"));
        // a helper that is there and that runtime.json does not record (no entry, an entry with no hash, an empty one) is refused: a
        // check that passes when there is nothing to check against checks nothing
        write(HostedRun.AUDIO_HELPER, "world".getBytes(StandardCharsets.US_ASCII));
        String unrecorded = HostedRun.engineProblem(engine, RUNTIME);
        assertTrue(unrecorded, unrecorded != null && unrecorded.contains("records none"));
        assertTrue(HostedRun.audioNote(engine, RUNTIME, HostedSystem.IOS27).contains("runtime.json records none"));
        String noHash = HostedRun.engineProblem(engine, RUNTIME.substring(0, RUNTIME.length() - 1)
                + ",\"audio_helper\":{\"file\":\"liboneiosaudio.so\",\"size\":5}}");
        assertTrue(noHash, noHash != null && noHash.contains("no SHA-256"));
        String emptyHash = HostedRun.engineProblem(engine, RUNTIME.substring(0, RUNTIME.length() - 1)
                + ",\"audio_helper\":{\"file\":\"liboneiosaudio.so\",\"size\":5,\"sha256\":\"\"}}");
        assertTrue(emptyHash, emptyHash != null && emptyHash.contains("no SHA-256"));
        // no helper in the build: nothing to refuse, whatever runtime.json says
        assertTrue(helperFile().delete());
        assertNull(HostedRun.engineProblem(engine, RUNTIME));
        assertNull(HostedRun.engineProblem(engine, RUNTIME_WITH_HELPER));
        // and the engine's own problem is told first
        assertTrue(HostedRun.engineProblem(new File(dir, "none"), RUNTIME_WITH_HELPER).contains("not in this build"));
    }

    private File helperFile() {
        return new File(dir, HostedRun.AUDIO_HELPER);
    }

    @Test
    public void theHostsNameserversGoOnTheCommandLineAsOneSetting() {
        List<String> c = HostedRun.command("/lib/libxnuhost.so", new File("i"), new File("d"), new File("s"), 4096,
                Arrays.asList("render=fast", "wifi-dns=192.168.1.1,8.8.8.8"));
        int at = c.indexOf("wifi-dns=192.168.1.1,8.8.8.8");
        assertTrue(c.toString(), at > 0 && "--set".equals(c.get(at - 1)));
        assertTrue(c.toString(), c.indexOf("wifi=user") > 0 && c.indexOf("wifi=user") < at);       // user's, then its servers
    }

    // -- which process is xnuhost

    private static final String OWN = "/data/app/x/lib/arm64/libxnuhost.so\0--session-abi\0001\0--mode\0overlay\0--image\0/f\0";

    @Test
    public void onlyAnXnuhostOfThisModeIsOurs() {
        assertTrue(HostedRun.ownCmdline(OWN));
        assertTrue(HostedRun.ownCmdline("libxnuhost.so\0--session-abi\0001\0--mode\0overlay\0"));
        assertTrue(HostedRun.ownCmdline("libxnuhost.so\0--session-abi\0001\0--mode\0bench\0"));      // a K0 or K1 run still there after an update
        assertFalse(HostedRun.ownCmdline("/data/app/x/lib/arm64/libxnuhost.so\0--session-abi\0001\0--mode\0takeover\0"));
        assertFalse(HostedRun.ownCmdline("/data/app/x/lib/arm64/libxnuhost.so\0--selftest\0"));
        assertFalse(HostedRun.ownCmdline("/system/bin/sh\0-c\0libxnuhost.so --session-abi 1 --mode bench\0"));
        assertFalse(HostedRun.ownCmdline("/x/notlibxnuhost.so\0--session-abi\0001\0--mode\0bench\0"));
        assertFalse(HostedRun.ownCmdline(""));
        assertFalse(HostedRun.ownCmdline(null));
    }

    @Test
    public void thePidFileHoldsAPid() throws IOException {
        File s = new File(dir, "session");
        s.mkdirs();
        assertEquals(0, HostedRun.pidFile(s));
        Files.write(new File(s, "xnuhost.pid").toPath(), "4242\n".getBytes(StandardCharsets.US_ASCII));
        assertEquals(4242, HostedRun.pidFile(s));
        for (String bad : new String[] {"", "abc", "0\n", "1\n", "-5\n", "99999999999999999999999\n", "12 34\n"}) {
            Files.write(new File(s, "xnuhost.pid").toPath(), bad.getBytes(StandardCharsets.US_ASCII));
            assertEquals(bad, 0, HostedRun.pidFile(s));
        }
    }

    /** A phone of one process table: pid -> command line; the signals and the clock are recorded. */
    private static final class FakeProc implements HostedRun.Proc {
        final Map<Integer, String> cmd = new HashMap<>();
        final List<String> signals = new ArrayList<>();
        long now;
        /** pid -> the signal that ends it ("TERM", "KILL"); a pid that is not in the map never ends. */
        final Map<Integer, String> endsOn = new HashMap<>();

        @Override
        public String cmdline(int pid) {
            return cmd.getOrDefault(pid, "");
        }

        @Override
        public boolean alive(int pid) {
            return cmd.containsKey(pid);
        }

        @Override
        public void term(int pid) {
            signals.add("TERM " + pid);
            if ("TERM".equals(endsOn.get(pid))) {
                cmd.remove(pid);
            }
        }

        @Override
        public void kill(int pid) {
            signals.add("KILL " + pid);
            if ("KILL".equals(endsOn.get(pid)) || "TERM".equals(endsOn.get(pid))) {
                cmd.remove(pid);
            }
        }

        @Override
        public long now() {
            return now;
        }

        @Override
        public void sleep(long ms) {
            now += ms;
        }
    }

    private File session(String pid) throws IOException {
        File s = new File(dir, "session");
        s.mkdirs();
        Files.write(new File(s, "xnuhost.pid").toPath(), (pid + "\n").getBytes(StandardCharsets.US_ASCII));
        return s;
    }

    @Test
    public void aLivePidWithOurCommandLineIsTheRun() throws IOException {
        FakeProc p = new FakeProc();
        p.cmd.put(777, OWN);
        assertEquals(777, HostedRun.livePid(session("777"), p));
        // the pid file of a run that ended: that process is gone
        assertEquals(0, HostedRun.livePid(session("778"), p));
        // a pid that another program has now
        p.cmd.put(779, "/system/bin/surfaceflinger\0");
        assertEquals(0, HostedRun.livePid(session("779"), p));
    }

    @Test
    public void theStopTermsAndWaitsForXnuhostToEnd() throws IOException {
        FakeProc p = new FakeProc();
        p.cmd.put(777, OWN);
        p.endsOn.put(777, "TERM");
        String r = HostedRun.stop(session("777"), p, 20_000);
        assertEquals(Collections.singletonList("TERM 777"), p.signals);
        assertTrue(r, r.contains("ended") && r.contains("TERM"));
    }

    @Test
    public void aStopXnuhostIgnoresGetsAKillAfterTheGrace() throws IOException {
        FakeProc p = new FakeProc();
        p.cmd.put(777, OWN);
        p.endsOn.put(777, "KILL");
        String r = HostedRun.stop(session("777"), p, 20_000);
        assertEquals(Arrays.asList("TERM 777", "KILL 777"), p.signals);
        assertTrue("the grace was waited out: " + p.now, p.now >= 20_000);
        assertTrue(r, r.contains("KILL"));
    }

    @Test
    public void aPidThatIsNotXnuhostIsNeverSignalled() throws IOException {
        FakeProc p = new FakeProc();
        p.cmd.put(500, "/system/bin/surfaceflinger\0");
        p.endsOn.put(500, "TERM");
        String r = HostedRun.stop(session("500"), p, 20_000);
        assertTrue(p.signals.isEmpty());
        assertTrue(r, r.contains("no xnuhost"));
        // nor a pid file with nothing in it
        assertTrue(HostedRun.stop(new File(dir, "nowhere"), p, 20_000).contains("no xnuhost"));
        assertTrue(p.signals.isEmpty());
    }

    @Test
    public void theStateLetterOfProcStat() {
        assertEquals('S', HostedRun.stateOf("123 (libxnuhost.so) S 1 123 123 0 -1 4194560"));
        assertEquals('Z', HostedRun.stateOf("123 (xnu (host)) Z 1 123"));       // a name with parentheses
        assertEquals('?', HostedRun.stateOf(""));
        assertEquals('?', HostedRun.stateOf(null));
    }

    // -- how a run ended

    @Test
    public void exitStatusesAreToldApart() {
        assertTrue(HostedRun.cleanExit(0));
        assertFalse(HostedRun.cleanExit(2 << 8));
        assertFalse(HostedRun.cleanExit(9));                // killed by signal 9
        assertFalse(HostedRun.cleanExit(-1));
        assertEquals("iOS 27 shut down", HostedRun.exitText(0));
        assertTrue(HostedRun.exitText(2 << 8).contains("Data store is in use"));
        assertTrue(HostedRun.exitText(4 << 8).contains("panicked"));
        assertTrue(HostedRun.exitText(9).contains("signal 9"));
        assertTrue(HostedRun.exitText(9).contains("KILL"));
        assertTrue(HostedRun.exitText(77 << 8).contains("code 77"));
        assertTrue(HostedRun.exitText(-1).contains("not known"));
    }

    // -- before a start

    @Test
    public void aStartClearsTheMarkersOfTheRunBeforeAndKeepsItsLog() throws IOException {
        File root = new File(dir, "hosted27");
        HostedRun.prepare(root);
        assertTrue(HostedRun.image(root).isDirectory() && HostedRun.data(root).isDirectory()
                && HostedRun.session(root).isDirectory() && HostedRun.out(root).isDirectory());
        Files.write(new File(HostedRun.session(root), "ready").toPath(), "ready\n".getBytes(StandardCharsets.US_ASCII));
        Files.write(new File(HostedRun.session(root), "return.request").toPath(), new byte[0]);
        Files.write(new File(HostedRun.session(root), "xnuhost.pid").toPath(), "5\n".getBytes(StandardCharsets.US_ASCII));
        Files.write(new File(HostedRun.out(root), HostedRun.LOG).toPath(), "last run\n".getBytes(StandardCharsets.US_ASCII));
        HostedRun.prepare(root);
        assertFalse(new File(HostedRun.session(root), "ready").exists());
        assertFalse(new File(HostedRun.session(root), "return.request").exists());
        // the pid file is xnuhost's to rewrite; HostedRun.livePid checks the process, not the file's age
        assertTrue(new File(HostedRun.session(root), "xnuhost.pid").exists());
        assertFalse(new File(HostedRun.out(root), HostedRun.LOG).exists());
        assertEquals("last run\n", new String(Files.readAllBytes(new File(HostedRun.out(root), HostedRun.LOG_PREV).toPath()),
                StandardCharsets.US_ASCII));
    }

    @Test
    public void aStartAlsoClearsWhatTheOverlayLeftForThePhoneButNotTheRest() throws IOException {
        // the last brightness would be on the screen until xnuhost publishes a new one, a last vibration would be acted on again
        File root = new File(dir, "hosted27");
        HostedRun.prepare(root);
        File session = HostedRun.session(root);
        for (String name : new String[] {"brightness", "brightness.tmp", "haptic", "haptic.tmp", "display-power", "display-power.tmp",
                "ready", "return.request"}) {
            Files.write(new File(session, name).toPath(), "1\n".getBytes(StandardCharsets.US_ASCII));
        }
        // what stays: the guest's own pid file, the app's copies of the phone's state (rewritten at the start), the nameservers' file
        for (String name : new String[] {"xnuhost.pid", "resolv.conf", "threads"}) {
            Files.write(new File(session, name).toPath(), "x\n".getBytes(StandardCharsets.US_ASCII));
        }
        Files.createDirectories(new File(session, "power_supply/battery").toPath());
        Files.write(new File(session, "power_supply/battery/capacity").toPath(), "50\n".getBytes(StandardCharsets.US_ASCII));
        HostedRun.prepare(root);
        for (String name : HostedRun.STALE_SESSION_FILES) {
            assertFalse(name, new File(session, name).exists());
        }
        assertTrue(new File(session, "xnuhost.pid").exists() && new File(session, "resolv.conf").exists() && new File(session, "threads").exists());
        assertTrue(new File(session, "power_supply/battery/capacity").exists());
        // the list names the three overlay files
        List<String> stale = Arrays.asList(HostedRun.STALE_SESSION_FILES);
        assertTrue(stale.contains("brightness") && stale.contains("haptic") && stale.contains("display-power"));
    }

    // -- exit 2 because a live xnuhost holds the store

    private static final String IN_USE_LINE = "[    0.012] xnuhost E data: /data/user/0/x/files/hosted27/run/data is in use by another xnuhost (pid 4242): not started";

    @Test
    public void anExit2WithTheInUseLineIsNotACrashButAnyOtherExit2IsAsItWas() {
        assertTrue(HostedRun.inUseByAnother(2 << 8, IN_USE_LINE));
        assertFalse(HostedRun.inUseByAnother(2 << 8, "xnuhost: bad setting wifi=x"));
        assertFalse(HostedRun.inUseByAnother(2 << 8, ""));
        assertFalse(HostedRun.inUseByAnother(2 << 8, null));
        // only an exit with code 2: not 4 (a panic), not a signal, not an unknown status
        assertFalse(HostedRun.inUseByAnother(4 << 8, IN_USE_LINE));
        assertFalse(HostedRun.inUseByAnother(9, IN_USE_LINE));
        assertFalse(HostedRun.inUseByAnother(-1, IN_USE_LINE));
        assertFalse(HostedRun.inUseByAnother(0, IN_USE_LINE));
        // the exit text of any exit 2 is unchanged
        assertTrue(HostedRun.exitText(2 << 8).contains("exit 2"));
    }

    @Test
    public void theLastLineIsTheLastThatIsNotEmpty() {
        assertEquals("b", HostedRun.lastLine("a\nb\n\n  \n"));
        assertEquals("b", HostedRun.lastLine("a\r\nb\r\n"));
        assertEquals("", HostedRun.lastLine(""));
        assertEquals("", HostedRun.lastLine(null));
        assertTrue(HostedRun.inUseByAnother(2 << 8, HostedRun.lastLine("boot\n" + IN_USE_LINE + "\n")));
    }

    @Test
    public void theEngineHomeIsTheAppsFilesFolder() {
        Map<String, String> base = new HashMap<>();
        base.put("PATH", "/system/bin");
        base.put("HOME", "/");
        File files = new File("/data/user/0/app/files");
        List<String> e = Arrays.asList(HostedRun.environment(base, files));
        assertTrue(e.contains("HOME=" + files.getPath()));
        assertFalse(e.contains("HOME=/"));
        assertTrue(e.contains("PATH=/system/bin"));
        assertEquals("/", base.get("HOME"));
    }

    @Test
    public void theLifeLineVariableIsNeverPassedOnFromTheApp() {
        Map<String, String> base = new HashMap<>();
        base.put("PATH", "/system/bin");
        base.put("ASOFT_LIFE_FD", "99");
        assertEquals(Arrays.asList("PATH=/system/bin"), Arrays.asList(HostedRun.environment(base)));
        assertEquals("ASOFT_LIFE_FD", HostedRun.LIFE_FD);
    }

    // -- the logs of a start

    private static File logFile(File root, String name) {
        return new File(HostedRun.out(root), name);
    }

    private static void put(File f, String text) throws IOException {
        Files.write(f.toPath(), text.getBytes(StandardCharsets.US_ASCII));
    }

    private static String get(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.US_ASCII);
    }

    @Test
    public void anExtraGenerationIsKeptForACutRunAndForOneThatEndedWithin10SecondsOfItsStart() {
        assertTrue(HostedRun.keepExtraGeneration(true, -1));           // the run marker is still there: cut
        assertTrue(HostedRun.keepExtraGeneration(true, 600_000));
        assertTrue(HostedRun.keepExtraGeneration(false, 0));           // a run whose end was not seen
        assertTrue(HostedRun.keepExtraGeneration(false, 700));
        assertTrue(HostedRun.keepExtraGeneration(false, 10_000));      // within 10 s
        assertFalse(HostedRun.keepExtraGeneration(false, 10_001));
        assertFalse(HostedRun.keepExtraGeneration(false, 3_600_000));
        assertFalse(HostedRun.keepExtraGeneration(false, -1));         // none known
    }

    @Test
    public void aShortRunsLogPushesTheOneBeforeItToTheSecondGenerationInsteadOfDroppingIt() throws IOException {
        File root = new File(dir, "hosted27");
        HostedRun.prepare(root);
        put(logFile(root, HostedRun.LOG_PREV), "the good run\n");
        put(logFile(root, HostedRun.LOG), "the failed start\n");
        HostedRun.prepare(root, true);
        assertEquals("the failed start\n", get(logFile(root, HostedRun.LOG_PREV)));
        assertEquals("the good run\n", get(logFile(root, HostedRun.LOG_PREV2)));
        assertFalse(logFile(root, HostedRun.LOG).exists());
    }

    @Test
    public void aNormalStartKeepsOneGenerationAsBefore() throws IOException {
        File root = new File(dir, "hosted27");
        HostedRun.prepare(root);
        put(logFile(root, HostedRun.LOG_PREV), "older\n");
        put(logFile(root, HostedRun.LOG), "last\n");
        HostedRun.prepare(root, false);
        assertEquals("last\n", get(logFile(root, HostedRun.LOG_PREV)));
        assertFalse(logFile(root, HostedRun.LOG_PREV2).exists());
    }

    @Test
    public void theExtraGenerationNeedsALogAndAPrevToMove() throws IOException {
        File root = new File(dir, "hosted27");
        HostedRun.prepare(root);
        // no log at all (a start that was refused before it made one): nothing moves, the prev stays
        put(logFile(root, HostedRun.LOG_PREV), "kept\n");
        HostedRun.prepare(root, true);
        assertEquals("kept\n", get(logFile(root, HostedRun.LOG_PREV)));
        assertFalse(logFile(root, HostedRun.LOG_PREV2).exists());
        // a log and no prev: it becomes the prev, no second generation is made up
        Files.delete(logFile(root, HostedRun.LOG_PREV).toPath());
        put(logFile(root, HostedRun.LOG), "only\n");
        HostedRun.prepare(root, true);
        assertEquals("only\n", get(logFile(root, HostedRun.LOG_PREV)));
        assertFalse(logFile(root, HostedRun.LOG_PREV2).exists());
    }

    // -- the settings

    @Test
    public void whatARunNeedsGrowsWithTheRam() {
        assertEquals((3072L * 3 / 4 + 1536) << 20, HostedPrefs.needBytes(3072));
        assertTrue(HostedPrefs.needBytes(6144) > HostedPrefs.needBytes(4096));
        // 4 GiB: about 4.5 GiB
        assertEquals(4608L << 20, HostedPrefs.needBytes(4096));
    }

    @Test
    public void onlyTheS25UltraIsOffered() {
        assertTrue(HostedDevice.modelOk("SM-S938B"));
        assertTrue(HostedDevice.modelOk("SM-S938U1"));
        assertFalse(HostedDevice.modelOk("SM-G965F"));
        assertFalse(HostedDevice.modelOk("SM-S928B"));
        assertFalse(HostedDevice.modelOk(null));
    }
    @Test
    public void theScreenQualityIsXnuhostsRenderFastWhenOn() {
        // fast is the default: two thirds of the panel (960 x 2080 at @2x), for a phone that keeps Android running beside iOS.
        // The display's plan carries it with the frame's size (HostedDisplayTest has the sizes).
        assertEquals("Fast", HostedPrefs.renderLabel(true));
        assertEquals("Full", HostedPrefs.renderLabel(false));
        java.util.List<String> fast = HostedRun.command("/lib/libxnuhost.so", new java.io.File("/i"), new java.io.File("/d"),
                new java.io.File("/s"), 4096, HostedDisplay.plan(HostedDisplay.AUTO, 100, true, new int[] {1440, 3120}).sets());
        int at = fast.indexOf("render=fast");
        assertTrue(fast.toString(), at > 0 && "--set".equals(fast.get(at - 1)));
        // the full-quality command has no render setting at all (xnuhost's unset is full)
        java.util.List<String> full = HostedRun.command("/lib/libxnuhost.so", new java.io.File("/i"), new java.io.File("/d"),
                new java.io.File("/s"), 4096, HostedDisplay.plan(HostedDisplay.AUTO, 100, false, new int[] {1440, 3120}).sets());
        assertFalse(full.toString(), full.toString().contains("render"));
    }

    @Test
    public void aDevBuildsMeasuringArgumentsComeFromAFileOneALine() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("devargs").toFile();
        java.io.File f = new java.io.File(dir, HostedPrefs.DEV_ARGS);
        // no file: nothing
        assertTrue(HostedPrefs.devArgs(f).isEmpty());
        assertTrue(HostedPrefs.devArgs(null).isEmpty());
        java.nio.file.Files.write(f.toPath(), java.util.Arrays.asList("# a measuring run", "", "--input-script",
                "  /data/x/ab.script  ", "--set", "display-fps=1"), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(java.util.Arrays.asList("--input-script", "/data/x/ab.script", "--set", "display-fps=1"), HostedPrefs.devArgs(f));
        // the runtime folder is never named, whatever the file says: the whole file is dropped
        java.nio.file.Files.write(f.toPath(), java.util.Arrays.asList("--set", "display-fps=1", "--runtime", "/data/local/tmp/oneios/runtime"),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(HostedPrefs.devArgs(f).isEmpty());
        java.nio.file.Files.write(f.toPath(), java.util.Arrays.asList("--set", "runtime=/x"), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(HostedPrefs.devArgs(f).isEmpty());
        f.delete();
        dir.delete();
    }

    // -- the GPU pool words of iOS 27's backboardd (bbPoolWords) -----------------------------------------------------

    private static final String BB = "oneios-bb-idle-max-mib=320 oneios-bb-bo-cache-mb=128";

    @Test
    public void theGpuPoolWordsStartAtFourGiB() {
        List<String> none = Collections.emptyList();
        assertEquals("", HostedRun.bbPoolWords(HostedSystem.IOS27, 4095, none));
        assertEquals(BB, HostedRun.bbPoolWords(HostedSystem.IOS27, 4096, none));
        assertEquals(BB, HostedRun.bbPoolWords(HostedSystem.IOS27, 6144, null));
        // an unknown size keeps the defaults
        assertEquals("", HostedRun.bbPoolWords(HostedSystem.IOS27, 0, none));
        assertEquals("", HostedRun.bbPoolWords(HostedSystem.IOS27, -1, none));
    }

    @Test
    public void theGpuPoolWordsAreIos27Only() {
        for (HostedSystem s : new HostedSystem[]{HostedSystem.IOS16, HostedSystem.WATCHOS, HostedSystem.MACOS, null}) {
            assertEquals("", HostedRun.bbPoolWords(s, 8192, null));
        }
    }

    @Test
    public void aGpuPoolWordThatIsAlreadyThereIsNotGivenTwice() {
        assertEquals("oneios-bb-bo-cache-mb=128", HostedRun.bbPoolWords(HostedSystem.IOS27, 6144,
                Arrays.asList("--set", "boot-args-add=asoft-warm=0 oneios-bb-idle-max-mib=512")));
        assertEquals("oneios-bb-idle-max-mib=320", HostedRun.bbPoolWords(HostedSystem.IOS27, 4096, Arrays.asList("oneios-bb-bo-cache-mb=64")));
        assertEquals("", HostedRun.bbPoolWords(HostedSystem.IOS27, 4096,
                Arrays.asList("oneios-bb-idle-max-mib=1", "x oneios-bb-bo-cache-mb=2", null)));
    }

    @Test
    public void theGpuPoolWordsPassTheKitWordCheckOfTheCommand() {
        File f = new File("/x");
        List<String> cmd = HostedRun.command("/e", f, f, f, 4096, null, "", ("asoft-jobs-cache=1 " + BB).trim());
        assertTrue(String.join(" ", cmd).contains("asoft-warm=0 asoft-jobs-cache=1 " + BB));
    }
}
