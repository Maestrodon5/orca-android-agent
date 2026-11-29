package com.phoneagent;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * Entry point when Orca is the phone's digital assistant (long-press power / home, corner swipe, "assist" key)
 * or when another app sends ACTION_ASSIST. Opens the assistant overlay over the current app and gets out of the way.
 */
public class AssistActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (AgentService.instance != null) AgentService.instance.toggleAssistant();
        else startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
        overridePendingTransition(0, 0);
    }
}
