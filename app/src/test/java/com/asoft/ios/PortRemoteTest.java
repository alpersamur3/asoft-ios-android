package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Test;

/** The maintainer's flags file on GitHub: how it is read, that it can only warn or block, and that a failed read changes nothing. */
public class PortRemoteTest {
    private static final String S25 = "samsung/pa3q";

    @After
    public void forgetTheFlags() {
        PortRemote.remember(null);
    }

    private static RootedDevice.Phone s25() {
        return new RootedDevice.Phone("SM-S938B", "pa3q", "SM8750");
    }

    private static RootedDevice.Phone s24() {
        return new RootedDevice.Phone("SM-S928B", "e3q", "SM8650");
    }

    private static String file(String ports) {
        return "{\"format\": 1, \"about\": \"words\", \"ports\": " + ports + "}";
    }

    // ---- reading the file ----

    @Test
    public void blockAndWarnOfAPort() {
        PortRemote.Flags f = PortRemote.parse(file("{\"samsung/pa3q\": {\"block\": \"the return fails after the June update\", "
                + "\"warn\": \"sound may stop\"}, \"samsung/e3q\": {\"warn\": \"untested\"}}"));
        assertNotNull(f);
        assertEquals(2, f.size());
        assertEquals("the return fails after the June update", f.of(S25).block);
        assertEquals("sound may stop", f.of(S25).warn);
        assertNull(f.of("samsung/e3q").block);
        assertEquals("untested", f.of("samsung/e3q").warn);
        assertNull(f.of("samsung/other"));
    }

    @Test
    public void theShippedFileIsReadableAndNamesOnlyPortsThatExist() throws IOException {
        PortRemote.Flags f = PortRemote.parse(PortFiles.text("flags.json"));
        assertNotNull("ports/flags.json must be a file of format 1", f);
        List<String> keys = new ArrayList<>();
        for (PortFile p : PortCatalog.builtin().ports) {
            keys.add(PortRemote.key(p));
        }
        for (String k : f.all().keySet()) {
            assertTrue(k + " is not a port of this build", keys.contains(k));
        }
        assertEquals(java.util.Arrays.asList("nothing/Asteroids", "samsung/dm3q", "samsung/e3q", "samsung/m3q", "samsung/pa1q", "samsung/pa3q"), keys);
    }

    @Test
    public void whatIsNotAFileOfThisFormatIsNoFile() {
        for (String bad : new String[] {null, "", "not json", "[]", "{}", "{\"format\": 2, \"ports\": {}}", "{\"ports\": {}}",
                "{\"format\": 1}", "{\"format\": 1, \"ports\": []}", "{\"format\": \"1\", \"ports\": {}}", "{\"format\": 1, \"ports\": {}} x"}) {
            assertNull(String.valueOf(bad), PortRemote.parse(bad));
        }
        assertEquals(0, PortRemote.parse(file("{}")).size());
    }

    @Test
    public void anythingButBlockAndWarnIsIgnoredSoNothingCanBeAllowed() {
        PortRemote.Flags f = PortRemote.parse(file("{\"samsung/pa3q\": {\"allow\": true, \"tier\": \"works\", \"needs_update\": \"\", "
                + "\"clear\": true, \"block\": \"stop\"}, \"samsung/e3q\": {\"allow\": true, \"status\": {\"boot\": \"ok\"}}, "
                + "\"xiaomi/new\": {\"allow\": true}}"));
        assertEquals("only the entry with a block or a warn is kept", 1, f.size());
        assertEquals("stop", f.of(S25).block);
        assertNull(f.of(S25).warn);
    }

    @Test
    public void badKeysEntriesAndValuesAreSkipped() {
        PortRemote.Flags f = PortRemote.parse(file("{\"../etc/x\": {\"block\": \"a\"}, \"samsung\": {\"block\": \"b\"}, "
                + "\"Samsung/pa3q\": {\"block\": \"c\"}, \"samsung/e3q\": \"block\", \"samsung/a\": {\"block\": 5, \"warn\": \"   \"}, "
                + "\"samsung/b\": {\"block\": \"\"}, \"samsung/pa3q\": {\"warn\": [\"x\"], \"block\": \"ok\"}}"));
        assertEquals(1, f.size());
        assertEquals("ok", f.of(S25).block);
    }

