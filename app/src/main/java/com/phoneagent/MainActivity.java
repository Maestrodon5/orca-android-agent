package com.phoneagent;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * App shell: Home · Sessions · Settings, built to the "Orca Mobile Redesign" mock.
 * Home is an orb (tap to talk) with the goal box docked in the thumb zone; Sessions is a flight log grouped by day;
 * Settings leads with the Brain card and a visible panic switch.
 */
public class MainActivity extends Activity {
    static final ExecutorService IO = Executors.newFixedThreadPool(3);
    private static final String[][] IDEAS = {
            {"Write a note", "Open Notes and write: "},
            {"Search YouTube", "Open YouTube and search "},
            {"Explain my screen", "Explain what's on my screen"},
            {"Set a reminder", "Remind me at 9pm to "},
    };
    private static final int[] IDEA_ICONS = {R.drawable.ic_pencil, R.drawable.ic_search, R.drawable.ic_eye, R.drawable.ic_bell};

    private Prefs prefs;
    private FrameLayout content;
    private LinearLayout nav, miniBar;
    private int tab = 0;
    private Composer composer;
    private OrbView orb;
    private TextView orbText;
    private LinearLayout setupSlot, offlineRow, pill;
    private View homeDock;
    private String filter = "all", query = "";
    private boolean imeUp;
    private volatile boolean offline;
    static Boolean testOnline;   // screenshot tests only
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refresher = this::refresh;
    private ConnectivityManager.NetworkCallback netCb;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.setup(this);
        prefs = new Prefs(this);
        if (!prefs.onboarded()) startActivity(new Intent(this, OnboardingActivity.class));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.TRANSPARENT);
        content = new FrameLayout(this);
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));

        miniBar = Ui.row(this);
        miniBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        mlp.setMargins(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 80));
        root.addView(miniBar, mlp);

        nav = Ui.row(this);
        nav.setBackgroundResource(R.drawable.bg_navbar);
        Ui.lift(nav, 6);
        FrameLayout.LayoutParams nl = new FrameLayout.LayoutParams(-1, Ui.dp(this, 56), Gravity.BOTTOM);
        nl.setMargins(Ui.dp(this, 28), 0, Ui.dp(this, 28), Ui.dp(this, 12));
        root.addView(nav, nl);

        setContentView(root);
        Ui.applyInsets(root, vis -> {           // keyboard up: the tab bar steps aside so the goal box sits on the keys
            imeUp = vis;
            nav.setVisibility(vis ? View.GONE : View.VISIBLE);
            if (!vis) { nav.setAlpha(0f); nav.animate().alpha(1f).setDuration(180).start(); }
            if (homeDock != null) homeDock.setPadding(homeDock.getPaddingLeft(), homeDock.getPaddingTop(), homeDock.getPaddingRight(), Ui.dp(this, vis ? 10 : 80));
        });

        buildNav();
        show(0, false);
        prewarm();
        refreshStorageSize();
        if (prefs.onboarded() && android.os.Build.VERSION.SDK_INT >= 33 && !prefs.b("asked_notify", false)
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            prefs.putB("asked_notify", true);
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
        handleIntent(getIntent());
        watchNetwork();
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); handleIntent(i); }

    private void handleIntent(Intent i) {
        if (i == null) return;
        String shared = Intent.ACTION_SEND.equals(i.getAction()) ? i.getStringExtra(Intent.EXTRA_TEXT) : null;
        if (shared != null || i.getBooleanExtra("focus", false)) {
            show(0, true);
            if (composer != null) { if (shared != null) composer.setText(shared); composer.focus(); }
        }
    }

    @Override protected void onResume() {
        super.onResume();
        SessionStore.LISTENERS.add(refresher);
        refresh();
        main.postDelayed(ticker, 2000);
    }

    @Override protected void onPause() {
        super.onPause();
        SessionStore.LISTENERS.remove(refresher);
        main.removeCallbacks(ticker);
    }

    @Override protected void onDestroy() {
        try { if (netCb != null) ((ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(netCb); } catch (Exception ignored) { }
        super.onDestroy();
    }

    /** Light periodic refresh so connection status stays truthful. */
    private final Runnable ticker = new Runnable() {
        @Override public void run() { renderMiniBar(); if (tab == 0) updateHome(); main.postDelayed(this, 3000); }
    };

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (composer != null) composer.handleResult(req, res, data);
    }

    @Override public void onBackPressed() { if (tab != 0) show(0, true); else super.onBackPressed(); }

    // ================================================================== network

    private void watchNetwork() {
        Net.start(this);
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (cm == null) return;
        Network n = cm.getActiveNetwork();
        NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
        offline = nc == null || !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        if (testOnline != null) { offline = !testOnline; return; }
        netCb = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) { main.post(() -> { offline = false; updateHome(); }); }
            @Override public void onLost(Network network) {
                main.postDelayed(() -> { offline = cm.getActiveNetwork() == null; updateHome(); }, 600);
            }
        };
        try { cm.registerDefaultNetworkCallback(netCb); } catch (Exception ignored) { }
    }

    // ================================================================== navigation

    private void buildNav() {
        String[] labels = {"Home", "Sessions", "Settings"};
        int[] icons = {R.drawable.ic_home, R.drawable.ic_list, R.drawable.ic_settings};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout item = Ui.col(this);
            item.setGravity(Gravity.CENTER);
            item.setBackgroundResource(R.drawable.bg_ripple_round);
            ImageView ic = new ImageView(this);
            ic.setImageResource(icons[i]);
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20));
            il.gravity = Gravity.CENTER_HORIZONTAL;
            item.addView(ic, il);
            TextView t = Ui.text(this, labels[i], 11, Ui.MUTED, Ui.W700);
            t.setGravity(Gravity.CENTER);
            t.setIncludeFontPadding(false);
            t.setPadding(0, Ui.dp(this, 3), 0, 0);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
            tl.gravity = Gravity.CENTER_HORIZONTAL;
            item.addView(t, tl);
            item.setContentDescription(labels[i]);
            item.setOnClickListener(v -> { if (tab != idx) { v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); show(idx, true); } });
            nav.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
        }
    }

    void show(int t, boolean animate) {
        tab = t;
        for (int i = 0; i < nav.getChildCount(); i++) {
            LinearLayout item = (LinearLayout) nav.getChildAt(i);
            boolean on = i == t;
            ImageView icon = (ImageView) item.getChildAt(0);
            icon.setColorFilter(on ? Ui.TEXT : Ui.MUTED);
            if (on && animate && !Overlay.reducedMotion(this)) {
                icon.setScaleX(0.82f); icon.setScaleY(0.82f);
                icon.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(new Overlay.Spring(0.55f)).start();
            }
            ((TextView) item.getChildAt(1)).setTextColor(on ? Ui.TEXT : Ui.MUTED);
            item.setSelected(on);
        }
        // Pages are built once and kept: switching is instant and the old page stays visible underneath while the
        // new one fades in (no blank frame). Only what changed gets refreshed.
        View old = null;
        for (View p : pages) if (p != null && p.getVisibility() == View.VISIBLE && p != pages[t]) old = p;
        View page = pages[t];
        if (page == null || (t == 2 && settingsDirty)) {
            View fresh = t == 0 ? buildHome() : t == 1 ? buildSessions() : buildSettings();
            if (page != null) content.removeView(page);
            pages[t] = page = fresh;
            if (t == 2) settingsDirty = false;
            content.addView(page);
        } else if (t == 0) { homeSig = ""; updateHome(); }
        else if (t == 1) renderSessionList();
        page.animate().cancel();
        page.setVisibility(View.VISIBLE);
        page.bringToFront();
        final View prev = old;
        if (animate && !Overlay.reducedMotion(this)) {
            page.setAlpha(0f);
            page.setTranslationY(Ui.dp(this, 8));
            page.animate().alpha(1f).translationY(0).setDuration(220).setInterpolator(Motion.EMPHASIZED)
                    .withEndAction(() -> { if (prev != null && prev != pages[tab]) prev.setVisibility(View.GONE); }).start();
        } else {
            page.setAlpha(1f);
            page.setTranslationY(0);
            if (prev != null) prev.setVisibility(View.GONE);
        }
        nav.bringToFront();
        miniBar.bringToFront();
        renderMiniBar();
    }

    private final View[] pages = new View[3];
    private boolean settingsDirty;

    /** Right after opening, quietly build the other tabs so the first switch is instant. */
    private void prewarm() {
        main.postDelayed(() -> {
            if (isFinishing()) return;
            for (int t = 1; t <= 2; t++) {
                if (pages[t] != null) continue;
                View v = t == 1 ? buildSessions() : buildSettings();
                v.setVisibility(View.GONE);
                pages[t] = v;
                content.addView(v, 0);
            }
            if (pages[1] != null) { listSig = ""; renderSessionList(); }
        }, 450);
    }

    private void refresh() {
        renderMiniBar();
        if (tab == 0) updateHome();
        else if (tab == 1) renderSessionList();
        else if (tab == 2) rebuildSettings();
        if (tab != 2) settingsDirty = true;
    }

    /** Swap in a fresh Settings page (new one added before the old is removed, so nothing blinks). */
    private void rebuildSettings() {
        View fresh = buildSettings();
        View old = pages[2];
        pages[2] = fresh;
        content.addView(fresh);
        if (old != null) content.removeView(old);
        nav.bringToFront();
        miniBar.bringToFront();
        settingsDirty = false;
    }

    // ================================================================== running task bar (Sessions/Settings tabs)

    private String miniSig = "";

    private void renderMiniBar() {
        String id = AgentService.running ? AgentService.currentSessionId : AgentService.desktopSessionId;
        JSONObject s = id == null ? null : SessionStore.load(this, id);
        boolean show = tab != 0 && s != null && (AgentService.running || "desktop".equals(s.optString("source")));
        String sig = show ? id + "|" + lastStep(s) + "|" + AgentService.running : "";
        if (sig.equals(miniSig)) return;
        miniSig = sig;
        miniBar.removeAllViews();
        if (!show) { miniBar.setVisibility(View.GONE); return; }
        miniBar.setBackgroundResource(R.drawable.bg_card);
        Ui.lift(miniBar, 6);
        miniBar.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        miniBar.addView(Ui.appTile(this, Apps.forSession(this, s), 40));
        LinearLayout t = Ui.col(this);
        t.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        boolean desk = "desktop".equals(s.optString("source"));
        t.addView(Ui.oneLine(Ui.text(this, desk ? s.optString("client", "Your computer") + " is using your phone" : s.optString("title"), 14, Ui.TEXT, Ui.W700)));
        t.addView(Ui.oneLine(Ui.text(this, lastStep(s), 12.5f, Ui.MUTED, Ui.W600)));
        miniBar.addView(t, Ui.weight());
        ImageView stop = new ImageView(this);
        stop.setImageResource(R.drawable.ic_stop);
        stop.setScaleType(ImageView.ScaleType.CENTER);
        stop.setBackgroundResource(R.drawable.bg_stop_btn);
        stop.setContentDescription("Stop run");
        stop.setOnClickListener(v -> askStop(this));
        Motion.press(stop);
        miniBar.addView(stop, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        miniBar.setOnClickListener(v -> openSession(id));
        if (miniBar.getVisibility() != View.VISIBLE) {
            miniBar.setVisibility(View.VISIBLE);
            miniBar.setTranslationY(Ui.dp(this, 16));
            miniBar.setAlpha(0f);
            miniBar.animate().translationY(0).alpha(1f).setDuration(280).setInterpolator(Motion.EMPHASIZED).start();
        }
    }

    // ================================================================== HOME

    private View buildHome() {
        FrameLayout page = new FrameLayout(this);

        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), 0);
        page.setClipChildren(false);
        col.setClipChildren(false);
        col.setClipToPadding(false);
        page.addView(col, new FrameLayout.LayoutParams(-1, -1));

        // top: brand · provider pill
        LinearLayout top = Ui.row(this);
        top.setMinimumHeight(Ui.dp(this, 52));
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.orca_mark);
        top.addView(mark, new LinearLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30)));
        TextView brand = Ui.text(this, "Orca", 22, Ui.TEXT, Ui.W800);
        brand.setLetterSpacing(-0.03f);
        brand.setPadding(Ui.dp(this, 8), 0, 0, 0);
        top.addView(brand);
        top.addView(Ui.grow(this));
        pill = Ui.row(this);
        top.addView(pill, new LinearLayout.LayoutParams(-2, Ui.dp(this, 34)));
        col.addView(top);

        offlineRow = Ui.row(this);
        offlineRow.setVisibility(View.GONE);
        col.addView(offlineRow, Ui.matchWrap());

        // orb area (fills the space above the dock)
        LinearLayout orbWrap = Ui.col(this);
        orbWrap.setGravity(Gravity.CENTER);
        orbWrap.setClipChildren(false);
        orbWrap.setClipToPadding(false);
        orb = new OrbView(this);
        orb.setContentDescription("Tap to talk to Orca");
        orb.setOnClickListener(v -> {
            if (composer == null) return;
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK);
            composer.listen();
        });
        int orbSize = Math.min(Ui.dp(this, 300), (int) (getResources().getDisplayMetrics().widthPixels * 0.8f));
        orbWrap.addView(orb, new LinearLayout.LayoutParams(orbSize, orbSize));
        orbText = Ui.text(this, "Tap to talk, or type below", 13.5f, Ui.MUTED, Ui.W600);
        orbText.setGravity(Gravity.CENTER);
        orbWrap.addView(orbText, Ui.matchWrap());
        setupSlot = Ui.col(this);
        setupSlot.setGravity(Gravity.CENTER_HORIZONTAL);
        orbWrap.addView(setupSlot, Ui.matchWrap());
        LinearLayout.LayoutParams owl = new LinearLayout.LayoutParams(-1, 0, 1);
        owl.bottomMargin = Ui.dp(this, 210);
        col.addView(orbWrap, owl);
        final int fullOrb = orbSize;
        orbWrap.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int h = b - t;
            if (h == ob - ot || h <= 0) return;
            int below = orbText.getHeight() + setupSlot.getHeight();
            float scale = Math.max(0.4f, Math.min(1f, (h - Ui.dp(this, 8)) / (float) (fullOrb + below)));
            boolean tight = scale < 0.98f;
            orb.animate().scaleX(scale).scaleY(scale).setDuration(260).setInterpolator(Motion.EMPHASIZED).start();
            orbText.animate().alpha(tight ? 0f : 1f).setDuration(160).start();
            setupSlot.animate().alpha(tight ? 0f : 1f).setDuration(160).start();
        });

        // dock: idea chips + goal box, above the tab bar
        LinearLayout dock = Ui.col(this);
        dock.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, imeUp ? 10 : 80));
        GradientDrawable fade = new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xFFF4FAF5, 0xF2F4FAF5, 0x00F4FAF5});
        dock.setBackground(fade);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        LinearLayout chips = Ui.row(this);
        chips.setPadding(Ui.dp(this, 14), Ui.dp(this, 2), Ui.dp(this, 14), Ui.dp(this, 6));
        for (int i = 0; i < IDEAS.length; i++) {
            final String goal = IDEAS[i][1];
            LinearLayout chip = Ui.row(this);
            chip.setBackgroundResource(R.drawable.bg_chip);
            Ui.lift(chip, 1.5f);
            chip.setPadding(Ui.dp(this, 5), 0, Ui.dp(this, 12), 0);
            chip.addView(Ui.mintIcon(this, IDEA_ICONS[i], 26, 15));
            TextView l = Ui.text(this, IDEAS[i][0], 13, Ui.TEXT, Ui.W600);
            l.setPadding(Ui.dp(this, 7), 0, 0, 0);
            chip.addView(l);
            chip.setContentDescription(IDEAS[i][0]);
            chip.setOnClickListener(v -> { if (composer != null) { composer.setText(goal); composer.focus(); composer.pulse(); } });
            Motion.press(chip);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, Ui.dp(this, 38));
            cl.setMarginEnd(Ui.dp(this, 8));
            chips.addView(chip, cl);
        }
        hs.addView(chips);
        dock.addView(hs, Ui.matchWrap());
        composer = new Composer(this, "What should Orca do?", shortModel());
        composer.setOnSend(this::startTask);
        composer.setOnSendMedia(this::startTaskMedia);
        composer.setOnModel(v -> {
            if (!prefs.brainReady() && configuredCount() == 0) { openBrain("cloud"); return; }
            ModelPicker.show(this, () -> { homeSig = ""; updateHome(); Motion.snack(this, "Now using " + shortModel(), null, null); });
        });
        LinearLayout.LayoutParams cpl = Ui.matchWrap();
        cpl.setMargins(Ui.dp(this, 14), Ui.dp(this, 6), Ui.dp(this, 14), 0);
        dock.addView(composer, cpl);
        homeDock = dock;
        page.addView(dock, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        homeSig = "";
        updateHome();
        return page;
    }

    private String homeSig = "";

    /** Re-paints only the parts of Home that depend on live state (provider, hands, running, offline). */
    private void updateHome() {
        if (tab != 0 || orb == null) return;
        boolean hands = AgentService.instance != null;
        boolean ok = brainUp();
        String sig = hands + "|" + ok + "|" + offline + "|" + AgentService.running + "|" + prefs.brainTitle() + "|" + shortModel() + "|" + prefs.brainReady();
        if (sig.equals(homeSig)) return;
        homeSig = sig;

        renderPill(ok);
        offlineRow.removeAllViews();
        offlineRow.setVisibility(offline ? View.VISIBLE : View.GONE);
        if (offline) {
            offlineRow.setBackground(roundRect(0xFFFCF0E2, 12));
            offlineRow.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
            ImageView w = new ImageView(this);
            w.setImageResource(R.drawable.ic_wifi);
            w.setColorFilter(Ui.WARN);
            offlineRow.addView(w, new LinearLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16)));
            TextView t = Ui.text(this, "You're offline. Cloud brains need internet; computer apps over Wi-Fi still work.", 12.5f, Ui.SOFT, Ui.W600);
            t.setPadding(Ui.dp(this, 8), 0, 0, 0);
            offlineRow.addView(t, Ui.weight());
        }

        orb.setDown(!ok);
        orb.setBusy(AgentService.running);
        setupSlot.removeAllViews();
        if (!hands) {
            orbText.setText("Orca needs accessibility to read the screen and tap for you");
            TextView go = Ui.primary(this, "Turn on accessibility");
            go.setOnClickListener(v -> { prefs.putB("return_after_a11y", true); openA11y(); });
            LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-2, -2);
            gl.topMargin = Ui.dp(this, 14);
            setupSlot.addView(go, gl);
        } else if (!prefs.brainReady() && !prefs.desktopMode()) {
            orbText.setText("Choose a brain to start giving Orca tasks");
            TextView go = Ui.primary(this, "Choose a brain");
            go.setOnClickListener(v -> openBrain(null));
            LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-2, -2);
            gl.topMargin = Ui.dp(this, 14);
            setupSlot.addView(go, gl);
        } else if (AgentService.running) {
            JSONObject s = SessionStore.load(this, AgentService.currentSessionId == null ? "" : AgentService.currentSessionId);
            orbText.setText(s == null ? "Orca is working…" : "Working on: " + s.optString("title"));
            TextView open = Ui.outline(this, "Watch the run");
            open.setOnClickListener(v -> openSession(AgentService.currentSessionId));
            LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-2, -2);
            gl.topMargin = Ui.dp(this, 14);
            setupSlot.addView(open, gl);
        } else if (prefs.desktopMode() && !prefs.brainReady()) {
            orbText.setText("Ask Claude Desktop, Codex, Cursor or Antigravity on your computer. Add a cloud brain to ask from here too.");
        } else if (!ok) {
            orbText.setText(offline ? "You're offline, runs are paused" : "Can't reach " + providerName() + ", runs are paused");
        } else orbText.setText("Tap to talk, or type below");

        if (composer != null) {
            composer.setModelLabel(shortModel());
            composer.setBlocked(!ok || !prefs.brainReady());
        }
    }

    /** Provider pill: signal bars (green = reachable, red = down) · name · chevron. Tap = Brain. */
    private void renderPill(boolean ok) {
        pill.removeAllViews();
        pill.setBackground(roundRect(Ui.SURFACE, 99));
        Ui.lift(pill, 1.5f);
        pill.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        LinearLayout sig = Ui.row(this);
        sig.setGravity(Gravity.BOTTOM);
        int[] hs = {5, 9, 13};
        for (int i = 0; i < 3; i++) {
            View bar = new View(this);
            bar.setBackground(roundRect(ok ? Ui.SUCCESS : Ui.DANGER, 1));
            if (!ok && i > 0) bar.setAlpha(0.25f);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(Ui.dp(this, 3), Ui.dp(this, hs[i]));
            if (i > 0) bl.setMarginStart(Ui.dp(this, 2));
            sig.addView(bar, bl);
        }
        pill.addView(sig, new LinearLayout.LayoutParams(-2, Ui.dp(this, 13)));
        TextView name = Ui.oneLine(Ui.text(this, providerName(), 13, Ui.TEXT, Ui.W700));
        name.setMaxWidth(Ui.dp(this, 140));
        name.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 2), 0);
        pill.addView(name);
        ImageView chev = new ImageView(this);
        chev.setImageResource(R.drawable.ic_chevron);
        pill.addView(chev, new LinearLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16)));
        pill.setContentDescription(providerName() + (ok ? ", working" : ", can't be reached") + ". Change brain");
        pill.setOnClickListener(v -> openBrain(null));
        Motion.press(pill);
    }

    private int configuredCount() {
        int n = 0;
        for (Providers.Preset p : Providers.ALL) if (p.needsKey ? !prefs.key(p.id).isEmpty() : !prefs.model(p.id).isEmpty()) n++;
        return n;
    }

    private String providerName() {
        if (prefs.brainReady()) return Providers.get(prefs.provider()).name;
        if (prefs.desktopMode()) return "Computer apps";
        return "No brain";
    }

    private String shortModel() {
        if (!prefs.brainReady()) return prefs.desktopMode() ? "Desktop" : "Choose model";
        String m = prefs.model(prefs.provider());
        int slash = m.lastIndexOf('/');
        if (slash >= 0) m = m.substring(slash + 1);
        if (m.startsWith("gpt-oss")) m = m.substring(4);
        return m.length() > 22 ? m.substring(0, 21) + "…" : m;
    }

    /** Can a run start right now? (brain set, online for cloud, bridge up for desktop) */
    private boolean brainUp() {
        if (prefs.brainReady()) return !offline;
        return prefs.desktopMode() && BridgeServer.isRunning();
    }

    /** Quitting a task is always confirmed (the volume-key panic stays instant). */
    static void askStop(android.app.Activity a) {
        Ui.dialog(a).setTitle("Stop this task?")
                .setMessage("Orca hasn't finished yet. You can run it again from Sessions.")
                .setPositiveButton("Stop", (d, w) -> { if (AgentService.instance != null) AgentService.instance.panic(); })
                .setNegativeButton("Keep going", null).show();
    }

    /** Small amber "No internet connection" pill for chat screens. */
    static TextView offlinePill(android.content.Context c) {
        TextView t = Ui.text(c, "No internet connection", 13, 0xFF8A4B08, Ui.W700);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setCompoundDrawablePadding(Ui.dp(c, 8));
        android.graphics.drawable.Drawable wi = c.getDrawable(R.drawable.ic_wifi);
        if (wi != null) { wi = wi.mutate(); wi.setTint(0xFFB8660F); wi.setBounds(0, 0, Ui.dp(c, 16), Ui.dp(c, 16)); t.setCompoundDrawables(wi, null, null, null); }
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Ui.dp(c, 99));
        g.setColor(0xFFFFF4E5);
        g.setStroke(Math.max(1, Ui.dp(c, 1)), 0x33B8660F);
        t.setBackground(g);
        t.setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 8));
        return t;
    }

    static LinearLayout.LayoutParams offlinePillLp(android.content.Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = Ui.dp(c, 8);
        return lp;
    }

    private boolean startTask(String text) { return startTaskMedia(text, null); }

    private boolean startTaskMedia(String text, java.util.List<Attach> media) {
        if (text.isEmpty()) text = media != null && media.size() > 1 ? "Look at these photos" : "Look at this photo";
        AgentService svc = AgentService.instance;
        if (svc == null) { Motion.snack(this, "Orca needs accessibility access first.", "Turn on", this::openA11y); return false; }
        if (!prefs.brainReady()) { Motion.snack(this, "Choose a brain first.", "Choose", () -> openBrain("cloud")); return false; }
        if (offline) { Motion.snack(this, "You're offline, the cloud brain can't be reached.", null, null); return false; }
        if (AgentService.running) { Motion.snack(this, "Orca is busy with another run.", "Open", () -> openSession(AgentService.currentSessionId)); return false; }
        String id = svc.send(null, text, "app", null, media);
        openSession(id);
        return true;
    }

    /** The home orb: the orb image over two soft breathing green auras; greys out when the brain is down. */
    static final class OrbView extends FrameLayout {
        private final ImageView img;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ValueAnimator clock;
        private float t;
        private boolean down, busy;
        private final boolean reduced;

        OrbView(Context c) {
            super(c);
            setWillNotDraw(false);
            setClipChildren(false);
            reduced = Overlay.reducedMotion(c);
            img = new ImageView(c);
            img.setImageResource(R.drawable.orb);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            img.setElevation(Ui.dp(c, 12));
            img.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
            });
            img.setClipToOutline(true);
            if (android.os.Build.VERSION.SDK_INT >= 28) { img.setOutlineSpotShadowColor(0x8C2FB46A); img.setOutlineAmbientShadowColor(0x332FB46A); }
            addView(img, new LayoutParams(0, 0, Gravity.CENTER));
            setClickable(true);
            setFocusable(true);
            Motion.press(this);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            int s = (int) (Math.min(w, h) * 0.66f);
            LayoutParams lp = (LayoutParams) img.getLayoutParams();
            if (lp.width != s) { lp.width = s; lp.height = s; post(() -> img.setLayoutParams(lp)); }
        }

        void setDown(boolean d) {
            down = d;
            if (d) { ColorMatrix m = new ColorMatrix(); m.setSaturation(0.2f); img.setColorFilter(new ColorMatrixColorFilter(m)); }
            else img.clearColorFilter();
            invalidate();
        }
        void setBusy(boolean b) { busy = b; }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (reduced) return;
            clock = ValueAnimator.ofFloat(0f, 1f);
            clock.setDuration(1000);
            clock.setRepeatCount(ValueAnimator.INFINITE);
            clock.setInterpolator(new LinearInterpolator());
            clock.addUpdateListener(a -> { t += busy ? 0.03f : 0.016f; invalidate(); });
            clock.start();
        }
        @Override protected void onDetachedFromWindow() { if (clock != null) clock.cancel(); super.onDetachedFromWindow(); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f, base = Math.min(w, h) / 2f;
            float sat = down ? 0.35f : 1f;
            // outer drifting aura (mock ".aura.b": three soft blobs orbiting, 9 s)
            double a = t * (2 * Math.PI / 9.0);
            blob(c, cx + (float) Math.cos(a) * base * 0.16f, cy + (float) Math.sin(a) * base * 0.16f - base * 0.06f, base * 0.78f, mix(0xCC6FE39A, sat));
            blob(c, cx + (float) Math.cos(a + 2.2) * base * 0.2f, cy + (float) Math.sin(a + 2.2) * base * 0.2f + base * 0.06f, base * 0.70f, mix(0xCCD6F28F, sat));
            blob(c, cx + (float) Math.cos(a + 4.1) * base * 0.18f, cy + (float) Math.sin(a + 4.1) * base * 0.18f, base * 0.62f, mix(0xAA9FF0C0, sat));
            // inner breathing aura (mock ".aura": scale .82 → 1.18, opacity .55 → 1, 4 s)
            float k = (float) (0.5 - 0.5 * Math.cos(t * 2 * Math.PI / (busy ? 2.2 : 4.0)));
            float s = 0.82f + 0.36f * k;
            int alpha = (int) (255 * (0.55f + 0.45f * k));
            p.setShader(new RadialGradient(cx, cy, base * 0.82f * s,
                    new int[]{mix(0xFF3FD98A, sat), mix(0xD07EE8B0, sat), 0x007EE8B0}, new float[]{0f, 0.56f, 1f}, Shader.TileMode.CLAMP));
            p.setAlpha(down ? alpha / 2 : alpha);
            c.drawCircle(cx, cy, base * 0.82f * s, p);
            p.setAlpha(255);
        }

        private void blob(Canvas c, float x, float y, float r, int color) {
            p.setShader(new RadialGradient(x, y, r, color, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, p);
        }

        /** Desaturate a colour toward grey by (1 - sat). */
        private static int mix(int argb, float sat) {
            if (sat >= 1f) return argb;
            int a = argb >>> 24, r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
            int grey = (int) (0.3 * r + 0.59 * g + 0.11 * b);
            r = (int) (grey + (r - grey) * sat); g = (int) (grey + (g - grey) * sat); b = (int) (grey + (b - grey) * sat);
            return (a << 24) | (r << 16) | (g << 8) | b;
        }
    }

    // ================================================================== SESSIONS

    private LinearLayout sessionList, filterSlot, overviewSlot;

    private View buildSessions() {
        ScrollView sv = new ScrollView(this);
        sv.setClipToPadding(false);
        LinearLayout c = Ui.col(this);
        c.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 100));
        sv.addView(c);

        LinearLayout head = Ui.row(this);
        head.setMinimumHeight(Ui.dp(this, 52));
        head.addView(Ui.title(this, "Sessions"), Ui.weight());
        ImageView exp = new ImageView(this);
        exp.setImageResource(R.drawable.ic_download);
        exp.setScaleType(ImageView.ScaleType.CENTER);
        exp.setBackgroundResource(R.drawable.bg_edge_sq);
        Ui.lift(exp, 1.5f);
        exp.setContentDescription("Export history");
        exp.setOnClickListener(v -> exportAll());
        Motion.press(exp);
        head.addView(exp, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        c.addView(head);

        overviewSlot = Ui.col(this);
        LinearLayout.LayoutParams ol = Ui.matchWrap();
        ol.topMargin = Ui.dp(this, 6);
        c.addView(overviewSlot, ol);

        // search
        LinearLayout sbox = Ui.row(this);
        sbox.setBackground(roundRectStroke(0xB3FFFFFF, Ui.LINE, 12));
        sbox.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        ImageView si = new ImageView(this);
        si.setImageResource(R.drawable.ic_search);
        si.setColorFilter(Ui.MUTED);
        sbox.addView(si, new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18)));
        EditText q = new EditText(this);
        q.setHint("Search runs");
        q.setHintTextColor(Ui.MUTED);
        q.setTextColor(Ui.TEXT);
        q.setTextSize(15);
        q.setTypeface(Ui.font(this, Ui.W400));
        q.setBackground(null);
        q.setSingleLine(true);
        q.setText(query);
        q.setPadding(Ui.dp(this, 8), 0, 0, 0);
        q.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void afterTextChanged(Editable e) { query = e.toString().trim().toLowerCase(Locale.ROOT); renderSessionList(); }
        });
        q.setOnFocusChangeListener((v, f) -> sbox.setBackground(roundRectStroke(f ? Ui.SURFACE : 0xB3FFFFFF, f ? 0xFF9FDCB4 : Ui.LINE, 12)));
        sbox.addView(q, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 44));
        sl.topMargin = Ui.dp(this, 12);
        c.addView(sbox, sl);

        filterSlot = Ui.col(this);
        LinearLayout.LayoutParams fl = Ui.matchWrap();
        fl.topMargin = Ui.dp(this, 10);
        c.addView(filterSlot, fl);

        sessionList = Ui.col(this);
        c.addView(sessionList, Ui.matchWrap());
        renderSessionList();
        Motion.enterChildren(sessionList);
        return sv;
    }

    private static volatile long storageBytes = -1;

    /** Folder size is slow to add up — do it off the main thread, then refresh Settings if it's showing. */
    private void refreshStorageSize() {
        new Thread(() -> {
            long b = SessionStore.bytesUsed(getApplicationContext());
            if (b == storageBytes) return;
            storageBytes = b;
            main.post(() -> { if (tab == 2 && !isFinishing()) rebuildSettings(); else settingsDirty = true; });
        }, "orca-size").start();
    }

    private int activeSchedules() {
        JSONArray a = Schedules.all(this);
        int n = 0;
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i).optBoolean("on", true)) n++;
        return n;
    }

    private static boolean isDone(String st) { return st.equals("done") || st.equals("idle"); }
    private static boolean isBad(String st) { return st.equals("error") || st.equals("stopped"); }

    private String listSig = "";

    private void renderSessionList() {
        if (sessionList == null) return;
        List<JSONObject> all = SessionStore.summaries(this);
        StringBuilder sb = new StringBuilder(filter + "|" + query + "|");
        for (JSONObject s : all) sb.append(s.optString("id")).append(s.optString("status")).append(s.optLong("updated")).append(',');
        if (sb.toString().equals(listSig)) return;
        boolean onlyQuery = listSig.startsWith(filter + "|") && !listSig.isEmpty();
        listSig = sb.toString();

        // overview card: today's runs, % finished, done/error bar
        overviewSlot.removeAllViews();
        int today = 0, todayDone = 0, todayBad = 0;
        for (JSONObject s : all) {
            if (!"Today".equals(Ui.dayGroup(s.optLong("created")))) continue;
            today++;
            if (isDone(s.optString("status"))) todayDone++;
            if (isBad(s.optString("status"))) todayBad++;
        }
        LinearLayout ov = Ui.col(this);
        GradientDrawable ovb = roundRectStroke(Color.WHITE, 0xFFE9ECEA, 18);
        ov.setBackground(ovb);
        Ui.lift(ov, 1);
        ov.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        LinearLayout ovTop = Ui.row(this);
        TextView runsT = Ui.text(this, today == 0 ? "No runs today" : today + (today == 1 ? " run today" : " runs today"), 15, Ui.TEXT, Ui.W700);
        ovTop.addView(runsT, Ui.weight());
        int pct = today == 0 ? 0 : Math.round(100f * todayDone / today);
        if (today > 0) ovTop.addView(Ui.text(this, pct + "%", 15, Ui.SUCCESS, Ui.W800));
        ov.addView(ovTop);
        LinearLayout bar = Ui.row(this);
        LinearLayout.LayoutParams barl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 5));
        barl.setMargins(0, Ui.dp(this, 10), 0, 0);
        int other = today - todayDone - todayBad;
        if (today == 0) addBar(bar, 1, Ui.LINE, false);
        else {
            if (todayDone > 0) addBar(bar, todayDone, Ui.SUCCESS, false);
            if (todayBad > 0) addBar(bar, todayBad, Ui.DANGER, todayDone > 0);
            if (other > 0) addBar(bar, other, Ui.LINE, todayDone + todayBad > 0);
        }
        ov.addView(bar, barl);
        overviewSlot.addView(ov, Ui.matchWrap());

        // segmented filter with counts (rebuilt only when counts change, so typing in search doesn't flicker it)
        String[] keys = {"all", "done", "error", "running"};
        String[] names = {"All", "Done", "Error", "Running"};
        int[] counts = new int[4];
        for (JSONObject s : all) {
            String st = s.optString("status");
            counts[0]++;
            if (isDone(st)) counts[1]++; else if (isBad(st)) counts[2]++; else if (st.equals("running")) counts[3]++;
        }
        String[] labels = new String[4];
        int sel = 0;
        for (int i = 0; i < 4; i++) { labels[i] = names[i] + "  " + counts[i]; if (keys[i].equals(filter)) sel = i; }
        String fsig = String.join(",", labels) + sel;
        if (!fsig.equals(filterSlot.getTag()) || !onlyQuery) {
            filterSlot.setTag(fsig);
            filterSlot.removeAllViews();
            filterSlot.addView(Ui.options(this, labels, sel, i -> { filter = keys[i]; renderSessionList(); }), Ui.matchWrap());
        }

        // grouped list
        sessionList.removeAllViews();
        Map<String, List<JSONObject>> groups = new LinkedHashMap<>();
        for (JSONObject s : all) {
            String st = s.optString("status");
            boolean match = filter.equals("all") || (filter.equals("done") && isDone(st)) || (filter.equals("error") && isBad(st)) || filter.equals(st);
            if (!match) continue;
            if (!query.isEmpty() && !s.optString("title").toLowerCase(Locale.ROOT).contains(query)) continue;
            String g = Ui.dayGroup(s.optLong("created"));
            List<JSONObject> lst = groups.get(g);
            if (lst == null) { lst = new ArrayList<>(); groups.put(g, lst); }
            lst.add(s);
        }
        if (groups.isEmpty()) {
            TextView e = Ui.text(this, !query.isEmpty() ? "No runs match your search." : filter.equals("running") ? "Nothing running right now."
                    : all.isEmpty() ? "No runs yet. Every task you give Orca is logged here with its steps and screenshots." : "No runs here yet.", 14, Ui.MUTED, Ui.W600);
            e.setGravity(Gravity.CENTER);
            e.setPadding(Ui.dp(this, 10), Ui.dp(this, 30), Ui.dp(this, 10), Ui.dp(this, 30));
            sessionList.addView(e, Ui.matchWrap());
            return;
        }
        for (Map.Entry<String, List<JSONObject>> g : groups.entrySet()) {
            LinearLayout gl = Ui.row(this);
            gl.setPadding(Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 7));
            gl.addView(Ui.label(this, g.getKey()), Ui.weight());
            sessionList.addView(gl, Ui.matchWrap());
            java.util.List<View> rows = new java.util.ArrayList<>();
            for (JSONObject s : g.getValue()) rows.add(sessionRow(s));
            sessionList.addView(Ui.group(this, rows.toArray(new View[0])), Ui.matchWrap());
        }
    }

    /** "9:24" today, "Mon" this week, "3 Dec" older. */
    private String shortWhen(long t) {
        java.util.Calendar now = java.util.Calendar.getInstance(), k = java.util.Calendar.getInstance();
        k.setTimeInMillis(t);
        if (now.get(java.util.Calendar.YEAR) == k.get(java.util.Calendar.YEAR) && now.get(java.util.Calendar.DAY_OF_YEAR) == k.get(java.util.Calendar.DAY_OF_YEAR))
            return android.text.format.DateFormat.getTimeFormat(this).format(k.getTime());
        if (now.getTimeInMillis() - t < 6 * 86_400_000L) return new java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault()).format(k.getTime());
        return new java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(k.getTime());
    }

    /** Tiny status mark instead of a word: ✓ done, ! error, ■ stopped, pulsing dot running. */
    private View statusMark(String st) {
        if (st.equals("running")) {
            View d = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(Ui.SUCCESS);
            g.setStroke(Ui.dp(this, 4), Ui.SUCCESS_SOFT);
            d.setBackground(g);
            Motion.breathe(d);
            return d;
        }
        ImageView i = new ImageView(this);
        switch (st) {
            case "error": i.setImageResource(R.drawable.ic_alert_bad); break;
            case "stopped": i.setImageResource(R.drawable.ic_square_warn); break;
            default: i.setImageResource(R.drawable.ic_check_done);
        }
        return i;
    }

    private void addBar(LinearLayout bar, int weight, int color, boolean gapBefore) {
        View v = new View(this);
        v.setBackground(roundRect(color, 3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, weight);
        if (gapBefore) lp.setMarginStart(Ui.dp(this, 3));
        bar.addView(v, lp);
    }

    private View legend(int color, String text) {
        LinearLayout r = Ui.row(this);
        View d = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        d.setBackground(g);
        r.addView(d, new LinearLayout.LayoutParams(Ui.dp(this, 7), Ui.dp(this, 7)));
        TextView t = Ui.text(this, text, 12.5f, Ui.MUTED, Ui.W600);
        t.setPadding(Ui.dp(this, 6), 0, 0, 0);
        r.addView(t);
        return r;
    }

    /** One run, compact list style: app icon · title · time · status mark. Details live inside the session. */
    private View sessionRow(JSONObject s) {
        String id = s.optString("id");
        String st = s.optString("status");
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(Ui.dp(this, 56));
        row.setBackgroundResource(R.drawable.bg_ripple);
        row.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
        row.addView(Ui.appTile(this, Apps.forSession(this, s), 32));
        TextView t = Ui.oneLine(Ui.text(this, s.optString("title"), 15, Ui.TEXT, Ui.W600));
        t.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 10), 0);
        row.addView(t, Ui.weight());
        TextView tm = Ui.text(this, shortWhen(s.optLong("updated")), 12.5f, Ui.MUTED, Ui.W600);
        tm.setFontFeatureSettings("tnum");
        row.addView(tm);
        View mark = statusMark(st);
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16));
        ml.setMarginStart(Ui.dp(this, 8));
        row.addView(mark, ml);
        String metaText = Ui.statusLabel(st);
        row.setContentDescription(s.optString("title") + ", " + metaText + ", " + Ui.when(s.optLong("updated")));
        row.setOnClickListener(v -> openSession(id));
        Motion.press(row, false);
        row.setOnLongClickListener(v -> {
            Ui.dialog(this).setTitle("Delete this run?")
                    .setMessage("Its steps and " + s.optInt("shots") + " screenshots will be removed.")
                    .setPositiveButton("Delete", (d, w) -> { SessionStore.delete(this, id); Motion.snack(this, "Run deleted", null, null); })
                    .setNegativeButton("Cancel", null).show();
            return true;
        });
        return row;
    }

    private String lastStep(JSONObject s) {
        JSONArray steps = s.optJSONArray("steps");
        if (steps == null || steps.length() == 0) return "Starting…";
        return steps.optJSONObject(steps.length() - 1).optString("text");
    }

    private void exportAll() {
        Motion.snack(this, "Exporting all runs…", null, null);
        IO.execute(() -> {
            try {
                Uri u = SessionStore.exportAll(this);
                main.post(() -> shareZip(u));
            } catch (Exception e) { main.post(() -> Motion.snack(this, "Export failed: " + e.getMessage(), "Retry", this::exportAll)); }
        });
    }

    void shareZip(Uri u) {
        Motion.snack(this, "Saved to Downloads/Orca", null, null);
        Intent share = new Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, u)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(share, "Share export"));
    }

    // ================================================================== SETTINGS

    private View buildSettings() {
        ScrollView sv = new ScrollView(this);
        sv.setClipToPadding(false);
        LinearLayout c = Ui.col(this);
        c.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 100));
        sv.addView(c);
        LinearLayout head = Ui.row(this);
        head.setMinimumHeight(Ui.dp(this, 52));
        head.addView(Ui.title(this, "Settings"));
        c.addView(head);

        // Brain card (black)
        FrameLayout brain = new FrameLayout(this);
        brain.setBackground(roundRect(Ui.TEXT, 24));
        Ui.lift(brain, 4);
        LinearLayout bc = Ui.col(this);
        bc.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 18));
        bc.addView(Ui.text(this, "Brain", 12.5f, 0xA6F4FAF5, Ui.W600));
        String modelTitle = prefs.brainReady() ? prefs.model(prefs.provider()) : prefs.desktopMode() ? "Computer apps" : "Not set up";
        int slash = modelTitle.lastIndexOf('/');
        TextView mt = Ui.oneLine(Ui.text(this, slash >= 0 ? modelTitle.substring(slash + 1) : modelTitle, 22, 0xFFF4FAF5, Ui.W800));
        mt.setLetterSpacing(-0.01f);
        mt.setPadding(0, Ui.dp(this, 4), Ui.dp(this, 90), Ui.dp(this, 12));
        bc.addView(mt);
        LinearLayout tags = Ui.row(this);
        List<String> tg = new ArrayList<>();
        if (prefs.brainReady()) tg.add(Providers.get(prefs.provider()).name);
        if (prefs.desktopMode()) tg.add(BridgeServer.isRunning() ? "Desktop bridge on" : "Desktop bridge off");
        if (prefs.brainReady()) tg.add(offline ? "Offline" : "Online");
        if (tg.isEmpty()) tg.add("Choose a provider to start");
        for (String s : tg) {
            TextView tv = Ui.text(this, s, 12, 0xFFF4FAF5, Ui.W700);
            tv.setBackground(roundRect(0x24F4FAF5, 99));
            tv.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
            tl.setMarginEnd(Ui.dp(this, 8));
            tags.addView(tv, tl);
        }
        bc.addView(tags);
        brain.addView(bc, new FrameLayout.LayoutParams(-1, -2));
        TextView change = Ui.text(this, "Change", 13, Ui.TEXT, Ui.W800);
        change.setGravity(Gravity.CENTER);
        change.setBackground(roundRect(0xFFF4FAF5, 99));
        change.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        change.setOnClickListener(v -> openBrain(null));
        Motion.press(change);
        FrameLayout.LayoutParams chl = new FrameLayout.LayoutParams(-2, Ui.dp(this, 36), Gravity.TOP | Gravity.END);
        chl.setMargins(0, Ui.dp(this, 16), Ui.dp(this, 16), 0);
        brain.addView(change, chl);
        brain.setOnClickListener(v -> openBrain(null));
        LinearLayout.LayoutParams brl = Ui.matchWrap();
        brl.topMargin = Ui.dp(this, 6);
        c.addView(brain, brl);

        // Panic stop
        LinearLayout panic = Ui.row(this);
        panic.setBackground(roundRect(Ui.DANGER_SOFT, 20));
        panic.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        FrameLayout pi = new FrameLayout(this);
        pi.setBackground(roundRect(Ui.DANGER, 13));
        ImageView sq = new ImageView(this);
        sq.setImageResource(R.drawable.ic_square);
        sq.setColorFilter(Color.WHITE);
        pi.addView(sq, new FrameLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22), Gravity.CENTER));
        panic.addView(pi, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        LinearLayout pt = Ui.col(this);
        pt.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        pt.addView(Ui.text(this, "Panic stop", 15, Ui.TEXT, Ui.W700));
        pt.addView(Ui.text(this, "Press volume down 3× to halt any run", 12.5f, Ui.MUTED, Ui.W600));
        panic.addView(pt, Ui.weight());
        android.widget.Switch ps = Ui.toggle(this, prefs.panicGesture(), Ui.DANGER);
        ps.setOnCheckedChangeListener((b, v) -> prefs.putB("panic", v));
        panic.addView(ps);
        panic.setOnClickListener(v -> ps.toggle());
        LinearLayout.LayoutParams pl = Ui.matchWrap();
        pl.topMargin = Ui.dp(this, 10);
        c.addView(panic, pl);

        int n = prefs.allowListMode() ? prefs.allowed().size() : prefs.blocked().size();
        String appsVal = prefs.allowListMode() ? n + " allowed" : n + " blocked";
        boolean hands = AgentService.instance != null;

        groupLabel(c, "Control");
        c.addView(Ui.group(this,
                Ui.navRow(this, R.drawable.ic_apps, "Apps", null, appsVal, v -> openSettings("apps")),
                Ui.navRow(this, R.drawable.ic_shield, "Safety", null, null, v -> openSettings("safety")),
                Ui.navRow(this, R.drawable.ic_lock, "Sensitive info", null, sensOn() + " on", v -> openSettings("sensitive")),
                Ui.navRow(this, R.drawable.ic_image, "Screenshots & history", null,
                        storageBytes < 0 ? "…" : Ui.bytes(storageBytes), v -> openSettings("history"))), Ui.matchWrap());

        groupLabel(c, "Make it yours");
        c.addView(Ui.group(this,
                Ui.navRow(this, R.drawable.ic_bolt, "Shortcuts", null, Automation.shortcuts(this).length() + "", v -> openSettings("shortcuts")),
                Ui.navRow(this, R.drawable.ic_clock, "Scheduled tasks", null, activeSchedules() + " active", v -> startActivity(new Intent(this, ScheduleActivity.class))),
                Ui.navRow(this, R.drawable.ic_memory, "Memory", null, null, v -> openSettings("memory"))), Ui.matchWrap());

        groupLabel(c, "Experience");
        c.addView(Ui.group(this,
                Ui.navRow(this, R.drawable.ic_spark, "Assistant", null, null, v -> openSettings("assistant")),
                Ui.navRow(this, R.drawable.ic_bar, "Island & touches", null, null, v -> openSettings("bar")),
                Ui.navRow(this, R.drawable.ic_mic, "Voice", null, null, v -> openSettings("voice"))), Ui.matchWrap());

        groupLabel(c, "System");
        c.addView(Ui.group(this,
                Ui.navRow(this, R.drawable.ic_battery, "Permissions & battery", null, hands ? "OK" : "Needs setup", v -> openSettings("permissions")),
                Ui.navRow(this, R.drawable.ic_eye, "Privacy & data", null, null, v -> openSettings("privacy")),
                Ui.navRow(this, R.drawable.ic_info, "About", null, "v" + SessionStore.BuildConfigLite.VERSION, v -> openSettings("about"))), Ui.matchWrap());

        TextView foot = Ui.text(this, "Orca " + SessionStore.BuildConfigLite.VERSION, 12.5f, Ui.MUTED, Ui.W600);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, Ui.dp(this, 22), 0, 0);
        c.addView(foot, Ui.matchWrap());
        return sv;
    }

    private int sensOn() {
        int n = 0;
        for (Sensitive.Category c : Sensitive.CATEGORIES) if (prefs.b("sens_" + c.key, true)) n++;
        return n + Sensitive.customWords(prefs).size();
    }

    private void groupLabel(LinearLayout c, String s) {
        TextView t = Ui.label(this, s);
        t.setPadding(Ui.dp(this, 6), Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 8));
        c.addView(t);
    }

    // ================================================================== helpers

    private GradientDrawable roundRect(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(Ui.dp(this, radiusDp));
        return g;
    }

    private GradientDrawable roundRectStroke(int color, int stroke, int radiusDp) {
        GradientDrawable g = roundRect(color, radiusDp);
        g.setStroke(Math.max(1, Ui.dp(this, 1)), stroke);
        return g;
    }

    void openA11y() { OnboardingActivity.openAccessibility(this); }
    private void openBrain(String tab) { startActivity(new Intent(this, BrainActivity.class).putExtra("tab", tab)); }
    private void openSettings(String section) { startActivity(new Intent(this, SettingsActivity.class).putExtra("section", section)); }
    private void openSession(String id) { if (id != null) startActivity(new Intent(this, SessionActivity.class).putExtra("id", id)); }

    static void copy(Activity a, String label, String text) {
        ((ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText(label, text));
    }
}
