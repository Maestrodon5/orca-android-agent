package com.phoneagent;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile: one swipe down → Orca is ready for a task. */
public class TalosTile extends TileService {
    @Override public void onStartListening() {
        Tile t = getQsTile();
        if (t == null) return;
        t.setState(AgentService.running ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel("Orca");
        if (Build.VERSION.SDK_INT >= 29) t.setSubtitle(AgentService.running ? "Working · tap to stop" : "Ask about screen");
        t.updateTile();
    }

    private void collapseShade() {
        try {
            if (AgentService.instance != null && Build.VERSION.SDK_INT >= 31)
                AgentService.instance.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
        } catch (Exception ignored) { }
    }

    @Override public void onClick() {
        if (AgentService.running && AgentService.instance != null) { AgentService.instance.panic(); onStartListening(); return; }
        if (AgentService.instance != null) {        // like Gemini: the assistant opens over whatever you're doing
            collapseShade();
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (AgentService.instance != null) AgentService.instance.toggleAssistant();
            }, 350);
            return;
        }
        Intent i = new Intent(this, MainActivity.class).putExtra("focus", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 1, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        } else {
            startActivityAndCollapse(i);
        }
    }
}