    @Test
    public void textIsOneShortLine() {
        PortRemote.Flags f = PortRemote.parse(file("{\"samsung/pa3q\": {\"warn\": \"  line one\\nline two\\t\\r\\n  \"}, "
                + "\"samsung/e3q\": {\"block\": \"" + new String(new char[400]).replace('\0', 'x') + "\"}}"));
        assertEquals("line one line two", f.of(S25).warn);
        String cut = f.of("samsung/e3q").block;
        assertEquals(PortRemote.MAX_TEXT, cut.length());
        assertTrue(cut.endsWith("…"));
    }

    @Test
    public void thereIsALimitOnHowManyPortsAreRead() {
        StringBuilder b = new StringBuilder("{");
        for (int i = 0; i < PortRemote.MAX_PORTS + 20; i++) {
            b.append(i == 0 ? "" : ",").append("\"m/d").append(i).append("\": {\"warn\": \"w\"}");
        }
        assertEquals(PortRemote.MAX_PORTS, PortRemote.parse(file(b.append("}").toString())).size());
    }

    @Test
    public void thePortsKeyIsItsFolder() {
        assertEquals(S25, PortRemote.key(RootedDevice.portOf(s25())));
        assertEquals("samsung/e3q", PortRemote.key(RootedDevice.portOf(s24())));
        assertNull(PortRemote.flagOf(null, RootedDevice.portOf(s25())));
        assertNull(PortRemote.flagOf(PortRemote.parse(file("{}")), RootedDevice.portOf(s25())));
    }

    // ---- how it joins the port's own flags: it can add, never take away ----

    private static PortFlags flags(String ports, RootedDevice.Phone phone, int sdk) {
        PortFile port = RootedDevice.portOf(phone);
        return PortFlags.of(port, sdk, PortRemote.flagOf(PortRemote.parse(file(ports)), port));
    }

    @Test
    public void aBlockInTheFlagsFileStopsAPortThatFilesSaysNothingAgainst() {
        PortFlags f = flags("{\"samsung/pa3q\": {\"block\": \"the return fails\"}}", s25(), 37);
        assertTrue(f.blocked());
        assertEquals("the return fails", f.needsUpdate);
        assertTrue(f.needsUpdateFromGithub);
        String t = StartChoice.blockedText(f);
        assertTrue(t, t.contains("the return fails") && t.contains("alpersamur3") && t.contains("ports/flags.json on GitHub"));
        assertFalse("the port file's own text does not say GitHub", StartChoice.blockedText(f.port).contains("GitHub"));
    }

    @Test
    public void thePortFilesOwnNeedsUpdateWinsAndCannotBeCleared() throws IOException {
        PortFile held = PortFiles.parse("device/samsung/pa3q/port.toml", PortFiles.s25With("tested_sdk = [37, 37]\n",
                "tested_sdk = [37, 37]\nneeds_update = \"broken in the file\"\n")).port;
        assertNotNull(held);
        for (PortRemote.Flag remote : new PortRemote.Flag[] {null, new PortRemote.Flag(null, null), new PortRemote.Flag(null, "w"),
                new PortRemote.Flag("remote reason", null)}) {
            PortFlags f = PortFlags.of(held, 37, remote);
            assertTrue(f.blocked());
            assertEquals("broken in the file", f.needsUpdate);
            assertFalse(f.needsUpdateFromGithub);
        }
    }

