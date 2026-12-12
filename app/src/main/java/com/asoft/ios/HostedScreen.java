package com.asoft.ios;

import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Build;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceControl;

import java.io.File;
import java.util.Locale;

/**
 * iOS 27's frames (session/display.sock, native libxhscreen.so) on a Surface; one display thread per surface. The
 * frames come in xnuhost's own buffers when the phone has what that needs (a ring of four AHardwareBuffers, a child
 * layer of the view; xnuhost writes each frame into a free one), else from its memfd, copied into the surface's
 * buffer (slower: measured 50 against 56 fps while scrolling Settings). A file named display-copy in the session
 * folder keeps the copy path, for comparing the two.
 */
final class HostedScreen {
    private static final String TAG = "hosted";

    static { System.loadLibrary("xhscreen"); }

    static native long nOpen(String displaySockPath, int waitMs);
    static native int[] nInfo(long handle);
    static native int nRun(long handle, Surface surface);
    static native void nStop(long handle);
    static native void nClose(long handle);
    static native long[] nStats(long handle);
    static native int nSnapshot(long handle, int[] out, int width, int height);
    /** The own-buffers path; RING_UNSUPPORTED: the caller copies instead (nRun). */
    static native int nRunRing(long handle, Surface surface, SurfaceControl surfaceControl);
    static native void nSetViewSize(long handle, int width, int height);
    private static final int RING_UNSUPPORTED = -100;

    private final String sockPath;
    private final Object lock = new Object();
    private Thread thread;
    private boolean stopped;
    private long handle;                       // the open connection, 0 while waiting; guarded by lock
    private volatile int frameWidth = 1440, frameHeight = 3120;
    private SurfaceControl surfaceControl;     // the view's layer, valid while the surface is; guarded by lock
    private int viewWidth, viewHeight;         // the view's size in pixels (0 until the first surfaceChanged); guarded by lock
    private Surface blackOn;                   // the surface whose own layer holds the black frame while the own-buffers path runs, else null; guarded by lock

    HostedScreen(String sockPath) {
        this.sockPath = sockPath;
    }

    /** The frame's size from the hello (1440 x 3120 until there is one). */
    int frameWidth() {
        return frameWidth;
    }

    int frameHeight() {
        return frameHeight;
    }

    /**
     * A small copy of the frame as it is now, @width x @height opaque ARGB pixels (nearest neighbour), or null when no
     * connection is open or its frame cannot be read. From the frame's own memory, so it is the picture whichever way it
     * reaches the screen (a copy of the view's surface is black while the frames go to the child layer).
     */
    int[] snapshot(int width, int height) {
        int[] out = new int[width * height];
        synchronized (lock) {
            return handle != 0 && nSnapshot(handle, out, width, height) == 0 ? out : null;
        }
    }

    /** Totals of the current connection: frames posted, ns in lock, ns in copy, pixels copied (zeros when none). */
    long[] stats() {
        synchronized (lock) {
            return handle != 0 ? nStats(handle) : new long[4];
        }
    }

    /**
     * The view's size changed: the frame is fitted into it again (own-buffers path; the copy path is scaled by the view itself).
     * The frames' layer is a child of the view's own layer, and that one is as large as the last buffer drawn on it, the black
     * frame: a view that grew afterwards (the small window back to the full screen, with a surface made while it was small)
     * showed the picture cut to the old size, in the top left corner. So the black frame is drawn again at each new size.
     */
    void setViewSize(int width, int height) {
        synchronized (lock) {
            viewWidth = width;
            viewHeight = height;
            if (handle != 0) {
                nSetViewSize(handle, width, height);
            }
            if (blackOn != null) {
                paintBlack(blackOn);
            }
        }
    }

    void start(Surface surface, SurfaceControl control) {
        synchronized (lock) {
            if (thread != null) {
                return;
            }
            stopped = false;
            surfaceControl = control;
            thread = new Thread(() -> loop(surface), "hosted-display");
            thread.start();
        }
    }

