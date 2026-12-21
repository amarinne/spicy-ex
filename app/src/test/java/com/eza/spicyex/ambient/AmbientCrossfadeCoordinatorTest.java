package com.eza.spicyex.ambient;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Regressions for same-frame Paper crossfade recapture and immutable snapshot validation. */
public class AmbientCrossfadeCoordinatorTest {

    @Test
    public void imageUpdateFollowedByPaletteUpdateInSameFrameCapturesAndRebuildsOnlyOnce() {
        AmbientArtworkBackgroundView.CrossfadeCoordinator coordinator =
                new AmbientArtworkBackgroundView.CrossfadeCoordinator();
        AmbientCrossfade crossfade = new AmbientCrossfade();

        String shader = "shaderA";
        String outgoingShader = null;
        String outgoingTexture = null;
        int captures = 0;
        int builds = 0;

        // 1. updateOriginalImage(artB)
        if (coordinator.shouldCaptureOutgoing(crossfade.active(), shader == outgoingShader)) {
            captures++;
            outgoingShader = shader;
            outgoingTexture = "artA";
            crossfade.begin(1_000L, 650L);
            coordinator.onCaptured();
        }
        if (coordinator.shouldRebuildShader(crossfade.active(), shader == outgoingShader)) {
            builds++;
            shader = "shaderB_paletteA";
        }

        // 2. Immediate same-frame setMeshPaletteAndMotion(paletteB) before any draw
        if (coordinator.shouldCaptureOutgoing(crossfade.active(), shader == outgoingShader)) {
            captures++;
            outgoingShader = shader;
            outgoingTexture = "artB";
            crossfade.begin(2_000L, 650L);
            coordinator.onCaptured();
        }
        if (coordinator.shouldRebuildShader(crossfade.active(), shader == outgoingShader)) {
            builds++;
            shader = "shaderB_paletteB";
        }

        assertEquals("outgoing snapshot must be captured once", 1, captures);
        assertEquals("incoming shader must be compiled once", 1, builds);
        assertEquals("artA", outgoingTexture);
        assertEquals("shaderA", outgoingShader);
    }

    @Test
    public void subsequentTrackChangeAfterCrossfadeFrameDrawsRecapturesOutgoing() {
        AmbientArtworkBackgroundView.CrossfadeCoordinator coordinator =
                new AmbientArtworkBackgroundView.CrossfadeCoordinator();
        AmbientCrossfade crossfade = new AmbientCrossfade();

        String shader = "shaderA";
        String outgoingShader = "shaderA";
        crossfade.begin(1_000L, 650L);
        coordinator.onCaptured();
        shader = "shaderB";

        assertFalse(coordinator.shouldCaptureOutgoing(crossfade.active(), shader == outgoingShader));

        // Once a frame of the crossfade has drawn, a new track change may crossfade from shaderB.
        coordinator.onCrossfadeFrameDrawn();
        assertTrue(coordinator.shouldCaptureOutgoing(crossfade.active(), shader == outgoingShader));
    }

    @Test
    public void snapshotStateRejectsTornPaperEffectWithoutSpecAndComputesPixelRatio() {
        AmbientArtworkBackgroundView.SnapshotState torn =
                new AmbientArtworkBackgroundView.SnapshotState(
                        AmbientShaderEffect.WATER, null, null,
                        new int[]{0xff000000, 0xffffffff}, 1.0, 1f, true, 0.35f, 1080, 3f, null);
        assertFalse(torn.canRender());
        assertEquals(3f * 540 / 1080f, torn.pixelRatio(540), 0.001f);

        PaperShaderCatalog.Spec nonImageSpec = PaperShaderCatalog.get(AmbientShaderEffect.SPIRAL.argument());
        AmbientArtworkBackgroundView.SnapshotState ready =
                new AmbientArtworkBackgroundView.SnapshotState(
                        AmbientShaderEffect.SPIRAL, nonImageSpec, null,
                        new int[]{0xff000000, 0xffffffff}, 1.0, 1f, true, 0.35f, 0, 3f, null);
        assertTrue(ready.canRender());
        assertEquals(3f * 0.35f, ready.pixelRatio(540), 0.001f);
    }
}
