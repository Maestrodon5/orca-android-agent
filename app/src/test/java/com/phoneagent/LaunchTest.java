package com.phoneagent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class LaunchTest {
    @Test public void mainOpensOnboarded() {
        new Prefs(org.robolectric.RuntimeEnvironment.getApplication()).putB("onboarded", true);
        Robolectric.buildActivity(MainActivity.class).setup().get();
    }
    @Test public void onboardingOpens() { Robolectric.buildActivity(OnboardingActivity.class).setup().get(); }
    @Test public void brainOpens() { Robolectric.buildActivity(BrainActivity.class).setup().get(); }
    @Test public void settingsOpens() { Robolectric.buildActivity(SettingsActivity.class).setup().get(); }
    @Test public void sessionOpens() {
        android.content.Context c = org.robolectric.RuntimeEnvironment.getApplication();
        org.json.JSONObject s = SessionStore.create(c, "Open Notes and write hello", "app", "test");
        SessionStore.step(c, s, "action", "Opened Notes", null);
        Robolectric.buildActivity(SessionActivity.class,
                new android.content.Intent(c, SessionActivity.class).putExtra("id", s.optString("id"))).setup().get();
    }
    @Test public void islandStates() {
        AgentService s = Robolectric.setupService(AgentService.class);
        Overlay o = new Overlay(s);
        o.thinking("Deciding");
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        o.executing("Orca", "Tapping Search", 0.5f);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        o.status("Orca · plan 2/4", "Typing", 0);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        o.done("Done", true);
        org.robolectric.shadows.ShadowLooper.idleMainLooper(3, java.util.concurrent.TimeUnit.SECONDS);
        o.reset();
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
    }
    @Test public void serviceConnects() {
        AgentService s = Robolectric.setupService(AgentService.class);
        s.onServiceConnected();
    }
}
