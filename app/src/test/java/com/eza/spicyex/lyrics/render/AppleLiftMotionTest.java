package com.eza.spicyex.lyrics.render;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.eza.spicyex.settings.values.WordBounceStyle;

import org.junit.Test;

public class AppleLiftMotionTest {
    private static final float EPS = 0.0001f;

    @Test
    public void appleLiftSplineRisesAndHolds() {
        assertEquals(0f, LyricAnimations.appleLiftYOffsetSpline(0f), EPS);
        assertEquals(-LyricAnimations.APPLE_LIFT_EM, LyricAnimations.appleLiftYOffsetSpline(1f), EPS);
        float mid = LyricAnimations.appleLiftYOffsetSpline(0.5f);
        assertTrue(mid < 0f && mid > -LyricAnimations.APPLE_LIFT_EM);
    }

    @Test
    public void wordMotionYPicksSplineByFlag() {
        // Apple lift holds -APPLE_LIFT_EM once sung; the shared lift arc returns to 0.
        assertEquals(-LyricAnimations.APPLE_LIFT_EM,
                LyricsAnimationApplier.wordMotionY(true, false, true, 0.9f, true), EPS);
        assertEquals(0f,
                LyricsAnimationApplier.wordMotionY(true, false, true, 0.9f, false), EPS);
        // Inactive and unsung words never move under either curve.
        assertEquals(0f,
                LyricsAnimationApplier.wordMotionY(true, false, false, 0.5f, true), EPS);
        // Without the flag the legacy 4-arg path is unchanged.
        assertEquals(LyricAnimations.liftYOffsetSpline(0.5f),
                LyricsAnimationApplier.wordMotionY(true, true, false, 0.5f), EPS);
    }

    @Test
    public void appleGlowFalloffsBracketShared() {
        // Wider wash and tighter anchor than the shared falloff at distance 2.
        assertTrue(LyricAnimations.appleLetterGlowFalloff(2f)
                > LyricAnimations.letterGlowFalloff(2f));
        assertTrue(LyricAnimations.appleActiveLetterGlowFalloff(2f)
                > LyricAnimations.appleLetterGlowFalloff(2f));
    }

    @Test
    public void sharedAppleLiftStyleSelectsMotionWithoutAppleStyle() {
        assertTrue(LyricsRenderConfig.appleLiftMotion(WordBounceStyle.APPLE_LIFT, false, false));
        assertTrue(LyricsRenderConfig.appleLiftMotion(WordBounceStyle.APPLE_LIFT, true, false));
    }

    @Test
    public void appleToggleStillGatesOnAppleStyle() {
        assertTrue(LyricsRenderConfig.appleLiftMotion(WordBounceStyle.WORD_LIFT, true, true));
        assertFalse(LyricsRenderConfig.appleLiftMotion(WordBounceStyle.WORD_LIFT, false, true));
        assertFalse(LyricsRenderConfig.appleLiftMotion(WordBounceStyle.PHRASE_ZOOM, false, false));
    }
}
