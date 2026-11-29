package com.phoneagent;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;

import java.util.ArrayList;
import java.util.List;

/**
 * Shows Orca's "finger": a ripple where it taps and a fading trail for swipes and drags.
 * A full-screen, non-touchable accessibility overlay, so it never blocks the app underneath.
 */
public class TouchViz {
    private final Context ctx;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Canvas_ view;

    public TouchViz(Context c) {
        ctx = c;
        wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
    }

    private boolean on() { return new Prefs(ctx).b("show_touches", true); }
    public void tap(int x, int y) { if (on()) main.post(() -> { ensure(); view.addRipple(x, y, false); }); }
    public void press(int x, int y) { if (on()) main.post(() -> { ensure(); view.addRipple(x, y, true); }); }
    public void stroke(List<int[]> pts, long ms) { if (on()) main.post(() -> { ensure(); view.addTrail(pts, ms); }); }

    public void remove() {
        main.post(() -> { if (view != null && view.getParent() != null) wm.removeView(view); view = null; });
    }

    private void ensure() {
        if (view != null && view.getParent() != null) return;
        view = new Canvas_(ctx);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        wm.addView(view, lp);
    }

    /** Draw surface. Every effect is a small animation that removes itself. */
    static class Canvas_ extends View {
        final float dp;
        final List<Effect> effects = new ArrayList<>();
        final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
        Canvas_(Context c) {
            super(c);
            dp = c.getResources().getDisplayMetrics().density;
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(2.5f * dp);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeWidth(6 * dp);
        }

        static class Effect { float x, y, t; boolean hold; Path path; long ms; boolean trail; }

        void addRipple(float x, float y, boolean hold) {
            Effect e = new Effect();
            e.x = x; e.y = y; e.hold = hold;
            run(e, hold ? 900 : 520);
        }

        void addTrail(List<int[]> pts, long ms) {
            if (pts.isEmpty()) return;
            Effect e = new Effect();
            e.trail = true;
            e.path = new Path();
            e.path.moveTo(pts.get(0)[0], pts.get(0)[1]);
            for (int i = 1; i < pts.size(); i++) e.path.lineTo(pts.get(i)[0], pts.get(i)[1]);
            int[] last = pts.get(pts.size() - 1);
            e.x = last[0]; e.y = last[1];
            run(e, Math.max(500, ms + 400));
        }

        void run(Effect e, long dur) {
            effects.add(e);
            ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(dur);
            a.setInterpolator(new DecelerateInterpolator(1.6f));
            a.addUpdateListener(v -> { e.t = (float) v.getAnimatedValue(); invalidate(); });
            a.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator an) { effects.remove(e); invalidate(); }
            });
            a.start();
        }

        @Override protected void onDraw(Canvas c) {
            for (Effect e : new ArrayList<>(effects)) {
                float fade = 1f - e.t;
                if (e.trail) {
                    line.setColor(0xFF3FD98A);
                    line.setAlpha((int) (170 * fade));
                    c.drawPath(e.path, line);
                }
                // finger dot + expanding ring
                float r0 = 14 * dp, r1 = (e.hold ? 46 : 36) * dp;
                fill.setColor(0xFFFFFFFF);
                fill.setAlpha((int) (200 * fade));
                c.drawCircle(e.x, e.y, r0 * (1f - 0.25f * e.t), fill);
                ring.setColor(0xFF15905E);
                ring.setAlpha((int) (230 * fade));
                c.drawCircle(e.x, e.y, r0 + (r1 - r0) * e.t, ring);
                // dark halo so it reads on light screens too
                ring.setColor(0xFF000000);
                ring.setAlpha((int) (90 * fade));
                c.drawCircle(e.x, e.y, r0 + (r1 - r0) * e.t + 2.5f * dp, ring);
            }
        }
    }
}