    @Test
    public void aWarningInTheFlagsFileIsAWarningNotAStop() {
        PortFlags f = flags("{\"samsung/pa3q\": {\"warn\": \"sound may stop\"}}", s25(), 37);
        assertFalse(f.blocked());
        assertTrue(f.warns());
        assertTrue(f.any());
        assertEquals(StartChoice.WARN_TITLE, StartChoice.warnTitle(f));
        assertEquals("The maintainer of this phone's port (alpersamur3) warns: sound may stop", StartChoice.warnText(f));
        assertTrue(StartChoice.portNote(f).contains("Warning from the maintainer: sound may stop"));
        // with an Android version the port was not run on, both are said
        PortFlags both = flags("{\"samsung/pa3q\": {\"warn\": \"sound may stop\"}}", s25(), 36);
        assertTrue(both.sdkOutside && both.warns());
        assertTrue(StartChoice.warnText(both).startsWith("The maintainer of this phone's port"));
        assertTrue(StartChoice.warnText(both).contains("\n\n" + StartChoice.sdkText(both)));
        // the version alone keeps its own title
        PortFlags sdkOnly = flags("{}", s25(), 36);
        assertEquals(StartChoice.SDK_TITLE, StartChoice.warnTitle(sdkOnly));
        assertEquals(StartChoice.sdkText(sdkOnly), StartChoice.warnText(sdkOnly));
        assertFalse(flags("{}", s25(), 37).warns());
    }

    @Test
    public void aFlagForAnotherPortChangesNothingHere() {
        PortFlags f = flags("{\"samsung/e3q\": {\"block\": \"S24 only\", \"warn\": \"S24 only\"}}", s25(), 37);
        assertFalse(f.blocked());
        assertFalse(f.warns());
        assertNull(f.warn);
    }

    // ---- the other screens see the last answer of this run, and it never opens the gate ----

    @Test
    public void theLastAnswerHoldsAPortAndDoesNotOpenTheGate() {
        assertNull(PortRemote.last());
        assertNull(RootedDevice.whyHeld(s25()));
        PortRemote.remember(PortRemote.parse(file("{\"samsung/pa3q\": {\"block\": \"stop it\"}, \"xiaomi/new\": {\"warn\": \"w\"}}")));
        String held = RootedDevice.whyHeld(s25());
        assertNotNull(held);
        assertTrue(held, held.contains("stop it"));
        assertNull("the S24 has no flag", RootedDevice.whyHeld(s24()));
        assertNull("a phone with no port is not made one", RootedDevice.whyHeld(new RootedDevice.Phone("Pixel 9", "caiman", "Tensor G4")));
        assertNotNull(RootedDevice.whyNot(new RootedDevice.Phone("Pixel 9", "caiman", "Tensor G4")));
        assertNull("the gate is the port files'", RootedDevice.whyNot(s25()));
        assertTrue(RootedDevice.flagsFor(s25(), 37).blocked());
        assertNull(RootedDevice.flagsFor(new RootedDevice.Phone("Pixel 9", "caiman", "Tensor G4"), 37));
        PortRemote.remember(null);
        assertNull(RootedDevice.whyHeld(s25()));
        assertFalse(RootedDevice.flagsFor(s25(), 37).blocked());
    }

    // ---- reading it over HTTP (a server of our own on this machine) ----

    /** A one-answer HTTP server: answers every request with @status and @body (after @delayMs); keeps the last request's text. */
    private static final class Server implements AutoCloseable {
        final ServerSocket socket;
        volatile String request = "";
        final int status;
        final byte[] body;
        final long delayMs;

        Server(int status, byte[] body, long delayMs) throws IOException {
            this.socket = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
            this.status = status;
            this.body = body;
            this.delayMs = delayMs;
            Thread t = new Thread(this::serve, "port-flags-test-server");
            t.setDaemon(true);
            t.start();
        }

        String url() {
            return "http://127.0.0.1:" + socket.getLocalPort() + "/ports/flags.json";
        }

