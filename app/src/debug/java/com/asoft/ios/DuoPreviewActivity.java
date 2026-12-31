package com.asoft.ios;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Debug builds only: the iPhone Duo's body, fold bar and side bar around a made-up picture, with a made-up engine that changes panels at
 * 85 degrees a moment later, as iOS does. Start it with
 * adb -s emulator-5554 shell am start -n com.asoft.ios.dev/com.asoft.ios.DuoPreviewActivity --ef angle 0..180 [--ez land true]
 * [--ez open true: the side bar] [--ez thin true|false: the fold bar at rest, or kept awake] [--ef to 0..180: a sweep there after a second]
 * [--ez old true: an engine that never names a panel] [--ez one true: the picture alone]. Touches on the picture are logged and shown in its own pixels.
 */
public class DuoPreviewActivity extends Activity {
    private static final float SWAP = 85f;
    private DuoCase duo;
    private HostedBar bar;
    private int lit = DuoGeometry.COVER;
    private long frames, since, worst, lastFrame;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        getWindow().setAttributes(lp);
        getWindow().setDecorFitsSystemWindows(false);
        setRequestedOrientation(getIntent().getBooleanExtra("land", false) ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        final float start = getIntent().getFloatExtra("angle", 0f);
        final boolean old = getIntent().getBooleanExtra("old", false);
        final Handler ui = new Handler(Looper.getMainLooper());
        final Fake fake = new Fake(this);
        final FrameLayout root = new FrameLayout(this);
        TextView cover = new TextView(this);
        cover.setVisibility(View.GONE);
        lit = !old && start > SWAP ? DuoGeometry.INNER : DuoGeometry.COVER;
        fake.panel = lit;
        duo = new DuoCase(this, fake, cover, "", DuoMode.INNER_TURN, new DuoCase.Guest() {
            @Override
            public void fold(int centi) {
                int want = centi > SWAP * 100 ? DuoGeometry.INNER : DuoGeometry.COVER;
                if (!old && duo != null && want != lit) {
                    lit = want;
                    ui.postDelayed(() -> say(want), 90);
                    ui.postDelayed(() -> {
                        fake.panel = want;
                        fake.invalidate();
                        duo.look();
                    }, 220);
                }
                long now = System.nanoTime();
                if (lastFrame != 0 && now - lastFrame < 500_000_000L) {
                    frames++;
                    worst = Math.max(worst, now - lastFrame);
                } else {
                    since = now;
                    frames = worst = 0;
                }
                lastFrame = now;
            }

            @Override
            public void bar(boolean upright, float at) {
                bar.across(upright, Math.round(at));
            }

            @Override
            public void rests(float a) {
                Log.i("duopreview", "rests at " + a + ": " + frames + " steps in " + (System.nanoTime() - since) / 1_000_000 + " ms, longest gap " + worst / 1_000_000 + " ms");
            }

            @Override
            public boolean showing(boolean inner) {
                return (fake.panel == DuoGeometry.INNER) == inner;
            }

            @Override
            public int[] pictureAt() {
                return new int[] {0, 0, fake.getWidth(), fake.getHeight()};
            }

            @Override
            public void touch(int action, int id, int x, int y) {
                Log.i("duopreview", "finger " + id + " action " + action + " at frame " + x + "," + y);
            }

            @Override
            public void touchFrame() {
            }

            @Override
            public void touchCancel() {
            }
        });
        getSharedPreferences("guest", MODE_PRIVATE).edit().putBoolean("bar-open", getIntent().getBooleanExtra("open", false)).apply();
        bar = new HostedBar(this, new HostedBar.Actions() {
            @Override
            public void home() {
            }

            @Override
            public void sideButton() {
            }

            @Override
            public void touchLock(boolean locked) {
            }

            @Override
            public void keyboard() {
            }
        }, false, false);
        root.addView(duo, new FrameLayout.LayoutParams(-1, -1));
        root.addView(bar.view(), new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
        setContentView(root);
        duo.begin(!getIntent().getBooleanExtra("one", false), start, start);
        if (!old) {
            say(lit);
        }
        root.post(() -> {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
            }
            bar.place();
        });
        if (getIntent().hasExtra("thin")) {
            ui.postDelayed(() -> duo.force(!getIntent().getBooleanExtra("thin", false)), 600);
        }
        if (getIntent().hasExtra("to")) {
            ui.postDelayed(() -> duo.sweep(getIntent().getFloatExtra("to", 180f)), 1500);
        }
    }

