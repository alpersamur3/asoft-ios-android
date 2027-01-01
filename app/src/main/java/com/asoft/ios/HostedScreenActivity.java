package com.asoft.ios;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.Rational;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.io.InputStream;
import java.io.FileReader;
import java.io.IOException;

/**
 * The screen of the hosted system that runs (the hosted XNU mode: iOS 27 or macOS, HostedService.system): a full-screen view of
 * xnuhost's frames that sends the touches and the volume
 * keys back, over the session's sockets (HostedScreenView). Only a viewer: the guest belongs to HostedService, so
 * closing this and opening it again (or the system recreating it) reconnects, and a start is never made from here.
 *
 * visionOS's head follows the phone (HostedHeadSensor) while this screen is resumed and not the small window, unless turned off
 * with the bar's head button.
 *
 * iOS powers its display off by itself (the lock screen's idle sleep): xnuhost writes session/display-power ("1" / "0")
 * from the guest kernel's power line. While it is 0 a cover lies over the screen; a tap on it presses Home, which wakes
 * iOS's display. The bar's side button presses iOS's side button (KEY_POWER): iOS locks and its display goes off, or
 * a display that is off wakes to the lock screen. That needs the kernel of the 2026-11-23 kit, whose buttons device
 * iOS takes as its lock button; a set made before it ignores the key. With that kernel the volume keys no longer wake
 * a display that is off (as on an iPhone). Until the guest's first frame (session/ready) the boot screen (BootView) is over the picture: a ring, an animation, the stage; at
 * the first frame a round opening grows from its middle and shows iOS.
 *
 * Leaving the screen (Home, another app from Recents) keeps it on the display as a small window, Android's
 * picture-in-picture, unless the setting is off (SmallWindow says why: a visible window keeps the guest's speed). The
 * small window has no bar, takes no touches, and does not set the phone's brightness.
 */
