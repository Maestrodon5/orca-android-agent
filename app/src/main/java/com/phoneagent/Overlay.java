package com.phoneagent;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.Interpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The Orca Island — a Dynamic Island–style activity surface drawn over every app.
 *
 * States: HIDDEN → COMPACT (black pill around the camera) → THINKING (capsule + waveform)
 *         → EXECUTING (app icon, step, progress ring) → CARD (details / Allow · Stop) → DONE (check) → COMPACT → HIDDEN.
 * Every change is one spring that moves width, height and corner radius together, while the old content fades out
 * and the new content fades/scales in — the shape never jumps. Respects the system "remove animations" setting.
 * Uses TYPE_ACCESSIBILITY_OVERLAY (no extra permission). Public API kept compatible with the old floating bar.
 */
public class Overlay {
    public interface StopListener { void onStop(); }

    enum State { HIDDEN, COMPACT, THINKING, EXECUTING, CARD, DONE }

    private final Context ctx;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final float dp;

    private IslandView island;
    private WindowManager.LayoutParams lp;
    private State state = State.HIDDEN;
    private StopListener stopListener;
    private Runnable tapListener;

    // content
    private LinearLayout capsule, card, doneRow;
    private FrameLayout lead;          // orb or app icon
    private TextView capLabel, capText, cardTitle, cardBody, doneText;
    private View trail;                // waveform or progress ring
    private ProgressRing ring;
    private Waveform wave;
    private Orb orb;
    private LinearLayout cardButtons;
    private ImageView cardHeadIcon;
    private View cardOrb;
    private ImageView appIcon;
    private Motion.CheckView check;
    private String appPkg = "";
    private String lastLabel = "Orca", lastText = "";
    private float progress = -1f;

    private volatile CountDownLatch confirmLatch;
    private volatile boolean confirmResult;
    private final Runnable collapseRun = this::toCompactOrHide;
    private final Runnable hideRun = this::hideNow;

    public Overlay(Context c) {
        ctx = c;
        wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        dp = c.getResources().getDisplayMetrics().density;
    }

    public void setStopListener(StopListener l) { stopListener = l; }
    public void setTapListener(Runnable r) { tapListener = r; }

    // ================================================================== public API (any thread)

    /** Back-compat entry used across the engine: routes to the right island state. */
    public void status(String src, String text, long autoHideMs) {
        String s = src == null ? "" : src.toLowerCase();
        if (s.contains("thinking")) thinking(text);
        else if (s.contains("done") || s.contains("replied")) done(text, true);
        else if (s.contains("stopped") || s.contains("wrong")) done(text, false);
        else {
            float p = -1f;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("plan (\\d+)/(\\d+)").matcher(s);
            if (m.find()) p = Integer.parseInt(m.group(1)) / (float) Integer.parseInt(m.group(2));
            executing(src.startsWith("Orca") ? "Orca" : src, text, p);
            if (autoHideMs > 0) { main.removeCallbacks(collapseRun); main.postDelayed(collapseRun, autoHideMs); }
        }
    }

    public void thinking(String text) {
        main.post(() -> { ensure(); main.removeCallbacks(collapseRun); main.removeCallbacks(hideRun);
            lastText = text == null ? "" : text; go(State.THINKING); });
    }

    public void executing(String label, String text, float prog) {
        main.post(() -> {
            ensure();
            main.removeCallbacks(collapseRun);
            main.removeCallbacks(hideRun);
            lastLabel = label;
            lastText = text == null ? "" : text;
            progress = prog;
            if (state == State.EXECUTING) updateExecutingContent(true); else go(State.EXECUTING);
        });
    }

    public void done(String text, boolean ok) {
        main.post(() -> {
            ensure();
            main.removeCallbacks(collapseRun);
            lastText = text == null ? "" : text;
            doneOk = ok;
            go(State.DONE);
            main.postDelayed(collapseRun, 2200);
        });
    }
    private boolean doneOk = true;

    private int planDone, planTotal;

    /** Task plan progress from the brain ("1/5" in the ring). total ≤ 0 clears it. */
    public void plan(int done, int total) {
        main.post(() -> {
            planDone = Math.max(0, done);
            planTotal = Math.max(0, total);
            if (state == State.EXECUTING && ring != null) { if (planTotal > 0) ring.setCount(planDone, planTotal); else ring.setProgress(progress); }
        });
    }

    // ------------------------------------------------------------------ no internet

    public static final int NET_BACK = 0, NET_STOP = 1, NET_TIMEOUT = 2;
    private volatile int netChoice = -1;

    /**
     * The connection dropped mid-task: the island says so and waits. Returns NET_BACK as soon as the phone is online
     * again, NET_STOP if the user stops (after confirming), NET_TIMEOUT after {@code maxMs}. Blocks the agent thread.
     */
    public int waitForInternet(Context c, long maxMs) throws InterruptedException {
        netChoice = -1;
        main.post(() -> { ensure(); main.removeCallbacks(collapseRun); main.removeCallbacks(hideRun); offlineCard(); });
        long end = System.currentTimeMillis() + maxMs;
        try {
            while (System.currentTimeMillis() < end) {
                if (netChoice == NET_STOP) return NET_STOP;
                if (Net.online(c)) {
                    main.post(() -> { lastLabel = "Orca"; lastText = "Back online — continuing"; go(State.EXECUTING); });
                    return NET_BACK;
                }
                Thread.sleep(500);
            }
            return NET_TIMEOUT;
        } finally { netCardUp = false; }
    }

    private boolean netCardUp;

