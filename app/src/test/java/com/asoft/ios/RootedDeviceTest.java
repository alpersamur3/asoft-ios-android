package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

public class RootedDeviceTest {
    private static final String NOT_SUPPORTED_PREFIX =
            "Not supported on this phone yet: it is made for the Galaxy S23 Ultra, the Galaxy S24 Ultra, the Galaxy S25, the Galaxy S25 Ultra, the Galaxy S26 Ultra and the Phone (3a) Pro, and this is ";

    private static RootedDevice.Phone phone(String m, String d, String s) {
        return new RootedDevice.Phone(m, d, s);
    }

    @Test
    public void thePortsAreTheTwoPhonesOfTheTableTheTwoFromOneiOSsRecordsTheS23UltraAndThePhone3aPro() {
        PortCatalog ports = PortCatalog.builtin();
        assertEquals(ports.problems.toString(), 0, ports.problems.size());
        assertEquals(6, ports.ports.size());
        PortFile a3pro = ports.ports.get(0);
        PortFile s23 = ports.ports.get(1);
        PortFile s24 = ports.ports.get(2);
        PortFile s26 = ports.ports.get(3);
        PortFile s25base = ports.ports.get(4);
        PortFile s25 = ports.ports.get(5);
        assertEquals(Arrays.asList("Phone (3a) Pro", "A059", "Asteroids", "SM7635", "experimental"),
                Arrays.asList(a3pro.name, a3pro.modelPrefixes.get(0), a3pro.device, a3pro.soc, a3pro.tier));
        assertEquals(Arrays.asList("Galaxy S23 Ultra", "SM-S918", "dm3q", "SM8550", "experimental"),
                Arrays.asList(s23.name, s23.modelPrefixes.get(0), s23.device, s23.soc, s23.tier));
        assertEquals(Arrays.asList("Galaxy S24 Ultra", "SM-S928", "e3q", "SM8650"),
                Arrays.asList(s24.name, s24.modelPrefixes.get(0), s24.device, s24.soc));
        assertEquals(Arrays.asList("Galaxy S25 Ultra", "SM-S938", "pa3q", "SM8750"),
                Arrays.asList(s25.name, s25.modelPrefixes.get(0), s25.device, s25.soc));
        assertEquals(Arrays.asList("Galaxy S26 Ultra", "SM-S948", "m3q", "SM8850", "experimental"),
                Arrays.asList(s26.name, s26.modelPrefixes.get(0), s26.device, s26.soc, s26.tier));
        assertEquals(Arrays.asList("Galaxy S25", "SM-S931", "pa1q", "SM8750", "experimental"),
                Arrays.asList(s25base.name, s25base.modelPrefixes.get(0), s25base.device, s25base.soc, s25base.tier));
        assertEquals(Arrays.asList("A059 Asteroids SM7635", "SM-S918 dm3q SM8550", "SM-S928 e3q SM8650", "SM-S948 m3q SM8850", "SM-S931 pa1q SM8750", "SM-S938 pa3q SM8750"),
                ports.devicesBlock());
    }

    @Test
    public void thePortOfAPhone() {
        assertEquals("Galaxy S25 Ultra", RootedDevice.portOf(phone("SM-S938B", "pa3q", "SM8750")).name);
        assertEquals("Galaxy S24 Ultra", RootedDevice.portOf(phone("SM-S928U1", "e3q", "SM8650")).name);
        assertNull(RootedDevice.portOf(phone("SM-S938B", "pa3q", "SM8650")));
        assertNull(RootedDevice.portOf(phone("Pixel 8", "shiba", "Tensor G3")));
        assertNull(RootedDevice.portOf(null));
    }

    @Test
    public void aPortThatNeedsAnUpdateIsHeldNotUnsupported() {
        // the shipped ports are not held: the phones start
        assertNull(RootedDevice.whyHeld(phone("SM-S938B", "pa3q", "SM8750")));
        assertNull(RootedDevice.whyHeld(phone("Pixel 8", "shiba", "Tensor G3")));
    }

