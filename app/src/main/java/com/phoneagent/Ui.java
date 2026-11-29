package com.phoneagent;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * Orca design system in code (from the "Orca Mobile Redesign" mock):
 *  - soft mint glow behind every screen, crisp white cards with a faint mint edge
 *  - black is the one action colour; green and red are only for status
 *  - one typeface, Manrope (400 / 600 / 700 / 800), tight titles
 *  - 16dp screen margins, 44dp+ touch targets, radii 12 / 16 / 20 / 22
 */
public final class Ui {
    // colours (names kept stable so every screen picks the theme up)
    public static final int BG = 0xFFF4FAF5, SURFACE = 0xFFFFFFFF, SURFACE2 = 0xFFF0F0F2, LINE = 0xFFE5E5E8,
            TEXT = 0xFF111114, MUTED = 0xFF6B6B73, DIM = 0xFF9A9AA2, SOFT = 0xFF3F3F46,
            ACCENT = 0xFF111114, ACCENT_SOFT = 0xFF3F3F46,
            SUCCESS = 0xFF15905E, SUCCESS_SOFT = 0xFFE3F6ED, WARN = 0xFFB8660F,
            DANGER = 0xFFD23B4F, DANGER_SOFT = 0xFFFDE8EB,
            MINT = 0xFF1E7A45, MINT_SOFT = 0xFFE6F8EA, VSOFT = 0xFFF0F0F2;

    public static final int W400 = 400, W600 = 600, W700 = 700, W800 = 800;
    private static final Typeface[] FONTS = new Typeface[4];

    private Ui() { }

    /** Manrope at one of four weights, loaded once; falls back to the system sans. */
    public static Typeface font(Context c, int weight) {
        int i = weight >= 800 ? 3 : weight >= 700 ? 2 : weight >= 600 ? 1 : 0;
        if (FONTS[i] == null) {
            int[] ids = {R.font.manrope_400, R.font.manrope_600, R.font.manrope_700, R.font.manrope_800};
            try { FONTS[i] = c.getResources().getFont(ids[i]); }
            catch (Exception e) { FONTS[i] = Typeface.create("sans-serif", i >= 2 ? Typeface.BOLD : Typeface.NORMAL); }
        }
        return FONTS[i];
    }

