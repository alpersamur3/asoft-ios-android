package com.asoft.ios;

import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.List;

/**
 * The iPhone Duo's two panels, live, for the folding view (session/fold.sock, native libxhscreen.so, foldview.c): the app
 * hands the engine four buffers for each panel, asks for frames while the hinge is not at rest, and wraps the newest buffer of
 * a panel as a hardware bitmap. A thread of its own connects (again, quietly, when the engine goes; an engine without the socket
 * is only ever tried) and reads; everything else is the UI thread's.
 */
final class HostedFoldView {
    private static final String TAG = "hosted";
    private static final int BUFFERS = 4;
    private static final long PAUSE_MS = 500;

    static {
        System.loadLibrary("xhscreen");
    }

    private static native long nNew();
    private static native int[] nConnect(long handle, String path, int waitMs);
    private static native boolean nOffer(long handle);
    private static native HardwareBuffer nBuffer(long handle, int panel, int index);
    private static native long nRead(long handle);
    private static native void nWant(long handle, boolean wanted);
    private static native void nRelease(long handle, int panel, int index, int sequence);
    private static native void nDisconnect(long handle);
    private static native void nStop(long handle);
    private static native void nFree(long handle);

    private final String path;
    private final Runnable changed;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final DuoFrames frames = new DuoFrames();
    // guarded by this
    private long handle;
    private boolean stopped;
    // the UI thread's
    private HardwareBuffer[][] buffers;
    private final Bitmap[][] bitmaps = new Bitmap[DuoFrames.PANELS][BUFFERS];
    private final int[][] sizes = new int[DuoFrames.PANELS][2];
    private boolean wanted, up, released;
    private int connection;
    private Thread thread;

    /** @changed: something to draw again (on the UI thread). */
    HostedFoldView(String foldSockPath, Runnable changed) {
        path = foldSockPath;
        this.changed = changed;
    }

    void start() {
        if (thread != null || released) {
            return;
        }
        thread = new Thread(this::loop, "hosted-fold");
        thread.start();
    }

    /** Ends the thread, which frees the buffers; the object is not used afterwards. */
    void release() {
        released = true;
        synchronized (this) {
            stopped = true;
            if (handle != 0) {
                nStop(handle);
            }
            notifyAll();
        }
        gone();
    }

    /** Frames are wanted (the hinge moves, or rests in between) or not. */
    void want(boolean on) {
        if (on == wanted) {
            return;
        }
        wanted = on;
        if (on) {
            frames.period(SystemClock.uptimeMillis());
        } else {
            frames.pause(SystemClock.uptimeMillis());
        }
        synchronized (this) {
            if (handle != 0 && up) {
                nWant(handle, on);
            }
        }
    }

    /** The engine has the buffers. */
    boolean connected() {
        return up;
    }

    /** Both panels have said what there is to show since frames were last asked for. */
    boolean fresh() {
        return frames.fresh();
    }

    /** @panel's newest picture, null without one. */
    Bitmap picture(int panel) {
        int i = frames.index(panel);
        return i < 0 ? null : bitmaps[panel][i];
    }

    float alpha(int panel) {
        return frames.alpha(panel, SystemClock.uptimeMillis());
    }

    /** @panel shows an older picture: iOS has not drawn it anew yet. */
    boolean holding(int panel) {
        return frames.holding(panel, SystemClock.uptimeMillis());
    }

    /** iOS's display went off. */
    void forget() {
        frames.forget();
    }

    boolean fading() {
        return frames.fading(SystemClock.uptimeMillis());
    }

    boolean pending() {
        return frames.pending();
    }

    /** Once a display frame while something is pending: the buffers the GPU is done with go back. */
    void tick() {
        List<DuoFrames.Back> back = frames.tick(SystemClock.uptimeMillis());
        if (back.isEmpty()) {
            return;
        }
        synchronized (this) {
            for (DuoFrames.Back b : back) {
                drop(b.panel, b.index);
                if (handle != 0 && up) {
                    nRelease(handle, b.panel, b.index, b.sequence);
                }
            }
        }
    }

