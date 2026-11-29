package com.phoneagent;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Invisible activity that opens the photo picker or the camera and hands back the images — usable from the
 * assistant overlay (a service) as well as from activities. Camera shots go through a temporary MediaStore entry
 * (no file provider needed) that's deleted once read.
 */
public class MediaActivity extends Activity {
    public interface Result { void images(List<Bitmap> images); }
    private static Result pending;
    private static int pendingMax = Attach.MAX;
    private Uri cameraUri;

    static void pick(Context c, boolean camera, int max, Result r) {
        pending = r;
        pendingMax = Math.max(1, max);
        c.startActivity(new Intent(c, MediaActivity.class).putExtra("camera", camera)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b != null) { cameraUri = b.getParcelable("cam"); return; }
        try {
            if (getIntent().getBooleanExtra("camera", false) && Build.VERSION.SDK_INT < 29) {
                startActivityForResult(new Intent(MediaStore.ACTION_IMAGE_CAPTURE), 3);     // old Android: small photo, no storage permission
            } else if (getIntent().getBooleanExtra("camera", false)) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Images.Media.DISPLAY_NAME, "orca_" + System.currentTimeMillis() + ".jpg");
                v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                if (Build.VERSION.SDK_INT >= 29) { v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Orca"); v.put(MediaStore.Images.Media.IS_PENDING, 0); }
                cameraUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                startActivityForResult(new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, cameraUri)
                        .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION), 2);
            } else if (Build.VERSION.SDK_INT >= 33) {
                Intent i = new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*");
                if (pendingMax > 1) i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, Math.min(pendingMax, MediaStore.getPickImagesMaxLimit()));
                startActivityForResult(i, 1);
            } else {
                Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, pendingMax > 1);
                startActivityForResult(Intent.createChooser(i, "Add photos"), 1);
            }
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't open " + (getIntent().getBooleanExtra("camera", false) ? "the camera" : "your photos"), Toast.LENGTH_SHORT).show();
            deliver(new ArrayList<>());
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); out.putParcelable("cam", cameraUri); }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        List<Bitmap> out = new ArrayList<>();
        if (req == 3) {
            if (res == RESULT_OK && data != null && data.getExtras() != null && data.getExtras().get("data") instanceof Bitmap) out.add((Bitmap) data.getExtras().get("data"));
        } else if (req == 2) {
            if (cameraUri != null) {
                if (res == RESULT_OK) { Bitmap bm = Attach.decode(this, cameraUri); if (bm != null) out.add(bm); }
                try { getContentResolver().delete(cameraUri, null, null); } catch (Exception ignored) { }   // a temporary shot, not kept
            }
        } else if (res == RESULT_OK && data != null) {
            List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            for (Uri u : uris) {
                if (out.size() >= pendingMax) break;
                Bitmap bm = Attach.decode(this, u);
                if (bm != null) out.add(bm);
            }
        }
        deliver(out);
    }

    private void deliver(List<Bitmap> out) {
        Result p = pending;
        pending = null;
        finish();
        overridePendingTransition(0, 0);
        if (p != null) p.images(out);
    }
}
