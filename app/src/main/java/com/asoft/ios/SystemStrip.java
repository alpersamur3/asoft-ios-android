package com.asoft.ios;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * The strip at the bottom of the home page (DESIGN.md "Home B"): one small drawn device per kind of device (HomeGroups, MiniDevice) in
 * the page's order, a hairline above it. It is the selector: a tap selects the system (the stage moves there). The selected one is at full
 * brightness with the ring's gradient line under it, the others dimmer, one that is not set up fainter still with a plus; a
 * running one shows its dot. Each is at least 44 dp to touch and says its name and state to a screen reader. With one system
 * there is nothing to choose: the strip is gone. A device with
 * several versions is drawn as the one it shows, and has the dot when any of them runs. No labels: the big name above the state line says what is selected.
 */
final class SystemStrip extends LinearLayout {
    /** Brightness of the line: the selected, the others, one not set up. */
    static final float SELECTED = 1f, OTHER = 0.72f, MISSING = 0.38f;

    /** The page hears which device (its group) was tapped. */
    interface Pick {
        void picked(int group);
    }

    private final List<MiniDevice> minis = new ArrayList<>();
    private final List<View> bars = new ArrayList<>();
    private final List<View> cells = new ArrayList<>();
    private final LinearLayout row;
    private Pick pick;
    private List<HomeSystem.Device> kinds = new ArrayList<>();

    SystemStrip(Context c) {
        super(c);
        setOrientation(VERTICAL);
        View hair = new View(c);
        hair.setBackgroundColor(Ui.LINE);
        addView(hair, new LayoutParams(-1, Math.max(1, Ui.dp(c, 0.75f))));
        row = new LinearLayout(c);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 4));
        addView(row, new LayoutParams(-1, -2));
        setVisibility(GONE);
    }

    void setPick(Pick p) {
        pick = p;
    }

    /** True when the devices are these kinds in this order (the cells need no building again). */
    private boolean builtFor(List<HomeSystem> systems) {
        if (systems.size() != kinds.size()) {
            return false;
        }
        for (int i = 0; i < kinds.size(); i++) {
            if (kinds.get(i) != systems.get(i).device()) {
                return false;
            }
        }
        return true;
    }

    /** The system runs or starts: the dot. */
    static boolean on(SystemLine l) {
        return l.kind == SystemLine.Kind.RUNNING || l.kind == SystemLine.Kind.STARTING;
    }

    /** Shows one device per group of @all with system @chosen's the selected one; @version is the version each group shows. */
    void set(List<HomeSystem> all, HomeGroups groups, int chosen, java.util.function.IntUnaryOperator version) {
        List<HomeSystem> systems = new ArrayList<>();
        int selected = all.isEmpty() ? -1 : groups.group(chosen);
        for (int g = 0; g < groups.size(); g++) {
            systems.add(all.get(groups.system(g, version.applyAsInt(g))));
        }
        setVisibility(systems.size() > 1 ? VISIBLE : GONE);
        if (!builtFor(systems)) {
            build(systems);
        }
        for (int i = 0; i < systems.size(); i++) {
            HomeSystem s = systems.get(i);
            boolean there = s.present(), sel = i == selected;
            boolean runs = false;
            for (int k : groups.of.get(i)) {
                runs |= on(all.get(k).line());
            }
            minis.get(i).setLook(sel ? SELECTED : there ? OTHER : MISSING, there);
            minis.get(i).setOn(runs);
            bars.get(i).setVisibility(sel ? VISIBLE : INVISIBLE);
            cells.get(i).setSelected(sel);
            cells.get(i).setContentDescription(getContext().getString(R.string.system_page_device_desc, s.name(), s.line().text()));
        }
    }

    private void build(List<HomeSystem> systems) {
        Context c = getContext();
        row.removeAllViews();
        minis.clear();
        bars.clear();
        cells.clear();
        kinds = new ArrayList<>();
        for (int i = 0; i < systems.size(); i++) {
            final int idx = i;
            HomeSystem.Device d = systems.get(i).device();
            kinds.add(d);
            LinearLayout cell = new LinearLayout(c);
            cell.setOrientation(VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setMinimumHeight(Ui.dp(c, 48));
            cell.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 4));
            cell.setClickable(true);
            cell.setOnClickListener(v -> {
                if (pick != null) {
                    pick.picked(idx);
                }
            });
            int[] sz = MiniDevice.sizeDp(d);
            MiniDevice m = new MiniDevice(c, d);
            // every device is the same height and stands on the frame's bottom, so the line is the same small gap under each
            FrameLayout frame = new FrameLayout(c);
            frame.addView(m, new FrameLayout.LayoutParams(Ui.dp(c, sz[0]), Ui.dp(c, sz[1]), Gravity.CENTER));
            cell.addView(frame, new LayoutParams(-2, Ui.dp(c, 44)));
            // the ring's gradient under the selected one, as wide as the device
            View bar = new View(c);
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[] {Ui.RING_A, Ui.RING_B});
            g.setCornerRadius(Ui.dp(c, 1));
            bar.setBackground(g);
            LayoutParams blp = new LayoutParams(Ui.dp(c, 30), Math.max(2, Ui.dp(c, 2)));
            blp.topMargin = Ui.dp(c, 5);
            cell.addView(bar, blp);
            row.addView(cell, new LayoutParams(0, -2, 1f));
            minis.add(m);
            bars.add(bar);
            cells.add(cell);
        }
    }
}

