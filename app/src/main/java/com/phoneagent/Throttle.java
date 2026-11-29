package com.phoneagent;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keeps Orca inside each provider's rate limits instead of crashing into them.
 *
 * Every response (success or error) carries limit headers on most providers:
 *   Groq / OpenAI / most OpenAI-compatible: x-ratelimit-{limit,remaining,reset}-{requests,tokens}
 *     (Groq: tokens = per MINUTE, requests = per DAY; resets look like "7.66s", "2m59.56s", "120ms")
 *   OpenRouter (on 429): X-RateLimit-Limit / -Remaining / -Reset (epoch ms)
 *   Anthropic: anthropic-ratelimit-{requests,tokens,input-tokens}-{remaining,reset} (reset = RFC 3339 time)
 *   429 responses: retry-after (seconds), or "Please try again in 7.2s" in the message.
 * Before each request Orca estimates its size and, if the per-minute budget left is too small, waits for the
 * reset (showing a countdown) rather than sending a request that will be refused.
 */
public final class Throttle {
    public interface Waiter { void waiting(String provider, int seconds, String why); }
    public static volatile Waiter waiter;

    static final class State {
        long limitTokens = -1, remainingTokens = -1, tokensResetAt = 0;
        long limitRequests = -1, remainingRequests = -1, requestsResetAt = 0;
        long blockedUntil = 0;
        String requestsWindow = "";   // "day" for Groq-style headers
    }

    private static final Map<String, State> STATES = new HashMap<>();
    private Throttle() { }

    static synchronized State state(String host) {
        State s = STATES.get(host);
        if (s == null) { s = new State(); STATES.put(host, s); }
        return s;
    }

    static String host(String url) { try { return new URL(url).getHost(); } catch (Exception e) { return url; } }

    /** Rough token count for a request body (≈3.6 chars per token for English + JSON). */
    public static int estimateTokens(int chars) { return (int) Math.ceil(chars / 3.6); }

    /** Smaller answers on tight free tiers: providers count max_tokens against the per-minute budget. */
    public static int suggestMaxTokens(String host) {
        State s = state(host);
        if (s.limitTokens > 0 && s.limitTokens <= 12_000) return 1024;
        if (s.limitTokens > 0 && s.limitTokens <= 30_000) return 1536;
        return 2048;
    }

    /** Read limit headers off any response. */
    public static void observe(String url, HttpURLConnection c) {
        State s = state(host(url));
        long now = System.currentTimeMillis();
        synchronized (Throttle.class) {
            long v;
            if ((v = num(c.getHeaderField("x-ratelimit-limit-tokens"))) >= 0) s.limitTokens = v;
            if ((v = num(c.getHeaderField("x-ratelimit-remaining-tokens"))) >= 0) s.remainingTokens = v;
            long d = duration(c.getHeaderField("x-ratelimit-reset-tokens"));
            if (d >= 0) s.tokensResetAt = now + d;
            if ((v = num(c.getHeaderField("x-ratelimit-limit-requests"))) >= 0) s.limitRequests = v;
            if ((v = num(c.getHeaderField("x-ratelimit-remaining-requests"))) >= 0) s.remainingRequests = v;
            d = duration(c.getHeaderField("x-ratelimit-reset-requests"));
            if (d >= 0) s.requestsResetAt = now + d;
            // Anthropic
            if ((v = num(c.getHeaderField("anthropic-ratelimit-input-tokens-remaining"))) >= 0) s.remainingTokens = v;
            else if ((v = num(c.getHeaderField("anthropic-ratelimit-tokens-remaining"))) >= 0) s.remainingTokens = v;
            if ((v = num(c.getHeaderField("anthropic-ratelimit-input-tokens-limit"))) >= 0) s.limitTokens = v;
            long t = rfc3339(c.getHeaderField("anthropic-ratelimit-input-tokens-reset"));
            if (t > 0) s.tokensResetAt = t;
            // OpenRouter-style (X-RateLimit-Reset = epoch ms)
            if ((v = num(c.getHeaderField("X-RateLimit-Remaining"))) >= 0 && c.getHeaderField("x-ratelimit-remaining-requests") == null) {
                s.remainingRequests = v;
                long reset = num(c.getHeaderField("X-RateLimit-Reset"));
                if (reset > 1_000_000_000_000L) s.requestsResetAt = reset;
            }
            String ra = c.getHeaderField("retry-after");
            if (ra != null) {
                long sec = num(ra.trim());
                if (sec >= 0) s.blockedUntil = now + sec * 1000L;
            }
        }
    }

