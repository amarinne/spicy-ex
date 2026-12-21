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
}
