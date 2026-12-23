package com.eza.spicyex.auto;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class AutoResolverCompatibilityTest {
    private static final List<String> PRE_18_1_SLOT = Arrays.asList(
            "afwj", "afwj", "afwj", "atb", "long", "float",
            "boolean", "boolean", "boolean", "boolean",
            "com.google.android.apps.auto.components.graphics.icon.GhIcon", "nre", "cjb",
            "float", "boolean", "boolean", "cit", "bxk", "int", "int", "int");

    private static final List<String> GEARHEAD_18_1_SLOT = Arrays.asList(
            "afwj", "afwj", "afwj", "atb", "long", "float",
            "boolean", "boolean", "boolean", "boolean",
            "com.google.android.apps.auto.components.graphics.icon.GhIcon", "nre", "cjb",
            "float", "boolean", "boolean", "cit", "cio", "bxk", "int", "int", "int");

    private static final List<String> GEARHEAD_18_3_SLOT = Arrays.asList(
            "agsp", "agsp", "agsp", "ayb", "long", "float",
            "boolean", "boolean", "boolean", "boolean",
            "com.google.android.apps.auto.components.graphics.icon.GhIcon", "otz", "crb",
            "float", "boolean", "boolean", "cqt", "cqo", "boolean", "dyp", "cfh", "int", "int", "int");

    @Test public void mediaContentSlotSignatureMatchesPre181And181And183() {
        assertTrue(AndroidAutoResolver.matchesMediaContentSlotSignature(PRE_18_1_SLOT, "bxk"));
        assertTrue(AndroidAutoResolver.matchesMediaContentSlotSignature(GEARHEAD_18_1_SLOT, "bxk"));
        assertTrue(AndroidAutoResolver.matchesMediaContentSlotSignature(GEARHEAD_18_3_SLOT, "cfh"));
        assertFalse(AndroidAutoResolver.matchesMediaContentSlotSignature(GEARHEAD_18_1_SLOT, "other"));
        assertFalse(AndroidAutoResolver.matchesMediaContentSlotSignature(GEARHEAD_18_3_SLOT, "other"));
        assertFalse(AndroidAutoResolver.matchesMediaContentSlotSignature(GEARHEAD_18_1_SLOT.subList(0, 15), "bxk"));
        List<String> bad183 = Arrays.asList(
                "agsp", "agsp", "agsp", "ayb", "long", "float",
                "boolean", "boolean", "boolean", "boolean",
                "com.google.android.apps.auto.components.graphics.icon.GhIcon", "otz", "crb",
                "float", "boolean", "boolean", "cqt", "cqo", "int", "dyp", "cfh", "int", "int", "int");
        assertFalse(AndroidAutoResolver.matchesMediaContentSlotSignature(bad183, "cfh"));
    }

    @Test public void mediaContentSlotComposerIndexAndHorizontalAlignmentTrackArity() {
        assertEquals(17, AndroidAutoResolver.mediaContentSlotComposerIndex(21));
        assertEquals(18, AndroidAutoResolver.mediaContentSlotComposerIndex(22));
        assertEquals(20, AndroidAutoResolver.mediaContentSlotComposerIndex(24));
        assertFalse(AndroidAutoResolver.mediaContentSlotHasHorizontalAlignment(21));
        assertTrue(AndroidAutoResolver.mediaContentSlotHasHorizontalAlignment(22));
        assertTrue(AndroidAutoResolver.mediaContentSlotHasHorizontalAlignment(24));
        assertEquals(128 | 256, AndroidAutoResolver.mediaTextContainerDefaultMask(null));
        assertEquals(128, AndroidAutoResolver.mediaTextContainerDefaultMask(new Object()));
        assertEquals(128 | 256 | 2048, AndroidAutoResolver.mediaTextContainerDefaultMask(16, null));
        assertEquals(128 | 2048, AndroidAutoResolver.mediaTextContainerDefaultMask(16, new Object()));

        Object textSlot = new Object(), emptySlot = new Object(), interaction = new Object();
        Object fill = new Object(), padding = new Object(), hAlign = new Object();
        Object tAlign = new Object(), composer = new Object();

        Object[] args15 = AndroidAutoResolver.mediaTextContainerArgs(
                15, textSlot, emptySlot, interaction, 320f, fill, padding, hAlign, tAlign, composer);
        assertEquals(15, args15.length);
        assertSame(tAlign, args15[10]);
        assertSame(composer, args15[11]);
        assertEquals(128, args15[14]);

        Object[] args16 = AndroidAutoResolver.mediaTextContainerArgs(
                16, textSlot, emptySlot, interaction, 320f, fill, padding, hAlign, tAlign, composer);
        assertEquals(16, args16.length);
        assertSame(tAlign, args16[10]);
        assertEquals(0f, args16[11]);
        assertSame(composer, args16[12]);
        assertEquals(0, args16[13]);
        assertEquals(0, args16[14]);
        assertEquals(128 | 2048, args16[15]);
    }

    @Test(expected = IllegalArgumentException.class)
    public void unsupportedMediaContentSlotArityFailsFast() {
        AndroidAutoResolver.mediaContentSlotComposerIndex(20);
    }

    @Test(expected = IllegalArgumentException.class)
    public void unsupportedMediaTextContainerArityFailsFast() {
        AndroidAutoResolver.mediaTextContainerDefaultMask(14, new Object());
    }

    @Test public void graphicsLayerSignatureAndArgsSupportPrunedAndFullArities() {
        List<String> full10 = Arrays.asList(
                "cjb", "float", "float", "float", "float", "float", "cny", "boolean", "int", "int");
        List<String> pruned9 = Arrays.asList(
                "cjb", "float", "float", "float", "float", "cny", "boolean", "int", "int");
        List<String> invalid = Arrays.asList(
                "cjb", "float", "float", "float", "cny", "boolean", "int", "int");

        assertTrue(AndroidAutoResolver.matchesGraphicsLayerSignature(full10, "cjb"));
        assertTrue(AndroidAutoResolver.matchesGraphicsLayerSignature(pruned9, "cjb"));
        assertFalse(AndroidAutoResolver.matchesGraphicsLayerSignature(invalid, "cjb"));
        assertFalse(AndroidAutoResolver.matchesGraphicsLayerSignature(pruned9, "other"));

        Object modifier = new Object();
        Object[] args10 = AndroidAutoResolver.graphicsLayerArgs(10, modifier, 0.42f);
        assertEquals(10, args10.length);
        assertSame(modifier, args10[0]);
        assertEquals(0.42f, args10[3]);
        assertNull(args10[6]);
        assertEquals(false, args10[7]);
        assertEquals(0, args10[8]);
        assertEquals(131067, args10[9]);

        Object[] args9 = AndroidAutoResolver.graphicsLayerArgs(9, modifier, 0.42f);
        assertEquals(9, args9.length);
        assertSame(modifier, args9[0]);
        assertEquals(0.42f, args9[3]);
        assertNull(args9[5]);
        assertEquals(false, args9[6]);
        assertEquals(0, args9[7]);
        assertEquals(131067, args9[8]);
    }

    @Test(expected = IllegalArgumentException.class)
    public void unsupportedGraphicsLayerArityFailsFast() {
        AndroidAutoResolver.graphicsLayerArgs(8, new Object(), 1f);
    }

    @Test public void weatherRendererSignatureRejectsNonStaticAndPrimitiveSlots() {
        List<String> valid = Arrays.asList("cjb", "afwe", "bxk", "int");
        assertTrue(AndroidAutoResolver.matchesWeatherRendererSignature(Modifier.PUBLIC | Modifier.STATIC, valid, "void"));
        assertFalse(AndroidAutoResolver.matchesWeatherRendererSignature(Modifier.PUBLIC, valid, "void"));
        assertFalse(AndroidAutoResolver.matchesWeatherRendererSignature(Modifier.STATIC, valid, "java.lang.Object"));
        assertFalse(AndroidAutoResolver.matchesWeatherRendererSignature(Modifier.STATIC,
                Arrays.asList("float", "boolean", "bxk", "int"), "void"));
        assertFalse(AndroidAutoResolver.matchesWeatherRendererSignature(Modifier.STATIC,
                Arrays.asList("cjb", "int", "int", "nyc", "bxk", "int"), "void"));
    }

    @Test public void androidViewCoreAndEmitterSignaturesTrack6To8ParamCore() {
        List<String> core6 = Arrays.asList("afwe", "cjb", "afwe", "afwe", "bxk", "int");
        List<String> core8 = Arrays.asList("afwe", "cjb", "afwe", "afwe", "afwe", "bxk", "int", "int");
        List<String> emitter = Arrays.asList("afwe", "cjb", "afwe", "bxk", "int", "int");

        assertTrue(AndroidAutoResolver.matchesAndroidViewCoreSignature(Modifier.STATIC, core6, "void"));
        assertTrue(AndroidAutoResolver.matchesAndroidViewCoreSignature(Modifier.STATIC, core8, "void"));
        assertFalse(AndroidAutoResolver.matchesAndroidViewCoreSignature(Modifier.STATIC,
                Arrays.asList("java.lang.String", "float", "float", "float", "float", "float",
                        "float", "float", "java.util.List", "afwi", "bxk", "int"), "void"));

        assertTrue(AndroidAutoResolver.matchesAndroidViewEmitterSignature(Modifier.STATIC, emitter, "void", core6));
        assertTrue(AndroidAutoResolver.matchesAndroidViewEmitterSignature(Modifier.STATIC, emitter, "void", core8));
        assertFalse(AndroidAutoResolver.matchesAndroidViewEmitterSignature(Modifier.STATIC, core6, "void", core6));
        assertFalse(AndroidAutoResolver.matchesAndroidViewEmitterSignature(Modifier.PUBLIC, emitter, "void", core6));
        assertFalse(AndroidAutoResolver.matchesAndroidViewEmitterSignature(Modifier.STATIC,
                Arrays.asList("afwe", "otherMod", "afwe", "bxk", "int", "int"), "void", core6));
    }

    @Test public void mediaArtworkAndThumbnailSignaturesSeparateBackgroundAndThumbLeaves() {
        List<String> artwork = Arrays.asList("android.graphics.Bitmap", "nre", "float", "cjb", "boolean", "bxk", "int");
        assertTrue(AndroidAutoResolver.matchesMediaArtworkSignature(Modifier.STATIC, artwork, "void", "bxk"));
        assertFalse(AndroidAutoResolver.matchesMediaArtworkSignature(Modifier.STATIC, artwork, "void", "other"));
        assertFalse(AndroidAutoResolver.matchesMediaArtworkSignature(Modifier.PUBLIC, artwork, "void", "bxk"));

        // Compact 32dp thumbnail (nso.U) puts Modifier at param 2; background painter (nso.M) puts Modifier at param 1.
        List<String> thumb = Arrays.asList("android.graphics.Bitmap", "mmm", "cjb", "bxk", "int");
        List<String> bgBitmap = Arrays.asList("android.graphics.Bitmap", "cjb", "cvn", "bxk", "int");
        assertTrue(AndroidAutoResolver.matchesMediaThumbnailSignature(Modifier.STATIC, thumb, "void", "cjb", "bxk"));
        assertFalse(AndroidAutoResolver.matchesMediaThumbnailSignature(Modifier.STATIC, bgBitmap, "void", "cjb", "bxk"));
        assertFalse(AndroidAutoResolver.matchesMediaThumbnailSignature(Modifier.STATIC,
                Arrays.asList("android.graphics.Bitmap", "cjb", "cjb", "bxk", "int"), "void", "cjb", "bxk"));
    }

    @Test public void fullTemplateSignaturesMatchContentArtworkPlaceholderAndText() {
        assertTrue(AndroidAutoResolver.matchesFullMediaLayoutSignature(Modifier.STATIC,
                Arrays.asList("gwn", "gvx", "cjb", "bxk", "int"), "void", "gwn", "cjb", "bxk"));
        assertTrue(AndroidAutoResolver.matchesFullMediaContentSignature(Modifier.STATIC,
                Arrays.asList("gwn", "cjb", "bxk", "int"), "void", "gwn", "cjb", "bxk"));
        assertFalse(AndroidAutoResolver.matchesFullMediaContentSignature(Modifier.STATIC,
                Arrays.asList("gwn", "cjb", "boolean", "bxk", "int"), "void", "gwn", "cjb", "bxk"));
        assertTrue(AndroidAutoResolver.matchesComposeTextSignature(Modifier.STATIC,
                Arrays.asList("java.lang.String", "cjb", "long", "long", "dlp", "long", "bxk", "int"),
                "void", "cjb", "bxk"));
        assertFalse(AndroidAutoResolver.matchesComposeTextSignature(Modifier.STATIC,
                Arrays.asList("gih", "cjb", "int", "int", "long", "djh", "bxk", "int"),
                "void", "cjb", "bxk"));
        assertTrue(AndroidAutoResolver.matchesFullMediaPlaceholderSignature(Modifier.STATIC,
                Arrays.asList("cjb", "bxk", "int"), "void", "cjb", "bxk"));

        // Pre-18.3 (3-param, 4-param with boolean) and 18.3 (4-param with Modifier, 5-param with boolean+Modifier)
        // artwork leaves match; model layouts and non-Modifier extras do not.
        assertTrue(AndroidAutoResolver.matchesFullMediaArtworkSignature(Modifier.STATIC,
                Arrays.asList("gem", "bxk", "int"), "void", "gwn", "cjb", "bxk"));
        assertTrue(AndroidAutoResolver.matchesFullMediaArtworkSignature(Modifier.STATIC,
                Arrays.asList("gem", "boolean", "bxk", "int"), "void", "gwn", "cjb", "bxk"));
        assertTrue(AndroidAutoResolver.matchesFullMediaArtworkSignature(Modifier.STATIC,
                Arrays.asList("gpq", "crb", "cfh", "int"), "void", "hkm", "crb", "cfh"));
        assertTrue(AndroidAutoResolver.matchesFullMediaArtworkSignature(Modifier.STATIC,
                Arrays.asList("gpq", "boolean", "crb", "cfh", "int"), "void", "hkm", "crb", "cfh"));
        assertFalse(AndroidAutoResolver.matchesFullMediaArtworkSignature(Modifier.STATIC,
                Arrays.asList("gwn", "cjb", "bxk", "int"), "void", "gwn", "cjb", "bxk"));
        assertFalse(AndroidAutoResolver.matchesFullMediaArtworkSignature(Modifier.STATIC,
                Arrays.asList("cjb", "cjb", "bxk", "int"), "void", "gwn", "cjb", "bxk"));
        assertFalse(AndroidAutoResolver.matchesFullMediaArtworkSignature(Modifier.STATIC,
                Arrays.asList("gvt", "otherRef", "bxk", "int"), "void", "gwn", "cjb", "bxk"));
        assertFalse(AndroidAutoResolver.matchesFullMediaArtworkSignature(Modifier.STATIC,
                Arrays.asList("gpq", "crb", "boolean", "cfh", "int"), "void", "hkm", "crb", "cfh"));
    }

    @Test public void fullProgressAndFullBadgeSignaturesRejectMismatches() {
        assertTrue(AndroidAutoResolver.matchesFullMediaProgressSignature(Modifier.STATIC,
                Arrays.asList("gwx", "cjb", "bxk", "int"), "void", "gwx", "cjb", "bxk"));
        assertFalse(AndroidAutoResolver.matchesFullMediaProgressSignature(Modifier.STATIC,
                Arrays.asList("gws", "cjb", "bxk", "int"), "void", "gwx", "cjb", "bxk"));

        assertTrue(AndroidAutoResolver.matchesFullBadgePainterSignature(Modifier.PUBLIC,
                Arrays.asList("int", "bxk", "int"), "cpz", "bxk"));
        assertFalse(AndroidAutoResolver.matchesFullBadgePainterSignature(Modifier.PUBLIC | Modifier.STATIC,
                Arrays.asList("int", "bxk", "int"), "cpz", "bxk"));
        assertFalse(AndroidAutoResolver.matchesFullBadgePainterSignature(Modifier.PUBLIC,
                Arrays.asList("int", "bxk", "int"), "void", "bxk"));

        assertTrue(AndroidAutoResolver.matchesCarIconDrawableSignature(
                Arrays.asList("gko", "androidx.car.app.model.CarIcon", "hvp"),
                "android.graphics.drawable.Drawable"));
        assertFalse(AndroidAutoResolver.matchesCarIconDrawableSignature(
                Arrays.asList("androidx.car.app.model.CarIcon", "gko", "hvp"),
                "android.graphics.drawable.Drawable"));
    }

    @Test public void mediaCardBodyAndPrimaryTargetSignaturesMatchGearhead177To183() {
        List<String> body183 = Arrays.asList(
                "agsp", "agsp", "agsp", "ayc", "long", "float",
                "boolean", "boolean", "boolean", "boolean",
                "com.google.android.apps.auto.components.graphics.icon.GhIcon", "otz", "float", "boolean",
                "agrz", "boolean", "long", "long", "agso", "nnp", "nnp", "nnp", "java.util.List",
                "com.google.android.apps.auto.components.media.compat.AaPlaybackState", "boolean", "long",
                "cuy", "agrz", "ctn", "float", "boolean", "boolean", "boolean", "cfh", "int", "int", "int", "int");
        assertTrue(AndroidAutoResolver.matchesMediaCardBodySignature(Modifier.STATIC, body183, "void", "agsp", "cfh"));
        assertFalse(AndroidAutoResolver.matchesMediaCardBodySignature(Modifier.PUBLIC, body183, "void", "agsp", "cfh"));
        assertFalse(AndroidAutoResolver.matchesMediaCardBodySignature(Modifier.STATIC, body183, "void", "agsp", "other"));

        List<String> pt183 = Arrays.asList("azk", "agrz", "ayc", "ctn", "crb", "cfh", "int", "int");
        assertTrue(AndroidAutoResolver.matchesMediaPrimaryTargetSignature(Modifier.STATIC, pt183, "void", "ayc", "cfh"));
        assertFalse(AndroidAutoResolver.matchesMediaPrimaryTargetSignature(Modifier.STATIC, pt183, "void", "other", "cfh"));
        assertFalse(AndroidAutoResolver.matchesMediaPrimaryTargetSignature(Modifier.PUBLIC, pt183, "void", "ayc", "cfh"));
    }
}
