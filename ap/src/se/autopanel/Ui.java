package se.autopanel;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/** Small view factory. Everything is plain views, so there are no bitmaps to keep in memory. */
final class Ui {
    /** STRONG is the accent for thin parts such as sliders, which need more contrast on a light background. */
    final int ACCENT, ON_ACCENT, STRONG;
    final int BG, PANEL, RAISED, INK, MUTED, RIPPLE;
    final boolean dark;
    static final int MATCH = -1, WRAP = -2;
    final Context c;
    private final float d;

    Ui(Context c, boolean dark) {
        this.c = c;
        this.dark = dark;
        d = c.getResources().getDisplayMetrics().density;
        int[] a = Palette.accentColors(Palette.accent(c)), g = Palette.groundColors(Palette.ground(c), dark);
        ACCENT = a[0];
        ON_ACCENT = a[1];
        STRONG = dark ? a[0] : a[2];
        BG = g[0];
        PANEL = g[1];
        RAISED = g[2];
        INK = dark ? 0xfff1f4f3 : 0xff141a1c;
        MUTED = dark ? 0xffa3b0b3 : 0xff525f64;
        RIPPLE = dark ? 0x33ffffff : 0x22000000;
    }

    int dp(float v) { return Math.round(v * d); }

    GradientDrawable shape(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    TextView text(CharSequence s, float size, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    TextView title(CharSequence s) {
        TextView t = text(s, 30, INK);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    LinearLayout col() { LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setBaselineAligned(false);
        return l;
    }

    LinearLayout panel() {
        LinearLayout l = col();
        l.setBackground(shape(PANEL, 14));
        l.setPadding(dp(26), dp(22), dp(26), dp(22));
        return l;
    }

    LinearLayout.LayoutParams lp(int w, int h, float weight, int left, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w < 0 ? w : dp(w), h < 0 ? h : dp(h), weight);
        p.leftMargin = dp(left);
        p.topMargin = dp(top);
        return p;
    }

    /** A colour to choose: a filled field with its name, ringed when it is the one in use. */
    TextView swatch(String name, int fill, int ink, boolean on, View.OnClickListener l) {
        TextView t = text(on ? "\u2713 " + name : name, 17, ink);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setContentDescription(on ? name + ", in use" : name);
        GradientDrawable g = shape(fill, 10);
        g.setStroke(dp(on ? 3 : 1), on ? INK : MUTED);
        t.setBackground(press(g));
        t.setOnClickListener(l);
        return t;
    }

    TextView button(CharSequence s, boolean primary, View.OnClickListener l) {
        TextView b = text(s, 19, primary ? ON_ACCENT : INK);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setPadding(dp(24), 0, dp(24), 0);
        b.setMinHeight(dp(60));
        b.setBackground(press(shape(primary ? ACCENT : RAISED, 10)));
        b.setOnClickListener(l);
        return b;
    }

    RippleDrawable press(GradientDrawable base) {
        return new RippleDrawable(ColorStateList.valueOf(RIPPLE), base, shape(0xffffffff, 10));
    }

    /** A settings row: title and note on the left, optional control on the right. */
    LinearLayout item(CharSequence head, CharSequence note, View control) {
        LinearLayout r = row();
        r.setBackground(shape(PANEL, 12));
        r.setPadding(dp(22), dp(12), dp(22), dp(12));
        r.setMinimumHeight(dp(76));
        r.setClipChildren(false);
        r.setClipToPadding(false);
        LinearLayout t = col();
        TextView h = text(head, 20, INK);
        h.setMaxLines(1);
        h.setEllipsize(TextUtils.TruncateAt.END);
        t.addView(h);
        if (note != null) t.addView(text(note, 16, MUTED));
        r.addView(t, lp(0, WRAP, 1, 0, 0));
        if (control != null) {
            LinearLayout.LayoutParams q = lp(WRAP, WRAP, 0, 20, 0);
            if (control instanceof Switch) q.rightMargin = dp(12); // it is drawn larger than it measures
            r.addView(control, q);
        }
        return r;
    }

    Switch toggle(boolean on, final CompoundButton.OnCheckedChangeListener l) {
        Switch s = new Switch(c);
        s.setChecked(on);
        s.setMinHeight(dp(56));
        s.setMinWidth(dp(76));
        int[][] st = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(st, new int[]{STRONG, dark ? 0xffb9c4c6 : 0xff7b888c}));
        s.setTrackTintList(new ColorStateList(st, new int[]{0x99000000 | STRONG & 0xffffff, 0x668a979b}));
        s.setScaleX(1.3f);
        s.setScaleY(1.3f);
        s.setOnCheckedChangeListener(l);
        return s;
    }

    /** A large on/off tile. The word under the name always says which it is, so colour is not the only sign. */
    LinearLayout tile(CharSequence name, CharSequence state, boolean on, View.OnClickListener l) {
        LinearLayout t = col();
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(10), dp(8), dp(10));
        t.setMinimumHeight(dp(84));
        t.setBackground(press(shape(on ? ACCENT : PANEL, 14)));
        TextView n = text(name, 18, on ? ON_ACCENT : INK);
        n.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        n.setSingleLine(true);
        TextView s = text(state, 16, on ? ON_ACCENT : MUTED);
        s.setSingleLine(true);
        t.addView(n, new LinearLayout.LayoutParams(WRAP, WRAP));
        t.addView(s, new LinearLayout.LayoutParams(WRAP, WRAP));
        t.setOnClickListener(l);
        return t;
    }

    interface Slide { void to(int value); }

    SeekBar slider(int max, int value, final Slide s) {
        SeekBar b = new SeekBar(c);
        b.setMax(max);
        b.setProgress(value);
        b.setMinimumHeight(dp(56));
        b.setProgressTintList(ColorStateList.valueOf(STRONG));
        b.setThumbTintList(ColorStateList.valueOf(STRONG));
        b.setProgressBackgroundTintList(ColorStateList.valueOf(MUTED));
        b.setPadding(dp(20), dp(18), dp(20), dp(18));
        b.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar x, int v, boolean user) { if (user) s.to(v); }
            @Override public void onStartTrackingTouch(SeekBar x) { }
            @Override public void onStopTrackingTouch(SeekBar x) { }
        });
        return b;
    }

    ScrollView scroll(View v) {
        ScrollView s = new ScrollView(c);
        s.setVerticalScrollBarEnabled(false);
        s.addView(v);
        return s;
    }
}
