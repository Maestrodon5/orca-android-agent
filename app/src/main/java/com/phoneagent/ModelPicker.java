package com.phoneagent;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Model switcher opened from the goal box. Lists the live models of every provider you have a key for, pings the
 * likely candidates itself (a 1-token call with a tool attached) and puts the ones that actually work on top.
 * Results are cached for 30 minutes so reopening is instant and doesn't spend your rate limit.
 */
public final class ModelPicker {
    private static final long CACHE_MS = 30 * 60_000L;
    private static final int AUTO_CHECK = 10;          // models pinged automatically per provider
    private static final Map<String, List<Providers.ModelInfo>> LISTS = new HashMap<>();
    private static final ExecutorService PINGS = Executors.newFixedThreadPool(3);

    /** One ping result. state: ok | busy | bad | checking | unchecked */
    static final class Probe { String state = "unchecked", reason = ""; long ms; long at; }

    private final Activity a;
    private final Prefs prefs;
    private final Runnable onChanged;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Probe> probes = new HashMap<>();
    private String providerId, query = "";
    private LinearLayout list, chips;
    private TextView status;
    private Dialog dialog;
    private boolean closed;

    private ModelPicker(Activity a, Runnable onChanged) {
        this.a = a;
        this.prefs = new Prefs(a);
        this.onChanged = onChanged;
        providerId = prefs.provider();
        loadCache();
    }

    public static void show(Activity a, Runnable onChanged) { new ModelPicker(a, onChanged).open(); }

    /** Providers you can use right now: a key saved (or no key needed and a model saved). */
    private List<Providers.Preset> configured() {
        List<Providers.Preset> out = new ArrayList<>();
        for (Providers.Preset p : Providers.ALL) {
            boolean ok = p.needsKey ? !prefs.key(p.id).isEmpty() : !prefs.model(p.id).isEmpty();
            if (ok || p.id.equals(prefs.provider())) out.add(p);
        }
        return out;
    }

