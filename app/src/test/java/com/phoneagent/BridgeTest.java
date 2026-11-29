package com.phoneagent;

import static org.junit.Assert.*;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class BridgeTest {
    @After public void stop() { BridgeServer.stop(); }

    private static Object[] http(String method, String path, String token, String client, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + BridgeServer.PORT + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(3000);
        c.setReadTimeout(10000);
        if (token != null) c.setRequestProperty("X-Token", token);
        if (client != null) c.setRequestProperty("X-Client", client);
        if (body != null) {
            c.setDoOutput(true);
            try (OutputStream os = c.getOutputStream()) { os.write(body.getBytes(StandardCharsets.UTF_8)); }
        }
        int code = c.getResponseCode();
        InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
        String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        return new Object[]{code, text};
    }

    @Test public void pairsWithCodeAndKnowsTheApp() throws Exception {
        Context ctx = RuntimeEnvironment.getApplication();
        AgentService svc = Robolectric.setupService(AgentService.class);
        svc.onServiceConnected();
        Prefs p = new Prefs(ctx);
        p.forgetPcs();
        BridgeServer.start(ctx);
        Thread.sleep(300);

        String code = p.newConnectCode();
        Object[] bad = http("POST", "/pair", null, "Orca setup", "{\"pc\":\"DESKTOP-1\",\"app\":\"Orca setup\",\"code\":\"000000\"}");
        assertEquals(403, bad[0]);
        Object[] r = http("POST", "/pair", null, "Orca setup", "{\"pc\":\"DESKTOP-1\",\"app\":\"Orca setup\",\"code\":\"" + code + "\"}");
        assertEquals(r[1].toString(), 200, r[0]);
        String token = new JSONObject((String) r[1]).getString("token");
        assertNull("a code works once", p.activeConnectCode());

        Object[] ping = http("GET", "/ping", token, "Codex", null);
        assertTrue(new JSONObject((String) ping[1]).getBoolean("authorized"));
        Object[] tools = http("GET", "/tools", token, "Codex", null);
        assertEquals(200, tools[0]);
        assertTrue(((String) tools[1]).contains("phone_read_screen"));
        assertEquals("Codex", BridgeServer.client);

        JSONArray list = p.computers();
        assertEquals(1, list.length());
        assertEquals("DESKTOP-1", list.getJSONObject(0).getString("pc"));
        assertEquals("Codex", list.getJSONObject(0).getString("app"));
        http("GET", "/tools", token, "Cursor", null);
        assertEquals(2, p.computers().getJSONObject(0).getJSONArray("apps").length());

        assertEquals(401, http("GET", "/tools", "nope", "Codex", null)[0]);
        p.removeComputer(token);
        assertEquals(401, http("GET", "/tools", token, "Codex", null)[0]);
    }

    @Test public void servesTheInstaller() throws Exception {
        Context ctx = RuntimeEnvironment.getApplication();
        BridgeServer.start(ctx);
        Thread.sleep(300);
        String ps = (String) http("GET", "/install.ps1?code=123456", null, null, null)[1];
        assertTrue(ps, ps.contains("$code = '123456'") && ps.contains("/connector/orca-setup.js") && ps.contains("Get-Command node"));
        String sh = (String) http("GET", "/install.sh?code=12x3456", null, null, null)[1];
        assertTrue(sh, sh.contains("CODE='123456'") && sh.contains("command -v node") && sh.startsWith("#!/bin/sh"));
        Object[] js = http("GET", "/connector/orca-mcp.js", null, null, null);
        assertEquals(200, js[0]);
        assertTrue(((String) js[1]).contains("Orca connector"));
        assertEquals(404, http("GET", "/connector/../secret.js", null, null, null)[0]);
        String page = (String) http("GET", "/", null, null, null)[1];
        java.nio.file.Files.write(new java.io.File(System.getProperty("user.dir"), "build/setup.html").toPath(), page.getBytes(StandardCharsets.UTF_8));
        assertTrue(page.contains("Connect this computer to Orca") && page.contains("install.ps1"));
        String cmd = (String) http("GET", "/install.cmd?code=654321", null, null, null)[1];
        assertTrue(cmd, cmd.contains("install.ps1?code=654321") && cmd.contains("ExecutionPolicy Bypass"));
    }

    @Test public void connectorInAppMatchesDesktopCopy() throws Exception {
        java.io.File root = new java.io.File(System.getProperty("user.dir")).getParentFile();
        for (String f : new String[]{"orca-mcp.js", "orca-setup.js"}) {
            byte[] a = java.nio.file.Files.readAllBytes(new java.io.File(root, "desktop/connector/" + f).toPath());
            byte[] b = java.nio.file.Files.readAllBytes(new java.io.File(root, "app/src/main/assets/connector/" + f).toPath());
            assertArrayEquals(f + " in assets is out of date — copy desktop/connector/* to app/src/main/assets/connector/", a, b);
        }
    }

    @Test public void migratesOldPairing() throws Exception {
        Prefs p = new Prefs(RuntimeEnvironment.getApplication());
        p.putSet("paired_tokens", new java.util.HashSet<>(java.util.Collections.singleton("old")));
        p.putSet("paired_names", new java.util.HashSet<>(java.util.Collections.singleton("MacBook")));
        JSONArray a = p.computers();
        assertEquals(1, a.length());
        assertEquals("MacBook", a.getJSONObject(0).getString("pc"));
        assertEquals("Claude Desktop", a.getJSONObject(0).getString("app"));
    }
}
