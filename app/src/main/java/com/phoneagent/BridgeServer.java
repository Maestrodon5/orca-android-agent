package com.phoneagent;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The phone side of the computer bridge — one protocol for Claude Desktop, Codex, Cursor and Antigravity
 * (they all run the same Orca connector, which says who it is in X-Client).
 *  Pairing:        "Connect a computer" shows a 6-digit code → the PC pairs with it, no tap; without a code the
 *                  phone asks "Allow <app> on <PC>?". Each computer gets its own token, listed and removable in Orca.
 *  Setup:          GET /install.ps1 · /install.sh (?code=…) and /connector/* serve the installer to the PC over Wi-Fi.
 *  Reliable path:  PC finds the phone by its UDP beacon → asks to pair → you tap Allow → PC keeps a token.
 *  Fallbacks:      manual URL + 6-digit code, or USB (adb forward) to 127.0.0.1:8765.
 *  Endpoints:      GET /ping · POST /pair · GET /tools · POST /call · GET /live · GET /frame.jpg · POST /live/tap
 *  A Wi-Fi lock keeps the connection alive while the phone's screen is busy (e.g. playing video).
 */
public class BridgeServer {
    public static final int PORT = 8765, BEACON_PORT = 8766;
    private static volatile BridgeServer current;
    public static volatile String lastPeer = "";
    public static volatile long lastSeen;
    /** Which app is driving right now ("Codex", "Cursor", …), for the island and Sessions. */
    public static volatile String client = "Claude Desktop";
    public static volatile String clientPc = "";

    private final Context ctx;
    private final Prefs prefs;
    private ServerSocket server;
    private volatile boolean alive;
    private final ExecutorService pool = Executors.newFixedThreadPool(6);
    private WifiManager.WifiLock wifiLock;
    private final Object pairLock = new Object();

    private BridgeServer(Context c) { ctx = c.getApplicationContext(); prefs = new Prefs(ctx); }

    public static boolean isRunning() { return current != null && current.alive; }

