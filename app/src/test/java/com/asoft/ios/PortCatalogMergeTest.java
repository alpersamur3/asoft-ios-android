package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.Test;

/**
 * The ports of the build and the ones read from GitHub (ports/bundle.json): which one a phone gets, what a fetched port may
 * not do, and that the schema is always the build's own.
 */
public class PortCatalogMergeTest {
    private static final String S24 = "device/samsung/e3q/port.toml";
    private static final String S25 = "device/samsung/pa3q/port.toml";
    private static final String NEW = "device/xiaomi/xuanyuan/port.toml";
    private static final String VENDOR = "vendor/samsung-oneui/rom.toml";
    private static final long AT = 1_800_000_000_000L;

    @After
    public void forget() {
        PortCatalog.useFetched(null, 0);
    }

    private static RootedDevice.Phone phone(String m, String d, String s) {
        return new RootedDevice.Phone(m, d, s);
    }

    private static Map<String, String> one(String path, String text) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(path, text);
        return m;
    }

    /** A port of another maker, made from the S24's file (which has no reviewed word). */
    private static String xiaomi() throws IOException {
        return PortFiles.text(S24).replace("Galaxy S24 Ultra", "Xiaomi 15 Ultra").replace("e3q", "xuanyuan").replace("SM8650", "SM8750")
                .replace("SM-S928", "25010PN30");
    }

    private static PortCatalog merged(Map<String, String> fetched) throws IOException {
        return PortCatalog.merged(PortFiles.schema(), PortFiles.all(), fetched, AT);
    }

    private static List<String> paths(PortCatalog c) {
        List<String> out = new java.util.ArrayList<>();
        for (PortFile p : c.ports) {
            out.add(p.path);
        }
        return out;
    }

    private static boolean named(PortCatalog c, String word) {
        for (String p : c.problems) {
            if (p.contains(word)) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void nothingFetchedIsTheBuildsOwnCatalog() throws IOException {
        PortCatalog own = PortCatalog.of(PortFiles.schema(), PortFiles.all());
        for (Map<String, String> none : Arrays.asList((Map<String, String>) null, new LinkedHashMap<String, String>())) {
            PortCatalog c = merged(none);
            assertEquals(paths(own), paths(c));
            assertEquals(own.problems, c.problems);
        }
        assertEquals("a bundle that was never dated is no bundle", paths(own), paths(PortCatalog.merged(PortFiles.schema(), PortFiles.all(),
                one(NEW, xiaomi()), 0)));
    }

    @Test
    public void theS23CanReachAnExistingAppThroughTheBundle() throws IOException {
        String path = "device/samsung/dm1q/port.toml";
        Map<String, String> oldBuild = new LinkedHashMap<>(PortFiles.all());
        oldBuild.remove(path);
        PortBundle.Parsed bundle = PortBundle.parse(PortFiles.text("bundle.json"));
        PortCatalog c = PortCatalog.merged(PortFiles.schema(), oldBuild, bundle.files, AT);
        // Existing ports with reviewed thermal limits are refused from the network and keep their build's copy.
        assertFalse(c.problems.toString(), named(c, "GitHub: " + path + ":"));
        PortFile s23 = c.find(phone("SM-S911B", "dm1q", "SM8550"));
        assertNotNull(s23);
        assertTrue(s23.fromGithub());
        assertEquals("", s23.conf.get("back.zygote_extra"));
        assertTrue("the hold must reach an existing app too", PortFlags.of(s23, 34).blocked());
        assertEquals(2, s23.revision);
        assertFalse(c.find(phone("SM-S918B", "dm3q", "SM8550")).fromGithub());
    }

    @Test
    public void aFetchedPortForAPhoneTheBuildHasNoPortForIsUsed() throws IOException {
        PortCatalog c = merged(one(NEW, xiaomi()));
        assertEquals(c.problems.toString(), 0, c.problems.size());
        assertEquals(Arrays.asList("device/samsung/dm1q/port.toml", "device/samsung/dm3q/port.toml", S24, "device/samsung/m3q/port.toml", "device/samsung/pa1q/port.toml", S25, NEW), paths(c));
        PortFile p = c.find(phone("25010PN30G", "xuanyuan", "SM8750"));
        assertNotNull(p);
        assertTrue(p.fromGithub());
        assertEquals(AT, p.fetchedAt);
        assertEquals("a file without the key is revision 1", 1, p.revision);
        // the build's own ports are untouched, and say they came with the app
        PortFile own = c.find(phone("SM-S938B", "pa3q", "SM8750"));
        assertFalse(own.fromGithub());
        assertEquals(0, own.fetchedAt);
        assertEquals(PortFiles.goldenS25(), own.conf.text());
    }

    @Test
    public void aFetchedPortOfAFolderTheBuildHasWinsOnlyWithAHigherRevision() throws IOException {
        String text = PortFiles.text(S24).replace("tier       = \"partial\"", "tier       = \"works\"");
        PortCatalog same = merged(one(S24, text));
        assertFalse("revision 1 against revision 1: the build's own stays", same.find(phone("SM-S928B", "e3q", "SM8650")).fromGithub());
        assertEquals("partial", same.find(phone("SM-S928B", "e3q", "SM8650")).tier);
        assertEquals(same.problems.toString(), 0, same.problems.size());

        String higher = text.replace("format     = 1\n", "format     = 1\nrevision   = 2\n");
        PortCatalog up = merged(one(S24, higher));
        PortFile p = up.find(phone("SM-S928B", "e3q", "SM8650"));
        assertTrue(p.fromGithub());
        assertEquals(2, p.revision);
        assertEquals("works", p.tier);
        assertEquals("the folder is still there once", 6, up.ports.size());

        // the build's port at revision 3 beats a fetched revision 2, and the same number does not replace it
        Map<String, String> files = new LinkedHashMap<>(PortFiles.all());
        files.put(S24, PortFiles.text(S24).replace("format     = 1\n", "format     = 1\nrevision   = 3\n"));
        PortCatalog lower = PortCatalog.merged(PortFiles.schema(), files, one(S24, higher), AT);
        assertFalse(lower.find(phone("SM-S928B", "e3q", "SM8650")).fromGithub());
        assertEquals(3, lower.find(phone("SM-S928B", "e3q", "SM8650")).revision);
        PortCatalog equal = PortCatalog.merged(PortFiles.schema(), files, one(S24, higher.replace("revision   = 2", "revision   = 3")), AT);
        assertFalse(equal.find(phone("SM-S928B", "e3q", "SM8650")).fromGithub());
    }

    @Test
    public void aFetchedPortWithTheThermalReviewIsRefused() throws IOException {
        // the S25's own port carries reviewed = ["thermal"]: from the network it needs a build that carries it
        String s25 = PortFiles.text(S25).replace("format     = 1\n", "format     = 1\nrevision   = 9\n");
        PortCatalog c = merged(one(S25, s25));
        assertFalse(c.find(phone("SM-S938B", "pa3q", "SM8750")).fromGithub());
        assertEquals(1, c.find(phone("SM-S938B", "pa3q", "SM8750")).revision);
        assertTrue(c.problems.toString(), named(c, "GitHub: " + S25 + ": it carries reviewed"));
        assertTrue(c.problems.toString(), named(c, "needs a version of the app that carries it"));
        // and for a phone with no port of the build's, the person is told why
        String newThermal = xiaomi().replace("uses       = [", "reviewed   = [\"thermal\"]\nuses       = [");
        PortCatalog n = merged(one(NEW, newThermal));
        assertNull(n.find(phone("25010PN30G", "xuanyuan", "SM8750")));
        assertEquals(PortCatalog.NEEDS_A_BUILD, n.refusalFor(phone("25010PN30G", "xuanyuan", "SM8750")));
        assertEquals("A port for this phone is on GitHub, but it needs a version of the app that carries it.", PortCatalog.NEEDS_A_BUILD);
    }

    @Test
    public void aLooserHeatStepIsRefusedFromTheNetworkEvenWithoutTheReviewWord() throws IOException {
        String looser = xiaomi() + "\n[thermal]\nskin = [430, 450, 470, 500, 540]\n";
        PortCatalog c = merged(one(NEW, looser));
        assertNull(c.find(phone("25010PN30G", "xuanyuan", "SM8750")));
        assertTrue(c.problems.toString(), named(c, "looser than the default"));
    }

    @Test
    public void aFormatTheBuildDoesNotReadSaysToUpdateTheApp() throws IOException {
        String future = xiaomi().replace("format     = 1", "format     = 3");
        PortCatalog c = merged(one(NEW, future));
        assertNull(c.find(phone("25010PN30G", "xuanyuan", "SM8750")));
        assertEquals(PortCatalog.UPDATE_THE_APP, c.refusalFor(phone("25010PN30G", "xuanyuan", "SM8750")));
        assertNull(c.refusalFor(phone("SM-S938B", "pa3q", "SM8750")));
        assertNull(c.refusalFor(null));
        assertTrue(named(c, "the app needs an update"));
        assertEquals(6, c.ports.size());
    }

    @Test
    public void aPortOfFormat2IsReadWithItsZoneAndOneOfFormat1MayNotHaveTheKey() throws IOException {
        String two = xiaomi().replace("format     = 1", "format     = 2") + "\n[thermal]\nzone_skin = [\"quiet_therm\"]\n";
        PortCatalog c = merged(one(NEW, two));
        PortFile p = c.find(phone("25010PN30G", "xuanyuan", "SM8750"));
        assertNotNull(c.problems.toString(), p);
        assertEquals("2", p.conf.get("port.format"));
        assertEquals("quiet_therm", p.conf.get("thermal.zone_skin"));
        assertNull(c.refusalFor(phone("25010PN30G", "xuanyuan", "SM8750")));
        // the key without the format: not read, and named (an app that reads format 1 only does the same, silently)
        PortCatalog one = merged(one(NEW, two.replace("format     = 2", "format     = 1")));
        assertNull(one.find(phone("25010PN30G", "xuanyuan", "SM8750")));
        assertTrue(one.problems.toString(), named(one, "zone_skin is a key of format 2 and the file says format 1"));
    }

    @Test
    public void aFetchedFileThatDoesNotReadIsIgnoredAndNamed() throws IOException {
        Map<String, String> fetched = new LinkedHashMap<>();
        fetched.put(NEW, xiaomi().replace("tier       = \"partial\"", "tier       = \"great\""));
        fetched.put("device/zz/other/port.toml", "this is [not toml");
        PortCatalog c = merged(fetched);
        assertEquals(6, c.ports.size());
        assertNull(c.find(phone("25010PN30G", "xuanyuan", "SM8750")));
        assertTrue(c.problems.toString(), named(c, "GitHub: " + NEW + ": [port] tier"));
        assertTrue(c.problems.toString(), named(c, "GitHub: device/zz/other/port.toml: "));
        // a broken fetched file for a folder the build has leaves the build's port
        PortCatalog b = merged(one(S24, "garbage = ["));
        assertFalse(b.find(phone("SM-S928B", "e3q", "SM8650")).fromGithub());
    }

    @Test
    public void theSchemaIsAlwaysTheBuildsOwn() throws IOException {
        // a key the build's schema does not list is refused, whatever the file says about itself
        String newKey = xiaomi().replace("format     = 1\n", "format     = 1\nbrand_new_key = 5\n");
        PortCatalog c = merged(one(NEW, newKey));
        assertNull(c.find(phone("25010PN30G", "xuanyuan", "SM8750")));
        assertTrue(c.problems.toString(), named(c, "brand_new_key is not a key of this format"));
        // a schema file inside the bundle is not a place the format knows, and is never read as a schema
        Map<String, String> fetched = new LinkedHashMap<>();
        fetched.put("schema/port-1.toml", "[tables]\nport = true\n");
        PortCatalog s = merged(fetched);
        assertEquals(6, s.ports.size());
        assertTrue(s.problems.toString(), named(s, "schema/port-1.toml"));
    }

    @Test
    public void aFetchedPortUsesTheBundlesLayersAndTheBuildsWhereTheBundleHasNone() throws IOException {
        String vendorText = PortFiles.text(VENDOR).replace("als_name = \"als_rear\"", "als_name = \"als_other\"");
        // no layer in the bundle: the build's vendor layer says als_rear
        PortCatalog fallback = merged(one(NEW, xiaomi()));
        assertEquals("als_rear", fallback.find(phone("25010PN30G", "xuanyuan", "SM8750")).conf.get("sensors.als_name"));
        Map<String, String> fetched = new LinkedHashMap<>();
        fetched.put(NEW, xiaomi());
        fetched.put(VENDOR, vendorText);
        PortCatalog c = merged(fetched);
        assertEquals(c.problems.toString(), 0, c.problems.size());
        assertEquals("the bundle's layer", "als_other", c.find(phone("25010PN30G", "xuanyuan", "SM8750")).conf.get("sensors.als_name"));
        // a build port is resolved against the build's layers, as before
        assertEquals("als_rear", c.find(phone("SM-S928B", "e3q", "SM8650")).conf.get("sensors.als_name"));
        assertEquals(PortFiles.goldenS25(), c.find(phone("SM-S938B", "pa3q", "SM8750")).conf.text());
    }

    @Test
    public void aFetchedLayerThatDoesNotReadIsNamedAndTheBuildsLayerStays() throws IOException {
        Map<String, String> fetched = new LinkedHashMap<>();
        fetched.put(NEW, xiaomi());
        fetched.put(VENDOR, PortFiles.text(VENDOR).replace("als_name = \"als_rear\"", "als_name = \"a b\""));
        PortCatalog c = merged(fetched);
        assertTrue(c.problems.toString(), named(c, "GitHub: " + VENDOR + ": [sensors] als_name"));
        assertEquals("als_rear", c.find(phone("25010PN30G", "xuanyuan", "SM8750")).conf.get("sensors.als_name"));
    }

    @Test
    public void aFetchedPortThatMatchesABuildPhoneOfAnotherFolderIsLeftOut() throws IOException {
        String twin = PortFiles.text(S24).replace("e3q", "zzq");
        PortCatalog c = merged(one("device/zz/zzq/port.toml", twin));
        // the same device and SoC as the S24 would be needed for a clash; here the device differs, so it is a new port
        assertEquals(7, c.ports.size());
        assertNotNull(c.find(phone("SM-S928B", "zzq", "SM8650")));
        String clash = PortFiles.text(S24).replace("Galaxy S24 Ultra", "Twin");
        PortCatalog d = merged(one("device/zz/e3q/port.toml", clash));
        assertEquals(6, d.ports.size());
        assertTrue(d.problems.toString(), named(d, "matches the same phone as " + S24));
    }

    @Test
    public void currentFollowsWhatTheStoreSetsAndTheGateWithIt() throws IOException {
        assertSame(PortCatalog.builtin(), PortCatalog.current());
        assertNotNull(RootedDevice.whyNot(phone("25010PN30G", "xuanyuan", "SM8750")));
        PortCatalog.useFetched(one(NEW, xiaomi()), AT);
        assertEquals(AT, PortCatalog.fetchedAtNow());
        assertNull(RootedDevice.whyNot(phone("25010PN30G", "xuanyuan", "SM8750")));
        assertEquals("Xiaomi 15 Ultra", RootedDevice.portOf(phone("25010PN30G", "xuanyuan", "SM8750")).name);
        assertTrue(RootedDevice.whyNot(phone("Pixel 9", "caiman", "Tensor G4")).contains("Xiaomi 15 Ultra"));
        PortCatalog.useFetched(null, 0);
        assertEquals(0, PortCatalog.fetchedAtNow());
        assertNotNull(RootedDevice.whyNot(phone("25010PN30G", "xuanyuan", "SM8750")));
        PortCatalog.useFetched(one(NEW, xiaomi()), 0);
        assertSame("a bundle with no time is no bundle", PortCatalog.builtin(), PortCatalog.current());
    }

    @Test
    public void theRevisionKeyIsOneToOneHundredThousand() throws IOException {
        PortSchema schema = PortSchema.parse(PortFiles.schema());
        for (String ok : new String[] {"1", "2", "100000"}) {
            PortFile.Result r = PortFile.parse(S24, PortFiles.text(S24).replace("format     = 1\n", "format     = 1\nrevision   = " + ok + "\n"),
                    schema, PortFiles.readLayers(schema));
            assertEquals(ok + " " + r.problems, 0, r.problems.size());
            assertEquals(Integer.parseInt(ok), r.port.revision);
        }
        for (String bad : new String[] {"0", "-1", "100001", "\"2\"", "[2]"}) {
            PortFile.Result r = PortFile.parse(S24, PortFiles.text(S24).replace("format     = 1\n", "format     = 1\nrevision   = " + bad + "\n"),
                    schema, PortFiles.readLayers(schema));
            assertNull(bad, r.port);
            assertFalse(bad, r.problems.isEmpty());
        }
        assertEquals("the files of the repository carry no revision, so each is revision 1", 1,
                PortFile.parse(S25, PortFiles.text(S25), schema, PortFiles.readLayers(schema)).port.revision);
    }
}
