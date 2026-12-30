package com.eza.spicyex.lyrics.render;

import android.view.View;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Regressions for interrupted row-host exits and LoadingShimmerBarView animation gating. */
public class LiveLyricCardExitAndShimmerTest {

    @Test
    public void cancellingOrDetachingMidExitRemovesExitingHostOnce() {
        List<String> removed = new ArrayList<>();
        LiveLyricCardView.ExitingHostTracker<String> tracker =
                new LiveLyricCardView.ExitingHostTracker<>(removed::add);

        tracker.track("shimmerHost");
        assertEquals(1, tracker.size());

        // Simulates onAnimationCancel followed by onAnimationEnd on the same exiting host.
        tracker.complete("shimmerHost");
        tracker.complete("shimmerHost");
        assertEquals(0, tracker.size());
        assertEquals(List.of("shimmerHost"), removed);

        // Simulates detach while multiple exiting hosts are still animating out.
        tracker.track("hostA");
        tracker.track("hostB");
        tracker.clearAll();
        assertEquals(0, tracker.size());
        assertEquals(List.of("shimmerHost", "hostA", "hostB"), removed);
    }

    @Test
    public void loadingShimmerOnlyAnimatesWhenAttachedVisibleShownAndMotionEnabled() {
        assertTrue(LiveLyricCardView.LoadingShimmerBarView.shouldAnimateShimmer(
                true, View.VISIBLE, true, true));
        assertFalse(LiveLyricCardView.LoadingShimmerBarView.shouldAnimateShimmer(
                false, View.VISIBLE, true, true));
        assertFalse(LiveLyricCardView.LoadingShimmerBarView.shouldAnimateShimmer(
                true, View.GONE, true, true));
        assertFalse(LiveLyricCardView.LoadingShimmerBarView.shouldAnimateShimmer(
                true, View.INVISIBLE, true, true));
        assertFalse(LiveLyricCardView.LoadingShimmerBarView.shouldAnimateShimmer(
                true, View.VISIBLE, false, true));
        assertFalse(LiveLyricCardView.LoadingShimmerBarView.shouldAnimateShimmer(
                true, View.VISIBLE, true, false));
    }

    @Test
    public void frozenInteractionGateBlocksChildCreditLinkTouchesUntilUnfrozen() {
        final boolean[] clickable = {true};
        final int[] focusability = {android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS};
        final int[] a11y = {View.IMPORTANT_FOR_ACCESSIBILITY_AUTO};
        final int[] cancelledPending = {0};
        final int[] creditChildHits = {0};

        LiveLyricCardView.FrozenInteractionGate gate = new LiveLyricCardView.FrozenInteractionGate(
                new LiveLyricCardView.FrozenInteractionGate.Host() {
                    @Override public void setClickable(boolean c) { clickable[0] = c; }
                    @Override public void setDescendantFocusability(int f) { focusability[0] = f; }
                    @Override public void setImportantForAccessibility(int m) { a11y[0] = m; }
                    @Override public void cancelPendingInputEvents() { cancelledPending[0]++; }
                });
        LiveLyricCardView.FrozenInteractionGate.TouchDispatcher creditLinkChild = () -> {
            creditChildHits[0]++;
            return true;
        };

        // Active 1-line outro: taps reach SpicyOrgAttributionView URLSpan links normally.
        assertFalse(gate.isFrozen());
        assertTrue(gate.dispatchTouch(creditLinkChild));
        assertEquals(1, creditChildHits[0]);

        // Freeze for Theater (keeps View.VISIBLE at alpha=0): blocks child link touch without
        // consuming the underlying gesture, blocks descendant focus/a11y, and cancels pending input.
        gate.setFrozen(true);
        assertTrue(gate.isFrozen());
        assertFalse(clickable[0]);
        assertEquals(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS, focusability[0]);
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, a11y[0]);
        assertEquals(1, cancelledPending[0]);
        assertFalse(gate.dispatchTouch(creditLinkChild));
        assertEquals(1, creditChildHits[0]);

        // Unfreeze back to 1-line mode: credit child receives touches and focus again.
        gate.setFrozen(false);
        assertFalse(gate.isFrozen());
        assertTrue(clickable[0]);
        assertEquals(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS, focusability[0]);
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, a11y[0]);
        assertTrue(gate.dispatchTouch(creditLinkChild));
        assertEquals(2, creditChildHits[0]);
    }
}
