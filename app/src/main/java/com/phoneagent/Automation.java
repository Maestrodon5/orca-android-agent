package com.phoneagent;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.UUID;

/**
 * Shortcuts (saved recipes), scheduled tasks, and the external-automation entry point.
 * All stored as small JSON arrays in Prefs.
 */
public final class Automation {
    private Automation() { }

    // ---------------------------------------------------------------- shortcuts

    public static JSONArray shortcuts(Context c) {
        try { return new JSONArray(new Prefs(c).s("skills", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    public static void saveShortcut(Context c, String name, String goal, String recipe) {
        try {
            JSONArray a = shortcuts(c);
            a.put(new JSONObject().put("id", UUID.randomUUID().toString()).put("name", name).put("goal", goal).put("recipe", recipe));
            new Prefs(c).putS("skills", a.toString());
        } catch (Exception ignored) { }
    }

    public static void deleteShortcut(Context c, String id) {
        JSONArray a = shortcuts(c), out = new JSONArray();
        for (int i = 0; i < a.length(); i++) if (!a.optJSONObject(i).optString("id").equals(id)) out.put(a.optJSONObject(i));
        new Prefs(c).putS("skills", out.toString());
    }

    /** Builds a recipe (the action steps) from a finished session. */
    public static String recipeFrom(JSONObject session) {
        StringBuilder sb = new StringBuilder();
        JSONArray steps = session.optJSONArray("steps");
        int n = 1;
        if (steps != null) for (int i = 0; i < steps.length(); i++) {
            JSONObject st = steps.optJSONObject(i);
            if ("action".equals(st.optString("kind"))) sb.append(n++).append(". ").append(st.optString("text")).append('\n');
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- schedules

    public static JSONArray schedules(Context c) {
        try { return new JSONArray(new Prefs(c).s("schedules", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    public static void putSchedules(Context c, JSONArray a) {
        new Prefs(c).putS("schedules", a.toString());
        rescheduleAll(c);
    }

    public static void addSchedule(Context c, int hour, int min, String goal) {
        try {
            JSONArray a = schedules(c);
            a.put(new JSONObject().put("id", UUID.randomUUID().toString().substring(0, 8)).put("hour", hour).put("min", min)
                    .put("goal", goal).put("on", true));
            putSchedules(c, a);
        } catch (Exception ignored) { }
    }

    public static void rescheduleAll(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        JSONArray a = schedules(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            PendingIntent pi = pending(c, s.optString("id"));
            am.cancel(pi);
            if (!s.optBoolean("on", true)) continue;
            Calendar t = Calendar.getInstance();
            t.set(Calendar.HOUR_OF_DAY, s.optInt("hour"));
            t.set(Calendar.MINUTE, s.optInt("min"));
            t.set(Calendar.SECOND, 0);
            if (t.getTimeInMillis() <= System.currentTimeMillis() + 5000) t.add(Calendar.DAY_OF_YEAR, 1);
            am.setWindow(AlarmManager.RTC_WAKEUP, t.getTimeInMillis(), 60_000, pi);
        }
    }

    private static PendingIntent pending(Context c, String id) {
        Intent i = new Intent(c, Receiver.class).setAction("com.phoneagent.SCHEDULE").putExtra("id", id);
        return PendingIntent.getBroadcast(c, id.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    // ---------------------------------------------------------------- receiver

    /** Handles: scheduled runs, boot (re-arm schedules), and RUN_TASK from Tasker / MacroDroid. */
    public static class Receiver extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent in) {
            String action = in.getAction() == null ? "" : in.getAction();
            if (action.equals(Intent.ACTION_BOOT_COMPLETED)) { rescheduleAll(c); return; }
            AgentService svc = AgentService.instance;
            if (action.equals("com.phoneagent.SCHEDULE")) {
                String id = in.getStringExtra("id");
                JSONArray a = schedules(c);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject s = a.optJSONObject(i);
                    if (s.optString("id").equals(id) && svc != null && !AgentService.running)
                        svc.send(null, s.optString("goal"), "schedule", null);
                }
                rescheduleAll(c);
                return;
            }
            if (action.equals("com.phoneagent.RUN_TASK")) {
                if (!new Prefs(c).externalAutomation() || svc == null) return;
                String goal = in.getStringExtra("goal");
                if (goal != null && !goal.trim().isEmpty() && !AgentService.running) svc.send(null, goal.trim(), "automation", null);
            }
        }
    }
}
