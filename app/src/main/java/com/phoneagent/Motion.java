package com.phoneagent;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Orca motion kit. Motion is used to explain (where something came from, that it worked), never to decorate:
 *  - press: every tappable thing shrinks slightly under the finger and springs back (+ light haptic)
 *  - enter: new content rises 12dp and fades in, staggered 40ms
 *  - success: an animated check + confirm haptic
 *  - waiting: three breathing dots, shimmer placeholders while lists load
 * Durations follow platform norms: 120ms press, 220–280ms enter, 360ms sheets.
 */
public final class Motion {
    private Motion() { }

    public static final PathInterpolator EMPHASIZED = new PathInterpolator(0.2f, 0f, 0f, 1f);

    // ---------------------------------------------------------------- press feedback
    /** Shrinks to 96% while pressed, springs back on release. Optional haptic on click. */
    public static <T extends View> T press(T v) { return press(v, true); }

    public static <T extends View> T press(T v, boolean haptic) {
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(110).setInterpolator(EMPHASIZED).start();
                    break;
                case MotionEvent.ACTION_UP:
                    if (haptic) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    // fallthrough
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(new OvershootInterpolator(2.2f)).start();
                    break;
            }
            return false;   // let the click through
        });
        return v;
    }

    public static void success(View v) {
        if (android.os.Build.VERSION.SDK_INT >= 30) v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        else v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    public static void reject(View v) {
        if (android.os.Build.VERSION.SDK_INT >= 30) v.performHapticFeedback(HapticFeedbackConstants.REJECT);
        ObjectAnimator.ofFloat(v, "translationX", 0, 14, -12, 8, -5, 0).setDuration(380).start();
    }

    // ---------------------------------------------------------------- entering
    public static void enter(View v, int index) {
        v.setAlpha(0f);
        v.setTranslationY(dp(v.getContext(), 12));
        v.animate().alpha(1f).translationY(0).setStartDelay(Math.min(index, 8) * 40L).setDuration(280).setInterpolator(EMPHASIZED).start();
    }

    public static void enterChildren(ViewGroup g) { for (int i = 0; i < g.getChildCount(); i++) enter(g.getChildAt(i), i); }

    public static void pop(View v) {
        v.setScaleX(0.6f); v.setScaleY(0.6f); v.setAlpha(0f);
        v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(360).setInterpolator(new OvershootInterpolator(2.5f)).start();
    }

    public static void crossfade(View v) {
        v.setAlpha(0f);
        v.setTranslationY(dp(v.getContext(), 6));
        v.animate().alpha(1f).translationY(0).setDuration(220).setInterpolator(EMPHASIZED).start();
    }

    public static void breathe(View v) {
        ObjectAnimator a = ObjectAnimator.ofFloat(v, "alpha", 1f, 0.25f);
        a.setDuration(800);
        a.setRepeatMode(ValueAnimator.REVERSE);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.start();
        v.setTag(R.id.tag_anim, a);
    }

    // ---------------------------------------------------------------- views
    /** Three breathing dots: "Orca is working". */
    public static View typingDots(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < 3; i++) {
            View d = new View(c);
            d.setBackgroundResource(R.drawable.dot_white);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 7), dp(c, 7));
            lp.setMarginEnd(dp(c, 5));
            row.addView(d, lp);
            ObjectAnimator a = ObjectAnimator.ofFloat(d, "translationY", 0, -dp(c, 5), 0);
            a.setDuration(900);
            a.setStartDelay(i * 150L);
            a.setRepeatCount(ValueAnimator.INFINITE);
            a.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
            a.start();
            ObjectAnimator f = ObjectAnimator.ofFloat(d, "alpha", 0.35f, 1f, 0.35f);
            f.setDuration(900);
            f.setStartDelay(i * 150L);
            f.setRepeatCount(ValueAnimator.INFINITE);
            f.start();
        }
        return row;
    }

    /** A circle that draws a check mark: used when a task finishes. */
    public static class CheckView extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG), tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float t = 1f;
        private boolean ok;
        public CheckView(Context c, boolean ok) {
            super(c);
            ring.setStyle(Paint.Style.FILL);
            tick.setStyle(Paint.Style.STROKE);
            tick.setStrokeCap(Paint.Cap.ROUND);
            tick.setStrokeJoin(Paint.Join.ROUND);
            setOk(ok);
        }
        public void setOk(boolean ok) {
            this.ok = ok;
            ring.setColor(ok ? 0xFF15905E : 0x26D23B4F);
            tick.setColor(ok ? Color.WHITE : 0xFFD23B4F);
            invalidate();
        }
        public void play() {
            t = 0f;
            ValueAnimator a = ValueAnimator.ofFloat(0, 1);
            a.setDuration(520);
            a.setInterpolator(new DecelerateInterpolator());
            a.addUpdateListener(v -> { t = (float) v.getAnimatedValue(); invalidate(); });
            a.start();
        }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f;
            float rs = Math.min(1f, t * 1.8f);
            c.drawCircle(w / 2, h / 2, r * (0.6f + 0.4f * new OvershootInterpolator(2f).getInterpolation(rs)) * (rs > 0 ? 1 : 0), ring);
            tick.setStrokeWidth(r * 0.2f);
            Path p = new Path();
            if (ok) { p.moveTo(w * 0.28f, h * 0.52f); p.lineTo(w * 0.44f, h * 0.67f); p.lineTo(w * 0.73f, h * 0.36f); }
            else { p.moveTo(w * 0.35f, h * 0.35f); p.lineTo(w * 0.65f, h * 0.65f); p.moveTo(w * 0.65f, h * 0.35f); p.lineTo(w * 0.35f, h * 0.65f); }
            float tt = Math.max(0f, (t - 0.35f) / 0.65f);
            PathMeasure pm = new PathMeasure(p, false);
            Path seg = new Path();
            float total = 0;
            do { total += pm.getLength(); } while (pm.nextContour());
            pm = new PathMeasure(p, false);
            float remaining = total * tt;
            do {
                float len = pm.getLength();
                pm.getSegment(0, Math.min(len, remaining), seg, true);
                remaining -= len;
            } while (remaining > 0 && pm.nextContour());
            c.drawPath(seg, tick);
        }
    }

    /** Grey placeholder bar with a sweeping highlight, shown while content loads. */
    public static class Shimmer extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix m = new Matrix();
        private float x;
        private ValueAnimator anim;
        public Shimmer(Context c) {
            super(c);
            anim = ValueAnimator.ofFloat(-1f, 2f);
            anim.setDuration(1300);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.addUpdateListener(v -> { x = (float) v.getAnimatedValue(); invalidate(); });
        }
        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); anim.start(); }
        @Override protected void onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow(); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            p.setShader(new LinearGradient(0, 0, w * 0.5f, 0, new int[]{0x00FFFFFF, 0x99FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
            m.setTranslate(x * w, 0);
            p.getShader().setLocalMatrix(m);
            c.drawRoundRect(0, 0, w, h, h / 2, h / 2, p);
        }
    }

    public static View skeletonRows(Context c, int rows) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < rows; i++) {
            Shimmer s = new Shimmer(c);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(c, 14));
            lp.setMargins(dp(c, 16), dp(c, 16), dp(c, i % 2 == 0 ? 60 : 120), dp(c, 4));
            l.addView(s, lp);
        }
        return l;
    }

    // ---------------------------------------------------------------- bottom sheet
    /** A sheet that slides up from the bottom (Apple / Uber pattern): drag handle, title, content. */
    public static Dialog sheet(Activity a, String title, View content) {
        Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFFFFF);
        float r = dp(a, 28);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        bg.setStroke(dp(a, 1), 0xFFCDEED6);
        box.setBackground(bg);
        box.setPadding(0, dp(a, 10), 0, dp(a, 12));
        View handle = new View(a);
        GradientDrawable hb = new GradientDrawable();
        hb.setColor(0xFFE5E5E8);
        hb.setCornerRadius(dp(a, 3));
        handle.setBackground(hb);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(a, 40), dp(a, 5));
        hl.gravity = Gravity.CENTER_HORIZONTAL;
        hl.bottomMargin = dp(a, 12);
        box.addView(handle, hl);
        if (title != null) {
            TextView t = Ui.title(a, title);
            t.setPadding(dp(a, 20), 0, dp(a, 20), dp(a, 8));
            box.addView(t);
        }
        box.addView(content, new LinearLayout.LayoutParams(-1, -2));
        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.setWindowAnimations(R.style.SheetAnim);
            w.setDimAmount(0.6f);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        return d;
    }

    // ---------------------------------------------------------------- snackbar
    /** Bottom message with an optional action (e.g. Retry). Never fail silently. */
    public static void snack(Activity a, String msg, String action, Runnable onAction) {
        FrameLayout root = a.findViewById(android.R.id.content);
        if (root == null) return;
        View old = root.findViewWithTag("snack");
        if (old != null) root.removeView(old);
        LinearLayout bar = new LinearLayout(a);
        bar.setTag("snack");
        bar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF21B1A26);
        bg.setCornerRadius(dp(a, 18));
        bar.setBackground(bg);
        bar.setElevation(dp(a, 12));
        bar.setPadding(dp(a, 18), dp(a, 6), dp(a, 8), dp(a, 6));
        bar.setMinimumHeight(dp(a, 52));
        TextView t = Ui.text(a, msg, 14, Color.WHITE, false);
        bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (action != null) {
            TextView b = Ui.text(a, action, 14, 0xFF7FE0A2, true);
            b.setPadding(dp(a, 14), dp(a, 12), dp(a, 12), dp(a, 12));
            b.setBackgroundResource(R.drawable.bg_ripple_round);
            b.setOnClickListener(v -> { root.removeView(bar); if (onAction != null) onAction.run(); });
            bar.addView(b);
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        lp.setMargins(dp(a, 12), 0, dp(a, 12), dp(a, 96));
        root.addView(bar, lp);
        bar.setTranslationY(dp(a, 40));
        bar.setAlpha(0f);
        bar.animate().translationY(0).alpha(1f).setDuration(260).setInterpolator(EMPHASIZED).start();
        bar.postDelayed(() -> bar.animate().alpha(0f).translationY(dp(a, 20)).setDuration(200)
                .setListener(new AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(Animator an) { root.removeView(bar); }
                }).start(), action != null ? 6000 : 3000);
    }

    public static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }
}
