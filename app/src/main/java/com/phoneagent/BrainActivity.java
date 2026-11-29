package com.phoneagent;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Choose who thinks for Orca.
 *  Cloud API: provider → key (or Sign in) → model picked from the provider's live list → one tap to test & save.
 *  Claude Desktop: live connection status, a self-ticking 3-step checklist, paired PCs, live view, fallbacks.
 */
public class BrainActivity extends Activity {
    private Prefs prefs;
    private LinearLayout panel;
    private final Handler main = new Handler(Looper.getMainLooper());

    // cloud form state (kept across re-renders so nothing typed is lost)
    private String providerId, key, model, base;
    private List<Providers.ModelInfo> models;
    private String modelsFor;          // provider+key the list was loaded for
    private boolean loadingModels;
    private String modelsError;
    private TextView statusText;
    private LinearLayout statusRow;
    private boolean saving;
    private boolean fallbackOpen;
    private String lastSig = "";

    private String desktopSig() {
        long seen = BridgeServer.secondsSinceSeen();
        return BridgeServer.isRunning() + "|" + (seen >= 0 && seen < 90) + "|" + prefs.computers().length() + "|" + BridgeServer.client + "|"
                + (AgentService.instance != null) + "|" + BridgeServer.localIp();
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (prefs.desktopMode() && !desktopSig().equals(lastSig)) renderDesktop();
            main.postDelayed(this, 2000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.setup(this);
        prefs = new Prefs(this);
        providerId = prefs.provider();
        loadForm();
        if ("desktop".equals(getIntent().getStringExtra("tab"))) prefs.setMode("desktop");
        else if ("cloud".equals(getIntent().getStringExtra("tab"))) prefs.setMode("cloud");

        LinearLayout root = Ui.col(this);
        root.setBackgroundColor(Color.TRANSPARENT);
        root.addView(Ui.topBar(this, "Brain", true));
        ScrollView sv = new ScrollView(this);
        LinearLayout body = Ui.col(this);
        body.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 20), Ui.dp(this, 40));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        Ui.applyInsets(root);