    private void offlineCard() {
        netCardUp = true;
        cardTitle.setText("No internet connection");
        cardBody.setText("Orca paused. It will pick up where it left off when you're back online.");
        cardHeadIcon.setImageResource(R.drawable.ic_wifi);
        cardHeadIcon.setColorFilter(0xFFFFB86B);
        cardHeadIcon.setVisibility(View.VISIBLE);
        cardOrb.setVisibility(View.GONE);
        cardTitle.setTextColor(0xFFFFB86B);
        twoButtons("Stop task", false, v -> stopConfirm(true), "Hide", true, v -> {
            lastLabel = "No internet";
            lastText = "Waiting to reconnect…";
            progress = -1f;
            go(State.EXECUTING);
        });
        go(State.CARD);
        island.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    /** "Stop this task?" — quitting is always confirmed from the island (the volume-key panic stays instant). */
    private void stopConfirm(boolean offline) {
        cardTitle.setText("Stop this task?");
        cardTitle.setTextColor(0xFF7FE0A2);
        cardHeadIcon.setVisibility(View.GONE);
        cardOrb.setVisibility(View.VISIBLE);
        cardBody.setText(offline ? "It hasn't finished. You can run it again from Sessions once you're online."
                : "Orca hasn't finished yet. You can run it again from Sessions.");
        twoButtons(offline ? "Keep waiting" : "Keep going", false, v -> {
            if (offline && netCardUp) offlineCard(); else go(State.EXECUTING);
        }, "Stop", true, v -> {
            netChoice = NET_STOP;
            if (stopListener != null) stopListener.onStop();
        });
        go(State.CARD);
    }

    private void twoButtons(String noLabel, boolean noPrimary, View.OnClickListener no, String yesLabel, boolean yesPrimary, View.OnClickListener yes) {
        cardButtons.removeAllViews();
        TextView n = button(noLabel, noPrimary);
        n.setOnClickListener(no);
        TextView y = button(yesLabel, yesPrimary);
        y.setOnClickListener(yes);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, px(44), 1);
        bl.setMarginEnd(px(10));
        cardButtons.addView(n, bl);
        cardButtons.addView(y, new LinearLayout.LayoutParams(0, px(44), 1));
    }

    // ------------------------------------------------------------------ edge glow while a task runs

    private EdgeGlow taskGlow;