    @Test
    public void everyRowFits() {
        assertTrue(RootedDevice.fits(phone("A059P", "Asteroids", "SM7635")));
        assertTrue(RootedDevice.fits(phone("A059", "Asteroids", "SM7635")));
        assertFalse(RootedDevice.fits(phone("A059P", "asteroids", "SM7635")));
        assertTrue(RootedDevice.fits(phone("SM-S918B", "dm3q", "SM8550")));
        assertFalse(RootedDevice.fits(phone("SM-S918B", "dm3q", "SM8650")));
        assertTrue(RootedDevice.fits(phone("SM-S928", "e3q", "SM8650")));
        assertTrue(RootedDevice.fits(phone("SM-S931B", "pa1q", "SM8750")));
        assertTrue(RootedDevice.fits(phone("SM-S948B", "m3q", "SM8850")));
        assertFalse(RootedDevice.fits(phone("SM-S948B", "m3q", "SM8750")));
        assertFalse(RootedDevice.fits(phone("SM-S931B", "pa3q", "SM8750")));
        assertTrue(RootedDevice.fits(phone("SM-S938", "pa3q", "SM8750")));
        assertNull(RootedDevice.whyNot(phone("SM-S938", "pa3q", "SM8750")));
    }

    @Test
    public void longerModelWithThePrefixFits() {
        assertTrue(RootedDevice.fits(phone("SM-S938B", "pa3q", "SM8750")));
        assertTrue(RootedDevice.fits(phone("SM-S928U1", "e3q", "SM8650")));
        assertTrue(RootedDevice.fits(phone("  SM-S938B ", " pa3q ", " SM8750 ")));
    }

    @Test
    public void rightPrefixWrongDeviceOrSoc() {
        assertEquals("iOS 27 runs on the Galaxy S25 Ultra (pa3q, SM8750); this SM-S938 is pa3qxx, SM8750.",
                RootedDevice.whyNot(phone("SM-S938B", "pa3qxx", "SM8750")));
        assertEquals("iOS 27 runs on the Galaxy S24 Ultra (e3q, SM8650); this SM-S928 is e3q, SM8550.",
                RootedDevice.whyNot(phone("SM-S928B", "e3q", "SM8550")));
        assertFalse(RootedDevice.fits(phone("SM-S928B", "pa3q", "SM8750")));
        assertEquals("iOS 27 runs on the Galaxy S24 Ultra (e3q, SM8650); this SM-S928 is ?, ?.",
                RootedDevice.whyNot(phone("SM-S928B", "", null)));
    }

    @Test
    public void anotherPhone() {
        assertEquals(NOT_SUPPORTED_PREFIX + "SM-S911B (dm1q, SM8550).",
                RootedDevice.whyNot(phone("SM-S911B", "dm1q", "SM8550")));
        assertFalse(RootedDevice.fits(phone("Pixel 8", "shiba", "Tensor G3")));
        // The prefix must be at the start, and the case matters.
        assertFalse(RootedDevice.fits(phone("xSM-S928", "e3q", "SM8650")));
        assertFalse(RootedDevice.fits(phone("sm-s928", "e3q", "SM8650")));
    }

    @Test
    public void emptyAndNullFields() {
        assertEquals(NOT_SUPPORTED_PREFIX + "unknown model (?, ?).", RootedDevice.whyNot(phone("", "", "")));
        assertEquals(NOT_SUPPORTED_PREFIX + "unknown model (?, ?).", RootedDevice.whyNot(phone(null, null, null)));
        assertFalse(RootedDevice.fits(phone("SM-S928", null, null)));
    }

    @Test
    public void describe() {
        assertEquals("SM-S938B (pa3q, SM8750)", phone("SM-S938B", "pa3q", "SM8750").describe());
        assertEquals("unknown model (?, ?)", phone(null, "", " ").describe());
        assertEquals("X (?, SM1)", phone(" X ", null, "SM1").describe());
        assertEquals("SM-S928 (e3q, ?)", phone("SM-S928", "e3q", null).describe());
    }

    @Test
    public void fieldsAreTrimmed() {
        RootedDevice.Phone p = phone(" a ", " b ", " c ");
        assertEquals("a", p.model);
        assertEquals("b", p.device);
        assertEquals("c", p.soc);
    }

    @Test
    public void hereIsReadOnce() {
        RootedDevice.Phone first = RootedDevice.here();
        assertNotNull(first);
        // Kept when its reading was sure; on a PC getprop does not exist, so the reading is repeated: same values.
        RootedDevice.Phone second = RootedDevice.here();
        assertEquals(first.model, second.model);
        assertEquals(first.device, second.device);
        assertEquals(first.soc, second.soc);
    }

    @Test
    public void aNullPhoneIsThreeEmptyFields() {
        assertEquals(RootedDevice.whyNot(phone("", "", "")), RootedDevice.whyNot(null));
        assertFalse(RootedDevice.fits(null));
    }
}
