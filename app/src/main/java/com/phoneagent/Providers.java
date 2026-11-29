package com.phoneagent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Every "brain" Orca can use. Internally Orca speaks the Anthropic Messages format
 * (blocks: text / tool_use / tool_result / image). Two clients cover every provider:
 *  - Anthropic (native)
 *  - OpenAI-compatible Chat Completions (everyone else), translated to and from that format.
 * Model names are never hardcoded: they're fetched live from each provider's /models endpoint.
 */
public final class Providers {
    private Providers() { }

    public static final String POPULAR = "Popular", MORE = "More providers", LOCAL = "Local & custom";

    public static final class Preset {
        public final String id, name, group, baseUrl, keyHint, keyUrl, note;
        public final boolean openAi, needsKey, listNeedsKey;
        Preset(String id, String name, String group, String baseUrl, boolean openAi, boolean needsKey, boolean listNeedsKey,
               String keyHint, String keyUrl, String note) {
            this.id = id; this.name = name; this.group = group; this.baseUrl = baseUrl; this.openAi = openAi;
            this.needsKey = needsKey; this.listNeedsKey = listNeedsKey; this.keyHint = keyHint; this.keyUrl = keyUrl; this.note = note;
        }
    }

    /** Base URLs verified live (each /models endpoint answered 200/401) on 2026-11-28. */
    public static final Preset[] ALL = {
            new Preset("anthropic", "Anthropic Claude", POPULAR, "https://api.anthropic.com/v1", false, true, true, "sk-ant-…", "console.anthropic.com", "Best at operating phones."),
            new Preset("openrouter", "OpenRouter", POPULAR, "https://openrouter.ai/api/v1", true, true, false, "sk-or-…", "openrouter.ai/keys", "Hundreds of models with one key. Sign in, no copy-paste."),
            new Preset("openai", "OpenAI", POPULAR, "https://api.openai.com/v1", true, true, true, "sk-…", "platform.openai.com/api-keys", ""),
            new Preset("gemini", "Google Gemini", POPULAR, "https://generativelanguage.googleapis.com/v1beta/openai", true, true, true, "AIza…", "aistudio.google.com/apikey", "Has a free tier."),
            new Preset("groq", "Groq", POPULAR, "https://api.groq.com/openai/v1", true, true, true, "gsk_…", "console.groq.com/keys", "Very fast. Has a free tier."),
            new Preset("deepseek", "DeepSeek", MORE, "https://api.deepseek.com/v1", true, true, true, "sk-…", "platform.deepseek.com", ""),
            new Preset("xai", "xAI Grok", MORE, "https://api.x.ai/v1", true, true, true, "xai-…", "console.x.ai", ""),
            new Preset("mistral", "Mistral", MORE, "https://api.mistral.ai/v1", true, true, true, "", "console.mistral.ai", ""),
            new Preset("together", "Together AI", MORE, "https://api.together.xyz/v1", true, true, true, "", "api.together.ai", ""),
            new Preset("fireworks", "Fireworks", MORE, "https://api.fireworks.ai/inference/v1", true, true, true, "fw_…", "fireworks.ai", ""),
            new Preset("cerebras", "Cerebras", MORE, "https://api.cerebras.ai/v1", true, true, true, "csk-…", "cloud.cerebras.ai", "Very fast."),
            new Preset("nvidia", "NVIDIA NIM", MORE, "https://integrate.api.nvidia.com/v1", true, true, false, "nvapi-…", "build.nvidia.com", ""),
            new Preset("huggingface", "Hugging Face", MORE, "https://router.huggingface.co/v1", true, true, false, "hf_…", "huggingface.co/settings/tokens", ""),
            new Preset("moonshot", "Moonshot Kimi", MORE, "https://api.moonshot.ai/v1", true, true, true, "sk-…", "platform.moonshot.ai", ""),
            new Preset("qwen", "Alibaba Qwen", MORE, "https://dashscope-intl.aliyuncs.com/compatible-mode/v1", true, true, true, "sk-…", "modelstudio.console.alibabacloud.com", ""),
            new Preset("zai", "Z.ai GLM", MORE, "https://api.z.ai/api/paas/v4", true, true, true, "", "z.ai", ""),
            new Preset("deepinfra", "DeepInfra", MORE, "https://api.deepinfra.com/v1/openai", true, true, true, "", "deepinfra.com", ""),
            new Preset("ollama", "Ollama", LOCAL, "http://192.168.1.10:11434/v1", true, false, false, "", "ollama.com", "Runs on your PC. Start it with OLLAMA_HOST=0.0.0.0."),
            new Preset("lmstudio", "LM Studio", LOCAL, "http://192.168.1.10:1234/v1", true, false, false, "", "lmstudio.ai", "Runs on your PC. Turn on “Serve on local network”."),
            new Preset("custom", "Custom (OpenAI-compatible)", LOCAL, "", true, false, false, "", "", "Any server that speaks the OpenAI API."),
    };

