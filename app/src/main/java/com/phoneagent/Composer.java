package com.phoneagent;

import android.app.Activity;
import android.content.Intent;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;

/**
 * The goal box (mock ".composer"): a white card with a mint edge. Text on top; underneath the model pill,
 * the mic and a black send button. Lives in the thumb zone. Never loses what you typed.
 */
public class Composer extends LinearLayout {
    public static final int VOICE_REQUEST = 77;

    /** Return true when the message was accepted; the text is kept otherwise (never lose input). */
    public interface OnSend { boolean send(String text); }
    /** Like OnSend, with the photos attached through +. Text may be empty when there are photos. */
    public interface OnSendMedia { boolean send(String text, java.util.List<Attach> media); }

    private final Activity activity;
    private final EditText input;
    private final ImageView send, mic;
    private final LinearLayout model;
    private final TextView modelName;
    private OnSend onSend;
    private OnSendMedia onSendMedia;
    private final java.util.List<Attach> media = new java.util.ArrayList<>();
    private final LinearLayout tray;
    private final ImageView plus;
    private boolean busy, blocked;

    public Composer(Activity a, String hint) { this(a, hint, null); }

    /** modelLabel null = no model pill (e.g. follow-ups inside a session). */
    public Composer(Activity a, String hint, String modelLabel) {
        super(a);
        activity = a;
        setOrientation(VERTICAL);
        setBackgroundResource(R.drawable.bg_composer);
        setPadding(Ui.dp(a, 14), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10));
        setElevation(Ui.dp(a, 10));
        if (android.os.Build.VERSION.SDK_INT >= 28) { setOutlineAmbientShadowColor(0x1F000000); setOutlineSpotShadowColor(0x40000000); }

        tray = new LinearLayout(a);
        tray.setVisibility(GONE);
        addView(tray, new LayoutParams(-1, -2));

        input = new EditText(a);
        input.setHint(hint);
        input.setHintTextColor(Ui.MUTED);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(16);
        input.setTypeface(Ui.font(a, Ui.W400));
        input.setBackground(null);
        input.setMinHeight(Ui.dp(a, 26));
        input.setMaxLines(4);
        input.setPadding(Ui.dp(a, 2), Ui.dp(a, 4), Ui.dp(a, 2), Ui.dp(a, 2));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        addView(input, new LayoutParams(-1, -2));

        LinearLayout row = Ui.row(a);
        row.setPadding(0, Ui.dp(a, 6), 0, 0);

        plus = new ImageView(a);
        plus.setImageResource(R.drawable.ic_plus);
        plus.setColorFilter(Ui.TEXT);
        plus.setScaleType(ImageView.ScaleType.CENTER);
        plus.setBackgroundResource(R.drawable.bg_ripple_round);
        plus.setContentDescription("Add photos");
        plus.setOnClickListener(v -> addMenu());
        Motion.press(plus);
        LayoutParams pl = new LayoutParams(Ui.dp(a, 38), Ui.dp(a, 38));
        pl.setMarginEnd(Ui.dp(a, 4));
        row.addView(plus, pl);
        plus.setVisibility(GONE);

        model = Ui.row(a);
        model.setBackgroundResource(R.drawable.bg_model_pill);
        model.setPadding(Ui.dp(a, 7), 0, Ui.dp(a, 10), 0);
        model.addView(Ui.mintIcon(a, R.drawable.ic_spark, 20, 13));
        modelName = Ui.oneLine(Ui.text(a, modelLabel == null ? "" : modelLabel, 13, Ui.TEXT, Ui.W700));
        modelName.setMaxWidth(Ui.dp(a, 150));
        modelName.setPadding(Ui.dp(a, 6), 0, Ui.dp(a, 4), 0);
        model.addView(modelName);
        ImageView dn = new ImageView(a);
        dn.setImageResource(R.drawable.ic_chevron_down);
        model.addView(dn, new LayoutParams(Ui.dp(a, 14), Ui.dp(a, 14)));
        model.setContentDescription("Model: " + modelLabel + ". Change");
        Motion.press(model);
        LayoutParams ml = new LayoutParams(-2, Ui.dp(a, 34));
        row.addView(model, ml);
        model.setVisibility(modelLabel == null ? GONE : VISIBLE);
        row.addView(Ui.grow(a));

        mic = new ImageView(a);
        mic.setImageResource(R.drawable.ic_mic);
        mic.setColorFilter(Ui.MUTED);
        mic.setScaleType(ImageView.ScaleType.CENTER);
        mic.setBackgroundResource(R.drawable.bg_ripple_round);
        mic.setContentDescription("Speak a goal");
        mic.setOnClickListener(v -> listen());
        Motion.press(mic);
        row.addView(mic, new LayoutParams(Ui.dp(a, 44), Ui.dp(a, 44)));

