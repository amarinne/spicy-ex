package com.eza.spicyex.auto;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/** A mounted view must survive losing and regaining its row container. */
final class AutoRowHostChecks {
    private AutoRowHostChecks() { }

    /** A car display that goes dark detaches the surface and later attaches the same view again. */
    static void reattach(android.app.Activity activity) {
        AutoLyricsView view = view(activity);
        FrameLayout root = new FrameLayout(activity);
        activity.setContentView(root);
        root.addView(view);
        try {
            size(view, 320, 260);
            view.update(packet("Before the display went dark", 0));
            requireRow(view, "first attach");
            saveFrame(activity, "surface-reattach", "frame-0.png", view);
            root.removeView(view);
            root.addView(view);
            size(view, 320, 260);
            view.update(packet("After the display came back", 1));
            requireRow(view, "second attach");
            saveFrame(activity, "surface-reattach", "frame-1.png", view);
        } finally { view.stop(); }
    }

    /** The host can shrink the box below one line and grow it again, as a shade drag does. */
    static void refitAfterNoFit(android.app.Activity activity) {
        AutoLyricsView view = view(activity);
        try {
            size(view, 320, 260);
            view.update(packet("A line that fits", 0));
            requireRow(view, "first fit");
            saveFrame(activity, "surface-refit", "frame-0.png", view);
            size(view, 320, 28);
            view.update(packet("A line with no room", 1));
            if (view.metrics().getInt("pages") != 0) throw new AssertionError("fixture box must fit no line");
            saveFrame(activity, "surface-refit", "frame-1.png", view);
            size(view, 320, 260);
            view.update(packet("Another line that fits", 2));
            requireRow(view, "second fit");
            saveFrame(activity, "surface-refit", "frame-2.png", view);
        } finally {
            view.stop();
        }
    }

    private static void saveFrame(android.app.Activity activity, String dirName, String fileName, AutoLyricsView view) {
        if (view.getWidth() <= 0 || view.getHeight() <= 0) return;
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(Color.rgb(18, 20, 26));
            view.draw(canvas);
            File dir = new File(activity.getCacheDir(), "behavior/" + dirName);
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            try (FileOutputStream out = new FileOutputStream(new File(dir, fileName))) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
        } catch (IOException ignored) {
        } finally {
            bitmap.recycle();
        }
    }

    private static AutoLyricsView view(android.app.Activity activity) {
        com.eza.spicyex.ui.Motion.setTransitionFeel("Instant");
        AutoLyricsView view = new AutoLyricsView(activity);
        view.setTag("player-full");
        return view;
    }

    private static void size(AutoLyricsView view, int widthDp, int heightDp) {
        float density = view.getResources().getDisplayMetrics().density;
        int width = Math.round(widthDp * density), height = Math.round(heightDp * density);
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }

    private static void requireRow(AutoLyricsView view, String step) {
        Bundle metrics = view.metrics();
        ViewGroup stage = (ViewGroup) view.getChildAt(0);
        if (!metrics.getBoolean("mainMounted") || metrics.getInt("mainWidth") <= 0 || stage.getChildCount() != 1)
            throw new AssertionError(step + " mounted no lyric row: " + metrics);
    }

    private static Bundle packet(String line, int index) {
        Bundle packet = new Bundle();
        packet.putInt("generation", 801); packet.putInt("lineIndex", index);
        packet.putString("line", line); packet.putString("presentation", "lyric");
        packet.putLong("lineStartMs", 0); packet.putLong("lineEndMs", 4000);
        packet.putLong("positionMs", 500); packet.putBoolean("playing", false);
        packet.putBoolean("hasSyncedLyrics", true); packet.putLong("firstVocalStartMs", 0);
        packet.putString("auto_secondary_text", "Main only"); packet.putBoolean("lineLevelSync", true);
        return packet;
    }
}
