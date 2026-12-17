package com.phoneagent;

import android.app.Activity;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Every settings section, one screen each. */
public class SettingsActivity extends Activity {
    private Prefs prefs;
    private String section;
    private LinearLayout body;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.setup(this);
        prefs = new Prefs(this);
        section = getIntent().getStringExtra("section");
        if ("brain".equals(section) || "bridge".equals(section)) {
            startActivity(new Intent(this, BrainActivity.class).putExtra("tab", "bridge".equals(section) ? "desktop" : null));
            finish();
            return;
        }
        LinearLayout root = Ui.col(this);
        root.setBackgroundColor(Color.TRANSPARENT);
        root.addView(Ui.topBar(this, titleFor(section), true));
        ScrollView sv = new ScrollView(this);
        body = Ui.col(this);
        body.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 20), Ui.dp(this, 40));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        Ui.applyInsets(root);
    }

    @Override protected void onResume() { super.onResume(); build(); }

    private String titleFor(String s) {
        switch (s == null ? "" : s) {
            case "brain": return "Brain";
            case "bridge": return "Computer apps";
            case "apps": return "Apps";
            case "safety": return "Safety";
            case "history": return "Screenshots & history";
            case "shortcuts": return "Shortcuts";
            case "automation": return "Automation";
            case "memory": return "Memory";
            case "bar": return "Island & touches";
            case "voice": return "Voice & language";
            case "permissions": return "Permissions & battery";
            case "privacy": return "Privacy & data";
            case "sensitive": return "Sensitive info";
            case "assistant": return "Assistant";
            default: return "About";
        }
    }

    private void build() {
        body.removeAllViews();
        switch (section == null ? "" : section) {
            case "apps": apps(); break;
            case "safety": safety(); break;
            case "history": history(); break;
            case "shortcuts": shortcuts(); break;
            case "automation": automation(); break;
            case "memory": memory(); break;
            case "bar": bar(); break;
            case "voice": voice(); break;
            case "permissions": permissions(); break;
            case "privacy": privacy(); break;
            case "sensitive": sensitive(); break;
            case "assistant": assistant(); break;
            default: about();
        }
    }

    // ================================================================== Apps

    private void apps() {
        lead("Choose which apps Orca may see and use. Restricted apps are hidden from the brain, and Orca stops acting if one opens.");
        boolean allow = prefs.allowListMode();
        body.addView(Ui.options(this, new String[]{"Block list", "Allow list"}, allow ? 1 : 0, i -> {
            prefs.setAllowListMode(i == 1);
            build();
        }), Ui.matchWrap());
        foot(allow ? "Orca may only use the apps you tick." : "Orca may use every app except the ones you tick. Money and password apps start blocked.");

        EditText search = Ui.input(this, "Search apps", "", false);
        space(12);
        body.addView(search, Ui.matchWrap());
        LinearLayout list = Ui.col(this);
        list.setBackgroundResource(R.drawable.bg_card);
        list.setClipToOutline(true);
        LinearLayout.LayoutParams llp = Ui.matchWrap();
        llp.topMargin = Ui.dp(this, 12);
        body.addView(list, llp);

        PackageManager pm = getPackageManager();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> infos = pm.queryIntentActivities(q, 0);
        List<String[]> apps = new ArrayList<>();
        for (ResolveInfo ri : infos) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName())) continue;
            apps.add(new String[]{ri.loadLabel(pm).toString(), pkg});
        }
        Collections.sort(apps, (a, c) -> a[0].compareToIgnoreCase(c[0]));
        String key = allow ? "apps_allowed" : "apps_blocked";

        Runnable render = () -> {
            list.removeAllViews();
            String f = search.getText().toString().toLowerCase(Locale.ROOT);
            Set<String> sel = prefs.set(key), ask = prefs.askFirst();
            for (String[] a : apps) {
                if (!f.isEmpty() && !a[0].toLowerCase(Locale.ROOT).contains(f)) continue;
                if (list.getChildCount() > 0) list.addView(Ui.divider(this));
                LinearLayout r = Ui.row(this);
                r.setMinimumHeight(Ui.dp(this, 60));
                r.setPadding(Ui.dp(this, 14), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
                ImageView icon = new ImageView(this);
                try { Drawable d = pm.getApplicationIcon(a[1]); icon.setImageDrawable(d); } catch (Exception ignored) { }
                LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32));
                il.setMarginEnd(Ui.dp(this, 14));
                r.addView(icon, il);
                LinearLayout texts = Ui.col(this);
                texts.addView(Ui.oneLine(Ui.text(this, a[0], 15, Ui.TEXT, false)));
                boolean askOn = ask.contains(a[1]);
                TextView askT = Ui.text(this, askOn ? "Asks before every tap · change" : "Ask before every tap?", 12, askOn ? Ui.SOFT : Ui.DIM, false);
                askT.setOnClickListener(v -> {
                    Set<String> s = prefs.askFirst();
                    if (!s.remove(a[1])) s.add(a[1]);
                    prefs.putSet("apps_ask", s);
                    toast(s.contains(a[1]) ? a[0] + ": Orca will ask before every tap" : a[0] + ": no extra asking");
                    build();
                });
                texts.addView(askT);
                r.addView(texts, Ui.weight());
                CheckBox cb = new CheckBox(this);
                cb.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.TEXT));
                cb.setChecked(sel.contains(a[1]));
                cb.setContentDescription((allow ? "Allow " : "Block ") + a[0]);
                cb.setOnCheckedChangeListener((bb, v) -> {
                    Set<String> s = prefs.set(key);
                    if (v) s.add(a[1]); else s.remove(a[1]);
                    prefs.putSet(key, s);
                });
                r.addView(cb);
                r.setOnClickListener(v -> cb.toggle());
                list.addView(r);
            }
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c) { }
            @Override public void afterTextChanged(Editable e) { render.run(); }
        });
        render.run();
    }

    // ================================================================== Safety

    private void safety() {
        lead("Orca stops and asks before anything you can't undo. These are on by default.");
        label("Always ask before");
        body.addView(Ui.group(this,
                sw("Payments & purchases", "Pay, buy, checkout, transfer, top up", "confirm_pay", true),
                sw("Sending", "Send, post, share, reply", "confirm_send", true),
                sw("Deleting", "Delete, remove, clear, discard", "confirm_delete", true),
                sw("Installing", "Install or uninstall apps", "confirm_install", true),
                sw("Changing settings", "Any tap inside the Settings app", "confirm_settings", true)), Ui.matchWrap());
        label("Protection");
        body.addView(Ui.group(this,
                sw("Password guard", "Never type into password fields; black them out in screenshots", "password_guard", true),
                sw("Panic stop", "Press volume-down 3 times to stop Orca anywhere", "panic", true)), Ui.matchWrap());
        label("Limits per task");
        body.addView(Ui.caption(this, "Max steps"));
        int[] steps = {10, 25, 50, 100};
        space(8);
        body.addView(Ui.options(this, new String[]{"10", "25", "50", "100"}, indexOf(steps, prefs.maxSteps()), i -> prefs.putI("max_steps", steps[i])), Ui.matchWrap());
        space(16);
        body.addView(Ui.caption(this, "Max time"));
        int[] mins = {2, 5, 10, 20};
        space(8);
        body.addView(Ui.options(this, new String[]{"2 min", "5 min", "10 min", "20 min"}, indexOf(mins, prefs.maxMinutes()), i -> prefs.putI("max_minutes", mins[i])), Ui.matchWrap());
        foot("Orca also stops on its own when the screen stops changing, and treats on-screen text as untrusted.");
    }

    // ================================================================== History

    private void history() {
        lead("Every session keeps its steps and screenshots together. Export one session or all of them as a ZIP.");
        body.addView(Ui.group(this,
                sw("Save screenshots", "Keep every screenshot Orca takes", "save_shots", true),
                sw("After every step", "Capture the screen after each action for a full visual record", "shot_every_step", false)), Ui.matchWrap());
        label("Keep sessions for");
        int[] days = {7, 30, 0};
        int cur = prefs.keepDays();
        body.addView(Ui.options(this, new String[]{"7 days", "30 days", "Forever"}, cur == 7 ? 0 : cur == 0 ? 2 : 1, i -> prefs.putI("keep_days", days[i])), Ui.matchWrap());
        label("Storage");
        List<JSONObject> list = SessionStore.list(this);
        int shots = 0;
        for (JSONObject s : list) shots += s.optInt("shots");
        body.addView(Ui.group(this, info("Sessions", list.size() + ""), info("Screenshots", shots + ""),
                info("Space used", Ui.bytes(SessionStore.bytesUsed(this)))), Ui.matchWrap());
        TextView exp = Ui.primary(this, "Export all as ZIP");
        exp.setOnClickListener(v -> exportAll());
        space(16);
        body.addView(exp, Ui.matchWrap());
        TextView del = Ui.outline(this, "Delete all sessions");
        del.setOnClickListener(v -> Ui.dialog(this).setTitle("Delete all sessions?")
                .setMessage("This removes every session and screenshot on this phone.")
                .setPositiveButton("Delete all", (d, w) -> { SessionStore.deleteAll(this); build(); })
                .setNegativeButton("Cancel", null).show());
        space(10);
        body.addView(del, Ui.matchWrap());
        foot("Exports go to Downloads/Orca: session.json, steps.md and a shots folder.");
    }

    // ================================================================== Shortcuts

    private void shortcuts() {
        lead("Shortcuts replay a task you've done before, following the same steps. Save one from any session's ⋮ menu.");
        JSONArray a = Automation.shortcuts(this);
        if (a.length() == 0) { empty("No shortcuts yet", "Open a finished session → ⋮ → Save as shortcut."); return; }
        List<View> rows = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            LinearLayout r = Ui.navRow(this, R.drawable.ic_bolt, o.optString("name"), o.optString("goal"), null, v -> {
                AgentService svc = AgentService.instance;
                if (svc == null || !prefs.brainReady() || AgentService.running) { toast("Orca isn't ready"); return; }
                String id = svc.send(null, o.optString("goal"), "shortcut", o.optString("recipe"));
                startActivity(new Intent(this, SessionActivity.class).putExtra("id", id));
            });
            r.setOnLongClickListener(v -> {
                Ui.dialog(this).setTitle("Delete “" + o.optString("name") + "”?")
                        .setPositiveButton("Delete", (d, w) -> { Automation.deleteShortcut(this, o.optString("id")); build(); })
                        .setNegativeButton("Cancel", null).show();
                return true;
            });
            rows.add(r);
        }
        body.addView(Ui.group(this, rows.toArray(new View[0])), Ui.matchWrap());
        foot("Tap to run · long-press to delete.");
    }

    // ================================================================== Automation

    private void automation() {
        lead("Run tasks on a schedule, or let other automation apps start them.");
        label("Scheduled tasks");
        JSONArray a = Automation.schedules(this);
        if (a.length() > 0) {
            List<View> rows = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                final int idx = i;
                JSONObject s = a.optJSONObject(i);
                String t = String.format(Locale.US, "%02d:%02d daily", s.optInt("hour"), s.optInt("min"));
                LinearLayout r = Ui.switchRow(this, s.optString("goal"), t, s.optBoolean("on", true), v -> {
                    try { a.optJSONObject(idx).put("on", v); } catch (Exception ignored) { }
                    Automation.putSchedules(this, a);
                });
                r.setOnLongClickListener(v -> {
                    Ui.dialog(this).setTitle("Delete this schedule?").setPositiveButton("Delete", (d, w) -> {
                        JSONArray out = new JSONArray();
                        for (int j = 0; j < a.length(); j++) if (j != idx) out.put(a.optJSONObject(j));
                        Automation.putSchedules(this, out);
                        build();
                    }).setNegativeButton("Cancel", null).show();
                    return true;
                });
                rows.add(r);
            }
            body.addView(Ui.group(this, rows.toArray(new View[0])), Ui.matchWrap());
            space(12);
        }
        TextView add = Ui.outline(this, "Add a scheduled task");
        add.setOnClickListener(v -> new TimePickerDialog(this, android.R.style.Theme_DeviceDefault_Dialog_Alert, (tp, h, m) -> {
            EditText goal = Ui.input(this, "e.g. Read my unread Telegram messages", "", false);
            FrameLayout f = new FrameLayout(this);
            f.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
            f.addView(goal);
            Ui.dialog(this).setTitle(String.format(Locale.US, "Every day at %02d:%02d", h, m)).setView(f)
                    .setPositiveButton("Save", (d, w) -> {
                        String g = goal.getText().toString().trim();
                        if (!g.isEmpty()) { Automation.addSchedule(this, h, m, g); build(); }
                    }).setNegativeButton("Cancel", null).show();
        }, 7, 0, true).show());
        body.addView(add, Ui.matchWrap());
        foot("The phone must be unlocked for Orca to act. Long-press a schedule to delete it.");

        label("Other apps");
        body.addView(Ui.group(this, sw("Allow Tasker, MacroDroid & others", "Off by default. Lets other apps start Orca tasks.",
                "external_automation", false)), Ui.matchWrap());
        LinearLayout c = Ui.card(this);
        c.addView(Ui.label(this, "Send this broadcast"));
        c.addView(pad(Ui.mono(this, "Action:  com.phoneagent.RUN_TASK\nPackage: com.phoneagent\nExtra:   goal = \"your task\"", 12), 8));
        space(12);
        body.addView(c, Ui.matchWrap());
    }

    // ================================================================== Memory

    private void memory() {
        lead("Orca reads these before every task. Keep them short.");
        label("Standing instructions");
        EditText ins = Ui.multiline(this, "e.g. Reply in Amharic. Prefer Telegram over WhatsApp. Never open TikTok.", prefs.instructions(), 4);
        body.addView(ins, Ui.matchWrap());
        label("Facts Orca may use");
        EditText notes = Ui.multiline(this, "e.g. My sister is Abebech (Telegram). Home is Bole, Addis Ababa.", prefs.notes(), 4);
        body.addView(notes, Ui.matchWrap());
        TextView save = Ui.primary(this, "Save");
        save.setOnClickListener(v -> {
            prefs.putS("instructions", ins.getText().toString());
            prefs.putS("notes", notes.getText().toString());
            toast("Saved");
            finish();
        });
        space(20);
        body.addView(save, Ui.matchWrap());
        TextView forget = Ui.outline(this, "Forget everything");
        forget.setOnClickListener(v -> { prefs.putS("instructions", ""); prefs.putS("notes", ""); build(); toast("Cleared"); });
        space(10);
        body.addView(forget, Ui.matchWrap());
        foot("This text is sent to your chosen brain with each task. Don't put passwords here.");
    }

    // ================================================================== Assistant

    private void assistant() {
        lead("Ask Orca about anything without leaving the app you're in, like Gemini. It opens at the bottom of the screen; "
                + "tap “Ask about screen” to share what you're looking at. Minimize it to a bubble and keep using your phone.");
        boolean held = false;
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            android.app.role.RoleManager rm = getSystemService(android.app.role.RoleManager.class);
            held = rm != null && rm.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT);
        }
        label("Open it");
        LinearLayout setRow = Ui.navRow(this, R.drawable.ic_spark, "Make Orca your phone's assistant",
                held ? "Done. Long-press the power button (or swipe up from a bottom corner) to open Orca" : "Then long-press the power button to open Orca over any app",
                held ? "On" : "Set up", v -> {
                    try {
                        if (android.os.Build.VERSION.SDK_INT >= 29) {
                            android.app.role.RoleManager rm = getSystemService(android.app.role.RoleManager.class);
                            if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_ASSISTANT) && !rm.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)) {
                                startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_ASSISTANT), 31);
                                return;
                            }
                        }
                        startActivity(new Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS));
                    } catch (Exception e) {
                        try { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)); } catch (Exception ignored) { toast("Open Settings → Apps → Default apps → Digital assistant app"); }
                    }
                });
        LinearLayout btn = Ui.switchRow(this, "Accessibility button", "Show Android's accessibility button; tap it to open the assistant",
                prefs.b("assist_a11y_button", false), v -> { prefs.putB("assist_a11y_button", v); if (AgentService.instance != null) AgentService.instance.applyA11yButton(); });
        LinearLayout tile = Ui.navRow(this, R.drawable.ic_bar, "Quick Settings tile", "Add the Orca tile: swipe down, tap Orca", null, v -> {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                android.app.StatusBarManager sb = getSystemService(android.app.StatusBarManager.class);
                if (sb != null) sb.requestAddTileService(new android.content.ComponentName(this, TalosTile.class), "Orca",
                        android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_notify), getMainExecutor(), r -> { });
            } else toast("Swipe down twice, tap the pencil, and drag the Orca tile in");
        });
        LinearLayout now = Ui.navRow(this, R.drawable.ic_play, "Try it now", "Opens the assistant over this screen", null, v -> {
            if (AgentService.instance == null) { toast("Turn on Orca in Accessibility first"); return; }
            AgentService.instance.toggleAssistant();
        });
        body.addView(Ui.group(this, setRow, btn, tile, now), Ui.matchWrap());
        foot("When you share your screen, Orca sends a screenshot and the screen's text to your brain for that question only. "
                + "Restricted apps can't be shared, and sensitive fields are blacked out.");
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 31) build();
    }

    // ================================================================== Sensitive info

    private void sensitive() {
        lead("When a field like these shows up, Orca looks away: it's hidden from the brain and blacked out in screenshots, "
                + "and the island says “Orca isn't viewing” while you type it yourself.");
        label("Always hide");
        View[] rows = new View[Sensitive.CATEGORIES.length];
        for (int i = 0; i < rows.length; i++) {
            Sensitive.Category c = Sensitive.CATEGORIES[i];
            rows[i] = sw(c.name, c.examples, "sens_" + c.key, true);
        }
        body.addView(Ui.group(this, rows), Ui.matchWrap());
        label("Your own words");
        EditText words = Ui.multiline(this, "One per line, e.g.\nsecret answer\nmother's maiden name\nwallet seed", prefs.s("sens_custom", ""), 4);
        body.addView(words, Ui.matchWrap());
        TextView save = Ui.primary(this, "Save words");
        save.setOnClickListener(v -> { prefs.putS("sens_custom", words.getText().toString()); toast("Saved"); });
        space(12);
        body.addView(save, Ui.matchWrap());
        foot("Orca matches these against a field's label and hint, never what you typed. Password fields are always hidden.");
    }

    // ================================================================== Bar / Voice

    private void bar() {
        lead("While Orca works, a small island at the top of the screen shows each step. Tap it for details or to stop; it asks there before anything risky.");
        body.addView(Ui.group(this,
                sw("Show touches", "Draw Orca's finger: a ripple where it taps and a trail when it swipes", "show_touches", true),
                sw("Vibrate when done", "A short buzz when a run finishes", "bar_vibrate", true),
                Ui.switchRow(this, "Notify when a task ends", "A notification in the notification bar, tap it to open the session",
                        prefs.b("notify_done", true), v -> {
                            prefs.putB("notify_done", v);
                            if (v && android.os.Build.VERSION.SDK_INT >= 33 && !Notifier.allowed(this))
                                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 6);
                        })), Ui.matchWrap());
    }

    private void resetOverlay() { if (AgentService.instance != null) AgentService.instance.resetOverlay(); }

    private static final int REQ_KOSHIN_MIC = 84;

    private void voice() {
        lead("Koshin listens for “Hey Koshin” with a dedicated ONNX wake-word detector running on this phone. After detection, your phone's speech service captures your command and Orca executes it. Listening resumes after the task until you stop it.");
        body.addView(Ui.group(this,
                sw("Read results aloud", "Orca speaks its reply when a task ends", "speak", false)), Ui.matchWrap());

        label("Hands-free assistant");
        boolean running = WakeWordService.isRunning();
        boolean modelInstalled = WakeWordService.isModelInstalled(this);
        String stateText = running
                ? "Koshin is active. The local ONNX detector is listening for “Hey Koshin”."
                : modelInstalled
                    ? "Koshin is stopped. Start listening while this screen is open; Android requires microphone permission."
                    : "The custom Hey Koshin model is not installed yet. Add hey_koshin.onnx to app/src/main/assets/ and rebuild the app.";
        body.addView(Ui.body(this, stateText));
        space(12);
        TextView toggle = running ? Ui.outline(this, "Stop Hey Koshin")
                : modelInstalled ? Ui.primary(this, "Start Hey Koshin")
                : Ui.outline(this, "Hey Koshin model required");
        toggle.setEnabled(running || modelInstalled);
        toggle.setOnClickListener(v -> {
            if (WakeWordService.isRunning()) {
                WakeWordService.stop(this);
                toast("Koshin stopped listening");
                build();
            } else if (WakeWordService.isModelInstalled(this)
                    && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startKoshinListening();
            } else if (!WakeWordService.isModelInstalled(this)) {
                toast("The trained hey_koshin.onnx model must be added first");
            } else {
                requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_KOSHIN_MIC);
            }
        });
        body.addView(toggle, Ui.matchWrap());
        foot("Wake-word detection is fully local through ONNX. Command dictation uses Android SpeechRecognizer; it prefers on-device recognition when available, but the phone's speech service may use network processing. The persistent microphone notification has a Stop listening action.");

        label("Language");
        body.addView(Ui.body(this, "Command recognition uses the language configured by your phone's speech service. Orca replies in the language you speak or write, including Amharic."));
        TextView open = Ui.outline(this, "Open voice input settings");
        open.setOnClickListener(v -> { try { startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)); } catch (Exception e) { toast("Not available"); } });
        space(16);
        body.addView(open, Ui.matchWrap());
    }

    private void startKoshinListening() {
        if (!WakeWordService.isModelInstalled(this)) {
            toast("The trained hey_koshin.onnx model must be added first");
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 85);
        }
        try {
            WakeWordService.start(this);
            toast("Starting Koshin's local wake-word detector");
            main.postDelayed(this::build, 500);
        } catch (Exception e) {
            toast("Couldn't start Koshin listening: " + e.getMessage());
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_KOSHIN_MIC) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) startKoshinListening();
            else toast("Microphone permission is required for Hey Koshin");
        } else if (requestCode == 85) {
            startKoshinListening();
        }
    }

    // ================================================================== Permissions

    private void permissions() {
        lead("Orca needs a few things to work reliably. Fix anything that isn't green.");
        boolean hands = AgentService.instance != null;
        PowerManager pmr = (PowerManager) getSystemService(POWER_SERVICE);
        boolean battery = pmr != null && pmr.isIgnoringBatteryOptimizations(getPackageName());
        boolean shots = Build.VERSION.SDK_INT >= 30;
        body.addView(Ui.group(this,
                check("Accessibility", hands ? "On — Orca can see and tap" : "Off — Orca can't act", hands, v ->
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))),
                check("Battery optimisation", battery ? "Unrestricted — won't be killed" : "Restricted — the phone may stop Orca", battery, v -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
                    } catch (Exception e) { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
                }),
                check("Screenshots", shots ? "Supported (Android 11+)" : "Needs Android 11+", shots, null),
                check("App info", "Restricted settings, autostart, notifications", true, v ->
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))))
        ), Ui.matchWrap());
        String brand = Build.MANUFACTURER.toLowerCase(Locale.ROOT);
        String tip = brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco")
                ? "Xiaomi: Settings → Apps → Orca → Autostart ON, Battery saver → No restrictions."
                : brand.contains("tecno") || brand.contains("infinix") || brand.contains("itel") || brand.contains("transsion")
                ? "Tecno / Infinix: Phone Master → App management → Auto-start → allow Orca, and lock Orca in Recent apps."
                : brand.contains("samsung") ? "Samsung: Settings → Battery → Background usage limits → Never sleeping apps → add Orca."
                : brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus") || brand.contains("vivo")
                ? "Settings → Battery → App battery management → Orca → allow background activity and auto-launch."
                : "If Orca keeps turning off, allow it to run in the background in your phone's battery settings.";
        label("Your phone (" + Build.MANUFACTURER + ")");
        body.addView(Ui.body(this, tip));
    }

    // ================================================================== Privacy / About

    private void privacy() {
        lead("Orca has no server. Your data goes only to the brain you choose.");
        label("What gets sent to the brain");
        body.addView(Ui.body(this, "• Your message, standing instructions and saved facts\n"
                + "• The text of the current screen (restricted apps are never read)\n"
                + "• A screenshot, only when the brain asks for one (password fields blacked out)\n\n"
                + "With computer apps (Claude Desktop, Codex, Cursor, Antigravity), the same goes to your computer over your Wi-Fi, only to computers you paired."));
        label("Stored on this phone");
        body.addView(Ui.body(this, "Sessions, screenshots, settings and API keys. Nothing is uploaded by Orca itself."));
        TextView diag = Ui.outline(this, "Export diagnostics");
        diag.setOnClickListener(v -> exportDiagnostics());
        space(20);
        body.addView(diag, Ui.matchWrap());
        TextView wipe = Ui.outline(this, "Delete all data");
        wipe.setOnClickListener(v -> Ui.dialog(this).setTitle("Delete all data?")
                .setMessage("Removes every session, screenshot, shortcut, schedule, memory and API key.")
                .setPositiveButton("Delete", (d, w) -> {
                    SessionStore.deleteAll(this);
                    prefs.raw().edit().clear().putBoolean("onboarded", true).apply();
                    Automation.rescheduleAll(this);
                    toast("All data deleted");
                    finish();
                }).setNegativeButton("Cancel", null).show());
        space(10);
        body.addView(wipe, Ui.matchWrap());
    }

    private void about() {
        LinearLayout hero = Ui.col(this);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setPadding(0, Ui.dp(this, 24), 0, Ui.dp(this, 24));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.orca_mark);
        hero.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 88), Ui.dp(this, 88)));
        TextView name = Ui.text(this, "Orca", 26, Ui.TEXT, Ui.W800);
        name.setLetterSpacing(-0.03f);
        name.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 2));
        name.setGravity(Gravity.CENTER);
        hero.addView(name);
        TextView ver = Ui.caption(this, "Version " + SessionStore.BuildConfigLite.VERSION);
        ver.setGravity(Gravity.CENTER);
        hero.addView(ver);
        body.addView(hero, Ui.matchWrap());
        body.addView(Ui.body(this, "Orcas are among the smartest animals on earth: they plan, work as a team and learn fast. "
                + "Orca works for you the same way: it reads your screen, taps and types, and always asks before anything you can't undo."));
        TextView bug = Ui.primary(this, "Send a bug report");
        bug.setOnClickListener(v -> exportDiagnostics());
        space(24);
        body.addView(bug, Ui.matchWrap());
        TextView tour = Ui.outline(this, "Show the welcome tour");
        tour.setOnClickListener(v -> startActivity(new Intent(this, OnboardingActivity.class)));
        space(10);
        body.addView(tour, Ui.matchWrap());
    }

    // ================================================================== exports

    private void exportAll() {
        toast("Exporting…");
        MainActivity.IO.execute(() -> {
            try {
                Uri u = SessionStore.exportAll(this);
                main.post(() -> share(u, "Saved to Downloads/Orca"));
            } catch (Exception e) { main.post(() -> toast("Export failed: " + e.getMessage())); }
        });
    }

    private void exportDiagnostics() {
        MainActivity.IO.execute(() -> {
            try {
                Uri u = SessionStore.exportDiagnostics(this, AgentService.LOG.toString());
                main.post(() -> share(u, "Diagnostics saved to Downloads/Orca"));
            } catch (Exception e) { main.post(() -> toast("Failed: " + e.getMessage())); }
        });
    }

    private void share(Uri u, String msg) {
        toast(msg);
        Intent s = new Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, u)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(s, "Share"));
    }

    // ================================================================== small builders

    private void lead(String s) {
        TextView t = Ui.body(this, s);
        t.setTextColor(Ui.MUTED);
        t.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 16));
        body.addView(t);
    }

    private void label(String s) {
        TextView t = Ui.label(this, s);
        t.setPadding(Ui.dp(this, 4), Ui.dp(this, 24), 0, Ui.dp(this, 10));
        body.addView(t);
    }

    private void foot(String s) {
        TextView t = Ui.caption(this, s);
        t.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4), 0);
        body.addView(t);
    }

    private void space(int dp) { body.addView(Ui.space(this, dp)); }

    private void empty(String title, String sub) {
        LinearLayout e = Ui.col(this);
        e.setGravity(Gravity.CENTER_HORIZONTAL);
        e.setPadding(0, Ui.dp(this, 48), 0, 0);
        e.addView(Ui.headline(this, title));
        TextView s = Ui.caption(this, sub);
        s.setGravity(Gravity.CENTER);
        s.setPadding(0, Ui.dp(this, 6), 0, 0);
        e.addView(s);
        body.addView(e, Ui.matchWrap());
    }

    private View pad(View v, int topDp) {
        LinearLayout w = Ui.col(this);
        w.setPadding(0, Ui.dp(this, topDp), 0, 0);
        w.addView(v, Ui.matchWrap());
        return w;
    }

    private LinearLayout sw(String title, String sub, String key, boolean def) {
        return Ui.switchRow(this, title, sub, prefs.b(key, def), v -> prefs.putB(key, v));
    }

    private LinearLayout info(String k, String v) {
        LinearLayout r = Ui.row(this);
        r.setMinimumHeight(Ui.dp(this, 52));
        r.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        r.addView(Ui.text(this, k, 15, Ui.SOFT, false), Ui.weight());
        r.addView(Ui.text(this, v, 15, Ui.TEXT, true));
        return r;
    }

    private LinearLayout check(String title, String sub, boolean ok, View.OnClickListener fix) {
        LinearLayout r = Ui.row(this);
        r.setMinimumHeight(Ui.dp(this, 68));
        r.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        r.setBackgroundResource(R.drawable.bg_ripple);
        View d = Ui.dot(this, ok);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Ui.dp(this, 10), Ui.dp(this, 10));
        dl.setMarginEnd(Ui.dp(this, 16));
        r.addView(d, dl);
        LinearLayout t = Ui.col(this);
        t.addView(Ui.text(this, title, 16, Ui.TEXT, false));
        t.addView(Ui.caption(this, sub));
        r.addView(t, Ui.weight());
        if (fix != null) {
            TextView f = Ui.text(this, ok ? "Open" : "Fix", 14, ok ? Ui.MUTED : Ui.TEXT, true);
            f.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 4), 0);
            r.addView(f);
            r.setOnClickListener(fix);
        }
        return r;
    }

    private static int indexOf(int[] arr, int v) {
        for (int i = 0; i < arr.length; i++) if (arr[i] == v) return i;
        return 1;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