        TextView lead = Ui.body(this, "Who thinks for Orca? The brain reads the screen and decides each step.");
        lead.setTextColor(Ui.MUTED);
        lead.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 16));
        body.addView(lead);
        body.addView(Ui.options(this, new String[]{"Cloud API", "Computer apps"}, prefs.desktopMode() ? 1 : 0, i -> {
            prefs.setMode(i == 1 ? "desktop" : "cloud");
            render();
        }), Ui.matchWrap());
        panel = Ui.col(this);
        LinearLayout.LayoutParams pl = Ui.matchWrap();
        pl.topMargin = Ui.dp(this, 20);
        body.addView(panel, pl);
        render();
    }

    @Override protected void onResume() { super.onResume(); main.post(poll); }
    @Override protected void onPause() { super.onPause(); main.removeCallbacks(poll); }

    private void loadForm() {
        key = prefs.key(providerId);
        model = prefs.model(providerId);
        base = prefs.baseUrl(providerId);
    }

    private void render() {
        panel.removeAllViews();
        if (prefs.desktopMode()) renderDesktop(); else renderCloud();
        Motion.crossfade(panel);
    }

    // ================================================================== CLOUD

    private void renderCloud() {
        panel.removeAllViews();
        Providers.Preset p = Providers.get(providerId);

        // provider
        panel.addView(label("Provider"));
        LinearLayout prov = Ui.navRow(this, R.drawable.ic_spark, p.name, p.note.isEmpty() ? null : p.note, null, v -> pickProvider());
        panel.addView(Ui.group(this, prov), Ui.matchWrap());

        // credentials
        panel.addView(label(p.needsKey ? "API key" : "Server"));
        LinearLayout card = Ui.card(this);
        if (p.id.equals("openrouter")) {
            TextView signIn = Ui.primary(this, key.isEmpty() ? "Sign in with OpenRouter" : "Signed in — sign in again");
            signIn.setOnClickListener(v -> {
                signIn.setText("Opening OpenRouter…");
                OpenRouterLogin.start(this, new OpenRouterLogin.Result() {
                    @Override public void ok(String k) {
                        key = k;
                        prefs.saveProvider(providerId, key, model, base);
                        Motion.success(panel);
                        Motion.snack(BrainActivity.this, "Signed in to OpenRouter", null, null);
                        renderCloud();
                        pickModel();
                    }
                    @Override public void fail(String why) {
                        signIn.setText("Sign in with OpenRouter");
                        Motion.snack(BrainActivity.this, why, "Retry", () -> signIn.performClick());
                    }
                });
            });
            card.addView(signIn, Ui.matchWrap());
            TextView or = Ui.caption(this, "or paste a key");
            or.setGravity(Gravity.CENTER);
            or.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 10));
            card.addView(or, Ui.matchWrap());
        }
        if (p.needsKey || p.id.equals("custom")) {
            LinearLayout kr = Ui.row(this);
            EditText k = Ui.input(this, p.needsKey ? "Paste your key  " + p.keyHint : "Key (optional)", key, true);
            k.addTextChangedListener(watch(s -> { key = s.trim(); modelsFor = null; }));
            kr.addView(k, Ui.weight());
            TextView paste = Ui.chip(this, "Paste", false);
            LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, Ui.dp(this, 52));
            pl.setMarginStart(Ui.dp(this, 8));
            paste.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                    CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                    if (t != null && t.length() > 0) {
                        k.setText(t.toString().trim());
                        Motion.success(k);
                        prefs.saveProvider(providerId, key, model, base);
                        loadModels(false);
                        return;
                    }
                }
                Motion.snack(this, "Your clipboard is empty — copy the key first.", null, null);
            });
            kr.addView(paste, pl);
            card.addView(kr, Ui.matchWrap());
            if (!p.keyUrl.isEmpty()) card.addView(pad(Ui.caption(this, "Get a key at " + p.keyUrl), 8));
        }
        boolean local = p.group.equals(Providers.LOCAL);
        EditText bu = Ui.input(this, "http://192.168.1.10:11434/v1", base, false);
        bu.addTextChangedListener(watch(s -> { base = s.trim(); modelsFor = null; }));
        LinearLayout baseBox = Ui.col(this);
        baseBox.addView(pad(Ui.label(this, "Address"), local && !p.needsKey ? 0 : 16));
        LinearLayout.LayoutParams bl = Ui.matchWrap();
        bl.topMargin = Ui.dp(this, 8);
        baseBox.addView(bu, bl);
        if (!p.note.isEmpty() && local) baseBox.addView(pad(Ui.caption(this, p.note), 8));
        baseBox.setVisibility(local ? View.VISIBLE : View.GONE);
        card.addView(baseBox, Ui.matchWrap());
        if (!local) {
            TextView adv = Ui.text(this, "Advanced: change address", 13, Ui.MUTED, false);
            adv.setPadding(0, Ui.dp(this, 14), 0, 0);
            adv.setOnClickListener(v -> { baseBox.setVisibility(View.VISIBLE); Motion.crossfade(baseBox); adv.setVisibility(View.GONE); });
            card.addView(adv);
        }
        panel.addView(card, Ui.matchWrap());

        // model
        panel.addView(label("Model"));
        boolean canList = !p.listNeedsKey || !key.isEmpty() || !p.needsKey;
        String mv = model.isEmpty() ? (canList ? "Choose a model" : "Add your key first") : model;
        LinearLayout mrow = Ui.navRow(this, R.drawable.ic_bolt, mv, model.isEmpty() ? null : modelDetail(model), null, v -> {
            if (!canList && key.isEmpty()) { Motion.reject(v); Motion.snack(this, "Paste your API key first, then pick a model.", null, null); return; }
            pickModel();
        });
        ((TextView) ((LinearLayout) mrow.getChildAt(1)).getChildAt(0)).setTypeface(model.isEmpty() ? Typeface.DEFAULT : Typeface.MONOSPACE);
        if (model.isEmpty()) ((TextView) ((LinearLayout) mrow.getChildAt(1)).getChildAt(0)).setTextColor(canList ? Ui.TEXT : Ui.DIM);
        panel.addView(Ui.group(this, mrow), Ui.matchWrap());

        // status + action
        statusRow = Ui.row(this);
        statusRow.setPadding(Ui.dp(this, 4), Ui.dp(this, 16), 0, Ui.dp(this, 4));
        statusText = Ui.caption(this, prefs.brainReady() && !prefs.desktopMode() && providerId.equals(prefs.provider())
                ? "Saved as your brain." : "Orca will test the connection before saving.");
        statusRow.addView(statusText, Ui.weight());
        panel.addView(statusRow, Ui.matchWrap());
        TextView use = Ui.primary(this, "Use this brain");
        use.setOnClickListener(v -> useBrain(use));
        LinearLayout.LayoutParams ul = Ui.matchWrap();
        ul.topMargin = Ui.dp(this, 12);
        panel.addView(use, ul);

        // usage
        panel.addView(label("This month"));
        panel.addView(Ui.group(this, info("Tokens sent", Ui.tokens(prefs.i("usage_in", 0))),
                info("Tokens received", Ui.tokens(prefs.i("usage_out", 0)))), Ui.matchWrap());
        TextView foot = Ui.caption(this, "Keys never leave this phone except to talk to the provider you choose.");
        foot.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), 0, 0);
        panel.addView(foot);

        if (models == null && canList && !key.isEmpty() || (models == null && !p.listNeedsKey)) loadModels(true);
    }

    private String modelDetail(String id) {
        if (models != null) for (Providers.ModelInfo m : models) if (m.id.equals(id)) {
            String d = m.detail();
            return m.label.equals(m.id) ? d : m.label + (d.isEmpty() ? "" : " · " + d);
        }
        return null;
    }

    private void useBrain(TextView btn) {
        if (saving) return;                                    // no double taps
        Providers.Preset p = Providers.get(providerId);
        if (p.needsKey && key.isEmpty()) { Motion.reject(btn); setStatus("Paste your API key first.", false); return; }
        if (model.isEmpty()) { Motion.reject(btn); setStatus("Pick a model first.", false); pickModel(); return; }
        if (p.group.equals(Providers.LOCAL) && base.isEmpty()) { Motion.reject(btn); setStatus("Add the server address.", false); return; }
        saving = true;
        btn.setEnabled(false);
        btn.setText("Testing…");
        setStatusWorking("Connecting to " + p.name + "…");
        String k = key, m = model, b = base, id = providerId;
        MainActivity.IO.execute(() -> {
            try {
                JSONArray tools = new JSONArray().put(new JSONObject().put("name", "noop").put("description", "Does nothing.")
                        .put("input_schema", new JSONObject().put("type", "object").put("properties", new JSONObject())));
                JSONArray msgs = new JSONArray().put(new JSONObject().put("role", "user").put("content", "Reply with just: OK"));
                long t0 = System.currentTimeMillis();
                Providers.client(p, b, k, m).send("You are a connection test. Reply OK.", tools, msgs);
                long ms = System.currentTimeMillis() - t0;
                main.post(() -> {
                    prefs.saveProvider(id, k, m, b);
                    prefs.setProvider(id);
                    prefs.setMode("cloud");
                    saving = false;
                    btn.setEnabled(true);
                    btn.setText("Use this brain");
                    setStatus("Ready · answered in " + ms + " ms", true);
                    Motion.success(btn);
                    Motion.snack(this, p.name + " is now Orca's brain", "Done", this::finish);
                });
            } catch (Exception e) {
                main.post(() -> {
                    saving = false;
                    btn.setEnabled(true);
                    btn.setText("Try again");
                    setStatus(e.getMessage(), false);
                    Motion.reject(btn);
                });
            }
        });
    }

    private void setStatusWorking(String msg) {
        statusRow.removeAllViews();
        statusRow.addView(Motion.typingDots(this));
        TextView t = Ui.caption(this, msg);
        t.setPadding(Ui.dp(this, 10), 0, 0, 0);
        statusRow.addView(t, Ui.weight());
    }

    private void setStatus(String msg, boolean ok) {
        statusRow.removeAllViews();
        Motion.CheckView cv = new Motion.CheckView(this, ok);
        statusRow.addView(cv, new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));
        cv.play();
        TextView t = Ui.text(this, msg, 13, ok ? Ui.TEXT : Ui.SOFT, ok);
        t.setPadding(Ui.dp(this, 10), 0, 0, 0);
        statusRow.addView(t, Ui.weight());
    }

    // ---------------------------------------------------------------- provider sheet
    private void pickProvider() {
        LinearLayout list = Ui.col(this);
        ScrollView sv = new ScrollView(this);
        sv.addView(list);
        Dialog d = Motion.sheet(this, "Choose a provider", sv);
        String group = null;
        for (Providers.Preset p : Providers.ALL) {
            if (!p.group.equals(group)) {
                group = p.group;
                TextView l = Ui.label(this, group);
                l.setPadding(Ui.dp(this, 20), Ui.dp(this, 16), 0, Ui.dp(this, 6));
                list.addView(l);
            }
            boolean sel = p.id.equals(providerId);
            boolean saved = !prefs.key(p.id).isEmpty();
            LinearLayout r = Ui.row(this);
            r.setMinimumHeight(Ui.dp(this, 60));
            r.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), Ui.dp(this, 8));
            r.setBackgroundResource(R.drawable.bg_ripple);
            LinearLayout t = Ui.col(this);
            t.addView(Ui.text(this, p.name, 16, Ui.TEXT, sel));
            String sub = (saved ? "Key saved" : "") + (saved && !p.note.isEmpty() ? " · " : "") + p.note;
            if (!sub.isEmpty()) t.addView(Ui.oneLine(Ui.caption(this, sub)));
            r.addView(t, Ui.weight());
            if (sel) { ImageView ck = new ImageView(this); ck.setImageResource(R.drawable.ic_check); r.addView(ck); }
            r.setOnClickListener(v -> {
                if (!p.id.equals(providerId)) {
                    providerId = p.id;
                    loadForm();
                    models = null;
                    modelsFor = null;
                    modelsError = null;
                }
                d.dismiss();
                renderCloud();
                Motion.crossfade(panel);
            });
            list.addView(r);
        }
        sv.setLayoutParams(new LinearLayout.LayoutParams(-1, (int) (getResources().getDisplayMetrics().heightPixels * 0.7)));
        d.show();
    }

    // ---------------------------------------------------------------- model sheet
    private void loadModels(boolean quiet) {
        Providers.Preset p = Providers.get(providerId);
        String sig = providerId + "|" + key + "|" + base;
        if (loadingModels || sig.equals(modelsFor) && models != null) return;
        loadingModels = true;
        modelsError = null;
        String k = key, b = base;
        MainActivity.IO.execute(() -> {
            try {
                List<Providers.ModelInfo> list = Providers.listModels(p, b, k);
                main.post(() -> {
                    loadingModels = false;
                    models = list;
                    modelsFor = sig;
                    boolean picked = false;
                    if (model.isEmpty() && !list.isEmpty() && list.size() <= 60) { model = Providers.suggest(list); picked = model != null; }
                    if (model == null) model = "";
                    if (sheetRefresh != null) sheetRefresh.run();
                    if (!quiet || picked) renderCloud();
                });
            } catch (Exception e) {
                main.post(() -> {
                    loadingModels = false;
                    modelsError = e.getMessage();
                    if (sheetRefresh != null) sheetRefresh.run();
                });
            }
        });
    }

    private Runnable sheetRefresh;

    private void pickModel() {
        loadModels(true);
        LinearLayout box = Ui.col(this);
        LinearLayout top = Ui.col(this);
        top.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), Ui.dp(this, 8));
        EditText search = Ui.input(this, "Search models", "", false);
        top.addView(search, Ui.matchWrap());
        final boolean[] toolsOnly = {true};
        TextView chip = Ui.chip(this, "Tool-capable only", true);
        LinearLayout cr = Ui.row(this);
        cr.setPadding(0, Ui.dp(this, 10), 0, 0);
        cr.addView(chip);
        TextView count = Ui.caption(this, "");
        count.setPadding(Ui.dp(this, 12), 0, 0, 0);
        cr.addView(count);
        top.addView(cr);
        box.addView(top);
        FrameLayout content = new FrameLayout(this);
        box.addView(content, new LinearLayout.LayoutParams(-1, (int) (getResources().getDisplayMetrics().heightPixels * 0.58)));
        Dialog d = Motion.sheet(this, "Choose a model", box);

        ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setSelector(R.drawable.bg_ripple);
        List<Providers.ModelInfo> shown = new ArrayList<>();
        BaseAdapter ad = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View cv, ViewGroup parent) {
                Providers.ModelInfo m = shown.get(i);
                LinearLayout r = Ui.row(BrainActivity.this);
                r.setMinimumHeight(Ui.dp(BrainActivity.this, 60));
                r.setPadding(Ui.dp(BrainActivity.this, 20), Ui.dp(BrainActivity.this, 8), Ui.dp(BrainActivity.this, 20), Ui.dp(BrainActivity.this, 8));
                LinearLayout t = Ui.col(BrainActivity.this);
                TextView id = Ui.oneLine(Ui.text(BrainActivity.this, m.id, 14, Boolean.FALSE.equals(m.tools) ? Ui.DIM : Ui.TEXT, m.id.equals(model)));
                id.setTypeface(Typeface.MONOSPACE);
                t.addView(id);
                String det = (m.label.equals(m.id) ? "" : m.label) + (m.detail().isEmpty() ? "" : (m.label.equals(m.id) ? "" : " · ") + m.detail());
                if (!det.isEmpty()) t.addView(Ui.oneLine(Ui.caption(BrainActivity.this, det)));
                r.addView(t, Ui.weight());
                if (m.id.equals(model)) { ImageView ck = new ImageView(BrainActivity.this); ck.setImageResource(R.drawable.ic_check); r.addView(ck); }
                return r;
            }
        };
        lv.setAdapter(ad);
        lv.setOnItemClickListener((parent, view, i, id) -> {
            Providers.ModelInfo m = shown.get(i);
            if (Boolean.FALSE.equals(m.tools)) {
                Motion.snack(this, "This model can't use tools, so it can't operate the phone.", null, null);
                return;
            }
            model = m.id;
            view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            d.dismiss();
            renderCloud();
            Motion.crossfade(panel);
        });

        sheetRefresh = () -> {
            content.removeAllViews();
            if (loadingModels) { content.addView(Motion.skeletonRows(this, 7)); count.setText("Loading…"); return; }
            if (modelsError != null) {
                LinearLayout e = Ui.col(this);
                e.setGravity(Gravity.CENTER_HORIZONTAL);
                e.setPadding(Ui.dp(this, 24), Ui.dp(this, 32), Ui.dp(this, 24), 0);
                e.addView(Ui.headline(this, "Couldn't load models"));
                TextView m = Ui.caption(this, modelsError);
                m.setGravity(Gravity.CENTER);
                m.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 16));
                e.addView(m);
                TextView retry = Ui.outline(this, "Retry");
                retry.setOnClickListener(v -> { modelsFor = null; loadModels(true); sheetRefresh.run(); });
                e.addView(retry);
                TextView manual = Ui.text(this, "Type a model name instead", 13, Ui.MUTED, false);
                manual.setPadding(0, Ui.dp(this, 16), 0, 0);
                manual.setOnClickListener(v -> { d.dismiss(); typeModel(); });
                e.addView(manual);
                content.addView(e, new FrameLayout.LayoutParams(-1, -2));
                count.setText("");
                return;
            }
            String q = search.getText().toString().toLowerCase(Locale.ROOT).trim();
            shown.clear();
            if (models != null) for (Providers.ModelInfo m : models) {
                if (toolsOnly[0] && Boolean.FALSE.equals(m.tools)) continue;
                if (!q.isEmpty() && !(m.id.toLowerCase(Locale.ROOT).contains(q) || m.label.toLowerCase(Locale.ROOT).contains(q))) continue;
                shown.add(m);
            }
            count.setText(shown.size() + " models");
            if (shown.isEmpty()) {
                TextView e = Ui.caption(this, models == null || models.isEmpty() ? "This provider returned no models." : "No models match “" + q + "”.");
                e.setGravity(Gravity.CENTER);
                e.setPadding(0, Ui.dp(this, 40), 0, 0);
                content.addView(e, new FrameLayout.LayoutParams(-1, -2));
            } else {
                content.addView(lv);
                ad.notifyDataSetChanged();
            }
        };
        search.addTextChangedListener(watch(s -> sheetRefresh.run()));
        chip.setOnClickListener(v -> {
            toolsOnly[0] = !toolsOnly[0];
            chip.setBackgroundResource(toolsOnly[0] ? R.drawable.bg_chip_on : R.drawable.bg_chip);
            chip.setTextColor(toolsOnly[0] ? Ui.ACCENT_SOFT : Ui.SOFT);
            sheetRefresh.run();
        });
        d.setOnDismissListener(x -> sheetRefresh = null);
        sheetRefresh.run();
        d.show();
    }

    private void typeModel() {
        EditText e = Ui.input(this, "model-name", model, false);
        e.setTypeface(Typeface.MONOSPACE);
        FrameLayout f = new FrameLayout(this);
        f.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        f.addView(e);
        Ui.dialog(this).setTitle("Model name").setView(f)
                .setPositiveButton("OK", (dd, w) -> { model = e.getText().toString().trim(); renderCloud(); })
                .setNegativeButton("Cancel", null).show();
    }

    // ================================================================== DESKTOP

    static final String[] APP_IDS = {"claude", "codex", "cursor", "antigravity"};
    static final String[] APP_NAMES = {"Claude Desktop", "Codex", "Cursor", "Antigravity"};
    private int sheetApp = 0, sheetOs = 0;      // 0 Windows, 1 Mac

    /**
     * Computer apps: Claude Desktop, Codex, Cursor and Antigravity drive the phone through the same bridge.
     * Connect a computer → a 6-digit code + one command to paste on the PC (Windows or Mac) that installs the
     * connector, adds Orca to every app it finds and pairs with the code. Paired computers are listed and removable.
     */
    private void renderDesktop() {
        if (!prefs.desktopMode()) return;
        lastSig = desktopSig();
        panel.removeAllViews();
        boolean on = BridgeServer.isRunning();
        long seen = BridgeServer.secondsSinceSeen();
        boolean connected = on && seen >= 0 && seen < 90;
        boolean paired = prefs.desktopPaired();
        boolean hands = AgentService.instance != null;

        // status hero
        LinearLayout hero = Ui.card(this);
        LinearLayout hr = Ui.row(this);
        View dot = Ui.dot(this, connected);
        hr.addView(dot);
        TextView st = Ui.label(this, connected ? "Connected" : on ? "Listening on Wi-Fi" : "Bridge off");
        st.setPadding(Ui.dp(this, 10), 0, 0, 0);
        hr.addView(st, Ui.weight());
        hero.addView(hr);
        String title = connected ? BridgeServer.client + " is connected" : on ? (paired ? "Ready for your computer" : "Connect a computer") : "Turn on the bridge";
        hero.addView(pad(Ui.title(this, title), 10));
        hero.addView(pad(Ui.caption(this, connected ? "Ask it to do something on your phone."
                : on ? "Claude Desktop, Codex, Cursor or Antigravity on a Windows PC or Mac on this Wi-Fi."
                : "Let the AI apps on your computer use this phone. Same Wi-Fi, no API key."), 4));
        TextView toggle = on ? Ui.outline(this, "Turn bridge off") : Ui.primary(this, "Turn bridge on");
        toggle.setOnClickListener(v -> {
            if (!hands) { Motion.reject(v); Motion.snack(this, "Turn on accessibility for Orca first.", "Open", () ->
                    startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))); return; }
            try { if (on) BridgeServer.stop(); else { BridgeServer.start(this); Motion.success(v); } }
            catch (Exception e) { Motion.snack(this, "Couldn't start the bridge: " + e.getMessage(), "Retry", () -> toggle.performClick()); }
            renderDesktop();
        });
        if (on) {
            TextView connect = Ui.primary(this, "Connect a computer");
            connect.setOnClickListener(v -> connectSheet());
            hero.addView(pad(connect, 18), Ui.matchWrap());
            hero.addView(pad(toggle, 10), Ui.matchWrap());
        } else hero.addView(pad(toggle, 18), Ui.matchWrap());
        panel.addView(hero, Ui.matchWrap());
        if (on && !connected) Motion.breathe(dot);

        // paired computers
        if (paired) {
            panel.addView(label("Paired computers"));
            List<View> rows = new ArrayList<>();
            JSONArray list = prefs.computers();
            for (int i = 0; i < list.length(); i++) {
                JSONObject c = list.optJSONObject(i);
                String token = c.optString("token");
                JSONArray apps = c.optJSONArray("apps");
                StringBuilder sb = new StringBuilder();
                for (int k = 0; apps != null && k < apps.length(); k++) sb.append(k > 0 ? " · " : "").append(apps.optString(k));
                long last = c.optLong("seen");
                String sub = (sb.length() == 0 ? "Not used yet" : sb) + (last > 0 ? " · used " + Ui.when(last) : "");
                LinearLayout r = Ui.row(this);
                r.setMinimumHeight(Ui.dp(this, 56));
                r.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8));
                r.addView(Ui.rowIcon(this, R.drawable.ic_desktop));
                LinearLayout t = Ui.col(this);
                t.addView(Ui.oneLine(Ui.text(this, c.optString("pc", "Computer"), 15, Ui.TEXT, Ui.W600)));
                t.addView(Ui.oneLine(Ui.text(this, sub, 12.5f, Ui.MUTED, Ui.W400)));
                r.addView(t, Ui.weight());
                ImageView x = Ui.plainIcon(this, R.drawable.ic_x, "Remove " + c.optString("pc"));
                x.setColorFilter(Ui.MUTED);
                x.setOnClickListener(v -> Ui.dialog(this).setTitle("Remove " + c.optString("pc", "this computer") + "?")
                        .setMessage("Its apps won't be able to use this phone until you connect it again.")
                        .setPositiveButton("Remove", (dd, w) -> { prefs.removeComputer(token); renderDesktop(); })
                        .setNegativeButton("Cancel", null).show());
                r.addView(x, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
                rows.add(r);
            }
            panel.addView(Ui.group(this, rows.toArray(new View[0])), Ui.matchWrap());
        }

        // live view
        if (on) {
            panel.addView(label("Watch live"));
            String live = BridgeServer.liveUrl(prefs);
            LinearLayout lr = Ui.navRow(this, R.drawable.ic_eye, "Live view on your computer", live.replaceFirst("\\?t=.*", ""), "Copy", v -> {
                MainActivity.copy(this, "Orca live view", live);
                Motion.success(v);
                Motion.snack(this, "Link copied — open it in a browser on your computer", null, null);
            });
            panel.addView(Ui.group(this, lr), Ui.matchWrap());
        }

        // fallbacks
        panel.addView(label("Can't connect?"));
        LinearLayout fb = Ui.col(this);
        fb.setVisibility(fallbackOpen ? View.VISIBLE : View.GONE);
        LinearLayout toggleRow = Ui.navRow(this, R.drawable.ic_info, "Other ways to connect", null, null, v -> {
            fallbackOpen = !fallbackOpen;
            fb.setVisibility(fallbackOpen ? View.VISIBLE : View.GONE);
            if (fallbackOpen) Motion.crossfade(fb);
        });
        panel.addView(Ui.group(this, toggleRow), Ui.matchWrap());
        String url = "http://" + BridgeServer.localIp() + ":" + BridgeServer.PORT;
        LinearLayout man = Ui.card(this);
        man.addView(Ui.label(this, "Phone address"));
        man.addView(pad(Ui.caption(this, "If your router hides devices from each other, run the setup with this address: node orca-setup.js --phone " + url), 6));
        man.addView(pad(Ui.mono(this, url, 15), 10));
        man.addView(pad(Ui.label(this, "USB cable"), 22));
        man.addView(pad(Ui.caption(this, "Turn on USB debugging, plug the phone in, and install adb on the computer. The connector uses the cable when Wi-Fi fails."), 6));
        man.addView(pad(Ui.label(this, "Claude Desktop extension"), 22));
        man.addView(pad(Ui.caption(this, "Prefer an extension? Double-click Orca-for-Claude-Desktop.mcpb — it finds this phone by itself."), 6));
        fb.addView(man, Ui.matchWrap());
        LinearLayout.LayoutParams fl = Ui.matchWrap();
        fl.topMargin = Ui.dp(this, 10);
        panel.addView(fb, fl);
    }

    /** The one command to paste on the computer. */
    static String installCommand(boolean mac, String code) {
        String base = "http://" + BridgeServer.localIp() + ":" + BridgeServer.PORT;
        return mac ? "curl -fsSL \"" + base + "/install.sh?code=" + code + "\" | sh"
                : "irm \"" + base + "/install.ps1?code=" + code + "\" | iex";
    }

    /** Hand-made config for one app (for people who'd rather edit it themselves). */
    static String manualConfig(int app, boolean mac, String code) {
        String id = APP_IDS[app];
        String connector = mac ? "/Users/YOU/.orca/orca-mcp.js" : "C:\\\\Users\\\\YOU\\\\.orca\\\\orca-mcp.js";
        String phone = "http://" + BridgeServer.localIp() + ":" + BridgeServer.PORT;
        if (id.equals("codex")) {
            String c = mac ? connector : "C:\\Users\\YOU\\.orca\\orca-mcp.js";
            return "# ~/.codex/config.toml\n[mcp_servers.orca]\ncommand = \"node\"\nargs = ['" + c + "', '--client', 'codex']\n"
                    + "env = { PHONE_URL = \"" + phone + "\", ORCA_CODE = \"" + code + "\" }\n";
        }
        String where = id.equals("claude") ? (mac ? "~/Library/Application Support/Claude/claude_desktop_config.json" : "%APPDATA%\\Claude\\claude_desktop_config.json")
                : id.equals("cursor") ? "~/.cursor/mcp.json" : "~/.gemini/config/mcp_config.json";
        return "// " + where + "\n{\n  \"mcpServers\": {\n    \"orca\": {\n      \"command\": \"node\",\n"
                + "      \"args\": [\"" + connector + "\", \"--client\", \"" + id + "\"],\n"
                + "      \"env\": { \"PHONE_URL\": \"" + phone + "\", \"ORCA_CODE\": \"" + code + "\" }\n    }\n  }\n}\n";
    }

    private android.app.Dialog sheet;

    /** Connect a computer: code + the command for Windows or Mac, and manual configs per app. */
    private void connectSheet() {
        String code = prefs.newConnectCode();
        LinearLayout box = Ui.col(this);
        box.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), Ui.dp(this, 8));

        String addr = "http://" + BridgeServer.localIp() + ":" + BridgeServer.PORT;
        boolean wifi = !BridgeServer.localIp().startsWith("not");
        TextView lead = Ui.caption(this, wifi ? "On your Windows PC or Mac (same Wi-Fi), open this address in a browser and type the code:"
                : "Connect this phone to Wi-Fi first — your computer reaches it over the same network.");
        box.addView(lead);
        if (wifi) {
            TextView url = Ui.text(this, addr.replace("http://", ""), 22, Ui.MINT, Ui.W800);
            url.setGravity(Gravity.CENTER);
            url.setPadding(0, Ui.dp(this, 12), 0, 0);
            url.setTextIsSelectable(true);
            box.addView(url, Ui.matchWrap());
        }

        TextView codeView = Ui.text(this, code.substring(0, 3) + " " + code.substring(3), 34, Ui.TEXT, Ui.W800);
        codeView.setLetterSpacing(0.12f);
        codeView.setFontFeatureSettings("tnum");
        codeView.setGravity(Gravity.CENTER);
        codeView.setPadding(0, Ui.dp(this, 10), 0, 0);
        box.addView(codeView, Ui.matchWrap());
        TextView expiry = Ui.text(this, "", 12.5f, Ui.MUTED, Ui.W600);
        expiry.setGravity(Gravity.CENTER);
        box.addView(expiry, Ui.matchWrap());

        TextView orCmd = Ui.text(this, "Or paste one command yourself", 13, Ui.MUTED, Ui.W700);
        orCmd.setPadding(Ui.dp(this, 2), Ui.dp(this, 20), 0, 0);
        box.addView(orCmd);
        LinearLayout.LayoutParams ol = Ui.matchWrap();
        ol.topMargin = Ui.dp(this, 8);
        LinearLayout cmdBox = Ui.col(this);
        box.addView(Ui.options(this, new String[]{"Windows", "Mac"}, sheetOs, i -> { sheetOs = i; fillCommand(cmdBox, code); }), ol);
        box.addView(cmdBox, Ui.matchWrap());
        fillCommand(cmdBox, code);

        TextView then = Ui.caption(this, "Then restart the app and ask it to do something on your phone. Needs Node.js on the computer.");
        then.setPadding(Ui.dp(this, 2), Ui.dp(this, 12), 0, 0);
        box.addView(then);

        // manual configs
        LinearLayout manual = Ui.col(this);
        manual.setVisibility(View.GONE);
        LinearLayout mr = Ui.navRow(this, R.drawable.ic_settings, "Set up an app by hand", null, null, v -> {
            manual.setVisibility(manual.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            if (manual.getVisibility() == View.VISIBLE) fillManual(manual, code);
        });
        LinearLayout.LayoutParams ml = Ui.matchWrap();
        ml.topMargin = Ui.dp(this, 14);
        box.addView(Ui.group(this, mr), ml);
        box.addView(manual, Ui.matchWrap());

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        sheet = Motion.sheet(this, "Connect a computer", sv);
        Runnable tick = new Runnable() {
            @Override public void run() {
                long left = prefs.connectCodeLeftMs();
                if (prefs.activeConnectCode() == null) {
                    expiry.setText(prefs.computers().length() > 0 && left == 0 ? "Code used or expired" : "Code expired — close and tap Connect again");
                    if (sheet != null && sheet.isShowing() && BridgeServer.secondsSinceSeen() >= 0 && BridgeServer.secondsSinceSeen() < 5) {
                        expiry.setText("Paired! You can close this.");
                        expiry.setTextColor(Ui.SUCCESS);
                    }
                    renderDesktop();
                } else expiry.setText(String.format(java.util.Locale.US, "Code works for %d:%02d", left / 60000, (left / 1000) % 60));
                if (sheet != null && sheet.isShowing()) main.postDelayed(this, 1000);
            }
        };
        tick.run();
        sheet.show();
    }

    private void fillCommand(LinearLayout cmdBox, String code) {
        cmdBox.removeAllViews();
        boolean mac = sheetOs == 1;
        TextView how = Ui.text(this, mac ? "Open Terminal and paste:" : "Open PowerShell and paste:", 13, Ui.SOFT, Ui.W600);
        how.setPadding(Ui.dp(this, 2), Ui.dp(this, 14), 0, Ui.dp(this, 8));
        cmdBox.addView(how);
        String cmd = installCommand(mac, code);
        cmdBox.addView(Rich.codeBox(this, mac ? "terminal" : "powershell", cmd), Ui.matchWrap());
    }

    private void fillManual(LinearLayout manual, String code) {
        manual.removeAllViews();
        LinearLayout.LayoutParams cl = Ui.matchWrap();
        cl.topMargin = Ui.dp(this, 12);
        LinearLayout cfg = Ui.col(this);
        manual.addView(Ui.options(this, APP_NAMES.clone(), sheetApp, i -> { sheetApp = i; fillConfig(cfg, code); }), cl);
        manual.addView(cfg, Ui.matchWrap());
        fillConfig(cfg, code);
    }

    private void fillConfig(LinearLayout cfg, String code) {
        cfg.removeAllViews();
        TextView how = Ui.caption(this, "Download orca-mcp.js from http://" + BridgeServer.localIp() + ":" + BridgeServer.PORT
                + "/connector/orca-mcp.js into a folder named .orca in your home folder, then add:");
        how.setPadding(Ui.dp(this, 2), Ui.dp(this, 12), 0, Ui.dp(this, 8));
        cfg.addView(how);
        boolean mac = sheetOs == 1;
        cfg.addView(Rich.codeBox(this, APP_IDS[sheetApp].equals("codex") ? "toml" : "json", manualConfig(sheetApp, mac, code)), Ui.matchWrap());
    }

    private View step(int n, String title, String sub, boolean done) {
        LinearLayout r = Ui.row(this);
        r.setGravity(Gravity.TOP);
        r.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        FrameLayout badge = new FrameLayout(this);
        if (done) {
            Motion.CheckView cv = new Motion.CheckView(this, true);
            badge.addView(cv, new FrameLayout.LayoutParams(-1, -1));
        } else {
            TextView num = Ui.text(this, String.valueOf(n), 13, Ui.SOFT, true);
            num.setGravity(Gravity.CENTER);
            num.setBackgroundResource(R.drawable.bg_chip);
            badge.addView(num, new FrameLayout.LayoutParams(-1, -1));
        }
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 26));
        bl.setMarginEnd(Ui.dp(this, 14));
        r.addView(badge, bl);
        LinearLayout t = Ui.col(this);
        TextView tt = Ui.text(this, title, 15, done ? Ui.MUTED : Ui.TEXT, !done);
        t.addView(tt);
        t.addView(Ui.caption(this, sub));
        r.addView(t, Ui.weight());
        return r;
    }

    // ================================================================== helpers

    private TextView label(String s) {
        TextView t = Ui.label(this, s);
        t.setPadding(Ui.dp(this, 4), Ui.dp(this, 24), 0, Ui.dp(this, 10));
        return t;
    }

    private View pad(View v, int topDp) {
        LinearLayout w = Ui.col(this);
        w.setPadding(0, Ui.dp(this, topDp), 0, 0);
        w.addView(v, Ui.matchWrap());
        return w;
    }

    private LinearLayout info(String k, String v) {
        LinearLayout r = Ui.row(this);
        r.setMinimumHeight(Ui.dp(this, 52));
        r.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        r.addView(Ui.text(this, k, 15, Ui.SOFT, false), Ui.weight());
        r.addView(Ui.text(this, v, 15, Ui.TEXT, true));
        return r;
    }

    interface OnText { void on(String s); }

    private static TextWatcher watch(OnText f) {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) { f.on(e.toString()); }
        };
    }
}
