package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

/**
 * A service that is started with startForegroundService and ends itself with stopSelf() can do so under a start that is still on
 * its way: Android then ends the app with ForegroundServiceDidNotStartInTimeException. Every stop names its start instead
 * (stopSelfResult). This reads the sources: the services cannot run in a unit test.
 */
public class ServiceStopTest {
    @Test
    public void everyServiceStopsWithAStartId() throws Exception {
        int services = 0;
        for (File f : new File("src/main/java/com/asoft/ios").listFiles()) {
            if (!f.getName().endsWith(".java")) {
                continue;
            }
            String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            if (!Pattern.compile("class \\w+ extends Service\\b").matcher(s).find()) {
                continue;
            }
            services++;
            // comments may name it, code may not
            String code = s.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\n]*", "");
            Matcher bare = Pattern.compile("stopSelf\\(\\)|::stopSelf\\b").matcher(code);
            assertTrue(f.getName() + " stops itself without a start id", !bare.find());
            assertTrue(f.getName() + " keeps its last start", code.contains("lastStart = startId;"));
        }
        assertEquals(3, services);
    }
}
