package com.asoft.ios;

import java.util.Locale;

/**
 * The guest's RAM as a per-system choice (HostedPrefs keeps the stored one): what each system offers, which of it fits the
 * phone, what it starts with while nothing is chosen, and the words of the menu. Pure numbers, unit-tested (HostedRamTest).
 *
 * Fit: a size fits when Android's share plus what a run of that size takes ({@link HostedPrefs#needBytes}) is no more than the
 * phone's total memory (ActivityManager's totalMem). Android's share is {@link #androidShareBytes}. A total of 0 (not read)
 * counts as fitting everything.
 *
 * Default while nothing is chosen: the largest choice that fits, never above the system's own default (HostedSystem.ramMiB:
 * what its first runs used); when none fits, the smallest choice, and the gate says so (HostedGate.decide) without refusing.
 */
final class HostedRam {
    private HostedRam() {}

    /** iOS 27's sizes (MiB); 4096 is what the S25 runs measured used. */
    static final int[] IOS27 = {3072, 4096, 6144};
    static final int[] MACOS = {4096, 6144};
    static final int[] IOS16 = {2048, 3072};
    static final int[] WATCHOS = {1024, 2048, 3072};
    static final int[] IOS7 = {2048, 3072};
    static final int[] DUO = {4096, 6144};
    /** 4096 by default: with 5120 the S25 (12 GB) was left 566 MB when head tracking opened the camera, and the sound froze for seconds. */
    static final int[] VISIONOS = {4096, 5120, 6144};

    /**
     * The sizes that have run on a phone (the S25 Ultra); every other size in the lists above is "not tried on a phone yet". The
     * one table to change when a size has been run: add the pair here.
     */
    private static final Object[][] TRIED = {
            {HostedSystem.IOS27, 4096},
            {HostedSystem.MACOS, 4096},
            {HostedSystem.IOS16, 3072},
            {HostedSystem.WATCHOS, 3072},
            {HostedSystem.DUO, 4096},
            {HostedSystem.VISIONOS, 4096},
            {HostedSystem.VISIONOS, 5120},
            {HostedSystem.VISIONOS, 6144},
    };

    /**
     * The sizes that stay open on a phone they do not fit, with a warning in place of the reason: what the app offered before
     * the fit rule and a user may have chosen (iOS 27's 6 GB was a choice on every phone up to 0.1.9.x). The sizes this rule
     * came with stay closed where they do not fit.
     */
    private static final Object[][] OPEN_ANYWAY = {
            {HostedSystem.IOS27, 6144},
            {HostedSystem.VISIONOS, 5120},      // the default before 4 GB, and 6 GB before that; a set put there by hand asks for one by
            {HostedSystem.VISIONOS, 6144},      // its dev-args.txt (--ram)
    };

