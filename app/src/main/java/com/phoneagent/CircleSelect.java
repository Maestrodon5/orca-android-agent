package com.phoneagent;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * "Circle to ask", like Gemini / Circle to Search: the screen freezes and dims, the user circles, scribbles or taps
 * what they mean, and a selection box with corner handles appears. The box can be resized from any corner or moved by
 * dragging inside it; drawing outside it starts a new selection. Every finished gesture reports the region in
 * screenshot-pixel coordinates so the caller can cut that piece out and attach it.
 */
final class CircleSelect {

    interface Listener {
        /** The selection changed (bitmap pixel coordinates). */
        void onSelection(Rect region);
        /** "Whole screen" was tapped. */
        void onWholeScreen();
        /** ✕ or Back before anything was chosen. */
        void onCancel();
    }

    private final Context c;
    private final WindowManager wm;
    private final Bitmap shot;
    private final Listener listener;
    private final float dp;
    private FrameLayout root;
    private SelectView view;
    private TextView hint;

    CircleSelect(Context c, WindowManager wm, Bitmap shot, Listener l) {
        this.c = c;
        this.wm = wm;
        this.shot = shot;
        this.listener = l;
        this.dp = c.getResources().getDisplayMetrics().density;
    }

    private int px(float v) { return Math.round(v * dp); }

    boolean hasSelection() { return view != null && view.sel != null; }

    View rootView() { return root; }

    void show() {
        root = new FrameLayout(c) {
            @Override public boolean dispatchKeyEvent(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && e.getAction() == KeyEvent.ACTION_UP) { listener.onCancel(); return true; }
                return super.dispatchKeyEvent(e);
            }
        };
        view = new SelectView(c);
        root.addView(view, new FrameLayout.LayoutParams(-1, -1));

        // top bar: ✕ · hint · Whole screen
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(px(14), px(10), px(14), px(10));
        ImageView close = new ImageView(c);
        close.setImageResource(R.drawable.ic_x);
        close.setColorFilter(Ui.TEXT);
        close.setPadding(px(9), px(9), px(9), px(9));
        close.setBackground(round(0xF2FFFFFF, 99));
        close.setElevation(px(4));
        close.setContentDescription("Cancel");
        close.setOnClickListener(v -> listener.onCancel());
        top.addView(close, new LinearLayout.LayoutParams(px(40), px(40)));
        top.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
        TextView whole = Ui.text(c, "Whole screen", 13.5f, Ui.TEXT, Ui.W700);
        whole.setGravity(Gravity.CENTER);
        whole.setPadding(px(14), 0, px(14), 0);
        whole.setBackground(round(0xF2FFFFFF, 99));
        whole.setElevation(px(4));
        whole.setOnClickListener(v -> listener.onWholeScreen());
        top.addView(whole, new LinearLayout.LayoutParams(-2, px(40)));
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        hint = Ui.text(c, "Circle, scribble or tap what you want to ask about", 13.5f, Color.WHITE, Ui.W600);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(px(16), px(9), px(16), px(9));
        hint.setBackground(round(0xB3111114, 99));
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        hl.topMargin = px(64);
        root.addView(hint, hl);

        final int t0 = top.getPaddingTop();
        root.setOnApplyWindowInsetsListener((v, in) -> {
            int st = Build.VERSION.SDK_INT >= 30 ? in.getInsets(WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top : in.getSystemWindowInsetTop();
            top.setPadding(top.getPaddingLeft(), t0 + st, top.getPaddingRight(), top.getPaddingBottom());
            FrameLayout.LayoutParams l = (FrameLayout.LayoutParams) hint.getLayoutParams();
            l.topMargin = px(64) + st;
            hint.setLayoutParams(l);
            return in;
        });

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        if (Build.VERSION.SDK_INT >= 30) lp.setFitInsetsTypes(0);
        try { wm.addView(root, lp); } catch (Exception e) { root = null; listener.onCancel(); return; }
        root.setAlpha(0f);
        root.animate().alpha(1f).setDuration(Overlay.reducedMotion(c) ? 0 : 180).start();
    }

