package com.asoft.ios;

import android.app.Activity;
import android.content.DialogInterface;
import android.view.View;
import android.widget.TextView;

import java.util.Locale;

/**
 * Every question of the app (DESIGN.md "Questions"): a bottom Sheet whose title asks, a sentence says what follows, and the
 * choices are buttons; the one that takes something away is red. It has the shape of Ask (setTitle, setMessage,
 * setPositiveButton ... show), so a call site changes by its first word only and keeps its handlers. Lists
 * (setItems, setSingleChoiceItems) become rows, a view (a field, a log) sits above the buttons, a question with no button is a
 * wait that only its caller closes.
 */
final class Ask {
    private final Activity a;
    private CharSequence title, message;
    private View view;
    private boolean cancelable = true;
    private CharSequence pos, neg, neu;
    private DialogInterface.OnClickListener posL, negL, neuL;
    private CharSequence[] items;
    private int checked = -1;
    private boolean single;
    private boolean[] disabled;
    private DialogInterface.OnClickListener itemL;
    private DialogInterface.OnCancelListener cancelL;
    private DialogInterface.OnDismissListener dismissL;

    Ask(Activity a) {
        this.a = a;
    }

    Ask setTitle(CharSequence t) {
        title = t;
        return this;
    }

    Ask setMessage(CharSequence m) {
        message = m;
        return this;
    }

    Ask setTitle(int res) {
        return setTitle(a.getString(res));
    }

    Ask setMessage(int res) {
        return setMessage(a.getString(res));
    }

    Ask setPositiveButton(int res, DialogInterface.OnClickListener l) {
        return setPositiveButton(a.getString(res), l);
    }

    Ask setNegativeButton(int res, DialogInterface.OnClickListener l) {
        return setNegativeButton(a.getString(res), l);
    }

    Ask setNeutralButton(int res, DialogInterface.OnClickListener l) {
        return setNeutralButton(a.getString(res), l);
    }

    Ask setView(View v) {
        view = v;
        return this;
    }

    Ask setCancelable(boolean c) {
        cancelable = c;
        return this;
    }

    Ask setPositiveButton(CharSequence t, DialogInterface.OnClickListener l) {
        pos = t;
        posL = l;
        return this;
    }

    Ask setNegativeButton(CharSequence t, DialogInterface.OnClickListener l) {
        neg = t;
        negL = l;
        return this;
    }

    Ask setNeutralButton(CharSequence t, DialogInterface.OnClickListener l) {
        neu = t;
        neuL = l;
        return this;
    }

    Ask setItems(CharSequence[] list, DialogInterface.OnClickListener l) {
        items = list;
        single = false;
        itemL = l;
        return this;
    }

    Ask setSingleChoiceItems(CharSequence[] list, int checkedItem, DialogInterface.OnClickListener l) {
        items = list;
        single = true;
        checked = checkedItem;
        itemL = l;
        return this;
    }

    /** The rows of the list that cannot be chosen (the same order as the items): shown dimmed, with no tap. */
    Ask setDisabledItems(boolean[] off) {
        disabled = off;
        return this;
    }

    Ask setOnCancelListener(DialogInterface.OnCancelListener l) {
        cancelL = l;
        return this;
    }

    Ask setOnDismissListener(DialogInterface.OnDismissListener l) {
        dismissL = l;
        return this;
    }

    Shown show() {
        Shown s = create();
        s.show();
        return s;
    }

    /** Built, not shown yet (a caller may take a button's tap over, or hear the show). */
    Shown create() {
        return new Shown();
    }

    /** A choice that only leaves the question (it is the quiet one, and last). */
    static boolean cancelish(CharSequence label) {
        String s = label == null ? "" : label.toString().trim().toLowerCase(Locale.ROOT);
        return s.equals("cancel") || s.equals("not now") || s.equals("later") || s.equals("close") || s.equals("no") || s.equals("back");
    }

    /** True for a button that takes something away (so it is the red one): by its first word. */
    static boolean irreversible(CharSequence label) {
        if (label == null) {
            return false;
        }
        String s = label.toString().trim().toLowerCase(Locale.ROOT);
        for (String w : new String[] {"erase", "delete", "remove", "discard", "wipe", "reset", "forget", "clear", "yes, erase",
                "yes, delete", "yes, remove"}) {
            if (s.equals(w) || s.startsWith(w + " ") || s.startsWith(w + "…") || s.startsWith(w + "...")) {
                return true;
            }
        }
        return false;
    }