    /**
     * Waits (on the worker thread) until a request of about estTokens should fit. Throws a friendly error when the
     * wait would be unreasonable (e.g. the daily quota is used up).
     */
    public static void beforeSend(String url, String provider, int estTokens) throws Exception {
        State s = state(host(url));
        long now = System.currentTimeMillis();
        long waitUntil = 0;
        String why = null;
        synchronized (Throttle.class) {
            if (s.blockedUntil > now) { waitUntil = s.blockedUntil; why = "rate limit"; }
            if (s.remainingTokens >= 0 && s.tokensResetAt > now && s.remainingTokens < estTokens) {
                if (s.tokensResetAt > waitUntil) { waitUntil = s.tokensResetAt; why = "per-minute token limit"; }
            }
            if (s.remainingRequests == 0 && s.requestsResetAt > now) {
                long w = s.requestsResetAt - now;
                if (w > 90_000) throw new Providers.ProviderError(429, "You've used " + provider + "'s request quota for now. It resets in "
                        + human(w) + ". Pick another model or provider in Brain, or try again later.", "");
                if (s.requestsResetAt > waitUntil) { waitUntil = s.requestsResetAt; why = "request limit"; }
            }
        }
        if (waitUntil > now) sleepWithCountdown(provider, waitUntil + 300, why);
    }

    /** A 429 arrived: how long to wait before retrying (ms), or -1 if waiting won't help (daily quota). */
    public static long retryDelay(String url, String body, int attempt) {
        State s = state(host(url));
        long now = System.currentTimeMillis();
        String lower = body == null ? "" : body.toLowerCase(Locale.ROOT);
        if (lower.contains("per day") || lower.contains("(tpd)") || lower.contains("(rpd)") || lower.contains("daily")
                || lower.contains("insufficient_quota") || lower.contains("exceeded your current quota")) return -1;
        long d = -1;
        Matcher m = Pattern.compile("try again in ([0-9hms.]+)").matcher(lower);
        if (m.find()) d = duration(m.group(1));
        if (d < 0 && s.blockedUntil > now) d = s.blockedUntil - now;
        if (d < 0 && s.tokensResetAt > now) d = s.tokensResetAt - now;
        if (d < 0) d = (long) (2000 * Math.pow(2, attempt)) + (long) (Math.random() * 500);   // backoff + jitter
        return Math.min(Math.max(d + 400, 1000), 65_000);
    }

    /** Daily/plan limits read from an error body, for a clear message. */
    public static String quotaMessage(String provider, String body) {
        Matcher m = Pattern.compile("try again in ([0-9hms.]+)").matcher(body == null ? "" : body.toLowerCase(Locale.ROOT));
        String when = m.find() ? " It resets in " + human(duration(m.group(1))) + "." : "";
        return "You've reached " + provider + "'s daily free limit for this model." + when + " Pick another model or provider in Brain to keep going.";
    }

    static void sleepWithCountdown(String provider, long until, String why) throws InterruptedException {
        while (true) {
            long left = until - System.currentTimeMillis();
            if (left <= 0 || AgentService.stopRequested) return;
            Waiter w = waiter;
            if (w != null) w.waiting(provider, (int) Math.ceil(left / 1000.0), why);
            Thread.sleep(Math.min(1000, left));
        }
    }

    // ---------------------------------------------------------------- parsing

    static long num(String s) {
        if (s == null) return -1;
        try { return (long) Double.parseDouble(s.trim()); } catch (Exception e) { return -1; }
    }

    /** "7.66s", "2m59.56s", "120ms", "14h12m", "1h2m3s" → milliseconds; -1 if unparseable. */
    static long duration(String s) {
        if (s == null || s.trim().isEmpty()) return -1;
        s = s.trim().toLowerCase(Locale.ROOT);
        Matcher m = Pattern.compile("([0-9]*\\.?[0-9]+)(ms|h|m|s)").matcher(s);
        double total = 0;
        boolean any = false;
        while (m.find()) {
            any = true;
            double v = Double.parseDouble(m.group(1));
            switch (m.group(2)) {
                case "ms": total += v; break;
                case "s": total += v * 1000; break;
                case "m": total += v * 60_000; break;
                case "h": total += v * 3_600_000; break;
            }
        }
        if (!any) { long n = num(s); return n >= 0 ? n * 1000 : -1; }
        return (long) total;
    }

    static long rfc3339(String s) {
        if (s == null) return -1;
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssX", Locale.US);
            return f.parse(s.replaceAll("\\.\\d+", "")).getTime();
        } catch (Exception e) { return -1; }
    }

    static String human(long ms) {
        long sec = Math.max(1, ms / 1000);
        if (sec < 60) return sec + " s";
        if (sec < 3600) return (sec / 60) + " min";
        return (sec / 3600) + " h " + ((sec / 60) % 60) + " min";
    }
}