    void dismiss() {
        View r = root;
        root = null;
        if (r == null) return;
        r.animate().alpha(0f).setDuration(Overlay.reducedMotion(c) ? 0 : 150).withEndAction(() -> { try { wm.removeView(r); } catch (Exception ignored) { } }).start();
    }

    /** The user already circled (screen coordinates) before the freeze: show that selection straight away. */
    void preselect(RectF screen) {
        if (view == null) return;
        Runnable go = () -> {
            int[] loc = new int[2];
            view.getLocationOnScreen(loc);
            RectF r = new RectF(screen);
            r.offset(-loc[0], -loc[1]);
            view.setFromStroke(r);
            if (hint != null) hint.setAlpha(0f);
        };
        if (view.getWidth() > 0) go.run(); else view.post(go);
    }

    /** Test hook: select a region given in view coordinates, as if circled. */
    void selectForTest(RectF r) { view.sel = new RectF(r); view.report(); view.invalidate(); }

    private GradientDrawable round(int color, int rDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(px(rDp));
        return g;
    }

    /** Cut a region out of a shot (as a new Shot ready to send). */
    static AgentService.Shot crop(AgentService.Shot src, Rect r) {
        Rect b = new Rect(0, 0, src.bitmap.getWidth(), src.bitmap.getHeight());
        if (!b.intersect(r)) return src;
        Bitmap bm = Bitmap.createBitmap(src.bitmap, b.left, b.top, Math.max(1, b.width()), Math.max(1, b.height()));
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        bm.compress(Bitmap.CompressFormat.JPEG, 88, bos);
        AgentService.Shot s = new AgentService.Shot();
        s.bitmap = bm;
        s.b64 = android.util.Base64.encodeToString(bos.toByteArray(), android.util.Base64.NO_WRAP);
        return s;
    }

    // ================================================================== the drawing surface

    private final class SelectView extends View {
        RectF sel;                                   // selection in view coordinates
        private final Path path = new Path();
        private boolean drawing;
        private int mode;                            // 0 none · 1 drawing · 2 corner · 3 move
        private int corner;
        private float lx, ly, sx, sy, minX, minY, maxX, maxY;
        private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint dim = new Paint();
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handle = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handleShadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF dst = new RectF();
        private final Path clip = new Path();

        SelectView(Context c) {
            super(c);
            dim.setColor(0x80000000);
            glow.setStyle(Paint.Style.STROKE);
            glow.setStrokeCap(Paint.Cap.ROUND);
            glow.setStrokeJoin(Paint.Join.ROUND);
            glow.setStrokeWidth(px(16));
            glow.setColor(0x55FFFFFF);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setStrokeWidth(px(5));
            handle.setStyle(Paint.Style.STROKE);
            handle.setStrokeCap(Paint.Cap.ROUND);
            handle.setStrokeWidth(px(4.5f));
            handle.setColor(Color.WHITE);
            handleShadow.setStyle(Paint.Style.STROKE);
            handleShadow.setStrokeCap(Paint.Cap.ROUND);
            handleShadow.setStrokeWidth(px(8));
            handleShadow.setColor(0x40000000);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Math.max(1, px(1)));
            edge.setColor(0x99FFFFFF);
            setContentDescription("Screen selection. Circle what you want to ask about.");
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            stroke.setShader(new LinearGradient(0, 0, w, h, new int[]{0xFF7CF2A4, Color.WHITE, 0xFF4FD1C5, Color.WHITE, 0xFF9BE15D},
                    null, Shader.TileMode.CLAMP));
        }

