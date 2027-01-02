package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.Before;
import org.junit.Test;

/** The hosted setup's words and space per system (HostedSetupWords): iOS 27's are what they were, macOS's come from its plan and say no iOS. */
public class HostedSetupWordsTest {
    static final Pattern IOS_WORDS = Pattern.compile("\\b(iOS|iPhone|SpringBoard)\\b");
    private HostedSetupPlan mac;
    private static final HostedSystem M = HostedSystem.MACOS, I = HostedSystem.IOS27;

    @Before
    public void setUp() throws Exception {
        mac = HostedMacFixture.plan(HostedMacFixture.referenceTree());
    }

    @Test
    public void iosTablesAreTheOldOnes() {
        assertSame(PhoneSetupHosted.STEPS, HostedSetupWords.steps(I, null));
        for (String[] s : PhoneSetupHosted.STEPS) {
            assertEquals(PhoneSetupHosted.addGB(s[0]), HostedSetupWords.addGB(I, null, s[0]), 0);
        }
        Set<String> done = new HashSet<>();
        assertEquals(PhoneSetupHosted.needBytes(done::contains), HostedSetupWords.needBytes(I, null, done::contains));
        for (String[] s : PhoneSetupHosted.STEPS) {
            done.add(s[0]);
            assertEquals(PhoneSetupHosted.needBytes(done::contains), HostedSetupWords.needBytes(I, null, done::contains));
        }
        assertEquals(0, HostedSetupWords.needBytes(I, null, done::contains));
        assertEquals("iOS 27's image set is made", HostedSetupWords.title(I, true));
        assertEquals("Installing iOS 27", HostedSetupWords.title(I, false));
        assertEquals("the iOS 27 setup", HostedSetupWords.setupName(I, false));
        assertEquals("the iOS 27 update", HostedSetupWords.setupName(I, true));
        assertEquals(HostedSetupText.SECTION_NAME, HostedSetupWords.sectionName(I));
        assertTrue(HostedSetupWords.details(I, null).startsWith("iOS 27.0.1 for the hosted mode, from Apple's own servers: about 11.4 GB"));
        assertEquals("11.4 GB from Apple, about an hour. Keep the phone on its charger.", HostedSetupWords.idleInfo(I, null));
        assertEquals("iOS 27 is on: turn it off before the setup.", HostedSetupWords.isOn(I));
        assertEquals(HostedStoreSeed.setupNote(5_000_000_000L), HostedSetupWords.storeNote(I, 5_000_000_000L));
        assertEquals(HostedStoreSeed.removeText("17 GB", true, 4_000_000_000L), HostedSetupWords.removeText(I, "17 GB", true, 4_000_000_000L));
    }

    @Test
    public void macosStepsHaveTheSameIdsWithItsOwnWords() {
        String[][] t = HostedSetupWords.steps(M, mac);
        // iOS 27's steps without the kit step: macOS's helper kit is not fetched (HostedSetupPlan.Kit.fetched)
        assertEquals(PhoneSetupHosted.STEPS.length - 1, t.length);
        int k = 0;
        for (String[] s : PhoneSetupHosted.STEPS) {
            if (s[0].equals("kit")) {
                continue;
            }
            assertEquals(s[0], t[k][0]);
            assertFalse(t[k++][1].isEmpty());
        }
        assertEquals(String.format(java.util.Locale.ROOT, "macOS 27.2.1 from Apple, about %.1f GB", mac.downloadBytes() / 1e9), t[0][1]);
        assertTrue(Arrays.toString(HostedSetupWords.steps(M, null)[0]), HostedSetupWords.steps(M, null)[0][1].equals("macOS from Apple"));
    }

    @Test
    public void macosSpaceIsTheWholeSetupAtTheStart() {
        double fetch = HostedSetupWords.addGB(M, mac, "fetch");
        assertEquals(mac.downloadBytes() / 1e9, fetch, 0.01);
        // (the fixture's members are small; the real plan's are 13.7 GB: without a plan the number is the real one's)
        assertEquals(13.75, HostedSetupWords.addGB(M, null, "fetch"), 0);
        assertEquals(3.6, HostedSetupWords.addGB(M, mac, "decrypt"), 0);
        assertEquals(5.5, HostedSetupWords.addGB(M, mac, "seed"), 0);
        long start = HostedSetupWords.needBytes(M, null, s -> false);
        // about 25 GB: the download, the decrypt, the seed's scratch, the kits and the kernel, and the margin
        assertTrue("start " + start, start > 24_500_000_000L && start < 26_000_000_000L);
        // what is done is not needed again
        Set<String> done = new HashSet<>(Arrays.asList("fetch"));
        long afterFetch = HostedSetupWords.needBytes(M, null, done::contains);
        assertEquals(start - (long) (13.75 * 1e9), afterFetch, 2);
        done.addAll(Arrays.asList("decrypt", "hashes", "verify", "kit"));
        assertEquals((long) ((5.5 + 0.6 + 0.05 + 1.5) * 1e9), HostedSetupWords.needBytes(M, mac, done::contains));
        done.addAll(Arrays.asList("seed", "kernel", "manifest"));
        assertEquals(0, HostedSetupWords.needBytes(M, mac, done::contains));
        // each step of the run asks the same: the sum from it on
        assertEquals(start, HostedSetupWords.needFrom(M, null, 0));
        // iOS 27 asks for the one step that is next
        assertEquals((long) ((11.4 + 1.5) * 1e9), HostedSetupWords.needFrom(I, null, 0));
    }