    private void open() {
        LinearLayout c = Ui.col(a);
        c.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), 0);

        TextView sub = Ui.text(a, "Orca tests the models itself and shows the ones that work with your key first.", 13, Ui.MUTED, Ui.W600);
        sub.setPadding(Ui.dp(a, 4), 0, Ui.dp(a, 4), Ui.dp(a, 10));
        c.addView(sub);

        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        chips = Ui.row(a);
        hs.addView(chips);
        c.addView(hs, Ui.matchWrap());

        EditText search = Ui.input(a, "Search models", "", false);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void afterTextChanged(Editable e) { query = e.toString().trim().toLowerCase(Locale.ROOT); render(); }
        });
        LinearLayout.LayoutParams sl = Ui.matchWrap();
        sl.topMargin = Ui.dp(a, 10);
        c.addView(search, sl);

        status = Ui.text(a, "", 12.5f, Ui.MUTED, Ui.W600);
        status.setPadding(Ui.dp(a, 4), Ui.dp(a, 10), Ui.dp(a, 4), Ui.dp(a, 6));
        c.addView(status);

        ScrollView sv = new ScrollView(a);
        list = Ui.col(a);
        list.setBackgroundResource(R.drawable.bg_card);
        list.setClipToOutline(true);
        sv.addView(list);
        int h = (int) (a.getResources().getDisplayMetrics().heightPixels * 0.5f);
        c.addView(sv, new LinearLayout.LayoutParams(-1, h));

        renderChips();
        dialog = Motion.sheet(a, "Choose model", c);
        dialog.setOnDismissListener(d -> closed = true);
        dialog.show();
        load(false);
    }

    private void renderChips() {
        chips.removeAllViews();
        for (Providers.Preset p : configured()) {
            TextView ch = Ui.chip(a, p.name, p.id.equals(providerId));
            ch.setOnClickListener(v -> { if (!p.id.equals(providerId)) { providerId = p.id; renderChips(); load(false); } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Ui.dp(a, 36));
            lp.setMarginEnd(Ui.dp(a, 8));
            chips.addView(ch, lp);
        }
        TextView more = Ui.chip(a, "+ Add provider", false);
        more.setOnClickListener(v -> { dialog.dismiss(); a.startActivity(new android.content.Intent(a, BrainActivity.class).putExtra("tab", "cloud")); });
        chips.addView(more, new LinearLayout.LayoutParams(-2, Ui.dp(a, 36)));
    }

    /** Fetch the provider's live model list (cached per session), then ping the top candidates. */
    private void load(boolean force) {
        String pid = providerId;
        Providers.Preset p = Providers.get(pid);
        List<Providers.ModelInfo> cached = LISTS.get(pid);
        if (cached != null && !force) { render(); autoCheck(pid, cached); return; }
        list.removeAllViews();
        list.addView(Motion.skeletonRows(a, 5));
        status.setText("Getting " + p.name + "'s models…");
        MainActivity.IO.execute(() -> {
            try {
                List<Providers.ModelInfo> ms = Providers.listModels(p, prefs.baseUrl(pid), prefs.key(pid));
                List<Providers.ModelInfo> usable = new ArrayList<>();
                for (Providers.ModelInfo m : ms) if (!Boolean.FALSE.equals(m.tools)) usable.add(m);
                main.post(() -> {
                    LISTS.put(pid, usable);
                    if (closed || !pid.equals(providerId)) return;
                    render();
                    autoCheck(pid, usable);
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (closed || !pid.equals(providerId)) return;
                    list.removeAllViews();
                    TextView t = Ui.text(a, "Couldn't get the model list: " + e.getMessage(), 14, Ui.DANGER, Ui.W600);
                    t.setPadding(Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 8));
                    list.addView(t);
                    TextView retry = Ui.outline(a, "Try again");
                    retry.setOnClickListener(v -> load(true));
                    LinearLayout.LayoutParams rl = Ui.matchWrap();
                    rl.setMargins(Ui.dp(a, 16), Ui.dp(a, 4), Ui.dp(a, 16), Ui.dp(a, 16));
                    list.addView(retry, rl);
                    status.setText("");
                });
            }
        });
    }

    /** Ping the current model plus the likeliest candidates that weren't checked recently. */
    private void autoCheck(String pid, List<Providers.ModelInfo> ms) {
        List<String> ids = new ArrayList<>();
        String cur = prefs.model(pid);
        if (!cur.isEmpty()) ids.add(cur);
        for (Providers.ModelInfo m : ranked(pid, ms)) { if (ids.size() >= AUTO_CHECK) break; if (!ids.contains(m.id)) ids.add(m.id); }
        for (String id : ids) {
            Probe pr = probe(pid, id);
            if (pr.state.equals("unchecked") || System.currentTimeMillis() - pr.at > CACHE_MS) check(pid, id);
        }
        updateStatus();
    }

    /** Models ordered by how likely they are to be good for Orca: known tool use, free, newer, bigger context. */
    private List<Providers.ModelInfo> ranked(String pid, List<Providers.ModelInfo> ms) {
        List<Providers.ModelInfo> r = new ArrayList<>(ms);
        String suggested = Providers.suggest(ms);
        Collections.sort(r, (x, y) -> Double.compare(score(y, suggested), score(x, suggested)));
        return r;
    }

    private static double score(Providers.ModelInfo m, String suggested) {
        double s = 0;
        if (m.id.equals(suggested)) s += 100;
        if (Boolean.TRUE.equals(m.tools)) s += 20;
        if (m.pricePerM == 0) s += 4;
        if (m.context >= 100_000) s += 3;
        String id = m.id.toLowerCase(Locale.ROOT);
        if (id.contains("guard") || id.contains("whisper") || id.contains("tts") || id.contains("embed") || id.contains("moderation")) s -= 50;
        s += Math.min(5, m.created / 1e9 / 400.0);
        return s;
    }

    private void check(String pid, String model) {
        Probe pr = probe(pid, model);
        pr.state = "checking";
        render();
        Providers.Preset p = Providers.get(pid);
        PINGS.execute(() -> {
            Probe res = new Probe();
            try {
                res.ms = Providers.ping(p, prefs.baseUrl(pid), prefs.key(pid), model);
                res.state = "ok";
            } catch (Providers.ProviderError e) {
                String raw = e.raw == null ? "" : e.raw.toLowerCase(Locale.ROOT);
                if (e.code == 429) { res.state = "busy"; res.reason = raw.contains("per day") || raw.contains("quota") ? "Daily limit used up" : "Busy right now (rate limit)"; }
                else if (e.code == 401 || e.code == 403) { res.state = "bad"; res.reason = "Your key can't use this model"; }
                else if (e.code == 404) { res.state = "bad"; res.reason = "Not available any more"; }
                else if (raw.contains("tool")) { res.state = "bad"; res.reason = "Can't use tools, Orca needs them"; }
                else if (raw.contains("decommission") || raw.contains("deprecat")) { res.state = "bad"; res.reason = "Retired by the provider"; }
                else if (e.code >= 500) { res.state = "busy"; res.reason = "Provider error, try later"; }
                else { res.state = "bad"; res.reason = shortReason(e.getMessage()); }
            } catch (Exception e) {
                res.state = "busy";
                res.reason = e instanceof java.net.UnknownHostException ? "No internet" : "No answer in time";
            }
            res.at = System.currentTimeMillis();
            main.post(() -> {
                probes.put(pid + "|" + model, res);
                saveCache();
                if (closed) return;
                if (pid.equals(providerId)) render();
                updateStatus();
            });
        });
    }

    private static String shortReason(String m) {
        if (m == null) return "Didn't work";
        m = m.replace('\n', ' ');
        return m.length() > 60 ? m.substring(0, 59) + "…" : m;
    }

    private Probe probe(String pid, String model) {
        String k = pid + "|" + model;
        Probe p = probes.get(k);
        if (p == null) { p = new Probe(); probes.put(k, p); }
        return p;
    }

    private void updateStatus() {
        List<Providers.ModelInfo> ms = LISTS.get(providerId);
        if (ms == null) return;
        int ok = 0, checking = 0;
        for (Providers.ModelInfo m : ms) {
            String st = probe(providerId, m.id).state;
            if (st.equals("ok")) ok++;
            if (st.equals("checking")) checking++;
        }
        status.setText(checking > 0 ? "Testing " + checking + " models…  " + ok + " work so far"
                : ok + (ok == 1 ? " model works" : " models work") + " with your " + Providers.get(providerId).name + " key  ·  " + ms.size() + " listed");
    }

    private static int rank(String state) {
        switch (state) { case "ok": return 0; case "busy": return 1; case "checking": return 2; case "unchecked": return 3; default: return 4; }
    }

    private void render() {
        List<Providers.ModelInfo> ms = LISTS.get(providerId);
        if (ms == null || list == null) return;
        List<Providers.ModelInfo> shown = new ArrayList<>();
        List<Providers.ModelInfo> order = ranked(providerId, ms);
        for (Providers.ModelInfo m : order) {
            if (!query.isEmpty() && !(m.id.toLowerCase(Locale.ROOT).contains(query) || (m.label != null && m.label.toLowerCase(Locale.ROOT).contains(query)))) continue;
            shown.add(m);
        }
        // stable sort by probe state, keeping the "good for Orca" order inside each group; working ones by speed
        List<Providers.ModelInfo> sorted = new ArrayList<>(shown);
        Collections.sort(sorted, (x, y) -> {
            Probe px = probe(providerId, x.id), py = probe(providerId, y.id);
            int r = Integer.compare(rank(px.state), rank(py.state));
            if (r != 0) return r;
            if (px.state.equals("ok")) return Long.compare(px.ms, py.ms);
            return Integer.compare(shown.indexOf(x), shown.indexOf(y));
        });
        list.removeAllViews();
        String cur = providerId.equals(prefs.provider()) ? prefs.model(providerId) : "";
        int max = Math.min(sorted.size(), query.isEmpty() ? 40 : 80);
        for (int i = 0; i < max; i++) {
            if (i > 0) list.addView(Ui.divider(a));
            list.addView(row(sorted.get(i), sorted.get(i).id.equals(cur)), Ui.matchWrap());
        }
        if (sorted.isEmpty()) {
            TextView t = Ui.text(a, query.isEmpty() ? "This provider listed no models that can use tools." : "No models match.", 14, Ui.MUTED, Ui.W600);
            t.setPadding(Ui.dp(a, 16), Ui.dp(a, 18), Ui.dp(a, 16), Ui.dp(a, 18));
            list.addView(t);
        } else if (sorted.size() > max) {
            TextView t = Ui.text(a, (sorted.size() - max) + " more — search to find them", 12.5f, Ui.MUTED, Ui.W600);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 12));
            list.addView(Ui.divider(a));
            list.addView(t, Ui.matchWrap());
        }
    }

    private View row(Providers.ModelInfo m, boolean current) {
        Probe pr = probe(providerId, m.id);
        LinearLayout r = Ui.row(a);
        r.setMinimumHeight(Ui.dp(a, 60));
        r.setPadding(Ui.dp(a, 14), Ui.dp(a, 8), Ui.dp(a, 12), Ui.dp(a, 8));
        r.setBackgroundResource(R.drawable.bg_ripple);

        View dot = new View(a);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(pr.state.equals("ok") ? Ui.SUCCESS : pr.state.equals("busy") ? Ui.WARN : pr.state.equals("bad") ? Ui.DANGER : Ui.LINE);
        dot.setBackground(g);
        if (pr.state.equals("checking")) Motion.breathe(dot);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Ui.dp(a, 9), Ui.dp(a, 9));
        dl.setMarginEnd(Ui.dp(a, 12));
        r.addView(dot, dl);

        LinearLayout t = Ui.col(a);
        String name = m.id.contains("/") ? m.id.substring(m.id.lastIndexOf('/') + 1) : m.id;
        TextView n = Ui.oneLine(Ui.text(a, name, 15, pr.state.equals("bad") ? Ui.DIM : Ui.TEXT, Ui.W700));
        t.addView(n);
        String line;
        switch (pr.state) {
            case "ok": line = "Works · " + (pr.ms < 1000 ? pr.ms + " ms" : String.format(Locale.US, "%.1f s", pr.ms / 1000.0)); break;
            case "checking": line = "Testing…"; break;
            case "busy": case "bad": line = pr.reason; break;
            default: line = "Not tested · tap to test";
        }
        String detail = m.detail();
        TextView d = Ui.oneLine(Ui.text(a, line + (detail.isEmpty() || pr.state.equals("bad") ? "" : "  ·  " + detail), 12.5f,
                pr.state.equals("ok") ? Ui.SUCCESS : pr.state.equals("bad") ? Ui.DANGER : pr.state.equals("busy") ? Ui.WARN : Ui.MUTED, Ui.W600));
        t.addView(d);
        r.addView(t, Ui.weight());

        if (current) {
            ImageView ck = new ImageView(a);
            ck.setImageResource(R.drawable.ic_check);
            ck.setColorFilter(Ui.TEXT);
            r.addView(ck, new LinearLayout.LayoutParams(Ui.dp(a, 20), Ui.dp(a, 20)));
        }
        r.setContentDescription(name + ", " + line + (current ? ", selected" : ""));
        r.setOnClickListener(v -> {
            switch (pr.state) {
                case "unchecked": check(providerId, m.id); updateStatus(); break;
                case "checking": break;
                case "bad": Motion.reject(r); check(providerId, m.id); break;   // re-test on tap (things change)
                default: choose(m.id);
            }
        });
        Motion.press(r, false);
        return r;
    }

    private void choose(String model) {
        String pid = providerId;
        prefs.saveProvider(pid, prefs.key(pid), model, prefs.baseUrl(pid));
        prefs.setProvider(pid);
        prefs.setMode("cloud");
        Motion.success(list);
        main.postDelayed(() -> { if (dialog != null) dialog.dismiss(); if (onChanged != null) onChanged.run(); }, 160);
    }

    // ---------------------------------------------------------------- cache (30 min, survives reopening)

    private void loadCache() {
        try {
            JSONObject o = new JSONObject(prefs.s("ping_cache", "{}"));
            long now = System.currentTimeMillis();
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject v = o.getJSONObject(k);
                if (now - v.optLong("at") > CACHE_MS) continue;
                Probe p = new Probe();
                p.state = v.optString("state");
                p.reason = v.optString("reason");
                p.ms = v.optLong("ms");
                p.at = v.optLong("at");
                probes.put(k, p);
            }
        } catch (Exception ignored) { }
    }

    private void saveCache() {
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, Probe> e : probes.entrySet()) {
                Probe p = e.getValue();
                if (p.at == 0 || p.state.equals("checking") || p.state.equals("unchecked")) continue;
                o.put(e.getKey(), new JSONObject().put("state", p.state).put("reason", p.reason).put("ms", p.ms).put("at", p.at));
            }
            prefs.putS("ping_cache", o.toString());
        } catch (Exception ignored) { }
    }
}