    public static Preset get(String id) {
        for (Preset p : ALL) if (p.id.equals(id)) return p;
        return ALL[0];
    }

    // ------------------------------------------------------------------ models

    public static final class ModelInfo {
        public String id, label;
        public Boolean tools, vision;   // null = provider doesn't say
        public int context;
        public double pricePerM = -1;   // USD per 1M input tokens, when known
        public long created;
        public String detail() {
            List<String> bits = new ArrayList<>();
            if (Boolean.TRUE.equals(vision)) bits.add("sees images");
            if (Boolean.FALSE.equals(tools)) bits.add("no tool use");
            if (context > 0) bits.add(context >= 1000 ? (context / 1000) + "k context" : context + " context");
            if (pricePerM == 0) bits.add("free");
            else if (pricePerM > 0) bits.add(String.format(Locale.US, "$%.2f/M in", pricePerM));
            return String.join(" · ", bits);
        }
    }

    /** Live model list from GET /models. Non-chat models (embeddings, audio, images) are filtered out. */
    public static List<ModelInfo> listModels(Preset p, String baseUrl, String key) throws Exception {
        String base = trim(empty(baseUrl) ? p.baseUrl : baseUrl);
        if (base.isEmpty()) throw new Exception("Add the server address first.");
        HttpURLConnection c = (HttpURLConnection) new URL(base + "/models" + (p.id.equals("anthropic") ? "?limit=100" : "")).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(30000);
        if (p.openAi) { if (!empty(key)) c.setRequestProperty("Authorization", "Bearer " + key); }
        else { c.setRequestProperty("x-api-key", key); c.setRequestProperty("anthropic-version", "2023-06-01"); }
        JSONObject root = new JSONObject(read(c));
        JSONArray data = root.optJSONArray("data");
        if (data == null) data = root.optJSONArray("models");
        List<ModelInfo> out = new ArrayList<>();
        if (data != null) for (int i = 0; i < data.length(); i++) {
            JSONObject m = data.optJSONObject(i);
            if (m == null) continue;
            ModelInfo mi = new ModelInfo();
            mi.id = m.optString("id", m.optString("name"));
            if (mi.id.startsWith("models/")) mi.id = mi.id.substring(7);
            if (mi.id.isEmpty() || !looksLikeChat(mi.id)) continue;
            String name = m.optString("display_name", "");
            if (name.isEmpty() || name.equals("null")) name = m.optString("name", "");
            mi.label = name.isEmpty() || name.equals(mi.id) ? mi.id : name;
            mi.context = m.optInt("context_length", m.optInt("context_window", 0));
            mi.created = m.optLong("created", 0);
            JSONArray params = m.optJSONArray("supported_parameters");
            if (params != null) mi.tools = params.toString().contains("\"tools\"");
            JSONObject arch = m.optJSONObject("architecture");
            if (arch != null && arch.optJSONArray("input_modalities") != null) mi.vision = arch.optJSONArray("input_modalities").toString().contains("image");
            JSONObject price = m.optJSONObject("pricing");
            if (price != null && price.has("prompt")) {
                try { mi.pricePerM = Double.parseDouble(price.optString("prompt")) * 1_000_000; } catch (Exception ignored) { }
            }
            if (m.has("created_at") && mi.created == 0) mi.created = 1;
            out.add(mi);
        }
        // Tool-capable first (Orca needs tools), then newest, then name.
        Collections.sort(out, (a, b) -> {
            int ta = Boolean.FALSE.equals(a.tools) ? 1 : 0, tb = Boolean.FALSE.equals(b.tools) ? 1 : 0;
            if (ta != tb) return ta - tb;
            if (a.created != b.created) return Long.compare(b.created, a.created);
            return a.id.compareToIgnoreCase(b.id);
        });
        return out;
    }

