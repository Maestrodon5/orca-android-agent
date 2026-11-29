package com.phoneagent;

import static org.junit.Assert.*;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Calendar;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ScheduleTest {
    private static long at(int y, int mo, int d, int h, int mi) {
        Calendar c = Calendar.getInstance();
        c.set(y, mo - 1, d, h, mi, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }
    // Sunday 29 Nov 2026, 10:00
    private static final long NOW = at(2026, 11, 29, 10, 0);

    private static JSONObject parse(String w) throws Exception {
        JSONObject s = new JSONObject();
        Schedules.applyWhen(s, w, NOW);
        return s;
    }

    @Test public void phrases() throws Exception {
        JSONObject a = parse("daily at 8am");
        assertEquals("daily", a.getString("kind")); assertEquals(8, a.getInt("hour")); assertEquals(0, a.getInt("min"));
        assertEquals(at(2026, 11, 30, 8, 0), Schedules.nextAfter(a, NOW));

        JSONObject b = parse("weekdays at 9:30");
        assertEquals("weekdays", b.getString("kind"));
        assertEquals(at(2026, 11, 30, 9, 30), Schedules.nextAfter(b, NOW));          // Sunday → Monday

        JSONObject c = parse("every mon, wed and fri at 6:30 pm");
        assertEquals("weekly", c.getString("kind")); assertEquals(18, c.getInt("hour")); assertEquals(3, c.getJSONArray("days").length());

        JSONObject d = parse("in 30m");
        assertEquals("once", d.getString("kind")); assertEquals(NOW + 30 * 60_000L, d.getLong("at"));

        JSONObject e = parse("every 2h");
        assertEquals("interval", e.getString("kind")); assertEquals(120, e.getInt("every"));

        JSONObject f = parse("tomorrow at 9am");
        assertEquals(at(2026, 11, 30, 9, 0), f.getLong("at"));

        JSONObject g = parse("2026-12-03 07:15");
        assertEquals(at(2026, 12, 3, 7, 15), g.getLong("at"));

        JSONObject h = parse("every morning");
        assertEquals("daily", h.getString("kind")); assertEquals(8, h.getInt("hour"));

        JSONObject i = parse("at 9am");                           // already passed today → tomorrow
        assertEquals(at(2026, 11, 30, 9, 0), i.getLong("at"));

        JSONObject j = parse("friday at noon");
        assertEquals(at(2026, 12, 4, 12, 0), j.getLong("at"));

        JSONObject k = parse("weekends at 10");
        assertEquals("weekends", k.getString("kind"));
        assertEquals(at(2026, 12, 5, 10, 0), Schedules.nextAfter(k, NOW));          // 10:00 Sunday already passed (equal) → Saturday
    }

    @Test public void badPhrasesExplainThemselves() {
        for (String w : new String[]{"", "daily", "every 2 minutes", "today at 8am", "2020-01-01 08:00"}) {
            try { parse(w); fail("should reject: " + w); }
            catch (IllegalArgumentException ok) { assertFalse(ok.getMessage().isEmpty()); }
            catch (Exception other) { fail(other.toString()); }
        }
    }

    @Test public void toolLifecycle() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        String r = Schedules.tool(c, new JSONObject().put("goal", "Open Weather and read me the forecast").put("when", "daily at 7:30").put("locked", "alarm"));
        assertTrue(r, r.startsWith("Scheduled (id "));
        JSONArray all = Schedules.all(c);
        assertEquals(1, all.length());
        JSONObject s = all.getJSONObject(0);
        assertEquals("alarm", s.getString("locked"));
        assertTrue(s.getLong("next") > System.currentTimeMillis());
        String id = s.getString("id");
        assertTrue(Schedules.tool(c, new JSONObject().put("action", "list")).contains(id));
        Schedules.tool(c, new JSONObject().put("action", "pause").put("id", id));
        assertFalse(Schedules.get(c, id).getBoolean("on"));
        Schedules.tool(c, new JSONObject().put("action", "resume").put("goal", "weather"));      // by goal text
        assertTrue(Schedules.get(c, id).getBoolean("on"));
        assertTrue(Schedules.tool(c, new JSONObject().put("goal", "x").put("when", "whenever")).startsWith("error:"));
        Schedules.tool(c, new JSONObject().put("action", "delete").put("id", id));
        assertEquals(0, Schedules.all(c).length());
    }

    @Test public void onceFiresOnlyOnce() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        Schedules.tool(c, new JSONObject().put("goal", "Call mom").put("when", "in 5m"));
        String id = Schedules.all(c).getJSONObject(0).getString("id");
        Schedules.fire(c, id);                                    // no accessibility service in the test → a notification, no crash
        assertFalse(Schedules.get(c, id).getBoolean("on"));
        assertEquals(-1, Schedules.get(c, id).getLong("next"));
    }

    @Test public void migratesOldDailySchedules() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        new Prefs(c).putS("schedules", "[{\"id\":\"old1\",\"hour\":7,\"min\":5,\"goal\":\"Read news\",\"on\":true}]");
        JSONArray a = Schedules.all(c);
        assertEquals(1, a.length());
        assertEquals("daily", a.getJSONObject(0).getString("kind"));
        assertEquals(7, a.getJSONObject(0).getInt("hour"));
        assertEquals("[]", new Prefs(c).s("schedules", "?"));
    }
}