    private void drop(int panel, int index) {
        if (bitmaps[panel][index] != null) {
            bitmaps[panel][index].recycle();
            bitmaps[panel][index] = null;
        }
    }

    // ---- the reader's messages, on the UI thread --------------------------------------------------------------------

    private void came(int number, HardwareBuffer[][] made) {
        if (released) {
            close(made);
            return;
        }
        gone();
        connection = number;
        buffers = made;
        up = true;
        synchronized (this) {
            if (handle != 0 && wanted) {
                frames.period(SystemClock.uptimeMillis());
                nWant(handle, true);
            }
        }
        changed.run();
    }

    private void said(int number, long message) {
        if (!up || number != connection) {
            return;
        }
        int kind = (int) (message >>> 48) & 0xf, panel = (int) (message >>> 40) & 0xff, index = (int) (message >>> 32) & 0xff;
        long now = SystemClock.uptimeMillis();
        if (kind == 1) {
            frames.power(panel, (message & 1) != 0, now);
        } else if ((message >>> 52 & 1) == 0 || !frames.dark(panel, index, (int) message, now)) {
            // a new wrap for each frame: nothing that was kept of the buffer's last content is drawn
            Bitmap one = null;
            try {
                one = Bitmap.wrapHardwareBuffer(buffers[panel][index], ColorSpace.get(ColorSpace.Named.SRGB));
            } catch (RuntimeException e) {
                Log.w(TAG, "fold: a buffer cannot be drawn: " + e);
            }
            if (one == null) {
                return;
            }
            drop(panel, index);
            bitmaps[panel][index] = one;
            frames.frame(panel, index, (int) message, now);
        }
        changed.run();
    }

    // Nothing of a connection that is over is drawn any more.
    private void gone() {
        up = false;
        frames.reset();
        for (int p = 0; p < DuoFrames.PANELS; p++) {
            for (int i = 0; i < BUFFERS; i++) {
                drop(p, i);
            }
        }
        close(buffers);
        buffers = null;
    }

    private static void close(HardwareBuffer[][] all) {
        if (all == null) {
            return;
        }
        for (HardwareBuffer[] one : all) {
            for (HardwareBuffer b : one) {
                if (b != null) {
                    b.close();
                }
            }
        }
    }

    // ---- the thread --------------------------------------------------------------------------------------------------

    private synchronized boolean isStopped() {
        return stopped;
    }

    private void loop() {
        long h = nNew();
        synchronized (this) {
            if (h == 0 || stopped) {
                if (h != 0) {
                    nFree(h);
                }
                return;
            }
            handle = h;
        }
        boolean refused = false;
        for (int number = 1; !isStopped(); number++) {
            if (nConnect(h, path, (int) PAUSE_MS) != null) {
                HardwareBuffer[][] made = nOffer(h) ? buffersOf(h) : null;
                if (made != null) {
                    refused = false;
                    final int n = number;
                    ui.post(() -> came(n, made));
                    for (long m; (m = nRead(h)) >= 0; ) {
                        final long said = m;
                        ui.post(() -> said(n, said));
                    }
                    ui.post(() -> {
                        if (n == connection) {
                            gone();
                            changed.run();
                        }
                    });
                } else if (!refused) {
                    refused = true;
                    Log.w(TAG, "fold: no live fold view: the buffers were not taken");
                }
                nDisconnect(h);
            }
            synchronized (this) {
                if (!stopped) {
                    try {
                        wait(PAUSE_MS);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
            }
        }
        synchronized (this) {
            handle = 0;
            nFree(h);
        }
    }

    private static HardwareBuffer[][] buffersOf(long h) {
        HardwareBuffer[][] all = new HardwareBuffer[DuoFrames.PANELS][BUFFERS];
        for (int p = 0; p < DuoFrames.PANELS; p++) {
            for (int i = 0; i < BUFFERS; i++) {
                all[p][i] = nBuffer(h, p, i);
                if (all[p][i] == null) {
                    close(all);
                    return null;
                }
            }
        }
        return all;
    }
}
