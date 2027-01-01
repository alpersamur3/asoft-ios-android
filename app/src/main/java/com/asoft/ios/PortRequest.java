package com.asoft.ios;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The issue the phone's facts go in, and the words around it: how the rooted mode went here ({@link Tried}) and the facts a
 * port is written from. Apps up to 0.2.3 also sent the facts alone, as a request for a port; the app makes none of those now,
 * but the format is the same and tools/port-request reads both. What goes to GitHub is small on
 * purpose, because every character rides in a link: the title, one line that names the phone ({@link #brief}), and all the
 * facts as one {@link ReportPack} block on one line in a code fence. The readable summary (phone, SoC, Android, kernel, root,
 * GPU, panel, and whether the floors no port can change are passed) is what the user reads in the app before GitHub opens;
 * on GitHub the repository's check writes it out again from the block. The link must stay short enough for GitHub's
 * sign-in page, which carries it once more, encoded (measured 2026-11-24, see ReportPack.MAX_SIGN_IN): {@link #MAX_SIGN_IN}
 * characters of the link encoded again. When the whole does not fit, the facts are cut down step by step (see
 * {@link #shorten}) and the text says what was cut. Nothing is put on the clipboard. Pure. Covered by PortRequestTest.
 */
final class PortRequest {
    private PortRequest() {
    }

    /** The name of the block the facts are in (ReportPack's prefix). */
    static final String BLOCK = "asoft-port-1:";

    /**
     * The link as GitHub's sign-in page carries it (the link encoded once more) is at most this long. Lower than ReportPack's
     * 6000: the browser's GitHub cookies go in the same request, and GitHub answers 500 past about 8 KB in all (measured
     * 2026-11-30: a 4834-character sign-in link failed with 3 KB of cookies, opened with 2 KB). Whatever is longer goes into a
     * file the user adds on GitHub (Draft.fileNeeded), so nothing is lost by the lower limit.
     */
    static final int MAX_SIGN_IN = 4500;

    /** What the facts are for. The app only sends NEW_PORT ones, with the answers ({@link Tried}); UPDATE ones came from apps up to 0.2.3. */
    enum Kind { NEW_PORT, UPDATE }

    /** The finished request. */
    static final class Draft {
        final String title;
        final String body;
        /** GitHub's new-issue page with the request filled in. */
        final String url;
        /** Where the request belongs in the project ({@link #requestPath}); its last part is the file's name. */
        final String path;
        /**
         * The whole request does not fit in a link: it is saved as a file (fileName, fileText) for the user to add on GitHub,
         * and the issue carries it shortened under a note that says so.
         */
        final boolean fileNeeded;
        final String fileName;
        final String fileText;
        /** What the user reads before GitHub opens: the summary and every fact that goes in the block. */
        final List<String> readable;
        /** What was cut to make it fit, in words; empty when everything is in. */
        final List<String> shortened;
        /** The link is within the limit; signInLength is its length there. */
        final boolean fits;
        final int signInLength;
        /** The facts as they are in the block. */
        final PortFacts facts;
        /** What it is for, and the one line that names the phone ({@link #brief}). */
        final Kind kind;
        final String brief;

        Draft(Kind kind, String brief, String title, String body, String url, String path, boolean fileNeeded,
                String fileName, String fileText, List<String> readable, List<String> shortened, boolean fits, int signInLength,
                PortFacts facts) {
            this.kind = kind;
            this.brief = brief;
            this.title = title;
            this.body = body;
            this.url = url;
            this.path = path;
            this.fileNeeded = fileNeeded;
            this.fileName = fileName;
            this.fileText = fileText;
            this.readable = readable;
            this.shortened = shortened;
            this.fits = fits;
            this.signInLength = signInLength;
            this.facts = facts;
        }
    }

    static final int LAST_LEVEL = 4;

    // ---- the link ----

    /** How long @url is when GitHub's sign-in page carries it in return_to: the link, encoded once more (ReportPack's). */
    static int signInLength(String url) {
        return ReportPack.signInLength(url);
    }

    /** @s as a file or folder name: lower case letters, digits, '.', '_' and '-' only; @empty when nothing is left. */
    static String slug(String s, String empty) {
        String t = s == null ? "" : s.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-")
                .replaceAll("\\.{2,}", "-").replaceAll("-{2,}", "-").replaceAll("^[-.]+|[-.]+$", "");
        return t.isEmpty() ? empty : t;
    }

    /**
     * Where the request belongs in the project, whose last part is the name of the file for Downloads (the apps before 0.2.0
     * sent this file as a pull request, and tools/port-request still reads those): ports/requests/&lt;maker&gt;/&lt;device&gt;/&lt;model&gt;[-update]-&lt;id&gt;.md, the maker
     * and device named the way ports/device/ names them. @id tells two requests for the same phone apart (the block's hash).
     */
    static String requestPath(Kind kind, PortFacts f, String id) {
        String maker = slug(f.get(PortFacts.PHONE, "ro.product.manufacturer"), "unknown");
        String device = slug(f.get(PortFacts.PHONE, "ro.product.device"), "unknown");
        String model = slug(f.get(PortFacts.PHONE, "ro.product.model"), "phone");
        return "ports/requests/" + maker + "/" + device + "/" + model + (kind == Kind.UPDATE ? "-update" : "") + "-" + id + ".md";
    }

    /** The first 8 hex digits of the SHA-256 of @s. */
    static String shortHash(String s) {
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                b.append(String.format(Locale.ROOT, "%02x", h[i]));
            }
            return b.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What the issue says above a shortened request when the whole is in the file @fileName. */
    static String attachNote(String fileName) {
        return "> **The full facts did not fit in GitHub's link.** They are in the file `" + fileName + "`, which the app saved "
                + "to Downloads: add it to this issue (\"Paste, drop, or click to add files\" under the text). What follows is "
                + "shortened.\n\n";
    }

    /** The file for Downloads (and what an app before 0.2.0 sent as a pull request): the issue's text under its title. */
    static String fileText(String title, String body) {
        return "# " + title + "\n\n" + body;
    }

    // ---- the titles ----

    static String title(Kind kind, PortFacts facts) {
        String model = facts.get(PortFacts.PHONE, "ro.product.model");
        String phone = model == null || model.trim().isEmpty() ? "unknown phone" : model.trim();
        return kind == Kind.UPDATE ? "Rooted mode port update: " + phone : "Rooted mode port request: " + phone;
    }

    // ---- the floors no port can change ----

    /**
     * One thing the mode needs of a phone: what, whether the phone passes ("pass", "fail" or "not read"), the number or word it
     * had, and whether it is hard: the processor's, the kernel build's or the GPU's, which no port and no setting can change.
     */
    static final class Floor {
        final String what;
        final String result;
        final String detail;
        final boolean hard;

        Floor(String what, String result, String detail, boolean hard) {
            this.what = what;
            this.result = result;
            this.detail = detail;
            this.hard = hard;
        }
    }

    /**
     * The floors, hard ones first: PAC, the page size, the address space, seccomp and an Adreno through KGSL are hard, and a
     * phone that fails one of them gets no request ({@link #blocking}). The two after them are read for whoever writes the
     * port and stop nothing: "code from shared memory" is what the app may do, which need not be what root may do, and where
     * there is no /dev/udmabuf the engine gives the GPU the guest's pages by address (its gpu-pages=auto).
     */
    static List<Floor> floors(PortFacts f) {
        List<Floor> out = new ArrayList<>();
        String pac = f.get(PortFacts.HOST, "pac");
        // Without root the engine can make iOS 27's code plain on a CPU without PAC (HostedDepac). The rooted session has no such
        // way, for iOS 27 or for macOS, so here it is a floor (decode.py's floors say the same).
        out.add(new Floor("Pointer authentication (PAC)", pac == null || pac.equals("unknown") ? "not read" : pac.startsWith("yes")
                ? "pass" : "fail", pac == null ? "" : firstWord(pac), true));
        Long page = number(f.get(PortFacts.HOST, "page"));
        out.add(new Floor("Memory pages of 16 KB or smaller", page == null || page < 0 ? "not read" : page <= 16384 ? "pass" : "fail",
                page == null || page < 0 ? "" : String.valueOf(page), true));
        Long va = number(f.get(PortFacts.HOST, "va_bits"));
        out.add(new Floor("An address space of 39 bits or more", va == null || va < 0 ? "not read" : va >= 39 ? "pass" : "fail",
                va == null || va < 0 ? "" : va + " bits", true));
        String sec = f.get(PortFacts.HOST, "seccomp");
        out.add(new Floor("System-call trapping (seccomp)", sec == null || sec.equals("unknown") ? "not read" : sec.equals("yes")
                ? "pass" : "fail", sec == null ? "" : sec, true));
        String kgsl = f.get(PortFacts.GPU, "kgsl_node");
        String model = f.get(PortFacts.GPU, "gpu_model");
        boolean adreno = model != null && model.toLowerCase(Locale.ROOT).contains("adreno");
        out.add(new Floor("An Adreno GPU through KGSL", kgsl == null ? "not read" : kgsl.equals("yes") && adreno ? "pass" : "fail",
                (kgsl == null ? "" : "kgsl " + kgsl) + (model == null || model.isEmpty() ? "" : ", " + model), true));
        out.add(new Floor("Root", "pass", "this request ran as root", true));
        String mem = f.get(PortFacts.HOST, "exec_memfd");
        out.add(new Floor("Code from shared memory, as the app", mem == null || mem.equals("unknown") ? "not read"
                : mem.equals("yes") ? "pass" : "fail", mem == null ? "" : mem, false));
        String dma = f.get(PortFacts.GPU, "udmabuf");
        out.add(new Floor("/dev/udmabuf", dma == null ? "not read" : dma.equals("yes") ? "pass" : "fail", dma == null ? "" : dma,
                false));
        return out;
    }

    /** The hard floors this phone fails, in order; a floor that was not read is never one of them. */
    static List<Floor> blocking(List<Floor> floors) {
        List<Floor> out = new ArrayList<>();
        for (Floor fl : floors) {
            if (fl.hard && fl.result.equals("fail")) {
                out.add(fl);
            }
        }
        return out;
    }

    private static String firstWord(String s) {
        int c = s.indexOf(',');
        return c < 0 ? s : s.substring(0, c);
    }

    private static Long number(String s) {
        try {
            return s == null ? null : Long.valueOf(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Of the hard floors: "pass" when every one was read and passed, "fail" for any that failed, else "not read". */
    static String floorsVerdict(List<Floor> floors) {
        boolean unread = false;
        for (Floor fl : floors) {
            if (!fl.hard) {
                continue;
            }
            if (fl.result.equals("fail")) {
                return "fail";
            }
            unread |= fl.result.equals("not read");
        }
        return unread ? "not read" : "pass";
    }

    // ---- cutting the facts down ----

    /**
     * @facts as they are at cut level @level (0: whole). Each level keeps the cuts of the one before. @notes gets one sentence
     * for every cut that was made.
     */
    static PortFacts shorten(PortFacts facts, int level, List<String> notes) {
        PortFacts f = facts;
        if (level >= 1) {
            // the display's modes of the panel's own size, and of the files only the ones that are there
            String size = f.get(PortFacts.DISPLAY, "panel_size");
            List<String> display = new ArrayList<>();
            for (String l : f.section(PortFacts.DISPLAY)) {
                if (size != null && l.startsWith("panel_modes=")) {
                    List<String> own = new ArrayList<>();
                    for (String m : l.substring("panel_modes=".length()).split(",")) {
                        if (m.startsWith(size + "@")) {
                            own.add(m);
                        }
                    }
                    display.add(own.isEmpty() ? l : "panel_modes=" + String.join(",", own));
                } else {
                    display.add(l);
                }
            }
            f = f.with(PortFacts.DISPLAY, display);
            List<String> there = new ArrayList<>();
            int checked = 0;
            for (String l : f.section(PortFacts.NODES)) {
                checked++;
                if (!l.endsWith("=no")) {
                    there.add(l);
                }
            }
            if (there.size() < checked) {
                there.add("checked=" + checked);
                f = f.with(PortFacts.NODES, there);
            }
            notes.add("the display's modes of other sizes than the panel's and the files that are not there were left out");
        }
        if (level >= 2 && f.has(PortFacts.THERMAL)) {
            f = f.with(PortFacts.THERMAL, thermalCounts(f.section(PortFacts.THERMAL)));
            notes.add("the thermal zones became counts per prefix, without their trip temperatures");
        }
        if (level >= 3) {
            f = f.with(PortFacts.INIT, keepOrCount(f.section(PortFacts.INIT), "=running", "not_running"));
            f = f.with(PortFacts.HAL, keepOrCount(f.section(PortFacts.HAL), "registered=", "declared_only"));
            if (f.has(PortFacts.SERVICES)) {
                int names = 0;
                for (String l : f.section(PortFacts.SERVICES)) {
                    if (!l.startsWith("more=")) {
                        names++;
                    }
                }
                f = f.with(PortFacts.SERVICES, java.util.Collections.singletonList("names=" + names));
            }
            notes.add("the init services that are not running and the HAL interfaces that are only declared were left out, and the "
                    + "names of the other running init services became a count");
        }
        if (level >= 4) {
            f = f.only(PortFacts.REQUEST, PortFacts.PHONE, PortFacts.HOST, PortFacts.ROOT, PortFacts.CPU, PortFacts.DISPLAY,
                    PortFacts.GPU);
            notes.add("only the phone, the engine's check, root, the CPU clusters, the display and the GPU were kept");
        }
        return f;
    }

    /** The lines of @lines that have @mark in them, and "@countKey=N" for the N that do not (when there are any). */
    private static List<String> keepOrCount(List<String> lines, String mark, String countKey) {
        List<String> kept = new ArrayList<>();
        int left = 0;
        for (String l : lines) {
            if (l.contains(mark)) {
                kept.add(l);
            } else {
                left++;
            }
        }
        if (left > 0) {
            kept.add(countKey + "=" + left);
        }
        return kept;
    }

    private static final java.util.regex.Pattern ZONE_COUNT = java.util.regex.Pattern.compile(" n=([0-9]{1,6})\\b");

    /**
     * "cpu=24" lines from the thermal section's ("cpu-#-#-# n=20 trips=...", "ddr trips=125"): the zones by what comes before
     * the first - _ or . of their kind (digits and # at its end taken off), in first-seen order. A "zones=" line stays.
     */
    static List<String> thermalCounts(List<String> lines) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        List<String> out = new ArrayList<>();
        for (String l : lines) {
            if (l.startsWith("zones=") || l.startsWith("more_kinds=")) {
                out.add(l);
                continue;
            }
            String kind = l.split(" ", 2)[0];
            java.util.regex.Matcher m = ZONE_COUNT.matcher(l);
            int n = m.find() ? Integer.parseInt(m.group(1)) : 1;
            String head = kind.split("[-_.]", 2)[0];
            String prefix = head.replaceAll("[0-9#]+$", "");
            if (prefix.isEmpty()) {
                prefix = head.isEmpty() ? "(none)" : head;
            }
            counts.merge(prefix, n, Integer::sum);
        }
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            out.add(e.getKey() + "=" + e.getValue());
        }
        return out;
    }

    // ---- the issue ----

    private static String oneLine(String s) {
        return s == null ? "" : s.replace("\r", " ").replace("\n", " ");
    }

    private static String or(String s, String other) {
        return s == null || s.trim().isEmpty() ? other : s.trim();
    }

    /** "60/120" from "1440x3120@60,1440x3120@120"; empty when there is none. */
    static String rates(String modes) {
        if (modes == null) {
            return "";
        }
        List<String> r = new ArrayList<>();
        for (String m : modes.split(",")) {
            int at = m.indexOf('@');
            if (at > 0 && !r.contains(m.substring(at + 1))) {
                r.add(m.substring(at + 1));
            }
        }
        return String.join("/", r);
    }

    /** The summary rows: what the user looks at first, and what the repository's check writes out again (decode.py). */
    static List<String[]> summaryRows(PortFacts f, Kind kind, String reason) {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"Phone", or(f.get(PortFacts.PHONE, "ro.product.model"), "?") + " ("
                + or(f.get(PortFacts.PHONE, "ro.product.device"), "?") + "), " + or(f.get(PortFacts.PHONE, "ro.product.manufacturer"), "?")});
        rows.add(new String[] {"SoC", or(f.get(PortFacts.PHONE, "ro.soc.manufacturer"), "?") + " " + or(f.get(PortFacts.PHONE, "ro.soc.model"), "?")
                + ", platform " + or(f.get(PortFacts.PHONE, "ro.board.platform"), "?")});
        rows.add(new String[] {"Android", or(f.get(PortFacts.PHONE, "ro.build.version.release"), "?") + " (SDK "
                + or(f.get(PortFacts.PHONE, "ro.build.version.sdk"), "?") + ")"});
        rows.add(new String[] {"Kernel", or(f.get(PortFacts.PHONE, "kernel"), "?")});
        String mgr = f.section(PortFacts.ROOT).isEmpty() ? null : f.get(PortFacts.ROOT, "manager_app");
        rows.add(new String[] {"Root", or(mgr, "?") + ", su " + or(f.get(PortFacts.ROOT, "su_version"), "?") + ", SELinux "
                + or(f.get(PortFacts.HOST, "selinux"), "?")});
        rows.add(new String[] {"GPU", or(f.get(PortFacts.GPU, "gpu_model"), "no kgsl model") + ", kgsl " + or(f.get(PortFacts.GPU, "kgsl_node"), "?")
                + ", udmabuf " + or(f.get(PortFacts.GPU, "udmabuf"), "?")});
        String rates = rates(f.get(PortFacts.DISPLAY, "panel_modes"));
        rows.add(new String[] {"Panel", or(f.get(PortFacts.DISPLAY, "panel_size"), "?") + (rates.isEmpty() ? "" : ", " + rates + " Hz")
                + ", density " + or(f.get(PortFacts.DISPLAY, "panel_density"), "?")});
        rows.add(new String[] {"Why", kind == Kind.UPDATE ? "update of a port: " + or(reason, "no reason was given")
                : "this phone has no port"});
        return rows;
    }

    /**
     * What the user reads above the facts, as plain text (it is shown in the app, not sent): the one line that goes to
     * GitHub, the rows, and the floors with what the phone had for each.
     */
    private static List<String> summaryLines(PortFacts f, Kind kind, String reason, int dropped) {
        List<String> out = new ArrayList<>();
        out.add(brief(f, kind, reason));
        out.add("");
        for (String[] r : summaryRows(f, kind, reason)) {
            out.add(r[0] + ": " + oneLine(r[1]));
        }
        out.add("");
        List<Floor> floors = floors(f);
        out.add("Floors no port can change: " + floorsVerdict(floors) + ".");
        StringBuilder also = new StringBuilder("Also read (these stop nothing): ");
        for (Floor x : floors) {
            if (x.hard) {
                out.add("  " + x.what + ": " + x.result + (x.detail.isEmpty() ? "" : " (" + x.detail + ")"));
            } else {
                also.append(x.what).append(": ").append(x.detail.isEmpty() ? "not read" : x.detail).append("; ");
            }
        }
        out.add(also.toString().replaceAll("; $", "."));
        if (dropped > 0) {
            out.add("");
            out.add("The privacy filter dropped " + dropped + " line" + (dropped == 1 ? "" : "s") + " (serial, IMEI, MAC and the like).");
        }
        return out;
    }

    /** The cut that leaves the issue's packed block out: the request's file has every fact. */
    static final String BLOCK_ONLY_IN_FILE = "the packed block is only in the file";

    /**
     * The one line GitHub's reader gets above the block: the phone, its SoC, its Android, the floors' verdict, and for an
     * update the reason. Short on purpose: in the link a space or a comma costs five characters, a letter one.
     */
    static String brief(PortFacts f, Kind kind, String reason) {
        return or(f.get(PortFacts.PHONE, "ro.product.model"), "?") + " (" + or(f.get(PortFacts.PHONE, "ro.product.device"), "?") + "), "
                + or(f.get(PortFacts.PHONE, "ro.soc.manufacturer"), "?") + " " + or(f.get(PortFacts.PHONE, "ro.soc.model"), "?")
                + ", Android " + or(f.get(PortFacts.PHONE, "ro.build.version.release"), "?") + " (SDK "
                + or(f.get(PortFacts.PHONE, "ro.build.version.sdk"), "?") + "). Floors: " + floorsVerdict(floors(f)) + "."
                + (kind == Kind.UPDATE ? " Update: " + or(reason, "no reason was given").replace("\r", " ").replace("\n", " ") + "."
                : "");
    }

    /** The marker line of a port request's issue (ReportMarker): kind port, no one system, the rooted mode, no signature. */
    static String marker(String app) {
        return ReportMarker.line(ReportMarker.PORT, null, ReportMarker.ROOTED, app, "-", false);
    }

    /**
     * The text the issue's link carries: @body (what the file for Downloads carries too, without a marker) and, as the very last line, the marker. The marker is added to every body that is measured, so that no
     * shortening can drop it.
     */
    static String issueBody(String body, String app) {
        return body + "\n" + marker(app) + "\n";
    }

    private static String shortenedLine(List<String> notes) {
        return notes.isEmpty() ? "" : "\n_Shortened to fit GitHub's link: " + String.join("; ", notes) + "._\n";
    }

    /** The brief line without the block: the issue of a request whose file has the facts, when even the cut block is too long. */
    private static String summaryBody(PortFacts f, Kind kind, String reason, String tried, List<String> notes) {
        return brief(f, kind, reason) + "\n" + tried + shortenedLine(notes);
    }

    /**
     * What goes to GitHub: the brief line, then the facts as one block on one line in a code fence (a line end costs five
     * characters in the link, and the fence keeps GitHub from reading the block's _ and - as markup).
     */
    private static String body(PortFacts f, Kind kind, String reason, String tried, List<String> notes) {
        return brief(f, kind, reason) + "\n" + tried + "\n```\n" + ReportPack.encode(BLOCK, f.lines()) + "\n```\n" + shortenedLine(notes);
    }

    /** How the rooted mode went on this phone with a port the app made up: the system, the answers row by row, the free line. */
    static final class Tried {
        final String system;
        final Map<String, String> answers;
        /** The person's line as it may leave the phone (PortStatusReport.cleanNote); "" for none. */
        final String note;

        Tried(String system, Map<String, String> answers, String note) {
            this.system = system;
            this.answers = answers;
            this.note = PortStatusReport.cleanNote(note);
        }

        /** Its lines in the facts' "request" section: @port is what the app made up. The line of words is always among them. */
        List<String> facts(PortFile port) {
            List<String> l = new ArrayList<>();
            l.add("tried=" + system);
            if (port != null) {
                String bt = port.conf == null ? null : port.conf.values.get("bluetooth.hal");
                l.add("made_up=" + port.width + "x" + port.height + "@" + port.hz + " scale " + port.scale + ", uses "
                        + String.join(" ", port.uses) + (bt == null ? "" : ", bluetooth " + bt));
            }
            if (!note.isEmpty()) {
                l.add("note=" + note);
            }
            return l;
        }

        /**
         * What the issue says of it above the block: the system, the machine line tools/port-request/status.py reads (it is
         * readable as it is; a table would cost more of the link than there is), and the line of words when @withNote.
         */
        String text(boolean withNote) {
            return "\nTried here: " + system + ", with settings the app made up.\n" + PortStatusReport.machineLine(answers) + "\n"
                    + (note.isEmpty() ? "" : withNote ? "Note: " + note + "\n" : "The note is in the block.\n");
        }
    }

    /** The request for a phone the rooted mode was not tried on. */
    static Draft build(PortFacts full, Kind kind, String reason) {
        return build(full, kind, reason, null, null);
    }

    static Draft build(PortFacts full, Kind kind, String reason, String app) {
        return build(full, kind, reason, app, null);
    }

    /**
     * The request for @kind made from @full (every fact that was read) and, when @tried is not null, how the rooted mode went.
     * When the link of the whole is within {@link #MAX_SIGN_IN}, that is all; a line of words that does not fit beside the
     * facts is left to the block, which always has it. Else the whole goes into a file the user adds on GitHub
     * ({@link Draft#fileNeeded}): the link carries the request under {@link #attachNote}, shortened to the first cut level
     * that fits, with the answers in every one. @reason: for an update, the maintainer's reason or the Android version line.
     * @app: the app's version name for the marker the issue ends with (null: "unknown").
     */
    static Draft build(PortFacts full, Kind kind, String reason, String app, Tried tried) {
        final String title = tried == null ? title(kind, full) : PortStatusReport.title(full.get(PortFacts.PHONE, "ro.product.model"));
        final String path = requestPath(kind, full, shortHash(ReportPack.encode(BLOCK, full.lines())));
        final String fileName = path.substring(path.lastIndexOf('/') + 1);
        final String spoken = tried == null ? "" : tried.text(true);
        final String quiet = tried == null ? "" : tried.text(false);
        String wholeBody = body(full, kind, reason, spoken, new ArrayList<String>());
        final String fileBody = wholeBody;
        String wholeIssue = CrashText.issueUrl(CrashReport.REPO, title, issueBody(wholeBody, app));
        if (signInLength(wholeIssue) > MAX_SIGN_IN && !quiet.equals(spoken)) {
            wholeBody = body(full, kind, reason, quiet, new ArrayList<String>());
            wholeIssue = CrashText.issueUrl(CrashReport.REPO, title, issueBody(wholeBody, app));
        }
        final int wholeLength = signInLength(wholeIssue);
        List<String> readable = new ArrayList<>();
        readable.add(title);
        readable.add("");
        if (tried != null) {
            readable.add(spoken.trim());
            readable.add("");
        }
        readable.addAll(summaryLines(full, kind, reason, full.dropped()));
        readable.add("");
        if (wholeLength <= MAX_SIGN_IN) {
            readable.add("The facts. On GitHub they are one packed block, under the title and the line about the phone:");
            readable.add("");
            readable.addAll(full.lines());
            return new Draft(kind, brief(full, kind, reason), title, wholeBody, wholeIssue, path, false, fileName, null,
                    readable, new ArrayList<String>(), true, wholeLength, full);
        }
        // The link carries the request shortened under a note naming the file, which the user adds to the issue. One level
        // past the cuts: the summary alone, the block only in the file.
        ReportPack.Fitted<Object[]> kept = ReportPack.fit(LAST_LEVEL + 1, MAX_SIGN_IN, (level, notes) -> {
            PortFacts f;
            String rest;
            if (level > LAST_LEVEL) {
                PortFacts cut = shorten(full, LAST_LEVEL, notes);
                notes.add(BLOCK_ONLY_IN_FILE);
                rest = summaryBody(cut, kind, reason, quiet, notes);
                f = new PortFacts();
            } else {
                f = shorten(full, level, notes);
                rest = body(f, kind, reason, quiet, notes);
            }
            String body = attachNote(fileName) + rest;
            String issue = CrashText.issueUrl(CrashReport.REPO, title, issueBody(body, app));
            return new ReportPack.Built<>(issue, new Object[] {f, body, issue});
        });
        readable.add("The facts are more than a GitHub link can carry. All of them go into the file " + fileName
                + ", saved to Downloads when you go on; the issue carries them shortened"
                + (kept.notes.isEmpty() ? "" : " (" + String.join("; ", kept.notes) + ")") + ". The facts:");
        readable.add("");
        readable.addAll(full.lines());
        return new Draft(kind, brief(full, kind, reason), title, (String) kept.value[1], (String) kept.value[2], path,
                true, fileName, fileText(title, fileBody), readable, kept.notes, kept.fits,
                kept.signInLength, (PortFacts) kept.value[0]);
    }

    // ---- the words the screens use ----

    static final String ASK_ROOT = "Ask for root and read";

    /** What the first question says is read, and what is not. */
    static String askText() {
        return "To write a port the app reads facts about this phone that only root can read: the CPU clusters, the kinds of "
                + "thermal zones and their trip temperatures, the input devices and which keys they have, the backlight, the "
                + "GPU's model, the display's modes, which of four system interfaces the phone has (Wi-Fi's supplicant, "
                + "Bluetooth, the screen composer, the camera provider), the names and states of the init services for the "
                + "composer, zygote and performance, the Wi-Fi interface's name, whether the kernel has QRTR, and whether "
                + "about two dozen system files are there (only that they are there, never what is in them). It also reads "
                + "the package name of the one app that is your home screen (no list of your apps), the names of the other "
                + "init services that are running (up to " + PortProbe.MAX_SERVICES + " names of up to " + PortProbe.MAX_SERVICE_NAME
                + " characters, without the ones every Android phone has; only names, never what they do), and where the touch "
                + "driver is: whether /proc/touchpanel and /dev/xiaomi-touch exist, and the names (never what is in them) of "
                + "the touch driver's entries that look like a wake, enable or gesture switch. It reads and "
                + "does nothing else: it changes nothing and stops nothing.\n\n"
                + "It never reads serial numbers, IMEI, phone numbers, SIM or account data, MAC addresses, Wi-Fi names, "
                + "location, your apps or your files; any line that mentions them is dropped before you see it.\n\n"
                + "You read everything first: the next page shows it all. Its button opens a new issue on GitHub with your "
                + "answers, one line about the phone and the facts in one block, and you send it there yourself. Nothing is sent by the app, and nothing is copied to the clipboard.";
    }

    // ---- the request's page (PortRequestActivity) ----

    /**
     * What the request's page shows and opens: a Draft as plain strings, so that the page can keep it across its own
     * restarts (Android may end the app while GitHub's page is in front) without the phone being read again.
     */
    static final class Sheet {
        final String brief;
        /** Every line the user may read: the summary and the facts. */
        final String readable;
        final String issueUrl;
        /** How the rooted mode went is in it (Tried): opening the issue counts as the report. */
        final boolean tried;
        final boolean fileNeeded;
        final String fileName;
        /** The whole request for Downloads when fileNeeded; else empty. */
        final String fileText;
        /** What to say when even the shortest link is past the limit; else empty. */
        final String tooLong;

        Sheet(String brief, String readable, String issueUrl, boolean tried, boolean fileNeeded, String fileName,
                String fileText, String tooLong) {
            this.brief = brief;
            this.readable = readable;
            this.issueUrl = issueUrl;
            this.tried = tried;
            this.fileNeeded = fileNeeded;
            this.fileName = fileName;
            this.fileText = fileText;
            this.tooLong = tooLong;
        }

        static Sheet of(Draft d) {
            return of(d, false);
        }

        static Sheet of(Draft d, boolean tried) {
            return new Sheet(d.brief, String.join("\n", d.readable), d.url, tried, d.fileNeeded, d.fileName,
                    d.fileNeeded ? d.fileText : "", d.fits ? "" : sentenceForTooLong(d));
        }

        /** The strings of a saved state, and how many characters they are (a saved state has a limit: see the page). */
        ArrayList<String> pack() {
            ArrayList<String> out = new ArrayList<>();
            out.add("2");
            out.add(brief);
            out.add(readable);
            out.add(issueUrl);
            out.add(tried ? "tried" : "");
            out.add(fileNeeded ? "file" : "");
            out.add(fileName);
            out.add(fileText);
            out.add(tooLong);
            return out;
        }

        int size() {
            int n = 0;
            for (String s : pack()) {
                n += s.length();
            }
            return n;
        }

        /** What {@link #pack} gave, read back; null for anything else. */
        static Sheet unpack(List<String> p) {
            if (p == null || p.size() != 9 || !"2".equals(p.get(0)) || p.contains(null)) {
                return null;
            }
            return new Sheet(p.get(1), p.get(2), p.get(3), p.get(4).equals("tried"), p.get(5).equals("file"), p.get(6), p.get(7), p.get(8));
        }
    }

    static final String PAGE_TITLE = "How it went on this phone";

    static final String PAGE_NOTE = "Nothing has been sent, and nothing is on the clipboard. The app sends nothing itself: you send "
            + "the report on GitHub, from your own account. Everything that goes there is at the end of this page.";

    static String issueText(Sheet s) {
        if (!s.fileNeeded) {
            return "GitHub opens a new issue with everything filled in, and you tap \"Create\" under it. It needs a GitHub "
                    + "account.";
        }
        return "This phone's facts are more than a GitHub link can carry. When you tap the button, the app saves the facts to Downloads as "
                + s.fileName + ", and GitHub opens a new issue with them shortened under a note. There, tap \"Paste, drop, or "
                + "click to add files\" under the text, choose the file in Downloads, wait until its link is in the text, "
                + "and tap \"Create\". It needs a GitHub account.";
    }

    /** After the file went to Downloads: the name it has there. */
    static String savedText(String saved) {
        return "The facts are in Downloads as " + saved + ".";
    }

    /** When the file could not be saved: what goes to GitHub without it. */
    static String notSavedText(String why) {
        return "The file was not saved (" + why + "). GitHub still opens with the facts shortened to fit its link, under a note that "
                + "names a file you do not have: leave that line out.";
    }

    /** What is shown when root was not given: no issue is made. */
    static String noRootTitle() {
        return "Root is needed";
    }

    static String noRootText(RootedGrant.Reading g) {
        String why;
        if (g == null) {
            why = "";
        } else {
            switch (g.answer) {
                case NO_SU:
                    why = "This app found no su it can run on this phone. ";
                    break;
                case REFUSED:
                    why = "The root manager did not allow ASoftware. ";
                    break;
                case NO_ANSWER:
                    why = "The root manager did not answer in time. ";
                    break;
                default:
                    why = "Asking for root failed. ";
            }
        }
        return why + "The rooted mode needs root, and the facts a port is written from (the CPU clusters, thermal zones, input "
                + "devices, GPU and service names of this phone) can only be read with root. Without it "
                + "nothing was read and nothing was sent.";
    }

    static String sentenceForTooLong(Draft d) {
        return "Even the shortest report is " + d.signInLength + " characters long as GitHub's sign-in page carries it, and the "
                + "limit is " + MAX_SIGN_IN + ". In a browser that is signed in to GitHub it may still open.";
    }
}
