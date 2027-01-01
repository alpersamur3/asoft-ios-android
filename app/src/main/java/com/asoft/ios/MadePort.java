package com.asoft.ios;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A port the app makes up in memory for a rooted phone that has none: the phone's own model, device and SoC for [match], its
 * real display for [panel], tier experimental, every [status] row untested, no data tables of its own (the Qualcomm SoC layer
 * when the SoC is Qualcomm's, never the vendor layer, never a review) but the clock caps the phone itself was seen to have
 * ({@link Clocks}: by the node, not by the maker). It is read by the same {@link PortFile} code as a file
 * (so it is checked by the same schema and {@link PortConf} writes its port.conf), and is marked {@link PortFile#auto}. Its
 * path is device/auto/&lt;device&gt;/port.toml, so its id is "auto/&lt;device&gt;": the folder "auto" is refused to a real port
 * (PortCatalog), and a real port for the phone always wins (RootedDevice.portOf looks at the catalog first). The flags file
 * (PortRemote) can stop or warn it with the key {@link #ALL_KEY} (every made-up port) or {@link #flagKey} (one phone). Which
 * phones may get one is decided by the hard floors (PortRequest.floors): {@link #floorRefusal}. Pure. Covered by MadePortTest.
 */
final class MadePort {
    private MadePort() {
    }

    /** The folder of made-up ports under device/ (no real maker has it). */
    static final String MAKER = "auto";
    static final String FOLDER_PREFIX = "device/" + MAKER + "/";
    /** The flags file's key for every made-up port. */
    static final String ALL_KEY = MAKER + "/all";
    /** What the schema holds for the two fields a made-up port has no honest value for: never shown to the person. */
    static final String MAINTAINER = "none";
    static final String RUNTIME = "000000000000";
    /** The soc layer a made-up port uses on a Qualcomm SoC. */
    static final String QCOM_LAYER = "soc/qcom/_family";

    /** The phone's real display: the physical size in pixels (portrait: width below height) and the highest refresh rate in Hz. */
    static final class Panel {
        final int width;
        final int height;
        final int hz;

        Panel(int width, int height, int hz) {
            this.width = width;
            this.height = height;
            this.hz = hz;
        }
    }

    /**
     * The maker's own clock caps that this phone has: the session notes them, frees them and the way back puts them back, as on
     * a phone with a port. Decided by the node being there (read with root), never by the maker's name. Without them a CPU cap
     * the maker's limiter left behind stays for the whole session (seen on a Galaxy S22: 72 to 76% of the top clock).
     * The names are those of ports/vendor/samsung-oneui/rom.toml (MadePortTest compares them); nothing else of that layer is used.
     */
    static final class Clocks {
        static final String CPU_LIMIT_DIR = "/sys/devices/system/cpu/cpufreq_limit";
        static final String GPU_CAP = "/sys/kernel/gpu/gpu_max_clock";
        static final String GPU_CAP_TABLE = "/sys/kernel/gpu/gpu_freq_table";
        static final Clocks NONE = new Clocks(false, false);

        final boolean cpuLimit;
        final boolean gpuCap;

        Clocks(boolean cpuLimit, boolean gpuCap) {
            this.cpuLimit = cpuLimit;
            this.gpuCap = gpuCap;
        }

        /** From the lines of PortProbe's "nodes" command ("path=yes" or "path=no"); a command that did not answer gives none. */
        static Clocks of(PortProbe.Out out) {
            if (out == null || out.problem != null || out.lines == null) {
                return NONE;
            }
            List<String> there = new ArrayList<>();
            for (String l : out.lines) {
                there.add(l.trim());
            }
            return new Clocks(there.contains(CPU_LIMIT_DIR + "=yes"), there.contains(GPU_CAP + "=yes") && there.contains(GPU_CAP_TABLE + "=yes"));
        }

        /** One word for what the app keeps of the accepted port. */
        String word() {
            return (cpuLimit ? "c" : "-") + (gpuCap ? "g" : "-");
        }

        /** The clocks {@link #word} wrote; null for any other text. */
        static Clocks ofWord(String w) {
            return w != null && w.matches("[c-][g-]") ? new Clocks(w.charAt(0) == 'c', w.charAt(1) == 'g') : null;
        }
    }

    /**
     * The Bluetooth service of the phone, from the lines of PortProbe's "hal" command: "aidl" where the controller is reached
     * over AIDL (about half of the phones that sent their facts), "" for the format's default (HIDL). macOS is used with a
     * mouse and a keyboard, and with the wrong one the engine gives the guest no controller. The engine takes these two
     * words from a port.
     */
    static String bluetooth(PortProbe.Out out) {
        if (out == null || out.problem != null || out.lines == null) {
            return "";
        }
        PortFacts f = new PortFacts();
        PortProbe.hal(f, out.lines);
        boolean hidl = false, declared = false;
        for (String l : f.section(PortFacts.HAL)) {
            if (l.startsWith("registered=android.hardware.bluetooth.IBluetoothHci/")) {
                return AIDL;
            }
            hidl |= l.startsWith("registered=android.hardware.bluetooth@");
            declared |= l.startsWith("declared=aidl android.hardware.bluetooth.IBluetoothHci/");
        }
        return declared && !hidl ? AIDL : "";
    }

    static final String AIDL = "aidl";

    /** The result: the port, or the reason there is none. */
    static final class Result {
        final PortFile port;
        final String refusal;
        final String toml;

        Result(PortFile port, String refusal, String toml) {
            this.port = port;
            this.refusal = refusal;
            this.toml = toml;
        }
    }

    /** The panel of a phone whose current mode is @physicalW x @physicalH and whose modes run at @rates (Hz, any order). */
    static Panel panel(int physicalW, int physicalH, float[] rates) {
        float best = 0;
        if (rates != null) {
            for (float r : rates) {
                best = Math.max(best, r);
            }
        }
        int hz = best <= 0 ? 60 : Math.round(best);
        if (hz < 24) {
            hz = 60;
        }
        return new Panel(Math.min(physicalW, physicalH), Math.max(physicalW, physicalH), Math.min(hz, 240));
    }

    private static boolean isQualcomm(String socManufacturer) {
        String m = socManufacturer == null ? "" : socManufacturer.trim().toLowerCase(Locale.ROOT);
        return m.equals("qti") || m.equals("qualcomm");
    }

    private static boolean alnum(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9';
    }

    private static boolean word(char c) {
        return alnum(c) || c == '_' || c == '-';
    }

    /** True when @s fits the schema's pattern of a match value: [A-Za-z0-9][A-Za-z0-9_-]{1,30}. */
    static boolean fitsMatch(String s) {
        if (s == null || s.length() < 2 || s.length() > 31 || !alnum(s.charAt(0))) {
            return false;
        }
        for (int i = 1; i < s.length(); i++) {
            if (!word(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** The model's longest leading part that fits the pattern of a model prefix ("Fairphone 6" is "Fairphone"); null under 2 characters. */
    static String modelPrefix(String model) {
        String m = model == null ? "" : model.trim();
        if (m.isEmpty() || !alnum(m.charAt(0))) {
            return null;
        }
        int n = 1;
        while (n < m.length() && n < 31 && word(m.charAt(n))) {
            n++;
        }
        return n < 2 ? null : m.substring(0, n);
    }

    /** The port's name from the model: letters, digits, spaces and . _ + ( ) - only, 3 to 60 characters; the device when the model gives none. */
    static String nameOf(String model, String device) {
        String n = (model == null ? "" : model).replaceAll("[^A-Za-z0-9 ._+()-]+", " ").replaceAll(" {2,}", " ").trim();
        if (n.length() < 3) {
            n = device;
        }
        return n.length() > 60 ? n.substring(0, 60).trim() : n;
    }

    /** The flags file's key for this phone's made-up port: "auto/" + device + "-" + SoC; null when device or SoC do not fit a port's [match]. */
    static String flagKey(String device, String soc) {
        return fitsMatch(device) && fitsMatch(soc) ? MAKER + "/" + device + "-" + soc : null;
    }

    static String flagKey(RootedDevice.Phone phone) {
        return phone == null ? null : flagKey(phone.device, phone.soc);
    }

    /** What the flags file says about this phone's made-up port: the phone's own entry first, else the one for all of them; null when none. */
    static PortRemote.Flag flagFor(PortRemote.Flags flags, String device, String soc) {
        if (flags == null) {
            return null;
        }
        PortRemote.Flag one = flagKey(device, soc) == null ? null : flags.of(flagKey(device, soc));
        PortRemote.Flag all = flags.of(ALL_KEY);
        String block = one != null && one.block != null ? one.block : all == null ? null : all.block;
        String warn = one != null && one.warn != null ? one.warn : all == null ? null : all.warn;
        return block == null && warn == null ? null : new PortRemote.Flag(block, warn);
    }

    /** The text of the port file for @phone and @panel (not checked: {@link #build} checks it). */
    static String toml(RootedDevice.Phone phone, String prefix, String socManufacturer, Panel panel, Clocks clocks, String bluetooth) {
        StringBuilder b = new StringBuilder();
        b.append("# A port the app made up from the phone itself; it is not a file of ports/.\n");
        b.append("[port]\nformat = 1\nname = \"").append(nameOf(phone.model, phone.device)).append("\"\n");
        b.append("maintainer = \"").append(MAINTAINER).append("\"\ntier = \"experimental\"\nruntime = \"").append(RUNTIME).append("\"\n");
        b.append("tested_sdk = []\n");
        if (isQualcomm(socManufacturer)) {
            b.append("uses = [\"").append(QCOM_LAYER).append("\"]\n");
        }
        b.append("\n[match]\nmodel_prefix = [\"").append(prefix).append("\"]\ndevice = \"").append(phone.device).append("\"\n");
        b.append("soc = \"").append(phone.soc).append("\"\n");
        b.append("\n[panel]\nwidth = ").append(panel.width).append("\nheight = ").append(panel.height).append("\nhz = ").append(panel.hz)
                .append("\nscale = 3\n");
        if (clocks.cpuLimit || clocks.gpuCap) {
            b.append("\n[clocks]\n");
        }
        if (clocks.cpuLimit) {
            b.append("cpu_limit_dir = \"").append(Clocks.CPU_LIMIT_DIR).append("\"\n");
        }
        if (clocks.gpuCap) {
            b.append("gpu_cap = \"").append(Clocks.GPU_CAP).append("\"\ngpu_cap_table = \"").append(Clocks.GPU_CAP_TABLE).append("\"\n");
        }
        if (AIDL.equals(bluetooth)) {
            b.append("\n[bluetooth]\nhal = \"").append(AIDL).append("\"\n");
        }
        b.append("\n[status]\n");
        for (String row : PortFile.STATUS_ROWS) {
            b.append(row).append(" = \"untested\"\n");
        }
        return b.toString();
    }

    /** The made-up port of this build for @phone: {@link #build(RootedDevice.Phone, String, Panel, Clocks, String, String, Map)} with the build's schema and layers. */
    static Result build(RootedDevice.Phone phone, String socManufacturer, Panel panel, Clocks clocks, String bluetooth) {
        return build(phone, socManufacturer, panel, clocks, bluetooth, PortData.SCHEMA, PortCatalog.buildLayers());
    }

    /**
     * The made-up port for @phone with @panel and the clock caps it has (@clocks), read under @schemaText with @layers (by id). A phone whose device or SoC does
     * not fit a port's [match], whose model gives no prefix of 2 characters, or whose panel is outside the schema's range has no
     * port, and the reason says which.
     */
    static Result build(RootedDevice.Phone phone, String socManufacturer, Panel panel, Clocks clocks, String bluetooth, String schemaText,
            Map<String, PortLayer> layers) {
        if (phone == null || panel == null) {
            return new Result(null, "the phone could not be read", null);
        }
        if (!fitsMatch(phone.device)) {
            return new Result(null, "its device name (" + shown(phone.device) + ") is not one a port can name", null);
        }
        if (!fitsMatch(phone.soc)) {
            return new Result(null, "its chip's name (" + shown(phone.soc) + ") is not one a port can name", null);
        }
        String prefix = modelPrefix(phone.model);
        if (prefix == null) {
            return new Result(null, "its model name (" + shown(phone.model) + ") does not start with 2 letters or digits a port can name", null);
        }
        if (panel.width < 240 || panel.height > 8000 || panel.width > 8000 || panel.height < 240) {
            return new Result(null, "its display's size (" + panel.width + "x" + panel.height + ") is outside what a port can say", null);
        }
        PortSchema schema;
        try {
            schema = PortSchema.parse(schemaText);
        } catch (IllegalArgumentException e) {
            return new Result(null, "the format could not be read", null);
        }
        String text = toml(phone, prefix, socManufacturer, panel, clocks == null ? Clocks.NONE : clocks, bluetooth);
        Map<String, PortLayer> use = layers == null ? Collections.<String, PortLayer>emptyMap() : layers;
        if (isQualcomm(socManufacturer) && use.get(QCOM_LAYER) == null) {
            return new Result(null, "this app has no layer for Qualcomm chips", text);
        }
        PortFile.Result r = PortFile.parseMadeUp(FOLDER_PREFIX + phone.device + "/port.toml", text, schema, use);
        if (r.port == null) {
            return new Result(null, r.problems.isEmpty() ? "the made-up port did not read" : r.problems.get(0), text);
        }
        return new Result(r.port, null, text);
    }

    private static String shown(String s) {
        return s == null || s.isEmpty() ? "empty" : "\"" + (s.length() > 40 ? s.substring(0, 40) : s) + "\"";
    }

    // ---- who gets one: the hard floors ----

    /** The hard floors that are not "pass", failed ones first. */
    private static List<PortRequest.Floor> notPassed(List<PortRequest.Floor> floors) {
        List<PortRequest.Floor> failed = new ArrayList<>();
        List<PortRequest.Floor> unread = new ArrayList<>();
        for (PortRequest.Floor f : floors) {
            if (f.hard && f.result.equals("fail")) {
                failed.add(f);
            } else if (f.hard && !f.result.equals("pass")) {
                unread.add(f);
            }
        }
        failed.addAll(unread);
        return failed;
    }

    /**
     * The floors of a phone from the engine's own check (@selftest; null: it could not be run) and, when root has read it, the
     * answer of the GPU command (@gpu; null: not read yet, so the GPU floor reads "not read").
     */
    static List<PortRequest.Floor> floorsOf(HostedSelftest.Result selftest, PortProbe.Out gpu) {
        PortFacts f = new PortFacts();
        PortProbe.App app = new PortProbe.App();
        app.selftest = selftest;
        PortProbe.host(f, app, new ArrayList<String>());
        if (gpu != null && gpu.problem == null) {
            PortProbe.gpu(f, gpu.lines);
        }
        return PortRequest.floors(f);
    }

    /** The names of the hard floors that failed (a floor that was not read is not one of them); "" when none failed. */
    static String failedNames(List<PortRequest.Floor> floors) {
        List<String> names = new ArrayList<>();
        for (PortRequest.Floor f : PortRequest.blocking(floors)) {
            names.add(f.what);
        }
        return String.join(", ", names);
    }

    /** "Pointer authentication (PAC), Memory pages of 16 KB or smaller": the names of the hard floors not passed; "" when all pass. */
    static String floorNames(List<PortRequest.Floor> floors) {
        List<String> names = new ArrayList<>();
        for (PortRequest.Floor f : notPassed(floors)) {
            names.add(f.what + (f.result.equals("fail") ? "" : " (not read)"));
        }
        return String.join(", ", names);
    }

    /**
     * Null when every hard floor passed (the phone may get a made-up port); else what to tell the person, naming each floor that
     * failed (with what this phone had) and each that could not be read (it counts as not passed here).
     */
    static String floorRefusal(List<PortRequest.Floor> floors) {
        List<PortRequest.Floor> bad = notPassed(floors);
        if (bad.isEmpty()) {
            return null;
        }
        StringBuilder b = new StringBuilder("There is no port for this phone, and it lacks " + (bad.size() == 1 ? "one thing" : bad.size() + " things")
                + " that the rooted mode needs of every phone:\n");
        for (PortRequest.Floor x : bad) {
            b.append("\n• ").append(x.what).append(x.result.equals("fail")
                    ? (x.detail.isEmpty() ? "" : " (this phone: " + x.detail + ")") : " (could not be read on this phone)");
        }
        b.append("\n\nThey come from the phone's processor, its kernel and its GPU, so the rooted mode is not offered here, and "
                + "nothing was changed. The mode without root is checked on its own.");
        return b.toString();
    }

    // ---- the words ----

    static final String OFFER_TITLE = "No port for this phone";
    static final String TRY_BUTTON = "Check this phone";
    static final String MARKED = "made up by the app";

    /** What the person is told about a made-up port, on the rooted screen, in the Start question and before it is made. */
    static final String NOTE =
            "There is no port for this phone. The app worked out the settings from the phone itself (its model, its chip and its "
            + "display), and nobody has run this mode on this model. What is known to be missing: the case temperature is not "
            + "read, so only the chip's and the battery's limits protect the phone; touch may stay asleep after the screen "
            + "slept (the power key still works); calls, SMS and mobile data are not expected to work. The worst you should "
            + "expect is a restart of the phone. After the session the app asks how it went, so that a real port can be written "
            + "from it.";

    /** The question before a made-up port exists: the note, and what the next step does. */
    static final String OFFER_TEXT = NOTE + "\n\nExperimental. The next step asks for root and reads whether this phone can run "
            + "the rooted mode at all (the processor, the kernel and the GPU). It reads only and changes nothing; if it says yes, the "
            + "rooted mode is offered with the settings above.";

    /** The line for the rooted page's "Port" row. */
    static String portWords(PortFile port) {
        return port.name + ", " + MARKED;
    }

    /** The flags text of a made-up port: the project's flags file stops (block) or warns (warn) made-up ports, all or this phone's. */
    static String blockedText(String reason) {
        return "The rooted mode is on hold for phones that have no port: " + reason + "\n\nThe rooted mode does not start here "
                + "until that is lifted.\n\n(This flag is from ports/flags.json on GitHub, read just now.)";
    }

    static String warnText(String warn) {
        return "The project warns about phones that have no port: " + warn;
    }
}
