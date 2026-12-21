package com.eza.spicyex.lyrics.render;

import com.eza.spicyex.lyrics.AppliedLine;
import org.junit.Test;
import static org.junit.Assert.*;

public class LyricsInkRenderTest {
    @Test public void animatedTextGradientRespectsAutoInkAcrossAllAnimationStyles() {
        // Phone surfaces (ink == null): Apple uses currentTextColor, other styles stay white.
        assertEquals(0xFFFFFFFF, SpicyAnimatedTextView.resolveGradientBaseColor(0xFF1C1B1F, null, false));
        assertEquals(0xFF1C1B1F, SpicyAnimatedTextView.resolveGradientBaseColor(0xFF1C1B1F, null, true));
        assertEquals(0.35f, SpicyAnimatedTextView.resolveUnsungAlpha(false, null), 0.001f);
        assertEquals(SoftLyricSweep.UNSUNG_ALPHA, SpicyAnimatedTextView.resolveUnsungAlpha(true, null), 0.001f);

        // Android Auto surfaces (ink != null): ALL animation styles respect theme ink.
        assertEquals(0xFF1C1B1F, SpicyAnimatedTextView.resolveGradientBaseColor(0xFF1C1B1F, LyricsInk.LIGHT, false));
        assertEquals(0xFF1C1B1F, SpicyAnimatedTextView.resolveGradientBaseColor(0xFF1C1B1F, LyricsInk.LIGHT, true));
        assertEquals(0xFFFFFFFF, SpicyAnimatedTextView.resolveGradientBaseColor(0xFFFFFFFF, LyricsInk.DARK, false));
        assertEquals(0.50f, SpicyAnimatedTextView.resolveUnsungAlpha(false, LyricsInk.LIGHT), 0.001f);
        assertEquals(0.35f, SpicyAnimatedTextView.resolveUnsungAlpha(false, LyricsInk.DARK), 0.001f);
        assertTrue(SpicyAnimatedTextView.resolveUnsungAlpha(true, LyricsInk.LIGHT) >= 0.50f);
    }

    @Test public void rowFactoryMainInkHandlesNormalAndBackgroundVocalLines() {
        AppliedLine main = new AppliedLine();
        AppliedLine bg = new AppliedLine();
        bg.bgLine = true;

        assertEquals(0xFFFFFFFF, LyricsRowViewFactory.mainInkColor(main, null));
        assertEquals(0xFFAAAAAA, LyricsRowViewFactory.mainInkColor(bg, null));
        assertEquals(LyricsInk.DARK_PRIMARY, LyricsRowViewFactory.mainInkColor(main, LyricsInk.DARK));
        assertEquals(LyricsInk.DARK_BACKGROUND_VOCAL, LyricsRowViewFactory.mainInkColor(bg, LyricsInk.DARK));
        assertEquals(LyricsInk.LIGHT_PRIMARY, LyricsRowViewFactory.mainInkColor(main, LyricsInk.LIGHT));
        assertEquals(LyricsInk.LIGHT_BACKGROUND_VOCAL, LyricsRowViewFactory.mainInkColor(bg, LyricsInk.LIGHT));
    }
}
