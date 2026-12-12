package com.asoft.ios;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The issue or the pull request's file a port request opens, and the words around it. What goes to GitHub is small on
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

    /** What the request is for. */
    enum Kind { NEW_PORT, UPDATE }

    /** The finished request. */
    static final class Draft {
        final String title;
        final String body;
        /** GitHub's new-issue page with the request filled in. */
        final String url;
        /**
         * The file a pull request adds (under ports/requests/), and GitHub's new-file page with it filled in (when fileNeeded,
         * shortened under a note: the whole file is added to the pull request's description).
         */
        final String prPath;
        final String prUrl;
        /**
         * The whole request does not fit in a link: it is saved as a file (fileName, fileText) for the user to add on GitHub,
         * and the issue and the pull request carry it shortened under a note that says so.
         */
        final boolean fileNeeded;
        final String fileName;
        final String fileText;
        /** What the user reads before GitHub opens: the summary and every fact that goes in the block. */
        final List<String> readable;
        /** What was cut to make it fit, in words; empty when everything is in. */
        final List<String> shortened;
        /** Both links are within the limit; signInLength is the longer one's. */
        final boolean fits;
        final int signInLength;
        /** The facts as they are in the block. */
        final PortFacts facts;
        /** What it is for, and the one line that names the phone ({@link #brief}). */
        final Kind kind;
        final String brief;

        Draft(Kind kind, String brief, String title, String body, String url, String prPath, String prUrl, boolean fileNeeded,
                String fileName, String fileText, List<String> readable, List<String> shortened, boolean fits, int signInLength,
                PortFacts facts) {
            this.kind = kind;
            this.brief = brief;
            this.title = title;
            this.body = body;
            this.url = url;
            this.prPath = prPath;
            this.prUrl = prUrl;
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

    /** The branch a pull request's file is proposed to (ports/ lives there). */
    static final String PR_BRANCH = "main";

    /**
     * GitHub's new-file page in @repo with @path and @content filled in. Someone without write access gets a fork made for
     * them when they propose the file, and then the pull request's page.
     */
    static String prUrl(String repo, String path, String content) {
        return "https://github.com/" + repo + "/new/" + PR_BRANCH + "?filename=" + ReportPack.enc(path) + "&value="
                + ReportPack.enc(content);
    }

    /** @s as a file or folder name: lower case letters, digits, '.', '_' and '-' only; @empty when nothing is left. */
    static String slug(String s, String empty) {
        String t = s == null ? "" : s.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-")
                .replaceAll("\\.{2,}", "-").replaceAll("-{2,}", "-").replaceAll("^[-.]+|[-.]+$", "");
        return t.isEmpty() ? empty : t;
    }

    /**
     * Where a pull request puts the request: ports/requests/&lt;maker&gt;/&lt;device&gt;/&lt;model&gt;[-update]-&lt;id&gt;.md, the maker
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
    static String attachNote(String fileName, boolean pr) {
        return "> **The full facts did not fit in GitHub's link.** They are in the file `" + fileName + "`, which the app saved "
                + "to Downloads: " + (pr ? "it is added to this pull request's description" : "add it to this issue")
                + " (\"" + (pr ? "Add files" : "Paste, drop, or click to add files") + "\" under the text). What follows is "
                + "shortened.\n\n";
    }

    /** The pull request's file: the issue's text under its title. */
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

    static final String BLOCKED_TITLE = "A port cannot help on this phone";

    /** What a phone that fails a hard floor is told in place of a request; null when it fails none (the request goes on). */
    static String blockedText(List<Floor> floors) {
        List<Floor> bad = blocking(floors);
        if (bad.isEmpty()) {
            return null;
        }
        StringBuilder b = new StringBuilder("iOS 27 needs things of a phone that no port can add, and this phone lacks "
                + (bad.size() == 1 ? "one" : String.valueOf(bad.size())) + " of them:\n");
        for (Floor x : bad) {
            b.append("\n\u2022 ").append(x.what).append(x.detail.isEmpty() ? "" : " (this phone: " + x.detail + ")");
        }
        b.append("\n\nThey come from the phone's processor, its kernel and its GPU, so no request was made and nothing was "
                + "sent. This is about iOS 27 only: what iOS 16 and iOS 26 need is checked on their own.");
        return b.toString();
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

    private static String shortenedLine(List<String> notes) {
        return notes.isEmpty() ? "" : "\n_Shortened to fit GitHub's link: " + String.join("; ", notes) + "._\n";
    }

    /** The brief line without the block: the issue of a request whose file has the facts, when even the cut block is too long. */
    private static String summaryBody(PortFacts f, Kind kind, String reason, List<String> notes) {
        return brief(f, kind, reason) + "\n" + shortenedLine(notes);
    }

    /**
     * What goes to GitHub: the brief line, then the facts as one block on one line in a code fence (a line end costs five
     * characters in the link, and the fence keeps GitHub from reading the block's _ and - as markup).
     */
    private static String body(PortFacts f, Kind kind, String reason, List<String> notes) {
        return brief(f, kind, reason) + "\n\n```\n" + ReportPack.encode(BLOCK, f.lines()) + "\n```\n" + shortenedLine(notes);
    }

    /**
     * The request for @kind made from @full (every fact that was read). When both links of the whole request are within
     * {@link #MAX_SIGN_IN}, that is all. Else the whole goes into a file the user adds on GitHub ({@link Draft#fileNeeded}):
     * both links carry the request under {@link #attachNote}, shortened to the first cut level at which both fit. @reason: for an update, the maintainer's reason or the Android version line.
     */
    static Draft build(PortFacts full, Kind kind, String reason) {
        final String title = title(kind, full);
        final String path = requestPath(kind, full, shortHash(ReportPack.encode(BLOCK, full.lines())));
        final String fileName = path.substring(path.lastIndexOf('/') + 1);
        final String wholeBody = body(full, kind, reason, new ArrayList<String>());
        final String wholeIssue = CrashText.issueUrl(CrashReport.REPO, title, wholeBody);
        final String wholePr = prUrl(CrashReport.REPO, path, fileText(title, wholeBody));
        final int wholeLength = Math.max(signInLength(wholeIssue), signInLength(wholePr));
        List<String> readable = new ArrayList<>();
        readable.add(title);
        readable.add("");
        readable.addAll(summaryLines(full, kind, reason, full.dropped()));
        readable.add("");
        if (wholeLength <= MAX_SIGN_IN) {
            readable.add("The facts. On GitHub they are one packed block, under the title and the line about the phone:");
            readable.add("");
            readable.addAll(full.lines());
            return new Draft(kind, brief(full, kind, reason), title, wholeBody, wholeIssue, path, wholePr, false, fileName, null,
                    readable, new ArrayList<String>(), true, wholeLength, full);
        }
        // Both links carry the request shortened under a note naming the file, which the user adds on GitHub: to the issue,
        // or to the pull request's description (GitHub's upload page needs push access, so a pull request cannot upload
        // it). The longer link decides. One level past the cuts: the summary alone, the block only in the file.
        ReportPack.Fitted<Object[]> kept = ReportPack.fit(LAST_LEVEL + 1, MAX_SIGN_IN, (level, notes) -> {
            PortFacts f;
            String rest;
            if (level > LAST_LEVEL) {
                PortFacts cut = shorten(full, LAST_LEVEL, notes);
                notes.add(BLOCK_ONLY_IN_FILE);
                rest = summaryBody(cut, kind, reason, notes);
                f = new PortFacts();
            } else {
                f = shorten(full, level, notes);
                rest = body(f, kind, reason, notes);
            }
            String body = attachNote(fileName, false) + rest;
            String issue = CrashText.issueUrl(CrashReport.REPO, title, body);
            String pr = prUrl(CrashReport.REPO, path, fileText(title, attachNote(fileName, true) + rest));
            String longer = signInLength(pr) > signInLength(issue) ? pr : issue;
            return new ReportPack.Built<>(longer, new Object[] {f, body, issue, pr});
        });
        readable.add("The facts are more than a GitHub link can carry. All of them go into the file " + fileName
                + ", saved to Downloads when you go on; the issue or the pull request carries them shortened"
                + (kept.notes.isEmpty() ? "" : " (" + String.join("; ", kept.notes) + ")") + ". The facts:");
        readable.add("");
        readable.addAll(full.lines());
        return new Draft(kind, brief(full, kind, reason), title, (String) kept.value[1], (String) kept.value[2], path,
                (String) kept.value[3], true, fileName, fileText(title, wholeBody), readable, kept.notes, kept.fits,
                kept.signInLength, (PortFacts) kept.value[0]);
    }

    // ---- the words the screens use ----

    static final String ASK_TITLE_NEW = "Request a port for this phone";
    static final String ASK_TITLE_UPDATE = "Request a port update";
    static final String ASK_ROOT = "Ask for root and read";

    /** What the first question says is read, and what is not. */
    static String askText(Kind kind, String reason) {
        return (kind == Kind.UPDATE ? "Why: " + reason + "\n\n" : "")
                + "To write a port the app reads facts about this phone that only root can read: the CPU clusters, the kinds of "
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
                + "You read everything first: the next page shows it all, with the two steps of a pull request and, in its "
                + "place, an issue in one tap. Either way GitHub opens with one line about the phone and the facts in one "
                + "block, and you send it there yourself. Nothing is sent by the app, and nothing is copied to the clipboard.";
    }

    // ---- the request's page (PortRequestActivity) ----

    /**
     * GitHub's page that makes someone's own copy of @repo (a fork); someone who has one is told so there. A pull request
     * from the new-file page needs that copy, and GitHub's own offer to make it from that page failed on phones when this was
     * written. The link is short, so it is also where a browser that is not signed in signs in: the request's long link then
     * never rides on the sign-in page, where it is carried twice (see {@link #MAX_SIGN_IN}).
     */
    static String forkUrl(String repo) {
        return "https://github.com/" + repo + "/fork";
    }

    /**
     * What the request's page shows and opens: a Draft as plain strings, so that the page can keep it across its own
     * restarts (Android may end the app while GitHub's page is in front) without the phone being read again.
     */
    static final class Sheet {
        final boolean update;
        final String brief;
        /** Every line the user may read: the summary and the facts. */
        final String readable;
        final String issueUrl;
        final String prUrl;
        final boolean fileNeeded;
        final String fileName;
        /** The whole request for Downloads when fileNeeded; else empty. */
        final String fileText;
        /** What to say when even the shortest link is past the limit; else empty. */
        final String tooLong;

        Sheet(boolean update, String brief, String readable, String issueUrl, String prUrl, boolean fileNeeded, String fileName,
                String fileText, String tooLong) {
            this.update = update;
            this.brief = brief;
            this.readable = readable;
            this.issueUrl = issueUrl;
            this.prUrl = prUrl;
            this.fileNeeded = fileNeeded;
            this.fileName = fileName;
            this.fileText = fileText;
            this.tooLong = tooLong;
        }

        static Sheet of(Draft d) {
            return new Sheet(d.kind == Kind.UPDATE, d.brief, String.join("\n", d.readable), d.url, d.prUrl, d.fileNeeded, d.fileName,
                    d.fileNeeded ? d.fileText : "", d.fits ? "" : sentenceForTooLong(d));
        }

        /** The strings of a saved state, and how many characters they are (a saved state has a limit: see the page). */
        ArrayList<String> pack() {
            ArrayList<String> out = new ArrayList<>();
            out.add("1");
            out.add(update ? "update" : "new");
            out.add(brief);
            out.add(readable);
            out.add(issueUrl);
            out.add(prUrl);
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
            if (p == null || p.size() != 10 || !"1".equals(p.get(0)) || p.contains(null)) {
                return null;
            }
            return new Sheet(p.get(1).equals("update"), p.get(2), p.get(3), p.get(4), p.get(5), p.get(6).equals("file"), p.get(7),
                    p.get(8), p.get(9));
        }
    }

    static String pageTitle(Sheet s) {
        return s.update ? ASK_TITLE_UPDATE : ASK_TITLE_NEW;
    }

    static final String PAGE_NOTE = "Nothing has been sent, and nothing is on the clipboard. The app sends nothing itself: you send "
            + "the request on GitHub, from your own account. Everything that goes there is at the end of this page.";

    static final String FORK_TEXT = "A pull request comes from a copy of the project under your own GitHub name (a fork). GitHub "
            + "opens its page for that: sign in if it asks, tap \"Create fork\", and come back here. If it says you have a "
            + "fork already, just come back.";

    /**
     * Under step 1, what the app knows of it: @now, its page was opened from this page; @before, on an earlier visit. Null
     * when neither. The app cannot see GitHub, so it never says the copy is made: only that the page was opened.
     */
    static String forkState(boolean now, boolean before) {
        if (now) {
            return "Opened. Once GitHub shows your copy (your name in front of the project's), go on with step 2.";
        }
        if (before) {
            return "You opened this on this phone before, so your copy should be there: go on with step 2. Open the page "
                    + "again only if step 2 does not work.";
        }
        return null;
    }

    static String prHead(Sheet s) {
        return "Step 2: the request, " + (s.fileNeeded ? "5" : "4") + " taps on GitHub";
    }

    /** What step 1 not being done looks like at step 2, and what to do about it. */
    private static final String PR_TROUBLE = "If GitHub shows \"Whoops\" or an error in place of the file, or offers to fork the "
            + "project there, step 1 is not done in this browser: do step 1, then tap this button again.";

    /**
     * What GitHub's pages do on a phone, as seen on one (Chrome, the mobile site): the box for the commit's message and the
     * one for the pull request's title bring the keyboard up over the button that comes next.
     */
    private static final String PR_KEYBOARD = "When the keyboard covers a button, close the keyboard.";

    /** The taps on GitHub's pages, with the names its buttons have on a phone. */
    static String prText(Sheet s) {
        String after = PR_KEYBOARD + " Leave \"Allow edits by maintainers\" ticked: the port file is written onto your pull "
                + "request then.\n\n" + PR_TROUBLE;
        if (!s.fileNeeded) {
            return "GitHub opens a new file with the request filled in. Change nothing in it, and tap the green button on each "
                    + "page:\n\n"
                    + "1. \"Commit changes...\".\n"
                    + "2. \"Propose changes\".\n"
                    + "3. \"Create pull request\".\n"
                    + "4. \"Create pull request\" once more, under the form.\n\n"
                    + after;
        }
        return "This phone's facts are more than a GitHub link can carry. When you tap the button, the app saves all of them "
                + "to Downloads as " + s.fileName + ", and GitHub opens a new file with them shortened. Change nothing in "
                + "it, and tap:\n\n"
                + "1. \"Commit changes...\".\n"
                + "2. \"Propose changes\".\n"
                + "3. \"Create pull request\".\n"
                + "4. On the form, \"Add files\" under the description: choose the file in Downloads, and wait until its "
                + "link is in the text.\n"
                + "5. \"Create pull request\", under the form.\n\n"
                + after;
    }

    static String issueText(Sheet s) {
        if (!s.fileNeeded) {
            return "One tap, and no copy of the project is needed: GitHub opens a new issue with the same text filled in, "
                    + "and you tap \"Create\" under it. It needs a GitHub account too, and gets the same care.";
        }
        return "No copy of the project is needed. When you tap the button, the app saves the facts to Downloads as "
                + s.fileName + ", and GitHub opens a new issue with them shortened under a note. There, tap \"Paste, drop, or "
                + "click to add files\" under the text, choose the file in Downloads, wait until its link is in the text, "
                + "and tap \"Create\". It needs a GitHub account too, and gets the same care.";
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
        return "Root is needed for a port request";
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
                + "devices, GPU and service names of this phone) can only be read with root. Without it there is nothing to put "
                + "in a request, so no issue was made: nothing was read and nothing was sent.";
    }

    static String sentenceForTooLong(Draft d) {
        return "Even the shortest request is " + d.signInLength + " characters long as GitHub's sign-in page carries it, and the "
                + "limit is " + MAX_SIGN_IN + ". In a browser that is signed in to GitHub (step 1 sees to that) it may still open.";
    }
}
