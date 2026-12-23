package com.eza.spicyex.auto;

import org.junit.Test;
import static org.junit.Assert.*;

/** Verifies steady compact art cleanup and per-slot native restoration fade-in gating. */
public class AutoCompactArtworkTest {
    @Test public void compactOwnedModeSurvivesReleasePhaseTwoUntilFinishedOrPreempted() {
        assertTrue(AutoPrototypePolicy.shouldRetainCompactOwnedMode(true, false, true, false));
        assertTrue(AutoPrototypePolicy.shouldRetainCompactOwnedMode(false, true, true, false));
        assertFalse(AutoPrototypePolicy.shouldRetainCompactOwnedMode(false, false, true, false));
        assertFalse(AutoPrototypePolicy.shouldRetainCompactOwnedMode(false, true, false, false));
        assertFalse(AutoPrototypePolicy.shouldRetainCompactOwnedMode(false, true, true, true));
    }

    @Test public void artworkSlotRestorationFadesOnlyOwnedArtworkSlotWithoutWeather() {
        assertTrue(AutoPrototypePolicy.shouldFadeRestoringCompactArtworkSlot(
                true, false, false, 0.4f,
                AutoCompactPlacement.SlotMode.ARTWORK_SLOT,
                AutoCompactPlacement.SlotMode.ARTWORK_SLOT));
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringCompactArtworkSlot(
                true, false, true, 0.4f,
                AutoCompactPlacement.SlotMode.ARTWORK_SLOT,
                AutoCompactPlacement.SlotMode.ARTWORK_SLOT));
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringCompactArtworkSlot(
                true, false, false, 0.4f,
                AutoCompactPlacement.SlotMode.ARTWORK_SLOT,
                AutoCompactPlacement.SlotMode.NONE));
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringCompactArtworkSlot(
                true, false, false, 0.4f,
                AutoCompactPlacement.SlotMode.METADATA_SLOT,
                AutoCompactPlacement.SlotMode.METADATA_SLOT));
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringCompactArtworkSlot(
                true, false, false, 1f,
                AutoCompactPlacement.SlotMode.ARTWORK_SLOT,
                AutoCompactPlacement.SlotMode.ARTWORK_SLOT));
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringCompactArtworkSlot(
                true, true, false, 0.4f,
                AutoCompactPlacement.SlotMode.ARTWORK_SLOT,
                AutoCompactPlacement.SlotMode.ARTWORK_SLOT));
    }

    @Test public void metadataSlotRestorationFadesOnlyMediaTextContainerModifier() {
        assertTrue(AutoPrototypePolicy.shouldFadeRestoringCompactMetadataSlot(
                true, false, false, 0.25f, AutoCompactPlacement.SlotMode.METADATA_SLOT));
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringCompactMetadataSlot(
                true, false, false, 0.25f, AutoCompactPlacement.SlotMode.ARTWORK_SLOT));
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringCompactMetadataSlot(
                true, false, false, 0.25f, AutoCompactPlacement.SlotMode.NONE));
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringCompactMetadataSlot(
                true, false, true, 0.25f, AutoCompactPlacement.SlotMode.METADATA_SLOT));
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringCompactMetadataSlot(
                true, true, false, 0.25f, AutoCompactPlacement.SlotMode.METADATA_SLOT));
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringCompactMetadataSlot(
                true, false, false, 1f, AutoCompactPlacement.SlotMode.METADATA_SLOT));
    }

    @Test public void fullPlayerRestorationFadesOnlyTheReplacedSurface() {
        // Main-only replaced fullMediaArtwork alone -> fullMediaContent (title/artist) must NOT dip.
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringFullContent(
                true, false, true, 0.3f, AutoPrototypePolicy.FullOwnedSurface.ARTWORK));
        assertTrue(AutoPrototypePolicy.shouldFadeRestoringFullArtwork(
                true, false, true, 0.3f, AutoPrototypePolicy.FullOwnedSurface.ARTWORK, 1));
        assertTrue(AutoPrototypePolicy.shouldFadeRestoringFullArtwork(
                true, false, true, 0.3f, AutoPrototypePolicy.FullOwnedSurface.ARTWORK, 2));
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringFullArtwork(
                true, false, true, 0.3f, AutoPrototypePolicy.FullOwnedSurface.ARTWORK, -1));

        // Extra-line replaced fullMediaContent -> fullMediaContent fades, fullMediaArtwork does not double-fade.
        assertTrue(AutoPrototypePolicy.shouldFadeRestoringFullContent(
                true, false, true, 0.3f, AutoPrototypePolicy.FullOwnedSurface.CONTENT));
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringFullArtwork(
                true, false, true, 0.3f, AutoPrototypePolicy.FullOwnedSurface.CONTENT, 1));

        // Unowned full player never fades either composable.
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringFullContent(
                true, false, true, 0.3f, AutoPrototypePolicy.FullOwnedSurface.NONE));
        assertFalse(AutoPrototypePolicy.shouldFadeRestoringFullArtwork(
                true, false, true, 0.3f, AutoPrototypePolicy.FullOwnedSurface.NONE, 1));
    }

    @Test public void composeChangedMaskAndFullArtworkModifierIndexMatchComposeAbi() {
        assertEquals(0xE, AutoPrototypePolicy.composeChangedMask(0));
        assertEquals(0x70, AutoPrototypePolicy.composeChangedMask(1));
        assertEquals(0x380, AutoPrototypePolicy.composeChangedMask(2));
        assertEquals(0xE000, AutoPrototypePolicy.composeChangedMask(4));
        assertEquals(0xE, AutoPrototypePolicy.composeChangedMask(10));
        assertEquals(0x70, AutoPrototypePolicy.composeChangedMask(11));
        assertEquals(0x380, AutoPrototypePolicy.composeChangedMask(12));

        Class<?> mod = CharSequence.class;
        assertEquals(-1, AutoPrototypePolicy.fullArtworkModifierIndex(
                new Class<?>[]{Object.class, Object.class, int.class}, mod));
        assertEquals(-1, AutoPrototypePolicy.fullArtworkModifierIndex(
                new Class<?>[]{Object.class, boolean.class, Object.class, int.class}, mod));
        assertEquals(1, AutoPrototypePolicy.fullArtworkModifierIndex(
                new Class<?>[]{Object.class, mod, Object.class, int.class}, mod));
        assertEquals(2, AutoPrototypePolicy.fullArtworkModifierIndex(
                new Class<?>[]{Object.class, boolean.class, mod, Object.class, int.class}, mod));
    }
}