    void stop() {
        Thread t;
        synchronized (lock) {
            t = thread;
            if (t == null) {
                return;
            }
            stopped = true;
        }
        try {
            // nStop is repeated until the thread is gone: it also ends a nOpen that has not returned its handle yet
            while (t.isAlive()) {
                synchronized (lock) {
                    nStop(handle);
                }
                t.join(50);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (lock) {
            if (thread == t) {
                thread = null;
                surfaceControl = null;
            }
        }
    }

    /**
     * Samsung Android 16's SurfaceFlinger aborts (SIGABRT, "Unable to generate SkImage") when its RenderEngine
     * composites the BGRA AHardwareBuffer ring as GL_TEXTURE_EXTERNAL_OES: the system_server then restarts the
     * framework, which looks like a phone restart (#820, S22/S23). The memfd copy path below writes RGBX_8888 and
     * does not take that render path; the ring stays on the phones it was tested on.
     */
    private static boolean surfaceFlingerAbortsOnRing() {
        if (Build.VERSION.SDK_INT != 36 || !"samsung".equalsIgnoreCase(Build.MANUFACTURER)) {
            return false;
        }
        String model = Build.MODEL == null ? "" : Build.MODEL.toUpperCase(Locale.ROOT);
        return model.startsWith("SCG14") || model.startsWith("SM-S901") || model.startsWith("SM-S906")
                || model.startsWith("SM-S908") || model.startsWith("SM-S911") || model.startsWith("SM-S916")
                || model.startsWith("SM-S918");
    }

    private boolean ringAllowed() {
        if (surfaceFlingerAbortsOnRing()) {
            return false;
        }
        File dir = new File(sockPath).getParentFile();
        return dir == null || !new File(dir, "display-copy").exists();
    }

    // The view's own layer gets a black frame (again at each new size, setViewSize): it shows in the bars where the guest's
    // aspect leaves some, and until the first frame.
    private static void paintBlack(Surface surface) {
        try {
            Canvas canvas = surface.lockCanvas(null);
            canvas.drawColor(Color.BLACK);
            surface.unlockCanvasAndPost(canvas);
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.w(TAG, "display: the black frame could not be drawn: " + e);
        }
    }

    private boolean isStopped() {
        synchronized (lock) {
            return stopped;
        }
    }

    private void loop(Surface surface) {
        while (!isStopped()) {
            long h = nOpen(sockPath, 500);
            if (h == 0) {
                // nOpen waited up to 500 ms for the socket; a refusal or a bad hello returns at once
                try {
                    Thread.sleep(150);
                } catch (InterruptedException e) {
                    return;
                }
                continue;
            }
            SurfaceControl control;
            synchronized (lock) {
                if (stopped) {
                    nClose(h);
                    return;
                }
                handle = h;
                control = surfaceControl;
                if (viewWidth > 0 && viewHeight > 0) {
                    nSetViewSize(h, viewWidth, viewHeight);
                }
            }
            int[] info = nInfo(h);
            if (info != null && info[0] > 0 && info[1] > 0) {
                frameWidth = info[0];
                frameHeight = info[1];
            }
            int r = RING_UNSUPPORTED;
            if (ringAllowed()) {
                // under the lock: setViewSize draws the same frame again from the UI thread, and a surface is locked by one at a time
                synchronized (lock) {
                    paintBlack(surface);
                    blackOn = surface;
                }
                r = nRunRing(h, surface, control);
                synchronized (lock) {
                    blackOn = null;      // the copy path below draws on the surface itself
                }
            } else {
                Log.i(TAG, "display: display path: copy from the memfd (display-copy marker in the session folder)");
            }
            if (r == RING_UNSUPPORTED) {
                r = nRun(h, surface);
            }
            Log.i(TAG, "display: the run returned " + r);
            synchronized (lock) {
                handle = 0;
                nClose(h);
            }
            if (r < 0) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }
}
