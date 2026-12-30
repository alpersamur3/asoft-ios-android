package com.asoft.ios;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The GPU, graphics, GPU fault and memory pressure facts of an iOS 27 run, as the crash record's header and the works report
 * carry them (HostedCrash.header, WorksText) so that reports from different phones can be compared. They come from xnuhost's
 * own log (what the engine said about the GPU it opened, the guest's GPU client counts, the kernel driver's reset lines, the
 * pressure bridge) and from what the app decided at the start (Metal or CPU drawing, the add-on beside the kernel). A source that
 * is not there gives an empty text, never a guess. Pure (HostedReportFactsTest): {@link Scan} reads the log, the rest is text.
 *
 * The frame gaps (p50, p95, p99, gaps over 50 ms) are not here: they need the engine's frames.csv, which only a measuring run of a
 * dev build asks for (the "display-fps=1" word of HostedPrefs.devArgs); the app never turns it on, so a record has no such field.
 *
 * What the lines look like (the engine's and the guest's):
 *   "[  1.204] xnuhost I gpu: drm2kgsl on /dev/kgsl-3d0: chip 0x44050000 (gpu id 6850), ..."   or   "gpu: 2D only: WHY"
 *   "oneios-gpu-clients: backboardd 82+9 MiB (0 refusals, 0 fence timeouts)"
 *   "queue 3: the GPU was reset with this context guilty (fault 2 of the context)"   (guilty or involved)
 *   "[ 99.1] xnuhost I memory: asoft-pressure: target ..." (the engine's own prefix, seen in the S25 logs of 2026-12-13)
 */
final class HostedReportFacts {
    private HostedReportFacts() {}

    /** The pressure line is cut to this many characters. */
    static final int MAX_PRESSURE = 200;

    /** How the run drew, as HostedService decided at the start (HostedCrash.End.draw). */
    static final String METAL = "metal", CPU = "cpu", VULKAN = "vulkan";

    private static final Pattern PREFIX = Pattern.compile("^\\[[ 0-9.]+\\]\\s+(?:xnuhost\\s+)?[A-Z]\\s+");
    private static final Pattern CHIP = Pattern.compile("chip (0x[0-9a-fA-F]+) \\(gpu id (\\d+)\\)");
    private static final Pattern RESET = Pattern.compile(
            "the GPU was reset with this context (guilty|involved)(?: \\(fault (\\d+) of the context\\))?");
    private static final Pattern CLIENT = Pattern.compile(
            "([A-Za-z_][\\w.-]*) \\d+\\+\\d+ MiB \\((\\d+) refusals?, (\\d+) fence timeouts?\\)");
    private static final String GPU_ON = "gpu: drm2kgsl on ", GPU_OFF = "gpu: 2D only: ", CLIENTS = "oneios-gpu-clients:",
            PRESSURE = "memory: asoft-pressure:", GPU_VULKAN = "gpu: asoft-gpu=remote: ", HOST_THERE = "gpu-host: there ";

    /** What xnuhost's log said, read in steps while the run lives (read) and once more at its end. */
    static final class Scan {
        /** the engine's GPU line from "drm2kgsl on" on; "" = none seen */
        String gpuOn = "";
        /** why the engine drew on the CPU only ("gpu: 2D only: WHY"); "" = not said */
        String gpuOff = "";
        /** the engine made the guest's GPU for its GPU process ("gpu: asoft-gpu=remote: /arm-io/reims-gpu: ..."); "" = not seen */
        String gpuVulkan = "";
        /** the GPU process made its Vulkan device ("gpu-host: there ...") */
        boolean hostThere;
        /** its first failure or end, in HostedRun.vulkanFailure's words; "" = none seen */
        String hostEnd = "";
        private final HostedRun.VulkanWatch gpuWatch = new HostedRun.VulkanWatch();
        int guilty, involved, highestFault = -1;
        /** per GPU client: {refusals, fence timeouts} as of its last line */
        final Map<String, int[]> clients = new LinkedHashMap<>();
        /** the pressure bridge's last line, cut; "" = none */
        String pressure = "";
        /** bytes of the log consumed (up to its last line end) */
        long offset;

        /** One line of the log. */
        void line(String l) {
            Matcher p = PREFIX.matcher(l);
            String body = p.find() ? l.substring(p.end()) : l;
            String gpuFailure = gpuWatch.failure(l);
            if (body.startsWith(GPU_ON)) {
                gpuOn = body.substring("gpu: ".length()).trim();
            } else if (body.startsWith(GPU_OFF)) {
                gpuOff = body.substring(GPU_OFF.length()).trim();
            } else if (body.startsWith(GPU_VULKAN) && body.contains("/arm-io/reims-gpu")) {
                gpuVulkan = body.substring("gpu: ".length()).trim();
            } else if (body.startsWith(HOST_THERE)) {
                hostThere = true;
            } else if (body.startsWith("gpu") && hostEnd.isEmpty() && gpuFailure != null) {
                hostEnd = gpuFailure;
            } else if (body.startsWith(PRESSURE)) {
                pressure = body.length() > MAX_PRESSURE ? body.substring(0, MAX_PRESSURE).trim() : body.trim();
            }
            if (l.contains("the GPU was reset with this context")) {
                Matcher m = RESET.matcher(l);
                if (m.find()) {
                    if ("guilty".equals(m.group(1))) {
                        guilty++;
                    } else {
                        involved++;
                    }
                    if (m.group(2) != null) {
                        highestFault = Math.max(highestFault, Integer.parseInt(m.group(2)));
                    }
                }
            }
            if (l.contains(CLIENTS)) {
                Matcher m = CLIENT.matcher(l);
                while (m.find()) {
                    clients.put(m.group(1), new int[] {Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))});
                }
            }
        }

        /**
         * Reads what @log gained since the last call (whole lines only: a line xnuhost is still writing is read next time). A log
         * that is shorter than the offset (a new run's) is read from its start. No log, no change.
         */
        void read(File log) {
            try (RandomAccessFile f = new RandomAccessFile(log, "r")) {
                if (f.length() < offset) {
                    reset();
                }
                byte[] buf = new byte[1 << 16];
                long pendingBytes = 0;
                java.io.ByteArrayOutputStream line = new java.io.ByteArrayOutputStream();
                f.seek(offset);
                int n;
                while ((n = f.read(buf)) > 0) {
                    for (int i = 0; i < n; i++) {
                        pendingBytes++;
                        if (buf[i] == '\n') {
                            line(new String(line.toByteArray(), StandardCharsets.UTF_8).trim());
                            line.reset();
                            offset += pendingBytes;
                            pendingBytes = 0;
                        } else if (line.size() < 4096) {
                            line.write(buf[i]);
                        }
                    }
                }
            } catch (IOException e) {
                // nothing more is known than before
            }
        }

        private void reset() {
            gpuOn = "";
            gpuOff = "";
            gpuVulkan = "";
            hostThere = false;
            hostEnd = "";
            guilty = 0;
            involved = 0;
            highestFault = -1;
            clients.clear();
            pressure = "";
            offset = 0;
        }

        int resets() {
            return guilty + involved;
        }

        int fenceTimeouts() {
            int s = 0;
            for (int[] c : clients.values()) {
                s += c[1];
            }
            return s;
        }

        int refusals() {
            int s = 0;
            for (int[] c : clients.values()) {
                s += c[0];
            }
            return s;
        }
    }

    /** "Adreno, KGSL chip 0x44050000 (gpu id 6850), kernel 6.6.30-android15-8-g..."; the parts that are known; "" when none is. */
    static String gpu(Scan s, String family, String kernelRelease) {
        StringBuilder b = new StringBuilder();
        if (family != null && !family.isEmpty()) {
            b.append(family);
        }
        if (s != null) {
            Matcher m = CHIP.matcher(s.gpuOn);
            if (m.find()) {
                b.append(b.length() > 0 ? ", " : "").append("KGSL chip ").append(m.group(1)).append(" (gpu id ").append(m.group(2)).append(")");
            }
        }
        if (kernelRelease != null && !kernelRelease.isEmpty()) {
            b.append(b.length() > 0 ? ", " : "").append("kernel ").append(kernelRelease);
        }
        return b.toString();
    }

    /**
     * How the run drew: what the app decided (@draw: METAL, CPU, "" = not known) with the engine's own word when it has one. For
     * Metal the add-on's first 8 SHA-256 digits (@addonSha8, "" = the file was not there to hash). "" when nothing is known.
     */
    static String graphics(String draw, String addonSha8, Scan s) {
        boolean engineOn = s != null && !s.gpuOn.isEmpty(), engineOff = s != null && !s.gpuOff.isEmpty();
        if (VULKAN.equals(draw)) {
            String add = addonSha8 == null || addonSha8.isEmpty() ? "add-on SHA-256 not known" : "add-on SHA-256 " + addonSha8;
            String host = s == null ? "" : s.hostThere ? " (the GPU process made its device" + (s.hostEnd.isEmpty() ? ")" : "; later " + s.hostEnd + ")")
                    : !s.hostEnd.isEmpty() ? " (" + s.hostEnd + ")" : "";
            return "Metal through the phone's Vulkan driver" + host + ", " + add;
        }
        if (METAL.equals(draw)) {
            String add = addonSha8 == null || addonSha8.isEmpty() ? "add-on SHA-256 not known" : "add-on SHA-256 " + addonSha8;
            return engineOff ? "Metal was asked for, the engine drew 2D only (" + s.gpuOff + "); " + add
                    : "Metal on the phone's GPU" + (engineOn ? " (the engine opened its GPU)" : "") + ", " + add;
        }
        if (CPU.equals(draw)) {
            return "CPU drawing" + (engineOff ? " (" + s.gpuOff + ")" : "");
        }
        if (engineOn) {
            return "Metal on the phone's GPU (the engine opened its GPU)";
        }
        return engineOff ? "CPU drawing (" + s.gpuOff + ")" : "";
    }

    /** "2 GPU resets (1 guilty, 1 involved, highest fault 2), 0 fence timeouts, 0 refusals"; "" when the log had neither kind of line. */
    static String faults(Scan s) {
        if (s == null || s.resets() == 0 && s.clients.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        b.append(s.resets()).append(s.resets() == 1 ? " GPU reset" : " GPU resets");
        if (s.resets() > 0) {
            b.append(" (").append(s.guilty).append(" guilty, ").append(s.involved).append(" involved");
            if (s.highestFault >= 0) {
                b.append(", highest fault ").append(s.highestFault).append(" of a context");
            }
            b.append(")");
        }
        if (!s.clients.isEmpty()) {
            b.append(", ").append(s.fenceTimeouts()).append(s.fenceTimeouts() == 1 ? " fence timeout" : " fence timeouts")
                    .append(", ").append(s.refusals()).append(s.refusals() == 1 ? " refusal" : " refusals");
        }
        return b.toString();
    }

    /** The pressure bridge's last line (cut to MAX_PRESSURE); "" when the log had none. */
    static String pressure(Scan s) {
        return s == null ? "" : s.pressure;
    }

    /** The four texts together, as the crash record and the works run keep them. */
    static final class Facts {
        String gpu = "", graphics = "", gpuFaults = "", pressure = "";

        boolean any() {
            return !(gpu.isEmpty() && graphics.isEmpty() && gpuFaults.isEmpty() && pressure.isEmpty());
        }
    }

    /** All four from one scan. */
    static Facts of(Scan s, String family, String kernelRelease, String draw, String addonSha8) {
        Facts f = new Facts();
        f.gpu = gpu(s, family, kernelRelease);
        f.graphics = graphics(draw, addonSha8, s);
        f.gpuFaults = faults(s);
        f.pressure = pressure(s);
        return f;
    }

    /** The first 8 digits of a SHA-256 ("" for none). */
    static String short8(String sha) {
        return sha == null || sha.length() < 8 ? "" : sha.substring(0, 8);
    }
}
