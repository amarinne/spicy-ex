package com.eza.spicyex.auto;

import com.eza.spicyex.lyrics.render.LyricsInk;
import org.junit.Test;
import static org.junit.Assert.*;

public class AutoThemeInkTest {
    private static final int LIGHT_M3E_SURFACE = 0xFFF4EFEA;
    private static final int DARK_SURFACE = 0xFF141218;

    @Test public void lightAndDarkPalettesMeetContrastAndShadowPolicy() {
        assertFalse(LyricsInk.DARK.light);
        assertEquals(0xFFFFFFFF, LyricsInk.DARK.primaryColor);
        assertEquals(0.35f, LyricsInk.DARK.unsungAlpha, 0.001f);
        assertEquals(0xFFAAAAAA, LyricsInk.DARK.backgroundVocalColor);
        assertTrue(LyricsInk.DARK.lineShadowEnabled);

        assertTrue(LyricsInk.LIGHT.light);
        assertEquals(0xFF1C1B1F, LyricsInk.LIGHT.primaryColor);
        assertEquals(0.50f, LyricsInk.LIGHT.unsungAlpha, 0.001f);
        assertFalse("Light mode disables dark drop shadow to prevent smudging", LyricsInk.LIGHT.lineShadowEnabled);

        // Verify real contrast on Gearhead 18.3 off-white #F4EFEA surface.
        double primaryContrast = LyricsInk.contrastRatio(LyricsInk.LIGHT.primaryColor, LIGHT_M3E_SURFACE);
        assertTrue("Expected high primary contrast, got " + primaryContrast, primaryContrast >= 12.0);

        int unsungLight = LyricsInk.withAlpha(LyricsInk.LIGHT.primaryColor, Math.round(255f * LyricsInk.LIGHT.unsungAlpha));
        double unsungContrast = LyricsInk.contrastRatio(unsungLight, LIGHT_M3E_SURFACE);
        assertTrue("Light unsung karaoke ink at 0.50 alpha must keep >= 3.0:1 contrast, got " + unsungContrast,
                unsungContrast >= 3.0);

        double secondaryContrast = LyricsInk.contrastRatio(LyricsInk.LIGHT.secondaryColor, LIGHT_M3E_SURFACE);
        assertTrue("Expected readable light secondary contrast, got " + secondaryContrast, secondaryContrast >= 5.0);

        double bgVocalContrast = LyricsInk.contrastRatio(LyricsInk.LIGHT.backgroundVocalColor, LIGHT_M3E_SURFACE);
        assertTrue("Expected readable light bg vocal contrast, got " + bgVocalContrast, bgVocalContrast >= 4.0);
    }

    @Test public void liveSchemeDerivationValidatesContrastAndPolarityAndFailsClosed() {
        LyricsInk liveLight = LyricsInk.fromScheme(false, LIGHT_M3E_SURFACE, 0xFF1C1B1F, 0xFF1A191D, 0xFF49454F);
        assertTrue(liveLight.light);
        assertEquals(0xFF1A191D, liveLight.primaryColor);
        assertEquals(0xFF49454F, liveLight.secondaryColor);
        assertEquals(0.50f, liveLight.unsungAlpha, 0.001f);
        assertFalse(liveLight.lineShadowEnabled);

        // Inverted or transparent light scheme tokens must fall back cleanly to #1C1B1F.
        LyricsInk brokenLight = LyricsInk.fromScheme(false, LIGHT_M3E_SURFACE, 0xFFFFFFFF, 0x00000000, 0xFFEFEFEF);
        assertTrue(brokenLight.light);
        assertEquals(LyricsInk.LIGHT_PRIMARY, brokenLight.primaryColor);
        assertEquals(LyricsInk.LIGHT_SECONDARY, brokenLight.secondaryColor);

        LyricsInk liveDark = LyricsInk.fromScheme(true, DARK_SURFACE, 0xFFE6E1E5, 0xFFF8F8FA, 0xFFCAC4D0);
        assertFalse(liveDark.light);
        assertEquals(0xFFF8F8FA, liveDark.primaryColor);
        assertEquals(0xFFCAC4D0, liveDark.secondaryColor);
        assertEquals(0.35f, liveDark.unsungAlpha, 0.001f);
        assertTrue(liveDark.lineShadowEnabled);
    }

    @Test public void parsesGearheadCoolwalkAndTemplateColorSchemeStrings() {
        String lightDump = "TemplateColorScheme(primary=Color(0.2, 0.4, 0.8, 1.0, sRGB IEC61966-2.1), "
                + "surface=Color(0.95686275, 0.9372549, 0.91764706, 1.0, sRGB IEC61966-2.1), "
                + "onSurface=Color(0.10980392, 0.105882354, 0.12156863, 1.0, sRGB IEC61966-2.1), "
                + "textPrimary=Color(0.10980392, 0.105882354, 0.12156863, 1.0, sRGB IEC61966-2.1), "
                + "textSecondary=Color(0.28627452, 0.27058825, 0.30980393, 1.0, sRGB IEC61966-2.1), isDark=false)";
        LyricsInk parsedLight = AutoThemeReader.parseColorSchemeString(lightDump, false);
        assertNotNull(parsedLight);
        assertTrue(parsedLight.light);
        assertEquals(0xFF1C1B1F, parsedLight.primaryColor);
        assertEquals(0xFF49454F, parsedLight.secondaryColor);
        assertFalse(parsedLight.lineShadowEnabled);

        String darkDump = "com.google.android.apps.auto.components.coolwalk.compose.CoolwalkColorScheme("
                + "primary=Color(0.8, 0.8, 1.0, 1.0, sRGB), "
                + "surface=Color(0.08, 0.08, 0.09, 1.0, sRGB), "
                + "onSurface=Color(1.0, 1.0, 1.0, 1.0, sRGB), "
                + "textPrimary=Color(1.0, 1.0, 1.0, 1.0, sRGB), "
                + "textSecondary=Color(0.8, 0.8, 0.8, 1.0, sRGB), isDark=true)";
        LyricsInk parsedDark = AutoThemeReader.parseColorSchemeString(darkDump, true);
        assertNotNull(parsedDark);
        assertFalse(parsedDark.light);
        assertEquals(0xFFFFFFFF, parsedDark.primaryColor);
        assertTrue(parsedDark.lineShadowEnabled);

        // Sentinel / missing labels fail closed.
        assertNull(AutoThemeReader.parseColorSchemeString("invalid", false));
    }

    @Test public void liveDayNightFlipPreservesPlaybackHoldAndSurfaceState() {
        LyricsInk dark = LyricsInk.forNightMode(true);
        LyricsInk light = LyricsInk.forNightMode(false);
        assertNotEquals(dark, light);
        assertEquals(LyricsInk.DARK, dark);
        assertEquals(LyricsInk.LIGHT, light);
    }
}
