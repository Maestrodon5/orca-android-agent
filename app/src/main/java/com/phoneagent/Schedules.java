package com.phoneagent;

import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.PowerManager;
import android.text.format.DateFormat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scheduled tasks — Orca's take on ChatGPT Tasks / Gemini Scheduled actions / Hermes & OpenClaw cron, for a phone:
 *
 *  • Created by asking ("every weekday at 9 open Slack and…") through the {@code schedule} tool, or on the Scheduled page.
 *  • Time phrases like Hermes: "in 30m", "every 2h", "daily at 8am", "weekdays at 9:00", "mon,wed at 18:30",
 *    "tomorrow at 9am", "2026-12-01 08:00".
 *  • When it's time and the phone is unlocked, Orca shows a 5-second heads-up on the island and starts.
 *    Screen off without a secure lock → wakes the screen and runs. Secure lock (PIN/pattern/fingerprint) → no app can
 *    unlock it, so the task's own choice applies: a themed full-screen ALARM, a NOTIFICATION, or run ON UNLOCK.
 *  • Busy with another task → queued and run right after.
 *  • "Quiet" tasks (ChatGPT monitoring / Hermes [SILENT]) only notify when there's something worth telling.
 *  • Missed while the phone was off → one "missed" notification with Run now (like Hermes' single catch-up run,
 *    but asked, because a phone task acts on your screen).
 */
public final class Schedules {
    private Schedules() { }

    static final String KEY = "sched_v2", PENDING = "sched_pending";
    static final String A_FIRE = "com.phoneagent.SCHED_FIRE", A_SNOOZE = "com.phoneagent.SCHED_SNOOZE", A_SKIP = "com.phoneagent.SCHED_SKIP";
    static final String CH_ALARM = "sched_alarm", CH_NOTE = "sched_note", CH_INFO = "sched_info";
    static final String[] THEMES = {"mint", "sunrise", "midnight", "ocean", "bloom"};
    static final String[] THEME_NAMES = {"Mint", "Sunrise", "Midnight", "Ocean", "Bloom"};

    // ================================================================== storage

    public static synchronized JSONArray all(Context c) {
        Prefs p = new Prefs(c);
        try {
            JSONArray a = new JSONArray(p.s(KEY, "[]"));
            if (a.length() == 0 && !p.b("sched_migrated", false)) {        // v0.12 and older: simple daily schedules
                JSONArray old = Automation.schedules(c);
                for (int i = 0; i < old.length(); i++) {
                    JSONObject o = old.optJSONObject(i);
                    JSONObject s = blank(c, o.optString("goal"));
                    s.put("kind", "daily").put("hour", o.optInt("hour")).put("min", o.optInt("min")).put("on", o.optBoolean("on", true));
                    s.put("next", nextAfter(s, System.currentTimeMillis()));
                    a.put(s);
                }
                p.putB("sched_migrated", true);
                for (int i = 0; i < old.length(); i++) old.optJSONObject(i).put("on", false);
                Automation.putSchedules(c, old);                   // cancels the old alarms
                p.putS("schedules", "[]");
                if (a.length() > 0) p.putS(KEY, a.toString());
            }
            return a;
        } catch (Exception e) { return new JSONArray(); }
    }

    static synchronized void saveAll(Context c, JSONArray a) {
        new Prefs(c).putS(KEY, a.toString());
        SessionStore.notifyChanged();
    }

