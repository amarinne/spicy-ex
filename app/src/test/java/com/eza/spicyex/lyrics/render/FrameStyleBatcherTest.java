package com.eza.spicyex.lyrics.render;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** Regressions for FrameStyleBatcher dropping initial writes on unattached views. */
public class FrameStyleBatcherTest {

    private static final class FakeTarget {
        boolean attached;
        float alpha = 1f;
        float scaleX = 1f;
        float scaleY = 1f;
        float translationY = 0f;
        float blurPx = 0f;
        int alphaWrites;
        int scaleWrites;
        int translationWrites;
        int blurWrites;
    }

    private static final FrameStyleBatcher.StyleBridge BRIDGE = new FrameStyleBatcher.StyleBridge() {
        @Override public boolean isAttached(Object target) {
            return ((FakeTarget) target).attached;
        }
        @Override public void setAlpha(Object target, float alpha) {
            FakeTarget t = (FakeTarget) target;
            t.alpha = alpha;
            t.alphaWrites++;
        }
        @Override public void setScaleX(Object target, float scaleX) {
            FakeTarget t = (FakeTarget) target;
            t.scaleX = scaleX;
            t.scaleWrites++;
        }
        @Override public void setScaleY(Object target, float scaleY) {
            FakeTarget t = (FakeTarget) target;
            t.scaleY = scaleY;
        }
        @Override public void setTranslationY(Object target, float translationY) {
            FakeTarget t = (FakeTarget) target;
            t.translationY = translationY;
            t.translationWrites++;
        }
        @Override public void applyBlur(Object target, float blurPx) {
            FakeTarget t = (FakeTarget) target;
            t.blurPx = blurPx;
            t.blurWrites++;
        }
    };

    @Test
    public void unattachedFlushDoesNotCacheDroppedInitialStyleWrites() {
        FrameStyleBatcher batcher = new FrameStyleBatcher(1f, BRIDGE);
        FakeTarget target = new FakeTarget();
        target.attached = false;

        batcher.applyAlphaTargetIfChanged(target, 0.42f);
        batcher.applyScaleTargetIfChanged(target, 0.92f, 0.92f);
        batcher.applyTranslationYTargetIfChanged(target, 18f);
        batcher.queueBlurTargetIfChanged(target, 3.5f, 0.25f);
        batcher.flush();

        assertEquals(0, target.alphaWrites);
        assertEquals(1f, target.alpha, 0f);

        target.attached = true;
        batcher.applyAlphaTargetIfChanged(target, 0.42f);
        batcher.applyScaleTargetIfChanged(target, 0.92f, 0.92f);
        batcher.applyTranslationYTargetIfChanged(target, 18f);
        batcher.queueBlurTargetIfChanged(target, 3.5f, 0.25f);
        batcher.flush();

        assertEquals(1, target.alphaWrites);
        assertEquals(0.42f, target.alpha, 0.0001f);
        assertEquals(0.92f, target.scaleX, 0.0001f);
        assertEquals(0.92f, target.scaleY, 0.0001f);
        assertEquals(18f, target.translationY, 0.0001f);
        assertEquals(3.5f, target.blurPx, 0.0001f);

        // Subsequent identical values on an attached view remain deduplicated.
        batcher.applyAlphaTargetIfChanged(target, 0.42f);
        batcher.flush();
        assertEquals(1, target.alphaWrites);
    }

    @Test
    public void clearPendingWritesDoesNotPoisonInitializedCache() {
        FrameStyleBatcher batcher = new FrameStyleBatcher(1f, BRIDGE);
        FakeTarget target = new FakeTarget();
        target.attached = true;

        batcher.applyAlphaTargetIfChanged(target, 0.42f);
        batcher.clearPendingWrites();

        batcher.applyAlphaTargetIfChanged(target, 0.42f);
        batcher.flush();
        assertEquals(1, target.alphaWrites);
        assertEquals(0.42f, target.alpha, 0.0001f);
    }
}
