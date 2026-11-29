package com.phoneagent;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Setup in under 2 minutes, no typing:
 *  Welcome → Apps (choose what Orca may never touch) → Hands (opens Orca's own accessibility switch; comes back by itself) → Battery (one tap) → Brain → Done.
 * Each step detects when it's complete and moves on — the person never has to report back.
 */
public class OnboardingActivity extends Activity {
    private static final int WELCOME = 0, APPS = 1, HANDS = 2, BATTERY = 3, BRAIN = 4, DONE = 5, PAGES = 6;
    private int page = WELCOME;
    private LinearLayout body, dots;
    private Prefs prefs;
    private boolean triedA11y;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (page == HANDS && AgentService.instance != null) { next(); return; }
            if (page == BATTERY && batteryOk()) { next(); return; }
            main.postDelayed(this, 700);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.setup(this);
        prefs = new Prefs(this);
        LinearLayout root = Ui.col(this);
        root.setBackgroundColor(Color.TRANSPARENT);
        root.setPadding(Ui.dp(this, 24), Ui.dp(this, 12), Ui.dp(this, 24), Ui.dp(this, 20));
        LinearLayout top = Ui.row(this);
        top.setMinimumHeight(Ui.dp(this, 48));
        dots = Ui.row(this);
        top.addView(dots, Ui.weight());
        TextView skip = Ui.text(this, "Skip", 14, Ui.MUTED, true);
        skip.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), 0, Ui.dp(this, 12));
        skip.setOnClickListener(v -> finishSetup(null));
        top.addView(skip);
        root.addView(top, Ui.matchWrap());
        body = Ui.col(this);
        body.setGravity(Gravity.BOTTOM);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        Ui.applyInsets(root);
        render(false);
    }

    @Override protected void onResume() {
        super.onResume();
        if (page == HANDS && AgentService.instance != null) next();
        else if (page == BATTERY && batteryOk()) next();
        else render(false);
        main.post(poll);
    }

    @Override protected void onPause() { super.onPause(); main.removeCallbacks(poll); }

    @Override public void onBackPressed() { if (page > WELCOME) { page--; render(true); } else super.onBackPressed(); }

    private void next() {
        page++;
        if (page == BATTERY && batteryOk()) page++;
        render(true);
    }

    private boolean batteryOk() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void render(boolean animate) {
        dots.removeAllViews();
        for (int i = 0; i < PAGES; i++) {
            View d = new View(this);
            d.setBackgroundResource(i <= page ? R.drawable.bg_segment_on : R.drawable.dot_dim);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, i == page ? 22 : 8), Ui.dp(this, 8));
            lp.setMarginEnd(Ui.dp(this, 6));
            d.setAlpha(i <= page ? 1f : 0.6f);
            dots.addView(d, lp);
        }
        body.removeAllViews();
        body.setGravity(Gravity.BOTTOM);
        switch (page) {
            case WELCOME: welcome(); break;
            case APPS: apps(); break;
            case HANDS: hands(); break;
            case BATTERY: battery(); break;
            case BRAIN: brain(); break;
            default: done();
        }
        if (animate) Motion.enterChildren(body);
    }

    // ---------------------------------------------------------------- pages

    private void welcome() {
        MainActivity.OrbView orb = new MainActivity.OrbView(this);
        orb.setClickable(false);
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(Ui.dp(this, 230), Ui.dp(this, 230));
        ol.gravity = Gravity.CENTER_HORIZONTAL;
        ol.bottomMargin = Ui.dp(this, 8);
        body.addView(orb, ol);
        heading("Meet Orca.", 34);
        para("Tell it what you want in plain words. It reads your screen, taps and types across your apps — and asks before anything you can't undo.");
        body.addView(Ui.space(this, 16));
        bullet("Every step shows in a small island at the top. Tap it to stop.");
        bullet("Money and password apps are blocked by default.");
        bullet("Everything it does is saved with screenshots.");
        body.addView(Ui.space(this, 32));
        primary("Get started", v -> next());
        hint("Takes about a minute.");
    }

    /** Every installed app with a switch: on = Orca may use it. Money and password apps start off. */
    private void apps() {
        body.setGravity(Gravity.TOP);
        body.addView(Ui.label(this, "Step 1 · Your apps"));
        heading("Apps Orca can't touch.", 30);
        para("Turn off any app you never want Orca to open, see or tap. Money and password apps start off. You can change this any time in Settings → Apps.");
        android.widget.EditText search = Ui.input(this, "Search apps", "", false);
        LinearLayout.LayoutParams sl = Ui.matchWrap();
        sl.topMargin = Ui.dp(this, 14);
        body.addView(search, sl);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        LinearLayout list = Ui.col(this);
        list.setBackgroundResource(R.drawable.bg_card);
        list.setClipToOutline(true);
        sv.addView(list);
        LinearLayout.LayoutParams svl = new LinearLayout.LayoutParams(-1, 0, 1);
        svl.topMargin = Ui.dp(this, 10);
        body.addView(sv, svl);

        android.content.pm.PackageManager pm = getPackageManager();
        java.util.List<String[]> apps = new java.util.ArrayList<>();
        for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName())) continue;
            boolean dup = false;
            for (String[] a : apps) if (a[1].equals(pkg)) { dup = true; break; }
            if (!dup) apps.add(new String[]{String.valueOf(ri.loadLabel(pm)), pkg});
        }
        java.util.Collections.sort(apps, (a, c) -> a[0].compareToIgnoreCase(c[0]));
        TextView count = Ui.text(this, "", 13, Ui.MUTED, Ui.W600);
        Runnable updateCount = () -> {
            int off = 0;
            for (String[] a : apps) if (!prefs.appAllowed(a[1])) off++;
            count.setText(off == 0 ? "Orca may use all " + apps.size() + " apps" : off + " of " + apps.size() + " apps are off-limits");
        };
        Runnable render = () -> {
            list.removeAllViews();
            String f = search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            for (String[] a : apps) {
                if (!f.isEmpty() && !a[0].toLowerCase(java.util.Locale.ROOT).contains(f)) continue;
                if (list.getChildCount() > 0) list.addView(Ui.divider(this));
                LinearLayout r = Ui.row(this);
                r.setMinimumHeight(Ui.dp(this, 58));
                r.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
                r.addView(Ui.appTile(this, a[1], 36));
                LinearLayout t = Ui.col(this);
                t.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
                t.addView(Ui.oneLine(Ui.text(this, a[0], 15, Ui.TEXT, Ui.W700)));
                boolean ok = prefs.appAllowed(a[1]);
                TextView sub = Ui.text(this, ok ? "Orca can use it" : "Off-limits", 12.5f, ok ? Ui.MUTED : Ui.DANGER, Ui.W600);
                t.addView(sub);
                r.addView(t, Ui.weight());
                android.widget.Switch sw = Ui.toggle(this, ok, Ui.SUCCESS);
                sw.setContentDescription("Let Orca use " + a[0]);
                sw.setOnCheckedChangeListener((b, v) -> {
                    java.util.Set<String> blocked = prefs.blocked(), allowed = prefs.allowed();
                    if (prefs.allowListMode()) { if (v) allowed.add(a[1]); else allowed.remove(a[1]); prefs.putSet("apps_allowed", allowed); }
                    else { if (v) blocked.remove(a[1]); else blocked.add(a[1]); prefs.putSet("apps_blocked", blocked); }
                    sub.setText(v ? "Orca can use it" : "Off-limits");
                    sub.setTextColor(v ? Ui.MUTED : Ui.DANGER);
                    updateCount.run();
                });
                r.addView(sw);
                r.setOnClickListener(v -> sw.toggle());
                list.addView(r, Ui.matchWrap());
            }
            if (list.getChildCount() == 0) {
                TextView e = Ui.text(this, "No apps match.", 14, Ui.MUTED, Ui.W600);
                e.setPadding(Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18));
                list.addView(e);
            }
        };
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence x, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence x, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable e) { render.run(); }
        });
        render.run();
        updateCount.run();
        count.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), 0, 0);
        body.addView(count);
        body.addView(Ui.space(this, 12));
        primary("Continue", v -> next());
    }

    private void hands() {
        body.addView(Ui.label(this, "Step 2 · Hands"));
        heading(AgentService.instance != null ? "Orca has hands." : "Give Orca hands.", 34);
        para("Turn on Orca in the next screen. Android calls this Accessibility — it lets Orca see the screen and tap for you. You'll come straight back.");
        if (triedA11y && Build.VERSION.SDK_INT >= 33) {
            LinearLayout tips = Ui.card(this);
            tips.addView(Ui.label(this, "Switch greyed out?"));
            tips.addView(pad(Ui.body(this, "Android blocks this for apps installed from a file. Open App info, tap ⋮ in the corner, then “Allow restricted settings”. Then try again."), 6));
            TextView info = Ui.outline(this, "Open App info");
            info.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
            tips.addView(pad(info, 14), Ui.matchWrap());
            LinearLayout.LayoutParams tl = Ui.matchWrap();
            tl.topMargin = Ui.dp(this, 20);
            body.addView(tips, tl);
        }
        body.addView(Ui.space(this, 32));
        if (AgentService.instance == null) {
            primary(triedA11y ? "Try again" : "Turn on accessibility", v -> { triedA11y = true; openAccessibility(this); });
            hint("Look for Orca — it may be under “Installed apps” or “Downloaded apps”.");
        } else primary("Continue", v -> next());
    }

    private void battery() {
        body.addView(Ui.label(this, "Step 3 · Stay awake"));
        heading("Keep Orca running.", 34);
        para("Some phones stop background apps to save battery — that would stop Orca mid-task. Allow Orca to run, and it won't be killed.");
        body.addView(Ui.space(this, 32));
        primary("Allow", v -> {
            try { startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); }
            catch (Exception e) { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
        });
        TextView later = Ui.text(this, "Not now", 14, Ui.MUTED, true);
        later.setGravity(Gravity.CENTER);
        later.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 8));
        later.setOnClickListener(v -> next());
        body.addView(later, Ui.matchWrap());
    }

    private void brain() {
        body.addView(Ui.label(this, "Step 4 · Brain"));
        heading("Who should think?", 34);
        para("The brain reads the screen and decides each step. You can change it any time.");
        body.addView(Ui.space(this, 24));
        body.addView(choice(R.drawable.ic_desktop, "Computer apps", "Claude Desktop, Codex, Cursor or Antigravity on your PC or Mac. No API key.", v -> finishSetup("desktop")), Ui.matchWrap());
        body.addView(Ui.space(this, 10));
        body.addView(choice(R.drawable.ic_spark, "Cloud API", "Claude, OpenAI, Gemini, OpenRouter, Groq and more. Ask from your phone.", v -> finishSetup("cloud")), Ui.matchWrap());
        hint("Not sure? Computer apps work with the plan you already have, like Claude Pro or ChatGPT.");
    }

    private void done() {
        Motion.CheckView cv = new Motion.CheckView(this, true);
        body.addView(cv, new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 64)));
        cv.play();
        Motion.success(body);
        heading("You're set.", 40);
        para("Orca is ready. Give it a task from Home. It'll let you know in the notification bar when a task is done.");
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 5);
        body.addView(Ui.space(this, 32));
        primary("Open Orca", v -> finishSetup(null));
    }

    // ---------------------------------------------------------------- actions

    private void finishSetup(String brain) {
        prefs.putB("onboarded", true);
        if (brain != null) {
            prefs.setMode(brain);
            if (brain.equals("desktop") && AgentService.instance != null) { try { BridgeServer.start(this); } catch (Exception ignored) { } }
            startActivity(new Intent(this, BrainActivity.class).putExtra("tab", brain));
        }
        finish();
    }

    /** Opens Orca's own switch when Android allows it (fewer taps), else the Accessibility list. */
    public static void openAccessibility(Context c) {
        try {
            Intent i = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                    .putExtra(Intent.EXTRA_COMPONENT_NAME, new ComponentName(c, AgentService.class).flattenToString());
            if (Build.VERSION.SDK_INT >= 33 && i.resolveActivity(c.getPackageManager()) != null) { c.startActivity(i); return; }
        } catch (Exception ignored) { }
        c.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    // ---------------------------------------------------------------- builders

    private void heading(String s, int sp) {
        TextView h = Ui.display(this, s);
        h.setTextSize(sp);
        h.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 12));
        body.addView(h);
    }

    private void para(String s) { body.addView(Ui.text(this, s, 17, Ui.SOFT, false)); }

    private void bullet(String s) {
        LinearLayout r = Ui.row(this);
        r.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        r.setGravity(Gravity.TOP);
        ImageView ck = new ImageView(this);
        ck.setImageResource(R.drawable.ic_check);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18));
        lp.setMarginEnd(Ui.dp(this, 12));
        lp.topMargin = Ui.dp(this, 2);
        r.addView(ck, lp);
        r.addView(Ui.text(this, s, 15, Ui.SOFT, false), Ui.weight());
        body.addView(r);
    }

    private void primary(String s, View.OnClickListener l) {
        TextView b = Ui.primary(this, s);
        b.setOnClickListener(l);
        body.addView(b, Ui.matchWrap());
    }

    private void hint(String s) {
        TextView t = Ui.caption(this, s);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(this, 14), 0, 0);
        body.addView(t, Ui.matchWrap());
    }

    private View choice(int icon, String title, String sub, View.OnClickListener l) {
        LinearLayout c = Ui.row(this);
        c.setBackgroundResource(R.drawable.bg_card);
        c.setForeground(getDrawable(R.drawable.bg_ripple));
        c.setPadding(Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 14), Ui.dp(this, 18));
        ImageView ic = new ImageView(this);
        ic.setImageResource(icon);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 26));
        il.setMarginEnd(Ui.dp(this, 16));
        c.addView(ic, il);
        LinearLayout t = Ui.col(this);
        t.addView(Ui.headline(this, title));
        t.addView(Ui.caption(this, sub));
        c.addView(t, Ui.weight());
        ImageView ch = new ImageView(this);
        ch.setImageResource(R.drawable.ic_chevron);
        c.addView(ch);
        c.setOnClickListener(l);
        Motion.press(c);
        return c;
    }

    private View pad(View v, int topDp) {
        LinearLayout w = Ui.col(this);
        w.setPadding(0, Ui.dp(this, topDp), 0, 0);
        w.addView(v, Ui.matchWrap());
        return w;
    }
}
