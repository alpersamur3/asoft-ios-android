package com.asoft.ios;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.Range;
import android.util.Size;
import android.util.SizeF;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The phone's own camera as the source behind visionOS: one stream of GPU buffers (never read by the CPU) of the camera VisionCameraPick
 * chooses, 30 a second, with every stabilization off (it moves the picture against the lens, and the view already turns it by the
 * rotation sensor). Everything runs on the handler given to start. The caller has the camera's permission. The camera is taken from
 * CameraGate before it is opened and given back once it is closed.
 */
final class VisionCamera2 implements VisionCameraSource {
    private static final String TAG = "hosted";
    /** Two are kept by the view (the one drawn and the one before), one is taken, one is the camera's to fill. */
    private static final int IMAGES = 5;

    private final Context context;
    private final double needTanX;
    private Handler handler;
    private Sink sink;
    private CameraDevice device;
    private ImageReader reader;
    private VisionCameraPick.Choice choice;
    private boolean stopped, realtime;
    /** openCamera was asked and no device or error has come back yet: the camera is not free. */
    private boolean opening;

    VisionCamera2(Context c, double needTanX) {
        context = c.getApplicationContext();
        this.needTanX = needTanX;
    }

    @Override
    public void start(Handler h, Sink s) {
        handler = h;
        sink = s;
        // ARCore may still be closing it: then this opens once it has
        if (CameraGate.CAMERA.take(this, () -> h.post(this::open))) {
            open();
        }
    }

