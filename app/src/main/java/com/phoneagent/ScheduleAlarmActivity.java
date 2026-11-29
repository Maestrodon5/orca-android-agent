package com.phoneagent;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * The themed full-screen alarm for a scheduled task that's due while the phone is locked (shown over the lock screen
 * like a Clock-app alarm). Unlock & run asks Android to dismiss the lock screen — the user confirms with their PIN or
 * fingerprint — and then Orca starts the task. Snooze 10 min / Skip. Rings for up to 2 minutes, then leaves a
 * notification so nothing is lost.
 */
public class ScheduleAlarmActivity extends Activity {
    private JSONObject s;
    private boolean preview;
    private MediaPlayer player;
    private Vibrator vib;
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView clock;
    private boolean handled;

    static GradientDrawable gradient(String theme) {
        int[] c;
        switch (theme == null ? "mint" : theme) {
            case "sunrise": c = new int[]{0xFFFFE3B3, 0xFFFFA77A, 0xFFF0739A}; break;
            case "midnight": c = new int[]{0xFF070B1F, 0xFF1A2350, 0xFF3B3F86}; break;
            case "ocean": c = new int[]{0xFF0B3D91, 0xFF1F6FD1, 0xFF4FB3F0}; break;
            case "bloom": c = new int[]{0xFFFFF0F7, 0xFFF4C6E6, 0xFFB9A3FF}; break;
            default: c = new int[]{0xFFF4FBF6, 0xFFCFF3DA, 0xFF8EDDB0};
        }
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, c);
    }

    /** Text colour that reads on the theme. */
    static int ink(String theme) {
        if ("sunrise".equals(theme)) return 0xFF3A1A10;
        return "midnight".equals(theme) || "ocean".equals(theme) ? Color.WHITE : Ui.TEXT;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
        else getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        Ui.setup(this);
        String pv = getIntent().getStringExtra("preview");
        try {
            if (pv != null) { s = new JSONObject(pv); preview = true; }
            else s = Schedules.get(this, getIntent().getStringExtra("id"));
        } catch (Exception ignored) { }
        if (s == null) { finish(); return; }
        String theme = s.optString("theme", "mint");
        int ink = ink(theme);
        boolean dark = ink == Color.WHITE;
        try {
            if (Build.VERSION.SDK_INT >= 30 && getWindow().getDecorView().getWindowInsetsController() != null)
                getWindow().getDecorView().getWindowInsetsController().setSystemBarsAppearance(dark ? 0 : android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS, android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        } catch (Exception ignored) { }

        FrameLayout root = new FrameLayout(this);
        root.setBackground(gradient(theme));
        Rings rings = new Rings(this, dark ? 0x40FFFFFF : 0x3315905E, glow(theme));
        root.addView(rings, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout col = Ui.col(this);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(Ui.dp(this, 28), Ui.dp(this, 28), Ui.dp(this, 28), Ui.dp(this, 28));
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout brand = Ui.row(this);
        brand.setGravity(Gravity.CENTER);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.orca_mark);
        brand.addView(mark, new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));
        TextView bt = Ui.text(this, preview ? "  Orca · preview" : "  Orca · scheduled task", 14, ink, Ui.W700);
        bt.setAlpha(0.85f);
        brand.addView(bt);
        col.addView(brand);

        clock = Ui.text(this, "", 76, ink, Ui.W800);
        clock.setLetterSpacing(-0.04f);
        clock.setFontFeatureSettings("tnum");
        clock.setGravity(Gravity.CENTER);
        clock.setIncludeFontPadding(false);
        clock.setPadding(0, Ui.dp(this, 28), 0, 0);
        col.addView(clock, Ui.matchWrap());
        TextView date = Ui.text(this, new SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(new Date()), 16, ink, Ui.W600);
        date.setAlpha(0.8f);
        date.setGravity(Gravity.CENTER);
        date.setPadding(0, Ui.dp(this, 6), 0, 0);
        col.addView(date, Ui.matchWrap());
        tick();

        // the orb with its living atmosphere (same orb as Home), rings centred on it
        FrameLayout orbBox = new FrameLayout(this);
        orbBox.setClipChildren(false);
        MainActivity.OrbView orb = new MainActivity.OrbView(this);
        orb.setClickable(false);
        orb.setFocusable(false);
        orb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        orbBox.addView(orb, new FrameLayout.LayoutParams(Ui.dp(this, 250), Ui.dp(this, 250), Gravity.CENTER));
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-1, 0, 1);
        col.setClipChildren(false);
        col.addView(orbBox, ol);
        rings.target = orb;
        if (!Overlay.reducedMotion(this)) {
            ValueAnimator br = ValueAnimator.ofFloat(0f, 1f);
            br.setDuration(3600);
            br.setRepeatCount(ValueAnimator.INFINITE);
            br.setInterpolator(new android.view.animation.LinearInterpolator());
            br.addUpdateListener(a -> { rings.phase = (float) a.getAnimatedValue(); rings.invalidate(); });
            br.start();
        }

        // task card
        LinearLayout card = Ui.col(this);
        GradientDrawable cg = new GradientDrawable();
        cg.setCornerRadius(Ui.dp(this, 22));
        cg.setColor(dark ? 0x26FFFFFF : 0xB3FFFFFF);
        cg.setStroke(Math.max(1, Ui.dp(this, 1)), dark ? 0x33FFFFFF : 0x1A000000);
        card.setBackground(cg);
        card.setPadding(Ui.dp(this, 18), Ui.dp(this, 14), Ui.dp(this, 18), Ui.dp(this, 16));
        TextView cl = Ui.text(this, Schedules.describe(this, s), 12.5f, ink, Ui.W700);
        cl.setAlpha(0.75f);
        cl.setGravity(Gravity.CENTER);
        card.addView(cl, Ui.matchWrap());
        TextView goal = Ui.text(this, s.optString("goal"), 18, ink, Ui.W700);
        goal.setPadding(0, Ui.dp(this, 4), 0, 0);
        goal.setMaxLines(4);
        goal.setGravity(Gravity.CENTER);
        card.addView(goal, Ui.matchWrap());
        col.addView(card, Ui.matchWrap());

        TextView run = Ui.text(this, "Unlock & run", 17, dark ? Ui.TEXT : Color.WHITE, Ui.W800);
        run.setGravity(Gravity.CENTER);
        GradientDrawable rg = new GradientDrawable();
        rg.setCornerRadius(Ui.dp(this, 99));
        rg.setColor(dark ? Color.WHITE : Ui.TEXT);
        run.setBackground(rg);
        run.setElevation(Ui.dp(this, 6));
        Motion.press(run);
        run.setOnClickListener(v -> unlockAndRun());
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 60));
        rl.topMargin = Ui.dp(this, 22);
        col.addView(run, rl);

        LinearLayout row = Ui.row(this);
        TextView snooze = ghost("Snooze 10 min", ink, dark);
        snooze.setOnClickListener(v -> { if (!preview) Schedules.snooze(this, s.optString("id"), 10); done(); });
        TextView skip = ghost("Skip", ink, dark);
        skip.setOnClickListener(v -> { if (!preview) Schedules.cancelNote(this, s.optString("id")); done(); });
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, Ui.dp(this, 52), 1);
        a.setMarginEnd(Ui.dp(this, 10));
        row.addView(snooze, a);
        row.addView(skip, new LinearLayout.LayoutParams(0, Ui.dp(this, 52), 1));
        LinearLayout.LayoutParams rwl = Ui.matchWrap();
        rwl.topMargin = Ui.dp(this, 10);
        col.addView(row, rwl);

        setContentView(root);
        Ui.applyInsets(root);
        ring();
        h.postDelayed(() -> {        // unanswered for 2 minutes: stop ringing, keep a notification
            if (handled) return;
            stopRinging();
            if (!preview) Schedules.notifyLocked(this, s);
            finish();
        }, preview ? 12_000 : 120_000);
    }

    private TextView ghost(String label, int ink, boolean dark) {
        TextView t = Ui.text(this, label, 15, ink, Ui.W700);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Ui.dp(this, 99));
        g.setColor(dark ? 0x1FFFFFFF : 0x99FFFFFF);
        g.setStroke(Math.max(1, Ui.dp(this, 1)), dark ? 0x40FFFFFF : 0x1A000000);
        t.setBackground(g);
        return Motion.press(t);
    }

    private void tick() {
        if (clock == null) return;
        clock.setText(DateFormat.getTimeFormat(this).format(new Date()).replace(" AM", "").replace(" PM", "").replace(" am", "").replace(" pm", ""));
        h.postDelayed(this::tick, 15_000);
    }

    private void unlockAndRun() {
        handled = true;
        stopRinging();
        if (preview) { finish(); return; }
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km != null && km.isKeyguardLocked()) {
            km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                @Override public void onDismissSucceeded() { start(); }
                @Override public void onDismissCancelled() { handled = false; ring(); }
                @Override public void onDismissError() { Schedules.notifyLocked(ScheduleAlarmActivity.this, s); finish(); }
            });
        } else start();
    }

    private void start() {
        Schedules.cancelNote(this, s.optString("id"));
        JSONObject fresh = Schedules.get(this, s.optString("id"));
        if (fresh == null) fresh = s;
        AgentService svc = AgentService.instance;
        if (svc == null) Schedules.needsAccess(this, fresh);
        else if (AgentService.running) Schedules.queue(this, fresh.optString("id"));
        else svc.runScheduled(fresh, false);
        finish();
    }

    private void done() { handled = true; stopRinging(); finish(); }

    @Override public void onBackPressed() {
        if (preview) { done(); return; }
        Schedules.snooze(this, s.optString("id"), 10);       // like a Clock alarm: Back = snooze, never silently lost
        done();
    }

    private void ring() {
        String snd = s.optString("sound", "chime");
        try {
            if (!snd.equals("silent")) {
                Uri u = RingtoneManager.getDefaultUri(snd.equals("alarm") ? RingtoneManager.TYPE_ALARM : RingtoneManager.TYPE_NOTIFICATION);
                if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
                player = new MediaPlayer();
                player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
                player.setDataSource(this, u);
                player.setLooping(snd.equals("alarm"));
                player.prepare();
                final float[] vol = {0.15f};
                player.setVolume(vol[0], vol[0]);
                player.start();
                if (snd.equals("chime")) player.setOnCompletionListener(mp -> h.postDelayed(() -> { if (player != null && !handled) { try { player.seekTo(0); player.start(); } catch (Exception ignored) { } } }, 2600));
                h.post(new Runnable() {            // gentle ramp, like the Clock app
                    @Override public void run() {
                        if (player == null || handled) return;
                        vol[0] = Math.min(1f, vol[0] + 0.06f);
                        try { player.setVolume(vol[0], vol[0]); } catch (Exception ignored) { }
                        if (vol[0] < 1f) h.postDelayed(this, 1500);
                    }
                });
            }
        } catch (Exception ignored) { player = null; }
        if (s.optBoolean("vibrate", true)) {
            vib = getSystemService(Vibrator.class);
            try {
                if (vib != null) vib.vibrate(VibrationEffect.createWaveform(new long[]{0, 500, 700, 500, 1600}, 0),
                        new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
            } catch (Exception ignored) { }
        }
    }

    private void stopRinging() {
        try { if (player != null) { player.stop(); player.release(); } } catch (Exception ignored) { }
        player = null;
        try { if (vib != null) vib.cancel(); } catch (Exception ignored) { }
    }

    @Override protected void onDestroy() { stopRinging(); h.removeCallbacksAndMessages(null); super.onDestroy(); }

    /** Atmosphere colour behind the orb, per theme. */
    static int glow(String theme) {
        switch (theme == null ? "mint" : theme) {
            case "midnight": return 0x6648E3A0;
            case "ocean": return 0x5566F2D8;
            case "sunrise": return 0x80FFF3C4;
            case "bloom": return 0x80FFFFFF;
            default: return 0x7A9BF2BE;
        }
    }

    /** Full-screen layer: a soft atmosphere glow plus rings expanding from the orb's real centre. */
    static final class Rings extends View {
        float phase;
        View target;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), g = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int ring, glow;
        private final int[] a = new int[2], b = new int[2];
        Rings(Context c, int ring, int glow) {
            super(c);
            this.ring = ring;
            this.glow = glow;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dp(c, 1.5f));
            p.setColor(ring);
        }
        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() * 0.48f, orbR = Ui.dp(getContext(), 82);
            if (target != null && target.getWidth() > 0) {
                target.getLocationInWindow(a);
                getLocationInWindow(b);
                cx = a[0] - b[0] + target.getWidth() / 2f;
                cy = a[1] - b[1] + target.getHeight() / 2f;
                orbR = target.getWidth() * 0.33f;
            }
            float R = Math.max(getWidth(), getHeight()) * 0.62f;           // atmosphere
            g.setShader(new android.graphics.RadialGradient(cx, cy, R, new int[]{glow, (glow & 0x00FFFFFF) | (((glow >>> 24) / 3) << 24), glow & 0x00FFFFFF},
                    new float[]{0f, 0.45f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, R, g);
            int a0 = Color.alpha(ring);
            for (int i = 0; i < 3; i++) {                                    // rings
                float f = (phase + i / 3f) % 1f;
                p.setAlpha((int) (a0 * (1f - f) * Math.min(1f, f * 6f)));
                c.drawCircle(cx, cy, orbR * 1.25f + f * orbR * 1.9f, p);
            }
        }
    }
}
