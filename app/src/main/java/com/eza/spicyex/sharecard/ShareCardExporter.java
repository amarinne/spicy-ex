package com.eza.spicyex.sharecard;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import com.eza.spicyex.xposed.platform.XpLog;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Stateless I/O and platform helpers for lyric share-card export and Spotify Code bitmap analysis.
 *
 * <p>Owns: Spotify Code ink-column analysis ({@link #codeArt}), direct-share target discovery
 * ({@link #findDirectTargets}), temporary Spotify FileProvider PNG staging ({@link #shareableUri}),
 * and MediaStore gallery persistence ({@link #saveToGallery}). Does not own: sheet UI, selection
 * policy, toast presentation, or share intent dispatch.
 */
final class ShareCardExporter {
    private static final String TAG = "[SpicyExLyricsShare]";

    private ShareCardExporter() {
    }

    private static final Map<Bitmap, CodeArt> CODE_ART = new java.util.WeakHashMap<>();

    static CodeArt codeArt(Bitmap code, boolean paper) {
        synchronized (CODE_ART) {
            CodeArt known = CODE_ART.get(code);
            if (known != null) return known;
        }
        int w = code.getWidth();
        int h = code.getHeight();
        int[] px = new int[w * h];
        code.getPixels(px, 0, w, 0, 0, w, h);
        int rgb = paper ? 0x000000 : 0xFFFFFF;
        int[] colTop = new int[w];
        int[] colBottom = new int[w];
        java.util.Arrays.fill(colTop, -1);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c = px[y * w + x];
                int lum = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000;
                int ink = paper ? 255 - lum : lum;
                px[y * w + x] = ((paper ? ink : ink * 230 / 255) << 24) | rgb;
                if (ink > 128) {
                    if (colTop[x] < 0) colTop[x] = y;
                    colBottom[x] = y + 1;
                }
            }
        }
        Bitmap inkBitmap = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        // Runs of inked columns: the first is the logo, the rest are the bars.
        List<int[]> runs = new ArrayList<>();
        for (int x = 0; x < w; x++) {
            if (colTop[x] < 0) continue;
            int start = x;
            int top = colTop[x];
            int bottom = colBottom[x];
            while (x + 1 < w && colTop[x + 1] >= 0) {
                x++;
                top = Math.min(top, colTop[x]);
                bottom = Math.max(bottom, colBottom[x]);
            }
            runs.add(new int[]{start, x + 1, top, bottom});
        }
        int color = paper ? Color.BLACK : Color.argb(230, 255, 255, 255);
        CodeArt art;
        if (runs.size() < 4) {
            art = new CodeArt(inkBitmap, null, new float[0], new float[0], new float[0], new float[0], color);
        } else {
            int[] logo = runs.get(0);
            int n = runs.size() - 1;
            float[] l = new float[n], r = new float[n], t = new float[n], b = new float[n];
            for (int i = 0; i < n; i++) {
                int[] run = runs.get(i + 1);
                l[i] = run[0];
                r[i] = run[1];
                t[i] = run[2];
                b[i] = run[3];
            }
            art = new CodeArt(inkBitmap, new android.graphics.Rect(logo[0], logo[2], logo[1], logo[3]),
                    l, r, t, b, color);
        }
        synchronized (CODE_ART) {
            CODE_ART.put(code, art);
        }
        return art;
    }


    /**
     * Apps shared to directly, in this order when installed - chats first, as in Spotify's own
     * sheet. Instagram is here for its Direct messages (its story has its own button).
     */
    private static final String[] DIRECT_APPS = {
            "com.kakao.talk", "com.instagram.android", "com.whatsapp", "org.telegram.messenger",
            "jp.naver.line.android", "com.facebook.orca", "com.discord", "com.twitter.android",
            "com.instagram.barcelona", "com.snapchat.android", "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
    };
    private static final int MAX_DIRECT = 6;

    /** Off the main thread: the package query and icon loads are too slow for opening. */
    static List<DirectTarget> findDirectTargets(Activity activity) {
        List<DirectTarget> out = new ArrayList<>();
        android.content.pm.PackageManager pm = activity.getPackageManager();
        Intent probe = new Intent(Intent.ACTION_SEND);
        probe.setType("image/png");
        List<android.content.pm.ResolveInfo> all;
        try {
            all = pm.queryIntentActivities(probe, 0);
        } catch (Throwable error) {
            return out;
        }
        for (String pkg : DIRECT_APPS) {
            if (out.size() >= MAX_DIRECT) break;
            android.content.pm.ResolveInfo pick = null;
            for (android.content.pm.ResolveInfo info : all) {
                if (info.activityInfo == null || !pkg.equals(info.activityInfo.packageName)) continue;
                String name = info.activityInfo.name == null ? "" : info.activityInfo.name.toLowerCase(java.util.Locale.ROOT);
                if (pkg.equals("com.instagram.android")) {
                    // Direct messages only: the feed composer and the story are not a chat.
                    if (name.contains("direct")) pick = info;
                    continue;
                }
                pick = info;
                break;
            }
            if (pick == null) continue;
            try {
                String label = pkg.equals("com.instagram.android")
                        ? String.valueOf(pick.loadLabel(pm))
                        : String.valueOf(pick.activityInfo.applicationInfo.loadLabel(pm));
                out.add(new DirectTarget(new android.content.ComponentName(pick.activityInfo.packageName,
                        pick.activityInfo.name), pick.loadIcon(pm), label));
            } catch (Throwable ignored) {
                // An app that will not describe itself is left out.
            }
        }
        return out;
    }

    /**
     * The card as a file behind Spotify's own share FileProvider ({@code <package>.share}, cache
     * path {@code shareablesdir/}), so a story share leaves nothing in the gallery. Null when the
     * provider is not there (another Spotify build), and the caller falls back to the gallery.
     */
    static Uri shareableUri(Activity activity, Bitmap card) {
        String authority = activity.getPackageName() + ".share";
        if (activity.getPackageManager().resolveContentProvider(authority, 0) == null) return null;
        java.io.File dir = new java.io.File(activity.getCacheDir(), "shareablesdir");
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        java.io.File[] old = dir.listFiles((d, name) -> name.startsWith("spicyex_card_"));
        if (old != null) for (java.io.File f : old) f.delete();
        String name = "spicyex_card_" + System.currentTimeMillis() + ".png";
        java.io.File file = new java.io.File(dir, name);
        try (OutputStream out = new java.io.FileOutputStream(file)) {
            card.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (Throwable error) {
            XpLog.log(TAG + " shareable write failed: " + error);
            return null;
        }
        // androidx FileProvider's path form: content://<authority>/<path name>/<file>.
        return new Uri.Builder().scheme("content").authority(authority)
                .appendPath("shareables-cache").appendPath(name).build();
    }


    static Uri saveToGallery(Activity activity, Bitmap card) {
        Context context = activity.getApplicationContext();
        String name = "spicyex_lyric_" + System.currentTimeMillis() + ".png";
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SpicyEx");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        }
        Uri collection = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        Uri item = context.getContentResolver().insert(collection, values);
        if (item == null) return null;
        boolean written = false;
        try (OutputStream out = context.getContentResolver().openOutputStream(item)) {
            written = out != null && card.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (Throwable error) {
            XpLog.log(TAG + " write failed: " + error);
        }
        if (!written) {
            // A failed write must not leave a pending, empty entry in the gallery.
            try {
                context.getContentResolver().delete(item, null, null);
            } catch (Throwable ignored) {
            }
            return null;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            context.getContentResolver().update(item, values, null, null);
        }
        return item;
    }

}
