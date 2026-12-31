package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.List;

import org.junit.Test;

/** The guest RAM as a per-system choice: the lists, what fits, the default per phone, the stored value, the words, the command line. */
public class HostedRamTest {
    private static final long GIB = 1L << 30, MIB = 1L << 20;
    private static final long[] PHONES = {(long) (3.6 * GIB), (long) (5.5 * GIB), (long) (7.5 * GIB), (long) (10.5 * GIB), 15 * GIB};

    @Test
    public void eachSystemOffersItsOwnList() {
        assertArrayEquals(new int[] {3072, 4096, 6144}, HostedRam.choices(HostedSystem.IOS27));
        assertArrayEquals(new int[] {4096, 6144}, HostedRam.choices(HostedSystem.MACOS));
        assertArrayEquals(new int[] {2048, 3072}, HostedRam.choices(HostedSystem.IOS16));
        assertArrayEquals(new int[] {1024, 2048, 3072}, HostedRam.choices(HostedSystem.WATCHOS));
        for (HostedSystem s : HostedSystem.ALL) {
            assertTrue(s.name, HostedRam.offers(s, HostedRam.defaultMiB(s)));
        }
        assertEquals(4096, HostedRam.defaultMiB(HostedSystem.IOS27));
        assertEquals(4096, HostedRam.defaultMiB(HostedSystem.MACOS));
        assertEquals(3072, HostedRam.defaultMiB(HostedSystem.IOS16));
        assertEquals(3072, HostedRam.defaultMiB(HostedSystem.WATCHOS));
    }

    @Test
    public void androidKeepsTheS25MeasurementOrHalfTheMemory() {
        assertEquals(5000 * MIB, HostedRam.androidShareBytes(10_513 * MIB));
        assertEquals(5000 * MIB, HostedRam.androidShareBytes(15 * GIB));
        assertEquals(3 * GIB, HostedRam.androidShareBytes(6 * GIB));
        assertEquals(0, HostedRam.androidShareBytes(0));
    }

    @Test
    public void theTwelveGbPhoneStartsEverySystemAsToday() {
        long s25 = 10_513 * MIB;
        assertEquals(4096, HostedRam.defaultFor(HostedSystem.IOS27, s25));
        assertEquals(4096, HostedRam.defaultFor(HostedSystem.MACOS, s25));
        assertEquals(3072, HostedRam.defaultFor(HostedSystem.IOS16, s25));
        assertEquals(3072, HostedRam.defaultFor(HostedSystem.WATCHOS, s25));
        // and the stored value of iOS 27 that was valid keeps working there
        assertEquals(3072, HostedRam.resolve(HostedSystem.IOS27, 3072, s25));
        assertEquals(4096, HostedRam.resolve(HostedSystem.IOS27, 4096, s25));
    }

    @Test
    public void theDefaultPerPhoneSize() {
        // total (GiB):                     3.6   5.5   7.5   10.5  15
        int[][] want = {
                /* iOS 27  */ {3072, 3072, 3072, 4096, 4096},
                /* macOS   */ {4096, 4096, 4096, 4096, 4096},
                /* iOS 16  */ {2048, 2048, 3072, 3072, 3072},
                /* watchOS */ {1024, 1024, 3072, 3072, 3072}};
        HostedSystem[] systems = {HostedSystem.IOS27, HostedSystem.MACOS, HostedSystem.IOS16, HostedSystem.WATCHOS};
        for (int i = 0; i < systems.length; i++) {
            for (int j = 0; j < PHONES.length; j++) {
                assertEquals(systems[i].name + " on " + PHONES[j] / (double) GIB, want[i][j], HostedRam.defaultFor(systems[i], PHONES[j]));
            }
        }
    }

    @Test
    public void aSizeThatDoesNotFitIsNotOffered() {
        long s25 = 10_513 * MIB;
        assertTrue(HostedRam.fits(s25, 4096));
        assertFalse(HostedRam.fits(s25, 6144));
        assertTrue(HostedRam.fits(15 * GIB, 6144));
        // a smaller size always fits where a larger one does
        for (long total : PHONES) {
            for (HostedSystem s : HostedSystem.ALL) {
                int[] ch = HostedRam.choices(s);
                for (int i = 1; i < ch.length; i++) {
                    if (HostedRam.fits(total, ch[i])) {
                        assertTrue(HostedRam.fits(total, ch[i - 1]));
                    }
                }
            }
        }
        String why = HostedRam.reason(6144, 10_513 * MIB);
        assertTrue(why, why.startsWith("does not fit this phone."));
        // iOS 27's 6 GB stays open on the S25 with the warning; macOS's 6 GB is closed there with the reason
        String open = HostedRam.label(HostedSystem.IOS27, 6144, 4096, 10_513 * MIB);
        assertTrue(open, open.startsWith("6 GB: more than this phone has room for.") && open.endsWith("Android may close iOS."));
        assertTrue(HostedRam.label(HostedSystem.MACOS, 6144, 4096, 10_513 * MIB), HostedRam.label(HostedSystem.MACOS, 6144, 4096, 10_513 * MIB).startsWith("6 GB: does not fit"));
    }

