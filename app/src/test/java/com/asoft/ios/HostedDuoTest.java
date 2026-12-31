package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.pm.ActivityInfo;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The iPhone Duo's own slot beside iOS 27, its start modes and its two messages. */
public class HostedDuoTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void nothingOfTheDuoIsIos27sAndTheOtherWayRound() {
        HostedSystem d = HostedSystem.DUO, i = HostedSystem.IOS27;
        assertEquals("hostedduo", d.id);
        assertEquals("iPhone Duo", d.name);
        for (HostedSystem s : HostedSystem.EVERY) {
            if (s != d) {
                assertNotEquals(s.id, d.id);
                assertFalse(s.id.startsWith(d.id) || d.id.startsWith(s.id));
                assertNotEquals(s.name, d.name);
                assertNotEquals(s.prefs, d.prefs);
                assertNotEquals(HostedCrash.osOf(s), HostedCrash.osOf(d));
                assertNotEquals(LogsFilter.of(s), LogsFilter.of(d));
            }
            assertEquals(s, HostedSystem.of(s.id));
        }
        assertFalse(d.ios27() || d.own() || d.mac() || d.watch() || d.ios16());
        assertTrue(d.duo() && d.full() && d.guest());
        assertTrue(i.ios27() && i.full() && !i.duo() && !i.guest());
        assertTrue("it has a setup", Arrays.asList(HostedSystem.ALL).contains(d));
    }

    @Test
    public void theStartReadsTheDuosFolderOnly() throws IOException {
        File root = tmp.newFolder("files", "hostedduo"), cfg = new File(root, "cfg");
        assertTrue(cfg.mkdirs());
        for (String f : new String[] {"duo.conf", "cache-x1.dpcm", "identity.adt", "cache.x1islands"}) {
            assertTrue(new File(cfg, f).createNewFile());
        }
        List<String> cmd = new ArrayList<>(Arrays.asList("/lib/libxnuhost.so", "--session-abi", "1", "--mode", "overlay", "--ram", "4096"));
        HostedDuo.configure(cmd, root, Collections.emptyList());
        assertEquals(Arrays.asList("/lib/libxnuhost.so", "--session-abi", "1", "--mode", "overlay", "--config", new File(cfg, "duo.conf").getPath(), "--ram", "4096",
                "--set", "depac-map=" + new File(cfg, "cache-x1.dpcm").getPath(), "--set", "identity=" + new File(cfg, "identity.adt").getPath(),
                "--set", "x1-table=" + new File(cfg, "cache.x1islands").getPath()), cmd);
        // Turn off, and a leftover engine, are found by the command line's head
        assertTrue(HostedRun.ownCmdline(String.join("\0", cmd)));
        for (String a : cmd) {
            assertFalse(a, a.contains("hosted27"));
        }
        // a dev build's own --config is left alone
        List<String> dev = new ArrayList<>(Arrays.asList("/engine", "--ram", "4096"));
        HostedDuo.configure(dev, root, Arrays.asList("--config", "/x/duo.conf"));
        assertEquals(Arrays.asList("/engine", "--ram", "4096"), dev);
        // and a set without one gets nothing
        HostedDuo.configure(dev, tmp.newFolder("empty"), Collections.emptyList());
        assertEquals(3, dev.size());
    }

    @Test
    public void theCameraServicesRoomReachesTheKernel() {
        List<String> cmd = HostedRun.command("/lib/libxnuhost.so", new File("i"), new File("d"), new File("s"), 4096,
                Collections.emptyList(), "", HostedDuo.KERNEL_WORDS);
        assertTrue(String.join(" ", cmd), String.join(" ", cmd).contains(" asoft-x1=1 asoft-memlimit=cameracaptured:400"));
    }

    @Test
    public void whatCannotStartSaysWhy() {
        assertNull(HostedDuo.refusal(true, false));
        assertTrue(HostedDuo.refusal(false, false).contains("cfg/duo.conf"));
        assertTrue(HostedDuo.refusal(true, true).contains("pointer authentication"));
    }

    @Test
    public void startModes() {
        assertEquals(DuoMode.Way.BAR, DuoMode.way(null, false));
        assertEquals(DuoMode.Way.HINGE, DuoMode.way(null, true));
        assertEquals(DuoMode.Way.BAR, DuoMode.way("BAR", true));
        assertEquals(DuoMode.Way.ONE, DuoMode.way("ONE", true));
        assertEquals("no hinge here", DuoMode.Way.BAR, DuoMode.way("HINGE", false));
        assertEquals(DuoMode.Way.BAR, DuoMode.way("what", false));
        assertEquals(DuoMode.Screen.COVER_UPRIGHT, DuoMode.screen(null));
        assertEquals(DuoMode.Screen.INNER_SIDEWAYS, DuoMode.screen("INNER_SIDEWAYS"));
        DuoMode bar = new DuoMode(DuoMode.Way.BAR, DuoMode.Screen.INNER_UPRIGHT), one = new DuoMode(DuoMode.Way.ONE, DuoMode.Screen.INNER_UPRIGHT),
                side = new DuoMode(DuoMode.Way.ONE, DuoMode.Screen.COVER_SIDEWAYS);
        assertTrue(bar.drawn());
        assertFalse(one.drawn());
        assertEquals("the hinge is where it was left", 110f, bar.startAngle(110f), 0f);
        assertEquals(180f, one.startAngle(20f), 0f);
        assertEquals(0f, side.startAngle(110f), 0f);
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, bar.orientation());
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, one.orientation());
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, side.orientation());
    }

    @Test
    public void onlyTheInnerPanelsFrameIsTurned() {
        assertEquals(0, DuoMode.turn(1398, 2034, 3));
        assertEquals(3, DuoMode.turn(2007, 2853, 3));
        assertEquals(1, DuoMode.turn(2007, 2853, 1));
        assertEquals("already as it is seen", 0, DuoMode.turn(2853, 2007, 3));
        assertEquals(1, DuoMode.innerTurn(""));
        assertEquals(1, DuoMode.innerTurn("1\n"));
        assertEquals(3, DuoMode.innerTurn("3"));
        assertEquals("anything else: the usual one", 1, DuoMode.innerTurn("7"));
    }

    @Test
    public void theMessagesBytes() {
        assertArrayEquals(new byte[] {'X', 'H', 'F', '1', 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}, DuoLink.fold(0));
        assertArrayEquals(new byte[] {'X', 'H', 'F', '1', 1, 0, 0, 0, 0x50, 0x46, 0, 0, 0, 0, 0, 0}, DuoLink.fold(18000));
        assertArrayEquals(DuoLink.fold(18000), DuoLink.fold(20000));
        assertArrayEquals(DuoLink.fold(0), DuoLink.fold(-5));
        byte[] m = {'X', 'H', 'D', '1', 1, 0, 0, 0, (byte) 0xd7, 7, 0, 0, 0x25, 0xb, 0, 0};
        DuoLink.Panel p = DuoLink.panel(m, 16);
        assertNotNull(p);
        assertEquals(DuoGeometry.INNER, p.panel);
        assertEquals(2007, p.width);
        assertEquals(2853, p.height);
        assertNull(DuoLink.panel(m, 15));
        m[4] = 2;
        assertNull(DuoLink.panel(m, 16));
        m[4] = 0;
        m[3] = '2';
        assertNull(DuoLink.panel(m, 16));
    }
}
