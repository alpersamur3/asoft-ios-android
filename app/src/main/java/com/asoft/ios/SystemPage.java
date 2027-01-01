package com.asoft.ios;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The design's one pattern for a page of systems (DESIGN.md "One pattern for every screen"): the stage with ONE device (the selected
 * system; a swipe sideways changes the device, one up or down an iPhone's version), under it that system's name (large, centred), ONE state line, ONE primary button, and at most one
 * text link. The home is this with every system the build lists (iOS 27, macOS, watchOS, iOS 16); the strip of small devices at
 * the bottom of the page (SystemStrip, kept by the page's owner outside the scroll) is the other way to choose. It only draws what
 * each HomeSystem says (SystemLine) and passes taps back; "Details" opens the bottom sheet.
 */
final class SystemPage extends LinearLayout {
    private final Activity a;
    private final StageView stage;
    private final TextView title;
    private final SystemStrip strip;
    private final TextView line, button, link, details, dot;
    private final LinearLayout linkRow, quickRow;
    private final List<HomeSystem> systems = new ArrayList<>();
    private HomeGroups groups = new HomeGroups(new ArrayList<>());
    private String remembered;
    private int selected;
    private boolean refreshQueued;
    private java.util.function.Consumer<String> onSelected;

    /** The stage's height range in dp: it takes the free height of the page, but never less than @minDp or more than @maxDp. */
    private final int minStagePx, maxStagePx;

    SystemPage(Activity a, int minStageDp, int maxStageDp) {
        super(a);
        this.a = a;
        minStagePx = Ui.dp(a, minStageDp);
        maxStagePx = Ui.dp(a, Math.max(minStageDp, maxStageDp));
        setOrientation(VERTICAL);
        // whatever height the page leaves over is shared above and below the block, so it stays balanced
        setGravity(Gravity.CENTER);
        stage = new StageView(a);
        stage.setTap(this::tapped);
        stage.setChose(this::left);
        stage.setPassing(this::passing);
        strip = new SystemStrip(a);
        strip.setPick(g -> choose(groups.system(g, stage.version(g)), true));
        addView(stage, new LayoutParams(-1, minStagePx));
        // the selected system's name, large and centred
        title = new TextView(a);
        title.setTextSize(26);
        title.setTypeface(Ui.SEMI);
        title.setTextColor(Ui.TEXT);
        title.setLetterSpacing(-0.02f);
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        LayoutParams tlp = new LayoutParams(-2, -2);
        tlp.topMargin = Ui.dp(a, 8);
        addView(title, tlp);
        line = Ui.stateLine(a);
        LayoutParams llp = new LayoutParams(-1, -2);
        llp.topMargin = Ui.dp(a, 8);
        llp.leftMargin = llp.rightMargin = Ui.dp(a, 24);
        addView(line, llp);
        button = Ui.primaryButton(a, "", v -> {
            HomeSystem s = current();
            if (s != null) {
                s.onButton();
            }
        });
        LayoutParams blp = new LayoutParams(-2, -2);
        blp.topMargin = Ui.dp(a, 16);
        addView(button, blp);
        linkRow = new LinearLayout(a);
        linkRow.setOrientation(HORIZONTAL);
        linkRow.setGravity(Gravity.CENTER);
        link = Ui.quietLink(a, "", v -> linkTapped());
        details = Ui.quietLink(a, a.getString(R.string.setup_details_link), v -> showDetails());
        // 16 sp: at 14 the settings link was read as a footnote
        link.setTextSize(16);
        details.setTextSize(16);
        dot = Ui.quietLink(a, "·", null);
        dot.setClickable(false);
        dot.setBackground(null);
        dot.setPadding(0, 0, 0, 0);
        linkRow.addView(link);
        linkRow.addView(dot);
        linkRow.addView(details);
        LayoutParams rlp = new LayoutParams(-2, -2);
        rlp.topMargin = Ui.dp(a, 4);
        addView(linkRow, rlp);
        // the system's quick rows (HomeSystem.quickRows): quiet links on one line under the others
        quickRow = new LinearLayout(a);
        quickRow.setOrientation(HORIZONTAL);
        quickRow.setGravity(Gravity.CENTER);
        addView(quickRow, new LayoutParams(-2, -2));
    }

    /** The quick links of @s: rebuilt only when their words change (a refresh comes with every poll). */
    private void setQuick(HomeSystem s) {
        List<HomeSystem.Row> rows = s.quickRows();
        StringBuilder key = new StringBuilder(s.name());
        for (HomeSystem.Row r : rows) {
            key.append('|').append(r.label);
        }
        if (key.toString().equals(quickRow.getTag())) {
            return;
        }
        quickRow.setTag(key.toString());
        quickRow.removeAllViews();
        for (HomeSystem.Row r : rows) {
            if (quickRow.getChildCount() > 0) {
                TextView d = Ui.quietLink(a, "\u00b7", null);
                d.setClickable(false);
                d.setBackground(null);
                d.setPadding(0, 0, 0, 0);
                quickRow.addView(d);
            }
            final Runnable run = r.action;
            quickRow.addView(Ui.quietLink(a, r.label, v -> run.run()));
        }
        quickRow.setVisibility(rows.isEmpty() ? GONE : VISIBLE);
    }

    /**
     * The stage gets the height the rest of the block leaves (a tall phone gets a tall device, up to the maximum); the rest of the
     * block is measured at the stage's minimum first.
     */
    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        LayoutParams slp = (LayoutParams) stage.getLayoutParams();
        slp.height = minStagePx;
        if (MeasureSpec.getMode(hSpec) != MeasureSpec.EXACTLY) {
            super.onMeasure(wSpec, hSpec);
            return;
        }
        super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int rest = getMeasuredHeight() - minStagePx;
        int room = MeasureSpec.getSize(hSpec) - rest - Ui.dp(a, 8);
        slp.height = Math.max(minStagePx, Math.min(maxStagePx, room));
        super.onMeasure(wSpec, hSpec);
    }

    /** Shows @list (one to four systems); @keep the name that stays selected if it is still there. */
    void setSystems(List<HomeSystem> list, String keep) {
        for (HomeSystem s : systems) {
            s.setListener(null);
        }
        boolean same = systems.size() == list.size();
        for (int i = 0; same && i < list.size(); i++) {
            same = systems.get(i).name().equals(list.get(i).name());
        }
        String was = keep != null ? keep : selected < systems.size() ? systems.get(selected).name() : null;
        systems.clear();
        systems.addAll(list);
        selected = 0;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).name().equals(was)) {
                selected = i;
            }
        }
        List<HomeSystem.Device> kinds = new ArrayList<>();
        for (HomeSystem s : systems) {
            kinds.add(s.device());
        }
        groups = new HomeGroups(kinds);
        for (HomeSystem s : systems) {
            s.setListener(this::queueRefresh);
        }
        if (!stage.builtFor(list)) {
            int[] starts = new int[groups.size()];
            for (int g = 0; g < starts.length; g++) {
                List<String> names = new ArrayList<>();
                List<Boolean> there = new ArrayList<>();
                for (int i : groups.of.get(g)) {
                    names.add(list.get(i).name());
                    there.add(list.get(i).present());
                }
                starts[g] = HomeGroups.start(names, there, remembered);
            }
            stage.build(list, selected, starts);
        } else if (stage.selected() != selected) {
            stage.select(selected, false);
        }
        refresh();
    }

    /** The version (a system's name) the iPhone shows until the user picks another; before setSystems. */
    void setRemembered(String name) {
        remembered = name;
    }

    /** True when the selected system is one of several versions of its device. */
    boolean selectedHasVersions() {
        return current() != null && groups.versions(groups.group(selected)) > 1;
    }

    /** @l hears the name of the system the user selected (a tap on the strip or the stage, a swipe), not the one set by setSystems. */
    void setOnSelected(java.util.function.Consumer<String> l) {
        onSelected = l;
    }

    String selectedName() {
        HomeSystem s = current();
        return s == null ? null : s.name();
    }

    /** The strip of small devices; its owner puts it at the bottom of the page, outside the scroll. */
    View strip() {
        return strip;
    }

    private HomeSystem current() {
        return selected >= 0 && selected < systems.size() ? systems.get(selected) : null;
    }

    private void tapped(int idx) {
        if (idx == selected) {
            HomeSystem s = current();
            if (s != null) {
                s.onPicture();
            }
        } else {
            choose(idx, true);
        }
    }

    /** System @idx becomes the selected one; @move the stage goes there (a tap on the strip): a swipe has moved it already. */
    /**
     * A finger runs over the versions: the name goes with it, and what belongs to the version chosen before (its state and its
     * button) steps back until the finger leaves. The rows keep their place, so the numbers do not move away under the finger.
     */
    private void passing(int idx) {
        title.setText(systems.get(idx).name());
        for (View v : new View[] {line, button, linkRow, quickRow}) {
            v.animate().alpha(idx == selected ? 1f : 0.25f).setDuration(120).start();
        }
    }

    /** The stage settled on @idx; the version the finger came from is there again when it went back to it. */
    private void left(int idx) {
        if (idx == selected) {
            passing(idx);
        }
        choose(idx, false);
    }

    private void choose(int idx, boolean move) {
        if (idx < 0 || idx >= systems.size() || idx == selected && !move) {
            return;
        }
        boolean changed = idx != selected;
        selected = idx;
        if (move) {
            stage.select(idx, true);
        }
        refresh();
        if (changed) {
            if (onSelected != null) {
                onSelected.accept(systems.get(idx).name());
            }
            // the words under the device come in with a short fade
            for (View v : new View[] {title, line, button, linkRow, quickRow}) {
                v.setAlpha(0f);
                v.animate().alpha(1f).setDuration(160).start();
            }
        }
    }
    private void queueRefresh() {
        if (refreshQueued) {
            return;
        }
        refreshQueued = true;
        post(() -> {
            refreshQueued = false;
            refresh();
        });
    }

    /** Draws every system's device, and the selected system's line, button and link. */
    void refresh() {
        for (int i = 0; i < systems.size(); i++) {
            HomeSystem s = systems.get(i);
            boolean there = s.present();
            stage.setShot(i, s.thumbnail(), there, there);
            SystemLine l = s.line();
            String desc = a.getString(R.string.system_page_device_desc, s.name(), l.text());
            stage.setDescription(i, desc);
            stage.setState(i, desc, SystemStrip.on(l));
        }
        strip.set(systems, groups, selected, stage::version);
        HomeSystem s = current();
        if (s == null) {
            return;
        }
        if (stage.selected() == selected && !s.name().contentEquals(title.getText())) {
            title.setText(s.name());
        }
        SystemLine l = s.line();
        Ui.setStateLine(line, l.word, l.tone == SystemLine.Tone.GOOD ? Ui.ROBOT : l.tone == SystemLine.Tone.BAD ? Ui.RED : 0, l.rest);
        button.setVisibility(l.hasButton ? VISIBLE : GONE);
        button.setText(l.button);
        Ui.primaryStyle(a, button, l.buttonOn, false);
        boolean hasDetails = s.hasDetails();
        boolean linkOn = l.link != SystemLine.Link.NONE && !(l.link == SystemLine.Link.DETAILS && !hasDetails);
        link.setVisibility(linkOn ? VISIBLE : GONE);
        String settings = settingsLabel(a, s);
        link.setText(l.link == SystemLine.Link.DETAILS ? settings : l.linkText);
        details.setText(settings);
        link.setTextColor(l.link == SystemLine.Link.TURN_OFF || l.link == SystemLine.Link.STOP ? Ui.RED : Ui.DIM);
        boolean extra = l.alsoDetails && hasDetails;
        details.setVisibility(extra ? VISIBLE : GONE);
        dot.setVisibility(extra && linkOn ? VISIBLE : GONE);
        linkRow.setVisibility(linkOn || extra ? VISIBLE : GONE);
        setQuick(s);
    }

    private void linkTapped() {
        HomeSystem s = current();
        if (s == null) {
            return;
        }
        SystemLine l = s.line();
        if (l.link == SystemLine.Link.DETAILS) {
            showDetails();
        } else {
            s.onLink(l.link);
        }
    }

    /**
     * What the Details link and sheet are called on the page: the system's own settings, by its name ("iOS 27 settings"). Not
     * "Settings" alone, which reads as the Settings app inside the system.
     */
    static String settingsLabel(Activity a, HomeSystem s) {
        return a.getString(R.string.system_page_settings_label, s.name());
    }

    /** The Details sheet of the selected system: its sentence, and its rows (today's menu, calling the same handlers). */
    void showDetails() {
        HomeSystem s = current();
        if (s != null) {
            showDetails(a, s);
        }
    }

    static void showDetails(Activity a, HomeSystem s) {
        // one sentence under the title; the long paragraph is its own sheet, behind "About this ..." at the end of the plain rows
        String text = s.detailText();
        Sheet sh = Sheet.with(a).title(settingsLabel(a, s)).text(DetailText.firstSentence(text));
        List<HomeSystem.Row> plain = new ArrayList<>(), red = new ArrayList<>();
        for (HomeSystem.Row r : s.detailRows()) {
            (r.danger ? red : plain).add(r);
        }
        for (HomeSystem.Row r : plain) {
            sh.row(r.label, r.value, r.action);
        }
        if (DetailText.hasMore(text)) {
            String about = a.getString(R.string.system_page_about_label, s.name());
            sh.row(about, "", () -> Sheet.with(a).title(about).text(text).show());
        }
        // the ones that take something away come last, in red
        for (HomeSystem.Row r : red) {
            sh.row(r.label, r.value, r.action, Ui.RED);
        }
        sh.show();
    }
}