    @SuppressLint("MissingPermission")
    private void open() {
        if (stopped) {
            return;
        }
        CameraManager m = context.getSystemService(CameraManager.class);
        try {
            choice = m == null ? null : VisionCameraPick.choose(lenses(m), needTanX);
            if (choice == null) {
                end(context.getString(R.string.vision_camera_no_back_error));
                return;
            }
            Integer source = m.getCameraCharacteristics(choice.lens.id).get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE);
            realtime = source != null && source == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME;
            Log.i(TAG, String.format(java.util.Locale.ROOT, "camera: id %s, %dx%d at %s, turned %d, half width %.3f of %.3f needed, focal %s, times %s",
                    choice.lens.id, choice.width, choice.height, choice.rate == null ? "its own rate" : choice.rate[0] + "-" + choice.rate[1],
                    choice.lens.orientation, choice.tanX(), needTanX, choice.lens.intrinsics == null ? "from the lens's data" : "calibrated or near it",
                    realtime ? "of the sensors' clock" : "of another clock"));
            reader = ImageReader.newInstance(choice.width, choice.height, ImageFormat.PRIVATE, IMAGES, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE);
            reader.setOnImageAvailableListener(this::image, handler);
            // the device's answers come on the main thread: they must arrive even when the view's thread is gone, for CameraGate
            opening = true;
            m.openCamera(choice.lens.id, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice d) {
                    if (!handler.post(() -> opened(d))) {
                        d.close();
                        CameraGate.CAMERA.release(VisionCamera2.this);
                    }
                }

                @Override
                public void onDisconnected(CameraDevice d) {
                    lost(d, context.getString(R.string.vision_camera_taken_error));
                }

                @Override
                public void onError(CameraDevice d, int error) {
                    lost(d, context.getString(R.string.vision_camera_error, error));
                }
            }, new Handler(Looper.getMainLooper()));
        } catch (Exception e) {     // CameraAccessException, and what vendors throw on their own (a disabled camera, a refused size)
            opening = false;
            end(context.getString(R.string.vision_camera_not_opened_error, e));
        }
    }

    private void opened(CameraDevice d) {
        opening = false;
        if (stopped) {
            d.close();
            CameraGate.CAMERA.release(this);
            return;
        }
        device = d;
        session();
    }

    private void lost(CameraDevice d, String why) {
        Runnable r = () -> {
            d.close();
            opening = false;
            if (stopped) {
                CameraGate.CAMERA.release(this);
            } else {
                end(why);
            }
        };
        if (!handler.post(r)) {
            d.close();
            CameraGate.CAMERA.release(this);
        }
    }

    private void session() {
        try {
            device.createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                    Collections.singletonList(new OutputConfiguration(reader.getSurface())), handler::post,
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession s) {
                            if (!stopped) {
                                repeat(s);
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession s) {
                            end(context.getString(R.string.vision_camera_stream_refused_error));
                        }
                    }));
        } catch (Exception e) {
            end(context.getString(R.string.vision_camera_no_session_error, e));
        }
    }

    private void repeat(CameraCaptureSession s) {
        try {
            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            b.addTarget(reader.getSurface());
            b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF);
            b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF);
            if (choice.rate != null) {
                b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(choice.rate[0], choice.rate[1]));
            }
            s.setRepeatingRequest(b.build(), null, handler);
        } catch (Exception e) {
            end(context.getString(R.string.vision_camera_no_pictures_error, e));
        }
    }

    private void image(ImageReader r) {
        if (stopped) {
            return;
        }
        Image i;
        try {
            i = r.acquireLatestImage();
        } catch (IllegalStateException e) {     // the view has not given any back: this one is let go
            return;
        }
        if (i == null) {
            return;
        }
        HardwareBuffer b = i.getHardwareBuffer();
        if (b == null) {
            i.close();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                i.getFence().awaitForever();
            } catch (java.io.IOException e) {
                // no fence to wait for
            }
        }
        long time = i.getTimestamp();
        if (!realtime) {        // the clock of System.nanoTime, which stands while the phone sleeps
            time += SystemClock.elapsedRealtimeNanos() - System.nanoTime();
        }
        VisionCameraPick.Choice c = choice;
        sink.picture(new Picture(b, time, c.width, c.height, c.lens.orientation, c.fx, c.fy, c.cx, c.cy, () -> {
            b.close();
            i.close();
        }));
    }

    @Override
    public void stop() {
        stopped = true;
        if (device != null) {
            device.close();
            device = null;
        }
        if (reader != null) {
            reader.close();
            reader = null;
        }
        if (!opening) {
            CameraGate.CAMERA.release(this);
        }
    }

    private void end(String why) {
        if (!stopped) {
            stop();
            handler.post(() -> sink.ended(why));
        }
    }

    private static List<VisionCameraPick.Lens> lenses(CameraManager m) throws android.hardware.camera2.CameraAccessException {
        List<VisionCameraPick.Lens> all = new ArrayList<>();
        for (String id : m.getCameraIdList()) {
            CameraCharacteristics c = m.getCameraCharacteristics(id);
            VisionCameraPick.Lens l = new VisionCameraPick.Lens();
            l.id = id;
            Integer facing = c.get(CameraCharacteristics.LENS_FACING), turned = c.get(CameraCharacteristics.SENSOR_ORIENTATION);
            l.back = facing != null && facing == CameraMetadata.LENS_FACING_BACK;
            l.orientation = turned == null ? 90 : turned;
            float[] focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            SizeF sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            Size pixels = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
            Rect active = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            StreamConfigurationMap streams = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (focal == null || focal.length == 0 || sensor == null || pixels == null || active == null || streams == null) {
                continue;
            }
            l.focalMm = focal[0];
            l.sensorWmm = sensor.getWidth();
            l.sensorHmm = sensor.getHeight();
            l.pixelW = pixels.getWidth();
            l.pixelH = pixels.getHeight();
            l.activeW = active.width();
            l.activeH = active.height();
            l.intrinsics = c.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION);
            Size[] sizes = streams.getOutputSizes(ImageFormat.PRIVATE);
            l.sizes = new int[sizes == null ? 0 : sizes.length][];
            for (int i = 0; i < l.sizes.length; i++) {
                l.sizes[i] = new int[] {sizes[i].getWidth(), sizes[i].getHeight()};
            }
            Range<Integer>[] rates = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            l.rates = new int[rates == null ? 0 : rates.length][];
            for (int i = 0; i < l.rates.length; i++) {
                l.rates[i] = new int[] {rates[i].getLower(), rates[i].getUpper()};
            }
            Log.i(TAG, String.format(java.util.Locale.ROOT, "camera: %s %s %.2f mm, sensor %.2f x %.2f mm, %d x %d of %d x %d, turned %d, half width %.3f, calibration %s",
                    id, l.back ? "back" : "front", l.focalMm, l.sensorWmm, l.sensorHmm, l.activeW, l.activeH, l.pixelW, l.pixelH, l.orientation, l.tanX(),
                    java.util.Arrays.toString(l.intrinsics)));
            all.add(l);
        }
        return all;
    }
}
