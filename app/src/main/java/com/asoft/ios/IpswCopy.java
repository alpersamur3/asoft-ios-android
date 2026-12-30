package com.asoft.ios;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/**
 * The copy of the IPSW the user picked for iOS 7 (1.5 GB: minutes on a slow phone). It outlives the setup page, so what it is at is
 * kept here and not in the page: Set up waits for it, or the setup would not find the file yet and download Apple's (#1530).
 * No Android classes (IpswCopyTest).
 */
final class IpswCopy {
    /** The app's one: only iOS 7's setup takes an IPSW. */
    static final IpswCopy IOS7 = new IpswCopy();

    private boolean running;
    private String failed = "";
    private long done, total;

    /** False when one runs already. */
    synchronized boolean begin(long bytes) {
        if (running) {
            return false;
        }
        running = true;
        failed = "";
        done = 0;
        total = bytes;
        return true;
    }

    /** @in into @out; it stops at the first byte past the size begin() was told, so that a wrong big file does not fill the phone. */
    void run(InputStream in, File out) throws IOException {
        byte[] b = new byte[1 << 20];
        try (OutputStream o = new FileOutputStream(out)) {
            int r;
            while ((r = in.read(b)) > 0) {
                long all = add(r);
                if (all > size()) {
                    throw new IOException("it is not Apple's IPSW of this version: it is longer than " + size() + " bytes");
                }
                o.write(b, 0, r);
            }
        }
    }

    private synchronized long add(int bytes) {
        done += bytes;
        return done;
    }

    private synchronized long size() {
        return total;
    }

    /** @why: what went wrong, or null. */
    synchronized void end(String why) {
        running = false;
        failed = why == null ? "" : why;
    }

    synchronized boolean running() {
        return running;
    }

    /** Why the last one was not taken; it stays until forget() or the next copy. "" for nothing to say. */
    synchronized String failed() {
        return failed;
    }

    synchronized void forget() {
        failed = "";
    }

    /** The page's line while it runs. */
    synchronized String line() {
        return String.format(Locale.ROOT, "Copying your IPSW file: %.2f of %.2f GB. Set up can start when it is done.", done / 1e9, total / 1e9);
    }

    /** The page's line once the file is in: @rest is what still comes from Apple. */
    static String taken(long rest) {
        return "Your IPSW file is ready: Set up uses it. Only " + SetupFormat.gb(rest) + " (a kernel file) still comes from Apple.";
    }
}