    public static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    // ------------------------------------------------------------ layout
    public static LinearLayout col(Context c) { LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }
    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    public static View space(Context c, int dp) { View v = new View(c); v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, dp))); return v; }
    public static View grow(Context c) { View v = new View(c); v.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1)); return v; }
    public static LinearLayout.LayoutParams matchWrap() { return new LinearLayout.LayoutParams(-1, -2); }
    public static LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1); }

    /** Soft layered shadow like the mock's card shadow (hairline + 1px + 12px blur). */
    public static <T extends View> T lift(T v, float elevationDp) {
        v.setElevation(dp(v.getContext(), elevationDp));
        if (Build.VERSION.SDK_INT >= 28) { v.setOutlineAmbientShadowColor(0x26000000); v.setOutlineSpotShadowColor(0x33000000); }
        return v;
    }

    public static LinearLayout card(Context c) {
        LinearLayout l = col(c);
        l.setBackgroundResource(R.drawable.bg_card);
        int p = dp(c, 16);
        l.setPadding(p, p, p, p);
        return lift(l, 2);
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, dp(c, 1))));
        return v;
    }

    // ------------------------------------------------------------ text
    public static TextView text(Context c, CharSequence s, float sp, int color, int weight) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.18f);
        t.setTypeface(font(c, weight));
        return t;
    }
    /** medium=true → bold (700), false → regular (400). */
    public static TextView text(Context c, CharSequence s, float sp, int color, boolean medium) {
        return text(c, s, sp, color, medium ? W700 : W400);
    }
    public static TextView display(Context c, CharSequence s) {
        TextView t = text(c, s, 28, TEXT, W800);
        t.setLetterSpacing(-0.025f);
        t.setLineSpacing(0, 1.08f);
        return t;
    }
    /** Screen titles ("Sessions", "Settings"): 26sp extra-bold, tight. */
    public static TextView title(Context c, CharSequence s) {
        TextView t = text(c, s, 26, TEXT, W800);
        t.setLetterSpacing(-0.03f);
        t.setIncludeFontPadding(false);
        return t;
    }
    public static TextView headline(Context c, CharSequence s) { return text(c, s, 15, TEXT, W700); }
    public static TextView body(Context c, CharSequence s) { return text(c, s, 15, SOFT, W400); }
    public static TextView caption(Context c, CharSequence s) { return text(c, s, 13, MUTED, W600); }
    /** Group label ("Control", "Today"): 13sp bold grey, sentence case. */
    public static TextView label(Context c, CharSequence s) {
        TextView t = text(c, s, 12.5f, MUTED, W600);
        t.setPadding(dp(c, 4), 0, dp(c, 4), 0);
        return t;
    }
    public static TextView mono(Context c, CharSequence s, float sp) {
        TextView t = text(c, s, sp, TEXT, W400);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        return t;
    }
    public static TextView oneLine(TextView t) { t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END); return t; }

    // ------------------------------------------------------------ buttons
    /** The action button: solid black, white label, 56dp, radius 18. */
    public static TextView primary(Context c, String s) {
        TextView b = text(c, s, 15, Color.WHITE, W800);
        b.setGravity(Gravity.CENTER);
        b.setBackgroundResource(R.drawable.bg_btn_primary);
        b.setMinHeight(dp(c, 54));
        b.setPadding(dp(c, 20), 0, dp(c, 20), 0);
        return Motion.press(b);
    }
    /** Secondary: white card button. */
    public static TextView outline(Context c, String s) {
        TextView b = text(c, s, 15, TEXT, W800);
        b.setGravity(Gravity.CENTER);
        b.setBackgroundResource(R.drawable.bg_btn_outline);
        b.setMinHeight(dp(c, 54));
        b.setPadding(dp(c, 20), 0, dp(c, 20), 0);
        lift(b, 1.5f);
        return Motion.press(b);
    }
    /** Destructive: red with white label. */
    public static TextView danger(Context c, String s) {
        TextView b = text(c, s, 15, Color.WHITE, W800);
        b.setGravity(Gravity.CENTER);
        b.setBackgroundResource(R.drawable.bg_btn_danger);
        b.setMinHeight(dp(c, 54));
        b.setPadding(dp(c, 20), 0, dp(c, 20), 0);
        return Motion.press(b);
    }
    public static TextView chip(Context c, String s, boolean on) {
        TextView b = text(c, s, 13, on ? Color.WHITE : TEXT, W700);
        b.setGravity(Gravity.CENTER);
        b.setBackgroundResource(on ? R.drawable.bg_chip_on : R.drawable.bg_chip);
        b.setMinHeight(dp(c, 36));
        b.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        return Motion.press(b);
    }
    /** Round white button with an icon (back, export…). */
    public static ImageView iconButton(Context c, int icon, String desc) {
        ImageView v = new ImageView(c);
        v.setImageResource(icon);
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setBackgroundResource(R.drawable.bg_icon_btn);
        v.setContentDescription(desc);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
        lift(v, 1.5f);
        return Motion.press(v);
    }
    public static ImageView plainIcon(Context c, int icon, String desc) {
        ImageView v = new ImageView(c);
        v.setImageResource(icon);
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setBackgroundResource(R.drawable.bg_ripple_round);
        v.setContentDescription(desc);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)));
        return v;
    }

    /** Small neutral capsule (e.g. "Running"). filled = grey chip, else outlined. */
    public static TextView pill(Context c, String s, boolean filled) {
        TextView t = text(c, s, 12, TEXT, W800);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, 99));
        if (filled) g.setColor(VSOFT); else { g.setColor(SURFACE); g.setStroke(dp(c, 1), LINE); }
        t.setBackground(g);
        t.setPadding(dp(c, 9), dp(c, 4), dp(c, 9), dp(c, 4));
        return t;
    }

    /** Status capsule: meaning in colour AND icon + word. Done ✓ green, Error ⚠ red, Running grey. */
    public static TextView statusPill(Context c, String status) {
        int fg, bg, icon = 0;
        switch (status) {
            case "done": case "idle": fg = SUCCESS; bg = SUCCESS_SOFT; icon = R.drawable.ic_check_done; break;
            case "error": fg = DANGER; bg = DANGER_SOFT; icon = R.drawable.ic_alert_bad; break;
            case "stopped": fg = WARN; bg = 0xFFFCF0E2; icon = R.drawable.ic_square_warn; break;
            default: fg = TEXT; bg = VSOFT;
        }
        TextView t = text(c, statusLabel(status), 12, fg, W700);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, 99));
        g.setColor(bg);
        g.setStroke(Math.max(1, dp(c, 1)), (fg & 0x00FFFFFF) | 0x33000000);
        t.setBackground(g);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setMinHeight(dp(c, 24));
        if (icon != 0) {
            t.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
            t.setCompoundDrawablePadding(dp(c, 4));
            t.setPadding(dp(c, 7), 0, dp(c, 9), 0);
        } else t.setPadding(dp(c, 9), 0, dp(c, 9), 0);
        t.setContentDescription("Status: " + statusLabel(status));
        return t;
    }

    /** Rounded tile with an app's real launcher icon; falls back to the Orca swirl. */
    private static final android.util.LruCache<String, Drawable.ConstantState> ICONS = new android.util.LruCache<>(64);

    /** App icons are cached: loading them from the package manager on every list render was a big part of the lag. */
    static Drawable appIcon(Context c, String pkg) {
        Drawable.ConstantState cs = ICONS.get(pkg);
        if (cs != null) return cs.newDrawable(c.getResources()).mutate();
        try {
            Drawable d = c.getPackageManager().getApplicationIcon(pkg);
            if (d.getConstantState() != null) ICONS.put(pkg, d.getConstantState());
            return d;
        } catch (Exception e) { return null; }
    }

    public static FrameLayout appTile(Context c, String pkg, int sizeDp) {
        FrameLayout f = new FrameLayout(c);
        f.setBackgroundResource(R.drawable.bg_app_icon);
        f.setClipToOutline(true);
        ImageView iv = new ImageView(c);
        Drawable d = null;
        if (pkg != null && !pkg.isEmpty()) d = appIcon(c, pkg);
        int inner;
        if (d != null) { iv.setImageDrawable(d); inner = dp(c, sizeDp * 0.82f); }
        else { iv.setImageResource(R.drawable.orca_mark); inner = dp(c, sizeDp * 0.62f); }
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        f.addView(iv, new FrameLayout.LayoutParams(inner, inner, Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return f;
    }

    /** Small mint square holding an icon (chips, model pill, stats). */
    public static FrameLayout mintIcon(Context c, int icon, int boxDp, int iconDp) {
        FrameLayout f = new FrameLayout(c);
        GradientDrawable g = new GradientDrawable();
        g.setColor(MINT_SOFT);
        g.setCornerRadius(dp(c, boxDp * 0.3f));
        f.setBackground(g);
        ImageView iv = new ImageView(c);
        iv.setImageResource(icon);
        iv.setColorFilter(MINT);
        f.addView(iv, new FrameLayout.LayoutParams(dp(c, iconDp), dp(c, iconDp), Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(c, boxDp), dp(c, boxDp)));
        return f;
    }

    /** "Recent ........ See all" — 17sp section title with a grey action. */
    public static LinearLayout sectionHeader(Context c, String title, String action, View.OnClickListener click) {
        LinearLayout r = row(c);
        r.setPadding(0, dp(c, 20), 0, dp(c, 6));
        r.addView(text(c, title, 17, TEXT, W800), weight());
        if (action != null) {
            TextView a = text(c, action, 14, MUTED, W700);
            a.setMinHeight(dp(c, 44));
            a.setGravity(Gravity.CENTER_VERTICAL);
            a.setPadding(dp(c, 12), 0, dp(c, 4), 0);
            a.setOnClickListener(click);
            Motion.press(a);
            r.addView(a);
        }
        return r;
    }

    /** Window background: the mint app colour with three soft green glows (top-left, right, left-middle). */
    public static class Aura extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix m = new Matrix();
        public Aura(Context c) { }
        @Override public void draw(Canvas cv) {
            Rect b = getBounds();
            float w = b.width(), h = b.height();
            p.setShader(null);
            p.setColor(BG);
            cv.drawRect(b, p);
            // CSS: radial-gradient(90% 45% at 15% 2%, #9ff0b4, transparent 70%) … elliptical glows
            glow(cv, w * 0.15f, h * 0.02f, w * 0.90f, h * 0.45f, 0xFF9FF0B4, 0.70f);
            glow(cv, w * 1.00f, h * 0.30f, w * 0.80f, h * 0.45f, 0xFFD4F7A0, 0.65f);
            glow(cv, w * 0.00f, h * 0.62f, w * 0.90f, h * 0.40f, 0xFFBDF5CB, 0.70f);
        }
        private void glow(Canvas cv, float x, float y, float rx, float ry, int color, float stop) {
            RadialGradient g = new RadialGradient(0, 0, 1f, new int[]{color, color & 0x00FFFFFF}, new float[]{0f, stop}, Shader.TileMode.CLAMP);
            m.reset();
            m.setScale(rx, ry);
            m.postTranslate(x, y);
            g.setLocalMatrix(m);
            p.setShader(g);
            cv.drawRect(getBounds(), p);
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    public static View dot(Context c, boolean on) {
        View v = new View(c);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(on ? SUCCESS : LINE);
        v.setBackground(g);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 8), dp(c, 8)));
        return v;
    }

    // ------------------------------------------------------------ rows
    /** Settings-style row: grey icon square, title + subtitle, trailing value, chevron. 64dp. */
    /**
     * List row in the compact settings-list style: small line icon · label (· optional one-line hint) · value · chevron.
     * No icon boxes, no dividers — rows breathe inside a white group card.
     */
    public static LinearLayout navRow(Context c, int icon, String title, String sub, String value, View.OnClickListener click) {
        LinearLayout r = row(c);
        r.setMinimumHeight(dp(c, 50));
        r.setPadding(dp(c, 16), dp(c, 9), dp(c, 12), dp(c, 9));
        r.setBackgroundResource(R.drawable.bg_ripple);
        if (icon != 0) r.addView(rowIcon(c, icon));
        LinearLayout texts = col(c);
        texts.addView(oneLine(text(c, title, 15, TEXT, W600)));
        if (sub != null && !sub.isEmpty()) {
            TextView st = text(c, sub, 12.5f, MUTED, W400);
            st.setMaxLines(2);
            st.setPadding(0, dp(c, 1), 0, 0);
            texts.addView(st);
        }
        r.addView(texts, weight());
        if (value != null && !value.isEmpty()) {
            TextView v = oneLine(text(c, value, 13, MUTED, W600));
            v.setMaxWidth(dp(c, 140));
            v.setPadding(dp(c, 8), 0, dp(c, 2), 0);
            r.addView(v);
        }
        ImageView chev = new ImageView(c);
        chev.setImageResource(R.drawable.ic_chevron);
        chev.setColorFilter(DIM);
        r.addView(chev, new LinearLayout.LayoutParams(dp(c, 16), dp(c, 16)));
        if (click != null) { r.setOnClickListener(click); Motion.press(r, false); }
        return r;
    }

    /** The plain 18 dp line icon at the start of a list row. */
    public static ImageView rowIcon(Context c, int icon) {
        ImageView i = new ImageView(c);
        i.setImageResource(icon);
        i.setColorFilter(SOFT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 19), dp(c, 19));
        lp.setMarginEnd(dp(c, 14));
        i.setLayoutParams(lp);
        return i;
    }

    public interface Toggle { void on(boolean checked); }

    public static LinearLayout switchRow(Context c, String title, String sub, boolean checked, Toggle t) {
        return switchRow(c, 0, title, sub, checked, t);
    }

    public static LinearLayout switchRow(Context c, int icon, String title, String sub, boolean checked, Toggle t) {
        LinearLayout r = row(c);
        r.setMinimumHeight(dp(c, 50));
        r.setPadding(dp(c, 16), dp(c, 9), dp(c, 12), dp(c, 9));
        r.setBackgroundResource(R.drawable.bg_ripple);
        if (icon != 0) r.addView(rowIcon(c, icon));
        LinearLayout texts = col(c);
        texts.addView(text(c, title, 15, TEXT, W600));
        if (sub != null && !sub.isEmpty()) {
            TextView st = text(c, sub, 12.5f, MUTED, W400);
            st.setPadding(0, dp(c, 1), 0, 0);
            texts.addView(st);
        }
        r.addView(texts, weight());
        Switch s = toggle(c, checked, SUCCESS);
        s.setScaleX(0.88f);
        s.setScaleY(0.88f);
        s.setOnCheckedChangeListener((b, v) -> t.on(v));
        r.addView(s);
        r.setOnClickListener(v -> s.toggle());
        return r;
    }

    /** iOS-like switch: white thumb, green (or given) track when on, grey when off. */
    public static Switch toggle(Context c, boolean checked, int onColor) {
        Switch s = new Switch(c);
        s.setChecked(checked);
        int[][] states = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(states, new int[]{Color.WHITE, Color.WHITE}));
        s.setTrackTintList(new ColorStateList(states, new int[]{onColor, LINE}));
        s.setTrackTintMode(android.graphics.PorterDuff.Mode.SRC);
        return s;
    }

    public interface Pick { void on(int index); }

    /** Segmented control (mock ".seg"): grey track, white thumb that slides to the chosen option. */
    public static View options(Context c, String[] labels, int selected, Pick pick) {
        FrameLayout box = new FrameLayout(c);
        box.setBackgroundResource(R.drawable.bg_segment);
        int p = dp(c, 3);
        box.setPadding(p, p, p, p);
        View thumb = new View(c);
        thumb.setBackgroundResource(R.drawable.bg_segment_on);
        lift(thumb, 1);
        box.addView(thumb, new FrameLayout.LayoutParams(0, dp(c, 36)));
        LinearLayout r = row(c);
        r.setElevation(dp(c, 3));                 // labels sit above the elevated thumb
        box.addView(r, new FrameLayout.LayoutParams(-1, dp(c, 36)));
        TextView[] views = new TextView[labels.length];
        final int[] cur = {selected};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView t = oneLine(text(c, labels[i], 13, i == selected ? TEXT : MUTED, W700));
            t.setGravity(Gravity.CENTER);
            views[i] = t;
            t.setOnClickListener(v -> {
                if (idx == cur[0]) return;
                cur[0] = idx;
                v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                thumb.animate().translationX(idx * thumb.getWidth()).setDuration(320).setInterpolator(new Overlay.Spring(0.8f)).start();
                for (int j = 0; j < views.length; j++) views[j].setTextColor(j == idx ? TEXT : MUTED);
                pick.on(idx);
            });
            r.addView(t, new LinearLayout.LayoutParams(0, -1, 1));
        }
        box.post(() -> {
            int w = (box.getWidth() - 2 * p) / labels.length;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) thumb.getLayoutParams();
            lp.width = w;
            thumb.setLayoutParams(lp);
            thumb.setTranslationX(cur[0] * w);
        });
        return box;
    }

    /** Groups rows in one white rounded card (hairline border, no row dividers — the compact list style). */
    public static LinearLayout group(Context c, View... rows) {
        LinearLayout g = col(c);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(c, 18));
        bg.setStroke(Math.max(1, dp(c, 1)), 0xFFE9ECEA);
        g.setBackground(bg);
        g.setClipToOutline(true);
        g.setPadding(0, dp(c, 4), 0, dp(c, 4));
        lift(g, 1);
        for (View v : rows) if (v != null) g.addView(v, matchWrap());
        return g;
    }

    public static EditText input(Context c, String hint, String value, boolean secret) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        e.setTextSize(15);
        e.setTypeface(font(c, W400));
        e.setBackgroundResource(R.drawable.bg_input);
        e.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        e.setMinHeight(dp(c, 50));
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        else e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        return e;
    }

    public static EditText multiline(Context c, String hint, String value, int minLines) {
        EditText e = input(c, hint, value, false);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setMinLines(minLines);
        e.setGravity(Gravity.TOP);
        e.setSingleLine(false);
        return e;
    }

    // ------------------------------------------------------------ screen scaffolding

    /** Top bar: round back button, title, optional trailing actions. */
    public static LinearLayout topBar(Activity a, String title, boolean back, View... actions) {
        LinearLayout bar = row(a);
        bar.setMinimumHeight(dp(a, 56));
        bar.setPadding(dp(a, 16), dp(a, 4), dp(a, 16), dp(a, 4));
        if (back) {
            ImageView b = iconButton(a, R.drawable.ic_back, "Back");
            b.setOnClickListener(v -> a.finish());
            bar.addView(b);
        }
        TextView t = oneLine(text(a, title, 18, TEXT, W800));
        t.setLetterSpacing(-0.02f);
        t.setPadding(dp(a, back ? 12 : 0), 0, dp(a, 8), 0);
        bar.addView(t, weight());
        for (View v : actions) bar.addView(v);
        return bar;
    }

    public interface ImeListener { void onIme(boolean visible); }

    public static void applyInsets(View root) { applyInsets(root, null); }

    /** Edge-to-edge padding, with the keyboard treated as part of the bottom inset. */
    public static void applyInsets(View root, ImeListener ime) {
        final boolean[] last = {false};
        final int l = root.getPaddingLeft(), t = root.getPaddingTop(), r = root.getPaddingRight(), b = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((v, in) -> {
            int top, bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                top = in.getInsets(WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top;
                bottom = Math.max(in.getInsets(WindowInsets.Type.navigationBars()).bottom, in.getInsets(WindowInsets.Type.ime()).bottom);
            } else {
                top = in.getSystemWindowInsetTop();
                bottom = in.getSystemWindowInsetBottom();
            }
            v.setPadding(l, t + top, r, b + bottom);
            if (ime != null && Build.VERSION.SDK_INT >= 30) {
                boolean vis = in.isVisible(WindowInsets.Type.ime());
                if (vis != last[0]) { last[0] = vis; ime.onIme(vis); }
            }
            return in;
        });
        root.requestApplyInsets();
    }

    public static void setup(Activity a) {
        a.getWindow().setBackgroundDrawable(new Aura(a));
        a.getWindow().setStatusBarColor(Color.TRANSPARENT);
        a.getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 30) {
            a.getWindow().setDecorFitsSystemWindows(false);
            // getDecorView() creates the decor first; Window.getInsetsController() before setContentView() throws
            android.view.WindowInsetsController ic = a.getWindow().getDecorView().getWindowInsetsController();
            if (ic != null) {
                int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ic.setSystemBarsAppearance(light, light);
            }
        } else a.getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    public static AlertDialog.Builder dialog(Context c) {
        return new AlertDialog.Builder(c, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
    }

    public static FrameLayout.LayoutParams frame(int w, int h, int gravity) { return new FrameLayout.LayoutParams(w, h, gravity); }

    public static ViewGroup.MarginLayoutParams margins(ViewGroup.MarginLayoutParams lp, Context c, int l, int t, int r, int b) {
        lp.setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        return lp;
    }

    // ------------------------------------------------------------ formatting
    public static String when(long ms) {
        Calendar now = Calendar.getInstance(), then = Calendar.getInstance();
        then.setTimeInMillis(ms);
        long diff = System.currentTimeMillis() - ms;
        if (diff < 60_000) return "just now";
        if (diff < 3_600_000) return (diff / 60_000) + " min ago";
        boolean today = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR);
        if (today) return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(ms));
        now.add(Calendar.DAY_OF_YEAR, -1);
        boolean yesterday = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR);
        if (yesterday) return "Yesterday";
        return new SimpleDateFormat("d MMM", Locale.getDefault()).format(new Date(ms));
    }

    /** "Today" / "Yesterday" / "Mon 24 Nov" — the day group a session belongs to. */
    public static String dayGroup(long ms) {
        Calendar now = Calendar.getInstance(), then = Calendar.getInstance();
        then.setTimeInMillis(ms);
        if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)) return "Today";
        now.add(Calendar.DAY_OF_YEAR, -1);
        if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)) return "Yesterday";
        return new SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(new Date(ms));
    }

    public static String bytes(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return (b / 1024) + " KB";
        return String.format(Locale.US, "%.1f MB", b / 1048576.0);
    }

    public static String tokens(int n) { return n < 1000 ? n + "" : String.format(Locale.US, "%.1fk", n / 1000.0); }

    public static String statusLabel(String s) {
        switch (s) {
            case "running": return "Running";
            case "done": return "Done";
            case "idle": return "Replied";
            case "stopped": return "Stopped";
            case "error": return "Error";
            default: return s;
        }
    }
}
