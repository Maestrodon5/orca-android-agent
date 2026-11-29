package com.phoneagent;

import android.app.Activity;
import android.app.Dialog;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** One session as a chat: the conversation + every step as a timeline, its screenshots, export, and follow-ups. */
public class SessionActivity extends Activity {
    private String id;
    private JSONObject session;
    private Prefs prefs;
    private LinearLayout header, body, bottom;
    private ScrollView scroll;
    private TextView titleView;
    private Composer composer;
    private int tab = 0;
    private int renderedSteps = -1;
    private String renderedStatus = "";
    private int animateFrom = Integer.MAX_VALUE;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refresher = this::reload;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.setup(this);
        prefs = new Prefs(this);
        id = getIntent().getStringExtra("id");

        LinearLayout root = Ui.col(this);
        root.setBackgroundColor(Color.TRANSPARENT);

        ImageView share = Ui.plainIcon(this, R.drawable.ic_share, "Export and share");
        share.setOnClickListener(v -> export());
        ImageView more = Ui.plainIcon(this, R.drawable.ic_more, "More");
        more.setOnClickListener(this::menu);
        LinearLayout bar = Ui.topBar(this, "Session", true, share, more);
        titleView = (TextView) bar.getChildAt(1);
        root.addView(bar);

        header = Ui.col(this);
        header.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 12));
        root.addView(header);

        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        body = Ui.col(this);
        body.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 16));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        bottom = Ui.col(this);
        bottom.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 12));
        root.addView(bottom);

        setContentView(root);
        Ui.applyInsets(root);
        reload();
    }

    @Override protected void onResume() { super.onResume(); SessionStore.LISTENERS.add(refresher); Net.LISTENERS.add(refresher); Net.start(this); reload(); }
    @Override protected void onPause() { super.onPause(); SessionStore.LISTENERS.remove(refresher); Net.LISTENERS.remove(refresher); }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (composer != null) composer.handleResult(req, res, data);
    }

    // ================================================================== render

    private void reload() {
        JSONObject s = SessionStore.load(this, id);
        if (s == null) { finish(); return; }
        session = s;
        titleView.setText(s.optString("title"));
        int n = s.optJSONArray("steps") == null ? 0 : s.optJSONArray("steps").length();
        String st = s.optString("status") + (THINKING.contains(id) ? "+thinking" : "");
        if (n != renderedSteps || !st.equals(renderedStatus) || tab == 1) {
            renderHeader();
            animateFrom = renderedSteps < 0 ? Integer.MAX_VALUE : renderedSteps;   // only new steps animate
            renderBody();
            renderedSteps = n;
            renderedStatus = st;
        }
        renderBottom();
    }

    private void renderHeader() {
        header.removeAllViews();
        String st = session.optString("status");
        LinearLayout r = Ui.row(this);
        r.addView(Ui.appTile(this, Apps.forSession(this, session), 32));
        TextView pill = Ui.statusPill(this, st);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, -2);
        pl.setMarginStart(Ui.dp(this, 10));
        r.addView(pill, pl);
        if (st.equals("running")) Motion.breathe(pill);
        TextView meta = Ui.oneLine(Ui.text(this, "  " + Ui.when(session.optLong("created")), 12.5f, Ui.MUTED, Ui.W600));
        r.addView(meta, Ui.weight());
        header.addView(r);

        int shots = session.optInt("shots");
        View tabs = Ui.options(this, new String[]{"Timeline", "Screenshots  " + shots}, tab, i -> {
            tab = i;
            renderBody();
        });
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.topMargin = Ui.dp(this, 14);
        header.addView(tabs, lp);
    }

    private void renderBody() {
        body.removeAllViews();
        if (tab == 0) renderTimeline(); else renderGrid();
    }

    private void renderTimeline() {
        JSONArray steps = session.optJSONArray("steps");
        if (steps == null) return;
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        for (int i = 0; i < steps.length(); i++) {
            JSONObject st = steps.optJSONObject(i);
            String kind = st.optString("kind"), text = st.optString("text");
            String time = hm.format(new Date(st.optLong("t")));
            boolean isNew = i >= animateFrom;
            boolean last = i == steps.length() - 1;
            View v;
            switch (kind) {
                case "user": v = bubble(text, true); break;
                case "reply": v = bubble(text, false); break;
                case "thought": v = note(text); break;
                case "action": v = stepRow(text, time, false); break;
                case "error": v = last && !"running".equals(session.optString("status")) ? errorCard(text) : stepRow(text, time, true); break;
                case "result": v = resultCard(text, isNew); break;
                case "offer": v = offerCard(text, last); break;
                case "scheduled": {
                    if (Schedules.get(this, text) == null) { v = note("Scheduled task (deleted)"); break; }
                    LinearLayout w = Ui.col(this);
                    w.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 8));
                    w.addView(ScheduleActivity.scheduledCard(this, text, this::reload, null), Ui.matchWrap());
                    v = w;
                    break;
                }
                case "shot": v = shotRow(st.optString("shot"), text, time); break;
                default: v = stepRow(text, time, false);
            }
            body.addView(v);
            if (isNew) Motion.enter(v, i - animateFrom);
        }
        if (session.optString("status").equals("running") || THINKING.contains(id)) {
            LinearLayout w = Ui.row(this);
            w.setPadding(Ui.dp(this, 4), Ui.dp(this, 14), 0, Ui.dp(this, 6));
            w.addView(Motion.typingDots(this));
            TextView t = Ui.text(this, "desktop".equals(session.optString("source")) ? "  " + session.optString("client", "Your computer") + " is working"
                    : isChat() ? "  Just a sec…" : "  Orca is working", 13, Ui.MUTED, Ui.W600);
            w.addView(t);
            body.addView(w);
        }
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private View bubble(String text, boolean user) {
        LinearLayout wrap = Ui.col(this);
        wrap.setGravity(user ? Gravity.END : Gravity.START);
        wrap.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, user ? 8 : 2));
        if (user) {
            TextView t = Ui.text(this, text, 15, Color.WHITE, Ui.W400);
            t.setTextIsSelectable(true);
            t.setBackgroundResource(R.drawable.bg_bubble_user);
            t.setPadding(Ui.dp(this, 16), Ui.dp(this, 11), Ui.dp(this, 16), Ui.dp(this, 11));
            t.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.8));
            wrap.addView(t, new LinearLayout.LayoutParams(-2, -2));
            return wrap;
        }
        final int maxW = (int) (getResources().getDisplayMetrics().widthPixels * 0.86);
        LinearLayout b = new LinearLayout(this) {
            @Override protected void onMeasure(int w, int h) {
                int m = MeasureSpec.getSize(w);
                super.onMeasure(MeasureSpec.makeMeasureSpec(Math.min(m, maxW), MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED ? MeasureSpec.AT_MOST : MeasureSpec.getMode(w)), h);
            }
        };
        b.setOrientation(LinearLayout.VERTICAL);
        b.setBackgroundResource(R.drawable.bg_bubble_ai);
        Ui.lift(b, 1.5f);
        b.setPadding(Ui.dp(this, 16), Ui.dp(this, 11), Ui.dp(this, 16), Ui.dp(this, 11));
        b.addView(Rich.view(this, text, 15, Ui.TEXT), new LinearLayout.LayoutParams(-2, -2));
        wrap.addView(b, new LinearLayout.LayoutParams(-2, -2));
        wrap.addView(copyRow(text));
        return wrap;
    }

    private String firstUserText() {
        JSONArray st = session.optJSONArray("steps");
        for (int i = 0; st != null && i < st.length(); i++) if ("user".equals(st.optJSONObject(i).optString("kind"))) return st.optJSONObject(i).optString("text");
        return session.optString("title");
    }

    /** Small "copy output" button under an answer. */
    private View copyRow(String text) {
        LinearLayout r = Ui.row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), 0, 0);
        r.addView(Rich.copyChip(this, () -> text, null));
        return r;
    }

    private View note(String text) {
        TextView t = Ui.text(this, text, 13, Ui.MUTED, Ui.W400);
        t.setPadding(Ui.dp(this, 26), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        return t;
    }

    /** Compact timeline row: rail dot · step text · time. */
    private View stepRow(String text, String time, boolean error) {
        LinearLayout r = Ui.row(this);
        r.setGravity(Gravity.TOP);
        r.setPadding(Ui.dp(this, 6), Ui.dp(this, 7), 0, Ui.dp(this, 7));
        View dot = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(error ? Ui.DANGER : Ui.SUCCESS);
        dot.setBackground(g);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Ui.dp(this, 7), Ui.dp(this, 7));
        dl.topMargin = Ui.dp(this, 7);
        dl.setMarginEnd(Ui.dp(this, 14));
        r.addView(dot, dl);
        TextView t = Ui.text(this, text, 14, error ? Ui.DANGER : Ui.SOFT, Ui.W600);
        r.addView(t, Ui.weight());
        TextView tm = Ui.text(this, time, 11, Ui.DIM, Ui.W600);
        tm.setFontFeatureSettings("tnum");
        tm.setPadding(Ui.dp(this, 10), Ui.dp(this, 2), 0, 0);
        r.addView(tm);
        return r;
    }

    private View resultCard(String text, boolean celebrate) {
        LinearLayout c = Ui.row(this);
        c.setGravity(Gravity.TOP);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Ui.SUCCESS_SOFT);
        g.setCornerRadius(Ui.dp(this, 18));
        c.setBackground(g);
        c.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        Motion.CheckView ic = new Motion.CheckView(this, true);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24));
        il.setMarginEnd(Ui.dp(this, 12));
        c.addView(ic, il);
        if (celebrate) { ic.play(); Motion.success(c); }
        c.addView(Rich.view(this, text, 15, Ui.TEXT), Ui.weight());
        LinearLayout wrap = Ui.col(this);
        wrap.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 4));
        wrap.addView(c, Ui.matchWrap());
        wrap.addView(copyRow(text));
        return wrap;
    }

    /** A failed or stopped run: say what happened and offer the next step (never fail silently). */
    private View errorCard(String text) {
        LinearLayout c = Ui.card(this);
        LinearLayout r = Ui.row(this);
        r.setGravity(Gravity.TOP);
        Motion.CheckView x = new Motion.CheckView(this, false);
        LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24));
        xl.setMarginEnd(Ui.dp(this, 12));
        r.addView(x, xl);
        LinearLayout t = Ui.col(this);
        t.addView(Ui.text(this, "stopped".equals(session.optString("status")) ? "Stopped" : "Didn't finish", 15, Ui.TEXT, Ui.W700));
        TextView m = Ui.text(this, text, 13, Ui.MUTED, Ui.W400);
        m.setTextIsSelectable(true);
        t.addView(m);
        r.addView(t, Ui.weight());
        c.addView(r);
        String lastUser = lastUserMessage();
        if (lastUser != null && !"desktop".equals(session.optString("source"))) {
            LinearLayout btns = Ui.row(this);
            btns.setPadding(0, Ui.dp(this, 14), 0, 0);
            TextView edit = Ui.outline(this, "Edit & retry");
            edit.setOnClickListener(v -> { if (composer != null) { composer.setText(lastUser); composer.focus(); } });
            TextView retry = Ui.primary(this, "Retry");
            retry.setOnClickListener(v -> followUp(lastUser));
            LinearLayout.LayoutParams el = Ui.weight();
            el.setMarginEnd(Ui.dp(this, 10));
            btns.addView(edit, el);
            btns.addView(retry, Ui.weight());
            c.addView(btns, Ui.matchWrap());
        }
        LinearLayout wrap = Ui.col(this);
        wrap.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        wrap.addView(c, Ui.matchWrap());
        return wrap;
    }

    private String lastUserMessage() {
        JSONArray steps = session.optJSONArray("steps");
        if (steps != null) for (int i = steps.length() - 1; i >= 0; i--)
            if ("user".equals(steps.optJSONObject(i).optString("kind"))) return steps.optJSONObject(i).optString("text");
        return null;
    }

    private View shotRow(String shot, String text, String time) {
        LinearLayout r = Ui.row(this);
        r.setGravity(Gravity.TOP);
        r.setPadding(Ui.dp(this, 27), Ui.dp(this, 6), 0, Ui.dp(this, 6));
        ImageView iv = thumbView(shot, 96, 176);
        r.addView(iv);
        LinearLayout texts = Ui.col(this);
        texts.setPadding(Ui.dp(this, 12), 0, 0, 0);
        texts.addView(Ui.text(this, text, 13, Ui.SOFT, Ui.W600));
        texts.addView(Ui.text(this, time, 11, Ui.DIM, Ui.W600));
        r.addView(texts, Ui.weight());
        return r;
    }

    private ImageView thumbView(String shot, int wDp, int hDp) {
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackgroundResource(R.drawable.bg_thumb);
        iv.setClipToOutline(true);
        iv.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, wDp), Ui.dp(this, hDp)));
        MainActivity.IO.execute(() -> {
            Bitmap bm = SessionStore.thumb(this, id, shot, Ui.dp(this, wDp) * 2);
            main.post(() -> iv.setImageBitmap(bm));
        });
        List<String> all = SessionStore.shotNames(this, id);
        iv.setOnClickListener(v -> viewer(all, Math.max(0, all.indexOf(shot))));
        return iv;
    }

    private void renderGrid() {
        List<String> names = SessionStore.shotNames(this, id);
        if (names.isEmpty()) {
            TextView t = Ui.text(this, "No screenshots in this session yet. Orca saves one whenever it looks at the screen"
                    + (prefs.shotEveryStep() ? " and after every step." : ". Turn on “After every step” in Settings → Screenshots & history for a full visual record."),
                    13, Ui.MUTED, Ui.W600);
            t.setPadding(Ui.dp(this, 4), Ui.dp(this, 24), Ui.dp(this, 4), 0);
            body.addView(t);
            return;
        }
        int cols = 3, gap = Ui.dp(this, 8);
        int w = (getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 32) - gap * (cols - 1)) / cols;
        GridLayout g = new GridLayout(this);
        g.setColumnCount(cols);
        for (int i = 0; i < names.size(); i++) {
            ImageView iv = thumbView(names.get(i), 120, 228);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = w;
            lp.height = (int) (w * 1.9);
            lp.setMargins(0, 0, (i % cols == cols - 1) ? 0 : gap, gap);
            g.addView(iv, lp);
        }
        body.addView(g);
    }

    private String bottomSig = "";

    private void renderBottom() {
        String st = session.optString("status");
        String sig = st + "|" + id.equals(AgentService.desktopSessionId) + "|" + Net.online;
        if (sig.equals(bottomSig) && bottom.getChildCount() > 0) return;
        bottomSig = sig;
        bottom.removeAllViews();
        boolean desktop = "desktop".equals(session.optString("source"));
        if (st.equals("running") && !desktop) {
            TextView stop = Ui.danger(this, "Stop Orca");
            stop.setOnClickListener(v -> MainActivity.askStop(this));
            bottom.addView(stop, Ui.matchWrap());
            composer = null;
        } else if (!desktop) {
            if (!Net.online) bottom.addView(MainActivity.offlinePill(this), MainActivity.offlinePillLp(this));
            composer = new Composer(this, isChat() ? "Ask a follow-up…" : "Follow up…");
            composer.setOnSend(this::followUp);
            composer.setOnSendMedia(this::followUpMedia);
            bottom.addView(composer, Ui.matchWrap());
        } else if (id.equals(AgentService.desktopSessionId)) {
            LinearLayout r = Ui.row(this);
            TextView t = Ui.text(this, session.optString("client", "Your computer") + " is controlling your phone.", 13, Ui.MUTED, Ui.W600);
            r.addView(t, Ui.weight());
            TextView stop = Ui.danger(this, "Stop");
            stop.setOnClickListener(v -> MainActivity.askStop(this));
            r.addView(stop);
            bottom.addView(r, Ui.matchWrap());
            composer = null;
        } else {
            TextView t = Ui.text(this, "This session was driven from " + session.optString("client", "a computer app") + ".", 13, Ui.MUTED, Ui.W600);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 6));
            bottom.addView(t, Ui.matchWrap());
            composer = null;
        }
    }

    private boolean followUp(String text) { return followUpMedia(text, null); }

    private boolean followUpMedia(String text, java.util.List<Attach> media) {
        if (text.isEmpty()) text = media != null && media.size() > 1 ? "What's in these images?" : "What's in this image?";
        if (isChat()) return chatFollowUp(text, media);
        AgentService svc = AgentService.instance;
        if (svc == null) { Motion.snack(this, "Orca needs accessibility access first.", null, null); return false; }
        if (!prefs.brainReady()) { Motion.snack(this, "Choose a cloud brain to send messages from the phone.", "Choose",
                () -> startActivity(new Intent(this, BrainActivity.class).putExtra("tab", "cloud"))); return false; }
        if (AgentService.running) { Motion.snack(this, "Orca is busy with another task.", null, null); return false; }
        if (!Net.online(this)) { Motion.snack(this, "No internet connection. Check Wi-Fi or mobile data.", null, null); return false; }
        svc.send(id, text, "app", null, media);
        reload();
        return true;
    }

    // ================================================================== assistant chats

    /** Sessions whose assistant reply is being fetched (static: survives rotation). */
    static final java.util.Set<String> THINKING = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    /** A conversation from the floating assistant (not a phone task). */
    private boolean isChat() { return session != null && "chat".equals(session.optString("kind")); }

    /** Continue an assistant conversation right here: same brain, same history (screenshots kept as text). */
    private boolean chatFollowUp(String text, java.util.List<Attach> media) {
        if (THINKING.contains(id)) return false;
        if (!Net.online(this)) { Motion.snack(this, "No internet connection. Check Wi-Fi or mobile data.", null, null); return false; }
        if (!prefs.brainReady()) { Motion.snack(this, "Choose a cloud brain to keep chatting.", "Choose",
                () -> startActivity(new Intent(this, BrainActivity.class).putExtra("tab", "cloud"))); return false; }
        final android.content.Context app = getApplicationContext();
        final String sid = id;
        final Prefs p = prefs;
        JSONArray history;
        try {
            JSONObject s = SessionStore.load(app, sid);
            history = chatHistory(s);
            JSONArray content = new JSONArray();
            if (media != null) for (Attach a : media) a.blocks(app, content);
            content.put(new JSONObject().put("type", "text").put("text", text));
            history.put(new JSONObject().put("role", "user").put("content", content));
            s.put("chat", AssistantPanel.textOnly(history));
            if (media != null && prefs.saveShots()) for (Attach a : media) SessionStore.step(app, s, "shot", "Photo", SessionStore.saveShot(app, s, a.bitmap));
            SessionStore.step(app, s, "user", text, null);
        } catch (Exception e) { return false; }
        THINKING.add(sid);
        reload();
        final JSONArray h = history;
        new Thread(() -> {
            String answer = null, task = null, sched = null, err = null;
            try {
                String[] r = AssistantPanel.ask(app, p, AssistantPanel.history(h));
                answer = r[0]; task = r[1]; sched = r[2];
            } catch (Exception e) {
                err = e instanceof Net.Offline || Net.isNetworkError(e) && !Net.online(app) ? "No internet connection. Send it again when you're back online."
                        : e.getMessage() == null ? "Something went wrong." : e.getMessage();
            }
            try {
                JSONObject s = SessionStore.load(app, sid);
                if (s != null) {
                    if (err != null) {
                        SessionStore.step(app, s, "error", err, null);
                    } else {
                        h.put(new JSONObject().put("role", "assistant").put("content", new JSONArray()
                                .put(new JSONObject().put("type", "text").put("text", answer + (task != null ? "\n(Offered to do: " + task + ")" : "")))));
                        s.put("chat", AssistantPanel.textOnly(h)).put("status", "idle");
                        SessionStore.step(app, s, "reply", answer, null);
                        if (sched != null) SessionStore.step(app, s, "scheduled", sched, null);
                        if (task != null) SessionStore.step(app, s, "offer", task, null);
                    }
                }
            } catch (Exception ignored) { }
            THINKING.remove(sid);
            SessionStore.notifyChanged();
        }, "orca-chat").start();
        return true;
    }

    /** Saved conversation, or one rebuilt from the timeline for chats saved before v0.11. */
    private static JSONArray chatHistory(JSONObject s) throws Exception {
        JSONArray chat = s.optJSONArray("chat");
        if (chat != null && chat.length() > 0) return new JSONArray(chat.toString());
        JSONArray out = new JSONArray(), steps = s.optJSONArray("steps");
        if (steps != null) for (int i = 0; i < steps.length(); i++) {
            JSONObject st = steps.getJSONObject(i);
            String k = st.optString("kind");
            if (!k.equals("user") && !k.equals("reply")) continue;
            out.put(new JSONObject().put("role", k.equals("user") ? "user" : "assistant").put("content", new JSONArray()
                    .put(new JSONObject().put("type", "text").put("text", st.optString("text")))));
        }
        return out;
    }

    /** "Orca can do this for you" — same card as the floating assistant. */
    private View offerCard(String goal, boolean last) {
        LinearLayout card = Ui.col(this);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Ui.MINT_SOFT);
        g.setCornerRadius(Ui.dp(this, 16));
        card.setBackground(g);
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        card.addView(Ui.text(this, "Orca can do this for you", 12.5f, Ui.MINT, Ui.W700));
        TextView t = Ui.text(this, goal, 15, Ui.TEXT, Ui.W700);
        t.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 10));
        card.addView(t);
        TextView doIt = Ui.primary(this, "Do it for me");
        doIt.setOnClickListener(v -> {
            AgentService svc = AgentService.instance;
            if (svc == null) { Motion.snack(this, "Orca needs accessibility access first.", null, null); return; }
            if (AgentService.running) { Motion.snack(this, "Orca is busy with another task.", null, null); return; }
            svc.send(null, goal, "assistant", null);
            Motion.snack(this, "On it — Orca is doing this now.", null, null);
        });
        card.addView(doIt, new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
        LinearLayout wrap = Ui.col(this);
        wrap.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 8));
        wrap.addView(card, Ui.matchWrap());
        return wrap;
    }

    // ================================================================== actions

    private void menu(View anchor) {
        PopupMenu pm = new PopupMenu(this, anchor);
        boolean fromSchedule = !session.optString("schedule").isEmpty() && Schedules.get(this, session.optString("schedule")) != null;
        if (!isChat()) pm.getMenu().add(0, 5, 0, fromSchedule ? "Edit schedule" : "Schedule this…");
        pm.getMenu().add(0, 1, 0, "Save as shortcut");
        pm.getMenu().add(0, 2, 0, "Copy as text");
        pm.getMenu().add(0, 3, 0, "Export ZIP");
        pm.getMenu().add(0, 4, 0, "Delete session");
        pm.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: saveShortcut(); break;
                case 5:
                    if (fromSchedule) startActivity(new Intent(this, ScheduleActivity.class).putExtra("edit", session.optString("schedule")));
                    else startActivity(new Intent(this, ScheduleActivity.class).putExtra("goal", firstUserText()));
                    break;
                case 2: MainActivity.copy(this, "Orca session", SessionStore.markdown(session)); Motion.snack(this, "Copied as text", null, null); break;
                case 3: export(); break;
                case 4:
                    Ui.dialog(this).setTitle("Delete this session?")
                            .setMessage("Its steps and " + session.optInt("shots") + " screenshots will be removed.")
                            .setPositiveButton("Delete", (d, w) -> { SessionStore.delete(this, id); finish(); })
                            .setNegativeButton("Cancel", null).show();
                    break;
            }
            return true;
        });
        pm.show();
    }

    private void saveShortcut() {
        String recipe = Automation.recipeFrom(session);
        if (recipe.isEmpty()) { toast("This session has no steps to save yet"); return; }
        EditText name = Ui.input(this, "Shortcut name", session.optString("title"), false);
        FrameLayout f = new FrameLayout(this);
        f.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        f.addView(name);
        Ui.dialog(this).setTitle("Save as shortcut").setMessage("Replay this task in one tap. Orca will follow the same steps.")
                .setView(f)
                .setPositiveButton("Save", (d, w) -> {
                    Automation.saveShortcut(this, name.getText().toString().trim(), session.optString("title"), recipe);
                    toast("Shortcut saved");
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void export() {
        toast("Exporting…");
        MainActivity.IO.execute(() -> {
            try {
                Uri u = SessionStore.exportZip(this, id);
                main.post(() -> {
                    toast("Saved to Downloads/Orca");
                    Intent share = new Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, u)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(share, "Share session"));
                });
            } catch (Exception e) { main.post(() -> toast("Export failed: " + e.getMessage())); }
        });
    }

    /** Full-screen viewer: tap right half = next, left half = previous. */
    private void viewer(List<String> names, int start) {
        Dialog d = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        FrameLayout f = new FrameLayout(this);
        f.setBackgroundColor(Color.BLACK);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout top = Ui.row(this);
        top.setPadding(Ui.dp(this, 12), Ui.dp(this, 36), Ui.dp(this, 12), Ui.dp(this, 8));
        top.setBackgroundColor(0x99000000);
        ImageView close = Ui.iconButton(this, R.drawable.ic_x, "Close");
        close.setOnClickListener(v -> d.dismiss());
        top.addView(close);
        TextView counter = Ui.text(this, "", 15, Color.WHITE, Ui.W700);
        counter.setPadding(Ui.dp(this, 12), 0, 0, 0);
        top.addView(counter, Ui.weight());
        ImageView save = Ui.iconButton(this, R.drawable.ic_download, "Save to gallery");
        top.addView(save);
        f.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        final int[] idx = {start};
        Runnable show = () -> {
            String n = names.get(idx[0]);
            counter.setText((idx[0] + 1) + " / " + names.size());
            iv.setImageBitmap(BitmapFactory.decodeFile(new File(SessionStore.shotsDir(this, id), n).getPath()));
        };
        save.setOnClickListener(v -> saveToGallery(names.get(idx[0])));
        iv.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_UP) {
                if (e.getX() > v.getWidth() / 2f) { if (idx[0] < names.size() - 1) idx[0]++; }
                else if (idx[0] > 0) idx[0]--;
                show.run();
            }
            return true;
        });
        show.run();
        d.setContentView(f);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        d.show();
    }

    private void saveToGallery(String name) {
        try {
            Bitmap bm = BitmapFactory.decodeFile(new File(SessionStore.shotsDir(this, id), name).getPath());
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Images.Media.DISPLAY_NAME, "orca-" + id + "-" + name);
                v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Orca");
                Uri u = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                try (OutputStream os = getContentResolver().openOutputStream(u)) { bm.compress(Bitmap.CompressFormat.JPEG, 92, os); }
                toast("Saved to Pictures/Orca");
            } else toast("Saving to the gallery needs Android 10+");
        } catch (Exception e) { toast("Couldn't save: " + e.getMessage()); }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