    /** The same green edge glow the assistant shows on open, sweeping in when a task starts and breathing softly while it runs. */
    public void taskGlow(boolean on) {
        main.post(() -> {
            if (on) {
                if (reducedMotion(ctx)) return;
                if (taskGlow == null) {
                    taskGlow = new EdgeGlow(ctx);
                    WindowManager.LayoutParams g = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                            PixelFormat.TRANSLUCENT);
                    if (Build.VERSION.SDK_INT >= 28) g.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                    try { wm.addView(taskGlow, g); } catch (Exception e) { taskGlow = null; return; }
                    if (island != null && island.getParent() != null) {           // keep the island above the glow
                        try { wm.removeView(island); wm.addView(island, lp); } catch (Exception ignored) { }
                    }
                }
                taskGlow.start();
            } else if (taskGlow != null) {
                EdgeGlow g = taskGlow;
                taskGlow = null;
                g.stop(() -> { try { wm.removeView(g); } catch (Exception ignored) { } });
            }
        });
    }

    /** The app Orca is looking at, shown as the leading icon while executing. */
    public void setApp(String pkg) {
        if (pkg == null || pkg.equals(appPkg) || pkg.equals(ctx.getPackageName()) || pkg.equals("com.android.systemui")) return;
        appPkg = pkg;
        main.post(() -> { if (state == State.EXECUTING) updateExecutingContent(true); });
    }

    public void hide() { main.post(() -> { main.removeCallbacks(collapseRun); toCompactOrHide(); }); }

    public void reset() { main.post(() -> { if (island != null && island.getParent() != null) wm.removeView(island); island = null; state = State.HIDDEN; }); }

    /** Blocks the agent thread until Allow / Stop. 60 s with no answer = Stop. */
    public boolean confirm(String q) throws InterruptedException {
        confirmLatch = new CountDownLatch(1);
        confirmResult = false;
        main.post(() -> {
            ensure();
            main.removeCallbacks(collapseRun);
            main.removeCallbacks(hideRun);
            showCard("Orca needs your OK", q, true);
        });
        boolean answered = confirmLatch.await(60, TimeUnit.SECONDS);
        main.post(() -> { if (state == State.CARD) go(State.EXECUTING); });
        return answered && confirmResult;
    }

    /**
     * Heads-up before a scheduled task takes the screen: "Starting in 5 s" with Not now / Start now.
     * Blocks the caller; true = start (also when the countdown runs out), false = Not now.
     */
    public boolean countdown(String title, String goal, int secs) throws InterruptedException {
        confirmLatch = new CountDownLatch(1);
        confirmResult = false;
        final String g = goal.length() > 90 ? goal.substring(0, 89) + "…" : goal;
        final StopListener keep = stopListener;
        stopListener = null;                      // "Not now" must not trigger a panic stop
        try {
            main.post(() -> {
                ensure();
                main.removeCallbacks(collapseRun);
                main.removeCallbacks(hideRun);
                showCard(title, g + "\nStarting in " + secs + " s", "Not now", "Start now", false);
            });
            for (int i = secs; i > 0; i--) {
                if (confirmLatch.await(1, TimeUnit.SECONDS)) return confirmResult;
                final int left = i - 1;
                main.post(() -> { if (state == State.CARD) cardBody.setText(g + "\nStarting in " + left + " s"); });
            }
            confirmLatch.countDown();
            return true;
        } finally {
            stopListener = keep;
            main.post(() -> { if (state == State.CARD) go(State.EXECUTING); });
        }
    }

    public void setHidden(boolean hidden) {
        CountDownLatch l = new CountDownLatch(1);
        main.post(() -> {
            if (island != null && island.getParent() != null) island.setAlpha(hidden ? 0f : 1f);
            if (taskGlow != null) taskGlow.setAlpha(hidden ? 0f : 1f);
            l.countDown();
        });
        try { l.await(1, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
    }

    public void setTouchable(boolean touchable) {
        main.post(() -> {
            if (island == null || island.getParent() == null) return;
            if (touchable) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { wm.updateViewLayout(island, lp); } catch (Exception ignored) { }
        });
    }

    // ================================================================== state machine

    private void toCompactOrHide() {
        if (state == State.HIDDEN || island == null) return;
        boolean keep = AgentService.running || AgentService.desktopSessionId != null;
        if (keep) go(State.COMPACT);
        else hideNow();                                  // shrink and fade out together — no empty pill left behind
    }

    private void hideNow() {
        if (island == null) return;
        if (confirmLatch != null) { confirmResult = false; confirmLatch.countDown(); }
        if (AgentService.running) return;
        if (state != State.COMPACT && state != State.HIDDEN) go(State.COMPACT);
        island.animate().alpha(0f).setStartDelay(140).setDuration(300).setInterpolator(Motion.EMPHASIZED).withEndAction(() -> {
            if (island != null && island.getParent() != null) { try { wm.removeView(island); } catch (Exception ignored) { } }
            island = null;
            state = State.HIDDEN;
        }).start();
    }

    private void showCard(String title, String body, boolean confirm) {
        if (confirm) showCard(title, body, "Stop", "Allow", false);
        else showCard(title, body, "Stop Orca", "Open session", false);
    }

    /** The expanded card with two buttons. private=true shows the lock (Orca isn't viewing). */
    private void showCard(String title, String body, String noLabel, String yesLabel, boolean priv) {
        cardTitle.setTextColor(0xFF7FE0A2);
        cardHeadIcon.setImageResource(R.drawable.ic_lock);
        cardHeadIcon.setColorFilter(0xFF7FE0A2);
        cardTitle.setText(title);
        cardBody.setText(body);
        cardHeadIcon.setVisibility(priv ? View.VISIBLE : View.GONE);
        cardOrb.setVisibility(priv ? View.GONE : View.VISIBLE);
        cardButtons.removeAllViews();
        boolean isConfirm = confirmLatch != null && confirmLatch.getCount() > 0;
        TextView no = button(noLabel, false);
        no.setOnClickListener(v -> { if (isConfirm) answer(false); else stopConfirm(false); });
        TextView yes = button(yesLabel, true);
        yes.setOnClickListener(v -> {
            if (isConfirm) answer(true);
            else { if (tapListener != null) tapListener.run(); go(State.EXECUTING); }
        });
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, px(44), 1);
        bl.setMarginEnd(px(10));
        cardButtons.addView(no, bl);
        cardButtons.addView(yes, new LinearLayout.LayoutParams(0, px(44), 1));
        go(State.CARD);
        island.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    /**
     * Private hand-off: something sensitive (a password, PIN, code…) is needed. The user types it in the app
     * themselves while the island says Orca isn't viewing. Blocks the agent thread; true = Continue, false = Stop.
     */
    public boolean privateHandoff(String what) throws InterruptedException {
        confirmLatch = new CountDownLatch(1);
        confirmResult = false;
        main.post(() -> {
            ensure();
            main.removeCallbacks(collapseRun);
            main.removeCallbacks(hideRun);
            showCard("Orca isn't viewing", "Type your " + what + " in the app yourself. Orca can't see it and won't save it. "
                    + "Tap Continue when you're done.", "Stop", "Continue", true);
        });
        boolean answered = confirmLatch.await(5, TimeUnit.MINUTES);
        main.post(() -> { if (state == State.CARD) go(State.EXECUTING); });
        return answered && confirmResult;
    }

    // ================================================================== ask the user for an input (bottom sheet)

    public static final class Answer {
        public final String text; public final boolean skipped, ended;
        Answer(String t, boolean s, boolean e) { text = t; skipped = s; ended = e; }
    }

    private View askView;
    private volatile Answer askResult;

    /**
     * Shows a text box at the bottom of the screen, over any app, with what Orca needs and whether it's required.
     * Optional → Skip. Required → Cancel asks "the task will end unsuccessfully — end it?". Blocks up to 5 minutes.
     */
    public Answer ask(String question, String hint, boolean required, boolean number) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        askResult = null;
        main.post(() -> {
            ensure();
            main.removeCallbacks(collapseRun);
            main.removeCallbacks(hideRun);
            lastText = "Waiting for your answer";
            executing("Orca", required ? "Needs your input" : "Has a question (optional)", -1);
            showAsk(question, hint, required, number, latch);
        });
        boolean answered = latch.await(5, TimeUnit.MINUTES);
        main.post(this::closeAsk);
        Answer a = askResult;
        if (!answered || a == null) return new Answer(null, !required, required);
        return a;
    }

    private void showAsk(String question, String hint, boolean required, boolean number, CountDownLatch latch) {
        closeAsk();
        LinearLayout sheet = new LinearLayout(ctx);
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFFFFF);
        bg.setCornerRadii(new float[]{px(24), px(24), px(24), px(24), 0, 0, 0, 0});
        bg.setStroke(px(1), 0xFFCDEED6);
        sheet.setBackground(bg);
        sheet.setElevation(px(24));
        sheet.setPadding(px(18), px(16), px(18), px(14));

        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        sheet.addView(content, new LinearLayout.LayoutParams(-1, -2));

        Runnable[] buildAsk = new Runnable[1];
        buildAsk[0] = () -> {
            content.removeAllViews();
            LinearLayout head = new LinearLayout(ctx);
            head.setGravity(Gravity.CENTER_VERTICAL);
            ImageView mark = new ImageView(ctx);
            mark.setImageResource(R.drawable.orca_mark);
            head.addView(mark, new LinearLayout.LayoutParams(px(22), px(22)));
            TextView who = txt(13, 0xFF6B6B73, true);
            who.setText("Orca needs");
            who.setPadding(px(8), 0, 0, 0);
            head.addView(who, new LinearLayout.LayoutParams(0, -2, 1));
            TextView tag = txt(12, required ? 0xFFD23B4F : 0xFF15905E, true);
            tag.setText(required ? "Required" : "Optional");
            GradientDrawable tg = new GradientDrawable();
            tg.setCornerRadius(px(99));
            tg.setColor(required ? 0xFFFDE8EB : 0xFFE3F6ED);
            tag.setBackground(tg);
            tag.setPadding(px(9), px(4), px(9), px(4));
            head.addView(tag);
            content.addView(head);

            TextView q = txt(17, 0xFF111114, true);
            q.setTypeface(Ui.font(ctx, Ui.W800));
            q.setSingleLine(false);
            q.setMaxLines(4);
            q.setText(question);
            q.setPadding(0, px(10), 0, px(12));
            content.addView(q);

            android.widget.EditText in = new android.widget.EditText(ctx);
            in.setHint(hint == null || hint.isEmpty() ? (required ? "Type it here" : "Type it here, or skip") : hint);
            in.setHintTextColor(0xFF6B6B73);
            in.setTextColor(0xFF111114);
            in.setTextSize(16);
            in.setTypeface(Ui.font(ctx, Ui.W400));
            in.setBackgroundResource(R.drawable.bg_input);
            in.setPadding(px(14), px(12), px(14), px(12));
            in.setInputType(number ? android.text.InputType.TYPE_CLASS_NUMBER
                    : android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            in.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
            content.addView(in, new LinearLayout.LayoutParams(-1, -2));

            LinearLayout btns = new LinearLayout(ctx);
            btns.setPadding(0, px(12), 0, 0);
            TextView no = sheetButton(required ? "Cancel" : "Skip", false);
            TextView yes = sheetButton("Send", true);
            yes.setEnabled(false);
            yes.setAlpha(0.4f);
            in.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence a, int b, int c, int d) { }
                @Override public void onTextChanged(CharSequence a, int b, int c, int d) { }
                @Override public void afterTextChanged(android.text.Editable e) {
                    boolean has = e.toString().trim().length() > 0;
                    yes.setEnabled(has);
                    yes.animate().alpha(has ? 1f : 0.4f).setDuration(150).start();
                }
            });
            Runnable send = () -> {
                String t = in.getText().toString().trim();
                if (t.isEmpty()) return;
                askResult = new Answer(t, false, false);
                latch.countDown();
            };
            yes.setOnClickListener(v -> send.run());
            in.setOnEditorActionListener((v, id, e) -> { send.run(); return true; });
            no.setOnClickListener(v -> {
                if (!required) { askResult = new Answer(null, true, false); latch.countDown(); return; }
                // required: say what happens and confirm
                content.removeAllViews();
                TextView t = txt(17, 0xFF111114, true);
                t.setTypeface(Ui.font(ctx, Ui.W800));
                t.setSingleLine(false);
                t.setText("This is required");
                content.addView(t);
                TextView b = txt(14, 0xFF3F3F46, false);
                b.setSingleLine(false);
                b.setMaxLines(5);
                b.setText("Orca can't finish without it: “" + question + "”. If you don't enter it, the task will end unsuccessfully.");
                b.setPadding(0, px(8), 0, 0);
                content.addView(b);
                LinearLayout row = new LinearLayout(ctx);
                row.setPadding(0, px(14), 0, 0);
                TextView back = sheetButton("Go back", false);
                back.setOnClickListener(x -> buildAsk[0].run());
                TextView end = sheetButton("End task", true);
                GradientDrawable red = new GradientDrawable();
                red.setCornerRadius(px(18));
                red.setColor(0xFFD23B4F);
                end.setBackground(red);
                end.setOnClickListener(x -> { askResult = new Answer(null, false, true); latch.countDown(); });
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, px(50), 1);
                bl.setMarginEnd(px(10));
                row.addView(back, bl);
                row.addView(end, new LinearLayout.LayoutParams(0, px(50), 1));
                content.addView(row, new LinearLayout.LayoutParams(-1, -2));
                sheet.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            });
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, px(50), 1);
            bl.setMarginEnd(px(10));
            btns.addView(no, bl);
            btns.addView(yes, new LinearLayout.LayoutParams(0, px(50), 1));
            content.addView(btns, new LinearLayout.LayoutParams(-1, -2));
            in.requestFocus();
            in.postDelayed(() -> {
                android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (im != null) im.showSoftInput(in, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            }, 150);
        };
        buildAsk[0].run();

        // keep the sheet above the keyboard and the navigation bar
        final int padB = sheet.getPaddingBottom();
        sheet.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = 0;
            if (Build.VERSION.SDK_INT >= 30) bottom = Math.max(insets.getInsets(WindowInsets.Type.ime()).bottom, insets.getInsets(WindowInsets.Type.navigationBars()).bottom);
            else bottom = insets.getSystemWindowInsetBottom();
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), padB + bottom);
            return insets;
        });
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM;
        p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE;
        try { wm.addView(sheet, p); } catch (Exception e) { askResult = new Answer(null, !required, required); latch.countDown(); return; }
        askView = sheet;
        sheet.setTranslationY(px(80));
        sheet.setAlpha(0f);
        sheet.animate().translationY(0).alpha(1f).setDuration(320).setInterpolator(new Spring(0.8f)).start();
    }

    private TextView sheetButton(String label, boolean primary) {
        TextView b = new TextView(ctx);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(15);
        b.setTypeface(Ui.font(ctx, Ui.W800));
        b.setTextColor(primary ? 0xFFFFFFFF : 0xFF111114);
        b.setBackgroundResource(primary ? R.drawable.bg_btn_primary : R.drawable.bg_btn_outline);
        if (!primary) {
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(px(18));
            g.setColor(0xFFF0F0F2);
            b.setBackground(g);
        }
        Motion.press(b);
        return b;
    }

    private void closeAsk() {
        View v = askView;
        askView = null;
        if (v == null) return;
        try {
            android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0);
        } catch (Exception ignored) { }
        v.animate().translationY(px(60)).alpha(0f).setDuration(180).withEndAction(() -> { try { wm.removeView(v); } catch (Exception ignored) { } }).start();
    }

    private void answer(boolean ok) {
        island.performHapticFeedback(ok ? HapticFeedbackConstants.VIRTUAL_KEY : HapticFeedbackConstants.LONG_PRESS);
        if (confirmLatch != null && confirmLatch.getCount() > 0) {
            confirmResult = ok;
            confirmLatch.countDown();
            if (!ok && stopListener != null) stopListener.onStop();
        } else if (!ok && stopListener != null) stopListener.onStop();
    }

    /** Moves the island to a state: spring the shape, swap the content. */
    private void go(State to) {
        State from = state;
        state = to;
        int[] target = sizeFor(to);
        island.springTo(target[0], target[1], target[2], to == State.COMPACT || to == State.DONE && from == State.CARD ? 0.86f : 0.7f);

        View show = to == State.THINKING || to == State.EXECUTING ? capsule : to == State.CARD ? card : to == State.DONE ? doneRow : null;
        for (View v : new View[]{capsule, card, doneRow}) {
            if (v == show) continue;
            if (v.getVisibility() == View.VISIBLE) v.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(110)
                    .withEndAction(() -> { if (v != currentContent()) v.setVisibility(View.GONE); }).start();
        }
        if (to == State.THINKING) {
            lead.removeAllViews(); lead.addView(orb, new FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER));
            capLabel.setVisibility(View.GONE);
            capText.setText("Thinking");
            setTrail(wave);
        } else if (to == State.EXECUTING) {
            updateExecutingContent(false);
        } else if (to == State.DONE) {
            check.setOk(doneOk);
            doneText.setText(shorten(lastText.isEmpty() ? (doneOk ? "Done" : "Stopped") : lastText, 40));
            check.play();
            if (doneOk) Motion.success(island); else island.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }
        island.setGlow(to == State.THINKING || to == State.EXECUTING ? 1f : to == State.CARD ? 0.6f : 0f);
        island.setLiquid(to != State.COMPACT);
        if (show != null && show.getVisibility() != View.VISIBLE || show != null && show.getAlpha() < 1f) {
            show.setVisibility(View.VISIBLE);
            show.setAlpha(0f);
            show.setScaleX(0.92f);
            show.setScaleY(0.92f);
            show.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(90).setDuration(240).setInterpolator(Motion.EMPHASIZED).start();
        }
        island.setContentDescription("Orca: " + (to == State.THINKING ? "thinking" : to == State.EXECUTING ? lastText : to == State.DONE ? lastText : ""));
    }

    private View currentContent() {
        return state == State.THINKING || state == State.EXECUTING ? capsule : state == State.CARD ? card : state == State.DONE ? doneRow : null;
    }

    private void updateExecutingContent(boolean animateText) {
        lead.removeAllViews();
        lead.addView(orb, new FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER));      // always the orb, never a clipped app icon
        capLabel.setVisibility(View.VISIBLE);
        capLabel.setText(lastLabel);
        String t = shorten(lastText, 48);
        if (animateText && !t.contentEquals(capText.getText())) {
            capText.animate().alpha(0f).translationY(-px(4)).setDuration(90).withEndAction(() -> {
                capText.setText(t);
                capText.setTranslationY(px(4));
                capText.animate().alpha(1f).translationY(0).setDuration(160).setInterpolator(Motion.EMPHASIZED).start();
            }).start();
        } else capText.setText(t);
        if (planTotal > 0) ring.setCount(planDone, planTotal); else ring.setProgress(progress);
        setTrail(ring);
    }

    private void setTrail(View v) {
        if (trail == v) return;
        FrameLayout slot = (FrameLayout) capsule.getChildAt(2);
        slot.removeAllViews();
        slot.addView(v, new FrameLayout.LayoutParams(v == wave ? px(30) : px(28), v == wave ? px(24) : px(28), Gravity.CENTER));
        trail = v;
    }

    /** {width, height, radius} in px for each state, anchored to the real camera cutout. */
    private int[] sizeFor(State s) {
        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        int maxW = Math.min(screenW - px(20), px(400));
        int ch = compactH();
        switch (s) {
            case COMPACT: return new int[]{compactW(), ch, ch / 2};
            case THINKING: return new int[]{px(208), Math.max(ch, px(38)), Math.max(ch, px(38)) / 2};
            case EXECUTING: return new int[]{Math.min(maxW, px(330)), px(54), px(27)};
            case DONE: return new int[]{px(232), Math.max(ch, px(42)), Math.max(ch, px(42)) / 2};
            case CARD: {
                card.measure(View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                return new int[]{maxW, Math.max(px(150), card.getMeasuredHeight()), px(36)};
            }
            default: return new int[]{compactW(), ch, ch / 2};
        }
    }

    private Rect cutout;
    private Rect cutout() {
        if (cutout != null) return cutout;
        cutout = new Rect();
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                WindowInsets in = wm.getCurrentWindowMetrics().getWindowInsets();
                DisplayCutout dc = in.getDisplayCutout();
                if (dc != null) {
                    for (Rect r : dc.getBoundingRects()) if (r.top == 0 && r.width() < ctx.getResources().getDisplayMetrics().widthPixels / 2) { cutout.set(r); break; }
                }
            } catch (Exception ignored) { }
        }
        return cutout;
    }
    private int compactH() { return px(34); }
    private int compactW() { return px(118); }

    /** The island floats just below the status bar / camera — never glued to the screen edge. */
    private int islandTop() {
        int sb = 0;
        int id = ctx.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (id > 0) sb = ctx.getResources().getDimensionPixelSize(id);
        Rect c = cutout();
        int below = Math.max(sb, c.isEmpty() ? 0 : c.bottom);
        return below + px(10);
    }

    // ================================================================== building

    private void ensure() {
        if (island != null && island.getParent() != null) return;
        island = new IslandView(ctx);

        // ---- capsule: [lead] label/text [trail]
        capsule = new LinearLayout(ctx);
        capsule.setOrientation(LinearLayout.HORIZONTAL);
        capsule.setGravity(Gravity.CENTER_VERTICAL);
        capsule.setPadding(px(12), 0, px(12), 0);
        lead = new FrameLayout(ctx);
        capsule.addView(lead, new LinearLayout.LayoutParams(px(28), px(28)));
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(px(10), 0, px(10), 0);
        capLabel = txt(10.5f, 0xFF7FE0A2, true);
        capText = txt(13.5f, Color.WHITE, true);
        texts.addView(capLabel);
        texts.addView(capText);
        capsule.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        capsule.addView(new FrameLayout(ctx), new LinearLayout.LayoutParams(px(30), px(30)));
        orb = new Orb(ctx);
        wave = new Waveform(ctx);
        ring = new ProgressRing(ctx);
        appIcon = new ImageView(ctx);
        appIcon.setClipToOutline(true);
        GradientDrawable ab = new GradientDrawable();
        ab.setCornerRadius(px(7));
        appIcon.setBackground(ab);

        // ---- card
        card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(px(20), px(18), px(20), px(16));
        LinearLayout head = new LinearLayout(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        Orb small = new Orb(ctx);
        cardOrb = small;
        head.addView(small, new LinearLayout.LayoutParams(px(18), px(18)));
        cardHeadIcon = new ImageView(ctx);
        cardHeadIcon.setImageResource(R.drawable.ic_lock);
        cardHeadIcon.setColorFilter(0xFF7FE0A2);
        cardHeadIcon.setVisibility(View.GONE);
        head.addView(cardHeadIcon, new LinearLayout.LayoutParams(px(18), px(18)));
        cardTitle = txt(12, 0xFF7FE0A2, true);
        cardTitle.setPadding(px(10), 0, 0, 0);
        head.addView(cardTitle);
        card.addView(head);
        cardBody = txt(16, Color.WHITE, false);
        cardBody.setSingleLine(false);
        cardBody.setMaxLines(4);
        cardBody.setLineSpacing(0, 1.18f);
        cardBody.setPadding(0, px(10), 0, px(16));
        card.addView(cardBody);
        cardButtons = new LinearLayout(ctx);
        card.addView(cardButtons, new LinearLayout.LayoutParams(-1, -2));

        // ---- done
        doneRow = new LinearLayout(ctx);
        doneRow.setGravity(Gravity.CENTER_VERTICAL);
        doneRow.setPadding(px(10), 0, px(16), 0);
        check = new Motion.CheckView(ctx, true);
        doneRow.addView(check, new LinearLayout.LayoutParams(px(24), px(24)));
        doneText = txt(13.5f, Color.WHITE, true);
        doneText.setPadding(px(10), 0, 0, 0);
        doneRow.addView(doneText, new LinearLayout.LayoutParams(0, -2, 1));

        for (View v : new View[]{capsule, card, doneRow}) { v.setVisibility(View.GONE); island.addView(v); }

        // tap: expand to a details card; long-press: open the session
        island.setOnClickListener(v -> {
            if (state == State.EXECUTING || state == State.THINKING || state == State.COMPACT) {
                showCard(lastLabel.equals("Orca") || lastLabel.equals("No internet") ? "Orca is working" : lastLabel + " is using your phone", lastText.isEmpty() ? "…" : lastText, false);
                main.removeCallbacks(collapseRun);
                main.postDelayed(() -> { if (state == State.CARD && (confirmLatch == null || confirmLatch.getCount() == 0)) go(State.EXECUTING); }, 5000);
            } else if (state == State.DONE && tapListener != null) tapListener.run();
        });
        island.setOnLongClickListener(v -> { if (tapListener != null) tapListener.run(); return true; });

        int[] c = sizeFor(State.COMPACT);
        island.setShape(c[0], c[1], c[2]);
        lp = new WindowManager.LayoutParams(
                c[0] + px(44), islandTop() + c[1] + px(30),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        if (Build.VERSION.SDK_INT >= 30) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        else if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        lp.y = 0;
        island.topOffset = islandTop();
        wm.addView(island, lp);
        state = State.COMPACT;
        island.setAlpha(0f);
        island.animate().alpha(1f).setDuration(160).start();
    }

    private void fitWindow(float bw, float bh) {
        if (island == null || lp == null) return;
        int ww = Math.round(bw * 1.08f) + px(44), wh = island.topOffset + Math.round(bh * 1.08f) + px(30);
        ww += ww & 1;                                   // even width: the centre never lands on half a pixel
        if (Math.abs(ww - lp.width) < 2 && Math.abs(wh - lp.height) < 2) return;
        lp.width = ww;
        lp.height = wh;
        if (island.getParent() != null) { try { wm.updateViewLayout(island, lp); } catch (Exception ignored) { } }
    }

    private TextView txt(float sp, int color, boolean medium) {
        TextView t = new TextView(ctx);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        t.setTypeface(Ui.font(ctx, medium ? Ui.W700 : Ui.W400));
        return t;
    }

    private TextView button(String label, boolean primary) {
        TextView b = new TextView(ctx);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(15);
        b.setTypeface(Ui.font(ctx, Ui.W800));
        b.setTextColor(primary ? 0xFF111114 : Color.WHITE);
        if (primary) {                            // on the dark island the action colour flips to white (as in the mock's dark mode)
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(px(22));
            g.setColor(0xFFF4F4F5);
            b.setBackground(g);
        }
        else {                                    // the island is dark glass, so its secondary button is a light veil
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(px(22));
            g.setColor(0x24FFFFFF);
            g.setStroke(px(1), 0x29FFFFFF);
            b.setBackground(g);
        }
        Motion.press(b);
        return b;
    }

    private static String shorten(String s, int n) { s = s.replace('\n', ' '); return s.length() > n ? s.substring(0, n - 1) + "…" : s; }
    private int px(float v) { return Math.round(v * dp); }

    static boolean reducedMotion(Context c) {
        try { return Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f; }
        catch (Exception e) { return false; }
    }

    // ================================================================== spring

    /** Damped spring: settles in the animation's duration; zeta 0.7 ≈ 5% overshoot (a gentle iOS-like settle). */
    static final class Spring implements Interpolator {
        final float z, w;
        Spring(float zeta) { z = zeta; w = 11.5f; }
        @Override public float getInterpolation(float t) {
            if (t >= 1f) return 1f;
            double wd = w * Math.sqrt(1 - z * z);
            return (float) (1 - Math.exp(-z * w * t) * (Math.cos(wd * t) + (z * w / wd) * Math.sin(wd * t)));
        }
    }

    // ================================================================== the island surface

    /** Draws the black body (with liquid colour inside and a soft accent glow) and lays content inside it. */
    final class IslandView extends FrameLayout {
        float w, h, r, glow, glowTarget;
        int topOffset;
        boolean liquid;
        float tick;
        private ValueAnimator shapeAnim, ticker;
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG),
                blob = new Paint(Paint.ANTI_ALIAS_FLAG), halo = new Paint(Paint.ANTI_ALIAS_FLAG), shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF rect = new RectF();
        private final boolean reduced;

        IslandView(Context c) {
            super(c);
            setWillNotDraw(false);
            setClipChildren(true);
            reduced = reducedMotion(c);
            body.setColor(0xF0121118);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(px(1));
            setClickable(true);
            setHapticFeedbackEnabled(true);
        }

        void setShape(float nw, float nh, float nr) { w = nw; h = nh; r = nr; requestLayout(); invalidate(); }

        void springTo(float nw, float nh, float nr, float zeta) {
            float sw = w, sh = h, sr = r;
            if (shapeAnim != null) shapeAnim.cancel();
            // The window only covers the island (+ room for overshoot and glow), so taps beside it reach the app below.
            // It is resized together with the body on every frame: growing first and shrinking at the end used to land
            // the window change and the redraw on different frames, which showed as a sideways jump.
            fitWindow(sw, sh);
            shapeAnim = ValueAnimator.ofFloat(0f, 1f);
            shapeAnim.addListener(new android.animation.AnimatorListenerAdapter() {
                boolean cancelled;
                @Override public void onAnimationCancel(android.animation.Animator a) { cancelled = true; }
                @Override public void onAnimationEnd(android.animation.Animator a) { if (!cancelled) fitWindow(nw, nh); }
            });
            shapeAnim.setDuration(reduced ? 0 : 620);
            shapeAnim.setInterpolator(new Spring(zeta));
            shapeAnim.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                w = sw + (nw - sw) * f;
                h = sh + (nh - sh) * f;
                r = Math.max(0, sr + (nr - sr) * f);
                fitWindow(w, h);
                requestLayout();
                invalidate();
            });
            shapeAnim.start();
            ensureTicker();
        }

        void setGlow(float g) { glowTarget = g; ensureTicker(); }
        void setLiquid(boolean on) { liquid = on && !reduced; ensureTicker(); }

        /** One cheap frame clock for the glow, liquid colour and indicators — only while something is moving. */
        private void ensureTicker() {
            if (ticker != null && ticker.isRunning()) return;
            ticker = ValueAnimator.ofFloat(0f, 1f);
            ticker.setDuration(1000);
            ticker.setRepeatCount(ValueAnimator.INFINITE);
            ticker.addUpdateListener(a -> {
                tick += 0.016f;
                glow += (glowTarget - glow) * 0.12f;
                invalidate();
                if (orb != null) orb.invalidate();
                if (wave != null) wave.invalidate();
                if (ring != null) ring.invalidate();
                if (!liquid && Math.abs(glow - glowTarget) < 0.01f && glowTarget == 0f && (shapeAnim == null || !shapeAnim.isRunning())) a.cancel();
            });
            ticker.start();
        }

        @Override protected void onDetachedFromWindow() { if (ticker != null) ticker.cancel(); if (shapeAnim != null) shapeAnim.cancel(); super.onDetachedFromWindow(); }

        private void bodyRect() {
            float cx = getWidth() / 2f;
            rect.set(cx - w / 2f, topOffset, cx + w / 2f, topOffset + h);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int rr, int b) {
            bodyRect();
            int cw = (int) rect.width(), chh = (int) rect.height();
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                boolean isCard = v == card;
                int mw = isCard ? (int) rect.width() : cw;
                v.measure(MeasureSpec.makeMeasureSpec(mw, MeasureSpec.EXACTLY),
                        isCard ? MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED) : MeasureSpec.makeMeasureSpec(chh, MeasureSpec.EXACTLY));
                int left = (int) rect.left, top = (int) rect.top;
                v.layout(left, top, left + v.getMeasuredWidth(), top + (isCard ? v.getMeasuredHeight() : chh));
                v.setPivotX(v.getMeasuredWidth() / 2f);
                v.setPivotY(isCard ? 0 : chh / 2f);
            }
        }

        @Override protected void dispatchDraw(Canvas c) {
            bodyRect();
            // soft accent halo under the body while active (breathing, restrained)
            if (glow > 0.01f) {
                float breathe = 0.75f + 0.25f * (float) Math.sin(tick * 2.4f);
                float rad = Math.max(rect.width(), rect.height()) * 0.62f;
                halo.setShader(new RadialGradient(rect.centerX(), rect.centerY() + px(6), rad,
                        new int[]{Color.argb((int) (70 * glow * breathe), 63, 217, 138), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP));
                c.drawRoundRect(rect.left - px(18), rect.top - px(4), rect.right + px(18), rect.bottom + px(22), r + px(18), r + px(18), halo);
            }
            shadow.setShader(new LinearGradient(0, rect.bottom - px(4), 0, rect.bottom + px(14), 0x33000000, 0x00000000, Shader.TileMode.CLAMP));
            c.drawRoundRect(rect.left + px(6), rect.top + px(6), rect.right - px(6), rect.bottom + px(12), r, r, shadow);
            c.drawRoundRect(rect, r, r, body);
            // liquid colour drifting inside (from the reference): two blurred blobs, clipped to the body
            if (liquid) {
                clip.reset();
                clip.addRoundRect(rect, r, r, Path.Direction.CW);
                c.save();
                c.clipPath(clip);
                drawBlob(c, rect.left + rect.width() * (0.18f + 0.08f * (float) Math.sin(tick * 0.9f)), rect.bottom + px(4),
                        rect.height() * 1.1f, 0x403FD98A);
                drawBlob(c, rect.right - rect.width() * (0.22f + 0.08f * (float) Math.cos(tick * 0.7f)), rect.bottom + px(8),
                        rect.height() * 1.0f, 0x38D6F28F);
                drawBlob(c, rect.left + rect.width() * (0.5f + 0.2f * (float) Math.sin(tick * 0.5f)), rect.top - px(6),
                        rect.height() * 0.7f, 0x269FF0C0);
                c.restore();
            }
            // hairline top-lit edge
            edge.setShader(new LinearGradient(0, rect.top, 0, rect.bottom, 0x30FFFFFF, 0x08FFFFFF, Shader.TileMode.CLAMP));
            c.drawRoundRect(rect.left + px(0.5f), rect.top + px(0.5f), rect.right - px(0.5f), rect.bottom - px(0.5f), r, r, edge);
            c.save();
            clip.reset();
            clip.addRoundRect(rect, r, r, Path.Direction.CW);
            c.clipPath(clip);
            super.dispatchDraw(c);
            c.restore();
        }

        private void drawBlob(Canvas c, float x, float y, float rad, int color) {
            blob.setShader(new RadialGradient(x, y, rad, color, Color.TRANSPARENT, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, rad, blob);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            bodyRect();
            if (!rect.contains(e.getX(), e.getY())) return false;      // only the island itself is touchable
            if (e.getAction() == MotionEvent.ACTION_DOWN) animate().scaleX(0.97f).scaleY(0.97f).setDuration(100).start();
            if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL)
                animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(new Spring(0.6f)).start();
            return super.onTouchEvent(e);
        }

        @Override public boolean dispatchTouchEvent(MotionEvent e) {
            bodyRect();
            if (e.getAction() == MotionEvent.ACTION_DOWN && !rect.contains(e.getX(), e.getY())) return false;
            return super.dispatchTouchEvent(e);
        }
    }

    // ================================================================== indicators

    /** Orca's orb (the real orb image), gently breathing: Orca is present. */
    final class Orb extends ImageView {
        Orb(Context c) {
            super(c);
            setImageResource(R.drawable.orb);
            setScaleType(ScaleType.FIT_CENTER);
            setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
            });
            setClipToOutline(true);
        }
        @Override protected void onDraw(Canvas c) {
            float t = island == null ? 0 : island.tick;
            float s = Overlay.reducedMotion(getContext()) ? 1f : 0.92f + 0.08f * (float) Math.sin(t * 3f);
            c.save();
            c.scale(s, s, getWidth() / 2f, getHeight() / 2f);
            super.onDraw(c);
            c.restore();
        }
    }

    /** Five bars moving as a sum of sines — smooth, never random-jittery. */
    final class Waveform extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Waveform(Context c) { super(c); p.setStrokeCap(Paint.Cap.ROUND); p.setColor(0xFF7FE0A2); }
        @Override protected void onDraw(Canvas c) {
            float t = island == null ? 0 : island.tick;
            int n = 5;
            float gap = getWidth() / (float) n, bw = gap * 0.42f, mid = getHeight() / 2f;
            p.setStrokeWidth(bw);
            for (int i = 0; i < n; i++) {
                float a = 0.35f + 0.65f * Math.abs((float) (Math.sin(t * 4.2f + i * 0.9f) * 0.6 + Math.sin(t * 2.3f + i * 1.7f) * 0.4));
                float hh = Math.max(bw, getHeight() * 0.8f * a) / 2f;
                float x = gap * i + gap / 2f;
                c.drawLine(x, mid - hh, x, mid + hh, p);
            }
        }
    }

    /** Progress ring: determinate for plans (k/n), a slow rotating arc otherwise. */
    final class ProgressRing extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float shown, target = -1f;
        ProgressRing(Context c) {
            super(c);
            for (Paint p : new Paint[]{track, arc}) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(px(2.6f)); p.setStrokeCap(Paint.Cap.ROUND); }
            track.setColor(0x33FFFFFF);
            arc.setColor(0xFF4BD197);
        }
        private String label;
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        void setProgress(float p) { target = p; label = null; invalidate(); }
        /** Plan progress: arc = done/total, and "done/total" in the middle (e.g. 1/5). */
        void setCount(int done, int total) {
            target = total <= 0 ? -1f : Math.min(1f, Math.max(0.04f, done / (float) total));
            label = total <= 0 ? null : Math.min(done, total) + "/" + total;
            invalidate();
        }
        @Override protected void onDraw(Canvas c) {
            float pad = px(2.5f);
            RectF r = new RectF(pad, pad, getWidth() - pad, getHeight() - pad);
            c.drawOval(r, track);
            float t = island == null ? 0 : island.tick;
            if (target < 0) c.drawArc(r, (t * 280f) % 360f, 90f, false, arc);
            else { shown += (target - shown) * 0.15f; c.drawArc(r, -90f, 360f * Math.max(0.04f, shown), false, arc); }
            if (label != null) {
                txt.setColor(Color.WHITE);
                txt.setTextAlign(Paint.Align.CENTER);
                txt.setTypeface(Ui.font(getContext(), Ui.W800));
                txt.setTextSize(px(label.length() > 4 ? 7f : 8.5f));
                c.drawText(label, getWidth() / 2f, getHeight() / 2f - (txt.descent() + txt.ascent()) / 2f, txt);
            }
        }
    }
}
