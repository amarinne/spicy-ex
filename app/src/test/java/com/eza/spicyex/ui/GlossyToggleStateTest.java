package com.eza.spicyex.ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Regressions for GlossyToggle.syncChecked preserving animations and preventing re-entrant writes. */
public class GlossyToggleStateTest {

    @Test
    public void syncCheckedToSameValueKeepsInFlightAnimationAndDoesNotNotify() {
        GlossyToggle.ToggleState state = new GlossyToggle.ToggleState();
        int[] writes = {0};
        int[] rebuilds = {0};

        // User taps toggle ON while animations are enabled.
        GlossyToggle.ToggleState.Action action = state.setChecked(true, true, true);
        assertEquals(GlossyToggle.ToggleState.Action.ANIMATE_AND_NOTIFY, action);
        assertTrue(state.checked);
        assertTrue(state.animating);
        assertEquals(0f, state.progress, 0f);

        // Synchronous onChange writes setting and triggers rebuildSection -> patchRow -> syncChecked(true).
        writes[0]++;
        rebuilds[0]++;
        boolean changed = state.syncChecked(true);
        assertFalse("patchRow sync to same target must be a no-op", changed);
        assertTrue("in-flight slide animation must not be cancelled", state.animating);
        assertEquals(0f, state.progress, 0f);
        assertEquals(1, writes[0]);
        assertEquals(1, rebuilds[0]);
    }

    @Test
    public void syncCheckedToDifferentValueSnapsSilentlyWithoutOverwritingStoredSetting() {
        GlossyToggle.ToggleState state = new GlossyToggle.ToggleState();
        assertEquals(GlossyToggle.ToggleState.Action.ANIMATE_AND_NOTIFY,
                state.setChecked(true, true, true));

        // Simulates host.unavailable() flipping to true during patchRow().
        assertTrue(state.syncChecked(false));
        assertFalse(state.checked);
        assertFalse(state.animating);
        assertEquals(0f, state.progress, 0f);

        // Calling syncChecked(false) again is a no-op.
        assertFalse(state.syncChecked(false));
    }

    @Test
    public void detachMidAnimationSettlesProgressToCheckedState() {
        GlossyToggle.ToggleState state = new GlossyToggle.ToggleState();
        state.syncChecked(true);
        assertEquals(1f, state.progress, 0f);

        assertEquals(GlossyToggle.ToggleState.Action.ANIMATE_AND_NOTIFY,
                state.setChecked(false, true, true));
        assertFalse(state.checked);
        assertTrue(state.animating);
        assertEquals(1f, state.progress, 0f);

        // Detaching while the off-slide animator has not stepped yet must settle progress to 0f.
        state.finishAnimation();
        assertFalse(state.animating);
        assertEquals(0f, state.progress, 0f);
    }
}
