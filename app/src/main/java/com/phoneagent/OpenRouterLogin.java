package com.phoneagent;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * "Sign in with OpenRouter" — OAuth PKCE with a localhost callback (OpenRouter allows localhost on any port).
 * Opens the browser, waits for the redirect on 127.0.0.1, exchanges the code for a key. No copy-paste.
 */
public final class OpenRouterLogin {
    public interface Result { void ok(String key); void fail(String why); }

    private OpenRouterLogin() { }

    public static void start(Activity a, Result r) {
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
                ss.setSoTimeout(5 * 60_000);
                byte[] rnd = new byte[48];
                new SecureRandom().nextBytes(rnd);
                String verifier = b64(rnd);
                String challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
                String callback = "http://localhost:" + ss.getLocalPort() + "/callback";
                Uri auth = Uri.parse("https://openrouter.ai/auth").buildUpon()
                        .appendQueryParameter("callback_url", callback)
                        .appendQueryParameter("code_challenge", challenge)
                        .appendQueryParameter("code_challenge_method", "S256")
                        .appendQueryParameter("key_label", "Orca on " + BridgeServer.deviceName())
                        .build();
                main.post(() -> a.startActivity(new Intent(Intent.ACTION_VIEW, auth)));

                String code = null;
                while (code == null) {
                    try (Socket s = ss.accept()) {
                        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                        String line = in.readLine();
                        if (line == null) continue;
                        String path = line.split(" ").length > 1 ? line.split(" ")[1] : "";
                        if (!path.startsWith("/callback")) { respond(s, 404, "Not found"); continue; }
                        int q = path.indexOf("code=");
                        if (q < 0) { respond(s, 400, page("Sign-in was cancelled.", false)); main.post(() -> r.fail("Sign-in was cancelled.")); return; }
                        String rest = path.substring(q + 5);
                        int amp = rest.indexOf('&');
                        code = URLDecoder.decode(amp >= 0 ? rest.substring(0, amp) : rest, "UTF-8");
                        respond(s, 200, page("You're signed in. Returning to Orca…", true));
                    }
                }
                String key = Providers.openRouterExchange(code, verifier);
                main.post(() -> {
                    a.startActivity(new Intent(a, a.getClass()).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                    r.ok(key);
                });
            } catch (java.net.SocketTimeoutException e) {
                main.post(() -> r.fail("Sign-in timed out. Try again."));
            } catch (Exception e) {
                main.post(() -> r.fail("Sign-in failed: " + e.getMessage()));
            }
        }, "openrouter-login").start();
    }

    private static String b64(byte[] b) { return Base64.encodeToString(b, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING); }

    private static void respond(Socket s, int code, String html) throws Exception {
        byte[] b = html.getBytes(StandardCharsets.UTF_8);
        OutputStream os = s.getOutputStream();
        os.write(("HTTP/1.1 " + code + " OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        os.write(b);
        os.flush();
    }

    private static String page(String msg, boolean ok) {
        return "<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'><title>Orca</title>"
                + "<body style='margin:0;background:#000;color:#fff;font:17px system-ui;display:flex;align-items:center;justify-content:center;height:100vh;text-align:center'>"
                + "<div><div style='font-size:44px'>" + (ok ? "&#10003;" : "&#10005;") + "</div><p>" + msg + "</p>"
                + "<a href='intent://open#Intent;scheme=orca;package=com.phoneagent;end' style='color:#000;background:#fff;padding:14px 22px;"
                + "border-radius:28px;text-decoration:none;display:inline-block;margin-top:8px'>Open Orca</a></div>"
                + (ok ? "<script>setTimeout(()=>location.href='intent://open#Intent;scheme=orca;package=com.phoneagent;end',600)</script>" : "")
                + "</body>";
    }
}