    private static boolean looksLikeChat(String id) {
        String s = id.toLowerCase(Locale.ROOT);
        String[] skip = {"embed", "whisper", "tts", "dall-e", "dalle", "moderation", "rerank", "transcribe", "audio", "image-gen",
                "imagen", "veo", "speech", "guard", "search-preview", "realtime", ":batch", "babbage", "davinci", "text-embedding"};
        for (String k : skip) if (s.contains(k)) return false;
        return true;
    }

    /** A sensible first pick from a fetched list (no fixed names): tool-capable, sees images, not a tiny model. */
    public static String suggest(List<ModelInfo> models) {
        String best = null;
        int bestScore = Integer.MIN_VALUE;
        for (int i = 0; i < models.size(); i++) {
            ModelInfo m = models.get(i);
            String s = m.id.toLowerCase(Locale.ROOT);
            int score = -i;                                         // keeps provider order as a tiebreaker
            if (Boolean.FALSE.equals(m.tools)) score -= 1000;
            if (Boolean.TRUE.equals(m.vision)) score += 40;
            if (s.contains("sonnet") || s.contains("flash") || s.contains("pro") || s.contains("large") || s.contains("chat")) score += 30;
            if (s.contains("mini") || s.contains("nano") || s.contains("lite") || s.contains("tiny") || s.contains("1b") || s.contains("3b")) score -= 25;
            if (s.contains("preview") || s.contains("exp") || s.contains("beta")) score -= 10;
            if (s.startsWith("anthropic/") || s.startsWith("openai/") || s.startsWith("google/")) score += 400;  // big catalogues: major labs first
            if (m.pricePerM == 0) score -= 5;
            if (score > bestScore) { bestScore = score; best = m.id; }
        }
        return best;
    }

    // ------------------------------------------------------------------ client

    public interface Client {
        /** messages/tools in Anthropic format. Returns {content:[blocks], usage:{in,out}}. */
        JSONObject send(String system, JSONArray tools, JSONArray messages) throws Exception;
    }

    public static Client client(Preset p, String baseUrl, String key, String model) {
        String base = trim(empty(baseUrl) ? p.baseUrl : baseUrl);
        Client inner = p.openAi ? new OpenAiClient(base, key, model) : new AnthropicClient(base, key, model);
        return new ReliableClient(inner, base + (p.openAi ? "/chat/completions" : "/messages"), p.name);
    }

    /**
     * Paces requests to the provider's limits (see Throttle), retries busy/overloaded responses with the wait the
     * provider asks for, and retries without images if the model can't see.
     */
    static final class ReliableClient implements Client {
        final Client inner;
        final String url, provider;
        ReliableClient(Client c, String url, String provider) { inner = c; this.url = url; this.provider = provider; }
        @Override public JSONObject send(String system, JSONArray tools, JSONArray messages) throws Exception {
            Exception last = null;
            final int epoch = cancelEpoch;
            for (int attempt = 0; attempt < 5; attempt++) {
                if (!Net.online) throw new Net.Offline();
                try { return inner.send(system, tools, messages); }
                catch (ProviderError e) {
                    last = e;
                    if (e.code == 400 && e.raw.toLowerCase(Locale.ROOT).matches("(?s).*(image|vision|multimodal|image_url).*")) {
                        return inner.send(system, tools, withoutImages(messages));
                    }
                    if (e.code == 413 || e.code == 400 && e.raw.toLowerCase(Locale.ROOT).contains("request too large")) {
                        throw new ProviderError(e.code, "This step was too big for " + provider + "'s limit on this model. "
                                + "Try a model with a larger limit in Brain, or a shorter task.", e.raw);
                    }
                    if (e.code == 429) {
                        long d = Throttle.retryDelay(url, e.raw, attempt);
                        if (d < 0) throw new ProviderError(429, Throttle.quotaMessage(provider, e.raw), e.raw);
                        Thread.sleep(d);                    // quiet back-off; no countdown shown (to be redone properly later)
                        continue;
                    }
                    if (e.code >= 500 && attempt < 3) { Thread.sleep(1500L * (attempt + 1)); continue; }
                    throw e;
                } catch (Net.Offline e) {
                    throw e;
                } catch (java.io.IOException e) {
                    if (epoch != cancelEpoch) throw new InterruptedException("stopped");      // Stop cut the request
                    if (!Net.online || e instanceof java.net.UnknownHostException) throw new Net.Offline();
                    last = new Exception("The provider didn't answer in time. Check your connection and try again.");
                    if (attempt < 2) Thread.sleep(1500L * (attempt + 1)); else break;
                }
            }
            if (last instanceof ProviderError && ((ProviderError) last).code == 429)
                throw new ProviderError(429, provider + " is still rate limiting after several waits. Give it a minute, or pick a "
                        + "model with higher limits in Brain.", ((ProviderError) last).raw);
            throw last;
        }
    }