        send = new ImageView(a);
        send.setImageResource(R.drawable.ic_send);
        send.setScaleType(ImageView.ScaleType.CENTER);
        send.setBackgroundResource(R.drawable.bg_send);
        send.setContentDescription("Start run");
        send.setEnabled(false);
        send.setOnClickListener(v -> submit());
        LayoutParams sp = new LayoutParams(Ui.dp(a, 44), Ui.dp(a, 44));
        sp.setMarginStart(Ui.dp(a, 2));
        row.addView(send, sp);
        addView(row, new LayoutParams(-1, -2));

        input.setOnFocusChangeListener((v, f) -> setBackgroundResource(f ? R.drawable.bg_composer_focus : R.drawable.bg_composer));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a1, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a1, int b, int c) { }
            @Override public void afterTextChanged(Editable e) { syncSend(true); }
        });
    }

    private void syncSend(boolean haptic) {
        boolean can = !blocked && (input.getText().toString().trim().length() > 0 || (!media.isEmpty() && onSendMedia != null));
        if (can == send.isEnabled()) return;
        send.setEnabled(can);
        if (can) {
            send.setScaleX(0.86f);
            send.setScaleY(0.86f);
            send.animate().scaleX(1f).scaleY(1f).setDuration(360).setInterpolator(new Overlay.Spring(0.55f)).start();
            if (haptic) send.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    public void setOnSend(OnSend s) { onSend = s; }
    public void setOnSendMedia(OnSendMedia s) { onSendMedia = s; plus.setVisibility(s == null ? GONE : VISIBLE); }

    // ------------------------------------------------------------------ + : photos / camera

    private void addMenu() {
        if (media.size() >= Attach.MAX) { Toast.makeText(activity, "That's the most you can attach at once", Toast.LENGTH_SHORT).show(); return; }
        android.widget.PopupMenu m = new android.widget.PopupMenu(activity, plus);
        m.getMenu().add(0, 1, 0, "Photos");
        m.getMenu().add(0, 2, 1, "Camera");
        m.setOnMenuItemClickListener(it -> {
            MediaActivity.pick(activity, it.getItemId() == 2, Attach.MAX - media.size(), images -> activity.runOnUiThread(() -> {
                for (android.graphics.Bitmap b : images) if (media.size() < Attach.MAX) media.add(new Attach("photo", b));
                renderTray(!images.isEmpty());
                syncSend(false);
                if (!images.isEmpty()) focus();
            }));
            return true;
        });
        m.show();
    }

    private void renderTray(boolean animateLast) {
        tray.removeAllViews();
        tray.setVisibility(media.isEmpty() ? GONE : VISIBLE);
        if (media.isEmpty()) return;
        tray.addView(Attach.tray(activity, media, animateLast, i -> { media.remove(i); renderTray(false); syncSend(false); }), new LayoutParams(-1, -2));
        LayoutParams tl = (LayoutParams) tray.getLayoutParams();
        tl.bottomMargin = Ui.dp(activity, 6);
        tray.setLayoutParams(tl);
    }
    public void setOnModel(View.OnClickListener l) { model.setOnClickListener(l); }
    public void setModelLabel(String s) { modelName.setText(s); model.setContentDescription("Model: " + s + ". Change"); }
    /** Blocked = provider unreachable: the box still takes text, but Start stays off. */
    public void setBlocked(boolean b) { blocked = b; syncSend(false); }
    public void setText(String t) { input.setText(t); input.setSelection(input.length()); }
    public void focus() {
        input.requestFocus();
        android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
        input.post(() -> { if (im != null) im.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT); });
    }

    /** A small spring "here I am" when another control hands focus to the composer. */
    public void pulse() {
        if (Overlay.reducedMotion(activity)) return;
        animate().cancel();
        setScaleX(1.02f);
        setScaleY(1.02f);
        animate().scaleX(1f).scaleY(1f).setDuration(520).setInterpolator(new Overlay.Spring(0.5f)).start();
    }

    private void submit() {
        String t = input.getText().toString().trim();
        if (busy) return;
        if (t.isEmpty() && (media.isEmpty() || onSendMedia == null)) return;
        if (onSendMedia == null && onSend == null) return;
        busy = true;
        send.setEnabled(false);
        Motion.pop(send);
        boolean ok = onSendMedia != null ? onSendMedia.send(t, new java.util.ArrayList<>(media)) : onSend.send(t);
        busy = false;
        if (ok) { input.setText(""); media.clear(); renderTray(false); syncSend(false); } else { syncSend(false); Motion.reject(this); }
    }

    public void listen() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Tell Orca what to do");
        try { activity.startActivityForResult(i, VOICE_REQUEST); }
        catch (Exception e) { Toast.makeText(activity, "Voice input isn't available on this phone", Toast.LENGTH_SHORT).show(); }
    }

    /** Call from Activity.onActivityResult. Puts the words in the box so you can check them before starting. */
    public boolean handleResult(int req, int res, Intent data) {
        if (req != VOICE_REQUEST || res != Activity.RESULT_OK || data == null) return false;
        ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (r != null && !r.isEmpty()) { setText(r.get(0)); focus(); }
        return true;
    }
}
