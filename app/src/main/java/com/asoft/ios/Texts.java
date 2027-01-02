package com.asoft.ios;

/**
 * User-facing text from res/values/strings.xml (and the device's locale on Android), usable from plain Java classes that
 * have no Context and run under JVM unit tests. AsoftApp wires Android's Resources once at process start; on a PC JVM
 * (unit tests), the first lookup loads src/test's TestTexts, which reads res/values/strings.xml directly so English text
 * lives in one place with no duplicate copy in Java.
 */
final class Texts {
    private Texts() {}

    interface Source {
        String string(int id, Object... args);
        String plural(int id, int quantity, Object... args);
    }

    private static volatile Source source;

    /** Wires the active lookup (AsoftApp on Android, or a custom source in a test). Passing null resets to the default. */
    static void use(Source s) {
        source = s;
    }

    static String get(int id, Object... args) {
        return active().string(id, args);
    }

    static String plural(int id, int quantity, Object... args) {
        return active().plural(id, quantity, args);
    }

    private static Source active() {
        Source s = source;
        if (s != null) {
            return s;
        }
        synchronized (Texts.class) {
            if (source == null) {
                source = loadJvm();
            }
            return source;
        }
    }

    private static Source loadJvm() {
        try {
            return (Source) Class.forName("com.asoft.ios.TestTexts").getMethod("load").invoke(null);
        } catch (Exception e) {
            throw new IllegalStateException("Texts.use() was not called", e);
        }
    }
}