    static JSONArray withoutImages(JSONArray messages) throws Exception {
        JSONArray copy = new JSONArray(messages.toString());
        for (int i = 0; i < copy.length(); i++) {
            Object c = copy.getJSONObject(i).get("content");
            if (!(c instanceof JSONArray)) continue;
            JSONArray blocks = (JSONArray) c;
            for (int j = 0; j < blocks.length(); j++) {
                JSONObject b = blocks.getJSONObject(j);
                Object rc = b.opt("content");
                if (rc instanceof JSONArray) b.put("content", "[screenshot omitted: this model can't see images — rely on the element list]");
            }
        }
        return copy;
    }

    // ------------------------------------------------------------------ Anthropic

    static final class AnthropicClient implements Client {
        final String base, key, model;
        AnthropicClient(String base, String key, String model) { this.base = base; this.key = key; this.model = model; }

        @Override public JSONObject send(String system, JSONArray tools, JSONArray messages) throws Exception {
            JSONObject body = new JSONObject().put("model", model).put("max_tokens", Throttle.suggestMaxTokens(Throttle.host(base))).put("system", system)
                    .put("tools", tools).put("messages", messages);
            HttpURLConnection c = post(base + "/messages");
            c.setRequestProperty("x-api-key", key);
            c.setRequestProperty("anthropic-version", "2023-06-01");
            JSONObject r = new JSONObject(postJson(c, body));
            JSONObject u = r.optJSONObject("usage");
            return new JSONObject().put("content", r.getJSONArray("content")).put("usage", new JSONObject()
                    .put("in", u == null ? 0 : u.optInt("input_tokens")).put("out", u == null ? 0 : u.optInt("output_tokens")));
        }
    }

    // ------------------------------------------------------------------ OpenAI-compatible

    static final class OpenAiClient implements Client {
        final String base, key, model;
        OpenAiClient(String base, String key, String model) { this.base = base; this.key = key; this.model = model; }

        @Override public JSONObject send(String system, JSONArray tools, JSONArray messages) throws Exception {
            JSONArray msgs = new JSONArray();
            msgs.put(new JSONObject().put("role", "system").put("content", system));
            for (int i = 0; i < messages.length(); i++) convert(messages.getJSONObject(i), msgs);
            JSONArray fns = new JSONArray();
            for (int i = 0; i < tools.length(); i++) {
                JSONObject t = tools.getJSONObject(i);
                fns.put(new JSONObject().put("type", "function").put("function", new JSONObject()
                        .put("name", t.getString("name")).put("description", t.optString("description"))
                        .put("parameters", t.getJSONObject("input_schema"))));
            }
            JSONObject body = new JSONObject().put("model", model).put("messages", msgs).put("max_tokens", Throttle.suggestMaxTokens(Throttle.host(base)));
            if (fns.length() > 0) body.put("tools", fns).put("tool_choice", "auto");
            // reasoning models spend output tokens thinking; on Groq keep it short so steps stay fast and inside limits
            if (model.contains("gpt-oss") && base.contains("groq.com")) body.put("reasoning_effort", "low");
            HttpURLConnection c = post(base + "/chat/completions");
            if (!empty(key)) c.setRequestProperty("Authorization", "Bearer " + key);
            c.setRequestProperty("HTTP-Referer", "https://github.com/orca-agent");
            c.setRequestProperty("X-Title", "Orca");
            JSONObject r = new JSONObject(postJson(c, body));
            JSONArray choices = r.optJSONArray("choices");
            if (choices == null || choices.length() == 0) throw new Exception("The provider returned no answer: " + cut(r.toString()));
            JSONObject msg = choices.getJSONObject(0).getJSONObject("message");
            JSONArray content = new JSONArray();
            String text = msg.isNull("content") ? "" : msg.optString("content", "");
            if (!text.isEmpty()) content.put(new JSONObject().put("type", "text").put("text", text));
            JSONArray calls = msg.optJSONArray("tool_calls");
            if (calls != null) for (int i = 0; i < calls.length(); i++) {
                JSONObject call = calls.getJSONObject(i);
                JSONObject fn = call.getJSONObject("function");
                Object args = fn.opt("arguments");
                JSONObject input;
                if (args instanceof JSONObject) input = (JSONObject) args;
                else {
                    String a = args == null ? "" : args.toString().trim();
                    try { input = a.isEmpty() ? new JSONObject() : new JSONObject(a); } catch (Exception e) { input = new JSONObject(); }
                }
                String id = call.optString("id", "");
                if (id.isEmpty()) id = "call_" + System.nanoTime() % 100000 + i;
                content.put(new JSONObject().put("type", "tool_use").put("id", id).put("name", fn.getString("name")).put("input", input));
            }
            JSONObject u = r.optJSONObject("usage");
            return new JSONObject().put("content", content).put("usage", new JSONObject()
                    .put("in", u == null ? 0 : u.optInt("prompt_tokens")).put("out", u == null ? 0 : u.optInt("completion_tokens")));
        }

