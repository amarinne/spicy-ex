package com.eza.spicyex.lyrics.render;

import android.content.Context;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.WeakHashMap;

/**
 * Per-renderer frame style deduplication. Batching these high-frequency property writes keeps the
 * vsync path from repeatedly setting the same values, and owning the queues per shell prevents one
 * destroyed lyrics view from pinning another shell's views through static strong references.
 */
public final class FrameStyleBatcher {
    /** View-binding seam so pure JVM tests can verify unattached/attached flush semantics. */
    interface StyleBridge {
        boolean isAttached(Object target);
        void setAlpha(Object target, float alpha);
        void setScaleX(Object target, float scaleX);
        void setScaleY(Object target, float scaleY);
        void setTranslationY(Object target, float translationY);
        void applyBlur(Object target, float blurPx);
    }

    private final WeakHashMap<Object, AppliedStyleState> styleCache = new WeakHashMap<>();
    private final ArrayList<AppliedStyleState> styleQueue = new ArrayList<>();
    private final float density;
    private final StyleBridge bridge;

    public FrameStyleBatcher(Context context) {
        density = context == null ? 1f : context.getResources().getDisplayMetrics().density;
        bridge = new StyleBridge() {
            @Override public boolean isAttached(Object target) {
                return ((View) target).isAttachedToWindow();
            }
            @Override public void setAlpha(Object target, float alpha) {
                ((View) target).setAlpha(alpha);
            }
            @Override public void setScaleX(Object target, float scaleX) {
                ((View) target).setScaleX(scaleX);
            }
            @Override public void setScaleY(Object target, float scaleY) {
                ((View) target).setScaleY(scaleY);
            }
            @Override public void setTranslationY(Object target, float translationY) {
                ((View) target).setTranslationY(translationY);
            }
            @Override public void applyBlur(Object target, float blurPx) {
                applyBlurEffectImmediate((View) target, blurPx);
            }
        };
    }

    FrameStyleBatcher(float density, StyleBridge bridge) {
        this.density = density;
        this.bridge = bridge;
    }

    public void applyAlphaIfChanged(View view, float alpha) {
        queueFloatStyle(view, StyleField.ALPHA, alpha, 0.01f);
    }

    public void applyScaleIfChanged(View view, float scaleX, float scaleY) {
        queueFloatStyle(view, StyleField.SCALE_X, scaleX, 0.002f);
        queueFloatStyle(view, StyleField.SCALE_Y, scaleY, 0.002f);
    }

    public void applyTranslationYIfChanged(View view, float translationY) {
        queueFloatStyle(view, StyleField.TRANSLATION_Y, translationY, 0.5f);
    }

    void applyAlphaTargetIfChanged(Object target, float alpha) {
        queueFloatStyle(target, StyleField.ALPHA, alpha, 0.01f);
    }

    void applyScaleTargetIfChanged(Object target, float scaleX, float scaleY) {
        queueFloatStyle(target, StyleField.SCALE_X, scaleX, 0.002f);
        queueFloatStyle(target, StyleField.SCALE_Y, scaleY, 0.002f);
    }

    void applyTranslationYTargetIfChanged(Object target, float translationY) {
        queueFloatStyle(target, StyleField.TRANSLATION_Y, translationY, 0.5f);
    }

    void queueBlurTargetIfChanged(Object target, float blurPx, float epsilon) {
        if (blurPx <= epsilon) {
            queueFloatStyle(target, StyleField.BLUR, 0f, 0.001f);
            return;
        }
        queueFloatStyle(target, StyleField.BLUR, blurPx, epsilon);
    }

    /**
     * Queues a row blur radius. {@code epsilon} is the dedupe threshold, and it is the only thing
     * that should be throttling these writes.
     *
     * <p>Rounding the radius onto a coarser grid to save RenderEffect churn was tried and reverted:
     * the whole blur range is small (about 1.7px end to end on the "low" render-quality tier, since
     * the tier already scales every radius down), so a grid wide enough to matter turns the curve
     * into one or two visible steps and the column reads as flickering between sharp and blurred on
     * every line advance. The existing epsilon already drops sub-quarter-pixel writes, which is as
     * much as can be taken here without it being seen.
     */
    public void queueBlurIfChanged(View view, float blurPx, float epsilon) {
        // A blur easing out lands within epsilon of 0 and, without this, was never written as 0:
        // the focused line kept a sub-pixel blur, which still made it a blurred layer re-rendered
        // (and re-blurred) on every karaoke frame - most of the lyric column's GPU time.
        if (blurPx <= epsilon) {
            queueFloatStyle(view, StyleField.BLUR, 0f, 0.001f);
            return;
        }
        queueFloatStyle(view, StyleField.BLUR, blurPx, epsilon);
    }

    public void clearPendingWrites() {
        for (AppliedStyleState state : styleQueue) state.dropPending();
        styleQueue.clear();
    }

    public void flush() {
        if (styleQueue.isEmpty()) return;
        for (AppliedStyleState state : styleQueue) {
            Object target = state.target.get();
            if (target != null && bridge.isAttached(target)) {
                if ((state.pendingFields & ALPHA_BIT) != 0) bridge.setAlpha(target, state.alpha);
                if ((state.pendingFields & SCALE_X_BIT) != 0) bridge.setScaleX(target, state.scaleX);
                if ((state.pendingFields & SCALE_Y_BIT) != 0) bridge.setScaleY(target, state.scaleY);
                if ((state.pendingFields & TRANSLATION_Y_BIT) != 0) bridge.setTranslationY(target, state.translationY);
                if ((state.pendingFields & BLUR_BIT) != 0) bridge.applyBlur(target, state.blurPx);
                state.commitPending();
            } else {
                state.dropPending();
            }
        }
        styleQueue.clear();
    }

