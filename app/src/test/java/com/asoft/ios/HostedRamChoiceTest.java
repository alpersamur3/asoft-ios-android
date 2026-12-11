package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.List;

import org.junit.Test;

/** iOS 27's memory in the card's menu: the menu line, each choice's label, and that every choice reaches xnuhost's --ram. */
public class HostedRamChoiceTest {
    @Test
    public void theMenuLineNamesTheSizeInGigabytes() {
        assertEquals("iOS 27's memory: 4 GB…", HostedPrefs.ramMenu(4096));
        assertEquals("iOS 27's memory: 3 GB…", HostedPrefs.ramMenu(3072));
        assertEquals("iOS 27's memory: 6 GB…", HostedPrefs.ramMenu(6144));
    }

    @Test
    public void aSizeThatIsNotOfferedShowsTheFormatsDefault() {
        assertEquals("iOS 27's memory: 4 GB…", HostedPrefs.ramMenu(5000));
    }

    @Test
    public void eachChoiceSaysHowItStandsToThisPhonesDefault() {
        assertEquals("3 GB (leaves Android more)", HostedPrefs.ramLabel(3072, 4096));
        assertEquals("4 GB (default for this phone)", HostedPrefs.ramLabel(4096, 4096));
        assertEquals("6 GB (Android may close iOS)", HostedPrefs.ramLabel(6144, 4096));
        // a phone under the gate's floor starts with 3 GB: then 4 GB is the one that may get iOS closed
        assertEquals("3 GB (default for this phone)", HostedPrefs.ramLabel(3072, 3072));
        assertEquals("4 GB (Android may close iOS)", HostedPrefs.ramLabel(4096, 3072));
    }

    @Test
    public void theChoicesAreTheThreeSizes() {
        assertArrayEquals(new int[] {3072, 4096, 6144}, HostedPrefs.RAM_CHOICES_MIB);
    }

    @Test
    public void everyChoiceReachesTheCommandLineAsChosen() {
        for (int mib : HostedPrefs.RAM_CHOICES_MIB) {
            assertEquals(mib, HostedPrefs.clampRam(mib));
            List<String> a = HostedRun.command("/e", new File("/i"), new File("/d"), new File("/s"), mib, null);
            int at = a.indexOf("--ram");
            assertTrue(a.toString(), at >= 0);
            assertEquals(mib + "M", a.get(at + 1));
        }
    }
}