    public static synchronized void start(Context c) throws Exception {
        if (isRunning()) return;
        BridgeServer b = new BridgeServer(c);
        b.server = new ServerSocket(PORT);
        b.server.setReuseAddress(true);
        b.alive = true;
        current = b;
        WifiManager wm = (WifiManager) b.ctx.getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            b.wifiLock = wm.createWifiLock(Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY : WifiManager.WIFI_MODE_FULL_HIGH_PERF, "orca:bridge");
            b.wifiLock.setReferenceCounted(false);
            b.wifiLock.acquire();
        }
        new Thread(b::acceptLoop, "bridge-accept").start();
        new Thread(b::beaconLoop, "bridge-beacon").start();
        b.prefs.putB("bridge_on", true);
        AgentService.log("Bridge on — " + localIp() + ":" + PORT);
        SessionStore.notifyChanged();
    }

    public static synchronized void stop() {
        if (current == null) return;
        BridgeServer b = current;
        b.alive = false;
        try { b.server.close(); } catch (Exception ignored) { }
        if (b.wifiLock != null && b.wifiLock.isHeld()) b.wifiLock.release();
        b.pool.shutdownNow();
        b.prefs.putB("bridge_on", false);
        current = null;
        if (AgentService.instance != null) AgentService.instance.bridgeStopped();
        AgentService.log("Bridge off.");
        SessionStore.notifyChanged();
    }

    public static String liveUrl(Prefs p) { return "http://" + localIp() + ":" + PORT + "/live?t=" + p.pairingCode(); }

    /** Seconds since a PC last talked to the phone, or -1 if never. */
    public static long secondsSinceSeen() { return lastSeen == 0 ? -1 : (System.currentTimeMillis() - lastSeen) / 1000; }

    // ------------------------------------------------------------------ discovery beacon

    private void beaconLoop() {
        try (DatagramSocket ds = new DatagramSocket()) {
            ds.setBroadcast(true);
            while (alive) {
                String ip = localIp();
                byte[] msg = new JSONObject().put("talos", 1).put("orca", 1).put("name", deviceName()).put("ip", ip).put("port", PORT)
                        .put("version", SessionStore.BuildConfigLite.VERSION).toString().getBytes(StandardCharsets.UTF_8);
                for (String target : new String[]{"255.255.255.255", subnetBroadcast(ip)}) {
                    if (target == null) continue;
                    try { ds.send(new DatagramPacket(msg, msg.length, InetAddress.getByName(target), BEACON_PORT)); } catch (Exception ignored) { }
                }
                Thread.sleep(2000);
            }
        } catch (Exception ignored) { }
    }

    private static String subnetBroadcast(String ip) {
        int k = ip.lastIndexOf('.');
        return k > 0 && Character.isDigit(ip.charAt(0)) ? ip.substring(0, k) + ".255" : null;
    }

    public static String deviceName() {
        String m = Build.MODEL == null ? "Android" : Build.MODEL;
        String b = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER;
        return m.toLowerCase().startsWith(b.toLowerCase()) ? m : (cap(b) + " " + m).trim();
    }
    private static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    // ------------------------------------------------------------------ http

    private void acceptLoop() {
        while (alive) {
            try {
                Socket s = server.accept();
                s.setSoTimeout(120000);
                pool.execute(() -> { try (Socket sock = s) { handle(sock); } catch (Exception ignored) { } });
            } catch (Exception e) {
                if (alive) AgentService.log("bridge: " + e.getMessage());
            }
        }
    }

    private boolean authorized(String token) {
        if (token == null || token.isEmpty()) return false;
        if (token.equals(prefs.pairingCode())) return true;
        JSONArray a = prefs.computers();
        for (int i = 0; i < a.length(); i++) if (token.equals(a.optJSONObject(i).optString("token"))) return true;
        return false;
    }

    /** Remember which app on which PC just talked to us (last used, and every app seen on that PC). */
    private void touch(String token, String app) {
        try {
            JSONArray a = prefs.computers();
            boolean changed = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.optJSONObject(i);
                if (!token.equals(c.optString("token"))) continue;
                if (app != null && !app.isEmpty() && !app.equals("Orca setup")) {
                    if (!app.equals(c.optString("app"))) { c.put("app", app); changed = true; }
                    JSONArray apps = c.optJSONArray("apps");
                    if (apps == null) { apps = new JSONArray(); c.put("apps", apps); }
                    boolean has = false;
                    for (int k = 0; k < apps.length(); k++) if (app.equals(apps.optString(k))) has = true;
                    if (!has) { apps.put(app); changed = true; }
                }
                if (System.currentTimeMillis() - c.optLong("seen") > 30_000) { c.put("seen", System.currentTimeMillis()); changed = true; }
                clientPc = c.optString("pc");
            }
            if (changed) prefs.putComputers(a);
        } catch (Exception ignored) { }
    }

    private void handle(Socket s) throws Exception {
        InputStream in = new BufferedInputStream(s.getInputStream());
        String requestLine = readLine(in);
        if (requestLine == null || requestLine.isEmpty()) return;
        Map<String, String> headers = new HashMap<>();
        String line;
        while ((line = readLine(in)) != null && !line.isEmpty()) {
            int c = line.indexOf(':');
            if (c > 0) headers.put(line.substring(0, c).trim().toLowerCase(), line.substring(c + 1).trim());
        }
        int len = 0;
        try { len = Integer.parseInt(headers.getOrDefault("content-length", "0")); } catch (Exception ignored) { }
        byte[] body = new byte[Math.min(len, 1 << 20)];
        int read = 0;
        while (read < body.length) { int n = in.read(body, read, body.length - read); if (n < 0) break; read += n; }

        String[] parts = requestLine.split(" ");
        String method = parts[0], full = parts.length > 1 ? parts[1] : "/";
        String path = full.contains("?") ? full.substring(0, full.indexOf('?')) : full;
        Map<String, String> q = query(full);
        String token = headers.containsKey("x-token") ? headers.get("x-token") : q.get("t");
        OutputStream os = s.getOutputStream();
        AgentService svc = AgentService.instance;
        lastPeer = s.getInetAddress().getHostAddress();

        if (path.equals("/ping")) {
            lastSeen = System.currentTimeMillis();
            json(os, 200, new JSONObject().put("talos", 1).put("orca", 1).put("name", deviceName()).put("version", SessionStore.BuildConfigLite.VERSION)
                    .put("ready", svc != null).put("authorized", authorized(token)));
            return;
        }
        // setup page: open http://PHONE:8765 in the computer's browser, type the code, copy one command
        if (path.equals("/") || path.equals("/setup")) {
            html(os, setupPage("http://" + localIp() + ":" + PORT));
            return;
        }
        if (path.equals("/install.cmd")) {
            String code = q.containsKey("code") ? q.get("code").replaceAll("\\D", "") : "";
            String me = "http://" + localIp() + ":" + PORT;
            String bat = "@echo off\r\necho Orca: connecting this PC to your phone...\r\n"
                    + "powershell -NoProfile -ExecutionPolicy Bypass -Command \"irm '" + me + "/install.ps1?code=" + code + "' | iex\"\r\n"
                    + "echo.\r\npause\r\n";
            byte[] b = bat.getBytes(StandardCharsets.UTF_8);
            os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Disposition: attachment; filename=\"Connect-Orca.cmd\"\r\n"
                    + "Content-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            os.write(b);
            os.flush();
            return;
        }
        // installer, served to the PC over Wi-Fi (no pairing needed: it only installs the connector)
        if (path.equals("/install.ps1") || path.equals("/install.sh")) {
            String code = q.containsKey("code") ? q.get("code").replaceAll("\\D", "") : "";
            String me = "http://" + localIp() + ":" + PORT;
            text(os, path.endsWith(".ps1") ? installPs1(me, code) : installSh(me, code), "text/plain");
            return;
        }
        if (path.startsWith("/connector/")) {
            String f = path.substring("/connector/".length());
            if (!f.matches("[a-z-]+\\.js")) { json(os, 404, err("not found")); return; }
            try (InputStream a = ctx.getAssets().open("connector/" + f)) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = a.read(buf)) > 0) b.write(buf, 0, n);
                text(os, b.toString("UTF-8"), "application/javascript");
            } catch (Exception e) { json(os, 404, err("not found")); }
            return;
        }
        if (path.equals("/pair") && method.equals("POST")) {
            JSONObject req = body.length == 0 ? new JSONObject() : new JSONObject(new String(body, StandardCharsets.UTF_8));
            String pc = req.optString("pc", "a computer");
            String app = req.optString("app", headers.getOrDefault("x-client", ""));
            String code = req.optString("code", "").replaceAll("\\D", "");
            if (svc == null) { json(os, 503, err("Orca needs accessibility access turned on first.")); return; }
            synchronized (pairLock) {
                String active = prefs.activeConnectCode();
                boolean byCode = !code.isEmpty() && code.equals(active);
                if (!code.isEmpty() && !byCode) { json(os, 403, err("That code is wrong or has expired. In Orca, tap Connect a computer for a new one.")); return; }
                boolean ok = byCode || svc.approvePairing(pc, app);
                if (!ok) { json(os, 403, err("Pairing was declined on the phone.")); return; }
                byte[] r = new byte[18];
                new SecureRandom().nextBytes(r);
                String t = android.util.Base64.encodeToString(r, android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
                JSONArray list = prefs.computers();
                JSONArray apps = new JSONArray();
                if (!app.isEmpty() && !app.equals("Orca setup")) apps.put(app);
                list.put(new JSONObject().put("token", t).put("pc", pc).put("app", app.equals("Orca setup") ? "" : app).put("apps", apps)
                        .put("added", System.currentTimeMillis()).put("seen", System.currentTimeMillis()));
                prefs.putComputers(list);
                if (byCode) prefs.clearConnectCode();
                lastSeen = System.currentTimeMillis();
                AgentService.log("Paired with " + pc + (app.isEmpty() ? "" : " (" + app + ")"));
                svc.pairedNotice(pc);
                SessionStore.notifyChanged();
                json(os, 200, new JSONObject().put("token", t).put("name", deviceName()));
            }
            return;
        }
        if (!authorized(token)) { json(os, 401, err("This computer isn't paired with Orca any more. In Orca → Brain → Computer apps, tap Connect a computer.")); return; }
        lastSeen = System.currentTimeMillis();
        String who = headers.getOrDefault("x-client", "");
        if (!who.isEmpty() && !who.equals("Orca setup")) client = who;
        touch(token, who);
        if (svc == null) { json(os, 503, err("Accessibility access is off on the phone — open Orca to fix it.")); return; }

        try {
            switch (path) {
                case "/tools": json(os, 200, new JSONObject().put("tools", Tools.mcp())); return;
                case "/call": {
                    JSONObject req = new JSONObject(new String(body, StandardCharsets.UTF_8));
                    String name = req.optString("name").replaceFirst("^phone_", "");
                    JSONObject args = req.optJSONObject("arguments");
                    JSONArray content = svc.bridgeCall(name, args == null ? new JSONObject() : args);
                    boolean bad = content.length() > 0 && content.getJSONObject(0).optString("text").matches("(?s)^(Result: )?(error|STOP|BLOCKED).*");
                    json(os, 200, new JSONObject().put("content", content).put("isError", bad));
                    return;
                }
                case "/live": html(os, livePage(token)); return;
                case "/frame.jpg": {
                    byte[] jpg = svc.liveFrame();
                    os.write(("HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nCache-Control: no-store\r\nContent-Length: " + jpg.length
                            + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    os.write(jpg);
                    os.flush();
                    return;
                }
                case "/live/tap": {
                    JSONObject req = new JSONObject(new String(body, StandardCharsets.UTF_8));
                    json(os, 200, new JSONObject().put("result", svc.liveTap(req.getDouble("fx"), req.getDouble("fy"))));
                    return;
                }
                // ---- v0.2–0.4 compatibility (older phone_mcp.py)
                case "/screen": json(os, 200, new JSONObject().put("screen", textOf(svc.bridgeCall("read_screen", new JSONObject())))); return;
                case "/apps": json(os, 200, new JSONObject().put("apps", textOf(svc.bridgeCall("list_apps", new JSONObject())))); return;
                case "/screenshot": {
                    JSONArray c = svc.bridgeCall("screenshot", new JSONObject());
                    json(os, 200, new JSONObject().put("image", c.getJSONObject(0).optString("data")).put("width", 0).put("height", 0));
                    return;
                }
                case "/act": {
                    JSONObject req = new JSONObject(new String(body, StandardCharsets.UTF_8));
                    JSONObject input = req.optJSONObject("input");
                    String t = textOf(svc.bridgeCall(req.optString("name"), input == null ? new JSONObject() : input));
                    int k = t.indexOf("\n\nSCREEN NOW:\n");
                    json(os, 200, new JSONObject().put("result", k > 0 ? t.substring(8, k) : t).put("screen", k > 0 ? t.substring(k + 14) : ""));
                    return;
                }
                default: json(os, 404, err("unknown endpoint " + path));
            }
        } catch (Exception e) {
            json(os, 500, err(e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    private static String textOf(JSONArray c) { return c.length() == 0 ? "" : c.optJSONObject(0).optString("text"); }
    private static JSONObject err(String m) throws Exception { return new JSONObject().put("error", m); }

    private static void json(OutputStream os, int code, JSONObject o) throws Exception {
        byte[] b = o.toString().getBytes(StandardCharsets.UTF_8);
        os.write(("HTTP/1.1 " + code + " OK\r\nContent-Type: application/json\r\nAccess-Control-Allow-Origin: *\r\nContent-Length: " + b.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        os.write(b);
        os.flush();
    }

    private static void text(OutputStream os, String body, String type) throws Exception {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        os.write(("HTTP/1.1 200 OK\r\nContent-Type: " + type + "; charset=utf-8\r\nCache-Control: no-store\r\nContent-Length: " + b.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        os.write(b);
        os.flush();
    }

    // ------------------------------------------------------------------ one-line installers (Windows PowerShell / macOS & Linux shell)

    static String installPs1(String phone, String code) {
        return "$ErrorActionPreference = 'Stop'\r\n"
                + "$phone = '" + phone + "'\r\n$code = '" + code + "'\r\n"
                + "Write-Host ''\r\nWrite-Host 'Orca: connecting this PC to your phone...'\r\n"
                + "if (-not (Get-Command node -ErrorAction SilentlyContinue)) {\r\n"
                + "  Write-Host 'Orca needs Node.js. Install it from https://nodejs.org (or run: winget install OpenJS.NodeJS.LTS), then run this again.' -ForegroundColor Yellow\r\n"
                + "  return\r\n}\r\n"
                + "$dir = Join-Path $env:USERPROFILE '.orca'\r\nNew-Item -ItemType Directory -Force $dir | Out-Null\r\n"
                + "Invoke-WebRequest \"$phone/connector/orca-mcp.js\" -OutFile (Join-Path $dir 'orca-mcp.js') -UseBasicParsing\r\n"
                + "Invoke-WebRequest \"$phone/connector/orca-setup.js\" -OutFile (Join-Path $dir 'orca-setup.js') -UseBasicParsing\r\n"
                + "if ($code) { node (Join-Path $dir 'orca-setup.js') --phone $phone --code $code } else { node (Join-Path $dir 'orca-setup.js') --phone $phone }\r\n";
    }

    static String installSh(String phone, String code) {
        return "#!/bin/sh\nset -e\n"
                + "PHONE='" + phone + "'\nCODE='" + code + "'\n"
                + "echo ''\necho 'Orca: connecting this computer to your phone...'\n"
                + "if ! command -v node >/dev/null 2>&1; then\n"
                + "  echo 'Orca needs Node.js. Install it from https://nodejs.org (or run: brew install node), then run this again.'\n"
                + "  exit 1\nfi\n"
                + "mkdir -p \"$HOME/.orca\"\n"
                + "curl -fsSL \"$PHONE/connector/orca-mcp.js\" -o \"$HOME/.orca/orca-mcp.js\"\n"
                + "curl -fsSL \"$PHONE/connector/orca-setup.js\" -o \"$HOME/.orca/orca-setup.js\"\n"
                + "if [ -n \"$CODE\" ]; then node \"$HOME/.orca/orca-setup.js\" --phone \"$PHONE\" --code \"$CODE\"; "
                + "else node \"$HOME/.orca/orca-setup.js\" --phone \"$PHONE\"; fi\n";
    }

    private static void html(OutputStream os, String page) throws Exception {
        byte[] b = page.getBytes(StandardCharsets.UTF_8);
        os.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + b.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        os.write(b);
        os.flush();
    }

    private static Map<String, String> query(String full) {
        Map<String, String> m = new HashMap<>();
        int k = full.indexOf('?');
        if (k < 0) return m;
        for (String kv : full.substring(k + 1).split("&")) {
            int e = kv.indexOf('=');
            try { if (e > 0) m.put(kv.substring(0, e), URLDecoder.decode(kv.substring(e + 1), "UTF-8")); } catch (Exception ignored) { }
        }
        return m;
    }

    private static String readLine(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) { if (c == '\n') break; if (c != '\r') b.write(c); }
        if (c == -1 && b.size() == 0) return null;
        return b.toString("UTF-8");
    }

    /** The phone's Wi-Fi address. */
    public static String localIp() {
        try {
            String fallback = null;
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        if (ni.getName().startsWith("wlan")) return a.getHostAddress();
                        if (fallback == null) fallback = a.getHostAddress();
                    }
                }
            }
            if (fallback != null) return fallback;
        } catch (Exception ignored) { }
        return "not on Wi-Fi";
    }

    // ------------------------------------------------------------------ setup page for the computer's browser

    static String setupPage(String me) {
        return "<!doctype html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<title>Connect to Orca</title><style>"
                + "*{box-sizing:border-box}body{margin:0;min-height:100vh;font:15px/1.5 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;color:#111114;"
                + "background:radial-gradient(1200px 600px at 20% -10%,#c9f5d6,transparent),radial-gradient(900px 500px at 110% 10%,#e4f7b8,transparent),#f4faf5;"
                + "display:flex;align-items:center;justify-content:center;padding:24px}"
                + ".card{background:#fff;border:1px solid #e3ebe5;border-radius:28px;box-shadow:0 20px 60px #1e7a451a;max-width:640px;width:100%;padding:32px}"
                + "h1{font-size:28px;margin:0 0 6px;letter-spacing:-.02em}p{color:#6b6b73;margin:0 0 18px}"
                + "label{font-weight:700;font-size:13px;color:#6b6b73}input{font:700 30px/1 ui-monospace,Menlo,Consolas,monospace;letter-spacing:.3em;"
                + "width:100%;padding:14px 16px;border:1.5px solid #e3ebe5;border-radius:16px;margin:6px 0 18px;text-align:center;outline:none}"
                + "input:focus{border-color:#15905e}.tabs{display:flex;background:#f0f0f2;border-radius:14px;padding:3px;margin-bottom:12px}"
                + ".tabs button{flex:1;border:0;background:none;padding:9px;border-radius:11px;font:700 14px system-ui;color:#6b6b73;cursor:pointer}"
                + ".tabs button.on{background:#fff;color:#111114;box-shadow:0 1px 3px #0001}"
                + ".cmd{position:relative;background:#f5f7f6;border:1px solid #e3e8e5;border-radius:14px;padding:14px 16px;padding-right:84px;"
                + "font:13px/1.5 ui-monospace,Menlo,Consolas,monospace;word-break:break-all}"
                + ".copy{position:absolute;top:8px;right:8px;border:0;background:#111114;color:#fff;border-radius:10px;padding:7px 12px;font:700 12px system-ui;cursor:pointer}"
                + ".alt{margin-top:14px;font-size:14px}.alt a{color:#1e7a45;font-weight:700}.muted{color:#6b6b73;font-size:13px;margin-top:16px}"
                + ".apps{display:flex;gap:8px;flex-wrap:wrap;margin:6px 0 20px}.apps span{background:#e6f8ea;color:#1e7a45;border-radius:99px;padding:4px 12px;font-weight:700;font-size:13px}"
                + "</style></head><body><div class=card>"
                + "<h1>Connect this computer to Orca</h1>"
                + "<p>Lets the AI apps on this computer see and use your phone. Everything stays on your Wi-Fi.</p>"
                + "<div class=apps><span>Claude Desktop</span><span>Codex</span><span>Cursor</span><span>Antigravity</span></div>"
                + "<label for=c>Code from Orca → Brain → Computer apps → Connect a computer</label>"
                + "<input id=c inputmode=numeric maxlength=7 placeholder='000 000' autofocus>"
                + "<div class=tabs><button id=w>Windows</button><button id=m>Mac</button></div>"
                + "<div id=how class=muted style='margin:0 0 8px'></div>"
                + "<div class=cmd><span id=cmd></span><button class=copy id=cp>Copy</button></div>"
                + "<div class=alt id=alt></div>"
                + "<div class=muted>Needs Node.js (<a href='https://nodejs.org' target=_blank>nodejs.org</a>). Then restart your AI app and ask it to do something on your phone.</div>"
                + "</div><script>"
                + "const ME=location.origin&&location.origin.startsWith('http')?location.origin:" + JSONObject.quote(me) + ";let os=/Mac|iPhone|iPad/.test(navigator.userAgent)?'m':'w';"
                + "const c=document.getElementById('c'),cmd=document.getElementById('cmd'),how=document.getElementById('how'),alt=document.getElementById('alt');"
                + "function code(){return c.value.replace(/\\D/g,'').slice(0,6)}"
                + "function render(){const k=code()||'CODE';document.getElementById('w').className=os=='w'?'on':'';document.getElementById('m').className=os=='m'?'on':'';"
                + "if(os=='w'){how.textContent='Open PowerShell (Start → type PowerShell) and paste:';cmd.textContent='irm \"'+ME+'/install.ps1?code='+k+'\" | iex';"
                + "alt.innerHTML='Or <a href=\"'+ME+'/install.cmd?code='+k+'\">download the installer</a> and double-click it.'}"
                + "else{how.textContent='Open Terminal (Spotlight → Terminal) and paste:';cmd.textContent='curl -fsSL \"'+ME+'/install.sh?code='+k+'\" | sh';alt.innerHTML=''}}"
                + "c.oninput=render;document.getElementById('w').onclick=()=>{os='w';render()};document.getElementById('m').onclick=()=>{os='m';render()};"
                + "document.getElementById('cp').onclick=async()=>{try{await navigator.clipboard.writeText(cmd.textContent)}catch(e){const r=document.createRange();"
                + "r.selectNode(cmd);getSelection().removeAllRanges();getSelection().addRange(r);document.execCommand('copy')}"
                + "const b=document.getElementById('cp');b.textContent='Copied';setTimeout(()=>b.textContent='Copy',1500)};render();"
                + "</script></body></html>";
    }

    // ------------------------------------------------------------------ live view page

    private static String livePage(String token) {
        return "<!doctype html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<title>Orca · Live</title><style>"
                + "*{box-sizing:border-box}body{margin:0;background:#000;color:#fff;font:14px system-ui,-apple-system,Segoe UI,Roboto,sans-serif;"
                + "display:flex;flex-direction:column;align-items:center;min-height:100vh}"
                + "header{width:100%;display:flex;align-items:center;gap:10px;padding:14px 20px;border-bottom:1px solid #1e1e1e}"
                + ".logo{font-weight:600;letter-spacing:.32em}.pill{margin-left:auto;font-size:11px;letter-spacing:.12em;text-transform:uppercase;"
                + "border:1px solid #3a3a3a;border-radius:10px;padding:3px 9px;color:#cfcfcf}.dot{width:8px;height:8px;border-radius:50%;background:#fff;"
                + "display:inline-block;margin-right:6px;animation:p 1.4s infinite}@keyframes p{50%{opacity:.25}}"
                + ".wrap{position:relative;margin:24px;border-radius:28px;overflow:hidden;border:1px solid #262626;box-shadow:0 20px 60px #000c;"
                + "background:#0e0e0e;cursor:crosshair}img{display:block;max-height:calc(100vh - 140px);max-width:92vw}"
                + ".rip{position:absolute;width:44px;height:44px;margin:-22px 0 0 -22px;border:3px solid #fff;border-radius:50%;"
                + "pointer-events:none;animation:r .5s ease-out forwards}@keyframes r{from{transform:scale(.3);opacity:1}to{transform:scale(1.4);opacity:0}}"
                + "footer{color:#8a8a8a;font-size:12px;padding-bottom:20px}</style></head><body>"
                + "<header><span class=logo>ORCA</span><span style='color:#8a8a8a'>Live view</span>"
                + "<span class=pill id=st><span class=dot></span>connecting</span></header>"
                + "<div class=wrap id=w><img id=f alt='Phone screen'></div>"
                + "<footer>Click to tap the phone · safety rules still apply · <span id=fps></span></footer>"
                + "<script>const T=" + JSONObject.quote(token) + ";const f=document.getElementById('f'),st=document.getElementById('st'),"
                + "fps=document.getElementById('fps'),w=document.getElementById('w');let n=0,t0=Date.now(),fails=0;"
                + "async function loop(){try{const r=await fetch('/frame.jpg?t='+encodeURIComponent(T)+'&_='+Date.now());"
                + "if(!r.ok)throw 0;const b=await r.blob();const u=URL.createObjectURL(b);f.onload=()=>URL.revokeObjectURL(u);f.src=u;n++;fails=0;"
                + "st.innerHTML='<span class=dot></span>live'}catch(e){fails++;st.textContent=fails>3?'reconnecting…':'live'}"
                + "if(Date.now()-t0>2000){fps.textContent=(n/((Date.now()-t0)/1000)).toFixed(1)+' fps';n=0;t0=Date.now()}"
                + "setTimeout(loop,fails?1000:120)}loop();"
                + "w.onclick=async e=>{const r=f.getBoundingClientRect();const fx=(e.clientX-r.left)/r.width,fy=(e.clientY-r.top)/r.height;"
                + "const d=document.createElement('div');d.className='rip';d.style.left=(e.clientX-w.getBoundingClientRect().left)+'px';"
                + "d.style.top=(e.clientY-w.getBoundingClientRect().top)+'px';w.appendChild(d);setTimeout(()=>d.remove(),600);"
                + "await fetch('/live/tap?t='+encodeURIComponent(T),{method:'POST',body:JSON.stringify({fx,fy})})}"
                + "</script></body></html>";
    }
}
