package com.phoneagent;

import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.regex.Matcher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;

/**
 * Orca's assistant overlay, modelled on the Gemini overlay:
 *  - opens over any app as a compact bar at the bottom ("Ask Orca", +, mic) with a soft glow around the screen;
 *  - "Circle to ask" / + freezes the screen; circle or tap a part (resizable box) or use the whole screen. The shot (Orca's windows hidden, sensitive fields blacked out) and attaches it;
 *  - while answering: "Just a sec…" with a stop button and a Minimize pill above the bar;
 *  - the answer floats above the bar (Markdown + LaTeX) with copy / share / read aloud / open in Orca;
 *  - draw around anything on the screen (no button first) to freeze it with that part selected, like Circle to Search;
 *  - + adds media: circle, whole screen, photos, camera — shown as a Claude-app style thumbnail tray;
 *  - Minimize, or any tap outside, shrinks it to a bubble that snaps to one of six spots (never closes by accident);
 *    tap the bubble to come back, drag it onto the × at the bottom to close (picture-in-picture style);
 *  - if the request is something Orca can do on the phone, it offers "Do it for me".
 * Conversations are saved in Sessions.
 */
public class AssistantPanel {
    private static final String SYSTEM = "You are Orca's assistant, opened over whatever app the user is using on their Android phone. "
            + "Answer the user's question directly and concisely (a few sentences or a short list). Use Markdown for structure and "
            + "LaTeX for maths: $...$ inline and $$...$$ on its own line for display. "
            + "When the user shares their screen you get a screenshot and the screen's text; refer to what's actually there. "
            + "Sensitive fields are blacked out on purpose; never ask for their contents. "
            + "If the user asks you to DO something on the phone (open, send, play, set, book, search in an app…), call do_task with a "
            + "clear goal instead of explaining how; Orca will offer to do it. If they want it done LATER or on REPEAT (\"every morning at 8…\", "
            + "\"in 30 minutes…\", \"remind me…\"), call schedule_task instead — it's created right away. You may be called Talos (old name): that's you.";

    private final AgentService svc;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Prefs prefs;
    private final float dp;

    private FrameLayout panel;          // bottom panel window
    private WindowManager.LayoutParams panelLp;
    private LinearLayout stack, convo, chips, inputCard, attachRow;
    private ScrollView answerScroll;
    private FrameLayout answerCard;
    private TextView minimizeBtn;
    private EditText input;
    private ImageView sendBtn, plusBtn, micBtn;
    private View bubble;
    private WindowManager.LayoutParams bubbleLp;
    private GlowView glow;

    private final JSONArray messages = new JSONArray();
    private JSONObject session;
    private final java.util.List<Attach> atts = new java.util.ArrayList<>();
    private Attach circling;              // the cut-out of the selection being adjusted right now
    private volatile boolean thinking;
    private Thread worker;
    private boolean minimized, unread;
    private int bubbleSpot = 5;         // 0..5: left/right × top/middle/bottom
    private String lastAnswer = "";

    AssistantPanel(AgentService s) {
        svc = s;
        wm = (WindowManager) s.getSystemService(Context.WINDOW_SERVICE);
        prefs = new Prefs(s);
        dp = s.getResources().getDisplayMetrics().density;
        bubbleSpot = prefs.i("assist_bubble_spot", 5);
    }

    private int px(float v) { return Math.round(v * dp); }
    boolean isShowing() { return panel != null || bubble != null; }

    // ================================================================== open / minimize / close

    void toggle() {
        if (panel != null) minimize();
        else if (bubble != null) restore();
        else open();
    }

    private boolean hasConversation() { return messages.length() > 0 || thinking; }

    void open() {
        buildPanel();
        showGlow();
        renderChips();
        renderConvo();
        main.postDelayed(this::focusInput, 220);
        svc.stopSpeaking();
    }

    void minimize() {
        if (selector != null) closeSelector();
        if (panel == null) return;
        if (menuOpen) toggleMenu();
        hideKeyboard();
        removePanel(true);
        showBubble();
        minimized = true;
    }

    void restore() {
        removeBubble();
        minimized = false;
        unread = false;
        buildPanel();
        renderChips();
        renderConvo();
        showGlow();                                   // the same edge glow as opening
    }

    void dismiss() {
        if (selector != null) { selector.dismiss(); selector = null; }
        hideTrash();
        if (worker != null) worker.interrupt();
        thinking = false;
        hideKeyboard();
        removePanel(true);
        removeBubble();
        if (glow != null) { try { wm.removeView(glow); } catch (Exception ignored) { } glow = null; }
        messages.length();
        resetConversation();
        svc.stopSpeaking();
    }

    private void resetConversation() {
        while (messages.length() > 0) messages.remove(0);
        session = null;
        atts.clear();
        circling = null;
        lastAnswer = "";
        minimized = false;
    }

    // ================================================================== panel

    private void buildPanel() {
        if (panel != null) return;
        panel = new FrameLayout(svc) {
            @Override public boolean dispatchKeyEvent(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && e.getAction() == KeyEvent.ACTION_UP) {
                    if (selector != null) { closeSelector(); return true; }
                    if (menuOpen) { toggleMenu(); return true; }
                    if (hasConversation()) minimize(); else dismiss();
                    return true;
                }
                return super.dispatchKeyEvent(e);
            }
        };
        drawLayer = new DrawLayer(svc);
        panel.addView(drawLayer, new FrameLayout.LayoutParams(-1, -1));
        stack = new LinearLayout(svc);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.setPadding(px(12), px(8), px(12), px(10));
        stack.setClipChildren(false);
        stack.setClipToPadding(false);
        panel.addView(stack, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        // Minimize pill (centered while thinking, right-aligned once answered)
        minimizeBtn = pill("Minimize", R.drawable.ic_chevron_down);
        minimizeBtn.setOnClickListener(v -> minimize());
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-2, px(34));
        ml.gravity = Gravity.CENTER_HORIZONTAL;
        ml.bottomMargin = px(8);
        stack.addView(minimizeBtn, ml);

        // answer card
        answerCard = new FrameLayout(svc);
        answerCard.setBackground(round(0xFFFFFFFF, 24, 0xFFCDEED6));
        answerCard.setElevation(px(14));
        answerScroll = new ScrollView(svc) {
            @Override protected void onMeasure(int w, int h) {
                int max = (int) (svc.getResources().getDisplayMetrics().heightPixels * 0.42f);
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
            }
        };
        convo = new LinearLayout(svc);
        convo.setOrientation(LinearLayout.VERTICAL);
        convo.setPadding(px(16), px(14), px(16), px(10));
        answerScroll.addView(convo);
        answerCard.addView(answerScroll, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2);
        al.bottomMargin = px(8);
        stack.addView(answerCard, al);

        // contextual chips ("Ask about screen")
        chips = new LinearLayout(svc);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
        cl.bottomMargin = px(8);
        stack.addView(chips, cl);

