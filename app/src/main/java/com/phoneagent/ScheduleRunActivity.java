package com.phoneagent;

import android.app.Activity;
import android.app.KeyguardManager;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;

import org.json.JSONObject;

/**
 * Invisible step between "it's time" and the task: turns the screen on, asks Android to dismiss the lock screen
 * (no prompt for swipe/no lock; PIN or fingerprint when secure) and then starts the scheduled task.
 * Used by "Unlock & run" in notifications and to wake a phone that has no secure lock.
 */
public class ScheduleRunActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
        else getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        String id = getIntent().getStringExtra("id");
        JSONObject s = id == null ? null : Schedules.get(this, id);
        if (s == null) { finish(); return; }
        Schedules.cancelNote(this, id);
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km != null && km.isKeyguardLocked()) {
            km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                @Override public void onDismissSucceeded() { run(s); }
                @Override public void onDismissCancelled() { Schedules.notifyLocked(ScheduleRunActivity.this, s); finish(); }
                @Override public void onDismissError() { Schedules.notifyLocked(ScheduleRunActivity.this, s); finish(); }
            });
        } else run(s);
    }

    private void run(JSONObject s) {
        AgentService svc = AgentService.instance;
        if (svc == null) Schedules.needsAccess(this, s);
        else if (AgentService.running) { Schedules.queue(this, s.optString("id")); Schedules.info(this, s, "Waiting for the current task to finish"); }
        else svc.runScheduled(s, false);
        finish();
        overridePendingTransition(0, 0);
    }
}