    /** Whether @mib stays a choice of @s on a phone it does not fit ({@link #OPEN_ANYWAY}). */
    static boolean openAnyway(HostedSystem s, int mib) {
        for (Object[] t : OPEN_ANYWAY) {
            if (t[0] == s && (Integer) t[1] == mib) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether @mib can be picked for @s on a phone of @totalBytes: it fits, it is what @s starts with there anyway, or it or a
     * larger size stays open with the warning. Without the last two an 8 GB phone that took iOS 27's 6 GB had no way back to its
     * own default of 3 GB, which does not fit it by a few MB (issue 1577).
     */
    static boolean selectable(HostedSystem s, int mib, long totalBytes) {
        if (!offers(s, mib)) {
            return false;
        }
        if (fits(totalBytes, mib) || mib == defaultFor(s, totalBytes)) {
            return true;
        }
        for (int c : choices(s)) {
            if (c >= mib && openAnyway(s, c)) {
                return true;
            }
        }
        return false;
    }

    /** What @s offers, smallest first (a copy). */
    static int[] choices(HostedSystem s) {
        return (s.ios27() ? IOS27 : s.mac() ? MACOS : s.ios16() ? IOS16 : s.ios7() ? IOS7 : s.duo() ? DUO : s.vision() ? VISIONOS : WATCHOS).clone();
    }

    /** The size @s starts with on a phone where it fits (the table's default). */
    static int defaultMiB(HostedSystem s) {
        return s.ramMiB;
    }

    static boolean offers(HostedSystem s, int mib) {
        for (int c : choices(s)) {
            if (c == mib) {
                return true;
            }
        }
        return false;
    }

    /** @mib when @s offers it, else its default. */
    static int clamp(HostedSystem s, int mib) {
        return offers(s, mib) ? mib : defaultMiB(s);
    }

    /**
     * The size the engine's command line takes when the caller does not say which system it is (iOS 27 and macOS share one
     * builder): @mib when any system offers it, else iOS 27's default.
     */
    static int clampEngine(int mib) {
        for (HostedSystem s : HostedSystem.ALL) {
            if (offers(s, mib)) {
                return mib;
            }
        }
        return HostedSystem.IOS27.ramMiB;
    }

    /** Whether this size has run on a phone. */
    static boolean triedOnPhone(HostedSystem s, int mib) {
        for (Object[] t : TRIED) {
            if (t[0] == s && (Integer) t[1] == mib) {
                return true;
            }
        }
        return false;
    }

    /** The system called @name on the screens ("iOS 27", "macOS", "iOS 16", "watchOS", "iOS 7"); null for any other word. */
    static HostedSystem named(String name) {
        for (HostedSystem s : HostedSystem.ALL) {
            if (s.name.equals(name)) {
                return s;
            }
        }
        return null;
    }

    /** What Android and the system keep on the S25 Ultra with One UI up (MemTotal - MemAvailable): the measured part of the share. */
    static final long S25_ANDROID_MIB = HostedGate.ANDROID_BASELINE_MIB;

    /**
     * What Android keeps of a phone of @totalBytes before the guest starts: the S25 Ultra's measured 5000 MiB
     * (HostedGate.ANDROID_BASELINE_MIB), or half of the phone's memory where that is less. The half is an estimate nobody
     * measured: a small phone's Android takes less than the S25's One UI does, and half is a guess that leaves the guest the
     * other half. 0 (not read) gives 0.
     */
    static long androidShareBytes(long totalBytes) {
        return totalBytes <= 0 ? 0 : Math.min(S25_ANDROID_MIB << 20, totalBytes / 2);
    }

    static boolean fits(long totalBytes, int mib) {
        return totalBytes <= 0 || androidShareBytes(totalBytes) + HostedPrefs.needBytes(mib) <= totalBytes;
    }

    /** Whether any of @s's sizes fits (the smallest does if any does). */
    static boolean fitsAny(HostedSystem s, long totalBytes) {
        return fits(totalBytes, choices(s)[0]);
    }

    /** What a phone must have in total for @mib to fit: the smaller of twice the run's need (the half share) and the need plus 5000 MiB. */
    static long minTotalBytes(int mib) {
        long need = HostedPrefs.needBytes(mib);
        return Math.min(2 * need, need + (S25_ANDROID_MIB << 20));
    }

    /** The size @s starts with on a phone of @totalBytes while nothing is chosen (see the class comment). */
    static int defaultFor(HostedSystem s, long totalBytes) {
        int[] ch = choices(s);
        for (int i = ch.length - 1; i >= 0; i--) {
            if (ch[i] <= defaultMiB(s) && fits(totalBytes, ch[i])) {
                return ch[i];
            }
        }
        return ch[0];
    }

    /** The size to use: @stored (0 for none) when it can be picked on this phone ({@link #selectable}), else {@link #defaultFor}. */
    static int resolve(HostedSystem s, int stored, long totalBytes) {
        return stored > 0 && selectable(s, stored, totalBytes) ? stored : defaultFor(s, totalBytes);
    }

    private static String gb(int mib) {
        return mib / 1024 + " GB";
    }

    /** The menu line for the guest RAM: "iOS 27's memory: 4 GB…". */
    static String menu(HostedSystem s, int mib) {
        return s.name + "'s memory: " + gb(clamp(s, mib)) + "…";
    }

    /** How a size stands to the phone's default: "default for this phone", "Android may close iOS", "leaves Android more". */
    static String relation(String shortName, int mib, int defaultMiB) {
        return mib == defaultMiB ? "default for this phone" : mib > defaultMiB ? "Android may close " + shortName : "leaves Android more";
    }

    /**
     * One choice of the memory list: the size, how it stands to this phone's default, and for a size that has never run on a
     * phone, that it has not. A size that does not fit says why instead ({@link #reason}), or warns when it can be picked; the
     * phone's default is called that even where it does not fit (the gate's caution says the rest).
     */
    static String label(HostedSystem s, int mib, int defaultMiB, long totalBytes) {
        if (!fits(totalBytes, mib) && mib != defaultMiB) {
            return gb(mib) + (selectable(s, mib, totalBytes) ? ": " + warning(s, mib, totalBytes) : ": " + reason(mib, totalBytes));
        }
        return gb(mib) + " (" + relation(s.shortName, mib, defaultMiB) + (triedOnPhone(s, mib) ? "" : ", not tried on a phone yet") + ")";
    }

    /** Why @mib is not offered on this phone, in plain words. */
    static String reason(int mib, long totalBytes) {
        return String.format(Locale.ROOT, "does not fit this phone. Android keeps about %.1f GB of its %.1f GB, and %d GB here takes about %.1f GB more.",
                androidShareBytes(totalBytes) / 1e9, totalBytes / 1e9, mib / 1024, HostedPrefs.needBytes(mib) / 1e9);
    }

    /** What a size that stays open says on a phone it does not fit ({@link #OPEN_ANYWAY}). */
    static String warning(HostedSystem s, int mib, long totalBytes) {
        return String.format(Locale.ROOT, "more than this phone has room for. Android keeps about %.1f GB of its %.1f GB, and %d GB here takes about"
                        + " %.1f GB more: Android may close %s.", androidShareBytes(totalBytes) / 1e9, totalBytes / 1e9, mib / 1024,
                HostedPrefs.needBytes(mib) / 1e9, s.shortName);
    }

    /** The gate's caution for a phone where none of @s's sizes fits (the smallest is used, and Android may close it). */
    static String cautionNote(HostedSystem s, long totalBytes) {
        int smallest = choices(s)[0], def = defaultMiB(s);
        return String.format(Locale.ROOT, "This phone has %.1f GB of memory; %s has only been run with %.1f GB or more. It starts with %d GB here%s,"
                        + " and Android may still close it.", totalBytes / 1e9, s.name, minTotalBytes(def) / 1e9, smallest / 1024,
                smallest < def ? " instead of " + def / 1024 : "");
    }
}
