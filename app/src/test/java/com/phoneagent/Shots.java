package com.phoneagent;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.io.FileOutputStream;

/** Renders screens to PNG (build/shots) so the UI can be looked at without a phone. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33, qualifiers = "w393dp-h852dp-xxhdpi")
public class Shots {
    static void save(Activity a, String name) throws Exception {
        ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS);
        View v = a.getWindow().getDecorView();
        int w = v.getWidth() > 0 ? v.getWidth() : 1179, h = v.getHeight() > 0 ? v.getHeight() : 2556;
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        a.getWindow().getDecorView().getBackground();
        if (a.getWindow().getDecorView().getBackground() == null) a.getWindow().getDecorView().setBackground(new Ui.Aura(a));
        v.draw(c);
        File dir = new File(System.getProperty("user.dir"), "build/shots");
        dir.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(dir, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }

    static void fakeApp(String pkg, String label, int color, String letter) {
        android.content.Context c = RuntimeEnvironment.getApplication();
        org.robolectric.shadows.ShadowPackageManager spm = org.robolectric.Shadows.shadowOf(c.getPackageManager());
        android.content.pm.PackageInfo pi = new android.content.pm.PackageInfo();
        pi.packageName = pkg;
        pi.applicationInfo = new android.content.pm.ApplicationInfo();
        pi.applicationInfo.packageName = pkg;
        pi.applicationInfo.name = label;
        spm.installPackage(pi);
        Bitmap b = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        cv.drawRoundRect(0, 0, 192, 192, 44, 44, p);
        p.setColor(0xFFFFFFFF);
        p.setTextSize(110);
        p.setTextAlign(android.graphics.Paint.Align.CENTER);
        p.setFakeBoldText(true);
        cv.drawText(letter, 96, 136, p);
        spm.setApplicationIcon(pkg, new android.graphics.drawable.BitmapDrawable(c.getResources(), b));
        android.content.pm.ResolveInfo ri = new android.content.pm.ResolveInfo();
        ri.activityInfo = new android.content.pm.ActivityInfo();
        ri.activityInfo.packageName = pkg;
        ri.activityInfo.name = pkg + ".Main";
        ri.activityInfo.applicationInfo = pi.applicationInfo;
        ri.nonLocalizedLabel = label;
        spm.addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), ri);
    }

    static void seed() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        fakeApp("com.google.android.youtube", "YouTube", 0xFFFF0033, "\u25B6");
        fakeApp("com.google.android.keep", "Keep Notes", 0xFFFBBC04, "K");
        fakeApp("com.google.android.deskclock", "Clock", 0xFF1A73E8, "C");
        MainActivity.testOnline = true;
        Prefs p = new Prefs(c);
        p.putB("onboarded", true);
        p.saveProvider("groq", "gsk_test", "openai/gpt-oss-120b", Providers.get("groq").baseUrl);
        p.setProvider("groq");
        if (SessionStore.list(c).isEmpty()) {
            String[][] rs = {{"Open notes app and write \"this is a test\"", "done", "com.google.android.keep"},
                    {"Open YouTube and type Mr Rogers", "done", "com.google.android.youtube"},
                    {"Open YouTube and type Mr brand", "error", "com.google.android.youtube"},
                    {"Remind me at 9pm to call mom", "done", ""}};
            for (String[] r : rs) {
                org.json.JSONObject s = SessionStore.create(c, r[0], "app", "test");
                SessionStore.step(c, s, "action", "Opened the app", null);
                SessionStore.step(c, s, "action", "Tapped the search field", null);
                SessionStore.step(c, s, "action", "Typed the text", null);
                if (r[1].equals("error")) SessionStore.step(c, s, "error", "Search field not found after the app updated", null);
                try { s.put("status", r[1]); if (!r[2].isEmpty()) s.put("app", r[2]); } catch (Exception ignored) { }
                SessionStore.save(c, s);
            }
        }
    }

    @Test public void home() throws Exception { seed(); Robolectric.setupService(AgentService.class).onServiceConnected(); save(Robolectric.buildActivity(MainActivity.class).setup().get(), "1_home"); }
    @Test public void sessions() throws Exception {
        seed();
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        a.show(1, false);
        save(a, "2_sessions");
    }
    @Test public void settings() throws Exception {
        seed();
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        a.show(2, false);
        save(a, "3_settings");
    }
    @Test public void session() throws Exception {
        seed();
        android.content.Context c = RuntimeEnvironment.getApplication();
        String id = SessionStore.list(c).get(0).optString("id");
        save(Robolectric.buildActivity(SessionActivity.class, new Intent(c, SessionActivity.class).putExtra("id", id)).setup().get(), "4_session");
    }
    @Test public void sessionRunning() throws Exception {
        seed();
        android.content.Context c = RuntimeEnvironment.getApplication();
        org.json.JSONObject s = SessionStore.create(c, "Open YouTube and search Mr Rogers", "app", "test");
        SessionStore.step(c, s, "user", "Open YouTube and search Mr Rogers", null);
        SessionStore.step(c, s, "action", "Opened YouTube", null);
        SessionStore.step(c, s, "action", "Tapped the search field", null);
        SessionStore.step(c, s, "action", "Typing \"Mr Rogers\"", null);
        save(Robolectric.buildActivity(SessionActivity.class, new Intent(c, SessionActivity.class).putExtra("id", s.optString("id"))).setup().get(), "4b_running");
    }
    @Test public void settingsSections() throws Exception {
        seed();
        android.content.Context c = RuntimeEnvironment.getApplication();
        for (String sec : new String[]{"apps", "safety", "history", "bar", "about", "permissions"})
            save(Robolectric.buildActivity(SettingsActivity.class, new Intent(c, SettingsActivity.class).putExtra("section", sec)).setup().get(), "7_set_" + sec);
    }
    @Test public void island() throws Exception {
        seed();
        AgentService svc = Robolectric.setupService(AgentService.class);
        Overlay o = new Overlay(svc);
        java.lang.reflect.Field f = Overlay.class.getDeclaredField("island");
        f.setAccessible(true);
        String[] names = {"thinking", "executing", "card", "done"};
        Bitmap sheet = Bitmap.createBitmap(1179, 4 * 330, Bitmap.Config.ARGB_8888);
        Canvas sc = new Canvas(sheet);
        sc.drawColor(0xFFF4FAF5);
        for (int i = 0; i < 4; i++) {
            if (i == 0) o.thinking("Deciding");
            if (i == 1) { o.setApp("com.google.android.youtube"); o.executing("Orca", "Tapping the search field", 0.6f); }
            if (i == 2) { new Thread(() -> { try { o.confirm("Send this message to Mom?"); } catch (Exception ignored) { } }).start(); Thread.sleep(200); }
            if (i == 3) o.done("Done · 4 steps", true);
            ShadowLooper.idleMainLooper(i == 3 ? 1 : 3, java.util.concurrent.TimeUnit.SECONDS);
            View v = (View) f.get(o);
            v.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(330, View.MeasureSpec.EXACTLY));
            v.layout(0, 0, 1179, 330);
            sc.save();
            sc.translate(0, i * 330);
            v.draw(sc);
            sc.restore();
        }
        File dir = new File(System.getProperty("user.dir"), "build/shots");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, "8_island.png"))) { sheet.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }
    @Test public void aIslandOffline() throws Exception {
        seed();
        AgentService svc = Robolectric.setupService(AgentService.class);
        Overlay o = new Overlay(svc);
        java.lang.reflect.Field f = Overlay.class.getDeclaredField("island");
        f.setAccessible(true);
        Bitmap sheet = Bitmap.createBitmap(1179, 4 * 330, Bitmap.Config.ARGB_8888);
        Canvas sc = new Canvas(sheet);
        sc.drawColor(0xFFF0F1F4);
        Net.testOnline = false;
        Net.online = false;
        AgentService.running = true;                  // as during a real task
        try {
            for (int i = 0; i < 4; i++) {
                if (i == 0) { o.plan(1, 5); o.executing("Orca", "Opening Notes", -1); }
                if (i == 1) { new Thread(() -> { try { o.waitForInternet(svc, 3000); } catch (Exception ignored) { } }).start(); Thread.sleep(250); }
                if (i == 2) { java.lang.reflect.Method m = Overlay.class.getDeclaredMethod("stopConfirm", boolean.class); m.setAccessible(true); m.invoke(o, true); }
                if (i == 3) o.done("No internet connection", false);
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
                ShadowLooper.idleMainLooper(i == 3 ? 1 : 3, java.util.concurrent.TimeUnit.SECONDS);
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
                View v = (View) f.get(o);
                if (v == null) { System.err.println("LOOPER paused=" + org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).isPaused() + " thread=" + Thread.currentThread().getName()); java.lang.reflect.Field fst = Overlay.class.getDeclaredField("state"); fst.setAccessible(true); throw new AssertionError("island missing at state " + i + " st=" + fst.get(o)); }
                v.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(330, View.MeasureSpec.EXACTLY));
                v.layout(0, 0, 1179, 330);
                sc.save(); sc.translate(0, i * 330); v.draw(sc); sc.restore();
            }
            File dir = new File(System.getProperty("user.dir"), "build/shots");
            dir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(new File(dir, "13a_island_offline.png"))) { sheet.compress(Bitmap.CompressFormat.PNG, 100, out); }

            // the task glow around a screen, island on top
            Bitmap g = Bitmap.createBitmap(1179, 2556, Bitmap.Config.ARGB_8888);
            Canvas gc = new Canvas(g);
            gc.drawBitmap(fakeScreen(), 0, 0, null);
            EdgeGlow glow = new EdgeGlow(svc);
            glow.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY));
            glow.layout(0, 0, 1179, 2556);
            glow.start();
            for (int i = 0; i < 4; i++) { Thread.sleep(500); ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS); }
            glow.draw(gc);
            o.plan(2, 5);
            o.executing("Orca", "Typing the note", -1);
            ShadowLooper.idleMainLooper(3, java.util.concurrent.TimeUnit.SECONDS);
            View v = (View) f.get(o);
            v.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(330, View.MeasureSpec.EXACTLY));
            v.layout(0, 0, 1179, 330);
            v.draw(gc);
            try (FileOutputStream out = new FileOutputStream(new File(dir, "13b_task_glow.png"))) { g.compress(Bitmap.CompressFormat.PNG, 100, out); }

            // offline pill in the assistant
            AssistantPanel ap = new AssistantPanel(svc);
            ap.open();
            ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
            java.lang.reflect.Field fp = AssistantPanel.class.getDeclaredField("panel");
            fp.setAccessible(true);
            Bitmap a = Bitmap.createBitmap(1179, 2556, Bitmap.Config.ARGB_8888);
            Canvas ac = new Canvas(a);
            ac.drawBitmap(fakeScreen(), 0, 0, null);
            drawPanel((View) fp.get(ap), ac, 0);
            try (FileOutputStream out = new FileOutputStream(new File(dir, "13c_assist_offline.png"))) { a.compress(Bitmap.CompressFormat.PNG, 100, out); }
        } finally { Net.testOnline = null; Net.online = true; AgentService.running = false; }
    }
    @Test public void sessionReplied() throws Exception {
        seed();
        android.content.Context c = RuntimeEnvironment.getApplication();
        org.json.JSONObject s = SessionStore.create(c, "Open telebirr", "app", "openai/gpt-oss-120b");
        SessionStore.step(c, s, "user", "Open telebirr", null);
        SessionStore.step(c, s, "reply", "Telebirr is installed but restricted in Orca. You can allow it in Orca → Settings → Apps.", null);
        SessionStore.step(c, s, "user", "ok open youtube instead", null);
        SessionStore.step(c, s, "action", "Opening YouTube", null);
        SessionStore.step(c, s, "result", "YouTube is open.", null);
        try { s.put("status", "done"); s.put("app", "com.google.android.youtube"); } catch (Exception ignored) { }
        SessionStore.save(c, s);
        save(Robolectric.buildActivity(SessionActivity.class, new Intent(c, SessionActivity.class).putExtra("id", s.optString("id"))).setup().get(), "4c_replied");
    }
    @Test public void askAndPrivate() throws Exception {
        seed();
        AgentService svc = Robolectric.setupService(AgentService.class);
        Overlay o = new Overlay(svc);
        java.lang.reflect.Field fi = Overlay.class.getDeclaredField("island");
        java.lang.reflect.Field fa = Overlay.class.getDeclaredField("askView");
        fi.setAccessible(true); fa.setAccessible(true);
        new Thread(() -> { try { o.ask("Which song should I search for on YouTube?", "e.g. Teddy Afro – Tikur Sew", true, false); } catch (Exception ignored) { } }).start();
        Thread.sleep(300);
        ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS);
        View sheet = (View) fa.get(o);
        Bitmap b = Bitmap.createBitmap(1179, 2556, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFFEDEDED);
        sheet.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.AT_MOST));
        sheet.layout(0, 0, 1179, sheet.getMeasuredHeight());
        c.save(); c.translate(0, 2556 - sheet.getMeasuredHeight()); sheet.draw(c); c.restore();
        Overlay o2 = new Overlay(svc);
        new Thread(() -> { try { o2.privateHandoff("telebirr PIN"); } catch (Exception ignored) { } }).start();
        Thread.sleep(300);
        ShadowLooper.idleMainLooper(3, java.util.concurrent.TimeUnit.SECONDS);
        View isl = (View) fi.get(o2);
        isl.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.EXACTLY));
        isl.layout(0, 0, 1179, 700);
        isl.draw(c);
        File dir = new File(System.getProperty("user.dir"), "build/shots");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, "9_ask.png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }
    @Test public void onboardingApps() throws Exception {
        seed();
        OnboardingActivity a = Robolectric.buildActivity(OnboardingActivity.class).setup().get();
        java.lang.reflect.Method next = OnboardingActivity.class.getDeclaredMethod("next");
        next.setAccessible(true);
        next.invoke(a);
        save(a, "5b_onb_apps");
        save(Robolectric.buildActivity(SettingsActivity.class, new Intent(RuntimeEnvironment.getApplication(), SettingsActivity.class).putExtra("section", "sensitive")).setup().get(), "7_set_sensitive");
    }
    @Test @Config(qualifiers = "w393dp-h470dp-xxhdpi") public void homeKeyboard() throws Exception {
        seed(); Robolectric.setupService(AgentService.class).onServiceConnected();
        save(Robolectric.buildActivity(MainActivity.class).setup().get(), "1b_home_keyboard");
    }
    @Test public void modelPicker() throws Exception {
        seed();
        android.content.Context c = RuntimeEnvironment.getApplication();
        Prefs p = new Prefs(c);
        long now = System.currentTimeMillis();
        String[][] ms = {{"openai/gpt-oss-120b", "ok", "420"}, {"llama-3.3-70b-versatile", "ok", "310"}, {"moonshotai/kimi-k2-instruct", "ok", "690"},
                {"qwen/qwen3-32b", "busy", "0"}, {"openai/gpt-oss-20b", "ok", "260"}, {"meta-llama/llama-4-scout-17b-16e-instruct", "unchecked", "0"},
                {"llama-3.1-8b-instant", "bad", "0"}, {"deepseek-r1-distill-llama-70b", "bad", "0"}};
        org.json.JSONObject cache = new org.json.JSONObject();
        java.util.List<Providers.ModelInfo> list = new java.util.ArrayList<>();
        for (String[] m : ms) {
            Providers.ModelInfo mi = new Providers.ModelInfo();
            mi.id = m[0]; mi.label = m[0]; mi.context = 131072; mi.tools = true;
            list.add(mi);
            if (!m[1].equals("unchecked")) cache.put("groq|" + m[0], new org.json.JSONObject().put("state", m[1]).put("ms", Long.parseLong(m[2])).put("at", now)
                    .put("reason", m[1].equals("busy") ? "Busy right now (rate limit)" : m[0].startsWith("deepseek") ? "Retired by the provider" : "Can't use tools, Orca needs them"));
        }
        p.putS("ping_cache", cache.toString());
        java.lang.reflect.Field f = ModelPicker.class.getDeclaredField("LISTS");
        f.setAccessible(true);
        ((java.util.Map<String, java.util.List<Providers.ModelInfo>>) f.get(null)).put("groq", list);
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        ModelPicker.show(a, null);
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
        android.app.Dialog d = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        View v = d.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(1179, 2556, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        cv.drawColor(0xFF7A7F7B);
        v.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.AT_MOST));
        v.layout(0, 0, 1179, v.getMeasuredHeight());
        cv.translate(0, 2556 - v.getMeasuredHeight());
        v.draw(cv);
        File dir = new File(System.getProperty("user.dir"), "build/shots");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, "1c_models.png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }
    @Test public void latexSession() throws Exception {
        seed();
        android.content.Context c = RuntimeEnvironment.getApplication();
        org.json.JSONObject s = SessionStore.create(c, "Solve x^2 - 5x + 6 = 0", "app", "groq");
        SessionStore.step(c, s, "user", "Solve x^2 - 5x + 6 = 0 and explain", null);
        SessionStore.step(c, s, "reply", "**Quadratic formula.** For $ax^2+bx+c=0$:\n\n\\[ x = \\frac{-b \\pm \\sqrt{b^2-4ac}}{2a} \\]\n\nHere $a=1$, $b=-5$, $c=6$, so the discriminant is \\(\\Delta = 25-24 = 1\\).\n\n"
                + "1. $x_1 = \\frac{5+1}{2} = 3$\n2. $x_2 = \\frac{5-1}{2} = 2$\n\n\\begin{align} x^2-5x+6 &= (x-2)(x-3) \\\\ &= 0 \\end{align}\n\n"
                + "| Root | Check |\n|---|---|\n| 2 | 4-10+6=0 |\n| 3 | 9-15+6=0 |\n\nIt costs $5 and $10 — `code $x$` stays as code. A broken one: $\\frac{1}{$", null);
        try { s.put("status", "idle"); } catch (Exception ignored) { }
        SessionStore.save(c, s);
        save(Robolectric.buildActivity(SessionActivity.class, new Intent(c, SessionActivity.class).putExtra("id", s.optString("id"))).setup().get(), "4d_latex");
        if (Rich.lastError != null) { System.err.println("LATEX ERROR"); Rich.lastError.printStackTrace(); }
    }
    @Test public void codeSession() throws Exception {
        android.content.Context c = RuntimeEnvironment.getApplication();
        org.json.JSONObject s = SessionStore.create(c, "How do I reverse a list in Python?", "assistant", "groq");
        s.put("kind", "chat").put("app", "com.google.android.youtube");
        SessionStore.step(c, s, "user", "How do I reverse a list in Python?", null);
        SessionStore.step(c, s, "reply", "Two easy ways — **slicing** makes a copy, `reverse()` changes it in place:\n\n```python\nnums = [1, 2, 3, 4]\n# new list, original untouched\nbackwards = nums[::-1]\nnums.reverse()  # in place\nprint(backwards, \"done\")\n```\n\nFor any iterable use `reversed(x)`. Run it:\n\n```bash\npython3 rev.py\n```", null);
        SessionStore.step(c, s, "user", "And in JavaScript?", null);
        SessionStore.step(c, s, "reply", "Same idea — `toReversed()` copies:\n\n```js\nconst a = [1, 2, 3];\nconst b = a.toReversed(); // [3, 2, 1]\n```", null);
        SessionStore.step(c, s, "offer", "Open YouTube and search JavaScript array methods", null);
        s.put("status", "idle");
        SessionStore.save(c, s);
        SessionActivity a = Robolectric.buildActivity(SessionActivity.class, new Intent(c, SessionActivity.class).putExtra("id", s.optString("id"))).setup().get();
        save(a, "4e_code");
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        m.show(1, false);
        save(m, "4f_list");
    }
    @Test public void assistantPanel() throws Exception {
        seed();
        AgentService svc = Robolectric.setupService(AgentService.class);
        svc.onServiceConnected();
        AssistantPanel ap = new AssistantPanel(svc);
        ap.open();
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
        java.lang.reflect.Field fa = AssistantPanel.class.getDeclaredField("atts");
        fa.setAccessible(true);
        @SuppressWarnings("unchecked") java.util.List<Attach> atts = (java.util.List<Attach>) fa.get(ap);
        Bitmap photo = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888);
        new Canvas(photo).drawColor(0xFF4FA3E8);
        atts.add(new Attach("photo", photo));
        AgentService.Snap sn = new AgentService.Snap();
        sn.pkg = "com.google.android.youtube";
        sn.text = "x";
        sn.crop = true;
        AgentService.Shot shot = new AgentService.Shot();
        shot.bitmap = fakeScreen();
        sn.shot = CircleSelect.crop(shot, new android.graphics.Rect(200, 700, 1000, 1100));
        atts.add(Attach.fromSnap(sn));
        AgentService.Snap whole = new AgentService.Snap();
        whole.pkg = "com.android.chrome"; whole.text = "y";
        whole.shot = shot;
        atts.add(Attach.fromSnap(whole));
        java.lang.reflect.Method ra = AssistantPanel.class.getDeclaredMethod("renderAttach");
        ra.setAccessible(true);
        ra.invoke(ap);
        java.lang.reflect.Method ss = AssistantPanel.class.getDeclaredMethod("syncSend");
        ss.setAccessible(true);
        ss.invoke(ap);
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
        java.lang.reflect.Field fp = AssistantPanel.class.getDeclaredField("panel");
        java.lang.reflect.Field fm = AssistantPanel.class.getDeclaredField("messages");
        java.lang.reflect.Field fl = AssistantPanel.class.getDeclaredField("lastAnswer");
        java.lang.reflect.Field ft = AssistantPanel.class.getDeclaredField("pendingTask");
        for (java.lang.reflect.Field f : new java.lang.reflect.Field[]{fp, fm, fl, ft}) f.setAccessible(true);
        Bitmap sheet = Bitmap.createBitmap(1179 * 2 + 40, 2556, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(sheet);
        cv.drawColor(0xFF2B3A55);
        drawPanel((View) fp.get(ap), cv, 0);
        atts.clear();
        ra.invoke(ap);
        org.json.JSONArray msgs = (org.json.JSONArray) fm.get(ap);
        msgs.put(new org.json.JSONObject().put("role", "user").put("content", new org.json.JSONArray()
                .put(new org.json.JSONObject().put("type", "text").put("text", "The user's screen (YouTube), read from the accessibility tree: ..."))
                .put(new org.json.JSONObject().put("type", "text").put("text", "What's the formula on this slide?"))));
        String ans = "It's the **Pythagorean theorem**: $a^2 + b^2 = c^2$, so the hypotenuse is\n\n$$c = \\sqrt{a^2+b^2}$$\n\nWith $a=3$, $b=4$ you get $c=5$.";
        msgs.put(new org.json.JSONObject().put("role", "assistant").put("content", new org.json.JSONArray().put(new org.json.JSONObject().put("type", "text").put("text", ans))));
        fl.set(ap, ans);
        ft.set(ap, "Open YouTube and search Pythagorean theorem proof");
        java.lang.reflect.Method rc = AssistantPanel.class.getDeclaredMethod("renderConvo");
        java.lang.reflect.Method rch = AssistantPanel.class.getDeclaredMethod("renderChips");
        rc.setAccessible(true); rch.setAccessible(true);
        rch.invoke(ap); rc.invoke(ap);
        for (int i = 0; i < 6; i++) { Thread.sleep(400); ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS); }
        drawPanel((View) fp.get(ap), cv, 1179 + 40);
        File dir = new File(System.getProperty("user.dir"), "build/shots");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, "10_assistant.png"))) { sheet.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }
    @Test public void schedules() throws Exception {
        android.content.Context c = RuntimeEnvironment.getApplication();
        save(Robolectric.buildActivity(ScheduleActivity.class).setup().get(), "12a_sched_empty");
        Schedules.tool(c, new org.json.JSONObject().put("goal", "Open Weather and read me today's forecast").put("when", "daily at 7:30").put("locked", "alarm"));
        Schedules.tool(c, new org.json.JSONObject().put("goal", "Check Gmail and tell me if anything urgent came in").put("when", "every 2h").put("quiet", true).put("locked", "unlock"));
        Schedules.tool(c, new org.json.JSONObject().put("goal", "Open Spotify and play my focus playlist").put("when", "weekdays at 9:00"));
        Schedules.tool(c, new org.json.JSONObject().put("goal", "Open Calendar and summarise my week ahead").put("when", "sun at 19:00"));
        org.json.JSONArray a = Schedules.all(c);
        String sp = a.getJSONObject(2).getString("id");
        Schedules.setOn(c, a.getJSONObject(3).getString("id"), false);
        org.json.JSONObject ses = SessionStore.create(c, "Open Spotify and play my focus playlist", "schedule", "groq");
        ses.put("status", "done");
        SessionStore.save(c, ses);
        Schedules.recordRun(c, sp, ses.getString("id"));
        save(Robolectric.buildActivity(ScheduleActivity.class).setup().get(), "12b_sched_list");
        String wid = a.getJSONObject(0).getString("id");
        org.json.JSONObject w = Schedules.get(c, wid);
        w.put("kind", "weekly").put("days", new org.json.JSONArray().put(java.util.Calendar.MONDAY).put(java.util.Calendar.WEDNESDAY).put(java.util.Calendar.FRIDAY)).put("theme", "midnight");
        Schedules.put(c, w);
        ScheduleActivity ed = Robolectric.buildActivity(ScheduleActivity.class, new Intent(c, ScheduleActivity.class).putExtra("edit", wid)).setup().get();
        save(ed, "12c_sched_edit");
        java.lang.reflect.Field fs = ScheduleActivity.class.getDeclaredField("scroll");
        fs.setAccessible(true);
        android.widget.ScrollView sv = (android.widget.ScrollView) fs.get(ed);
        sv.scrollTo(0, 1650);
        save(ed, "12d_sched_edit2");
        for (String th : new String[]{"midnight", "sunrise", "ocean"}) {
            org.json.JSONObject pv = new org.json.JSONObject(w.toString()).put("theme", th).put("sound", "silent").put("vibrate", false);
            save(Robolectric.buildActivity(ScheduleAlarmActivity.class, new Intent(c, ScheduleAlarmActivity.class).putExtra("preview", pv.toString())).setup().get(), "12e_alarm_" + th);
        }
        org.json.JSONObject chat = SessionStore.create(c, "Remind me every morning to check the weather", "assistant", "groq");
        chat.put("kind", "chat").put("status", "idle");
        SessionStore.step(c, chat, "user", "Every morning at 7:30, read me the weather", null);
        SessionStore.step(c, chat, "reply", "Done — I'll do that every day at 7:30.", null);
        SessionStore.step(c, chat, "scheduled", wid, null);
        SessionStore.save(c, chat);
        save(Robolectric.buildActivity(SessionActivity.class, new Intent(c, SessionActivity.class).putExtra("id", chat.getString("id"))).setup().get(), "12f_sched_card");
    }
    /** A fake app screen to circle on. */
    static Bitmap fakeScreen() {
        Bitmap b = Bitmap.createBitmap(1179, 2556, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFFFFFFFF);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFF2F2F2); c.drawRect(0, 0, 1179, 300, p);
        p.setColor(0xFF222222); p.setTextSize(64); p.setFakeBoldText(true); c.drawText("SneakerHub", 60, 220, p);
        p.setColor(0xFFF6E7D8); c.drawRoundRect(60, 360, 1119, 1260, 40, 40, p);
        p.setColor(0xFFE4572E); c.drawRoundRect(230, 820, 960, 1010, 120, 120, p);       // a "shoe"
        p.setColor(0xFFFFFFFF); c.drawRoundRect(200, 980, 990, 1060, 30, 30, p);
        p.setColor(0xFF29335C); c.drawCircle(420, 820, 90, p);
        p.setColor(0xFF222222); p.setTextSize(58); c.drawText("Retro Runner 2", 60, 1380, p);
        p.setFakeBoldText(false); p.setTextSize(46); p.setColor(0xFF666666); c.drawText("$89.99  ·  Free delivery", 60, 1460, p);
        p.setColor(0xFFE8E8E8);
        for (int i = 0; i < 9; i++) c.drawRoundRect(60, 1560 + i * 90, 1119 - (i % 3) * 180, 1600 + i * 90, 18, 18, p);
        return b;
    }
    @Test public void circleSelect() throws Exception {
        seed();
        AgentService svc = Robolectric.setupService(AgentService.class);
        svc.onServiceConnected();
        AssistantPanel ap = new AssistantPanel(svc);
        ap.open();
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
        java.lang.reflect.Field fp = AssistantPanel.class.getDeclaredField("panel");
        fp.setAccessible(true);
        Bitmap sheet = Bitmap.createBitmap(1179 * 3 + 80, 2556, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(sheet);
        cv.drawColor(0xFFFFFFFF);

        // 1) drawing straight on the screen around the open assistant (no button first)
        Bitmap screen = fakeScreen();
        cv.drawBitmap(screen, 0, 0, null);
        View panel = (View) fp.get(ap);
        panel.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY));
        panel.layout(0, 0, 1179, 2556);
        View draw = ((android.view.ViewGroup) panel).getChildAt(0);
        long t = android.os.SystemClock.uptimeMillis();
        draw.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, 600, 640, 0));
        for (int i = 1; i <= 34; i++) {
            double a = -Math.PI / 2 + i * (2.1 * Math.PI / 34);
            float x = (float) (595 + 440 * Math.cos(a)), y = (float) (930 + 300 * Math.sin(a));
            draw.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t + i * 16, android.view.MotionEvent.ACTION_MOVE, x, y, 0));
        }
        panel.draw(cv);
        draw.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t + 700, android.view.MotionEvent.ACTION_CANCEL, 600, 640, 0));

        // 2) the screen freezes with that stroke already selected; the cut-out is in the tray
        AgentService.Snap sn = new AgentService.Snap();
        sn.pkg = "com.android.chrome";
        sn.text = "SneakerHub Retro Runner 2 $89.99";
        AgentService.Shot shot = new AgentService.Shot();
        shot.bitmap = screen;
        sn.shot = shot;
        ap.startCircle(sn, new android.graphics.RectF(145, 620, 1045, 1240));
        java.lang.reflect.Field fs = AssistantPanel.class.getDeclaredField("selector");
        fs.setAccessible(true);
        CircleSelect sel = (CircleSelect) fs.get(ap);
        View root = sel.rootView();
        root.setAlpha(1f);
        root.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 1179, 2556);
        for (int i = 0; i < 4; i++) { Thread.sleep(150); ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS); }
        java.lang.reflect.Field fa = AssistantPanel.class.getDeclaredField("atts");
        fa.setAccessible(true);
        java.util.List<?> atts = (java.util.List<?>) fa.get(ap);
        org.junit.Assert.assertEquals("crop attached", 1, atts.size());
        org.junit.Assert.assertEquals("crop", ((Attach) atts.get(0)).kind);
        root.setAlpha(1f);
        cv.save(); cv.translate(1179 + 40, 0); root.draw(cv); cv.restore();
        drawPanel((View) fp.get(ap), cv, 1179 + 40);

        // 3) + menu over the screen
        java.lang.reflect.Method cs = AssistantPanel.class.getDeclaredMethod("closeSelector");
        cs.setAccessible(true);
        cs.invoke(ap);
        java.lang.reflect.Method tm = AssistantPanel.class.getDeclaredMethod("toggleMenu");
        tm.setAccessible(true);
        tm.invoke(ap);
        for (int i = 0; i < 3; i++) { Thread.sleep(120); ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS); }
        cv.save(); cv.translate(2 * (1179 + 40), 0); cv.drawBitmap(screen, 0, 0, null); cv.restore();
        drawPanel((View) fp.get(ap), cv, 2 * (1179 + 40));
        File dir = new File(System.getProperty("user.dir"), "build/shots");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, "11_circle.png"))) { sheet.compress(Bitmap.CompressFormat.PNG, 100, out); }

        // 4) minimized bubble being dragged onto the × (picture-in-picture style)
        tm.invoke(ap);
        ap.minimize();
        java.lang.reflect.Method st = AssistantPanel.class.getDeclaredMethod("showTrash");
        st.setAccessible(true);
        st.invoke(ap);
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
        java.lang.reflect.Field ft = AssistantPanel.class.getDeclaredField("trash");
        ft.setAccessible(true);
        java.lang.reflect.Field fb = AssistantPanel.class.getDeclaredField("bubble");
        fb.setAccessible(true);
        View trash = (View) ft.get(ap), bubble = (View) fb.get(ap);
        trash.setAlpha(1f);
        Bitmap b2 = Bitmap.createBitmap(1179, 2556, Bitmap.Config.ARGB_8888);
        Canvas c2 = new Canvas(b2);
        c2.drawBitmap(screen, 0, 0, null);
        int th = (int) (220 * 3);
        trash.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(th, View.MeasureSpec.EXACTLY));
        trash.layout(0, 0, 1179, th);
        java.lang.reflect.Field fc = AssistantPanel.class.getDeclaredField("trashCircle");
        fc.setAccessible(true);
        View circle = (View) fc.get(ap);
        circle.setTranslationY(0);
        circle.setScaleX(1.25f); circle.setScaleY(1.25f);
        c2.save(); c2.translate(0, 2556 - th); trash.draw(c2); c2.restore();
        bubble.setAlpha(1f); bubble.setScaleX(1f); bubble.setScaleY(1f);
        bubble.measure(View.MeasureSpec.makeMeasureSpec(168, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(168, View.MeasureSpec.EXACTLY));
        bubble.layout(0, 0, 168, 168);
        c2.save(); c2.translate(1179 / 2f - 84, 2556 - 168 - 96 - 84); bubble.draw(c2); c2.restore();
        try (FileOutputStream out = new FileOutputStream(new File(dir, "11b_trash.png"))) { b2.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }
    static void drawPanel(View v, Canvas cv, int x) {
        v.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.AT_MOST));
        v.layout(0, 0, 1179, v.getMeasuredHeight());
        int y = v.getMeasuredHeight() >= 2500 ? 0 : 2556 - v.getMeasuredHeight() - 40;
        cv.save(); cv.translate(x, y); v.draw(cv); cv.restore();
    }
    @Test public void onboarding() throws Exception { save(Robolectric.buildActivity(OnboardingActivity.class).setup().get(), "5_onboarding"); }
    @Test public void computers() throws Exception {
        seed();
        android.content.Context c = RuntimeEnvironment.getApplication();
        AgentService svc = Robolectric.setupService(AgentService.class);
        svc.onServiceConnected();
        Prefs p = new Prefs(c);
        p.setMode("desktop");
        org.json.JSONArray list = new org.json.JSONArray();
        list.put(new org.json.JSONObject().put("token", "a").put("pc", "DESKTOP-7Q2K").put("app", "Codex")
                .put("apps", new org.json.JSONArray().put("Codex").put("Cursor")).put("added", 1).put("seen", System.currentTimeMillis() - 120_000));
        list.put(new org.json.JSONObject().put("token", "b").put("pc", "Abel's MacBook Air").put("app", "Claude Desktop")
                .put("apps", new org.json.JSONArray().put("Claude Desktop").put("Antigravity")).put("added", 1).put("seen", System.currentTimeMillis() - 3 * 86_400_000L));
        p.putComputers(list);
        BridgeServer.start(c);
        try {
            BrainActivity a = Robolectric.buildActivity(BrainActivity.class, new Intent(c, BrainActivity.class).putExtra("tab", "desktop")).setup().get();
            save(a, "14a_computers");
            java.lang.reflect.Method m = BrainActivity.class.getDeclaredMethod("connectSheet");
            m.setAccessible(true);
            m.invoke(a);
            ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
            java.lang.reflect.Field fs = BrainActivity.class.getDeclaredField("sheet");
            fs.setAccessible(true);
            android.app.Dialog d = (android.app.Dialog) fs.get(a);
            View dv = d.getWindow().getDecorView();
            Bitmap b = Bitmap.createBitmap(1179, 2556, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            a.getWindow().getDecorView().draw(cv);
            cv.drawColor(0x99000000);
            dv.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.AT_MOST));
            dv.layout(0, 0, 1179, dv.getMeasuredHeight());
            cv.save(); cv.translate(0, 2556 - dv.getMeasuredHeight()); dv.draw(cv); cv.restore();
            File dir = new File(System.getProperty("user.dir"), "build/shots");
            dir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(new File(dir, "14b_connect.png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
            d.dismiss();
        } finally { BridgeServer.stop(); p.setMode("cloud"); }
    }
    @Test public void brain() throws Exception { seed(); save(Robolectric.buildActivity(BrainActivity.class).setup().get(), "6_brain"); }
}
