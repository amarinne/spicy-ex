package com.eza.spicyex.ambient;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AmbientCrossfadeTest {
    @Test
    public void crossfadeEasesFromOneToZeroAndClearsActive() {
        AmbientCrossfade fade = new AmbientCrossfade();
        assertFalse(fade.active());
        assertTrue(fade.begin(1_000_000L, 600L));
        assertTrue(fade.active());
        assertEquals(1f, fade.outgoingAlpha(1_000_000L), 0.0001f);
        assertEquals(0.5f, fade.outgoingAlpha(1_000_000L + 300_000_000L), 0.0001f);
        assertEquals(0f, fade.outgoingAlpha(1_000_000L + 600_000_000L), 0.0001f);
        assertFalse(fade.active());
    }

    @Test
    public void zeroDurationCrossfadeSettlesImmediately() {
        AmbientCrossfade fade = new AmbientCrossfade();
        assertFalse(fade.begin(100L, 0L));
        assertFalse(fade.active());
        assertEquals(0f, fade.outgoingAlpha(100L), 0.0001f);
    }

    @Test
    public void adaptiveSpeedToggleAppliesOrNeutralizesProfileSpeed() {
        assertEquals(MeshGradientMotionProfile.NEUTRAL_SPEED,
                AmbientArtworkBackgroundView.effectiveMotionSpeed(false, 1.25f), 0.0001f);
        assertEquals(1.20f,
                AmbientArtworkBackgroundView.effectiveMotionSpeed(true, 1.20f), 0.0001f);
        assertEquals(MeshGradientMotionProfile.MIN_SPEED,
                AmbientArtworkBackgroundView.effectiveMotionSpeed(true, 0.2f), 0.0001f);
        assertEquals(MeshGradientMotionProfile.MAX_SPEED,
                AmbientArtworkBackgroundView.effectiveMotionSpeed(true, 3.0f), 0.0001f);
    }
}
