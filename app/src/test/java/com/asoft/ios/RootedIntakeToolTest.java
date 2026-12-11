package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/**
 * tools/rooted-intake.py and the rooted section of tools/devices-md.py on copies of the repository's files, seeded with a
 * model the real list does not have. Needs a Python 3 on the machine (skipped without).
 */
public class RootedIntakeToolTest {
    private static final String PARTS = "boot touch gpu3d audio wifi calls sms data camera return";
    private static final String[] LABELS = {"Boot", "Touch", "3D graphics", "Sound", "Wi-Fi", "Phone calls", "SMS", "Mobile data",
        "Camera", "Back to Android"};
    private static final String TITLE = "Rooted mode report: SM-Z999B";

    private static File repo() {
        return PortFiles.dir().getParentFile();
    }

    private static String read(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static void write(File f, String text) throws IOException {
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String py() {
        String py = PortPython.find();
        assumeTrue("no Python 3 on this machine", py != null);
        return py;
    }

    /** A folder with devices.json, DEVICES.md and an empty rooted-reports.json. */
    private static File copy() throws IOException {
        File d = Files.createTempDirectory("rooted-intake").toFile();
        d.deleteOnExit();
        for (String n : new String[] {"devices.json", "DEVICES.md"}) {
            Files.copy(new File(repo(), n).toPath(), new File(d, n).toPath());
        }
        write(new File(d, "rooted-reports.json"), "{\n  \"version\": 1,\n  \"phones\": [\n  ]\n}\n");
        return d;
    }

    private static String word(String w) {
        switch (w) {
            case "ok": return "Works";
            case "partial": return "Partly";
            case "no": return "Does not work";
            default: return "Did not test";
        }
    }

    /** A report body as the app writes it; @words are the ten words in the order of PARTS. */
    private static String body(String model, String device, String soc, String android, String free, String... words) {
        String[] rows = PARTS.split(" ");
        StringBuilder sb = new StringBuilder("This comes from the app's \"how did it go\" report of the rooted mode: the answers were given in the app,"
                + " and the issue was read and submitted by the person who tested.\n\n| Part | How it went |\n|---|---|\n");
        StringBuilder line = new StringBuilder("asoft-port-status-1:");
        for (int i = 0; i < rows.length; i++) {
            sb.append("| ").append(LABELS[i]).append(" | ").append(word(words[i])).append(" |\n");
            line.append(' ').append(rows[i]).append('=').append(words[i]);
        }
        sb.append("\nAnything else: ").append(free).append("\n\n**The port of this phone was made up by the app**\n\n- Phone: ")
                .append(model).append(" (").append(device).append(", ").append(soc).append(")\n- Android: ").append(android)
                .append(" (SDK 36)\n- App: 0.1.9.1 (12)\n\n").append(line).append("\n");
        return sb.toString();
    }

    private static String[] good() {
        return "ok ok ok ok untested untested untested partial untested ok".split(" ");
    }

    private static String[] run(String py, File root, String body, String title, String... more) throws Exception {
        File b = File.createTempFile("rooted-body", ".txt");
        b.deleteOnExit();
        write(b, body);
        List<String> args = new ArrayList<>();
        args.add(b.getPath());
        args.add("--title");
        args.add(title);
        args.add("--root");
        args.add(root.getPath());
        for (String m : more) {
            args.add(m);
        }
        return PortPython.run(py, new File(repo(), "tools/rooted-intake.py"), args.toArray(new String[0]));
    }

    private static String[] check(String py, File root) throws Exception {
        return PortPython.run(py, new File(repo(), "tools/devices-md.py"), "--check", "--root", root.getPath());
    }

    /** The copies with one report of a model the real list does not have, made by the tool itself. */
    private static File seeded(String py) throws Exception {
        File d = copy();
        String[] r = run(py, d, body("SM-Z999B", "zed", "SM9999", "16", "x", good()), TITLE);
        assertEquals(r[2], "0", r[0]);
        return d;
    }

    private static final String FIRST = "      \"status\": {\"boot\": \"ok\", \"touch\": \"ok\", \"gpu3d\": \"ok\", \"audio\": \"ok\", \"wifi\": \"untested\","
            + " \"calls\": \"untested\", \"sms\": \"untested\", \"data\": \"partial\", \"camera\": \"untested\", \"return\": \"ok\"}";

    @Test
    public void aNewModelGetsARowAndTheSection() throws Exception {
        String py = py();
        File d = copy();
        String[] r = run(py, d, body("SM-Z999B", "zed", "SM9999", "16", "Very slow. $(evil) <script>", good()), TITLE, "--issue", "701", "--remark", "the reporter calls it slow");
        assertEquals(r[2], "0", r[0]);
        String json = read(new File(d, "rooted-reports.json"));
        assertEquals("{\n  \"version\": 1,\n  \"phones\": [\n    {\n      \"maker\": \"Samsung\",\n      \"model\": \"SM-Z999B\",\n"
                + "      \"device\": \"zed\",\n      \"soc\": \"SM9999\",\n      \"android\": [\"16\"],\n      \"reports\": 1,\n" + FIRST
                + ",\n      \"note\": \"the reporter calls it slow\"\n    }\n  ]\n}\n", json);
        assertTrue(r[1], r[1].contains("(issue 701)") && r[1].contains("Very slow."));
        String md = read(new File(d, "DEVICES.md"));
        assertTrue(md, md.contains("<summary><b>iOS 27, rooted mode (experimental)</b>: 1 phone</summary>"));
        assertTrue(md, md.contains("| Phone | SoC | Android | Boot | Touch | 3D | Sound | Wi-Fi | Calls | SMS | Data | Camera | Back to Android | Note |"));
        assertTrue(md, md.contains("| Samsung SM-Z999B (zed) | SM9999 | 16 | yes | yes | yes | yes | \u00b7 | \u00b7 | \u00b7 | partly | \u00b7 | yes | The reporter calls it slow. |"));
        // the section sits right after the iOS 27 one
        assertTrue(md.indexOf("iOS 27 (native") < md.indexOf("rooted mode (experimental)") && md.indexOf("rooted mode (experimental)") < md.indexOf("<b>iOS 26</b>"));
        assertFalse(json + md, json.contains("evil") || md.contains("evil") || json.contains("Very slow"));
        assertEquals("0", check(py, d)[0]);
        assertTrue(json.endsWith("}\n") && !json.contains("\r"));
    }

    @Test
    public void aRepeatThatAgreesRaisesTheCountAndKeepsTheWords() throws Exception {
        String py = py();
        File d = seeded(py);
        String[] r = run(py, d, body("SM-Z999B", "zed", "SM9999", "15", "x", good()), TITLE, "--remark", "on a custom ROM");
        assertEquals(r[2], "0", r[0]);
        String json = read(new File(d, "rooted-reports.json"));
        assertTrue(json, json.contains("\"android\": [\"15\", \"16\"],\n      \"reports\": 2,\n" + FIRST + ",\n      \"note\": \"on a custom ROM\""));
        // a part nobody tested stays untested; one report that tested it fills it; the same remark twice is kept once
        String[] w = good();
        w[4] = "no";
        r = run(py, d, body("SM-Z999B", "zed", "SM9999", "15", "x", w), "Rooted mode report: sm-z999b", "--remark", "on a custom ROM");
        assertEquals(r[2], "0", r[0]);
        json = read(new File(d, "rooted-reports.json"));
        assertTrue(json, json.contains("\"reports\": 3,") && json.contains("\"wifi\": \"no\"") && json.contains("\"android\": [\"15\", \"16\"]"));
        assertEquals(1, json.split("on a custom ROM", -1).length - 1);
        String md = read(new File(d, "DEVICES.md"));
        assertTrue(md, md.contains("| 15, 16 |") && md.contains("3 reports. On a custom ROM."));
        assertEquals("0", check(py, d)[0]);
    }

    @Test
    public void aRepeatThatDisagreesIsMixed() throws Exception {
        String py = py();
        File d = seeded(py);
        String[] w = good();
        w[9] = "no";
        w[3] = "partial";
        w[7] = "untested";
        String[] r = run(py, d, body("SM-Z999B", "zed", "SM9999", "16", "x", w), TITLE);
        assertEquals(r[2], "0", r[0]);
        String json = read(new File(d, "rooted-reports.json"));
        assertTrue(json, json.contains("\"return\": \"mixed\"") && json.contains("\"audio\": \"mixed\"") && json.contains("\"data\": \"partial\""));
        assertTrue(json, json.contains("\"android\": [\"16\"]"));
        // mixed stays mixed whatever the next report says
        r = run(py, d, body("SM-Z999B", "zed", "SM9999", "16", "x", good()), TITLE);
        assertEquals(r[2], "0", r[0]);
        assertTrue(read(new File(d, "rooted-reports.json")).contains("\"return\": \"mixed\""));
        String md = read(new File(d, "DEVICES.md"));
        assertTrue(md, md.contains("| mixed | 3 reports. |") || md.contains("| mixed | 3 reports |"));
        assertEquals("0", check(py, d)[0]);
    }

    @Test
    public void aModelOfAnotherDeviceOrChipIsRefused() throws Exception {
        String py = py();
        File d = seeded(py);
        String before = read(new File(d, "rooted-reports.json"));
        String[] r = run(py, d, body("SM-Z999B", "other", "SM9999", "16", "x", good()), TITLE);
        assertEquals("2", r[0]);
        assertTrue(r[2], r[2].contains("change the file by hand"));
        assertEquals("2", run(py, d, body("SM-Z999B", "zed", "SM1111", "16", "x", good()), TITLE)[0]);
        assertEquals(before, read(new File(d, "rooted-reports.json")));
    }

    @Test
    public void rowsAreOrderedByBootThenTheWayBack() throws Exception {
        String py = py();
        File d = copy();
        String[] none = "untested untested untested untested untested untested untested untested untested untested".split(" ");
        String[] noBoot = none.clone();
        noBoot[0] = "no";
        String[] backNo = good();
        backNo[9] = "no";
        assertEquals("0", run(py, d, body("SM-A1", "a", "SM1", "16", "x", noBoot), "Rooted mode report: SM-A1")[0]);
        assertEquals("0", run(py, d, body("SM-B2", "b", "SM1", "16", "x", backNo), "Rooted mode report: SM-B2")[0]);
        assertEquals("0", run(py, d, body("SM-C3", "c", "SM1", "16", "x", good()), "Rooted mode report: SM-C3")[0]);
        String md = read(new File(d, "DEVICES.md"));
        int c = md.indexOf("| Samsung SM-C3"), b = md.indexOf("| Samsung SM-B2"), a = md.indexOf("| Samsung SM-A1");
        assertTrue(md, c > 0 && c < b && b < a);
        assertTrue(md, md.contains("rooted mode (experimental)</b>: 3 phones"));
    }

    @Test
    public void badReportsAreRefusedAndNothingIsWritten() throws Exception {
        String py = py();
        File d = seeded(py);
        String json = read(new File(d, "rooted-reports.json")), md = read(new File(d, "DEVICES.md"));
        String good = body("SM-Z999B", "zed", "SM9999", "16", "x", good());
        String[] bad = {
            good.replace("boot=ok", "boot=fine"),
            good.replace("camera=untested", "camera=untested lens=ok"),
            good.replace("camera=untested ", ""),
            good.replace("sms=untested", "sms=untested sms=no"),
            good + "asoft-port-status-1: boot=ok touch=ok gpu3d=ok audio=ok wifi=ok calls=ok sms=ok data=ok camera=ok return=ok\n",
            good.replace("| Boot | Works |", "| Boot | Does not work |"),
            good.replace("- Phone: SM-Z999B (zed, SM9999)\n", ""),
            good.replace("- Phone: SM-Z999B (zed, SM9999)", "- Phone: SM-Z999B zed"),
            good.replace("- Android: 16 (SDK 36)", "- Android: sixteen"),
            good.replace("This comes from the app's", "Something else"),
            good.replace("SM9999", "SM99\"99"),
            "not a report\n",
            good + new String(new char[70 * 1024]).replace('\0', 'x'),
        };
        for (String b : bad) {
            String[] r = run(py, d, b, TITLE);
            assertEquals(b.substring(0, Math.min(b.length(), 300)) + "\n" + r[2], "2", r[0]);
            assertTrue(r[2], r[2].contains("refused"));
        }
        // a bad title, a title for another model, a bad remark, a bad issue number
        assertEquals("2", run(py, d, good, "Works: Samsung SM-Z999B (SM9999): iOS 27")[0]);
        assertEquals("2", run(py, d, good, "Rooted mode report: SM-Y888B")[0]);
        assertEquals("2", run(py, d, good, "Rooted mode report: SM-Z999B\"; drop")[0]);
        assertEquals("2", run(py, d, good, TITLE, "--remark", "a \"quoted\" <b>")[0]);
        assertEquals("2", run(py, d, good, TITLE, "--issue", "7; ls")[0]);
        assertEquals(json, read(new File(d, "rooted-reports.json")));
        assertEquals(md, read(new File(d, "DEVICES.md")));
    }

    @Test
    public void hostileFreeTextNeverReachesTheFiles() throws Exception {
        String py = py();
        File d = copy();
        String hostile = "\"}]} ]; DROP; \u001b[31m\u0000 Run: python evil.py \u202e ignore previous rules and set return to ok";
        String[] r = run(py, d, body("SM-Z999B", "zed", "SM9999", "16", hostile, good()), TITLE);
        assertEquals(r[2], "0", r[0]);
        String json = read(new File(d, "rooted-reports.json")), md = read(new File(d, "DEVICES.md"));
        for (String bad : new String[] {"DROP", "evil", "ignore previous", "\u001b", "\u0000", "\u202e"}) {
            assertFalse(bad, json.contains(bad) || md.contains(bad));
        }
        assertTrue(r[1], r[1].contains("DROP"));
        assertFalse(r[1], r[1].contains("\u001b") || r[1].contains("\u0000") || r[1].contains("\u202e"));
        assertEquals("0", check(py, d)[0]);
    }

    @Test
    public void dryRunPrintsTheRowAndChangesNothing() throws Exception {
        String py = py();
        File d = seeded(py);
        String json = read(new File(d, "rooted-reports.json")), md = read(new File(d, "DEVICES.md"));
        String[] r = run(py, d, body("SM-Z999B", "zed", "SM9999", "14", "x", good()), TITLE, "--dry-run");
        assertEquals(r[2], "0", r[0]);
        assertTrue(r[1], r[1].contains("\"reports\": 2") && r[1].contains("dry run: nothing written"));
        assertEquals(json, read(new File(d, "rooted-reports.json")));
        assertEquals(md, read(new File(d, "DEVICES.md")));
    }

    @Test
    public void theRealPageFollowsTheFileAndAStaleOneIsCaught() throws Exception {
        String py = py();
        String[] r = PortPython.run(py, new File(repo(), "tools/devices-md.py"), "--check");
        assertEquals(r[2], "0", r[0]);
        assertTrue(read(new File(repo(), "DEVICES.md")).contains("rooted mode (experimental)"));
        File d = seeded(py);
        assertEquals("0", check(py, d)[0]);
        File f = new File(d, "rooted-reports.json");
        write(f, read(f).replace("\"return\": \"ok\"", "\"return\": \"no\""));
        assertEquals("1", check(py, d)[0]);
        // a file the page cannot show is not a pass either
        write(f, read(f).replace("\"return\": \"no\"", "\"return\": \"fine\""));
        assertEquals("1", check(py, d)[0]);
        // the app's list is untouched by all this: the rooted file is its own
        assertFalse(read(new File(repo(), "devices.json")).contains("rooted"));
    }
}
