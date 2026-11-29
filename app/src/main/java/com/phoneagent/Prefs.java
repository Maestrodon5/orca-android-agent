package com.phoneagent;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.Intent;

import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** All user settings in one place, with safe defaults. */
public final class Prefs {
    private final SharedPreferences p;
    private final Context ctx;

    public Prefs(Context c) {
        ctx = c.getApplicationContext();
        p = ctx.getSharedPreferences("agent", Context.MODE_PRIVATE);
        migrate();
    }

    public SharedPreferences raw() { return p; }

    // ---------------------------------------------------------------- brain
    public String mode() { return p.getString("mode", "cloud"); }              // cloud | desktop
    public void setMode(String m) { p.edit().putString("mode", m).apply(); }
    public String provider() { return p.getString("provider", "anthropic"); }
    public void setProvider(String id) { p.edit().putString("provider", id).apply(); }
    public String key(String id) { return p.getString("key_" + id, ""); }
    public String model(String id) { return p.getString("model_" + id, ""); }
    public String baseUrl(String id) { return p.getString("base_" + id, Providers.get(id).baseUrl); }
    public void saveProvider(String id, String key, String model, String base) {
        p.edit().putString("key_" + id, key).putString("model_" + id, model).putString("base_" + id, base).apply();
    }
    public boolean brainReady() {
        Providers.Preset pr = Providers.get(provider());
        return !model(pr.id).isEmpty() && (!pr.needsKey || !key(pr.id).isEmpty()) && !baseUrl(pr.id).isEmpty();
    }
    public Providers.Client client() {
        String id = provider();
        return Providers.client(Providers.get(id), baseUrl(id), key(id), model(id));
    }
    public String brainLabel() { return Providers.get(provider()).name + " · " + model(provider()); }

    /** True when the user picked Claude Desktop as the brain. */
    public boolean desktopMode() { return mode().equals("desktop"); }
    /** Paired computers: [{token, pc, app, apps:[…], added, seen}] (migrates the old token/name sets). */
    public synchronized org.json.JSONArray computers() {
        try {
            String raw = p.getString("computers", null);
            if (raw != null) return new org.json.JSONArray(raw);
            org.json.JSONArray a = new org.json.JSONArray();
            java.util.List<String> names = new java.util.ArrayList<>(set("paired_names"));
            int i = 0;
            for (String t : set("paired_tokens")) {
                String pc = i < names.size() ? names.get(i) : "Computer";
                a.put(new org.json.JSONObject().put("token", t).put("pc", pc).put("app", "Claude Desktop")
                        .put("apps", new org.json.JSONArray().put("Claude Desktop")).put("added", System.currentTimeMillis()).put("seen", 0));
                i++;
            }
            putComputers(a);
            return a;
        } catch (Exception e) { return new org.json.JSONArray(); }
    }
    public synchronized void putComputers(org.json.JSONArray a) { p.edit().putString("computers", a.toString()).apply(); }
    public synchronized void removeComputer(String token) {
        org.json.JSONArray a = computers(), out = new org.json.JSONArray();
        for (int i = 0; i < a.length(); i++) if (!a.optJSONObject(i).optString("token").equals(token)) out.put(a.optJSONObject(i));
        putComputers(out);
    }
    public Set<String> pairedPcs() {
        Set<String> s = new java.util.LinkedHashSet<>();
        org.json.JSONArray a = computers();
        for (int i = 0; i < a.length(); i++) s.add(a.optJSONObject(i).optString("pc"));
        return s;
    }
    public boolean desktopPaired() { return computers().length() > 0; }
    public void forgetPcs() { p.edit().remove("paired_names").remove("paired_tokens").putString("computers", "[]").apply(); }

    /** 6-digit code for "Connect a computer": pairs without a tap for 10 minutes. */
    public String newConnectCode() {
        String c = String.valueOf(100000 + new SecureRandom().nextInt(900000));
        p.edit().putString("connect_code", c).putLong("connect_until", System.currentTimeMillis() + 10 * 60_000L).apply();
        return c;
    }
    public String activeConnectCode() {
        String c = p.getString("connect_code", null);
        return c != null && System.currentTimeMillis() < p.getLong("connect_until", 0) ? c : null;
    }
    public long connectCodeLeftMs() { return Math.max(0, p.getLong("connect_until", 0) - System.currentTimeMillis()); }
    public void clearConnectCode() { p.edit().remove("connect_code").remove("connect_until").apply(); }

    /** One line describing the current brain, for Home and Settings. */
    public String brainTitle() {
        if (desktopMode()) return "Computer apps";
        return brainReady() ? Providers.get(provider()).name : "Not set up";
    }
    public String brainSubtitle() {
        if (desktopMode()) {
            if (!BridgeServer.isRunning()) return "Bridge is off";
            long s = BridgeServer.secondsSinceSeen();
            if (s >= 0 && s < 90) return "Connected · " + String.join(", ", pairedPcs());
            return desktopPaired() ? "Waiting for " + String.join(", ", pairedPcs()) : "Waiting for your PC to pair";
        }
        return brainReady() ? model(provider()) : "Pick a provider and model";
    }

