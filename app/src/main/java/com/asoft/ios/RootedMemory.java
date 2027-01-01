package com.asoft.ios;

import java.util.Locale;

/**
 * The guest's RAM in a rooted session and what the start's question says about it. The session script gives the engine a
 * floor, what Android keeps (asoft_session.sh: RAM_HOST_FLOOR, 4960M, for iOS 27; RAM_HOST_FLOOR_MAC, 6500M, for macOS,
 * whose host page tables grow with its RAM: ram_floor says why), and the engine's ram=auto gives the guest the rest of
 * MemTotal, at most 90 %, in 256 MiB steps (xh_ram_auto). Under 1 GiB the engine refuses, and the script's preflight
 * refuses that first (R-5.17a); the question says so before Android is touched, and says when macOS gets less than it has
 * been run with. Pure numbers apart from {@link #memTotalBytes} (RootedMemoryTest).
 */
final class RootedMemory {
    private RootedMemory() {}

    /** The session script's floors in MiB (RootedMemoryTest reads them from the script). */
    static final int FLOOR_IOS27_MIB = 4960, FLOOR_MAC_MIB = 6500;
    /** The least RAM macOS has been run with: 4096 MiB without root, 4608 MiB with it (Galaxy S25 Ultra, 2026-11-30 to 12-14). */
    static final int MAC_RUN_MIB = 4096;

    /**
     * iOS 27 on an "8 GB" phone: from LEAST_FROM_MIB of MemTotal it gets at least LEAST_IOS27_MIB, as without root, and Android
     * keeps the rest (the script's RAM_LEAST_FROM and RAM_LEAST_IOS27; ram_floor says why).
     */
    static final int LEAST_IOS27_MIB = 3072, LEAST_FROM_MIB = 6912;

    /** What Android keeps of a phone with @totalBytes while @s runs, in MiB. */
    static int floorMiB(long totalBytes, HostedSystem s) {
        if (s == HostedSystem.MACOS) {
            return FLOOR_MAC_MIB;
        }
        long total = totalBytes >> 20;
        return total >= LEAST_FROM_MIB && total - FLOOR_IOS27_MIB < LEAST_IOS27_MIB ? (int) total - LEAST_IOS27_MIB : FLOOR_IOS27_MIB;
    }

    /** The engine's ram=auto for a phone with @totalBytes (MemTotal) and @s's floor, in MiB; 0 under 1 GiB (it refuses). */
    static int guestMiB(long totalBytes, HostedSystem s) {
        long share = totalBytes / 100 * 90 + totalBytes % 100 * 90 / 100;
        long left = totalBytes - ((long) floorMiB(totalBytes, s) << 20);
        long ram = Math.max(0, Math.min(share, left)) & ~((256L << 20) - 1);
        return ram >= 1L << 30 ? (int) (ram >> 20) : 0;
    }

    /** False when the engine would refuse (the preflight refuses first); an unknown size (0 or less) is left to it. */
    static boolean startable(long totalBytes, HostedSystem s) {
        return totalBytes <= 0 || guestMiB(totalBytes, s) > 0;
    }

    /** The question's line about memory; null when there is nothing to say (unknown size, or what @s has been run with). */
    static String note(long totalBytes, HostedSystem s) {
        if (totalBytes <= 0) {
            return null;
        }
        int g = guestMiB(totalBytes, s);
        if (g == 0) {
            return String.format(Locale.ROOT, "Android keeps %s while %s runs, and this phone has %s in all: that leaves %s "
                    + "less than the 1 GB the engine needs, so it cannot start here.", gb(floorMiB(totalBytes, s)), s.name,
                    gb((int) (totalBytes >> 20)), s.name);
        }
        if (s == HostedSystem.MACOS && g < MAC_RUN_MIB) {
            return String.format(Locale.ROOT, "%s gets %s of memory on this phone (Android keeps %s while it runs). It has only "
                    + "been run with %s or more: it may not reach its desktop.", s.name, gb(g), gb(floorMiB(totalBytes, s)), gb(MAC_RUN_MIB));
        }
        return null;
    }

    /** MemTotal as the engine reads it (/proc/meminfo), in bytes; -1 when it cannot be read. */
    static long memTotalBytes() {
        long kb = CrashReport.memInfoKb("MemTotal");
        return kb < 0 ? -1 : kb << 10;
    }

    /** MiB as the RAM menus say it: "4.5 GB", "4 GB". */
    static String gb(int mib) {
        String s = String.format(Locale.ROOT, "%.1f", mib / 1024.0);
        return (s.endsWith(".0") ? s.substring(0, s.length() - 2) : s) + " GB";
    }
}