    public void invalidateRecursive(View view) {
        if (view == null) return;
        AppliedStyleState state = styleCache.remove(view);
        if (state != null && state.queued) {
            styleQueue.remove(state);
            state.dropPending();
        }
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            invalidateRecursive(group.getChildAt(i));
        }
    }

    private void queueFloatStyle(Object target, StyleField field, float value, float epsilon) {
        if (target == null) return;
        AppliedStyleState applied = styleCache.get(target);
        if (applied == null) {
            applied = new AppliedStyleState(target);
            styleCache.put(target, applied);
        }
        if (applied.isUnchanged(field, value, epsilon)) return;
        applied.set(field, value);
        if (!applied.queued) {
            applied.queued = true;
            styleQueue.add(applied);
        }
    }

    /**
     * Composite for out-of-focus rows: additive, like Apple Music's plus-lighter lyrics. Drawn
     * normally, a blurred white line is a grey-white haze laid over the artwork colours - on a
     * brown or pale background it visibly floats apart from it. Added instead, it brightens
     * whatever colour is underneath, so the soft glyphs read as light on the background and take
     * its hue. Only blurred rows use it; the sharp, focused line keeps plain drawing for contrast.
     */
    private static android.graphics.Paint blurredRowPaintInstance;

    private static android.graphics.Paint blurredRowPaint() {
        if (blurredRowPaintInstance == null) {
            android.graphics.Paint paint = new android.graphics.Paint();
            if (Build.VERSION.SDK_INT >= 29) paint.setBlendMode(android.graphics.BlendMode.PLUS);
            blurredRowPaintInstance = paint;
        }
        return blurredRowPaintInstance;
    }

    private void applyBlurEffectImmediate(View view, float blurPx) {
        if (view == null || Build.VERSION.SDK_INT < 31) return;
        if (view instanceof BlurredRowLayout) {
            // Blur baked into the row's own cached layer instead of re-applied every frame.
            ((BlurredRowLayout) view).setContentBlur(blurPx <= 0.05f ? 0f : blurPx * density);
            return;
        }
        if (blurPx <= 0.05f) {
            view.setRenderEffect(null);
            if (view.getLayerType() != View.LAYER_TYPE_NONE) view.setLayerType(View.LAYER_TYPE_NONE, null);
        } else {
            float radius = blurPx * density;
            // DECAL: outside the row is transparent. CLAMP stretched the layer's edge pixels
            // outward, which smeared glyph outlines into streaks at the row bounds.
            view.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.DECAL));
            if (view.getLayerType() != View.LAYER_TYPE_HARDWARE) {
                view.setLayerType(View.LAYER_TYPE_HARDWARE, blurredRowPaint());
            }
        }
    }

    private enum StyleField { ALPHA, SCALE_X, SCALE_Y, TRANSLATION_Y, BLUR }

    private static final int ALPHA_BIT = 1;
    private static final int SCALE_X_BIT = 1 << 1;
    private static final int SCALE_Y_BIT = 1 << 2;
    private static final int TRANSLATION_Y_BIT = 1 << 3;
    private static final int BLUR_BIT = 1 << 4;

    private static class AppliedStyleState {
        final WeakReference<Object> target;
        float alpha;
        float scaleX;
        float scaleY;
        float translationY;
        float blurPx;
        int initializedFields;
        int pendingFields;
        boolean queued;

        AppliedStyleState(Object target) {
            this.target = new WeakReference<>(target);
        }

        boolean isUnchanged(StyleField field, float value, float epsilon) {
            int bit = bit(field);
            return ((initializedFields | pendingFields) & bit) != 0
                    && Math.abs(get(field) - value) <= epsilon;
        }

        float get(StyleField field) {
            switch (field) {
                case ALPHA: return alpha;
                case SCALE_X: return scaleX;
                case SCALE_Y: return scaleY;
                case TRANSLATION_Y: return translationY;
                case BLUR: return blurPx;
            }
            return 0f;
        }

        void set(StyleField field, float value) {
            switch (field) {
                case ALPHA: alpha = value; break;
                case SCALE_X: scaleX = value; break;
                case SCALE_Y: scaleY = value; break;
                case TRANSLATION_Y: translationY = value; break;
                case BLUR: blurPx = value; break;
            }
            pendingFields |= bit(field);
        }

        void commitPending() {
            initializedFields |= pendingFields;
            pendingFields = 0;
            queued = false;
        }

        void dropPending() {
            initializedFields &= ~pendingFields;
            pendingFields = 0;
            queued = false;
        }

        private static int bit(StyleField field) {
            switch (field) {
                case ALPHA: return ALPHA_BIT;
                case SCALE_X: return SCALE_X_BIT;
                case SCALE_Y: return SCALE_Y_BIT;
                case TRANSLATION_Y: return TRANSLATION_Y_BIT;
                case BLUR: return BLUR_BIT;
            }
            return 0;
        }
    }
}
