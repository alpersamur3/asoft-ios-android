package com.asoft.ios;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** MemoryBeforeStart's advice under the numbers: the swap a restart empties, and iOS 27's smaller memory. */
public class MemoryAdviceTest {
    // the Nothing Phone (3a) Pro's /proc/meminfo, 2026-12-11, with iOS 27 not running
    private static final String MEMINFO = "MemTotal:       11680596 kB\nMemFree:          372264 kB\nMemAvailable:    4670872 kB\n"
            + "SwapCached:        41236 kB\nSwapTotal:       9437180 kB\nSwapFree:        5798840 kB\n";

    @Test
    public void swapInUseIsTotalLessFree() {
        assertEquals((9437180L - 5798840L) * 1024, MemoryBeforeStart.swapUsed(MEMINFO));
    }

    @Test
    public void aMissingOrBrokenFieldReadsAsNone() {
        assertEquals(0, MemoryBeforeStart.swapUsed("MemTotal: 1 kB\nSwapTotal: 100 kB\n"));
        assertEquals(0, MemoryBeforeStart.swapUsed("SwapTotal: x kB\nSwapFree: 1 kB\n"));
        assertEquals(0, MemoryBeforeStart.swapUsed("SwapTotal: 1 kB\nSwapFree: 2 kB\n"));
        assertEquals(0, MemoryBeforeStart.swapUsed(""));
        assertEquals(0, MemoryBeforeStart.swapUsed(null));
    }

    @Test
    public void bigSwapAndIos27At4GbGetBothLines() {
        assertEquals("\nAndroid holds 3.7 GB of other apps in swap; restarting the phone empties it."
                + "\nOr give iOS 27 less: 3 GB in its card's menu (iOS 27's memory).",
                MemoryBeforeStart.advice("iOS 27", MemoryBeforeStart.swapUsed(MEMINFO), 4096));
    }

    @Test
    public void littleSwapOrAnotherSystemOrIos27At3GbSayLess() {
        assertEquals("", MemoryBeforeStart.advice("iOS 27", 1_000_000_000L, 3072));
        assertEquals("", MemoryBeforeStart.advice("iOS 26", 0, 4096));
        assertEquals("\nOr give iOS 27 less: 3 GB in its card's menu (iOS 27's memory).",
                MemoryBeforeStart.advice("iOS 27", MemoryBeforeStart.SWAP_NOTE_BYTES - 1, 6144));
        assertEquals("\nAndroid holds 1.5 GB of other apps in swap; restarting the phone empties it.",
                MemoryBeforeStart.advice("the iOS 16 setup", MemoryBeforeStart.SWAP_NOTE_BYTES, 0));
    }
}
