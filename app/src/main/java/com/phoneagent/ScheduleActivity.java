package com.phoneagent;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

/**
 * The Scheduled page (like ChatGPT's "Scheduled" / Gemini's "Scheduled actions"): every task with when it runs next,
 * a pause switch, run now / edit / delete — plus the editor with Orca's phone-specific part: what to do when the
 * phone is locked (themed alarm, notification, or run on unlock).
 */
public class ScheduleActivity extends Activity {
    private Prefs prefs;
    private LinearLayout root, body;
    private ScrollView scroll;
    private JSONObject editing;          // null = list
    private final Runnable refresher = () -> { if (editing == null) renderList(); };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.setup(this);
        prefs = new Prefs(this);
        root = Ui.col(this);
        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        body = Ui.col(this);
        body.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 20), Ui.dp(this, 40));
        scroll.addView(body);
        setContentView(root);
        Ui.applyInsets(root);
        String goal = getIntent().getStringExtra("goal");
        String edit = getIntent().getStringExtra("edit");
        if (edit != null && Schedules.get(this, edit) != null) openEditor(Schedules.get(this, edit));
        else if (goal != null) openEditor(Schedules.blank(this, goal));
        else renderList();
    }

    @Override protected void onResume() { super.onResume(); SessionStore.LISTENERS.add(refresher); if (editing == null) renderList(); }
    @Override protected void onPause() { super.onPause(); SessionStore.LISTENERS.remove(refresher); }

    @Override public void onBackPressed() {
        if (editing != null && getIntent().getStringExtra("goal") == null && getIntent().getStringExtra("edit") == null) { editing = null; renderList(); }
        else super.onBackPressed();
    }

    private void frame(String title, View... actions) {
        root.removeAllViews();
        LinearLayout bar = Ui.topBar(this, title, true, actions);
        bar.getChildAt(0).setOnClickListener(v -> onBackPressed());
        root.addView(bar);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        body.removeAllViews();
        scroll.scrollTo(0, 0);
    }

    // ================================================================== list

    private void renderList() {
        ImageView add = Ui.iconButton(this, R.drawable.ic_plus, "New scheduled task");
        add.setOnClickListener(v -> openEditor(Schedules.blank(this, "")));
        frame("Scheduled", add);

        permissionBanners();

        JSONArray a = Schedules.all(this);
        if (a.length() == 0) { empty(); return; }

        int active = 0;
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i).optBoolean("on", true)) active++;
        TextView sum = Ui.text(this, active + " active · runs on this phone even when Orca is closed", 13, Ui.MUTED, Ui.W600);
        sum.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), 0, Ui.dp(this, 12));
        body.addView(sum);

        // soonest first, paused at the bottom
        java.util.List<JSONObject> list = new java.util.ArrayList<>();
        for (int i = 0; i < a.length(); i++) list.add(a.optJSONObject(i));
        list.sort((x, y) -> {
            boolean xo = x.optBoolean("on", true), yo = y.optBoolean("on", true);
            if (xo != yo) return xo ? -1 : 1;
            return Long.compare(x.optLong("next", Long.MAX_VALUE), y.optLong("next", Long.MAX_VALUE));
        });
        int k = 0;
        for (JSONObject s : list) {
            View card = card(s);
            LinearLayout.LayoutParams lp = Ui.matchWrap();
            lp.bottomMargin = Ui.dp(this, 12);
            body.addView(card, lp);
            Motion.enter(card, k++);
        }
        defaults();
    }

    private View card(JSONObject s) {
        String id = s.optString("id");
        boolean on = s.optBoolean("on", true);
        LinearLayout c = Ui.card(this);
        c.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14));
        LinearLayout top = Ui.row(this);
        top.setGravity(Gravity.TOP);
        FrameLayout icon = Ui.mintIcon(this, s.optString("locked").equals("alarm") ? R.drawable.ic_clock : R.drawable.ic_notify, 40, 20);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        il.setMarginEnd(Ui.dp(this, 12));
        top.addView(icon, il);
        LinearLayout t = Ui.col(this);
        TextView goal = Ui.text(this, s.optString("goal"), 15, on ? Ui.TEXT : Ui.MUTED, Ui.W700);
        goal.setMaxLines(2);
        goal.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.addView(goal);
        TextView when = Ui.text(this, Schedules.describe(this, s), 13, Ui.MUTED, Ui.W600);
        when.setPadding(0, Ui.dp(this, 2), 0, 0);
        t.addView(when);
        top.addView(t, Ui.weight());
        Switch sw = Ui.toggle(this, on, Ui.SUCCESS);
        sw.setOnCheckedChangeListener((b, v) -> { Schedules.setOn(this, id, v); Motion.snack(this, v ? "Resumed" : "Paused", null, null); });
        top.addView(sw);
        c.addView(top);

        LinearLayout chips = Ui.row(this);
        chips.setPadding(Ui.dp(this, 52), Ui.dp(this, 10), 0, 0);
        chips.addView(tag(on ? "Next · " + Schedules.when(this, s.optLong("next")) : "Paused", on));
        chips.addView(tag("Locked → " + Schedules.lockedLabel(s.optString("locked")), false));
        if (s.optBoolean("quiet")) chips.addView(tag("Only if new", false));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(chips);
        c.addView(hs);

        if (s.optLong("lastRun") > 0) {
            JSONObject ses = SessionStore.load(this, s.optString("lastSession"));
            String st = ses == null ? "" : Ui.statusLabel(ses.optString("status"));
            TextView last = Ui.text(this, "Last run " + Ui.when(s.optLong("lastRun")) + (st.isEmpty() ? "" : " · " + st) + "  ›", 12.5f, Ui.MUTED, Ui.W600);
            last.setPadding(Ui.dp(this, 52), Ui.dp(this, 8), 0, 0);
            if (ses != null) last.setOnClickListener(v -> startActivity(new Intent(this, SessionActivity.class).putExtra("id", ses.optString("id"))));
            c.addView(last);
        }
        c.setOnClickListener(v -> openEditor(Schedules.get(this, id)));
        c.setOnLongClickListener(v -> { menu(v, id); return true; });
        Motion.press(c, false);
        return c;
    }

    private void menu(View anchor, String id) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, "Run now");
        m.getMenu().add(0, 2, 1, "Edit");
        m.getMenu().add(0, 3, 2, "Delete");
        m.setOnMenuItemClickListener(it -> {
            JSONObject s = Schedules.get(this, id);
            if (s == null) return true;
            if (it.getItemId() == 1) runNow(s);
            else if (it.getItemId() == 2) openEditor(s);
            else confirmDelete(id);
            return true;
        });
        m.show();
    }

    private void runNow(JSONObject s) {
        if (AgentService.instance == null) { Motion.snack(this, "Turn on Orca's accessibility access first.", "Open", () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))); return; }
        if (AgentService.running) { Schedules.queue(this, s.optString("id")); Motion.snack(this, "Orca is busy — it'll run right after.", null, null); return; }
        AgentService.instance.runScheduled(s, false);
        moveTaskToBack(true);
    }

    private void confirmDelete(String id) {
        Ui.dialog(this).setTitle("Delete this scheduled task?").setPositiveButton("Delete", (d, w) -> {
            Schedules.delete(this, id);
            if (editing != null) { editing = null; if (getIntent().getStringExtra("edit") != null) { finish(); return; } }
            renderList();
        }).setNegativeButton("Cancel", null).show();
    }

    private TextView tag(String s, boolean strong) {
        TextView t = Ui.text(this, s, 12, strong ? Ui.MINT : Ui.SOFT, Ui.W700);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Ui.dp(this, 99));
        g.setColor(strong ? Ui.MINT_SOFT : Ui.VSOFT);
        t.setBackground(g);
        t.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginEnd(Ui.dp(this, 6));
        t.setLayoutParams(lp);
        return t;
    }

    private void empty() {
        LinearLayout e = Ui.col(this);
        e.setGravity(Gravity.CENTER_HORIZONTAL);
        e.setPadding(0, Ui.dp(this, 24), 0, Ui.dp(this, 8));
        FrameLayout ic = Ui.mintIcon(this, R.drawable.ic_clock, 72, 34);
        e.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 72), Ui.dp(this, 72)));
        TextView h = Ui.text(this, "Nothing scheduled yet", 18, Ui.TEXT, Ui.W800);
        h.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 4));
        e.addView(h);
        TextView sub = Ui.text(this, "Ask Orca to do something later or on repeat — “every weekday at 9…”, “in 30 minutes…” — or set one up here.", 14, Ui.MUTED, Ui.W400);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 18));
        e.addView(sub);
        body.addView(e);
        String[][] ex = {
                {"Every morning at 7:30", "Open Weather and read me today's forecast", "daily at 7:30"},
                {"Weekdays at 9:00", "Open Spotify and play my focus playlist", "weekdays at 9:00"},
                {"Every 2 hours", "Check Gmail and tell me if anything urgent came in", "every 2h"},
                {"Sundays at 19:00", "Open Calendar and summarise my week ahead", "sun at 19:00"},
        };
        LinearLayout g = Ui.col(this);
        for (String[] x : ex) {
            View r = Ui.navRow(this, R.drawable.ic_spark, x[1], x[0], null, v -> {
                JSONObject s = Schedules.blank(this, x[1]);
                try { Schedules.applyWhen(s, x[2], System.currentTimeMillis()); if (x[2].contains("every 2h")) s.put("quiet", true); } catch (Exception ignored) { }
                openEditor(s);
            });
            g.addView(r);
        }
        body.addView(Ui.group(this, g));
        TextView add = Ui.primary(this, "New scheduled task");
        add.setOnClickListener(v -> openEditor(Schedules.blank(this, "")));
        LinearLayout.LayoutParams al = Ui.matchWrap();
        al.topMargin = Ui.dp(this, 16);
        body.addView(add, al);
        defaults();
    }

    private void defaults() {
        label("Other apps");
        body.addView(Ui.group(this, Ui.switchRow(this, "Let automation apps start tasks", "Tasker, MacroDroid and others can send com.phoneagent.RUN_TASK",
                prefs.externalAutomation(), v -> prefs.putB("external_automation", v))));
    }

    private void permissionBanners() {
        if (AgentService.instance == null)
            banner("Orca's accessibility access is off", "Scheduled tasks can't run until it's on.", "Turn on",
                    () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        if (!Schedules.canExact(this) && Build.VERSION.SDK_INT >= 31)
            banner("Allow exact alarms", "Without it Android may run tasks a few minutes late.", "Allow",
                    () -> startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName()))));
        if (!Notifier.allowed(this))
            banner("Notifications are off", "You won't hear about locked-phone tasks or results.", "Turn on",
                    () -> startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
        boolean usesAlarm = false;
        JSONArray a = Schedules.all(this);
        for (int i = 0; i < a.length(); i++) if ("alarm".equals(a.optJSONObject(i).optString("locked"))) usesAlarm = true;
        if (usesAlarm && !Schedules.canFullScreen(this))
            banner("Allow full-screen alarms", "Needed to show the alarm over your lock screen.", "Allow",
                    () -> startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + getPackageName()))));
    }

    private void banner(String title, String sub, String action, Runnable r) {
        LinearLayout b = Ui.row(this);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Ui.dp(this, 18));
        g.setColor(0xFFFFF4E5);
        g.setStroke(Math.max(1, Ui.dp(this, 1)), 0x33B8660F);
        b.setBackground(g);
        b.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12));
        LinearLayout t = Ui.col(this);
        t.addView(Ui.text(this, title, 14, Ui.TEXT, Ui.W700));
        t.addView(Ui.text(this, sub, 12.5f, Ui.MUTED, Ui.W400));
        b.addView(t, Ui.weight());
        TextView go = Ui.chip(this, action, true);
        go.setOnClickListener(v -> r.run());
        b.addView(go);
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.bottomMargin = Ui.dp(this, 10);
        body.addView(b, lp);
    }

    // ================================================================== editor

    private EditText goalIn;
    private LinearLayout whenBox, lockedBox, alarmBox;
    private TextView nextLine;

    private void openEditor(JSONObject s) {
        try { editing = new JSONObject(s.toString()); } catch (Exception e) { return; }
        boolean isNew = Schedules.get(this, editing.optString("id")) == null;
        frame(isNew ? "New scheduled task" : "Edit scheduled task");

        label("What should Orca do?");
        goalIn = Ui.input(this, "e.g. Open WhatsApp and read me my unread messages", editing.optString("goal"), false);
        goalIn.setMinLines(2);
        goalIn.setMaxLines(5);
        goalIn.setGravity(Gravity.TOP);
        goalIn.setSingleLine(false);
        goalIn.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        body.addView(goalIn, Ui.matchWrap());

        label("When");
        String[] kinds = {"once", "daily", "weekdays", "weekly", "interval"};
        int sel = 1;
        for (int i = 0; i < kinds.length; i++) if (kinds[i].equals(editing.optString("kind"))) sel = i;
        if ("weekends".equals(editing.optString("kind"))) sel = 3;
        body.addView(Ui.options(this, new String[]{"Once", "Daily", "Weekdays", "Weekly", "Repeat"}, sel, i -> {
            put("kind", kinds[i]);
            if (kinds[i].equals("once") && editing.optLong("at") < System.currentTimeMillis()) put("at", defaultOnce());
            if (kinds[i].equals("interval")) put("anchor", System.currentTimeMillis() + editing.optInt("every", 60) * 60_000L);
            renderWhen();
        }), Ui.matchWrap());
        whenBox = Ui.col(this);
        body.addView(whenBox, Ui.matchWrap());
        nextLine = Ui.text(this, "", 13, Ui.MINT, Ui.W700);
        nextLine.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), 0, 0);
        body.addView(nextLine);
        renderWhen();

        label("If your phone is locked");
        TextView lead = Ui.text(this, "Unlocked: Orca shows a 5-second heads-up, then starts. Locked with a PIN, pattern or fingerprint: Android doesn't let any app unlock it, so choose:", 13, Ui.MUTED, Ui.W400);
        lead.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), Ui.dp(this, 10));
        body.addView(lead);
        lockedBox = Ui.col(this);
        body.addView(lockedBox, Ui.matchWrap());
        alarmBox = Ui.col(this);
        body.addView(alarmBox, Ui.matchWrap());
        renderLocked();

        label("Results");
        body.addView(Ui.group(this, Ui.switchRow(this, "Only tell me if something's new",
                "For checks like “any urgent email?” — no notification when there's nothing to report", editing.optBoolean("quiet"), v -> put("quiet", v))));

        TextView save = Ui.primary(this, isNew ? "Schedule it" : "Save");
        save.setOnClickListener(v -> save());
        LinearLayout.LayoutParams sl = Ui.matchWrap();
        sl.topMargin = Ui.dp(this, 26);
        body.addView(save, sl);
        if (!isNew) {
            LinearLayout r = Ui.row(this);
            TextView run = Ui.outline(this, "Run now");
            run.setOnClickListener(v -> { save(); JSONObject s2 = Schedules.get(this, editing == null ? s.optString("id") : editing.optString("id")); if (s2 != null) runNow(s2); });
            TextView del = Ui.outline(this, "Delete");
            del.setTextColor(Ui.DANGER);
            del.setOnClickListener(v -> confirmDelete(editing.optString("id")));
            LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, -2, 1);
            a.setMarginEnd(Ui.dp(this, 10));
            r.addView(run, a);
            r.addView(del, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams rl = Ui.matchWrap();
            rl.topMargin = Ui.dp(this, 10);
            body.addView(r, rl);
        }
        if (editing.optString("goal").isEmpty()) goalIn.post(() -> goalIn.requestFocus());
    }

    private long defaultOnce() {
        Calendar c = Calendar.getInstance();
        c.add(Calendar.HOUR_OF_DAY, 1);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        return c.getTimeInMillis();
    }

    private void put(String k, Object v) { try { editing.put(k, v); } catch (Exception ignored) { } updateNext(); }

    private void updateNext() {
        if (nextLine == null || editing == null) return;
        long n = Schedules.nextAfter(editing, System.currentTimeMillis());
        nextLine.setText(n > 0 ? "Next run: " + Schedules.when(this, n) : "That time has passed — pick a later one");
        nextLine.setTextColor(n > 0 ? Ui.MINT : Ui.DANGER);
    }

    private void renderWhen() {
        whenBox.removeAllViews();
        String kind = editing.optString("kind");
        whenBox.setPadding(0, Ui.dp(this, 10), 0, 0);
        if (kind.equals("interval")) {
            int[] mins = {15, 30, 60, 120, 180, 360, 720};
            String[] lab = {"15 min", "30 min", "1 h", "2 h", "3 h", "6 h", "12 h"};
            LinearLayout r = Ui.row(this);
            for (int i = 0; i < mins.length; i++) {
                final int m = mins[i];
                TextView ch = Ui.chip(this, "Every " + lab[i], editing.optInt("every", 60) == m);
                ch.setOnClickListener(v -> { put("every", m); put("anchor", System.currentTimeMillis() + m * 60_000L); renderWhen(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.setMarginEnd(Ui.dp(this, 8));
                r.addView(ch, lp);
            }
            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            hs.addView(r);
            whenBox.addView(hs);
            updateNext();
            return;
        }
        if (kind.equals("weekly") || kind.equals("weekends")) {
            if (kind.equals("weekends")) { put("kind", "weekly"); put("days", new JSONArray().put(Calendar.SATURDAY).put(Calendar.SUNDAY)); }
            LinearLayout r = Ui.row(this);
            int[] order = {Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY};
            String[] l = {"M", "T", "W", "T", "F", "S", "S"};
            for (int i = 0; i < 7; i++) {
                final int d = order[i];
                boolean on = hasDay(d);
                TextView ch = Ui.text(this, l[i], 14, on ? Color.WHITE : Ui.TEXT, Ui.W800);
                ch.setGravity(Gravity.CENTER);
                GradientDrawable g = new GradientDrawable();
                g.setShape(GradientDrawable.OVAL);
                g.setColor(on ? Ui.TEXT : Color.WHITE);
                g.setStroke(Math.max(1, Ui.dp(this, 1)), on ? Ui.TEXT : Ui.LINE);
                ch.setBackground(g);
                ch.setOnClickListener(v -> { toggleDay(d); renderWhen(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 42), 1);
                lp.setMarginEnd(i < 6 ? Ui.dp(this, 6) : 0);
                r.addView(ch, lp);
            }
            whenBox.addView(r, Ui.matchWrap());
        }
        if (kind.equals("once")) {
            long at = editing.optLong("at") > 0 ? editing.optLong("at") : defaultOnce();
            if (editing.optLong("at") <= 0) put("at", at);
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(at);
            View date = Ui.navRow(this, R.drawable.ic_clock, "Date", null, new java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()).format(c.getTime()), v ->
                    new DatePickerDialog(this, (dp, y, m, d) -> {
                        Calendar k = Calendar.getInstance();
                        k.setTimeInMillis(editing.optLong("at"));
                        k.set(y, m, d);
                        put("at", k.getTimeInMillis());
                        renderWhen();
                    }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show());
            View time = timeRow(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), (h, m) -> {
                Calendar k = Calendar.getInstance();
                k.setTimeInMillis(editing.optLong("at"));
                k.set(Calendar.HOUR_OF_DAY, h);
                k.set(Calendar.MINUTE, m);
                k.set(Calendar.SECOND, 0);
                put("at", k.getTimeInMillis());
                renderWhen();
            });
            whenBox.addView(Ui.group(this, date, time), Ui.matchWrap());
        } else {
            View time = timeRow(editing.optInt("hour", 8), editing.optInt("min", 0), (h, m) -> { put("hour", h); put("min", m); renderWhen(); });
            LinearLayout.LayoutParams lp = Ui.matchWrap();
            lp.topMargin = Ui.dp(this, kind.equals("weekly") ? 10 : 0);
            whenBox.addView(Ui.group(this, time), lp);
        }
        updateNext();
    }

    private interface TimeSet { void on(int h, int m); }

    private View timeRow(int h, int m, TimeSet set) {
        LinearLayout r = Ui.row(this);
        r.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        r.setBackgroundResource(R.drawable.bg_ripple);
        TextView l = Ui.text(this, "Time", 15, Ui.TEXT, Ui.W700);
        r.addView(l, Ui.weight());
        TextView big = Ui.text(this, Schedules.time(this, h, m), 26, Ui.TEXT, Ui.W800);
        big.setFontFeatureSettings("tnum");
        big.setLetterSpacing(-0.02f);
        r.addView(big);
        r.setOnClickListener(v -> new TimePickerDialog(this, (tp, hh, mm) -> set.on(hh, mm), h, m, DateFormat.is24HourFormat(this)).show());
        return r;
    }

    private boolean hasDay(int d) {
        JSONArray a = editing.optJSONArray("days");
        for (int i = 0; a != null && i < a.length(); i++) if (a.optInt(i) == d) return true;
        return false;
    }

    private void toggleDay(int d) {
        JSONArray a = editing.optJSONArray("days"), out = new JSONArray();
        boolean had = false;
        for (int i = 0; a != null && i < a.length(); i++) { if (a.optInt(i) == d) had = true; else out.put(a.optInt(i)); }
        if (!had) out.put(d);
        put("days", out);
    }

    private void renderLocked() {
        lockedBox.removeAllViews();
        String cur = editing.optString("locked", "notify");
        String[][] opts = {
                {"alarm", "Alarm", "A full-screen alarm with your theme and sound. Unlock to run."},
                {"notify", "Notification", "A notification with Unlock & run, Snooze and Skip."},
                {"unlock", "Run when I unlock", "Waits quietly and starts as soon as you unlock (up to 6 h)."},
        };
        int[] icons = {R.drawable.ic_clock, R.drawable.ic_notify, R.drawable.ic_lock};
        LinearLayout g = Ui.col(this);
        g.setBackgroundResource(R.drawable.bg_card);
        g.setClipToOutline(true);
        Ui.lift(g, 2);
        for (int i = 0; i < opts.length; i++) {
            final String key = opts[i][0];
            boolean on = key.equals(cur);
            LinearLayout r = Ui.row(this);
            r.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
            r.setBackgroundResource(R.drawable.bg_ripple);
            FrameLayout ic = Ui.mintIcon(this, icons[i], 38, 19);
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38));
            il.setMarginEnd(Ui.dp(this, 12));
            r.addView(ic, il);
            LinearLayout t = Ui.col(this);
            t.addView(Ui.text(this, opts[i][1], 15, Ui.TEXT, Ui.W700));
            t.addView(Ui.text(this, opts[i][2], 12.5f, Ui.MUTED, Ui.W400));
            r.addView(t, Ui.weight());
            View radio = new View(this);
            GradientDrawable rg = new GradientDrawable();
            rg.setShape(GradientDrawable.OVAL);
            rg.setColor(on ? Ui.TEXT : Color.WHITE);
            rg.setStroke(Ui.dp(this, on ? 6 : 2), on ? Ui.TEXT : Ui.LINE);
            if (on) { rg.setColor(Color.WHITE); }
            radio.setBackground(rg);
            r.addView(radio, new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));
            r.setOnClickListener(v -> { put("locked", key); prefs.putS("sched_locked_default", key); renderLocked(); });
            if (i > 0) g.addView(Ui.divider(this));
            g.addView(r, Ui.matchWrap());
        }
        lockedBox.addView(g, Ui.matchWrap());
        renderAlarm();
    }

    private void renderAlarm() {
        alarmBox.removeAllViews();
        if (!"alarm".equals(editing.optString("locked"))) return;
        TextView st = Ui.label(this, "Alarm style");
        st.setPadding(Ui.dp(this, 4), Ui.dp(this, 22), 0, Ui.dp(this, 10));
        alarmBox.addView(st);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        LinearLayout r = Ui.row(this);
        r.setPadding(0, 0, 0, Ui.dp(this, 4));
        String cur = editing.optString("theme", "mint");
        for (int i = 0; i < Schedules.THEMES.length; i++) {
            final String th = Schedules.THEMES[i];
            boolean on = th.equals(cur);
            LinearLayout cell = Ui.col(this);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            FrameLayout sw = new FrameLayout(this);
            GradientDrawable g = ScheduleAlarmActivity.gradient(th);
            g.setCornerRadius(Ui.dp(this, 18));
            g.setStroke(Ui.dp(this, on ? 3 : 1), on ? Ui.TEXT : 0x1A000000);
            sw.setBackground(g);
            ImageView orb = new ImageView(this);
            orb.setImageResource(R.drawable.orb);
            orb.setAlpha(0.95f);
            sw.addView(orb, new FrameLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30), Gravity.CENTER));
            TextView clock = Ui.text(this, "7:30", 11, ScheduleAlarmActivity.ink(th), Ui.W800);
            FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            cl.topMargin = Ui.dp(this, 8);
            sw.addView(clock, cl);
            cell.addView(sw, new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 96)));
            TextView name = Ui.text(this, Schedules.THEME_NAMES[i], 12, on ? Ui.TEXT : Ui.MUTED, Ui.W700);
            name.setPadding(0, Ui.dp(this, 6), 0, 0);
            cell.addView(name);
            cell.setOnClickListener(v -> { put("theme", th); prefs.putS("sched_theme_default", th); renderAlarm(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginEnd(Ui.dp(this, 12));
            r.addView(cell, lp);
        }
        hs.addView(r);
        alarmBox.addView(hs);

        String[] snd = {"chime", "alarm", "silent"};
        int si = 0;
        for (int i = 0; i < snd.length; i++) if (snd[i].equals(editing.optString("sound", "chime"))) si = i;
        TextView sl = Ui.text(this, "Sound", 13, Ui.MUTED, Ui.W700);
        sl.setPadding(Ui.dp(this, 4), Ui.dp(this, 14), 0, Ui.dp(this, 8));
        alarmBox.addView(sl);
        alarmBox.addView(Ui.options(this, new String[]{"Gentle chime", "Alarm", "Silent"}, si, i -> put("sound", snd[i])), Ui.matchWrap());
        LinearLayout.LayoutParams gl = Ui.matchWrap();
        gl.topMargin = Ui.dp(this, 12);
        View vib = Ui.switchRow(this, "Vibrate", null, editing.optBoolean("vibrate", true), v -> put("vibrate", v));
        View prev = Ui.navRow(this, R.drawable.ic_spark, "Preview alarm", "See and hear it now", null, v -> {
            collect();
            startActivity(new Intent(this, ScheduleAlarmActivity.class).putExtra("preview", editing.toString()));
        });
        alarmBox.addView(Ui.group(this, vib, prev), gl);
        if (!Schedules.canFullScreen(this)) {
            TextView w = Ui.text(this, "Android needs you to allow full-screen alarms for Orca, or you'll get a notification instead.  Allow ›", 12.5f, Ui.WARN, Ui.W600);
            w.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), 0, 0);
            w.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + getPackageName()))));
            alarmBox.addView(w);
        }
    }

    private void collect() { put("goal", goalIn.getText().toString().trim()); }

    private void save() {
        collect();
        if (editing.optString("goal").isEmpty()) { goalIn.setError("Tell Orca what to do"); goalIn.requestFocus(); return; }
        if (Schedules.nextAfter(editing, System.currentTimeMillis()) < 0) { Motion.snack(this, "That time has passed — pick a later one.", null, null); return; }
        put("on", true);
        Schedules.put(this, editing);
        JSONObject s = Schedules.get(this, editing.optString("id"));
        String msg = "Scheduled · next " + Schedules.when(this, s == null ? 0 : s.optLong("next"));
        editing = null;
        if (getIntent().getStringExtra("goal") != null || getIntent().getStringExtra("edit") != null) {
            getIntent().removeExtra("goal");
            getIntent().removeExtra("edit");
        }
        renderList();
        Motion.snack(this, msg, null, null);
        if (!Schedules.canExact(this) && Build.VERSION.SDK_INT >= 31) scroll.post(() -> scroll.smoothScrollTo(0, 0));
    }

    /**
     * Inline confirmation card shown where a task was scheduled by asking (like Gemini's card with a Pause button):
     * "Scheduled · Every day at 8:00 · Next tomorrow 8:00" + Pause/Resume + Edit.
     */
    static View scheduledCard(android.content.Context c, String id, Runnable changed, Runnable beforeOpen) {
        JSONObject s = Schedules.get(c, id);
        LinearLayout card = Ui.col(c);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Ui.dp(c, 16));
        g.setColor(Ui.MINT_SOFT);
        card.setBackground(g);
        card.setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12));
        if (s == null) return card;
        boolean on = s.optBoolean("on", true);
        LinearLayout head = Ui.row(c);
        ImageView ic = new ImageView(c);
        ic.setImageResource(R.drawable.ic_clock);
        ic.setColorFilter(Ui.MINT);
        head.addView(ic, new LinearLayout.LayoutParams(Ui.dp(c, 16), Ui.dp(c, 16)));
        TextView tt = Ui.text(c, on ? "  Scheduled" : "  Paused", 12.5f, Ui.MINT, Ui.W700);
        head.addView(tt);
        card.addView(head);
        TextView goal = Ui.text(c, s.optString("goal"), 15, Ui.TEXT, Ui.W700);
        goal.setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 2));
        goal.setMaxLines(3);
        card.addView(goal);
        TextView when = Ui.text(c, Schedules.describe(c, s) + (on ? " · next " + Schedules.when(c, s.optLong("next")) : ""), 13, Ui.SOFT, Ui.W600);
        card.addView(when);
        LinearLayout row = Ui.row(c);
        row.setPadding(0, Ui.dp(c, 10), 0, 0);
        TextView pause = Ui.chip(c, on ? "Pause" : "Resume", false);
        pause.setOnClickListener(v -> { Schedules.setOn(c, id, !on); if (changed != null) changed.run(); });
        TextView edit = Ui.chip(c, "Edit", false);
        edit.setOnClickListener(v -> {
            if (beforeOpen != null) beforeOpen.run();
            c.startActivity(new Intent(c, ScheduleActivity.class).putExtra("edit", id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        });
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, -2);
        pl.setMarginEnd(Ui.dp(c, 8));
        row.addView(pause, pl);
        row.addView(edit, new LinearLayout.LayoutParams(-2, -2));
        card.addView(row);
        return card;
    }

    private void label(String s) {
        TextView t = Ui.label(this, s);
        t.setPadding(Ui.dp(this, 4), Ui.dp(this, 22), 0, Ui.dp(this, 10));
        body.addView(t);
    }
}