public class HostedScreenActivity extends Activity {
    private static final String TAG = "hosted";
    private static final long POLL_MS = 300, KEY_HOLD_MS = 100, GONE_MS = 4000;
    private static final int COVER_NONE = 0, COVER_STARTING = SmallWindow.COVER_STARTING, COVER_OFF = SmallWindow.COVER_OFF;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private HostedScreenView screenView;
    private TextView cover;
    /** The boot screen over the picture while iOS starts (null when none is up); the cover below is only for iOS's display being off. */
    private BootView boot;
    private FrameLayout frame;
    /** The watch's drawn case around the picture and the cover (watchOS only; null for the others). */
    private HostedWatchCase watchCase;
    /** The drawn iPhone 5s around the picture and the cover (iOS 7 only; null for the others). */
    private HostedPhoneFrame phoneFrame;
    /** The iPhone Duo's drawn body, its picture and its fold bar (the Duo only; null for the others), and how it is folded. */
    private DuoCase duoCase;
    private DuoMode duoMode;
    /** visionOS's Digital Crown at the right edge of its landscape screen; null for every other system. */
    private HostedVisionCrown visionCrown;
    /** visionOS's head, from the phone's rotation sensor; null for every other system and on a phone without one. */
    private HostedHeadSensor head;
    /** visionOS in phone goggles; null for every other system. */
    private HostedGoggles goggles;
    /** visionOS's controllers, mice and VR remotes (HostedPad); null for every other system, whose events go as they always did. */
    private HostedPad pad;
    /** The goggles' click went down as a drag's finger at the controller's pointer. */
    private boolean aimedClick;
    /** Between onResume and onPause. */
    private boolean resumed;
    /** What the phone's camera sees, under visionOS's picture; null unless this run was started for it (HostedService.visionCamera). */
    private VisionCameraView camera;
    /** Which camera it is fed by (null with the view). */
    private VisionCameraFeed cameraFeed;
    /** The phone's cameras for iOS (a run whose engine has the camera socket; null until the screen is in front of one). */
    private HostedCamera guestCamera;
    private boolean started;
    private static final int REQ_CAMERA = 27;
    private HostedBar bar;
    /** The debug build's page with nothing running (onCreate): it does not close itself. */
    private boolean preview;
    /** The on-screen keyboard (macOS with an engine that has the keyboard device); null: none. */
    private HostedKeyboard keyboard;
    private int coverState = COVER_NONE;
    private boolean bootLooked;
    private File session;
    /** In the small window (picture-in-picture) now. */
    private boolean small;
    /** The volume keys (1 up, 2 down) held that turned the watch's crown: their release is not the guest's. */
    private int crownKeys;
    /** The window holds the phone's display on (FLAG_KEEP_SCREEN_ON is set). */
    private boolean keepsDisplayOn = true;
    /** The phone has picture-in-picture and took this screen's parameters. */
    private boolean pipHasIt;
    /** What Android was last told about the small window: whether to make it on leaving, and its shape. */
    private boolean pipSent, pipWant;
    private int pipNum, pipDen;
    /** Uptime (ms) when the guest was first seen gone; 0 while it runs. */
    private long goneSince;
    /** macOS's way back (HostedBackView) over everything while its run goes down; null when none plays. */
    private HostedBackView back;
    /** Uptime (ms) when the window was asked to turn back to portrait before closing; 0: not asked. */
    private long turnedAt;
    /** This screen saw the run up with its picture drawn (its "ready" while no stop was asked): only such a run has a way back. */
    private boolean sawRun;
    /** The view's size (width * 100000 + height) for which the other screen's hint was shown; 0: for none yet. */
    private long otherScreenTold;
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (screenView == null) {
                return;
            }
            pollCover();
            pollBrightness();
            pollSmallWindow();
            pollOtherScreen();
            pollGuest();
            pollCamera();
            pollPointer();
            if (goggles != null) {
                goggles.poll();
            }
            if (watchCase != null) {
                watchCase.setFrame(screenView.frameWidth(), screenView.frameHeight());
            }
            if (duoCase != null) {
                duoCase.look();
            }
            keepThumb(false);
            ui.postDelayed(this, POLL_MS);
        }
    };

    // session/mouse: the guest drives xnuhost's pointer device (mouse=1), so a mouse goes as a pointer. Never visionOS's.
    private void pollPointer() {
        boolean vision = HostedService.system().vision(), hover = vision && HostedService.visionHover();
        boolean own = vision && HostedPrefs.visionOwnPointer(this);     // Settings > Controller
        // visionOS: no mouse device. A kernel that takes a hovering contact lets its pointer follow the app's
        screenView.setPointerReady(session != null && new File(session, "mouse").exists() && !vision);
        screenView.setHover(hover && own);
        screenView.setCrownDevice(vision && HostedService.visionCrown());
        if (vision && bar != null) {
            bar.controller(HostedPad.first() != null || preview && getIntent().getBooleanExtra("pad", false));
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // A start while the phone sleeps wakes the screen: a top app behind a dark screen is frozen (its child
        // processes stop in do_freezer_trap), and the guest is the app's own child.
        setTurnScreenOn(true);
        setShowWhenLocked(true);
        // the debug build only: `am start ... --ez preview true` shows the page with nothing running (the bar on an emulator)
        preview = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 && getIntent().getBooleanExtra("preview", false);
        if (!HostedService.running() && !preview) {
            // a restore from Recents after the guest ended: nothing to show, and nothing to start from here
            Toast.makeText(this, getString(R.string.hosted_screen_not_running_toast, HostedService.system().name), Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        // the system that runs (one hosted system at a time): iOS 27's folder or macOS's
        session = HostedRun.session(HostedRun.root(this, HostedService.system()));
        // macOS is landscape, the others stay portrait as the manifest says; the manifest's configChanges (orientation|screenSize)
        // keep this activity, and with it the guest's screen, alive through the turn
        duoMode = HostedService.system().duo() ? DuoMode.of(this) : null;
        int want = duoMode != null ? duoMode.orientation()
                : HostedOrientation.forSet(HostedService.system(), HostedRun.image(HostedRun.root(this, HostedService.system())));
        if (getRequestedOrientation() != want) {
            setRequestedOrientation(want);
        }
        // an iPhone's picture takes its edge gestures from a finger near the edge; a Mac's and a watch's do not
        HostedSystem shown = HostedService.system();
        boolean overCamera = shown.vision() && HostedService.visionCamera();
        if (shown.vision()) {
            Log.i("hosted", "visionOS's screen: " + (overCamera ? "over the phone's camera" : "its own room"));
        }
        screenView = new HostedScreenView(this, session, shown == HostedSystem.MACOS, shown.edgeGestures(), overCamera);
        cover = makeCover();
        frame = new FrameLayout(this);
        if (HostedService.system().watch()) {
            // the watch is shown in its case, with the crown and the side button; the picture and the cover are laid out at its screen
            watchCase = new HostedWatchCase(this, new HostedWatchCase.Actions() {
                @Override
                public void crownTap() {
                    homeAction();
                }

                @Override
                public void crownHold(boolean down) {
                    if (screenView != null) {
                        screenView.sendKey(HostedInputLink.KEY_HOMEPAGE, down);
                    }
                }

                @Override
                public boolean crownTurn(int units) {
                    return screenView != null && screenView.crown(units);
                }

                @Override
                public void sideTap() {
                    sideAction();
                }

                @Override
                public void sideHold(boolean down) {
                    if (screenView != null) {
                        screenView.sendKey(HostedInputLink.KEY_POWER, down);
                    }
                }
            });
            watchCase.addView(screenView, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            watchCase.addView(cover, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            frame.addView(watchCase, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else if (HostedService.system().ios7() || preview && getIntent().getBooleanExtra("ios7", false)) {
            phoneFrame = new HostedPhoneFrame(this, this::homeButton);
            phoneFrame.addView(screenView, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            phoneFrame.addView(cover, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            frame.addView(phoneFrame, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else if (shown.duo()) {
            makeDuo();
        } else {
            if (overCamera) {
                cameraFeed = new VisionCameraFeed(() -> new VisionCamera2(this, VisionCameraWarp.GUEST_TAN_X), VisionWalkCamera::new);
                camera = new VisionCameraView(this, getWindowManager().getDefaultDisplay(),
                        new File(session, "camera-tune"),
                        why -> Toast.makeText(this, getString(R.string.hosted_screen_camera_stopped_toast, why), Toast.LENGTH_LONG).show());
                frame.addView(camera, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            frame.addView(screenView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            frame.addView(cover, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        if (shown.vision()) {
            // visionOS: the guest's frame fills the landscape window (as macOS's does: no case, no band); its Digital Crown (Home, Adjust
            // Immersion) is a bar at the right edge, above the cover so that it works while the guest starts
            visionCrown = new HostedVisionCrown(this, new HostedVisionCrown.Actions() {
                @Override
                public void crownTap() {
                    homeAction();
                }

                @Override
                public void crownHold(boolean down) {
                    if (screenView != null) {
                        screenView.sendKey(HostedInputLink.KEY_HOMEPAGE, down);
                    }
                }

                @Override
                public boolean crownTurn(int units) {
                    return screenView != null && screenView.crown(units);
                }
            });
            frame.addView(visionCrown, new FrameLayout.LayoutParams(Math.round(HostedVisionCrown.WIDTH_DP * getResources().getDisplayMetrics().density),
                    Math.round(HostedVisionCrown.HEIGHT_DP * getResources().getDisplayMetrics().density), Gravity.END | Gravity.CENTER_VERTICAL));
        }
        if (HostedService.system() == HostedSystem.MACOS && engineTakesKeys()) {
            HostedScreenView v = screenView;
            keyboard = new HostedKeyboard(this, frame, v::sendKey);
            v.onLift(keyboard::clicked);
        }
        if (shown.vision()) {
            HostedScreenView v = screenView;
            v.vision();
            head = HostedHeadSensor.create(this, getWindowManager().getDefaultDisplay(), v.headSink());
            if (head != null) {
                head.setWalkPicture(camera != null ? VisionWalkCamera.MIN_TEXTURE : 0);
                head.onWalkFails(() -> {
                    updateCamera();
                    padWalking();
                });
            }
            goggles = makeGoggles(v);
        }
        if (PadMap.forSystem(shown)) {
            pad = makePad(screenView);
        }
        // above the cover: the bar's buttons work while iOS's display is off or it is starting
        bar = new HostedBar(this, new HostedBar.Actions() {
            @Override
            public void home() {
                homeAction();
            }

            @Override
            public void sideButton() {
                sideAction();
            }

            @Override
            public void touchLock(boolean locked) {
                if (screenView != null) {
                    screenView.setTouchLocked(locked);
                }
            }

            @Override
            public void keyboard() {
                if (keyboard != null) {
                    keyboard.toggle();
                }
            }

            @Override
            public void recentre() {
                if (head != null) {
                    head.recentre();
                }
                if (pad != null) {
                    pad.recentred();
                }
            }

            @Override
            public void headTracking(boolean on) {
                updateHead();
                if (!on && head != null) {
                    stillPose(screenView);
                }
            }

            @Override
            public void goggles() {
                if (goggles != null) {
                    goggles.enter(frame, screenView);
                }
            }

            @Override
            public void sensitivity() {
                int w = screenView.frameWidth(), h = screenView.frameHeight();
                HostedSensitivity.show(HostedScreenActivity.this, HostedPad.first(), h > 0 ? (double) w / h : 0);
            }
        }, keyboard != null, head != null);
        frame.addView(bar.view(), bar.layoutParams());
        frame.addOnLayoutChangeListener((v, l, t, r, b2, ol, ot, or, ob) -> {
            if (b2 - t != ob - ot) {
                bar.place();
            }
        });
        bar.view().post(bar::place);
        if (watchCase != null) {
            // the watch's case keeps clear of the bar on its left
            bar.view().addOnLayoutChangeListener((v, l, t, r, b2, ol, ot, or, ob) -> watchCase.setBarWidth(r - l));
        }
        setContentView(frame);
        applySystemBars();
        if (preview) {
            // no picture to show: the surface would lie black over everything in an emulator's screenshot
            screenView.setVisibility(View.INVISIBLE);
            frame.setBackgroundColor(getIntent().getIntExtra("ground", 0xff3a6ea5));
        }
        pipHasIt = getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
        small = isInPictureInPictureMode();
        if (watchCase != null) {
            watchCase.setPlain(small);
        }
        if (duoCase != null) {
            duoCase.setPlain(small);
        }
        if (small) {
            bar.view().setVisibility(View.GONE);
            if (visionCrown != null) {
                visionCrown.setVisibility(View.GONE);
            }
        }
        showPhoneFrame();
        pollCover();
        pollSmallWindow();
        ui.post(poll);
        String check = preview ? getIntent().getStringExtra("camera") : null;
        if (check != null) {
            // the debug build's page: the Android side of the camera alone, its frames counted for five seconds (HostedCamera.check)
            guestCamera = new HostedCamera(getApplicationContext(), getWindowManager().getDefaultDisplay(), null, this::askCamera);
            guestCamera.check("back".equals(check) ? HostedCameraWire.WIDE : HostedCameraWire.FRONT, 5);
        }
        Log.i(TAG, "screen: showing " + session.getPath());
    }

    private HostedGoggles makeGoggles(HostedScreenView v) {
        final HostedScreenView screen = v;
        return new HostedGoggles(this, v, new HostedGoggles.Host() {
            @Override
            public void gogglesClick(boolean down) {
                if (down) {
                    if (pad != null && pad.pinching()) {
                        return;         // the controller's finger is down: a second one would be a second hand
                    }
                    double[] at = pad == null ? null : pad.aim();
                    aimedClick = at != null;
                    if (at != null) {
                        v.drag(MotionEvent.ACTION_DOWN, at[0], at[1]);
                        return;
                    }
                }
                if (!down && aimedClick) {
                    aimedClick = false;
                    v.drag(MotionEvent.ACTION_UP, 0.5, 0.5);
                    return;
                }
                v.click(down);
            }

            @Override
            public void gogglesHome() {
                homeAction();
            }

            @Override
            public double[] gogglesPose() {
                return gogglesHead() ? head.pose() : null;
            }

            @Override
            public void gogglesDrag(int action, double u, double v) {
                screen.drag(action, u, v);
            }

            @Override
            public void gogglesLens(float[] params) {
                if (camera != null) {
                    camera.setLens(params);
                }
                if (pad != null) {
                    pad.lens(params);
                }
            }

            @Override
            public void gogglesRecentre() {
                if (head != null) {
                    head.recentre();
                }
                if (pad != null) {
                    pad.recentred();
                }
            }

            @Override
            public boolean gogglesHead() {
                return head != null && HostedPrefs.headTracking(HostedScreenActivity.this);
            }

            @Override
            public void gogglesShown(boolean on) {
                int over = on || small ? View.GONE : View.VISIBLE;
                bar.view().setVisibility(over);
                visionCrown.setVisibility(over);
                if (over == View.VISIBLE) {
                    bar.view().post(bar::place);
                }
                // a head that leans must not turn the picture over: the way the phone lies now stays while it is in the goggles
                setRequestedOrientation(on ? ActivityInfo.SCREEN_ORIENTATION_LOCKED : HostedOrientation.forSet(HostedService.system(),
                        HostedRun.image(HostedRun.root(HostedScreenActivity.this, HostedService.system()))));
                if (pad != null) {
                    pad.goggles(on);
                }
            }
        });
    }

    private boolean sensorMovesHead() {
        return head != null && HostedPrefs.headTracking(this);
    }

    /** The head as the controller left it, where no sensor moves it: its turn, and where it walked to. */
    private void stillPose(HostedScreenView v) {
        double yaw = pad == null ? 0 : pad.yaw(), pitch = pad == null ? 0 : pad.pitch();
        double x = pad == null ? 0 : pad.walkX(), z = pad == null ? 0 : pad.walkZ();
        if (head != null) {
            head.sendStill(yaw, pitch, x, z);
            return;
        }
        double[] q = PadTurn.quaternion(yaw, pitch);
        int qw = HostedHeadPose.fixed(q[0]), qx = HostedHeadPose.fixed(q[1]), qy = HostedHeadPose.fixed(q[2]), qz = HostedHeadPose.fixed(q[3]);
        if (x != 0 || z != 0) {
            v.headSink().pose(qw, qx, qy, qz, HostedHeadPose.fixed(x), 0, HostedHeadPose.fixed(z));
        } else {
            v.headPose(qw, qx, qy, qz);
        }
    }

    private HostedPad makePad(HostedScreenView v) {
        return new HostedPad(this, frame, v, new HostedPad.Host() {
            @Override
            public void home() {
                homeAction();
            }

            @Override
            public void recentre() {
                if (head != null) {
                    head.recentre();
                }
            }

            @Override
            public boolean guestAwake() {
                return coverState == COVER_NONE;
            }

            @Override
            public boolean guestAsleep() {
                return coverState == COVER_OFF;
            }

            @Override
            public void look(double yaw, double pitch) {
                if (head != null) {
                    head.look(yaw, pitch);
                }
                // no sensor moves the head: the controller's turn and place are the whole pose
                if (!sensorMovesHead()) {
                    stillPose(v);
                }
            }

            @Override
            public void walk(double x, double z) {
                if (head != null) {
                    head.walked(x, z);
                }
                if (!sensorMovesHead()) {
                    stillPose(v);
                }
            }

            @Override
            public boolean canWalk() {
                return HostedWalkMode.engineTakesPosition(HostedRun.runtimeJson(HostedScreenActivity.this));
            }

            @Override
            public double[] ahead() {
                double[] q = sensorMovesHead() ? head.pose() : null;
                return q == null ? null : PadWalk.ahead(q);
            }

            @Override
            public void sideBar() {
                if (bar != null) {
                    bar.toggle();
                }
            }

            @Override
            public void goggles() {
                if (goggles == null) {
                    return;
                }
                if (goggles.on()) {
                    goggles.leave();
                } else {
                    goggles.enter(frame, v);
                }
            }
        });
    }

    /**
     * iOS's camera is the phone's only while this screen is in front: not from the small window, not behind another app, and not once
     * the run goes down.
     */
    private void pollCamera() {
        boolean on = started && !small && !preview && HostedService.hasCamera() && !going();
        if (on && guestCamera == null) {
            guestCamera = new HostedCamera(getApplicationContext(), getWindowManager().getDefaultDisplay(), new File(session, "camera.sock").getPath(),
                    this::askCamera);
        }
        if (guestCamera != null && !preview) {
            guestCamera.front(on);
        }
    }

    // from the camera's thread, when iOS first opens a camera
    private void askCamera() {
        ui.post(() -> requestPermissions(new String[] {android.Manifest.permission.CAMERA}, REQ_CAMERA));
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (code == REQ_CAMERA && guestCamera != null) {
            guestCamera.answered(results.length == 0 ? null : (Boolean) (results[0] == PackageManager.PERMISSION_GRANTED));
        }
    }

    private boolean engineTakesKeys() {
        try (InputStream in = getAssets().open("hosted/runtime.json")) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] part = new byte[4096];
            for (int n; (n = in.read(part)) > 0; ) {
                out.write(part, 0, n);
            }
            return HostedRun.engineHas(new String(out.toByteArray(), StandardCharsets.UTF_8), "keyboard");
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** The iPhone Duo: its body around the picture, folded by the fold bar or by the phone's own hinge (DuoMode). */
    private void makeDuo() {
        final HostedScreenView v = screenView;
        File root = HostedRun.root(this, HostedSystem.DUO);
        final int innerTurn = DuoMode.innerTurn(readSmall(new File(root, "inner-turn")));
        String foldSock = new File(HostedRun.session(root), "fold.sock").getPath();
        duoCase = new DuoCase(this, screenView, cover, foldSock, innerTurn, new DuoCase.Guest() {
            @Override
            public void fold(int centidegrees) {
                v.fold(centidegrees);
            }

            @Override
            public void bar(boolean upright, float at) {
                if (bar != null) {
                    bar.across(upright, Math.round(at));
                }
            }

            @Override
            public void rests(float angle) {
                DuoMode.keepSent(HostedScreenActivity.this, angle);
                if (duoMode.way != DuoMode.Way.ONE) {
                    DuoMode.keepAngle(HostedScreenActivity.this, angle);
                }
                Log.i(TAG, "duo: the hinge rests at " + Math.round(angle) + " degrees");
            }

            @Override
            public boolean showing(boolean inner) {
                return v.connected() && v.showsFrame() && (v.shownWidth() > v.shownHeight()) == inner;
            }

            @Override
            public int[] pictureAt() {
                return v.pictureAt();
            }

            @Override
            public void touch(int action, int id, int x, int y) {
                v.frameTouch(action, id, x, y);
            }

            @Override
            public void touchFrame() {
                v.frameEnd();
            }

            @Override
            public void touchCancel() {
                v.cancelTouches();
            }
        });
        // (the case is told on the UI thread)
        v.duo(p -> ui.post(() -> {
            if (duoCase != null) {
                duoCase.lit(p);
            }
        }), (w, h) -> DuoMode.turn(w, h, innerTurn));
        float start = duoMode.startAngle(this);
        duoCase.begin(duoMode.drawn(), DuoMode.sent(this), start);
        Log.i(TAG, "duo: " + duoMode.label() + ", the hinge goes from " + Math.round(DuoMode.sent(this)) + " to " + Math.round(start) + " degrees, the inner frame is turned by " + innerTurn);
        frame.addView(duoCase, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private final android.hardware.SensorEventListener hinge = new android.hardware.SensorEventListener() {
        @Override
        public void onSensorChanged(android.hardware.SensorEvent e) {
            if (duoCase != null) {
                duoCase.hinge(e.values[0]);
            }
        }

        @Override
        public void onAccuracyChanged(android.hardware.Sensor s, int accuracy) {
        }
    };

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        if (duoMode != null) {
            DuoMode now = DuoMode.of(this);
            if (now.way != duoMode.way || now.screen != duoMode.screen) {
                recreate();             // chosen in Details while this screen stood behind
                return;
            }
        }
        if (duoMode != null && duoMode.way == DuoMode.Way.HINGE && Build.VERSION.SDK_INT >= 30) {
            android.hardware.SensorManager m = getSystemService(android.hardware.SensorManager.class);
            m.registerListener(hinge, m.getDefaultSensor(android.hardware.Sensor.TYPE_HINGE_ANGLE), android.hardware.SensorManager.SENSOR_DELAY_GAME);
        }
        if (duoCase != null) {
            duoCase.shown(true);
        }
    }

    @Override
    protected void onStop() {
        started = false;
        if (preview && guestCamera != null) {
            guestCamera.release();
            guestCamera = null;
        }
        pollCamera();
        if (duoCase != null) {
            DuoMode.keepSent(this, duoCase.angle());
            duoCase.shown(false);
        }
        if (duoMode != null) {
            getSystemService(android.hardware.SensorManager.class).unregisterListener(hinge);
        }
        super.onStop();
    }

    // Black, so the panel shows nothing while there is no picture; it takes every touch (none reaches the guest).
    private TextView makeCover() {
        TextView c = new TextView(this);
        c.setBackgroundColor(Color.BLACK);
        c.setTextColor(Color.rgb(110, 110, 110));
        c.setTextSize(SmallWindow.textSize(false, 16));
        c.setGravity(Gravity.CENTER);
        c.setText(SmallWindow.coverText(COVER_OFF, false, HostedService.system()));
        c.setVisibility(View.GONE);
        c.setClickable(true);                 // it swallows the touches while it is up, whatever it says
        c.setOnClickListener(v -> {
            if (coverState == COVER_OFF) {
                wakeGuest();
            }
        });
        return c;
    }

    private void pollCover() {
        // while the way back plays (or is about to), the cover stays as it was: the session's files of a run that goes down are
        // no start to show
        if (cover == null || back != null || backDue()) {
            return;
        }
        if (preview && getIntent().hasExtra("ground")) {
            // the debug page over a plain ground: no boot screen in front of it
            cover.setVisibility(View.GONE);
            return;
        }
        // a missing display-power file is "on": xnuhost writes it only at the guest's first change and removes it at its start
        // "ready" counts only from the run's own clearing of the session folder: until then it may be the run before's
        boolean ready = HostedService.sessionIsThisRuns() && new File(session, "ready").exists();
        if (ready && !going()) {
            sawRun = true;
        }
        boolean off = "0".equals(readSmall(new File(session, "display-power")));
        int want = !ready ? COVER_STARTING : off ? COVER_OFF : COVER_NONE;
        if (!bootLooked) {
            bootLooked = true;
            if (want == COVER_NONE && going() && boot == null && BootView.leftUnopened()) {
                // the screen was left during the boot and iOS has drawn since: a first start may still be making its app database
                makeBoot();
                boot.open();
            }
        }
        if (want == coverState) {
            return;
        }
        int before = coverState;
        coverState = want;
        if (duoCase != null) {
            duoCase.asleep(want == COVER_OFF);
        }
        coverSince = SystemClock.uptimeMillis();
        if (want == COVER_NONE) {
            homeGuard.shown(coverSince);
        }
        showCover();
        showBoot(before);
        keepDisplay();
        updateHead();                               // the cameras wait for the guest's picture
        Log.i(TAG, "screen: cover " + (want == COVER_NONE ? "hidden" : want == COVER_OFF ? "shown: " + HostedService.system().shortName + "'s display is off" : "shown: starting"));
    }

    /**
     * The boot screen follows the start: made when the state becomes "starting" (never when iOS already runs as this opens),
     * opened onto iOS's first picture when it leaves it. A start that begins while the last one's opening still runs
     * replaces it.
     */
    private void showBoot(int before) {
        if (coverState == COVER_STARTING && HostedService.system().bootScreen()) {
            if (boot != null) {
                dropBoot();
            }
            makeBoot();
        } else if (before == COVER_STARTING && boot != null) {
            boot.open();
        }
    }

    private void makeBoot() {
        boot = new BootView(this, new File(HostedRun.out(HostedRun.root(this, HostedService.system())), HostedRun.LOG), HostedService.system(), v -> {
            if (boot == v) {
                boot = null;
            }
        });
        boot.setSmall(small);
        if (phoneFrame != null) {
            // in the phone's screen, the frame around it
            phoneFrame.addView(boot, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return;
        }
        int at = bar == null ? -1 : frame.indexOfChild(bar.view());
        frame.addView(boot, at, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void dropBoot() {
        BootView old = boot;
        boot = null;
        if (old != null) {
            old.release();
            ((ViewGroup) old.getParent()).removeView(old);
        }
    }

    /** The frame's choice as it is now, and the small window's picture alone. */
    private void showPhoneFrame() {
        if (phoneFrame != null) {
            int f = HostedPrefs.phoneFrame(this);
            phoneFrame.setFinish(f == HostedPrefs.PHONE_FRAME_OFF ? -1 : f);
            phoneFrame.setPlain(small);
        }
    }

    /** The cover as its state and the window's size ask: hidden, or its words in the size that fits. Only iOS's display being off has one, and a start without a boot screen. */
    private void showCover() {
        if (cover == null) {
            return;
        }
        // a start without a boot screen says that it is starting
        boolean words = coverState == COVER_OFF || coverState == COVER_STARTING && !HostedService.system().bootScreen();
        if (words) {
            cover.setTextSize(SmallWindow.textSize(small, 16));
            cover.setText(SmallWindow.coverText(coverState, small, HostedService.system()));
        }
        cover.setVisibility(words ? View.VISIBLE : View.GONE);
    }

    /** FLAG_KEEP_SCREEN_ON as SmallWindow.keepsDisplayOn says: always on the full screen, in the small window while iOS's display is on. */
    private void keepDisplay() {
        boolean keep = SmallWindow.keepsDisplayOn(small, coverState == COVER_OFF);
        if (keep == keepsDisplayOn) {
            return;
        }
        keepsDisplayOn = keep;
        if (keep) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        Log.i(TAG, "screen: the window " + (keep ? "holds the phone's display on" : "lets the phone's display sleep"));
    }

    /**
     * iOS's brightness slider on this window (xnuhost's overlay mode publishes it as session/brightness, HostedOverlay): the
     * phone's own while iOS's display is off or at its lowest level.
     */
    private float brightness = -2f;

    private void pollBrightness() {
        float want = SmallWindow.brightness(small,
                HostedOverlay.windowBrightness(readSmall(new File(session, HostedOverlay.BRIGHTNESS)), coverState == COVER_OFF));
        if (duoCase != null) {
            // the Duo is drawn as a thing on this screen: its screens go dark, not the whole window with the bars
            duoCase.dim(duoCase.dims() ? want : -1f);
            want = duoCase.dims() ? -1f : want;
        }
        if (want == brightness) {
            return;
        }
        brightness = want;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = want < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE : want;
        getWindow().setAttributes(lp);
        Log.i(TAG, "screen: window brightness " + (want < 0 ? "the phone's own" : String.format(java.util.Locale.ROOT, "%.3f", want)));
    }

    // ---- the small window (picture-in-picture, SmallWindow) -----------------------------------------------------------

    private boolean smallWindowWanted() {
        return SmallWindow.wanted(HostedPrefs.smallWindow(this), pipHasIt, HostedService.running());
    }

    private PictureInPictureParams smallWindowParams(boolean want, int[] aspect) {
        PictureInPictureParams.Builder b = new PictureInPictureParams.Builder().setAspectRatio(new Rational(aspect[0], aspect[1]));
        if (Build.VERSION.SDK_INT >= 31) {
            // Android 12 and later make the window themselves when the screen is left, in one motion with the Home gesture
            b.setAutoEnterEnabled(want);
        }
        return b.build();
    }

    /**
     * A foldable that was folded or unfolded since the start, or a size set for another screen: iOS keeps the frame it
     * started with (xnuhost fixes it at the start) and sits in a strip of this screen (HostedDisplay.otherScreen). Said
     * once for each size this view takes, and only while iOS shows a picture in the full window.
     */
    private void pollOtherScreen() {
        if (screenView == null || small || duoCase != null || !HostedService.RUNNING.equals(HostedService.state())) {
            return;             // (the Duo's panels have their own shapes on every phone)
        }
        int w = screenView.getWidth(), h = screenView.getHeight();
        long key = w * 100000L + h;
        if (key == otherScreenTold || !HostedDisplay.otherScreen(HostedService.system(), screenView.frameWidth(), screenView.frameHeight(), w, h)) {
            return;
        }
        otherScreenTold = key;
        Toast.makeText(this, HostedPrefs.otherScreenHint(HostedService.system()), Toast.LENGTH_LONG).show();
    }

    /**
     * Tells Android the small window's shape (the frame's) and whether to make it when the screen is left; sent again
     * only when one of the two changed (the setting, the guest ending, the frame's size from xnuhost's hello).
     */
    private void pollSmallWindow() {
        if (screenView == null || !pipHasIt) {
            return;
        }
        boolean want = smallWindowWanted();
        int[] a = SmallWindow.aspect(screenView.shownWidth(), screenView.shownHeight());
        if (pipSent && want == pipWant && a[0] == pipNum && a[1] == pipDen) {
            return;
        }
        try {
            setPictureInPictureParams(smallWindowParams(want, a));
            pipSent = true;
            pipWant = want;
            pipNum = a[0];
            pipDen = a[1];
            Log.i(TAG, "screen: small window " + (want ? "on leaving, " : "not made, ") + a[0] + ":" + a[1]);
        } catch (RuntimeException e) {
            // Android takes no picture-in-picture for this screen here: it is left as before, with no window
            pipHasIt = false;
            Log.i(TAG, "screen: no small window on this phone: " + e);
        }
    }

    // Android 11 and older have no auto-enter: the screen asks for the small window when the user leaves it.
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (guestCamera != null && guestCamera.asking()) {
            return;             // Android's question about the camera is over the screen: nobody left it
        }
        if (Build.VERSION.SDK_INT >= 31 || screenView == null || !smallWindowWanted() || isInPictureInPictureMode()) {
            return;
        }
        try {
            boolean in = enterPictureInPictureMode(
                    smallWindowParams(true, SmallWindow.aspect(screenView.shownWidth(), screenView.shownHeight())));
            Log.i(TAG, "screen: small window asked for on leaving: " + in);
        } catch (RuntimeException e) {
            Log.i(TAG, "screen: no small window: " + e);
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inSmallWindow, Configuration newConfig) {
        super.onPictureInPictureModeChanged(inSmallWindow, newConfig);
        small = inSmallWindow;
        if (screenView == null) {
            return;
        }
        pollCamera();
        if (watchCase != null) {
            watchCase.setPlain(inSmallWindow);      // the small window shows the picture alone
        }
        showPhoneFrame();
        if (duoCase != null) {
            duoCase.setPlain(inSmallWindow);
        }
        if (inSmallWindow && keyboard != null) {
            keyboard.hide();
        }
        if (inSmallWindow && goggles != null) {
            goggles.leave();
        }
        updateHead();
        // the bar's buttons could not be touched in the small window, and would cover a third of it
        bar.view().setVisibility(inSmallWindow ? View.GONE : View.VISIBLE);
        if (inSmallWindow) {
            bar.closeQuestion();
        }
        if (visionCrown != null) {
            visionCrown.setVisibility(inSmallWindow ? View.GONE : View.VISIBLE);
        }
        if (!inSmallWindow) {
            bar.view().post(bar::place);
        }
        showCover();
        if (boot != null) {
            boot.setSmall(inSmallWindow);
        }
        keepDisplay();
        pollBrightness();
        if (inSmallWindow && HostedPrefs.smallWindowFirstTime(this)) {
            Toast.makeText(this, SmallWindow.firstTimeToast(HostedService.system().name), Toast.LENGTH_LONG).show();
        }
        Log.i(TAG, "screen: " + (inSmallWindow ? "in the small window" : "back from the small window"));
    }

    /**
     * The guest ended (the stop from the notification, a crash): this screen has nothing left to show. macOS's screen plays its way
     * back from the moment the run goes down (HostedBackView, not in the small window or over a boot that never drew) and closes when
     * it has played, after the window turned back to portrait under its last picture, so that the home page comes back upright. The
     * other systems' screens close GONE_MS after the guest is gone, as before.
     */
    private void pollGuest() {
        long now = SystemClock.uptimeMillis();
        if (backDue()) {
            showBack();
        } else if (!going() && back != null) {
            // a run is up again (a start from the home page while the way back played): its boot and picture, not the way back
            dropBack();
            if (turnedAt != 0) {
                turnedAt = 0;
                setRequestedOrientation(HostedOrientation.forSet(HostedService.system(), HostedRun.image(HostedRun.root(this, HostedService.system()))));
            }
        }
        if (HostedService.running() || preview) {
            goneSince = 0;
            return;
        }
        if (goneSince == 0) {
            goneSince = now;
            if (back != null) {
                back.gone();
            }
            return;
        }
        if (back == null ? now - goneSince <= GONE_MS : !back.done()) {
            return;
        }
        boolean portrait = getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
        if (back != null && !portrait && turnedAt == 0) {
            // the window turns under the way back's last picture; the home page under it then comes back portrait
            turnedAt = now;
            setRequestedOrientation(HostedOrientation.PORTRAIT);
            Log.i(TAG, "screen: the way back has played; turning back to portrait before closing");
            return;
        }
        if (back != null && !portrait && now - turnedAt < TURN_WAIT_MS) {
            return;
        }
        Log.i(TAG, "screen: the guest ended, closing" + (back != null ? " after the way back" : ""));
        finish();
    }

    /** At most this long for the window's turn to portrait before the screen closes anyway. */
    private static final long TURN_WAIT_MS = 1500;

    /** The run goes down: a stop was asked for, or it has ended. */
    private static boolean going() {
        return !HostedService.running() || HostedService.STOPPING.equals(HostedService.state());
    }

    /**
     * The way back is to start now: a run this screen saw up goes down on the full screen, over a picture it drew (not over its
     * boot). A start the service refused, or a screen opened again after the run ended, has no way back: it closes as before.
     */
    private boolean backDue() {
        return sawRun && back == null && !small && boot == null && coverState != COVER_STARTING
                && HostedBackView.wanted(HostedService.system()) && going();
    }

    /** The way back over the picture and the bar (the bar's buttons have nothing to press any more). */
    private void showBack() {
        back = new HostedBackView(this, HostedService.system());
        frame.addView(back, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        bar.view().setVisibility(View.GONE);
        if (visionCrown != null) {
            visionCrown.setVisibility(View.GONE);
        }
        if (keyboard != null) {
            keyboard.hide();
        }
        Log.i(TAG, "screen: " + HostedService.system().name + " goes down: the way back plays");
    }

    private void dropBack() {
        HostedBackView old = back;
        back = null;
        if (old != null) {
            old.release();
            frame.removeView(old);
        }
        if (!small) {
            bar.view().setVisibility(View.VISIBLE);
            bar.view().post(bar::place);
        }
    }

    /** The bar's Home (and Android's back on iOS 7): iOS's display off, it wakes (Home key); starting, nothing; else the swipe up from the bottom edge. */
    private void homeAction() {
        if (screenView == null) {
            return;
        }
        if (coverState == COVER_OFF) {
            wakeGuest();
        } else if (coverState == COVER_NONE && HostedService.system().homeKey()) {
            if (HostedService.system().vision() && !homeGuard.press(SystemClock.uptimeMillis(), screenView.covered())) {
                Log.i(TAG, "screen: Home: not sent, visionOS has not answered the press before yet");
                Toast.makeText(this, R.string.hosted_screen_home_opening_toast, Toast.LENGTH_SHORT).show();
                return;
            }
            // no swipe up: the watch's Home is the Digital Crown's press, iOS 7's the Home button; both are the home key
            pressKey(HostedInputLink.KEY_HOMEPAGE);
            Log.i(TAG, "screen: Home: home key sent (" + HostedService.system().name + ")");
        } else if (coverState == COVER_NONE) {
            screenView.swipeHome();
            Log.i(TAG, "screen: bar Home: swipe up sent");
        }
    }

    /**
     * The drawn phone's Home button, down and up with the finger, the key the bar's Home presses. Not while iOS shows no picture:
     * then it does what the bar's Home does (wakes a display that is off).
     */
    private void homeButton(boolean down) {
        if (screenView == null) {
            return;
        }
        if (coverState == COVER_NONE) {
            screenView.sendKey(HostedInputLink.KEY_HOMEPAGE, down);
        } else if (down) {
            homeAction();
        } else {
            screenView.sendKey(HostedInputLink.KEY_HOMEPAGE, false);     // a press that began on the picture is let go
        }
    }

    /** The bar's side button: one short press of iOS's own (it locks, or wakes a display that is off); starting, nothing. */
    private void sideAction() {
        if (screenView == null || coverState == COVER_STARTING) {
            return;
        }
        boolean off = coverState == COVER_OFF;
        if (off && HostedService.system().ios16()) {
            wakeSixteen(true);
            cover.setText(SmallWindow.wakingText(HostedService.system()));
            return;
        }
        pressKey(HostedInputLink.KEY_POWER);
        if (off) {
            cover.setText(SmallWindow.wakingText(HostedService.system()));
        }
        Log.i(TAG, "screen: bar side button: sent with iOS's display " + (off ? "off" : "on"));
    }

    private void wakeGuest() {
        if (screenView == null) {
            return;
        }
        if (HostedService.system().ios16()) {
            wakeSixteen(false);
            cover.setText(SmallWindow.wakingText(HostedService.system()));
            return;
        }
        pressKey(HostedInputLink.KEY_HOMEPAGE);
        cover.setText(SmallWindow.wakingText(HostedService.system()));
        Log.i(TAG, "screen: cover tapped: Home sent");
    }

    /**
     * Wakes iOS 16's sleeping display (it sleeps about two minutes after the last touch and tells xnuhost, which writes
     * session/display-power; the cover is up then). A touch wakes it: a tap on the lock screen's clock (HostedGesture.wakeTap). If the
     * display is still off after HostedGesture.WAKE_RETRY_MS the side key (KEY_POWER) is pressed, and after as long again the Home
     * key, each only while the display is still off (a power press on a display that is on would lock it). With @powerFirst (the
     * bar's side button) the order is the key first, then the tap.
     */
    private void wakeSixteen(boolean powerFirst) {
        final HostedScreenView v = screenView;
        if (powerFirst) {
            pressKey(HostedInputLink.KEY_POWER);
        } else {
            v.wakeTap();
        }
        ui.postDelayed(() -> {
            if (screenView == v && coverState == COVER_OFF) {
                if (powerFirst) {
                    v.wakeTap();
                } else {
                    pressKey(HostedInputLink.KEY_POWER);
                }
                Log.i(TAG, "screen: iOS 16's display still off: " + (powerFirst ? "tap" : "side key") + " sent");
                ui.postDelayed(() -> {
                    if (screenView == v && coverState == COVER_OFF) {
                        pressKey(HostedInputLink.KEY_HOMEPAGE);
                        Log.i(TAG, "screen: iOS 16's display still off: Home key sent");
                    }
                }, HostedGesture.WAKE_RETRY_MS);
            }
        }, HostedGesture.WAKE_RETRY_MS);
        Log.i(TAG, "screen: waking iOS 16's display: " + (powerFirst ? "side key" : "tap") + " sent");
    }

    /** One short press of a guest key: down now, up KEY_HOLD_MS later. */
    private void pressKey(int code) {
        final HostedScreenView v = screenView;
        v.sendKey(code, true);
        ui.postDelayed(() -> v.sendKey(code, false), KEY_HOLD_MS);
    }

    // The bars hidden (transient by swipe) and the content reaching the panel's edges, cutout included.
    @SuppressWarnings("deprecation")
    private void applySystemBars() {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30 ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(lp);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) {
                return;
            }
            c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (pad != null) {
            pad.focus(hasFocus);
        }
        if (!hasFocus && screenView != null) {
            screenView.releaseKeys();       // a key let go while another window has the keyboard is never seen here
        }
        if (hasFocus && screenView != null) {
            applySystemBars();
            showPhoneFrame();        // the settings may have changed it meanwhile
            if (bar != null) {
                // the pin's state, and the closed bar's look if the settings changed it meanwhile
                bar.refresh();
            }
        }
    }

    // the phone's volume keys go to the guest while its screen is shown; every other key is left alone (the phone's own
    // side key stays Android's: iOS's side button is on the bar)
    private static int guestKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_VOLUME_UP ? HostedInputLink.KEY_VOLUMEUP
                : keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ? HostedInputLink.KEY_VOLUMEDOWN : 0;
    }

    // A hardware keyboard (USB, or Bluetooth paired in Android): its keys are the guest's, by their Linux key codes,
    // before Android gives them a meaning of its own (Escape as Back, and the like; some Meta shortcuts the system
    // takes first). The phone's own keys are no alphabetic keyboard and go the way below.
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int action = event.getAction();
        // visionOS: a controller's keys first, so that one that also reports letters is not typed
        if (pad != null && !small && pad.key(event)) {
            return true;
        }
        if (screenView != null && !small && (action == KeyEvent.ACTION_DOWN || action == KeyEvent.ACTION_UP)
                && HostedKeyboards.isKeyboard(event.getDevice())
                && screenView.hardwareKey(event.getScanCode(), action == KeyEvent.ACTION_DOWN, event.getRepeatCount())) {
            if (pad != null && action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && !HostedService.visionKeyboard()) {
                Toast.makeText(this, R.string.hosted_screen_vision_keyboard_toast, Toast.LENGTH_SHORT).show();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        return pad != null && !small && pad.motion(event) || super.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        return pad != null && !small && pad.touched(event) || super.dispatchTouchEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // the watch has no volume buttons: the phone's turn the Digital Crown a notch, and keep turning while held (key
        // repeats), when the guest has the pointer device that carries the wheel; without it they are the guest's keys as before
        // (visionOS's drawn crown does not take them: visionOS's volume is on these keys)
        if (watchCase != null && screenView != null && !small
                && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
                && watchCase.turn(HostedCrown.volumeUnits(keyCode == KeyEvent.KEYCODE_VOLUME_UP))) {
            crownKeys |= keyCode == KeyEvent.KEYCODE_VOLUME_UP ? 1 : 2;
            return true;
        }
        int code = guestKey(keyCode);
        if (screenView != null && code != 0) {
            if (event.getRepeatCount() == 0) {
                screenView.sendKey(code, true);
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int bit = keyCode == KeyEvent.KEYCODE_VOLUME_UP ? 1 : keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ? 2 : 0;
        if ((crownKeys & bit) != 0) {
            crownKeys &= ~bit;
            return true;    // the turn was made on the way down
        }
        int code = guestKey(keyCode);
        if (screenView != null && code != 0) {
            screenView.sendKey(code, false);
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    // Android's back (the side-edge gesture) would finish the activity and leave the guest without a screen: it is
    // dropped (the edges' middle bands go to the guest, HostedScreenView). The way out is Home; the guest ends from
    // the notification's button or the panel's Stop.
    // iOS 7 has a Home button and takes no edge swipes, so there back is that button.
    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (goggles != null && goggles.on()) {
            goggles.leave();
            return;
        }
        if (screenView != null && HostedService.system().ios7()) {
            homeAction();
            return;
        }
        if (screenView != null) {
            Log.i(TAG, "back ignored while the screen is shown");
            return;
        }
        super.onBackPressed();
    }

    /** Uptime (ms) of the last picture kept for the home card, of the last try, and of the cover's last change. */
    private long thumbAt, thumbTryAt, coverSince;

    /**
     * Keeps the home card's picture of iOS 27 (HostedThumb): every 20 s while iOS's own picture is live on the full screen,
     * and at once when this screen is left (@now). Not under a cover (a start, iOS's display off) and not in the small
     * window: the picture before stays. A display that just came on fades in from
     * black, and on its lock screen iOS turns it off again after about six seconds: so the first try waits a second after
     * the cover went, and a try whose picture was black (not kept) is repeated after 2.5 s instead of 20.
     */
    private void keepThumb(boolean now) {
        long up = SystemClock.uptimeMillis();
        // (not while the way back plays: the picture under it is of a system that is going down)
        if (screenView == null || session == null || coverState != COVER_NONE || small || boot != null || back != null
                || !new File(session, "ready").exists()) {
            return;
        }
        if (!now && (up - coverSince < 1_000 || up - thumbAt < 20_000 || up - thumbTryAt < 2_500)) {
            return;
        }
        thumbTryAt = up;
        HostedThumb.keep(screenView, HostedService.system().vision() ? HostedThumb.WIDTH_VISION : HostedThumb.WIDTH,
                HostedThumb.file(HostedRun.root(this, HostedService.system())), () -> thumbAt = SystemClock.uptimeMillis());
    }

    /** The sensor runs only while this screen is resumed, not the small window, and head tracking is on. */
    private void updateHead() {
        if (head != null) {
            // changed in the visionOS settings only (this screen was away then), or the guest's picture came or went
            head.setWalking(guestShown() && HostedWalkMode.on(this));
            head.setRunning(resumed && !small && HostedPrefs.headTracking(this));
        }
        if (pad != null) {
            padWalking();
            pad.setActive(resumed && !small);
        }
        updateCamera();
    }

    /** Whether the controller leaves walking and turning to ARCore. */
    private void padWalking() {
        if (pad != null) {
            pad.walking(HostedWalkMode.moves(HostedWalkMode.on(this), sensorMovesHead(), head != null && head.walkFailed()));
        }
    }

    private final VisionHomeGuard homeGuard = new VisionHomeGuard();

    /**
     * The guest's own picture is what is seen: it has drawn (pollCover) and its display is on. The cameras (the Room's, ARCore's) are closed
     * until then: nobody sees them behind the boot screen, and their threads run beside the guest's start. On the S25 (2026-12-30) the two
     * starts with the camera open stood still for minutes in the guest's device matching.
     */
    private boolean guestShown() {
        return bootLooked && coverState == COVER_NONE;
    }

    /** The camera behind visionOS: ARCore's while Walking runs, else the phone's own; closed while the screen or the guest's picture is away. */
    private void updateCamera() {
        if (camera != null) {
            camera.setSource(cameraFeed.choose(resumed && !small && guestShown() && VisionCameraMode.on(this), head == null ? null : head.walkCamera()));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        updateHead();
    }

    @Override
    protected void onPause() {
        resumed = false;
        updateHead();
        keepThumb(true);
        if (keyboard != null) {
            keyboard.hide();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(poll);
        if (guestCamera != null) {
            guestCamera.release();
            guestCamera = null;
        }
        if (boot != null) {
            boot.release();
            boot = null;
        }
        if (back != null) {
            back.release();
            back = null;
        }
        if (duoCase != null) {
            duoCase.release();
        }
        if (pad != null) {
            pad.setActive(false);
        }
        if (goggles != null) {
            goggles.leave();
            goggles = null;
        }
        if (camera != null) {
            camera.release();
            camera = null;
        }
        if (head != null) {
            head.release();
            head = null;
        }
        if (screenView != null) {
            screenView.release();
            screenView = null;
        }
        super.onDestroy();
    }

    private static String readSmall(File f) {
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String s = r.readLine();
            return s == null ? "" : s;
        } catch (IOException e) {
            return "";
        }
    }
}
