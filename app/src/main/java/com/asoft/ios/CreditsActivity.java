package com.asoft.ios;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Credits, from the home screen's list: the repository's CREDITS.md, which the build puts into the app (CreditsText.ASSET),
 * shown in the home screen's look. The projects the app is built on, what it learned from, and the people whose patches,
 * test builds and reports shaped it; each release adds its own (the same file goes out with it on GitHub). Its links open
 * in the browser.
 */
public class CreditsActivity extends Activity {
    private LinearLayout box;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFitsSystemWindows(true);
        scroll.setVerticalScrollBarEnabled(false);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(32));
        scroll.addView(box);
        setContentView(scroll);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.addView(Ui.link(this, getString(R.string.common_home_back), Ui.LINK, v -> finish()));
        box.addView(top, new LinearLayout.LayoutParams(-1, -2));

        String md = read();
        if (md == null) {
            title(getString(R.string.credits_title));
            TextView t = text(CreditsText.inline(getString(R.string.credits_fallback_body, CreditsText.PAGE)), 14.5f, Ui.DIM);
            t.setPadding(dp(4), dp(12), dp(4), 0);
            return;
        }
        show(CreditsText.parse(md));
    }

    private void show(List<CreditsText.Block> blocks) {
        boolean afterRow = false;
        for (CreditsText.Block b : blocks) {
            if (afterRow && b.kind != CreditsText.Kind.ROW) {
                afterRow = false;
            }
            switch (b.kind) {
                case TITLE:
                    title(b.line.text);
                    break;
                case SECTION: {
                    TextView t = text(b.line, 20, Ui.TEXT);
                    t.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
                    t.setPadding(dp(4), dp(28), dp(4), dp(2));
                    break;
                }
                case SUBSECTION: {
                    TextView t = text(b.line, 16, Ui.TEXT);
                    t.setTypeface(Ui.MEDIUM);
                    t.setPadding(dp(4), dp(18), dp(4), 0);
                    break;
                }
                case TEXT: {
                    TextView t = text(b.line, 14, Ui.DIM);
                    t.setPadding(dp(4), dp(10), dp(4), 0);
                    break;
                }
                case ITEM: {
                    TextView t = text(b.line, 14, Ui.DIM);
                    t.setPadding(dp(18), dp(8), dp(4), 0);
                    t.setText(new SpannableStringBuilder("•  ").append(t.getText()));
                    break;
                }
                case ROW:
                    row(b, !afterRow);
                    afterRow = true;
                    break;
            }
        }
    }

    /**
     * A table row: its first cell as the line's name, the middle ones small under it, the last one as its text ("Project | By |
     * What it is here", "What changed | In | Reported by").
     */
    private void row(CreditsText.Block b, boolean first) {
        if (!first) {
            Ui.line(this, box, 10, 0);
        }
        List<CreditsText.Line> c = b.cells;
        if (c.isEmpty()) {
            return;
        }
        TextView name = text(c.get(0), 15, Ui.TEXT);
        name.setTypeface(Ui.MEDIUM);
        name.setPadding(dp(4), dp(first ? 12 : 10), dp(4), 0);
        if (c.size() >= 3) {
            StringBuilder mid = new StringBuilder();
            for (int i = 1; i < c.size() - 1; i++) {
                if (mid.length() > 0) {
                    mid.append("  ·  ");
                }
                mid.append(c.get(i).text);
            }
            if (mid.length() > 0) {
                TextView m = Ui.text(this, box, mid.toString(), 12.5f, Ui.FAINT);
                m.setPadding(dp(4), dp(2), dp(4), 0);
            }
        }
        if (c.size() >= 2) {
            TextView last = text(c.get(c.size() - 1), 13.5f, Ui.DIM);
            last.setPadding(dp(4), dp(3), dp(4), 0);
        }
    }

    private void title(String s) {
        TextView t = Ui.text(this, box, s, 25, Ui.TEXT);
        t.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        t.setLetterSpacing(-0.01f);
        t.setPadding(dp(4), dp(6), 0, 0);
    }

    /** @line with its links, which open in the browser. */
    private TextView text(CreditsText.Line line, float sp, int color) {
        SpannableStringBuilder s = new SpannableStringBuilder(line.text);
        for (CreditsText.Link l : line.links) {
            final String url = l.url;
            s.setSpan(new ClickableSpan() {
                @Override
                public void onClick(View v) {
                    open(url);
                }

                @Override
                public void updateDrawState(TextPaint p) {
                    p.setColor(Ui.LINK);
                    p.setUnderlineText(false);
                }
            }, l.start, l.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        TextView t = Ui.text(this, box, "", sp, color);
        t.setText(s);
        t.setLineSpacing(dp(1.5f), 1f);
        if (!line.links.isEmpty()) {
            t.setMovementMethod(LinkMovementMethod.getInstance());
            t.setHighlightColor(0x336cb2ff);
        }
        return t;
    }

    private void open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }

    /** The asset's text, or null when this build has none. */
    private String read() {
        try (InputStream in = getAssets().open(CreditsText.ASSET)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
