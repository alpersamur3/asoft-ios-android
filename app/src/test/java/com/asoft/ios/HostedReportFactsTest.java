package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class HostedReportFactsTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final String GPU = "[     1.204] xnuhost I gpu: drm2kgsl on /dev/kgsl-3d0: chip 0x44050000 (gpu id 6850), GPU addresses 0x100000000";

    private static HostedReportFacts.Scan scan(String... lines) {
        HostedReportFacts.Scan s = new HostedReportFacts.Scan();
        for (String l : lines) {
            s.line(l);
        }
        return s;
    }

    @Test
    public void gpuNamesTheChipAndTheKernel() {
        HostedReportFacts.Scan s = scan(GPU);
        assertEquals("Adreno, KGSL chip 0x44050000 (gpu id 6850), kernel 6.6.30-android15-8-gabc",
                HostedReportFacts.gpu(s, "Adreno", "6.6.30-android15-8-gabc"));
        // no engine line: the family and the kernel only, and with nothing known, nothing
        assertEquals("Adreno, kernel 5.10.1", HostedReportFacts.gpu(scan("xnuhost I life line: ok"), "Adreno", "5.10.1"));
        assertEquals("", HostedReportFacts.gpu(scan(), "", ""));
        assertEquals("", HostedReportFacts.gpu(null, null, null));
    }

    @Test
    public void graphicsSaysMetalWithTheAddonOrCpu() {
        HostedReportFacts.Scan on = scan(GPU), off = scan("[     1.1] xnuhost I gpu: 2D only: /dev/kgsl-3d0: Permission denied");
        assertEquals("Metal on the phone's GPU (the engine opened its GPU), add-on SHA-256 1a2b3c4d",
                HostedReportFacts.graphics(HostedReportFacts.METAL, "1a2b3c4d", on));
        assertEquals("Metal on the phone's GPU, add-on SHA-256 not known", HostedReportFacts.graphics(HostedReportFacts.METAL, "", null));
        assertEquals("Metal was asked for, the engine drew 2D only (/dev/kgsl-3d0: Permission denied); add-on SHA-256 1a2b3c4d",
                HostedReportFacts.graphics(HostedReportFacts.METAL, "1a2b3c4d", off));
        assertEquals("CPU drawing", HostedReportFacts.graphics(HostedReportFacts.CPU, "", null));
        assertEquals("CPU drawing (/dev/kgsl-3d0: Permission denied)", HostedReportFacts.graphics(HostedReportFacts.CPU, "", off));
        // the app did not say: the engine's line alone, else nothing
        assertEquals("CPU drawing (/dev/kgsl-3d0: Permission denied)", HostedReportFacts.graphics("", "", off));
        assertEquals("", HostedReportFacts.graphics("", "", scan()));
    }

    @Test
    public void graphicsSaysVulkanWithWhatTheGpuProcessDid() {
        String made = "[     0.3] xnuhost I gpu: asoft-gpu=remote: /arm-io/reims-gpu: registers 0x2a0000000 + 0x10000",
                there = "[     0.9] xnuhost I gpu-host: there (pid 42, the device is made)",
                gone = "[    40.0] xnuhost I gpu-host: gone (pid 42, signal 11)",
                refused = "[     0.9] xnuhost I gpu-host: pid 42 refused the device (status 3): no shaderInt64";
        HostedReportFacts.Scan s = scan(made, there);
        assertTrue(s.gpuVulkan, s.gpuVulkan.startsWith("asoft-gpu=remote: /arm-io/reims-gpu"));
        assertEquals("Metal through the phone's Vulkan driver (the GPU process made its device), add-on SHA-256 1a2b3c4d",
                HostedReportFacts.graphics(HostedReportFacts.VULKAN, "1a2b3c4d", s));
        assertEquals("Metal through the phone's Vulkan driver (the GPU process made its device; later the GPU process ended (signal 11)), add-on SHA-256 1a2b3c4d",
                HostedReportFacts.graphics(HostedReportFacts.VULKAN, "1a2b3c4d", scan(made, there, gone)));
        assertEquals("Metal through the phone's Vulkan driver (the phone's Vulkan driver refused the GPU device: no shaderInt64), add-on SHA-256 not known",
                HostedReportFacts.graphics(HostedReportFacts.VULKAN, "", scan(made, refused, gone)));
        assertEquals("Metal through the phone's Vulkan driver, add-on SHA-256 not known", HostedReportFacts.graphics(HostedReportFacts.VULKAN, "", null));
        // the engine stopped first: its GPU process ended with it and did not fail (issue 1531)
        assertEquals("", scan(made, there, "[    39.7] xnuhost I stopping: the guest halted on cpu3 (reason 2, code 0)", gone).hostEnd);
        // the first failure stays (the end's "gone" after a refusal does not replace it)
        assertEquals("the phone's Vulkan driver refused the GPU device: no shaderInt64", scan(made, refused, gone).hostEnd);
    }

    @Test
    public void faultsCountResetsAndTakeTheClientsLastValues() {
        HostedReportFacts.Scan s = scan(GPU,
                "[ 10.0] xnuhost E drm2kgsl: queue 3: the GPU was reset with this context guilty (fault 1 of the context)",
                "[ 11.0] xnuhost E drm2kgsl: queue 3: the GPU was reset with this context guilty (fault 2 of the context)",
                "[ 12.0] xnuhost E drm2kgsl: queue 5: the GPU was reset with this context involved (fault 1 of the context)",
                "oneios-gpu-clients: backboardd 82+9 MiB (0 refusals, 1 fence timeouts)",
                "oneios-gpu-clients: backboardd 82+9 MiB (0 refusals, 4 fence timeouts)");
        assertEquals(3, s.resets());
        assertEquals("3 GPU resets (2 guilty, 1 involved, highest fault 2 of a context), 4 fence timeouts, 0 refusals",
                HostedReportFacts.faults(s));
        // a clean run that printed the client line: zero is a fact
        assertEquals("0 GPU resets, 0 fence timeouts, 0 refusals",
                HostedReportFacts.faults(scan("oneios-gpu-clients: backboardd 82+9 MiB (0 refusals, 0 fence timeouts)")));
        // nothing of either kind in the log: no claim
        assertEquals("", HostedReportFacts.faults(scan(GPU)));
        assertEquals("", HostedReportFacts.faults(null));
    }

    @Test
    public void pressureIsTheLastLineCut() {
        StringBuilder long1 = new StringBuilder("[ 50.0] xnuhost I memory: asoft-pressure: ");
        for (int i = 0; i < 40; i++) {
            long1.append("0123456789");
        }
        HostedReportFacts.Scan s = scan("[ 1.0] xnuhost I memory: asoft-pressure: first", long1.toString(), "[ 60.0] xnuhost I other: x");
        assertEquals(HostedReportFacts.MAX_PRESSURE, s.pressure.length());
        assertTrue(s.pressure.startsWith("memory: asoft-pressure: 0123"));
        assertEquals("memory: asoft-pressure: last one", HostedReportFacts.pressure(scan(long1.toString(), "memory: asoft-pressure: last one")));
        assertEquals("", HostedReportFacts.pressure(scan(GPU)));
        // a line that only mentions the word is not the bridge's
        assertEquals("", HostedReportFacts.pressure(scan("[ 1.0] xnuhost I input: touch (pressure: 0..0) not ours")));
    }

    @Test
    public void readTakesOnlyWholeLinesAndContinuesWhereItStopped() throws Exception {
        File log = tmp.newFile("xnuhost.log");
        Files.write(log.toPath(), (GPU + "\n[ 5.0] xnuhost I memory: asoft-pressure: one\n[ 6.0] xnuhost I memory: asoft-pressure: tw").getBytes(StandardCharsets.UTF_8));
        HostedReportFacts.Scan s = new HostedReportFacts.Scan();
        s.read(log);
        assertEquals("memory: asoft-pressure: one", s.pressure);
        assertFalse(s.gpuOn.isEmpty());
        Files.write(log.toPath(), (GPU + "\n[ 5.0] xnuhost I memory: asoft-pressure: one\n[ 6.0] xnuhost I memory: asoft-pressure: two\n").getBytes(StandardCharsets.UTF_8));
        s.read(log);
        assertEquals("memory: asoft-pressure: two", s.pressure);
        // a shorter log is a new run's: read from its start
        Files.write(log.toPath(), "[ 1.0] xnuhost I memory: asoft-pressure: new\n".getBytes(StandardCharsets.UTF_8));
        s.read(log);
        assertEquals("memory: asoft-pressure: new", s.pressure);
        assertEquals("", s.gpuOn);
        // no log: nothing changes
        s.read(new File(tmp.getRoot(), "none.log"));
        assertEquals("memory: asoft-pressure: new", s.pressure);
    }

    @Test
    public void ofAndShort8() {
        HostedReportFacts.Facts f = HostedReportFacts.of(scan(), "", "", "", "");
        assertFalse(f.any());
        assertEquals("abcdef01", HostedReportFacts.short8("abcdef0123456789"));
        assertEquals("", HostedReportFacts.short8(null));
        assertEquals("", HostedReportFacts.short8("abc"));
    }
}
