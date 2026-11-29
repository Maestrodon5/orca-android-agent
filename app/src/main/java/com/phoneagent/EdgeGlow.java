package com.phoneagent;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * The mint/lime glow around the screen edge — the same look as when the assistant opens. For a task it sweeps in
 * brightly, then settles into a soft, slowly drifting edge for as long as Orca is working, and fades out at the end.
 */
final class EdgeGlow extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private ValueAnimator clock, fade;
    private float t, level, intro;
    private int frame;
    private final float dp;

    EdgeGlow(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        p.setStyle(Paint.Style.STROKE);
    }

    void start() {
        if (fade != null) fade.cancel();
        if (clock == null) {
            clock = ValueAnimator.ofFloat(0f, 1f);
            clock.setDuration(1000);
            clock.setRepeatCount(ValueAnimator.INFINITE);
            clock.setInterpolator(new LinearInterpolator());
            clock.addUpdateListener(a -> {
                t += 0.016f;
                if (intro > 0f) intro = Math.max(0f, intro - 0.016f / 1.5f);
                if (intro > 0f || (frame++ % 3) == 0) invalidate();     // ~20 fps once settled: easy on the battery
            });
            clock.start();
        }
        intro = 1f;                                  // the opening sweep, like the assistant
        fade = ValueAnimator.ofFloat(level, 1f);
        fade.setDuration(250);
        fade.addUpdateListener(a -> level = (float) a.getAnimatedValue());
        fade.start();
    }

    void stop(Runnable done) {
        if (fade != null) fade.cancel();
        fade = ValueAnimator.ofFloat(level, 0f);
        fade.setDuration(450);
        fade.addUpdateListener(a -> { level = (float) a.getAnimatedValue(); invalidate(); });
        fade.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) {
                if (clock != null) clock.cancel();
                clock = null;
                if (done != null) done.run();
            }
        });
        fade.start();
    }

    @Override protected void onDetachedFromWindow() { if (clock != null) clock.cancel(); super.onDetachedFromWindow(); }

    @Override protected void onDraw(Canvas c) {
        if (level <= 0.01f) return;
        float w = getWidth(), h = getHeight();
        // sweep: fast during the intro, then a slow drift
        float shift = intro > 0f ? (1f - intro) * w * 2 : (t * 0.18f % 1f) * w * 2;
        p.setShader(new LinearGradient(-w + shift, 0, shift, h, new int[]{0x003FD98A, 0xFF3FD98A, 0xFFD6F28F, 0xFF7FE0C0, 0x003FD98A},
                null, Shader.TileMode.MIRROR));
        float breathe = 0.42f + 0.18f * (float) Math.sin(t * 1.6f);       // soft while working
        float a = Math.min(1f, Math.max(intro > 0.35f ? 1f : intro / 0.35f, breathe) * level);
        float rad = 34 * dp;
        // a soft edge from three strokes (cheap on the GPU, no blur pass)
        float[] widths = {22 * dp, 12 * dp, 5 * dp};
        float[] alphas = {0.22f, 0.45f, 0.95f};
        for (int i = 0; i < 3; i++) {
            p.setStrokeWidth(widths[i]);
            p.setAlpha((int) (210 * a * alphas[i]));
            float inset = widths[i] / 2f;
            r.set(inset, inset, w - inset, h - inset);
            c.drawRoundRect(r, rad, rad, p);
        }
    }
}
