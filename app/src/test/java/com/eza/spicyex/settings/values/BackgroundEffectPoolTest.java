package com.eza.spicyex.settings.values;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

public class BackgroundEffectPoolTest {
    private static final List<String> PAPER_IDS = Arrays.asList(
            "mesh-gradient", "simplex-noise", "dot-orbit", "god-rays", "voronoi",
            "swirl", "neuro-noise", "perlin-noise", "color-panels",
            "water", "gem-smoke", "smoke-ring", "warp",
            "metaballs", "pulsing-border", "grain-gradient");

    @Test public void pickerKeepsAllNineteenFixedPresetsGroupedByFamily() {
        assertEquals(16, PAPER_IDS.size());
        assertEquals(19, BackgroundEffect.fixedValues().size());
        assertEquals(16, BackgroundEffect.paperValues().size());
        assertEquals("kawarp", BackgroundEffect.KAWARP.stableId());
        assertEquals("mesh-gradient", BackgroundEffect.MESH_GRADIENT.stableId());
        List<String> paperIds = new java.util.ArrayList<>();
        for (BackgroundEffect effect : BackgroundEffect.paperValues()) {
            paperIds.add(effect.stableId());
        }
        assertEquals(new HashSet<>(PAPER_IDS), new HashSet<>(paperIds));
        assertEquals(20, new HashSet<>(BackgroundEffect.stableIds()).size());
        assertEquals(BackgroundEffect.stableIds(),
                StoredValues.labels(BackgroundEffect.class));
        assertEquals("kawarp", StoredValues.defaultLabel(BackgroundEffect.class));
        assertTrue(BackgroundEffect.pickerValues().contains(BackgroundEffect.RANDOM));
        assertSame(BackgroundEffect.RANDOM, BackgroundEffect.pickerValues().get(0));
        assertNull(BackgroundEffect.RANDOM.family());
        // Fixed effects must appear in non-decreasing family order so section headers never repeat.
        int lastFamilyOrdinal = -1;
        for (BackgroundEffect effect : BackgroundEffect.fixedValues()) {
            assertNotNull(effect.name() + " must declare a picker family", effect.family());
            assertTrue(effect.name() + " broke family grouping order",
                    effect.family().ordinal() >= lastFamilyOrdinal);
            lastFamilyOrdinal = effect.family().ordinal();
        }
    }

    @Test public void legacyAndMergedLabelsReadAsTheirCanonicalEffect() {
        assertSame(BackgroundEffect.KAWARP,
                StoredValues.fromStored(BackgroundEffect.class, "Kawarp"));
        assertSame(BackgroundEffect.MESH_GRADIENT,
                StoredValues.fromStored(BackgroundEffect.class, "Mesh Gradient"));
        assertSame(BackgroundEffect.RANDOM,
                StoredValues.fromStored(BackgroundEffect.class, "Random"));
        assertSame(BackgroundEffect.GOD_RAYS, BackgroundEffect.fromText("God Rays"));
        assertSame(BackgroundEffect.SILK, BackgroundEffect.fromText("smoke"));
        assertSame(BackgroundEffect.GRAIN_GRADIENT, BackgroundEffect.fromText("grain"));
        assertNull(BackgroundEffect.fromText("compose"));
        assertNull(BackgroundEffect.fixedFromText("random"));
    }

    @Test public void cutAndStaticCatalogEntriesAreNotSelectable() {
        assertNull(BackgroundEffect.fromText("waves"));
        assertNull(BackgroundEffect.fromText("static-radial-gradient"));
        assertNull(BackgroundEffect.fromText("image-dithering"));
        assertNull(BackgroundEffect.fromText("heatmap"));
        assertNull(BackgroundEffect.fromText("liquid-metal"));
        assertNull(BackgroundEffect.fromText("dither"));
        assertNull(BackgroundEffect.fromText("halftone"));
        assertNull(BackgroundEffect.fromText("pixel"));
        assertNull(BackgroundEffect.fromText("thread"));
        assertEquals(BackgroundEffectPool.DEFAULT, BackgroundEffectPool.parse("waves"));
    }

    @Test public void defaultCuratedPoolAndLegacyBothParseCleanly() {
        assertEquals("kawarp,mesh-gradient,silk,ribbed-glass,grain-gradient",
                BackgroundEffectPool.DEFAULT.encode());
        // Legacy "Both" stays Kawarp + Mesh Gradient.
        assertEquals("kawarp,mesh-gradient", BackgroundEffectPool.parse("Both").encode());
        assertEquals("kawarp", BackgroundEffectPool.parse("Kawarp").encode());
        assertEquals("mesh-gradient", BackgroundEffectPool.parse("Mesh Gradient").encode());
        assertEquals(BackgroundEffectPool.DEFAULT.encode(), BackgroundEffectPool.parse("").encode());
        assertEquals(BackgroundEffectPool.DEFAULT.encode(), BackgroundEffectPool.parse("unknown").encode());
        assertEquals("mesh-gradient,god-rays",
                BackgroundEffectPool.parse("god-rays, mesh-gradient, god-rays").encode());
        assertEquals("kawarp,ribbed-glass",
                BackgroundEffectPool.parse("kawarp,random,ribbed-glass").encode());
    }

    @Test public void explicitPoolsRejectEmptyUnknownAndRandom() {
        assertNull(BackgroundEffectPool.parseExplicit(""));
        assertNull(BackgroundEffectPool.parseExplicit("compose"));
        assertNull(BackgroundEffectPool.parseExplicit("random"));
        assertNull(BackgroundEffectPool.parseExplicit("kawarp,"));
        assertEquals("kawarp,god-rays",
                BackgroundEffectPool.parseExplicit("god-rays,kawarp").encode());
    }

    @Test public void pickingIsUniformWithReplacement() {
        BackgroundEffectPool pool = BackgroundEffectPool.of(
                BackgroundEffect.KAWARP, BackgroundEffect.RIBBED_GLASS);
        Random first = new Random() {
            @Override public int nextInt(int bound) { return 0; }
        };
        Random repeat = new Random() {
            @Override public int nextInt(int bound) { return 1; }
        };
        assertSame(BackgroundEffect.KAWARP, pool.pick(first));
        assertSame(BackgroundEffect.RIBBED_GLASS, pool.pick(repeat));
        assertSame(BackgroundEffect.RIBBED_GLASS, pool.pick(repeat));
    }
}