        private static void convert(JSONObject m, JSONArray out) throws Exception {
            String role = m.getString("role");
            Object c = m.get("content");
            if (c instanceof String) { out.put(new JSONObject().put("role", role).put("content", c)); return; }
            JSONArray blocks = (JSONArray) c;
            if (role.equals("assistant")) {
                StringBuilder text = new StringBuilder();
                JSONArray calls = new JSONArray();
                for (int i = 0; i < blocks.length(); i++) {
                    JSONObject b = blocks.getJSONObject(i);
                    if (b.optString("type").equals("text")) text.append(b.optString("text"));
                    else if (b.optString("type").equals("tool_use")) calls.put(new JSONObject()
                            .put("id", b.getString("id")).put("type", "function")
                            .put("function", new JSONObject().put("name", b.getString("name")).put("arguments", b.getJSONObject("input").toString())));
                }
                JSONObject a = new JSONObject().put("role", "assistant").put("content", text.toString());
                if (calls.length() > 0) a.put("tool_calls", calls);
                out.put(a);
                return;
            }
            JSONArray userParts = new JSONArray();
            for (int i = 0; i < blocks.length(); i++) {
                JSONObject b = blocks.getJSONObject(i);
                String type = b.optString("type");
                if (type.equals("tool_result")) {
                    Object rc = b.get("content");
                    StringBuilder t = new StringBuilder();
                    if (rc instanceof JSONArray) {
                        JSONArray arr = (JSONArray) rc;
                        for (int j = 0; j < arr.length(); j++) {
                            JSONObject x = arr.getJSONObject(j);
                            if (x.optString("type").equals("text")) t.append(x.optString("text")).append('\n');
                            else if (x.optString("type").equals("image")) { t.append("[screenshot attached below]\n"); userParts.put(imagePart(x)); }
                        }
                    } else t.append(rc.toString());
                    out.put(new JSONObject().put("role", "tool").put("tool_call_id", b.getString("tool_use_id")).put("content", t.toString()));
                } else if (type.equals("text")) userParts.put(new JSONObject().put("type", "text").put("text", b.optString("text")));
                else if (type.equals("image")) userParts.put(imagePart(b));
            }
            if (userParts.length() > 0) out.put(new JSONObject().put("role", "user").put("content", userParts));
        }

        private static JSONObject imagePart(JSONObject img) throws Exception {
            JSONObject src = img.getJSONObject("source");
            return new JSONObject().put("type", "image_url").put("image_url", new JSONObject()
                    .put("url", "data:" + src.optString("media_type", "image/jpeg") + ";base64," + src.getString("data")));
        }
    }

    // ------------------------------------------------------------------ OpenRouter sign-in (OAuth PKCE)

    /** Step 2 of OpenRouter PKCE: exchange the callback code for a user-owned key. */
    public static String openRouterExchange(String code, String verifier) throws Exception {
        HttpURLConnection c = post("https://openrouter.ai/api/v1/auth/keys");
        JSONObject r = new JSONObject(postJson(c, new JSONObject().put("code", code).put("code_verifier", verifier).put("code_challenge_method", "S256")));
        String key = r.optString("key", "");
        if (key.isEmpty()) throw new Exception("OpenRouter didn't return a key.");
        return key;
    }

    // ------------------------------------------------------------------ http

    public static final class ProviderError extends Exception {
        public final int code;
        public final String raw;
        ProviderError(int code, String msg, String raw) { super(msg); this.code = code; this.raw = raw; }
    }