    /** The question as it stands on screen: Ask.Shown's small surface (show, dismiss, isShowing, getButton) over a Sheet. */
    final class Shown implements DialogInterface {
        private Sheet sheet;
        private boolean answered, shown;
        private TextView bPos, bNeg, bNeu;
        private boolean canceledOutside = true;
        private OnShowListener showL;

        interface OnShowListener {
            void onShow(DialogInterface d);
        }

        void setCanceledOnTouchOutside(boolean c) {
            canceledOutside = c;
        }

        void setOnShowListener(OnShowListener l) {
            showL = l;
        }

        /** The button of that kind (BUTTON_POSITIVE ...) once shown; null before, or when the question has none. */
        TextView getButton(int which) {
            return which == BUTTON_POSITIVE ? bPos : which == BUTTON_NEGATIVE ? bNeg : bNeu;
        }

        boolean isShowing() {
            return sheet != null && sheet.isShowing();
        }

        void show() {
            if (shown) {
                return;
            }
            shown = true;
            sheet = Sheet.with(a);
            if (title != null) {
                sheet.title(title.toString());
            }
            if (message != null) {
                sheet.text(message.toString());
            }
            if (items != null) {
                for (int i = 0; i < items.length; i++) {
                    final int which = i;
                    if (disabled != null && i < disabled.length && disabled[i]) {
                        sheet.row(items[i].toString(), "", null, Ui.FAINT);
                        continue;
                    }
                    sheet.row(items[i].toString(), single && i == checked ? "✓" : "", () -> {
                        answered = true;
                        if (itemL != null) {
                            itemL.onClick(this, which);
                        }
                    });
                }
            }
            if (view != null) {
                sheet.view(view);
            }
            boolean noButtons = pos == null && neg == null && neu == null;
            // the first answer is the capsule; other real choices follow as text; a plain "Cancel" is always last
            int[] order = {BUTTON_POSITIVE, BUTTON_NEUTRAL, BUTTON_NEGATIVE};
            boolean capsuleDone = false;
            boolean anyReal = pos != null && !cancelish(pos) || neu != null && !cancelish(neu) || neg != null && !cancelish(neg);
            for (int pass = 0; pass < 2; pass++) {
                for (int kind : order) {
                    CharSequence label = kind == BUTTON_POSITIVE ? pos : kind == BUTTON_NEUTRAL ? neu : neg;
                    if (label == null || cancelish(label) != (pass == 1)) {
                        continue;
                    }
                    final int k = kind;
                    Runnable go = () -> {
                        answered = true;
                        DialogInterface.OnClickListener l = k == BUTTON_POSITIVE ? posL : k == BUTTON_NEUTRAL ? neuL : negL;
                        if (l != null) {
                            l.onClick(this, k);
                        }
                    };
                    TextView v;
                    if (!capsuleDone && (pass == 0 || !anyReal)) {
                        v = sheet.buttonView(label.toString(), irreversible(label), go);
                        capsuleDone = true;
                    } else {
                        v = sheet.linkView(label.toString(), irreversible(label) ? Ui.RED : pass == 1 ? Ui.DIM : Ui.TEXT, go);
                    }
                    if (kind == BUTTON_POSITIVE) {
                        bPos = v;
                    } else if (kind == BUTTON_NEUTRAL) {
                        bNeu = v;
                    } else {
                        bNeg = v;
                    }
                }
            }
            if (items != null && !capsuleDone && neg == null && cancelable) {
                sheet.link(a.getString(R.string.common_cancel), null);
            }
            sheet.cancelable(cancelable && canceledOutside && !(noButtons && items == null));
            sheet.onClosed(() -> {
                if (!answered && cancelL != null) {
                    cancelL.onCancel(this);
                }
                if (dismissL != null) {
                    dismissL.onDismiss(this);
                }
            });
            sheet.show();
            if (showL != null) {
                showL.onShow(this);
            }
        }

        @Override
        public void dismiss() {
            if (sheet != null) {
                answered = true;
                sheet.close();
            }
        }

        @Override
        public void cancel() {
            if (sheet != null) {
                sheet.close();
            }
        }
    }
}