        // input bar
        inputCard = new LinearLayout(svc);
        inputCard.setOrientation(LinearLayout.VERTICAL);
        inputCard.setBackground(round(0xFFFFFFFF, 26, 0xFFCDEED6));
        inputCard.setElevation(px(16));
        inputCard.setPadding(px(8), px(6), px(8), px(6));
        attachRow = new LinearLayout(svc);
        attachRow.setGravity(Gravity.CENTER_VERTICAL);
        attachRow.setPadding(px(8), px(6), px(8), 0);
        attachRow.setVisibility(View.GONE);
        inputCard.addView(attachRow, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout row = new LinearLayout(svc);
        row.setGravity(Gravity.CENTER_VERTICAL);
        plusBtn = iconBtn(R.drawable.ic_plus, "Circle something on your screen", Ui.TEXT, 0);
        plusBtn.setOnClickListener(v -> toggleMenu());
        row.addView(plusBtn, new LinearLayout.LayoutParams(px(44), px(44)));
        input = new EditText(svc);
        input.setHint("Ask Orca");
        input.setHintTextColor(Ui.MUTED);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(16);
        input.setTypeface(Ui.font(svc, Ui.W400));
        input.setBackground(null);
        input.setMaxLines(4);
        input.setPadding(px(6), px(8), px(6), px(8));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) { syncSend(); }
        });
        row.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        micBtn = iconBtn(R.drawable.ic_mic, "Speak", Ui.MUTED, 0);
        micBtn.setOnClickListener(v -> VoiceActivity.listen(svc, this::onVoice));
        row.addView(micBtn, new LinearLayout.LayoutParams(px(44), px(44)));
        sendBtn = iconBtn(R.drawable.ic_send, "Send", Color.WHITE, R.drawable.bg_send);
        sendBtn.setOnClickListener(v -> { if (thinking) stop(); else send(); });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(px(44), px(44));
        sl.setMarginStart(px(4));
        row.addView(sendBtn, sl);
        inputCard.addView(row, new LinearLayout.LayoutParams(-1, -2));
        netRow = new TextView(svc);
        netRow.setText("No internet connection");
        netRow.setTextSize(13);
        netRow.setTextColor(0xFF8A4B08);
        netRow.setTypeface(Ui.font(svc, Ui.W700));
        netRow.setGravity(Gravity.CENTER_VERTICAL);
        netRow.setCompoundDrawablePadding(px(8));
        android.graphics.drawable.Drawable wi = svc.getDrawable(R.drawable.ic_wifi);
        if (wi != null) { wi = wi.mutate(); wi.setTint(0xFFB8660F); wi.setBounds(0, 0, px(16), px(16)); netRow.setCompoundDrawables(wi, null, null, null); }
        netRow.setBackground(round(0xFFFFF4E5, 99, 0x33B8660F));
        netRow.setPadding(px(14), px(8), px(14), px(8));
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
        nl.gravity = Gravity.CENTER_HORIZONTAL;
        nl.bottomMargin = px(8);
        stack.addView(netRow, nl);
        stack.addView(inputCard, new LinearLayout.LayoutParams(-1, -2));
        renderNet();

        // keep above keyboard + navigation bar. Overlay windows don't get adjustResize reliably on every phone,
        // so the panel works out how much of the keyboard covers it (IME insets, or the visible frame as a fallback)
        // and lifts itself by exactly that.
        final int base = stack.getPaddingBottom();
        panel.setOnApplyWindowInsetsListener((v, in) -> { lastInsets = in; applyBottom(base); return in; });
        panel.getViewTreeObserver().addOnGlobalLayoutListener(() -> applyBottom(base));
        if (Build.VERSION.SDK_INT >= 30) {
            panel.setWindowInsetsAnimationCallback(new android.view.WindowInsetsAnimation.Callback(android.view.WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP) {
                @Override public WindowInsets onProgress(WindowInsets in, java.util.List<android.view.WindowInsetsAnimation> anims) { lastInsets = in; applyBottom(base); return in; }
            });
        }

        panelLp = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR,
                PixelFormat.TRANSLUCENT);
        panelLp.gravity = Gravity.TOP | Gravity.START;
        panelLp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING | WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED;
        if (Build.VERSION.SDK_INT >= 28) panelLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        if (Build.VERSION.SDK_INT >= 30) panelLp.setFitInsetsTypes(0);
        if (selector != null) compactWindow(true);
        try { wm.addView(panel, panelLp); } catch (Exception e) { panel = null; return; }
        stack.setTranslationY(px(60));
        stack.setAlpha(0f);
        stack.animate().translationY(0).alpha(1f).setDuration(320).setInterpolator(new Overlay.Spring(0.82f)).start();
        syncSend();
    }

    private TextView netRow;
    private final Runnable netListener = this::renderNet;
    { Net.LISTENERS.add(netListener); }

    /** "No internet connection" pill above the text box, live. */
    private void renderNet() {
        if (netRow == null) return;
        boolean off = !Net.online;
        if ((netRow.getVisibility() == View.VISIBLE) == off) return;
        netRow.setVisibility(off ? View.VISIBLE : View.GONE);
    }

    private void removePanel(boolean animate) {
        FrameLayout p = panel;
        if (p == null) return;
        hideKeyboard();
        if (input != null) input.clearFocus();
        try {                                    // not focusable any more → the IME detaches right away
            panelLp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            wm.updateViewLayout(p, panelLp);
        } catch (Exception ignored) { }
        panel = null;
        menuOpen = false;
        if (!animate || Overlay.reducedMotion(svc)) { try { wm.removeView(p); } catch (Exception ignored) { } return; }
        View s = stack;
        s.animate().translationY(px(40)).alpha(0f).setDuration(170).withEndAction(() -> { try { wm.removeView(p); } catch (Exception ignored) { } }).start();
    }

    private WindowInsets lastInsets;
    private int appliedBottom = -1;

    /** Bottom padding = navigation bar, or the part of the keyboard that covers the panel, whichever is bigger. */
    private void applyBottom(int base) {
        if (panel == null || stack == null) return;
        int screenH, nav = 0, ime = 0;
        android.graphics.Rect bounds = null;
        if (Build.VERSION.SDK_INT >= 30) {
            bounds = wm.getCurrentWindowMetrics().getBounds();
            WindowInsets in = lastInsets != null ? lastInsets : panel.getRootWindowInsets();
            if (in != null) {
                nav = in.getInsets(WindowInsets.Type.navigationBars()).bottom;
                ime = in.getInsets(WindowInsets.Type.ime()).bottom;
            }
        } else {
            WindowInsets in = panel.getRootWindowInsets();
            if (in != null) nav = in.getStableInsetBottom();
        }
        screenH = bounds != null ? bounds.height() : svc.getResources().getDisplayMetrics().heightPixels;
        android.graphics.Rect vis = new android.graphics.Rect();
        panel.getWindowVisibleDisplayFrame(vis);
        int byFrame = vis.bottom > 0 && vis.bottom < screenH ? screenH - vis.bottom : 0;
        if (byFrame < px(80)) byFrame = 0;                       // a navigation bar, not a keyboard
        int kb = Math.max(ime, byFrame);
        int[] loc = new int[2];
        panel.getLocationOnScreen(loc);
        int windowBottom = loc[1] + panel.getHeight();
        int covered = Math.max(0, kb - (screenH - windowBottom));   // what the keyboard hides of this window
        int b = Math.max(nav, covered);
        if (b == appliedBottom) return;
        appliedBottom = b;
        stack.setPadding(stack.getPaddingLeft(), stack.getPaddingTop(), stack.getPaddingRight(), base + b);
    }

    /** While a selection is being adjusted the panel shrinks to its own size so the box underneath stays touchable. */
    private void compactWindow(boolean compact) {
        if (panelLp == null) return;
        panelLp.height = compact ? WindowManager.LayoutParams.WRAP_CONTENT : WindowManager.LayoutParams.MATCH_PARENT;
        panelLp.gravity = compact ? Gravity.BOTTOM : Gravity.TOP | Gravity.START;
        if (compact) panelLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        else panelLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        if (drawLayer != null) drawLayer.setVisibility(compact ? View.GONE : View.VISIBLE);
        appliedBottom = -1;
        if (panel != null && panel.isAttachedToWindow()) { try { wm.updateViewLayout(panel, panelLp); } catch (Exception ignored) { } }
    }

    private void focusInput() {
        if (input == null || panel == null) return;
        input.requestFocus();
        InputMethodManager im = (InputMethodManager) svc.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null) im.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
    }

    private void hideKeyboard() {
        try {
            InputMethodManager im = (InputMethodManager) svc.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null && input != null) im.hideSoftInputFromWindow(input.getWindowToken(), 0);
        } catch (Exception ignored) { }
    }

    private void syncSend() {
        if (sendBtn == null) return;
        if (thinking) {
            sendBtn.setImageResource(R.drawable.ic_stop);
            sendBtn.setEnabled(true);
            sendBtn.setContentDescription("Stop");
            input.setHint("Just a sec…");
            input.setEnabled(false);
            return;
        }
        sendBtn.setImageResource(R.drawable.ic_send);
        sendBtn.setContentDescription("Send");
        input.setEnabled(true);
        input.setHint(!atts.isEmpty() ? "Add a message…" : hasConversation() ? "Ask a follow-up" : "Ask Orca");
        boolean can = input.getText().toString().trim().length() > 0 || !atts.isEmpty();
        if (can != sendBtn.isEnabled()) {
            sendBtn.setEnabled(can);
            if (can) { sendBtn.setScaleX(0.85f); sendBtn.setScaleY(0.85f); sendBtn.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(new Overlay.Spring(0.55f)).start(); }
        }
        micBtn.setVisibility(input.getText().length() > 0 ? View.GONE : View.VISIBLE);
    }

    // ================================================================== chips + snap

    private void renderChips() {
        if (chips == null) return;
        chips.removeAllViews();
        boolean show = !thinking && atts.isEmpty() && messages.length() == 0 && !menuOpen;
        String pkg = svc.foregroundPkg();
        boolean onHome = pkg.isEmpty() || isLauncher(pkg) || pkg.equals(svc.getPackageName());
        if (show && !onHome) {
            TextView c = pill("Circle anything to ask", R.drawable.ic_scan);
            c.setOnClickListener(v -> snap());
            chips.addView(c, new LinearLayout.LayoutParams(-2, px(36)));
        }
        chips.setVisibility(chips.getChildCount() > 0 ? View.VISIBLE : View.GONE);
        minimizeBtn.setVisibility(hasConversation() ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams ml = (LinearLayout.LayoutParams) minimizeBtn.getLayoutParams();
        ml.gravity = thinking || lastAnswer.isEmpty() ? Gravity.CENTER_HORIZONTAL : Gravity.END;
        minimizeBtn.setLayoutParams(ml);
    }

    private boolean isLauncher(String pkg) {
        try {
            android.content.pm.ResolveInfo ri = svc.getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
            return ri != null && ri.activityInfo != null && pkg.equals(ri.activityInfo.packageName);
        } catch (Exception e) { return false; }
    }

    /**
     * Freeze the screen and let the user circle what they mean (Gemini / Circle to Search). The panel steps aside for
     * the shot, then comes back on top of the frozen screen with the cut-out attached; resizing the box updates it.
     * {@code pre} = a stroke the user already drew over the screen (circled without tapping anything first).
     */
    private void snap() { snap(null); }

    private void snap(RectF pre) {
        if (thinking || panel == null || selector != null) return;
        if (atts.size() >= Attach.MAX) { toastInPanel("That's the most you can attach at once."); return; }
        hideKeyboard();
        panel.setAlpha(0f);
        if (glow != null) glow.setVisibility(View.INVISIBLE);
        new Thread(() -> {
            try { Thread.sleep(pre != null ? 120 : 260); } catch (InterruptedException ignored) { }
            AgentService.Snap sn = svc.snapScreen();
            main.post(() -> startCircle(sn, pre));
        }).start();
    }

    /** "Whole screen" from the + menu: snap and attach it straight away. */
    private void snapWhole() {
        if (thinking || panel == null) return;
        if (atts.size() >= Attach.MAX) { toastInPanel("That's the most you can attach at once."); return; }
        hideKeyboard();
        panel.setAlpha(0f);
        if (glow != null) glow.setVisibility(View.INVISIBLE);
        new Thread(() -> {
            try { Thread.sleep(260); } catch (InterruptedException ignored) { }
            AgentService.Snap sn = svc.snapScreen();
            main.post(() -> {
                if (panel == null) return;
                panel.setAlpha(1f);
                if (glow != null) glow.setVisibility(View.VISIBLE);
                if (sn.shot == null) { toastInPanel(sn.error != null ? sn.error : "Couldn't capture this screen."); return; }
                addAttach(Attach.fromSnap(sn));
                flash();
            });
        }).start();
    }

    private CircleSelect selector;
    private AgentService.Snap fullSnap;
    private String draft = "";

    void startCircle(AgentService.Snap sn) { startCircle(sn, null); }

    void startCircle(AgentService.Snap sn, RectF pre) {
        if (panel == null) return;
        if (sn.shot == null) {                                   // no picture (old Android / blocked)
            panel.setAlpha(1f);
            if (glow != null) glow.setVisibility(View.VISIBLE);
            toastInPanel(sn.error != null ? sn.error : "Couldn't capture this screen.");
            return;
        }
        fullSnap = sn;
        circling = null;
        draft = input.getText().toString();
        removePanel(false);
        selector = new CircleSelect(svc, wm, sn.shot.bitmap, new CircleSelect.Listener() {
            @Override public void onSelection(Rect region) { onCircled(region); }
            @Override public void onWholeScreen() {
                if (circling != null) atts.remove(circling);
                circling = null;
                Attach w = Attach.fromSnap(fullSnap);
                closeSelector();
                addAttach(w);
            }
            @Override public void onCancel() { closeSelector(); }
        });
        selector.show();
        if (pre != null) selector.preselect(pre);
    }

    private void onCircled(Rect region) {
        AgentService.Snap c = new AgentService.Snap();
        c.pkg = fullSnap.pkg;
        c.text = fullSnap.text;
        c.crop = true;
        c.shot = CircleSelect.crop(fullSnap.shot, region);
        Attach a = Attach.fromSnap(c);
        boolean first = circling == null;
        int at = circling == null ? -1 : atts.indexOf(circling);
        if (at >= 0) atts.set(at, a); else atts.add(a);
        circling = a;
        if (panel == null) {                                     // first circle: bring the panel back on top
            buildPanel();
            input.setText(draft);
            input.setSelection(input.length());
        }
        renderConvo();
        renderChips();
        renderAttach(first);
        syncSend();
    }

    /** Leave circle mode; whatever is attached stays attached. */
    private void closeSelector() {
        if (selector == null) return;
        selector.dismiss();
        selector = null;
        circling = null;
        if (panel == null) {
            buildPanel();
            input.setText(draft);
            input.setSelection(input.length());
            renderChips();
        } else compactWindow(false);
        renderAttach(false);
        panel.setAlpha(1f);
        if (glow != null) glow.setVisibility(View.VISIBLE);
        renderConvo();
        syncSend();
    }

    private void addAttach(Attach a) {
        if (atts.size() >= Attach.MAX) { toastInPanel("That's the most you can attach at once."); return; }
        atts.add(a);
        if (panel != null) panel.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        renderAttach(true);
        renderChips();
        syncSend();
    }

    private void renderAttach() { renderAttach(false); }

    /** Claude-app style tray above the text box: rounded thumbnails, each with a round ×. */
    private void renderAttach(boolean animateLast) {
        if (attachRow == null) return;
        attachRow.removeAllViews();
        if (atts.isEmpty()) { attachRow.setVisibility(View.GONE); return; }
        attachRow.setVisibility(View.VISIBLE);
        attachRow.addView(Attach.tray(svc, atts, animateLast, i -> {
            Attach gone = atts.remove(i);
            if (gone == circling) { closeSelector(); }
            renderAttach(false);
            renderChips();
            syncSend();
        }), new LinearLayout.LayoutParams(-1, -2));
    }

    // ------------------------------------------------------------------ + menu (Circle · Whole screen · Photos · Camera)

    private boolean menuOpen;
    private LinearLayout menuCard;

    private void toggleMenu() {
        if (panel == null || thinking) return;
        menuOpen = !menuOpen;
        plusBtn.animate().rotation(menuOpen ? 45f : 0f).setDuration(220).setInterpolator(new Overlay.Spring(0.7f)).start();
        if (menuCard != null) { stack.removeView(menuCard); menuCard = null; }
        renderChips();
        if (!menuOpen) return;
        hideKeyboard();
        menuCard = new LinearLayout(svc);
        menuCard.setOrientation(LinearLayout.VERTICAL);
        menuCard.setBackground(round(0xFFFFFFFF, 22, 0xFFCDEED6));
        menuCard.setElevation(px(14));
        menuCard.setPadding(0, px(6), 0, px(6));
        Object[][] items = {
                {R.drawable.ic_scan, "Circle part of the screen", (Runnable) () -> { toggleMenu(); snap(); }},
                {R.drawable.ic_phone_screen, "Whole screen", (Runnable) () -> { toggleMenu(); snapWhole(); }},
                {R.drawable.ic_image, "Photos", (Runnable) () -> { toggleMenu(); pickMedia(false); }},
                {R.drawable.ic_camera, "Camera", (Runnable) () -> { toggleMenu(); pickMedia(true); }},
        };
        for (Object[] it : items) {
            LinearLayout r = new LinearLayout(svc);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(px(16), 0, px(16), 0);
            r.setBackgroundResource(R.drawable.bg_ripple);
            r.addView(Ui.rowIcon(svc, (Integer) it[0]));
            r.addView(Ui.text(svc, (String) it[1], 15, Ui.TEXT, Ui.W600));
            final Runnable go = (Runnable) it[2];
            r.setOnClickListener(v -> go.run());
            menuCard.addView(r, new LinearLayout.LayoutParams(-1, px(48)));
        }
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, -2);
        ml.bottomMargin = px(8);
        stack.addView(menuCard, stack.indexOfChild(inputCard), ml);
        if (!Overlay.reducedMotion(svc)) {
            menuCard.setAlpha(0f);
            menuCard.setTranslationY(px(16));
            menuCard.animate().alpha(1f).translationY(0).setDuration(240).setInterpolator(new Overlay.Spring(0.8f)).start();
        }
    }

    /** Photos / Camera: the picker is a normal screen, so the panel steps aside and comes back with the images. */
    private void pickMedia(boolean camera) {
        if (atts.size() >= Attach.MAX) { toastInPanel("That's the most you can attach at once."); return; }
        draft = input.getText().toString();
        removePanel(false);
        if (glow != null) glow.setVisibility(View.INVISIBLE);
        MediaActivity.pick(svc, camera, Attach.MAX - atts.size(), images -> main.post(() -> {
            buildPanel();
            input.setText(draft);
            input.setSelection(input.length());
            if (glow != null) glow.setVisibility(View.VISIBLE);
            for (Bitmap b : images) if (atts.size() < Attach.MAX) atts.add(new Attach("photo", b));
            renderConvo();
            renderChips();
            renderAttach(!images.isEmpty());
            syncSend();
            if (!images.isEmpty()) focusInput();
        }));
    }

    // ------------------------------------------------------------------ draw over the screen: circle without tapping first

    private DrawLayer drawLayer;

    /**
     * The empty area around the panel. A tap minimizes (never closes — stray touches happen); a drag draws a glowing
     * stroke and, on release, freezes the screen with that stroke's area already selected — like Circle to Search.
     */
    private final class DrawLayer extends View {
        private final android.graphics.Path path = new android.graphics.Path();
        private final Paint glowP = new Paint(Paint.ANTI_ALIAS_FLAG), strokeP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float sx, sy, lx, ly, minX, minY, maxX, maxY;
        private boolean drawing, down;

        DrawLayer(Context c) {
            super(c);
            glowP.setStyle(Paint.Style.STROKE);
            glowP.setStrokeCap(Paint.Cap.ROUND);
            glowP.setStrokeJoin(Paint.Join.ROUND);
            glowP.setStrokeWidth(px(16));
            glowP.setColor(0x55FFFFFF);
            strokeP.setStyle(Paint.Style.STROKE);
            strokeP.setStrokeCap(Paint.Cap.ROUND);
            strokeP.setStrokeJoin(Paint.Join.ROUND);
            strokeP.setStrokeWidth(px(5));
            setContentDescription("Screen. Draw around something to ask about it, or tap to minimize.");
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            strokeP.setShader(new LinearGradient(0, 0, w, h, new int[]{0xFF7CF2A4, Color.WHITE, 0xFF4FD1C5, Color.WHITE, 0xFF9BE15D}, null, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas c) {
            if (drawing) { c.drawPath(path, glowP); c.drawPath(path, strokeP); }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down = true; drawing = false;
                    sx = lx = x; sy = ly = y;
                    path.reset();
                    path.moveTo(x, y);
                    minX = maxX = x; minY = maxY = y;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!down) return true;
                    if (!drawing && Math.hypot(x - sx, y - sy) > px(14)) {
                        drawing = !thinking;
                        if (drawing) { hideKeyboard(); if (menuOpen) toggleMenu(); }
                    }
                    if (drawing) {
                        path.quadTo(lx, ly, (x + lx) / 2, (y + ly) / 2);
                        minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                        minY = Math.min(minY, y); maxY = Math.max(maxY, y);
                        invalidate();
                    }
                    lx = x; ly = y;
                    return true;
                case MotionEvent.ACTION_UP:
                    down = false;
                    if (drawing) {
                        drawing = false;
                        invalidate();
                        int[] loc = new int[2];
                        getLocationOnScreen(loc);
                        float pad = px(10);
                        RectF r = new RectF(minX - pad + loc[0], minY - pad + loc[1], maxX + pad + loc[0], maxY + pad + loc[1]);
                        performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                        snap(r);
                    } else {
                        if (menuOpen) toggleMenu();
                        else minimize();                     // a stray tap: tuck away, don't close
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    down = false; drawing = false; invalidate();
                    return true;
            }
            return false;
        }
    }

    // ================================================================== conversation

    private void onVoice(String text) {
        if (text == null || input == null) return;
        if (panel == null) restore();
        input.setText(text);
        input.setSelection(input.length());
        send();
    }

    private void send() {
        if (thinking) return;
        String q = input.getText().toString().trim();
        if (q.isEmpty() && atts.isEmpty()) return;
        boolean anyCrop = false, anyScreen = false;
        for (Attach a : atts) { if (a.kind.equals("crop")) anyCrop = true; if (a.kind.equals("screen")) anyScreen = true; }
        if (q.isEmpty()) q = anyCrop ? "What's this?" : anyScreen ? "What's on my screen? Explain it briefly." : atts.size() > 1 ? "What's in these images?" : "What's in this image?";
        if (selector != null) closeSelector();
        if (menuOpen) toggleMenu();
        if (!prefs.brainReady()) { toastInPanel("The assistant needs a cloud brain. Choose one in Orca → Brain."); return; }
        if (!Net.online(svc)) { renderNet(); toastInPanel("No internet connection. Check Wi-Fi or mobile data."); return; }
        final String question = q;
        final java.util.List<Attach> sent = new java.util.ArrayList<>(atts);
        atts.clear();
        input.setText("");
        renderAttach(false);
        hideKeyboard();
        try {
            JSONArray content = new JSONArray();
            for (Attach a : sent) a.blocks(svc, content);
            content.put(new JSONObject().put("type", "text").put("text", question));
            messages.put(new JSONObject().put("role", "user").put("content", content));
            saveTurn("user", question, sent);
        } catch (Exception ignored) { }
        thinking = true;
        lastAnswer = "";
        renderChips();
        renderConvo();
        syncSend();
        worker = new Thread(this::callBrain, "orca-assistant");
        worker.start();
    }

    private void stop() {
        if (worker != null) worker.interrupt();
        thinking = false;
        if (messages.length() > 0) {
            JSONObject last = messages.optJSONObject(messages.length() - 1);
            if (last != null && "user".equals(last.optString("role"))) messages.remove(messages.length() - 1);
        }
        renderChips();
        renderConvo();
        syncSend();
    }

    private void callBrain() {
        String answer = null, task = null, error = null, schedId = null;
        boolean offline = false;
        try {
            String[] r = ask(svc, prefs, history(messages));
            answer = r[0];
            task = r[1];
            schedId = r[2];
        } catch (InterruptedException e) {
            return;
        } catch (Exception e) {
            offline = e instanceof Net.Offline || Net.isNetworkError(e) && !Net.online(svc);
            error = offline ? "No internet connection. Your question is back in the box — send it again when you're online."
                    : e.getMessage() == null ? "Something went wrong." : e.getMessage();
        }
        if (Thread.currentThread().isInterrupted()) return;
        final String a = answer, t = task, err = error, sc = schedId;
        final boolean off = offline;
        main.post(() -> {
            thinking = false;
            if (err != null) {
                lastAnswer = "";
                String asked = "";
                if (messages.length() > 0) { asked = textOf(messages.optJSONObject(messages.length() - 1)); messages.remove(messages.length() - 1); }
                if (off && input != null && input.getText().length() == 0) { input.setText(asked); input.setSelection(input.length()); }
                errorText = err;
                renderNet();
            } else {
                lastAnswer = a;
                pendingTask = t;
                pendingSched = sc;
                try { messages.put(new JSONObject().put("role", "assistant").put("content", new JSONArray()
                        .put(new JSONObject().put("type", "text").put("text", a + (t != null ? "\n(Offered to do: " + t + ")" : ""))))); } catch (Exception ignored) { }
                saveTurn("reply", a, null);
                if (sc != null) saveTurn("scheduled", sc, null);
            }
            if (minimized) { unread = true; pulseBubble(); }
            renderChips();
            renderConvo();
            syncSend();
            if (panel != null) panel.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        });
    }

    private String errorText, pendingTask, pendingSched, status;

    /** One assistant turn: {answer, offered task or null, created schedule id or null}. Shared with the Sessions screen. */
    static String[] ask(Context ctx, Prefs prefs, JSONArray history) throws Exception {
        JSONArray tools = new JSONArray().put(new JSONObject().put("name", "do_task")
                .put("description", "Offer to do something on the phone for the user (Orca operates apps). Use when the user asks you to perform an action now.")
                .put("input_schema", new JSONObject().put("type", "object").put("properties", new JSONObject()
                        .put("goal", new JSONObject().put("type", "string").put("description", "the task, e.g. \"Open YouTube and search lo-fi music\"")))
                        .put("required", new JSONArray().put("goal"))));
        tools.put(new JSONObject().put("name", "schedule_task")
                .put("description", "Schedule a phone task for later or on repeat (created immediately; the user can pause it). Use for \"every …\", \"in 30 minutes …\", \"tomorrow at …\", \"remind me …\".")
                .put("input_schema", new JSONObject().put("type", "object").put("properties", new JSONObject()
                        .put("goal", new JSONObject().put("type", "string").put("description", "the task to run then, as a complete instruction"))
                        .put("when", new JSONObject().put("type", "string").put("description", "e.g. \"daily at 8am\", \"weekdays at 9:00\", \"mon,wed at 18:30\", \"every 2h\", \"in 30m\", \"tomorrow at 9am\""))
                        .put("quiet", new JSONObject().put("type", "boolean").put("description", "only notify if something new (checks/monitoring)")))
                        .put("required", new JSONArray().put("goal").put("when"))));
        JSONObject res = prefs.client().send(SYSTEM + memory(prefs), tools, history);
        JSONArray blocks = res.optJSONArray("content");
        StringBuilder sb = new StringBuilder();
        String task = null, sched = null, schedErr = null;
        if (blocks != null) for (int i = 0; i < blocks.length(); i++) {
            JSONObject b = blocks.getJSONObject(i);
            if ("text".equals(b.optString("type"))) sb.append(b.optString("text"));
            if ("tool_use".equals(b.optString("type")) && "do_task".equals(b.optString("name"))) task = b.optJSONObject("input").optString("goal");
            if ("tool_use".equals(b.optString("type")) && "schedule_task".equals(b.optString("name"))) {
                String r = Schedules.tool(ctx, new JSONObject(b.optJSONObject("input").toString()).put("action", "create"));
                Matcher m = java.util.regex.Pattern.compile("^Scheduled \\(id ([a-z0-9]+)\\)").matcher(r);
                if (m.find()) sched = m.group(1);
                else schedErr = r.replaceFirst("^error: ", "");
            }
        }
        String answer = sb.toString().trim();
        if (answer.isEmpty() && sched != null) {
            JSONObject s = Schedules.get(ctx, sched);
            answer = s == null ? "Scheduled." : "Done — I'll do that " + Schedules.describe(ctx, s).toLowerCase(java.util.Locale.ROOT).replace("once · ", "") + ".";
        }
        if (schedErr != null) answer = (answer.isEmpty() ? "" : answer + "\n\n") + "I couldn't schedule that: " + schedErr;
        if (answer.isEmpty() && task != null) answer = "I can do that for you.";
        if (answer.isEmpty()) answer = "(no answer)";
        return new String[]{answer, task, sched};
    }

    /** The conversation without pictures, for saving with the session (keeps the screen text). */
    static JSONArray textOnly(JSONArray msgs) {
        try {
            JSONArray h = new JSONArray(msgs.toString());
            for (int i = 0; i < h.length(); i++) {
                JSONArray c = h.getJSONObject(i).optJSONArray("content");
                if (c == null) continue;
                for (int j = 0; j < c.length(); j++)
                    if ("image".equals(c.getJSONObject(j).optString("type"))) c.put(j, new JSONObject().put("type", "text").put("text", "[earlier screenshot]"));
            }
            return h;
        } catch (Exception e) { return new JSONArray(); }
    }

    private void setStatus(String s) { status = s; if (thinking) renderConvo(); }

    /** History for the brain: every turn's text, but only the newest screenshot (saves tokens). */
    static JSONArray history(JSONArray msgs) throws Exception {
        JSONArray h = new JSONArray(msgs.toString());
        int lastImg = -1;
        for (int i = 0; i < h.length(); i++) {
            JSONArray c = h.getJSONObject(i).optJSONArray("content");
            if (c != null) for (int j = 0; j < c.length(); j++) if ("image".equals(c.getJSONObject(j).optString("type"))) lastImg = i;
        }
        for (int i = 0; i < h.length(); i++) {
            if (i == lastImg) continue;
            JSONArray c = h.getJSONObject(i).optJSONArray("content");
            if (c == null) continue;
            for (int j = 0; j < c.length(); j++)
                if ("image".equals(c.getJSONObject(j).optString("type"))) c.put(j, new JSONObject().put("type", "text").put("text", "[earlier screenshot]"));
        }
        return h;
    }

    private static String memory(Prefs prefs) {
        String ins = prefs.instructions(), notes = prefs.notes();
        StringBuilder sb = new StringBuilder();
        if (!ins.trim().isEmpty()) sb.append("\nUser's standing instructions: ").append(ins.trim());
        if (!notes.trim().isEmpty()) sb.append("\nFacts about the user: ").append(notes.trim());
        return sb.toString();
    }

    private void renderConvo() {
        if (convo == null) return;
        convo.removeAllViews();
        boolean any = messages.length() > 0 || thinking || errorText != null;
        answerCard.setVisibility(any && selector == null ? View.VISIBLE : View.GONE);
        if (!any) return;
        // header: Orca mark + close
        LinearLayout head = new LinearLayout(svc);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(svc);
        mark.setImageResource(R.drawable.orca_mark);
        head.addView(mark, new LinearLayout.LayoutParams(px(20), px(20)));
        TextView ht = Ui.text(svc, "Orca", 13, Ui.MUTED, Ui.W700);
        ht.setPadding(px(8), 0, 0, 0);
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView close = iconBtn(R.drawable.ic_x, "Close assistant", Ui.MUTED, 0);
        close.setOnClickListener(v -> dismiss());
        head.addView(close, new LinearLayout.LayoutParams(px(36), px(36)));
        convo.addView(head);

        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            boolean user = "user".equals(m.optString("role"));
            String txt = textOf(m);
            boolean hadShot = user && hasImageOrScreen(m);
            if (user) {
                TextView u = Ui.text(svc, (hadShot ? "📱  " : "") + txt, 13.5f, Ui.MUTED, Ui.W600);
                u.setPadding(0, px(i == 0 ? 2 : 14), 0, px(6));
                convo.addView(u);
            } else {
                final String shown = txt.replaceAll("\\n\\(Offered to do: .*\\)$", "");
                convo.addView(Rich.view(svc, shown, 15.5f, Ui.TEXT), new LinearLayout.LayoutParams(-1, -2));
                boolean newest = i == messages.length() - 1 && !thinking && !lastAnswer.isEmpty();
                if (!newest) {                       // the newest answer has the full action row instead
                    LinearLayout cr = new LinearLayout(svc);
                    cr.setPadding(0, px(2), 0, 0);
                    cr.addView(Rich.copyChip(svc, () -> shown, null));
                    convo.addView(cr);
                }
            }
        }
        if (thinking) {
            LinearLayout w = new LinearLayout(svc);
            w.setGravity(Gravity.CENTER_VERTICAL);
            w.setPadding(0, px(6), 0, px(4));
            w.addView(Motion.typingDots(svc));
            TextView t = Ui.text(svc, status != null ? "  " + status : "  Just a sec…", 13.5f, Ui.MUTED, Ui.W600);
            w.addView(t);
            convo.addView(w);
        } else if (errorText != null) {
            TextView e = Ui.text(svc, errorText, 14, Ui.DANGER, Ui.W600);
            e.setPadding(0, px(8), 0, px(4));
            convo.addView(e);
            errorText = null;
        } else if (!lastAnswer.isEmpty()) {
            if (pendingSched != null && Schedules.get(svc, pendingSched) != null) {
                View sc = ScheduleActivity.scheduledCard(svc, pendingSched, () -> renderConvo(), () -> minimize());
                LinearLayout.LayoutParams scl = new LinearLayout.LayoutParams(-1, -2);
                scl.topMargin = px(12);
                convo.addView(sc, scl);
            }
            if (pendingTask != null) {
                LinearLayout card = new LinearLayout(svc);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(round(Ui.MINT_SOFT, 16, 0));
                card.setPadding(px(14), px(12), px(14), px(12));
                TextView tt = Ui.text(svc, "Orca can do this for you", 12.5f, Ui.MINT, Ui.W700);
                card.addView(tt);
                TextView g = Ui.text(svc, pendingTask, 15, Ui.TEXT, Ui.W700);
                g.setPadding(0, px(4), 0, px(10));
                card.addView(g);
                TextView doIt = Ui.primary(svc, "Do it for me");
                final String goal = pendingTask;
                doIt.setOnClickListener(v -> doTask(goal));
                card.addView(doIt, new LinearLayout.LayoutParams(-1, px(48)));
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
                cl.topMargin = px(12);
                convo.addView(card, cl);
            }
            convo.addView(actions());
        }
        answerScroll.post(() -> answerScroll.fullScroll(View.FOCUS_DOWN));
        status = null;
    }

    private View actions() {
        LinearLayout r = new LinearLayout(svc);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, px(10), 0, 0);
        ImageView copy = iconBtn(R.drawable.ic_copy, "Copy", Ui.MUTED, 0);
        copy.setOnClickListener(v -> {
            ((ClipboardManager) svc.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Orca", lastAnswer));
            toastInPanel("Copied");
        });
        ImageView share = iconBtn(R.drawable.ic_share, "Share", Ui.MUTED, 0);
        share.setOnClickListener(v -> {
            Intent i = Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, lastAnswer), "Share")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            minimize();
            svc.startActivity(i);
        });
        ImageView speak = iconBtn(R.drawable.ic_volume, "Read aloud", Ui.MUTED, 0);
        speak.setOnClickListener(v -> svc.speakNow(Rich.plain(lastAnswer)));
        ImageView open = iconBtn(R.drawable.ic_arrow_right, "Open in Orca", Ui.MUTED, 0);
        open.setOnClickListener(v -> {
            if (session == null) return;
            String id = session.optString("id");
            dismissKeepNothing();
            svc.startActivity(new Intent(svc, SessionActivity.class).putExtra("id", id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        });
        for (ImageView b : new ImageView[]{copy, share, speak}) r.addView(b, new LinearLayout.LayoutParams(px(40), px(40)));
        View sp = new View(svc);
        r.addView(sp, new LinearLayout.LayoutParams(0, 1, 1));
        r.addView(open, new LinearLayout.LayoutParams(px(40), px(40)));
        return r;
    }

    private void dismissKeepNothing() { dismiss(); }

    private void doTask(String goal) {
        if (AgentService.running) { toastInPanel("Orca is already busy with a task."); return; }
        pendingTask = null;
        renderConvo();
        minimize();
        svc.send(null, goal, "assistant", null);
    }

    private static String textOf(JSONObject m) {
        Object c = m.opt("content");
        if (c instanceof String) return (String) c;
        JSONArray a = m.optJSONArray("content");
        if (a == null) return "";
        String last = "";
        for (int i = 0; i < a.length(); i++) {
            JSONObject b = a.optJSONObject(i);
            if (b != null && "text".equals(b.optString("type")) && !b.optString("text").startsWith("The user's screen (")
                    && !b.optString("text").startsWith("The user circled")
                    && !b.optString("text").equals("[earlier screenshot]")) last = b.optString("text");
        }
        return last;
    }

    private static boolean hasImageOrScreen(JSONObject m) {
        JSONArray a = m.optJSONArray("content");
        if (a == null) return false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject b = a.optJSONObject(i);
            if (b != null && ("image".equals(b.optString("type")) || b.optString("text").startsWith("The user's screen (") || b.optString("text").startsWith("The user circled"))) return true;
        }
        return false;
    }

    private void saveTurn(String kind, String text, java.util.List<Attach> media) {
        try {
            if (session == null) {
                session = SessionStore.create(svc, text.length() > 80 ? text.substring(0, 79) + "…" : text, "assistant", prefs.brainLabel());
                session.put("kind", "chat").put("status", "idle");
                if (media != null) for (Attach a : media) if (!a.pkg.isEmpty()) { session.put("app", a.pkg); break; }
            }
            if (media != null && prefs.saveShots()) for (Attach a : media) {
                String name = SessionStore.saveShot(svc, session, a.bitmap);
                SessionStore.step(svc, session, "shot", a.kind.equals("photo") ? "Photo" : a.kind.equals("crop") ? "Selection" : "Your screen", name);
            }
            session.put("chat", textOnly(messages)).put("status", "idle");
            SessionStore.step(svc, session, kind, text, null);
            SessionStore.save(svc, session);
        } catch (Exception ignored) { }
    }

    // ================================================================== bubble (minimized)

    private void showBubble() {
        if (bubble != null) return;
        FrameLayout b = new FrameLayout(svc);
        b.setBackground(round(0xFFFFFFFF, 28, 0xFFCDEED6));
        b.setElevation(px(10));
        ImageView mark = new ImageView(svc);
        mark.setImageResource(R.drawable.orca_mark);
        b.addView(mark, new FrameLayout.LayoutParams(px(32), px(32), Gravity.CENTER));
        View badge = new View(svc);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Ui.SUCCESS);
        bg.setStroke(px(2), Color.WHITE);
        badge.setBackground(bg);
        badge.setTag("badge");
        badge.setVisibility(unread ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(px(14), px(14), Gravity.TOP | Gravity.END);
        bl.setMargins(0, px(4), px(4), 0);
        b.addView(badge, bl);
        b.setContentDescription("Orca assistant. Tap to open, drag to the × to close");
        bubbleLp = new WindowManager.LayoutParams(px(56), px(56), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        bubbleLp.gravity = Gravity.TOP | Gravity.START;
        int[] xy = savedSpot();
        bubbleLp.x = xy[0];
        bubbleLp.y = xy[1];
        final float[] down = new float[4];
        final boolean[] dragged = {false};
        b.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getRawX(); down[1] = e.getRawY(); down[2] = bubbleLp.x; down[3] = bubbleLp.y; dragged[0] = false;
                    v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - down[0], dy = e.getRawY() - down[1];
                    if (!dragged[0] && Math.abs(dx) + Math.abs(dy) > px(8)) { dragged[0] = true; showTrash(); }
                    if (dragged[0]) {
                        boolean near = trashNear(e.getRawX(), e.getRawY());
                        int tx = (int) (down[2] + dx), ty = (int) (down[3] + dy);
                        if (near) {                              // magnet: ease onto the ×
                            int[] tc = trashCenter();
                            tx = (int) (tx + (tc[0] - px(28) - tx) * 0.75f);
                            ty = (int) (ty + (tc[1] - px(28) - ty) * 0.75f);
                        }
                        if (tx != bubbleLp.x || ty != bubbleLp.y) {
                            bubbleLp.x = tx;
                            bubbleLp.y = ty;
                            try { wm.updateViewLayout(v, bubbleLp); } catch (Exception ignored) { }
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    v.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(new Overlay.Spring(0.55f)).start();
                    if (dragged[0]) {
                        boolean drop = trashNear(e.getRawX(), e.getRawY());
                        hideTrash();
                        if (drop) {
                            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                            v.animate().scaleX(0f).scaleY(0f).alpha(0f).setDuration(200).withEndAction(this::dismiss).start();
                        } else snapBubble(v);
                    } else restore();
                    return true;
            }
            return false;
        });
        prepareTrash();                               // added first → always underneath the bubble (no re-adding mid-drag)
        try { wm.addView(b, bubbleLp); } catch (Exception e) { return; }
        bubble = b;
        b.setScaleX(0.3f); b.setScaleY(0.3f); b.setAlpha(0f);
        b.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(360).setInterpolator(new Overlay.Spring(0.6f)).start();
        if (thinking) pulseBubble();
    }

    // ------------------------------------------------------------------ drag-to-close target (picture-in-picture style)

    private FrameLayout trash;
    private View trashCircle;
    private boolean trashHot;

    /** The bottom × target, created hidden with the bubble (so the bubble is always above it). */
    private void prepareTrash() {
        if (trash != null) return;
        FrameLayout t = new FrameLayout(svc);
        GradientDrawable scrim = new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0x66000000, 0x00000000});
        t.setBackground(scrim);
        FrameLayout circle = new FrameLayout(svc);
        GradientDrawable cg = new GradientDrawable();
        cg.setShape(GradientDrawable.OVAL);
        cg.setColor(0xE6111114);
        cg.setStroke(px(2), 0x66FFFFFF);
        circle.setBackground(cg);
        ImageView x = new ImageView(svc);
        x.setImageResource(R.drawable.ic_x);
        x.setColorFilter(Color.WHITE);
        circle.addView(x, new FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER));
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(px(64), px(64), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        cl.bottomMargin = px(56);
        t.addView(circle, cl);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, px(220),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM;
        t.setAlpha(0f);
        try { wm.addView(t, lp); } catch (Exception e) { return; }
        trash = t;
        trashCircle = circle;
    }

    private boolean trashShown;

    private void showTrash() {
        if (trash == null) prepareTrash();
        if (trash == null || trashShown) return;
        trashShown = true;
        trashHot = false;
        trash.animate().cancel();
        trash.animate().alpha(1f).setDuration(160).start();
        trashCircle.setScaleX(1f); trashCircle.setScaleY(1f);
        trashCircle.setTranslationY(px(40));
        trashCircle.animate().translationY(0).setDuration(260).setInterpolator(new Overlay.Spring(0.7f)).start();
    }

    private int[] trashCenter() {
        int w = svc.getResources().getDisplayMetrics().widthPixels;
        int h = Build.VERSION.SDK_INT >= 30 ? wm.getCurrentWindowMetrics().getBounds().height() : svc.getResources().getDisplayMetrics().heightPixels;
        return new int[]{w / 2, h - px(56) - px(32)};
    }

    private boolean trashNear(float rawX, float rawY) {
        if (trash == null || !trashShown) return false;
        int[] c = trashCenter();
        boolean near = Math.hypot(rawX - c[0], rawY - c[1]) < px(90);
        if (near != trashHot && trashCircle != null) {
            trashHot = near;
            trashCircle.animate().scaleX(near ? 1.25f : 1f).scaleY(near ? 1.25f : 1f).setDuration(200).setInterpolator(new Overlay.Spring(0.6f)).start();
            if (near) trashCircle.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        return near;
    }

    private void hideTrash() {
        trashShown = false;
        if (trash == null) return;
        trash.animate().cancel();
        trash.animate().alpha(0f).setDuration(160).start();
    }

    private void removeTrash() {
        View t = trash;
        trash = null;
        trashCircle = null;
        trashShown = false;
        if (t != null) { try { wm.removeView(t); } catch (Exception ignored) { } }
    }

    /** Six spots like Gemini's bubble: left/right × upper/middle/lower. */
    private int[] spot(int i) {
        int w = svc.getResources().getDisplayMetrics().widthPixels, h = svc.getResources().getDisplayMetrics().heightPixels;
        int x = (i % 2 == 0) ? px(10) : w - px(66);
        float[] ys = {0.22f, 0.5f, 0.74f};
        int y = (int) (h * ys[i / 2]) - px(28);
        return new int[]{x, y};
    }

    /** Where the bubble was left last time: side + height (defaults to the right edge, upper third). */
    private int[] savedSpot() {
        int w = svc.getResources().getDisplayMetrics().widthPixels, h = svc.getResources().getDisplayMetrics().heightPixels;
        boolean left = prefs.b("assist_bubble_left", false);
        float fy = prefs.raw().getFloat("assist_bubble_y", 0.3f);
        return new int[]{left ? px(10) : w - px(66), clampY((int) (h * fy))};
    }

    private int clampY(int y) {
        int h = svc.getResources().getDisplayMetrics().heightPixels;
        return Math.max(px(56), Math.min(h - px(56) - px(120), y));
    }

    /** Let go → glide to the nearest side at the same height (chat-bubble style). */
    private void snapBubble(View v) {
        int w = svc.getResources().getDisplayMetrics().widthPixels, h = svc.getResources().getDisplayMetrics().heightPixels;
        boolean left = bubbleLp.x + px(28) < w / 2;
        int tx = left ? px(10) : w - px(66), ty = clampY(bubbleLp.y);
        prefs.putB("assist_bubble_left", left);
        prefs.raw().edit().putFloat("assist_bubble_y", ty / (float) h).apply();
        int fx = bubbleLp.x, fy = bubbleLp.y;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(360);
        a.setInterpolator(new Overlay.Spring(0.75f));
        a.addUpdateListener(an -> {
            if (bubble != v) { an.cancel(); return; }
            float f = (float) an.getAnimatedValue();
            bubbleLp.x = (int) (fx + (tx - fx) * f);
            bubbleLp.y = (int) (fy + (ty - fy) * f);
            try { wm.updateViewLayout(v, bubbleLp); } catch (Exception ignored) { }
        });
        a.start();
    }

    private void pulseBubble() {
        View b = bubble;
        if (b == null) return;
        View badge = b.findViewWithTag("badge");
        if (badge != null) badge.setVisibility(unread ? View.VISIBLE : View.GONE);
        if (thinking) Motion.breathe(b);
        else { b.animate().cancel(); b.setAlpha(1f); b.setScaleX(1.12f); b.setScaleY(1.12f); b.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(new Overlay.Spring(0.5f)).start(); }
        b.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
    }

    private void removeBubble() {
        removeTrash();
        View b = bubble;
        bubble = null;
        if (b == null) return;
        b.animate().scaleX(0.4f).scaleY(0.4f).alpha(0f).setDuration(160).withEndAction(() -> { try { wm.removeView(b); } catch (Exception ignored) { } }).start();
    }

    // ================================================================== glow + flash

    private void showGlow() {
        if (Overlay.reducedMotion(svc)) return;
        if (glow == null) {
            glow = new GlowView(svc);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            try { wm.addView(glow, lp); } catch (Exception e) { glow = null; return; }
        }
        glow.play(false);
    }

    private void flash() { if (glow != null) glow.play(true); }

    /** Soft mint/lime glow sweeping around the screen edge when the assistant opens; a white flash on snap. */
    final class GlowView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float t, a;
        private boolean flashMode;
        private ValueAnimator anim;
        GlowView(Context c) { super(c); p.setStyle(Paint.Style.STROKE); }
        void play(boolean flash) {
            flashMode = flash;
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(flash ? 450 : 1500);
            anim.addUpdateListener(v -> {
                float f = (float) v.getAnimatedValue();
                t = f;
                a = flash ? (1f - f) : (f < 0.2f ? f / 0.2f : f > 0.65f ? (1f - f) / 0.35f : 1f);
                invalidate();
            });
            anim.start();
        }
        @Override protected void onDraw(Canvas c) {
            if (a <= 0.01f) return;
            float w = getWidth(), h = getHeight();
            if (flashMode) {
                p.setStyle(Paint.Style.FILL);
                p.setShader(null);
                p.setColor(Color.argb((int) (90 * a), 255, 255, 255));
                c.drawRect(0, 0, w, h, p);
                p.setStyle(Paint.Style.STROKE);
                return;
            }
            float sw = px(10);
            p.setStrokeWidth(sw);
            float shift = t * w * 2;
            p.setShader(new LinearGradient(-w + shift, 0, shift, h, new int[]{0x003FD98A, 0xFF3FD98A, 0xFFD6F28F, 0xFF7FE0C0, 0x003FD98A},
                    null, Shader.TileMode.MIRROR));
            p.setAlpha((int) (200 * a));
            p.setMaskFilter(new android.graphics.BlurMaskFilter(px(8), android.graphics.BlurMaskFilter.Blur.NORMAL));
            float r = px(34);
            c.drawRoundRect(new RectF(sw / 2, sw / 2, w - sw / 2, h - sw / 2), r, r, p);
        }
    }

    // ================================================================== small UI helpers

    private TextView pill(String label, int icon) {
        TextView t = Ui.text(svc, label, 13, Ui.TEXT, Ui.W700);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setBackground(round(0xF2FFFFFF, 99, 0xFFCDEED6));
        t.setElevation(px(6));
        t.setPadding(px(12), 0, px(14), 0);
        if (icon != 0) {
            android.graphics.drawable.Drawable d = svc.getDrawable(icon).mutate();
            d.setTint(Ui.TEXT);
            d.setBounds(0, 0, px(16), px(16));
            t.setCompoundDrawablesRelative(d, null, null, null);
            t.setCompoundDrawablePadding(px(6));
        }
        return Motion.press(t);
    }

    private ImageView iconBtn(int icon, String desc, int tint, int bg) {
        ImageView v = new ImageView(svc);
        v.setImageResource(icon);
        v.setScaleType(ImageView.ScaleType.CENTER);
        if (tint != 0) v.setColorFilter(tint);
        v.setBackgroundResource(bg != 0 ? bg : R.drawable.bg_ripple_round);
        v.setContentDescription(desc);
        return Motion.press(v);
    }

    private GradientDrawable round(int color, int rDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(px(rDp));
        if (stroke != 0) g.setStroke(Math.max(1, px(1)), stroke);
        return g;
    }

    private void toastInPanel(String msg) {
        if (panel == null || stack == null) { android.widget.Toast.makeText(svc, msg, android.widget.Toast.LENGTH_SHORT).show(); return; }
        TextView t = Ui.text(svc, msg, 13.5f, Color.WHITE, Ui.W600);
        t.setBackground(round(0xF21B1A26, 14, 0));
        t.setPadding(px(14), px(10), px(14), px(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = px(8);
        stack.addView(t, 0, lp);
        t.setAlpha(0f);
        t.animate().alpha(1f).setDuration(150).start();
        main.postDelayed(() -> t.animate().alpha(0f).setDuration(200).withEndAction(() -> { if (t.getParent() != null) ((LinearLayout) t.getParent()).removeView(t); }).start(), 2400);
    }

    private static String clip(String s, int n) { return s.length() > n ? s.substring(0, n) + "\n…" : s; }

    static String b64(Bitmap bm) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bm.compress(Bitmap.CompressFormat.JPEG, 70, bos);
        return Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
    }
}
