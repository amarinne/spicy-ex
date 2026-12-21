package com.eza.spicyex.lyrics.render;

import android.graphics.Bitmap;
import android.view.View;

import com.eza.spicyex.ambient.AmbientBackgroundLayer;
import com.eza.spicyex.ambient.AmbientShaderEffect;

import org.junit.Test;

import static org.junit.Assert.assertNull;

/** Verifies snapshotLayer handles null, non-view, and pre-API-33 layers without TOCTOU NPE. */
public class LyricsAmbientSnapshotTest {

    @Test
    public void snapshotLayerReturnsNullWhenLayerIsNullOrUnsupported() {
        assertNull(LyricsAmbientController.snapshotLayer(null, 35, 100, 100));
        AmbientBackgroundLayer fake = new AmbientBackgroundLayer() {
            @Override public boolean setEffect(AmbientShaderEffect effect) { return false; }
            @Override public void updateImage(Bitmap art) {}
            @Override public void release() {}
            @Override public void pauseRendering() {}
            @Override public void resumeRendering() {}
            @Override public View asView() { return null; }
        };
        assertNull(LyricsAmbientController.snapshotLayer(fake, 35, 100, 100));
        assertNull(LyricsAmbientController.snapshotLayer(fake, 32, 100, 100));
    }
}