    /**
     * Cheapest possible real call: one tiny message with one tool attached and a 1-token answer.
     * Proves the key has access, the model exists, and it accepts tools (Orca needs tool calls).
     * Returns latency in ms; throws ProviderError with the provider's reason otherwise.
     */
    public static long ping(Preset p, String baseUrl, String key, String model) throws Exception {
        String base = trim(empty(baseUrl) ? p.baseUrl : baseUrl);
        long t0 = System.currentTimeMillis();
        HttpURLConnection c;
        JSONObject body;
        JSONObject schema = new JSONObject().put("type", "object").put("properties", new JSONObject());
        if (p.openAi) {
            body = new JSONObject().put("model", model).put("max_tokens", 1)
                    .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", "Say OK.")))
                    .put("tools", new JSONArray().put(new JSONObject().put("type", "function").put("function",
                            new JSONObject().put("name", "noop").put("description", "Does nothing.").put("parameters", schema))));
            c = post(base + "/chat/completions");
            if (!empty(key)) c.setRequestProperty("Authorization", "Bearer " + key);
            c.setRequestProperty("HTTP-Referer", "https://github.com/orca-agent");
            c.setRequestProperty("X-Title", "Orca");
        } else {
            body = new JSONObject().put("model", model).put("max_tokens", 1)
                    .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", "Say OK.")))
                    .put("tools", new JSONArray().put(new JSONObject().put("name", "noop").put("description", "Does nothing.").put("input_schema", schema)));
            c = post(base + "/messages");
            c.setRequestProperty("x-api-key", key);
            c.setRequestProperty("anthropic-version", "2023-06-01");
        }
        c.setConnectTimeout(8000);
        c.setReadTimeout(25000);
        postJson(c, body);
        return System.currentTimeMillis() - t0;
    }

    /** Requests in flight, so a lost connection or Stop can cut them at once. */
    private static final java.util.Set<HttpURLConnection> ACTIVE = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    static volatile int cancelEpoch;

    /** Stop pressed: cut what's in flight and make the retry loop give up instead of trying again. */
    static void cancelAll() { cancelEpoch++; abortAll(); }

    static void abortAll() {
        for (HttpURLConnection c : ACTIVE) { try { c.disconnect(); } catch (Exception ignored) { } }
        ACTIVE.clear();
    }

    private static HttpURLConnection post(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(20000);
        c.setReadTimeout(120000);
        c.setDoOutput(true);
        c.setRequestProperty("content-type", "application/json");
        return c;
    }

    private static String postJson(HttpURLConnection c, JSONObject body) throws Exception {
        ACTIVE.add(c);
        try {
            try (OutputStream os = c.getOutputStream()) { os.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
            return read(c);
        } finally { ACTIVE.remove(c); }
    }

    private static String read(HttpURLConnection c) throws Exception {
        int code = c.getResponseCode();
        try { Throttle.observe(c.getURL().toString(), c); } catch (Exception ignored) { }
        InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        if (is != null) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        }
        String text = bos.toString("UTF-8");
        if (code >= 400) throw new ProviderError(code, friendly(code, text), text);
        return text;
    }

    static String friendly(int code, String body) {
        String msg = body;
        try {
            Object j = new org.json.JSONTokener(body).nextValue();
            if (j instanceof JSONArray && ((JSONArray) j).length() > 0) j = ((JSONArray) j).get(0);
            if (j instanceof JSONObject) {
                JSONObject o = (JSONObject) j;
                Object e = o.opt("error");
                if (e instanceof JSONObject) msg = ((JSONObject) e).optString("message", body);
                else if (e != null) msg = e.toString();
                else if (o.has("detail")) msg = o.opt("detail").toString();
                else if (o.has("message")) msg = o.optString("message");
            }
        } catch (Exception ignored) { }
        msg = cut(msg);
        String lower = msg.toLowerCase(Locale.ROOT);
        if (code == 401 || code == 403 || lower.contains("api key") && (lower.contains("invalid") || lower.contains("incorrect") || lower.contains("valid api key")))
            return "That API key didn't work. Check it was copied fully.";
        if (code == 404) return "Model or address not found. Pick another model. (" + msg + ")";
        if (code == 402) return "Your account is out of credit. (" + msg + ")";
        if (code == 429) return "The provider's rate limit was reached. Orca waits and retries automatically.";
        if (code >= 500) return "The provider is having trouble right now. (" + msg + ")";
        return msg;
    }

    private static String cut(String s) { return s.length() > 200 ? s.substring(0, 200) + "…" : s; }
    static boolean empty(String s) { return s == null || s.trim().isEmpty(); }
    private static String trim(String s) { s = s == null ? "" : s.trim(); return s.endsWith("/") ? s.substring(0, s.length() - 1) : s; }
}