    public static JSONObject get(Context c, String id) {
        JSONArray a = all(c);
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i).optString("id").equals(id)) return a.optJSONObject(i);
        return null;
    }

    /** Insert or replace by id, recompute the next run and re-arm. */
    public static synchronized void put(Context c, JSONObject s) {
        try {
            if (!s.has("id")) s.put("id", UUID.randomUUID().toString().substring(0, 8));
            s.put("next", s.optBoolean("on", true) ? nextAfter(s, System.currentTimeMillis()) : -1);
            JSONArray a = all(c), out = new JSONArray();
            boolean replaced = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o.optString("id").equals(s.optString("id"))) { out.put(s); replaced = true; } else out.put(o);
            }
            if (!replaced) out.put(s);
            saveAll(c, out);
            arm(c, s);
        } catch (Exception ignored) { }
    }

    public static synchronized void delete(Context c, String id) {
        JSONArray a = all(c), out = new JSONArray();
        for (int i = 0; i < a.length(); i++) if (!a.optJSONObject(i).optString("id").equals(id)) out.put(a.optJSONObject(i));
        saveAll(c, out);
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(firePI(c, id));
        cancelNote(c, id);
    }

    public static void setOn(Context c, String id, boolean on) {
        JSONObject s = get(c, id);
        if (s == null) return;
        try { s.put("on", on); } catch (Exception ignored) { }
        put(c, s);
        if (!on) { AlarmManager am = c.getSystemService(AlarmManager.class); if (am != null) am.cancel(firePI(c, id)); }
    }

    static JSONObject blank(Context c, String goal) {
        Prefs p = new Prefs(c);
        try {
            return new JSONObject().put("id", UUID.randomUUID().toString().substring(0, 8)).put("goal", goal == null ? "" : goal)
                    .put("kind", "daily").put("hour", 8).put("min", 0).put("days", new JSONArray().put(Calendar.MONDAY))
                    .put("every", 60).put("at", 0).put("anchor", System.currentTimeMillis())
                    .put("locked", p.s("sched_locked_default", "notify")).put("theme", p.s("sched_theme_default", "mint"))
                    .put("sound", "chime").put("vibrate", true).put("quiet", false).put("on", true)
                    .put("created", System.currentTimeMillis()).put("runs", 0);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    // ================================================================== time maths

    /** Next run strictly after {@code now}, or -1 if none (a past one-shot). */
    static long nextAfter(JSONObject s, long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        String kind = s.optString("kind", "daily");
        switch (kind) {
            case "once": {
                long at = s.optLong("at");
                return at > now - 60_000 ? at : -1;
            }
            case "interval": {
                long every = Math.max(5, s.optInt("every", 60)) * 60_000L;
                long anchor = s.optLong("anchor", now);
                if (anchor > now) return anchor;
                long k = (now - anchor) / every + 1;
                return anchor + k * every;
            }
            default: {
                c.set(Calendar.HOUR_OF_DAY, s.optInt("hour", 8));
                c.set(Calendar.MINUTE, s.optInt("min", 0));
                c.set(Calendar.SECOND, 0);
                c.set(Calendar.MILLISECOND, 0);
                for (int d = 0; d < 8; d++) {
                    if (c.getTimeInMillis() > now && dayMatches(s, c.get(Calendar.DAY_OF_WEEK))) return c.getTimeInMillis();
                    c.add(Calendar.DAY_OF_YEAR, 1);
                }
                return -1;
            }
        }
    }

    private static boolean dayMatches(JSONObject s, int dow) {
        switch (s.optString("kind")) {
            case "weekdays": return dow != Calendar.SATURDAY && dow != Calendar.SUNDAY;
            case "weekends": return dow == Calendar.SATURDAY || dow == Calendar.SUNDAY;
            case "weekly": {
                JSONArray d = s.optJSONArray("days");
                if (d == null || d.length() == 0) return true;
                for (int i = 0; i < d.length(); i++) if (d.optInt(i) == dow) return true;
                return false;
            }
            default: return true;
        }
    }

    // ------------------------------------------------------------------ parsing "when"

    private static final Pattern TIME = Pattern.compile("(?:at\\s+)?(\\d{1,2})(?:[:.](\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.)?");
    private static final Pattern DUR = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(s|sec|secs|second|seconds|m|min|mins|minute|minutes|h|hr|hrs|hour|hours|d|day|days)\\b");
    private static final String[] DAY_NAMES = {"sun", "mon", "tue", "wed", "thu", "fri", "sat"};

    /**
     * Turns a phrase into schedule fields (kind/hour/min/days/every/at/anchor) on {@code s}.
     * @throws IllegalArgumentException with a message the model can act on.
     */
    static void applyWhen(JSONObject s, String when, long now) throws Exception {
        String w = when.toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ").replace("every day", "daily").replace("everyday", "daily");
        if (w.isEmpty()) throw new IllegalArgumentException("say when, e.g. \"daily at 8am\"");
        int[] t = timeOf(w);

        // ISO date-time
        Matcher iso = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})[ t](\\d{1,2}):(\\d{2})").matcher(w);
        if (iso.find()) {
            Calendar c = Calendar.getInstance();
            c.set(Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2)) - 1, Integer.parseInt(iso.group(3)),
                    Integer.parseInt(iso.group(4)), Integer.parseInt(iso.group(5)), 0);
            c.set(Calendar.MILLISECOND, 0);
            if (c.getTimeInMillis() <= now) throw new IllegalArgumentException("that time is in the past");
            s.put("kind", "once").put("at", c.getTimeInMillis());
            return;
        }
        // in 30m / in 2 hours
        if (w.startsWith("in ")) {
            long ms = duration(w);
            if (ms <= 0) throw new IllegalArgumentException("couldn't read the delay, try \"in 30m\" or \"in 2h\"");
            s.put("kind", "once").put("at", now + ms);
            return;
        }
        // every 2h / every 30 minutes / hourly
        if (w.equals("hourly") || w.equals("every hour")) { s.put("kind", "interval").put("every", 60).put("anchor", now + 3_600_000L); return; }
        if (w.startsWith("every ") && DUR.matcher(w).find() && !w.matches(".*\\b(at|day|morning|evening|night|week|mon|tue|wed|thu|fri|sat|sun)\\b.*")) {
            long ms = duration(w);
            if (ms < 5 * 60_000L) throw new IllegalArgumentException("the shortest repeat is every 5 minutes");
            s.put("kind", "interval").put("every", (int) (ms / 60_000L)).put("anchor", now + ms);
            return;
        }
        int hour = t != null ? t[0] : w.contains("morning") ? 8 : w.contains("noon") ? 12 : w.contains("afternoon") ? 15
                : w.contains("evening") ? 19 : w.contains("night") || w.contains("tonight") ? 21 : w.contains("midnight") ? 0 : -1;
        int min = t != null ? t[1] : 0;
        if (w.contains("midnight")) { hour = 0; min = 0; }
        if (w.contains("noon") && t == null) { hour = 12; min = 0; }

        if (w.contains("weekday")) { need(hour); s.put("kind", "weekdays").put("hour", hour).put("min", min); return; }
        if (w.contains("weekend")) { need(hour); s.put("kind", "weekends").put("hour", hour).put("min", min); return; }
        JSONArray days = new JSONArray();
        for (int i = 0; i < 7; i++) if (Pattern.compile("\\b" + DAY_NAMES[i]).matcher(w).find()) days.put(i + 1);   // Calendar.SUNDAY = 1
        boolean repeat = w.contains("every") || w.contains("daily") || w.matches(".*\\b(mon|tues|wednes|thurs|fri|satur|sun)days\\b.*")
                || w.contains("each");
        if (days.length() > 0 && (repeat || days.length() > 1)) { need(hour); s.put("kind", "weekly").put("days", days).put("hour", hour).put("min", min); return; }
        if (w.contains("daily") || w.matches(".*\\bevery (morning|evening|night|afternoon)\\b.*")) { need(hour); s.put("kind", "daily").put("hour", hour).put("min", min); return; }

        // a single moment: today/tomorrow/<day>/at <time>
        need(hour);
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, hour);
        c.set(Calendar.MINUTE, min);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (w.contains("tomorrow")) c.add(Calendar.DAY_OF_YEAR, 1);
        else if (days.length() == 1) { while (c.get(Calendar.DAY_OF_WEEK) != days.optInt(0) || c.getTimeInMillis() <= now) c.add(Calendar.DAY_OF_YEAR, 1); }
        else if (c.getTimeInMillis() <= now) {
            if (w.contains("today") || w.contains("tonight")) throw new IllegalArgumentException("that time already passed today");
            c.add(Calendar.DAY_OF_YEAR, 1);
        }
        s.put("kind", "once").put("at", c.getTimeInMillis());
    }

    private static void need(int hour) {
        if (hour < 0) throw new IllegalArgumentException("add a time, e.g. \"at 8am\" or \"at 18:30\"");
    }

    /** [hour, minute] from "8am", "8:30 pm", "18:30", "at 7"; null if none. */
    static int[] timeOf(String w) {
        Matcher m = TIME.matcher(w);
        while (m.find()) {
            String full = m.group();
            boolean hasMark = m.group(3) != null, hasColon = m.group(2) != null, hasAt = full.startsWith("at");
            // skip numbers that are durations or dates ("every 2h", "2026-12-01")
            int end = m.end();
            String rest = w.substring(end).trim();
            if (!hasMark && !hasColon && !hasAt) continue;
            if (!hasMark && !hasColon && rest.matches("^(h|hr|hrs|hour|hours|m|min|mins|minute|minutes|s|sec|d|day|days)\\b.*")) continue;
            int h = Integer.parseInt(m.group(1)), mi = hasColon ? Integer.parseInt(m.group(2)) : 0;
            if (hasMark) {
                boolean pm = m.group(3).startsWith("p");
                if (h == 12) h = pm ? 12 : 0; else if (pm) h += 12;
            }
            if (h > 23 || mi > 59) continue;
            return new int[]{h, mi};
        }
        return null;
    }

    static long duration(String w) {
        Matcher m = DUR.matcher(w);
        long total = 0;
        while (m.find()) {
            double n = Double.parseDouble(m.group(1));
            char u = m.group(2).charAt(0);
            total += (long) (n * (u == 's' ? 1_000 : u == 'm' ? 60_000 : u == 'h' ? 3_600_000 : 86_400_000L));
        }
        return total;
    }

    // ------------------------------------------------------------------ describing

    static String time(Context c, int h, int m) {
        Calendar k = Calendar.getInstance();
        k.set(Calendar.HOUR_OF_DAY, h);
        k.set(Calendar.MINUTE, m);
        return DateFormat.getTimeFormat(c).format(k.getTime());
    }

    static String describe(Context c, JSONObject s) {
        String t = time(c, s.optInt("hour"), s.optInt("min"));
        switch (s.optString("kind")) {
            case "once": return "Once · " + when(c, s.optLong("at"));
            case "interval": {
                int e = s.optInt("every", 60);
                return e % 60 == 0 ? (e == 60 ? "Every hour" : "Every " + e / 60 + " hours") : "Every " + e + " min";
            }
            case "weekdays": return "Weekdays at " + t;
            case "weekends": return "Weekends at " + t;
            case "weekly": {
                JSONArray d = s.optJSONArray("days");
                StringBuilder sb = new StringBuilder();
                String[] n = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
                // Monday first
                int[] order = {2, 3, 4, 5, 6, 7, 1};
                for (int o : order) for (int i = 0; d != null && i < d.length(); i++) if (d.optInt(i) == o) sb.append(sb.length() > 0 ? ", " : "").append(n[o - 1]);
                return (sb.length() == 0 ? "Weekly" : sb) + " at " + t;
            }
            default: return "Every day at " + t;
        }
    }

    /** "Today 8:00", "Tomorrow 8:00", "Wed 8:00", "3 Dec 8:00". */
    static String when(Context c, long at) {
        if (at <= 0) return "—";
        Calendar now = Calendar.getInstance(), k = Calendar.getInstance();
        k.setTimeInMillis(at);
        String t = DateFormat.getTimeFormat(c).format(k.getTime());
        int dd = k.get(Calendar.DAY_OF_YEAR) - now.get(Calendar.DAY_OF_YEAR) + 365 * (k.get(Calendar.YEAR) - now.get(Calendar.YEAR));
        if (dd == 0) return "Today " + t;
        if (dd == 1) return "Tomorrow " + t;
        if (dd > 1 && dd < 7) return new SimpleDateFormat("EEE", Locale.getDefault()).format(k.getTime()) + " " + t;
        return new SimpleDateFormat("d MMM", Locale.getDefault()).format(k.getTime()) + " " + t;
    }

    static String lockedLabel(String m) {
        switch (m) { case "alarm": return "Alarm"; case "unlock": return "On unlock"; default: return "Notification"; }
    }

    // ================================================================== alarms

    static boolean canExact(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        return am != null && (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms());
    }

    static boolean canFullScreen(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        return Build.VERSION.SDK_INT < 34 || (nm != null && nm.canUseFullScreenIntent());
    }

    static PendingIntent firePI(Context c, String id) {
        Intent i = new Intent(c, Receiver.class).setAction(A_FIRE).putExtra("id", id);
        return PendingIntent.getBroadcast(c, ("f" + id).hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void arm(Context c, JSONObject s) { armAt(c, s, s.optLong("next", -1)); }

    static void armAt(Context c, JSONObject s, long at) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        PendingIntent pi = firePI(c, s.optString("id"));
        am.cancel(pi);
        if (!s.optBoolean("on", true) || at <= 0) return;
        try {
            if (canExact(c)) {
                if ("alarm".equals(s.optString("locked"))) {
                    // an alarm-clock alarm: survives Doze best and shows the alarm icon, like a real alarm app
                    PendingIntent show = PendingIntent.getActivity(c, 7, new Intent(c, ScheduleActivity.class),
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), pi);
                } else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);   // may drift a few minutes
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    /** Re-arm everything; report runs missed while the phone was off. */
    public static void rescheduleAll(Context c, boolean afterBoot) {
        long now = System.currentTimeMillis();
        JSONArray a = all(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (!s.optBoolean("on", true)) continue;
            long was = s.optLong("next", -1);
            if (afterBoot && was > 0 && was < now && now - was < 12 * 3_600_000L) missed(c, s);
            try {
                long n = nextAfter(s, now);
                s.put("next", n);
                if (n < 0 && "once".equals(s.optString("kind"))) s.put("on", false);
            } catch (Exception ignored) { }
            arm(c, s);
        }
        saveAll(c, a);
    }

    // ================================================================== firing

    static boolean unlocked(Context c) {
        PowerManager pm = c.getSystemService(PowerManager.class);
        KeyguardManager km = c.getSystemService(KeyguardManager.class);
        return pm != null && pm.isInteractive() && (km == null || !km.isKeyguardLocked());
    }

    static boolean secureLocked(Context c) {
        KeyguardManager km = c.getSystemService(KeyguardManager.class);
        return km != null && km.isKeyguardLocked() && km.isDeviceSecure();
    }

    /** Alarm went off for schedule {@code id}. */
    static void fire(Context c, String id) {
        JSONObject s = get(c, id);
        if (s == null || !s.optBoolean("on", true)) return;
        try {   // move to the next occurrence first so a crash can't stall the schedule
            s.put("lastFired", System.currentTimeMillis());
            long n = nextAfter(s, System.currentTimeMillis() + 30_000);
            if ("once".equals(s.optString("kind"))) { s.put("on", false); n = -1; }
            s.put("next", n);
            replace(c, s);
            arm(c, s);
        } catch (Exception ignored) { }
        dispatch(c, s, false);
    }

    /** Decide how to run now: heads-up + run, wake + run, or the locked-phone choice. */
    static void dispatch(Context c, JSONObject s, boolean userAsked) {
        AgentService svc = AgentService.instance;
        if (svc == null) { needsAccess(c, s); return; }
        if (unlocked(c)) {
            if (AgentService.running) { queue(c, s.optString("id")); info(c, s, "Waiting for the current task to finish"); return; }
            svc.runScheduled(s, !userAsked);
            return;
        }
        if (!secureLocked(c)) {           // screen off, swipe or no lock: wake up and run
            Intent i = new Intent(c, ScheduleRunActivity.class).putExtra("id", s.optString("id")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            try { c.startActivity(i); return; } catch (Exception ignored) { }
        }
        switch (s.optString("locked", "notify")) {
            case "alarm": alarm(c, s); break;
            case "unlock": queue(c, s.optString("id")); info(c, s, "Will run when you unlock your phone"); break;
            default: notifyLocked(c, s);
        }
    }

    // ------------------------------------------------------------------ queue (busy / run on unlock)

    static synchronized void queue(Context c, String id) {
        Prefs p = new Prefs(c);
        try {
            JSONArray q = new JSONArray(p.s(PENDING, "[]"));
            for (int i = 0; i < q.length(); i++) if (q.optJSONObject(i).optString("id").equals(id)) return;
            q.put(new JSONObject().put("id", id).put("t", System.currentTimeMillis()));
            p.putS(PENDING, q.toString());
        } catch (Exception ignored) { }
    }

    /** Called when Orca goes idle or the user unlocks: run the oldest queued task (queued within 6 h). */
    static synchronized void drain(Context c) {
        if (AgentService.running || AgentService.instance == null || !unlocked(c)) return;
        Prefs p = new Prefs(c);
        try {
            JSONArray q = new JSONArray(p.s(PENDING, "[]")), rest = new JSONArray();
            JSONObject pick = null;
            for (int i = 0; i < q.length(); i++) {
                JSONObject e = q.optJSONObject(i);
                if (System.currentTimeMillis() - e.optLong("t") > 6 * 3_600_000L) continue;
                if (pick == null) pick = e; else rest.put(e);
            }
            p.putS(PENDING, rest.toString());
            if (pick == null) return;
            JSONObject s = get(c, pick.optString("id"));
            if (s == null) return;
            cancelNote(c, s.optString("id"));
            AgentService.instance.runScheduled(s, true);
        } catch (Exception ignored) { }
    }

    static boolean hasQueued(Context c) {
        try { return new JSONArray(new Prefs(c).s(PENDING, "[]")).length() > 0; } catch (Exception e) { return false; }
    }

    private static synchronized void replace(Context c, JSONObject s) {
        JSONArray a = all(c), out = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            out.put(o.optString("id").equals(s.optString("id")) ? s : o);
        }
        saveAll(c, out);
    }

    /** Record the session a run produced (for "last run" on the Scheduled page). */
    static void recordRun(Context c, String id, String sessionId) {
        JSONObject s = get(c, id);
        if (s == null) return;
        try { s.put("lastRun", System.currentTimeMillis()).put("lastSession", sessionId).put("runs", s.optInt("runs") + 1); } catch (Exception ignored) { }
        replace(c, s);
    }

    static void snooze(Context c, String id, int minutes) {
        JSONObject s = get(c, id);
        if (s == null) return;
        cancelNote(c, id);
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        Intent i = new Intent(c, Receiver.class).setAction(A_FIRE).putExtra("id", id).putExtra("snooze", true);
        PendingIntent pi = PendingIntent.getBroadcast(c, ("s" + id).hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long at = System.currentTimeMillis() + minutes * 60_000L;
        try {
            if (canExact(c)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (SecurityException e) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi); }
    }

    // ================================================================== notifications

    static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (nm.getNotificationChannel(CH_ALARM) == null) {
            NotificationChannel a = new NotificationChannel(CH_ALARM, "Scheduled task alarms", NotificationManager.IMPORTANCE_HIGH);
            a.setDescription("Full-screen alarm when a scheduled task is due and your phone is locked");
            a.setSound(null, null);          // the alarm screen plays the sound you picked
            a.setBypassDnd(true);
            a.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(a);
        }
        if (nm.getNotificationChannel(CH_NOTE) == null) {
            NotificationChannel n = new NotificationChannel(CH_NOTE, "Scheduled tasks due", NotificationManager.IMPORTANCE_HIGH);
            n.setDescription("When a scheduled task is due and needs you to unlock");
            n.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(n);
        }
        if (nm.getNotificationChannel(CH_INFO) == null) {
            NotificationChannel i = new NotificationChannel(CH_INFO, "Scheduled task updates", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(i);
        }
    }

    static int noteId(String id) { return ("sched" + id).hashCode(); }

    static void cancelNote(Context c, String id) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(noteId(id));
    }

    private static PendingIntent runPI(Context c, String id, int code) {
        Intent i = new Intent(c, ScheduleRunActivity.class).putExtra("id", id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(c, ("r" + id + code).hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent actPI(Context c, String action, String id) {
        Intent i = new Intent(c, Receiver.class).setAction(action).putExtra("id", id);
        return PendingIntent.getBroadcast(c, (action + id).hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static String title(JSONObject s) {
        String g = s.optString("goal");
        return g.length() > 70 ? g.substring(0, 69) + "…" : g;
    }

    /** Locked + "Notification": a heads-up with Unlock & run / Snooze / Skip. */
    static void notifyLocked(Context c, JSONObject s) {
        if (!Notifier.allowed(c)) return;
        channels(c);
        String id = s.optString("id");
        Notification n = new Notification.Builder(c, CH_NOTE)
                .setSmallIcon(R.drawable.ic_notify).setColor(0xFF15905E)
                .setContentTitle("Ready: " + title(s))
                .setContentText("Unlock to let Orca run it")
                .setContentIntent(runPI(c, id, 0))
                .addAction(new Notification.Action.Builder(null, "Unlock & run", runPI(c, id, 1)).build())
                .addAction(new Notification.Action.Builder(null, "Snooze 10 min", actPI(c, A_SNOOZE, id)).build())
                .addAction(new Notification.Action.Builder(null, "Skip", actPI(c, A_SKIP, id)).build())
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .build();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(noteId(id), n);
    }

    /** Locked + "Alarm": full-screen themed alarm (falls back to a heads-up if full-screen isn't allowed). */
    static void alarm(Context c, JSONObject s) {
        channels(c);
        String id = s.optString("id");
        Intent full = new Intent(c, ScheduleAlarmActivity.class).putExtra("id", id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        PendingIntent fpi = PendingIntent.getActivity(c, ("a" + id).hashCode(), full, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, CH_ALARM)
                .setSmallIcon(R.drawable.ic_notify).setColor(0xFF15905E)
                .setContentTitle(title(s))
                .setContentText("Scheduled task · unlock to run")
                .setFullScreenIntent(fpi, true)
                .setContentIntent(fpi)
                .addAction(new Notification.Action.Builder(null, "Unlock & run", runPI(c, id, 1)).build())
                .addAction(new Notification.Action.Builder(null, "Snooze 10 min", actPI(c, A_SNOOZE, id)).build())
                .addAction(new Notification.Action.Builder(null, "Skip", actPI(c, A_SKIP, id)).build())
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .build();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(noteId(id), n);
    }

    static void info(Context c, JSONObject s, String text) {
        if (!Notifier.allowed(c)) return;
        channels(c);
        String id = s.optString("id");
        Notification n = new Notification.Builder(c, CH_INFO)
                .setSmallIcon(R.drawable.ic_notify).setColor(0xFF15905E)
                .setContentTitle(title(s)).setContentText(text)
                .setContentIntent(runPI(c, id, 2))
                .addAction(new Notification.Action.Builder(null, "Skip", actPI(c, A_SKIP, id)).build())
                .setAutoCancel(true).build();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(noteId(id), n);
    }

    static void missed(Context c, JSONObject s) {
        if (!Notifier.allowed(c)) return;
        channels(c);
        String id = s.optString("id");
        Notification n = new Notification.Builder(c, CH_NOTE)
                .setSmallIcon(R.drawable.ic_notify).setColor(0xFFB8660F)
                .setContentTitle("Missed: " + title(s))
                .setContentText("Your phone was off at " + when(c, s.optLong("next")) + ". Run it now?")
                .setContentIntent(runPI(c, id, 3))
                .addAction(new Notification.Action.Builder(null, "Run now", runPI(c, id, 4)).build())
                .addAction(new Notification.Action.Builder(null, "Skip", actPI(c, A_SKIP, id)).build())
                .setAutoCancel(true).build();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(noteId(id), n);
    }

    static void needsAccess(Context c, JSONObject s) {
        if (!Notifier.allowed(c)) return;
        channels(c);
        Intent i = new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 99, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, CH_NOTE)
                .setSmallIcon(R.drawable.ic_notify).setColor(0xFFD23B4F)
                .setContentTitle("Couldn't run: " + title(s))
                .setContentText("Orca's accessibility access is off. Turn it on so scheduled tasks can run.")
                .setContentIntent(pi).setAutoCancel(true).build();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(noteId(s.optString("id")), n);
    }

    // ================================================================== the agent's tool

    /** One tool for everything, like Hermes' cronjob_manage: create | list | pause | resume | delete | run. */
    static String tool(Context c, JSONObject in) {
        String action = in.optString("action", "create").toLowerCase(Locale.ROOT);
        try {
            switch (action) {
                case "list": {
                    JSONArray a = all(c);
                    if (a.length() == 0) return "No scheduled tasks.";
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject s = a.optJSONObject(i);
                        sb.append(s.optString("id")).append(" · ").append(describe(c, s)).append(" · ")
                                .append(s.optBoolean("on", true) ? "next " + when(c, s.optLong("next")) : "paused")
                                .append(" · ").append(s.optString("goal")).append('\n');
                    }
                    return sb.toString().trim();
                }
                case "pause": case "resume": {
                    JSONObject s = find(c, in);
                    if (s == null) return "error: no scheduled task with that id — call schedule with action=list";
                    setOn(c, s.optString("id"), action.equals("resume"));
                    return (action.equals("pause") ? "Paused: " : "Resumed: ") + s.optString("goal");
                }
                case "delete": case "cancel": case "remove": {
                    JSONObject s = find(c, in);
                    if (s == null) return "error: no scheduled task with that id — call schedule with action=list";
                    delete(c, s.optString("id"));
                    return "Deleted: " + s.optString("goal");
                }
                case "run": {
                    JSONObject s = find(c, in);
                    if (s == null) return "error: no scheduled task with that id";
                    queue(c, s.optString("id"));
                    return "Will run right after this task: " + s.optString("goal");
                }
                default: {
                    String goal = in.optString("goal").trim();
                    if (goal.isEmpty()) return "error: goal is required (the task to run, as a full instruction)";
                    JSONObject s = blank(c, goal);
                    applyWhen(s, in.optString("when"), System.currentTimeMillis());
                    String lk = in.optString("locked", "").toLowerCase(Locale.ROOT);
                    if (lk.equals("alarm") || lk.equals("notify") || lk.equals("unlock")) s.put("locked", lk);
                    if (in.has("quiet")) s.put("quiet", in.optBoolean("quiet"));
                    put(c, s);
                    JSONObject saved = get(c, s.optString("id"));
                    return "Scheduled (id " + s.optString("id") + "): " + describe(c, saved) + ", next " + when(c, saved.optLong("next"))
                            + ". If the phone is locked: " + lockedLabel(saved.optString("locked")).toLowerCase(Locale.ROOT) + "."
                            + (canExact(c) ? "" : " Note: exact alarms are off, so it may run a few minutes late (Orca → Scheduled to fix).");
                }
            }
        } catch (IllegalArgumentException e) {
            return "error: " + e.getMessage();
        } catch (Exception e) {
            return "error: " + e.getMessage();
        }
    }

    private static JSONObject find(Context c, JSONObject in) {
        String id = in.optString("id");
        if (!id.isEmpty()) return get(c, id);
        String g = in.optString("goal").toLowerCase(Locale.ROOT);
        if (g.isEmpty()) return null;
        JSONArray a = all(c);
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i).optString("goal").toLowerCase(Locale.ROOT).contains(g)) return a.optJSONObject(i);
        return null;
    }

    // ================================================================== receiver

    public static class Receiver extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent in) {
            String a = in.getAction() == null ? "" : in.getAction();
            String id = in.getStringExtra("id");
            switch (a) {
                case Intent.ACTION_BOOT_COMPLETED: case Intent.ACTION_MY_PACKAGE_REPLACED:
                case Intent.ACTION_TIME_CHANGED: case Intent.ACTION_TIMEZONE_CHANGED:
                case "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED":
                    rescheduleAll(c, Intent.ACTION_BOOT_COMPLETED.equals(a));
                    break;
                case A_FIRE:
                    if (in.getBooleanExtra("snooze", false)) { JSONObject s = get(c, id); if (s != null) dispatch(c, s, false); }
                    else fire(c, id);
                    break;
                case A_SNOOZE: snooze(c, id, 10); break;
                case A_SKIP: cancelNote(c, id); unqueue(c, id); break;
            }
        }
    }

    static synchronized void unqueue(Context c, String id) {
        Prefs p = new Prefs(c);
        try {
            JSONArray q = new JSONArray(p.s(PENDING, "[]")), out = new JSONArray();
            for (int i = 0; i < q.length(); i++) if (!q.optJSONObject(i).optString("id").equals(id)) out.put(q.optJSONObject(i));
            p.putS(PENDING, out.toString());
        } catch (Exception ignored) { }
    }
}
