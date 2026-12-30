package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The copy of the IPSW picked for iOS 7: Set up waits for it, and the page can tell what it is at (#1530). */
public class IpswCopyTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void oneAtATimeAndItRunsUntilItsEnd() {
        IpswCopy c = new IpswCopy();
        assertFalse(c.running());
        assertTrue(c.begin(10));
        assertTrue(c.running());
        assertFalse("a second pick waits", c.begin(10));
        c.end(null);
        assertFalse(c.running());
        assertEquals("", c.failed());
        assertTrue(c.begin(10));
    }

    @Test
    public void whatWentWrongStaysUntilTheNextTry() {
        IpswCopy c = new IpswCopy();
        c.begin(10);
        c.end("The IPSW file was not taken: no room");
        assertEquals("The IPSW file was not taken: no room", c.failed());
        c.begin(10);
        assertEquals("", c.failed());
        c.end("again");
        c.forget();
        assertEquals("", c.failed());
    }

    @Test
    public void copiesAndCounts() throws IOException {
        IpswCopy c = new IpswCopy();
        byte[] b = new byte[20_000_000];
        b[19_999_999] = 7;
        c.begin(b.length);
        assertEquals("Copying your IPSW file: 0.00 of 0.02 GB. Set up can start when it is done.", c.line());
        File out = new File(tmp.getRoot(), "picked.ipsw.part");
        c.run(new ByteArrayInputStream(b), out);
        assertArrayEquals(b, Files.readAllBytes(out.toPath()));
        assertEquals("Copying your IPSW file: 0.02 of 0.02 GB. Set up can start when it is done.", c.line());
    }

    @Test
    public void aLongerFileIsStoppedAtItsSize() {
        IpswCopy c = new IpswCopy();
        c.begin(3_000_000);
        File out = new File(tmp.getRoot(), "picked.ipsw.part");
        assertThrows(IOException.class, () -> c.run(new ByteArrayInputStream(new byte[9_000_000]), out));
        assertTrue("no more than the size was written", out.length() <= 3_000_000);
    }

    @Test
    public void theWordsOnceItIsIn() throws IOException {
        HostedSetupPlan p = HostedSetupPlan.parse(new String(Files.readAllBytes(new File("../setup/hosted7.json").toPath()), StandardCharsets.UTF_8));
        long rest = p.downloadBytes() - p.memberByRole(HostedIos7.ROOT_ROLE).downloadBytes();
        assertEquals("Your IPSW file is ready: Set up uses it. Only 23 MB (a kernel file) still comes from Apple.", IpswCopy.taken(rest));
    }

    @Test
    public void theFetcherKnowsAFileFromAnAddress() {
        assertTrue(new IpswFetch(new File(tmp.getRoot(), "picked.ipsw").getPath(), null).fromFile());
        assertFalse(new IpswFetch("https://updates.cdn-apple.com/x.ipsw", null).fromFile());
    }
}
