package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Locale;

/** Texts + TestTexts: JVM tests read English strings straight from res/values/strings.xml, and translations keep button states working. */
public class TextsTest {
    @Test
    public void jvmDefaultReadsStringsXmlAndUnescapes() {
        assertEquals("Cancel", Texts.get(R.string.common_cancel));
        assertEquals(" Start it from the home screen.", Texts.get(R.string.setup_start_tail_message));
        assertEquals("iOS 27's log", Texts.get(R.string.ios_log_share_subject, "iOS 27").replace("iOS 27: ", ""));
        assertEquals("1 record", Texts.plural(R.plurals.settings_logs_records, 1, 1));
        assertEquals("3 records", Texts.plural(R.plurals.settings_logs_records, 3, 3));
        assertTrue(Texts.get(R.string.settings_heat_wait_confirm_message).contains("\"severe\""));
        assertTrue(Texts.get(R.string.settings_heat_wait_confirm_message).contains("\n\n"));
        assertEquals("75%", Texts.get(R.string.controller_percent_value, 75));
    }

    @Test
    public void translatedWordsDoNotBreakHomeButtonsOrSetupStates() {
        Texts.Source fake = new Texts.Source() {
            @Override
            public String string(int id, Object... args) {
                if (id == R.string.onboarding_get_button) {
                    return String.format(Locale.ROOT, "获取 %1$s", args);
                }
                if (id == R.string.mac_home_start_title) {
                    return String.format(Locale.ROOT, "启动 %1$s", args);
                }
                if (id == R.string.setup_title) {
                    return "安装";
                }
                if (id == R.string.setup_hosted_resume_button) {
                    return "继续";
                }
                if (id == R.string.hosted_panel_show_button) {
                    return "查看";
                }
                if (id == R.string.memory_before_start_button) {
                    return "启动";
                }
                return TestTexts.load().string(id, args);
            }

            @Override
            public String plural(int id, int quantity, Object... args) {
                return TestTexts.load().plural(id, quantity, args);
            }
        };
        Texts.use(fake);
        try {
            // SystemLine decides Get/Start from Kind rather than comparing English "Set up"/"Start"
            SystemLine notThere = SystemLine.of(SystemLine.Kind.NOT_THERE, "iOS 27", "", "安装", 0, true, false);
            assertEquals("获取 iOS 27", notThere.button);
            SystemLine ready = SystemLine.of(SystemLine.Kind.READY, "iOS 27", "", "启动", 0, true, false);
            assertEquals("启动 iOS 27", ready.button);

            // HostedHomeState decides setup states from HostedSetupHome.Button rather than comparing English button words
            HostedSetupHome.Facts sf = new HostedSetupHome.Facts();
            sf.system = HostedSystem.MACOS;
            sf.imageProblem = HostedSetupText.NOTHING + ": none";
            HostedHomeState.Facts f = new HostedHomeState.Facts();
            f.checked = true;
            f.setup = HostedSetupHome.line(sf);
            HostedHomeState.State s = HostedHomeState.decide(f);
            assertEquals(SystemLine.Kind.NOT_THERE, s.kind);
            assertEquals("获取 macOS", SystemLine.of(s.kind, "macOS", s.line, s.button, 0, true, s.turnOff).button);

            sf.started = true;
            f.setup = HostedSetupHome.line(sf);
            s = HostedHomeState.decide(f);
            assertEquals(SystemLine.Kind.SETTING_UP, s.kind);
            assertEquals("继续", s.button);

            sf.running = true;
            f.setup = HostedSetupHome.line(sf);
            s = HostedHomeState.decide(f);
            assertEquals(SystemLine.Kind.SETTING_UP, s.kind);
            assertEquals("查看", s.button);
        } finally {
            Texts.use(null);
        }
    }
}
