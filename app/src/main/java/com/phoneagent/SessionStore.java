package com.phoneagent;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Sessions = one conversation / task run, kept organised on disk:
 *   files/sessions/<id>/session.json   goal, status, brain, steps, conversation, usage
 *   files/sessions/<id>/shots/0001.jpg every screenshot taken in that session
 * Each step: {t, kind: user|thought|action|result|error|reply|shot, text, shot?}
 */
public final class SessionStore {
    public static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private SessionStore() { }

    public static File root(Context c) {
        File f = new File(c.getFilesDir(), "sessions");
        f.mkdirs();
        return f;
    }

    public static File dir(Context c, String id) { return new File(root(c), id); }
    public static File shotsDir(Context c, String id) { File f = new File(dir(c, id), "shots"); f.mkdirs(); return f; }

    public static synchronized JSONObject create(Context c, String title, String source, String brain) {
        try {
            String id = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + "-"
                    + UUID.randomUUID().toString().substring(0, 4);
            JSONObject s = new JSONObject()
                    .put("id", id).put("title", title).put("source", source).put("brain", brain)
                    .put("created", System.currentTimeMillis()).put("updated", System.currentTimeMillis())
                    .put("status", "running").put("steps", new JSONArray()).put("messages", new JSONArray())
                    .put("tokensIn", 0).put("tokensOut", 0).put("shots", 0);
            dir(c, id).mkdirs();
            save(c, s);
            return s;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    public static synchronized JSONObject load(Context c, String id) {
        try {
            File f = new File(dir(c, id), "session.json");
            if (!f.exists()) return null;
            return new JSONObject(readText(f));
        } catch (Exception e) { return null; }
    }

    public static synchronized void save(Context c, JSONObject s) {
        try {
            s.put("updated", System.currentTimeMillis());
            File d = dir(c, s.getString("id"));
            d.mkdirs();
            File tmp = new File(d, "session.json.tmp");
            try (OutputStream os = new FileOutputStream(tmp)) { os.write(s.toString().getBytes(StandardCharsets.UTF_8)); }
            tmp.renameTo(new File(d, "session.json"));
        } catch (Exception ignored) { }
        notifyChanged();
    }

    public static void notifyChanged() {
        MAIN.post(() -> { for (Runnable r : LISTENERS) r.run(); });
    }

    /** Appends a step and saves. */
    public static synchronized void step(Context c, JSONObject s, String kind, String text, String shot) {
        try {
            JSONObject st = new JSONObject().put("t", System.currentTimeMillis()).put("kind", kind).put("text", text);
            if (shot != null) st.put("shot", shot);
            s.getJSONArray("steps").put(st);
            save(c, s);
        } catch (Exception ignored) { }
    }

    public static synchronized String saveShot(Context c, JSONObject s, Bitmap b) {
        try {
            String id = s.getString("id");
            int n = s.optInt("shots", 0) + 1;
            String name = String.format(Locale.US, "%04d.jpg", n);
            try (OutputStream os = new FileOutputStream(new File(shotsDir(c, id), name))) {
                b.compress(Bitmap.CompressFormat.JPEG, 80, os);
            }
            s.put("shots", n);
            return name;
        } catch (Exception e) { return null; }
    }

    public static Bitmap thumb(Context c, String id, String shot, int maxW) {
        File f = new File(shotsDir(c, id), shot);
        if (!f.exists()) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        int sample = 1;
        while (o.outWidth / (sample * 2) >= maxW) sample *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = sample;
        return BitmapFactory.decodeFile(f.getPath(), o2);
    }

    public static List<String> shotNames(Context c, String id) {
        String[] names = shotsDir(c, id).list();
        List<String> out = new ArrayList<>();
        if (names != null) { Arrays.sort(names); out.addAll(Arrays.asList(names)); }
        return out;
    }

    /** Newest first. */
    public static List<JSONObject> list(Context c) {
        List<JSONObject> out = new ArrayList<>();
        File[] dirs = root(c).listFiles();
        if (dirs == null) return out;
        Arrays.sort(dirs, (a, b) -> b.getName().compareTo(a.getName()));
        for (File d : dirs) {
            JSONObject s = load(c, d.getName());
            if (s != null) out.add(s);
        }
        return out;
    }

    // ---------------------------------------------------------------- fast list for the Sessions tab

    private static final java.util.Map<String, Object[]> SUMMARY = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Sessions newest first, without the heavy parts (model messages, saved chats with images) and parsed only when
     * the file changed — so switching to Sessions doesn't re-read every run from disk.
     */
    public static List<JSONObject> summaries(Context c) {
        List<JSONObject> out = new ArrayList<>();
        File[] dirs = root(c).listFiles();
        if (dirs == null) return out;
        Arrays.sort(dirs, (a, b) -> b.getName().compareTo(a.getName()));
        java.util.Set<String> live = new java.util.HashSet<>();
        for (File d : dirs) {
            File f = new File(d, "session.json");
            if (!f.exists()) continue;
            String id = d.getName();
            live.add(id);
            long m = f.lastModified(), len = f.length();
            Object[] hit = SUMMARY.get(id);
            if (hit == null || (long) hit[0] != m || (long) hit[1] != len) {
                JSONObject s = load(c, id);
                if (s == null) continue;
                s.remove("messages");
                s.remove("chat");
                hit = new Object[]{m, len, s};
                SUMMARY.put(id, hit);
            }
            out.add((JSONObject) hit[2]);
        }
        SUMMARY.keySet().retainAll(live);
        return out;
    }

    public static void delete(Context c, String id) { deleteTree(dir(c, id)); notifyChanged(); }

    public static void deleteAll(Context c) { deleteTree(root(c)); notifyChanged(); }

    /** Removes sessions older than the retention setting. */
    public static void applyRetention(Context c, int keepDays) {
        if (keepDays <= 0) return;
        long cutoff = System.currentTimeMillis() - keepDays * 86_400_000L;
        for (JSONObject s : list(c)) if (s.optLong("updated") < cutoff && !"running".equals(s.optString("status"))) delete(c, s.optString("id"));
    }

    public static long bytesUsed(Context c) { return size(root(c)); }

    // ---------------------------------------------------------------- export

    /** Zips a session (session.json, steps.md, shots/) into Downloads/Orca. Returns a shareable content Uri. */
    public static Uri exportZip(Context c, String id) throws Exception {
        JSONObject s = load(c, id);
        if (s == null) throw new Exception("session not found");
        String name = "orca-" + id + ".zip";
        return writeZipToDownloads(c, name, zos -> writeSessionInto(c, s, zos, ""));
    }

    /** Zips every session into one file. */
    public static Uri exportAll(Context c) throws Exception {
        String name = "orca-all-" + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date()) + ".zip";
        return writeZipToDownloads(c, name, zos -> {
            for (JSONObject s : list(c)) writeSessionInto(c, s, zos, s.getString("id") + "/");
        });
    }

    /** Diagnostics: recent sessions (no screenshots) + the activity log. */
    public static Uri exportDiagnostics(Context c, String log) throws Exception {
        String name = "orca-diagnostics-" + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date()) + ".zip";
        return writeZipToDownloads(c, name, zos -> {
            put(zos, "log.txt", log);
            put(zos, "device.txt", "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n"
                    + Build.MANUFACTURER + " " + Build.MODEL + "\nOrca " + BuildConfigLite.VERSION + "\n");
            int n = 0;
            for (JSONObject s : list(c)) {
                if (n++ >= 10) break;
                JSONObject copy = new JSONObject(s.toString());
                copy.remove("messages");
                put(zos, "sessions/" + s.getString("id") + ".json", copy.toString(2));
            }
        });
    }

