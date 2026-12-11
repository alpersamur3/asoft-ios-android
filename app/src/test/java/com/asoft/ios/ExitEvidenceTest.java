package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Properties;
import java.util.TimeZone;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** ExitEvidence: how the app's process ended (phone, framework or app), what Android answered, the heartbeat; the app log's offset. */
public class ExitEvidenceTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");
    private static final String BOOT_A = "11111111-aaaa-bbbb-cccc-000000000001", BOOT_B = "22222222-aaaa-bbbb-cccc-000000000002";

    private static AppExit.Exit exit(int pid, int reason, long time) {
        AppExit.Exit x = new AppExit.Exit();
        x.pid = pid;
        x.reason = reason;
        x.time = time;
        return x;
    }

    // -- the three-way wording

    @Test
    public void aNewBootIdIsAPhoneRestartWhateverZygoteSays() {
        assertEquals(ExitEvidence.Kind.PHONE_RESTARTED, ExitEvidence.kind(BOOT_A, BOOT_B, 600, 600, false));
        assertEquals(ExitEvidence.Kind.PHONE_RESTARTED, ExitEvidence.kind(BOOT_A, BOOT_B, 600, 700, false));
        String w = ExitEvidence.processEnd(BOOT_A, BOOT_B, 600, 700, false);
        assertEquals("the phone restarted (boot id: different)", w);
    }

    @Test
    public void theSameBootAndANewZygoteIsAFrameworkRestart() {
        assertEquals(ExitEvidence.Kind.FRAMEWORK_RESTARTED, ExitEvidence.kind(BOOT_A, BOOT_A, 600, 4410, true));
        assertEquals("Android's framework restarted, the phone did not (boot id: same; zygote pid: 600 -> 4410)",
                ExitEvidence.processEnd(BOOT_A, BOOT_A, 600, 4410, false));
    }

    @Test
    public void theSameBootAndTheSameZygoteIsTheAppAlone() {
        assertEquals(ExitEvidence.Kind.APP_ONLY, ExitEvidence.kind(BOOT_A, BOOT_A, 600, 600, true));
        assertEquals("only the app's process ended: the phone and Android's framework kept running (boot id: same; zygote pid: same (600))",
                ExitEvidence.processEnd(BOOT_A, BOOT_A, 600, 600, false));
    }

    @Test
    public void withoutBootIdsTheClockDecidesPhoneRestarts() {
        assertEquals(ExitEvidence.Kind.PHONE_RESTARTED, ExitEvidence.kind(null, null, 600, 600, true));
        assertEquals(ExitEvidence.Kind.PHONE_RESTARTED, ExitEvidence.kind(BOOT_A, null, 600, 600, true));
        assertEquals(ExitEvidence.Kind.APP_ONLY, ExitEvidence.kind(null, null, 600, 600, false));
        assertEquals(ExitEvidence.Kind.FRAMEWORK_RESTARTED, ExitEvidence.kind(null, null, 600, 601, false));
        assertTrue(ExitEvidence.processEnd(null, null, 600, 600, true).startsWith("the phone restarted (no boot id to read, the marker is older"));
        assertTrue(ExitEvidence.processEnd(null, null, 600, 600, false).contains("no boot id to read, the clock says the phone did not restart"));
    }

    @Test
    public void aClockThatJumpedDoesNotMakeARestartWhenTheBootIdsAreTheSame() {
        assertEquals(ExitEvidence.Kind.APP_ONLY, ExitEvidence.kind(BOOT_A, BOOT_A, 600, 600, true));
    }

    @Test
    public void withoutAZygotePidTheKindIsNotKnown() {
        assertEquals(ExitEvidence.Kind.UNKNOWN, ExitEvidence.kind(BOOT_A, BOOT_A, 0, 600, false));
        assertEquals(ExitEvidence.Kind.UNKNOWN, ExitEvidence.kind(BOOT_A, BOOT_A, 600, -1, false));
        assertTrue(ExitEvidence.processEnd(BOOT_A, BOOT_A, 0, 600, false).startsWith("not known whether the phone or Android's framework restarted"));
    }

    @Test
    public void theBootIdItselfNeverGoesIntoTheWords() {
        for (boolean clock : new boolean[] {true, false}) {
            for (int z : new int[] {600, 700}) {
                String w = ExitEvidence.processEnd(BOOT_A, BOOT_B, 600, z, clock) + ExitEvidence.processEnd(BOOT_A, BOOT_A, 600, z, clock);
                assertFalse(w, w.contains(BOOT_A) || w.contains(BOOT_B) || w.contains("1111"));
            }
        }
    }

    // -- the question to Android

    private static final class Source implements ExitEvidence.Source {
        final List<List<AppExit.Exit>> answers = new ArrayList<>();
        final List<RuntimeException> throwing = new ArrayList<>();
        int asked;

        @Override
        public List<AppExit.Exit> read() {
            int i = asked++;
            if (i < throwing.size() && throwing.get(i) != null) {
                throw throwing.get(i);
            }
            return i < answers.size() ? answers.get(i) : new ArrayList<AppExit.Exit>();
        }
    }

    @Test
    public void anExceptionIsKeptNotSwallowed() {
        Source s = new Source();
        s.throwing.add(new IllegalStateException("system_server is gone"));
        s.throwing.add(new IllegalStateException("system_server is gone"));
        long[] paused = {0, 0};
        ExitEvidence.Lookup l = ExitEvidence.lookup(s, 4821, ms -> {
            paused[0]++;
            paused[1] = ms;
        });
        assertEquals("IllegalStateException: system_server is gone", l.problem);
        assertTrue(l.exits.isEmpty());
        assertEquals(2, s.asked);
        assertTrue(l.asked2);
        assertEquals("the question threw IllegalStateException: system_server is gone, asked twice, 2 s apart", ExitEvidence.exitInfo(l, 36, 4821, UTC));
    }

    @Test
    public void anEmptyListIsAskedAgainOnceAfterTwoSeconds() {
        Source s = new Source();
        long[] paused = {0, 0};
        ExitEvidence.Lookup l = ExitEvidence.lookup(s, 4821, ms -> {
            paused[0]++;
            paused[1] = ms;
        });
        assertEquals(2, s.asked);
        assertEquals(1, paused[0]);
        assertEquals(2000, paused[1]);
        assertNull(l.problem);
        assertEquals("0 entries, none for pid 4821, asked twice, 2 s apart", ExitEvidence.exitInfo(l, 36, 4821, UTC));
    }

    @Test
    public void theSecondAnswerCountsWhenItHasTheProcess() {
        Source s = new Source();
        s.answers.add(new ArrayList<AppExit.Exit>());
        s.answers.add(Arrays.asList(exit(4821, 13, 1000)));
        ExitEvidence.Lookup l = ExitEvidence.lookup(s, 4821, ms -> { });
        assertEquals(1, l.exits.size());
        assertEquals(2, s.asked);
        // a first question that threw and a second that answered: no exception is left in the record
        Source t = new Source();
        t.throwing.add(new RuntimeException("busy"));
        t.answers.add(null);
        t.answers.add(Arrays.asList(exit(4821, 13, 1000)));
        ExitEvidence.Lookup m = ExitEvidence.lookup(t, 4821, ms -> { });
        assertNull(m.problem);
        assertEquals(1, m.exits.size());
    }

    @Test
    public void anEntryForTheProcessNeedsNoSecondQuestionAndNoProcessNeedsNone() {
        Source s = new Source();
        s.answers.add(Arrays.asList(exit(9, 3, 5), exit(4821, 13, 1000)));
        ExitEvidence.lookup(s, 4821, ms -> {
            throw new AssertionError("paused");
        });
        assertEquals(1, s.asked);
        Source t = new Source();
        ExitEvidence.Lookup l = ExitEvidence.lookup(t, -1, ms -> {
            throw new AssertionError("paused");
        });
        assertEquals(1, t.asked);
        assertFalse(l.asked2);
    }

    @Test
    public void theExitInfoCellHasTheCountAndTheNewestThree() {
        ExitEvidence.Lookup l = new ExitEvidence.Lookup();
        l.exits = Arrays.asList(exit(4400, CrashText.EXIT_OTHER, 1_765_368_612_000L), exit(4310, CrashText.EXIT_SIGNALED, 1_765_367_881_000L),
                exit(4200, CrashText.EXIT_LOW_MEMORY, 1_765_360_000_000L), exit(4100, CrashText.EXIT_CRASH, 1_765_350_000_000L));
        assertEquals("4 entries, none for pid 4821; newest: pid 4400 OTHER (13) at 12:10:12, pid 4310 SIGNALED (2) at 11:58:01, "
                + "pid 4200 LOW_MEMORY (3) at 09:46:40", ExitEvidence.exitInfo(l, 36, 4821, UTC));
        assertEquals("4 entries, pid 4310 is one of them; newest: pid 4400 OTHER (13) at 12:10:12, pid 4310 SIGNALED (2) at 11:58:01, "
                + "pid 4200 LOW_MEMORY (3) at 09:46:40", ExitEvidence.exitInfo(l, 36, 4310, UTC));
        assertEquals("Android 29 keeps none", ExitEvidence.exitInfo(l, 29, 4310, UTC));
    }

    // -- the heartbeat

    @Test
    public void theBeatIsDueEveryFiveSecondsAndWhenTheClockWentBack() {
        assertFalse(ExitEvidence.beatDue(1000, 5999));
        assertTrue(ExitEvidence.beatDue(1000, 6000));
        assertTrue(ExitEvidence.beatDue(9000, 100));
        assertTrue(ExitEvidence.beatDue(0, 0 + ExitEvidence.BEAT_MS));
    }

    private static Properties marker() {
        Properties p = new Properties();
        p.setProperty("hosted", "iOS 27 was running");
        p.setProperty("hosted.since", "1000000");
        p.setProperty("pid", "4821");
        p.setProperty("boot", BOOT_A);
        p.setProperty("ppid", "600");
        p.setProperty("alive", "1004000");
        p.setProperty("alive.up", "7098400");
        return p;
    }

    @Test
    public void theLastSignOfLifeSaysWhenAfterTheStartAndHowLongBeforeTheNewProcess() {
        assertEquals("4 s after the run began (app clock 7098.4 s, the clock of xnuhost's log), 52 s before this process started",
                ExitEvidence.lastAlive(marker(), "hosted.since", 1_056_000L));
        Properties none = marker();
        none.remove("alive");
        assertNull(ExitEvidence.lastAlive(none, "hosted.since", 1_056_000L));
    }

    @Test
    public void theCellsAreInTheOrderOfTheRecordAndCarryOnlyCountsPidsAndSameOrDifferent() {
        ExitEvidence.Lookup l = new ExitEvidence.Lookup();
        ExitEvidence.Extra e = new ExitEvidence.Extra(l, null, false, BOOT_A, 4410);
        LinkedHashMap<String, String> c = ExitEvidence.cells(marker(), e, 36, 4821, 1_056_000L, UTC);
        assertEquals(Arrays.asList("process end", "exit info", "last sign of life"), new ArrayList<>(c.keySet()));
        assertEquals("Android's framework restarted, the phone did not (boot id: same; zygote pid: 600 -> 4410)", c.get("process end"));
        assertEquals("0 entries, none for pid 4821", c.get("exit info"));
        for (String v : c.values()) {
            assertFalse(v, v.contains(BOOT_A));
        }
    }

    @Test
    public void aMarkerOfAnotherGuestGetsTheSameCells() {
        Properties p = marker();
        p.remove("hosted");
        p.remove("hosted.since");
        p.setProperty("guest", "iOS 26 was running");
        p.setProperty("guest.since", "1000000");
        ExitEvidence.Extra e = new ExitEvidence.Extra(new ExitEvidence.Lookup(), null, false, BOOT_A, 600);
        LinkedHashMap<String, String> c = ExitEvidence.cells(p, e, 36, 4821, 1_056_000L, UTC);
        assertTrue(c.get("process end"), c.get("process end").startsWith("only the app's process ended"));
        assertTrue(c.get("last sign of life"), c.get("last sign of life").startsWith("4 s after the run began"));
    }

    // -- the hosted log offset

    @Test
    public void theRunsLogStartsBeforeTheChildProcessLimitNote() throws Exception {
        File f = tmp.newFile("app.txt");
        String before = "12-11 03:17:50 something an earlier run wrote\n";
        String notes = "12-11 03:18:01 hosted: child process limit: MONITOR_OFF (off)\n"
                + "12-11 03:18:01 hosted: start: --session-abi 1 | app clock 7095.1 s\n";
        Files.write(f.toPath(), (before + notes).getBytes(StandardCharsets.UTF_8));
        // the offset the run takes first of all (HostedService.runGuest): the length before the checks write anything
        long at = before.getBytes(StandardCharsets.UTF_8).length;
        List<String> run = CrashReport.appLogLines(f, at, -1, 150);
        assertEquals(2, run.size());
        assertTrue(run.get(0), run.get(0).contains("child process limit"));
        // from after the notes (the offset begin() took before this change) the record had nothing of them
        long late = (before + notes).getBytes(StandardCharsets.UTF_8).length;
        assertTrue(CrashReport.appLogLines(f, late, -1, 150).isEmpty());
    }
}