    @Test
    public void whenNothingFitsTheSmallestIsUsedWithTheCaution() {
        long small = (long) (3.6 * GIB);
        for (HostedSystem s : HostedSystem.ALL) {
            assertFalse(s.name, HostedRam.fitsAny(s, small));
            assertEquals(s.name, HostedRam.choices(s)[0], HostedRam.defaultFor(s, small));
        }
        HostedGate.Facts f = new HostedGate.Facts();
        f.abi = "arm64-v8a";
        f.sdk = 37;
        f.release = "17";
        f.selftest = HostedSelftest.parse(HostedSelftestTest.S25_APP, 0, false);
        f.gpu = HostedGate.GPU_ADRENO;
        f.kernelRelease = "6.6.30-android15-8-g3a1e2b0c4d5f-abogki373145874-4k";
        f.model = "SM-S938B";
        f.totalRamBytes = small;
        HostedGate.Verdict v = HostedGate.decide(f, HostedSystem.WATCHOS);
        assertTrue(v.reasons.toString(), v.ok());
        assertNotNull(v.note);
        assertTrue(v.note, v.note.contains("It starts with 1 GB here instead of 3") && v.note.endsWith("Android may still close it."));
        assertTrue(HostedGate.decide(f, HostedSystem.MACOS).note.contains("It starts with 4 GB here, and"));
        // a phone where the smallest fits has no caution
        f.totalRamBytes = 10_513 * MIB;
        assertNull(HostedGate.decide(f, HostedSystem.WATCHOS).note);
    }

    @Test
    public void aStoredValueThatIsNotOfferedOrDoesNotFitFallsBackToTheDefault() {
        long s25 = 10_513 * MIB;
        assertEquals(3072, HostedRam.resolve(HostedSystem.IOS16, 4096, s25));
        assertEquals(3072, HostedRam.resolve(HostedSystem.WATCHOS, 4096, s25));
        assertEquals(4096, HostedRam.resolve(HostedSystem.MACOS, 3072, s25));
        assertEquals(4096, HostedRam.resolve(HostedSystem.IOS27, 5000, s25));
        assertEquals(4096, HostedRam.resolve(HostedSystem.IOS27, 0, s25));
        // iOS 27's 6144 does not fit this phone but stays open with the warning (it was a choice before the fit rule)
        assertEquals(6144, HostedRam.resolve(HostedSystem.IOS27, 6144, s25));
        assertTrue(HostedRam.selectable(HostedSystem.IOS27, 6144, s25));
        assertEquals(4096, HostedRam.defaultFor(HostedSystem.IOS27, s25));
        // macOS's 6144 came with the rule: closed where it does not fit
        assertFalse(HostedRam.selectable(HostedSystem.MACOS, 6144, s25));
        assertEquals(4096, HostedRam.resolve(HostedSystem.MACOS, 6144, s25));
        assertFalse(HostedRam.selectable(HostedSystem.IOS16, 6144, 15 * GIB));
        assertEquals(6144, HostedRam.resolve(HostedSystem.IOS27, 6144, 15 * GIB));
        assertEquals(1024, HostedRam.resolve(HostedSystem.WATCHOS, 1024, s25));
    }

    @Test
    public void aSizeThatWasLeftCanBeTakenAgain() {
        // issue 1577: a Pixel 8 and a OnePlus 7 Pro, where not even iOS 27's 3 GB fits by the rule; 6 GB is open there
        for (long mem : new long[] {7669 * MIB, 7463 * MIB}) {
            assertFalse(HostedRam.fits(mem, 3072));
            assertEquals(3072, HostedRam.defaultFor(HostedSystem.IOS27, mem));
            for (int mib : HostedRam.choices(HostedSystem.IOS27)) {
                assertTrue(mem + " " + mib, HostedRam.selectable(HostedSystem.IOS27, mib, mem));
                assertEquals(mib, HostedRam.resolve(HostedSystem.IOS27, mib, mem));
            }
            assertEquals("3 GB (default for this phone, not tried on a phone yet)", HostedRam.label(HostedSystem.IOS27, 3072, 3072, mem));
            assertTrue(HostedRam.label(HostedSystem.IOS27, 4096, 3072, mem).startsWith("4 GB: more than this phone has room for."));
        }
        // whatever the phone and the system: what it starts with can always be picked, and so can everything under a size that can
        for (long total : PHONES) {
            for (HostedSystem s : HostedSystem.EVERY) {
                assertTrue(s.name + " on " + total, HostedRam.selectable(s, HostedRam.defaultFor(s, total), total));
                int[] ch = HostedRam.choices(s);
                for (int i = 1; i < ch.length; i++) {
                    if (HostedRam.selectable(s, ch[i], total)) {
                        assertTrue(s.name + " " + ch[i - 1] + " on " + total, HostedRam.selectable(s, ch[i - 1], total));
                    }
                }
            }
        }
    }