        private void serve() {
            try {
                while (!socket.isClosed()) {
                    try (Socket c = socket.accept()) {
                        InputStream in = c.getInputStream();
                        ByteArrayOutputStream head = new ByteArrayOutputStream();
                        int last4 = 0;
                        for (int b; (b = in.read()) != -1; ) {
                            head.write(b);
                            last4 = (last4 << 8 | b) & 0xffffffff;
                            if (last4 == 0x0d0a0d0a) {
                                break;
                            }
                        }
                        request = new String(head.toByteArray(), StandardCharsets.ISO_8859_1);
                        if (delayMs > 0) {
                            Thread.sleep(delayMs);
                        }
                        OutputStream out = c.getOutputStream();
                        out.write(("HTTP/1.1 " + status + " X\r\nContent-Type: application/json\r\nContent-Length: " + body.length
                                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                        out.write(body);
                        out.flush();
                    } catch (IOException | InterruptedException e) {
                        // the client may have gone
                    }
                }
            } catch (RuntimeException e) {
                // closed
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    public void aGoodAnswerIsReadAndRememberedAndTheRequestIsPlain() throws Exception {
        try (Server s = new Server(200, bytes(file("{\"samsung/pa3q\": {\"warn\": \"w\"}}")), 0)) {
            PortRemote.Flags f = PortRemote.fetch(s.url(), 2000);
            assertNotNull(f);
            assertEquals("w", f.of(S25).warn);
            assertSame(f, PortRemote.last());
            String req = s.request;
            assertTrue(req, req.startsWith("GET /ports/flags.json HTTP/1.1\r\n"));
            assertTrue(req, req.contains("User-Agent: ASoftware-Android-ports\r\n"));
            String lower = req.toLowerCase(java.util.Locale.ROOT);
            for (String header : new String[] {"cookie:", "authorization:", "referer:", "x-", "dalvik", "android ", "sm-s9", "build/"}) {
                assertFalse("the request carries " + header + ": " + req, lower.contains(header));
            }
        }
    }

    @Test
    public void aFailedReadIsNoFileAndForgetsTheEarlierAnswer() throws Exception {
        PortRemote.remember(PortRemote.parse(file("{\"samsung/pa3q\": {\"block\": \"earlier\"}}")));
        try (Server notFound = new Server(404, bytes("Not Found"), 0)) {
            assertNull(PortRemote.fetch(notFound.url(), 2000));
        }
        assertNull("the earlier block is not kept over a failed read", PortRemote.last());
        assertNull(RootedDevice.whyHeld(s25()));
        try (Server junk = new Server(200, bytes("<html>not json</html>"), 0)) {
            assertNull(PortRemote.fetch(junk.url(), 2000));
        }
        try (Server other = new Server(200, bytes("{\"format\": 2, \"ports\": {}}"), 0)) {
            assertNull(PortRemote.fetch(other.url(), 2000));
        }
        try (Server err = new Server(500, bytes(file("{}")), 0)) {
            assertNull(PortRemote.fetch(err.url(), 2000));
        }
    }

    @Test
    public void aFileThatIsTooLongIsNotRead() throws Exception {
        StringBuilder big = new StringBuilder("{\"format\": 1, \"about\": \"");
        for (int i = 0; i < PortRemote.MAX_BYTES; i++) {
            big.append('x');
        }
        big.append("\", \"ports\": {}}");
        try (Server s = new Server(200, bytes(big.toString()), 0)) {
            assertNull(PortRemote.fetch(s.url(), 2000));
        }
    }

    @Test
    public void aSlowOrAbsentServerCostsAFewSecondsAtMost() throws Exception {
        long t0 = System.nanoTime();
        try (Server slow = new Server(200, bytes(file("{}")), 3000)) {
            assertNull(PortRemote.fetch(slow.url(), 300));
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue("took " + ms + " ms", ms < 2500);
        int port;
        try (ServerSocket gone = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = gone.getLocalPort();
        }
        assertNull(PortRemote.fetch("http://127.0.0.1:" + port + "/x", 500));
        assertNull(PortRemote.fetch("not a url", 500));
    }

    @Test
    public void theAddressIsTheMainBranchsFile() {
        assertEquals("https://raw.githubusercontent.com/alpersamur3/asoft-ios-android/main/ports/flags.json", PortRemote.URL);
        assertEquals(1, PortRemote.FORMAT);
    }
}
