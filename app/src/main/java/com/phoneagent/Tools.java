package com.phoneagent;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * One definition of every action Orca can take. Used for the cloud brain (Anthropic "input_schema")
 * and for Claude Desktop over the bridge (MCP "inputSchema"), so both always have the same abilities.
 */
public final class Tools {
    private Tools() { }

    private static final String TARGET_DESC = "Visible text or description of the element (e.g. \"Search\", \"New note\"). Use this or id.";

    /** Tools for the in-app brain (Anthropic format). */
    public static JSONArray brain() {
        try {
            JSONArray t = new JSONArray();
            for (JSONObject d : defs(false)) t.put(d);
            return t;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    /** Tools for Claude Desktop (MCP format), prefixed phone_. */
    public static JSONArray mcp() {
        try {
            JSONArray t = new JSONArray();
            for (JSONObject d : defs(true)) {
                t.put(new JSONObject().put("name", "phone_" + d.getString("name"))
                        .put("description", d.getString("description")).put("inputSchema", d.getJSONObject("input_schema")));
            }
            return t;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static JSONObject[] defs(boolean desktop) throws Exception {
        java.util.List<JSONObject> l = new java.util.ArrayList<>();
        if (desktop) {
            l.add(def("read_screen", "Read what's on the phone screen now: a numbered list of elements [id] Class \"text\" {flags} @x,y. Start here.", obj()));
            l.add(def("live_view", "Get a link to watch the phone screen live in a browser and tap on it.", obj()));
        }
        l.add(def("run_plan", "FASTEST: run several steps in one go at phone speed, e.g. open an app, tap by text, type, wait for something to appear. "
                        + "Stops at the first step that fails and reports why. Prefer this for predictable sequences.",
                obj("steps", arr(obj2(obj(
                        "do", str("one of: open_app, tap, type, long_press, scroll, back, home, wait_for, wait, set_value, swipe, enter"),
                        "target", str(TARGET_DESC),
                        "id", integer("element id from the latest screen"),
                        "text", str("text to type, or text to wait for"),
                        "package", str("for open_app: app name or package"),
                        "direction", str("for scroll: down/up/left/right"),
                        "value", num("for set_value: number in the element's own units, or 0..1 with fraction=true"),
                        "fraction", bool("for set_value: value is a fraction 0..1 of the range"),
                        "timeout_ms", integer("for wait_for, default 6000"))), "Steps in order")), "steps"));
        l.add(def("open_app", "Launch an installed app by its name (e.g. \"YouTube\", \"telebirr\") or package name.",
                obj("package", str("app name as shown on the phone, or its package name")), "package"));
        l.add(def("list_apps", "List installed apps (name — package), plus apps the user restricted. Use if open_app can't find an app.", obj()));
        l.add(def("tap", "Tap an element by id or by its visible text.", obj("id", integer("element id"), "target", str(TARGET_DESC))));
        l.add(def("type_text", "Replace the text in a field (by id or text). submit=true presses Enter/Search after typing.",
                obj("id", integer("field id"), "target", str(TARGET_DESC), "text", str("text to enter"), "submit", bool("press Enter after typing")), "text"));
        l.add(def("long_press", "Press and hold an element (by id/text) or a point (x,y).",
                obj("id", integer("element id"), "target", str(TARGET_DESC), "x", integer("x"), "y", integer("y"))));
        l.add(def("set_value", "Set a slider, seek bar or progress control exactly (e.g. jump a video to 5:00). value is in the element's units "
                        + "(shown as {range min-max now} on the screen); or fraction=true with value 0..1.",
                obj("id", integer("element id"), "target", str(TARGET_DESC), "value", num("value"), "fraction", bool("value is 0..1")), "value"));
        l.add(def("swipe", "Swipe with a real finger stroke from (x1,y1) to (x2,y2) in screen pixels.",
                obj("x1", integer(""), "y1", integer(""), "x2", integer(""), "y2", integer(""), "duration_ms", integer("default 300")), "x1", "y1", "x2", "y2"));
        l.add(def("drag", "Drag a finger along a path of points [[x,y],...] in one continuous stroke (drawing, sliders, reordering).",
                obj("points", arr(arr(integer(""), "x,y"), "points"), "duration_ms", integer("default 600")), "points"));
        l.add(def("scroll", "Scroll the screen.", obj("direction", str("down, up, left or right")), "direction"));
        l.add(def("wait_for", "Wait until some text appears on screen (or disappears with gone=true). Faster and safer than fixed waits.",
                obj("text", str("text to look for"), "gone", bool("wait until it disappears"), "timeout_ms", integer("default 6000")), "text"));
        l.add(def("screenshot", "See the screen as an image (for games, maps, images, custom UIs). Then use tap_xy.", obj()));
        l.add(def("tap_xy", "Tap a point using pixel coordinates from the latest screenshot.", obj("x", integer("x"), "y", integer("y")), "x", "y"));
        l.add(def("back", "Press the Android back button.", obj()));
        l.add(def("home", "Go to the home screen.", obj()));
        l.add(def("wait", "Wait about 2 seconds.", obj()));
        l.add(def("schedule", "Scheduled tasks: Orca runs a task on the phone later or repeatedly. Use when the user wants something done at a "
                        + "later time or on repeat (\"every morning at 8 …\", \"in 30 minutes …\", \"weekdays at 9 …\"). action=create needs goal + when; "
                        + "list shows ids; pause/resume/delete/run take an id.",
                obj("action", str("create (default), list, pause, resume, delete or run"),
                        "goal", str("the task to run then, as a complete instruction, e.g. \"Open WhatsApp and read me my unread messages\""),
                        "when", str("e.g. \"daily at 8am\", \"weekdays at 9:00\", \"mon,wed,fri at 18:30\", \"every 2h\", \"in 30m\", \"tomorrow at 9am\", \"2026-12-01 08:00\""),
                        "locked", str("if the phone is locked when it's due: alarm (full-screen alarm), notify (notification) or unlock (run when the user unlocks). Omit to use the user's default"),
                        "quiet", bool("true = only notify the user if there's something new (for checks/monitoring)"),
                        "id", str("schedule id for pause/resume/delete/run"))));
        if (!desktop) {
            l.add(def("confirm_with_user", "Ask the user to approve a sensitive action before doing it.",
                    obj("question", str("plain-language description of what you're about to do")), "question"));
            l.add(def("ask_user", "Ask the user for something you need to continue (a search term, an address, a choice, a name…). "
                            + "A text box appears at the bottom of their screen. Set required=false if the task can go on without it. "
                            + "For passwords, PINs, one-time codes, card numbers or ID numbers set sensitive=true: the user types it into the app "
                            + "themselves while you look away, and you never see the value.",
                    obj("question", str("what you need, in plain words, e.g. \"What should I search for?\""),
                            "required", bool("true if the task can't finish without it (default true)"),
                            "sensitive", bool("true for passwords, PINs, codes, card or ID numbers"),
                            "what", str("short name of the thing, e.g. \"telebirr PIN\" (used in the message to the user)"),
                            "hint", str("example or format shown in the box, optional"),
                            "kind", str("text or number")), "question"));
            l.add(def("progress", "Show how far along the task is (the island shows done/total, e.g. 2/5). Call at the start of a multi-step task "
                            + "and update done as steps finish; it can go in the same turn as other tool calls.",
                    obj("total", integer("number of steps in your plan"), "done", integer("steps finished so far"),
                            "now", str("what you're doing now, a few words (optional)")), "done"));
            l.add(def("finish", "The task is done (or impossible). Report the outcome in one sentence.", obj("summary", str("what happened")), "summary"));
        }
        return l.toArray(new JSONObject[0]);
    }

    // ---------------------------------------------------------------- schema helpers
    private static JSONObject def(String name, String desc, JSONObject props, String... required) throws Exception {
        JSONObject schema = new JSONObject().put("type", "object").put("properties", props);
        if (required.length > 0) { JSONArray r = new JSONArray(); for (String s : required) r.put(s); schema.put("required", r); }
        return new JSONObject().put("name", name).put("description", desc).put("input_schema", schema);
    }
    private static JSONObject obj(Object... kv) throws Exception {
        JSONObject o = new JSONObject();
        for (int i = 0; i + 1 < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]);
        return o;
    }
    private static JSONObject str(String d) throws Exception { return new JSONObject().put("type", "string").put("description", d); }
    private static JSONObject integer(String d) throws Exception { return new JSONObject().put("type", "integer").put("description", d); }
    private static JSONObject num(String d) throws Exception { return new JSONObject().put("type", "number").put("description", d); }
    private static JSONObject bool(String d) throws Exception { return new JSONObject().put("type", "boolean").put("description", d); }
    private static JSONObject arr(JSONObject items, String d) throws Exception {
        return new JSONObject().put("type", "array").put("items", items).put("description", d);
    }
    private static JSONObject obj2(JSONObject props) throws Exception { return new JSONObject().put("type", "object").put("properties", props); }
}
