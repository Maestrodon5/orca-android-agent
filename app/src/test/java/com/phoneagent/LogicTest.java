package com.phoneagent;

import static org.junit.Assert.*;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class LogicTest {
    @Test public void durations() {
        assertEquals(7660, Throttle.duration("7.66s"));
        assertEquals(179560, Throttle.duration("2m59.56s"));
        assertEquals(120, Throttle.duration("120ms"));
        assertEquals(14 * 3600_000L + 12 * 60_000L, Throttle.duration("14h12m"));
        assertEquals(2000, Throttle.duration("2"));
    }
    @Test public void retryFromMessage() {
        String groq = "{\"error\":{\"message\":\"Rate limit reached for model `openai/gpt-oss-120b` in organization `org_x` service tier `on_demand` on tokens per minute (TPM): Limit 8000, Used 6175, Requested 3362. Please try again in 11.53s.\"}}";
        long d = Throttle.retryDelay("https://api.groq.com/openai/v1/chat/completions", groq, 0);
        assertTrue("waits ~12s, got " + d, d >= 11_500 && d <= 13_000);
        String daily = "Rate limit reached for model x on tokens per day (TPD): Limit 200000. Please try again in 1h2m.";
        assertEquals(-1, Throttle.retryDelay("https://api.groq.com/x", daily, 0));
    }
    @Test public void sensitiveWords() {
        Prefs p = new Prefs(RuntimeEnvironment.getApplication());
        assertNotNull(Sensitive.textCategory(p, "Enter your PIN"));
        assertNotNull(Sensitive.textCategory(p, "Verification code"));
        assertNotNull(Sensitive.textCategory(p, "Card number"));
        assertNull(Sensitive.textCategory(p, "Search YouTube"));
        assertNull(Sensitive.textCategory(p, "Spinning"));
        assertNotNull(Sensitive.screenAsks(p, "[3] TextView \"Enter telebirr PIN\" @1,2"));
        p.putB("sens_pins", false);
        assertNull(Sensitive.textCategory(p, "Enter your PIN"));
        p.putS("sens_custom", "mother's maiden name");
        assertNotNull(Sensitive.textCategory(p, "Your mother's maiden name"));
    }
}
