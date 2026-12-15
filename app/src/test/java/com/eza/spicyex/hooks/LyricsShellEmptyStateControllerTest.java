package com.eza.spicyex.hooks;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LyricsShellEmptyStateControllerTest {
    @Test
    public void loadingStartsAtViewportMiddleAcrossOrientations() {
        assertEquals(56, LyricsShellEmptyStateController.loadingTopMargin(1200, 544));
        assertEquals(56, LyricsShellEmptyStateController.loadingTopMargin(600, 244));
    }

    @Test
    public void loadingRespectsPaddingPastViewportMiddle() {
        assertEquals(0, LyricsShellEmptyStateController.loadingTopMargin(600, 340));
    }

    @Test
    public void loadingStartsAtTheFocusPosition() {
        // A raised focus point (30%) starts the placeholder there, not at the middle.
        assertEquals(160, LyricsShellEmptyStateController.loadingTopMargin(1200, 200, 0.3f));
        assertEquals(0, LyricsShellEmptyStateController.loadingTopMargin(1200, 400, 0.3f));
    }

    @Test
    public void loadingWaitsForARealViewport() {
        assertEquals(0, LyricsShellEmptyStateController.loadingTopMargin(0, 100));
    }

    @Test
    public void loadingStageFormatsSourceNameAndSkipsBlank() {
        assertEquals("Checking Apple Music…",
                LyricsShellEmptyStateController.formatLoadingStage(null, "Apple Music"));
        assertEquals("", LyricsShellEmptyStateController.formatLoadingStage(null, "   "));
        assertEquals("", LyricsShellEmptyStateController.formatLoadingStage(null, null));
    }
}
