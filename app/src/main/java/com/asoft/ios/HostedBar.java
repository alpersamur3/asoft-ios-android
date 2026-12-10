package com.asoft.ios;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ActivityManager;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;

/**
 * The side bar of iOS 27's screen, the same one the other screens have (ScreenActivity): a handle that opens it and moves it
 * up and down the right edge (where it sits and whether it is open are the same two preferences, "bar-y" and "bar-open" of
 * "guest", so it stays where the user left it), and under the handle Home, the side button, the touch lock, Android's
 * screen pinning and Turn off. Each button says what it does on a long press. There is no Saves: iOS 27 here has no
 * saved states, it keeps its Data store; Turn off stands in its place, with its own icon (the power icon is the side
 * button's, as on the other screens).
 */
final class HostedBar {
    /** What the buttons do; the activity knows the screen and the guest. */
    interface Actions {
        /** iOS's Home: wakes a display that is off, else the swipe up from the bottom edge. */
        void home();

        /** iOS's side button, one short press: locks iOS (its display goes off), or wakes a display that is off. */
        void sideButton();

        /** Touches on the picture go to iOS (false) or nowhere (true). */
        void touchLock(boolean locked);
    }

    private static final String PREFS = "guest";

    private final Activity activity;
    private final Actions actions;
    private final LinearLayout bar, items;
    private final ImageButton handle, touchLockButton, pinButton;
    private boolean touchLocked;
    private float downY;
    private int from;
    private long downAt;
    private boolean moved;

