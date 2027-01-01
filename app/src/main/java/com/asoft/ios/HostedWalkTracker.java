package com.asoft.ios;

import android.content.Context;
import android.hardware.HardwareBuffer;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import android.view.Display;
import android.widget.Toast;

import com.google.ar.core.Camera;
import com.google.ar.core.CameraConfig;
import com.google.ar.core.CameraConfigFilter;
import com.google.ar.core.CameraIntrinsics;
import com.google.ar.core.Config;
import com.google.ar.core.Coordinates2d;
import com.google.ar.core.Frame;
import com.google.ar.core.Pose;
import com.google.ar.core.Session;
import com.google.ar.core.TrackingFailureReason;
import com.google.ar.core.TrackingState;
import com.google.ar.core.exceptions.CameraNotAvailableException;
import com.google.ar.core.exceptions.NotYetAvailableException;
import com.google.ar.core.exceptions.UnavailableException;

import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * ARCore for visionOS's walking mode, and only for the phone's pose: no planes, depth, light, anchors or places, the smallest camera
 * pictures at 30 a second, on a thread of its own. It exists only while the mode runs: {@link #start} opens the camera, {@link #stop}
 * closes the session, and with it the camera and what ARCore keeps in memory. HostedWalk does the math, on the sensor's thread.
 *
 * The camera picture is not looked at here. It can be fetched for a consumer (HostedWalkCamera). The camera is taken from CameraGate
 * before the session is made and given back once it is closed.
 */
final class HostedWalkTracker implements HostedWalkCamera {
    private static final String TAG = "hosted";
    private static final long REPORT_NS = 10_000_000_000L, HINT_NS = 3_000_000_000L, HINT_AGAIN_NS = 60_000_000_000L;
    private static final float[] CORNERS = {-1, -1, 1, -1, -1, 1, 1, 1};

    /** On the tracker's thread. */
    interface Listener {
        /** The camera runs: the poses that follow are in a new world of ARCore's. */
        void began();

        /** The device's (Android's sensor) axes in ARCore's world at @bootNs (elapsedRealtimeNanos); @q (x, y, z, w), @p metres. */
        void pose(long bootNs, float[] q, float[] p);

        /** ARCore does not know where the phone is. */
        void lost();

        /** The camera could not be started, or stopped by itself: no pose comes any more. */
        void failed();
    }

    private final Context context;
    private final Display display;
    private final Listener listener;
    private final HandlerThread thread = new HandlerThread("hosted-walk");
    /** The tracker made last, whose camera must be closed before the next one's opens (the screen left and come back at once). */
    private static HostedWalkTracker newest;
    private HostedWalkTracker before;
    private final CountDownLatch gone = new CountDownLatch(1);
    private final Handler handler;
    private volatile boolean running;
    private volatile Consumer consumer;
    private volatile int minTexture;
    // the thread's
    private Session session;
    private boolean buffers, wasTracking;
    private int texture, shownRotation = -1, orientation = 90;
    private Consumer served;
    private EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
    private EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
    private long reportAt, lostSince, hintAt, ageSum;
    private int frames, tracked;

    HostedWalkTracker(Context c, Display display, Listener listener) {
        context = c.getApplicationContext();
        this.display = display;
        this.listener = listener;
        synchronized (HostedWalkTracker.class) {
            before = newest != null && newest.gone.getCount() > 0 ? newest : null;
            newest = this;
        }
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    /** Opens the camera. A failure is said in a toast and leaves the mode without positions (seated). */
    void start() {
        if (!running) {
            running = true;
            handler.post(this::open);
        }
    }

    /** Closes the camera, at the latest after the picture being waited for. */
    void stop() {
        if (running) {
            running = false;
            handler.post(this::close);
        }
    }

    /** The screen is going: the thread ends too. */
    void release() {
        stop();
        handler.post(() -> {
            closeEgl();
            gone.countDown();
        });
        thread.quitSafely();
    }

    /** Before {@link #start}: the picture that will be asked for, so that asking does not start the camera a second time. */
    void wantPicture(int minTextureHeight) {
        minTexture = minTextureHeight;
    }

    @Override
    public void setCameraConsumer(Consumer c, int minTextureHeight) {
        boolean other = c != null && minTextureHeight != minTexture;
        consumer = c;
        if (other) {
            minTexture = minTextureHeight;
            handler.post(() -> {
                if (running && session != null) {
                    close();
                    open();
                }
            });
        }
    }

    // -- the tracker's thread

    private void open() {
        if (!running || session != null) {
            return;
        }
        // the camera has one owner: after the Room's Camera2 stream, this opens once that one is closed
        if (!CameraGate.CAMERA.take(this, () -> handler.post(this::open))) {
            return;
        }
        long t0 = SystemClock.elapsedRealtime();
        try {
            if (before != null && !before.gone.await(3, TimeUnit.SECONDS)) {
                Log.i(TAG, "walk: the camera of the screen before is still open");
            }
            before = null;
            openEgl();
            session = new Session(context);
            CameraConfig camera = chooseCamera();
            if (camera != null) {
                session.setCameraConfig(camera);
            }
            Config config = new Config(session)
                    .setPlaneFindingMode(Config.PlaneFindingMode.DISABLED)
                    .setLightEstimationMode(Config.LightEstimationMode.DISABLED)
                    .setDepthMode(Config.DepthMode.DISABLED)
                    .setInstantPlacementMode(Config.InstantPlacementMode.DISABLED)
                    .setAugmentedFaceMode(Config.AugmentedFaceMode.DISABLED)
                    .setCloudAnchorMode(Config.CloudAnchorMode.DISABLED)
                    .setGeospatialMode(Config.GeospatialMode.DISABLED)
                    .setSemanticMode(Config.SemanticMode.DISABLED)
                    .setImageStabilizationMode(Config.ImageStabilizationMode.OFF)
                    .setFocusMode(Config.FocusMode.FIXED)
                    .setUpdateMode(Config.UpdateMode.BLOCKING)
                    .setTextureUpdateMode(Config.TextureUpdateMode.EXPOSE_HARDWARE_BUFFER);
            buffers = session.isSupported(config);
            if (!buffers) {
                config.setTextureUpdateMode(Config.TextureUpdateMode.BIND_TO_TEXTURE_EXTERNAL_OES);
                session.setCameraTextureName(texture);
            }
            session.configure(config);
            session.resume();
        } catch (UnavailableException | CameraNotAvailableException | InterruptedException | RuntimeException e) {
            failed(e);
            return;
        }
        CameraConfig c = session.getCameraConfig();
        orientation = orientation(c.getCameraId());
        Log.i(TAG, "walk: ARCore runs after " + (SystemClock.elapsedRealtime() - t0) + " ms, camera " + c.getCameraId() + " pictures " + c.getImageSize()
                + " texture " + c.getTextureSize() + " fps " + c.getFpsRange() + (buffers ? "" : ", no hardware buffers"));
        listener.began();
        shownRotation = -1;
        wasTracking = false;
        frames = tracked = 0;
        ageSum = 0;
        reportAt = lostSince = SystemClock.elapsedRealtimeNanos();
        handler.post(this::step);
    }

    private int orientation(String id) {
        try {
            Integer turned = context.getSystemService(CameraManager.class).getCameraCharacteristics(id)
                    .get(CameraCharacteristics.SENSOR_ORIENTATION);
            return turned == null ? 90 : turned;
        } catch (android.hardware.camera2.CameraAccessException | RuntimeException e) {
            return 90;
        }
    }

    private CameraConfig chooseCamera() {
        CameraConfigFilter filter = new CameraConfigFilter(session)
                .setFacingDirection(CameraConfig.FacingDirection.BACK)
                .setTargetFps(EnumSet.of(CameraConfig.TargetFps.TARGET_FPS_30))
                .setDepthSensorUsage(EnumSet.of(CameraConfig.DepthSensorUsage.DO_NOT_USE))
                .setStereoCameraUsage(EnumSet.of(CameraConfig.StereoCameraUsage.DO_NOT_USE));
        List<CameraConfig> all = session.getSupportedCameraConfigs(filter);
        int[][] sizes = new int[all.size()][];
        for (int i = 0; i < sizes.length; i++) {
            Size p = all.get(i).getImageSize(), g = all.get(i).getTextureSize();
            sizes[i] = new int[] {p.getWidth(), p.getHeight(), g.getWidth(), g.getHeight()};
        }
        int best = HostedWalk.smallestCamera(sizes, minTexture);
        return best < 0 ? null : all.get(best);         // null: ARCore's own choice
    }

    /** One camera picture: waits for it, passes its pose on, and asks for the next. */
    private void step() {
        if (!running || session == null) {
            return;
        }
        try {
            Consumer c = consumer;
            int rotation = display.getRotation();
            if (rotation != shownRotation) {
                android.graphics.Point size = new android.graphics.Point();
                display.getRealSize(size);
                session.setDisplayGeometry(rotation, size.x, size.y);
                shownRotation = rotation;
            }
            Frame frame = session.update();
            if (!running) {
                return;                 // close() is next in the queue
            }
            long stamp = frame.getTimestamp();
            if (stamp != 0) {
                Camera camera = frame.getCamera();
                boolean tracking = camera.getTrackingState() == TrackingState.TRACKING;
                pass(frame, stamp, tracking, camera);
                if (c != served && served != null) {
                    served.onCameraStopped();
                }
                served = c;
                if (c != null && buffers) {
                    picture(c, frame, stamp, camera, tracking);
                }
            }
            handler.post(this::step);
        } catch (CameraNotAvailableException | RuntimeException e) {
            failed(e);
        }
    }

    private void pass(Frame frame, long stamp, boolean tracking, Camera camera) {
        long boot = SystemClock.elapsedRealtimeNanos(), mono = System.nanoTime();
        frames++;
        if (tracking) {
            long android = frame.getAndroidCameraTimestamp();
            long at = HostedWalk.onBootClock(android != 0 ? android : stamp, boot, mono, 50_000_000L);
            Pose p = frame.getAndroidSensorPose();
            listener.pose(at, p.getRotationQuaternion(), p.getTranslation());
            tracked++;
            ageSum += boot - at;
            lostSince = 0;
        } else {
            if (wasTracking) {
                listener.lost();
            }
            if (lostSince == 0) {
                lostSince = boot;
            }
            if (boot - lostSince > HINT_NS && (hintAt == 0 || boot - hintAt > HINT_AGAIN_NS)) {
                String why = why(camera.getTrackingFailureReason());
                if (why != null) {
                    hintAt = boot;
                    toast(why);
                }
            }
        }
        if (tracking != wasTracking) {
            wasTracking = tracking;
            Log.i(TAG, "walk: " + (tracking ? "tracking" : "not tracking (" + camera.getTrackingFailureReason() + "), the position is held"));
        }
        if (boot - reportAt > REPORT_NS) {
            Log.i(TAG, "walk: " + frames + " pictures, " + tracked + " poses in " + (boot - reportAt) / 1_000_000 + " ms, mean age "
                    + (tracked == 0 ? 0 : ageSum / tracked / 1000) + " us");
            reportAt = boot;
            frames = tracked = 0;
            ageSum = 0;
        }
    }

    private String why(TrackingFailureReason r) {
        switch (r) {
            case INSUFFICIENT_LIGHT:
                return context.getString(R.string.vision_walk_too_dark_toast);
            case INSUFFICIENT_FEATURES:
                return context.getString(R.string.vision_walk_too_little_toast);
            case EXCESSIVE_MOTION:
                return context.getString(R.string.vision_walk_too_fast_toast);
            case CAMERA_UNAVAILABLE:
                return context.getString(R.string.vision_walk_camera_busy_toast);
            default:
                return null;
        }
    }

    private void picture(Consumer c, Frame frame, long stamp, Camera camera, boolean tracking) {
        HardwareBuffer b;
        try {
            b = frame.getHardwareBuffer();
        } catch (NotYetAvailableException e) {
            return;
        }
        float[] uv = new float[8];
        frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, CORNERS, Coordinates2d.TEXTURE_NORMALIZED, uv);
        CameraIntrinsics k = camera.getTextureIntrinsics();
        // in the buffer's own pixels, should the intrinsics be of another size
        int[] of = k.getImageDimensions();
        float[] focal = k.getFocalLength(), centre = k.getPrincipalPoint();
        float sx = of[0] > 0 ? (float) b.getWidth() / of[0] : 1, sy = of[1] > 0 ? (float) b.getHeight() / of[1] : 1;
        long android = frame.getAndroidCameraTimestamp();
        long boot = HostedWalk.onBootClock(android != 0 ? android : stamp, SystemClock.elapsedRealtimeNanos(), System.nanoTime(), 50_000_000L);
        c.onCameraFrame(new Picture(b, b.getWidth(), b.getHeight(), stamp, boot, orientation, uv, new float[] {focal[0] * sx, focal[1] * sy},
                new float[] {centre[0] * sx, centre[1] * sy}, tracking));
    }

    private void failed(Exception e) {
        Log.w(TAG, "walk: ARCore stopped", e);
        boolean said = running;
        running = false;
        close();
        listener.failed();
        if (said) {
            toast(e instanceof CameraNotAvailableException ? context.getString(R.string.vision_walk_camera_unavailable_toast)
                    : e instanceof UnavailableException
                            ? context.getString(R.string.vision_walk_ar_unavailable_toast, e.getClass().getSimpleName())
                    : context.getString(R.string.vision_walk_stopped_toast, e.getMessage()));
        }
    }

    private void close() {
        Session s = session;
        session = null;
        if (served != null) {
            served.onCameraStopped();
            served = null;
        }
        if (s != null) {
            long t0 = SystemClock.elapsedRealtime();
            try {
                s.pause();
            } catch (RuntimeException e) {
                Log.i(TAG, "walk: pause: " + e);
            }
            s.close();
            Log.i(TAG, "walk: the camera is closed (" + (SystemClock.elapsedRealtime() - t0) + " ms)");
        }
        CameraGate.CAMERA.release(this);
        listener.lost();
    }

    private void toast(String text) {
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(context, text, Toast.LENGTH_LONG).show());
    }

    // Session.update wants a current GL context; one with a 1 x 1 surface, and the texture for phones without hardware buffers
    private void openEgl() {
        if (eglContext != EGL14.EGL_NO_CONTEXT) {
            return;
        }
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2], count = new int[1], name = new int[1];
        EGLConfig[] configs = new EGLConfig[1];
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)
                || !EGL14.eglChooseConfig(eglDisplay, new int[] {EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE,
                        EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_NONE}, 0, configs, 0, 1, count, 0) || count[0] == 0) {
            throw new IllegalStateException("no EGL configuration");
        }
        eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        eglSurface = EGL14.eglCreatePbufferSurface(eglDisplay, configs[0], new int[] {EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            closeEgl();
            throw new IllegalStateException("no EGL context");
        }
        GLES20.glGenTextures(1, name, 0);
        texture = name[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
    }

    private void closeEgl() {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
            return;
        }
        // not eglTerminate: the display is the whole process's
        EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
        if (eglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroySurface(eglDisplay, eglSurface);
        }
        if (eglContext != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglDestroyContext(eglDisplay, eglContext);
        }
        eglSurface = EGL14.EGL_NO_SURFACE;
        eglContext = EGL14.EGL_NO_CONTEXT;
    }
}
