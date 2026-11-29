package com.phoneagent;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Which app a session ran in, so its card can show that app's real icon. */
public final class Apps {
    private static Map<String, String> labels;      // lower-case label -> package
    private static final Map<String, String> CACHE = new HashMap<>();

    private Apps() { }

    /**
     * The package to show for a session: the app Orca recorded while working, else an installed app whose name
     * appears in the task ("Open YouTube and…" → YouTube). Empty string when nothing matches (Orca mark is shown).
     */
    public static String forSession(Context c, JSONObject s) {
        String rec = s.optString("app", s.optString("firstApp", ""));
        if (!rec.isEmpty() && installed(c, rec)) return rec;
        String title = s.optString("title");
        String hit = CACHE.get(title);
        if (hit != null) return hit;
        hit = guess(c, title);
        CACHE.put(title, hit);
        return hit;
    }

    static boolean installed(Context c, String pkg) {
        try { c.getPackageManager().getApplicationInfo(pkg, 0); return true; } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    private static synchronized Map<String, String> labels(Context c) {
        if (labels != null) return labels;
        labels = new HashMap<>();
        try {
            PackageManager pm = c.getPackageManager();
            List<ResolveInfo> ris = pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
            for (ResolveInfo ri : ris) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(c.getPackageName())) continue;
                String l = String.valueOf(ri.loadLabel(pm)).trim().toLowerCase(Locale.ROOT);
                if (l.length() >= 3) labels.put(l, pkg);
            }
        } catch (Exception ignored) { }
        return labels;
    }

    private static String guess(Context c, String title) {
        String t = " " + title.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} ]", " ") + " ";
        String best = "";
        int bestLen = 0;
        for (Map.Entry<String, String> e : labels(c).entrySet()) {
            String l = e.getKey();
            if (l.length() > bestLen && Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(l) + "(?![\\p{L}\\p{N}])").matcher(t).find()) {
                best = e.getValue();
                bestLen = l.length();
            }
        }
        if (!best.isEmpty()) return best;
        // common words people use instead of the app's exact name
        String[][] alias = {{"notes", "keep notes"}, {"note", "keep notes"}, {"alarm", "clock"}, {"reminder", "clock"},
                {"remind", "clock"}, {"timer", "clock"}, {"photo", "photos"}, {"camera", "camera"}, {"text", "messages"},
                {"sms", "messages"}, {"browser", "chrome"}, {"web", "chrome"}, {"email", "gmail"}, {"mail", "gmail"},
                {"map", "maps"}, {"directions", "maps"}, {"call", "phone"}, {"music", "spotify"}, {"settings", "settings"}};
        for (String[] a : alias) {
            if (!t.contains(" " + a[0] + " ")) continue;
            for (Map.Entry<String, String> e : labels(c).entrySet()) {
                if (e.getKey().equals(a[1]) || e.getKey().contains(a[1]) || e.getKey().equals(a[0])) return e.getValue();
            }
        }
        return "";
    }
}