    @Test
    public void aPausedDownloadDoesNotNeedItsRoomTwice() {
        // seen on the S25: 11.5 GB were in, 23.3 GB free, and Resume refused because the whole setup's 25.3 GB were asked for again
        long start = HostedSetupWords.needBytes(M, null, s -> false);
        long paused = HostedSetupWords.lessOnDisk(M, null, start, 11_500_000_000L);
        assertEquals(start - 11_500_000_000L, paused);
        assertTrue(paused < 23_300_000_000L);
        assertEquals(start, HostedSetupWords.lessOnDisk(M, null, start, 0));
        // never less than what the steps after the download need
        long after = HostedSetupWords.needBytes(M, null, "fetch"::equals);
        assertEquals(after, HostedSetupWords.lessOnDisk(M, null, start, 40_000_000_000L), 2);
        // iOS 27's: the next step's own need
        long ios = HostedSetupWords.needFrom(I, null, 0);
        assertEquals(ios - 5_000_000_000L, HostedSetupWords.lessOnDisk(I, null, ios, 5_000_000_000L));
        assertEquals(1_500_000_000L, HostedSetupWords.lessOnDisk(I, null, ios, 40_000_000_000L), 2);
    }

    @Test
    public void noRoomIsAnOwnAnswerWithTheNumbers() {
        String w = HostedSetupWords.noRoom(12_300_000_000L, 25_200_000_000L, "Set up");
        assertEquals("Not enough room: 12.3 GB free, about 25.2 GB needed. Free some space, then tap Set up.", w);
        assertTrue(OwnAnswer.is(w));
        assertTrue(OwnAnswer.is(HostedSetupWords.noSetup(M)));
        assertEquals("This build has no macOS setup yet.", HostedSetupWords.noSetup(M));
        assertTrue(OwnAnswer.is("The Mac has data on this phone, and x. Nothing was changed. To set it up again"));
        assertTrue(OwnAnswer.is("Set up has not been given the Mac's account yet: tap Set up and fill it in."));
        assertFalse(OwnAnswer.is("The phone could not look up a host"));
        assertFalse(HostedSetupWords.isOwn(null));
    }

    @Test
    public void macosWordsSayNoIosIphoneOrSpringBoard() {
        List<String> words = new ArrayList<>();
        for (String[] s : HostedSetupWords.steps(M, mac)) {
            words.add(s[1]);
        }
        for (String[] s : HostedSetupWords.steps(M, null)) {
            words.add(s[1]);
        }
        words.add(HostedSetupWords.title(M, true));
        words.add(HostedSetupWords.title(M, false));
        words.add(HostedSetupWords.setupName(M, true));
        words.add(HostedSetupWords.setupName(M, false));
        words.add(HostedSetupWords.sectionName(M));
        words.add(HostedSetupWords.details(M, mac));
        words.add(HostedSetupWords.details(M, null));
        words.add(HostedSetupWords.idleInfo(M, mac));
        words.add(HostedSetupWords.idleInfo(M, null));
        words.add(HostedSetupWords.isOn(M));
        words.add(HostedSetupWords.storeNote(M, 0));
        words.add(HostedSetupWords.storeNote(M, 9_000_000_000L));
        words.add(HostedSetupWords.removeText(M, "20 GB", false, 0));
        words.add(HostedSetupWords.removeText(M, "20 GB", true, 9_000_000_000L));
        words.add(HostedSetupWords.noRoom(1, 2, "Set up"));
        words.add(HostedSetupWords.noSetup(M));
        words.add(HostedSetupWords.installName(SetupService.HOSTEDMAC));
        words.add(SetupService.title(SetupService.HOSTEDMAC, true));
        words.add(SetupService.title(SetupService.HOSTEDMAC, false));
        words.add(HostedAccountFields.TITLE + HostedAccountFields.FULL_NAME + HostedAccountFields.ACCOUNT_NAME + HostedAccountFields.PASSWORD
                + HostedAccountFields.AGAIN + HostedAccountFields.AUTO_LOGIN + HostedAccountFields.PASSWORD_NOTE);
        words.add(HostedSetupHome.notSetUp());
        for (String w : words) {
            assertFalse("macOS's words say iOS: " + w, IOS_WORDS.matcher(w).find());
        }
        assertTrue(words.size() > 25);
        // the scan finds what it should
        assertTrue(IOS_WORDS.matcher(HostedSetupWords.details(I, null)).find());
    }

    @Test
    public void macosTitlesAndTheOthersInstallNames() {
        assertEquals("macOS's image set is made", HostedSetupWords.title(M, true));
        assertEquals("Setting up macOS", HostedSetupWords.title(M, false));
        assertEquals("the macOS setup", HostedSetupWords.setupName(M, false));
        assertEquals("the macOS update", HostedSetupWords.setupName(M, true));
        assertEquals("macOS native (experimental)", HostedSetupWords.sectionName(M));
        assertEquals("iOS 27", HostedSetupWords.installName("hosted27"));
        assertEquals("macOS", HostedSetupWords.installName("hostedmac"));
        assertEquals("iOS 26 or watchOS", HostedSetupWords.installName("a26"));
        assertEquals("iOS 16", HostedSetupWords.installName("ios16"));
        assertTrue(HostedSetupWords.details(M, mac).contains("to download"));
        assertTrue(HostedSetupWords.details(M, mac).contains("account"));
    }
}