    private void say(int panel) {
        duo.lit(panel == DuoGeometry.INNER ? new DuoLink.Panel(panel, 2007, 2853) : new DuoLink.Panel(panel, 1398, 2034));
    }

    /** A made-up home screen in the panel's own shape. */
    static final class Fake extends View {
        int panel;
        private float tx = -1, ty;

        Fake(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas c) {
            paint(c, getWidth(), getHeight(), panel == DuoGeometry.INNER);
            if (tx >= 0) {
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setColor(0xffff375f);
                c.drawCircle(tx, ty, 14, p);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            tx = e.getX();
            ty = e.getY();
            int w = panel == DuoGeometry.INNER ? DuoGeometry.INNER_W : DuoGeometry.COVER_W, h = panel == DuoGeometry.INNER ? DuoGeometry.INNER_H : DuoGeometry.COVER_H;
            Log.i("duopreview", "touch " + HostedTouch.map(tx, w, getWidth()) + "," + HostedTouch.map(ty, h, getHeight()));
            invalidate();
            return true;
        }

        static void paint(Canvas c, float w, float h, boolean wide) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(new LinearGradient(0, 0, 0, h * 0.7f, new int[] {0xff86a7c6, 0xffb7bcc0, 0xffd6cbb8}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            int[] dunes = {0xff8b7a68, 0xff6d5b4c, 0xffb39a78, 0xffc7ad86};
            for (int i = 0; i < 4; i++) {
                Path q = new Path();
                float y = h * (0.46f + i * 0.13f);
                q.moveTo(0, y + h * 0.05f * (i % 2));
                q.cubicTo(w * 0.3f, y - h * 0.09f, w * 0.55f, y + h * 0.10f, w, y - h * 0.03f * i);
                q.lineTo(w, h);
                q.lineTo(0, h);
                q.close();
                p.setShader(new LinearGradient(0, y - h * 0.08f, 0, h, dunes[i], 0xff3c3129, Shader.TileMode.CLAMP));
                c.drawPath(q, p);
            }
            p.setShader(null);
            float u = h / 678f;
            int cols = wide ? 8 : 4, rows = 4;
            float right = 84 * u, cell = (w - right - 24 * u) / cols, icon = 60 * u;
            int[] colors = {0xff34c759, 0xffffffff, 0xff1d9bf6, 0xff1c1c1e, 0xffffcc00, 0xffff3b30, 0xff8e8e93, 0xffaf52de};
            for (int row = 0; row < rows; row++) {
                for (int col = 0; col < cols; col++) {
                    float x = 24 * u + col * cell + (cell - icon) / 2, y = (wide ? 70 : 250) * u + row * (wide ? 140 : 99) * u;
                    p.setColor(colors[(row * 3 + col) % colors.length]);
                    c.drawRoundRect(new RectF(x, y, x + icon, y + icon), 14 * u, 14 * u, p);
                }
            }
            if (!wide) {
                p.setColor(0xffffffff);
                c.drawRoundRect(new RectF(24 * u, 55 * u, 24 * u + 158 * u, 213 * u), 24 * u, 24 * u, p);
                c.drawRoundRect(new RectF(200 * u, 55 * u, 358 * u, 213 * u), 24 * u, 24 * u, p);
            }
            p.setColor(0x66ffffff);
            c.drawRoundRect(new RectF(w - 80 * u, h * 0.42f, w - 10 * u, h * 0.42f + 264 * u), 26 * u, 26 * u, p);
            for (int i = 0; i < 4; i++) {
                p.setColor(colors[i * 2 % colors.length]);
                c.drawRoundRect(new RectF(w - 69 * u, h * 0.42f + (12 + i * 63) * u, w - 21 * u, h * 0.42f + (60 + i * 63) * u), 12 * u, 12 * u, p);
            }
            p.setColor(0xff000000);
            c.drawCircle(w - 48 * u, 48 * u, 18 * u, p);
            p.setColor(0xffffffff);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(17 * u);
            p.setFakeBoldText(true);
            c.drawText("1:08", w - 48 * u, 98 * u, p);
        }
    }
}
