package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StartChoiceTest {
    private static RootedGrant.Reading reading(RootedGrant.Answer a, String said) {
        return new RootedGrant.Reading(a, a == RootedGrant.Answer.ALLOWED ? 0 : -1, "", said);
    }

    @Test
    public void keptWordsReadBack() {
        for (StartChoice.Mode m : StartChoice.Mode.values()) {
            assertEquals(m.name(), m, StartChoice.Mode.of(m.word));
        }
        assertEquals("rooted", StartChoice.Mode.ROOTED.word);
        assertEquals("rootless", StartChoice.Mode.ROOTLESS.word);
        assertEquals(StartChoice.Mode.UNSET, StartChoice.Mode.of(null));
        assertEquals(StartChoice.Mode.UNSET, StartChoice.Mode.of(""));
        assertEquals(StartChoice.Mode.UNSET, StartChoice.Mode.of("Rooted"));
    }

    @Test
    public void theFirstStartAsksThenTheKeptWayGoes() {
        assertEquals(StartChoice.Step.ASK, StartChoice.atStart(StartChoice.Mode.UNSET));
        assertEquals(StartChoice.Step.ASK, StartChoice.atStart(null));
        assertEquals(StartChoice.Step.WITH_ROOT, StartChoice.atStart(StartChoice.Mode.ROOTED));
        assertEquals(StartChoice.Step.WITHOUT_ROOT, StartChoice.atStart(StartChoice.Mode.ROOTLESS));
    }

    @Test
    public void startingWithoutRootKeepsTheModeOnlyFromTheQuestion() {
        assertEquals(StartChoice.Mode.ROOTLESS, StartChoice.afterFallback(StartChoice.Origin.QUESTION));
        // a kept rooted start that falls back once: the next Start tries root again (a temporary root comes back)
        assertEquals(StartChoice.Mode.ROOTED, StartChoice.afterFallback(StartChoice.Origin.KEPT));
    }

    @Test
    public void aPortReadFromGithubIsSaidInTheQuestionAndAPortOfTheAppIsNot() throws Exception {
        String text = PortFiles.text("device/samsung/e3q/port.toml").replace("format     = 1\n", "format     = 1\nrevision   = 3\n");
        PortSchema schema = PortSchema.parse(PortFiles.schema());
        PortFile own = PortFiles.parse("device/samsung/e3q/port.toml", text).port;
        PortFile fetched = PortFile.parse("device/samsung/e3q/port.toml", text, schema, PortFiles.readLayers(schema), 1_800_000_000_000L).port;
        assertTrue(!own.fromGithub() && fetched.fromGithub());
        String said = "This phone's port did not come with the app: it was read from GitHub on 2027-01-15 (revision 3).";
        assertEquals(said, StartChoice.fetchedText(fetched));
        assertTrue(StartChoice.question(PortFlags.of(fetched, 37)), StartChoice.question(PortFlags.of(fetched, 37)).contains(said));
        assertTrue(StartChoice.portNote(PortFlags.of(fetched, 37)).startsWith(said));
        assertTrue(!StartChoice.portNote(PortFlags.of(own, 37)).contains("GitHub"));
        assertTrue(PortFlags.of(fetched, 37).any());
        // a port of the app never says it came from GitHub
        PortFile s25 = PortFiles.parse("device/samsung/pa3q/port.toml", PortFiles.text("device/samsung/pa3q/port.toml")).port;
        assertFalse(StartChoice.portNote(PortFlags.of(s25, 37)).contains("GitHub"));
        assertEquals("2027-01-15", StartChoice.fetchedDate(1_800_000_000_000L));
    }

    @Test
    public void theMenuOffersTheOtherMode() {
        assertEquals(StartChoice.SWITCH_TO_ROOTLESS, StartChoice.switchLabel(StartChoice.Mode.ROOTED));
        assertEquals(StartChoice.SWITCH_TO_ROOTED, StartChoice.switchLabel(StartChoice.Mode.ROOTLESS));
        assertEquals(StartChoice.SWITCH_TO_ROOTED, StartChoice.switchLabel(StartChoice.Mode.UNSET));
    }

    @Test
    public void subtitleFollowsTheKeptMode() {
        assertEquals(StartChoice.SUBTITLE_ROOTED, StartChoice.subtitle(StartChoice.Mode.ROOTED));
        assertEquals(HostedSetupText.PANEL_SUBTITLE, StartChoice.subtitle(StartChoice.Mode.ROOTLESS));
        assertEquals(StartChoice.SUBTITLE_EITHER, StartChoice.subtitle(StartChoice.Mode.UNSET));
        assertEquals(StartChoice.SUBTITLE_EITHER, StartChoice.subtitle(null));
    }

    @Test
    public void onlyAllowedLeadsToTheRootedScreen() {
        for (RootedGrant.Answer a : RootedGrant.Answer.values()) {
            StartChoice.Next want = a == RootedGrant.Answer.ALLOWED
                    ? StartChoice.Next.ROOTED_SCREEN : StartChoice.Next.ASK_ACCESS_OR_ROOTLESS;
            assertEquals(a.name(), want, StartChoice.afterGrant(reading(a, "")));
        }
        assertEquals(StartChoice.Next.ASK_ACCESS_OR_ROOTLESS, StartChoice.afterGrant(null));
    }

    @Test
    public void theQuestionSaysWhatEachWayCosts() {
        String q = StartChoice.QUESTION;
        for (String part : new String[] {"faster", "One UI", "emergency calls", "both volume keys together for 3 seconds",
                "restarts", "A temporary root is enough", "Without root", "kept", "⋯ menu"}) {
            assertTrue(part, q.contains(part));
        }
    }

    @Test
    public void everyNoRootTextEndsWithWhatIsLeft() {
        for (RootedGrant.Answer a : RootedGrant.Answer.values()) {
            if (a == RootedGrant.Answer.ALLOWED) {
                continue;
            }
            RootedGrant.Reading r = reading(a, "x");
            assertTrue(a.name(), StartChoice.noRootText(r, StartChoice.Origin.QUESTION, HostedSystem.IOS27).endsWith("without root now."));
            assertTrue(a.name(), StartChoice.noRootText(r, StartChoice.Origin.KEPT, HostedSystem.IOS27).endsWith("without root this time."));
            assertTrue(a.name(), StartChoice.noRootText(r, StartChoice.Origin.SWITCH, HostedSystem.IOS27).endsWith("stays in the mode without root."));
        }
        assertTrue(StartChoice.noRootText(null, StartChoice.Origin.QUESTION, HostedSystem.IOS27).endsWith("without root now."));
    }

    @Test
    public void noRootTexts() {
        StartChoice.Origin q = StartChoice.Origin.QUESTION;
        assertTrue(StartChoice.noRootText(reading(RootedGrant.Answer.NO_SU, ""), q, HostedSystem.IOS27).contains("hidden from apps"));
        assertTrue(StartChoice.noRootText(reading(RootedGrant.Answer.NO_SU, ""), q, HostedSystem.IOS27).contains("temporary root"));
        assertTrue(StartChoice.noRootText(reading(RootedGrant.Answer.NO_ANSWER, ""), q, HostedSystem.IOS27).contains("30 seconds"));
        assertTrue(StartChoice.noRootText(reading(RootedGrant.Answer.FAULT, "boom"), q, HostedSystem.IOS27).contains("(boom)"));
        assertTrue(StartChoice.noRootText(reading(RootedGrant.Answer.FAULT, ""), q, HostedSystem.IOS27).contains("(no reason given)"));
        assertTrue(StartChoice.noRootText(null, q, HostedSystem.IOS27).contains("(the rooted mode is busy)"));
    }

    @Test
    public void noPortTextSaysWhyAndWhatIsLeft() {
        String why = RootedDevice.whyNot(new RootedDevice.Phone("SM-A556B", "a55x", "s5e8845"));
        String t = StartChoice.noPortText(why, StartChoice.Origin.QUESTION, HostedSystem.IOS27);
        assertTrue(t, t.startsWith(why + " "));
        assertTrue(t, t.contains("SM-A556B"));
        assertTrue(t, t.endsWith("without root now."));
        assertTrue(StartChoice.noPortText(why, StartChoice.Origin.SWITCH, HostedSystem.IOS27).endsWith("stays in the mode without root."));
    }

    @Test
    public void noRootTitles() {
        assertEquals("No root access found", StartChoice.noRootTitle(reading(RootedGrant.Answer.NO_SU, "")));
        assertEquals("Root access was not allowed", StartChoice.noRootTitle(reading(RootedGrant.Answer.REFUSED, "")));
        assertEquals("No answer from the root manager", StartChoice.noRootTitle(reading(RootedGrant.Answer.NO_ANSWER, "")));
        assertEquals("Root could not be checked", StartChoice.noRootTitle(reading(RootedGrant.Answer.FAULT, "")));
        assertEquals("Root could not be checked", StartChoice.noRootTitle(null));
    }

    @Test
    public void thePortFlagsHaveTheirOwnWords() {
        assertEquals("gpu3d is 3D graphics", "3D graphics", StartChoice.rowWord("gpu3d"));
        assertEquals("sound", StartChoice.rowWord("audio"));
        assertEquals("the way back", StartChoice.rowWord("return"));
        assertEquals("a row the table does not know stays as it is", "bluetooth", StartChoice.rowWord("bluetooth"));
        assertEquals("Try anyway", StartChoice.TRY_ANYWAY);
    }

    @Test
    public void theMemoryChoiceIsOfferedUnlessTheRootedModeIsKept() {
        assertTrue("without root", StartChoice.offersRam(StartChoice.Mode.ROOTLESS));
        assertTrue("before the first Start's question was answered", StartChoice.offersRam(StartChoice.Mode.UNSET));
        assertTrue("nothing read yet", StartChoice.offersRam(null));
        assertFalse("the rooted session sizes its guest itself", StartChoice.offersRam(StartChoice.Mode.ROOTED));
    }

    @Test
    public void theTextAfterANoRootAnswerNamesTheSystemThatAsked() {
        RootedGrant.Reading r = reading(RootedGrant.Answer.REFUSED, "");
        assertTrue(StartChoice.noRootText(r, StartChoice.Origin.QUESTION, HostedSystem.MACOS).endsWith("You can start macOS without root now."));
        assertTrue(StartChoice.noRootText(r, StartChoice.Origin.KEPT, HostedSystem.MACOS).endsWith("You can start macOS without root this time."));
        assertTrue(StartChoice.noRootText(r, StartChoice.Origin.SWITCH, HostedSystem.MACOS).endsWith("macOS stays in the mode without root."));
        assertTrue(StartChoice.noPortText("No port.", StartChoice.Origin.QUESTION, HostedSystem.MACOS).endsWith("You can start macOS without root now."));
        assertTrue(StartChoice.noRootText(r, StartChoice.Origin.QUESTION, HostedSystem.IOS27).endsWith("You can start iOS 27 without root now."));
    }
}