    HostedBar(Activity a, Actions actions) {
        this.activity = a;
        this.actions = actions;
        bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setGravity(Gravity.CENTER_HORIZONTAL);
        bar.setPadding(dp(3), dp(3), dp(3), dp(3));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xaa000000);
        bg.setCornerRadius(dp(26));
        bar.setBackground(bg);
        handle = button(R.drawable.ic_bar_handle, null, null);
        handle.setOnTouchListener(this::onHandleTouch);
        bar.addView(handle);
        items = new LinearLayout(a);
        items.setOrientation(LinearLayout.VERTICAL);
        items.addView(button(R.drawable.ic_bar_home, activity.getString(R.string.hosted_bar_home_desc), actions::home));
        items.addView(button(R.drawable.ic_bar_power, activity.getString(R.string.hosted_bar_side_desc), actions::sideButton));
        touchLockButton = button(R.drawable.ic_bar_touch, activity.getString(R.string.hosted_bar_touch_desc), this::toggleTouchLock);
        items.addView(touchLockButton);
        pinButton = button(R.drawable.ic_bar_pin, activity.getString(R.string.hosted_bar_pin_desc), this::togglePin);
        items.addView(pinButton);
        items.addView(button(R.drawable.ic_bar_off, activity.getString(R.string.hosted_bar_off_desc), this::askTurnOff));
        bar.addView(items);
        items.setVisibility(prefs().getBoolean("bar-open", false) ? View.VISIBLE : View.GONE);
        showToggles();
    }

    /** Mid right edge: iOS keeps nothing there on the lock screen, home screen or dock. */
    FrameLayout.LayoutParams layoutParams() {
        return new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
    }

    View view() {
        return bar;
    }

    private SharedPreferences prefs() {
        return activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE);
    }

    private int dp(float v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(activity, s, Toast.LENGTH_LONG).show();
    }

    /** A round icon button of the bar; @label is its long press's tooltip. */
    private ImageButton button(int icon, String label, Runnable r) {
        ImageButton b = new ImageButton(activity);
        b.setImageResource(icon);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        b.setBackground(round(false));
        // never focused: Enter from a physical keyboard would click it (Home!)
        b.setFocusable(false);
        if (label != null) {
            b.setContentDescription(label);
            b.setTooltipText(label);
            // a finger's long press: One UI shows no tooltip for it, so say it here
            b.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                toast(label);
                return true;
            });
        }
        if (r != null) {
            b.setOnClickListener(v -> r.run());
        }
        return b;
    }

    /** A bar button's background: a round ripple, filled red while its lock is on. */
    private static android.graphics.drawable.Drawable round(boolean on) {
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        GradientDrawable fill = null;
        if (on) {
            fill = new GradientDrawable();
            fill.setShape(GradientDrawable.OVAL);
            fill.setColor(0xffc62828);
        }
        return new RippleDrawable(ColorStateList.valueOf(0x40ffffff), fill, mask);
    }

    /** The handle: a tap opens or closes the bar, a drag moves it, a long press says so. */
    private boolean onHandleTouch(View v, MotionEvent e) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bar.getLayoutParams();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downY = e.getRawY();
                from = lp.topMargin;
                downAt = android.os.SystemClock.uptimeMillis();
                moved = false;
                v.setPressed(true);
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dy = e.getRawY() - downY;
                if (!moved && Math.abs(dy) > ViewConfiguration.get(activity).getScaledTouchSlop()) {
                    moved = true;
                    v.setPressed(false);
                }
                if (moved) {
                    int h = ((View) bar.getParent()).getHeight();
                    lp.topMargin = top(from + Math.round(dy), h, bar.getHeight());
                    bar.setLayoutParams(lp);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
                v.setPressed(false);
                if (moved) {
                    int h = ((View) bar.getParent()).getHeight();
                    if (h > 0) {
                        prefs().edit().putFloat("bar-y", (float) lp.topMargin / h).apply();
                    }
                } else if (android.os.SystemClock.uptimeMillis() - downAt >= ViewConfiguration.getLongPressTimeout()) {
                    toast(activity.getString(R.string.hosted_bar_handle_toast));
                } else {
                    boolean open = items.getVisibility() != View.VISIBLE;
                    items.setVisibility(open ? View.VISIBLE : View.GONE);
                    prefs().edit().putBoolean("bar-open", open).apply();
                    showToggles();
                    bar.post(this::place);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                v.setPressed(false);
                return true;
            default:
                return false;
        }
    }

    /** The bar's top margin for a wanted @top: whole on a parent of height @h. */
    static int top(int top, int h, int barHeight) {
        return Math.max(0, Math.min(h - barHeight, top));
    }

    /** Where the bar sits for the saved share @y of the height (the middle when there is none), whole on the screen. */
    static int topFor(float y, int h, int barHeight) {
        return top(y < 0 ? (h - barHeight) / 2 : Math.round(y * h), h, barHeight);
    }

    /** Puts the bar where it was left (a share of the height; the middle at first), whole on the screen. */
    void place() {
        View parent = (View) bar.getParent();
        if (parent == null) {
            return;
        }
        int h = parent.getHeight(), bh = bar.getHeight();
        if (h == 0 || bh == 0) {
            bar.post(this::place);
            return;
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bar.getLayoutParams();
        int want = topFor(prefs().getFloat("bar-y", -1f), h, bh);
        if (lp.topMargin != want) {
            lp.topMargin = want;
            bar.setLayoutParams(lp);
        }
    }

    private void toggleTouchLock() {
        touchLocked = !touchLocked;
        actions.touchLock(touchLocked);
        touchLockButton.setImageResource(touchLocked ? R.drawable.ic_bar_touch_off : R.drawable.ic_bar_touch);
        showToggles();
        toast(activity.getString(touchLocked ? R.string.hosted_bar_touch_on_toast : R.string.hosted_bar_touch_off_toast));
    }

    boolean pinned() {
        return activity.getSystemService(ActivityManager.class).getLockTaskModeState() != ActivityManager.LOCK_TASK_MODE_NONE;
    }

    /**
     * The pin: Android's screen pinning (lock task), the only way an app keeps the phone's edge swipes (the notification
     * shade from the top, home from the bottom) from taking touches meant for iOS. Android asks the user once; the pin comes
     * off here again, or with Android's own unpin gesture.
     */
    private void togglePin() {
        try {
            if (pinned()) {
                activity.stopLockTask();
            } else {
                activity.startLockTask();
            }
        } catch (RuntimeException e) {
            toast(activity.getString(R.string.hosted_bar_pin_failed_toast, e.getMessage()));
        }
        // the state changes after Android's question: shown when the window gets its focus back, and here
        pinButton.postDelayed(this::showToggles, 1_500);
    }

    /** iOS 27 ends the way a TERM ends it (its tasks end, the Data store is synced): behind a question. */
    private void askTurnOff() {
        new AlertDialog.Builder(activity)
                .setTitle(R.string.hosted_bar_off_title)
                .setMessage(R.string.hosted_bar_off_message)
                .setNegativeButton(R.string.common_cancel, null)
                .setPositiveButton(R.string.hosted_bar_off_confirm_button, (d, w) -> HostedService.stop(activity))
                .show();
    }

    /** The touch lock and pin buttons are red while on; the closed bar's handle too, so a lock is never hidden. */
    void showToggles() {
        boolean pin = pinned(), open = items.getVisibility() == View.VISIBLE;
        touchLockButton.setBackground(round(touchLocked));
        pinButton.setBackground(round(pin));
        handle.setBackground(round(!open && (touchLocked || pin)));
        bar.setAlpha(open || touchLocked || pin ? 0.9f : 0.55f);
    }
}