    interface ZipWriter { void write(ZipOutputStream zos) throws Exception; }

    private static void writeSessionInto(Context c, JSONObject s, ZipOutputStream zos, String prefix) throws Exception {
        String id = s.getString("id");
        JSONObject copy = new JSONObject(s.toString());
        copy.remove("messages");
        put(zos, prefix + "session.json", copy.toString(2));
        put(zos, prefix + "steps.md", markdown(s));
        for (String shot : shotNames(c, id)) {
            zos.putNextEntry(new ZipEntry(prefix + "shots/" + shot));
            try (InputStream in = new FileInputStream(new File(shotsDir(c, id), shot))) { copy(in, zos); }
            zos.closeEntry();
        }
    }

    private static Uri writeZipToDownloads(Context c, String name, ZipWriter w) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
            v.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
            v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Orca");
            Uri uri = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new Exception("couldn't create the file in Downloads");
            try (OutputStream os = c.getContentResolver().openOutputStream(uri);
                 ZipOutputStream zos = new ZipOutputStream(os)) { w.write(zos); }
            return uri;
        }
        File out = new File(c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), name);
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out))) { w.write(zos); }
        return Uri.fromFile(out);
    }

    public static String markdown(JSONObject s) {
        StringBuilder sb = new StringBuilder();
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        sb.append("# ").append(s.optString("title")).append("\n\n");
        sb.append("- Started: ").append(f.format(new Date(s.optLong("created")))).append('\n');
        sb.append("- Brain: ").append(s.optString("brain")).append('\n');
        sb.append("- Status: ").append(s.optString("status")).append('\n');
        sb.append("- Tokens: ").append(s.optInt("tokensIn")).append(" in / ").append(s.optInt("tokensOut")).append(" out\n\n");
        JSONArray steps = s.optJSONArray("steps");
        if (steps != null) for (int i = 0; i < steps.length(); i++) {
            JSONObject st = steps.optJSONObject(i);
            sb.append("- `").append(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(st.optLong("t")))).append("` **")
                    .append(st.optString("kind")).append("** ").append(st.optString("text"));
            if (st.has("shot")) sb.append(" ![](shots/").append(st.optString("shot")).append(')');
            sb.append('\n');
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- io helpers

    private static void put(ZipOutputStream zos, String name, String text) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(text.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static String readText(File f) throws Exception {
        try (InputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            copy(in, b);
            return b.toString("UTF-8");
        }
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private static long size(File f) {
        if (f.isFile()) return f.length();
        long t = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) t += size(k);
        return t;
    }

    /** Tiny stand-in so we don't depend on generated BuildConfig. */
    public static final class BuildConfigLite { public static final String VERSION = "0.18"; }
}
