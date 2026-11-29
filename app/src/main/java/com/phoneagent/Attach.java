package com.phoneagent;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;

/**
 * One thing attached to a message — a photo, a camera shot, the whole screen or a circled part of it —
 * and the tray that shows them above the text box (Claude-app style: rounded thumbnails with a round × each).
 */
final class Attach {
    static final int MAX = 6;
    final String kind;            // photo | screen | crop
    final Bitmap bitmap;          // ≤ 1568 px on the long side
    final String b64;             // JPEG
    String pkg = "", text = "";   // screen / crop: which app, and the screen's text

    Attach(String kind, Bitmap b) {
        this.kind = kind;
        this.bitmap = fit(b, 1568);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, bos);
        this.b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
    }

    static Attach fromSnap(AgentService.Snap s) {
        Attach a = new Attach(s.crop ? "crop" : "screen", s.shot.bitmap);
        a.pkg = s.pkg == null ? "" : s.pkg;
        a.text = s.text == null ? "" : s.text;
        return a;
    }

    /** Content blocks for the brain: the image, plus the screen's text for screen/crop. */
    void blocks(Context c, JSONArray out) throws Exception {
        out.put(new JSONObject().put("type", "image").put("source", new JSONObject()
                .put("type", "base64").put("media_type", "image/jpeg").put("data", b64)));
        if (kind.equals("crop")) out.put(new JSONObject().put("type", "text").put("text",
                "The user circled part of their screen (" + Prefs.appLabel(c, pkg) + "); the image is ONLY that part — answer about it. "
                        + "Whole-screen text for context:\n" + clip(text, 2500)));
        else if (kind.equals("screen") && !text.isEmpty()) out.put(new JSONObject().put("type", "text").put("text",
                "The user's screen (" + Prefs.appLabel(c, pkg) + "), read from the accessibility tree:\n" + clip(text, 6000)));
    }

    private static String clip(String s, int n) { return s.length() > n ? s.substring(0, n) + "\n…" : s; }

    static Bitmap fit(Bitmap b, int max) {
        int w = b.getWidth(), h = b.getHeight(), m = Math.max(w, h);
        if (m <= max) return b;
        float k = (float) max / m;
        return Bitmap.createScaledBitmap(b, Math.round(w * k), Math.round(h * k), true);
    }

    /** Decode a picked image without loading a 50 MP photo into memory; honours EXIF rotation. */
    static Bitmap decode(Context c, Uri u) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = c.getContentResolver().openInputStream(u)) { BitmapFactory.decodeStream(in, null, o); }
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= 1568) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            Bitmap b;
            try (InputStream in = c.getContentResolver().openInputStream(u)) { b = BitmapFactory.decodeStream(in, null, o2); }
            if (b == null) return null;
            int rot = 0;
            try (InputStream in = c.getContentResolver().openInputStream(u)) {
                android.media.ExifInterface ex = new android.media.ExifInterface(in);
                int or = ex.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1);
                rot = or == 6 ? 90 : or == 3 ? 180 : or == 8 ? 270 : 0;
            } catch (Exception ignored) { }
            if (rot != 0) { Matrix m = new Matrix(); m.postRotate(rot); b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true); }
            return b;
        } catch (Exception e) { return null; }
    }

    // ================================================================== tray

    interface Remove { void at(int index); }

    /**
     * Horizontal row of 84 dp rounded thumbnails, each with a black round × in the corner (like the Claude app).
     * A circled selection gets a small "Selection" badge; the newest item springs in.
     */
    static View tray(Context c, List<Attach> items, boolean animateLast, Remove remove) {
        HorizontalScrollView hs = new HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        LinearLayout row = new LinearLayout(c);
        row.setPadding(Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 2));
        hs.addView(row);
        int size = Ui.dp(c, 84);
        for (int i = 0; i < items.size(); i++) {
            final int idx = i;
            Attach a = items.get(i);
            FrameLayout cell = new FrameLayout(c);
            ImageView img = new ImageView(c);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setImageBitmap(a.bitmap);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Ui.dp(c, 18));
            bg.setColor(0xFFF0F0F2);
            img.setBackground(bg);
            img.setClipToOutline(true);
            img.setContentDescription(a.kind.equals("photo") ? "Attached photo" : a.kind.equals("crop") ? "Circled part of the screen" : "Your screen");
            cell.addView(img, new FrameLayout.LayoutParams(size, size));
            if (!a.kind.equals("photo")) {
                TextView badge = Ui.text(c, a.kind.equals("crop") ? "Selection" : "Screen", 10.5f, Color.WHITE, Ui.W700);
                GradientDrawable bb = new GradientDrawable();
                bb.setCornerRadius(Ui.dp(c, 8));
                bb.setColor(0xB3111114);
                badge.setBackground(bb);
                badge.setPadding(Ui.dp(c, 6), Ui.dp(c, 2), Ui.dp(c, 6), Ui.dp(c, 2));
                FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
                bl.setMargins(Ui.dp(c, 6), 0, 0, Ui.dp(c, 6));
                cell.addView(badge, bl);
            }
            ImageView x = new ImageView(c);
            x.setImageResource(R.drawable.ic_x);
            x.setColorFilter(Color.WHITE);
            x.setPadding(Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6));
            GradientDrawable xb = new GradientDrawable();
            xb.setShape(GradientDrawable.OVAL);
            xb.setColor(0xE6111114);
            xb.setStroke(Ui.dp(c, 1.5f), Color.WHITE);
            x.setBackground(xb);
            x.setContentDescription("Remove");
            x.setOnClickListener(v -> remove.at(idx));
            FrameLayout.LayoutParams xl = new FrameLayout.LayoutParams(Ui.dp(c, 26), Ui.dp(c, 26), Gravity.TOP | Gravity.END);
            xl.setMargins(0, Ui.dp(c, 5), Ui.dp(c, 5), 0);
            cell.addView(x, xl);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(size, size);
            cl.setMarginEnd(Ui.dp(c, 8));
            row.addView(cell, cl);
            if (animateLast && i == items.size() - 1 && !Overlay.reducedMotion(c)) {
                cell.setScaleX(0.6f); cell.setScaleY(0.6f); cell.setAlpha(0f);
                cell.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(380).setInterpolator(new Overlay.Spring(0.55f)).start();
            }
        }
        hs.post(() -> hs.fullScroll(View.FOCUS_RIGHT));
        return hs;
    }
}
