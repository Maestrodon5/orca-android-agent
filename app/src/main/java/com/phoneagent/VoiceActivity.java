package com.phoneagent;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.widget.Toast;

import java.util.ArrayList;

/** Invisible activity that runs the system speech recognizer for the assistant overlay and hands back the words. */
public class VoiceActivity extends Activity {
    public interface Result { void words(String text); }
    private static Result pending;

    static void listen(Context c, Result r) {
        pending = r;
        c.startActivity(new Intent(c, VoiceActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask Orca");
        try { startActivityForResult(i, 1); }
        catch (Exception e) { Toast.makeText(this, "Voice input isn't available on this phone", Toast.LENGTH_SHORT).show(); finish(); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        String text = null;
        if (res == RESULT_OK && data != null) {
            ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty()) text = r.get(0);
        }
        Result p = pending;
        pending = null;
        if (p != null && text != null) p.words(text);
        finish();
        overridePendingTransition(0, 0);
    }
}
