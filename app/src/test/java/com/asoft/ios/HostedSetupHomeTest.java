package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import com.asoft.ios.HostedSetupHome.Action;
import com.asoft.ios.HostedSetupHome.Facts;
import com.asoft.ios.HostedSetupHome.Line;
import com.asoft.ios.HostedSetupHome.Tone;

/** What the macOS card says about its setup, for each situation (HostedSetupHome): one line, one button, what the button does. */
public class HostedSetupHomeTest {
    private static Facts facts() {
        Facts f = new Facts();
        f.imageProblem = HostedSetupText.NOTHING + ": there is no image folder";
        return f;
    }

    @Test
    public void noSetIsNotSetUpWithASetUpButtonThatOpensTheSection() {
        Line l = HostedSetupHome.line(facts());
        assertEquals("Not set up on this phone", l.text());
        assertEquals("Set up", l.button);
        assertEquals(Action.OPEN_SETUP, l.action);
        assertTrue(l.buttonOn && l.hasButton());
        assertEquals(Tone.PLAIN, l.tone);
    }

    @Test
    public void whileTheFirstCheckRunsTheCardsOwnStatesApply() {
        Facts f = facts();
        f.checking = true;
        assertNull(HostedSetupHome.line(f));
    }

    @Test
    public void aRunningSetupShowsItsStepLineAndOpensThePage() {
        Facts f = facts();
        f.running = true;
        f.progress = "step 3 of 8, 42%";
        Line l = HostedSetupHome.line(f);
        assertEquals("Setting up macOS: step 3 of 8, 42%", l.text());
        assertEquals("Open", l.button);
        assertEquals(Action.OPEN_SETUP, l.action);
        assertEquals(Tone.WORKING, l.tone);
        f.paused = true;
        assertEquals("Setting up macOS, paused: step 3 of 8, 42%", HostedSetupHome.line(f).text());
        // it wins over a gate that fails or a check that has not come back
        f.gate = "this phone is too old";
        f.checking = true;
        assertEquals(Action.OPEN_SETUP, HostedSetupHome.line(f).action);
    }

    @Test
    public void anUpdateHasNoStepCount() {
        Facts f = facts();
        f.running = true;
        f.updating = true;
        f.progress = "step 1 of 8";
        assertEquals("Updating macOS", HostedSetupHome.line(f).text());
    }

    @Test
    public void aStoppedSetupSaysSoWithItsFirstSentence() {
        Facts f = facts();
        f.started = true;
        f.error = "The phone could not look up a host. Tap Resume once it is reachable.";
        Line l = HostedSetupHome.line(f);
        assertEquals("The setup stopped: The phone could not look up a host.", l.text());
        assertEquals(Tone.BAD, l.tone);
        assertEquals("Open", l.button);
        assertEquals(Action.OPEN_SETUP, l.action);
    }

    @Test
    public void aSetupBegunAndLeftOffersResume() {
        Facts f = facts();
        f.started = true;
        Line l = HostedSetupHome.line(f);
        assertEquals("The setup is not finished", l.text());
        assertEquals("Resume", l.button);
        assertEquals(Action.OPEN_SETUP, l.action);
    }

    @Test
    public void aSetFromAPcOrMadeHereIsTheCardsOwn() {
        Facts f = facts();
        f.setWhole = true;
        f.imageProblem = "";
        assertNull(HostedSetupHome.line(f));
        // whatever the markers say: a whole set that setup began over is not a setup state either
        f.started = true;
        assertNull(HostedSetupHome.line(f));
        f.error = "x";
        assertNull(HostedSetupHome.line(f));
    }

    @Test
    public void somethingInTheFolderThatIsNotWholeKeepsTheOldWords() {
        Facts f = facts();
        f.imageProblem = "os.img is missing";
        assertNull(HostedSetupHome.line(f));
    }

    @Test
    public void aPhoneThatCannotRunItGetsTheGateWordsAndACheckButton() {
        Facts f = facts();
        f.gate = "This phone's GPU is not an Adreno. More words follow here.";
        Line l = HostedSetupHome.line(f);
        assertEquals("Not ready", l.status);
        assertEquals("This phone's GPU is not an Adreno.", l.detail);
        assertEquals("Check again", l.button);
        assertEquals(Action.CHECK, l.action);
    }

    @Test
    public void aBuildWithoutThePlanSaysPlainlyAndHasNoButton() {
        Facts f = facts();
        f.noPlan = true;
        Line l = HostedSetupHome.line(f);
        assertEquals("This build has no macOS setup yet.", l.text());
        assertEquals(Action.NONE, l.action);
        assertFalse(l.hasButton());
        // (a set copied in is still the card's own)
        f.setWhole = true;
        assertNull(HostedSetupHome.line(f));
    }

    @Test
    public void allItsWordsSayNoIos() {
        Facts f = facts();
        String[] texts = new String[9];
        texts[0] = HostedSetupHome.line(f).text();
        f.running = true;
        f.progress = "step 1 of 8";
        texts[1] = HostedSetupHome.line(f).text();
        f.paused = true;
        texts[2] = HostedSetupHome.line(f).text();
        f.updating = true;
        texts[3] = HostedSetupHome.line(f).text();
        f.running = false;
        f.started = true;
        texts[4] = HostedSetupHome.line(f).text();
        f.error = "It stopped.";
        texts[5] = HostedSetupHome.line(f).text();
        f.started = false;
        f.noPlan = true;
        texts[6] = HostedSetupHome.line(f).text();
        f.noPlan = false;
        f.gate = "No.";
        texts[7] = HostedSetupHome.line(f).text() + HostedSetupHome.line(f).button;
        texts[8] = HostedSetupHome.setUp() + HostedSetupHome.resume() + HostedSetupHome.open() + HostedSetupHome.checkAgain();
        for (String t : texts) {
            assertFalse(t, HostedSetupWordsTest.IOS_WORDS.matcher(t).find());
        }
    }

    @Test
    public void aSetIsThisPhonesOnlyWhenItsKernelIsTheMadeOne() {
        String made = "ab".repeat(32), other = "cd".repeat(32);
        HostedCurrency.SetFacts set = new HostedCurrency.SetFacts(null, new HostedManifest.FileFact("kernel.kc", 5, made), null, null,
                new java.util.ArrayList<>(), null, null);
        assertTrue(HostedSetupHome.madeHere(made, set));
        assertTrue(HostedSetupHome.madeHere(made.toUpperCase(java.util.Locale.ROOT), set));
        // a set from a PC (no record), a kernel that was replaced, one that was brought, an unreadable manifest: never
        assertFalse(HostedSetupHome.madeHere(null, set));
        assertFalse(HostedSetupHome.madeHere(other, set));
        assertFalse(HostedSetupHome.madeHere(made, null));
        assertFalse(HostedSetupHome.madeHere(made, HostedCurrency.SetFacts.unreadable("no manifest")));
        assertFalse(HostedSetupHome.madeHere(made, new HostedCurrency.SetFacts(null, null, null, null, new java.util.ArrayList<>(), null, null)));
    }
}