    @Test
    public void onlySizesThatRanOnAPhoneAreNotMarked() {
        assertTrue(HostedRam.triedOnPhone(HostedSystem.IOS27, 4096));
        assertTrue(HostedRam.triedOnPhone(HostedSystem.MACOS, 4096));
        assertTrue(HostedRam.triedOnPhone(HostedSystem.IOS16, 3072));
        assertTrue(HostedRam.triedOnPhone(HostedSystem.WATCHOS, 3072));
        assertTrue(HostedRam.triedOnPhone(HostedSystem.VISIONOS, 4096));
        assertTrue(HostedRam.triedOnPhone(HostedSystem.VISIONOS, 6144));
        for (HostedSystem s : HostedSystem.EVERY) {
            for (int mib : HostedRam.choices(s)) {
                String l = HostedRam.label(s, mib, HostedRam.defaultMiB(s), 15 * GIB);
                assertEquals(s.name + " " + mib + ": " + l, !HostedRam.triedOnPhone(s, mib), l.contains("not tried on a phone yet"));
            }
        }
        assertEquals("4 GB (default for this phone)", HostedRam.label(HostedSystem.IOS27, 4096, 4096, 15 * GIB));
        assertEquals("3 GB (leaves Android more, not tried on a phone yet)", HostedRam.label(HostedSystem.IOS27, 3072, 4096, 15 * GIB));
        assertEquals("6 GB (Android may close macOS, not tried on a phone yet)", HostedRam.label(HostedSystem.MACOS, 6144, 4096, 15 * GIB));
    }

    @Test
    public void theMenuLineNamesTheSystemAndTheSize() {
        assertEquals("iOS 27's memory: 4 GB…", HostedRam.menu(HostedSystem.IOS27, 4096));
        assertEquals("macOS's memory: 6 GB…", HostedRam.menu(HostedSystem.MACOS, 6144));
        assertEquals("iOS 16's memory: 2 GB…", HostedRam.menu(HostedSystem.IOS16, 2048));
        assertEquals("watchOS's memory: 1 GB…", HostedRam.menu(HostedSystem.WATCHOS, 1024));
        // a size the system does not offer shows its default
        assertEquals("watchOS's memory: 3 GB…", HostedRam.menu(HostedSystem.WATCHOS, 4096));
    }

    @Test
    public void theCommandLineCarriesEachSystemsSize() {
        File i = new File("/i"), d = new File("/d"), s = new File("/s");
        assertEquals("2048M", ramArg(HostedRun.command(HostedSystem.IOS16, "/e", i, d, s, 2048, null)));
        assertEquals("3072M", ramArg(HostedRun.command(HostedSystem.IOS16, "/e", i, d, s, 3072, null)));
        assertEquals("1024M", ramArg(HostedRun.command(HostedSystem.WATCHOS, "/e", i, d, s, 1024, null)));
        assertEquals("2048M", ramArg(HostedRun.command(HostedSystem.WATCHOS, "/e", i, d, s, 2048, null)));
        // a size the system does not offer becomes its default
        assertEquals("3072M", ramArg(HostedRun.command(HostedSystem.WATCHOS, "/e", i, d, s, 4096, null)));
        assertEquals("6144M", ramArg(HostedRun.command(HostedSystem.MACOS, "/e", i, d, s, 6144, null)));
        assertEquals("4096M", ramArg(HostedRun.macCommand("/e", i, d, s, 4096, null, null)));
        assertEquals("6144M", ramArg(HostedRun.macCommand("/e", i, d, s, 6144, null, null)));
        for (int mib : HostedRam.choices(HostedSystem.IOS27)) {
            assertEquals(mib + "M", ramArg(HostedRun.command("/e", i, d, s, mib, null)));
        }
    }

    @Test
    public void theMemorySheetOffersLessForEverySystemAboveItsSmallest() {
        assertEquals("\nOr give macOS less: 4 GB in its card's menu (macOS's memory).", MemoryBeforeStart.advice("macOS", 0, 6144));
        assertEquals("", MemoryBeforeStart.advice("macOS", 0, 4096));
        assertEquals("\nOr give iOS 16 less: 2 GB in its card's menu (iOS 16's memory).", MemoryBeforeStart.advice("iOS 16", 0, 3072));
        assertEquals("\nOr give watchOS less: 1 GB in its card's menu (watchOS's memory).", MemoryBeforeStart.advice("watchOS", 0, 2048));
        assertEquals("", MemoryBeforeStart.advice("watchOS", 0, 1024));
    }

    private static String ramArg(List<String> a) {
        int at = a.indexOf("--ram");
        assertTrue(a.toString(), at >= 0);
        return a.get(at + 1);
    }
}
