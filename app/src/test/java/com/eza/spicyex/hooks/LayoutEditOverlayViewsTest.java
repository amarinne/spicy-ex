package com.eza.spicyex.hooks;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Pins focus-line bracket framing ({@link LayoutEditOverlayViews.FocusLineView}) and track-text
 * capture outline outset/probe alignment ({@link LyricsLayoutEditController}).
 */
public class LayoutEditOverlayViewsTest {

    @Test
    public void focusLineFallsBackToDefaultInsetWhenNoRowsAreMounted() {
        float[] span = LayoutEditOverlayViews.FocusLineView.resolveBracketSpan(
                1080, 12f, 60f, 24f, null);
        assertArrayEquals(new float[]{60f, 1020f}, span, 0.001f);

        float[] emptySpan = LayoutEditOverlayViews.FocusLineView.resolveBracketSpan(
                1080, 12f, 60f, 24f, new float[]{200f, 200f});
        assertArrayEquals(new float[]{60f, 1020f}, emptySpan, 0.001f);
    }

    @Test
    public void focusLineBracketsOutsetOutsidePortraitLyricText() {
        // Portrait 1080px wide, rows padded 20dp (60px) on both sides -> content [60, 1020].
        // Outset 8dp (24px) frames outside the first glyph instead of overlapping it at x=60.
        float[] span = LayoutEditOverlayViews.FocusLineView.resolveBracketSpan(
                1080, 12f, 60f, 24f, new float[]{60f, 1020f});
        assertEquals(36f, span[0], 0.001f);
        assertEquals(1044f, span[1], 0.001f);
        assertTrue(span[0] < 60f);
        assertTrue(span[1] > 1020f);
    }

    @Test
    public void focusLineBracketsHugLandscapeContentAndClampToMinEdge() {
        // Landscape 1400px wide with right chrome rail reserved: content [24, 1184].
        // Left clamps to dp(4)=12px instead of going to 0; right stops at 1208 instead of 1340.
        float[] span = LayoutEditOverlayViews.FocusLineView.resolveBracketSpan(
                1400, 12f, 60f, 24f, new float[]{24f, 1184f});
        assertEquals(12f, span[0], 0.001f);
        assertEquals(1208f, span[1], 0.001f);
    }

    @Test
    public void focusLineMergesContentSpanAcrossMountedRows() {
        float[] span = null;
        span = LayoutEditOverlayViews.FocusLineView.mergeRowContentSpan(span, 70f, 900f);
        span = LayoutEditOverlayViews.FocusLineView.mergeRowContentSpan(span, 60f, 1020f);
        span = LayoutEditOverlayViews.FocusLineView.mergeRowContentSpan(span, 100f, 100f);
        assertArrayEquals(new float[]{60f, 1020f}, span, 0.001f);
    }

    @Test
    public void trackTextCaptureOutsetsLeftRightBottomOnlyAndKeepsProbeDriftZero() {
        int outset = 18; // 6dp at 3x density
        int[] bounds = LyricsLayoutEditController.outsetCaptureBounds(
                40, 440, 1000, 120, outset, 0, outset, outset);
        assertArrayEquals(new int[]{22, 440, 1036, 138}, bounds);

        // Screen rect of the outset capture: [22, 440, 1058, 578].
        int[] captureScreen = {bounds[0], bounds[1], bounds[0] + bounds[2], bounds[1] + bounds[3]};
        int[] reported = LyricsLayoutEditController.insetCaptureRect(
                captureScreen, outset, 0, outset, outset);
        assertArrayEquals(new int[]{40, 440, 1040, 560}, reported);

        LayoutProbeReport report = new LayoutProbeReport();
        report.rect("track_text", 40, 440, 1040, 560);
        report.rect("capture.track_text", reported);
        assertEquals(Collections.emptyList(), report.violations());

        // Real drift (>2px) is still caught after removing the intentional outset.
        int[] driftedScreen = {captureScreen[0] + 6, captureScreen[1], captureScreen[2] + 6, captureScreen[3]};
        LayoutProbeReport drifted = new LayoutProbeReport();
        drifted.rect("track_text", 40, 440, 1040, 560);
        drifted.rect("capture.track_text", LyricsLayoutEditController.insetCaptureRect(
                driftedScreen, outset, 0, outset, outset));
        assertEquals(Collections.singletonList("R2 capture_drift track_text 6 0"),
                drifted.violations());
    }
}
