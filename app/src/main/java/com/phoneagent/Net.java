package com.phoneagent;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * One place that knows whether the phone is online. When the connection drops, any request in flight is cut
 * immediately (instead of hanging on a dead socket for minutes) and listeners — the island, the assistant,
 * the chat screens — are told so they can say "No internet connection".
 */
final class Net {
    private Net() { }

    /** Thrown instead of a raw socket error when the phone has no connection. */
    static final class Offline extends Exception {
        Offline() { super("No internet connection. Check Wi-Fi or mobile data."); }
    }

    static volatile boolean online = true;
    static Boolean testOnline;                       // tests can force a state
    static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static boolean started;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static synchronized void start(Context c) {
        if (started) return;
        started = true;
        Context app = c.getApplicationContext();
        online = check(app);
        try {
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { set(true); }
                @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities caps) {
                    set(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
                }
                @Override public void onLost(Network n) {
                    // a hand-over (Wi-Fi → mobile) also "loses" the old network: re-check shortly before calling it offline
                    MAIN.postDelayed(() -> set(check(app)), 700);
                }
            });
        } catch (Exception ignored) { }
    }

    private static void set(boolean on) {
        if (testOnline != null) on = testOnline;
        if (on == online) return;
        online = on;
        if (!on) Providers.abortAll();               // don't wait on dead sockets
        MAIN.post(() -> { for (Runnable r : LISTENERS) r.run(); });
    }

    /** Live check (also refreshes the cached flag). */
    static boolean online(Context c) {
        if (testOnline != null) return testOnline;
        boolean on = check(c.getApplicationContext());
        if (on != online) set(on);
        return on;
    }

    private static boolean check(Context c) {
        if (testOnline != null) return testOnline;
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities caps = n == null ? null : cm.getNetworkCapabilities(n);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) { return true; }   // never block the user on a failed check
    }

    /** Is this exception really "the network went away"? */
    static boolean isNetworkError(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof Offline || t instanceof java.net.UnknownHostException || t instanceof java.net.ConnectException
                    || t instanceof java.net.NoRouteToHostException || t instanceof java.net.SocketException
                    || t instanceof javax.net.ssl.SSLException || t instanceof java.io.EOFException
                    || t instanceof java.io.InterruptedIOException && !(t instanceof java.net.SocketTimeoutException)) return true;
        }
        return !online;
    }
}