    // ---------------------------------------------------------------- bridge
    public String pairingCode() {
        String c = p.getString("token", null);
        if (c == null) {
            c = String.valueOf(100000 + new SecureRandom().nextInt(900000));
            p.edit().putString("token", c).apply();
        }
        return c;
    }
    public void resetPairingCode() { p.edit().remove("token").apply(); }

    // ---------------------------------------------------------------- apps
    public boolean allowListMode() { return p.getString("apps_mode", "block").equals("allow"); }
    public void setAllowListMode(boolean allow) { p.edit().putString("apps_mode", allow ? "allow" : "block").apply(); }
    public Set<String> set(String k) { return new HashSet<>(p.getStringSet(k, new HashSet<>())); }
    public void putSet(String k, Set<String> v) { p.edit().putStringSet(k, v).apply(); }
    public Set<String> blocked() { return set("apps_blocked"); }
    public Set<String> allowed() { return set("apps_allowed"); }
    public Set<String> askFirst() { return set("apps_ask"); }

    /** Is Orca allowed to act inside this package? Its own app and the launcher are always fine. */
    public boolean appAllowed(String pkg) {
        if (pkg == null || pkg.equals(ctx.getPackageName()) || pkg.equals("com.android.systemui")) return true;
        if (isLauncher(pkg)) return true;
        return allowListMode() ? allowed().contains(pkg) : !blocked().contains(pkg);
    }

    private Set<String> launchers;
    private boolean isLauncher(String pkg) {
        if (launchers == null) {
            launchers = new HashSet<>();
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            for (ResolveInfo ri : ctx.getPackageManager().queryIntentActivities(i, 0)) launchers.add(ri.activityInfo.packageName);
        }
        return launchers.contains(pkg);
    }

    /** Money, identity and password apps are blocked until the user unblocks them. */
    public static boolean sensitiveByDefault(String pkg, String label) {
        String s = (pkg + " " + label).toLowerCase(Locale.ROOT);
        String[] words = {"bank", "wallet", "pay", "birr", "ethiopay", "authenticator", "password", "bitwarden",
                "1password", "lastpass", "keepass", "crypto", "binance", "bingx", "bingbon", "trust", "metamask",
                "coinbase", "cbe", "dashen", "awash", "abyssinia", "mpesa", "m-pesa", "paypal", "venmo", "cash"};
        for (String w : words) if (s.contains(w)) return true;
        return false;
    }

    private void migrate() {
        if (p.getBoolean("apps_initialized", false)) return;
        Set<String> blocked = new HashSet<>();
        PackageManager pm = ctx.getPackageManager();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (sensitiveByDefault(pkg, ri.loadLabel(pm).toString())) blocked.add(pkg);
        }
        p.edit().putStringSet("apps_blocked", blocked).putBoolean("apps_initialized", true).apply();
    }

    // ---------------------------------------------------------------- safety
    public boolean b(String k, boolean def) { return p.getBoolean(k, def); }
    public void putB(String k, boolean v) { p.edit().putBoolean(k, v).apply(); }
    public int i(String k, int def) { return p.getInt(k, def); }
    public void putI(String k, int v) { p.edit().putInt(k, v).apply(); }
    public String s(String k, String def) { return p.getString(k, def); }
    public void putS(String k, String v) { p.edit().putString(k, v).apply(); }

    public int maxSteps() { return i("max_steps", 25); }
    public int maxMinutes() { return i("max_minutes", 5); }
    public boolean passwordGuard() { return b("password_guard", true); }
    public boolean panicGesture() { return b("panic", true); }

    // ---------------------------------------------------------------- history
    public boolean saveShots() { return b("save_shots", true); }
    public boolean shotEveryStep() { return b("shot_every_step", false); }
    public int keepDays() { return i("keep_days", 30); }          // 0 = forever

    // ---------------------------------------------------------------- bar / voice / memory
    public boolean barBottom() { return s("bar_pos", "top").equals("bottom"); }
    public boolean barVibrate() { return b("bar_vibrate", true); }
    public int barHideSeconds() { return i("bar_hide", 5); }
    public boolean speakResults() { return b("speak", false); }
    public String instructions() { return s("instructions", ""); }
    public String notes() { return s("notes", ""); }
    public boolean externalAutomation() { return b("external_automation", false); }
    public boolean onboarded() { return b("onboarded", false); }

    // ---------------------------------------------------------------- usage
    public void addUsage(int in, int out) {
        String month = new SimpleDateFormat("yyyy-MM", Locale.US).format(new Date());
        if (!month.equals(s("usage_month", ""))) p.edit().putString("usage_month", month).putInt("usage_in", 0).putInt("usage_out", 0).apply();
        p.edit().putInt("usage_in", i("usage_in", 0) + in).putInt("usage_out", i("usage_out", 0) + out).apply();
    }

    public static String appLabel(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            return pm.getApplicationLabel(ai).toString();
        } catch (Exception e) { return pkg; }
    }
}
