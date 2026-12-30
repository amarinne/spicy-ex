package com.eza.spicyex.lyrics.render;

import android.annotation.TargetApi;
import android.graphics.Canvas;
import android.graphics.RenderNode;

/** Hardware-only surfaces for the top and bottom blur bands, sized for one band geometry. */
@TargetApi(33)
final class EdgeBlurRenderer {
    interface Content { void draw(Canvas canvas); }

    /** Readout text sits over this; the pyramid's coarsest level caps the radius at 48px. */
    static final float MAX_RADIUS_DP = 14f;
    /** Softer progressive mist radius for lyric viewport edge dissolves (coupled with alpha fade). */
    static final float DISSOLVE_MAX_RADIUS_DP = 7.5f;

    private final int width, height;
    private final int[] lengths;
    private final float radius;
    private final boolean dissolve;
    private final RenderNode[] sources = new RenderNode[2];
    private final EdgeBlurPyramid[] pyramids = new EdgeBlurPyramid[2];

    EdgeBlurRenderer(int w, int h, int top, int bottom, float density) {
        this(w, h, top, bottom, density, MAX_RADIUS_DP, EdgeBlurPyramid.FULL_FRACTION, false);
    }

    /**
     * Single-pass progressive mist-blur + eased alpha dissolve for lyric viewport edges.
     * Starts at zero blur and full opacity at the inner boundary (zero waterline seam) and
     * melts to transparent mist at the outer edge without needing an extra saveLayer.
     */
    static EdgeBlurRenderer forEdgeDissolve(int w, int h, int top, int bottom, float density) {
        return new EdgeBlurRenderer(w, h, top, bottom, density, DISSOLVE_MAX_RADIUS_DP, 0f, true);
    }

    private EdgeBlurRenderer(int w, int h, int top, int bottom, float density,
                             float maxRadiusDp, float fullFraction, boolean fadeOut) {
        width = w;
        height = h;
        lengths = new int[]{top, bottom};
        radius = maxRadiusDp * density;
        dissolve = fadeOut;
        // Overfetch past the band so the blur near its inner boundary samples real content.
        int padding = (int) Math.ceil(radius * (fadeOut ? 2.5f : 3f)) + 2;
        for (int edge = 0; edge < 2; edge++) {
            if (lengths[edge] <= 0) continue;
            int captured = Math.min(h, lengths[edge] + padding);
            sources[edge] = new RenderNode("Lyric edge source");
            sources[edge].setPosition(0, 0, width, captured);
            pyramids[edge] = new EdgeBlurPyramid(width, captured, lengths[edge], fullFraction, fadeOut);
        }
    }

    boolean fits(int w, int h, int top, int bottom) {
        return fits(w, h, top, bottom, dissolve);
    }

    boolean fits(int w, int h, int top, int bottom, boolean fadeOut) {
        return w == width && h == height && top == lengths[0] && bottom == lengths[1]
                && fadeOut == dissolve;
    }

    /** Draws each band over the visible area; scale fades the radius in or out with its dock. */
    void draw(Canvas canvas, int scrollY, float topScale, float bottomScale, Content content) {
        for (int edge = 0; edge < 2; edge++) {
            if (pyramids[edge] == null) continue;
            Canvas source = sources[edge].beginRecording();
            if (edge == 1) {
                // Mirror the bottom band so both pyramids treat y = 0 as the outer edge.
                source.translate(0, height);
                source.scale(1, -1);
            }
            source.translate(0, -scrollY);
            content.draw(source);
            sources[edge].endRecording();
            int save = canvas.save();
            canvas.translate(0, scrollY + (edge == 0 ? 0 : height));
            if (edge == 1) canvas.scale(1, -1);
            canvas.clipRect(0, 0, width, lengths[edge]);
            pyramids[edge].draw(canvas, sources[edge], radius * (edge == 0 ? topScale : bottomScale));
            canvas.restoreToCount(save);
        }
    }

    void release() {
        for (int edge = 0; edge < 2; edge++) {
            if (sources[edge] != null) sources[edge].discardDisplayList();
            if (pyramids[edge] != null) pyramids[edge].release();
        }
    }
}
