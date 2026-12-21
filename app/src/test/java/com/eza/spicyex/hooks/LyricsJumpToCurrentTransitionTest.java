package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

/** Regression tests for Bug #6: per-frame update(true) must not snap alpha during entrance fade-in. */
public class LyricsJumpToCurrentTransitionTest {
    private static final class FakeTarget implements LyricsJumpToCurrentController.ShowTarget {
        boolean visible;
        float alpha;
        int snapAlphaCalls;
        int enterCalls;
        int resumeCalls;
        int hideAnimCalls;
        final AtomicReference<Runnable> pendingShowFinish = new AtomicReference<>();

        @Override public boolean isVisible() { return visible; }
        @Override public float alpha() { return alpha; }
        @Override public void snapAlpha(float value) {
            snapAlphaCalls++;
            alpha = value;
        }
        @Override public void prepareShow() {}
        @Override public void snapShown() {
            visible = true;
            alpha = 0.92f;
        }
        @Override public void animateEnter(Runnable onFinished) {
            enterCalls++;
            visible = true;
            alpha = 0f;
            pendingShowFinish.set(onFinished);
        }
        @Override public void animateResume(Runnable onFinished) {
            resumeCalls++;
            pendingShowFinish.set(onFinished);
        }
        @Override public void prepareHide() {}
        @Override public void cancelAnimation() {}
        @Override public void snapHidden() {
            visible = false;
            alpha = 0f;
        }
        @Override public void animateHide(java.util.function.BooleanSupplier isStillHidden) {
            hideAnimCalls++;
        }
    }

    @Test
    public void perFrameUpdateTrueDoesNotSnapAlphaDuringEntranceFadeIn() {
        LyricsJumpToCurrentController.ShowTransitionState state =
                new LyricsJumpToCurrentController.ShowTransitionState();
        FakeTarget target = new FakeTarget();

        // Frame 1: hidden -> shown starts 300ms fade-in from alpha 0.
        state.apply(true, true, target);
        assertEquals(1, target.enterCalls);
        assertTrue(state.isShowAnimating());
        assertEquals(0f, target.alpha, 0.0001f);

        // Frame 2..4: mid-flight interpolated alpha is < 0.9f; update(true) must not snap to 0.92f.
        target.alpha = 0.2f;
        state.apply(true, true, target);
        assertEquals(0.2f, target.alpha, 0.0001f);
        assertEquals(0, target.snapAlphaCalls);

        target.alpha = 0.55f;
        state.apply(true, true, target);
        assertEquals(0.55f, target.alpha, 0.0001f);
        assertEquals(0, target.snapAlphaCalls);

        // Once the entrance finishes, recovery snapping still repairs any stuck low alpha.
        target.pendingShowFinish.get().run();
        assertFalse(state.isShowAnimating());
        target.alpha = 0.4f;
        state.apply(true, true, target);
        assertEquals(0.92f, target.alpha, 0.0001f);
        assertEquals(1, target.snapAlphaCalls);
    }

    @Test
    public void staleEnterFinishCannotClearResumedShowAnimation() {
        LyricsJumpToCurrentController.ShowTransitionState state =
                new LyricsJumpToCurrentController.ShowTransitionState();
        FakeTarget target = new FakeTarget();

        state.apply(true, true, target);
        Runnable staleEnterFinish = target.pendingShowFinish.get();

        // Hide while visible, then re-show before fade-out finishes (animateResume path).
        state.apply(false, true, target);
        assertFalse(state.isShowAnimating());
        target.alpha = 0.3f;
        state.apply(true, true, target);
        assertEquals(1, target.resumeCalls);
        assertTrue(state.isShowAnimating());

        // Firing the stale enter callback must not cancel protection on the active resume animation.
        staleEnterFinish.run();
        assertTrue(state.isShowAnimating());
        state.apply(true, true, target);
        assertEquals(0.3f, target.alpha, 0.0001f);
        assertEquals(0, target.snapAlphaCalls);

        // Current resume callback clears showAnimating.
        target.pendingShowFinish.get().run();
        assertFalse(state.isShowAnimating());
    }

    @Test
    public void animationsDisabledSnapsImmediatelyWithoutShowAnimating() {
        LyricsJumpToCurrentController.ShowTransitionState state =
                new LyricsJumpToCurrentController.ShowTransitionState();
        FakeTarget target = new FakeTarget();

        state.apply(true, false, target);
        assertTrue(target.visible);
        assertEquals(0.92f, target.alpha, 0.0001f);
        assertFalse(state.isShowAnimating());
        assertEquals(0, target.enterCalls);
    }
}