        /** Where the full screenshot sits in this view (the window may not start at the very top of the display). */
        private RectF dst() {
            int[] loc = new int[2];
            getLocationOnScreen(loc);
            float sw = getWidth(), sh = getHeight();
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    Rect b = wm.getCurrentWindowMetrics().getBounds();
                    if (b.width() > 0 && b.height() > 0) { sw = b.width(); sh = b.height(); }
                }
            } catch (Exception ignored) { }
            if (Math.abs(sw / sh - (float) shot.getWidth() / shot.getHeight()) > 0.05f) { sw = getWidth(); sh = getHeight(); loc[0] = loc[1] = 0; }
            dst.set(-loc[0], -loc[1], -loc[0] + sw, -loc[1] + sh);
            return dst;
        }

        @Override protected void onDraw(Canvas cv) {
            RectF d = dst();
            cv.drawBitmap(shot, null, d, img);
            float r = px(18);
            if (sel != null && !drawing) {
                cv.save();
                clip.reset();
                clip.addRoundRect(sel, r, r, Path.Direction.CW);
                if (Build.VERSION.SDK_INT >= 26) cv.clipOutPath(clip); else cv.clipPath(clip, android.graphics.Region.Op.DIFFERENCE);
                cv.drawRect(0, 0, getWidth(), getHeight(), dim);
                cv.restore();
                cv.drawRoundRect(sel, r, r, edge);
                drawCorners(cv, sel, r);
            } else {
                cv.drawRect(0, 0, getWidth(), getHeight(), dim);
            }
            if (drawing) { cv.drawPath(path, glow); cv.drawPath(path, stroke); }
        }

        private void drawCorners(Canvas cv, RectF s, float r) {
            float len = Math.min(px(26), Math.min(s.width(), s.height()) / 3f);
            Path p = new Path();
            // each corner: a short line, a quarter arc, a short line (Lens-style bracket)
            p.moveTo(s.left, s.top + r + len * 0.6f); p.lineTo(s.left, s.top + r);
            p.arcTo(new RectF(s.left, s.top, s.left + 2 * r, s.top + 2 * r), 180, 90); p.lineTo(s.left + r + len * 0.6f, s.top);
            p.moveTo(s.right - r - len * 0.6f, s.top); p.lineTo(s.right - r, s.top);
            p.arcTo(new RectF(s.right - 2 * r, s.top, s.right, s.top + 2 * r), 270, 90); p.lineTo(s.right, s.top + r + len * 0.6f);
            p.moveTo(s.right, s.bottom - r - len * 0.6f); p.lineTo(s.right, s.bottom - r);
            p.arcTo(new RectF(s.right - 2 * r, s.bottom - 2 * r, s.right, s.bottom), 0, 90); p.lineTo(s.right - r - len * 0.6f, s.bottom);
            p.moveTo(s.left + r + len * 0.6f, s.bottom); p.lineTo(s.left + r, s.bottom);
            p.arcTo(new RectF(s.left, s.bottom - 2 * r, s.left + 2 * r, s.bottom), 90, 90); p.lineTo(s.left, s.bottom - r - len * 0.6f);
            cv.drawPath(p, handleShadow);
            cv.drawPath(p, handle);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lx = sx = x; ly = sy = y;
                    int k = sel == null ? -1 : hitCorner(x, y);
                    if (k >= 0) { mode = 2; corner = k; }
                    else if (sel != null && sel.contains(x, y)) mode = 3;
                    else {
                        mode = 1; drawing = true;
                        path.reset(); path.moveTo(x, y);
                        minX = maxX = x; minY = maxY = y;
                        if (hint != null) hint.animate().alpha(0f).setDuration(150).start();
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (mode == 1) {
                        path.quadTo(lx, ly, (x + lx) / 2, (y + ly) / 2);
                        minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                        minY = Math.min(minY, y); maxY = Math.max(maxY, y);
                    } else if (mode == 2) moveCorner(x, y);
                    else if (mode == 3) {
                        float dx = x - lx, dy = y - ly;
                        dx = Math.max(-sel.left, Math.min(getWidth() - sel.right, dx));
                        dy = Math.max(-sel.top, Math.min(getHeight() - sel.bottom, dy));
                        sel.offset(dx, dy);
                    }
                    lx = x; ly = y;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    if (mode == 1) {
                        drawing = false;
                        float pad = px(10);
                        RectF r;
                        if (maxX - minX < px(24) && maxY - minY < px(24)) {          // a tap: a box around the point
                            float h = px(90);
                            r = new RectF(x - h, y - h, x + h, y + h);
                        } else r = new RectF(minX - pad, minY - pad, maxX + pad, maxY + pad);
                        ensureMin(r);
                        clamp(r);
                        sel = r;
                        performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                        pop();
                    }
                    mode = 0;
                    report();
                    invalidate();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    drawing = false; mode = 0; invalidate();
                    return true;
            }
            return false;
        }

        void setFromStroke(RectF r) {
            ensureMin(r);
            clamp(r);
            sel = r;
            pop();
            report();
            invalidate();
        }

        /** Selection springs in from slightly smaller, like Lens. */
        private void pop() {
            if (Overlay.reducedMotion(c) || sel == null) return;
            final RectF target = new RectF(sel);
            android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(0.9f, 1f);
            a.setDuration(320);
            a.setInterpolator(new Overlay.Spring(0.6f));
            a.addUpdateListener(v -> {
                float f = (float) v.getAnimatedValue();
                float cx = target.centerX(), cy = target.centerY(), w = target.width() * f / 2, h = target.height() * f / 2;
                if (sel != null) { sel.set(cx - w, cy - h, cx + w, cy + h); invalidate(); }
            });
            a.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator an) { if (sel != null) { sel.set(target); invalidate(); } }
            });
            a.start();
        }

        private int hitCorner(float x, float y) {
            float t = px(34);
            float[][] cs = {{sel.left, sel.top}, {sel.right, sel.top}, {sel.right, sel.bottom}, {sel.left, sel.bottom}};
            for (int i = 0; i < 4; i++) if (Math.abs(x - cs[i][0]) < t && Math.abs(y - cs[i][1]) < t) return i;
            return -1;
        }

        private void moveCorner(float x, float y) {
            float m = px(48);
            x = Math.max(0, Math.min(getWidth(), x));
            y = Math.max(0, Math.min(getHeight(), y));
            if (corner == 0 || corner == 3) sel.left = Math.min(x, sel.right - m); else sel.right = Math.max(x, sel.left + m);
            if (corner == 0 || corner == 1) sel.top = Math.min(y, sel.bottom - m); else sel.bottom = Math.max(y, sel.top + m);
        }

        private void ensureMin(RectF r) {
            float m = px(56);
            if (r.width() < m) { float cx = r.centerX(); r.left = cx - m / 2; r.right = cx + m / 2; }
            if (r.height() < m) { float cy = r.centerY(); r.top = cy - m / 2; r.bottom = cy + m / 2; }
        }

        private void clamp(RectF r) {
            if (r.left < 0) r.offset(-r.left, 0);
            if (r.top < 0) r.offset(0, -r.top);
            if (r.right > getWidth()) r.offset(getWidth() - r.right, 0);
            if (r.bottom > getHeight()) r.offset(0, getHeight() - r.bottom);
            r.intersect(0, 0, getWidth(), getHeight());
        }

        /** Selection in screenshot pixels. */
        void report() {
            if (sel == null) return;
            RectF d = dst();
            float kx = shot.getWidth() / d.width(), ky = shot.getHeight() / d.height();
            Rect out = new Rect(Math.round((sel.left - d.left) * kx), Math.round((sel.top - d.top) * ky),
                    Math.round((sel.right - d.left) * kx), Math.round((sel.bottom - d.top) * ky));
            out.intersect(0, 0, shot.getWidth(), shot.getHeight());
            if (out.width() > 4 && out.height() > 4) listener.onSelection(out);
        }
    }
}
